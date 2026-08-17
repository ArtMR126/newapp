package com.scooterhub.ble

/**
 * CMD_STATUS (0x70) settings snapshot.
 *
 * Field set and meanings are taken from pepperonas/navee-st3-pro's documented offset table
 * for this same response (offsets 0-38 in their doc). On this unit, every field observed so
 * far lines up with that table shifted by exactly +1 byte (confirmed independently by
 * speedMode/locked/cruiseOn/taillightOn/ersLevel/tcsOn/turnSound/maxSpeed all matching real
 * on-device behavior at offset+1). Fields below offset 27 that this project hasn't exercised
 * with a real write yet are flagged in ScooterRepository/NaveeProtocol as unverified — treat
 * their *values* here as trustworthy (read-only), but don't assume the corresponding write
 * command (if any) is correct until tested.
 */
/**
 * CMD_STATUS (0x70) settings snapshot.
 *
 * Byte offsets are taken from pepperonas/navee-st3-pro's documented table, shifted by +1 on
 * this unit (confirmed by several fields matching real on-device behavior at offset+1).
 *
 * Field *semantics* (enum vs boolean vs raw value, and what each value means) come from reading
 * the official app's own decompiled source (reverse-engineering/navee-apk-decompiled in the
 * pepperonas repo) — specifically the Activities listed next to each field below. Where a write
 * command exists in NaveeProtocol for a field, that command's byte layout is confirmed the same
 * way (an actual `sendCmd(...)` call site in the decompiled app, not just the generic command
 * table), so those controls should behave the same as the official app.
 */
data class ScooterState(
    val speedMode: Int = SPEED_MODE_ECO_INT,
    val locked: Boolean = false,
    val cruiseOn: Boolean = false,
    val taillightOn: Boolean = false,
    val ersLevel: Int = 0,             // one of 0/30/60/90 (DeviceAfterFragment.P1, EnergyRecoveryPopup)
    val mileageUnit: Int = 0,          // offset 8: 0=km, 1=mi (DeviceMileageUnitActivity)
    val autoHeadlight: Boolean = false,
    val tyreMonitor: Boolean = false,  // offset 10 — no write path found in the official app either
                                        // (tyre-change reminders there are a local phone notification,
                                        // not a BLE command), so this stays read-only.
    val ambientLight: Int = 0,         // offset 11: 0=off, 1=on, 2=follow (LightControlActivity)
    val tcsOn: Boolean = false,
    val turnSound: Boolean = false,
    val proximityKey: Boolean = false, // offset 14: NFC unlock (DeviceLockSettingActivity)
    val nightMode: Boolean = false,    // offset 15 — distinct byte from `autoHeadlight`, no write
                                        // path found for it specifically; read-only
    val lightFront: Int = 0,           // offset 17: front light level — no confirmed write path
    val lightRear: Int = 0,            // offset 18: rear light level — no confirmed write path
    val lightSide: Int = 0,            // offset 19: side light level — no confirmed write path
    val startSpeed: Int = 0,           // offset 20: enum 0-5, NOT raw km/h (StartupSpeedActivity)
    val speedLimitConfig: Int = 0,     // offset 21: custom speed-limiter value — no separately
                                        // confirmed write path beyond CMD_SPEED_LIMIT's existing
                                        // (unconfirmed) 0x80-flag encoding
    val soundOn: Boolean = false,      // offset 22 bit 7 (SoundEffectActivity)
    val volumeLevel: Int = 0,          // offset 22 bits 0-6, 0-100 (SoundEffectActivity)
    val logoLight: Int = 0,            // offset 24: 0=off, 1=on, 2=follow (LightControlActivity)
    val dayRunLight: Int = 0,          // offset 25: 0=off, 1=on, 2=follow (LightControlActivity)
    val maxSpeed: Int = 0,
    val chargeLimit: Int = 0,          // offset 32: one of 80/85/90/95/100 (ChargingLimitActivity)
    val lowPowerMode: Boolean = false, // offset 33 (DeviceMoreActionActivity, CMD_SET_PARAMS subkey 5)
    val timedChargeOn: Boolean = false,// offset 34 (ChargingTimeActivity, CMD_SET_PARAMS subkey 1)
    val lockTimeMode: Int = 1,         // offset 35: 1=6h, 2=12h, 3=24h (DeviceLockTimeActivity,
                                        // CMD_SET_PARAMS subkey 2) — NOT raw seconds
    val regenBrakeLevel: Int = 0,      // offset 36
    val weatherDisplay: Boolean = false, // offset 37 (WeatherMeterActivity)
    val slopeSupRaw: Int = 0,          // offset 38: raw bitmask (SlopeSupActivity writes 3 separate
                                        // sub-features here via CMD_SET_PARAMS-style subkeys 1/2/3;
                                        // which bit belongs to which sub-feature isn't fully confirmed,
                                        // so this is exposed as a raw value rather than 3 booleans)
    val longRangeMode: Boolean = false,// offset 39 (DeviceMoreActionActivity, CMD_SET_PARAMS subkey 7)
) {
    companion object {
        const val SPEED_MODE_ECO_INT = 3
    }
}

