package com.example.routekeeper.data.service

import android.content.Context
import androidx.car.app.CarContext
import com.example.routekeeper.data.model.DeliveryStop
import com.example.routekeeper.data.model.RouteDraft
import com.example.routekeeper.data.repository.RouteRepository
import com.example.routekeeper.data.repository.RouteRepositoryProvider
import com.example.routekeeper.data.repository.StopCompletionUpdate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference

/**
 * Process-wide GPS & delivery progress coordinator shared between the Phone UI (RouteViewModel)
 * and Android Auto (RouteCarAppService) so both screens stay synchronized in real time.
 */
object GpsSessionManager {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val initLock = Any()

    @Volatile
    private var initialized = false

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var repositoryRef: RouteRepository? = null

    @Volatile
    private var fallbackTracker: GpsTrackerService? = null

    private val _gpsStatusMessage = MutableStateFlow(
        "Tap Navigate on any stop to auto-record GPS & speed"
    )
    val gpsStatusMessage: StateFlow<String> = _gpsStatusMessage.asStateFlow()

    private val _isDeviceCharging = MutableStateFlow(false)
    val isDeviceCharging: StateFlow<Boolean> = _isDeviceCharging.asStateFlow()

    private val _isBatterySaverActive = MutableStateFlow(false)
    val isBatterySaverActive: StateFlow<Boolean> = _isBatterySaverActive.asStateFlow()

    private val _isCarConnected = MutableStateFlow(false)
    val isCarConnected: StateFlow<Boolean> = _isCarConnected.asStateFlow()

    @Volatile
    private var activeCarContextRef: WeakReference<CarContext>? = null

    fun registerCarContext(carContext: CarContext) {
        ensureInitialized(carContext)
        activeCarContextRef = WeakReference(carContext)
        _isCarConnected.value = true
    }

    fun unregisterCarContext(carContext: CarContext) {
        val current = activeCarContextRef?.get()
        if (current == null || current === carContext) {
            activeCarContextRef = null
            _isCarConnected.value = false
        }
        repositoryRef?.flushPersistence()
    }

    fun flushAllState() {
        repositoryRef?.flushPersistence()
    }

    fun tryLaunchNavigationOnConnectedCar(stop: DeliveryStop, defaultNavApp: String): Boolean {
        val carCtx = activeCarContextRef?.get() ?: return false
        return NavigationLauncher.launchOnCar(carCtx, stop, defaultNavApp)
    }

