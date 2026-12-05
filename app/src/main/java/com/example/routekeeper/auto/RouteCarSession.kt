package com.example.routekeeper.auto

import android.content.Intent
import androidx.car.app.Screen
import androidx.car.app.ScreenManager
import androidx.car.app.Session
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.example.routekeeper.data.service.GpsSessionManager

class RouteCarSession : Session() {

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onCreate(owner: LifecycleOwner) {
                GpsSessionManager.registerCarContext(carContext)
            }

            override fun onStart(owner: LifecycleOwner) {
                GpsSessionManager.registerCarContext(carContext)
            }

            override fun onPause(owner: LifecycleOwner) {
                GpsSessionManager.flushAllState()
            }

            override fun onStop(owner: LifecycleOwner) {
                GpsSessionManager.flushAllState()
            }

            override fun onDestroy(owner: LifecycleOwner) {
                GpsSessionManager.unregisterCarContext(carContext)
            }
        })
    }

    override fun onCreateScreen(intent: Intent): Screen {
        GpsSessionManager.registerCarContext(carContext)
        return AutoRouteHomeScreen(carContext)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        GpsSessionManager.registerCarContext(carContext)
        runCatching {
            carContext.getCarService(ScreenManager::class.java).top.invalidate()
        }
    }
}
