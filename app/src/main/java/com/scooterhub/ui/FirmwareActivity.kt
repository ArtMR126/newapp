package com.scooterhub.ui

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.scooterhub.databinding.ActivityFirmwareBinding

class FirmwareActivity : AppCompatActivity() {

    private lateinit var binding: ActivityFirmwareBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityFirmwareBinding.inflate(layoutInflater)
        setContentView(binding.root)

        BottomNav.setup(this, binding.bottomNav, BottomNav.Tab.FIRMWARE)
    }
}
