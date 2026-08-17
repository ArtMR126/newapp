package com.scooterhub.ui

import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.card.MaterialCardView
import com.google.android.material.switchmaterial.SwitchMaterial
import com.scooterhub.R
import com.scooterhub.ScooterHub
import com.scooterhub.ble.ScooterRepository
import com.scooterhub.ble.ScooterState
import com.scooterhub.databinding.ActivitySettingsBinding
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * All controls here send commands whose byte layout was confirmed by reading the official
 * NAVEE app's own decompiled source (github.com/pepperonas/navee-st3-pro,
 * reverse-engineering/navee-apk-decompiled) — see the comments next to each command in
 * NaveeProtocol.kt for the exact Activity/call site each one came from. A few fields
 * (tyre monitor, night mode, per-zone light levels) have no write command in the official app
 * either, so they stay read-only here too.
 */
class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var repo: ScooterRepository
    private lateinit var container: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        container = binding.settingsContainer

        repo = ScooterHub.repo(applicationContext)

        BottomNav.setup(this, binding.bottomNav, BottomNav.Tab.SETTINGS)

        lifecycleScope.launch {
repo.state.collect { s -> render(s) }
        }
    }

    // ---------------------------------------------------------------------
    // Layout: rebuilt wholesale on every distinct ScooterState. Cheap enough
    // at this size, and it means every row always shows the live device
    // value with no suppressListeners bookkeeping.
    // ---------------------------------------------------------------------

    private fun render(s: ScooterState) {
        container.removeAllViews()

        // --- Riding assist ---------------------------------------------------
        val riding = card("Riding assist")
        selectorRow(
            riding, "Energy recovery (ERS)",
            listOf(0 to "Off", 30 to "30", 60 to "60", 90 to "90"),
            s.ersLevel
        ) { repo.setErsLevel(it) }
        divider(riding)
        selectorRow(
            riding, "Startup speed limiter",
            (0..5).map { it to it.toString() },
            s.startSpeed
        ) { repo.setStartupSpeed(it) }

        // --- Traction & security ----------------------------------------------
        val security = card("Traction & security")
        switchRow(security, "Traction control (TCS)", s.tcsOn) { repo.setTcs(it) }
        divider(security)
        switchRow(security, "Proximity key (NFC unlock)", s.proximityKey) { repo.setProximityKey(it) }
        divider(security)
        selectorRow(
            security, "Auto-lock timeout",
            listOf(1 to "6h", 2 to "12h", 3 to "24h"),
            s.lockTimeMode
        ) { repo.setLockTimeMode(it) }

        // --- Sound ---------------------------------------------------------
        val sound = card("Sound")
        switchRow(sound, "Sound on", s.soundOn) { on -> repo.setSound(on, s.volumeLevel, false) }
        if (s.soundOn) {
            divider(sound)
            volumeRow(sound, s.volumeLevel) { level -> repo.setSound(true, level, false) }
        }

        // --- Lighting --------------------------------------------------------
        val lighting = card("Lighting", "Off / On / Follow (auto)")
        selectorRow(
            lighting, "Ambient light",
            listOf(0 to "Off", 1 to "On", 2 to "Follow"),
            s.ambientLight
        ) { repo.setAmbientLightMode(it) }
        divider(lighting)
        selectorRow(
            lighting, "Logo light",
            listOf(0 to "Off", 1 to "On", 2 to "Follow"),
            s.logoLight
        ) { repo.setLogoLightMode(it) }
        divider(lighting)
        selectorRow(
            lighting, "Daytime running light",
            listOf(0 to "Off", 1 to "On", 2 to "Follow"),
            s.dayRunLight
        ) { repo.setDayRunLightMode(it) }

        // --- Charging --------------------------------------------------------
        val charging = card("Charging")
        selectorRow(
            charging, "Charge limit",
            listOf(80, 85, 90, 95, 100).map { it to "$it%" },
            s.chargeLimit
        ) { repo.setChargeLimit(it) }
        divider(charging)
        switchRow(charging, "Low power mode", s.lowPowerMode) { repo.setLowPowerMode(it) }
        divider(charging)
        switchRow(charging, "Timed charging enabled", s.timedChargeOn) { repo.setTimedCharge(it) }

        // --- Other -----------------------------------------------------------
        val other = card("Other")
        switchRow(other, "Mileage in miles", s.mileageUnit == 1) { repo.setMileageUnit(it) }
        divider(other)
        switchRow(other, "Weather display", s.weatherDisplay) { repo.setWeatherDisplay(it) }
        divider(other)
        switchRow(other, "Long range mode", s.longRangeMode) { repo.setLongRangeMode(it) }

        // --- Slope assist ------------------------------------------------------
        val slope = card(
            "Slope assist",
            "Which bit belongs to which switch below isn't fully confirmed from the decompiled " +
                "source, so these reflect your last action rather than a synced device value."
        )
        switchRow(slope, "Slope support", false) { repo.setSlopeSupMain(it) }
        divider(slope)
        switchRow(slope, "Hill descent control (HDC)", false) { repo.setSlopeSupHdc(it) }
        divider(slope)
        switchRow(slope, "Power assist (PAS)", false) { repo.setSlopeSupPas(it) }

        // --- Diagnostics (no write command found in the official app) --------
        val diagnostics = card(
            "Other reported values (read-only)",
            "No write command exists for these in the official app either."
        )
        infoRow(diagnostics, "Tyre monitor", boolText(s.tyreMonitor))
        infoRow(diagnostics, "Night mode", boolText(s.nightMode))
        infoRow(diagnostics, "Front light level", "${s.lightFront}")
        infoRow(diagnostics, "Rear light level", "${s.lightRear}")
        infoRow(diagnostics, "Side light level", "${s.lightSide}")
        infoRow(diagnostics, "Custom speed-limit cfg", "${s.speedLimitConfig}")
        infoRow(diagnostics, "Regen brake level", "${s.regenBrakeLevel}")
        infoRow(diagnostics, "Slope assist raw byte", "0x%02X".format(s.slopeSupRaw))
    }

    private fun boolText(on: Boolean) = if (on) "on" else "off"

    // ---------------------------------------------------------------------
    // Small view-building helpers
    // ---------------------------------------------------------------------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun card(title: String, subtitle: String? = null): LinearLayout {
        val card = MaterialCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).also { it.bottomMargin = dp(12) }
            radius = dp(12).toFloat()
            cardElevation = 0f
            setCardBackgroundColor(ContextCompat.getColor(context, R.color.card_dark))
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        val titleView = TextView(this).apply {
            text = title
            setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
            textSize = 13f
        }
        content.addView(titleView)
        if (subtitle != null) {
            val subtitleView = TextView(this).apply {
                text = subtitle
                setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                textSize = 11f
                setPadding(0, dp(2), 0, dp(4))
            }
            content.addView(subtitleView)
        }
        card.addView(content)
        container.addView(card)
        return content
    }

    private fun divider(parent: LinearLayout) {
        val d = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
            setBackgroundColor(ContextCompat.getColor(context, R.color.divider))
        }
        parent.addView(d)
    }

    private fun rowLabel(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextColor(ContextCompat.getColor(context, R.color.text_primary))
        textSize = 15f
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    }

    private fun switchRow(parent: LinearLayout, label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(10))
        }
        row.addView(rowLabel(label))
        val switch = SwitchMaterial(this).apply {
            isChecked = checked
            setOnCheckedChangeListener { _, isChecked -> onChange(isChecked) }
        }
        row.addView(switch)
        parent.addView(row)
    }

    private fun selectorRow(
        parent: LinearLayout,
        label: String,
        options: List<Pair<Int, String>>,
        selected: Int,
        onSelect: (Int) -> Unit,
    ) {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, dp(10))
        }
