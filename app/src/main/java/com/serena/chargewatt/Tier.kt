package com.serena.chargewatt

/**
 * Charging-speed tiers. Edit the thresholds (watts) to suit your phone and chargers.
 * [bars] is how many bars the status-bar icon fills (0-4).
 */
enum class Tier(val label: String, val minWatts: Double, val bars: Int, val color: Int) {
    TRICKLE("Trickle", 0.0, 0, 0xFF9E9E9E.toInt()),
    SLOW("Slow", 2.5, 1, 0xFFE53935.toInt()),
    STANDARD("Standard", 7.5, 2, 0xFFFB8C00.toInt()),
    FAST("Fast", 15.0, 3, 0xFF43A047.toInt()),
    SUPER("Super fast", 25.0, 4, 0xFF1E88E5.toInt());

    companion object {
        fun of(watts: Double): Tier = entries.last { watts >= it.minWatts }
    }
}
