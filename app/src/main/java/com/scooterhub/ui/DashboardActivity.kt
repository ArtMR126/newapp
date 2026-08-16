package com.scooterhub.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.scooterhub.ScooterHub
import com.scooterhub.ble.ConnectionState
import com.scooterhub.ble.NaveeProtocol
import com.scooterhub.ble.ScooterRepository
import com.scooterhub.databinding.ActivityDashboardBinding
import kotlinx.coroutines.launch

class DashboardActivity : AppCompatActivity() {

    private lateinit var binding: ActivityDashboardBinding
    private lateinit var repo: ScooterRepository

    private var suppressListeners = false

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results.values.all { it }) {
            repo.connect()
        } else {
            binding.connectionStatus.text = "Missing permissions"
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityDashboardBinding.inflate(layoutInflater)
        setContentView(binding.root)

        repo = ScooterHub.repo(applicationContext)

        binding.connectButton.setOnClickListener { requestPermissionsAndConnect() }
        binding.debugButton.setOnClickListener {
            startActivity(Intent(this, DebugActivity::class.java))
        }

        BottomNav.setup(this, binding.bottomNav, BottomNav.Tab.DASHBOARD)

        setupControlListeners()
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

    private fun setupControlListeners() {
        binding.lockSwitch.setOnCheckedChangeListener { _, checked ->
            if (!suppressListeners) repo.setLock(checked)
        }
        binding.cruiseSwitch.setOnCheckedChangeListener { _, checked ->
            if (!suppressListeners) repo.setCruise(checked)
        }
        binding.taillightSwitch.setOnCheckedChangeListener { _, checked ->
            if (!suppressListeners) repo.setTaillight(checked)
        }
        binding.autoHeadlightSwitch.setOnCheckedChangeListener { _, checked ->
            if (!suppressListeners) repo.setAutoHeadlight(checked)
        }
        binding.turnSoundSwitch.setOnCheckedChangeListener { _, checked ->
            if (!suppressListeners) repo.setTurnSound(checked)
        }
        binding.speedModeSwitch.setOnCheckedChangeListener { _, checked ->
            // checked = Sport, unchecked = Eco
            if (!suppressListeners) repo.setSpeedMode(eco = !checked)
        }
        binding.maxSpeedSeekBar.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                binding.maxSpeedValueText.text = "$progress km/h"
            }
            override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) {}
        })
        binding.applyMaxSpeedButton.setOnClickListener {
            repo.setMaxSpeed(binding.maxSpeedSeekBar.progress)
        }
    }

    private fun observeState() {
        lifecycleScope.launch {
            repo.ble.connectionState.collect { state ->
                binding.connectionStatus.text = when (state) {
                    ConnectionState.DISCONNECTED -> "Disconnected"
                    ConnectionState.SCANNING -> "Scanning..."
                    ConnectionState.CONNECTING -> "Connecting..."
                    ConnectionState.CONNECTED -> "Connected"
                }
                binding.connectButton.text = if (state == ConnectionState.CONNECTED) "Disconnect" else "Connect"
                binding.connectButton.setOnClickListener {
                    if (state == ConnectionState.CONNECTED) repo.disconnect() else requestPermissionsAndConnect()
                }
            }
        }

        lifecycleScope.launch {
            repo.telemetry.collect { t ->
                binding.batteryPercentText.text = "${t.battery} %"
                binding.voltageText.text = "%.1f V".format(t.batteryVoltage / 1000.0)
                binding.currentText.text = "%.2f A".format(t.batteryCurrent / 1000.0)
                binding.rangeText.text = "${t.remainRange} km"
                binding.speedText.text = "${t.speed} km/h"
                binding.tripText.text = "%.1f km".format(t.tripMileage / 1000.0)
                binding.totalText.text = "%.1f km".format(t.totalMileage / 1000.0)
            }
        }

        lifecycleScope.launch {
            repo.estimatedMotorPowerWatts.collect { watts ->
                binding.powerText.text = "%.0f W".format(watts)
            }
        }

        lifecycleScope.launch {
            repo.state.collect { s ->
                suppressListeners = true
                binding.lockSwitch.isChecked = s.locked
                binding.cruiseSwitch.isChecked = s.cruiseOn
                binding.taillightSwitch.isChecked = s.taillightOn
                binding.autoHeadlightSwitch.isChecked = s.autoHeadlight
                binding.turnSoundSwitch.isChecked = s.turnSound
                val isSport = s.speedMode == NaveeProtocol.SPEED_MODE_SPORT.toInt()
                binding.speedModeSwitch.isChecked = isSport
                binding.speedModeValueText.text = if (isSport) "Sport" else "Eco"
                if (s.maxSpeed > 0) {
                    binding.maxSpeedSeekBar.progress = s.maxSpeed
                    binding.maxSpeedValueText.text = "${s.maxSpeed} km/h"
                }
                suppressListeners = false
            }
        }
    }
}
