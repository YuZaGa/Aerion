# Gadgetbridge Live HR (Redmi Watch 2 Lite)

## Goal
Patch Gadgetbridge so **Redmi Watch 2 Lite** streams continuous live heart rate (e.g., for Zone 2 indoor cycling) instead of stopping after a single reading (`ONE_SHOT: true` → `false` in `XiaomiHealthService.java`).

## Repo
- Upstream: `https://codeberg.org/Freeyourgadget/Gadgetbridge`
- Related / useful tool: `https://github.com/Mino260806/miwtool`

## Next Steps
1. Clone the repo into this folder:
   ```powershell
   git clone https://codeberg.org/Freeyourgadget/Gadgetbridge.git
   ```
2. Open in Android Studio (Windows) or build via Gradle:
   ```powershell
   ./gradlew assembleDebug
   ```
3. Inspect `XiaomiHealthService.java` around `heartrate_test` / `Realtime stats consumer` (`ONE_SHOT`).
4. Install debug APK to connected device (`<device-serial>`):
   ```powershell
   adb -s <device-serial> install -r app/build/outputs/apk/debug/app-debug.apk
   ```
