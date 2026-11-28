# Sparki Control for Android

Native Android controller for Sparki's ArcBotics Bluetooth Classic serial module. It provides paired-device selection, authenticated SPP, hold-to-drive arrows, live ultrasonic range, five raw IR sensor meters, an obstacle indicator, manual/auto/scan mission modes, and English push-to-talk commands.

## Requirements

- Sparki with the ArcBotics Bluetooth serial module, paired to the phone in Android Bluetooth settings (the legacy default PIN may be `0000`; change it in the module if supported).
- The matching firmware in `../sparki_bt_controller/sparki_bt_controller.ino` uploaded over USB.
- Android Studio with Android SDK Platform 35 and JDK 17.

## Open and install

1. Open this `sparki_android` directory in Android Studio.
2. Allow Gradle sync to download the Android Gradle Plugin and Kotlin plugin. Choose JDK 17 if Studio asks.
3. Connect the Samsung phone by USB with Developer Options and USB debugging enabled; or build a debug APK with **Build > Build APK(s)** and install it on the phone.
4. Pair the ArcBotics Bluetooth module in system Bluetooth settings first. Close the serial-terminal app so it releases the Bluetooth connection. The controller requests authenticated RFCOMM and does not fall back to an insecure socket.
5. Open Sparki Control, tap **Connect**, grant Nearby devices and microphone permissions when prompted, then choose the paired ArcBotics device.

## Build online with GitHub Actions

The repository includes `.github/workflows/android-debug.yml`. Push the project to a GitHub repository, then open **Actions → Build Sparki Android APK → Run workflow**. The workflow installs JDK 17, Android SDK platform/build tools, and Gradle 8.9 in a hosted runner, builds the debug APK, and stores it as the `sparki-control-debug` artifact for seven days. A push changing files under `sparki_android/` also starts a build. Download the artifact from the completed workflow run and install the APK on the S24 Ultra. GitHub Actions can compile and package the app; Bluetooth and voice still need to be exercised on the physical phone and robot.

The project uses only Android platform UI and APIs; it has no external UI libraries. The Android app connects over the standard Bluetooth SPP RFCOMM UUID and uses the matching 9600 baud serial firmware protocol. Secure RFCOMM relies on the phone and module's Bluetooth bond; it is not a separate application-level cryptographic challenge protocol.

## Controls

- Hold an arrow to move. The app sends the direction every 100 ms and sends `S` on release, app pause, or Stop.
- `MANUAL` sends `M`; `AUTO AVOID` sends `A`; `SCAN MISSION` sends `X`. Auto and Mission remain disabled until the firmware reports the edge guard as armed. Stop sends `S` and returns to Manual.
- Before using Auto or Mission, set Sparki fully on the intended safe floor, keep it away from edges, then tap **CALIBRATE FLOOR** and confirm. Wait for **EDGE GUARD · ARMED**. Calibration is lost at firmware restart and should be repeated after changing floors. On an edge alert, the firmware stops and permits reverse escape; confirm the robot is back on safe floor before resuming.
- Auto Avoid travels forward until the center range is 18 cm or less, then stops and scans left/center/right, turns away from the nearer blocked side, and resumes. Scan Mission drives forward for five seconds, stops for one left/center/right scan, and repeats until the 60-second limit. A close reading can stop it early for safety but does not trigger an unscheduled scan. Stop aborts either mode. These are bounded demo behaviors, not mapping or guaranteed collision avoidance.
- While connected, the app sends `H` heartbeats every 200 ms. Auto and mission stop and return to Manual if heartbeats are lost for 800 ms. Manual motion retains its 450 ms direction-command timeout.
- Voice accepts English phrases containing `forward`/`ahead`, `back`/`reverse`, `left`, `right`, `stop`/`halt`, `auto`/`avoid`/`explore`, `mission`/`scan`/`survey`, or `manual`/`control`. A spoken direction stays active until another voice command or Stop. Say “stop” to stop any mode. The voice panel reports whether the phone mic detected sound and displays a specific speech-service error if recognition fails.
- The top card shows live distance and recent range history. `— / NO ECHO` corresponds to firmware distance `-1`. The five IR meters show raw readings from 0 to 1015; amber indicates above 500 for visibility only. Calibrate the IR sensors for the floor before using them for robot decisions.

## Firmware contract

The controller uses single ASCII bytes: `F`, `B`, `L`, `R`, `S`, `A`, `M`, `X` (scan mission), `C` (floor calibration), and `H` (heartbeat). Firmware telemetry is newline-delimited:

```text
T,distance_cm,edgeL,lineL,lineC,lineR,edgeR,mode,missionState,missionCycles,edgeStatus
```

`edgeStatus` reports `UNCALIBRATED`, `CAL_FAILED`, `ARMED`, or `EDGE_STOP`. The firmware uses the two edge sensor readings to stop on a sustained low reflectance reading; validate sensor polarity on the robot's actual safe floor and edge surface before trusting this as fall protection.

Keep Stop visible and test mission mode at low speed in a clear floor area. Bluetooth pairing still uses the module's PIN; a common default PIN is weak, so change it if the module supports that setting and remove pairings you no longer use.

## Current build environment

This workspace did not have Android Studio, Gradle, an Android SDK, or `adb` installed, so an APK could not be produced here. Open the project in Android Studio on your development machine to sync and build it. If Android Studio reports a source/build error, share the Build output and I can fix it.
