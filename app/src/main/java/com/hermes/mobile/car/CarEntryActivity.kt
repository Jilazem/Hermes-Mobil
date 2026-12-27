package com.hermes.mobile.car

import android.app.Activity
import android.app.ActivityOptions
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings

/** Araç başlatıcısından gelen dokunuşu Mola ekranına taşır. */
object CarEntry {
    @Suppress("DEPRECATION")
    fun open(from: Activity) {
        MolaCarMode.enableBoth(from)
        // AA girişinde de istenir: süreç AA oturumu boyunca ayakta kalmalı.
        requestBatteryExemptionOnce(from)
        val displayId = runCatching {
            if (Build.VERSION.SDK_INT >= 30) from.display?.displayId else from.windowManager.defaultDisplay.displayId
        }.getOrNull()
        val target = Intent(from, ParkedMolaActivity::class.java)
            .putExtra("hermes_car_entry", true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (displayId != null) from.startActivity(target, ActivityOptions.makeBasic().setLaunchDisplayId(displayId).toBundle())
        else from.startActivity(target)
    }

    /**
     * Android Auto oturumunda ekran kilitliyken süreç Doze'a düşmesin: bir kez pil
     * optimizasyonu muafiyeti istenir. Kullanıcı reddederse bir daha sorulmaz (tekrar
     * soran diyalog sürüş başlangıcını kesintiye uğratıyordu).
     */
    @android.annotation.SuppressLint("BatteryLife")
    fun requestBatteryExemptionOnce(from: Activity) {
        val power = from.getSystemService(PowerManager::class.java) ?: return
        if (power.isIgnoringBatteryOptimizations(from.packageName)) return
        val prefs = from.getSharedPreferences("hermes_battery", Activity.MODE_PRIVATE)
        if (prefs.getBoolean("asked", false)) return
        prefs.edit().putBoolean("asked", true).apply()
        runCatching {
            from.startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                    .setData(Uri.parse("package:${from.packageName}")),
            )
        }
    }
}

/**
 * Araçtaki "Hermes" simgesinin kendi girişi. Telefon ekranı ([com.hermes.mobile.MainActivity])
 * tek kopya çalıştığından araç dokunuşu ona gitseydi telefondaki sohbet araç ekranına taşınırdı.
 */
class CarEntryActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CarEntry.open(this)
        finish()
    }
}
