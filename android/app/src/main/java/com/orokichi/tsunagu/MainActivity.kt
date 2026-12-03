@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.orokichi.tsunagu

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    companion object {
        /** "fix" = get a position now / "always" = allow location all the time. */
        const val EXTRA_LOC = "loc"
    }

    /** What the user asked for before the permission dialog opened. */
    private var locAsk: String? = null

    /** 位置情報 step 1: 使用中のみ (fine/coarse). */
    private val locPerm = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        val ok = r[Manifest.permission.ACCESS_FINE_LOCATION] == true || r[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        val want = locAsk
        locAsk = null
        if (!ok) { android.widget.Toast.makeText(this, "位置情報が許可されませんでした", android.widget.Toast.LENGTH_SHORT).show(); return@registerForActivityResult }
        // The app is visible now: the running link service may take the location
        // service type, which keeps 「探す」 working in the background.
        LinkService.instance?.promoteLocation()
        if (want == "always" && !Features.locAlways(this)) askBackground() else LinkService.instance?.sendLocation()
    }

    /** 位置情報 step 2: 常に許可。Android 11+ では設定画面へ案内するダイアログになる。 */
    private val bgPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
        LinkService.instance?.sendLocation()
    }

    private fun askLoc(want: String) {
        locAsk = want
        if (Features.locGranted(this)) {
            locAsk = null
            LinkService.instance?.promoteLocation()
            if (want == "always" && !Features.locAlways(this)) askBackground() else LinkService.instance?.sendLocation()
        } else {
            locPerm.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }
    }

    private fun askBackground() {
        android.widget.Toast.makeText(this, "次の画面で「位置情報」→「常に許可」を選んでください", android.widget.Toast.LENGTH_LONG).show()
        runCatching { bgPerm.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) }
    }

    /** Opened from the PC's 「探す」 screen (`EXTRA_LOC`). */
    private fun handleLoc(i: Intent?) {
        when (i?.getStringExtra(EXTRA_LOC)) {
            "fix" -> askLoc("fix")
            "always" -> askLoc("always")
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLoc(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Paired or not, the link service runs: unpaired it only looks for PCs on
        // the same Wi-Fi (auto-discovery).
        LinkService.start(this)
        setContent { TsunaguTheme { Root() } }
        handleLoc(intent)
    }

    override fun onResume() {
        super.onResume()
        LinkService.appVisible = true
        LinkService.instance?.promoteLocation()
    }

    override fun onPause() {
        LinkService.appVisible = false
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        runCatching { startService(Intent(this, LinkService::class.java).setAction(LinkService.ACTION_KICK)) }
        // Permissions may have changed in system settings: report quick-settings state again.
        LinkService.instance?.scheduleSysPush()
        window.decorView.postDelayed({
            val t = runCatching { getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(this)?.toString() }.getOrNull()
            if (!t.isNullOrBlank() && t != LinkService.lastClip) LinkService.instance?.takeIf { it.connected() }?.sendClip(t)
        }, 400)
    }
}

@Composable
fun TsunaguTheme(content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val scheme = if (isSystemInDarkTheme()) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
    MaterialExpressiveTheme(colorScheme = scheme, motionScheme = MotionScheme.expressive(), content = content)
}

@Composable
fun Root() {
    val ctx = LocalContext.current
    var paired by remember { mutableStateOf(Prefs.paired(ctx)) }
    val pairVersion by LinkService.pairVersion.collectAsState()
    LaunchedEffect(pairVersion) { paired = Prefs.paired(ctx) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { paired = Prefs.paired(ctx) }
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxSize()) {
        AnimatedContent(paired, transitionSpec = { (fadeIn() + scaleIn(initialScale = 0.92f)) togetherWith (fadeOut() + scaleOut(targetScale = 1.05f)) }, label = "root") { p ->
            if (p) HomeScreen(onUnpair = {
                Prefs.unpair(ctx); paired = false
                // Keep running, now only looking for PCs nearby.
                LinkService.instance?.repair() ?: LinkService.start(ctx)
            })
            else PairScreen(onPaired = { paired = true })
        }
    }
    PairRequestDialog()
}

/** A PC on the same Wi-Fi asked to pair (its user pressed 接続): one tap here. */
@Composable
fun PairRequestDialog() {
    val req by LinkService.pairRequest.collectAsState()
    val r = req ?: return
    AlertDialog(
        onDismissRequest = {},
        icon = { QuickShareMark(40.dp) },
        title = { Text("${r.name} と接続しますか？") },
        text = { Text((if (r.desc.isNotEmpty()) "同じ Wi-Fi の ${r.desc} から" else "同じ Wi-Fi の PC から") + "接続のリクエストがあります。心当たりがあれば「接続」をタップしてください。次回からは自動でつながります。") },
        confirmButton = { Button(onClick = { LinkService.instance?.acceptPair() }, shapes = ButtonDefaults.shapes()) { Text("接続") } },
        dismissButton = { TextButton(onClick = { LinkService.instance?.rejectPair() }) { Text("拒否") } },
    )
}

/** 「近くの PC」: Quick Link pages open on the same Wi-Fi (auto-discovery). */
@Composable
fun NearbyCard(title: String, note: String) {
    val nearby by LinkService.nearby.collectAsState()
    val discovery by LinkService.discovery.collectAsState()
    val cs = MaterialTheme.colorScheme
    Card(shape = RoundedCornerShape(32.dp), colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLowest), modifier = Modifier.fillMaxWidth().animateContentSize()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Rounded.Wifi, null, tint = cs.primary)
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(if (discovery == "on") "同じ Wi-Fi の PC を探しています" else "Wi-Fi につなぐと自動で探します",
                        style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }
                if (discovery == "on") LoadingIndicator(Modifier.size(36.dp))
            }
            nearby.forEach { pc ->
                ListItem(
                    leadingContent = {
                        Box(Modifier.size(44.dp).clip(MaterialShapes.Cookie9Sided.toShape()).background(cs.secondaryContainer), contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.Computer, null, tint = cs.onSecondaryContainer)
                        }
                    },
                    headlineContent = { Text(pc.name, fontWeight = FontWeight.SemiBold) },
                    supportingContent = { if (pc.desc.isNotEmpty()) Text(pc.desc) },
                    trailingContent = {
                        Button(onClick = { LinkService.instance?.pairWithNearby(pc) }, shapes = ButtonDefaults.shapes()) { Text("接続") }
                    },
                    colors = ListItemDefaults.colors(containerColor = cs.surfaceContainerLowest),
                )
            }
            if (nearby.isEmpty()) Text(note, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
    }
}

