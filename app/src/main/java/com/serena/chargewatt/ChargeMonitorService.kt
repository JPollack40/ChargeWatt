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
            if (intent.action == Intent.ACTION_BATTERY_CHANGED) {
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
        val first = Notifs.idle(this, BatteryReader.read(this))
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(Notifs.ID, first, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(Notifs.ID, first)
        }
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_BATTERY_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(powerReceiver, f, RECEIVER_NOT_EXPORTED)
        else registerReceiver(powerReceiver, f)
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

    /** Updates the notification; returns ms until the next update. */
    private fun tick(): Long {
        val r = BatteryReader.read(this) ?: return IDLE_MS

        if (!r.charging) {
            window.clear()
            recorder.notCharging()
            peak = 0.0
            val state = "idle:${r.plugged}:${r.status}:${r.level}"
            if (state != lastState) {
                nm.notify(Notifs.ID, Notifs.idle(this, r))
                lastState = state
            }
            return IDLE_MS
        }

        lastState = "charging"
        r.watts?.let {
            window.addLast(it)
            while (window.size > SMOOTHING) window.removeFirst()
        }
        val avg = if (window.isEmpty()) null else window.average()
        if (avg != null && avg > peak) peak = avg
        nm.notify(Notifs.ID, Notifs.charging(this, r, avg, peak))
        avg?.let { recorder.charging(r, it) }
        return CHARGING_MS
    }
}
