# Aerion

**Aerion** is an offline-first Android app (Kotlin, Jetpack Compose, Material 3) I built as a distraction-free cockpit for indoor cycling and long-term aerobic training. It streams live heart rate straight from a **Redmi Watch 2 Lite** over BLE.

I built it to answer two simple questions:

* **During a ride:** *"Am I in the right zone, and how is this session going?"*
* **Over time:** *"Is my fitness actually improving at the same workload?"*

Everything stays on your device in a local SQLite database. No accounts, no cloud backend, no analytics.

## Screenshots

Captured on a Xiaomi Pad 6.

| Ride cockpit | Ride map |
| --- | --- |
| ![Ride cockpit](docs/screenshots/01-ride-cockpit.png) | ![Ride map](docs/screenshots/01-ride-map.png) |
| **Today** | **Trends** |
| ![Today overview](docs/screenshots/02-today.png) | ![Trends](docs/screenshots/04-trends.png) |
| **Rides** | **Settings** |
| ![Rides history](docs/screenshots/05-history.png) | ![Settings](docs/screenshots/06-settings.png) |

## Why I built this (and how Gadgetbridge made it possible)

It started with an annoying question: the Redmi Watch 2 Lite displays live heart rate on its own screen, so why couldn't I stream it to my phone while cycling?

[Gadgetbridge](https://codeberg.org/Freeyourgadget/Gadgetbridge) already knew how to speak the watch's language — the Xiaomi BLE V1 protocol, auth handshake, and health data parsers (`ACTIVITY_DAILY`, sleep, spot checks, workouts). Using it as a test bench, I pulled the watch auth key from Mi Fitness logs, paired it, and watched logcat to see what was actually coming over the wire.

Turns out, it came down to one line of code. The watch *was* sending realtime stats on command `00000051`, but Gadgetbridge's `XiaomiHealthService` treated it as a one-shot request: it set `ONE_SHOT: true`, read a single packet, and immediately closed the listener. The hardware could stream continuously; the app was just hanging up after the first reading.

I patched `XiaomiHealthService` to keep the stream open, threw together a quick `LiveHeartRateActivity` with Zone 2 color feedback, and put it on my phone. Once readings started coming in every second, I knew the watch could handle everything I needed.

At that point, maintaining a fork of Gadgetbridge stopped making sense. It's a huge multi-device project built for a completely different purpose, and I just wanted a clean, modern cycling cockpit. So I pulled out the proven Xiaomi protocol layer (BLE transport, auth, crypto, parsers, and protobuf schemas) and built Aerion from scratch around it in Kotlin and Jetpack Compose.

Full credit goes to the Gadgetbridge project for making this possible in the first place. Because Aerion reuses that extracted protocol layer, it's also licensed under AGPL-3.0. See [NOTICE](NOTICE) for exact attribution.

## What it does

* **Ride** — big live BPM readout, target HR range with a zone gauge, timer/laps, HR trace graph, on-watch buzz and phone alerts, manual resistance levels with shift coaching, dark OpenStreetMap tiles with follow-zoom, a multi-GPX route library (including a built-in Paris Seine riverside demo route), and crash-safe session checkpointing.
* **Health** — watch health dashboard (Heart Rate, Sleep, Stress, SpO2, Activity) with Day/Week/Month views, sleep stages, stress distribution, and local deterministic insights.
* **Today** — weekly target progress, 7-day TRIMP load, resting HR, sleep, daily activity, quick check-ins, and manual workouts.
* **Trends** — average HR bars, 28-day consistency heatmap, Ride A/B comparison, rolling resting HR and sleep trends, and aerobic efficiency estimates.
* **History** — saved rides with detail views, CSV export, FIT export/import, decoded watch workouts with GPS and per-second data, plus search/filter.
* **Settings** — watch pairing (MAC + auth key), target HR and weekly goal, GPX route library, full JSON backup/restore, health CSV, coach snapshot, and Health Connect exports, SpO2 capability status, and data-quality diagnostics.

Anywhere the UI shows an estimate instead of a raw measurement, it's clearly labeled.

## Repo layout

* `aerion/` — standalone Android app (`app.aerion`).
* `docs/screenshots/` — screenshots used in this README.
* `LICENSE`, `NOTICE` — AGPL-3.0 license and third-party attribution.

(My original Gadgetbridge reference checkout isn't included here.)

## Building from source

You'll need JDK 17+ (Android Studio's bundled JDK works fine) and the Android SDK (`compileSdk 36`).

```powershell
cd aerion
.\gradlew.bat assembleDebug
.\gradlew.bat testDebugUnitTest
```

On Linux or macOS, swap in `./gradlew`. If Gradle can't find the Android SDK automatically, add `aerion/local.properties` with `sdk.dir=<path-to-android-sdk>` (it's git-ignored).

You'll find the debug APK at `aerion/app/build/outputs/apk/debug/app-debug.apk`.

## Hardware scope

Right now, Aerion targets the **Redmi Watch 2 Lite** over BLE using the Xiaomi V1 protocol. The watch firmware caps passive background HR sampling at one minute, so getting ~1-second updates requires an active live session. External cadence/resistance sensors (ESP32) and cloud AI coaching are intentionally out of scope for now.

## License & attribution

Licensed under the **GNU Affero General Public License v3.0** — see [LICENSE](LICENSE).

The Xiaomi BLE transport/auth layer, health/workout parsers, and protobuf schemas are ported from [Gadgetbridge](https://codeberg.org/Freeyourgadget/Gadgetbridge) (AGPL-3.0). See [NOTICE](NOTICE) for details.
