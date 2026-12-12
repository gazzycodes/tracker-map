# Tracker Map

See which servers, companies and countries every app on your phone talks to, live, without root.

Tracker Map runs a local VPN on the phone. Traffic never leaves the device through us: the VPN only
looks at each connection (which app, which server name, how many bytes), then passes it on. Everything
it learns stays in a database on the phone.

![Pulse](docs/screenshots/01-pulse.png)

## What it does

| Screen | What you get |
| --- | --- |
| **Pulse** | A globe with live arcs to every country your phone is talking to, today's mobile data and its cost in rupees, connections, tracker share, companies, countries, phone privacy score. |
| **Apps** | Every app ranked by data, trackers, screen-off upload or score, with a 24-hour sparkline and tags for "changed in last update", "blocked", "quarantined". |
| **App detail** | Who the app talks to (a company web), each company with Block / Unblock, servers, versions with what each update added, permissions, per-app controls (block on mobile data, block with the screen off, daily data budget). |
| **Night** | A 24-hour dial of last night: what ran with the screen off and which apps were busy in your quiet hours. |
| **Alerts** | New trackers after an app update, uploads to unknown servers, screen-off bursts, data budget breaches, possible stalkerware. Each alert has one-tap actions. |
| **Spyware scan** | Checks installed apps against known stalkerware (package names, signing certificates, network indicators) plus behaviour: hidden icon, accessibility or notification access, screen-off uploads. |
| **Daily receipt** | A shareable card of yesterday: connections, trackers, companies, countries, night activity, data cost. |
| **Settings** | Data plan (₹ price, GB/day, days), blocking options, notifications, desktop view, community scores, CSV and PCAP export. |

Things most tracker apps don't do: alerts when an **update** adds trackers, a **night timeline**,
**data cost in rupees**, a **spyware scan** that also looks at behaviour, **quarantine** for newly
installed apps (no network until you allow it), **check before install** (share a Play Store link to
the app), a **desktop view** on your laptop over Wi-Fi, and optional **community scores** per app version.

All screenshots are in [docs/screenshots](docs/screenshots). They are rendered from the real Compose UI
with made-up data.

## Two builds

| Build | Where it goes | Blocking |
| --- | --- | --- |
| `foss` | GitHub / F-Droid / sideload | Everything, including blocking tracker companies inside an app |
| `play` | Google Play | Monitoring plus whole-app blocking only, because Play does not allow apps that block other apps' ads |

The difference lives in `app/src/foss` and `app/src/play` (`StoreConfig`).

## Install without a computer (cloud build)

Every push to `main` builds the debug APK on GitHub Actions and attaches it to a release
(`.github/workflows/build-apk.yml`). To rebuild by hand: Actions tab > Build APK > Run workflow.

On the phone:
1. Open the repo's **Releases** page in Chrome, signed in to GitHub (the repo is private), or in the GitHub app.
2. Open the newest build and tap the `.apk` file to download it.
3. Open the download. Android asks to allow installs from Chrome once: tap **Settings**, turn on
   **Allow from this source**, go back, tap **Install**.
4. If Play Protect warns about an unknown app, tap **More details > Install anyway**. It does this for any app not from the Play Store.

Later builds install over the old one as updates, because the build keeps the same signing key in the
Actions cache. If no build runs for 7 days, GitHub drops that cache; the next build then has a new key,
and the old app has to be uninstalled once first.

## Build and run on your phone (with Android Studio) (Moto Edge 50 Fusion, Android 14)