/* ---------------- Shapes ---------------- */
@Composable
fun MorphBadge(connected: Boolean, size: Int, icon: ImageVector) {
    val spin = rememberInfiniteTransition(label = "spin")
    val angle by spin.animateFloat(0f, 360f, infiniteRepeatable(tween(if (connected) 30000 else 6000, easing = LinearEasing), RepeatMode.Restart), label = "a")
    val cs = MaterialTheme.colorScheme
    Box(Modifier.size(size.dp), contentAlignment = Alignment.Center) {
        AnimatedContent(connected, transitionSpec = { scaleIn(initialScale = 0.6f) togetherWith scaleOut(targetScale = 0.6f) }, label = "shape") { c ->
            val shape = if (c) MaterialShapes.Cookie9Sided.toShape() else MaterialShapes.SoftBurst.toShape()
            Box(Modifier.fillMaxSize().rotate(angle).clip(shape).background(if (c) cs.primary else cs.tertiary))
        }
        Icon(icon, null, tint = if (connected) cs.onPrimary else cs.onTertiary, modifier = Modifier.size((size * 0.42f).dp))
    }
}

/* ---------------- Pairing ---------------- */
@Composable
fun PairScreen(onPaired: () -> Unit) {
    val ctx = LocalContext.current
    var code by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }
    fun pair(c: String, secret: String) {
        Prefs.pair(ctx, c, secret)
        LinkService.instance?.repair() ?: LinkService.start(ctx)
        onPaired()
    }
    LaunchedEffect(Unit) { if (LinkService.instance == null) LinkService.start(ctx) }
    val scan = rememberLauncherForActivityResult(ScanContract()) { r ->
        val parts = r.contents?.split(":")
        if (parts != null && parts.size == 3 && parts[0] == "tsunagu") pair(parts[1], parts[2])
        else if (r.contents != null) err = "Quick Link の QR コードではありません"
    }
    val notifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) { notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS) }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) { Column(
        Modifier.widthIn(max = 600.dp).fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Spacer(Modifier.height(24.dp))
        MorphBadge(false, 150, Icons.Rounded.Devices)
        Text("PC とつなぐ", style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Black)
        Text("PC のブラウザで tsunagu-link.vercel.app を開いてください。同じ Wi-Fi なら、PC が下に自動で表示されます。",
            style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        NearbyCard("近くの PC", "見つからないときは、PC とスマホが同じ Wi-Fi につながっているか確認するか、QR コード・コードで接続してください。")
        Text("次回からは、同じ Wi-Fi につながっていれば自動で接続します。",
            style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(
            onClick = { scan.launch(ScanOptions().setPrompt("PC の QR コードを読み取る").setBeepEnabled(false).setOrientationLocked(false).setDesiredBarcodeFormats(ScanOptions.QR_CODE)) },
            shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth().height(64.dp)
        ) { Icon(Icons.Rounded.QrCodeScanner, null); Spacer(Modifier.width(10.dp)); Text("QR コードをスキャン", fontSize = 18.sp) }

        Card(shape = RoundedCornerShape(32.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("またはコードを入力", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                OutlinedTextField(
                    value = code, onValueChange = { code = it.uppercase().filter { ch -> ch.isLetterOrDigit() }.take(6); err = null },
                    label = { Text("6 文字のコード") }, singleLine = true, shape = RoundedCornerShape(20.dp),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters), modifier = Modifier.fillMaxWidth()
                )
                FilledTonalButton(onClick = { if (code.length == 6) pair(code, "") else err = "6 文字で入力してください" }, shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth().height(56.dp)) {
                    Icon(Icons.Rounded.Link, null); Spacer(Modifier.width(8.dp)); Text("接続（PC 側で許可）")
                }
            }
        }
        err?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    } }
}

/* ---------------- Home ---------------- */
data class Perm(val icon: ImageVector, val title: String, val desc: String, val perms: List<String> = emptyList(), val special: String? = null, val group: String = GROUP_LINK)

const val GROUP_LINK = "通知・メッセージ・通話"
const val GROUP_FILES = "写真とファイル"
const val GROUP_DEVICE = "探す"
const val GROUP_SYSTEM = "システム"
val PERM_GROUPS = listOf(GROUP_LINK, GROUP_FILES, GROUP_DEVICE, GROUP_SYSTEM)

val PERMS = listOf(
    Perm(Icons.Rounded.Notifications, "通知のミラー", "スマホの通知を PC に表示・返信・消去", special = "listener"),
    Perm(Icons.Rounded.Sms, "メッセージ (SMS)", "SMS の閲覧・PC からの送信・受信通知", listOf(Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS, Manifest.permission.RECEIVE_SMS)),
    Perm(Icons.Rounded.Call, "通話", "通話履歴・PC から発信・着信通知・拒否", listOf(Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_PHONE_STATE, Manifest.permission.CALL_PHONE, Manifest.permission.ANSWER_PHONE_CALLS)),
    Perm(Icons.Rounded.Contacts, "連絡先", "番号に名前を表示", listOf(Manifest.permission.READ_CONTACTS)),
    Perm(Icons.Rounded.PhotoLibrary, "写真と動画", "最近の写真・動画を PC で閲覧・保存", listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO), special = "media", group = GROUP_FILES),
    Perm(Icons.Rounded.Folder, "エクスプローラー（全ファイル）", "スマホ内のファイルを PC から閲覧・送受信・削除・名前変更", special = "allfiles", group = GROUP_FILES),
    Perm(Icons.Rounded.MyLocation, "位置情報", "「探す」でスマホの現在地を PC の地図（OpenStreetMap）に表示", listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), group = GROUP_DEVICE),
    Perm(Icons.Rounded.LocationSearching, "位置情報（常に許可）", "アプリを開いていないときも「探す」で現在地を取得します", special = "location_always", group = GROUP_DEVICE),
    Perm(Icons.Rounded.NotificationsActive, "アプリの通知", "受信ファイル・リンク・鳴らす機能の通知", listOf(Manifest.permission.POST_NOTIFICATIONS)),
    Perm(Icons.Rounded.BatterySaver, "バックグラウンドで常時接続", "電池の最適化を除外して接続を維持", special = "battery", group = GROUP_SYSTEM),
    Perm(Icons.Rounded.OpenInNew, "他のアプリの上に表示", "PC からのファイル受信中の画面・接続リクエストを他のアプリの上に表示し、PC から送ったリンクを即座に開きます", special = "overlay", group = GROUP_SYSTEM),
    Perm(Icons.Rounded.ScreenRotation, "システム設定の変更", "PC のクイック設定から自動回転を切り替え", special = "write_settings", group = GROUP_SYSTEM),
    Perm(Icons.Rounded.DoNotDisturbOn, "サイレントモードへのアクセス", "PC からマナーモード（ミュート）とサイレントモードを切り替え", special = "dnd", group = GROUP_SYSTEM),
)

