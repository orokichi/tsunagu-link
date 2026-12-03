@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.orokichi.tsunagu

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.MediaStore
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.min

/**
 * ジェスチャーで送信: a swipe up from the bottom with four fingers, in a photo or
 * file viewer, sends the file that is open to the PC.
 *
 * Why not the platform's multi-finger gestures: AccessibilityServiceInfo's
 * FLAG_REQUEST_MULTI_FINGER_GESTURES (GESTURE_4_FINGER_SWIPE_UP) only works with
 * FLAG_REQUEST_TOUCH_EXPLORATION_MODE, which turns every one-finger touch into
 * "explore by touch" (TalkBack style) — normal phone use breaks. The pass-through
 * regions (setTouchExplorationPassthroughRegion / setGestureDetectionPassthroughRegion)
 * do not help: a touch that starts inside one is delegated straight to the app
 * and gesture detection is off for that whole touch, so a full-screen
 * pass-through would keep touch normal but never see the 4-finger swipe.
 *
 * So this service never requests touch exploration. Instead, only while a
 * supported viewer app is in front and the phone is unlocked, it places a thin,
 * invisible accessibility overlay strip just above the navigation bar:
 *  - 3+ fingers landing on the strip (the 4-finger swipe; one finger often lands
 *    outside the strip) start the send gesture: a card of the file follows the
 *    fingers upward on a rubber band, a release past the threshold flies it off
 *    the top (haptics + a progress chip), a release below springs it back;
 *  - anything else that touched the strip (a tap, a scroll, a pinch) is replayed
 *    to the app underneath with dispatchGesture() the moment the fingers lift,
 *    with the strip made untouchable meanwhile. Touches anywhere else on the
 *    screen never reach this service at all.
 *
 * The open file is found from the viewer's accessibility tree (a file name in
 * a title / description, then MediaStore by DISPLAY_NAME, newest first). When no
 * name is visible (Google Photos rarely shows one), the screen is captured with
 * takeScreenshot() and sent as a PNG labelled スクリーンショット.
 *
 * Privacy: the service only reads which app is in front from window events;
 * window content is read only at the moment the gesture starts, only in the
 * apps listed in [GestureSend.VIEWERS], and nothing is logged or kept. It has
 * no remote-control features (phone remote / mirroring was removed in v1.7.0).
 */
object GestureSend {
    private const val PREFS = "tsunagu_gesture"

    /** Viewer apps the gesture works in (package → name shown in the app). */
    val VIEWERS: Map<String, String> = linkedMapOf(
        "com.google.android.apps.photos" to "Google フォト",
        "com.google.android.apps.photosgo" to "Google ギャラリー",
        "com.google.android.apps.nbu.files" to "Files by Google",
        "com.google.android.documentsui" to "ファイル",
        "com.android.documentsui" to "ファイル",
        "com.sec.android.gallery3d" to "Galaxy ギャラリー",
        "com.sec.android.app.myfiles" to "Galaxy マイファイル",
        "com.android.gallery3d" to "ギャラリー",
        "com.miui.gallery" to "Xiaomi ギャラリー",
        "com.mi.android.globalFileexplorer" to "Xiaomi ファイルマネージャー",
        "com.android.fileexplorer" to "ファイルマネージャー",
        "com.coloros.gallery3d" to "OPPO / OnePlus フォト",
        "com.oneplus.gallery" to "OnePlus ギャラリー",
        "com.coloros.filemanager" to "OPPO / OnePlus ファイル",
        "com.sonyericsson.album" to "Sony アルバム",
    )

    /** The names shown in the app (duplicates such as two 「ファイル」 packages folded). */
    fun viewerNames(): String = VIEWERS.values.distinct().joinToString("・")

