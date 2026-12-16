# Aerion

**Aerion** is a distraction-free, offline-first personal fitness cockpit for indoor cycling and long-term aerobic conditioning. It is a standalone Android app (Kotlin + Jetpack Compose + Material 3) built around continuous live heart-rate streaming from a **Redmi Watch 2 Lite** over BLE.

- **Core ride question:** *"Am I exercising at the right intensity, and how is the session progressing?"*
- **Core long-term question:** *"Is my fitness improving at comparable workloads?"*

All data stays on the device in a local SQLite database. There is no account, no cloud backend, and no analytics.

## Features

- **Ride** — large live BPM readout, configurable target HR range with zone gauge, session timer/laps, HR trace graph with target band, on-watch buzz and phone alerts, manual resistance levels with shift coaching, dark OpenStreetMap tile map with 2D navigation follow-zoom, multi-GPX route library, crash-safe session checkpointing.
- **Health** — watch health dashboard (Heart Rate, Sleep, Stress, SpO2, Activity) with Day/Week/Month detail views, charts, measured-vs-reference framing, sleep stages, stress distribution, local deterministic insights.
- **Today** — weekly target progress, 7-day TRIMP load, resting HR, sleep, daily activity, subjective check-in, manual workouts.
- **Trends** — average HR bars, 28-day consistency heatmap, Ride A/B compare, resting HR and sleep rolling trends, aerobic efficiency estimate.
- **History** — saved rides with detail view, CSV export, FIT export/import, decoded watch workouts with GPS and per-second details, search/filter.
- **Settings** — watch pairing (MAC + auth key), target HR and weekly goal, GPX route library, full JSON backup/restore, health CSV export, coach snapshot export, Health Connect export, SpO2 capability status, data-quality diagnostics.

Measured values and estimates are clearly distinguished in the UI.

## Project layout

- `aerion/` — the standalone Android app (Gradle project, `app.aerion`).
- `PRD.md` — product requirements and current feature status.
- `ROADMAP.md` — remaining work and verification notes.
- `NOTES_AND_FINDINGS.md` — hardware, protocol, and live-HR findings.
- `LICENSE`, `NOTICE` — AGPL-3.0 license and third-party attribution.

The original Gadgetbridge checkout used as a reference during development is not part of this repository.

## Build

Requirements: JDK 17+ (Android Studio's bundled JDK works) and the Android SDK (`compileSdk 36`).

```powershell
cd aerion
.\gradlew.bat assembleDebug
.\gradlew.bat testDebugUnitTest
```

On Linux/macOS use `./gradlew` instead. If the Android SDK is not found automatically, create `aerion/local.properties` with `sdk.dir=<path-to-android-sdk>` (this file is git-ignored).

The debug APK is written to `aerion/app/build/outputs/apk/debug/app-debug.apk`.

## Hardware scope

Current target hardware is the Redmi Watch 2 Lite paired over BLE using the Xiaomi V1 protocol. Cadence/resistance hardware (ESP32) and cloud AI coaching are explicitly out of scope for now.

## License & attribution

Aerion is licensed under the **GNU Affero General Public License v3.0** — see [LICENSE](LICENSE).

The Xiaomi BLE transport/auth layer, Xiaomi health/workout parsers, and protobuf schemas are ported from [Gadgetbridge](https://codeberg.org/Freeyourgadget/Gadgetbridge) (AGPL-3.0). See [NOTICE](NOTICE) for details.