fun granted(ctx: Context, p: Perm): Boolean = when (p.special) {
    "listener" -> NotifListener.enabled(ctx)
    "battery" -> ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)
    "overlay" -> Settings.canDrawOverlays(ctx)
    "allfiles" -> android.os.Environment.isExternalStorageManager()
    "write_settings" -> SysControls.canWrite(ctx)
    "dnd" -> SysControls.dndAccess(ctx)
    "location_always" -> Features.locAlways(ctx)
    // Partial ("selected photos") access counts: the chosen photos/videos are usable.
    "media" -> (ctx.checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED &&
        ctx.checkSelfPermission(Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED) ||
        (Build.VERSION.SDK_INT >= 34 && ctx.checkSelfPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED)
    else -> p.perms.all { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
}

@Composable
fun HomeScreen(onUnpair: () -> Unit) {
    val ctx = LocalContext.current
    val status by LinkService.status.collectAsState()
    val via by LinkService.via.collectAsState()
    val transfers by LinkService.transfers.collectAsState()
    var tick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }
    val req = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { tick++ }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val svc = LinkService.instance ?: return@rememberLauncherForActivityResult
        CoroutineScope(Dispatchers.IO).launch { uris.forEach { svc.sendUri(it) } }
    }
    val connected = status == "connected"
    var confirmUnpair by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        topBar = {
            TopAppBar(title = { Text("Quick Link", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Black) }, actions = {
                IconButton(onClick = { confirmUnpair = true }) { Icon(Icons.Rounded.LinkOff, "ペアリング解除") }
            }, colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainer))
        }
    ) { pad ->
        // Adaptive layout: one column on phones, two panes on tablets / unfolded
        // foldables (≥600dp), with wider gutters on expanded widths (≥840dp).
        BoxWithConstraints(Modifier.padding(pad).fillMaxSize()) {
            val twoPane = maxWidth >= 600.dp
            val gutter = if (maxWidth >= 840.dp) 24.dp else 16.dp
            // Same order and section titles as the PC app: 接続 → この PC →
            // PC への通知 → 連携する機能 → ヘルプ.
            val primary: @Composable ColumnScope.() -> Unit = {
                SectionTitle("接続")
                StatusHero(connected, via)
                val nearby by LinkService.nearby.collectAsState()
                AnimatedVisibility(!connected && nearby.isNotEmpty()) {
                    NearbyCard("ほかの PC が見つかりました", "")
                }
                QuickActions(connected, onFiles = { pick.launch(arrayOf("*/*")) }, onClip = { ctx.startActivity(Intent(ctx, ClipActivity::class.java)) })
                TransfersCard(transfers)
                SectionTitle("この PC")
                PcCard(connected)
                SectionTitle("PC への通知")
                PushCard(tick)
            }
            val secondary: @Composable ColumnScope.() -> Unit = {
                PermissionsSection(tick, request = { req.launch(it) })
                SectionTitle("ジェスチャーで送信", "写真やファイルを開いて、4 本の指で下から上へ")
                GestureCard(tick)
                SectionTitle("詳細")
                DetailsCard(connected, via)
                SectionTitle("ヘルプ")
                TipsCard()
                val ver = remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() }
                if (ver != null) Text("Quick Link v$ver", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(24.dp))
            }
            if (twoPane) {
                Row(Modifier.fillMaxSize().padding(horizontal = gutter), horizontalArrangement = Arrangement.spacedBy(gutter)) {
                    Column(Modifier.weight(1.1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp), content = primary)
                    Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp), content = secondary)
                }
            } else {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) { primary(); secondary() }
            }
        }
    }
    if (confirmUnpair) AlertDialog(
        onDismissRequest = { confirmUnpair = false },
        icon = { Icon(Icons.Rounded.LinkOff, null) },
        title = { Text("ペアリングを解除") }, text = { Text("この PC との接続設定を削除します。") },
        confirmButton = { TextButton(onClick = { confirmUnpair = false; onUnpair() }) { Text("解除") } },
        dismissButton = { TextButton(onClick = { confirmUnpair = false }) { Text("キャンセル") } }
    )
}

