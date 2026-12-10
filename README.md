# cubic mon

<img src="branding/logo.png" alt="cubic mon logo" width="160">

cubic meta's Android app that shows the current network speed and memory usage in the
status bar and keeps a tiered history of everything a non-root app can measure: network
traffic (split into Wi-Fi/LAN and mobile), memory, battery, CPU frequency and thermal state,
signal strength, free storage, screen-on time and, opt-in, latency.

Made by [cubic meta](https://cubicmeta.de). Free software under the
[GNU General Public License, version 3 or later](LICENSE).

## Features (1.0)

- **Status bar icon:** a foreground service redraws the notification's small icon every second
  while the screen is on — with the current speed (e.g. `1.2` / `MB/s`), the memory or battery
  percentage, the battery current or the CPU frequency share, whichever is selected in settings.
- **Notification:** the title shows up to two values picked in the settings (default: network
  and CPU) in the order network (↓/↑ separately), RAM percentage, battery level (⚡ while
  charging), CPU share; if none of the picked ones is on, the first available stand in. Every value has
  a fixed width and the title is set in a monospace face, so the characters stay put while the
  numbers change. The body names the active network and today's totals. Data budget warnings
  come on their own channel.
- **App:** six pages behind a bottom bar. Where the labels do not fit (narrow phones around
  360 dp, large font sizes) the bar shows icons only and the top bar names the page. *Overview* shows the live header plus one card per
  area with its key live values. *Battery*: level, current, temperature, voltage, charging state,
  drain per hour, and screen-on time. *CPU*: frequency share, per-cluster frequencies, thermal
  status and headroom. *Memory*: the live percentage, the stacked memory history with its legend,
  swap/zram and free storage. *Network*: live ↓/↑ speed, per-interface rates (Android 12+),
  Wi-Fi/mobile signal and link speed, the traffic history for 5 min / 30 min / 24 h / 30 days /
  1 year / all, filterable by all networks, Wi-Fi/LAN or mobile, the data volume of the same
  range as columns (10 s, a minute, an hour, a day or a week each, download with upload stacked
  on top), data budgets, traffic by app (with Usage Access), the opt-in latency probe and, above
  the alarms, a manual speed test (see below). *Bluetooth*: Bluetooth on/off, the
  connected count and its history, and every device that connected since the indicator was on,
  with its last connect and its last reported battery level; a tap opens the device with its
  battery history per connection, drain per hour, connections and connected time today and over
  30 days, recent sessions, type, profiles and pairing. Every detail page ends with a *Permissions*
  card: whatever its indicators need that is not granted yet, with a one-line reason and the
  button or switch to get it.
- **Settings:** the page the app opens on, which values the overview's live card shows (network,
  memory, CPU), which two the notification shows, bytes or bits, what the icon shows, which memory view
  counts as "used", one switch per indicator grouped by area (a disabled indicator stops
  sampling and disappears from icon, notification and pages; an indicator the device cannot
  deliver is greyed out), data budgets per transport and period with the billing day, the
  latency probe target, the custom speed test URLs, start after reboot, export and import of the
  history, and the same permissions card.

## How memory is measured

Every sample reads `/proc/meminfo` and splits the physical memory into disjoint bands that add
up to `MemTotal`. The memory page stacks them bottom-up:

| Band | /proc/meminfo fields | Reclaimable? |
|------|----------------------|--------------|
| Kernel | `SUnreclaim + VmallocUsed + PageTables + KernelStack` | never |
| Hardware & other | the remainder: GPU and DMA-BUF buffers, zram, CMA, … | no |
| Apps & processes | `AnonPages` (heaps and stacks, including frozen apps) | only by swapping or stopping |
| Mapped files | `Mapped` (APK code, libraries, data files in use) | only while nobody uses them |
| File cache | `Buffers + Cached + KReclaimable − Mapped` | yes, any time |
| Free | `MemFree` | — |

