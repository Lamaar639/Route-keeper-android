package com.example.routekeeper.data.service

import com.example.routekeeper.data.model.Coordinate
import com.example.routekeeper.data.model.DeliveryStop
import com.example.routekeeper.data.model.OpenTrafficReport
import com.example.routekeeper.data.model.OsmCorridorFeature
import com.example.routekeeper.data.model.RouteStep
import com.example.routekeeper.data.model.TrafficLevel
import com.example.routekeeper.data.model.TrafficRouteSegment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal data class OsmCorridorScan(
    val roadworksFeatures: List<OsmCorridorFeature> = emptyList(),
    val signalCount: Int = 0,
    val barrierCount: Int = 0,
    val liveOsmQueried: Boolean = false
)

/**
 * Open-source, API-keyless traffic & roadworks analyzer powered by OpenStreetMap (Overpass API)
 * combined with OSRM road speed segments and recorded driver GPS history.
 * Requires zero sign-in or proprietary keys and always provides a valid summary without error banners.
 */
object OpenTrafficService {

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    private val OVERPASS_ENDPOINTS = listOf(
        "https://overpass-api.de/api/interpreter",
        "https://overpass.kumi.systems/api/interpreter"
    )

    suspend fun analyzeRouteCorridor(
        stops: List<DeliveryStop>,
        trafficSegments: List<TrafficRouteSegment>,
        routeSteps: List<RouteStep>,
        departureTime: String,
        routeModeLabel: String
    ): OpenTrafficReport = withContext(Dispatchers.IO) {
        val located = stops.filter { it.latitude != null && it.longitude != null }
        val osmScan = if (located.isNotEmpty()) {
            queryOsmCorridorRoadworks(located)
        } else {
            OsmCorridorScan()
        }

        buildTrafficReport(
            stops = stops,
            trafficSegments = trafficSegments,
            routeSteps = routeSteps,
            osmScan = osmScan,
            departureTime = departureTime,
            routeModeLabel = routeModeLabel
        )
    }

    internal fun buildOverpassCorridorQuery(locatedStops: List<DeliveryStop>): String {
        val lats = locatedStops.mapNotNull { it.latitude }
        val lons = locatedStops.mapNotNull { it.longitude }
        val minLat = (lats.minOrNull() ?: 0.0) - 0.008
        val maxLat = (lats.maxOrNull() ?: 0.0) + 0.008
        val minLon = (lons.minOrNull() ?: 0.0) - 0.010
        val maxLon = (lons.maxOrNull() ?: 0.0) + 0.010

        val latSpan = maxLat - minLat
        val lonSpan = maxLon - minLon

        return if (latSpan <= 0.45 && lonSpan <= 0.45) {
            val bbox = String.format(Locale.US, "%.5f,%.5f,%.5f,%.5f", minLat, minLon, maxLat, maxLon)
            "[out:json][timeout:4];(" +
                "way[\"highway\"=\"construction\"]($bbox);" +
                "node[\"highway\"=\"construction\"]($bbox);" +
                "way[\"construction\"][\"highway\"]($bbox);" +
                "node[\"traffic_sign\"=\"road_works\"]($bbox);" +
                "node[\"highway\"=\"traffic_signals\"]($bbox);" +
                ");out tags 80;"
        } else {
            val sampled = if (locatedStops.size <= 8) {
                locatedStops
            } else {
                val step = max(1, locatedStops.size / 8)
                locatedStops.filterIndexed { idx, _ -> idx % step == 0 }.take(8)
            }
            val unionClauses = sampled.joinToString("") { st ->
                val lat = String.format(Locale.US, "%.5f", st.latitude!!)
                val lon = String.format(Locale.US, "%.5f", st.longitude!!)
                "way(around:550,$lat,$lon)[\"highway\"=\"construction\"];" +
                    "node(around:550,$lat,$lon)[\"highway\"=\"construction\"];" +
                    "way(around:550,$lat,$lon)[\"construction\"][\"highway\"];" +
                    "node(around:400,$lat,$lon)[\"highway\"=\"traffic_signals\"];"
            }
            "[out:json][timeout:4];($unionClauses);out tags 80;"
        }
    }