/** One section heading, used for every group on the screen. */
@Composable
fun SectionTitle(title: String, subtitle: String? = null) {
    Column(Modifier.fillMaxWidth().padding(start = 8.dp, top = 12.dp, bottom = 2.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * Web Push status: how many PC browsers can be reached while their Quick Link
 * window is closed, what the push service answered last time, and a test send
 * that goes through exactly the same path as a real notification.
 */
@Composable
fun PushCard(tick: Int) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    var refresh by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    val count = remember(tick, refresh) { WebPushStore.subscriptions(ctx).size }
    val last = remember(tick, refresh) { WebPushStore.lastResult(ctx) }
    val batteryOk = remember(tick) { ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName) }
    val listenerOk = remember(tick) { NotifListener.enabled(ctx) }
    Card(shape = RoundedCornerShape(32.dp), colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLowest), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.size(48.dp).clip(if (count > 0) MaterialShapes.Cookie9Sided.toShape() else CircleShape)
                    .background(if (count > 0) cs.primaryContainer else cs.surfaceContainerHigh), contentAlignment = Alignment.Center) {
                    Icon(if (count > 0) Icons.Rounded.NotificationsActive else Icons.Rounded.NotificationsOff, null,
                        tint = if (count > 0) cs.onPrimaryContainer else cs.onSurfaceVariant)
                }
                Column(Modifier.weight(1f)) {
                    Text("PC のアプリを閉じていても通知", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(if (count > 0) "$count 個のブラウザに届けます" else "PC の Quick Link で「閉じていても通知を受け取る」をオンにすると登録されます",
                        style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                }
            }
            if (last != null) {
                val st = last.optInt("status")
                val ok = st in 200..299
                val time = android.text.format.DateFormat.format("M/d HH:mm", last.optLong("time")).toString()
                val what = when {
                    ok -> "成功"
                    st < 0 -> "失敗（通信エラー）"
                    st == 403 -> "失敗（鍵が一致しません。PC を一度開くと登録し直します）"
                    st == 404 || st == 410 -> "失敗（PC 側の登録が無効になりました。PC を一度開くと登録し直します）"
                    else -> "失敗（HTTP $st）"
                }
                Text("前回の送信 $time: $what", style = MaterialTheme.typography.bodySmall, color = if (ok) cs.onSurfaceVariant else cs.error)
            }
            if (!listenerOk) Text("「通知のミラー」（通知へのアクセス）を許可すると、スマホの通知を PC に送れます。", style = MaterialTheme.typography.bodySmall, color = cs.error)
            if (!batteryOk) Text("画面オフ中も確実に届けるには、「バックグラウンドで常時接続」（電池の最適化の除外）を許可してください。", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            FilledTonalButton(
                onClick = {
                    val svc = LinkService.instance
                    if (svc != null) { busy = true; svc.pushTestFromPhone { busy = false; refresh++ } }
                },
                enabled = count > 0 && !busy, shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth().height(52.dp)
            ) {
                Icon(Icons.Rounded.NotificationsActive, null); Spacer(Modifier.width(8.dp)); Text(if (busy) "送信中…" else "テスト通知を PC に送る")
            }
        }
    }
}