Two definitions of "used" are offered, switchable in settings; icon, notification, header and
the dashed line in the chart follow the choice:

- **Android view (default):** free pages, file cache and mapped files count as available. This
  is what `ActivityManager.MemoryInfo.availMem` is built on and what most task managers show.
- **Kernel view:** `MemTotal − MemAvailable`. The kernel counts mapped files and about half of
  the cache as used, so the figure is higher.

The *Memory* page in the developer options goes further still: it also counts the memory of
frozen and cached apps as free, using process statistics (`procstats`) that are not available
to apps. Its figure is therefore lower than both views; on a Pixel 8 Pro with 12 GB it showed
51 % while the Android view showed 75 % and the kernel view 86 % for the same moment.

The split is stored per bucket with its own weight (`split_weight_ms`), so rows written before
schema version 4 (or by the `ActivityManager` fallback, which has no split) keep working and
simply show no bands.

## How history is stored

Every sample is added to all six tiers at once, so coarse tiers are exact sums of the fine ones.
Old fine-grained rows are deleted once a minute:

| Tier       | Bucket | Kept for | Rows (max) |
|------------|--------|----------|------------|
| `SECOND`       | 1 s    | 5 min    | 300   |
| `TEN_SECONDS`  | 10 s   | 30 min   | 180   |
| `MINUTE`       | 1 min  | 24 h     | 1,440 |
| `QUARTER_HOUR` | 15 min | 30 days  | 2,880 |
| `HOUR`         | 1 h    | 1 year   | 8,760 |
| `DAY`          | 1 day  | forever  | 365 per year |

That is roughly 14k rows, well under 1 MB. Each row also stores the highest per-sample rate, so
a one-hour bucket still shows short spikes. Increments are buffered in memory and written every
10 s; the UI merges unflushed data, so charts are live.

Memory uses a second table, `gauge_bucket`, with the same six tiers and the same flush/prune
cadence. Each row holds the time-weighted averages (in kB) of the used figure and of every band
plus the peaks of the bucket, so a 1 h bucket shows both the average load and its worst spike.
Averages are weighted by sample duration, not by sample count.

While the screen is off the service samples every 30 s and does not redraw the icon. Longer
samples are spread evenly over the fine buckets they cover.

The other indicators share one generic table, `series_bucket`, keyed by series id, tier and
bucket start, with the time-weighted sum, the covered time, the minimum and the maximum. Each
series has a finest tier: CPU frequency is kept from the 1 s tier up, battery and signal from the
10 s tier, swap, free storage and screen-on time from the 1 min tier, which keeps the whole
history at roughly 80k rows. Latency probes are point samples with weight 1, so their bucket
averages are per-probe statistics and the loss series averages to the loss rate. Bluetooth on/off and the connected
count are two more series from the 1 min tier.

Bluetooth devices live in three tables of their own: `bt_device` (one row per device with its
last connect, disconnect, battery level and a once-a-minute "last seen"), `bt_session` (one row per
connection) and `bt_battery` (a row only when the reported level changes, or the first report of
a new connection). Sessions and battery rows are kept 400 days, devices until removed in the app.
A session left open by a killed process is closed at the device's last "seen" time when the
service starts again. Every source
reports whether it can deliver on this device; a sysfs file that turns out to be blocked switches
its source off for good instead of crashing the tick.

## Building

Building needs a JDK 17 or newer and the Android SDK; point Gradle at the SDK with a
`local.properties` file in the project root (`sdk.dir=/path/to/Android/Sdk`).

```sh
./gradlew testDebugUnitTest      # JVM unit tests
./gradlew assembleDebug          # app/build/outputs/apk/debug/app-debug.apk
./gradlew installDebug           # needs a connected device
./gradlew connectedAndroidTest   # Room/DAO tests on a device
```

`connectedAndroidTest` installs the debug build over whatever is on the device and **uninstalls
the app afterwards, including its data**, so the collected history is lost. Pull the installed
APK first (`adb shell pm path de.cubicmeta.mon`, `adb pull`) or run with
`-Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true`.

