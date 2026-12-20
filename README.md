# ChargeWatt

Shows live charging wattage in the Android status bar and notification shade, with a
different status-bar indicator per speed tier.

## Build and install
1. Android Studio → File → Open → this `ChargeWatt` folder. Let Gradle sync. (Same toolchain as Earshot: AGP 9.5.0, Gradle 9.6.0, built-in Kotlin, API 36.)
2. Phone: Developer options → USB debugging on, plug into the PC.
3. Press Run. (Or Build → Build App Bundle(s)/APK(s) → Build APK(s) and sideload the APK.)
4. Open ChargeWatt once and allow notifications. The monitor starts by itself and stays on (it restarts after reboots and updates).

## What you see
- Status bar while charging: a lightning bolt that fills up as charging gets faster (empty = Trickle, solid = Super fast).
- Shade: live watts (updated every 2 s) and tier, then volts, amps, temperature, source, battery %, session peak.
- Not charging: a minimized "waiting for charger" notification (no status-bar icon).

## Tiers (edit in `Tier.kt`)
| Bolt | Tier       | Watts   |
|------|------------|---------|
| empty | Trickle    | < 2.5   |
| ¼ full | Slow       | 2.5–7.5 |
| ½ full | Standard   | 7.5–15  |
| ¾ full | Fast       | 15–25   |
| full | Super fast | ≥ 25    |

## Notes
- Watts = battery current × battery voltage, i.e. power going *into the battery*. It's lower
  than the charger's rating (conversion losses, phone's own draw) and falls as the battery
  fills past ~80% or gets warm. That's normal.
- Phones disagree on units for current. If readings look 1000× off, change "Current unit"
  in the app; the Live reading panel shows the raw numbers.
- If the monitor stops after a while, set ChargeWatt's battery usage to "Unrestricted".
