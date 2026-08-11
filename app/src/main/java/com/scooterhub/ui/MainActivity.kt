package com.scooterhub.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.scooterhub.ble.ConnectionState
import com.scooterhub.ble.NaveeAuth
import com.scooterhub.ble.ScooterRepository
import com.scooterhub.databinding.ActivityMainBinding
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var repo: ScooterRepository
    private val rawLog = StringBuilder()
    private val debugLog = StringBuilder()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results.values.all { it }) {
            repo.connect()
        } else {
            binding.connectionState.text = "Missing BLE permissions"
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        repo = ScooterRepository(applicationContext)
        repo.ble.uiLog("=== BUILD MARKER: v7-real-credentials ===")

        // Captured from a real btsnoop trace of the official app's auth handshake.
        // deviceId=88:00:00:01:CC:F1, postAuthParams=06 6A 79 A9 5C, keyIndex=2.
        // This is a one-time setup call — safe to leave in, it just re-saves the same
        // values to SharedPreferences on every launch.
        NaveeAuth(applicationContext).saveCredentials(
            applicationContext,
            "880000 01CCF1".replace(" ", ""),
            "066A79A95C"
        )

        binding.connectButton.setOnClickListener { requestPermissionsAndConnect() }
        binding.requestBatteryButton.setOnClickListener { repo.requestDetailedBattery() }
        binding.requestBatterySnButton.setOnClickListener { repo.requestBatterySn() }
        binding.requestBatteryExtraButton.setOnClickListener { repo.requestBatteryExtra() }
        binding.requestDriveInfoButton.setOnClickListener { repo.requestDriveInfo() }
        binding.forgetButton.setOnClickListener {
            repo.ble.forgetSavedDevice()
            repo.ble.disconnect()
            requestPermissionsAndConnect()
        }
        binding.copyLogButton.setOnClickListener {
            val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("debug log", debugLog.toString()))
            Toast.makeText(this, "Log copied — paste it as a message", Toast.LENGTH_SHORT).show()
        }
        binding.copyRawButton.setOnClickListener {
            val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("raw frames", rawLog.toString()))
            Toast.makeText(this, "Raw frames copied — paste as a message", Toast.LENGTH_SHORT).show()
        }

        observeState()
    }

    private fun requestPermissionsAndConnect() {
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            needed += Manifest.permission.BLUETOOTH_SCAN
            needed += Manifest.permission.BLUETOOTH_CONNECT
        } else {
            needed += Manifest.permission.ACCESS_FINE_LOCATION
        }
        val missing = needed.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) repo.connect() else permissionLauncher.launch(missing.toTypedArray())
    }

    private fun observeState() {
        lifecycleScope.launch {
            repo.ble.connectionState.collect { state ->
                binding.connectionState.text = when (state) {
                    ConnectionState.DISCONNECTED -> "Disconnected"
                    ConnectionState.SCANNING -> "Scanning..."
                    ConnectionState.CONNECTING -> "Connecting..."
                    ConnectionState.CONNECTED -> "Connected"
                }
            }
        }
        lifecycleScope.launch {
            repo.telemetry.collect { t ->
                binding.telemetryText.text =
                    "battery: ${t.battery}%\nvoltage: ${t.batteryVoltage} mV\ncurrent: ${t.batteryCurrent} mA\n" +
                    "range: ${t.remainRange} km\nspeed: ${t.speed}\ntrip: ${t.tripMileage}\ntotal: ${t.totalMileage}"
            }
        }
        lifecycleScope.launch {
            repo.estimatedMotorPowerWatts.collect { watts ->
                binding.powerText.text = "power: %.2f W".format(watts)
            }
        }
        lifecycleScope.launch {
            repo.ble.debugLog.collect { msg ->
                debugLog.insert(0, msg + "\n")
                binding.debugLogText.text = debugLog.toString()
            }
        }
        lifecycleScope.launch {
            repo.ble.rawFrames.collect { raw ->
                rawLog.insert(0, raw.joinToString(" ") { "%02X".format(it) } + "\n")
                binding.rawLogText.text = rawLog.toString()
            }
        }
    }
}
