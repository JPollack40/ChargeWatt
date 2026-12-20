package com.serena.chargewatt

import android.annotation.TargetApi
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle

object Notifs {
    /** The service's waiting notification. */
    const val ID = 1
    /** The charging notification (Live Update): separate, so unplugging removes it. */
    const val ID_CHARGING = 2
    // A channel's importance can't be changed after it's created, so raising it needs a new id.
    private const val CH_CHARGING = "charging_v2"
    private const val CH_CHARGING_OLD = "charging"
    const val CH_IDLE = "idle"
    // Same as Notification.EXTRA_REQUEST_PROMOTED_ONGOING, for Android 16.0 (no builder method yet).
    private const val EXTRA_REQUEST_PROMOTED = "android.requestPromotedOngoing"

    fun createChannels(c: Context) {
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.deleteNotificationChannel(CH_CHARGING_OLD)
        // DEFAULT, but with sound and vibration off. Samsung's One UI keeps "silent" (LOW)
        // notifications out of the status bar, so LOW would hide the wattage icon. DEFAULT
        // doesn't pop up (only HIGH does), and setOnlyAlertOnce keeps updates quiet.
        // DEFAULT also qualifies for a Live Update (a MIN channel never does).
        nm.createNotificationChannel(
            NotificationChannel(CH_CHARGING, "Charging speed", NotificationManager.IMPORTANCE_DEFAULT).apply {
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
                enableLights(false)
                description = "Live wattage while charging"
            }
        )
        // MIN: tucked away in the shade, no status-bar icon while not charging. Being MIN also
        // keeps this notification out of Live Updates, which is what we want while idle.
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

    /** Status-chip text, e.g. "45W" or "7.5W". Always 6 characters or fewer: from 7 on,
     *  the chip may drop the text and show only the icon. */
    fun chipText(w: Double?): String? = when {
        w == null -> null
        w < 9.95 -> "%.1fW".format(w)
        else -> "%.0fW".format(w.coerceAtMost(999.0))
    }

    /**
     * The charging notification.
     *
     * Not promoted (Live Update off, or Android 15 and older): as in 1.0. [r].watts is the
     * live reading (refreshed every 2 s) and leads the title; [avg], the ~10 s average, sets
     * the tier so the bolt doesn't flicker.
     *
     * Promoted ([promote], Android 16+): asks for a Live Update. The service only reposts it
     * when the chip text, tier, battery % or charger changes, so the smoothed [avg] is used
     * everywhere (title, chip, metrics) to keep them consistent between reposts.
     *
     * Live Update rules this keeps: ongoing, has a title, standard template or MetricStyle,
     * no custom RemoteViews, not colorized (setColor is only an accent), not a group summary,
     * and its channel is DEFAULT, not MIN.
     */
    fun charging(
        c: Context, r: Reading, avg: Double?, peak: Double,
        promote: Boolean, charge: CurrentCharge.Snapshot,
    ): Notification {
        // Lock screen with "hide content" on shows only the public version. Charging speed
        // isn't private, so that version has the same numbers, minus the charger name and the
        // tagging buttons.
        val public = builder(c, r, avg, peak, promote, CurrentCharge.Snapshot()).build()
        return builder(c, r, avg, peak, promote, charge).setPublicVersion(public).build()
    }

    private fun builder(
        c: Context, r: Reading, avg: Double?, peak: Double,
        promote: Boolean, charge: CurrentCharge.Snapshot,
    ): Notification.Builder {
        val tier = avg?.let { Tier.of(it) }
        val shown = if (promote) avg else (r.watts ?: avg)
        val title = when {
            shown == null || tier == null -> "Charging · reading…"
            promote -> "${chipText(shown)!!.removeSuffix("W")} W · ${tier.label}"
            else -> "${"%.1f".format(shown)} W · ${tier.label}"
        }
        val text = buildString {
            append("%.2f V".format(r.volts))
            r.amps?.let { append(" · %.2f A".format(it)) }
            append(" · %.1f°C".format(r.tempC))
        }
        val sub = buildString {
            append("${BatteryReader.sourceName(r.plugged)} · ${r.level}% · peak ${"%.1f".format(peak)} W")
            charge.chargerName?.let { append(" · $it") }
        }

        val b = Notification.Builder(c, CH_CHARGING)
            .setSmallIcon(Icon.createWithBitmap(IconRenderer.statusIcon(tier)))
            .setLargeIcon(IconRenderer.bolt(128, IconRenderer.fillFor(tier), tier?.color ?: 0xFF9E9E9E.toInt()))
            .setContentTitle(title)
            .setContentText(text)
            .setSubText(sub)
            .setColor(tier?.color ?: 0xFF9E9E9E.toInt())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false) // no time competing with the chip text
            .setCategory(Notification.CATEGORY_STATUS)
            .setContentIntent(openApp(c))

        val promoted = promote && Build.VERSION.SDK_INT >= 36
        if (promoted) requestPromotion(b, chipText(shown))
        if (promoted && Build.VERSION.SDK_INT >= 37 && shown != null) {
            b.setStyle(metrics(shown, r, tier))
        } else {
            b.setProgress(100, r.level.coerceIn(0, 100), false)
        }

        chargerActions(c, b, charge)
        return b
    }

