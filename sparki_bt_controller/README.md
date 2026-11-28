# Sparki Bluetooth Controller

Starter firmware and build plan for a Samsung Android phone controlling a Sparki over its ArcBotics Bluetooth serial module.

## Hardware and setup

This expects the ArcBotics Bluetooth Classic serial add-on plugged into Sparki's expansion port (TX, RX, GND, VCC). It uses `Serial1` at 9600 baud. Pair the module in Android Settings first; ArcBotics documents the pairing PIN as `0000`. Do not use the Bluetooth link to upload firmware: upload over USB.

In Arduino IDE, select the Sparki/Servotor32 board package and the Sparki library that already compiled your RGB example. Open `sparki_bt_controller.ino`, connect by USB, select the Sparki serial port and upload. If the standalone rainbow sketch compiled, that confirms the core and library are present; still select the same Sparki board entry for this sketch.

## Bring-up sequence

1. Put Sparki on the floor in a clear area, with charged batteries. Keep it away from table edges.
2. With wheels lifted, pair/connect using a Bluetooth Classic serial terminal app and send `S`. The firmware emits `READY,1` and then telemetry lines.
3. Send `F`, `B`, `L`, `R` one at a time. `S` stops. Send each command briefly; this first proves the link and motor direction.
4. Test on the floor at low speed. The app must repeat the selected direction while a button is held and send `S` on release. The firmware stops if direction commands stop arriving for 450 ms.
5. Put a box in front of the ranger and check that forward is blocked inside the 18 cm threshold. Tune `OBSTACLE_CM` for your robot and stopping distance.
6. Send `A` to try autonomous obstacle avoidance; send `M` or `S` to stop auto mode and return to manual control. Tune `AUTO_TURN_MS` on the actual floor. This timed turn is approximate and is a demo behavior, not localization.

## Bluetooth protocol

Commands are single ASCII characters; newline is not required:

| Byte | Action |
|---|---|
| `F`, `B`, `L`, `R` | Drive in that direction while the app refreshes the command |
| `S` | Stop |
| `A` | Autonomous obstacle avoidance |
| `M` | Manual mode, stopped |

Telemetry is one newline-terminated CSV record every 200 ms:

```text
T,distance_cm,edgeL,lineL,lineC,lineR,edgeR,mode
```

The ranger's `-1` reading means no valid echo; the display should show “Out of range” rather than a negative distance. The reflectance sensors are reported as raw values (roughly 0–1015). Calibrate the edge/line threshold on your actual floor before using those readings to trigger movement. The starter does not drive from IR readings because black/white readings depend on the surface and calibration.

## Android app: quickest hackathon route

Use MIT App Inventor for a native Android build. Create a screen with:

- Header: Connect button, connection state, current mode and last command.
- Upper half: large distance number, “clear / obstacle / out of range” indicator, and five compact raw IR sensor bars.
- Lower half: large Up, Left, Stop, Right, Down controls; a Manual/Auto toggle; push-to-talk button and last recognized phrase.

Add non-visible `BluetoothClient`, `Clock`, and `SpeechRecognizer` components. In BluetoothClient set the delimiter byte to 10 (line feed). After Android Settings pairing, populate a device picker from `BluetoothClient.AddressesAndNames`; connect using the selected address. Handle the connect result and only enable drive controls when connected. On Android 12+, a native app that connects to an already-paired Bluetooth device needs the runtime `BLUETOOTH_CONNECT` permission; scanning inside the app also needs `BLUETOOTH_SCAN`. Pairing in Settings first avoids implementing scanning for the first version.

For each direction button, on touch-down set `activeCommand` and send that one character. Use a Clock at 100 ms to resend `activeCommand` while held; on touch-up send `S` and clear the active command. Also send `S` when the app disconnects or leaves the controller screen. The robot timeout is a second stop path if the app crashes or radio drops.

In a Clock event, read complete newline-delimited records while BluetoothClient reports data available. Split each `T,...` line on commas, validate the field count, parse distance and sensor integers, then update the labels/bars. Ignore `READY,1` and malformed/partial lines. Keep telemetry at the firmware's 5 Hz rate; avoid blocking waits in UI events.

For voice, use push-to-talk with Android speech recognition. Map only a small allow-list: “forward”, “back”, “left”, “right”, “stop”, “auto”, “manual”. Send the same protocol bytes as the buttons. Show what was recognized and make stop immediately available. Treat voice as a discrete command, not an indefinite movement hold: use a short movement lease (for example 400 ms) and require repeated confirmation or say “stop”; safest first demo maps a voice direction to a short movement pulse then stop. Speech recognition availability may depend on device language, speech service, internet and venue noise, so rehearse it at the event.

App Inventor block names change occasionally. The BluetoothClient contract is the essential part: connect to the paired device, send a text byte, receive through LF, and check the connection result. Verify the actual Android 14/15 permissions on the S24 Ultra during first install.

## Suggested demo order

1. Show the connection and live distance changing as you move a hand in front of Sparki.
2. Drive with the arrows and release to stop.
3. Demonstrate the obstacle stop while driving forward.
4. Switch to Auto and show it turning away from an obstacle.
5. Finish with one voice command in a quiet area.

The strongest additions after this baseline are a calibrated line-follow mode, edge/cliff warning indicators after threshold calibration, and a short repeatable “explore and report” behavior. Keep the stop control and connection feedback visible throughout.