    private fun p(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun enabled(c: Context): Boolean = p(c).getBoolean("on", true)
    fun setEnabled(c: Context, on: Boolean) {
        p(c).edit().putBoolean("on", on).apply()
        GestureService.instance?.refresh()
    }

    /** The accessibility permission is granted (the service is switched on in system settings). */
    fun serviceOn(c: Context): Boolean {
        val me = ComponentName(c, GestureService::class.java)
        val list = Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return list.split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    /** Opens the accessibility settings (this service's page when the system lets us). */
    fun openSettings(c: Context) {
        val detail = Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS")
            .putExtra(Intent.EXTRA_COMPONENT_NAME, ComponentName(c, GestureService::class.java).flattenToString())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { c.startActivity(detail) }.isSuccess) return
        runCatching { c.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}

/** What the gesture overlay shows (driven by [GestureService]). */
object GestureUi {
    /** The file to send: a MediaStore item, or a captured screen saved as PNG. */
    data class Target(val name: String, val mime: String, val uri: Uri?, val file: File?, val thumb: Bitmap?, val screenshot: Boolean)

    /** "idle" | "drag" | "send" | "cancel" | "toast" */
    val phase = MutableStateFlow("idle")
    /** How far the fingers moved up since the gesture started, px. */
    val drag = MutableStateFlow(0f)
    /** Distance (px) past which a release sends. */
    val threshold = MutableStateFlow(1f)
    val target = MutableStateFlow<Target?>(null)
    val message = MutableStateFlow("")
    /** When the send started (to find its transfer for the progress chip). */
    @Volatile var sentAt = 0L
}

class GestureService : AccessibilityService() {

    companion object {
        @Volatile var instance: GestureService? = null
        /** Height of the touch strip above the navigation bar. */
        private const val ZONE_DP = 72
        /** Fingers on the strip that start the send gesture. */
        private const val MIN_FINGERS = 3
        /** All those fingers must land within this time of the first one. */
        private const val LAND_WINDOW_MS = 450L
        private val FILE_RE = Regex(
            """([^\\/:*?"<>|\r\n\t「」『』()（）]{1,120}?\.(?:jpe?g|png|gif|webp|heic|heif|avif|bmp|dng|mp4|mov|mkv|webm|3gp|m4v|pdf|txt|md|csv|docx?|xlsx?|pptx?|zip|apk|mp3|m4a|wav|flac|ogg|opus))(?![A-Za-z0-9])""",
            RegexOption.IGNORE_CASE,
        )
    }

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + kotlinx.coroutines.CoroutineExceptionHandler { _, _ -> })
    private var wm: WindowManager? = null
    /** The app in front (package name only). */
    private var front = ""
    private var zone: ZoneView? = null
    private var zoneLp: WindowManager.LayoutParams? = null
    private var overlay: ComposeView? = null
    private var overlayOwner: OverlayOwner? = null
    private var resolveJob: Job? = null
    /** The fingers went up past the threshold before the file was known: send once it is. */
    private var sendWhenReady = false
    /** The gesture started but cannot send (not connected / file unknown): ignore its moves. */
    private var dead = false
    private var past = false

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { main.post { refresh() } }
    }
    private val restoreTouch = Runnable { setZoneTouchable(true) }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        wm = getSystemService(WindowManager::class.java)
        runCatching {
            val f = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            }
            ContextCompat.registerReceiver(this, screen, f, ContextCompat.RECEIVER_NOT_EXPORTED)
        }
        front = currentPackage() ?: ""
        refresh()
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (e == null) return
        if (e.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && e.eventType != AccessibilityEvent.TYPE_WINDOWS_CHANGED) return
        // The focused window's app; our own overlays never take focus.
        val pkg = currentPackage() ?: e.packageName?.toString() ?: return
        if (pkg == packageName) return
        if (pkg != front) { front = pkg; refresh() }
    }

    override fun onInterrupt() {}

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Rotation moves the navigation bar: rebuild the strip for the new insets.
        if (zone != null && !(zone?.tracking ?: false)) { hideZone(); refresh() }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        shutdown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        shutdown()
        super.onDestroy()
    }

    private fun shutdown() {
        if (instance === this) instance = null
        runCatching { unregisterReceiver(screen) }
        main.removeCallbacksAndMessages(null)
        hideZone()
        hideOverlay()
        scope.cancel()
    }

    private fun currentPackage(): String? = runCatching { rootInActiveWindow?.packageName?.toString() }.getOrNull()

    private fun unlocked(): Boolean {
        val km = getSystemService(KeyguardManager::class.java) ?: return false
        val pm = getSystemService(PowerManager::class.java) ?: return false
        return pm.isInteractive && !km.isKeyguardLocked && !km.isDeviceLocked
    }

    /** Show the strip only in a supported viewer, unlocked, with the feature on and a PC paired. */
    fun refresh() {
        main.post {
            val on = GestureSend.enabled(this) && Prefs.paired(this) && front in GestureSend.VIEWERS && unlocked()
            if (on) showZone() else if (zone?.tracking != true) hideZone()
        }
    }

    // ---------------- The strip ----------------

    private fun showZone() {
        if (zone != null) return
        val w = wm ?: return
        val d = resources.displayMetrics.density
        val nav = runCatching {
            w.currentWindowMetrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars()).bottom
        }.getOrDefault(0)
        val v = ZoneView(this)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            (ZONE_DP * d).toInt(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.START
            // Place it ourselves just above the navigation bar (never over the
            // system's home / back gesture area).
            fitInsetsTypes = 0
            y = nav
            title = "QuickLinkGestureZone"
        }
        if (runCatching { w.addView(v, lp) }.isSuccess) { zone = v; zoneLp = lp }
    }

    private fun hideZone() {
        val v = zone ?: return
        main.removeCallbacks(restoreTouch)
        runCatching { wm?.removeView(v) }
        zone = null; zoneLp = null
    }

    private fun setZoneTouchable(t: Boolean) {
        val v = zone ?: return
        val lp = zoneLp ?: return
        val f = if (t) lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv() else lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        if (f == lp.flags) return
        lp.flags = f
        runCatching { wm?.updateViewLayout(v, lp) }
    }

    /** One finger's touch on the strip, in screen coordinates (for the replay). */
    private class Stroke(val down: Long) {
        val xs = ArrayList<Float>(); val ys = ArrayList<Float>()
        var up: Long = -1
        fun add(x: Float, y: Float) {
            val n = xs.size
            if (n > 0 && kotlin.math.abs(xs[n - 1] - x) < 1f && kotlin.math.abs(ys[n - 1] - y) < 1f) return
            xs.add(x); ys.add(y)
        }
    }

    /** Hands a touch that was not the send gesture to the app under the strip. */
    private fun replay(strokes: List<Stroke>) {
        val usable = strokes.filter { it.xs.isNotEmpty() }
        if (usable.isEmpty()) return
        val t0 = usable.minOf { it.down }
        val end = usable.maxOf { if (it.up >= 0) it.up else it.down + 1 }
        val maxDur = GestureDescription.getMaxGestureDuration()
        val b = GestureDescription.Builder()
        var n = 0
        for (s in usable.take(GestureDescription.getMaxStrokeCount())) {
            val path = Path()
            path.moveTo(max(0f, s.xs[0]), max(0f, s.ys[0]))
            for (i in 1 until s.xs.size) path.lineTo(max(0f, s.xs[i]), max(0f, s.ys[i]))
            val start = (s.down - t0).coerceIn(0L, maxDur - 1)
            val up = if (s.up >= 0) s.up else end
            val dur = (up - s.down).coerceIn(1L, maxDur - start)
            if (runCatching { b.addStroke(GestureDescription.StrokeDescription(path, start, dur)) }.isSuccess) n++
        }
        if (n == 0) return
        val gesture = runCatching { b.build() }.getOrNull() ?: return
        // Let the touches fall through the strip while they are replayed.
        setZoneTouchable(false)
        main.removeCallbacks(restoreTouch)
        main.postDelayed(restoreTouch, (end - t0).coerceAtMost(maxDur) + 1500)
        main.postDelayed({
            val cb = object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(g: GestureDescription?) { main.removeCallbacks(restoreTouch); main.postDelayed(restoreTouch, 40) }
                override fun onCancelled(g: GestureDescription?) { main.removeCallbacks(restoreTouch); main.postDelayed(restoreTouch, 40) }
            }
            val ok = runCatching { dispatchGesture(gesture, cb, main) }.getOrDefault(false)
            if (!ok) { main.removeCallbacks(restoreTouch); setZoneTouchable(true) }
        }, 48)
    }

    /** The invisible strip: counts fingers, tracks the swipe, replays everything else. */
    @SuppressLint("ViewConstructor", "ClickableViewAccessibility")
    private inner class ZoneView(c: Context) : View(c) {
        var tracking = false
        private var gesture = false
        private var t0 = 0L
        private val live = HashMap<Int, Stroke>()
        private val done = ArrayList<Stroke>()
        private val startY = HashMap<Int, Float>()
        private var lastDrag = 0f
        private var lastT = 0L
        private var velocity = 0f

        init { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }

        private fun reset() {
            tracking = false; gesture = false
            live.clear(); done.clear(); startY.clear()
            lastDrag = 0f; velocity = 0f
        }

        private fun record(ev: MotionEvent) {
            for (i in 0 until ev.pointerCount) live[ev.getPointerId(i)]?.add(ev.getRawX(i), ev.getRawY(i))
        }

        private fun dragOf(ev: MotionEvent, skip: Int = -1): Float {
            var sum = 0f; var n = 0
            for (i in 0 until ev.pointerCount) {
                if (i == skip) continue
                val id = ev.getPointerId(i)
                val y0 = startY.getOrPut(id) { ev.getRawY(i) }
                sum += y0 - ev.getRawY(i); n++
            }
            return if (n == 0) lastDrag else sum / n
        }

        private fun track(d: Float, t: Long) {
            val dt = (t - lastT).coerceAtLeast(1L)
            val v = (d - lastDrag) * 1000f / dt
            velocity = velocity * 0.6f + v * 0.4f
            lastDrag = d; lastT = t
        }

        override fun onTouchEvent(ev: MotionEvent): Boolean {
            val now = ev.eventTime
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    reset()
                    tracking = true
                    t0 = now
                    val id = ev.getPointerId(0)
                    live[id] = Stroke(now).also { it.add(ev.getRawX(0), ev.getRawY(0)) }
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    val i = ev.actionIndex
                    live[ev.getPointerId(i)] = Stroke(now).also { it.add(ev.getRawX(i), ev.getRawY(i)) }
                    if (!gesture && ev.pointerCount >= MIN_FINGERS && now - t0 <= LAND_WINDOW_MS) {
                        gesture = true
                        startY.clear()
                        for (k in 0 until ev.pointerCount) startY[ev.getPointerId(k)] = ev.getRawY(k)
                        lastDrag = 0f; lastT = now; velocity = 0f
                        onGestureStart()
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    record(ev)
                    if (gesture) {
                        val d = dragOf(ev)
                        track(d, now)
                        onGestureDrag(d)
                    }
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    val i = ev.actionIndex
                    val id = ev.getPointerId(i)
                    live.remove(id)?.let { s -> s.add(ev.getRawX(i), ev.getRawY(i)); s.up = now; done.add(s) }
                    if (gesture) {
                        startY.remove(id)
                        // Keep the card where it is: re-anchor the remaining fingers.
                        val d = dragOf(ev, skip = i)
                        if (d != lastDrag) {
                            val shift = lastDrag - d
                            for (k in 0 until ev.pointerCount) {
                                if (k == i) continue
                                val pid = ev.getPointerId(k)
                                startY[pid] = (startY[pid] ?: ev.getRawY(k)) + shift
                            }
                        }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    val id = ev.getPointerId(0)
                    live.remove(id)?.let { s -> s.add(ev.getRawX(0), ev.getRawY(0)); s.up = now; done.add(s) }
                    if (gesture) onGestureRelease(lastDrag, velocity)
                    else replay(done.toList())
                    reset()
                    refresh()
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (gesture) onGestureRelease(0f, 0f)
                    reset()
                    refresh()
                }
            }
            return true
        }
    }

    // ---------------- The send gesture ----------------

    private fun onGestureStart() {
        sendWhenReady = false; past = false; dead = false
        resolveJob?.cancel()
        if (!unlocked()) { dead = true; return }
        Haptics.grab(this)
        val h = resources.displayMetrics.heightPixels.toFloat()
        GestureUi.threshold.value = h * 0.18f
        GestureUi.drag.value = 0f
        GestureUi.target.value = null
        val svc = LinkService.instance
        if (svc == null || !svc.connected()) {
            dead = true
            toast("PC と接続されていません")
            return
        }
        val pkg = front
        resolveJob = scope.launch {
            val found = withContext(Dispatchers.IO) { runCatching { fromWindow(pkg) }.getOrNull() }
                ?: withTimeoutOrNull(2500) { fromScreenshot() }
            if (found == null) {
                dead = true
                toast("開いているファイルを特定できませんでした")
                return@launch
            }
            GestureUi.target.value = found
            GestureUi.phase.value = if (sendWhenReady) "send" else "drag"
            showOverlay()
            if (sendWhenReady) send(found)
        }
    }

    private fun onGestureDrag(d: Float) {
        if (dead) return
        GestureUi.drag.value = d
        val over = d >= GestureUi.threshold.value
        if (over && !past) Haptics.threshold(this)
        past = over
    }

    private fun onGestureRelease(d: Float, velocity: Float) {
        if (dead) return
        val thr = GestureUi.threshold.value
        val go = d >= thr || (velocity > 1400f && d > thr * 0.35f)
        GestureUi.drag.value = d
        val t = GestureUi.target.value
        if (t == null) {
            // Still finding the file: send as soon as it is known, or drop it.
            if (go) sendWhenReady = true else { resolveJob?.cancel(); hideOverlay() }
            return
        }
        if (go) {
            GestureUi.phase.value = "send"
            send(t)
        } else {
            Haptics.cancel(this)
            GestureUi.phase.value = "cancel"
        }
    }

    private fun send(t: GestureUi.Target) {
        Haptics.launch(this)
        GestureUi.sentAt = System.currentTimeMillis()
        val svc = LinkService.instance
        if (svc == null || !svc.connected()) { toast("PC と接続されていません"); return }
        scope.launch {
            when {
                t.uri != null -> svc.sendUri(t.uri, "gesture")
                t.file != null -> svc.sendFile(t.file, "gesture", t.mime)
            }
        }
    }

    private fun toast(text: String) {
        GestureUi.message.value = text
        GestureUi.phase.value = "toast"
        showOverlay()
    }

    // ---------------- Which file is open ----------------

    /** A file name visible in the viewer (title, description, details) → MediaStore. */
    private fun fromWindow(pkg: String): GestureUi.Target? {
        if (pkg !in GestureSend.VIEWERS) return null
        val root = rootInActiveWindow ?: return null
        if (root.packageName?.toString() != pkg) return null
        val texts = ArrayList<String>()
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.addLast(root)
        var seen = 0
        while (stack.isNotEmpty() && seen < 800) {
            val n = stack.removeFirst(); seen++
            n.text?.toString()?.let { if (it.length < 400) texts.add(it) }
            n.contentDescription?.toString()?.let { if (it.length < 400) texts.add(it) }
            for (i in 0 until n.childCount) n.getChild(i)?.let { stack.addLast(it) }
        }
        val names = LinkedHashSet<String>()
        for (t in texts) for (m in FILE_RE.findAll(t)) {
            val full = m.groupValues[1].trim().substringAfterLast('/')
            names.add(full)
            if (full.contains(' ')) names.add(full.substringAfterLast(' '))
            if (names.size >= 16) break
        }
        for (name in names) lookup(name)?.let { return it }
        return null
    }

    /** The newest MediaStore item with this display name (any external volume). */
    private fun lookup(name: String): GestureUi.Target? {
        val files = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        val proj = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.MIME_TYPE, MediaStore.Files.FileColumns.MEDIA_TYPE)
        val found = runCatching {
            contentResolver.query(files, proj, "${MediaStore.MediaColumns.DISPLAY_NAME} = ?", arrayOf(name), "${MediaStore.MediaColumns.DATE_MODIFIED} DESC")?.use { c ->
                if (!c.moveToFirst()) null
                else Triple(c.getLong(0), c.getString(2) ?: "application/octet-stream", c.getInt(3))
            }
        }.getOrNull() ?: return null
        val (id, mime, type) = found
        val base = when (type) {
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
            MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
            MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO -> MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
            else -> files
        }
        val uri = ContentUris.withAppendedId(base, id)
        val thumb = if (mime.startsWith("image/") || mime.startsWith("video/")) {
            runCatching { contentResolver.loadThumbnail(uri, android.util.Size(480, 480), null) }.getOrNull()
        } else null
        return GestureUi.Target(name, mime, uri, null, thumb, screenshot = false)
    }

    /** No file name on screen: capture what is shown and send it as a PNG. */
    private suspend fun fromScreenshot(): GestureUi.Target? {
        val shot: AccessibilityService.ScreenshotResult = suspendCancellableCoroutine<AccessibilityService.ScreenshotResult?> { cont ->
            val ok = runCatching {
                takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(r: AccessibilityService.ScreenshotResult) { if (cont.isActive) cont.resume(r) else runCatching { r.hardwareBuffer.close() } }
                    override fun onFailure(code: Int) { if (cont.isActive) cont.resume(null) }
                })
            }.isSuccess
            if (!ok && cont.isActive) cont.resume(null)
        } ?: return null
        val insets = runCatching {
            wm?.currentWindowMetrics?.windowInsets?.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars())
        }.getOrNull()
        return withContext(Dispatchers.IO) {
            val buf = shot.hardwareBuffer
            val full = runCatching {
                Bitmap.wrapHardwareBuffer(buf, shot.colorSpace)?.let { hw -> hw.copy(Bitmap.Config.ARGB_8888, false).also { hw.recycle() } }
            }.getOrNull()
            runCatching { buf.close() }
            if (full == null) return@withContext null
            // Leave the status and navigation bars out: just the picture on screen.
            val top = (insets?.top ?: 0).coerceIn(0, full.height / 4)
            val bottom = (insets?.bottom ?: 0).coerceIn(0, full.height / 4)
            val bmp = if (top + bottom > 0) runCatching { Bitmap.createBitmap(full, 0, top, full.width, full.height - top - bottom) }.getOrDefault(full) else full
            val dir = File(cacheDir, "gesture").apply { mkdirs() }
            dir.listFiles()?.forEach { f -> if (System.currentTimeMillis() - f.lastModified() > 10 * 60_000L) f.delete() }
            val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date())
            val file = File(dir, "スクリーンショット_$stamp.png")
            val saved = runCatching { file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } }.getOrDefault(false)
            if (!saved) return@withContext null
            val s = min(1f, 480f / max(bmp.width, bmp.height))
            val thumb = runCatching { Bitmap.createScaledBitmap(bmp, max(1, (bmp.width * s).toInt()), max(1, (bmp.height * s).toInt()), true) }.getOrNull()
            GestureUi.Target(file.name, "image/png", null, file, thumb, screenshot = true)
        }
    }

    // ---------------- The overlay (card, progress chip, toast) ----------------

    private fun showOverlay() {
        if (overlay != null) return
        val w = wm ?: return
        val o = OverlayOwner().also { it.start() }
        val v = ComposeView(this).apply {
            setViewTreeLifecycleOwner(o)
            setViewTreeSavedStateRegistryOwner(o)
            setViewTreeViewModelStoreOwner(o)
            setContent { TsunaguTheme { GestureOverlay(onDone = { hideOverlay() }) } }
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            fitInsetsTypes = 0
            title = "QuickLinkGestureCard"
        }
        if (runCatching { w.addView(v, lp) }.isSuccess) { overlay = v; overlayOwner = o } else o.destroy()
    }

    private fun hideOverlay() {
        main.post {
            val v = overlay
            if (v != null) runCatching { wm?.removeView(v) }
            overlayOwner?.destroy()
            overlay = null; overlayOwner = null
            GestureUi.phase.value = "idle"
            GestureUi.target.value = null
            GestureUi.drag.value = 0f
        }
    }
}

