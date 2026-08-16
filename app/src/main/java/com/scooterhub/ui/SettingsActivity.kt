package com.scooterhub.ui

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.scooterhub.databinding.ActivitySettingsBinding

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        BottomNav.setup(this, binding.bottomNav, BottomNav.Tab.SETTINGS)
    }
}
