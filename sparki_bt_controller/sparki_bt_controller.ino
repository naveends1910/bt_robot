#include <Sparki.h>

// Sparki's expansion-port Bluetooth module is a Bluetooth Classic serial link.
// Keep this baud rate matched to the module and Android app (ArcBotics default: 9600).
const unsigned long COMMAND_TIMEOUT_MS = 450;
const unsigned long RANGE_INTERVAL_MS = 100;
const unsigned long TELEMETRY_INTERVAL_MS = 200;
const unsigned long AUTO_TURN_MS = 450; // Tune on your floor; this is not a precise angle.
const int OBSTACLE_CM = 18;

enum Mode { MANUAL_MODE, AUTO_MODE };
enum AutoState { AUTO_DRIVE, AUTO_TURN };

Mode mode = MANUAL_MODE;
AutoState autoState = AUTO_DRIVE;
char manualCommand = 'S';
unsigned long lastCommandMs = 0;
unsigned long lastRangeMs = 0;
unsigned long lastTelemetryMs = 0;
unsigned long turnStartedMs = 0;
int distanceCm = -1;
int edgeL = 0, lineL = 0, lineC = 0, lineR = 0, edgeR = 0;

void stopMotors() {
  sparki.moveStop();
}

void readSensors() {
  distanceCm = sparki.ping();
  edgeL = sparki.edgeLeft();
  lineL = sparki.lineLeft();
  lineC = sparki.lineCenter();
  lineR = sparki.lineRight();
  edgeR = sparki.edgeRight();
}

bool obstacleClose() {
  // Sparki reports -1 when the ranger has no valid return. Show that as unknown;
  // only a valid, close return triggers the obstacle stop.
  return distanceCm >= 0 && distanceCm <= OBSTACLE_CM;
}

void handleCommand(char command) {
  if (command >= 'a' && command <= 'z') command -= ('a' - 'A');

  if (command == 'A') {
    mode = AUTO_MODE;
    autoState = AUTO_DRIVE;
    manualCommand = 'S';
    stopMotors();
  } else if (command == 'M') {
    mode = MANUAL_MODE;
    manualCommand = 'S';
    stopMotors();
  } else if (command == 'S') {
    mode = MANUAL_MODE;
    manualCommand = 'S';
    stopMotors();
    autoState = AUTO_DRIVE;
  } else if (mode == MANUAL_MODE &&
             (command == 'F' || command == 'B' || command == 'L' || command == 'R')) {
    manualCommand = command;
    lastCommandMs = millis();
  }
}

void readBluetooth() {
  while (Serial1.available() > 0) {
    handleCommand((char)Serial1.read());
  }
}

void runManual() {
  if (millis() - lastCommandMs > COMMAND_TIMEOUT_MS) {
    manualCommand = 'S';
    stopMotors();
    return;
  }

  // Guard forward motion using the latest ranger sample.
  if (manualCommand == 'F' && obstacleClose()) {
    stopMotors();
    return;
  }

  switch (manualCommand) {
    case 'F': sparki.moveForward(); break;
    case 'B': sparki.moveBackward(); break;
    case 'L': sparki.moveLeft(); break;
    case 'R': sparki.moveRight(); break;
    default:  stopMotors(); break;
  }
}

void runAuto() {
  if (autoState == AUTO_DRIVE) {
    if (obstacleClose()) {
      stopMotors();
      sparki.moveRight();
      autoState = AUTO_TURN;
      turnStartedMs = millis();
    } else {
      sparki.moveForward();
    }
  } else if (millis() - turnStartedMs >= AUTO_TURN_MS) {
    stopMotors();
    autoState = AUTO_DRIVE;
  }
}

void sendTelemetry() {
  // Protocol: T,distance_cm,edgeL,lineL,lineC,lineR,edgeR,mode\n
  Serial1.print("T,");
  Serial1.print(distanceCm);
  Serial1.print(','); Serial1.print(edgeL);
  Serial1.print(','); Serial1.print(lineL);
  Serial1.print(','); Serial1.print(lineC);
  Serial1.print(','); Serial1.print(lineR);
  Serial1.print(','); Serial1.print(edgeR);
  Serial1.print(','); Serial1.println(mode == AUTO_MODE ? "AUTO" : "MANUAL");
}

void setup() {
  Serial.begin(9600);   // USB debugging
  Serial1.begin(9600);  // Sparki Bluetooth module
  sparki.servo(SERVO_CENTER);
  stopMotors();
  lastCommandMs = millis();
  Serial1.println("READY,1");
}

void loop() {
  readBluetooth();

  unsigned long now = millis();
  if (now - lastRangeMs >= RANGE_INTERVAL_MS) {
    lastRangeMs = now;
    readSensors();
  }

  if (mode == AUTO_MODE) runAuto();
  else runManual();

  if (now - lastTelemetryMs >= TELEMETRY_INTERVAL_MS) {
    lastTelemetryMs = now;
    sendTelemetry();
  }
}