Opening the folder in Android Studio works as well.

Java 17 is the language level: `compileOptions` and the Kotlin `jvmTarget` are both set to 17
in `app/build.gradle.kts`.

**Dependency verification.** `gradle/verification-metadata.xml` pins the SHA-256 of every
plugin and library Gradle downloads, so a tampered artifact in a cache or a mirror fails the
build instead of ending up in a signed release. After changing a version in
`gradle/libs.versions.toml`, regenerate it against an empty Gradle home and review the diff. A
warm cache is not enough: Gradle then skips some BOM and parent POMs that a fresh machine
downloads, and its build fails on them.

```
GRADLE_USER_HOME=$(mktemp -d) ./gradlew --no-daemon --no-configuration-cache \
  --write-verification-metadata sha256 \
  assembleDebug assembleRelease testDebugUnitTest lintDebug lintRelease assembleDebugAndroidTest
```

## Release signing

Release builds are signed automatically when `keystore.properties` exists next to the root
`build.gradle.kts`; without it, `assembleRelease` produces an unsigned APK. Debug builds are
always signed with the default debug keystore, never with the release key: a debuggable APK
with the release signature could be installed over a user's release build and would expose its
data through `run-as`. Switching a device between a debug and a release build therefore needs
an uninstall. Copy
`keystore.properties.example`, fill in the paths and passwords, and keep the file out of git
(it is in `.gitignore`). Generate a keystore with:

```sh
keytool -genkeypair -v -keystore cubic-mon-release.keystore -alias cubic-mon \
      -keyalg RSA -keysize 4096 -validity 10000
```

Keep a copy of the keystore and its password in a safe place: a lost key means no installed
app can ever be updated again.

## Branding

- **Source logo:** `branding/logo.png`, the symbol on its own; the app sets the name next to it
  as text. The `branding/` folder holds design sources only; nothing in it is packaged into the
  app.
- **Generated assets:** the launcher icon (foreground and monochrome layers), the F-Droid listing icon, the status bar
  placeholder icon and the top bar symbol are generated from the logo. After
  changing the logo, regenerate them with `python3 branding/generate_assets.py` (needs Pillow).
- **Colors:** the mon teal (`#00C4AA`) used by the notification accent is in
  `res/values/colors.xml`; the full brand palette (teal `#28E0C0`/`#52F0D2`, ink `#202828`) is
  defined in `ui/theme/Theme.kt`. The app uses fixed brand colors instead of wallpaper-based
  dynamic colors.

## Known limitations

- **No system-wide CPU load:** Android 8+ blocks `/proc/stat` and `/proc/loadavg` for
  third-party apps (SELinux), so a CPU-load gauge is not possible without root. CPU *frequency* is a different story, see
  *What the app process can read*.
- **No chip temperatures:** `/sys/class/thermal` is blocked for apps (and even for the adb
  shell). Only the battery temperature from `BatteryManager` and the `PowerManager` thermal
  status/headroom are available.
- **Memory scope:** an app cannot read the memory of other processes (`/proc/<pid>` is hidden,
  `getProcessMemoryInfo` only answers for the own process), so the "cached apps count as free"
  figure of the developer options cannot be reproduced; see *How memory is measured*.
- **Memory while stopped:** nothing is measured while the service is not running. If all
  indicators are switched off the service stops itself; re-enabling an indicator from the
  background restarts the service only when the app is opened next (Android 12+ restricts
  background foreground-service starts).
- **VPN:** while a VPN is active, `TrafficStats` counts traffic on both the tunnel and the
  underlying interface, so totals can be up to twice the real value.
- **Peak rates:** peaks are recorded for all networks combined, so they ignore the Wi-Fi/mobile
  filter.
- **Cached counters:** recent Android versions cache `TrafficStats` results for about a second, so
  every other 1 s reading can be stale. The sampler holds back an unchanged reading that follows
  traffic once and spreads the next reading over both intervals (see `Sampler`).
