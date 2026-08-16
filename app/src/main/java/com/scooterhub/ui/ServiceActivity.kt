package com.scooterhub.ui

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.scooterhub.databinding.ActivityServiceBinding

class ServiceActivity : AppCompatActivity() {

    private lateinit var binding: ActivityServiceBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityServiceBinding.inflate(layoutInflater)
        setContentView(binding.root)

        BottomNav.setup(this, binding.bottomNav, BottomNav.Tab.SERVICE)
    }
}
