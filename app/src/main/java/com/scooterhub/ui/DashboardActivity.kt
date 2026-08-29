package com.scooterhub.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.scooterhub.R
import com.scooterhub.ScooterHub
import com.scooterhub.ble.ConnectionState
import com.scooterhub.ble.NaveeProtocol
import com.scooterhub.ble.ScooterRepository
import com.scooterhub.ble.ScooterState
import com.scooterhub.databinding.ActivityDashboardBinding
import kotlinx.coroutines.launch

class DashboardActivity : AppCompatActivity() {

    private lateinit var binding: ActivityDashboardBinding
    private lateinit var repo: ScooterRepository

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

        setupControlButtons()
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

    private fun setupControlButtons() {
        binding.ctrlLock.setOnClickListener {
            repo.setLock(!repo.state.value.locked)
        }
        binding.ctrlSpeedMode.setOnClickListener {
            val isSport = repo.state.value.speedMode == NaveeProtocol.SPEED_MODE_SPORT.toInt()
            repo.setSpeedMode(eco = isSport)
        }
        binding.ctrlCruise.setOnClickListener {
            repo.setCruise(!repo.state.value.cruiseOn)
        }
        binding.ctrlTaillight.setOnClickListener {
            repo.setTaillight(!repo.state.value.taillightOn)
        }
        binding.ctrlAutoHeadlight.setOnClickListener {
            repo.setAutoHeadlight(!repo.state.value.autoHeadlight)
        }
        binding.ctrlTurnSound.setOnClickListener {
            repo.setTurnSound(!repo.state.value.turnSound)
        }
        binding.ctrlTcs.setOnClickListener {
            repo.setTcs(!repo.state.value.tcsOn)
        }
        binding.ctrlErs.setOnClickListener {
            val next = when (repo.state.value.ersLevel) {
                0 -> 30
                30 -> 60
                60 -> 90
                else -> 0
            }
            repo.setErsLevel(next)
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

    /** Paints one quick-control button as either "active" (colored) or "inactive" (gray). */
    private fun styleControlButton(
        container: View,
        icon: ImageView,
        subtitle: TextView,
        active: Boolean,
        activeColorRes: Int,
        activeText: String,
        inactiveText: String,
    ) {
        val activeColor = ContextCompat.getColor(this, activeColorRes)
        val inactiveBg = ContextCompat.getColor(this, R.color.control_inactive_bg)
        val inactiveBorder = ContextCompat.getColor(this, R.color.control_inactive_border)
        val inactiveIcon = ContextCompat.getColor(this, R.color.control_inactive_icon)

        val bg = GradientDrawable()
        bg.cornerRadius = resources.displayMetrics.density * 16f
        bg.setStroke((resources.displayMetrics.density * 1.5f).toInt(), if (active) activeColor else inactiveBorder)
        bg.setColor(if (active) (activeColor and 0x00FFFFFF) or 0x26000000 else inactiveBg)
        container.background = bg

        icon.imageTintList = android.content.res.ColorStateList.valueOf(if (active) activeColor else inactiveIcon)
        subtitle.text = if (active) activeText else inactiveText
        subtitle.setTextColor(if (active) activeColor else inactiveIcon)
    }

    private fun renderControls(s: ScooterState) {
        styleControlButton(
            binding.ctrlLock, binding.iconLock, binding.subtitleLock,
            active = s.locked, activeColorRes = R.color.control_red,
            activeText = "Locked", inactiveText = "Unlocked"
        )
        val isSport = s.speedMode == NaveeProtocol.SPEED_MODE_SPORT.toInt()
        styleControlButton(
            binding.ctrlSpeedMode, binding.iconSpeedMode, binding.subtitleSpeedMode,
            active = isSport, activeColorRes = R.color.control_purple,
            activeText = "Sport", inactiveText = "Eco"
        )
        styleControlButton(
            binding.ctrlCruise, binding.iconCruise, binding.subtitleCruise,
            active = s.cruiseOn, activeColorRes = R.color.control_blue,
            activeText = "On", inactiveText = "Off"
        )
        styleControlButton(
            binding.ctrlTaillight, binding.iconTaillight, binding.subtitleTaillight,
            active = s.taillightOn, activeColorRes = R.color.control_orange,
            activeText = "On", inactiveText = "Off"
        )
        styleControlButton(
            binding.ctrlAutoHeadlight, binding.iconAutoHeadlight, binding.subtitleAutoHeadlight,
            active = s.autoHeadlight, activeColorRes = R.color.control_amber,
            activeText = "On", inactiveText = "Off"
        )
        styleControlButton(
            binding.ctrlTurnSound, binding.iconTurnSound, binding.subtitleTurnSound,
            active = s.turnSound, activeColorRes = R.color.control_blue,
            activeText = "On", inactiveText = "Off"
        )
        styleControlButton(
            binding.ctrlTcs, binding.iconTcs, binding.subtitleTcs,
            active = s.tcsOn, activeColorRes = R.color.control_green,
            activeText = "On", inactiveText = "Off"
        )
        val ersText = when (s.ersLevel) {
            30 -> "30%"
            60 -> "60%"
            90 -> "90%"
            else -> "Off"
        }
        styleControlButton(
            binding.ctrlErs, binding.iconErs, binding.subtitleErs,
            active = s.ersLevel > 0, activeColorRes = R.color.control_teal,
            activeText = ersText, inactiveText = "Off"
        )

        if (s.maxSpeed > 0) {
            binding.maxSpeedSeekBar.progress = s.maxSpeed
            binding.maxSpeedValueText.text = "${s.maxSpeed} km/h"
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
            repo.state.collect { s -> renderControls(s) }
        }
    }
}