    fun ensureInitialized(context: Context) {
        val appCtx = context.applicationContext
        if (initialized) return
        synchronized(initLock) {
            if (initialized) return
            appContext = appCtx
            val repo = RouteRepositoryProvider.get(appCtx)
            repositoryRef = repo
            fallbackTracker = GpsTrackerService(appCtx)

            val restoredMsg = repo.sessionState.value.gpsStatusMessage
            if (!restoredMsg.isNullOrBlank()) {
                _gpsStatusMessage.value = restoredMsg
            }

            syncGpsCoordinatorRouteContext(repo.activeDraft.value)

            val chargingFlow = DevicePowerMonitor.observeIsCharging(appCtx)
                .stateIn(scope, SharingStarted.Eagerly, DevicePowerMonitor.isDeviceCharging(appCtx))
            val saverFlow = combine(repo.preferences, chargingFlow) { prefs, charging ->
                DevicePowerMonitor.isBatterySaverEffective(prefs.batterySaverEnabled, charging)
            }.stateIn(
                scope,
                SharingStarted.Eagerly,
                DevicePowerMonitor.isBatterySaverEffective(
                    repo.preferences.value.batterySaverEnabled,
                    DevicePowerMonitor.isDeviceCharging(appCtx)
                )
            )

            scope.launch {
                chargingFlow.collect { _isDeviceCharging.value = it }
            }
            scope.launch {
                saverFlow.collect { saverActive ->
                    _isBatterySaverActive.value = saverActive
                    OsmSpeedLimitService.isBatterySaverActive = saverActive
                    GpsTrackingCoordinator.isBatterySaverActive = saverActive
                }
            }
            scope.launch {
                saverFlow.drop(1).collect { saverActive ->
                    reconfigureActiveGpsForCurrentSettings(appCtx, saverActive)
                }
            }

            scope.launch {
                repo.activeDraft.collect { draft ->
                    syncGpsCoordinatorRouteContext(draft)
                    if (draft == null) {
                        fallbackTracker?.stopTracking()
                        GpsForegroundService.stop(appCtx)
                    }
                }
            }
            scope.launch {
                GpsTrackingCoordinator.breadcrumbs.collect { crumb ->
                    val draft = repo.activeDraft.value
                    if (draft == null) {
                        fallbackTracker?.stopTracking()
                        GpsForegroundService.stop(appCtx)
                    } else if (draft.isRecordingGps) {
                        repo.appendGpsBreadcrumb(crumb)
                    }
                }
            }
            scope.launch {
                GpsTrackingCoordinator.roadLimitUpdates.collect { update ->
                    if (repo.activeDraft.value != null) {
                        repo.updateBreadcrumbRoadLimit(
                            breadcrumbId = update.breadcrumbId,
                            speedLimitMph = update.speedLimitMph,
                            roadName = update.roadName,
                            source = update.source
                        )
                    }
                }
            }
            scope.launch {
                GpsTrackingCoordinator.autoArrivalEvents.collect { event ->
                    handleAutoArrivalEvent(appCtx, event)
                }
            }
            scope.launch {
                GpsTrackingCoordinator.autoDepartureEvents.collect { event ->
                    handleAutoDepartureEvent(appCtx, event)
                }
            }
            scope.launch {
                GpsTrackingCoordinator.statusMessage.collect { status ->
                    val draft = repo.activeDraft.value
                    if (draft != null && (draft.isRecordingGps || draft.isAutoResumeStandby)) {
                        _gpsStatusMessage.value = status
                    }
                }
            }

            resumeRestoredGpsIfNeeded(appCtx)
            initialized = true
        }
    }

    fun hasLocationPermission(context: Context): Boolean {
        ensureInitialized(context)
        return fallbackTracker?.hasLocationPermission() == true
    }

    fun setStatusMessage(context: Context, message: String) {
        ensureInitialized(context)
        _gpsStatusMessage.value = message
    }

    fun resolveNextStopForDeparture(draft: RouteDraft, anchorStopId: String?): DeliveryStop? {
        val remaining = draft.stops.filter { !it.delivered }
        if (remaining.isEmpty()) return null
        if (anchorStopId == null) return remaining.first()
        val arrivedStop = draft.stops.find { it.id == anchorStopId }
        return if (arrivedStop != null && !arrivedStop.delivered) {
            remaining.firstOrNull { it.id != anchorStopId } ?: remaining.first()
        } else {
            remaining.first()
        }
    }

    fun syncGpsCoordinatorRouteContext(draft: RouteDraft?) {
        if (draft == null) {
            GpsTrackingCoordinator.updateRouteContext(
                hasActiveRoute = false,
                canAutoResume = false,
                activeTargetId = null,
                activeTargetLat = null,
                activeTargetLon = null,
                nextStopId = null,
                nextStopName = null,
                nextLat = null,
                nextLon = null
            )
            return
        }
        val activeStop = draft.activeNavigatingStopId?.let { id -> draft.stops.find { it.id == id } }
        val nextDepartureStop = resolveNextStopForDeparture(draft, draft.arrivedAnchorStopId)
        val hasRemainingStops = draft.stops.any { !it.delivered }
        GpsTrackingCoordinator.updateRouteContext(
            hasActiveRoute = true,
            canAutoResume = hasRemainingStops,
            activeTargetId = activeStop?.id,
            activeTargetLat = activeStop?.latitude,
            activeTargetLon = activeStop?.longitude,
            nextStopId = nextDepartureStop?.id,
            nextStopName = nextDepartureStop?.name,
            nextLat = nextDepartureStop?.latitude,
            nextLon = nextDepartureStop?.longitude
        )
    }

