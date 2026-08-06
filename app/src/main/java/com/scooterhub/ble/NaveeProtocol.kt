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
 *   - HEADER = 55 AA
 *   - byte after header is always 0x00 (reserved)
 *   - CMD: 1 byte command id
 *   - LEN: present only when DATA is non-empty; length of DATA
 *   - CHECKSUM: low byte of the sum of every byte from HEADER through DATA (inclusive)
 *   - FOOTER = FE FD
 */
import java.util.UUID

object NaveeProtocol {

    // --- GATT ---
    val SERVICE_UUID: UUID = UUID.fromString("0000d0ff-3c17-d293-8e48-14fe2e4da212")
    val WRITE_CHAR_UUID: UUID = UUID.fromString("0000b002-0000-1000-8000-00805f9b34fb")
    val NOTIFY_CHAR_UUID: UUID = UUID.fromString("0000b003-0000-1000-8000-00805f9b34fb")
    val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    private val HEADER = byteArrayOf(0x55, 0xAA.toByte())
    private val FOOTER = byteArrayOf(0xFE.toByte(), 0xFD.toByte())

    // --- Commands (request/response ids) ---
    const val CMD_AUTH: Byte = 0x30            // 48
    const val CMD_AUTH_KEY: Byte = 0x31        // 49
    const val CMD_LOCK: Byte = 0x51            // 81
    const val CMD_CRUISE: Byte = 0x52          // 82
    const val CMD_ERS: Byte = 0x53             // 83  (energy recovery / regen braking level)
    const val CMD_TAILLIGHT: Byte = 0x54       // 84
    const val CMD_AUTO_HEADLIGHT: Byte = 0x57  // 87
    const val CMD_SPEED_MODE: Byte = 0x58      // 88  (eco/sport)
    const val CMD_TURN_SOUND: Byte = 0x60      // 96
    const val CMD_STARTUP_SPEED: Byte = 0x6A   // 106
    const val CMD_SPEED_LIMIT: Byte = 0x6B     // 107 (custom limit on/off)
    const val CMD_MAX_SPEED: Byte = 0x6E       // 110
    const val CMD_SET_PARAMS: Byte = 0x6F      // 111 (post-auth params blob)
    const val CMD_STATUS: Byte = 0x70          // 112
    const val CMD_DRIVE_INFO: Byte = 0x71      // 113 -- "读取行驶" in official app, purpose unclear, worth probing
    const val CMD_BATTERY: Byte = 0x72         // 114 -- defined but NOT yet decoded, see docs/PROTOCOL.md
    const val CMD_BATTERY_SN: Byte = 0x75      // 117 -- "读取电池SN" = read BATTERY serial number (distinct
                                                // from CMD_SERIAL/0x74, which is the VEHICLE serial). NEW.
    const val CMD_DEVICE_TYPE: Byte = 0x7B     // 123 -- NEW, observed live: responds 0xFF = "unrecognized"
                                                // on a mismatched controller/BMS combo. See docs/PROTOCOL.md.
    const val CMD_FIRMWARE: Byte = 0x73        // 115
    const val CMD_SERIAL: Byte = 0x74          // 116
    const val CMD_DRIVE_HISTORY: Byte = 0x76   // 118
    val CMD_TELEM_HOME: Byte = 0x90.toByte()   // -112
    val CMD_TELEM_DRIVE: Byte = 0x92.toByte()  // -110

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
    fun driveInfoRequest() = buildFrame(CMD_DRIVE_INFO)

    fun setLock(locked: Boolean) = buildFrame(CMD_LOCK, byteArrayOf(if (locked) 1 else 0))
    fun setCruise(on: Boolean) = buildFrame(CMD_CRUISE, byteArrayOf(if (on) 1 else 0))
    fun setSpeedMode(mode: Byte) = buildFrame(CMD_SPEED_MODE, byteArrayOf(mode))
    fun setERS(level: Byte) = buildFrame(CMD_ERS, byteArrayOf(level))
    fun setStartupSpeed(level: Byte) = buildFrame(CMD_STARTUP_SPEED, byteArrayOf(level))
    fun setTaillight(on: Boolean) = buildFrame(CMD_TAILLIGHT, byteArrayOf(if (on) 1 else 0))
    fun setAutoHeadlight(on: Boolean) = buildFrame(CMD_AUTO_HEADLIGHT, byteArrayOf(if (on) 1 else 0))
    fun setTurnSound(on: Boolean) = buildFrame(CMD_TURN_SOUND, byteArrayOf(if (on) 1 else 0))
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
                body.copyOfRange(3, body.size - 1) // checksum byte trimmed
            }
            return ParsedFrame(cmd, data)
        }
        return ParsedFrame(cmd, ByteArray(0))
    }

    /** PID is embedded in the BLE advertisement/scan record at bytes 6-7 (little endian). */
    fun extractPID(scanRecord: ByteArray?): Int? {
        if (scanRecord == null || scanRecord.size <= 8) return null
        val lo = scanRecord[6].toInt() and 0xFF
        val hi = scanRecord[7].toInt() and 0xFF
        return (hi shl 8) or lo
    }
}
