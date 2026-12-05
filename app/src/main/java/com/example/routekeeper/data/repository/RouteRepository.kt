package com.example.routekeeper.data.repository

import android.content.Context
import com.example.routekeeper.data.model.AlternativeRouteOption
import com.example.routekeeper.data.model.AppSessionState
import com.example.routekeeper.data.model.AppThemeId
import com.example.routekeeper.data.model.Coordinate
import com.example.routekeeper.data.model.DeliveryStop
import com.example.routekeeper.data.model.GeocodeStatus
import com.example.routekeeper.data.model.GpsBreadcrumb
import com.example.routekeeper.data.model.GpsTrackSegment
import com.example.routekeeper.data.model.MapPreferences
import com.example.routekeeper.data.model.OpenTrafficReport
import com.example.routekeeper.data.model.RouteDraft
import com.example.routekeeper.data.model.RoutingMode
import com.example.routekeeper.data.model.SavedRoute
import com.example.routekeeper.data.service.OpenTrafficService
import com.example.routekeeper.data.service.RoadNavigationResult
import com.example.routekeeper.data.service.RoutingService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

data class StopCompletionUpdate(
    val stopNowDelivered: Boolean,
    val wasActiveNavigationStop: Boolean,
    val shouldStopRecording: Boolean,
    val allDeliveriesCompleted: Boolean,
    val combinedSegmentCount: Int,
    val combinedBreadcrumbCount: Int
)

object RouteRepositoryProvider {
    @Volatile
    private var instance: RouteRepository? = null

    fun get(context: Context): RouteRepository {
        val appCtx = context.applicationContext
        return instance ?: synchronized(this) {
            instance ?: RouteRepository(appCtx).also { instance = it }
        }
    }
}

