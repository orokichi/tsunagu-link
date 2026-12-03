@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.orokichi.tsunagu

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.material.icons.rounded.Flip
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Article
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Slideshow
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.toShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/* ---------------- Quick Share mark & file-type icons ---------------- */

/**
 * Quick Share: the two exchange arrows of the Quick Share mark, drawn like every
 * other icon — a glyph in the current content colour (dynamic colour), or
 * `tonal`: on a secondary-container disc, the same treatment as the other badges.
 */
@Composable
fun QuickShareMark(size: Dp, modifier: Modifier = Modifier, tonal: Boolean = false, tint: Color = Color.Unspecified) {
    val cs = MaterialTheme.colorScheme
    if (tonal) {
        Box(modifier.size(size).clip(CircleShape).background(cs.secondaryContainer), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_quick_share), null, tint = cs.onSecondaryContainer, modifier = Modifier.size(size * 0.62f))
        }
    } else {
        Icon(painterResource(R.drawable.ic_quick_share), null, modifier = modifier.size(size),
            tint = if (tint == Color.Unspecified) LocalContentColor.current else tint)
    }
}

/* ---------------- 受信アニメーション: 上から落ちてくるファイル ---------------- */

/**
 * A received file card that falls in from the top and lands with a spring
 * (bounce + a little squash), with a haptic tap at the moment it first touches
 * down. Only new transfers fall (`fresh`); everything else is drawn in place,
 * so recomposition and scrolling never replay it.
 */
@Composable
fun DropIn(key: String, fresh: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val density = LocalDensity.current
    val fall = with(density) { 220.dp.toPx() }
    val y = remember(key) { Animatable(if (fresh) -1f else 0f) }
    val tilt = remember(key) { if (key.hashCode() % 2 == 0) 10f else -10f }
    LaunchedEffect(key) {
        if (y.value == 0f) return@LaunchedEffect
        var landed = false
        y.animateTo(0f, spring(dampingRatio = 0.42f, stiffness = Spring.StiffnessLow)) {
            if (!landed && value >= 0f) { landed = true; Haptics.land(ctx) }
        }
    }
    Box(modifier.graphicsLayer {
        val v = y.value
        translationY = v * fall
        alpha = if (v < -0.85f) ((1f + v) / 0.15f).coerceIn(0f, 1f) else 1f
        rotationZ = v * tilt
        // Squash on impact: v > 0 is the overshoot past the landing spot.
        val squash = (v * 1.4f).coerceIn(0f, 0.12f)
        scaleY = 1f - squash; scaleX = 1f + squash * 0.6f
        transformOrigin = TransformOrigin(0.5f, 1f)
    }) { content() }
}

/** A transfer is "fresh" (falls in) for its first moments only. */
fun Transfer.isFresh() = incoming && System.currentTimeMillis() - started < 1500

/* ---------------- 画像: タップでカードが裏返ってプレビュー ---------------- */

/**
 * The file's type tile. For an image that exists on this phone, tapping flips
 * the tile over in 3D (spring) to reveal a preview of the picture, growing to
 * `big`; tap again to flip back. Other files draw the plain tile.
 */
