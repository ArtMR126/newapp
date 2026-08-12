package com.scooterhub

import android.content.Context
import com.scooterhub.ble.NaveeAuth
import com.scooterhub.ble.ScooterRepository

/**
 * Single shared ScooterRepository instance for the whole app. Both DashboardActivity and
 * DebugActivity read from the same live BLE connection instead of each creating their own
 * (which would fight over the connection / open it twice).
 */
object ScooterHub {
    @Volatile
    private var instance: ScooterRepository? = null

    fun repo(context: Context): ScooterRepository =
        instance ?: synchronized(this) {
            instance ?: run {
                val appContext = context.applicationContext
                // Captured from a real btsnoop trace of the official app's auth handshake.
                // deviceId=88:00:00:01:CC:F1, postAuthParams=06 6A 79 A9 5C, keyIndex=2.
                NaveeAuth(appContext).saveCredentials(appContext, "880000 01CCF1".replace(" ", ""), "066A79A95C")
                ScooterRepository(appContext).also { instance = it }
            }
        }
}