data class ScooterTelemetry(
    val battery: Int = 0,          // percent 0-100
    val remainRange: Int = 0,      // km (firmware-reported estimate)
    val batteryVoltage: Int = 0,   // milli-volts, confirmed against official app (offset 9-10, 16-bit LE)
    val batteryCurrent: Int = 0,   // milli-amps, confirmed against official app (offset 13-14, 16-bit LE)
    val speed: Int = 0,            // current speed, km/h * 10 (tenths) per drive frame
    val totalMileage: Int = 0,     // meters, accumulated odometer
    val tripMileage: Int = 0,      // meters, current trip
)

/**
 * CMD_BATTERY (0x72) response layout — confirmed against the official app's own parser
 * (offsets match exactly what it uses to populate its "battery info" screen).
 * NOT yet verified against real bytes from a device, since every scooter tested so far
 * (ST3 Pro dashboard, regardless of attached BMS) returns nothing for this command at all —
 * see docs/PROTOCOL.md "Device/BMS type identification" for why.
 */
data class BatteryDetail(
    val batteryStatus: Int,
    val batteryCharge: Int,        // percent
    val batteryVoltage: Int,
    val batteryCurrent: Int,
    val batteryHealth: Int,
    val batteryTemp: Int,
    val chargingState: Int,
    val chargeTimes: Int,          // charge cycles
    val energyThroughput: Int,
    val capacityThroughput: Int,
    val deepDischarge: Int,
    val selfDischargeRate: Int,
    val ratedCapacity: Int,
    val generationDate: String,    // "20YY-MM-DD"
    val extremeWeatherChargingTime: Int,
)

private fun ByteArray.readIntBE(offset: Int, len: Int, signed: Boolean): Int {
    if (size < offset + len) return 0
    var result = 0
    for (i in 0 until len) result = (result shl 8) or (this[offset + i].toInt() and 0xFF)
    if (signed && len < 4) {
        val signBit = 1 shl (len * 8 - 1)
        if (result and signBit != 0) result -= (1 shl (len * 8))
    }
    return result
}

fun parseBatteryDetail(data: ByteArray): BatteryDetail? {
    if (data.size < 29) return null
    return BatteryDetail(
        batteryStatus = data.readIntBE(0, 1, false),
        batteryCharge = data.readIntBE(1, 1, false),
        batteryVoltage = data.readIntBE(2, 4, false),
        batteryCurrent = data.readIntBE(6, 4, false),
        batteryHealth = data.readIntBE(10, 1, false),
        batteryTemp = data.readIntBE(11, 1, false),
        chargingState = data.readIntBE(12, 1, false),
        chargeTimes = data.readIntBE(13, 2, false),
        energyThroughput = data.readIntBE(15, 3, true),
        capacityThroughput = data.readIntBE(18, 2, true),
        deepDischarge = data.readIntBE(20, 2, true),
        selfDischargeRate = data.readIntBE(22, 1, false),
        ratedCapacity = data.readIntBE(23, 2, true),
        generationDate = "20%02d-%02d-%02d".format(
            data.readIntBE(25, 1, false), data.readIntBE(26, 1, false), data.readIntBE(27, 1, false)
        ),
        extremeWeatherChargingTime = if (data.size >= 36) data.readIntBE(34, 2, true) else 0,
    )
}