    private fun resumeRestoredGpsIfNeeded(context: Context) {
        val repo = repositoryRef ?: return
        val draft = repo.activeDraft.value ?: return
        val restoredSession = repo.sessionState.value
        syncGpsCoordinatorRouteContext(draft)

        if (draft.isRecordingGps) {
            if (!GpsTrackingCoordinator.isTracking.value) {
                if (hasLocationPermission(context)) {
                    reconfigureActiveGpsForCurrentSettings(context, _isBatterySaverActive.value)
                    val activeStopName = draft.activeNavigatingStopId?.let { id ->
                        draft.stops.find { it.id == id }?.name
                    } ?: draft.name
                    _gpsStatusMessage.value = "Resumed GPS recording · $activeStopName"
                } else {
                    repo.pauseNavigationSegment()
                    _gpsStatusMessage.value =
                        "GPS paused on relaunch (${draft.actualTrack.size} pts saved) · Grant location permission to resume"
                }
            }
        } else if (draft.isAutoResumeStandby &&
            draft.stops.any { !it.delivered } &&
            draft.arrivedAnchorLat != null &&
            draft.arrivedAnchorLon != null
        ) {
            if (hasLocationPermission(context)) {
                startStandbyDepartureWatchForDraft(context, draft)
                _gpsStatusMessage.value = restoredSession.gpsStatusMessage
                    ?: "At stop · GPS auto-stopped (auto-starts when driving away)"
            } else {
                repo.pauseNavigationSegment()
            }
        } else if (restoredSession.gpsStatusMessage.isNullOrBlank()) {
            _gpsStatusMessage.value = when {
                draft.isTrackCombined ->
                    "All stops done · ${draft.trackSegments.size} segments combined (${draft.actualTrack.size} pts)"
                draft.actualTrack.isNotEmpty() ->
                    "${draft.actualTrack.size} saved GPS pts · Tap Navigate to resume"
                else -> "Tap Navigate on any stop to auto-record GPS & speed"
            }
        }
    }

    fun startNavigationTrackingForStop(context: Context, stop: DeliveryStop): Boolean {
        ensureInitialized(context)
        val appCtx = context.applicationContext
        val repo = repositoryRef ?: return false
        val draft = repo.activeDraft.value ?: return false
        if (!hasLocationPermission(appCtx)) {
            _gpsStatusMessage.value = "Grant location permission to auto-record GPS while navigating"
            return false
        }

        val intervalSec = repo.preferences.value.gpsIntervalSeconds.coerceIn(1, 5)
        val saverActive = _isBatterySaverActive.value
        val effectiveInterval = DevicePowerMonitor.effectiveGpsIntervalSeconds(intervalSec, saverActive)
        fallbackTracker?.stopTracking()
        repo.beginNavigationSegment(stop.id, stop.name)
        syncGpsCoordinatorRouteContext(repo.activeDraft.value ?: draft)

        val startedForeground = GpsForegroundService.start(
            context = appCtx,
            stopName = stop.name,
            intervalSeconds = intervalSec,
            batterySaverActive = saverActive,
            stopId = stop.id,
            targetLat = stop.latitude,
            targetLon = stop.longitude
        )
        if (!startedForeground) {
            startFallbackRecordingWithGeofence(
                context = appCtx,
                stopId = stop.id,
                stopName = stop.name,
                targetLat = stop.latitude,
                targetLon = stop.longitude,
                intervalSec = intervalSec,
                saverActive = saverActive
            )
        }
        val modeDesc = if (saverActive) "Battery Saver ${effectiveInterval}s" else "${effectiveInterval}s · OSM limits"
        _gpsStatusMessage.value = "Background GPS ($modeDesc) · Navigating to ${stop.name}"
        repo.updateSessionState {
            it.copy(
                gpsStatusMessage = _gpsStatusMessage.value,
                selectedStopId = stop.id,
                autoSelectedStopId = stop.id
            )
        }
        repo.flushPersistence()
        val dropCue = stop.dropNumber?.let { "Drop $it, " } ?: ""
        DriverMateVoiceAssistant.speakIfEnabled(
            appCtx,
            repo.preferences.value.audioAlertsEnabled,
            "Navigating to $dropCue${stop.name}."
        )
        return true
    }

