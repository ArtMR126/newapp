package com.scooterhub.ui

import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.scooterhub.R
import com.scooterhub.ScooterHub
import com.scooterhub.ble.ScooterRepository
import com.scooterhub.ble.ScooterState
import com.scooterhub.databinding.ActivitySettingsBinding
import kotlinx.coroutines.launch

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var repo: ScooterRepository

    private var suppressListeners = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        repo = ScooterHub.repo(applicationContext)

        BottomNav.setup(this, binding.bottomNav, BottomNav.Tab.SETTINGS)

        setupControlListeners()
        observeState()
    }

    private fun setupControlListeners() {
        binding.tcsSwitch.setOnCheckedChangeListener { _, checked ->
            if (!suppressListeners) repo.setTcs(checked)
        }
        binding.proximityKeySwitch.setOnCheckedChangeListener { _, checked ->
            if (!suppressListeners) repo.setProximityKey(checked)
        }

        binding.ersSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                binding.ersValueText.text = "$progress"
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
        binding.applyErsButton.setOnClickListener {
            repo.setErsLevel(binding.ersSeekBar.progress)
        }

        binding.startupSpeedSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                binding.startupSpeedValueText.text = "$progress km/h"
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
        binding.applyStartupSpeedButton.setOnClickListener {
            repo.setStartupSpeed(binding.startupSpeedSeekBar.progress)
        }

        binding.volumeSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                binding.volumeValueText.text = "$progress"
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
        binding.applyVolumeButton.setOnClickListener {
            repo.setVolume(binding.volumeSeekBar.progress)
        }
    }

    private fun observeState() {
        lifecycleScope.launch {
            repo.state.collect { s ->
                suppressListeners = true

                binding.tcsSwitch.isChecked = s.tcsOn
                binding.proximityKeySwitch.isChecked = s.proximityKey

                binding.ersSeekBar.progress = s.ersLevel
                binding.ersValueText.text = "${s.ersLevel}"

                binding.startupSpeedSeekBar.progress = s.startSpeed
                binding.startupSpeedValueText.text = "${s.startSpeed} km/h"

                binding.volumeSeekBar.progress = s.volume
                binding.volumeValueText.text = "${s.volume}"

                renderDiagnostics(s)

                suppressListeners = false
            }
        }
    }

    /** Read-only fields from CMD_STATUS that don't have a confirmed write command yet. */
    private fun renderDiagnostics(s: ScooterState) {
        binding.diagnosticsContainer.removeAllViews()
        val rows = listOf(
            "Mileage unit" to if (s.mileageUnit == 1) "mi" else "km",
            "Tyre monitor" to boolText(s.tyreMonitor),
            "Ambient light mode" to "${s.ambientLight}",
            "Night mode" to boolText(s.nightMode),
            "Front light level" to "${s.lightFront}",
            "Rear light level" to "${s.lightRear}",
            "Side light level" to "${s.lightSide}",
            "Custom speed-limit cfg" to "${s.speedLimitConfig}",
            "Logo light" to boolText(s.logoLight),
            "Daytime running light" to boolText(s.dayRunLight),
            "Charge limit" to "${s.chargeLimit}%",
            "Low power mode" to boolText(s.lowPowerMode),
            "Timed charge" to boolText(s.timedChargeOn),
            "Auto-lock timeout" to "${s.autoLockSeconds}s",
            "Regen brake level" to "${s.regenBrakeLevel}",
            "Weather display" to boolText(s.weatherDisplay),
            "Hill assist" to boolText(s.hillAssist),
            "Long range mode" to boolText(s.longRangeMode),
        )
        rows.forEach { (label, value) ->
            binding.diagnosticsContainer.addView(buildDiagnosticRow(label, value))
        }
    }

    private fun boolText(on: Boolean) = if (on) "on" else "off"

    private fun buildDiagnosticRow(label: String, value: String): LinearLayout {
        val density = resources.displayMetrics.density
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (8 * density).toInt(), 0, (8 * density).toInt())
        }
        val labelView = TextView(this).apply {
            text = label
            setTextColor(ContextCompat.getColor(this@SettingsActivity, R.color.text_primary))
            textSize = 14f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val valueView = TextView(this).apply {
            text = value
            setTextColor(ContextCompat.getColor(this@SettingsActivity, R.color.text_secondary))
            textSize = 14f
        }
        row.addView(labelView)
        row.addView(valueView)
        return row
    }
}
