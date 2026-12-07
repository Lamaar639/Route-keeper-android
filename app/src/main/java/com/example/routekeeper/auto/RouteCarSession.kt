package com.example.routekeeper.auto

import android.content.Intent
import android.content.res.Configuration
import androidx.car.app.AppManager
import androidx.car.app.Screen
import androidx.car.app.ScreenManager
import androidx.car.app.Session
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.example.routekeeper.data.repository.RouteRepositoryProvider
import com.example.routekeeper.data.service.GpsSessionManager

class RouteCarSession : Session() {

    private val mapRenderer by lazy {
        AutoCarMapRenderer(carContext) { stopId ->
            val repo = RouteRepositoryProvider.get(carContext)
            repo.updateSessionState {
                it.copy(
                    autoSelectedStopId = stopId,
                    selectedStopId = stopId
                )
            }
            repo.flushPersistence()
            val screenManager = carContext.getCarService(ScreenManager::class.java)
            if (screenManager.top !is AutoStopDetailScreen) {
                screenManager.push(AutoStopDetailScreen(carContext, stopId))
            }
        }
    }

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onCreate(owner: LifecycleOwner) {
                GpsSessionManager.registerCarContext(carContext)
                runCatching {
                    carContext.getCarService(AppManager::class.java).setSurfaceCallback(mapRenderer)
                }
            }

            override fun onStart(owner: LifecycleOwner) {
                GpsSessionManager.registerCarContext(carContext)
                mapRenderer.updateRouteState(RouteRepositoryProvider.get(carContext).activeDraft.value)
            }

            override fun onPause(owner: LifecycleOwner) {
                GpsSessionManager.flushAllState()
            }

            override fun onStop(owner: LifecycleOwner) {
                GpsSessionManager.flushAllState()
            }

            override fun onDestroy(owner: LifecycleOwner) {
                runCatching {
                    carContext.getCarService(AppManager::class.java).setSurfaceCallback(null)
                }
                mapRenderer.destroy()
                GpsSessionManager.unregisterCarContext(carContext)
            }
        })
    }

    override fun onCreateScreen(intent: Intent): Screen {
        GpsSessionManager.registerCarContext(carContext)
        return AutoRouteHomeScreen(carContext, mapRenderer)
    }

    override fun onCarConfigurationChanged(newConfiguration: Configuration) {
        super.onCarConfigurationChanged(newConfiguration)
        mapRenderer.onConfigurationChanged()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        GpsSessionManager.registerCarContext(carContext)
        mapRenderer.updateRouteState(RouteRepositoryProvider.get(carContext).activeDraft.value)
        runCatching {
            carContext.getCarService(ScreenManager::class.java).top.invalidate()
        }
    }
}
