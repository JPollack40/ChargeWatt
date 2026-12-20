# ChargeWatt

Live charging wattage for Android, in the status bar and the notification shade, plus a
history of every charge with graphs. No third-party dependencies; built and tested on a
Samsung Galaxy Z Fold 8 (One UI, Android 17).

## What you see

**Status bar (while charging):** a lightning bolt that fills up as charging gets faster,
sized to sit next to the Wi-Fi and signal icons.

| Bolt   | Tier       | Watts    |
|--------|------------|----------|
| empty  | Trickle    | < 2.5    |
| ¼ full | Slow       | 2.5–7.5  |
| ½ full | Standard   | 7.5–15   |
| ¾ full | Fast       | 15–25    |
| full   | Super fast | ≥ 25     |

The thresholds are in `Tier.kt`. The status bar can only draw an app's icon in one colour,
so the tier is shown by how full the bolt is, not by colour.

**Notification shade (while charging):** the wattage first, refreshed every 2 s (with Live Update off)
(for example "17.4 W · Fast"), with a tier-coloured bolt, then charger type, battery %,
the session's peak, volts, amps and temperature. The tier uses a ~10 s average so the bolt
doesn't flicker between tiers.

**Live Update (Android 16 and later):** while charging, the notification is shown as a Live
Update. The wattage (for example "17W") sits in a chip in the status bar, and the charge
shows on the lock screen and in Samsung's Now Bar. One UI shows one chip at a time, so another
live item (a Samsung sports score, say) can take the chip while it lasts. On
Android 17 it shows three numbers: watts, battery % and temperature. It's redrawn only when
the whole-watt number, the tier, the battery % or the charger changes, so the chip doesn't
flicker. Turn it off in the app (**Live Update** section) to get the plain notification
back. If the app says Android isn't allowing it, tap **Allow Live Updates** and switch it on.
On Samsung phones the chip and Now Bar also need **Developer options → More settings →
Live notifications for all apps** switched on; without it One UI ignores the Live Update.

**Not charging:** a minimised "Waiting for charger" notification at the bottom of the shade,
with no status-bar icon. To hide it completely, tap **Hide the "Waiting for charger"
notification** in the app and switch that category off: the monitor keeps running and
still reacts to a charger at once (Android 13+).

**App:** live raw readings, the current-unit setting, the tier list, an on/off switch for the
monitor, the Live Update switch, **Charging history** and **Chargers**.

## Charging history

Every charge is recorded while the monitor is on, in a small on-phone SQLite database
(`history.db`). The app has no internet access; see [Privacy](#privacy).

| What                                   | Kept     | Size                 |
|----------------------------------------|----------|----------------------|
| One row per charge (start/end time and %, source type, the charger you tagged, average and peak W, average W below 50%, early peak, energy, max temperature) | forever | < 150 bytes a charge |
| Per battery % per charge (average/peak W, temperature, when that % was reached) | forever | ~3 KB a charge |
| A reading every 10 s                   | 30 days  | ~18 KB an hour of charging |

Roughly 1–2 MB a year plus up to ~15 MB of recent detail. Unplugging and replugging within
90 s counts as the same charge; plug-ins shorter than ~30 s are dropped.

The history screen shows:
- a summary of the last 30 days (charges, average watts, best peak, energy charged)
- **Watts by battery %:** the latest charge against the 30-day average, which shows how
  charging slows as the battery fills
- **Average and peak watts per charge** for the last 30 charges
- **Watts by battery temperature:** whether heat is slowing charging
- a list of charges with duration, energy, and the 20→80% time when a charge covers it

Tap a chart to read values, or drag sideways along it. Swiping up and down scrolls the page.

## Chargers

Android can't tell one charger or cable from another, so you name them yourself
(for example "Desk 45W brick", "Car mount", "Bedside pad") and tag charges with them:

- **While charging:** the notification has a **Tag charger** button. A minute into a new
  charge, if you've tagged charges on the same kind of source (wall, USB, wireless) before,
  it suggests the charger whose early peak matches best: tap **✓ name** to confirm, or
  **Other charger** to pick. It never tags a charge by itself.
- **Later:** tap any charge in Charging history to tag it or change its charger.

The **Chargers** screen (from the main screen or Charging history) has one row per charger:
number of charges, typical peak watts, typical average watts **below 50%**, and when it was
last used. It's sorted by the below-50% figure: above 50% every charger slows down as the
battery fills, so that part of a charge says little about the charger. "Typical" is the
median of the charger's charges.

A charger gets a **⚠** when its last 3 charges ran more than 20% slower (below 50%) than the
up to 10 charges before them, which usually means a worn cable. Chargers with fewer than 6
below-50% charges are compared on early peak instead.

Tap a charger to see its charges (tap one to retag it), or to **Rename**, **Merge** it into
another (its charges move across), or **Delete** it (its charges stay, untagged).

## Always on

- The monitor starts the first time the app is opened (Android doesn't let a newly
  installed app run anything before that) and then stays on.
- It restarts itself after reboots and app updates, and a watchdog job checks every
  ~15 minutes that it's still running.
- While unplugged it checks the battery every 30 s, without keeping the phone awake.
  Plugging in is detected immediately (within ~0.1 s on the Fold 8).
- Set ChargeWatt's battery usage to **Unrestricted** (Settings → Apps → ChargeWatt →
  Battery). Samsung can otherwise put the app to sleep, and the watchdog's background
  restart is only allowed for unrestricted apps.
