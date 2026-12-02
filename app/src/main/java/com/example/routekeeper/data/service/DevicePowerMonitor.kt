package com.example.routekeeper.data.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

object DevicePowerMonitor {

    fun isDeviceCharging(context: Context): Boolean {
        val appContext = context.applicationContext
        val batteryStatus = runCatching {
            appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()

        if (batteryStatus != null) {
            val status = batteryStatus.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val plugged = batteryStatus.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
            if (plugged > 0 ||
                status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
            ) {
                return true
            }
        }

        val batteryManager = runCatching {
            appContext.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        }.getOrNull()
        return batteryManager?.isCharging == true
    }

    fun observeIsCharging(context: Context): Flow<Boolean> = callbackFlow {
        val appContext = context.applicationContext
        trySend(isDeviceCharging(appContext))

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                val charging = when (intent?.action) {
                    Intent.ACTION_POWER_CONNECTED -> true
                    Intent.ACTION_POWER_DISCONNECTED -> false
                    else -> {
                        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
                        val plugged = intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
                        plugged > 0 ||
                            status == BatteryManager.BATTERY_STATUS_CHARGING ||
                            status == BatteryManager.BATTERY_STATUS_FULL
                    }
                }
                trySend(charging)
            }
        }

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        runCatching {
            appContext.registerReceiver(receiver, filter)
        }

        awaitClose {
            runCatching {
                appContext.unregisterReceiver(receiver)
            }
        }
    }.distinctUntilChanged()

    fun isBatterySaverEffective(batterySaverEnabled: Boolean, isCharging: Boolean): Boolean {
        return batterySaverEnabled && !isCharging
    }

    fun effectiveGpsIntervalSeconds(userIntervalSeconds: Int, batterySaverActive: Boolean): Int {
        val base = userIntervalSeconds.coerceIn(1, 5)
        return if (batterySaverActive) {
            (base * 4).coerceIn(15, 20)
        } else {
            base
        }
    }
}