    fun startRouteTracking(context: Context): Boolean {
        ensureInitialized(context)
        val appCtx = context.applicationContext
        val repo = repositoryRef ?: return false
        val draft = repo.activeDraft.value ?: return false
        val nextStop = draft.stops.firstOrNull { !it.delivered }
        return if (nextStop != null) {
            startNavigationTrackingForStop(appCtx, nextStop)
        } else {
            val intervalSec = repo.preferences.value.gpsIntervalSeconds.coerceIn(1, 5)
            val saverActive = _isBatterySaverActive.value
            val effectiveInterval = DevicePowerMonitor.effectiveGpsIntervalSeconds(intervalSec, saverActive)
            if (!hasLocationPermission(appCtx)) {
                _gpsStatusMessage.value =
                    "Location permission required to record ${effectiveInterval}s GPS & OSM speed telemetry."
                return false
            }
            fallbackTracker?.stopTracking()
            repo.setRouteTrackingState(recording = true)
            syncGpsCoordinatorRouteContext(repo.activeDraft.value ?: draft)
            val startedForeground = GpsForegroundService.start(
                context = appCtx,
                stopName = draft.name,
                intervalSeconds = intervalSec,
                batterySaverActive = saverActive
            )
            if (!startedForeground) {
                startFallbackRecordingWithGeofence(
                    context = appCtx,
                    stopId = null,
                    stopName = draft.name,
                    targetLat = null,
                    targetLon = null,
                    intervalSec = intervalSec,
                    saverActive = saverActive
                )
            }
            val modeDesc = if (saverActive) "Battery Saver ${effectiveInterval}s" else "${effectiveInterval}s · OSM limits"
            _gpsStatusMessage.value = "Background GPS ($modeDesc) active"
            repo.updateSessionState { it.copy(gpsStatusMessage = _gpsStatusMessage.value) }
            true
        }
    }

    fun reconfigureActiveGpsForCurrentSettings(context: Context, saverActive: Boolean) {
        val appCtx = context.applicationContext
        val repo = repositoryRef ?: return
        val draft = repo.activeDraft.value ?: return
        if (!hasLocationPermission(appCtx)) return
        val intervalSec = repo.preferences.value.gpsIntervalSeconds.coerceIn(1, 5)

        if (draft.isAutoResumeStandby && !draft.isRecordingGps &&
            draft.arrivedAnchorLat != null && draft.arrivedAnchorLon != null &&
            draft.stops.any { !it.delivered }
        ) {
            startStandbyDepartureWatchForDraft(appCtx, draft)
            return
        }
        if (!draft.isRecordingGps) return

        val effectiveInterval = DevicePowerMonitor.effectiveGpsIntervalSeconds(intervalSec, saverActive)
        val activeStop = draft.activeNavigatingStopId?.let { id ->
            draft.stops.find { it.id == id }
        }
        val activeStopName = activeStop?.name ?: draft.name

        syncGpsCoordinatorRouteContext(draft)
        val startedForeground = GpsForegroundService.start(
            context = appCtx,
            stopName = activeStopName,
            intervalSeconds = intervalSec,
            batterySaverActive = saverActive,
            stopId = activeStop?.id,
            targetLat = activeStop?.latitude,
            targetLon = activeStop?.longitude
        )
        if (!startedForeground) {
            startFallbackRecordingWithGeofence(
                context = appCtx,
                stopId = activeStop?.id,
                stopName = activeStopName,
                targetLat = activeStop?.latitude,
                targetLon = activeStop?.longitude,
                intervalSec = intervalSec,
                saverActive = saverActive
            )
        }
        val modeTag = if (saverActive) "Battery Saver (${effectiveInterval}s)" else "${effectiveInterval}s"
        _gpsStatusMessage.value = "GPS polling adjusted to $modeTag · $activeStopName"
    }