- The notification uses normal priority with sound, vibration and pop-ups off. One UI keeps
  "silent" notifications out of the status bar, which would hide the bolt.

## How the numbers are worked out

- Watts = battery current (`BatteryManager.BATTERY_PROPERTY_CURRENT_NOW`) × battery voltage,
  i.e. power going *into the battery*. It's lower than the charger's rating (conversion
  losses, the phone's own use) and falls as the battery fills past ~80% or gets warm.
  That's normal.
- Phones report current in microamps or milliamps. **Auto** picks the unit from the size of
  the number and, once it has seen a reading of 20,000 or more, sticks with microamps so a
  small top-off current isn't misread. The Galaxy Z Fold 8 reports microamps (about
  4,000,000 at ~17.6 W). If readings ever look 1000× off, choose the unit in the app; the
  Live reading panel shows the raw numbers.

## Build and install

Toolchain: AGP 9.5.0 with built-in Kotlin (no kotlin-android plugin), Gradle 9.6.0
wrapper, compileSdk 37, targetSdk 36, minSdk 26, Java 17.

**Android Studio:** File → Open → this folder, let Gradle sync, press Run.

**Command line (Windows):**

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat assembleDebug
```

If Gradle can't find the SDK, create `local.properties` (git-ignored) with
`sdk.dir=C\:\\Users\\<you>\\AppData\\Local\\Android\\Sdk`. The APK is written to
`app\build\outputs\apk\debug\app-debug.apk`.

**Install over Wireless debugging:** on the phone, Developer options → Wireless debugging.
The first time, pair with **Pair device with pairing code** and
`adb pair <ip>:<pairing port>` (type the code when asked). Then:

```powershell
adb connect <ip>:<port>
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

Open ChargeWatt once and allow notifications.

## Code map

| File | What it does |
|------|--------------|
| `ChargeMonitorService.kt` | Foreground service (type `specialUse`): reads the battery, updates the notification, feeds the recorder |
| `BatteryReader.kt` | Reads current, voltage, level, temperature; current-unit handling |
| `Notifs.kt` | Notification channels and the charging / waiting notifications |
| `IconRenderer.kt` | Draws the filling bolt (status bar, shade, app) |
| `Tier.kt` | Speed tiers and thresholds |
| `Recorder.kt`, `HistoryDb.kt` | Charging history: session tracking and the SQLite database |
| `HistoryActivity.kt`, `Charts.kt` | History screen and the Canvas-drawn charts |
| `BootReceiver.kt`, `Watchdog.kt` | Restart after reboot/update; 15-minute watchdog job |
| `MainActivity.kt`, `Prefs.kt` | Main screen and settings |
| `Chargers.kt`, `ChargersActivity.kt` | Named chargers: tagging, suggestions, the Chargers screens, weak-charger check |
| `assets/migrations/` | Database upgrades, one SQL file per version (also run by the migration test) |

See [CHANGELOG.md](CHANGELOG.md) for release notes.

## Privacy

ChargeWatt has no internet permission and contains no networking code, so it can't send
anything anywhere. It has no ads, analytics or accounts. Its only permissions are to show
notifications, run its foreground service, and restart after a reboot.

Charging history and settings are stored only in the app's private storage on the phone.
If Android's device backup is turned on, the system may include them in that backup, as it
does for most apps. Uninstalling the app deletes them.

## Disclaimer

ChargeWatt is an unofficial personal project. Readings come from what the phone's battery
hardware reports and are estimates, not lab measurements; they can differ from a USB power
meter or the charger's rating. Don't rely on them for safety decisions.

Samsung, Galaxy and Galaxy Z Fold are trademarks of Samsung Electronics; Android is a
trademark of Google LLC. ChargeWatt isn't affiliated with or endorsed by either. They're
named only to say what the app was tested on.

The release APK is signed with ChargeWatt's own release key and is meant for sideloading (or
updating from the app hub). If you install it, you do so at your own risk.

## License

[MIT](LICENSE). Provided "as is", without warranty of any kind.
