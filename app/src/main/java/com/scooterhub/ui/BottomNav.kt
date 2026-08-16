package com.scooterhub.ui

import android.app.Activity
import android.content.Intent
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.scooterhub.R

/**
 * Wires a BottomNavigationView (present in each of the 4 tab layouts) so tapping an item
 * switches to the corresponding Activity. Each of the 4 top-level screens is a separate
 * singleTop Activity (declared that way in the manifest); FLAG_ACTIVITY_REORDER_TO_FRONT
 * means switching tabs brings an existing instance back to front instead of recreating it,
 * so BLE state (held in ScooterHub) is never lost and there's no stack of duplicate screens.
 */
object BottomNav {

    enum class Tab(val itemId: Int) {
        DASHBOARD(R.id.nav_dashboard),
        SETTINGS(R.id.nav_settings),
        SERVICE(R.id.nav_service),
        FIRMWARE(R.id.nav_firmware)
    }

    fun setup(activity: Activity, bottomNav: BottomNavigationView, current: Tab) {
        bottomNav.selectedItemId = current.itemId

        bottomNav.setOnItemSelectedListener { item ->
            if (item.itemId == current.itemId) {
                return@setOnItemSelectedListener true
            }

            val target: Class<out Activity> = when (item.itemId) {
                R.id.nav_dashboard -> DashboardActivity::class.java
                R.id.nav_settings -> SettingsActivity::class.java
                R.id.nav_service -> ServiceActivity::class.java
                R.id.nav_firmware -> FirmwareActivity::class.java
                else -> return@setOnItemSelectedListener false
            }

            val intent = Intent(activity, target).apply {
                addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            }
            activity.startActivity(intent)
            activity.overridePendingTransition(0, 0)
            true
        }
    }
}