column.addView(rowLabel(label).apply { layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT) })
        val chipsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        options.forEach { (value, text) ->
            val chip = TextView(this).apply {
                this.text = text
                textSize = 13f
                setPadding(dp(14), dp(6), dp(14), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).also { it.marginEnd = dp(8) }
                val selectedNow = value == selected
                setTextColor(
                    ContextCompat.getColor(
                        context,
                        if (selectedNow) R.color.text_primary else R.color.text_secondary
                    )
                )
                background = GradientDrawable().apply {
                    cornerRadius = dp(16).toFloat()
                    setColor(
                        ContextCompat.getColor(
                            context,
                            if (selectedNow) R.color.accent_purple else R.color.bg_dark
                        )
                    )
                }
                setOnClickListener { onSelect(value) }
            }
            chipsRow.addView(chip)
        }
        column.addView(chipsRow)
        parent.addView(column)
    }

    private fun volumeRow(parent: LinearLayout, level: Int, onChange: (Int) -> Unit) {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, dp(4))
        }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        header.addView(rowLabel("Volume"))
        val valueText = TextView(this).apply {
            text = "$level"
            setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
            textSize = 14f
        }
        header.addView(valueText)
        column.addView(header)

        val seekBar = SeekBar(this).apply {
            max = 100
            progress = level
        }
        var pendingLevel = level
        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                valueText.text = "$progress"
                pendingLevel = progress
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                onChange(pendingLevel)
            }
        })
        column.addView(seekBar)
        parent.addView(column)
    }

    private fun infoRow(parent: LinearLayout, label: String, value: String) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }
        row.addView(rowLabel(label).apply {
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
        })
        val valueView = TextView(this).apply {
            text = value
            setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
            textSize = 14f
        }
        row.addView(valueView)
        parent.addView(row)
    }
}
