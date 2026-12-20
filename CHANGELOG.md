# Changelog

## 1.1.0-beta.1 (2026-12-20)

Beta, tested on a Samsung Galaxy Z Fold 8 (One UI, Android 17).

### Live Update (Android 16+)
- While charging, the notification asks to be a Live Update: the wattage shows in a
  status-bar chip (e.g. "17W"), on the lock screen and in the Now Bar.
- **Samsung:** the chip and Now Bar also need Developer options → More settings →
  "Live notifications for all apps" switched on.
- On Android 17 it uses the metric layout: watts, battery % and temperature.
- No flicker: the chip keeps its number until the reading moves 0.75 W, and updates at
  most every 10 s (tier and charger changes show at once). With Live Update off, the
  notification updates every 2 s as before.
- Unplugging removes the Live Update (chip and Now Bar card).
- New "Live Update" section in the app: whether Android allows it, a button to the
  system setting if not, and a switch to turn it off.
- "Hide the Waiting for charger notification" button (Android 13+): switches off that
  notification's category; the monitor keeps running and still catches plug-in at once.
- Lock screen with "hide content" on: shows the charging numbers (watts, tier, battery %,
  temperature) instead of a hidden notification. The charger name and tagging buttons stay
  hidden until you unlock.
- The "waiting for charger" notification is never promoted.

### Chargers
- Name your chargers and cables, and tag each charge with one: from the notification
  while charging ("Tag charger"), or by tapping a charge in Charging history.
- A minute into a new charge, ChargeWatt suggests the charger that best matches (same
  source type, closest early peak). You confirm it with one tap; it never tags by itself.
- New Chargers screen: charges, typical peak, typical watts below 50%, last used. Sorted
  by the below-50% figure, because above 50% every charger slows down.
- A ⚠ flag when a charger's last 3 charges run over 20% slower than its earlier ones
  (often a worn cable).
- Rename, merge and delete chargers; charges are kept (deleting only untags them).

### History
- Each charge now also stores its average watts below 50% and its early peak (first
  3 minutes). Existing charges are filled in from the data already recorded.
- Database version 2. The upgrade keeps every existing charge (tested on a copy of the
  phone's data first).

### Build
- compileSdk 37 (for the Android 17 metric layout). targetSdk stays 36; new APIs are
  only used on phones that have them.

## 1.0 (2026-12-19)

First release, tested on a Samsung Galaxy Z Fold 8 (One UI, Android 17).

### Live charging wattage
- Status-bar bolt that fills up by speed tier: Trickle (< 2.5 W), Slow, Standard, Fast,
  Super fast (≥ 25 W).
- Shade notification with the live wattage first (refreshed every 2 s), tier, charger type,
  battery %, session peak, volts, amps and temperature.
- Visible in One UI's status bar: the notification uses normal priority with sound,
  vibration and pop-ups off.
- Auto current unit that recognises microamps and stays with them for small top-off
  currents.

### Charging history
- Every charge recorded on the phone: per-charge summary and per-battery-% stats kept
  forever, 10-second readings kept for 30 days (about 1–2 MB a year plus recent detail).
- History screen with watts by battery %, average and peak watts per charge, watts by
  battery temperature, and a list of charges with duration, energy and 20→80% time.

### Always on
- Monitor on by default; restarts after reboots and app updates, plus a 15-minute
  watchdog job.
- Plug-in and unplug detected within ~0.1 s; 30-second backup check while unplugged.

### App
- Bolt app icon (adaptive, with a themed-icon layer).
- No third-party dependencies and no internet permission.
- Released under the MIT License.
