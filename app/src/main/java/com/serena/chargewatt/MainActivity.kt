package com.serena.chargewatt

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var toggle: Button
    private lateinit var live: TextView

    private val refresh = object : Runnable {
        override fun run() {
            updateLive()
            handler.postDelayed(this, 1_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        toggle = Button(this).apply { setOnClickListener { toggleMonitor() } }
        col.addView(toggle)
        col.addView(Button(this).apply {
            text = "Charging history"
            setOnClickListener { startActivity(Intent(this@MainActivity, HistoryActivity::class.java)) }
        })

        col.addView(header("Current unit (change if watts look 1000× off)"))
        col.addView(radios(
            listOf("Auto" to CurrentUnit.AUTO, "Microamps (µA)" to CurrentUnit.MICROAMPS,
                   "Milliamps (mA)" to CurrentUnit.MILLIAMPS),
            Prefs.currentUnit(this)
        ) { Prefs.setCurrentUnit(this, it) })

        col.addView(header("Live reading"))
        live = TextView(this).apply { typeface = Typeface.MONOSPACE; textSize = 14f }
        col.addView(live)

        col.addView(header("Tiers"))
        // One line per tier, led by the same filling bolt the status bar shows.
        val iconPx = (22 * resources.displayMetrics.density).toInt()
        Tier.entries.forEach { t ->
            val next = Tier.entries.getOrNull(t.ordinal + 1)?.minWatts
            val range = if (next == null) "≥ ${fmt(t.minWatts)} W" else "${fmt(t.minWatts)}–${fmt(next)} W"
            col.addView(TextView(this).apply {
                text = "${t.label}  ($range)"
                textSize = 15f
                val d = BitmapDrawable(resources, IconRenderer.bolt(96, IconRenderer.fillFor(t), t.color))
                d.setBounds(0, 0, iconPx, iconPx)
                setCompoundDrawables(d, null, null, null)
                compoundDrawablePadding = iconPx / 2
                setPadding(0, iconPx / 6, 0, iconPx / 6)
            })
        }

        setContentView(ScrollView(this).apply { fitsSystemWindows = true; addView(col) })

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    override fun onResume() {
        super.onResume()
        updateToggle()
        handler.post(refresh)
    }

    override fun onPause() {
        handler.removeCallbacks(refresh)
        super.onPause()
    }

    private fun toggleMonitor() {
        val on = !Prefs.enabled(this)
        Prefs.setEnabled(this, on)
        if (on) ChargeMonitorService.start(this) else ChargeMonitorService.stop(this)
        updateToggle()
    }

    private fun updateToggle() {
        val on = Prefs.enabled(this)
        toggle.text = if (on) "Monitor is on · turn off" else "Monitor is off · turn on"
        if (on) runCatching { ChargeMonitorService.start(this) } // make sure it's running
    }

    private fun updateLive() {
        val r = BatteryReader.read(this) ?: run { live.text = "No battery data"; return }
        val status = when (r.status) {
            BatteryManager.BATTERY_STATUS_CHARGING -> "charging"
            BatteryManager.BATTERY_STATUS_DISCHARGING -> "discharging"
            BatteryManager.BATTERY_STATUS_FULL -> "full"
            BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "not charging"
            else -> "unknown"
        }
        live.text = buildString {
            appendLine("Source:        ${BatteryReader.sourceName(r.plugged)} ($status)")
            appendLine("Raw current:   ${r.rawCurrent}")
            appendLine("Raw voltage:   ${r.rawVoltage}")
            appendLine("Current:       ${r.amps?.let { "%.3f A".format(it) } ?: "n/a"}")
            appendLine("Voltage:       ${"%.3f V".format(r.volts)}")
            appendLine("Power:         ${r.watts?.let { "%.2f W".format(it) } ?: "n/a"}")
            r.watts?.takeIf { r.charging }?.let { appendLine("Tier:          ${Tier.of(it).label}") }
            appendLine("Battery:       ${r.level}%  ${"%.1f".format(r.tempC)}°C")
        }
    }

    private fun header(s: String) = TextView(this).apply {
        text = s
        textSize = 13f
        setTypeface(typeface, Typeface.BOLD)
        setPadding(0, (20 * resources.displayMetrics.density).toInt(), 0, 4)
    }

    private fun <T> radios(options: List<Pair<String, T>>, current: T, onPick: (T) -> Unit): View {
        val g = RadioGroup(this)
        options.forEach { (label, value) ->
            val b = RadioButton(this).apply {
                text = label
                id = View.generateViewId()
                isChecked = value == current
                setOnClickListener { onPick(value) }
            }
            g.addView(b)
        }
        return g
    }

    private fun fmt(w: Double) = if (w % 1.0 == 0.0) w.toInt().toString() else w.toString()
}
