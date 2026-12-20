package com.serena.chargewatt

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.BatteryManager

object Notifs {
    const val ID = 1
    // A channel's importance can't be changed after it's created, so raising it needs a new id.
    private const val CH_CHARGING = "charging_v2"
    private const val CH_CHARGING_OLD = "charging"
    private const val CH_IDLE = "idle"

    fun createChannels(c: Context) {
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.deleteNotificationChannel(CH_CHARGING_OLD)
        // DEFAULT, but with sound and vibration off. Samsung's One UI keeps "silent" (LOW)
        // notifications out of the status bar, so LOW would hide the wattage icon. DEFAULT
        // doesn't pop up (only HIGH does), and setOnlyAlertOnce keeps updates quiet.
        nm.createNotificationChannel(
            NotificationChannel(CH_CHARGING, "Charging speed", NotificationManager.IMPORTANCE_DEFAULT).apply {
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
                enableLights(false)
                description = "Live wattage while charging"
            }
        )
        // MIN: tucked away in the shade, no status-bar icon while not charging.
        nm.createNotificationChannel(
            NotificationChannel(CH_IDLE, "Monitor (not charging)", NotificationManager.IMPORTANCE_MIN).apply {
                setShowBadge(false)
                description = "Shown while waiting for a charger"
            }
        )
    }

    private fun openApp(c: Context) = PendingIntent.getActivity(
        c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
    )

    fun idle(c: Context, r: Reading?): Notification {
        val text = when {
            r == null -> "Waiting for charger"
            r.plugged != 0 && r.status == BatteryManager.BATTERY_STATUS_FULL -> "Plugged in · battery full"
            r.plugged != 0 -> "Plugged in · not charging"
            else -> "Waiting for charger · ${r.level}%"
        }
        return Notification.Builder(c, CH_IDLE)
            .setSmallIcon(Icon.createWithBitmap(IconRenderer.idle()))
            .setContentTitle("ChargeWatt")
            .setContentText(text)
            .setOngoing(true)
            .setShowWhen(false)
            .setContentIntent(openApp(c))
            .build()
    }

    /**
     * [r].watts is the live reading (refreshed every 2 s) and leads the title. [avg] is the
     * ~10 s average, used for the tier so the bolt doesn't flicker between tiers.
     */
    fun charging(c: Context, r: Reading, avg: Double?, peak: Double): Notification {
        val tier = avg?.let { Tier.of(it) }
        val live = r.watts ?: avg
        val title = if (live == null || tier == null) "Charging · reading…"
                    else "${"%.1f".format(live)} W · ${tier.label}"
        val text = buildString {
            append("%.2f V".format(r.volts))
            r.amps?.let { append(" · %.2f A".format(it)) }
            append(" · %.1f°C".format(r.tempC))
        }
        val sub = "${BatteryReader.sourceName(r.plugged)} · ${r.level}% · peak ${"%.1f".format(peak)} W"

        return Notification.Builder(c, CH_CHARGING)
            .setSmallIcon(Icon.createWithBitmap(IconRenderer.statusIcon(tier)))
            .setLargeIcon(IconRenderer.bolt(128, IconRenderer.fillFor(tier), tier?.color ?: 0xFF9E9E9E.toInt()))
            .setContentTitle(title)
            .setContentText(text)
            .setSubText(sub)
            .setColor(tier?.color ?: 0xFF9E9E9E.toInt())
            .setProgress(100, r.level.coerceIn(0, 100), false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_STATUS)
            .setContentIntent(openApp(c))
            .build()
    }
}
