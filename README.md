# Aerion

**Aerion** is an offline-first Android app (Kotlin, Jetpack Compose, Material 3) I built as a distraction-free cockpit for indoor cycling and long-term aerobic training. It streams live heart rate straight from a **Redmi Watch 2 Lite** over BLE.

I built it to answer two simple questions:

* **During a ride:** *"Am I in the right zone, and how is this session going?"*
* **Over time:** *"Is my fitness actually improving at the same workload?"*

Everything stays on your device in a local SQLite database. No accounts, no cloud backend, no analytics.

## Screenshots

Captured on a Xiaomi Pad 6 running the redesigned adaptive tablet UI.

| Home | Health |
| --- | --- |
| ![Home overview](docs/screenshots/01-home.png) | ![Health dashboard](docs/screenshots/02-health.png) |
| **Sleep stages** | **Heart rate detail** |
| ![Sleep stages](docs/screenshots/03-sleep.png) | ![Heart rate detail](docs/screenshots/04-heart-detail.png) |
| **Ride hub** | **Ride cockpit** |
| ![Ride hub](docs/screenshots/05-ride-hub.png) | ![Ride cockpit](docs/screenshots/06-ride-cockpit.png) |
| **Ride World** | **Trends** |
| ![Ride World](docs/screenshots/07-ride-world.png) | ![Trends](docs/screenshots/08-trends.png) |
| **Ride history** | **Profile & settings** |
| ![Ride history](docs/screenshots/09-history.png) | ![Profile & settings](docs/screenshots/10-profile-settings.png) |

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

## Sleep staging model

The Redmi Watch 2 Lite doesn't send sleep-stage packets — only 1 Hz motion, heart rate, and sparse RR data. **Aerion Sleep v1.2** estimates stages fully offline on-device with an open, pure-Kotlin model: 300×4 LightGBM trees over 127 motion/HR/time/missingness features on 60-second epochs, followed by a 4×4 Viterbi decoder. It ships as a 388 KB gzipped ASM1 asset (`aerion_sleep_v1_2.bin`) with no TFLite or native libraries, and falls back to the pure-Kotlin heuristic estimator if the model fails to load. The old Xiaomi-derived stage engine was removed from the app because it was proprietary and wake-blind in testing.

### Aerion Sleep v1.2

- **Why v1.2 replaced v1.1:** every BIDSleep training night is trimmed to start at its first valid sleep epoch, removing leading pre-sleep Wake so feature time `t = 0` matches the Redmi Watch `type-2` `fall_asleep` sleep-clip boundary. This removes the learned start-of-session Wake prior that produced the Dec 18 opening-hour Wake block.
- **Selected configuration:** `fixed_enmo` quantization with `sqrt` class weighting and Viterbi λ = 0.25, chosen on the same 5-fold subject-wise GroupKFold BIDSleep splits (λ swept on BIDSleep OOF only; Walch evaluation-only).
- **Rejected alternative:** removing the six `ctx_*` session-position features cost −0.073 BIDSleep κ and collapsed Deep/REM predictions.
- **Trimmed-onset Walch zero-shot vs v1.1:** κ 0.3959 → 0.4214; accuracy 60.22% → 62.78%; Wake precision/F1 0.424/0.320 → 0.730/0.365; WASO MAE 16.23 → 15.06 min; Deep/Light/REM MAE 50.7/70.6/50.3 → 47.4/66.1/49.0 min.

Research artifacts, scripts, and reports are in `sleep-research/aerion-sleep-v1.2/` and `SLEEP_MODEL.md`. This is research-grade validation against EEG-derived/PSG labels on public datasets, not a medical-grade claim; accuracy on Redmi watch recordings has not been validated against PSG.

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
