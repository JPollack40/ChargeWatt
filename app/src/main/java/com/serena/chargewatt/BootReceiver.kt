package com.serena.chargewatt

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/** Restarts the monitor after a reboot or app update, if it was switched on. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val on = Prefs.enabled(context)
        Log.i("ChargeWatt", "restart: ${intent.action}, monitor ${if (on) "on" else "off"}")
        if (!on) return
        runCatching { ChargeMonitorService.start(context) }
            .onFailure { Log.w("ChargeWatt", "restart: couldn't start the monitor", it) }
    }
}