@Composable
fun FlipTile(name: String, mime: String, uri: String?, size: Dp, big: Dp = 120.dp, modifier: Modifier = Modifier) {
    val isImage = fileKind(name, mime) == "image" && uri != null
    if (!isImage) { FileTypeBadge(name, mime, size, modifier); return }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var flipped by remember(uri) { mutableStateOf(false) }
    var bmp by remember(uri) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(uri, flipped) {
        if (!flipped || bmp != null || uri == null) return@LaunchedEffect
        bmp = withContext(Dispatchers.IO) { loadPreview(ctx, Uri.parse(uri), 512)?.asImageBitmap() }
    }
    val rot by animateFloatAsState(if (flipped) 180f else 0f, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow), label = "flip")
    val side by animateDpAsState(if (flipped) big else size, spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMedium), label = "side")
    val density = LocalDensity.current.density
    val cs = MaterialTheme.colorScheme
    Box(
        modifier.size(side)
            .graphicsLayer { rotationY = rot; cameraDistance = 14f * density }
            .clip(RoundedCornerShape(if (rot > 90f) 20.dp else size * 0.28f))
            .clickable { flipped = !flipped; Haptics.file(ctx) },
        contentAlignment = Alignment.Center,
    ) {
        if (rot <= 90f) {
            FileTypeBadge(name, mime, side)
            Icon(Icons.Rounded.Flip, null, tint = cs.onPrimary,
                modifier = Modifier.align(Alignment.TopEnd).padding(2.dp).size(14.dp).clip(CircleShape).background(cs.primary).padding(2.dp))
        } else {
            // The back face: un-mirror it so the picture reads the right way round.
            Box(Modifier.fillMaxSize().graphicsLayer { rotationY = 180f }.background(cs.surfaceContainerHighest), contentAlignment = Alignment.Center) {
                val b = bmp
                if (b != null) Image(b, contentDescription = name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                else LoadingIndicator(Modifier.size(side * 0.4f))
            }
        }
    }
}

/** A downscaled bitmap of an image (content:// or file://), for the flip preview. */
fun loadPreview(c: Context, uri: Uri, max: Int): android.graphics.Bitmap? = runCatching {
    val src = android.graphics.ImageDecoder.createSource(c.contentResolver, uri)
    android.graphics.ImageDecoder.decodeBitmap(src) { dec, info, _ ->
        val w = info.size.width; val h = info.size.height
        val s = minOf(1f, max.toFloat() / maxOf(w, h).coerceAtLeast(1))
        dec.setTargetSize((w * s).toInt().coerceAtLeast(1), (h * s).toInt().coerceAtLeast(1))
        dec.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
    }
}.getOrNull()

private fun kindStyle(kind: String): Pair<ImageVector, Color> = when (kind) {
    "pdf" -> Icons.Rounded.PictureAsPdf to Color(0xFFD93025)
    "image" -> Icons.Rounded.Image to Color(0xFF1E8E3E)
    "video" -> Icons.Rounded.Movie to Color(0xFFC5221F)
    "audio" -> Icons.Rounded.MusicNote to Color(0xFFF29900)
    "doc" -> Icons.Rounded.Description to Color(0xFF1A73E8)
    "sheet" -> Icons.Rounded.TableChart to Color(0xFF188038)
    "slide" -> Icons.Rounded.Slideshow to Color(0xFFF9AB00)
    "zip" -> Icons.Rounded.Archive to Color(0xFF795548)
    "apk" -> Icons.Rounded.Android to Color(0xFF34A853)
    "code" -> Icons.Rounded.Code to Color(0xFF5F6368)
    "text" -> Icons.Rounded.Article to Color(0xFF607D8B)
    else -> Icons.Rounded.InsertDriveFile to Color(0xFF8A8D93)
}

/** A coloured file tile (PDF red, image green, video, audio, documents, archives…). */
@Composable
fun FileTypeBadge(name: String, mime: String, size: Dp, modifier: Modifier = Modifier) {
    val (icon, color) = kindStyle(fileKind(name, mime))
    Box(modifier.size(size).clip(RoundedCornerShape(size * 0.28f)).background(color), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(size * 0.58f))
    }
}

/* ---------------- The transfer animation ---------------- */

@Composable
private fun Endpoint(icon: ImageVector, label: String, pulse: Int, live: Boolean) {
    val cs = MaterialTheme.colorScheme
    val bump = remember { Animatable(1f) }
    LaunchedEffect(pulse) {
        if (pulse == 0) return@LaunchedEffect
        bump.snapTo(1f)
        bump.animateTo(1.22f, tween(110))
        bump.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = 500f))
    }
    val breathe = rememberInfiniteTransition(label = "breathe")
    val b by breathe.animateFloat(1f, if (live) 1.06f else 1f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "b")
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(68.dp)) {
        Box(
            Modifier.size(48.dp).scale(bump.value * b).clip(RoundedCornerShape(16.dp))
                .background(if (live) cs.primaryContainer else cs.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, tint = if (live) cs.onPrimaryContainer else cs.onSecondaryContainer) }
        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
    }
}