@Composable
fun StatusHero(connected: Boolean, via: String) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    Card(shape = RoundedCornerShape(48.dp), colors = CardDefaults.cardColors(containerColor = if (connected) cs.primaryContainer else cs.tertiaryContainer),
        modifier = Modifier.fillMaxWidth().animateContentSize()) {
        Row(Modifier.padding(24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            if (connected) MorphBadge(true, 96, Icons.Rounded.Computer)
            else Box(Modifier.size(96.dp), contentAlignment = Alignment.Center) { LoadingIndicator(Modifier.size(88.dp)) }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(if (connected) "接続中" else "PC を探しています", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                Text(if (connected) Prefs.pcName(ctx) else "PC でページを開いてください", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Black)
                Text("コード ${Prefs.code(ctx) ?: ""}", style = MaterialTheme.typography.bodyMedium)
                if (connected && via.isNotEmpty()) {
                    val wifi by WifiForce.state.collectAsState()
                    Text("経路: " + transportLabel(via, wifi), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                }
            }
        }
    }
}

/** Which way the link runs: Wi-Fi LAN direct / relay over Wi-Fi / relay over mobile data / USB. */
fun transportLabel(via: String, w: WifiState): String = when (via) {
    "lan" -> "Wi-Fi LAN 直接"
    "usb" -> "USB ケーブル"
    "cloud" -> if (w.bound || w.connected) "中継（Wi-Fi 経由）" else "中継（モバイル通信）"
    else -> "未接続"
}

/**
 * 詳細: 「Wi-Fi を優先」 is the standard connection method since v1.9 (on unless
 * turned off here). Kept quiet on purpose; the route shows in the status card.
 */
@Composable
fun DetailsCard(connected: Boolean, via: String) {
    val ctx = LocalContext.current
    val w by WifiForce.state.collectAsState()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { WifiForce.refresh(ctx.applicationContext) }
    val cs = MaterialTheme.colorScheme
    Card(shape = RoundedCornerShape(32.dp), colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLowest), modifier = Modifier.fillMaxWidth().animateContentSize()) {
        Column(Modifier.padding(vertical = 8.dp)) {
            ListItem(
                leadingContent = { Icon(Icons.Rounded.Wifi, null, tint = cs.onSurfaceVariant) },
                headlineContent = { Text("Wi-Fi を優先（標準）", fontWeight = FontWeight.SemiBold) },
                supportingContent = {
                    Text(
                        when {
                            !w.force -> "オフ: Android の既定のネットワークを使います"
                            !w.enabled -> "Wi-Fi がオフのため、中継（モバイル通信）でつないでいます"
                            connected && via == "lan" -> "同じ Wi-Fi の PC と直接接続しています"
                            else -> "通信を Wi-Fi に固定し、同じ Wi-Fi の PC とは直接つなぎます。直接つながらないときは中継に切り替えます"
                        }
                    )
                },
                trailingContent = {
                    Switch(checked = w.force, onCheckedChange = { WifiForce.set(ctx.applicationContext, it, fromUser = true); LinkService.instance?.sendWifiState() })
                },
                colors = ListItemDefaults.colors(containerColor = cs.surfaceContainerLowest),
            )
            if (w.force && !w.enabled) TextButton(onClick = { runCatching { ctx.startActivity(WifiForce.panelIntent()) } }, modifier = Modifier.padding(start = 12.dp)) {
                Text("Wi-Fi のパネルを開く")
            }
        }
    }
}

/**
 * ジェスチャーで送信: what it does, the accessibility permission (a new, minimal
 * service — not the phone remote control removed in v1.7.0), and its switch.
 */