    private fun startFallbackRecordingWithGeofence(
        context: Context,
        stopId: String?,
        stopName: String,
        targetLat: Double?,
        targetLon: Double?,
        intervalSec: Int,
        saverActive: Boolean
    ) {
        val repo = repositoryRef ?: return
        val tracker = fallbackTracker ?: return
        var approach = if (stopId != null && targetLat != null && targetLon != null) {
            ApproachProgress(stopId, targetLat, targetLon)
        } else null

        tracker.startTracking(
            scope = scope,
            intervalSeconds = intervalSec,
            batterySaverActive = saverActive,
            onBreadcrumb = { crumb ->
                val currentDraft = repo.activeDraft.value
                if (currentDraft == null) {
                    tracker.stopTracking()
                    return@startTracking
                }
                if (!currentDraft.isRecordingGps) return@startTracking
                repo.appendGpsBreadcrumb(crumb)

                if (approach == null && stopId != null) {
                    val freshStop = currentDraft.stops.find { it.id == stopId }
                    if (freshStop?.latitude != null && freshStop.longitude != null) {
                        approach = ApproachProgress(stopId, freshStop.latitude, freshStop.longitude)
                    }
                }
                approach?.let { curApproach ->
                    val eval = GpsAutoTripPolicy.evaluateArrival(
                        state = curApproach,
                        fixLat = crumb.latitude,
                        fixLon = crumb.longitude,
                        speedMps = crumb.speedMps,
                        accuracyMeters = crumb.accuracyMeters
                    )
                    approach = eval.updatedState
                    if (eval.hasArrived) {
                        approach = null
                        tracker.stopTracking()
                        handleAutoArrivalEvent(
                            context,
                            AutoArrivalEvent(
                                stopId = curApproach.targetStopId,
                                stopName = stopName,
                                arrivalLat = crumb.latitude,
                                arrivalLon = crumb.longitude
                            )
                        )
                    }
                }
            },
            onRoadLimitResolved = { update ->
                if (repo.activeDraft.value != null) {
                    repo.updateBreadcrumbRoadLimit(
                        breadcrumbId = update.breadcrumbId,
                        speedLimitMph = update.speedLimitMph,
                        roadName = update.roadName,
                        source = update.source
                    )
                }
            },
            onStatusUpdate = { status -> _gpsStatusMessage.value = status }
        )
    }

    private fun startStandbyDepartureWatchForDraft(context: Context, draft: RouteDraft) {
        val appCtx = context.applicationContext
        val repo = repositoryRef ?: return
        val tracker = fallbackTracker ?: return
        val anchorLat = draft.arrivedAnchorLat ?: return
        val anchorLon = draft.arrivedAnchorLon ?: return
        if (!draft.stops.any { !it.delivered }) {
            tracker.stopTracking()
            GpsForegroundService.stop(appCtx)
            return
        }
        syncGpsCoordinatorRouteContext(draft)
        val anchorStopName = draft.arrivedAnchorStopId?.let { id ->
            draft.stops.find { it.id == id }?.name
        } ?: draft.name
        val intervalSec = repo.preferences.value.gpsIntervalSeconds.coerceIn(1, 5)
        val saverActive = _isBatterySaverActive.value

        tracker.stopTracking()
        val startedForegroundStandby = GpsForegroundService.startStandby(
            context = appCtx,
            anchorStopId = draft.arrivedAnchorStopId,
            anchorStopName = anchorStopName,
            anchorLat = anchorLat,
            anchorLon = anchorLon,
            intervalSeconds = intervalSec,
            batterySaverActive = saverActive
        )
        if (!startedForegroundStandby) {
            tracker.startStandbyWatch { fixLat, fixLon, speedMps, accuracy ->
                val cur = repo.activeDraft.value
                if (cur == null || !cur.isAutoResumeStandby || cur.stops.all { it.delivered }) {
                    tracker.stopTracking()
                    return@startStandbyWatch
                }
                if (GpsAutoTripPolicy.hasDepartedAnchor(anchorLat, anchorLon, fixLat, fixLon, speedMps, accuracy)) {
                    tracker.stopTracking()
                    handleAutoDepartureEvent(
                        appCtx,
                        AutoDepartureEvent(
                            departedLat = fixLat,
                            departedLon = fixLon,
                            anchorStopId = draft.arrivedAnchorStopId
                        )
                    )
                }
            }
        }
    }

