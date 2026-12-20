package com.serena.chargewatt

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import kotlin.math.abs

data class Reading(
    val charging: Boolean,
    val plugged: Int,
    val status: Int,
    val rawCurrent: Int,
    val rawVoltage: Int,
    val amps: Double?,
    val volts: Double,
    val watts: Double?,
    val level: Int,
    val tempC: Double,
)

object BatteryReader {

    fun read(c: Context): Reading? {
        // Sticky broadcast: returns the latest battery state without registering a receiver.
        val i = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        val bm = c.getSystemService(BatteryManager::class.java)

        val status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        val rawMv = i.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0)
        val lvl = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val tempC = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0

        val rawCurrent = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        // Any reading of 20,000+ can only be microamps; remember that so AUTO doesn't misread
        // small top-off currents (e.g. 15,000 uA) as amps later.
        if (rawCurrent != Int.MIN_VALUE && abs(rawCurrent) >= AUTO_THRESHOLD && !Prefs.seenMicroamps(c)) {
            Prefs.setSeenMicroamps(c)
        }
        val amps = toAmps(rawCurrent, Prefs.currentUnit(c), Prefs.seenMicroamps(c))
        // Normally millivolts; a few devices report whole volts.
        val volts = if (rawMv in 1..99) rawMv.toDouble() else rawMv / 1000.0

        val charging = plugged != 0 && status == BatteryManager.BATTERY_STATUS_CHARGING
        val watts = if (amps != null && volts > 0) amps * volts else null
        val level = if (lvl >= 0 && scale > 0) lvl * 100 / scale else -1

        return Reading(charging, plugged, status, rawCurrent, rawMv, amps, volts, watts, level, tempC)
    }

    /**
     * Android documents CURRENT_NOW as microamps, positive while charging, but many phones
     * report milliamps and/or the opposite sign. We take the magnitude and, in AUTO, guess the
     * unit: anything under 20,000 is treated as mA (20,000 uA = 20 mA is implausibly low
     * while actively charging; 20,000 mA = 20 A is impossible). Once the phone has ever reported
     * 20,000 or more ([seenMicroamps]), AUTO sticks with microamps, because a microamp phone
     * reports small values near full charge too.
     */
    fun toAmps(raw: Int, unit: CurrentUnit, seenMicroamps: Boolean = false): Double? {
        if (raw == 0 || raw == Int.MIN_VALUE) return null
        val a = abs(raw.toDouble())
        return when (unit) {
            CurrentUnit.MICROAMPS -> a / 1_000_000.0
            CurrentUnit.MILLIAMPS -> a / 1_000.0
            CurrentUnit.AUTO ->
                if (seenMicroamps || a >= AUTO_THRESHOLD) a / 1_000_000.0 else a / 1_000.0
        }
    }

    private const val AUTO_THRESHOLD = 20_000

    fun sourceName(plugged: Int): String = when (plugged) {
        BatteryManager.BATTERY_PLUGGED_AC -> "Wall"
        BatteryManager.BATTERY_PLUGGED_USB -> "USB"
        BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Wireless"
        8 /* BATTERY_PLUGGED_DOCK, API 33 */ -> "Dock"
        else -> "Unplugged"
    }
}