@Composable
fun GestureCard(tick: Int) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val serviceOn = remember(tick) { GestureSend.serviceOn(ctx) }
    var on by remember(tick) { mutableStateOf(GestureSend.enabled(ctx)) }
    val ready = serviceOn && on
    Card(shape = RoundedCornerShape(32.dp), colors = CardDefaults.cardColors(containerColor = if (ready) cs.primaryContainer else cs.surfaceContainerLowest),
        modifier = Modifier.fillMaxWidth().animateContentSize()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.size(48.dp).clip(if (ready) MaterialShapes.Cookie9Sided.toShape() else CircleShape)
                    .background(if (ready) cs.primary else cs.surfaceContainerHigh), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Gesture, null, tint = if (ready) cs.onPrimary else cs.onSurfaceVariant)
                }
                Column(Modifier.weight(1f)) {
                    Text("4 本指で上にスワイプして送信", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        when {
                            !serviceOn -> "ユーザー補助の許可が必要です"
                            !on -> "オフ"
                            else -> "オン: 対応アプリで使えます"
                        },
                        style = MaterialTheme.typography.bodyMedium, color = if (ready) cs.onPrimaryContainer else cs.onSurfaceVariant,
                    )
                }
                if (serviceOn) Switch(checked = on, onCheckedChange = { on = it; GestureSend.setEnabled(ctx, it) })
            }
            Text("写真アプリやファイルアプリで画像・ファイルを開き、画面の下のほう（ナビゲーションバーのすぐ上）に 4 本の指を置いて上へスワイプします。カードが指について上がり、離すと PC に飛んでいきます。途中で戻すとキャンセルです。",
                style = MaterialTheme.typography.bodyMedium, color = if (ready) cs.onPrimaryContainer else cs.onSurface)
            Text("対応アプリ: ${GestureSend.viewerNames()}", style = MaterialTheme.typography.bodySmall, color = if (ready) cs.onPrimaryContainer else cs.onSurfaceVariant)
            Text("プライバシー: 使うのは前面のアプリ名だけで、対応アプリで画面のロックが解除されているときだけ反応します。ジェスチャーをした瞬間にだけファイル名を読み取り（見つからないときは表示中の画面を撮影して送信）、内容の保存・記録はしません。スマホの遠隔操作の機能はありません。",
                style = MaterialTheme.typography.bodySmall, color = if (ready) cs.onPrimaryContainer else cs.onSurfaceVariant)
            if (!serviceOn) {
                Button(onClick = { GestureSend.openSettings(ctx) }, shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth().height(52.dp)) {
                    Icon(Icons.Rounded.Accessibility, null); Spacer(Modifier.width(8.dp)); Text("ユーザー補助で許可")
                }
                Text("「ユーザー補助」→「Quick Link（ジェスチャーで送信）」をオンにしてください。グレー表示で選べないときは、アプリ情報の右上メニュー（︙）→「制限付き設定を許可」を選んでから、もう一度お試しください。",
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                TextButton(onClick = { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))) }) { Text("アプリ情報を開く") }
            } else {
                Text("画面下部の細い帯（ナビゲーションバーのすぐ上）で指の本数を判定するため、対応アプリではこの帯での 1 本指の操作が指を離したあとに実行されます。",
                    style = MaterialTheme.typography.bodySmall, color = if (ready) cs.onPrimaryContainer else cs.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun QuickActions(connected: Boolean, onFiles: () -> Unit, onClip: () -> Unit) {
    // Connected button group (Expressive): shapes morph on press.
    Row(horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween), modifier = Modifier.fillMaxWidth()) {
        ToggleButton(checked = false, onCheckedChange = { onFiles() }, enabled = connected,
            shapes = ButtonGroupDefaults.connectedLeadingButtonShapes(), modifier = Modifier.weight(1f).height(72.dp)) {
            QuickShareMark(24.dp); Spacer(Modifier.width(8.dp)); Text("PC にファイルを送る", maxLines = 2)
        }
        ToggleButton(checked = false, onCheckedChange = { onClip() }, enabled = connected,
            shapes = ButtonGroupDefaults.connectedTrailingButtonShapes(), modifier = Modifier.weight(1f).height(72.dp)) {
            Icon(Icons.Rounded.ContentPasteGo, null); Spacer(Modifier.width(8.dp)); Text("クリップボードを送る", maxLines = 2)
        }
    }
}

@Composable
private fun InfoPill(icon: ImageVector, text: String, highlight: Boolean = false) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.clip(RoundedCornerShape(14.dp)).background(if (highlight) cs.primaryContainer else cs.surfaceContainerHigh).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(icon, null, Modifier.size(18.dp), tint = if (highlight) cs.onPrimaryContainer else cs.primary)
        Text(text, style = MaterialTheme.typography.labelLarge, color = if (highlight) cs.onPrimaryContainer else cs.onSurface)
    }
}