    private fun handleAutoArrivalEvent(context: Context, event: AutoArrivalEvent) {
        val appCtx = context.applicationContext
        val repo = repositoryRef ?: return
        val draft = repo.activeDraft.value ?: return
        if (!draft.isRecordingGps) return

        val canStandby = repo.autoPauseOnArrival(event.stopId, event.arrivalLat, event.arrivalLon)
        val updatedDraft = repo.activeDraft.value
        syncGpsCoordinatorRouteContext(updatedDraft)

        if (canStandby && updatedDraft != null) {
            if (!GpsForegroundService.startStandby(
                    context = appCtx,
                    anchorStopId = event.stopId,
                    anchorStopName = event.stopName,
                    anchorLat = event.arrivalLat,
                    anchorLon = event.arrivalLon,
                    intervalSeconds = repo.preferences.value.gpsIntervalSeconds.coerceIn(1, 5),
                    batterySaverActive = _isBatterySaverActive.value
                )
            ) {
                startStandbyDepartureWatchForDraft(appCtx, updatedDraft)
            }
            _gpsStatusMessage.value =
                "Arrived at ${event.stopName} · GPS auto-stopped (auto-starts when driving away)"
        } else {
            fallbackTracker?.stopTracking()
            GpsForegroundService.stop(appCtx)
            _gpsStatusMessage.value = "Arrived at ${event.stopName} · GPS auto-stopped"
        }
        repo.updateSessionState { it.copy(gpsStatusMessage = _gpsStatusMessage.value) }
        repo.flushPersistence()
        DriverMateVoiceAssistant.speakIfEnabled(
            appCtx,
            repo.preferences.value.audioAlertsEnabled,
            "Arrived at ${event.stopName}. G P S paused."
        )
    }

    private fun handleAutoDepartureEvent(context: Context, event: AutoDepartureEvent) {
        val appCtx = context.applicationContext
        val repo = repositoryRef ?: return
        val draft = repo.activeDraft.value
        if (draft == null || draft.stops.all { it.delivered }) {
            fallbackTracker?.stopTracking()
            GpsForegroundService.stop(appCtx)
            return
        }
        if (draft.isRecordingGps) return

        val nextStop = resolveNextStopForDeparture(draft, event.anchorStopId ?: draft.arrivedAnchorStopId)
        if (nextStop == null) {
            fallbackTracker?.stopTracking()
            GpsForegroundService.stop(appCtx)
            return
        }

        repo.beginNavigationSegment(nextStop.id, nextStop.name)
        val updatedDraft = repo.activeDraft.value ?: draft
        syncGpsCoordinatorRouteContext(updatedDraft)

        if (!GpsTrackingCoordinator.isTracking.value) {
            val intervalSec = repo.preferences.value.gpsIntervalSeconds.coerceIn(1, 5)
            val saverActive = _isBatterySaverActive.value
            val startedForeground = GpsForegroundService.start(
                context = appCtx,
                stopName = nextStop.name,
                intervalSeconds = intervalSec,
                batterySaverActive = saverActive,
                stopId = nextStop.id,
                targetLat = nextStop.latitude,
                targetLon = nextStop.longitude
            )
            if (!startedForeground) {
                startFallbackRecordingWithGeofence(
                    context = appCtx,
                    stopId = nextStop.id,
                    stopName = nextStop.name,
                    targetLat = nextStop.latitude,
                    targetLon = nextStop.longitude,
                    intervalSec = intervalSec,
                    saverActive = saverActive
                )
            }
        }
        _gpsStatusMessage.value = "Driving away · GPS auto-started (${nextStop.name})"
        repo.updateSessionState {
            it.copy(
                gpsStatusMessage = _gpsStatusMessage.value,
                autoSelectedStopId = nextStop.id
            )
        }
        repo.flushPersistence()
        DriverMateVoiceAssistant.speakIfEnabled(
            appCtx,
            repo.preferences.value.audioAlertsEnabled,
            "Driving away. Next stop, ${nextStop.name}. G P S resumed."
        )
    }

