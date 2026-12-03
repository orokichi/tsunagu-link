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

/** 「Wi-Fi を優先」 (formerly 「Wi-Fi を強制」) as shown in the app and reported to the PC (`wifi_state`). */
data class WifiState(
    /** The setting is on (the standard since v1.9). */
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
 * 「Wi-Fi を優先」: the standard connection method since v1.9 (formerly the
 * opt-in 「Wi-Fi を強制」). Keeps the link on Wi-Fi and on the direct LAN route,
 * and still falls back to the relay when the direct route is not possible.
 *
 * Binding rule (so the relay fallback keeps working): the process is bound to
 * the Wi-Fi network when that network reaches the internet (validated), or when
 * no other network does. A Wi-Fi without internet while mobile data is up is
 * not bound: the relay then runs over mobile data, and the direct LAN route
 * still works because WebRTC gathers candidates on every interface.
 *
 * The Wi-Fi panel is no longer opened on its own: only when the user turns the
 * setting on in the app, or asks for it from the PC.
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
    /** The network this process is bound to (null = Android's default network). */
    @Volatile var network: Network? = null
        private set
    /** The Wi-Fi network the request is holding (bound or not, see rebind). */
    @Volatile private var wifi: Network? = null
    private var callback: ConnectivityManager.NetworkCallback? = null
    private var receiver: BroadcastReceiver? = null

    private fun p(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    /** On unless the user turned it off (new keys: the v1.8 opt-in value does not carry over). */
    fun enabled(c: Context): Boolean = p(c).getBoolean("prefer", true)
    fun changedAt(c: Context): Long = p(c).getLong("prefer_at", 0L)

    /** Follow the saved setting (the link service starts). */
    fun init(c: Context) = apply(c.applicationContext, openPanelIfOff = false)

    /** The link service stops: release the request and the binding, keep the setting. */
    @Synchronized
    fun stop(c: Context) {
        val app = c.applicationContext
        val cm = app.getSystemService(ConnectivityManager::class.java)
        callback?.let { cb -> runCatching { cm?.unregisterNetworkCallback(cb) } }
        callback = null
        wifi = null
        if (network != null) { network = null; runCatching { cm?.bindProcessToNetwork(null) } }
        receiver?.let { r -> runCatching { app.unregisterReceiver(r) } }
        receiver = null
    }

    /** The user (here or on the PC) turned the setting on or off. */
    fun set(c: Context, on: Boolean, at: Long = System.currentTimeMillis(), fromUser: Boolean = false) {
        p(c).edit().putBoolean("prefer", on).putLong("prefer_at", at).apply()
        apply(c.applicationContext, openPanelIfOff = on && fromUser && LinkService.appVisible)
    }

    /** The PC's setting, sent on connect: the newer change wins. */
    fun merge(c: Context, on: Boolean, at: Long) {
        if (at <= changedAt(c)) return
        if (on == enabled(c)) { p(c).edit().putLong("prefer_at", at).apply(); refresh(c.applicationContext); return }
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
                        wifi = n
                        rebind(c, cm)
                    }
                    override fun onCapabilitiesChanged(n: Network, caps: NetworkCapabilities) {
                        if (n != wifi) return
                        // Validation can arrive (or go) after onAvailable: re-decide the binding.
                        if (!rebind(c, cm)) refresh(c)
                    }
                    override fun onLost(n: Network) {
                        if (n != wifi) return
                        wifi = null
                        if (!rebind(c, cm)) refresh(c)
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
            wifi = null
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

    /** Whether some network other than [n] reaches the internet (mobile data, usually). */
    private fun otherInternet(cm: ConnectivityManager, n: Network): Boolean = runCatching {
        @Suppress("DEPRECATION")
        cm.allNetworks.any { o ->
            o != n && cm.getNetworkCapabilities(o)?.let { caps ->
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
                    !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            } == true
        }
    }.getOrDefault(false)

    /**
     * Bind to the held Wi-Fi when it reaches the internet, or when nothing else
     * does; otherwise use the default network so the relay keeps working.
     * Returns true when the binding changed (and the link was told).
     */
    @Synchronized
    private fun rebind(c: Context, cm: ConnectivityManager): Boolean {
        val w = wifi
        val target = w?.takeIf { n ->
            val validated = runCatching { cm.getNetworkCapabilities(n)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true }.getOrDefault(false)
            validated || !otherInternet(cm, n)
        }
        if (target == network) return false
        network = target
        runCatching { cm.bindProcessToNetwork(target) }
        refresh(c)
        LinkService.instance?.onWifiForced()
        return true
    }

    /** Android's default network changed (e.g. mobile data came up or went away): re-decide the binding. */
    fun recheck(c: Context) {
        if (callback == null) return
        val cm = c.applicationContext.getSystemService(ConnectivityManager::class.java) ?: return
        rebind(c.applicationContext, cm)
    }

    fun wifiOn(c: Context): Boolean =
        runCatching { c.applicationContext.getSystemService(WifiManager::class.java)?.isWifiEnabled == true }.getOrDefault(false)

    /** Re-read the radio / network state and tell the app and the PC when it changed. */
    fun refresh(c: Context) {
        val cm = c.getSystemService(ConnectivityManager::class.java)
        val n = network
        val held = wifi
        val boundCaps = (n ?: held)?.let { runCatching { cm?.getNetworkCapabilities(it) }.getOrNull() }
        val activeCaps = runCatching { cm?.let { m -> m.getNetworkCapabilities(m.activeNetwork) } }.getOrNull()
        val activeWifi = activeCaps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val on = wifiOn(c)
        val st = WifiState(
            force = enabled(c),
            enabled = on,
            connected = n != null || held != null || activeWifi,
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
                .setContentText("PC から Wi-Fi のパネルを開くよう依頼されました。タップすると開きます")
                .setContentIntent(pi).setAutoCancel(true).build())
        }
    }

    fun dismissPrompt() { _prompt.value = false }
}
