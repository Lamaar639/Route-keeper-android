package com.example.routekeeper.ui.viewmodel

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.routekeeper.data.model.AlternativeRouteOption
import com.example.routekeeper.data.model.AppSessionState
import com.example.routekeeper.data.model.Coordinate
import com.example.routekeeper.data.model.DeliveryStop
import com.example.routekeeper.data.model.DeliveryTimeWindow
import com.example.routekeeper.data.model.GeocodeStatus
import com.example.routekeeper.data.model.GpsBreadcrumb
import com.example.routekeeper.data.model.ManifestDropVerification
import com.example.routekeeper.data.model.MapPreferences
import com.example.routekeeper.data.model.QuietWaitStop
import com.example.routekeeper.data.model.RouteDraft
import com.example.routekeeper.data.model.RoutingMode
import com.example.routekeeper.data.model.SavedRoute
import com.example.routekeeper.data.model.VideoExportSettings
import com.example.routekeeper.data.repository.RouteRepositoryProvider
import com.example.routekeeper.data.service.DeliveryParser
import com.example.routekeeper.data.service.DevicePowerMonitor
import com.example.routekeeper.data.service.ExportedVideoResult
import com.example.routekeeper.data.service.GpsSessionManager
import com.example.routekeeper.data.service.ManifestVerifier
import com.example.routekeeper.data.service.NavigationLauncher
import com.example.routekeeper.data.service.OpenTrafficService
import com.example.routekeeper.data.service.PdfManifestExtractor
import com.example.routekeeper.data.service.PhotoManifestExtractor
import com.example.routekeeper.data.service.RouteVideoExporter
import com.example.routekeeper.data.service.RoutingService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class DriverPaceStats(
    val completedStops: Int = 0,
    val totalStops: Int = 0,
    val stopsPerHour: Int = 0,
    val projectedFinishTime: String = "--:--",
    val percentComplete: Float = 0f
)

data class DriverProgressSummary(
    val routeId: String = "",
    val routeName: String = "",
    val isActiveRoute: Boolean = false,
    val isRecordingGps: Boolean = false,
    val isAutoResumeStandby: Boolean = false,
    val activeNavigatingStopId: String? = null,
    val segmentCount: Int = 0,
    val isTrackCombined: Boolean = false,
    val routeStartedAt: String? = null,
    val speedLimitMph: Float = 30f,
    val latestRoadName: String? = null,
    val stops: List<DeliveryStop> = emptyList(),
    val startStop: DeliveryStop? = null,
    val endStop: DeliveryStop? = null,
    val plannedPath: List<Coordinate> = emptyList(),
    val actualTrack: List<GpsBreadcrumb> = emptyList(),
    val plannedDistanceMeters: Double = 0.0,
    val actualDistanceMeters: Double = 0.0,
    val maxSpeedMph: Float = 0f,
    val avgSpeedMph: Float = 0f,
    val speedingEventsCount: Int = 0,
    val waitStops: List<QuietWaitStop> = emptyList()
)

typealias LiveImportPhase = com.example.routekeeper.data.model.LiveImportPhase
typealias LiveImportState = com.example.routekeeper.data.model.LiveImportState

data class CapturedRoutePhoto(
    val uri: Uri,
    val displayName: String,
    val orientationLabel: String
)