/** Rubber band: follows the fingers 1:1 at first, then ever more slowly. */
private fun rubber(d: Float, h: Float): Float {
    if (d <= 0f) return d * 0.25f
    val c = h * 0.55f
    return c * (1f - 1f / (d / c + 1f))
}

@Composable
private fun GestureOverlay(onDone: () -> Unit) {
    val phase by GestureUi.phase.collectAsState()
    val drag by GestureUi.drag.collectAsState()
    val thr by GestureUi.threshold.collectAsState()
    val target by GestureUi.target.collectAsState()
    val message by GestureUi.message.collectAsState()
    val transfers by LinkService.transfers.collectAsState()
    val cs = MaterialTheme.colorScheme
    val dragNow by rememberUpdatedState(drag)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val h = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val y = remember { Animatable(0f) }
        val fade = remember { Animatable(1f) }
        LaunchedEffect(phase) {
            when (phase) {
                "send" -> {
                    y.snapTo(rubber(dragNow, h))
                    // Fly off the top on an expressive spring, fading as it leaves.
                    launch { fade.animateTo(0f, spring(dampingRatio = 1f, stiffness = 120f)) }
                    y.animateTo(h * 1.1f, spring(dampingRatio = 0.85f, stiffness = 180f))
                }
                "cancel" -> {
                    y.snapTo(rubber(dragNow, h))
                    y.animateTo(0f, spring(dampingRatio = 0.5f, stiffness = 520f))
                    fade.animateTo(0f, spring(dampingRatio = 1f, stiffness = 900f))
                    onDone()
                }
                "toast" -> { delay(1900); onDone() }
            }
        }
        val lift = if (phase == "drag") rubber(drag, h) else y.value
        val progress = (lift / rubber(thr, h).coerceAtLeast(1f)).coerceIn(0f, 1.2f)

        // Scrim: deepens as the card rises.
        if (phase == "drag" || phase == "cancel" || phase == "send") {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = (0.28f * min(1f, progress)) * fade.value)))
        }

        val t = target
        if (t != null && (phase == "drag" || phase == "cancel" || phase == "send")) {
            Column(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 140.dp)
                    .graphicsLayer {
                        translationY = -lift
                        val s = 0.9f + 0.1f * min(1f, progress)
                        scaleX = s; scaleY = s
                        rotationZ = (1f - min(1f, progress)) * -3f
                        alpha = fade.value
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                val ready = progress >= 1f
                Row(
                    Modifier.clip(RoundedCornerShape(20.dp)).background(if (ready) cs.primary else cs.surfaceContainerHighest)
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    QuickShareMark(18.dp, tint = if (ready) cs.onPrimary else cs.primary)
                    Text(if (ready) "離すと PC に送信" else "上にスワイプして PC に送る", style = MaterialTheme.typography.labelLarge,
                        color = if (ready) cs.onPrimary else cs.onSurface)
                }
                Column(
                    Modifier.width(232.dp).shadow(16.dp, RoundedCornerShape(32.dp)).clip(RoundedCornerShape(32.dp))
                        .background(cs.surfaceContainerHigh).padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val bmp = t.thumb
                    if (bmp != null) {
                        val img = remember(bmp) { bmp.asImageBitmap() }
                        Image(img, null, contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxWidth().height(232.dp).clip(RoundedCornerShape(22.dp)))
                    } else {
                        Box(Modifier.fillMaxWidth().height(140.dp), contentAlignment = Alignment.Center) { FileTypeBadge(t.name, t.mime, 84.dp) }
                    }
                    Text(if (t.screenshot) "スクリーンショット" else t.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (t.screenshot) Text("ファイル名が見つからないため、表示中の画面を送ります", style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant, maxLines = 2)
                }
            }
        }

        // Progress chip once the card has left: the transfer this gesture started.
        if (phase == "send") {
            val mine = transfers.firstOrNull { !it.incoming && it.started >= GestureUi.sentAt - 200 }
            LaunchedEffect(mine?.state) {
                when (mine?.state) {
                    "done", "error" -> { delay(1700); onDone() }
                    null -> { delay(10_000); onDone() }
                }
            }
            AnimatedVisibility(fade.value < 0.6f, enter = fadeIn() + scaleIn(initialScale = 0.8f), exit = fadeOut() + scaleOut(),
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 56.dp)) {
                Column(
                    Modifier.widthIn(max = 360.dp).shadow(10.dp, RoundedCornerShape(24.dp)).clip(RoundedCornerShape(24.dp))
                        .background(cs.surfaceContainerHigh).padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        when (mine?.state) {
                            "done" -> Icon(Icons.Rounded.CheckCircle, null, tint = cs.primary)
                            "error" -> Icon(Icons.Rounded.Error, null, tint = cs.error)
                            else -> QuickShareMark(24.dp, tonal = true)
                        }
                        Text(
                            when (mine?.state) {
                                "done" -> "PC に送信しました"
                                "error" -> "送信できませんでした"
                                else -> "PC に送信中…"
                            },
                            style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
                        )
                    }
                    target?.let { Text(if (it.screenshot) "スクリーンショット" else it.name, style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    val m = mine
                    if (m != null && m.state == "active") LinearWavyProgressIndicator(
                        progress = { if (m.size > 0) (m.done.toFloat() / m.size).coerceIn(0f, 1f) else 0f },
                        modifier = Modifier.width(240.dp),
                    )
                }
            }
        }

        if (phase == "toast") {
            Row(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 140.dp).shadow(10.dp, RoundedCornerShape(24.dp))
                    .clip(RoundedCornerShape(24.dp)).background(cs.inverseSurface).padding(horizontal = 18.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Rounded.Info, null, tint = cs.inverseOnSurface, modifier = Modifier.size(20.dp))
                Text(message, color = cs.inverseOnSurface, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
