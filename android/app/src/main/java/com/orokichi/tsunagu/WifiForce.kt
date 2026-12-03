package com.orokichi.tsunagu

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** 「Wi-Fi を強制」 as shown in the app and reported to the PC (`wifi_state`). */
data class WifiState(
    /** The setting is on. */
    val force: Boolean = false,
    /** The Wi-Fi radio is switched on. */
    val enabled: Boolean = false,
    /** Associated with a Wi-Fi network. */
    val connected: Boolean = false,
    /** This app's traffic is bound to that Wi-Fi network. */
    val bound: Boolean = false,
    /** That Wi-Fi network reaches the internet (validated). */
    val internet: Boolean = false,
    /** When the setting last changed (the newer side wins when PC and phone disagree). */
    val at: Long = 0,
)

/**
 * 「Wi-Fi を強制」: keep the link on Wi-Fi and on the direct LAN route.
 *
 * Since Android 10 an app may not switch Wi-Fi on (WifiManager.setWifiEnabled is
 * a no-op), so when the radio is off the system Wi-Fi panel
 * (Settings.Panel.ACTION_WIFI) is shown: directly while the app is in front, or
 * from a prompt drawn over other apps / a notification otherwise (background
 * activity starts are blocked; a tap on our own visible window is allowed).
 *
 * When Wi-Fi is on, a NetworkRequest for TRANSPORT_WIFI (without requiring
 * internet, so a LAN-only access point counts) keeps that network up even when
 * Android would rather use mobile data, and bindProcessToNetwork() pins every
 * socket of this process to it — the headless WebView's PeerJS / WebRTC sockets,
 * DNS, and Web Push included — so nothing leaks onto mobile data. The PC then
 * retries the direct LAN route at least every 10 s.
 */
object WifiForce {
    private const val PREFS = "tsunagu_wifi"
    const val NOTIF = 93
    private val _state = MutableStateFlow(WifiState())
    val state: StateFlow<WifiState> = _state
    /** Shown by the overlay: Wi-Fi is off and the user should switch it on. */
    private val _prompt = MutableStateFlow(false)
    val prompt: StateFlow<Boolean> = _prompt
    @Volatile var network: Network? = null
        private set
    private var callback: ConnectivityManager.NetworkCallback? = null
    private var receiver: BroadcastReceiver? = null

    private fun p(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun enabled(c: Context): Boolean = p(c).getBoolean("force", false)
    fun changedAt(c: Context): Long = p(c).getLong("at", 0L)

    /** Follow the saved setting (the link service starts). */
    fun init(c: Context) = apply(c.applicationContext, openPanelIfOff = false)

    /** The link service stops: release the request and the binding, keep the setting. */
    @Synchronized
    fun stop(c: Context) {
        val app = c.applicationContext
        val cm = app.getSystemService(ConnectivityManager::class.java)
        callback?.let { cb -> runCatching { cm?.unregisterNetworkCallback(cb) } }
        callback = null
        if (network != null) { network = null; runCatching { cm?.bindProcessToNetwork(null) } }
        receiver?.let { r -> runCatching { app.unregisterReceiver(r) } }
        receiver = null
    }

    /** The user (here or on the PC) turned the setting on or off. */
    fun set(c: Context, on: Boolean, at: Long = System.currentTimeMillis()) {
        p(c).edit().putBoolean("force", on).putLong("at", at).apply()
        apply(c.applicationContext, openPanelIfOff = on)
    }

    /** The PC's setting, sent on connect: the newer change wins. */
    fun merge(c: Context, on: Boolean, at: Long) {
        if (at <= changedAt(c)) return
        if (on == enabled(c)) { p(c).edit().putLong("at", at).apply(); refresh(c.applicationContext); return }
        set(c, on, at)
    }

    @Synchronized
    private fun apply(c: Context, openPanelIfOff: Boolean) {
        val cm = c.getSystemService(ConnectivityManager::class.java) ?: return
        if (enabled(c)) {
            if (receiver == null) {
                val r = object : BroadcastReceiver() {
                    override fun onReceive(ctx: Context, i: Intent) = refresh(ctx.applicationContext)
                }
                val ok = runCatching {
                    ContextCompat.registerReceiver(c, r, IntentFilter(WifiManager.WIFI_STATE_CHANGED_ACTION), ContextCompat.RECEIVER_NOT_EXPORTED)
                }.isSuccess
                if (ok) receiver = r
            }
            if (callback == null) {
                val cb = object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(n: Network) {
                        network = n
                        runCatching { cm.bindProcessToNetwork(n) }
                        refresh(c)
                        LinkService.instance?.onWifiForced()
                    }
                    override fun onCapabilitiesChanged(n: Network, caps: NetworkCapabilities) {
                        if (n == network) refresh(c)
                    }
                    override fun onLost(n: Network) {
                        if (n != network) return
                        network = null
                        runCatching { cm.bindProcessToNetwork(null) }
                        refresh(c)
                        LinkService.instance?.onWifiForced()
                    }
                }
                val req = NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build()
                if (runCatching { cm.requestNetwork(req, cb) }.isSuccess) callback = cb
            }
            if (openPanelIfOff && !wifiOn(c)) openPanel(c)
        } else {
            callback?.let { cb -> runCatching { cm.unregisterNetworkCallback(cb) } }
            callback = null
            if (network != null) {
                network = null
                runCatching { cm.bindProcessToNetwork(null) }
                LinkService.instance?.onWifiForced()
            }
            receiver?.let { r -> runCatching { c.unregisterReceiver(r) } }
            receiver = null
            _prompt.value = false
            c.getSystemService(NotificationManager::class.java)?.cancel(NOTIF)
        }
        refresh(c)
    }