/**
 * Phone ⇄ PC lane with the files in flight. Outgoing files (phone → PC) fly
 * left to right, incoming ones right to left; each endpoint pulses as a file
 * leaves or arrives. The same composable runs in the app and in the overlay.
 */
@Composable
fun TransferFlow(transfers: List<Transfer>, pcName: String, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val active = transfers.filter { it.state == "active" }
    val live = active.isNotEmpty()
    val incoming = (active.firstOrNull() ?: transfers.firstOrNull())?.incoming ?: true
    val finished = transfers.count { it.state != "active" }
    val started = transfers.size
    val inf = rememberInfiniteTransition(label = "flow")
    val t by inf.animateFloat(0f, 1f, infiniteRepeatable(tween(1650, easing = LinearEasing)), label = "t")
    val dash by inf.animateFloat(0f, 24f, infiniteRepeatable(tween(600, easing = LinearEasing)), label = "dash")
    val density = LocalDensity.current
    val lift = with(density) { 14.dp.toPx() }
    val half = with(density) { 15.dp.toPx() }
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        // This phone on the left, the PC on the right.
        Endpoint(Icons.Rounded.Smartphone, "このスマホ", if (incoming) finished else started, live && incoming)
        BoxWithConstraints(Modifier.weight(1f).height(64.dp)) {
            val w = constraints.maxWidth.toFloat()
            Canvas(Modifier.fillMaxWidth().height(2.dp).align(Alignment.Center)) {
                drawLine(
                    cs.outlineVariant, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), strokeWidth = size.height,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 12f), if (incoming) dash else -dash),
                )
            }
            if (live) {
                val pool = (active + transfers.filter { it.state != "active" }).take(3)
                val items = List(3) { pool[it % pool.size] }
                items.forEachIndexed { i, tr ->
                    val p = (t + i / 3f) % 1f
                    val e = (1 - kotlin.math.cos(p * PI)).toFloat() / 2f // ease in-out
                    val x = if (incoming) (1 - e) * w else e * w
                    val arc = sin(e * PI).toFloat()
                    val alpha = when { p < 0.15f -> p / 0.15f; p > 0.85f -> (1 - p) / 0.15f; else -> 1f }
                    FileTypeBadge(
                        tr.name, tr.mime, 30.dp,
                        Modifier.align(Alignment.CenterStart)
                            .offset { IntOffset((x - half).roundToInt(), (-arc * lift).roundToInt()) }
                            .graphicsLayer {
                                this.alpha = alpha
                                val sc = 0.55f + 0.5f * arc
                                scaleX = sc; scaleY = sc
                                rotationZ = (e - 0.5f) * if (incoming) -24f else 24f
                            },
                    )
                }
            } else {
                val failed = transfers.any { it.state == "error" }
                Icon(if (failed) Icons.Rounded.Error else Icons.Rounded.CheckCircle, null,
                    tint = if (failed) cs.error else cs.primary, modifier = Modifier.size(34.dp).align(Alignment.Center))
            }
        }
        Endpoint(Icons.Rounded.Computer, pcName, if (incoming) started else finished, live && !incoming)
    }
}

