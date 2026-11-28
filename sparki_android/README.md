# Sparki Control for Android

Native Android controller for Sparki's ArcBotics Bluetooth Classic serial module. It provides paired-device selection, hold-to-drive arrows, live ultrasonic range, five raw IR sensor meters, an obstacle indicator, manual/auto mode, and English push-to-talk commands.

## Requirements

- Sparki with the ArcBotics Bluetooth serial module, paired to the phone in Android Bluetooth settings (PIN `0000` if requested).
- The matching firmware in `../sparki_bt_controller/sparki_bt_controller.ino` uploaded over USB.
- Android Studio with Android SDK Platform 35 and JDK 17.

## Open and install

1. Open this `sparki_android` directory in Android Studio.
2. Allow Gradle sync to download the Android Gradle Plugin and Kotlin plugin. Choose JDK 17 if Studio asks.
3. Connect the Samsung phone by USB with Developer Options and USB debugging enabled; or build a debug APK with **Build > Build APK(s)** and install it on the phone.
4. Pair the ArcBotics Bluetooth module in system Bluetooth settings first. Close the serial-terminal app so it releases the Bluetooth connection.
5. Open Sparki Control, tap **Connect**, grant Nearby devices and microphone permissions when prompted, then choose the paired ArcBotics device.

## Build online with GitHub Actions

The repository includes `.github/workflows/android-debug.yml`. Push the project to a GitHub repository, then open **Actions → Build Sparki Android APK → Run workflow**. The workflow installs JDK 17, Android SDK platform/build tools, and Gradle 8.9 in a hosted runner, builds the debug APK, and stores it as the `sparki-control-debug` artifact for seven days. A push changing files under `sparki_android/` also starts a build. Download the artifact from the completed workflow run and install the APK on the S24 Ultra. GitHub Actions can compile and package the app; Bluetooth and voice still need to be exercised on the physical phone and robot.

The project uses only Android platform UI and APIs; it has no external UI libraries. The Android app connects over the standard Bluetooth SPP RFCOMM UUID and uses the matching 9600 baud serial firmware protocol.

## Controls

- Hold an arrow to move. The app sends the direction every 100 ms and sends `S` on release, app pause, or Stop.
- `MANUAL` sends `M`; `AUTO AVOID` sends `A`. Arrows are disabled in Auto because the firmware ignores manual directions in that mode. The Stop button sends `S` and returns to Manual.
- Voice accepts English phrases containing `forward`/`ahead`, `back`/`reverse`, `left`, `right`, `stop`/`halt`, `auto`/`avoid`/`explore`, or `manual`/`control`. A spoken direction stays active until another voice command or Stop; the app refreshes it every 100 ms so the firmware's 450 ms disconnect timeout remains effective. Say “stop” to stop motion or auto mode. The voice panel reports whether the phone mic detected sound and displays a specific speech-service error if recognition fails.
- The top card shows live distance and recent range history. `— / NO ECHO` corresponds to firmware distance `-1`. The five IR meters show raw readings from 0 to 1015; amber indicates above 500 for visibility only. Calibrate the IR sensors for the floor before using them for robot decisions.

## Firmware contract

The controller expects single ASCII command bytes `F`, `B`, `L`, `R`, `S`, `A`, and `M`. Firmware telemetry must be newline-delimited:

```text
T,distance_cm,edgeL,lineL,lineC,lineR,edgeR,mode
```

The firmware timeout remains a backup stop if the phone loses Bluetooth while driving. Keep the stop control visible and test movement at low speed in a clear floor area.

## Current build environment

This workspace did not have Android Studio, Gradle, an Android SDK, or `adb` installed, so an APK could not be produced here. Open the project in Android Studio on your development machine to sync and build it. If Android Studio reports a source/build error, share the Build output and I can fix it.
