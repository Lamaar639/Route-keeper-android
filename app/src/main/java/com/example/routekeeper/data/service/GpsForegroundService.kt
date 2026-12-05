package com.example.routekeeper.data.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.routekeeper.MainActivity
import com.example.routekeeper.R
import com.example.routekeeper.data.model.GpsBreadcrumb
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

data class AutoArrivalEvent(
    val stopId: String,
    val stopName: String,
    val arrivalLat: Double,
    val arrivalLon: Double
)

data class AutoDepartureEvent(
    val departedLat: Double,
    val departedLon: Double,
    val anchorStopId: String?
)

object GpsTrackingCoordinator {
    private val _breadcrumbs = MutableSharedFlow<GpsBreadcrumb>(extraBufferCapacity = 128)
    val breadcrumbs: SharedFlow<GpsBreadcrumb> = _breadcrumbs.asSharedFlow()

    private val _roadLimitUpdates = MutableSharedFlow<RoadLimitUpdate>(extraBufferCapacity = 128)
    val roadLimitUpdates: SharedFlow<RoadLimitUpdate> = _roadLimitUpdates.asSharedFlow()

    private val _autoArrivalEvents = MutableSharedFlow<AutoArrivalEvent>(extraBufferCapacity = 16)
    val autoArrivalEvents: SharedFlow<AutoArrivalEvent> = _autoArrivalEvents.asSharedFlow()

    private val _autoDepartureEvents = MutableSharedFlow<AutoDepartureEvent>(extraBufferCapacity = 16)
    val autoDepartureEvents: SharedFlow<AutoDepartureEvent> = _autoDepartureEvents.asSharedFlow()

    private val _statusMessage = MutableStateFlow("Tap Navigate on a stop to auto-record GPS & OSM road speed")
    val statusMessage: StateFlow<String> = _statusMessage.asStateFlow()

    private val _isTracking = MutableStateFlow(false)
    val isTracking: StateFlow<Boolean> = _isTracking.asStateFlow()

    @Volatile
    var currentSpeedLimitMph: Float = 30f

    @Volatile
    var currentRoadName: String? = null

    @Volatile
    var currentIntervalSeconds: Int = 5

    @Volatile
    var isBatterySaverActive: Boolean = false

    @Volatile
    var currentStopLabel: String = "Active Delivery"

    @Volatile
    var hasActiveRouteLoaded: Boolean = false

    @Volatile
    var canAutoResumeStandby: Boolean = false

    @Volatile
    var currentTargetStopId: String? = null

    @Volatile
    var currentTargetLat: Double? = null

    @Volatile
    var currentTargetLon: Double? = null

    @Volatile
    var standbyNextStopId: String? = null

    @Volatile
    var standbyNextStopName: String = "Next Delivery"

    @Volatile
    var standbyNextLat: Double? = null

    @Volatile
    var standbyNextLon: Double? = null

    fun updateRouteContext(
        hasActiveRoute: Boolean,
        canAutoResume: Boolean,
        activeTargetId: String?,
        activeTargetLat: Double?,
        activeTargetLon: Double?,
        nextStopId: String?,
        nextStopName: String?,
        nextLat: Double?,
        nextLon: Double?
    ) {
        hasActiveRouteLoaded = hasActiveRoute
        canAutoResumeStandby = hasActiveRoute && canAutoResume
        currentTargetStopId = activeTargetId
        currentTargetLat = activeTargetLat
        currentTargetLon = activeTargetLon
        standbyNextStopId = nextStopId
        standbyNextStopName = nextStopName ?: "Active Route"
        standbyNextLat = nextLat
        standbyNextLon = nextLon
    }

    fun publishBreadcrumb(crumb: GpsBreadcrumb) {
        currentSpeedLimitMph = crumb.speedLimitMph
        if (!crumb.roadName.isNullOrBlank()) {
            currentRoadName = crumb.roadName
        }
        _breadcrumbs.tryEmit(crumb)
    }

    fun publishRoadLimitUpdate(update: RoadLimitUpdate) {
        currentSpeedLimitMph = update.speedLimitMph
        if (!update.roadName.isNullOrBlank()) {
            currentRoadName = update.roadName
        }
        _roadLimitUpdates.tryEmit(update)
    }

