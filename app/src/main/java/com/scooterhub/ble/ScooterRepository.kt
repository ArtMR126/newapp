package com.scooterhub.ble

import android.content.Context
import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/**
 * Combines BLE transport + auth + protocol parsing into one place the UI layer
 * can observe. This is the piece the three original apps each did separately —
 * one connection, one auth handshake, all telemetry in one stream.
 */
class ScooterRepository(context: Context) {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    val ble = NaveeBleManager(context)
    private val auth = NaveeAuth(context)

    private val _state = MutableStateFlow(ScooterState())
    val state: StateFlow<ScooterState> = _state

    private val _telemetry = MutableStateFlow(ScooterTelemetry())
    val telemetry: StateFlow<ScooterTelemetry> = _telemetry

    private val _serial = MutableStateFlow("")
    val serial: StateFlow<String> = _serial

    private val _firmware = MutableStateFlow("")
    val firmware: StateFlow<String> = _firmware

    private val _authenticated = MutableStateFlow(false)
    val authenticated: StateFlow<Boolean> = _authenticated

    /** Odometer in a UI-friendly unit. Confirm scale (meters vs 10m units) once
     *  you can compare a live reading against the scooter's own display. */
    val totalKm: StateFlow<Double> = telemetry.map { it.totalMileage / 1000.0 }
        .stateIn(scope, SharingStarted.Eagerly, 0.0)

    /**
     * Motor power estimate = pack voltage * pack current.
     * NOTE: current is NOT currently decoded from any known frame (see docs/PROTOCOL.md,
     * "Open questions"). This returns null until CMD_BATTERY (or another frame) is decoded
     * and wired in. Do not treat this as implemented yet.
     */
    val estimatedMotorPowerWatts: StateFlow<Double?> = MutableStateFlow(null)

    private var pollingJob: Job? = null

    init {
        scope.launch {
            ble.incomingFrames.collect { frame -> handleFrame(frame) }
        }
    }

    fun connect() {
        ble.startScan()
        scope.launch {
            ble.connectionState.collect { cs ->
                if (cs == ConnectionState.CONNECTED) startAuthThenPoll()
            }
        }
    }

    fun disconnect() {
        pollingJob?.cancel()
        ble.disconnect()
    }

    private fun startAuthThenPoll() {
        scope.launch {
            if (auth.hasCredentials()) {
                ble.uiLog("Authenticating...")
                auth.buildAuthRequest()?.let { ble.send(it) }
                delay(5000)
                if (!_authenticated.value) {
                    ble.uiLog("Auth timeout — starting polling anyway (telemetry doesn't require auth on this firmware)")
                }
            } else {
                ble.uiLog("No credentials configured — polling telemetry without auth (settings writes will likely fail until auth is set up)")
            }
            // Telemetry/status polling works without authentication on this firmware —
            // auth is only required for write/settings commands. Always poll, same as
            // the original app's startAuthThenPoll().
            startPolling()
        }
    }

    private fun startPolling() {
        pollingJob?.cancel()
        pollingJob = scope.launch {
            while (isActive) {
                ble.send(NaveeProtocol.statusRequest())
                delay(500)
            }
        }
    }

    /** Send once to probe the still-undecoded detailed battery frame; watch Logcat / rawFrames. */
    fun requestDetailedBattery() {
        ble.send(NaveeProtocol.batteryRequest())
    }

    private fun handleFrame(frame: NaveeProtocol.ParsedFrame) {
        when (frame.cmd) {
            NaveeProtocol.CMD_AUTH -> {
                val success = frame.data.isNotEmpty() && frame.data[0] == 0.toByte()
                _authenticated.value = success
                if (success) {
                    auth.buildPostAuthParams()?.let { ble.send(it) }
                    ble.send(NaveeProtocol.serialRequest())
                    ble.send(NaveeProtocol.firmwareRequest())
                    startPolling()
                } else {
                    Log.e(TAG, "Auth failed, code=${frame.data.getOrNull(0)}")
                }
            }
            NaveeProtocol.CMD_STATUS -> parseStatus(frame.data)?.let { _state.value = it }
            NaveeProtocol.CMD_TELEM_HOME -> parseHomeTelemetry(frame.data)?.let { home ->
                _telemetry.value = _telemetry.value.copy(
                    battery = home.battery,
                    remainRange = home.remainRange,
                    batteryVoltage = home.batteryVoltage,
                )
            }
            NaveeProtocol.CMD_TELEM_DRIVE -> parseDriveTelemetry(frame.data, _telemetry.value)?.let {
                _telemetry.value = it
            }
            NaveeProtocol.CMD_SERIAL -> _serial.value = frame.data.drop(1).takeWhile { it != 0.toByte() }
                .toByteArray().toString(Charsets.US_ASCII)
            NaveeProtocol.CMD_FIRMWARE -> _firmware.value = frame.data.drop(1).takeWhile { it != 0.toByte() }
                .toByteArray().toString(Charsets.US_ASCII)
            NaveeProtocol.CMD_BATTERY -> Log.i(TAG, "Detailed battery frame (undecoded): " +
                frame.data.joinToString(" ") { "%02X".format(it) })
        }
    }

    // --- Settings passthrough ---
    fun setLock(locked: Boolean) = ble.send(NaveeProtocol.setLock(locked))
    fun setCruise(on: Boolean) = ble.send(NaveeProtocol.setCruise(on))
    fun setSpeedMode(eco: Boolean) =
        ble.send(NaveeProtocol.setSpeedMode(if (eco) NaveeProtocol.SPEED_MODE_ECO else NaveeProtocol.SPEED_MODE_SPORT))
    fun setErsLevel(level: Int) = ble.send(NaveeProtocol.setERS(level.toByte()))
    fun setTaillight(on: Boolean) = ble.send(NaveeProtocol.setTaillight(on))
    fun setAutoHeadlight(on: Boolean) = ble.send(NaveeProtocol.setAutoHeadlight(on))
    fun setTurnSound(on: Boolean) = ble.send(NaveeProtocol.setTurnSound(on))
    fun setMaxSpeed(kmh: Int) = ble.send(NaveeProtocol.setMaxSpeed(kmh))

    companion object {
        private const val TAG = "ScooterRepo"
    }
}
