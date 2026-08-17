package com.scooterhub.ble

/*
 * Navee BLE wire protocol.
 *
 * Derived from the MIT-licensed reverse-engineering work in
 * github.com/pepperonas/navee-st3-pro (author: Martin Pfeffer / pepperonas).
 * Reused and extended here under the terms of that MIT license.
 *
 * Frame layout:
 *   [0x55 0xAA] [0x00] [CMD] [LEN]? [DATA...] [CHECKSUM] [0xFE 0xFD]
 */
import java.util.UUID

object NaveeProtocol {

    val SERVICE_UUID: UUID = UUID.fromString("0000d0ff-3c17-d293-8e48-14fe2e4da212")
    val WRITE_CHAR_UUID: UUID = UUID.fromString("0000b002-0000-1000-8000-00805f9b34fb")
    val NOTIFY_CHAR_UUID: UUID = UUID.fromString("0000b003-0000-1000-8000-00805f9b34fb")
    val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    private val HEADER = byteArrayOf(0x55, 0xAA.toByte())
    private val FOOTER = byteArrayOf(0xFE.toByte(), 0xFD.toByte())

    const val CMD_AUTH: Byte = 0x30
    const val CMD_AUTH_KEY: Byte = 0x31
    const val CMD_LOCK: Byte = 0x51
    const val CMD_CRUISE: Byte = 0x52
    const val CMD_ERS: Byte = 0x53
    const val CMD_TAILLIGHT: Byte = 0x54
    const val CMD_AUTO_HEADLIGHT: Byte = 0x57
    const val CMD_SPEED_MODE: Byte = 0x58
    // Below three commands are sourced from pepperonas/navee-st3-pro's write-command table
    // (0x5F / 0x61 / 0x6C) but NOT yet confirmed against this specific scooter's firmware —
    // unlike the commands above, which have been verified over a real BLE session. Test each
    // one at a standstill and confirm the state actually changes (via CMD_STATUS) before
    // relying on it.
    const val CMD_TCS: Byte = 0x5F            // traction control on/off, unverified on this unit
    const val CMD_TURN_SOUND: Byte = 0x60
    const val CMD_PROXIMITY_KEY: Byte = 0x61  // NFC/proximity unlock on/off, unverified on this unit
    const val CMD_SOUND: Byte = 0x6C          // volume 0-100(?), unverified on this unit
    const val CMD_STARTUP_SPEED: Byte = 0x6A
    const val CMD_SPEED_LIMIT: Byte = 0x6B
    const val CMD_MAX_SPEED: Byte = 0x6E
    const val CMD_SET_PARAMS: Byte = 0x6F
    const val CMD_STATUS: Byte = 0x70
    const val CMD_DRIVE_INFO: Byte = 0x71      // "读取行驶" — floats found, meaning unconfirmed
    const val CMD_BATTERY: Byte = 0x72         // defined but silent on this hardware
    const val CMD_BATTERY_SN: Byte = 0x75      // "读取电池SN" = read BATTERY serial number
    const val CMD_BATTERY_EXTRA: Byte = 0x79   // "读取电池额外信息" = temperatureState + currentState. NEW.
    const val CMD_DEVICE_TYPE: Byte = 0x7B     // responds 0xFF = "unrecognized" on mismatched BMS
    const val CMD_FIRMWARE: Byte = 0x73
    const val CMD_SERIAL: Byte = 0x74
    const val CMD_DRIVE_HISTORY: Byte = 0x76
    val CMD_TELEM_HOME: Byte = 0x90.toByte()
    val CMD_TELEM_DRIVE: Byte = 0x92.toByte()

    const val SPEED_MODE_ECO: Byte = 3
    const val SPEED_MODE_SPORT: Byte = 5

    data class ParsedFrame(val cmd: Byte, val data: ByteArray) {
        override fun equals(other: Any?): Boolean =
            other is ParsedFrame && cmd == other.cmd && data.contentEquals(other.data)
        override fun hashCode(): Int = 31 * cmd.hashCode() + data.contentHashCode()
    }