private fun ByteArray.readU8(index: Int): Int =
    if (size > index) this[index].toInt() and 0xFF else 0

private fun ByteArray.readU16LE(index: Int): Int =
    if (size > index + 1) (this[index].toInt() and 0xFF) or ((this[index + 1].toInt() and 0xFF) shl 8) else 0

fun parseStatus(data: ByteArray): ScooterState? {
    if (data.size < 14) return null
    val soundByte = if (data.size > 22) data.readU8(22) else 0
    return ScooterState(
        speedMode = data.readU8(2),
        locked = data.readU8(3) != 0,
        cruiseOn = data.readU8(4) != 0,
        taillightOn = data.readU8(5) != 0,
        ersLevel = data.readU8(6),
        mileageUnit = if (data.size > 8) data.readU8(8) else 0,
        autoHeadlight = data.readU8(9) != 0,
        tyreMonitor = if (data.size > 10) data.readU8(10) != 0 else false,
        ambientLight = if (data.size > 11) data.readU8(11) else 0,
        tcsOn = data.readU8(12) != 0,
        turnSound = data.readU8(13) != 0,
        proximityKey = if (data.size > 14) data.readU8(14) != 0 else false,
        nightMode = if (data.size > 15) data.readU8(15) != 0 else false,
        lightFront = if (data.size > 17) data.readU8(17) else 0,
        lightRear = if (data.size > 18) data.readU8(18) else 0,
        lightSide = if (data.size > 19) data.readU8(19) else 0,
        startSpeed = if (data.size > 20) data.readU8(20) else 0,
        speedLimitConfig = if (data.size > 21) data.readU8(21) else 0,
        soundOn = (soundByte and 0x80) != 0,
        volumeLevel = soundByte and 0x7F,
        logoLight = if (data.size > 24) data.readU8(24) else 0,
        dayRunLight = if (data.size > 25) data.readU8(25) else 0,
        maxSpeed = if (data.size > 26) data.readU8(26) else 0,
        chargeLimit = if (data.size > 32) data.readU8(32) else 0,
        lowPowerMode = if (data.size > 33) data.readU8(33) != 0 else false,
        timedChargeOn = if (data.size > 34) data.readU8(34) != 0 else false,
        lockTimeMode = if (data.size > 35) data.readU8(35) else 1,
        regenBrakeLevel = if (data.size > 36) data.readU8(36) else 0,
        weatherDisplay = if (data.size > 37) data.readU8(37) != 0 else false,
        slopeSupRaw = if (data.size > 38) data.readU8(38) else 0,
        longRangeMode = if (data.size > 39) data.readU8(39) != 0 else false,
    )
}

fun parseHomeTelemetry(data: ByteArray): ScooterTelemetry? {
    if (data.size < 8) return null
    val battery = data.readU8(3)
    val remainRange = data.readU8(7)
    val voltage = data.readU16LE(9)
    val current = data.readU16LE(13)
    return ScooterTelemetry(battery = battery, remainRange = remainRange, batteryVoltage = voltage, batteryCurrent = current)
}

fun parseDriveTelemetry(data: ByteArray, current: ScooterTelemetry): ScooterTelemetry? {
    if (data.size < 14) return null
    val battery = data.readU8(1)
    val speed = data.readU16LE(3)
    val remainRange = data.readU8(5)
    val tripMileage = data.readU16LE(6)
    val totalFrom16bit = data.readU16LE(13)
    val totalFrom32bit = if (data.size >= 19) {
        data.readU8(15) or (data.readU8(16) shl 8) or (data.readU8(17) shl 16) or (data.readU8(18) shl 24)
    } else 0
    val totalMileage = if (totalFrom32bit > 0) totalFrom32bit else totalFrom16bit
    return ScooterTelemetry(
        battery = battery,
        remainRange = remainRange,
        batteryVoltage = current.batteryVoltage,
        batteryCurrent = current.batteryCurrent,
        speed = speed,
        totalMileage = totalMileage,
        tripMileage = tripMileage,
    )
}
