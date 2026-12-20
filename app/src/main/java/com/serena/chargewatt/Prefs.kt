package com.serena.chargewatt

import android.content.Context

/** Units the phone reports BATTERY_PROPERTY_CURRENT_NOW in. Varies by manufacturer. */
enum class CurrentUnit { AUTO, MICROAMPS, MILLIAMPS }

object Prefs {
    // New key: an "off" saved before the monitor became on-by-default is ignored.
    private const val KEY_ON = "monitor_on"

    private fun sp(c: Context) = c.getSharedPreferences("chargewatt", Context.MODE_PRIVATE)

    fun currentUnit(c: Context): CurrentUnit =
        runCatching { CurrentUnit.valueOf(sp(c).getString("current_unit", null) ?: "AUTO") }
            .getOrDefault(CurrentUnit.AUTO)

    fun setCurrentUnit(c: Context, u: CurrentUnit) = sp(c).edit().putString("current_unit", u.name).apply()

    /** True once CURRENT_NOW has read 20,000+ on this phone, which proves it reports microamps. */
    fun seenMicroamps(c: Context) = sp(c).getBoolean("seen_microamps", false)
    fun setSeenMicroamps(c: Context) = sp(c).edit().putBoolean("seen_microamps", true).apply()

    /** On unless switched off in the app, so the monitor runs without a manual start. */
    fun enabled(c: Context) = sp(c).getBoolean(KEY_ON, true)
    fun setEnabled(c: Context, on: Boolean) = sp(c).edit().putBoolean(KEY_ON, on).apply()

    /** Ask Android to show the charging notification as a Live Update (status chip, lock
     *  screen, Now Bar). Off = the plain notification from 1.0. */
    fun liveUpdate(c: Context) = sp(c).getBoolean("live_update", true)
    fun setLiveUpdate(c: Context, on: Boolean) = sp(c).edit().putBoolean("live_update", on).apply()}