/** The connected PC: what it is, and what this phone can do to it. */
@Composable
fun PcCard(connected: Boolean) {
    val pc by LinkService.pc.collectAsState()
    val ringing by LinkService.pcRinging.collectAsState()
    var text by remember { mutableStateOf("") }
    val cs = MaterialTheme.colorScheme
    val svc = LinkService.instance
    val enabled = connected && svc != null
    Card(shape = RoundedCornerShape(40.dp), colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLowest), modifier = Modifier.fillMaxWidth().animateContentSize()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.size(56.dp).clip(MaterialShapes.Cookie9Sided.toShape()).background(cs.secondaryContainer), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Computer, null, tint = cs.onSecondaryContainer)
                }
                Column(Modifier.weight(1f)) {
                    Text("この PC", style = MaterialTheme.typography.labelLarge, color = cs.primary, fontWeight = FontWeight.Bold)
                    Text(pc?.optString("name")?.takeIf { it.isNotEmpty() } ?: if (connected) "PC" else "未接続",
                        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    val sub = listOfNotNull(pc?.optString("browser")?.takeIf { it.isNotEmpty() }, pc?.optString("os")?.takeIf { it.isNotEmpty() }).joinToString(" · ")
                    if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                }
                IconButton(onClick = { svc?.pcRefresh() }, enabled = enabled) { Icon(Icons.Rounded.Refresh, "PC の情報を更新") }
            }
            pc?.let { p ->
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (!p.isNull("battery")) {
                        val charging = p.optBoolean("charging")
                        InfoPill(if (charging) Icons.Rounded.BatteryChargingFull else Icons.Rounded.BatteryFull, "バッテリー ${p.optInt("battery")}%" + if (charging) "（充電中）" else "")
                    }
                    val online = p.optBoolean("online", true)
                    InfoPill(if (online) Icons.Rounded.Wifi else Icons.Rounded.WifiOff, if (online) "オンライン" else "オフライン", highlight = online)
                    val visible = p.optBoolean("visible", true)
                    InfoPill(if (visible) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff, if (visible) "Quick Link を表示中" else "バックグラウンド")
                    p.optString("screen").takeIf { it.isNotEmpty() }?.let { InfoPill(Icons.Rounded.DesktopWindows, it) }
                    if (p.optBoolean("pwa")) InfoPill(Icons.Rounded.Apps, "アプリとして実行中")
                }
            }
            OutlinedTextField(
                value = text, onValueChange = { text = it }, enabled = enabled,
                label = { Text("PC に送るリンクやテキスト") }, shape = RoundedCornerShape(24.dp), maxLines = 4,
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                FilledTonalButton(onClick = { svc?.pcOpenUrl(text); text = "" }, enabled = enabled && text.isNotBlank(), shapes = ButtonDefaults.shapes(), modifier = Modifier.weight(1f).height(52.dp)) {
                    Icon(Icons.Rounded.OpenInBrowser, null); Spacer(Modifier.width(6.dp)); Text("PC で開く", maxLines = 1)
                }
                FilledTonalButton(onClick = { svc?.pcText(text); text = "" }, enabled = enabled && text.isNotBlank(), shapes = ButtonDefaults.shapes(), modifier = Modifier.weight(1f).height(52.dp)) {
                    Icon(Icons.Rounded.TextFields, null); Spacer(Modifier.width(6.dp)); Text("テキストを送る", maxLines = 1)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween), modifier = Modifier.fillMaxWidth()) {
                ToggleButton(checked = false, onCheckedChange = { svc?.pcPing(text); text = "" }, enabled = enabled,
                    shapes = ButtonGroupDefaults.connectedLeadingButtonShapes(), modifier = Modifier.weight(1f).height(60.dp)) {
                    Icon(Icons.Rounded.NotificationImportant, null); Spacer(Modifier.width(6.dp)); Text("PC に通知", maxLines = 1)
                }
                ToggleButton(checked = ringing, onCheckedChange = { svc?.pcRing(it) }, enabled = enabled,
                    shapes = ButtonGroupDefaults.connectedTrailingButtonShapes(), modifier = Modifier.weight(1f).height(60.dp)) {
                    Icon(if (ringing) Icons.Rounded.Stop else Icons.Rounded.NotificationsActive, null); Spacer(Modifier.width(6.dp))
                    Text(if (ringing) "停止" else "PC を鳴らす", maxLines = 1)
                }
            }
            Text("ファイルは上の「PC にファイルを送る」、または各アプリの共有メニュー →「PC に送る」で送れます。「PC に通知」は入力中のテキストを通知の本文にします。",
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
    }
}

