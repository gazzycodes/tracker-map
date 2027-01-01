# Tracker Map

*Made by URUJ Labs.*

See which servers, companies and countries every app on your Android phone talks to, live, without root.
Get told when an update adds trackers, see what ran at night, and know what your mobile data costs.

Tracker Map runs a local VPN on the phone. Your traffic never goes to a server of ours: the VPN only looks
at each connection (which app, which server name, how many bytes) and passes it on. Everything it learns
stays in a database on the phone.

| Pulse | App page | Night | Alerts |
| --- | --- | --- | --- |
| ![Pulse](docs/screenshots/01-pulse.png) | ![App page](docs/screenshots/03-app-detail.png) | ![Night](docs/screenshots/04-night.png) | ![Alerts](docs/screenshots/05-alerts.png) |

| Year so far | Light look | Geek look |
| --- | --- | --- |
| ![A year of totals](docs/screenshots/11-year.png) | ![Light](docs/screenshots/12-light.png) | ![Geek](docs/screenshots/13-geek.png) |

More screenshots are in [docs/screenshots](docs/screenshots). They are drawn from the real app screens
with made-up data, so they can trail the newest build a little.

## Install

Android 10 or newer.

1. On your phone, open the [Releases page](https://github.com/gazzycodes/tracker-map/releases) and tap the
   newest build's `TrackerMap-N.apk` to download it.
2. Open the download. Android asks once to allow installs from your browser: tap **Settings**, turn on
   **Allow from this source**, go back and tap **Install**. This is the "unknown sources" setting that every app
   from outside the Play Store needs.
3. If Play Protect warns about an unknown app, tap **More details > Install anyway**.
4. Open Tracker Map. Three short screens explain what it records, then Android asks to allow a VPN connection.
5. A quick setup follows: your phone company and whether your plan has unlimited 5G, your data plan, and
   keeping the app running in the background. Every step can be skipped and run again from Settings.

New builds install over the last one as updates, and your history and blocks stay. Build 18 is the one exception.

### Moving from build 17 or older

Tracker Map is now made by URUJ Labs, and its ID changed to `com.urujlabs.trackermap`. Android treats it as a new app, so
build 18 installs beside the old one and starts empty. It finds the old app and walks you through the move.

1. Leave the old app where it is. Install build 18 and open it from the installer, with **Open**, as both apps look the same.
2. Tap **Bring your history across**, then **Open the old app**.
3. In the old app go to **More > Settings > Your data**. Tap **Export** and save the file. Back in the new app, tap **Pick the file**.
4. In the old app tap **Export CSV** and choose **Tracker Map**, then **Bring in**.
5. The new app compares every day with the files and says whether they match. Then go through the first screens to turn on
   monitoring. Android lets one app watch at a time, so the old one stops by itself. If the old app is your Always-on VPN,
   turn that off first.
6. Allow notifications, phone access (for 5G) and running in the background again; the setup shows the steps for your phone.
   Add the quick-settings tile and Always-on VPN again if you used them.
7. Go back to the move page, from the card on Pulse, and tap **Remove the old app**. It opens only once both files are in and match.

| Comes across | Stays behind |
| --- | --- |
| Totals for every day so far | Past alerts and the Ignored list |
| Single connections of the last 90 days, up to the newest 100,000 | Screen on and off times of past nights |
| Companies, countries and when each app first reached a server | Earlier versions of your apps and permission changes |
| Blocks, data limits, quarantined apps | Packet recordings and the last spyware scan |
| Data plan, night hours, alert choices, muted apps, look | Desktop view, community scores and packet recording, which start switched off |

Nothing counts twice: you can bring the same file in again, or stop halfway and start over. The same two files move
everything to a new phone: **Settings > Your data > Bring history in**.

## What it does

| Screen | What you get |
| --- | --- |
| **Pulse** | A globe with live arcs to every country your phone talks to, today's mobile data and what it cost, connections, tracker share, companies and a phone privacy score. Switch from Today to Week, Month, Year or All time for the totals so far and a chart. |
| **Apps** | Every app ranked by data, trackers, screen-off upload or score, with a 24-hour sparkline, and a search. |
| **App page** | Its own controls first: block always, on mobile data or with the screen off, quarantine, a daily data limit, and mute its alerts. Then who it talks to, company by company, with Block and Unblock for each; what each update added; and its servers. |
| **Night** | A 24-hour dial of last night: what ran with the screen off, and which apps were busy in your quiet hours. What counts as night is set at the top. |
| **Alerts** | New trackers after an app update, uploads to unknown servers, screen-off bursts, data limits passed, possible spyware. Ignore one and you can Undo, or bring it back later from the Ignored list. New servers have a list of their own. |
| **Spyware scan** | Checks apps against known stalkerware and also looks at behaviour: hidden icon, accessibility or notification access, uploads with the screen off. |
| **Receipt** | Your phone's day on one shareable card, plus a summary of the last 7 days. |
| **Search** | Find any app, company or server anywhere in your history. |
| **Settings** | The look (Dark, Light or Geek), your data plan, blocking, notifications, keep running in the background, desktop view, and export and import of your blocks and settings. |

### Your data plan, anywhere

Pick **Per day** (like a 2 GB a day pack), **Per month** (with the day it starts again) or **Unlimited**, in
your own currency. Turn on **My plan has unlimited 5G** and data used on 5G is shown on its own and left out of
your limit and cost (this needs phone access, only to tell 5G from 4G). Wi-Fi, hotspots and roaming are always
counted apart.

### Totals since you started

Single connections are kept for 90 days. What they add up to is kept for good: connections, connections to
trackers, blocked connections, data, and which companies and countries were reached. A company or country counts
once however often it was reached, so a year's figure isn't the sum of its months. Clear history removes the totals too.

### Motion and battery

The map turns for 20 seconds after you open Pulse and then rests; drag it to turn it yourself. A dot runs along a line
when an app connects to that country. Nothing is drawn while the app is off screen, and nothing moves with
Android's "Remove animations" or battery saver on.

## How it compares

These are good apps, and several are older and more mature than Tracker Map. This is what each one focuses on
and what Tracker Map adds.

| App | What it's best at | What Tracker Map adds |
| --- | --- | --- |
| [TrackerControl](https://github.com/TrackerControl/tracker-control-android) | Blocking tracker companies per app, with an open tracker list | Alerts when an update adds trackers, the night view, data cost, the spyware scan |
| [NetGuard](https://github.com/M66B/NetGuard) | A simple no-root firewall per app, on Wi-Fi or mobile data | Company and country view of every connection, update alerts, night view |
| [RethinkDNS](https://github.com/celzero/rethink-app) | Firewall plus DNS blocklists and proxies | Update alerts, night view, data cost per plan, spyware scan |
| DuckDuckGo App Tracking Protection | One switch that blocks trackers in other apps | Choosing what to block per app and per company, and seeing every server, not only trackers |
| [PCAPdroid](https://github.com/emanuele-f/PCAPdroid) | Capturing and inspecting traffic, PCAP export | A plain-language view for non-experts: owners, countries, scores, alerts (PCAP export is here too) |
| [Exodus Privacy](https://exodus-privacy.eu.org) | Listing tracker libraries inside an app before you install it | What an app actually does on the network once installed, and how that changes with each update |

Things we haven't seen together in one app: alerts when an **update adds trackers**, a **night timeline**,
**data cost on your own plan**, a **spyware scan that looks at behaviour**, **quarantine** for newly installed
apps, **check before install** (share a Play Store link to the app), a **desktop view** over Wi-Fi, and a
shareable **daily receipt**.

## Help test it

1. Install the newest build as above and leave monitoring on for a day and a night.
2. Things worth trying:
   - Open apps you use every day, then look at their page: which companies and countries show up?
   - Turn on **Block known trackers** in Settings for a day and note any app that stops working.
   - Block one company on an app's page and check the app still does what you need.
   - Quarantine a new app before you open it.
   - Switch between Wi-Fi and mobile data, and turn Private DNS on and off.
   - The next morning, open **Night** to see what ran while you slept.
3. Tell us what broke or felt confusing in [Issues](https://github.com/gazzycodes/tracker-map/issues). Your phone
   model, Android version and a screenshot help a lot. Leave out anything private that shows on screen.

Tips:
- **Battery**: Settings in the app shows whether Android may stop Tracker Map to save battery. On Motorola,
  Xiaomi, Samsung and OnePlus phones also set the app's Battery to **Unrestricted**. If Android stops monitoring
  anyway, Tracker Map turns itself back on within about 15 minutes when it's allowed to, or tells you with a
  notification, and Settings shows when it last happened.
- **Private DNS** works alongside Tracker Map. Your Private DNS server shows up with its name and "(your Private DNS)".
- Only one VPN can run at a time on Android. If you turn on another VPN, Tracker Map pauses.
- **Always-on VPN** is the strongest way to keep it running, because Android itself restarts it:
  Settings > Network & internet > VPN > Tracker Map > gear icon > Always-on VPN. The app's Settings shows whether it's on.

## Two builds

| Build | Where it goes | Blocking |
| --- | --- | --- |
| `foss` | GitHub releases, sideload | Everything, including blocking tracker companies inside an app |
| `play` | Google Play (later) | Monitoring plus whole-app blocking only, because Play doesn't allow apps that block other apps' ads |

The difference lives in `app/src/foss` and `app/src/play` (`StoreConfig`).

## Build it yourself

Every push to `main` builds the APK on GitHub Actions and publishes it as a release
(`.github/workflows/build-apk.yml`). Emulator tests on Android 10, 13, 14 and 15 run by hand before a release
(`.github/workflows/e2e.yml`), the switch from build 17 runs on a `switch-*` branch (`switch.yml`), and every other branch gets a quick compile check.

With Android Studio (Ladybug or newer): open this folder, pick the build variant **fossDebug** and press Run.
From a terminal:

```
./gradlew assembleFossDebug
adb install -r app/build/outputs/apk/foss/debug/app-foss-debug.apk
```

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
  data/      SQLite store, settings, backup.
  move/      Brings history in from files, and retires the app under its earlier ID.
  work/      Background analysis, alerts, scheduled scans, community client.
  notify/    Notifications.
  lan/       Desktop view web server.
  ui/        Jetpack Compose UI.
app/src/androidTest/   End-to-end tests that drive the real app and real traffic on an emulator.
tools/data/  Script that builds the offline data, with its sources.
docs/        Play Store notes, community server API, screenshots.
```

## Status

- Earlier builds ran daily on a real phone (Moto Edge 50 Fusion, Android 14). Each release passes the emulator suite on Android 10, 13, 14 and 15.
- Not done yet: Google Play billing for the Play build, the community score server ([docs/BACKEND.md](docs/BACKEND.md)),
  and the Play Store listing ([docs/PLAY_STORE.md](docs/PLAY_STORE.md)).

## Licence

The code's licence is still to be chosen. Until a licence file is added, the usual copyright rules apply, so
please ask before reusing the code. The offline data comes from open datasets with their own licences; see
[NOTICE.md](NOTICE.md).