    fun buildFrame(cmd: Byte, data: ByteArray = ByteArray(0)): ByteArray {
        val body = if (data.isEmpty()) {
            byteArrayOf(0, cmd)
        } else {
            byteArrayOf(0, cmd, data.size.toByte()) + data
        }
        val withHeader = HEADER + body
        val checksum = (withHeader.sumOf { it.toInt() and 0xFF } and 0xFF).toByte()
        return withHeader + checksum + FOOTER
    }

    fun statusRequest() = buildFrame(CMD_STATUS)
    fun serialRequest() = buildFrame(CMD_SERIAL)
    fun firmwareRequest() = buildFrame(CMD_FIRMWARE)
    fun batteryRequest() = buildFrame(CMD_BATTERY)
    fun batterySnRequest() = buildFrame(CMD_BATTERY_SN)
    fun batteryExtraRequest() = buildFrame(CMD_BATTERY_EXTRA)
    fun driveInfoRequest() = buildFrame(CMD_DRIVE_INFO)

    fun setLock(locked: Boolean) = buildFrame(CMD_LOCK, byteArrayOf(if (locked) 1 else 0))
    fun setCruise(on: Boolean) = buildFrame(CMD_CRUISE, byteArrayOf(if (on) 1 else 0))
    fun setSpeedMode(mode: Byte) = buildFrame(CMD_SPEED_MODE, byteArrayOf(mode))
    fun setERS(level: Byte) = buildFrame(CMD_ERS, byteArrayOf(level))
    fun setStartupSpeed(level: Byte) = buildFrame(CMD_STARTUP_SPEED, byteArrayOf(level))
    fun setTaillight(on: Boolean) = buildFrame(CMD_TAILLIGHT, byteArrayOf(if (on) 1 else 0))
    fun setAutoHeadlight(on: Boolean) = buildFrame(CMD_AUTO_HEADLIGHT, byteArrayOf(if (on) 1 else 0))
    fun setTurnSound(on: Boolean) = buildFrame(CMD_TURN_SOUND, byteArrayOf(if (on) 1 else 0))
    fun setTcs(on: Boolean) = buildFrame(CMD_TCS, byteArrayOf(if (on) 1 else 0))
    fun setProximityKey(on: Boolean) = buildFrame(CMD_PROXIMITY_KEY, byteArrayOf(if (on) 1 else 0))
    fun setVolume(level: Int) = buildFrame(CMD_SOUND, byteArrayOf(level.coerceIn(0, 100).toByte()))
    fun setMaxSpeed(kmh: Int) = buildFrame(CMD_MAX_SPEED, byteArrayOf(1, kmh.toByte()))
    fun setCustomSpeedLimit(kmh: Int, enabled: Boolean): ByteArray {
        val value = if (enabled) (kmh and 0x7F) or 0x80 else 0
        return buildFrame(CMD_SPEED_LIMIT, byteArrayOf(value.toByte()))
    }

    fun parseFrame(raw: ByteArray): ParsedFrame? {
        if (raw.size < 5 || raw[0] != 0x55.toByte() || raw[1] != 0xAA.toByte() ||
            raw[raw.size - 2] != 0xFE.toByte() || raw[raw.size - 1] != 0xFD.toByte()
        ) return null

        val body = raw.copyOfRange(2, raw.size - 2)
        if (body.size < 2) return null
        val cmd = body[1]

        if (body.size > 3) {
            val len = body[2].toInt() and 0xFF
            val data = if (body.size >= len + 3) {
                body.copyOfRange(3, len + 3)
            } else {
                body.copyOfRange(3, body.size - 1)
            }
            return ParsedFrame(cmd, data)
        }
        return ParsedFrame(cmd, ByteArray(0))
    }

    fun extractPID(scanRecord: ByteArray?): Int? {
        if (scanRecord == null || scanRecord.size <= 8) return null
        val lo = scanRecord[6].toInt() and 0xFF
        val hi = scanRecord[7].toInt() and 0xFF
        return (hi shl 8) or lo
    }
}
