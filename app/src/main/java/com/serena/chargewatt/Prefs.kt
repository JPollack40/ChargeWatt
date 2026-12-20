package com.serena.chargewatt

import android.content.Context

/** What the small status-bar icon shows. */
enum class IconMode { NUMBER, TIER, BOTH }

/** Units the phone reports BATTERY_PROPERTY_CURRENT_NOW in. Varies by manufacturer. */
enum class CurrentUnit { AUTO, MICROAMPS, MILLIAMPS }

object Prefs {
    private fun sp(c: Context) = c.getSharedPreferences("chargewatt", Context.MODE_PRIVATE)

    fun iconMode(c: Context): IconMode =
        runCatching { IconMode.valueOf(sp(c).getString("icon_mode", null) ?: "BOTH") }
            .getOrDefault(IconMode.BOTH)

    fun setIconMode(c: Context, m: IconMode) = sp(c).edit().putString("icon_mode", m.name).apply()

    fun currentUnit(c: Context): CurrentUnit =
        runCatching { CurrentUnit.valueOf(sp(c).getString("current_unit", null) ?: "AUTO") }
            .getOrDefault(CurrentUnit.AUTO)

    fun setCurrentUnit(c: Context, u: CurrentUnit) = sp(c).edit().putString("current_unit", u.name).apply()

    /** True once CURRENT_NOW has read 20,000+ on this phone, which proves it reports microamps. */
    fun seenMicroamps(c: Context) = sp(c).getBoolean("seen_microamps", false)
    fun setSeenMicroamps(c: Context) = sp(c).edit().putBoolean("seen_microamps", true).apply()

    fun enabled(c: Context) = sp(c).getBoolean("enabled", false)
    fun setEnabled(c: Context, on: Boolean) = sp(c).edit().putBoolean("enabled", on).apply()
}