    fun stopRouteTracking(context: Context) {
        ensureInitialized(context)
        val appCtx = context.applicationContext
        val repo = repositoryRef ?: return
        fallbackTracker?.stopTracking()
        GpsForegroundService.stop(appCtx)
        repo.pauseNavigationSegment()
        syncGpsCoordinatorRouteContext(repo.activeDraft.value)
        val draft = repo.activeDraft.value
        _gpsStatusMessage.value = if (draft?.isTrackCombined == true) {
            "All stops done · ${draft.trackSegments.size} segments combined (${draft.actualTrack.size} pts)"
        } else {
            "GPS stopped (${draft?.actualTrack?.size ?: 0} pts saved) · Tap Navigate or Play to resume"
        }
        repo.updateSessionState { it.copy(gpsStatusMessage = _gpsStatusMessage.value) }
        repo.flushPersistence()
    }

    fun markStopDelivered(context: Context, stopId: String): StopCompletionUpdate {
        ensureInitialized(context)
        val appCtx = context.applicationContext
        val repo = repositoryRef ?: return StopCompletionUpdate(
            stopNowDelivered = false,
            wasActiveNavigationStop = false,
            shouldStopRecording = false,
            allDeliveriesCompleted = false,
            combinedSegmentCount = 0,
            combinedBreadcrumbCount = 0
        )
        val update = repo.markStopDelivered(stopId)
        val updatedDraft = repo.activeDraft.value
        syncGpsCoordinatorRouteContext(updatedDraft)

        if (update.allDeliveriesCompleted) {
            fallbackTracker?.stopTracking()
            GpsForegroundService.stop(appCtx)
            _gpsStatusMessage.value =
                "✓ All stops complete · ${update.combinedSegmentCount} GPS segment(s) joined (${update.combinedBreadcrumbCount} pts)"
            DriverMateVoiceAssistant.speakIfEnabled(
                appCtx,
                repo.preferences.value.audioAlertsEnabled,
                "All deliveries complete. Route track saved."
            )
        } else if (update.shouldStopRecording) {
            if (updatedDraft != null &&
                updatedDraft.isAutoResumeStandby &&
                updatedDraft.arrivedAnchorLat != null &&
                updatedDraft.arrivedAnchorLon != null &&
                hasLocationPermission(appCtx)
            ) {
                startStandbyDepartureWatchForDraft(appCtx, updatedDraft)
                _gpsStatusMessage.value =
                    "Delivery complete · GPS auto-stopped (auto-starts when driving away)"
            } else {
                fallbackTracker?.stopTracking()
                GpsForegroundService.stop(appCtx)
                _gpsStatusMessage.value =
                    "Delivery complete · GPS stopped. Tap Navigate on next stop to resume"
            }
        }
        repo.updateSessionState { cur ->
            val nextStopId = updatedDraft?.stops?.firstOrNull { !it.delivered }?.id
            cur.copy(
                gpsStatusMessage = _gpsStatusMessage.value,
                autoSelectedStopId = if (update.stopNowDelivered && cur.autoSelectedStopId == stopId) {
                    nextStopId
                } else cur.autoSelectedStopId
            )
        }
        repo.flushPersistence()
        return update
    }

    fun shutdownFallback() {
        fallbackTracker?.stopTracking()
    }
}