    fun publishAutoArrival(event: AutoArrivalEvent) {
        _autoArrivalEvents.tryEmit(event)
    }

    fun publishAutoDeparture(event: AutoDepartureEvent) {
        _autoDepartureEvents.tryEmit(event)
    }

    fun updateStatus(message: String) {
        _statusMessage.value = message
    }

    fun updateTrackingState(running: Boolean) {
        _isTracking.value = running
    }
}

class GpsForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var gpsTracker: GpsTrackerService? = null

    @Volatile
    private var activeApproach: ApproachProgress? = null

    @Volatile
    private var inStandbyMode: Boolean = false

    override fun onCreate() {
        super.onCreate()
        gpsTracker = GpsTrackerService(applicationContext)
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopTrackingAndService()
                return START_NOT_STICKY
            }
            ACTION_START_STANDBY -> {
                val anchorStopId = intent.getStringExtra(EXTRA_ANCHOR_STOP_ID)
                val anchorStopName = intent.getStringExtra(EXTRA_ANCHOR_STOP_NAME) ?: "Delivery Stop"
                val anchorLat = intent.getDoubleExtra(EXTRA_ANCHOR_LAT, Double.NaN)
                val anchorLon = intent.getDoubleExtra(EXTRA_ANCHOR_LON, Double.NaN)
                val baseIntervalSec = intent.getIntExtra(
                    EXTRA_INTERVAL_SECONDS,
                    GpsTrackingCoordinator.currentIntervalSeconds
                ).coerceIn(1, 5)
                val batterySaverActive = intent.getBooleanExtra(
                    EXTRA_BATTERY_SAVER,
                    GpsTrackingCoordinator.isBatterySaverActive
                )

                if (!GpsTrackingCoordinator.hasActiveRouteLoaded ||
                    !GpsTrackingCoordinator.canAutoResumeStandby ||
                    anchorLat.isNaN() || anchorLon.isNaN()
                ) {
                    stopTrackingAndService()
                    return START_NOT_STICKY
                }

                enterStandbyMode(
                    anchorStopId = anchorStopId,
                    anchorStopName = anchorStopName,
                    anchorLat = anchorLat,
                    anchorLon = anchorLon,
                    baseIntervalSec = baseIntervalSec,
                    batterySaverActive = batterySaverActive
                )
            }
            else -> {
                val hasActiveRoute = intent?.getBooleanExtra(
                    EXTRA_HAS_ACTIVE_ROUTE,
                    GpsTrackingCoordinator.hasActiveRouteLoaded
                ) ?: GpsTrackingCoordinator.hasActiveRouteLoaded

                if (!hasActiveRoute || !GpsTrackingCoordinator.hasActiveRouteLoaded) {
                    stopTrackingAndService()
                    return START_NOT_STICKY
                }

                val stopId = intent?.getStringExtra(EXTRA_STOP_ID)
                val stopName = intent?.getStringExtra(EXTRA_STOP_NAME) ?: GpsTrackingCoordinator.currentStopLabel
                val targetLat = intent?.getDoubleExtra(EXTRA_TARGET_LAT, Double.NaN) ?: Double.NaN
                val targetLon = intent?.getDoubleExtra(EXTRA_TARGET_LON, Double.NaN) ?: Double.NaN
                val baseIntervalSec = (intent?.getIntExtra(
                    EXTRA_INTERVAL_SECONDS,
                    GpsTrackingCoordinator.currentIntervalSeconds
                ) ?: GpsTrackingCoordinator.currentIntervalSeconds).coerceIn(1, 5)
                val batterySaverActive = intent?.getBooleanExtra(
                    EXTRA_BATTERY_SAVER,
                    GpsTrackingCoordinator.isBatterySaverActive
                ) ?: GpsTrackingCoordinator.isBatterySaverActive

                enterRecordingMode(
                    stopId = stopId,
                    stopName = stopName,
                    targetLat = targetLat,
                    targetLon = targetLon,
                    baseIntervalSec = baseIntervalSec,
                    batterySaverActive = batterySaverActive
                )
            }
        }
        return START_NOT_STICKY
    }

    private fun startOrUpdateForegroundNotification(
        stopName: String,
        effectiveIntervalSec: Int,
        batterySaverActive: Boolean,
        isStandby: Boolean
    ): Boolean {
        val notification = buildNotification(stopName, effectiveIntervalSec, batterySaverActive, isStandby)
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        } catch (_: SecurityException) {
            GpsTrackingCoordinator.updateStatus("Location permission revoked. Background GPS stopped.")
            false
        }
    }

    private fun enterRecordingMode(
        stopId: String?,
        stopName: String,
        targetLat: Double,
        targetLon: Double,
        baseIntervalSec: Int,
        batterySaverActive: Boolean
    ) {
        if (!GpsTrackingCoordinator.hasActiveRouteLoaded) {
            stopTrackingAndService()
            return
        }
        inStandbyMode = false
        activeApproach = if (!stopId.isNullOrBlank() && !targetLat.isNaN() && !targetLon.isNaN()) {
            ApproachProgress(
                targetStopId = stopId,
                targetLat = targetLat,
                targetLon = targetLon
            )
        } else {
            null
        }

        val effectiveIntervalSec = DevicePowerMonitor.effectiveGpsIntervalSeconds(
            userIntervalSeconds = baseIntervalSec,
            batterySaverActive = batterySaverActive
        )

        GpsTrackingCoordinator.currentStopLabel = stopName
        GpsTrackingCoordinator.currentIntervalSeconds = baseIntervalSec
        GpsTrackingCoordinator.isBatterySaverActive = batterySaverActive

        if (!startOrUpdateForegroundNotification(stopName, effectiveIntervalSec, batterySaverActive, isStandby = false)) {
            stopTrackingAndService()
            return
        }

        val started = gpsTracker?.startTracking(
            scope = serviceScope,
            intervalSeconds = baseIntervalSec,
            batterySaverActive = batterySaverActive,
            onBreadcrumb = { crumb ->
                if (!GpsTrackingCoordinator.hasActiveRouteLoaded) {
                    stopTrackingAndService()
                    return@startTracking
                }
                if (inStandbyMode) return@startTracking

                GpsTrackingCoordinator.publishBreadcrumb(crumb)

                var approach = activeApproach
                if (approach == null && !stopId.isNullOrBlank()) {
                    val syncedLat = GpsTrackingCoordinator.currentTargetLat
                    val syncedLon = GpsTrackingCoordinator.currentTargetLon
                    if (GpsTrackingCoordinator.currentTargetStopId == stopId &&
                        syncedLat != null && syncedLon != null
                    ) {
                        approach = ApproachProgress(stopId, syncedLat, syncedLon)
                    }
                }

                if (approach != null) {
                    val eval = GpsAutoTripPolicy.evaluateArrival(
                        state = approach,
                        fixLat = crumb.latitude,
                        fixLon = crumb.longitude,
                        speedMps = crumb.speedMps,
                        accuracyMeters = crumb.accuracyMeters
                    )
                    activeApproach = eval.updatedState
                    if (eval.hasArrived) {
                        activeApproach = null
                        GpsTrackingCoordinator.updateTrackingState(false)
                        GpsTrackingCoordinator.publishAutoArrival(
                            AutoArrivalEvent(
                                stopId = approach.targetStopId,
                                stopName = stopName,
                                arrivalLat = crumb.latitude,
                                arrivalLon = crumb.longitude
                            )
                        )
                        if (GpsTrackingCoordinator.hasActiveRouteLoaded && GpsTrackingCoordinator.canAutoResumeStandby) {
                            enterStandbyMode(
                                anchorStopId = approach.targetStopId,
                                anchorStopName = stopName,
                                anchorLat = crumb.latitude,
                                anchorLon = crumb.longitude,
                                baseIntervalSec = baseIntervalSec,
                                batterySaverActive = batterySaverActive
                            )
                        } else {
                            stopTrackingAndService()
                        }
                    }
                }
            },
            onRoadLimitResolved = { update ->
                if (!inStandbyMode && GpsTrackingCoordinator.hasActiveRouteLoaded) {
                    GpsTrackingCoordinator.publishRoadLimitUpdate(update)
                }
            },
            onStatusUpdate = { status ->
                if (!inStandbyMode) {
                    GpsTrackingCoordinator.updateStatus(status)
                }
            }
        ) ?: false

        GpsTrackingCoordinator.updateTrackingState(started)
        if (started) {
            val modeTag = if (batterySaverActive) {
                "Battery Saver GPS (${effectiveIntervalSec}s)"
            } else {
                "Background GPS (${effectiveIntervalSec}s)"
            }
            GpsTrackingCoordinator.updateStatus(
                "$modeTag · OSM road speed · $stopName"
            )
        } else {
            stopTrackingAndService()
        }
    }

    private fun enterStandbyMode(
        anchorStopId: String?,
        anchorStopName: String,
        anchorLat: Double,
        anchorLon: Double,
        baseIntervalSec: Int,
        batterySaverActive: Boolean
    ) {
        if (!GpsTrackingCoordinator.hasActiveRouteLoaded || !GpsTrackingCoordinator.canAutoResumeStandby) {
            stopTrackingAndService()
            return
        }
        inStandbyMode = true
        activeApproach = null
        GpsTrackingCoordinator.updateTrackingState(false)

        val effectiveIntervalSec = DevicePowerMonitor.effectiveGpsIntervalSeconds(
            userIntervalSeconds = baseIntervalSec,
            batterySaverActive = batterySaverActive
        )

        if (!startOrUpdateForegroundNotification(anchorStopName, effectiveIntervalSec, batterySaverActive, isStandby = true)) {
            stopTrackingAndService()
            return
        }

        val startedStandby = gpsTracker?.startStandbyWatch { fixLat, fixLon, speedMps, accuracyMeters ->
            if (!GpsTrackingCoordinator.hasActiveRouteLoaded || !GpsTrackingCoordinator.canAutoResumeStandby) {
                stopTrackingAndService()
                return@startStandbyWatch
            }
            if (!inStandbyMode) return@startStandbyWatch

            if (GpsAutoTripPolicy.hasDepartedAnchor(
                    anchorLat = anchorLat,
                    anchorLon = anchorLon,
                    fixLat = fixLat,
                    fixLon = fixLon,
                    speedMps = speedMps,
                    accuracyMeters = accuracyMeters
                )
            ) {
                inStandbyMode = false
                val nextId = GpsTrackingCoordinator.standbyNextStopId
                val nextName = GpsTrackingCoordinator.standbyNextStopName
                val nextLat = GpsTrackingCoordinator.standbyNextLat ?: Double.NaN
                val nextLon = GpsTrackingCoordinator.standbyNextLon ?: Double.NaN

                GpsTrackingCoordinator.publishAutoDeparture(
                    AutoDepartureEvent(
                        departedLat = fixLat,
                        departedLon = fixLon,
                        anchorStopId = anchorStopId
                    )
                )

                enterRecordingMode(
                    stopId = nextId,
                    stopName = nextName,
                    targetLat = nextLat,
                    targetLon = nextLon,
                    baseIntervalSec = baseIntervalSec,
                    batterySaverActive = batterySaverActive
                )
            }
        } ?: false

        if (startedStandby) {
            GpsTrackingCoordinator.updateStatus(
                "Arrived at $anchorStopName · GPS auto-stopped (auto-starts on departure)"
            )
        } else {
            stopTrackingAndService()
        }
    }

    private fun stopTrackingAndService() {
        inStandbyMode = false
        activeApproach = null
        gpsTracker?.stopTracking()
        GpsTrackingCoordinator.updateTrackingState(false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun ensureNotificationChannel() {
        val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val existing = mgr.getNotificationChannel(CHANNEL_ID)
        if (existing == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Navigation GPS & Speed Recording",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Records GPS route and OpenStreetMap road speed limits in the background."
                setShowBadge(false)
            }
            mgr.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(
        stopName: String,
        effectiveIntervalSec: Int,
        batterySaverActive: Boolean,
        isStandby: Boolean
    ): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = when {
            isStandby -> "Arrived at $stopName"
            batterySaverActive -> "RouteKeeper Battery Saver (${effectiveIntervalSec}s)"
            else -> "RouteKeeper GPS Recording (${effectiveIntervalSec}s)"
        }
        val text = if (isStandby) {
            "GPS auto-stopped · Auto-starts when you drive away"
        } else {
            "Recording route & OSM speed limits to $stopName"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(pendingIntent)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .build()
    }

    override fun onDestroy() {
        inStandbyMode = false
        activeApproach = null
        gpsTracker?.stopTracking()
        GpsTrackingCoordinator.updateTrackingState(false)
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "routekeeper_gps_tracking"
        private const val NOTIFICATION_ID = 4102
        private const val ACTION_START = "com.example.routekeeper.action.START_GPS"
        private const val ACTION_START_STANDBY = "com.example.routekeeper.action.START_GPS_STANDBY"
        private const val ACTION_STOP = "com.example.routekeeper.action.STOP_GPS"
        private const val EXTRA_STOP_ID = "extra_stop_id"
        private const val EXTRA_STOP_NAME = "extra_stop_name"
        private const val EXTRA_TARGET_LAT = "extra_target_lat"
        private const val EXTRA_TARGET_LON = "extra_target_lon"
        private const val EXTRA_HAS_ACTIVE_ROUTE = "extra_has_active_route"
        private const val EXTRA_ANCHOR_STOP_ID = "extra_anchor_stop_id"
        private const val EXTRA_ANCHOR_STOP_NAME = "extra_anchor_stop_name"
        private const val EXTRA_ANCHOR_LAT = "extra_anchor_lat"
        private const val EXTRA_ANCHOR_LON = "extra_anchor_lon"
        private const val EXTRA_INTERVAL_SECONDS = "extra_interval_seconds"
        private const val EXTRA_BATTERY_SAVER = "extra_battery_saver"

        fun start(
            context: Context,
            stopName: String,
            intervalSeconds: Int,
            batterySaverActive: Boolean = false,
            stopId: String? = null,
            targetLat: Double? = null,
            targetLon: Double? = null
        ): Boolean {
            if (!GpsTrackingCoordinator.hasActiveRouteLoaded) return false
            val appCtx = context.applicationContext
            val safeInterval = intervalSeconds.coerceIn(1, 5)
            GpsTrackingCoordinator.currentStopLabel = stopName
            GpsTrackingCoordinator.currentIntervalSeconds = safeInterval
            GpsTrackingCoordinator.isBatterySaverActive = batterySaverActive
            GpsTrackingCoordinator.currentTargetStopId = stopId
            GpsTrackingCoordinator.currentTargetLat = targetLat
            GpsTrackingCoordinator.currentTargetLon = targetLon
            val intent = Intent(appCtx, GpsForegroundService::class.java).apply {
                action = ACTION_START
                stopId?.let { putExtra(EXTRA_STOP_ID, it) }
                putExtra(EXTRA_STOP_NAME, stopName)
                putExtra(EXTRA_TARGET_LAT, targetLat ?: Double.NaN)
                putExtra(EXTRA_TARGET_LON, targetLon ?: Double.NaN)
                putExtra(EXTRA_HAS_ACTIVE_ROUTE, true)
                putExtra(EXTRA_INTERVAL_SECONDS, safeInterval)
                putExtra(EXTRA_BATTERY_SAVER, batterySaverActive)
            }
            return runCatching {
                ContextCompat.startForegroundService(appCtx, intent)
                true
            }.getOrDefault(false)
        }

        fun startStandby(
            context: Context,
            anchorStopId: String?,
            anchorStopName: String,
            anchorLat: Double,
            anchorLon: Double,
            intervalSeconds: Int,
            batterySaverActive: Boolean = false
        ): Boolean {
            if (!GpsTrackingCoordinator.hasActiveRouteLoaded || !GpsTrackingCoordinator.canAutoResumeStandby) {
                return false
            }
            val appCtx = context.applicationContext
            val safeInterval = intervalSeconds.coerceIn(1, 5)
            val intent = Intent(appCtx, GpsForegroundService::class.java).apply {
                action = ACTION_START_STANDBY
                anchorStopId?.let { putExtra(EXTRA_ANCHOR_STOP_ID, it) }
                putExtra(EXTRA_ANCHOR_STOP_NAME, anchorStopName)
                putExtra(EXTRA_ANCHOR_LAT, anchorLat)
                putExtra(EXTRA_ANCHOR_LON, anchorLon)
                putExtra(EXTRA_INTERVAL_SECONDS, safeInterval)
                putExtra(EXTRA_BATTERY_SAVER, batterySaverActive)
            }
            return runCatching {
                ContextCompat.startForegroundService(appCtx, intent)
                true
            }.getOrDefault(false)
        }

        fun stop(context: Context) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, GpsForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching {
                appCtx.startService(intent)
            }
        }
    }
}