    fun wifiOn(c: Context): Boolean =
        runCatching { c.applicationContext.getSystemService(WifiManager::class.java)?.isWifiEnabled == true }.getOrDefault(false)

    /** Re-read the radio / network state and tell the app and the PC when it changed. */
    fun refresh(c: Context) {
        val cm = c.getSystemService(ConnectivityManager::class.java)
        val n = network
        val boundCaps = n?.let { runCatching { cm?.getNetworkCapabilities(it) }.getOrNull() }
        val activeCaps = runCatching { cm?.let { m -> m.getNetworkCapabilities(m.activeNetwork) } }.getOrNull()
        val activeWifi = activeCaps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val on = wifiOn(c)
        val st = WifiState(
            force = enabled(c),
            enabled = on,
            connected = n != null || activeWifi,
            bound = n != null,
            internet = (boundCaps ?: activeCaps?.takeIf { activeWifi })?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true,
            at = changedAt(c),
        )
        if (on && _prompt.value) _prompt.value = false
        if (on) c.getSystemService(NotificationManager::class.java)?.cancel(NOTIF)
        val prev = _state.value
        _state.value = st
        if (st != prev) LinkService.instance?.sendWifiState()
    }

    fun panelIntent(): Intent = Intent(Settings.Panel.ACTION_WIFI).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /**
     * Show the system Wi-Fi panel. In front: directly. In the background (asked by
     * the PC): a prompt over other apps whose button opens it (a tap on our own
     * visible window may start an activity), plus a notification that does the
     * same when drawing over other apps is not allowed.
     */
    fun openPanel(c: Context) {
        val app = c.applicationContext
        if (LinkService.appVisible && runCatching { c.startActivity(panelIntent()) }.isSuccess) return
        if (Settings.canDrawOverlays(app)) {
            _prompt.value = true
            TransferOverlay.show(app)
        }
        val pi = PendingIntent.getActivity(app, NOTIF, panelIntent(), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        runCatching {
            app.getSystemService(NotificationManager::class.java)?.notify(NOTIF, Notification.Builder(app, App.CH_EVENT)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("Wi-Fi をオンにしてください")
                .setContentText("「Wi-Fi を強制」がオンです。タップすると Wi-Fi のパネルを開きます")
                .setContentIntent(pi).setAutoCancel(true).build())
        }
    }

    fun dismissPrompt() { _prompt.value = false }
}