- **Notification shade icon:** on the API 37 emulator, System UI draws a generic icon in the
  expanded shade instead of the app's bitmap small icon. The status bar itself shows the live speed.
- **Measurement gaps:** nothing is measured while the service is not running (e.g. after a force
  stop until the app is opened again).
- **Battery current:** the API promises microamperes with "positive = charging", but OEMs differ
  in unit and sign. Small magnitudes are read as milliamperes and the sign follows the charging
  flag, so the figure can be off on exotic devices.
- **Per-app traffic:** the system groups it into blocks of about two hours, so today's list lags
  behind, and per-app mobile traffic needs Android 10 (older versions want a subscriber id).
- **Per-interface rates:** live only, on Android 12+. The history keeps the device totals.
- **Screen-on time:** with the screen off the service ticks every 30 s, so a transition is
  attributed up to 30 s late.
- **Thermal headroom:** the platform rate-limits the API; the app asks every 10 s.
- **Bluetooth battery:** only devices that report their level to Android (hands-free headsets
  via HFP, devices with the LE Battery Service — the same level the system's Bluetooth settings
  show). Watches such as Garmin report only to their own app, so they show no level. The start
  value comes from the non-SDK `BluetoothDevice.getBatteryLevel()` (reachable on the Pixel 8 Pro,
  API 37); later values from the `BATTERY_LEVEL_CHANGED` broadcast. Left/right/case levels of
  earbuds, the RSSI of connected devices and the audio codec are not available to apps.
- **Bluetooth connects:** recorded from paired devices only; an unpaired device (e.g. a
  stranger's pairing attempt) never enters the list, and ones recorded by older builds are
  dropped once their sessions age out. Connects are also caught while the service is not running (the ACL broadcasts may be
  received by a manifest receiver), disconnects too, but battery reports only while it runs.

## Permissions

| Permission | Kind | Used for |
|---|---|---|
| `POST_NOTIFICATIONS` | runtime dialog | the status bar notification itself |
| Usage Access (`PACKAGE_USAGE_STATS`) | system settings page | traffic by app from `NetworkStatsManager`; asked for on the Network page and in Settings |
| `QUERY_ALL_PACKAGES` | install-time | names and icons of the apps in that list (package visibility hides them otherwise) |
| `INTERNET` | install-time | the opt-in latency probe (one TCP connect to the configured host every 30 s while the screen is on; off by default) and speed tests the user starts by hand |
| `ACCESS_WIFI_STATE` | install-time, normal | Wi-Fi RSSI and link speed below Android 10 |
| `ACCESS_FINE_LOCATION` (with `ACCESS_COARSE_LOCATION`) | runtime dialog, optional | only the name of the connected Wi-Fi in speed test results: Android ties the SSID to the precise location permission and to location being on. Asked for only through its row on the Network page and in Settings; the app reads no position |
| `BLUETOOTH_CONNECT` ("Nearby devices") | runtime dialog, Android 12+ | the Bluetooth page: connects, disconnects, names and reported battery levels of paired devices; asked for on the Bluetooth page and in Settings. No `BLUETOOTH_SCAN`, no location |
| `BLUETOOTH` | install-time, up to Android 11 | the same below Android 12; since no dialog asks there, the Bluetooth switch starts off and recording is opt-in |
| `ACCESS_NETWORK_STATE`, foreground service, boot | install-time | network type, the measuring service, start after boot |

Without the latency switch and a tap on a speed test's Start (or on LibreSpeed's server picker,
which loads the server list) the app never opens a socket.

**Distribution.** cubic mon is distributed through F-Droid. `QUERY_ALL_PACKAGES`, Usage Access
and the `specialUse` foreground service would all need a declaration in the Play Console, and
Google approves `QUERY_ALL_PACKAGES` only for a few app categories; a Play release would need
the per-app list reworked first.

## Releases

