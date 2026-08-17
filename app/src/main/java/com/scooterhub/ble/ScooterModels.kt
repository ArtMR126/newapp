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
data class ScooterState(
    val speedMode: Int = SPEED_MODE_ECO_INT,
    val locked: Boolean = false,
    val cruiseOn: Boolean = false,
    val taillightOn: Boolean = false,
    val ersLevel: Int = 0,
    val mileageUnit: Int = 0,          // offset 8: 0=km, 1=mi
    val autoHeadlight: Boolean = false,
    val tyreMonitor: Boolean = false,  // offset 10
    val ambientLight: Int = 0,         // offset 11: ambient LED mode
    val tcsOn: Boolean = false,
    val turnSound: Boolean = false,
    val proximityKey: Boolean = false, // offset 14: NFC unlock
    val nightMode: Boolean = false,    // offset 15 (pepperonas labels this "auto headlight" too —
                                        // distinct byte from the existing `autoHeadlight` field above,
                                        // exact difference on this unit not yet confirmed)
    val lightFront: Int = 0,           // offset 17: front light level (lightE)
    val lightRear: Int = 0,            // offset 18: rear light level (lightD)
    val lightSide: Int = 0,            // offset 19: side light level (lightS)
    val startSpeed: Int = 0,           // offset 20: initial throttle limit km/h
    val speedLimitConfig: Int = 0,     // offset 21: custom speed-limiter value
    val volume: Int = 0,               // offset 22: 0-100
    val logoLight: Boolean = false,    // offset 24
    val dayRunLight: Boolean = false,  // offset 25
    val maxSpeed: Int = 0,
    val chargeLimit: Int = 0,          // offset 32: 80/90/100 %
    val lowPowerMode: Boolean = false, // offset 33
    val timedChargeOn: Boolean = false,// offset 34
    val autoLockSeconds: Int = 0,      // offset 35
    val regenBrakeLevel: Int = 0,      // offset 36
    val weatherDisplay: Boolean = false, // offset 37
    val hillAssist: Boolean = false,   // offset 38: slope support
    val longRangeMode: Boolean = false,// offset 39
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
        volume = if (data.size > 22) data.readU8(22) else 0,
        logoLight = if (data.size > 24) data.readU8(24) != 0 else false,
        dayRunLight = if (data.size > 25) data.readU8(25) != 0 else false,
        maxSpeed = if (data.size > 26) data.readU8(26) else 0,
        chargeLimit = if (data.size > 32) data.readU8(32) else 0,
        lowPowerMode = if (data.size > 33) data.readU8(33) != 0 else false,
        timedChargeOn = if (data.size > 34) data.readU8(34) != 0 else false,
        autoLockSeconds = if (data.size > 35) data.readU8(35) else 0,
        regenBrakeLevel = if (data.size > 36) data.readU8(36) else 0,
        weatherDisplay = if (data.size > 37) data.readU8(37) != 0 else false,
        hillAssist = if (data.size > 38) data.readU8(38) != 0 else false,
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