class RouteRepository(
    context: Context? = null,
    private val persistenceDir: File? = context?.applicationContext?.filesDir?.let { File(it, "routekeeper_state") }
) {

    private val sharedPrefs = context?.applicationContext?.getSharedPreferences(
        "routekeeper_preferences",
        Context.MODE_PRIVATE
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }

    private val persistLock = Any()
    private val persistExecutor = persistenceDir?.let {
        Executors.newSingleThreadExecutor { r ->
            Thread(r, "RouteKeeper-Persist").apply { isDaemon = true }
        }
    }

    @Volatile
    private var lastGpsWriteMs: Long = 0L

    private val _activeDraft = MutableStateFlow(loadPersistedDraft())
    val activeDraft: StateFlow<RouteDraft?> = _activeDraft.asStateFlow()

    private val _savedRoutes = MutableStateFlow(loadPersistedSavedRoutes())
    val savedRoutes: StateFlow<List<SavedRoute>> = _savedRoutes.asStateFlow()

    private val _sessionState = MutableStateFlow(loadPersistedSessionState())
    val sessionState: StateFlow<AppSessionState> = _sessionState.asStateFlow()

    private val _preferences = MutableStateFlow(loadPersistedPreferences())
    val preferences: StateFlow<MapPreferences> = _preferences.asStateFlow()

    private fun draftFile(): File? = persistenceDir?.let { File(it, "active_draft.json") }
    private fun savedRoutesFile(): File? = persistenceDir?.let { File(it, "saved_routes.json") }
    private fun sessionFile(): File? = persistenceDir?.let { File(it, "session_state.json") }

    private fun loadPersistedDraft(): RouteDraft? {
        val file = draftFile() ?: return null
        return runCatching {
            if (!file.exists()) return null
            val raw = file.readText(Charsets.UTF_8)
            if (raw.isBlank()) null else json.decodeFromString<RouteDraft>(raw)
        }.getOrNull()
    }

    private fun loadPersistedSavedRoutes(): List<SavedRoute> {
        val file = savedRoutesFile() ?: return emptyList()
        return runCatching {
            if (!file.exists()) return emptyList()
            val raw = file.readText(Charsets.UTF_8)
            if (raw.isBlank()) emptyList() else json.decodeFromString<List<SavedRoute>>(raw)
        }.getOrDefault(emptyList())
    }

    private fun loadPersistedSessionState(): AppSessionState {
        val file = sessionFile() ?: return AppSessionState()
        return runCatching {
            if (!file.exists()) return AppSessionState()
            val raw = file.readText(Charsets.UTF_8)
            if (raw.isBlank()) AppSessionState() else json.decodeFromString<AppSessionState>(raw)
        }.getOrDefault(AppSessionState())
    }

    private fun atomicWriteFile(file: File, content: String) {
        val dir = file.parentFile ?: return
        if (!dir.exists()) dir.mkdirs()
        val tmp = File(dir, "${file.name}.tmp")
        tmp.writeText(content, Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
    }

    private fun writeActiveDraftSnapshot() {
        val file = draftFile() ?: return
        synchronized(persistLock) {
            val draft = _activeDraft.value
            runCatching {
                if (draft == null) {
                    if (file.exists()) file.delete()
                    File(file.parentFile, "${file.name}.tmp").delete()
                } else {
                    atomicWriteFile(file, json.encodeToString(draft))
                }
            }
        }
    }

    private fun writeSavedRoutesSnapshot() {
        val file = savedRoutesFile() ?: return
        synchronized(persistLock) {
            val routes = _savedRoutes.value
            runCatching {
                atomicWriteFile(file, json.encodeToString(routes))
            }
        }
    }

    private fun writeSessionSnapshot() {
        val file = sessionFile() ?: return
        synchronized(persistLock) {
            val session = _sessionState.value
            runCatching {
                atomicWriteFile(file, json.encodeToString(session))
            }
        }
    }

    private fun scheduleActiveDraftPersist(throttledForGps: Boolean = false) {
        val exec = persistExecutor ?: return
        if (throttledForGps) {
            val now = System.currentTimeMillis()
            if (now - lastGpsWriteMs < 1500L) return
            lastGpsWriteMs = now
        }
        exec.execute { writeActiveDraftSnapshot() }
    }

    private fun scheduleSavedRoutesPersist() {
        persistExecutor?.execute { writeSavedRoutesSnapshot() }
    }

    private fun scheduleSessionPersist() {
        persistExecutor?.execute { writeSessionSnapshot() }
    }

    fun flushPersistence() {
        if (persistenceDir == null) return
        writeActiveDraftSnapshot()
        writeSavedRoutesSnapshot()
        writeSessionSnapshot()
    }

    fun updateSessionState(transform: (AppSessionState) -> AppSessionState) {
        _sessionState.update(transform)
        scheduleSessionPersist()
    }

    private fun loadPersistedPreferences(): MapPreferences {
        val sp = sharedPrefs ?: return MapPreferences()
        val themeName = sp.getString("app_theme", AppThemeId.FOREST_PINE.name)
        val parsedTheme = AppThemeId.entries.firstOrNull { it.name == themeName } ?: AppThemeId.FOREST_PINE
        return MapPreferences(
            defaultNavApp = sp.getString("default_nav_app", "google") ?: "google",
            defaultDwellMinutes = sp.getFloat("default_dwell_minutes", 6.5f).toDouble(),
            defaultRestStopCount = sp.getInt("default_rest_stop_count", 2).coerceIn(0, 4),
            audioAlertsEnabled = sp.getBoolean("audio_alerts_enabled", true),
            useKmh = sp.getBoolean("use_kmh", false),
            gpsIntervalSeconds = sp.getInt("gps_interval_seconds", 5).coerceIn(1, 5),
            batterySaverEnabled = sp.getBoolean("battery_saver_enabled", false),
            appTheme = parsedTheme
        )
    }

    fun setDraft(draft: RouteDraft?) {
        _activeDraft.value = draft
        scheduleActiveDraftPersist()
    }

    private fun buildRouteCoordinates(
        startStop: DeliveryStop?,
        stops: List<DeliveryStop>,
        endStop: DeliveryStop?
    ): List<Coordinate> = buildList {
        startStop?.let { if (it.latitude != null && it.longitude != null) add(Coordinate(it.latitude, it.longitude)) }
        stops.forEach { if (it.latitude != null && it.longitude != null) add(Coordinate(it.latitude, it.longitude)) }
        endStop?.let { if (it.latitude != null && it.longitude != null) add(Coordinate(it.latitude, it.longitude)) }
    }

    fun updateDraftDepartureTime(time: String) {
        _activeDraft.update { current ->
            if (current == null) return@update null
            val scheduled = if (current.stops.any { it.latitude != null }) {
                RoutingService.calculateSchedule(
                    stops = current.stops,
                    departureStartTime = time,
                    defaultDwellMinutes = current.defaultDwellMinutes,
                    startStop = current.startStop,
                    endStop = current.endStop,
                    restStopCount = current.restStopCount
                )
            } else current.stops
            val waitStops = RoutingService.generateQuietWaitStops(scheduled, current.restStopCount, current.defaultDwellMinutes)
            current.copy(
                departureStartTime = time,
                stops = scheduled,
                waitStops = waitStops
            )
        }
        scheduleActiveDraftPersist()
    }

    fun updateStartAndEndPoints(startStop: DeliveryStop?, endStop: DeliveryStop?) {
        _activeDraft.update { current ->
            if (current == null) return@update null
            val scheduled = if (current.stops.any { it.latitude != null && it.longitude != null }) {
                RoutingService.calculateSchedule(
                    stops = current.stops,
                    departureStartTime = current.departureStartTime,
                    defaultDwellMinutes = current.defaultDwellMinutes,
                    startStop = startStop,
                    endStop = endStop,
                    restStopCount = current.restStopCount
                )
            } else current.stops
            val waitStops = RoutingService.generateQuietWaitStops(scheduled, current.restStopCount, current.defaultDwellMinutes)
            val newPath = buildRouteCoordinates(startStop, scheduled, endStop)
            val newDist = RoutingService.calculatePathDistanceMeters(newPath)
            current.copy(
                startStop = startStop,
                endStop = endStop,
                stops = scheduled,
                waitStops = waitStops,
                path = newPath,
                distanceMeters = if (newPath.size >= 2) newDist else current.distanceMeters,
                durationSeconds = if (newPath.size >= 2) newDist / 416.0 * 60.0 else current.durationSeconds
            )
        }
        scheduleActiveDraftPersist()
    }

    fun updateStartPoint(startStop: DeliveryStop?) {
        _activeDraft.update { current ->
            if (current == null) return@update null
            val scheduled = if (current.stops.any { it.latitude != null && it.longitude != null }) {
                RoutingService.calculateSchedule(
                    stops = current.stops,
                    departureStartTime = current.departureStartTime,
                    defaultDwellMinutes = current.defaultDwellMinutes,
                    startStop = startStop,
                    endStop = current.endStop,
                    restStopCount = current.restStopCount
                )
            } else current.stops
            val waitStops = RoutingService.generateQuietWaitStops(scheduled, current.restStopCount, current.defaultDwellMinutes)
            val newPath = buildRouteCoordinates(startStop, scheduled, current.endStop)
            val newDist = RoutingService.calculatePathDistanceMeters(newPath)
            current.copy(
                startStop = startStop,
                stops = scheduled,
                waitStops = waitStops,
                path = newPath,
                distanceMeters = if (newPath.size >= 2) newDist else 0.0,
                durationSeconds = if (newPath.size >= 2) newDist / 416.0 * 60.0 else 0.0
            )
        }
        scheduleActiveDraftPersist()
    }

    fun updateEndPoint(endStop: DeliveryStop?) {
        _activeDraft.update { current ->
            if (current == null) return@update null
            val scheduled = if (current.stops.any { it.latitude != null && it.longitude != null }) {
                RoutingService.calculateSchedule(
                    stops = current.stops,
                    departureStartTime = current.departureStartTime,
                    defaultDwellMinutes = current.defaultDwellMinutes,
                    startStop = current.startStop,
                    endStop = endStop,
                    restStopCount = current.restStopCount
                )
            } else current.stops
            val waitStops = RoutingService.generateQuietWaitStops(scheduled, current.restStopCount, current.defaultDwellMinutes)
            val newPath = buildRouteCoordinates(current.startStop, scheduled, endStop)
            val newDist = RoutingService.calculatePathDistanceMeters(newPath)
            current.copy(
                endStop = endStop,
                stops = scheduled,
                waitStops = waitStops,
                path = newPath,
                distanceMeters = if (newPath.size >= 2) newDist else 0.0,
                durationSeconds = if (newPath.size >= 2) newDist / 416.0 * 60.0 else 0.0
            )
        }
        scheduleActiveDraftPersist()
    }

    fun updateStartPointIfMatches(draftId: String, expectedStopId: String, resolvedStop: DeliveryStop) {
        _activeDraft.update { current ->
            if (current == null || current.id != draftId || current.startStop?.id != expectedStopId) {
                return@update current
            }
            val scheduled = if (current.stops.any { it.latitude != null && it.longitude != null }) {
                RoutingService.calculateSchedule(
                    stops = current.stops,
                    departureStartTime = current.departureStartTime,
                    defaultDwellMinutes = current.defaultDwellMinutes,
                    startStop = resolvedStop,
                    endStop = current.endStop,
                    restStopCount = current.restStopCount
                )
            } else current.stops
            val waitStops = RoutingService.generateQuietWaitStops(scheduled, current.restStopCount, current.defaultDwellMinutes)
            val newPath = buildRouteCoordinates(resolvedStop, scheduled, current.endStop)
            val newDist = RoutingService.calculatePathDistanceMeters(newPath)
            current.copy(
                startStop = resolvedStop,
                stops = scheduled,
                waitStops = waitStops,
                path = if (current.path.size <= current.stops.size + 2) newPath else current.path,
                distanceMeters = if (current.path.size <= current.stops.size + 2 && newPath.size >= 2) newDist else current.distanceMeters,
                durationSeconds = if (current.path.size <= current.stops.size + 2 && newPath.size >= 2) newDist / 416.0 * 60.0 else current.durationSeconds
            )
        }
        scheduleActiveDraftPersist()
    }

    fun updateEndPointIfMatches(draftId: String, expectedStopId: String, resolvedStop: DeliveryStop) {
        _activeDraft.update { current ->
            if (current == null || current.id != draftId || current.endStop?.id != expectedStopId) {
                return@update current
            }
            val scheduled = if (current.stops.any { it.latitude != null && it.longitude != null }) {
                RoutingService.calculateSchedule(
                    stops = current.stops,
                    departureStartTime = current.departureStartTime,
                    defaultDwellMinutes = current.defaultDwellMinutes,
                    startStop = current.startStop,
                    endStop = resolvedStop,
                    restStopCount = current.restStopCount
                )
            } else current.stops
            val waitStops = RoutingService.generateQuietWaitStops(scheduled, current.restStopCount, current.defaultDwellMinutes)
            val newPath = buildRouteCoordinates(current.startStop, scheduled, resolvedStop)
            val newDist = RoutingService.calculatePathDistanceMeters(newPath)
            current.copy(
                endStop = resolvedStop,
                stops = scheduled,
                waitStops = waitStops,
                path = if (current.path.size <= current.stops.size + 2) newPath else current.path,
                distanceMeters = if (current.path.size <= current.stops.size + 2 && newPath.size >= 2) newDist else current.distanceMeters,
                durationSeconds = if (current.path.size <= current.stops.size + 2 && newPath.size >= 2) newDist / 416.0 * 60.0 else current.durationSeconds
            )
        }
        scheduleActiveDraftPersist()
    }

    fun addDeliveryStop(stop: DeliveryStop) {
        _activeDraft.update { current ->
            if (current == null) {
                val nowStr = SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date())
                val stopsList = listOf(stop.copy(sourceSequence = 1, dropNumber = stop.dropNumber ?: "1"))
                val scheduled = if (stopsList.any { it.latitude != null && it.longitude != null }) {
                    RoutingService.calculateSchedule(stopsList, "09:00", 6.5)
                } else stopsList
                val coords = buildRouteCoordinates(null, scheduled, null)
                val dist = RoutingService.calculatePathDistanceMeters(coords)
                RouteDraft(
                    id = UUID.randomUUID().toString(),
                    name = "Custom Route (${nowStr})",
                    sourceName = "Manual Delivery Entry",
                    createdAt = nowStr,
                    stops = scheduled,
                    path = coords,
                    distanceMeters = dist,
                    durationSeconds = if (coords.size >= 2) dist / 416.0 * 60.0 else 0.0,
                    departureStartTime = "09:00"
                )
            } else {
                val nextSeq = current.stops.size + 1
                val newStop = stop.copy(
                    sourceSequence = nextSeq,
                    dropNumber = stop.dropNumber ?: "$nextSeq"
                )
                val updatedStops = current.stops + newStop
                val scheduled = if (updatedStops.any { it.latitude != null && it.longitude != null }) {
                    RoutingService.calculateSchedule(
                        stops = updatedStops,
                        departureStartTime = current.departureStartTime,
                        defaultDwellMinutes = current.defaultDwellMinutes,
                        startStop = current.startStop,
                        endStop = current.endStop,
                        restStopCount = current.restStopCount
                    )
                } else updatedStops
                val waitStops = RoutingService.generateQuietWaitStops(scheduled, current.restStopCount, current.defaultDwellMinutes)
                val path = buildRouteCoordinates(current.startStop, scheduled, current.endStop)
                val dist = RoutingService.calculatePathDistanceMeters(path)
                current.copy(
                    stops = scheduled,
                    waitStops = waitStops,
                    path = path,
                    distanceMeters = dist,
                    durationSeconds = if (path.size >= 2) dist / 416.0 * 60.0 else current.durationSeconds
                )
            }
        }
        scheduleActiveDraftPersist()
    }

    fun removeDeliveryStop(stopId: String) {
        _activeDraft.update { current ->
            if (current == null) return@update null
            val filtered = current.stops.filter { it.id != stopId }
            val scheduled = if (filtered.any { it.latitude != null && it.longitude != null }) {
                RoutingService.calculateSchedule(
                    stops = filtered,
                    departureStartTime = current.departureStartTime,
                    defaultDwellMinutes = current.defaultDwellMinutes,
                    startStop = current.startStop,
                    endStop = current.endStop,
                    restStopCount = current.restStopCount
                )
            } else filtered
            val waitStops = RoutingService.generateQuietWaitStops(scheduled, current.restStopCount, current.defaultDwellMinutes)
            val path = buildRouteCoordinates(current.startStop, scheduled, current.endStop)
            val dist = RoutingService.calculatePathDistanceMeters(path)
            current.copy(
                stops = scheduled,
                waitStops = waitStops,
                path = path,
                distanceMeters = dist,
                durationSeconds = if (path.size >= 2) dist / 416.0 * 60.0 else 0.0
            )
        }
        scheduleActiveDraftPersist()
    }

    fun switchRouteMode(modeId: String) {
        _activeDraft.update { current ->
            if (current == null) return@update null
            val reordered = RoutingService.reorderStopsForMode(
                stops = current.stops,
                baseFastestOrderIds = current.baseFastestOrderIds,
                modeId = modeId,
                startStop = current.startStop,
                endStop = current.endStop
            )
            val scheduled = RoutingService.calculateSchedule(
                stops = reordered,
                departureStartTime = current.departureStartTime,
                defaultDwellMinutes = current.defaultDwellMinutes,
                startStop = current.startStop,
                endStop = current.endStop,
                restStopCount = current.restStopCount
            )
            val waitStops = RoutingService.generateQuietWaitStops(scheduled, current.restStopCount, current.defaultDwellMinutes)
            val newPath = buildRouteCoordinates(current.startStop, scheduled, current.endStop)
            val newDist = RoutingService.calculatePathDistanceMeters(newPath)
            val matchedOpt = current.alternativeRoutes.find { it.id == modeId }

            val nextDuration = matchedOpt?.durationSeconds ?: (newDist / 416.0 * 60.0)
            current.copy(
                stops = scheduled,
                waitStops = waitStops,
                path = newPath,
                trafficSegments = emptyList(),
                routeSteps = emptyList(),
                trafficSummary = "Updating street navigation & traffic...",
                openTrafficReport = null,
                selectedAlternativeId = modeId,
                distanceMeters = matchedOpt?.distanceMeters ?: newDist,
                durationSeconds = nextDuration,
                baseDurationSeconds = nextDuration
            )
        }
        scheduleActiveDraftPersist()
    }

    fun applyRoadNavigationResult(
        draftId: String,
        expectedModeId: String,
        result: RoadNavigationResult
    ) {
        _activeDraft.update { current ->
            if (current == null || current.id != draftId || current.selectedAlternativeId != expectedModeId) {
                return@update current
            }
            val resolvedBaseDuration = if (result.durationSeconds > 0.0) result.durationSeconds else current.durationSeconds
            val existingReport = current.openTrafficReport
            val (finalSegments, finalSteps) = if (existingReport != null && result.trafficSegments.isNotEmpty()) {
                OpenTrafficService.applyOpenReportToTraffic(
                    segments = result.trafficSegments,
                    steps = result.steps,
                    report = existingReport
                )
            } else {
                result.trafficSegments to result.steps
            }
            val extraRoadworkSeconds = existingReport?.let {
                (it.osmFeatures.size * 2 * 60.0).coerceAtMost(600.0)
            } ?: 0.0
            val finalDuration = resolvedBaseDuration + extraRoadworkSeconds
            val updatedAlternatives = current.alternativeRoutes.map { opt ->
                if (opt.id == expectedModeId && result.distanceMeters > 0.0) {
                    opt.copy(
                        distanceMeters = result.distanceMeters,
                        durationSeconds = finalDuration
                    )
                } else opt
            }
            current.copy(
                path = result.path,
                routeSteps = finalSteps,
                trafficSegments = finalSegments,
                trafficSummary = existingReport?.let {
                    buildOpenTrafficMergedSummary(it)
                } ?: result.trafficSummary,
                routingMode = result.routingMode,
                distanceMeters = if (result.distanceMeters > 0.0) result.distanceMeters else current.distanceMeters,
                durationSeconds = finalDuration,
                baseDurationSeconds = resolvedBaseDuration,
                alternativeRoutes = updatedAlternatives
            )
        }
        scheduleActiveDraftPersist()
    }

    fun applyOpenTrafficReport(
        draftId: String,
        expectedModeId: String,
        report: OpenTrafficReport
    ) {
        _activeDraft.update { current ->
            if (current == null || current.id != draftId || current.selectedAlternativeId != expectedModeId) {
                return@update current
            }
            val (adjustedSegments, adjustedSteps) = if (current.trafficSegments.isNotEmpty()) {
                OpenTrafficService.applyOpenReportToTraffic(
                    segments = current.trafficSegments,
                    steps = current.routeSteps,
                    report = report
                )
            } else {
                current.trafficSegments to current.routeSteps
            }
            val baseDur = if (current.baseDurationSeconds > 0.0) current.baseDurationSeconds else current.durationSeconds
            val extraRoadworkSeconds = (report.osmFeatures.size * 2 * 60.0).coerceAtMost(600.0)
            val totalDur = baseDur + extraRoadworkSeconds
            val updatedAlternatives = current.alternativeRoutes.map { opt ->
                if (opt.id == expectedModeId) {
                    opt.copy(durationSeconds = totalDur)
                } else opt
            }
            current.copy(
                routeSteps = adjustedSteps,
                trafficSegments = adjustedSegments,
                trafficSummary = buildOpenTrafficMergedSummary(report),
                openTrafficReport = report,
                baseDurationSeconds = baseDur,
                durationSeconds = totalDur,
                alternativeRoutes = updatedAlternatives
            )
        }
        scheduleActiveDraftPersist()
    }

    private fun buildOpenTrafficMergedSummary(report: OpenTrafficReport): String {
        val delayTag = if (report.estimatedDelayMinutes > 0) {
            "+${report.estimatedDelayMinutes} min est."
        } else {
            "On schedule"
        }
        val roadworksTag = if (report.osmFeatures.isNotEmpty()) {
            " · ${report.osmFeatures.size} roadwork zone(s)"
        } else {
            ""
        }
        val sanitizedSummary = report.trafficSummary
            .replace("OpenStreetMap", "road network", ignoreCase = true)
            .replace("OSM roadworks", "roadworks", ignoreCase = true)
            .replace("open-source", "live", ignoreCase = true)
            .replace("OSRM", "road", ignoreCase = true)
        return "Live road traffic ($delayTag$roadworksTag) · ${sanitizedSummary.take(96)}"
    }

    fun getAllHistoricalBreadcrumbs(): List<GpsBreadcrumb> {
        val fromSaved = _savedRoutes.value.flatMap { it.actualTrack }
        val fromActive = _activeDraft.value?.actualTrack ?: emptyList()
        return fromSaved + fromActive
    }

    fun updateDraftStops(stops: List<DeliveryStop>) {
        _activeDraft.update { current ->
            if (current == null) return@update null
            val path = buildRouteCoordinates(current.startStop, stops, current.endStop)
            val dist = RoutingService.calculatePathDistanceMeters(path)
            val waitStops = RoutingService.generateQuietWaitStops(stops, current.restStopCount, current.defaultDwellMinutes)
            current.copy(
                stops = stops,
                waitStops = waitStops,
                path = path,
                distanceMeters = dist,
                durationSeconds = if (path.size >= 2) dist / 416.0 * 60.0 else 0.0
            )
        }
        scheduleActiveDraftPersist()
    }

    fun beginNavigationSegment(stopId: String, stopName: String) {
        val nowTime = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        _activeDraft.update { current ->
            if (current == null) return@update null

            // Close any previously open segment for a different stop
            val closedPrevious = current.trackSegments.map { seg ->
                if (seg.endedAt == null && seg.stopId != stopId) {
                    seg.copy(endedAt = nowTime)
                } else seg
            }

            val existingOpen = closedPrevious.lastOrNull { it.stopId == stopId && it.endedAt == null }
            val updatedSegments = if (existingOpen != null) {
                closedPrevious
            } else {
                closedPrevious + GpsTrackSegment(
                    id = UUID.randomUUID().toString(),
                    stopId = stopId,
                    stopName = stopName,
                    segmentIndex = closedPrevious.size + 1,
                    startedAt = nowTime
                )
            }

            current.copy(
                trackSegments = updatedSegments,
                activeNavigatingStopId = stopId,
                isRecordingGps = true,
                isAutoResumeStandby = false,
                arrivedAnchorStopId = null,
                arrivedAnchorLat = null,
                arrivedAnchorLon = null,
                isTrackCombined = false,
                routeStartedAt = current.routeStartedAt ?: nowTime
            )
        }
        scheduleActiveDraftPersist()
    }

    fun pauseNavigationSegment() {
        val nowTime = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        _activeDraft.update { current ->
            if (current == null) return@update null
            val closed = current.trackSegments.map { seg ->
                if (seg.endedAt == null) seg.copy(endedAt = nowTime) else seg
            }
            current.copy(
                trackSegments = closed,
                activeNavigatingStopId = null,
                isRecordingGps = false,
                isAutoResumeStandby = false,
                arrivedAnchorStopId = null,
                arrivedAnchorLat = null,
                arrivedAnchorLon = null
            )
        }
        scheduleActiveDraftPersist()
    }

    fun autoPauseOnArrival(stopId: String, anchorLat: Double, anchorLon: Double): Boolean {
        val nowTime = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        var canStandby = false
        _activeDraft.update { current ->
            if (current == null) return@update null
            val closed = current.trackSegments.map { seg ->
                if (seg.endedAt == null) seg.copy(endedAt = nowTime) else seg
            }
            canStandby = current.stops.any { !it.delivered }
            current.copy(
                trackSegments = closed,
                activeNavigatingStopId = null,
                isRecordingGps = false,
                isAutoResumeStandby = canStandby,
                arrivedAnchorStopId = if (canStandby) stopId else null,
                arrivedAnchorLat = if (canStandby) anchorLat else null,
                arrivedAnchorLon = if (canStandby) anchorLon else null
            )
        }
        scheduleActiveDraftPersist()
        return canStandby
    }

    fun markStopDelivered(stopId: String): StopCompletionUpdate {
        val nowShort = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        val nowFull = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        var result = StopCompletionUpdate(
            stopNowDelivered = false,
            wasActiveNavigationStop = false,
            shouldStopRecording = false,
            allDeliveriesCompleted = false,
            combinedSegmentCount = 0,
            combinedBreadcrumbCount = 0
        )
        var completedDraftSnapshot: RouteDraft? = null

        _activeDraft.update { current ->
            if (current == null) return@update null

            var toggledToDelivered = false
            val updatedStops = current.stops.map { st ->
                if (st.id == stopId) {
                    val isDelivered = !st.delivered
                    toggledToDelivered = isDelivered
                    st.copy(
                        delivered = isDelivered,
                        deliveredAt = if (isDelivered) nowShort else null
                    )
                } else st
            }

            val allCompleted = updatedStops.isNotEmpty() && updatedStops.all { it.delivered }
            val wasActiveStop = current.activeNavigatingStopId == stopId
            val shouldStop = toggledToDelivered && (wasActiveStop || allCompleted)

            val updatedSegments = if (shouldStop) {
                current.trackSegments.map { seg ->
                    if (seg.endedAt == null && (allCompleted || seg.stopId == stopId)) {
                        seg.copy(endedAt = nowFull)
                    } else seg
                }
            } else {
                current.trackSegments
            }

            val combinedTrack = if (allCompleted) {
                RoutingService.combineTrackSegments(updatedSegments, current.actualTrack)
            } else {
                current.actualTrack
            }

            val deliveredStop = updatedStops.find { it.id == stopId }
            val lastTrackPt = current.actualTrack.lastOrNull()
            val anchorLat = lastTrackPt?.latitude ?: deliveredStop?.latitude
            val anchorLon = lastTrackPt?.longitude ?: deliveredStop?.longitude

            val nextStandby = when {
                allCompleted -> false
                shouldStop && anchorLat != null && anchorLon != null -> true
                else -> current.isAutoResumeStandby
            }
            val nextAnchorId = when {
                allCompleted -> null
                shouldStop && anchorLat != null && anchorLon != null -> stopId
                else -> current.arrivedAnchorStopId
            }
            val nextAnchorLat = when {
                allCompleted -> null
                shouldStop && anchorLat != null && anchorLon != null -> anchorLat
                else -> current.arrivedAnchorLat
            }
            val nextAnchorLon = when {
                allCompleted -> null
                shouldStop && anchorLat != null && anchorLon != null -> anchorLon
                else -> current.arrivedAnchorLon
            }

            result = StopCompletionUpdate(
                stopNowDelivered = toggledToDelivered,
                wasActiveNavigationStop = wasActiveStop,
                shouldStopRecording = shouldStop,
                allDeliveriesCompleted = allCompleted,
                combinedSegmentCount = updatedSegments.size,
                combinedBreadcrumbCount = combinedTrack.size
            )

            val updatedDraft = current.copy(
                stops = updatedStops,
                trackSegments = updatedSegments,
                activeNavigatingStopId = if (shouldStop) null else current.activeNavigatingStopId,
                isRecordingGps = if (shouldStop) false else current.isRecordingGps,
                isAutoResumeStandby = nextStandby,
                arrivedAnchorStopId = nextAnchorId,
                arrivedAnchorLat = nextAnchorLat,
                arrivedAnchorLon = nextAnchorLon,
                isTrackCombined = allCompleted,
                actualTrack = combinedTrack
            )
            completedDraftSnapshot = if (toggledToDelivered && allCompleted) updatedDraft else null
            updatedDraft
        }

        completedDraftSnapshot?.let { completedDraft ->
            upsertCompletedRouteToHistory(completedDraft)
        }

        scheduleActiveDraftPersist()
        return result
    }

    private fun upsertCompletedRouteToHistory(draft: RouteDraft) {
        val dateStr = SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()).format(Date())
        val finalTrack = if (draft.trackSegments.isNotEmpty()) {
            RoutingService.combineTrackSegments(draft.trackSegments, draft.actualTrack)
        } else {
            draft.actualTrack
        }
        val historyId = if (draft.id.startsWith("completed-")) draft.id else "completed-${draft.id}"
        val saved = SavedRoute(
            id = historyId,
            name = draft.name,
            sourceName = draft.sourceName,
            createdAt = draft.createdAt,
            savedAt = dateStr,
            stops = draft.stops,
            startStop = draft.startStop,
            endStop = draft.endStop,
            path = draft.path,
            routeSteps = draft.routeSteps,
            trafficSegments = draft.trafficSegments,
            trafficSummary = draft.trafficSummary,
            openTrafficReport = draft.openTrafficReport,
            routingMode = draft.routingMode,
            distanceMeters = draft.distanceMeters,
            durationSeconds = draft.durationSeconds,
            departureStartTime = draft.departureStartTime,
            trackSegments = draft.trackSegments,
            isTrackCombined = true,
            actualTrack = finalTrack,
            routeStartedAt = draft.routeStartedAt,
            speedLimitMph = draft.speedLimitMph,
            restStopCount = draft.restStopCount,
            waitStops = draft.waitStops
        )
        _savedRoutes.update { existing ->
            listOf(saved) + existing.filterNot { it.id == historyId || it.id == draft.id }
        }
        scheduleSavedRoutesPersist()
    }

    fun updateStopAddress(
        stopId: String,
        newAddress: String,
        coord: Coordinate?,
        geocodeStatus: GeocodeStatus = if (coord != null) GeocodeStatus.LOCATED else GeocodeStatus.NOT_FOUND,
        geocodeError: String? = null,
        geocodedBy: String? = null
    ) {
        _activeDraft.update { current ->
            if (current == null) return@update null
            val updated = current.stops.map { st ->
                if (st.id == stopId) {
                    st.copy(
                        address = newAddress,
                        latitude = coord?.latitude,
                        longitude = coord?.longitude,
                        geocodeStatus = geocodeStatus,
                        geocodeError = geocodeError,
                        geocodedBy = geocodedBy
                    )
                } else st
            }
            current.copy(stops = updated)
        }
        scheduleActiveDraftPersist()
    }

    fun updateStopGeocodeIfDraftMatches(draftId: String, updatedStop: DeliveryStop) {
        _activeDraft.update { current ->
            if (current == null || current.id != draftId) return@update current
            val updatedStops = current.stops.map { st ->
                if (st.id == updatedStop.id) {
                    st.copy(
                        latitude = updatedStop.latitude,
                        longitude = updatedStop.longitude,
                        geocodeStatus = updatedStop.geocodeStatus,
                        geocodeError = updatedStop.geocodeError,
                        geocodedBy = updatedStop.geocodedBy
                    )
                } else st
            }
            val updatedPath = if (current.path.size <= current.stops.size + 2) {
                buildList {
                    current.startStop?.let { if (it.latitude != null && it.longitude != null) add(Coordinate(it.latitude, it.longitude)) }
                    updatedStops.forEach { if (it.latitude != null && it.longitude != null) add(Coordinate(it.latitude, it.longitude)) }
                    current.endStop?.let { if (it.latitude != null && it.longitude != null) add(Coordinate(it.latitude, it.longitude)) }
                }
            } else current.path
            current.copy(stops = updatedStops, path = updatedPath)
        }
        scheduleActiveDraftPersist(throttledForGps = true)
    }

    fun setRouteTrackingState(recording: Boolean) {
        val nowTime = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        _activeDraft.update { current ->
            if (current == null) return@update null
            val closedSegments = if (!recording) {
                current.trackSegments.map { seg ->
                    if (seg.endedAt == null) seg.copy(endedAt = nowTime) else seg
                }
            } else {
                current.trackSegments
            }
            current.copy(
                isRecordingGps = recording,
                trackSegments = closedSegments,
                activeNavigatingStopId = if (!recording) null else current.activeNavigatingStopId,
                isAutoResumeStandby = if (!recording) false else current.isAutoResumeStandby,
                arrivedAnchorStopId = if (!recording) null else current.arrivedAnchorStopId,
                arrivedAnchorLat = if (!recording) null else current.arrivedAnchorLat,
                arrivedAnchorLon = if (!recording) null else current.arrivedAnchorLon,
                routeStartedAt = current.routeStartedAt ?: if (recording) nowTime else null
            )
        }
        scheduleActiveDraftPersist()
    }

    fun appendGpsBreadcrumb(crumb: GpsBreadcrumb) {
        val nowTime = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        _activeDraft.update { current ->
            if (current == null) return@update null

            val activeStopId = current.activeNavigatingStopId
            val openSegmentIndex = when {
                activeStopId != null -> current.trackSegments.indexOfLast { it.stopId == activeStopId && it.endedAt == null }
                else -> current.trackSegments.indexOfLast { it.endedAt == null }
            }

            val updatedSegments = if (openSegmentIndex >= 0) {
                current.trackSegments.mapIndexed { idx, seg ->
                    if (idx == openSegmentIndex) {
                        seg.copy(breadcrumbs = seg.breadcrumbs + crumb)
                    } else seg
                }
            } else {
                val label = activeStopId?.let { id ->
                    current.stops.find { it.id == id }?.name
                } ?: "Route Leg #${current.trackSegments.size + 1}"
                current.trackSegments + GpsTrackSegment(
                    id = UUID.randomUUID().toString(),
                    stopId = activeStopId ?: "manual",
                    stopName = label,
                    segmentIndex = current.trackSegments.size + 1,
                    startedAt = nowTime,
                    breadcrumbs = listOf(crumb)
                )
            }

            val liveCombinedTrack = RoutingService.combineTrackSegments(
                segments = updatedSegments,
                fallbackBreadcrumbs = current.actualTrack + crumb
            )

            current.copy(
                speedLimitMph = crumb.speedLimitMph,
                trackSegments = updatedSegments,
                actualTrack = liveCombinedTrack
            )
        }
        scheduleActiveDraftPersist(throttledForGps = true)
    }

    fun updateBreadcrumbRoadLimit(
        breadcrumbId: String,
        speedLimitMph: Float,
        roadName: String?,
        source: String
    ) {
        _activeDraft.update { current ->
            if (current == null) return@update null
            val targetCrumb = current.actualTrack.find { it.id == breadcrumbId }
                ?: current.trackSegments.asSequence().flatMap { it.breadcrumbs.asSequence() }.find { it.id == breadcrumbId }
            val targetCoord = targetCrumb?.let { Coordinate(it.latitude, it.longitude) }

            fun shouldUpdate(b: GpsBreadcrumb): Boolean {
                if (b.id == breadcrumbId) return true
                if (b.speedLimitSource == "OSM default" && targetCoord != null) {
                    val dist = RoutingService.haversineDistanceMeters(
                        targetCoord,
                        Coordinate(b.latitude, b.longitude)
                    )
                    return dist <= 45.0
                }
                return false
            }

            val updatedSegments = current.trackSegments.map { seg ->
                seg.copy(
                    breadcrumbs = seg.breadcrumbs.map { b ->
                        if (shouldUpdate(b)) {
                            b.copy(
                                speedLimitMph = speedLimitMph,
                                isSpeeding = b.speedMph > speedLimitMph,
                                roadName = roadName ?: b.roadName,
                                speedLimitSource = source
                            )
                        } else b
                    }
                )
            }
            val updatedTrack = current.actualTrack.map { b ->
                if (shouldUpdate(b)) {
                    b.copy(
                        speedLimitMph = speedLimitMph,
                        isSpeeding = b.speedMph > speedLimitMph,
                        roadName = roadName ?: b.roadName,
                        speedLimitSource = source
                    )
                } else b
            }
            current.copy(
                speedLimitMph = speedLimitMph,
                trackSegments = updatedSegments,
                actualTrack = updatedTrack
            )
        }
        scheduleActiveDraftPersist(throttledForGps = true)
    }

    fun saveActiveDraftToHistory() {
        val current = _activeDraft.value ?: return
        val dateStr = SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()).format(Date())
        val finalTrack = if (current.trackSegments.isNotEmpty()) {
            RoutingService.combineTrackSegments(current.trackSegments, current.actualTrack)
        } else current.actualTrack

        val saved = SavedRoute(
            id = UUID.randomUUID().toString(),
            name = current.name,
            sourceName = current.sourceName,
            createdAt = current.createdAt,
            savedAt = dateStr,
            stops = current.stops,
            startStop = current.startStop,
            endStop = current.endStop,
            path = current.path,
            routeSteps = current.routeSteps,
            trafficSegments = current.trafficSegments,
            trafficSummary = current.trafficSummary,
            openTrafficReport = current.openTrafficReport,
            routingMode = current.routingMode,
            distanceMeters = current.distanceMeters,
            durationSeconds = current.durationSeconds,
            departureStartTime = current.departureStartTime,
            trackSegments = current.trackSegments,
            isTrackCombined = current.isTrackCombined || (current.stops.isNotEmpty() && current.stops.all { it.delivered }),
            actualTrack = finalTrack,
            routeStartedAt = current.routeStartedAt,
            speedLimitMph = current.speedLimitMph,
            restStopCount = current.restStopCount,
            waitStops = current.waitStops
        )
        _savedRoutes.update { listOf(saved) + it }
        scheduleSavedRoutesPersist()
    }

    fun loadSavedRouteIntoDraft(saved: SavedRoute) {
        val fastestIds = saved.stops.map { it.id }
        val path = saved.path.ifEmpty {
            buildRouteCoordinates(saved.startStop, saved.stops, saved.endStop)
        }
        val shortestDist = RoutingService.calculatePathDistanceMeters(
            buildRouteCoordinates(
                saved.startStop,
                RoutingService.optimizeShortestTour(saved.stops, saved.startStop, saved.endStop),
                saved.endStop
            )
        )
        val originalDist = RoutingService.calculatePathDistanceMeters(
            buildRouteCoordinates(
                saved.startStop,
                RoutingService.sortOriginalDropOrder(saved.stops),
                saved.endStop
            )
        )
        val restoredWaitStops = saved.waitStops.ifEmpty {
            RoutingService.generateQuietWaitStops(saved.stops, saved.restStopCount)
        }

        _activeDraft.value = RouteDraft(
            id = saved.id,
            name = saved.name,
            sourceName = saved.sourceName,
            createdAt = saved.createdAt,
            stops = saved.stops,
            baseFastestOrderIds = fastestIds,
            startStop = saved.startStop,
            endStop = saved.endStop,
            path = path,
            routeSteps = saved.routeSteps,
            trafficSegments = saved.trafficSegments,
            trafficSummary = saved.trafficSummary,
            openTrafficReport = saved.openTrafficReport,
            routingMode = saved.routingMode,
            distanceMeters = saved.distanceMeters,
            durationSeconds = saved.durationSeconds,
            baseDurationSeconds = saved.durationSeconds,
            departureStartTime = saved.departureStartTime,
            wasDepartureAutoExtracted = true,
            restStopCount = saved.restStopCount,
            waitStops = restoredWaitStops,
            alternativeRoutes = listOf(
                AlternativeRouteOption("fastest", "Fastest Flow", "Fastest", "Optimized by travel time", saved.distanceMeters, saved.durationSeconds),
                AlternativeRouteOption("shortest", "Shortest Miles", "Shortest", "Minimizes road odometer", shortestDist, shortestDist / 390.0 * 60.0),
                AlternativeRouteOption("original", "Original Route", "Original", "Follows original drop number order", originalDist, originalDist / 416.0 * 60.0)
            ),
            selectedAlternativeId = "fastest",
            trackSegments = saved.trackSegments,
            isTrackCombined = saved.isTrackCombined,
            actualTrack = saved.actualTrack,
            routeStartedAt = saved.routeStartedAt,
            speedLimitMph = saved.speedLimitMph
        )
        scheduleActiveDraftPersist()
    }

    fun deleteSavedRoute(id: String) {
        _savedRoutes.update { it.filter { r -> r.id != id } }
        scheduleSavedRoutesPersist()
    }

    fun updatePreferences(prefs: MapPreferences) {
        val sanitized = prefs.copy(
            gpsIntervalSeconds = prefs.gpsIntervalSeconds.coerceIn(1, 5),
            defaultRestStopCount = prefs.defaultRestStopCount.coerceIn(0, 4)
        )
        _preferences.value = sanitized
        sharedPrefs?.edit()
            ?.putString("default_nav_app", sanitized.defaultNavApp)
            ?.putFloat("default_dwell_minutes", sanitized.defaultDwellMinutes.toFloat())
            ?.putInt("default_rest_stop_count", sanitized.defaultRestStopCount)
            ?.putBoolean("audio_alerts_enabled", sanitized.audioAlertsEnabled)
            ?.putBoolean("use_kmh", sanitized.useKmh)
            ?.putInt("gps_interval_seconds", sanitized.gpsIntervalSeconds)
            ?.putBoolean("battery_saver_enabled", sanitized.batterySaverEnabled)
            ?.putString("app_theme", sanitized.appTheme.name)
            ?.apply()
    }
}