class RouteViewModel(
    application: Application
) : AndroidViewModel(application) {

    private val repository = RouteRepositoryProvider.get(application)

    val activeDraft: StateFlow<RouteDraft?> = repository.activeDraft
    val savedRoutes: StateFlow<List<SavedRoute>> = repository.savedRoutes
    val preferences: StateFlow<MapPreferences> = repository.preferences
    val sessionState: StateFlow<AppSessionState> = repository.sessionState

    // Charging, Battery Saver, and Shared GPS Telemetry Status
    val isDeviceCharging: StateFlow<Boolean> = GpsSessionManager.isDeviceCharging
    val isBatterySaverActive: StateFlow<Boolean> = GpsSessionManager.isBatterySaverActive
    val gpsStatusMessage: StateFlow<String> = GpsSessionManager.gpsStatusMessage
    val isCarConnected: StateFlow<Boolean> = GpsSessionManager.isCarConnected

    private val restoredSession = repository.sessionState.value

    // Route whose Driver Progress page is currently open (null = activeDraft)
    private val _progressTargetRouteId = MutableStateFlow(restoredSession.progressTargetRouteId)
    val progressTargetRouteId: StateFlow<String?> = _progressTargetRouteId.asStateFlow()

    // Derived Driver Progress summary for active OR saved route
    val driverProgressSummary: StateFlow<DriverProgressSummary> = combine(
        activeDraft,
        savedRoutes,
        _progressTargetRouteId
    ) { draft, saved, targetId ->
        val matchedSaved = if (targetId != null) saved.find { it.id == targetId } else null
        if (matchedSaved != null) {
            buildProgressSummary(
                routeId = matchedSaved.id,
                routeName = matchedSaved.name,
                isActive = false,
                isRecording = false,
                activeNavigatingStopId = null,
                segmentCount = matchedSaved.trackSegments.size,
                isTrackCombined = matchedSaved.isTrackCombined,
                startedAt = matchedSaved.routeStartedAt,
                speedLimit = matchedSaved.speedLimitMph,
                stops = matchedSaved.stops,
                startStop = matchedSaved.startStop,
                endStop = matchedSaved.endStop,
                plannedPath = matchedSaved.path,
                actualTrack = matchedSaved.actualTrack,
                plannedDistance = matchedSaved.distanceMeters,
                waitStops = matchedSaved.waitStops
            )
        } else if (draft != null) {
            buildProgressSummary(
                routeId = draft.id,
                routeName = draft.name,
                isActive = true,
                isRecording = draft.isRecordingGps,
                isAutoResumeStandby = draft.isAutoResumeStandby,
                activeNavigatingStopId = draft.activeNavigatingStopId,
                segmentCount = draft.trackSegments.size,
                isTrackCombined = draft.isTrackCombined,
                startedAt = draft.routeStartedAt,
                speedLimit = draft.speedLimitMph,
                stops = draft.stops,
                startStop = draft.startStop,
                endStop = draft.endStop,
                plannedPath = draft.path,
                actualTrack = draft.actualTrack,
                plannedDistance = draft.distanceMeters,
                waitStops = draft.waitStops
            )
        } else {
            DriverProgressSummary()
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), DriverProgressSummary())

    // Video Export Dialog & Live Process State
    private val _isVideoExportDialogOpen = MutableStateFlow(restoredSession.isVideoExportDialogOpen)
    val isVideoExportDialogOpen: StateFlow<Boolean> = _isVideoExportDialogOpen.asStateFlow()

    private val _videoExportTargetRouteId = MutableStateFlow(restoredSession.videoExportTargetRouteId)

    private val _videoExportSettings = MutableStateFlow(restoredSession.videoExportSettings)
    val videoExportSettings: StateFlow<VideoExportSettings> = _videoExportSettings.asStateFlow()

    private val _isExportingVideo = MutableStateFlow(false)
    val isExportingVideo: StateFlow<Boolean> = _isExportingVideo.asStateFlow()

    private val _videoExportProgress = MutableStateFlow(0f)
    val videoExportProgress: StateFlow<Float> = _videoExportProgress.asStateFlow()

    private val _videoExportStage = MutableStateFlow("")
    val videoExportStage: StateFlow<String> = _videoExportStage.asStateFlow()

    private val _exportedVideoResult = MutableStateFlow<ExportedVideoResult?>(null)
    val exportedVideoResult: StateFlow<ExportedVideoResult?> = _exportedVideoResult.asStateFlow()

    private val _videoExportError = MutableStateFlow<String?>(null)
    val videoExportError: StateFlow<String?> = _videoExportError.asStateFlow()

    private val _isSavingToGallery = MutableStateFlow(false)
    val isSavingToGallery: StateFlow<Boolean> = _isSavingToGallery.asStateFlow()

    private val _savedToGalleryStatus = MutableStateFlow<Boolean?>(null)
    val savedToGalleryStatus: StateFlow<Boolean?> = _savedToGalleryStatus.asStateFlow()

    private var videoExportJob: kotlinx.coroutines.Job? = null

    private val _searchQuery = MutableStateFlow(restoredSession.searchQuery)
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _selectedStop = MutableStateFlow(
        restoredSession.selectedStopId?.let { stopId ->
            repository.activeDraft.value?.stops?.find { it.id == stopId }
        }
    )
    val selectedStop: StateFlow<DeliveryStop?> = _selectedStop.asStateFlow()

    private val _isOptimizing = MutableStateFlow(false)
    val isOptimizing: StateFlow<Boolean> = _isOptimizing.asStateFlow()

    private val _optimizingStep = MutableStateFlow("")
    val optimizingStep: StateFlow<String> = _optimizingStep.asStateFlow()

    private val _isFetchingRoadRoute = MutableStateFlow(false)
    val isFetchingRoadRoute: StateFlow<Boolean> = _isFetchingRoadRoute.asStateFlow()

    private var optimizeJob: Job? = null
    private var roadRouteJob: Job? = null
    private var liveImportJob: Job? = null
    private var draftGeocodeJob: Job? = null
    private var openTrafficJob: Job? = null

    private val _isBackgroundGeocoding = MutableStateFlow(false)
    val isBackgroundGeocoding: StateFlow<Boolean> = _isBackgroundGeocoding.asStateFlow()

    private val _backgroundGeocodeProgress = MutableStateFlow<String?>(null)
    val backgroundGeocodeProgress: StateFlow<String?> = _backgroundGeocodeProgress.asStateFlow()

    // Direct Shared PDF & Manifest Editor State
    private val _manifestInputText = MutableStateFlow(restoredSession.manifestInputText)
    val manifestInputText: StateFlow<String> = _manifestInputText.asStateFlow()

    private val _isImportingPdf = MutableStateFlow(false)
    val isImportingPdf: StateFlow<Boolean> = _isImportingPdf.asStateFlow()

    private val _pdfImportMessage = MutableStateFlow<String?>(null)
    val pdfImportMessage: StateFlow<String?> = _pdfImportMessage.asStateFlow()

    private val _pdfImportError = MutableStateFlow<String?>(null)
    val pdfImportError: StateFlow<String?> = _pdfImportError.asStateFlow()

    private val _pendingPdfNavigation = MutableStateFlow<String?>(null)
    val pendingPdfNavigation: StateFlow<String?> = _pendingPdfNavigation.asStateFlow()

    private val _liveImportState = MutableStateFlow(buildRestoredLiveImportState(restoredSession.liveImportState))
    val liveImportState: StateFlow<LiveImportState> = _liveImportState.asStateFlow()

    private fun buildRestoredLiveImportState(saved: LiveImportState?): LiveImportState {
        if (saved == null || !saved.isActive || saved.stops.isEmpty()) return LiveImportState()
        val hasPending = saved.stops.any {
            it.geocodeStatus == GeocodeStatus.PENDING ||
                (it.latitude == null && it.longitude == null && it.geocodeStatus != GeocodeStatus.NOT_FOUND)
        }
        val restoredPhase = when {
            hasPending -> LiveImportPhase.GEOCODING_PINS
            saved.phase == LiveImportPhase.READING_PDF || saved.phase == LiveImportPhase.DECODING_STOPS ->
                LiveImportPhase.COMPLETED
            else -> saved.phase
        }
        return saved.copy(phase = restoredPhase)
    }

    // Multi-Photo Camera Route Scanner Dialog State (persisted against Activity recreation/rotation)
    private val cameraCapturePrefs = application.getSharedPreferences("route_keeper_camera_capture", Context.MODE_PRIVATE)

    private val _isCameraCaptureDialogOpen = MutableStateFlow(
        cameraCapturePrefs.getBoolean("camera_dialog_open", false)
    )
    val isCameraCaptureDialogOpen: StateFlow<Boolean> = _isCameraCaptureDialogOpen.asStateFlow()

    private val _continuousMultiShotEnabled = MutableStateFlow(
        cameraCapturePrefs.getBoolean("continuous_multi_shot", true)
    )
    val continuousMultiShotEnabled: StateFlow<Boolean> = _continuousMultiShotEnabled.asStateFlow()

    private val _capturedRoutePhotos = MutableStateFlow<List<CapturedRoutePhoto>>(
        loadPersistedCapturedPhotos(application.applicationContext)
    )
    val capturedRoutePhotos: StateFlow<List<CapturedRoutePhoto>> = _capturedRoutePhotos.asStateFlow()

    private fun loadPersistedCapturedPhotos(ctx: Context): List<CapturedRoutePhoto> {
        val raw = cameraCapturePrefs.getString("captured_photo_uris", null).orEmpty()
        if (raw.isBlank()) return emptyList()
        val restored = raw.lines()
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .mapNotNull { uriStr ->
                runCatching {
                    val uri = Uri.parse(uriStr)
                    // Verify URI stream can still be opened across process restarts (temporary picker grants expire)
                    val readable = ctx.contentResolver.openInputStream(uri)?.use { true } ?: false
                    if (!readable) return@mapNotNull null
                    val meta = PhotoManifestExtractor.inspectPhotoMetadata(ctx, uri)
                    if (meta.width > 0 || meta.height > 0 || uri.scheme == "content") {
                        CapturedRoutePhoto(
                            uri = uri,
                            displayName = meta.displayName,
                            orientationLabel = meta.orientationLabel
                        )
                    } else null
                }.getOrNull()
            }
        if (restored.size != raw.lines().count { it.isNotBlank() }) {
            persistCapturedPhotoUris(restored)
        }
        return restored
    }

    private fun persistCapturedPhotoUris(list: List<CapturedRoutePhoto>) {
        cameraCapturePrefs.edit()
            .putString("captured_photo_uris", list.joinToString("\n") { it.uri.toString() })
            .apply()
    }

    init {
        GpsSessionManager.ensureInitialized(application)

        // Recover metadata inspection if any persisted photo stopped while "Inspecting..."
        val stuckPhotos = _capturedRoutePhotos.value.filter {
            it.orientationLabel.isBlank() || it.orientationLabel == "Inspecting..."
        }
        if (stuckPhotos.isNotEmpty()) {
            viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                val appCtx = getApplication<Application>()
                val refreshed = stuckPhotos.associate { photo ->
                    photo.uri.toString() to PhotoManifestExtractor.inspectPhotoMetadata(appCtx, photo.uri)
                }
                _capturedRoutePhotos.update { cur ->
                    val updated = cur.map { p ->
                        val m = refreshed[p.uri.toString()]
                        if (m != null) p.copy(displayName = m.displayName, orientationLabel = m.orientationLabel) else p
                    }
                    persistCapturedPhotoUris(updated)
                    updated
                }
            }
        }

        // Sanitize restored session navigation if an unfinished empty live import was killed before decoding stops
        if (restoredSession.currentRoute == "live_import" && !_liveImportState.value.isActive) {
            repository.updateSessionState { cur ->
                cur.copy(currentRoute = "import", liveImportState = null)
            }
        }

        // Keep selectedStop live-synced if Android Auto or background GPS modifies the stop
        viewModelScope.launch {
            repository.activeDraft.collect { draft ->
                val curSelected = _selectedStop.value
                if (curSelected != null && draft != null) {
                    draft.stops.find { it.id == curSelected.id }?.let { updated ->
                        if (updated != curSelected) {
                            _selectedStop.value = updated
                        }
                    }
                }
            }
        }

        // Restore pending geocoding / road routing
        resumeRestoredSessionWork()
    }

    private fun resumeRestoredSessionWork() {
        val restoredLive = _liveImportState.value
        val liveHasPending = restoredLive.isActive && restoredLive.stops.any {
            it.geocodeStatus == GeocodeStatus.PENDING ||
                (it.latitude == null && it.longitude == null && it.geocodeStatus != GeocodeStatus.NOT_FOUND)
        }
        if (liveHasPending) {
            resumeLiveImportGeocoding()
        }

        val draft = repository.activeDraft.value
        if (draft != null && !liveHasPending) {
            val draftHasPending = draft.stops.any {
                it.geocodeStatus == GeocodeStatus.PENDING ||
                    (it.latitude == null && it.longitude == null && it.geocodeStatus != GeocodeStatus.NOT_FOUND)
            }
            if (draftHasPending) {
                startBackgroundGeocodingForActiveDraft()
            }
            val pendingStart = draft.startStop?.takeIf {
                it.latitude == null && it.longitude == null && it.geocodeStatus != GeocodeStatus.NOT_FOUND && it.address.isNotBlank()
            }
            val pendingEnd = draft.endStop?.takeIf {
                it.latitude == null && it.longitude == null && it.geocodeStatus != GeocodeStatus.NOT_FOUND && it.address.isNotBlank()
            }
            if (pendingStart != null || pendingEnd != null) {
                val targetDraftId = draft.id
                viewModelScope.launch {
                    pendingStart?.let { st ->
                        val resolved = runCatching { RoutingService.geocodeStop(st, getApplication()) }
                            .getOrDefault(st.copy(geocodeStatus = GeocodeStatus.NOT_FOUND))
                        repository.updateStartPointIfMatches(targetDraftId, st.id, resolved)
                    }
                    pendingEnd?.let { en ->
                        val resolved = runCatching { RoutingService.geocodeStop(en, getApplication()) }
                            .getOrDefault(en.copy(geocodeStatus = GeocodeStatus.NOT_FOUND))
                        repository.updateEndPointIfMatches(targetDraftId, en.id, resolved)
                    }
                }
            }
            if (!draftHasPending &&
                draft.routingMode == RoutingMode.ROAD_NETWORK &&
                draft.trafficSegments.isEmpty() &&
                locatedWaypointsCount(draft) >= 2
            ) {
                refreshRoadNavigationForCurrentDraft()
            }
        }
    }

    val filteredStops: StateFlow<List<DeliveryStop>> = combine(activeDraft, searchQuery) { draft, query ->
        val stops = draft?.stops ?: emptyList()
        if (query.isBlank()) {
            stops
        } else {
            val q = query.trim().lowercase()
            stops.filter { stop ->
                stop.name.lowercase().contains(q) ||
                    stop.address.lowercase().contains(q) ||
                    (stop.orderId?.lowercase()?.contains(q) == true) ||
                    (stop.dropNumber?.lowercase()?.contains(q) == true)
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val paceStats: StateFlow<DriverPaceStats> = activeDraft.map { draft ->
        val stops = draft?.stops ?: return@map DriverPaceStats()
        val total = stops.size
        val completed = stops.count { it.delivered }
        val percent = if (total > 0) completed.toFloat() / total else 0f

        val dwell = draft.defaultDwellMinutes
        val stopsPerHour = if (dwell > 0) (60.0 / (dwell + 3.0)).toInt().coerceIn(4, 25) else 15
        val remaining = (total - completed).coerceAtLeast(0)
        val remainingMins = (remaining * (dwell + 3.0)).toInt()

        val sdf = SimpleDateFormat("HH:mm", Locale.getDefault())
        val estFinishMs = System.currentTimeMillis() + (remainingMins * 60 * 1000L)
        val estFinishStr = sdf.format(Date(estFinishMs))

        DriverPaceStats(
            completedStops = completed,
            totalStops = total,
            stopsPerHour = stopsPerHour,
            projectedFinishTime = estFinishStr,
            percentComplete = percent
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), DriverPaceStats())

    private fun buildProgressSummary(
        routeId: String,
        routeName: String,
        isActive: Boolean,
        isRecording: Boolean,
        isAutoResumeStandby: Boolean = false,
        activeNavigatingStopId: String?,
        segmentCount: Int,
        isTrackCombined: Boolean,
        startedAt: String?,
        speedLimit: Float,
        stops: List<DeliveryStop>,
        startStop: DeliveryStop? = null,
        endStop: DeliveryStop? = null,
        plannedPath: List<Coordinate>,
        actualTrack: List<GpsBreadcrumb>,
        plannedDistance: Double,
        waitStops: List<QuietWaitStop> = emptyList()
    ): DriverProgressSummary {
        val actualCoords = actualTrack.map { Coordinate(it.latitude, it.longitude) }
        val actualDist = RoutingService.calculatePathDistanceMeters(actualCoords)
        val maxSpeed = if (actualTrack.isNotEmpty()) actualTrack.maxOf { it.speedMph } else 0f
        val avgSpeed = if (actualTrack.isNotEmpty()) actualTrack.map { it.speedMph }.average().toFloat() else 0f
        val speedingEvents = actualTrack.count { it.isSpeeding || it.speedMph > it.speedLimitMph }
        val latestLimit = actualTrack.lastOrNull()?.speedLimitMph ?: speedLimit
        val latestRoad = actualTrack.lastOrNull { !it.roadName.isNullOrBlank() }?.roadName

        return DriverProgressSummary(
            routeId = routeId,
            routeName = routeName,
            isActiveRoute = isActive,
            isRecordingGps = isRecording,
            isAutoResumeStandby = isAutoResumeStandby,
            activeNavigatingStopId = activeNavigatingStopId,
            segmentCount = segmentCount,
            isTrackCombined = isTrackCombined,
            routeStartedAt = startedAt,
            speedLimitMph = latestLimit,
            latestRoadName = latestRoad,
            stops = stops,
            startStop = startStop,
            endStop = endStop,
            plannedPath = plannedPath,
            actualTrack = actualTrack,
            plannedDistanceMeters = plannedDistance,
            actualDistanceMeters = actualDist,
            maxSpeedMph = maxSpeed,
            avgSpeedMph = avgSpeed,
            speedingEventsCount = speedingEvents,
            waitStops = waitStops
        )
    }

    fun hasLocationPermission(): Boolean = GpsSessionManager.hasLocationPermission(getApplication())

    /**
     * Auto-starts background GPS & speed recording for the given stop segment when clicking Navigate.
     */
    fun startNavigationTrackingForStop(stop: DeliveryStop): Boolean =
        GpsSessionManager.startNavigationTrackingForStop(getApplication(), stop)

    fun launchExternalNavigation(context: Context, stop: DeliveryStop) {
        val navApp = preferences.value.defaultNavApp
        repository.updateSessionState {
            it.copy(
                selectedStopId = stop.id,
                autoSelectedStopId = stop.id
            )
        }
        repository.flushPersistence()

        val launchedOnPhone = NavigationLauncher.launchOnPhone(context, stop, navApp)
        if (!launchedOnPhone) {
            val launchedOnCar = GpsSessionManager.tryLaunchNavigationOnConnectedCar(stop, navApp)
            if (!launchedOnCar) {
                GpsSessionManager.setStatusMessage(
                    getApplication(),
                    "Install Google Maps, Waze, or a map app to start turn-by-turn guidance"
                )
            }
        }
    }

    fun startRouteTracking(): Boolean = GpsSessionManager.startRouteTracking(getApplication())

    fun stopRouteTracking() = GpsSessionManager.stopRouteTracking(getApplication())

    fun setProgressTargetRoute(routeId: String?) {
        _progressTargetRouteId.value = routeId
        repository.updateSessionState { it.copy(progressTargetRouteId = routeId) }
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
        repository.updateSessionState { it.copy(searchQuery = query) }
    }

    fun selectStop(stop: DeliveryStop?) {
        _selectedStop.value = stop
        repository.updateSessionState { it.copy(selectedStopId = stop?.id) }
    }

    fun updateNavigationSession(
        currentRoute: String,
        driverProgressReturnRoute: String,
        preRouteReturnRoute: String,
        selectedStopId: String?
    ) {
        repository.updateSessionState { cur ->
            cur.copy(
                currentRoute = currentRoute,
                driverProgressReturnRoute = driverProgressReturnRoute,
                preRouteReturnRoute = preRouteReturnRoute,
                selectedStopId = selectedStopId
            )
        }
    }

    fun flushPersistenceNow() {
        val currentLive = _liveImportState.value
        repository.updateSessionState { cur ->
            cur.copy(
                progressTargetRouteId = _progressTargetRouteId.value,
                manifestInputText = _manifestInputText.value,
                searchQuery = _searchQuery.value,
                gpsStatusMessage = gpsStatusMessage.value,
                isVideoExportDialogOpen = _isVideoExportDialogOpen.value,
                videoExportTargetRouteId = _videoExportTargetRouteId.value,
                videoExportSettings = _videoExportSettings.value,
                liveImportState = if (currentLive.isActive && currentLive.stops.isNotEmpty()) currentLive else null
            )
        }
        repository.flushPersistence()
    }

    fun markStopDelivered(stopId: String) {
        GpsSessionManager.markStopDelivered(getApplication(), stopId)
        _selectedStop.value?.let { current ->
            if (current.id == stopId) {
                val updated = activeDraft.value?.stops?.find { it.id == stopId }
                _selectedStop.value = updated ?: current.copy(delivered = !current.delivered)
            }
        }
    }

    fun setManifestInputText(text: String) {
        _manifestInputText.value = text
        repository.updateSessionState { it.copy(manifestInputText = text) }
    }

    fun clearPdfImportStatus() {
        _pdfImportMessage.value = null
        _pdfImportError.value = null
    }

    fun consumePendingPdfNavigation() {
        _pendingPdfNavigation.value = null
    }

    fun importSharedPdfUri(uri: Uri) {
        if (_isImportingPdf.value) return
        liveImportJob?.cancel()
        draftGeocodeJob?.cancel()
        _isBackgroundGeocoding.value = false
        _backgroundGeocodeProgress.value = null
        liveImportJob = viewModelScope.launch {
            _isImportingPdf.value = true
            _pdfImportError.value = null
            _pdfImportMessage.value = null

            // Navigate immediately to the dedicated Live Import & Map Pinning screen
            // without dumping PDF text into the manifest text box.
            _liveImportState.value = LiveImportState(
                isActive = true,
                phase = LiveImportPhase.READING_PDF,
                sourceName = "Route Sheet PDF",
                statusMessage = "Reading PDF route sheet..."
            )
            _pendingPdfNavigation.value = "live_import"

            try {
                val extraction = PdfManifestExtractor.extractFromUri(getApplication(), uri)
                val parsedStops = if (extraction.stops.isNotEmpty()) {
                    extraction.stops.map { it.copy(delivered = false, deliveredAt = null) }
                } else {
                    DeliveryParser.parseDeliveryList(extraction.extractedText)
                        .map { it.copy(delivered = false, deliveredAt = null) }
                }
                val verification = extraction.verification ?: ManifestVerifier.verifyDrops(
                    rawTextSources = listOf(extraction.extractedText),
                    extractedStops = parsedStops
                )
                val extractedDeparture = extraction.extractedDeparture
                    ?: DeliveryParser.extractDepartureTime(extraction.extractedText)
                val routeTitle = if (parsedStops.isNotEmpty()) {
                    "${extraction.fileName.substringBeforeLast('.').take(24)} (${parsedStops.size} Stops)"
                } else {
                    extraction.fileName.substringBeforeLast('.').take(24)
                }

                if (parsedStops.isEmpty()) {
                    _liveImportState.value = LiveImportState(
                        isActive = true,
                        phase = LiveImportPhase.ERROR,
                        sourceName = extraction.fileName,
                        pageCount = extraction.pageCount,
                        verification = verification,
                        statusMessage = "No structured delivery stops detected",
                        errorMessage = "Read ${extraction.pageCount} page(s) from \"${extraction.fileName}\" but couldn't match customer stops. Try another sheet or paste text manually."
                    )
                    _pdfImportError.value = "No stops matched in \"${extraction.fileName}\"."
                    return@launch
                }

                // Reveal decoded stops progressively so the driver sees them stream in as the system reads them
                _liveImportState.value = LiveImportState(
                    isActive = true,
                    phase = LiveImportPhase.DECODING_STOPS,
                    sourceName = extraction.fileName,
                    customRouteName = routeTitle,
                    pageCount = extraction.pageCount,
                    extractedDeparture = extractedDeparture,
                    stops = emptyList(),
                    verification = verification,
                    statusMessage = if (verification.summaryLabel.isNotBlank()) {
                        verification.summaryLabel
                    } else {
                        "Decoding ${parsedStops.size} deliveries from ${extraction.pageCount} page(s)..."
                    }
                )

                val revealed = mutableListOf<DeliveryStop>()
                for (i in parsedStops.indices) {
                    revealed.add(parsedStops[i])
                    if (i == parsedStops.lastIndex || i % 2 == 1 || parsedStops.size <= 12) {
                        _liveImportState.update { cur ->
                            cur.copy(
                                stops = revealed.toList(),
                                statusMessage = "Decoded ${revealed.size} of ${parsedStops.size} deliveries..."
                            )
                        }
                        if (parsedStops.size <= 24) delay(45L)
                    }
                }

                // Publish initial draft right away so stops are preserved
                createOrReplaceDraftFromStops(
                    stops = parsedStops,
                    sourceName = extraction.fileName,
                    customRouteName = routeTitle,
                    extractedDeparture = extractedDeparture,
                    manifestVerification = verification
                )

                // Now geolocate every stop and drop pins onto the live map in real time
                _liveImportState.update { cur ->
                    cur.copy(
                        phase = LiveImportPhase.GEOCODING_PINS,
                        stops = parsedStops,
                        verification = verification,
                        statusMessage = "Locating addresses & placing pins on map (0/${parsedStops.size})..."
                    )
                }

                val geocodedStops = RoutingService.geocodeStopsStreaming(
                    stops = parsedStops,
                    context = getApplication(),
                    onStopUpdated = { index, updatedStop, msg ->
                        _liveImportState.update { cur ->
                            val mutableStops = cur.stops.toMutableList()
                            if (index in mutableStops.indices) {
                                mutableStops[index] = updatedStop
                            }
                            val resolvedCount = mutableStops.count { it.geocodeStatus != GeocodeStatus.PENDING }
                            val pinnedCount = mutableStops.count { it.latitude != null && it.longitude != null }
                            cur.copy(
                                stops = mutableStops,
                                latestPinnedStopId = if (updatedStop.latitude != null) updatedStop.id else cur.latestPinnedStopId,
                                statusMessage = "$msg · $pinnedCount/$resolvedCount pinned (${parsedStops.size} total)"
                            )
                        }
                    }
                )

                // Store pre-geocoded stops in the active draft so PreRouteReview -> Optimize skips re-geocoding
                createOrReplaceDraftFromStops(
                    stops = geocodedStops,
                    sourceName = extraction.fileName,
                    customRouteName = routeTitle,
                    extractedDeparture = extractedDeparture,
                    manifestVerification = verification
                )

                val pinnedTotal = geocodedStops.count { it.latitude != null && it.longitude != null }
                val unlocatedTotal = geocodedStops.size - pinnedTotal
                val completionSummary = when {
                    !verification.isVerifiedMatch ->
                        "${verification.summaryLabel} · $pinnedTotal/${geocodedStops.size} pinned"
                    unlocatedTotal == 0 ->
                        "${verification.summaryLabel.ifBlank { "All ${geocodedStops.size} deliveries" }} · all pinned on map!"
                    else ->
                        "Pinned $pinnedTotal of ${geocodedStops.size} stops ($unlocatedTotal need address check)"
                }

                _liveImportState.update { cur ->
                    cur.copy(
                        phase = LiveImportPhase.COMPLETED,
                        stops = geocodedStops,
                        verification = verification,
                        statusMessage = completionSummary
                    )
                }
                repository.updateSessionState { it.copy(liveImportState = _liveImportState.value) }
                _pdfImportMessage.value = "Imported ${geocodedStops.size} stops from \"${extraction.fileName}\""
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                val errMsg = e.message ?: "Unable to read PDF manifest."
                _pdfImportError.value = errMsg
                _liveImportState.update { cur ->
                    cur.copy(
                        isActive = true,
                        phase = LiveImportPhase.ERROR,
                        statusMessage = "Import failed",
                        errorMessage = errMsg
                    )
                }
            } finally {
                _isImportingPdf.value = false
            }
        }
    }

    fun openCameraCaptureDialog() {
        _isCameraCaptureDialogOpen.value = true
        cameraCapturePrefs.edit().putBoolean("camera_dialog_open", true).apply()
    }

    fun closeCameraCaptureDialog() {
        _isCameraCaptureDialogOpen.value = false
        cameraCapturePrefs.edit().putBoolean("camera_dialog_open", false).apply()
    }

    fun setContinuousMultiShotEnabled(enabled: Boolean) {
        _continuousMultiShotEnabled.value = enabled
        cameraCapturePrefs.edit().putBoolean("continuous_multi_shot", enabled).apply()
    }

    fun setPendingCameraCaptureUri(uri: Uri?) {
        cameraCapturePrefs.edit().apply {
            if (uri != null) {
                putString("pending_camera_uri", uri.toString())
            } else {
                remove("pending_camera_uri")
            }
        }.apply()
    }

    fun consumePendingCameraCaptureUri(): Uri? {
        val raw = cameraCapturePrefs.getString("pending_camera_uri", null)
        cameraCapturePrefs.edit().remove("pending_camera_uri").apply()
        return raw?.takeIf { it.isNotBlank() }?.let { runCatching { Uri.parse(it) }.getOrNull() }
    }

    fun addCapturedPhotoUri(uri: Uri) {
        addCapturedPhotoUris(listOf(uri))
    }

    fun addCapturedPhotoUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val existingUris = _capturedRoutePhotos.value.map { it.uri.toString() }.toMutableSet()
        val placeholders = mutableListOf<CapturedRoutePhoto>()
        for (uri in uris) {
            val key = uri.toString()
            if (key !in existingUris) {
                existingUris.add(key)
                placeholders.add(
                    CapturedRoutePhoto(
                        uri = uri,
                        displayName = uri.lastPathSegment?.substringAfterLast('/') ?: "Route Photo",
                        orientationLabel = "Inspecting..."
                    )
                )
            }
        }
        if (placeholders.isEmpty()) return

        _capturedRoutePhotos.update { cur ->
            val dedup = cur.map { it.uri.toString() }.toSet()
            val updated = cur + placeholders.filter { it.uri.toString() !in dedup }
            persistCapturedPhotoUris(updated)
            updated
        }

        val addedUris = placeholders.map { it.uri }
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val appCtx = getApplication<Application>()
            val inspectedByUri = addedUris.associate { uri ->
                runCatching {
                    appCtx.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }
                uri.toString() to PhotoManifestExtractor.inspectPhotoMetadata(appCtx, uri)
            }
            _capturedRoutePhotos.update { cur ->
                val updated = cur.map { photo ->
                    val meta = inspectedByUri[photo.uri.toString()]
                    if (meta != null) {
                        photo.copy(
                            displayName = meta.displayName,
                            orientationLabel = meta.orientationLabel
                        )
                    } else {
                        photo
                    }
                }
                persistCapturedPhotoUris(updated)
                updated
            }
        }
    }

    fun removeCapturedPhoto(uri: Uri) {
        _capturedRoutePhotos.update { cur ->
            val updated = cur.filterNot { it.uri == uri }
            persistCapturedPhotoUris(updated)
            updated
        }
    }

    fun clearCapturedPhotos() {
        _capturedRoutePhotos.value = emptyList()
        cameraCapturePrefs.edit()
            .remove("captured_photo_uris")
            .remove("pending_camera_uri")
            .apply()
    }

    fun importRoutePhotos(uris: List<Uri>) {
        if (uris.isEmpty() || _isImportingPdf.value) return
        closeCameraCaptureDialog()
        liveImportJob?.cancel()
        draftGeocodeJob?.cancel()
        _isBackgroundGeocoding.value = false
        _backgroundGeocodeProgress.value = null
        liveImportJob = viewModelScope.launch {
            _isImportingPdf.value = true
            _pdfImportError.value = null
            _pdfImportMessage.value = null

            val photoLabel = if (uris.size == 1) "1 Route Photo" else "${uris.size} Route Photos"
            _liveImportState.value = LiveImportState(
                isActive = true,
                isPhotoImport = true,
                phase = LiveImportPhase.READING_PDF,
                sourceName = photoLabel,
                pageCount = uris.size,
                statusMessage = "Scanning ${uris.size} route photo(s)..."
            )
            _pendingPdfNavigation.value = "live_import"

            try {
                val extraction = PhotoManifestExtractor.extractFromPhotoUris(
                    context = getApplication(),
                    uris = uris,
                    onPhotoProgress = { current, total, status ->
                        _liveImportState.update { cur ->
                            cur.copy(
                                pageCount = total,
                                statusMessage = status
                            )
                        }
                    }
                )

                val parsedStops = extraction.stops.map { it.copy(delivered = false, deliveredAt = null) }
                val verification = extraction.verification
                val routeTitle = if (parsedStops.isNotEmpty()) {
                    "Scanned Route (${parsedStops.size} Stops)"
                } else {
                    extraction.sourceName
                }

                if (parsedStops.isEmpty()) {
                    _liveImportState.value = LiveImportState(
                        isActive = true,
                        isPhotoImport = true,
                        phase = LiveImportPhase.ERROR,
                        sourceName = extraction.sourceName,
                        pageCount = extraction.photoCount,
                        verification = verification,
                        statusMessage = "No structured delivery stops detected",
                        errorMessage = "Scanned ${extraction.photoCount} photo(s) but couldn't match customer stops. Ensure the customer name, address, or Order ID text is crisp and well-lit, or retake in landscape/portrait."
                    )
                    _pdfImportError.value = "No stops matched in ${extraction.photoCount} photo(s)."
                    return@launch
                }

                _liveImportState.value = LiveImportState(
                    isActive = true,
                    isPhotoImport = true,
                    phase = LiveImportPhase.DECODING_STOPS,
                    sourceName = extraction.sourceName,
                    customRouteName = routeTitle,
                    pageCount = extraction.photoCount,
                    extractedDeparture = extraction.extractedDeparture,
                    stops = emptyList(),
                    verification = verification,
                    statusMessage = "Ordered ${parsedStops.size} deliveries across ${extraction.photoCount} photo(s)..."
                )

                val revealed = mutableListOf<DeliveryStop>()
                for (i in parsedStops.indices) {
                    revealed.add(parsedStops[i])
                    if (i == parsedStops.lastIndex || i % 2 == 1 || parsedStops.size <= 12) {
                        _liveImportState.update { cur ->
                            cur.copy(
                                stops = revealed.toList(),
                                statusMessage = "Decoded ${revealed.size} of ${parsedStops.size} deliveries in paperwork order..."
                            )
                        }
                        if (parsedStops.size <= 24) delay(45L)
                    }
                }

                createOrReplaceDraftFromStops(
                    stops = parsedStops,
                    sourceName = extraction.sourceName,
                    customRouteName = routeTitle,
                    extractedDeparture = extraction.extractedDeparture,
                    manifestVerification = verification
                )

                _liveImportState.update { cur ->
                    cur.copy(
                        phase = LiveImportPhase.GEOCODING_PINS,
                        stops = parsedStops,
                        verification = verification,
                        statusMessage = "Locating addresses & placing pins on map (0/${parsedStops.size})..."
                    )
                }

                val geocodedStops = RoutingService.geocodeStopsStreaming(
                    stops = parsedStops,
                    context = getApplication(),
                    onStopUpdated = { index, updatedStop, msg ->
                        _liveImportState.update { cur ->
                            val mutableStops = cur.stops.toMutableList()
                            if (index in mutableStops.indices) {
                                mutableStops[index] = updatedStop
                            }
                            val resolvedCount = mutableStops.count { it.geocodeStatus != GeocodeStatus.PENDING }
                            val pinnedCount = mutableStops.count { it.latitude != null && it.longitude != null }
                            cur.copy(
                                stops = mutableStops,
                                latestPinnedStopId = if (updatedStop.latitude != null) updatedStop.id else cur.latestPinnedStopId,
                                statusMessage = "$msg · $pinnedCount/$resolvedCount pinned (${parsedStops.size} total)"
                            )
                        }
                    }
                )

                createOrReplaceDraftFromStops(
                    stops = geocodedStops,
                    sourceName = extraction.sourceName,
                    customRouteName = routeTitle,
                    extractedDeparture = extraction.extractedDeparture,
                    manifestVerification = verification
                )

                val pinnedTotal = geocodedStops.count { it.latitude != null && it.longitude != null }
                val unlocatedTotal = geocodedStops.size - pinnedTotal
                val completionSummary = if (unlocatedTotal == 0) {
                    "All ${geocodedStops.size} scanned deliveries pinned on map!"
                } else {
                    "Pinned $pinnedTotal of ${geocodedStops.size} stops ($unlocatedTotal need address check)"
                }

                _liveImportState.update { cur ->
                    cur.copy(
                        phase = LiveImportPhase.COMPLETED,
                        stops = geocodedStops,
                        verification = verification,
                        statusMessage = completionSummary
                    )
                }
                repository.updateSessionState { it.copy(liveImportState = _liveImportState.value) }
                _pdfImportMessage.value = "Imported ${geocodedStops.size} stops from ${extraction.photoCount} photo(s)"
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                val errMsg = e.message ?: "Unable to read route photos."
                _pdfImportError.value = errMsg
                _liveImportState.update { cur ->
                    cur.copy(
                        isActive = true,
                        isPhotoImport = true,
                        phase = LiveImportPhase.ERROR,
                        statusMessage = "Photo scan failed",
                        errorMessage = errMsg
                    )
                }
            } finally {
                _isImportingPdf.value = false
            }
        }
    }

    private fun resumeLiveImportGeocoding() {
        val state = _liveImportState.value
        val pendingStops = state.stops.filter {
            it.geocodeStatus == GeocodeStatus.PENDING ||
                (it.latitude == null && it.longitude == null && it.geocodeStatus != GeocodeStatus.NOT_FOUND)
        }
        if (!state.isActive || pendingStops.isEmpty()) return

        liveImportJob?.cancel()
        liveImportJob = viewModelScope.launch {
            _isImportingPdf.value = true
            try {
                val totalCount = state.stops.size
                RoutingService.geocodeStopsStreaming(
                    stops = pendingStops,
                    context = getApplication(),
                    onStopUpdated = { _, updatedStop, msg ->
                        _liveImportState.update { cur ->
                            val updatedList = cur.stops.map { existing ->
                                if (existing.id == updatedStop.id) updatedStop else existing
                            }
                            val resolvedCount = updatedList.count { it.geocodeStatus != GeocodeStatus.PENDING }
                            val pinnedCount = updatedList.count { it.latitude != null && it.longitude != null }
                            cur.copy(
                                stops = updatedList,
                                latestPinnedStopId = if (updatedStop.latitude != null) updatedStop.id else cur.latestPinnedStopId,
                                statusMessage = "$msg · $pinnedCount/$resolvedCount pinned ($totalCount total)"
                            )
                        }
                    }
                )
                val finalStops = _liveImportState.value.stops
                val latestState = _liveImportState.value
                val pinnedTotal = finalStops.count { it.latitude != null && it.longitude != null }
                val unlocatedTotal = finalStops.size - pinnedTotal
                val completionSummary = if (unlocatedTotal == 0) {
                    "All ${finalStops.size} deliveries pinned on map!"
                } else {
                    "Pinned $pinnedTotal of ${finalStops.size} stops ($unlocatedTotal need address check)"
                }
                _liveImportState.update { cur ->
                    cur.copy(
                        phase = LiveImportPhase.COMPLETED,
                        statusMessage = completionSummary
                    )
                }
                val existingDraft = activeDraft.value
                if (existingDraft == null || existingDraft.stops.size == finalStops.size) {
                    createOrReplaceDraftFromStops(
                        stops = finalStops,
                        sourceName = latestState.sourceName.ifBlank { "Manifest" },
                        customRouteName = latestState.customRouteName,
                        extractedDeparture = latestState.extractedDeparture,
                        manifestVerification = latestState.verification
                    )
                }
                repository.updateSessionState { it.copy(liveImportState = _liveImportState.value) }
            } finally {
                _isImportingPdf.value = false
            }
        }
    }

    fun cancelLiveImport() {
        val state = _liveImportState.value
        liveImportJob?.cancel()
        _isImportingPdf.value = false
        if (state.stops.isNotEmpty()) {
            // Preserve parsed stops & keep locating remaining addresses in background even if user leaves this screen
            createOrReplaceDraftFromStops(
                stops = state.stops,
                sourceName = state.sourceName.ifBlank { "PDF Manifest" },
                customRouteName = state.customRouteName,
                extractedDeparture = state.extractedDeparture,
                manifestVerification = state.verification
            )
            _liveImportState.value = LiveImportState()
            repository.updateSessionState { it.copy(liveImportState = null) }
            startBackgroundGeocodingForActiveDraft()
        } else {
            _liveImportState.value = LiveImportState()
            repository.updateSessionState { it.copy(liveImportState = null) }
        }
    }

    fun finalizeLiveImportToReview(): Boolean {
        val state = _liveImportState.value
        if (state.stops.isEmpty()) return false
        liveImportJob?.cancel()
        _isImportingPdf.value = false
        createOrReplaceDraftFromStops(
            stops = state.stops,
            sourceName = state.sourceName.ifBlank { "PDF Manifest" },
            customRouteName = state.customRouteName,
            extractedDeparture = state.extractedDeparture,
            manifestVerification = state.verification
        )
        _liveImportState.value = LiveImportState()
        repository.updateSessionState { it.copy(liveImportState = null) }
        clearCapturedPhotos()
        startBackgroundGeocodingForActiveDraft()
        return true
    }

    fun startBackgroundGeocodingForActiveDraft() {
        val draft = activeDraft.value ?: return
        val pendingStops = draft.stops.filter {
            it.geocodeStatus == GeocodeStatus.PENDING ||
                (it.latitude == null && it.longitude == null && it.geocodeStatus != GeocodeStatus.NOT_FOUND)
        }
        if (pendingStops.isEmpty()) {
            _isBackgroundGeocoding.value = false
            _backgroundGeocodeProgress.value = null
            return
        }

        val targetDraftId = draft.id
        draftGeocodeJob?.cancel()
        draftGeocodeJob = viewModelScope.launch {
            _isBackgroundGeocoding.value = true
            val initialPinned = draft.stops.count { it.latitude != null && it.longitude != null }
            _backgroundGeocodeProgress.value =
                "Locating stops in background ($initialPinned/${draft.stops.size} pinned)..."
            try {
                RoutingService.geocodeStopsStreaming(
                    stops = pendingStops,
                    context = getApplication(),
                    onStopUpdated = { _, updatedStop, _ ->
                        repository.updateStopGeocodeIfDraftMatches(targetDraftId, updatedStop)
                        val cur = activeDraft.value
                        if (cur != null && cur.id == targetDraftId) {
                            val pinned = cur.stops.count { it.latitude != null && it.longitude != null }
                            val resolved = cur.stops.count { it.geocodeStatus != GeocodeStatus.PENDING }
                            _backgroundGeocodeProgress.value =
                                "Locating stops in background ($pinned/$resolved pinned of ${cur.stops.size})..."
                        }
                    }
                )
                val finalDraft = activeDraft.value
                if (finalDraft != null && finalDraft.id == targetDraftId) {
                    if (locatedWaypointsCount(finalDraft) >= 2 && finalDraft.routingMode != RoutingMode.NOT_PLANNED) {
                        refreshRoadNavigationForCurrentDraft()
                    }
                }
            } finally {
                _isBackgroundGeocoding.value = false
                _backgroundGeocodeProgress.value = null
            }
        }
    }

    fun retryLiveImportPin(stopId: String) {
        val target = _liveImportState.value.stops.find { it.id == stopId } ?: return
        viewModelScope.launch {
            _liveImportState.update { cur ->
                cur.copy(
                    stops = cur.stops.map {
                        if (it.id == stopId) it.copy(geocodeStatus = GeocodeStatus.PENDING, geocodeError = null) else it
                    },
                    statusMessage = "Retrying pin lookup for ${target.name}..."
                )
            }
            val geocoded = RoutingService.geocodeStop(target, context = getApplication())
            _liveImportState.update { cur ->
                val updatedList = cur.stops.map { if (it.id == stopId) geocoded else it }
                val pinnedTotal = updatedList.count { it.latitude != null && it.longitude != null }
                cur.copy(
                    stops = updatedList,
                    latestPinnedStopId = if (geocoded.latitude != null) geocoded.id else cur.latestPinnedStopId,
                    statusMessage = if (geocoded.latitude != null) {
                        "Pinned ${geocoded.name} · $pinnedTotal/${updatedList.size} located"
                    } else {
                        "Could not verify ${target.name} (${geocoded.geocodeError ?: "check address"})"
                    }
                )
            }
        }
    }

    private fun createOrReplaceDraftFromStops(
        stops: List<DeliveryStop>,
        sourceName: String,
        customRouteName: String?,
        extractedDeparture: String?,
        manifestVerification: ManifestDropVerification? = null
    ): RouteDraft {
        draftGeocodeJob?.cancel()
        optimizeJob?.cancel()
        roadRouteJob?.cancel()
        openTrafficJob?.cancel()
        _isOptimizing.value = false
        _isFetchingRoadRoute.value = false
        _isBackgroundGeocoding.value = false
        _backgroundGeocodeProgress.value = null
        if (activeDraft.value?.isRecordingGps == true || activeDraft.value?.isAutoResumeStandby == true) {
            stopRouteTracking()
        }
        val cleanStops = stops.map { it.copy(delivered = false, deliveredAt = null) }
        val draft = RouteDraft(
            id = UUID.randomUUID().toString(),
            name = customRouteName ?: "Manifest (${cleanStops.size} Stops)",
            sourceName = sourceName,
            createdAt = SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date()),
            stops = cleanStops,
            path = emptyList(),
            routingMode = RoutingMode.NOT_PLANNED,
            departureStartTime = extractedDeparture ?: "09:00",
            wasDepartureAutoExtracted = extractedDeparture != null,
            defaultDwellMinutes = preferences.value.defaultDwellMinutes,
            restStopCount = preferences.value.defaultRestStopCount,
            speedLimitMph = 30f,
            manifestVerification = manifestVerification
        )
        repository.setDraft(draft)
        GpsSessionManager.setStatusMessage(
            getApplication(),
            "Tap Navigate on any stop to auto-record GPS & speed"
        )
        return draft
    }

    fun importManifestText(
        text: String,
        sourceName: String = "Imported Delivery Note",
        customRouteName: String? = null
    ): RouteDraft {
        val parsed = DeliveryParser.parseDeliveryList(text)
            .map { it.copy(delivered = false, deliveredAt = null) }
        val extractedDeparture = DeliveryParser.extractDepartureTime(text)
        val verification = ManifestVerifier.verifyDrops(
            rawTextSources = listOf(text),
            extractedStops = parsed
        )
        val draft = createOrReplaceDraftFromStops(
            stops = parsed,
            sourceName = sourceName,
            customRouteName = customRouteName,
            extractedDeparture = extractedDeparture,
            manifestVerification = verification
        )
        if (parsed.isNotEmpty()) {
            startBackgroundGeocodingForActiveDraft()
        }
        return draft
    }

    private fun locatedWaypointsCount(draft: RouteDraft): Int {
        return draft.stops.count { it.latitude != null && it.longitude != null } +
            (if (draft.startStop?.latitude != null && draft.startStop.longitude != null) 1 else 0) +
            (if (draft.endStop?.latitude != null && draft.endStop.longitude != null) 1 else 0)
    }

    fun updateDraftDepartureTime(time: String) {
        repository.updateDraftDepartureTime(time)
        val draft = activeDraft.value
        if (draft != null && locatedWaypointsCount(draft) >= 2) {
            refreshRoadNavigationForCurrentDraft()
        }
    }

    fun refreshRoadNavigationForCurrentDraft() {
        val currentDraft = activeDraft.value ?: return
        if (locatedWaypointsCount(currentDraft) < 2) return

        roadRouteJob?.cancel()
        val expectedDraftId = currentDraft.id
        val expectedModeId = currentDraft.selectedAlternativeId
        roadRouteJob = viewModelScope.launch {
            _isFetchingRoadRoute.value = true
            try {
                val roadNav = RoutingService.fetchRoadNavigationRoute(
                    stops = currentDraft.stops,
                    departureStartTime = currentDraft.departureStartTime,
                    historicalBreadcrumbs = repository.getAllHistoricalBreadcrumbs(),
                    startStop = currentDraft.startStop,
                    endStop = currentDraft.endStop
                )
                repository.applyRoadNavigationResult(
                    draftId = expectedDraftId,
                    expectedModeId = expectedModeId,
                    result = roadNav
                )
            } finally {
                _isFetchingRoadRoute.value = false
            }
            refreshOpenTrafficSummary()
        }
    }

    fun refreshOpenTrafficSummary() {
        val currentDraft = activeDraft.value ?: return
        val corridorStops = buildList {
            currentDraft.startStop?.let { add(it) }
            addAll(currentDraft.stops)
            currentDraft.endStop?.let { add(it) }
        }
        val locatedCount = corridorStops.count { it.latitude != null && it.longitude != null }
        if (locatedCount == 0) return

        openTrafficJob?.cancel()
        val expectedDraftId = currentDraft.id
        val expectedModeId = currentDraft.selectedAlternativeId

        openTrafficJob = viewModelScope.launch {
            try {
                val report = OpenTrafficService.analyzeRouteCorridor(
                    stops = corridorStops,
                    trafficSegments = currentDraft.trafficSegments,
                    routeSteps = currentDraft.routeSteps,
                    departureTime = currentDraft.departureStartTime
                )
                repository.applyOpenTrafficReport(
                    draftId = expectedDraftId,
                    expectedModeId = expectedModeId,
                    report = report
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                val offlineReport = OpenTrafficService.buildTrafficReport(
                    stops = corridorStops,
                    trafficSegments = currentDraft.trafficSegments,
                    routeSteps = currentDraft.routeSteps,
                    osmScan = com.example.routekeeper.data.service.OsmCorridorScan(),
                    departureTime = currentDraft.departureStartTime
                )
                repository.applyOpenTrafficReport(
                    draftId = expectedDraftId,
                    expectedModeId = expectedModeId,
                    report = offlineReport
                )
            }
        }
    }

    fun optimizeRoute(departureTime: String = "09:00", dwellMinutes: Double = 6.5, restStops: Int = 2) {
        val initialDraft = activeDraft.value ?: return
        draftGeocodeJob?.cancel()
        _isBackgroundGeocoding.value = false
        _backgroundGeocodeProgress.value = null
        optimizeJob?.cancel()
        roadRouteJob?.cancel()
        optimizeJob = viewModelScope.launch {
            _isOptimizing.value = true
            _isFetchingRoadRoute.value = true
            try {
                val currentDraft = activeDraft.value?.takeIf { it.id == initialDraft.id } ?: initialDraft
                _optimizingStep.value = "Geocoding delivery stops..."

                val resolvedStart = currentDraft.startStop?.let { st ->
                    if (st.latitude != null && st.longitude != null) st
                    else runCatching { RoutingService.geocodeStop(st, getApplication()) }.getOrDefault(st)
                }
                val resolvedEnd = currentDraft.endStop?.let { en ->
                    if (en.latitude != null && en.longitude != null) en
                    else runCatching { RoutingService.geocodeStop(en, getApplication()) }.getOrDefault(en)
                }

                val previousStops = currentDraft.stops
                val geocoded = RoutingService.geocodeStopsWithConsensus(
                    stops = currentDraft.stops,
                    context = getApplication(),
                    onProgress = { step -> _optimizingStep.value = step }
                )

                val latestAfterGeocode = activeDraft.value?.takeIf { it.id == currentDraft.id } ?: currentDraft
                val effectiveStart = when {
                    latestAfterGeocode.startStop == null -> null
                    latestAfterGeocode.startStop.id == resolvedStart?.id -> resolvedStart
                    else -> latestAfterGeocode.startStop
                }
                val effectiveEnd = when {
                    latestAfterGeocode.endStop == null -> null
                    latestAfterGeocode.endStop.id == resolvedEnd?.id -> resolvedEnd
                    else -> latestAfterGeocode.endStop
                }

                _optimizingStep.value = "Optimizing delivery sequence for booked slots..."
                val optimizedTour = RoutingService.preserveDeliveryStates(
                    targetStops = RoutingService.optimizeTour(
                        stops = geocoded,
                        departureStartTime = departureTime,
                        defaultDwellMinutes = dwellMinutes,
                        startStop = effectiveStart,
                        endStop = effectiveEnd
                    ),
                    previousStops = previousStops
                )

                _optimizingStep.value = "Calculating arrival windows and laybys..."
                val scheduled = RoutingService.calculateSchedule(
                    stops = optimizedTour,
                    departureStartTime = departureTime,
                    defaultDwellMinutes = dwellMinutes,
                    startStop = effectiveStart,
                    endStop = effectiveEnd,
                    restStopCount = restStops
                )

                _optimizingStep.value = "Building road-following navigation route & traffic overlay..."
                val roadNav = RoutingService.fetchRoadNavigationRoute(
                    stops = scheduled,
                    departureStartTime = departureTime,
                    historicalBreadcrumbs = repository.getAllHistoricalBreadcrumbs(),
                    startStop = effectiveStart,
                    endStop = effectiveEnd
                )
                val path = roadNav.path.ifEmpty {
                    buildList {
                        effectiveStart?.let { if (it.latitude != null && it.longitude != null) add(Coordinate(it.latitude, it.longitude)) }
                        scheduled.forEach { if (it.latitude != null && it.longitude != null) add(Coordinate(it.latitude, it.longitude)) }
                        effectiveEnd?.let { if (it.latitude != null && it.longitude != null) add(Coordinate(it.latitude, it.longitude)) }
                    }
                }
                val distance = if (roadNav.distanceMeters > 0.0) roadNav.distanceMeters else RoutingService.calculatePathDistanceMeters(path)
                val duration = if (roadNav.durationSeconds > 0.0) roadNav.durationSeconds else (distance / 416.0 * 60.0)
                val waitStops = RoutingService.generateQuietWaitStops(scheduled, restStops, dwellMinutes)

                val shortestCoords = buildList {
                    effectiveStart?.let { if (it.latitude != null && it.longitude != null) add(Coordinate(it.latitude, it.longitude)) }
                    RoutingService.optimizeShortestTour(scheduled, effectiveStart, effectiveEnd)
                        .forEach { if (it.latitude != null && it.longitude != null) add(Coordinate(it.latitude, it.longitude)) }
                    effectiveEnd?.let { if (it.latitude != null && it.longitude != null) add(Coordinate(it.latitude, it.longitude)) }
                }
                val shortestDist = RoutingService.calculatePathDistanceMeters(shortestCoords)
                val originalCoords = buildList {
                    effectiveStart?.let { if (it.latitude != null && it.longitude != null) add(Coordinate(it.latitude, it.longitude)) }
                    RoutingService.sortOriginalDropOrder(scheduled)
                        .forEach { if (it.latitude != null && it.longitude != null) add(Coordinate(it.latitude, it.longitude)) }
                    effectiveEnd?.let { if (it.latitude != null && it.longitude != null) add(Coordinate(it.latitude, it.longitude)) }
                }
                val originalDist = RoutingService.calculatePathDistanceMeters(originalCoords)

                val alternatives = listOf(
                    AlternativeRouteOption("fastest", "Fastest Flow", "Fastest", "Optimized by travel time", distance, duration),
                    AlternativeRouteOption("shortest", "Shortest Miles", "Shortest", "Minimizes road odometer", shortestDist, shortestDist / 390.0 * 60.0),
                    AlternativeRouteOption("original", "Original Route", "Original", "Follows original drop number order", originalDist, originalDist / 416.0 * 60.0)
                )

                val latestLiveDraft = activeDraft.value?.takeIf { it.id == currentDraft.id } ?: currentDraft
                val updatedDraft = latestLiveDraft.copy(
                    startStop = effectiveStart,
                    endStop = effectiveEnd,
                    stops = RoutingService.preserveDeliveryStates(scheduled, latestLiveDraft.stops),
                    baseFastestOrderIds = scheduled.map { it.id },
                    path = path,
                    routeSteps = roadNav.steps,
                    trafficSegments = roadNav.trafficSegments,
                    trafficSummary = roadNav.trafficSummary,
                    openTrafficReport = null,
                    routingMode = roadNav.routingMode,
                    distanceMeters = distance,
                    durationSeconds = duration,
                    baseDurationSeconds = duration,
                    departureStartTime = departureTime,
                    defaultDwellMinutes = dwellMinutes,
                    restStopCount = restStops,
                    waitStops = waitStops,
                    alternativeRoutes = alternatives,
                    selectedAlternativeId = "fastest"
                )

                repository.setDraft(updatedDraft)
                refreshOpenTrafficSummary()
            } finally {
                _isOptimizing.value = false
                _isFetchingRoadRoute.value = false
            }
        }
    }

    fun selectAlternative(id: String) {
        repository.switchRouteMode(id)
        refreshRoadNavigationForCurrentDraft()
    }

    fun createEmptyCustomRoute(routeName: String? = null): RouteDraft {
        val nowStr = SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date())
        val name = routeName ?: "Custom Route ($nowStr)"
        return createOrReplaceDraftFromStops(
            stops = emptyList(),
            sourceName = "Manual Delivery Entry",
            customRouteName = name,
            extractedDeparture = "09:00"
        )
    }

    fun addDeliveryStop(
        name: String,
        address: String,
        phone: String = "",
        timeslotStart: String? = null,
        timeslotEnd: String? = null,
        notes: String = "",
        isRolledOrder: Boolean = false,
        latitude: Double? = null,
        longitude: Double? = null,
        orderId: String? = null
    ) {
        viewModelScope.launch {
            if (activeDraft.value == null) {
                createEmptyCustomRoute()
            }
            val curDraft = activeDraft.value ?: return@launch
            val nextIndex = curDraft.stops.size + 1
            val stopName = name.trim().ifBlank {
                if (isRolledOrder) "Rolled Order #$nextIndex" else "Delivery #$nextIndex"
            }
            val tw = if (!timeslotStart.isNullOrBlank() && !timeslotEnd.isNullOrBlank()) {
                DeliveryTimeWindow(startTime = timeslotStart.trim(), endTime = timeslotEnd.trim())
            } else null

            val stop = DeliveryStop(
                id = UUID.randomUUID().toString(),
                name = stopName,
                phone = phone.trim(),
                address = address.trim(),
                orderId = orderId ?: if (isRolledOrder) "ROLL-${System.currentTimeMillis() % 10000}" else null,
                sourceSequence = nextIndex,
                dropNumber = "$nextIndex",
                latitude = latitude,
                longitude = longitude,
                geocodeStatus = if (latitude != null && longitude != null) GeocodeStatus.LOCATED else GeocodeStatus.PENDING,
                timeWindow = tw,
                notes = notes.trim(),
                isRolledOrder = isRolledOrder
            )

            val targetDraftId = curDraft.id
            repository.addDeliveryStop(stop)

            // Geocode in background if missing coordinates, updating the stop immediately once located
            if (stop.latitude == null || stop.longitude == null) {
                try {
                    val geocoded = RoutingService.geocodeStop(stop, getApplication())
                    if (geocoded.latitude != null && geocoded.longitude != null) {
                        repository.updateStopGeocodeIfDraftMatches(targetDraftId, geocoded)
                    } else {
                        repository.updateStopGeocodeIfDraftMatches(
                            targetDraftId,
                            stop.copy(geocodeStatus = GeocodeStatus.NOT_FOUND)
                        )
                    }
                } catch (_: Exception) {}
            }

            val updatedDraft = activeDraft.value
            if (updatedDraft != null && updatedDraft.id == targetDraftId) {
                if (updatedDraft.stops.size >= 2) {
                    optimizeRoute(
                        departureTime = updatedDraft.departureStartTime,
                        dwellMinutes = updatedDraft.defaultDwellMinutes,
                        restStops = updatedDraft.restStopCount
                    )
                } else {
                    val scheduled = RoutingService.calculateSchedule(
                        stops = updatedDraft.stops,
                        departureStartTime = updatedDraft.departureStartTime,
                        defaultDwellMinutes = updatedDraft.defaultDwellMinutes,
                        startStop = updatedDraft.startStop,
                        endStop = updatedDraft.endStop
                    )
                    if (activeDraft.value?.id == targetDraftId) {
                        repository.updateDraftStops(scheduled)
                        if (locatedWaypointsCount(activeDraft.value ?: updatedDraft) >= 2) {
                            refreshRoadNavigationForCurrentDraft()
                        }
                    }
                }
            }
        }
    }

    fun setStartPoint(name: String, address: String, lat: Double? = null, lon: Double? = null) {
        viewModelScope.launch {
            if (activeDraft.value == null) {
                createEmptyCustomRoute()
            }
            val targetDraft = activeDraft.value ?: return@launch
            val initialStop = DeliveryStop(
                id = "start_depot_${UUID.randomUUID()}",
                name = name.ifBlank { "Start Depot / Origin" },
                phone = "",
                address = address.trim(),
                latitude = lat,
                longitude = lon,
                geocodeStatus = if (lat != null && lon != null) GeocodeStatus.LOCATED else GeocodeStatus.PENDING
            )
            // Persist immediately so switching screens or adding stops never loses the start point
            repository.updateStartPoint(initialStop)

            if (initialStop.latitude == null || initialStop.longitude == null) {
                val geocoded = runCatching { RoutingService.geocodeStop(initialStop, getApplication()) }
                    .getOrDefault(initialStop.copy(geocodeStatus = GeocodeStatus.NOT_FOUND))
                repository.updateStartPointIfMatches(targetDraft.id, initialStop.id, geocoded)
            }

            val draft = activeDraft.value ?: return@launch
            if (draft.id == targetDraft.id) {
                if (draft.stops.size >= 2) {
                    optimizeRoute(draft.departureStartTime, draft.defaultDwellMinutes, draft.restStopCount)
                } else if (locatedWaypointsCount(draft) >= 2) {
                    refreshRoadNavigationForCurrentDraft()
                }
            }
        }
    }

    fun setEndPoint(name: String, address: String, lat: Double? = null, lon: Double? = null) {
        viewModelScope.launch {
            if (activeDraft.value == null) {
                createEmptyCustomRoute()
            }
            val targetDraft = activeDraft.value ?: return@launch
            val initialStop = DeliveryStop(
                id = "end_depot_${UUID.randomUUID()}",
                name = name.ifBlank { "End Point / Return Depot" },
                phone = "",
                address = address.trim(),
                latitude = lat,
                longitude = lon,
                geocodeStatus = if (lat != null && lon != null) GeocodeStatus.LOCATED else GeocodeStatus.PENDING
            )
            // Persist immediately so switching screens or adding stops never loses the end point
            repository.updateEndPoint(initialStop)

            if (initialStop.latitude == null || initialStop.longitude == null) {
                val geocoded = runCatching { RoutingService.geocodeStop(initialStop, getApplication()) }
                    .getOrDefault(initialStop.copy(geocodeStatus = GeocodeStatus.NOT_FOUND))
                repository.updateEndPointIfMatches(targetDraft.id, initialStop.id, geocoded)
            }

            val draft = activeDraft.value ?: return@launch
            if (draft.id == targetDraft.id) {
                if (draft.stops.size >= 2) {
                    optimizeRoute(draft.departureStartTime, draft.defaultDwellMinutes, draft.restStopCount)
                } else if (locatedWaypointsCount(draft) >= 2) {
                    refreshRoadNavigationForCurrentDraft()
                }
            }
        }
    }

    fun clearStartPoint() {
        repository.updateStartPoint(null)
        val draft = activeDraft.value
        if (draft != null) {
            if (draft.stops.size >= 2) {
                optimizeRoute(draft.departureStartTime, draft.defaultDwellMinutes, draft.restStopCount)
            } else if (locatedWaypointsCount(draft) >= 2) {
                refreshRoadNavigationForCurrentDraft()
            }
        }
    }

    fun clearEndPoint() {
        repository.updateEndPoint(null)
        val draft = activeDraft.value
        if (draft != null) {
            if (draft.stops.size >= 2) {
                optimizeRoute(draft.departureStartTime, draft.defaultDwellMinutes, draft.restStopCount)
            } else if (locatedWaypointsCount(draft) >= 2) {
                refreshRoadNavigationForCurrentDraft()
            }
        }
    }

    fun removeDeliveryStop(stopId: String) {
        repository.removeDeliveryStop(stopId)
        val draft = activeDraft.value
        if (draft != null) {
            if (draft.stops.size >= 2) {
                optimizeRoute(draft.departureStartTime, draft.defaultDwellMinutes, draft.restStopCount)
            } else if (locatedWaypointsCount(draft) >= 2) {
                refreshRoadNavigationForCurrentDraft()
            }
        }
    }


    fun updateStopAddress(stopId: String, newAddress: String) {
        viewModelScope.launch {
            val dummyStop = DeliveryStop(
                id = stopId,
                name = "",
                phone = "",
                address = newAddress
            )
            val geocoded = RoutingService.geocodeStop(dummyStop, context = getApplication())
            val coord = if (geocoded.latitude != null && geocoded.longitude != null) {
                Coordinate(geocoded.latitude, geocoded.longitude)
            } else null
            repository.updateStopAddress(
                stopId = stopId,
                newAddress = newAddress,
                coord = coord,
                geocodeStatus = geocoded.geocodeStatus,
                geocodeError = geocoded.geocodeError,
                geocodedBy = geocoded.geocodedBy
            )
            refreshRoadNavigationForCurrentDraft()
        }
    }

    fun saveDraftToHistory() {
        repository.saveActiveDraftToHistory()
    }

    fun loadSavedRouteAsActive(route: SavedRoute) {
        if (activeDraft.value?.isRecordingGps == true || activeDraft.value?.isAutoResumeStandby == true) {
            stopRouteTracking()
        }
        repository.loadSavedRouteIntoDraft(route)
        GpsSessionManager.setStatusMessage(
            getApplication(),
            when {
                route.isTrackCombined -> "All stops done · ${route.trackSegments.size} segments combined (${route.actualTrack.size} pts)"
                route.actualTrack.isNotEmpty() -> "${route.actualTrack.size} saved GPS pts · Tap Navigate to resume"
                else -> "Tap Navigate on any stop to auto-record GPS & speed"
            }
        )
        if (route.trafficSegments.isEmpty() || route.path.size <= route.stops.size) {
            refreshRoadNavigationForCurrentDraft()
        } else if (route.openTrafficReport == null) {
            refreshOpenTrafficSummary()
        }
    }

    fun deleteSavedRoute(id: String) {
        if (_progressTargetRouteId.value == id) {
            _progressTargetRouteId.value = null
        }
        repository.deleteSavedRoute(id)
    }

    fun updatePreferences(prefs: MapPreferences) {
        val oldInterval = preferences.value.gpsIntervalSeconds
        val oldBatterySaver = preferences.value.batterySaverEnabled
        val newInterval = prefs.gpsIntervalSeconds.coerceIn(1, 5)
        repository.updatePreferences(prefs.copy(gpsIntervalSeconds = newInterval))

        if (oldInterval != newInterval || oldBatterySaver != prefs.batterySaverEnabled) {
            GpsSessionManager.reconfigureActiveGpsForCurrentSettings(
                getApplication(),
                DevicePowerMonitor.isBatterySaverEffective(prefs.batterySaverEnabled, isDeviceCharging.value)
            )
        }
    }

    // Video Animation Export Dialog
    fun openVideoExportDialog(targetRouteId: String? = null, preferActualTrack: Boolean = true) {
        _videoExportTargetRouteId.value = targetRouteId
        _exportedVideoResult.value = null
        _videoExportError.value = null
        _isSavingToGallery.value = false
        _savedToGalleryStatus.value = null
        val trackSize = getExportTargetTrack(targetRouteId).size
        val defaultSource = if (preferActualTrack && trackSize >= 2) "actual" else "planned"
        _videoExportSettings.value = _videoExportSettings.value.copy(videoSource = defaultSource)
        _isVideoExportDialogOpen.value = true
        repository.updateSessionState {
            it.copy(
                isVideoExportDialogOpen = true,
                videoExportTargetRouteId = targetRouteId,
                videoExportSettings = _videoExportSettings.value
            )
        }
    }

    fun closeVideoExportDialog() {
        videoExportJob?.cancel()
        _isExportingVideo.value = false
        _isSavingToGallery.value = false
        _isVideoExportDialogOpen.value = false
        repository.updateSessionState { it.copy(isVideoExportDialogOpen = false) }
    }

    fun updateVideoExportSettings(settings: VideoExportSettings) {
        _videoExportSettings.value = settings
        repository.updateSessionState { it.copy(videoExportSettings = settings) }
    }

    fun getTargetActualTrackSampleCount(): Int = getExportTargetTrack(_videoExportTargetRouteId.value).size

    private fun getExportTargetTrack(targetId: String?): List<GpsBreadcrumb> {
        val saved = if (targetId != null) savedRoutes.value.find { it.id == targetId } else null
        return saved?.actualTrack ?: activeDraft.value?.actualTrack ?: emptyList()
    }

    fun startVideoExport() {
        val targetId = _videoExportTargetRouteId.value
        val saved = if (targetId != null) savedRoutes.value.find { it.id == targetId } else null
        val draft = activeDraft.value

        val routeName = saved?.name ?: draft?.name ?: "Delivery Route"
        val stops = saved?.stops ?: draft?.stops ?: emptyList()
        val startStop = saved?.startStop ?: draft?.startStop
        val endStop = saved?.endStop ?: draft?.endStop
        val plannedPath = saved?.path ?: draft?.path ?: emptyList()
        val actualTrack = saved?.actualTrack ?: draft?.actualTrack ?: emptyList()
        val speedLimit = saved?.speedLimitMph ?: draft?.speedLimitMph ?: 30f

        _exportedVideoResult.value = null
        _videoExportError.value = null
        _isSavingToGallery.value = false
        _savedToGalleryStatus.value = null
        _isExportingVideo.value = true
        _videoExportProgress.value = 0.02f
        _videoExportStage.value = "Preparing route telemetry & video encoder..."

        videoExportJob = viewModelScope.launch {
            try {
                val result = RouteVideoExporter.exportRouteVideo(
                    context = getApplication(),
                    routeName = routeName,
                    stops = stops,
                    startStop = startStop,
                    endStop = endStop,
                    plannedPath = plannedPath,
                    actualTrack = actualTrack,
                    speedLimitMph = speedLimit,
                    useKmh = preferences.value.useKmh,
                    settings = _videoExportSettings.value,
                    onProgress = { pct, stage ->
                        _videoExportProgress.value = pct
                        _videoExportStage.value = stage
                    }
                )
                _exportedVideoResult.value = result
                _videoExportProgress.value = 1f
                _videoExportStage.value = "✓ Exported ${result.filename}"
                _isExportingVideo.value = false
            } catch (e: kotlinx.coroutines.CancellationException) {
                _isExportingVideo.value = false
                _videoExportStage.value = "Video export cancelled."
            } catch (e: Exception) {
                _isExportingVideo.value = false
                _videoExportError.value = e.message ?: "Failed to encode MP4 video on this device"
                _videoExportStage.value = "Export failed"
            }
        }
    }

    fun saveExportedVideoToGallery() {
        val file = _exportedVideoResult.value?.file ?: return
        if (_isSavingToGallery.value) return
        _isSavingToGallery.value = true
        _savedToGalleryStatus.value = null
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val savedUri = RouteVideoExporter.saveVideoToDeviceGallery(getApplication(), file)
            _savedToGalleryStatus.value = savedUri != null
            _isSavingToGallery.value = false
        }
    }

    fun shareExportedVideo(context: Context) {
        val file = _exportedVideoResult.value?.file ?: return
        RouteVideoExporter.shareVideoFile(context, file)
    }

    override fun onCleared() {
        flushPersistenceNow()
        super.onCleared()
    }
}