1. Install [Android Studio](https://developer.android.com/studio) (Ladybug or newer).
2. **File > Open** this folder. Let Gradle sync. It downloads Gradle 8.11.1, the Android plugin and the libraries.
3. On the phone: **Settings > About phone**, tap **Build number** 7 times. Then **Settings > System > Developer options**, turn on **USB debugging**.
4. Plug the phone in and accept the "Allow USB debugging" prompt.
5. In Android Studio pick the build variant **fossDebug** (View > Tool Windows > Build Variants) and press **Run**.

Or from a terminal:

```
./gradlew assembleFossDebug
adb install -r app/build/outputs/apk/foss/debug/app-foss-debug.apk
```

On first open, the app shows what it records and asks to start the VPN. Android then asks once to allow a
VPN connection. Also allow notifications so alerts can reach you.

Tips for the Moto Edge 50 Fusion:
- **Private DNS** (Settings > Network & internet > Private DNS) hides server names from any VPN app. Set it to
  **Off** or **Automatic** so the app can name servers. The Pulse screen reminds you when it's on.
- **Battery**: Settings > Apps > Tracker Map > App battery usage > **Unrestricted**, so Android doesn't stop the VPN at night.
- **Always-on VPN**: Settings > Network & internet > VPN > Tracker Map > gear icon > **Always-on VPN**.
- **Usage access** (optional): lets the app know which app is on screen. Settings shows a shortcut to grant it.

Only one VPN can run at a time on Android. If you use another VPN, Tracker Map pauses while it runs.

## Desktop view

Settings > Desktop view starts a small web page on the phone. Open the address it shows
(for example `http://192.168.1.23:8787/?key=…`) on a laptop on the same Wi-Fi. It only answers devices on
the local network, and only with the key.

## Project layout

```
core/        Pure Kotlin, no Android: packet parsing (IPv4/6, TCP, UDP, DNS, TLS SNI, QUIC),
             the flow engine, tracker/IP/country databases, detectors (update diff, night timeline,
             stalkerware scan, scores, receipt), blocking rules. Unit tested.
app/         The Android app.
  vpn/       TrackerVpnService: the local VPN, socket forwarding, blocking policy.
  apps/      AppCatalog: installed apps, versions, icons, permissions.
  data/      SQLite store (framework SQLite, no Room) and settings.
  work/      Background analysis, alerts, scheduled scans (JobScheduler), community client.
  notify/    Notifications.
  lan/       Desktop view web server.
  ui/        Jetpack Compose UI. No android.* imports here: screens take a Screens state and a UiActions interface.
  MainViewModel.kt, MainActivity.kt
app/src/main/assets/intel/   Offline data built by tools/data/build_assets.py (about 15 MB).
tools/data/  Script that builds the offline data, with its sources.
tools/verify/  A JVM-only Gradle build that tests core, compile-checks the app and renders screenshots
             without the Android SDK (see below).
docs/        Play Store notes, community server API, screenshots.
```

## Checking without Android Studio

`tools/verify` runs without the Android SDK, using Robolectric's `android-all` jar for Android classes,
Compose Multiplatform desktop for Compose, and small stand-ins for a few androidx classes:

```
cd tools/verify
gradle :core:test                          # unit tests
gradle :app:compileKotlin                  # compile-check the foss app
gradle :app:compileKotlin -Pflavor=play    # compile-check the Play app
gradle :shots:run                          # render the UI to shots/build/shots/*.png
```

This catches code errors, but it is not a substitute for running on a phone.

## Status

Built and checked here:
- Core engine and detectors: unit tests pass.
- The whole Android app (both builds) compiles against Android 15 classes and Compose.
- All screens render (see screenshots).

Not done yet:
- **Not yet run on a real phone.** Expect a round of fixes on first install, especially in the VPN forwarding.
- Google Play Billing for the Play build (`app/src/play/.../StoreConfig.kt`, marked TODO). Everything is unlocked until then.
- The community score server is not built. The app side is ready and off by default; see [docs/BACKEND.md](docs/BACKEND.md).
- Play Store listing and declarations: see [docs/PLAY_STORE.md](docs/PLAY_STORE.md).

## Data and licences

The offline data comes from open datasets. See [NOTICE.md](NOTICE.md). The tracker database is
CC BY-SA 4.0, so the derived `trackers.tsv` must stay under that licence and keep its attribution.