    private fun queryOsmCorridorRoadworks(locatedStops: List<DeliveryStop>): OsmCorridorScan {
        val query = buildOverpassCorridorQuery(locatedStops)
        val formBody = "data=${URLEncoder.encode(query, "UTF-8")}"
            .toRequestBody("application/x-www-form-urlencoded".toMediaType())

        for (endpoint in OVERPASS_ENDPOINTS) {
            try {
                val request = Request.Builder()
                    .url(endpoint)
                    .post(formBody)
                    .header("User-Agent", "RouteKeeper-Android/1.0")
                    .header("Accept", "application/json")
                    .build()

                val parsed = httpClient.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        val body = response.body?.string()
                        if (!body.isNullOrBlank()) parseOverpassCorridorResponse(body) else null
                    } else {
                        null
                    }
                }
                if (parsed != null) return parsed
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                // Silent fallback to next mirror or local OSRM/GPS model
            }
        }
        return OsmCorridorScan(liveOsmQueried = false)
    }

    internal fun parseOverpassCorridorResponse(jsonBody: String): OsmCorridorScan? {
        val root = try {
            JSONObject(jsonBody)
        } catch (_: Exception) {
            return null
        }
        val elements = root.optJSONArray("elements") ?: return null

        val features = mutableListOf<OsmCorridorFeature>()
        val seenTitles = mutableSetOf<String>()
        var signalCount = 0
        var barrierCount = 0

        for (i in 0 until elements.length()) {
            val el = elements.optJSONObject(i) ?: continue
            val tags = el.optJSONObject("tags") ?: continue
            val highway = tags.optString("highway", "").lowercase(Locale.US).trim()
            val construction = tags.optString("construction", "").lowercase(Locale.US).trim()
            val trafficSign = tags.optString("traffic_sign", "").lowercase(Locale.US).trim()
            val barrier = tags.optString("barrier", "").lowercase(Locale.US).trim()
            val roadName = tags.optString("name", "")
                .ifBlank { tags.optString("ref", "") }
                .ifBlank { tags.optString("addr:street", "") }
                .trim()
                .takeIf { it.isNotBlank() }

            when {
                highway == "construction" || construction.isNotBlank() || trafficSign == "road_works" -> {
                    val label = roadName?.let { "$it (OSM Roadworks)" }
                        ?: construction.takeIf { it.isNotBlank() }
                            ?.let { "${it.replace('_', ' ').replaceFirstChar { c -> c.uppercase() }} works" }
                        ?: "Tagged OSM Roadworks"
                    if (seenTitles.add(label.lowercase(Locale.US))) {
                        features.add(
                            OsmCorridorFeature(
                                title = label,
                                kind = "Roadworks",
                                roadName = roadName
                            )
                        )
                    }
                }

                highway == "traffic_signals" -> {
                    signalCount++
                }

                barrier.isNotBlank() -> {
                    barrierCount++
                }
            }
        }

        return OsmCorridorScan(
            roadworksFeatures = features.take(6),
            signalCount = signalCount,
            barrierCount = barrierCount,
            liveOsmQueried = true
        )
    }

    internal fun buildTrafficReport(
        stops: List<DeliveryStop>,
        trafficSegments: List<TrafficRouteSegment>,
        routeSteps: List<RouteStep>,
        osmScan: OsmCorridorScan,
        departureTime: String,
        routeModeLabel: String,
        updatedAtLabel: String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
    ): OpenTrafficReport {
        val totalSegs = trafficSegments.size
        val clearCount = trafficSegments.count { it.trafficLevel == TrafficLevel.CLEAR }
        val moderateCount = trafficSegments.count { it.trafficLevel == TrafficLevel.MODERATE }
        val busyCount = trafficSegments.count { it.trafficLevel == TrafficLevel.BUSY }
        val severeCount = trafficSegments.count { it.trafficLevel == TrafficLevel.SEVERE }

        val hasDriverGpsData = trafficSegments.any {
            it.source.contains("Driver GPS", ignoreCase = true)
        }

        val segmentDelayMinutesDouble = trafficSegments.sumOf { seg ->
            val meters = RoutingService.haversineDistanceMeters(
                Coordinate(seg.startLat, seg.startLon),
                Coordinate(seg.endLat, seg.endLon)
            )
            val miles = meters / 1609.344
            val freeFlow = seg.freeFlowSpeedMph.coerceAtLeast(10f)
            val expected = seg.expectedSpeedMph.coerceIn(4f, freeFlow)
            val extraMinutes = ((miles / expected) - (miles / freeFlow)) * 60.0
            max(0.0, extraMinutes)
        }

        val roadworkNames = osmScan.roadworksFeatures.mapNotNull { it.roadName }.distinct()
        val roadworkDelayMinutes = min(10, osmScan.roadworksFeatures.size * 2)
        val signalDelayMinutes = min(4, osmScan.signalCount / 5)

        val rawDelayMinutes = segmentDelayMinutesDouble.roundToInt() + roadworkDelayMinutes + signalDelayMinutes
        val estimatedDelayMinutes = if (totalSegs == 0) {
            val baseHour = departureTime.substringBefore(":").toIntOrNull() ?: 9
            val peakHeuristic = if (baseHour in 7..9 || baseHour in 16..18) 4 else 0
            peakHeuristic + roadworkDelayMinutes
        } else {
            rawDelayMinutes.coerceIn(0, 120)
        }

        val overallLevel = when {
            severeCount >= max(2, totalSegs / 6) || estimatedDelayMinutes >= 18 -> TrafficLevel.SEVERE
            busyCount + severeCount >= max(2, totalSegs / 4) || estimatedDelayMinutes >= 8 -> TrafficLevel.BUSY
            moderateCount + busyCount + severeCount > 0 || estimatedDelayMinutes >= 2 || osmScan.roadworksFeatures.isNotEmpty() -> TrafficLevel.MODERATE
            else -> TrafficLevel.CLEAR
        }

        val slowSegmentRoads = trafficSegments
            .filter { it.trafficLevel >= TrafficLevel.MODERATE }
            .mapNotNull { it.roadName?.trim() }
            .filter { it.isNotBlank() && !it.equals("Local road", ignoreCase = true) }

        val slowStepRoads = routeSteps
            .filter { it.trafficLevel >= TrafficLevel.MODERATE }
            .mapNotNull { it.name?.trim() }
            .filter { it.isNotBlank() && !it.equals("Local road", ignoreCase = true) }

        val affectedRoads = (roadworkNames + slowSegmentRoads + slowStepRoads)
            .distinct()
            .take(5)

        val roadworksSummary = when {
            roadworkNames.isNotEmpty() ->
                "${osmScan.roadworksFeatures.size} active OSM roadwork area(s) tagged near ${roadworkNames.take(3).joinToString(", ")}."
            osmScan.roadworksFeatures.isNotEmpty() ->
                "${osmScan.roadworksFeatures.size} OSM construction/roadwork zone(s) tagged along this corridor."
            osmScan.liveOsmQueried ->
                "No OSM roadworks tagged along this corridor."
            else ->
                "No OSM roadworks detected on local corridor data."
        }

        val bottlenecksSummary = when {
            osmScan.signalCount > 0 && (busyCount + severeCount) > 0 ->
                "${osmScan.signalCount} traffic signal junction(s) & ${busyCount + severeCount} busier road section(s) on corridor."
            osmScan.signalCount > 0 ->
                "${osmScan.signalCount} OpenStreetMap signalized junction(s) along route."
            (busyCount + severeCount) > 0 ->
                "${busyCount + severeCount} congested road segment(s) during the $departureTime window."
            else ->
                "Free-flowing urban & residential corridor."
        }

        val trafficSummary = when {
            totalSegs > 0 -> {
                val slowSegs = moderateCount + busyCount + severeCount
                if (slowSegs == 0) {
                    "Clear street flow across all $totalSegs routed road segments from $departureTime."
                } else {
                    "Free-flowing on $clearCount of $totalSegs segments; $slowSegs busier section(s) factored around $departureTime."
                }
            }
            stops.isNotEmpty() ->
                "Estimated open-source road flow for ${stops.size} stops departing $departureTime."
            else ->
                "Ready to analyze corridor flow once stops are pinned."
        }

        val delayAdvice = when {
            osmScan.roadworksFeatures.isNotEmpty() ->
                "Watch for tagged OpenStreetMap roadworks near ${affectedRoads.firstOrNull() ?: "your corridor"}."
            overallLevel == TrafficLevel.SEVERE ->
                "Expect heavier delays on main arteries; keep flexible drops buffered."
            overallLevel == TrafficLevel.BUSY ->
                "Allow +$estimatedDelayMinutes min cushion on busier high-street junctions."
            overallLevel == TrafficLevel.MODERATE ->
                "Smooth overall; minor slowdowns around junctions and peak slots."
            else ->
                "Corridor looks clear for timely doorstep arrivals."
        }

        val sourceLabel = buildString {
            if (hasDriverGpsData) append("Driver GPS + ")
            append(if (osmScan.liveOsmQueried) "OpenStreetMap + OSRM" else "OSRM + Street Profile")
        }

        return OpenTrafficReport(
            overallLevel = overallLevel,
            estimatedDelayMinutes = estimatedDelayMinutes,
            trafficSummary = trafficSummary,
            roadworksSummary = roadworksSummary,
            bottlenecksSummary = bottlenecksSummary,
            delayAdvice = delayAdvice,
            affectedRoads = affectedRoads,
            osmFeatures = osmScan.roadworksFeatures,
            sourceLabel = sourceLabel,
            updatedAtLabel = updatedAtLabel,
            routeModeLabel = routeModeLabel
        )
    }

    /**
     * Merges OpenStreetMap roadwork zones & slow corridor findings into road segments and maneuvers.
     */
    fun applyOpenReportToTraffic(
        segments: List<TrafficRouteSegment>,
        steps: List<RouteStep>,
        report: OpenTrafficReport
    ): Pair<List<TrafficRouteSegment>, List<RouteStep>> {
        val roadworkNamesLower = report.osmFeatures
            .mapNotNull { it.roadName?.lowercase(Locale.US) }
            .filter { it.length >= 3 }

        val updatedSegments = segments.map { seg ->
            val roadLower = seg.roadName?.lowercase(Locale.US).orEmpty()
            val matchesRoadwork = roadLower.isNotBlank() && roadworkNamesLower.any { rw ->
                roadLower.contains(rw) || rw.contains(roadLower)
            }
            val targetLevel = if (matchesRoadwork) {
                maxOf(seg.trafficLevel, TrafficLevel.BUSY)
            } else {
                seg.trafficLevel
            }
            val speedFactor = when (targetLevel) {
                TrafficLevel.CLEAR -> 1.0f
                TrafficLevel.MODERATE -> 0.82f
                TrafficLevel.BUSY -> 0.58f
                TrafficLevel.SEVERE -> 0.36f
            }
            val nextSource = if (seg.source.contains("Driver GPS", ignoreCase = true)) {
                seg.source
            } else {
                report.sourceLabel
            }
            seg.copy(
                trafficLevel = targetLevel,
                expectedSpeedMph = minOf(seg.expectedSpeedMph, (seg.freeFlowSpeedMph * speedFactor).coerceAtLeast(4f)),
                source = nextSource
            )
        }

        val updatedSteps = steps.map { step ->
            val stepRoadLower = step.name?.lowercase(Locale.US).orEmpty()
            val matchesRoadwork = stepRoadLower.isNotBlank() && roadworkNamesLower.any { rw ->
                stepRoadLower.contains(rw) || rw.contains(stepRoadLower)
            }
            if (matchesRoadwork) {
                step.copy(trafficLevel = maxOf(step.trafficLevel, TrafficLevel.BUSY))
            } else {
                step
            }
        }

        return updatedSegments to updatedSteps
    }
}
