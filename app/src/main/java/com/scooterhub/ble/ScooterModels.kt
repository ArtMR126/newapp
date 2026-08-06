package com.scooterhub.ble

data class ScooterState(
    val speedMode: Int = SPEED_MODE_ECO_INT,
    val locked: Boolean = false,
    val cruiseOn: Boolean = false,
    val taillightOn: Boolean = false,
    val ersLevel: Int = 0,
    val autoHeadlight: Boolean = false,
    val tcsOn: Boolean = false,
    val turnSound: Boolean = false,
    val maxSpeed: Int = 0,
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
        autoHeadlight = data.readU8(9) != 0,
        tcsOn = data.readU8(12) != 0,
        turnSound = data.readU8(13) != 0,
        maxSpeed = if (data.size > 26) data.readU8(26) else 0,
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
