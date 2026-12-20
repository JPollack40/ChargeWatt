package com.serena.chargewatt

import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock

/**
 * Foreground service that stays running (Android no longer lets apps wake up on
 * "power connected" by themselves). It polls quickly while charging and slowly otherwise.
 */
class ChargeMonitorService : Service() {

    companion object {
        private const val CHARGING_MS = 2_000L
        // Backstop only: plug-in is normally caught at once by the BATTERY_CHANGED receiver.
        // This poll covers the rare case where Samsung holds that broadcast back, at the cost
        // of up to 30 s delay then.
        private const val IDLE_MS = 30_000L
        private const val SMOOTHING = 5 // samples averaged (~10 s)

        /** True while the service is alive in this process (checked by [Watchdog]). */
        @Volatile var running = false
            private set

        fun start(c: Context) = c.startForegroundService(Intent(c, ChargeMonitorService::class.java))
        fun stop(c: Context) = c.stopService(Intent(c, ChargeMonitorService::class.java))

        private const val ACTION_REFRESH = "com.serena.chargewatt.REFRESH"

        /** Redraws the notification now (after a setting changes or a charge is tagged). */
        fun refresh(c: Context) = c.sendBroadcast(Intent(ACTION_REFRESH).setPackage(c.packageName))
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var nm: NotificationManager
    private val recorder by lazy { Recorder(this) }
    private val window = ArrayDeque<Double>()
    private var peak = 0.0
    private var lastState: String? = null

    private val loop = object : Runnable {
        override fun run() {
            handler.postDelayed(this, tick())
        }
    }

    private var lastPlugged = -1

    // Plug/unplug: react immediately instead of waiting for the idle poll. BATTERY_CHANGED
    // arrives the moment the charger is detected; it also fires every level change, so only
    // a change in plugged state re-runs the loop early.
    private val powerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == ACTION_REFRESH) {
                lastState = null
            } else if (intent.action == Intent.ACTION_BATTERY_CHANGED) {
                val plugged = intent.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0)
                if (plugged == lastPlugged) return
                lastPlugged = plugged
            }
            handler.removeCallbacks(loop)
            handler.post(loop)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        Watchdog.schedule(this)
        nm = getSystemService(NotificationManager::class.java)
        Notifs.createChannels(this)
        nm.cancel(Notifs.ID_CHARGING) // left over if the service was killed while charging
        foreground(Notifs.ID, Notifs.idle(this, BatteryReader.read(this)))
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(ACTION_REFRESH) // own app only: the receiver is not exported
        }
        // The flags overload exists since API 26; older versions ignore the NOT_EXPORTED bit, and
        // since 33 it keeps other apps from sending REFRESH.
        @Suppress("InlinedApi")
        registerReceiver(powerReceiver, f, RECEIVER_NOT_EXPORTED)
        handler.post(loop)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        running = false
        handler.removeCallbacksAndMessages(null)
        recorder.notCharging()
        recorder.close()
        runCatching { unregisterReceiver(powerReceiver) }
        super.onDestroy()
    }

    /** Makes [n] the foreground service's notification (it must always have one). */
    private fun foreground(id: Int, n: android.app.Notification) {
        if (Build.VERSION.SDK_INT >= 34) startForeground(id, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(id, n)
    }

    /** Updates the notification; returns ms until the next update. */
    private fun tick(): Long {
        val r = BatteryReader.read(this) ?: return IDLE_MS

        if (!r.charging) {
            window.clear()
            shownW = null
            recorder.notCharging()
            peak = 0.0
            val state = "idle:${r.plugged}:${r.status}:${r.level}"
            if (state != lastState) {
                val idle = Notifs.idle(this, r)
                if (chargingShown) {
                    // The charging notification (and its Live Update chip / Now Bar card) is removed,
                    // not turned into the waiting one: Samsung treats an update in place as the
                    // same live item and keeps showing it.
                    foreground(Notifs.ID, idle)
                    nm.cancel(Notifs.ID_CHARGING)
                    chargingShown = false
                } else {
                    nm.notify(Notifs.ID, idle)
                }
                lastState = state
            }
            return IDLE_MS
        }

        r.watts?.let {
            window.addLast(it)
            while (window.size > SMOOTHING) window.removeFirst()
        }
        val avg = if (window.isEmpty()) null else window.average()
        if (avg != null && avg > peak) peak = avg
        avg?.let { recorder.charging(r, it) }

        // A Live Update is only reposted when what it shows changes, so the status chip doesn't
        // flicker. The plain notification keeps the 1.0 behaviour: a fresh reading every 2 s.
        val promote = Build.VERSION.SDK_INT >= 36 && Prefs.liveUpdate(this)
        val charge = CurrentCharge.snapshot()
        // The Live Update holds its wattage until the average moves HOLD_W away from it, and
        // wattage or battery-% changes are shown at most every MIN_LIVE_MS. Tier and charger
        // changes show at once. (Seen on the Fold 8: without this Samsung re-added the chip every
        // 2 s near the end of a charge, when the current pulses.)
        val held = shownW
        val shown = when {
            avg == null -> null
            held == null || kotlin.math.abs(avg - held) >= HOLD_W -> avg.also { shownW = it }
            else -> held
        }
        val now = SystemClock.elapsedRealtime()
        val post = if (promote) {
            val major = "live:${shown?.let { Tier.of(it) }}:${charge.key}"
            val minor = "${Notifs.chipText(shown)}:${r.level}"
            val state = "$major|$minor"
            val changed = state != lastState
            val majorChanged = lastState?.substringBefore('|') != major
            (changed && (majorChanged || now - lastLivePost >= MIN_LIVE_MS)).also { if (it) lastState = state }
        } else {
            lastState = "plain"
            true // repost every tick
        }
        if (post) {
            val n = Notifs.charging(this, r, if (promote) shown else avg, peak, promote, charge)
            if (!chargingShown) {
                foreground(Notifs.ID_CHARGING, n)
                nm.cancel(Notifs.ID) // the waiting notification, no longer the service's
                chargingShown = true
            } else {
                nm.notify(Notifs.ID_CHARGING, n)
            }
            lastLivePost = now
            if (promote) logPromotion(n)
        }
        return CHARGING_MS
    }

    /** True while the charging notification (not the waiting one) is up. */
    private var chargingShown = false
    private var lastLivePost = 0L
    private val MIN_LIVE_MS = 10_000L
    /** Wattage the Live Update currently shows (see tick). */
    private var shownW: Double? = null
    private val HOLD_W = 0.75

    private var lastPromotable: Boolean? = null

    /** Logs whether Android considers the notification eligible, when that changes. */
    private fun logPromotion(n: android.app.Notification) {
        if (Build.VERSION.SDK_INT < 36) return
        val ok = n.hasPromotableCharacteristics()
        if (ok == lastPromotable) return
        lastPromotable = ok
        android.util.Log.i("ChargeWatt", "live update: promotable=$ok, allowed=${nm.canPostPromotedNotifications()}")
    }
}
