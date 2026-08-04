package com.scooterhub.ble

import android.content.Context
import android.util.Log
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * Challenge-response pairing handshake.
 *
 * Flow:
 *  1. App sends CMD_AUTH with [keyIndex, 0, deviceId(6 bytes), 0]
 *  2. Scooter replies with an error byte + an encrypted challenge
 *  3. App decrypts the challenge (AES-ECB/NoPadding or XOR fallback, keyed by a
 *     per-installation key selected by keyIndex) and echoes it back via CMD_AUTH_KEY
 *  4. On success, app pushes a saved CMD_SET_PARAMS blob captured during initial pairing
 *
 * deviceId / postAuthParams are per-scooter secrets captured once during the *official*
 * app's pairing flow (e.g. by sniffing your own phone<->scooter traffic) and then reused
 * here. There is no way to derive them without seeing a real pairing session.
 */
class NaveeAuth(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private var deviceId: ByteArray? = null
    private var postAuthParams: ByteArray? = null
    var selectedKeyIndex: Int = 1
        private set

    init {
        prefs.getString(KEY_DEVICE_ID, null)?.let { deviceId = it.hexToByteArray() }
        prefs.getString(KEY_POST_AUTH_PARAMS, null)?.let { postAuthParams = it.hexToByteArray() }
        Log.i(TAG, "Loaded credentials: hasDeviceId=${deviceId != null}, hasPostAuth=${postAuthParams != null}")
    }

    fun hasCredentials(): Boolean = deviceId != null

    fun saveCredentials(context: Context, deviceIdHex: String, postAuthParamsHex: String) {
        deviceId = deviceIdHex.hexToByteArray()
        postAuthParams = postAuthParamsHex.hexToByteArray()
        prefs.edit()
            .putString(KEY_DEVICE_ID, deviceIdHex)
            .putString(KEY_POST_AUTH_PARAMS, postAuthParamsHex)
            .apply()
        Log.i(TAG, "Credentials saved")
    }

    fun buildAuthRequest(): ByteArray? {
        val id = deviceId ?: run {
            Log.e(TAG, "No device ID configured — call saveCredentials() first")
            return null
        }
        selectedKeyIndex = 1
        val header = byteArrayOf(selectedKeyIndex.toByte(), 0)
        val idPadded = id.copyOf(6)
        val data = header + idPadded + byteArrayOf(0)
        return NaveeProtocol.buildFrame(NaveeProtocol.CMD_AUTH, data)
    }

    fun buildPostAuthParams(): ByteArray? {
        val params = postAuthParams ?: return null
        return NaveeProtocol.buildFrame(NaveeProtocol.CMD_SET_PARAMS, params)
    }

    fun processAuthResponse(data: ByteArray): ByteArray? {
        if (data.isEmpty()) return null
        val errorCode = data[0].toInt() and 0xFF
        if (errorCode != 0) Log.e(TAG, "Auth error code: $errorCode")
        val challenge = data.copyOfRange(1, data.size)
        if (challenge.isEmpty()) return null
        val decrypted = decryptChallenge(challenge) ?: return null
        return NaveeProtocol.buildFrame(NaveeProtocol.CMD_AUTH_KEY, decrypted)
    }

    private fun decryptChallenge(encrypted: ByteArray): ByteArray? {
        val key = KEYS[selectedKeyIndex]
        return when {
            encrypted.size == 16 -> aesDecrypt(encrypted, key)
            encrypted.size < 16 -> aesDecrypt(encrypted.copyOf(16), key)
            encrypted[0] == 0.toByte() -> xorDecrypt(encrypted.copyOfRange(1, encrypted.size), key)
            else -> aesDecrypt(encrypted.copyOf(16), key)
        }
    }

    private fun aesDecrypt(data: ByteArray, key: ByteArray): ByteArray? = try {
        val cipher = Cipher.getInstance("AES/ECB/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"))
        cipher.doFinal(data)
    } catch (e: Exception) {
        Log.e(TAG, "AES decrypt failed: ${e.message}")
        null
    }

    private fun xorDecrypt(data: ByteArray, key: ByteArray): ByteArray =
        ByteArray(data.size) { i -> (data[i].toInt() xor key[i % key.size].toInt()).toByte() }

    companion object {
        private const val TAG = "NaveeAuth"
        private const val PREFS_NAME = "navee_auth"
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_POST_AUTH_PARAMS = "post_auth_params"

        // Per-installation static keys, indexed by keyIndex. Index 1 is what the app
        // actually uses (selectedKeyIndex defaults to 1); the others exist for older
        // firmware/keyIndex variants. See docs/PROTOCOL.md.
        private val KEYS: Array<ByteArray> = arrayOf(
            byteArrayOf(-96, -95, -94, -93, -92, -91, -90, -89, -88, -87, -86, -85, -84, -83, -82, -81),
            byteArrayOf(68, 109, 16, 114, 109, -66, 5, -10, 98, -33, -86, -16, 19, 39, 48, 63),
            byteArrayOf(-94, -123, -52, -20, -127, 79, -23, 97, 116, 41, -107, -24, -21, -87, 34, 71),
            byteArrayOf(63, -18, -128, -1, -102, -33, 92, -11, 66, -22, -84, -109, 40, 31, -27, 41),
            byteArrayOf(78, -76, -44, 100, -42, -17, 88, -19, 108, -23, 69, 83, -34, -102, 94, -29),
        )
    }
}

private fun String.hexToByteArray(): ByteArray =
    chunked(2).map { it.toInt(16).toByte() }.toByteArray()
