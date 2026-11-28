package com.arcbotics.sparkicontroller

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.IOException
import java.util.Locale
import java.util.UUID
import kotlin.math.max

class MainActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val ioLock = Any()
    private val uiTick = object : Runnable {
        override fun run() {
            if (connected && System.currentTimeMillis() - lastTelemetryAt > TELEMETRY_STALE_MS) {
                connectionLabel.text = "CONNECTED · WAITING FOR DATA"
                connectionLabel.setTextColor(C_AMBER)
            }
            main.postDelayed(this, 500)
        }
    }
    private val commandRepeat = object : Runnable {
        override fun run() {
            val cmd = heldCommand
            if (cmd != null && connected && selectedMode == "MANUAL") {
                sendByte(cmd)
                main.postDelayed(this, 100)
            }
        }
    }
    private val linkHeartbeat = object : Runnable {
        override fun run() {
            if (connected) {
                sendByte('H')
                main.postDelayed(this, LINK_HEARTBEAT_MS)
            }
        }
    }

    private var adapter: BluetoothAdapter? = null
    @Volatile private var socket: BluetoothSocket? = null
    @Volatile private var connected = false
    @Volatile private var selectedMode = "MANUAL"
    @Volatile private var currentEdgeStatus = "UNCALIBRATED"
    @Volatile private var heldCommand: Char? = null
    @Volatile private var lastTelemetryAt = 0L
    private var recognizer: SpeechRecognizer? = null
    private var voiceWatchdogExpired = false
    private var micActivityReported = false
    private val voiceWatchdog = object : Runnable {
        override fun run() {
            if (voiceWatchdogExpired) return
            voiceWatchdogExpired = true
            try { recognizer?.cancel() } catch (_: Exception) { }
            voiceLabel.text = "No speech detected. Check phone mic permission and try again."
        }
    }

    private lateinit var connectionLabel: TextView
    private lateinit var connectButton: Button
    private lateinit var distanceValue: TextView
    private lateinit var distanceState: TextView
    private lateinit var lastCommandLabel: TextView
    private lateinit var modeLabel: TextView
    private lateinit var missionStatusLabel: TextView
    private lateinit var edgeGuardLabel: TextView
    private lateinit var voiceLabel: TextView
    private lateinit var graph: DistanceGraphView
    private lateinit var irBars: List<SensorBar>
    private lateinit var driveButtons: List<Button>
    private lateinit var modeButtons: List<Button>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = C_BG
        window.navigationBarColor = C_BG
        window.decorView.systemUiVisibility = 0
        adapter = BluetoothAdapter.getDefaultAdapter()
        buildScreen()
        main.post(uiTick)
        updateConnectionUi(false, "NOT CONNECTED")
    }

    private fun buildScreen() {
        val scroll = ScrollView(this).apply { setBackgroundColor(C_BG); isFillViewport = true }
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(22))
        }
        scroll.addView(page)

        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val brand = TextView(this).apply {
            text = "SPARKI\nFIELD CONTROL"
            setTextColor(C_WHITE)
            textSize = 19f
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            letterSpacing = 0.08f
        }
        titleRow.addView(brand, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        connectButton = button("CONNECT", C_TEAL, C_BG).apply { setOnClickListener { onConnectPressed() } }
        connectButton.setOnLongClickListener {
            if (!connected) {
                AlertDialog.Builder(this)
                    .setTitle("Choose a different robot?")
                    .setMessage("This app pins the first securely connected ArcBotics device. Forget that saved address and select a new paired robot?")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Choose robot") { _, _ ->
                        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit().remove(PINNED_DEVICE_ADDRESS).apply()
                        showPairedDevices()
                    }.show()
            }
            true
        }
        titleRow.addView(connectButton, LinearLayout.LayoutParams(dp(120), dp(46)))
        page.addView(titleRow)

        connectionLabel = label("NOT CONNECTED", 12f, C_AMBER, true).apply { letterSpacing = 0.12f }
        page.addView(connectionLabel, margins(height = dp(26), top = dp(10), bottom = dp(12)))

        val rangeCard = card()
        val rangeTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val rangeHeading = label("FRONT RANGE", 12f, C_MUTED, true).apply { letterSpacing = 0.1f }
        rangeTop.addView(rangeHeading, LinearLayout.LayoutParams(0, dp(26), 1f))
        distanceState = label("NO ECHO", 11f, C_AMBER, true).apply { gravity = Gravity.CENTER }
        rangeTop.addView(distanceState, LinearLayout.LayoutParams(dp(116), dp(28)))
        rangeCard.addView(rangeTop)

        distanceValue = label("—", 54f, C_WHITE, true).apply {
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        }
        rangeCard.addView(distanceValue, margins(height = dp(64), top = dp(6)))
        rangeCard.addView(label("CENTIMETERS   ·   ULTRASONIC", 10f, C_MUTED, true), margins(top = dp(0), bottom = dp(4)))
        graph = DistanceGraphView(this)
        rangeCard.addView(graph, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(62)))
        page.addView(rangeCard, margins(bottom = dp(12)))

        val sensorCard = card()
        sensorCard.addView(label("REFLECTANCE SENSORS", 12f, C_MUTED, true).apply { letterSpacing = 0.08f }, margins(bottom = dp(10)))
        val bars = mutableListOf<SensorBar>()
        listOf("EDGE L", "LINE L", "CENTER", "LINE R", "EDGE R").forEach { name ->
            val bar = SensorBar(this, name)
            bars.add(bar)
            sensorCard.addView(bar, margins(bottom = dp(6)))
        }
        irBars = bars
        page.addView(sensorCard, margins(bottom = dp(12)))

        val stateCard = card()
        val stateRow = row()
        val stateLeft = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        stateLeft.addView(label("MODE", 10f, C_MUTED, true))
        modeLabel = label("MANUAL", 17f, C_TEAL, true)
        stateLeft.addView(modeLabel, margins(top = dp(3)))
        stateRow.addView(stateLeft, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val stateRight = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
        stateRight.addView(label("LAST COMMAND", 10f, C_MUTED, true))
        lastCommandLabel = label("—", 17f, C_WHITE, true).apply { gravity = Gravity.END }
        stateRight.addView(lastCommandLabel, margins(top = dp(3)))
        stateRow.addView(stateRight, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        stateCard.addView(stateRow)
        missionStatusLabel = label("MISSION · IDLE · 0 SCANS", 10f, C_MUTED, true)
        stateCard.addView(missionStatusLabel, margins(top = dp(8)))
        page.addView(stateCard, margins(bottom = dp(12)))

        val calibrate = button("CALIBRATE FLOOR", C_PANEL_2, C_WHITE).apply {
            setOnClickListener {
                if (!connected) { toast("Connect to Sparki before calibrating."); return@setOnClickListener }
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Calibrate edge guard")
                    .setMessage("Place Sparki fully on the safe floor, away from table edges, and keep it still. Calibration reads the floor reflectance under both edge sensors.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Calibrate") { _, _ ->
                        sendByte('C')
                        edgeGuardLabel.text = "EDGE GUARD · CALIBRATING"
                        edgeGuardLabel.setTextColor(C_AMBER)
                    }.show()
            }
        }
        page.addView(calibrate, margins(bottom = dp(5)))
        edgeGuardLabel = label("EDGE GUARD · UNCALIBRATED", 11f, C_AMBER, true)
        page.addView(edgeGuardLabel, margins(bottom = dp(12)))

        page.addView(label("DRIVE", 12f, C_MUTED, true).apply { letterSpacing = 0.1f }, margins(bottom = dp(7)))
        val pad = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        val r0 = row()
        r0.addView(spacer(), weightedButtonSpace())
        val forward = driveButton("▲", 'F')
        r0.addView(forward, padButtonParams())
        r0.addView(spacer(), weightedButtonSpace())
        pad.addView(r0)
        val r1 = row()
        r1.addView(driveButton("◀", 'L'), padButtonParams())
        val stop = button("STOP", C_RED, C_WHITE).apply { textSize = 13f; setOnClickListener { stopAndManual("STOP") } }
        r1.addView(stop, padButtonParams())
        r1.addView(driveButton("▶", 'R'), padButtonParams())
        pad.addView(r1, margins(top = dp(6)))
        val r2 = row()
        r2.addView(spacer(), weightedButtonSpace())
        val backward = driveButton("▼", 'B')
        r2.addView(backward, padButtonParams())
        r2.addView(spacer(), weightedButtonSpace())
        pad.addView(r2, margins(top = dp(6)))
        page.addView(pad, margins(bottom = dp(12)))
        driveButtons = listOf(forward, backward) + r1.childrenButtons().filter { it !== stop }

        val modeRow = row()
        val manual = button("MANUAL", C_TEAL_DARK, C_WHITE).apply { setOnClickListener { switchMode('M') } }
        val auto = button("AUTO AVOID", C_PANEL_2, C_WHITE).apply { setOnClickListener { switchMode('A') } }
        val mission = button("SCAN MISSION", C_BLUE, C_BG).apply { setOnClickListener { switchMode('X') } }
        modeRow.addView(manual, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(4) })
        modeRow.addView(auto, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginStart = dp(4); marginEnd = dp(4) })
        modeRow.addView(mission, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginStart = dp(4) })
        page.addView(modeRow, margins(bottom = dp(12)))
        modeButtons = listOf(manual, auto, mission)

        val voiceCard = card()
        val voiceRow = row()
        val voiceInfo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        voiceInfo.addView(label("VOICE CONTROL", 12f, C_MUTED, true))
        voiceLabel = label("Tap mic, then say a command", 14f, C_WHITE, false)
        voiceInfo.addView(voiceLabel, margins(top = dp(6)))
        voiceRow.addView(voiceInfo, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val mic = button("MIC", C_TEAL, C_BG).apply { setOnClickListener { beginVoice() } }
        voiceRow.addView(mic, LinearLayout.LayoutParams(dp(84), dp(48)))
        voiceCard.addView(voiceRow)
        voiceCard.addView(label("Directions latch until another command. Say STOP to halt.", 11f, C_MUTED, false), margins(top = dp(10)))
        page.addView(voiceCard, margins(bottom = dp(12)))

        page.addView(label("LINK: CLASSIC BLUETOOTH SERIAL  ·  SPARKI TELEMETRY 5 HZ", 9f, C_MUTED, true).apply {
            gravity = Gravity.CENTER
            letterSpacing = 0.05f
        }, margins(top = dp(2)))
        setContentView(scroll)
        scroll.setOnApplyWindowInsetsListener { view, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val system = insets.getInsets(WindowInsets.Type.systemBars())
                view.setPadding(0, system.top, 0, system.bottom)
            } else {
                view.setPadding(0, insets.systemWindowInsetTop, 0, insets.systemWindowInsetBottom)
            }
            insets
        }
        driveButtons.forEach { it.isEnabled = false }
        modeButtons.forEach { it.isEnabled = false }
    }

    private fun onConnectPressed() {
        if (connected) {
            sendByte('S')
            closeConnection("DISCONNECTED")
            return
        }
        val required = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            required.add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (required.isNotEmpty()) {
            requestPermissions(required.toTypedArray(), REQ_CONNECT_PERMISSION)
        } else {
            showPairedDevices()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_CONNECT_PERMISSION) {
            if (grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) showPairedDevices()
            else toast("Allow Nearby devices to connect to the paired Sparki module.")
        } else if (requestCode == REQ_AUDIO_PERMISSION) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) startRecognition()
            else voiceLabel.text = "Microphone permission is needed for voice control"
        }
    }

    @SuppressLint("MissingPermission")
    private fun showPairedDevices() {
        val bt = adapter
        if (bt == null) { toast("This phone has no Bluetooth adapter."); return }
        if (!bt.isEnabled) {
            startActivityForResult(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQ_ENABLE_BT)
            return
        }
        val allPaired = try { bt.bondedDevices.toList().sortedBy { it.name ?: it.address } }
        catch (_: SecurityException) { emptyList() }
        if (allPaired.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("Pair Sparki first")
                .setMessage("Open Bluetooth settings, pair the ArcBotics module (PIN 0000 if requested), then return here.")
                .setPositiveButton("Bluetooth settings") { _, _ -> startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)) }
                .setNegativeButton("Cancel", null).show()
            return
        }
        val preferences = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val pinnedAddress = preferences.getString(PINNED_DEVICE_ADDRESS, null)
        val paired = if (pinnedAddress != null) {
            allPaired.filter { it.address == pinnedAddress }
        } else {
            allPaired.filter { it.name?.contains("ArcBotics", ignoreCase = true) == true }
        }
        if (paired.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("Trusted Sparki not found")
                .setMessage("Pair a device named ArcBotics. If the saved robot was replaced, long-press Connect to forget its pinned Bluetooth address.")
                .setPositiveButton("Bluetooth settings") { _, _ -> startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)) }
                .setNegativeButton("Cancel", null).show()
            return
        }
        val names = paired.map { "${it.name ?: "Bluetooth device"}  ·  ${it.address}" }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Choose paired robot (secure link)")
            .setItems(names) { _, which -> connectTo(paired[which]) }
            .setNegativeButton("Cancel", null).show()
    }

    @SuppressLint("MissingPermission")
    private fun connectTo(device: BluetoothDevice) {
        closeSocketOnly()
        updateConnectionUi(false, "CONNECTING…")
        connectButton.text = "CONNECTING"
        connectButton.isEnabled = false
        Thread({
            try {
                val candidate = device.createRfcommSocketToServiceRecord(SPP_UUID)
                socket = candidate
                candidate.connect()
                // A new app session starts stopped in manual mode, even if the robot
                // had been left in autonomous mode before the previous connection ended.
                synchronized(ioLock) {
                    candidate.outputStream.write('S'.code)
                    candidate.outputStream.flush()
                }
                connected = true
                getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                    .putString(PINNED_DEVICE_ADDRESS, device.address).apply()
                main.post {
                    selectedMode = "MANUAL"
                    updateConnectionUi(true, "CONNECTED · ${device.name ?: "SPARKI"}")
                    lastCommandLabel.text = "READY"
                    main.removeCallbacks(linkHeartbeat)
                    main.post(linkHeartbeat)
                    toast("Connected to ${device.name ?: "Sparki"}")
                }
                readLoop(candidate)
            } catch (e: Exception) {
                closeSocketOnly()
                main.post { updateConnectionUi(false, "CONNECTION FAILED"); toast(e.message ?: "Could not connect") }
            }
        }, "sparki-connect").start()
    }

    private fun readLoop(active: BluetoothSocket) {
        val line = StringBuilder()
        try {
            val input = active.inputStream
            while (connected && socket === active) {
                val value = input.read()
                if (value < 0) throw IOException("Bluetooth stream ended")
                val ch = value.toChar()
                if (ch == '\n') {
                    val record = line.toString().trim()
                    line.setLength(0)
                    if (record.isNotEmpty()) parseTelemetry(record)
                } else if (ch != '\r') {
                    if (line.length < 180) line.append(ch) else line.setLength(0)
                }
            }
        } catch (e: Exception) {
            if (connected) main.post { closeConnection("LINK LOST · ROBOT TIMEOUT WILL STOP IT") }
        }
    }

    private fun parseTelemetry(record: String) {
        val fields = record.split(',').map { it.trim() }
        if (fields.size !in setOf(8, 10, 11) || fields[0] != "T") return
        val range = fields[1].toIntOrNull() ?: return
        val raw = fields.subList(2, 7).map { it.toIntOrNull() ?: return }
        val mode = fields[7].uppercase(Locale.US)
        if (mode !in setOf("AUTO", "MANUAL", "MISSION")) return
        val missionState = fields.getOrNull(8) ?: "IDLE"
        val missionCycles = fields.getOrNull(9)?.toIntOrNull() ?: 0
        val edgeStatus = fields.getOrNull(10) ?: "UNCALIBRATED"
        currentEdgeStatus = edgeStatus
        lastTelemetryAt = System.currentTimeMillis()
        selectedMode = mode
        main.post {
            connectionLabel.text = "CONNECTED · LIVE"
            connectionLabel.setTextColor(C_TEAL)
            modeLabel.text = mode
            modeLabel.setTextColor(when (mode) { "AUTO" -> C_BLUE; "MISSION" -> C_AMBER; else -> C_TEAL })
            missionStatusLabel.text = if (mode == "AUTO") {
                "AUTO · $missionState"
            } else {
                "MISSION · $missionState · $missionCycles SCANS"
            }
            missionStatusLabel.setTextColor(if (missionState in setOf("LINK_LOST", "TIME_LIMIT", "NO_PATH")) C_RED else C_MUTED)
            edgeGuardLabel.text = "EDGE GUARD · ${edgeStatus.replace('_', ' ')}"
            edgeGuardLabel.setTextColor(when (edgeStatus) {
                "ARMED" -> C_TEAL
                "EDGE_STOP", "CAL_FAILED" -> C_RED
                else -> C_AMBER
            })
            if (range < 0) {
                distanceValue.text = "—"
                distanceState.text = "NO ECHO"
                distanceState.setTextColor(C_AMBER)
                distanceState.background = pill(C_AMBER, 0.12f)
            } else {
                distanceValue.text = range.toString()
                val close = range <= OBSTACLE_DISPLAY_CM
                distanceState.text = if (close) "OBSTACLE" else "CLEAR"
                distanceState.setTextColor(if (close) C_RED else C_TEAL)
                distanceState.background = pill(if (close) C_RED else C_TEAL, 0.14f)
            }
            graph.addSample(range)
            raw.forEachIndexed { index, value -> irBars[index].setValue(value) }
            val controlsAllowed = connected && mode == "MANUAL"
            driveButtons.forEach { it.isEnabled = controlsAllowed }
            val edgeSafe = edgeStatus == "ARMED"
            modeButtons[0].isEnabled = connected
            modeButtons.drop(1).forEach { it.isEnabled = connected && edgeSafe }
        }
    }

    private fun sendByte(command: Char) {
        val current = socket ?: return
        if (!connected) return
        try {
            synchronized(ioLock) {
                current.outputStream.write(command.code)
                current.outputStream.flush()
            }
            if (command != 'H') main.post { lastCommandLabel.text = commandName(command) }
        } catch (_: Exception) {
            main.post { closeConnection("LINK LOST") }
        }
    }

    private fun driveButton(glyph: String, command: Char): Button {
        val control = button(glyph, C_PANEL_2, C_WHITE).apply {
            textSize = 24f
            isEnabled = false
            setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        v.isPressed = true
                        beginDrive(command)
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        v.isPressed = false
                        endDrive()
                        v.performClick()
                        true
                    }
                    else -> true
                }
            }
        }
        return control
    }

    private fun beginDrive(command: Char) {
        if (!connected || selectedMode != "MANUAL") return
        main.removeCallbacks(commandRepeat)
        heldCommand = command
        sendByte(command)
        main.postDelayed(commandRepeat, 100)
    }

    private fun endDrive() {
        main.removeCallbacks(commandRepeat)
        heldCommand = null
        if (connected) sendByte('S')
    }

    private fun switchMode(command: Char) {
        if ((command == 'A' || command == 'X') && currentEdgeStatus != "ARMED") {
            toast("Calibrate the edge guard on safe floor first.")
            return
        }
        endDrive()
        sendByte(command)
        selectedMode = when (command) { 'A' -> "AUTO"; 'X' -> "MISSION"; else -> "MANUAL" }
        modeLabel.text = selectedMode
        modeLabel.setTextColor(when (selectedMode) { "AUTO" -> C_BLUE; "MISSION" -> C_AMBER; else -> C_TEAL })
        driveButtons.forEach { it.isEnabled = connected && selectedMode == "MANUAL" }
    }

    private fun stopAndManual(commandName: String) {
        endDrive()
        sendByte('S')
        selectedMode = "MANUAL"
        modeLabel.text = "MANUAL"
        modeLabel.setTextColor(C_TEAL)
        missionStatusLabel.text = "MISSION · IDLE · 0 SCANS"
        missionStatusLabel.setTextColor(C_MUTED)
        lastCommandLabel.text = commandName
    }

    private fun beginVoice() {
        if (!connected) { toast("Connect to Sparki before using voice control."); return }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_AUDIO_PERMISSION)
            return
        }
        startRecognition()
    }

    private fun startRecognition() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            voiceLabel.text = "Speech recognition is unavailable on this phone"
            return
        }
        main.removeCallbacks(voiceWatchdog)
        voiceWatchdogExpired = false
        micActivityReported = false
        recognizer?.destroy()
        recognizer = SpeechRecognizer.createSpeechRecognizer(this).also { sr ->
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    voiceLabel.text = "Phone mic is listening. Say a command now."
                    main.postDelayed(voiceWatchdog, 8_000)
                }
                override fun onBeginningOfSpeech() {
                    main.removeCallbacks(voiceWatchdog)
                    main.postDelayed(voiceWatchdog, 15_000)
                    voiceLabel.text = "Speech detected… finish the command."
                }
                override fun onRmsChanged(rmsdB: Float) {
                    if (!micActivityReported && rmsdB > -12f) {
                        micActivityReported = true
                        voiceLabel.text = "Phone mic detected sound… finish the command."
                    }
                }
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() {
                    voiceLabel.text = "Recognizing…"
                    main.postDelayed(voiceWatchdog, 10_000)
                }
                override fun onError(error: Int) {
                    main.removeCallbacks(voiceWatchdog)
                    if (voiceWatchdogExpired) return
                    voiceLabel.text = speechErrorMessage(error)
                }
                override fun onResults(results: Bundle?) {
                    main.removeCallbacks(voiceWatchdog)
                    val phrase = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                    voiceLabel.text = if (phrase.isBlank()) "No phrase recognized" else "Heard: $phrase"
                    executeVoice(phrase)
                }
                override fun onPartialResults(partialResults: Bundle?) = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.US.toLanguageTag())
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Say a Sparki command")
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            }
            sr.startListening(intent)
        }
    }

    private fun speechErrorMessage(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_AUDIO -> "Phone microphone capture failed. Check microphone access."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is blocked. Allow it in Android Settings."
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "English (US) is not supported by the selected speech service."
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "English speech data is unavailable. Download it or select another recognition service."
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech service network error. Check internet and try again."
        SpeechRecognizer.ERROR_NO_MATCH -> "No command recognized. Speak clearly near the phone mic."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech service is busy. Wait a moment and try again."
        SpeechRecognizer.ERROR_SERVER, SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> "Speech service failed. Check its setup and try again."
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech detected. Check phone mic permission and try again."
        else -> "Speech recognition failed (code $error). Check phone mic and speech service."
    }

    private fun executeVoice(phrase: String) {
        val text = phrase.lowercase(Locale.ROOT)
        when {
            listOf("stop", "halt", "freeze").any { text.contains(it) } -> stopAndManual("VOICE STOP")
            listOf("mission", "scan", "survey").any { text.contains(it) } -> switchMode('X')
            listOf("auto", "avoid", "explore").any { text.contains(it) } -> switchMode('A')
            listOf("manual", "control").any { text.contains(it) } -> switchMode('M')
            listOf("forward", "ahead").any { text.contains(it) } -> voicePulse('F')
            listOf("back", "reverse").any { text.contains(it) } -> voicePulse('B')
            text.contains("left") -> voicePulse('L')
            text.contains("right") -> voicePulse('R')
            else -> voiceLabel.text = "No robot command in: $phrase"
        }
    }

    private fun voicePulse(command: Char) {
        switchMode('M')
        main.removeCallbacks(commandRepeat)
        heldCommand = command
        sendByte(command)
        main.postDelayed(commandRepeat, 100)
        voiceLabel.text = "${commandName(command)} active · say another direction or STOP"
    }

    private fun updateConnectionUi(ok: Boolean, message: String) {
        connected = ok
        connectButton.text = if (ok) "DISCONNECT" else "CONNECT"
        connectButton.isEnabled = true
        connectionLabel.text = message
        connectionLabel.setTextColor(if (ok) C_TEAL else C_AMBER)
        driveButtons.forEach { it.isEnabled = ok && selectedMode == "MANUAL" }
        modeButtons[0].isEnabled = ok
        modeButtons.drop(1).forEach { it.isEnabled = ok && currentEdgeStatus == "ARMED" }
    }

    private fun closeConnection(message: String) {
        main.removeCallbacks(commandRepeat)
        main.removeCallbacks(linkHeartbeat)
        heldCommand = null
        connected = false
        closeSocketOnly()
        updateConnectionUi(false, message)
    }

    private fun closeSocketOnly() {
        main.removeCallbacks(linkHeartbeat)
        connected = false
        try { socket?.close() } catch (_: Exception) { }
        socket = null
    }

    override fun onPause() {
        if (connected) sendByte('S')
        endDrive()
        super.onPause()
    }

    override fun onDestroy() {
        main.removeCallbacks(uiTick)
        main.removeCallbacks(commandRepeat)
        main.removeCallbacks(linkHeartbeat)
        main.removeCallbacks(voiceWatchdog)
        heldCommand = null
        try { recognizer?.cancel(); recognizer?.destroy() } catch (_: Exception) { }
        recognizer = null
        closeSocketOnly()
        super.onDestroy()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_ENABLE_BT && resultCode == Activity.RESULT_OK) onConnectPressed()
    }

    private fun button(textValue: String, bg: Int, fg: Int): Button = Button(this).apply {
        text = textValue
        textSize = 12f
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        setTextColor(fg)
        background = rounded(bg, dp(14))
        isAllCaps = false
        stateListAnimator = null
        minHeight = 0
        minimumHeight = 0
        minWidth = 0
        minimumWidth = 0
        setPadding(dp(8), dp(4), dp(8), dp(4))
        setOnTouchListener { v, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) v.alpha = 0.72f
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) v.alpha = 1f
            false
        }
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(15), dp(13), dp(15), dp(13))
        background = rounded(C_PANEL, dp(18))
    }

    private fun label(value: String, size: Float, color: Int, bold: Boolean): TextView = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif", Typeface.BOLD)
    }

    private fun row(): LinearLayout = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private fun spacer(): View = View(this)
    private fun margins(height: Int = ViewGroup.LayoutParams.WRAP_CONTENT, top: Int = 0, bottom: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height).apply { topMargin = top; bottomMargin = bottom }
    private fun padButtonParams(): LinearLayout.LayoutParams = LinearLayout.LayoutParams(0, dp(58), 1f)
    private fun weightedButtonSpace(): LinearLayout.LayoutParams = LinearLayout.LayoutParams(0, dp(58), 1f)
    private fun LinearLayout.childrenButtons(): List<Button> = (0 until childCount).mapNotNull { getChildAt(it) as? Button }
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
    private fun rounded(color: Int, radius: Int): GradientDrawable = GradientDrawable().apply { setColor(color); cornerRadius = radius.toFloat() }
    private fun pill(color: Int, alpha: Float): GradientDrawable = GradientDrawable().apply {
        setColor((color and 0x00FFFFFF) or ((alpha * 255).toInt() shl 24)); cornerRadius = dp(20).toFloat()
    }
    private fun commandName(command: Char): String = when (command) {
        'F' -> "FORWARD"; 'B' -> "BACK"; 'L' -> "LEFT"; 'R' -> "RIGHT";
        'S' -> "STOP"; 'A' -> "AUTO"; 'M' -> "MANUAL"; 'X' -> "SCAN MISSION"; else -> command.toString()
    }
    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    private inner class SensorBar(context: Activity, private val title: String) : LinearLayout(context) {
        private val valueLabel: TextView
        private val meter: SensorMeter
        init {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val name = TextView(context).apply { text = title; textSize = 9f; setTextColor(C_MUTED); typeface = Typeface.DEFAULT_BOLD }
            addView(name, LayoutParams(dp(58), dp(20)))
            meter = SensorMeter(context)
            addView(meter, LayoutParams(0, dp(12), 1f))
            valueLabel = TextView(context).apply { text = "0"; textSize = 10f; setTextColor(C_WHITE); gravity = Gravity.END; typeface = Typeface.MONOSPACE }
            addView(valueLabel, LayoutParams(dp(42), dp(20)).apply { leftMargin = dp(8) })
            post { setValue(0) }
        }
        fun setValue(value: Int) {
            valueLabel.text = value.toString()
            valueLabel.setTextColor(if (value > IR_THRESHOLD) C_AMBER else C_WHITE)
            meter.value = value.coerceIn(0, 1015)
            meter.invalidate()
        }
    }

    private inner class SensorMeter(context: android.content.Context) : View(context) {
        var value = 0
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C_TRACK }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C_TEAL }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val radius = height / 2f
            canvas.drawRoundRect(0f, 2f, width.toFloat(), height - 2f, radius, radius, trackPaint)
            val fillWidth = width * (value / 1015f)
            if (fillWidth > 0f) {
                fillPaint.color = if (value > IR_THRESHOLD) C_AMBER else C_TEAL
                canvas.drawRoundRect(0f, 2f, fillWidth, height - 2f, radius, radius, fillPaint)
            }
        }
    }

    private inner class DistanceGraphView(context: android.content.Context) : View(context) {
        private val values = ArrayDeque<Int>()
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C_TEAL; strokeWidth = dp(2).toFloat(); style = Paint.Style.STROKE }
        private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C_GRID; strokeWidth = dp(1).toFloat() }
        fun addSample(value: Int) {
            values.addLast(value)
            while (values.size > 32) values.removeFirst()
            invalidate()
        }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat(); val h = height.toFloat()
            canvas.drawLine(0f, h - 1, w, h - 1, gridPaint)
            canvas.drawLine(0f, h / 2, w, h / 2, gridPaint)
            val valid = values.filter { it >= 0 }
            if (valid.size < 2) return
            val maxRange = max(40, valid.maxOrNull() ?: 40).toFloat()
            val path = Path()
            valid.forEachIndexed { i, v ->
                val x = i * (w / max(1, valid.size - 1))
                val y = h - (v.coerceAtMost(maxRange.toInt()) / maxRange) * (h - dp(4))
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            canvas.drawPath(path, linePaint)
        }
    }

    companion object {
        private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        private const val REQ_CONNECT_PERMISSION = 100
        private const val REQ_AUDIO_PERMISSION = 101
        private const val REQ_ENABLE_BT = 102
        private const val TELEMETRY_STALE_MS = 1800L
        private const val LINK_HEARTBEAT_MS = 200L
        private const val PREFS_NAME = "sparki_controller"
        private const val PINNED_DEVICE_ADDRESS = "trusted_robot_address"
        private const val OBSTACLE_DISPLAY_CM = 18
        private const val IR_THRESHOLD = 500
        private const val C_BG = 0xFF0B1118.toInt()
        private const val C_PANEL = 0xFF121C26.toInt()
        private const val C_PANEL_2 = 0xFF1B2936.toInt()
        private const val C_TRACK = 0xFF263441.toInt()
        private const val C_GRID = 0x66344655.toInt()
        private const val C_WHITE = 0xFFEAF2F5.toInt()
        private const val C_MUTED = 0xFF8DA0AE.toInt()
        private const val C_TEAL = 0xFF39D6B4.toInt()
        private const val C_TEAL_DARK = 0xFF147866.toInt()
        private const val C_BLUE = 0xFF64B5F6.toInt()
        private const val C_RED = 0xFFFF6577.toInt()
        private const val C_AMBER = 0xFFFFC266.toInt()
    }
}