cubic mon is available on [F-Droid](https://f-droid.org). F-Droid builds every version itself
from the `v*` tags of this repository and signs it with its own key; this repository holds one
commit per release. The listing (descriptions, changelogs, icon, screenshots) is in
`fastlane/metadata/android/`.

## Privacy

Everything the app measures stays on the phone. What leaves it:

- **Speed test** (only after a tap on Start): requests to the chosen server (LibreSpeed or the custom
  provider). The server sees the phone's IP address and the User-Agent `cubic-mon/<version>`;
  the upload phase sends random bytes, never stored data.
- **LibreSpeed server list**, fetched from librespeed.org when the server picker opens.
- **Location:** never read. The optional location permission only unlocks the Wi-Fi name, which
  stays in the local speed test history like everything else.
- **Latency probe** (off by default): one TCP connect to the configured host (default 1.1.1.1:53)
  every 30 s while the screen is on.
- **Android backup:** the history database and the settings are excluded from cloud backups
  (`data_extraction_rules.xml`, `backup_rules.xml`); a direct device-to-device transfer keeps the
  settings. The history moves only through the export in Settings, into a file the user picks.

## Speed test

A card on the *Network* page measures ping, download and upload on demand. Nothing runs in the
background and nothing is scheduled; a test starts only with a tap, and on mobile data only after
a confirmation, since it transfers as much as the link allows for about 16 s.

The card offers LibreSpeed only. A custom provider appears once its download URL is set in the
settings. The settings also describe other public test servers: for each one whether it is
proprietary and whether it tracks data, its URLs with a copy button to paste into the custom
provider, and a link to the operator's page. That information was checked in December 2026 and
can change; the app never contacts these servers unless the user sets one up. The results are shown five at a time, with older ones a
page away.

| Provider | Endpoints | Notes |
|---|---|---|
| LibreSpeed | the backend picked from `librespeed.org/backend-servers/servers.php`: `garbage.php?ckSize=25`, `empty.php` | open source, no tracking; https servers only |
| wilhelm.tel | `speedtest.wtnet.de/backend/garbage.php?ckSize=25`, `backend/empty.php` | the LibreSpeed instance of a German provider; described in the settings, set up as the custom provider |
| testdebit.info | `scaleway.testdebit.info/1G.iso`, upload as POST to `/` | a test server from the directory of the French community LaFibre.info, hosted by Scaleway; plain file transfers; described in the settings, set up as the custom provider |
| Custom | a download URL and an optional upload URL (POST) from the settings | any large file; a self-hosted LibreSpeed backend works too |

Not offered: Ookla (proprietary, tracking), fast.com (needs a token), M-Lab NDT7 (publishes every
measurement with the client IP in an open dataset), Cloudflare (proprietary, evaluates the
measurements).

How it measures: ping is the median of up to 10 small requests after a first one that sets up the
connection (2 s timeout each, 5 s for all), jitter the mean change between consecutive pings. A
custom URL is pinged with `Range: bytes=0-0`, since some file hosts never answer HEAD; a custom
LibreSpeed backend (`garbage.php` with `empty.php` as upload) is pinged at `empty.php`. Download
and upload each run 8 s over 4 parallel HTTPS connections, skip the first 2 s (TCP slow start,
TLS) and divide the bytes after that by the time; a phase ends early after 400 MB. One second
after a phase's end the remaining connections are closed, because writes have no timeout. An
upload the server never confirmed does not count. No cookies, no cache, `Accept-Encoding:
identity`, random upload data. Results (time, provider, server, network type, ping, jitter, rates,
bytes) go into the `speed_test` table (schema 8) and are part of the history export.

Since schema 10 a result also has a network name. On Wi-Fi it is the SSID, read once when the
test starts, if the location permission is granted and location is on. Every result's name can
be set, changed or removed by hand with the pencil next to it, which needs no permission.

## What the app process can read

Measured on 2026-11-07 on a Pixel 8 Pro (Android 17, API 37) with a throwaway instrumented test
that ran inside the app process (SELinux domain `untrusted_app`). Results from the adb shell are
*not* representative: the shell runs in its own domain and can read more than the app.

| Path / API | App process | Note |
|---|---|---|
| `/sys/devices/system/cpu/cpuN/cpufreq/scaling_cur_freq` | readable | all 9 cores, values change every sample |
| `/sys/devices/system/cpu/cpuN/cpufreq/cpuinfo_max_freq` | readable | |
| `/sys/devices/system/cpu/cpufreq/policy*` | listable | 3 clusters: `policy0` (cpu0–3), `policy4` (cpu4–7), `policy8` (cpu8) |
| `.../cpufreq/cpuinfo_cur_freq` | EACCES | use `scaling_cur_freq` |
| `/proc/stat`, `/proc/loadavg` | EACCES | no CPU load |
| `/sys/class/thermal/*` | EACCES | directory not even listable |
| `/proc/meminfo` | readable | used by the memory gauge |
| `PowerManager.getCurrentThermalStatus()` (API 29) | works | 0 at idle |
| `PowerManager.getThermalHeadroom(10)` (API 30) | works | ≈0.52 at idle |

Other OEMs may label `cpufreq` differently, so a frequency source must disable itself on the
first `EACCES` instead of crashing.

## Implemented metrics, and what is not possible

What the app measures and where each value comes from:

| Area | Metric | Source | Permission |
|---|---|---|---|
| Battery | level, charging, current, temperature, voltage; drain per hour (derived) | `BatteryManager`, sticky `ACTION_BATTERY_CHANGED` | none |
| Battery | screen-on time | the monitor loop | none |
| CPU | frequency share and per-cluster frequency | `cpufreq/policy*/scaling_cur_freq` | none |
| CPU | thermal status (API 29), thermal headroom (API 30) | `PowerManager` | none |
| Memory | used memory with bands, swap/zram, low-memory flag | `/proc/meminfo`, `ActivityManager` | none |
| Memory | free storage | `StatFs` | none |
| Network | throughput and history, per-interface rates (API 31) | `TrafficStats` | none |
| Network | Wi-Fi RSSI and link speed, mobile dBm and level | `NetworkCapabilities`, `WifiManager` (< API 29), `TelephonyManager` (API 28) | none |
| Network | data budgets per transport, monthly and daily, warnings at 80 % and 100 % | derived from the `DAY` tier | none |
| Network | traffic by app | `NetworkStatsManager` | Usage Access |
| Network | latency and packet loss | TCP connect probe, opt-in | `INTERNET` |
| Network | speed test (ping, jitter, download, upload) | HTTPS to LibreSpeed or the custom provider, manual | `INTERNET` |
| Bluetooth | on/off, connected count; per device last connect/disconnect, sessions, connected time, type, profiles, pairing | ACL and profile broadcasts, profile proxies, `BluetoothDevice` | `BLUETOOTH_CONNECT` |
| Bluetooth | last battery level and its history, drain per hour | `BATTERY_LEVEL_CHANGED` broadcast, `getBatteryLevel()` (non-SDK) | `BLUETOOTH_CONNECT` |

Not possible without root: CPU load (`/proc/stat`), chip temperatures (`/sys/class/thermal`),
GPU load, open connections (`/proc/net/*` blocked since Android 10), process lists.

## License

Copyright (C) 2026 [cubic meta](https://cubicmeta.de)

This program is free software: you can redistribute it and/or modify it under the terms of the
GNU General Public License as published by the Free Software Foundation, either version 3 of
the License, or (at your option) any later version. It is distributed in the hope that it will
be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
FITNESS FOR A PARTICULAR PURPOSE. See [LICENSE](LICENSE) for the full text.

The libraries it is built with (AndroidX, Jetpack Compose, kotlinx.coroutines and
[Vico](https://github.com/patrykandpatrick/vico)) are licensed under the Apache License 2.0.
