# NoSignalBeep

A lightweight Android utility app that monitors your cellular signal in the background and plays an audible alarm beep whenever your phone loses signal.

## Features
- **Background Foreground Service**: Keeps monitoring cellular `ServiceState` and signal bars even when the screen is off.
- **Instant Alarm Beep**: Uses Android `ToneGenerator` on `STREAM_ALARM` so you hear the beep when signal drops (`OUT_OF_SERVICE`, `EMERGENCY_ONLY`, `POWER_OFF`, or `0` bars).
- **Airplane Mode Aware**: Automatically pauses monitoring and suppresses beeps whenever Airplane Mode is turned on.
- **Silent & DND Aware**: Respects Silent, Vibrate, and Do Not Disturb modes so it won't beep when your phone is silenced.
- **Auto Tell Time (Tamil)**: Speaks the current time in Tamil (`ta-IN`) using Android Text-to-Speech on a configurable clock-aligned schedule (5m, 15m, 30m, or 1h), also paused in Silent / DND.
- **Voice-Activated Time & Timer**: Tap **Ask Time / Set Timer by Voice** or enable **Keep Listening (When App Open)** and say:
  - `"Time"` / `"What time"` / `"நேரம்"` / `"மணி"` → Speaks current time in Tamil
  - `"5 minutes"` / `"Timer 10 minutes"` / `"5 நிமிடம்"` → Sets a background reminder that beeps and speaks in Tamil when time is up
  - `"Cancel timer"` → Cancels the active reminder
- **Configurable Retry Interval**: Retries every 10 minutes by default (or once on drop, 30s, or 5s) until signal returns.
- **Test Beep Button**: Test the alert sound immediately from the main screen.
- **CI APK Build**: Includes a GitHub Actions workflow (`.github/workflows/build-apk.yml`) that runs unit tests and builds `app-debug.apk` automatically on push.

## Project Structure
- `app/src/main/java/com/utility/nosignalbeep/MainActivity.kt` — UI, runtime permissions (`READ_PHONE_STATE`, `POST_NOTIFICATIONS`), and service controls.
- `app/src/main/java/com/utility/nosignalbeep/SignalMonitorService.kt` — Foreground service listening to `TelephonyCallback` (API 31+) / `PhoneStateListener` (API 26–30).
- `app/src/main/java/com/utility/nosignalbeep/SignalStateEvaluator.kt` — Signal-loss evaluation and status formatting.
- `app/src/main/java/com/utility/nosignalbeep/BeepPlayer.kt` — `ToneGenerator` wrapper for playing the beep.

## Building Locally
Open `no-signal-beep` in Android Studio or run with Gradle 8.9 + JDK 17:
```bash
gradle testDebugUnitTest assembleDebug
```
