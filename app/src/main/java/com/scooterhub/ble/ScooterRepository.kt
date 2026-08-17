package com.scooterhub.ble

import android.content.Context
import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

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

    private val _batteryDetail = MutableStateFlow<BatteryDetail?>(null)
    val batteryDetail: StateFlow<BatteryDetail?> = _batteryDetail

    val totalKm: StateFlow<Double> = telemetry.map { it.totalMileage / 1000.0 }
        .stateIn(scope, SharingStarted.Eagerly, 0.0)

    val estimatedMotorPowerWatts: StateFlow<Double> = telemetry
        .map { (it.batteryVoltage.toDouble() / 1000.0) * (it.batteryCurrent.toDouble() / 1000.0) }
        .stateIn(scope, SharingStarted.Eagerly, 0.0)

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

    fun requestDetailedBattery() {
        ble.send(NaveeProtocol.batteryRequest())
    }

    fun requestBatterySn() {
        ble.send(NaveeProtocol.batterySnRequest())
    }

    fun requestBatteryExtra() {
        ble.send(NaveeProtocol.batteryExtraRequest())
    }

    fun requestDriveInfo() {
        ble.send(NaveeProtocol.driveInfoRequest())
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
                    batteryCurrent = home.batteryCurrent,
                )
            }
            NaveeProtocol.CMD_TELEM_DRIVE -> parseDriveTelemetry(frame.data, _telemetry.value)?.let {
                _telemetry.value = it
            }
            NaveeProtocol.CMD_SERIAL -> _serial.value = frame.data.drop(1).takeWhile { it != 0.toByte() }
                .toByteArray().toString(Charsets.US_ASCII)
            NaveeProtocol.CMD_FIRMWARE -> _firmware.value = frame.data.drop(1).takeWhile { it != 0.toByte() }
                .toByteArray().toString(Charsets.US_ASCII)
            NaveeProtocol.CMD_BATTERY -> {
                ble.uiLog("BATTERY raw (${frame.data.size} bytes): " +
                    frame.data.joinToString(" ") { "%02X".format(it) })
                parseBatteryDetail(frame.data)?.let { detail ->
                    _batteryDetail.value = detail
                    ble.uiLog("BATTERY parsed: charge=${detail.batteryCharge}% temp=${detail.batteryTemp}°C " +
                        "health=${detail.batteryHealth}% cycles=${detail.chargeTimes} charging=${detail.chargingState} " +
                        "made=${detail.generationDate}")
                }
            }
            NaveeProtocol.CMD_BATTERY_SN -> {
                val hex = frame.data.joinToString(" ") { "%02X".format(it) }
                val ascii = frame.data.map { it.toInt().toChar() }
                    .filter { it.code in 32..126 }.joinToString("")
                ble.uiLog("BATTERY_SN raw (${frame.data.size} bytes): $hex  ascii=\"$ascii\"")
            }
            NaveeProtocol.CMD_BATTERY_EXTRA -> {
                val hex = frame.data.joinToString(" ") { "%02X".format(it) }
                val temperatureState = frame.data.getOrNull(0)?.toInt()?.and(0xFF)
                val currentState = frame.data.getOrNull(1)?.toInt()?.and(0xFF)
                ble.uiLog("BATTERY_EXTRA raw (${frame.data.size} bytes): $hex  " +
                    "temperatureState=$temperatureState currentState=$currentState")
            }
            NaveeProtocol.CMD_DRIVE_INFO -> {
                ble.uiLog("DRIVE_INFO raw (${frame.data.size} bytes): " +
                    frame.data.joinToString(" ") { "%02X".format(it) })
            }
        }
    }

    fun setLock(locked: Boolean) = ble.send(NaveeProtocol.setLock(locked))
    fun setCruise(on: Boolean) = ble.send(NaveeProtocol.setCruise(on))
    fun setSpeedMode(eco: Boolean) =
        ble.send(NaveeProtocol.setSpeedMode(if (eco) NaveeProtocol.SPEED_MODE_ECO else NaveeProtocol.SPEED_MODE_SPORT))
    /** level must be one of 0/30/60/90. */
    fun setErsLevel(level: Int) = ble.send(NaveeProtocol.setERS(level.toByte()))
    /** level is the enum 0-5 used by the official app, not a raw km/h value. */
    fun setStartupSpeed(level: Int) = ble.send(NaveeProtocol.setStartupSpeed(level.toByte()))
    fun setTaillight(on: Boolean) = ble.send(NaveeProtocol.setTaillight(on))
    fun setAutoHeadlight(on: Boolean) = ble.send(NaveeProtocol.setAutoHeadlight(on))
    fun setTurnSound(on: Boolean) = ble.send(NaveeProtocol.setTurnSound(on))
    fun setTcs(on: Boolean) = ble.send(NaveeProtocol.setTcs(on))
    fun setProximityKey(on: Boolean) = ble.send(NaveeProtocol.setProximityKey(on))
    fun setMileageUnit(miles: Boolean) = ble.send(NaveeProtocol.setMileageUnit(miles))
    fun setSound(on: Boolean, volume: Int, english: Boolean) = ble.send(NaveeProtocol.setSound(on, volume, english))
    fun setAmbientLightMode(mode: Int) = ble.send(NaveeProtocol.setLightMode(NaveeProtocol.LIGHT_TYPE_AMBIENT, mode))
    fun setLogoLightMode(mode: Int) = ble.send(NaveeProtocol.setLightMode(NaveeProtocol.LIGHT_TYPE_LOGO, mode))
    fun setDayRunLightMode(mode: Int) = ble.send(NaveeProtocol.setLightMode(NaveeProtocol.LIGHT_TYPE_DAY_RUN, mode))
    fun setTimedCharge(on: Boolean) = ble.send(NaveeProtocol.setParam(NaveeProtocol.PARAM_TIMED_CHARGE, if (on) 1 else 0))
    /** mode: 1=6h, 2=12h, 3=24h. */
    fun setLockTimeMode(mode: Int) = ble.send(NaveeProtocol.setParam(NaveeProtocol.PARAM_LOCK_TIME, mode))
    /** percent must be one of 80/85/90/95/100. */
    fun setChargeLimit(percent: Int) = ble.send(NaveeProtocol.setParam(NaveeProtocol.PARAM_CHARGE_LIMIT, percent))
    fun setLowPowerMode(on: Boolean) = ble.send(NaveeProtocol.setParam(NaveeProtocol.PARAM_LOW_POWER, if (on) 1 else 0))
    fun setLongRangeMode(on: Boolean) = ble.send(NaveeProtocol.setParam(NaveeProtocol.PARAM_LONG_RANGE, if (on) 1 else 0))
    fun setWeatherDisplay(on: Boolean) = ble.send(NaveeProtocol.setWeatherDisplay(on))
    fun setSlopeSupMain(on: Boolean) = ble.send(NaveeProtocol.setSlopeSupFeature(NaveeProtocol.SLOPE_SUP_MAIN, on))
    fun setSlopeSupHdc(on: Boolean) = ble.send(NaveeProtocol.setSlopeSupFeature(NaveeProtocol.SLOPE_SUP_HDC, on))
    fun setSlopeSupPas(on: Boolean) = ble.send(NaveeProtocol.setSlopeSupFeature(NaveeProtocol.SLOPE_SUP_PAS, on))
    fun setMaxSpeed(kmh: Int) = ble.send(NaveeProtocol.setMaxSpeed(kmh))

    companion object {
        private const val TAG = "ScooterRepo"
    }
}