@Composable
fun TransfersCard(transfers: List<Transfer>) {
    val ctx = LocalContext.current
    val active = transfers.any { it.state == "active" }
    // The burst the animation shows: the files of the transfer in progress, or
    // the ones that just finished (kept on screen for a few seconds).
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(transfers) { now = System.currentTimeMillis(); kotlinx.coroutines.delay(6000); now = System.currentTimeMillis() }
    val dir = transfers.firstOrNull { it.state == "active" }?.incoming ?: transfers.firstOrNull()?.incoming
    val burst = transfers.filter { it.incoming == dir && now - it.started < 5 * 60_000 }.take(8)
    val showFlow = active || now - LinkService.lastTransferEnd < 5000
    AnimatedVisibility(transfers.isNotEmpty()) {
        Card(shape = RoundedCornerShape(32.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest), modifier = Modifier.animateContentSize()) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuickShareMark(36.dp, tonal = true)
                    Text("Quick Share", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
                AnimatedVisibility(showFlow && burst.isNotEmpty()) { TransferSummary(burst, Prefs.pcName(ctx)) }
                transfers.take(5).forEach { t ->
                    key(t.id) { DropIn(t.id, t.isFresh()) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box {
                            FlipTile(t.name, t.mime, if (t.state == "done") t.uri else null, 40.dp, big = 140.dp)
                            Icon(if (t.incoming) Icons.Rounded.Download else Icons.Rounded.Upload, null,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.align(Alignment.BottomEnd).offset(4.dp, 4.dp).size(16.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary).padding(2.dp))
                        }
                        Column(Modifier.weight(1f)) {
                            Text(t.name, maxLines = 1, style = MaterialTheme.typography.bodyMedium)
                            when (t.state) {
                                "active" -> LinearWavyProgressIndicator(progress = { if (t.size > 0) (t.done.toFloat() / t.size).coerceIn(0f, 1f) else 0f }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                                "done" -> Text(if (t.incoming) "ダウンロード/Tsunagu に保存" else "PC に送信しました", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                else -> Text("失敗しました", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                            }
                        }
                        if (t.incoming && t.state == "done" && t.uri != null) TextButton(onClick = { openUri(ctx, t) }) { Text("開く") }
                    }
                    } }
                }
            }
        }
    }
}

@Composable
fun PermissionsSection(tick: Int, request: (Array<String>) -> Unit) {
    val ctx = LocalContext.current
    val states = remember(tick) { PERMS.map { granted(ctx, it) } }
    val missing = PERMS.filterIndexed { i, p -> !states[i] && (p.special == null || p.special == "media") }.flatMap { it.perms }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp, start = 8.dp)) {
        Column(Modifier.weight(1f)) {
            Text("連携する機能", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            Text("${states.count { it }} / ${PERMS.size} 件を許可済み", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (missing.isNotEmpty()) Button(onClick = { request(missing.toTypedArray()) }, shapes = ButtonDefaults.shapes()) { Text("まとめて許可") }
    }
    PERM_GROUPS.forEach { group ->
    Text(group, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 12.dp, top = 4.dp))
    Card(shape = RoundedCornerShape(32.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest)) {
        Column(Modifier.padding(vertical = 8.dp)) {
            PERMS.forEachIndexed { i, p ->
                if (p.group != group) return@forEachIndexed
                val ok = states[i]
                ListItem(
                    leadingContent = {
                        Box(Modifier.size(44.dp).clip(if (ok) MaterialShapes.Cookie9Sided.toShape() else CircleShape)
                            .background(if (ok) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
                            Icon(p.icon, null, tint = if (ok) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                    headlineContent = { Text(p.title, fontWeight = FontWeight.SemiBold) },
                    supportingContent = { Text(p.desc) },
                    trailingContent = {
                        if (ok) Icon(Icons.Rounded.CheckCircle, "許可済み", tint = MaterialTheme.colorScheme.primary)
                        else FilledTonalButton(onClick = { grant(ctx, p, request) }, shapes = ButtonDefaults.shapes()) { Text("許可") }
                    },
                    colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest)
                )
            }
        }
    }
    }
}

@Composable
fun TipsCard() {
    val ctx = LocalContext.current
    Card(shape = RoundedCornerShape(32.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Row(Modifier.padding(20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(Icons.Rounded.Info, null)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("SMS・通話・通知が「制限付き設定」で許可できない場合は、アプリ情報の右上メニューから「制限付き設定を許可」を選んでください。", style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))) }) { Text("アプリ情報を開く") }
                Text("クイック設定に「クリップボードを PC へ」タイルを追加すると、どこからでも送れます。共有メニューの「PC に送る」でファイルや写真も送れます。", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@android.annotation.SuppressLint("BatteryLife")
fun grant(ctx: Context, p: Perm, request: (Array<String>) -> Unit) {
    when (p.special) {
        "listener" -> ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        "battery" -> ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}")))
        "overlay" -> ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}")))
        "allfiles" -> {
            val ok = runCatching { ctx.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${ctx.packageName}"))) }.isSuccess
            if (!ok) runCatching { ctx.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
        }
        "write_settings" -> runCatching { ctx.startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${ctx.packageName}"))) }
        "dnd" -> runCatching { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }
        // 常に許可 has no runtime dialog on Android 11+: the app asks in the
        // foreground and, when needed, sends the user to the location settings.
        "location_always" -> ctx.startActivity(Intent(ctx, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(MainActivity.EXTRA_LOC, "always"))
        // Re-requesting lets the user widen a partial ("selected photos") grant or allow all.
        "media" -> request(p.perms.toTypedArray())
        else -> request(p.perms.toTypedArray())
    }
}
