package com.serena.chargewatt

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Restarts the monitor after a reboot or app update, if it was switched on. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (Prefs.enabled(context)) {
            runCatching { ChargeMonitorService.start(context) }
        }
    }
}
