package com.orokichi.tsunagu

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibrationEffect.Composition.PRIMITIVE_CLICK
import android.os.VibrationEffect.Composition.PRIMITIVE_LOW_TICK
import android.os.VibrationEffect.Composition.PRIMITIVE_QUICK_RISE
import android.os.VibrationEffect.Composition.PRIMITIVE_THUD
import android.os.VibrationEffect.Composition.PRIMITIVE_TICK
import android.os.VibratorManager

/**
 * 自動検出 (auto-discovery).
 *
 * A browser cannot multicast, so the PC page and this app meet in PeerJS lobby
 * slots named after a hash of the public IP they share (see api/ip.js and the
 * `L` object in assets/bridge.html). What the lobby reports lands here:
 *  - a PC whose code this phone is paired with → it is simply dialed (auto reconnect);
 *  - any other PC → listed under 「近くの PC」;
 *  - a PC asking to pair (its user pressed 接続) → one tap to accept, from the
 *    app, the notification, or the overlay drawn over other apps.
 */
data class NearbyPc(val id: String, val name: String, val desc: String, val code: String, val seen: Long)

data class PairRequest(val id: String, val name: String, val desc: String, val code: String, val ticket: String, val time: Long = System.currentTimeMillis())

/** Notification buttons for a pairing request (「接続」/「拒否」). */
class PairReceiver : BroadcastReceiver() {
    companion object {
        const val ACCEPT = "com.orokichi.tsunagu.PAIR_ACCEPT"
        const val REJECT = "com.orokichi.tsunagu.PAIR_REJECT"
    }
    override fun onReceive(context: Context, intent: Intent) {
        val svc = LinkService.instance ?: return
        when (intent.action) {
            ACCEPT -> svc.acceptPair()
            REJECT -> svc.rejectPair()
        }
    }
}

/**
 * Transfer haptics, the same rhythm the PC page plays with navigator.vibrate:
 * a click when a transfer starts, a light tick for every file, a double click
 * when everything is done, a heavy click when something failed.
 */
object Haptics {
    @Volatile private var lastTick = 0L

    fun start(c: Context) = play(c, "start")
    fun file(c: Context) = play(c, "file")
    fun done(c: Context) = play(c, "done")
    fun error(c: Context) = play(c, "error")
    /** A received file card touching down (the drop-in animation's landing). */
    fun land(c: Context) = play(c, "land")
    /** ジェスチャーで送信: fingers down (grab), crossing the send threshold, release → fly off, spring back. */
    fun grab(c: Context) = play(c, "grab", touch = true)
    fun threshold(c: Context) = play(c, "threshold", touch = true)
    fun launch(c: Context) = play(c, "launch", touch = true)
    fun cancel(c: Context) = play(c, "cancel", touch = true)

    private fun play(c: Context, kind: String, touch: Boolean = false) {
        val now = SystemClock.uptimeMillis()
        if (kind == "file" && now - lastTick < 140) return
        lastTick = now
        runCatching {
            val v = c.getSystemService(VibratorManager::class.java)?.defaultVibrator ?: return
            if (!v.hasVibrator()) return
            val rich = v.areAllPrimitivesSupported(PRIMITIVE_CLICK, PRIMITIVE_TICK)
            val effect: VibrationEffect = when (kind) {
                "start" -> if (rich) VibrationEffect.startComposition()
                    .addPrimitive(PRIMITIVE_CLICK, 0.7f)
                    .addPrimitive(PRIMITIVE_TICK, 0.5f, 70)
                    .compose() else VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
                "file" -> if (rich) VibrationEffect.startComposition()
                    .addPrimitive(PRIMITIVE_TICK, 0.8f)
                    .compose() else VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
                "done" -> if (rich) VibrationEffect.startComposition()
                    .addPrimitive(PRIMITIVE_CLICK, 0.8f)
                    .addPrimitive(PRIMITIVE_CLICK, 1f, 90)
                    .compose() else VibrationEffect.createPredefined(VibrationEffect.EFFECT_DOUBLE_CLICK)
                "land" -> if (v.areAllPrimitivesSupported(PRIMITIVE_THUD)) VibrationEffect.startComposition()
                    .addPrimitive(PRIMITIVE_THUD, 0.55f)
                    .compose() else if (rich) VibrationEffect.startComposition()
                    .addPrimitive(PRIMITIVE_CLICK, 0.6f)
                    .compose() else VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
                "grab" -> if (rich) VibrationEffect.startComposition()
                    .addPrimitive(PRIMITIVE_TICK, 0.6f)
                    .compose() else VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
                "threshold" -> if (rich) VibrationEffect.startComposition()
                    .addPrimitive(PRIMITIVE_CLICK, 0.5f)
                    .compose() else VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
                "launch" -> if (v.areAllPrimitivesSupported(PRIMITIVE_QUICK_RISE, PRIMITIVE_CLICK)) VibrationEffect.startComposition()
                    .addPrimitive(PRIMITIVE_QUICK_RISE, 0.7f)
                    .addPrimitive(PRIMITIVE_CLICK, 1f, 40)
                    .compose() else if (rich) VibrationEffect.startComposition()
                    .addPrimitive(PRIMITIVE_CLICK, 1f)
                    .compose() else VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK)
                "cancel" -> if (v.areAllPrimitivesSupported(PRIMITIVE_LOW_TICK)) VibrationEffect.startComposition()
                    .addPrimitive(PRIMITIVE_LOW_TICK, 0.8f)
                    .compose() else VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
                else -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK)
            }
            if (Build.VERSION.SDK_INT >= 33) {
                val usage = if (touch || LinkService.appVisible) VibrationAttributes.USAGE_TOUCH else VibrationAttributes.USAGE_NOTIFICATION
                v.vibrate(effect, VibrationAttributes.createForUsage(usage))
            } else {
                v.vibrate(effect)
            }
        }
    }
}

/** File type of a transfer, for its icon (PDF, image, video, audio, documents…). */
fun fileKind(name: String, mime: String): String {
    val ext = name.substringAfterLast('.', "").lowercase()
    when (ext) {
        "pdf" -> return "pdf"
        "jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp", "svg", "avif", "dng" -> return "image"
        "mp4", "mov", "mkv", "webm", "avi", "m4v", "3gp" -> return "video"
        "mp3", "m4a", "aac", "wav", "flac", "ogg", "opus", "mid" -> return "audio"
        "doc", "docx", "odt", "rtf", "pages" -> return "doc"
        "xls", "xlsx", "ods", "csv", "tsv", "numbers" -> return "sheet"
        "ppt", "pptx", "odp", "key" -> return "slide"
        "zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz" -> return "zip"
        "apk", "apks", "xapk", "aab" -> return "apk"
        "js", "ts", "tsx", "jsx", "py", "kt", "java", "c", "cpp", "h", "rs", "go", "html", "css", "json", "xml", "sh", "yml", "yaml" -> return "code"
        "txt", "md", "log" -> return "text"
    }
    val m = mime.lowercase()
    return when {
        m == "application/pdf" -> "pdf"
        m.startsWith("image/") -> "image"
        m.startsWith("video/") -> "video"
        m.startsWith("audio/") -> "audio"
        m.contains("zip") || m.contains("compressed") || m.contains("tar") -> "zip"
        m.contains("android.package") -> "apk"
        m.contains("spreadsheet") || m.contains("excel") || m == "text/csv" -> "sheet"
        m.contains("presentation") || m.contains("powerpoint") -> "slide"
        m.contains("word") || m.contains("opendocument.text") -> "doc"
        m.startsWith("text/") -> "text"
        else -> "file"
    }
}