/** Title, the file in progress, overall progress: shared by the app card and the overlay. */
@Composable
fun TransferSummary(transfers: List<Transfer>, pcName: String) {
    val cs = MaterialTheme.colorScheme
    val active = transfers.filter { it.state == "active" }
    val incoming = (active.firstOrNull() ?: transfers.firstOrNull())?.incoming ?: true
    val total = transfers.sumOf { maxOf(it.size, 1L) }
    val done = transfers.sumOf { if (it.state == "done") maxOf(it.size, 1L) else minOf(it.done, maxOf(it.size, 1L)) }
    val pct = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
    val failed = transfers.count { it.state == "error" }
    val current = active.firstOrNull()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuickShareMark(28.dp, tonal = true)
            Text(
                when {
                    active.isNotEmpty() && incoming -> "$pcName から受信中"
                    active.isNotEmpty() -> "$pcName に送信中"
                    failed > 0 -> "一部のファイルを転送できませんでした"
                    incoming -> "$pcName から受信しました"
                    else -> "$pcName に送信しました"
                },
                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text("${(pct * 100).roundToInt()}%", style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
        }
        TransferFlow(transfers, pcName)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (current != null) {
                FileTypeBadge(current.name, current.mime, 22.dp)
                Text(current.name, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            } else {
                Text("${transfers.count { it.state == "done" }} 件 完了" + if (failed > 0) " · $failed 件 失敗" else "",
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.weight(1f))
            }
            if (transfers.size > 1) Text("${transfers.count { it.state != "active" }} / ${transfers.size}", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
        }
        LinearWavyProgressIndicator(progress = { pct }, modifier = Modifier.fillMaxWidth())
    }
}

/* ---------------- 他のアプリの上に重ねて表示 (SYSTEM_ALERT_WINDOW) ---------------- */

internal class OverlayOwner : SavedStateRegistryOwner, ViewModelStoreOwner {
    private val registry = LifecycleRegistry(this)
    private val saved = SavedStateRegistryController.create(this)
    private val store = ViewModelStore()
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry
    override val viewModelStore: ViewModelStore get() = store
    fun start() {
        saved.performRestore(null)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }
    fun destroy() {
        registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        store.clear()
    }
}

/**
 * A dedicated screen drawn over other apps while the PC sends files to this
 * phone (and for a pairing request found by auto-discovery): who is sending,
 * the files with the transfer animation, progress, and 開く / ダウンロード /
 * 閉じる. Needs 「他のアプリの上に重ねて表示」; without it the notification and
 * the in-app card carry the same information.
 */
object TransferOverlay {
    private val main = Handler(Looper.getMainLooper())
    private var view: ComposeView? = null
    private var owner: OverlayOwner? = null
    @Volatile var dismissed = false

    fun allowed(c: Context) = Settings.canDrawOverlays(c)

    fun show(c: Context) {
        val app = c.applicationContext
        main.post { showNow(app) }
    }

    private fun showNow(c: Context) {
        if (view != null || !Settings.canDrawOverlays(c)) return
        val wm = c.getSystemService(WindowManager::class.java) ?: return
        val o = OverlayOwner().also { it.start() }
        val v = ComposeView(c).apply {
            setViewTreeLifecycleOwner(o)
            setViewTreeSavedStateRegistryOwner(o)
            setViewTreeViewModelStoreOwner(o)
            setContent { TsunaguTheme { OverlayContent(onClose = { hide() }) } }
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL }
        val ok = runCatching { wm.addView(v, lp); true }.getOrDefault(false)
        if (!ok) { o.destroy(); return }
        view = v; owner = o
    }

    fun hide() {
        main.post {
            val v = view ?: return@post
            runCatching { v.context.getSystemService(WindowManager::class.java)?.removeView(v) }
            owner?.destroy()
            view = null; owner = null
        }
    }
}

@Composable
private fun OverlayContent(onClose: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val transfers by LinkService.transfers.collectAsState()
    val req by LinkService.pairRequest.collectAsState()
    val wifiPrompt by WifiForce.prompt.collectAsState()
    val pcName = Prefs.pcName(ctx)
    // The files of this burst: incoming, newest first (the list keeps the last 20).
    val burst = transfers.filter { it.incoming && System.currentTimeMillis() - it.started < 10 * 60_000 }.take(8)
    val active = burst.any { it.state == "active" }
    LaunchedEffect(active, req, burst.size, wifiPrompt) {
        if (!active && req == null && !wifiPrompt) { delay(if (burst.isEmpty()) 300 else 7000); onClose() }
    }
    val cs = MaterialTheme.colorScheme
    val shown = remember { MutableTransitionState(false).apply { targetState = true } }
    AnimatedVisibility(visibleState = shown, enter = slideInVertically { -it } + fadeIn()) {
        Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.TopCenter) {
            Card(
                shape = RoundedCornerShape(32.dp),
                colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerHigh),
                elevation = CardDefaults.cardElevation(defaultElevation = 8.dp),
                modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(),
            ) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val r = req
                    if (wifiPrompt && r == null) {
                        // 「Wi-Fi を優先」: the PC asked for the Wi-Fi panel. A tap on this (visible) window may
                        // open the system Wi-Fi panel even though the app is in the background.
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Box(Modifier.size(44.dp).clip(MaterialShapes.Cookie9Sided.toShape()).background(cs.tertiaryContainer), contentAlignment = Alignment.Center) {
                                Icon(Icons.Rounded.WifiOff, null, tint = cs.onTertiaryContainer)
                            }
                            Column(Modifier.weight(1f)) {
                                Text("Wi-Fi をオンにしてください", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text("$pcName から Wi-Fi のパネルを開くよう依頼されました。Android ではアプリが Wi-Fi をオンにできないため、パネルから切り替えてください。",
                                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            TextButton(onClick = { WifiForce.dismissPrompt(); onClose() }, modifier = Modifier.weight(1f)) { Text("あとで") }
                            Button(onClick = {
                                runCatching { ctx.startActivity(WifiForce.panelIntent()) }
                                WifiForce.dismissPrompt(); onClose()
                            }, shapes = ButtonDefaults.shapes(), modifier = Modifier.weight(1f)) {
                                Icon(Icons.Rounded.Wifi, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Wi-Fi をオン")
                            }
                        }
                    } else if (r != null) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            QuickShareMark(40.dp, tonal = true)
                            Column(Modifier.weight(1f)) {
                                Text("${r.name} と接続しますか？", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text(r.desc.ifEmpty { "同じ Wi-Fi の PC から接続のリクエストがあります" }, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            TextButton(onClick = { LinkService.instance?.rejectPair() }, modifier = Modifier.weight(1f)) { Text("拒否") }
                            Button(onClick = { LinkService.instance?.acceptPair() }, modifier = Modifier.weight(1f)) { Text("接続") }
                        }
                    } else if (burst.isNotEmpty()) {
                        Row(verticalAlignment = Alignment.Top) {
                            Box(Modifier.weight(1f)) { TransferSummary(burst, pcName) }
                            IconButton(onClick = { TransferOverlay.dismissed = true; onClose() }) { Icon(Icons.Rounded.Close, "閉じる") }
                        }
                        burst.take(4).forEach { t ->
                            androidx.compose.runtime.key(t.id) { DropIn(t.id, t.isFresh()) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                FlipTile(t.name, t.mime, if (t.state == "done") t.uri else null, 32.dp, big = 132.dp)
                                Column(Modifier.weight(1f)) {
                                    Text(t.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(when (t.state) { "active" -> "受信中 ${pctOf(t)}%"; "done" -> "ダウンロード/Tsunagu に保存"; else -> "失敗しました" },
                                        style = MaterialTheme.typography.bodySmall, color = if (t.state == "error") cs.error else cs.onSurfaceVariant)
                                }
                                if (t.state == "done" && t.uri != null) TextButton(onClick = { openUri(ctx, t); onClose() }) {
                                    Icon(Icons.Rounded.OpenInNew, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("開く")
                                }
                            }
                            } }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            FilledTonalButton(onClick = { openDownloads(ctx); onClose() }, modifier = Modifier.weight(1f)) {
                                Icon(Icons.Rounded.Folder, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("ダウンロードを開く")
                            }
                            TextButton(onClick = { TransferOverlay.dismissed = true; onClose() }) { Text("閉じる") }
                        }
                    }
                }
            }
        }
    }
}

private fun pctOf(t: Transfer) = if (t.size > 0) ((t.done * 100) / t.size).coerceIn(0, 100) else 0

fun openUri(c: Context, t: Transfer) {
    val u = t.uri?.let { Uri.parse(it) } ?: return
    runCatching {
        c.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(u, c.contentResolver.getType(u) ?: t.mime.ifEmpty { "*/*" })
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

fun openDownloads(c: Context) {
    runCatching { c.startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
