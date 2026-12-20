# Changelog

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