    @TargetApi(36)
    private fun requestPromotion(b: Notification.Builder, chip: String?) {
        // setRequestPromotedOngoing arrived in Android 16.1; the extra works on 16.0 too.
        if (Build.VERSION.SDK_INT >= 37) b.setRequestPromotedOngoing(true)
        else b.addExtras(Bundle().apply { putBoolean(EXTRA_REQUEST_PROMOTED, true) })
        chip?.let { b.setShortCriticalText(it) }
    }

    /** Watts, battery % and temperature, for the Now Bar and the lock screen (Android 17+). */
    @TargetApi(37)
    private fun metrics(w: Double, r: Reading, tier: Tier?): Notification.MetricStyle {
        val wattStyle = when (tier) {
            Tier.FAST, Tier.SUPER -> Notification.SEMANTIC_STYLE_SAFE
            Tier.TRICKLE, Tier.SLOW -> Notification.SEMANTIC_STYLE_CAUTION
            else -> Notification.SEMANTIC_STYLE_INFO
        }
        val tempStyle = when {
            r.tempC >= 42 -> Notification.SEMANTIC_STYLE_DANGER
            r.tempC >= 38 -> Notification.SEMANTIC_STYLE_CAUTION
            else -> Notification.SEMANTIC_STYLE_UNSPECIFIED
        }
        val digits = if (w < 9.95) 1 else 0
        return Notification.MetricStyle()
            .addMetric(Notification.Metric(Notification.Metric.FixedFloat(w.toFloat(), "W", digits, digits), "Charging", wattStyle))
            .addMetric(Notification.Metric(Notification.Metric.FixedInt(r.level.coerceIn(0, 100), "%"), "Battery"))
            .addMetric(Notification.Metric(Notification.Metric.FixedFloat(r.tempC.toFloat(), "°C", 0, 0), "Temp", tempStyle))
            .setCriticalMetric(0)
    }

    /** "Tag charger" while charging, or a one-tap suggestion to confirm. Never tags by itself. */
    private fun chargerActions(c: Context, b: Notification.Builder, charge: CurrentCharge.Snapshot) {
        val sid = charge.sessionId ?: return
        val icon = Icon.createWithBitmap(IconRenderer.idle())
        val pick = PendingIntent.getActivity(
            c, 1, TagActivity.intent(c, sid),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val suggested = charge.suggestedId
        when {
            charge.chargerId != null ->
                b.addAction(Notification.Action.Builder(icon, "Change charger", pick).build())
            suggested != null && charge.suggestedName != null -> {
                val confirm = PendingIntent.getBroadcast(
                    c, 2, TagReceiver.intent(c, sid, suggested),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                b.addAction(Notification.Action.Builder(icon, "✓ ${charge.suggestedName}", confirm).build())
                b.addAction(Notification.Action.Builder(icon, "Other charger", pick).build())
            }
            else -> b.addAction(Notification.Action.Builder(icon, "Tag charger", pick).build())
        }
    }
}
