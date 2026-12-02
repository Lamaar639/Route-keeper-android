package com.example.routekeeper.data.service

import android.util.Log
import com.example.routekeeper.data.model.Coordinate
import com.example.routekeeper.data.model.DeliveryStop
import com.example.routekeeper.data.model.GoogleMapsGroundedPlace
import com.example.routekeeper.data.model.GoogleMapsTrafficReport
import com.example.routekeeper.data.model.RouteStep
import com.example.routekeeper.data.model.TrafficLevel
import com.example.routekeeper.data.model.TrafficRouteSegment
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.LatLng
import com.google.firebase.ai.type.Tool
import com.google.firebase.ai.type.ToolConfig
import com.google.firebase.ai.type.retrievalConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

sealed interface MapsTrafficResult {
    data class Success(val report: GoogleMapsTrafficReport) : MapsTrafficResult
    data class Error(val message: String) : MapsTrafficResult
}

object GoogleMapsTrafficService {
    private const val TAG = "GoogleMapsTraffic"
    private const val MODEL_NAME = "gemini-4-hydrogen"

    // Lazily evaluate Firebase.ai only when live Maps Grounding inference is requested.
    private val ai by lazy { Firebase.ai }

    suspend fun analyzeRouteCorridor(
        stops: List<DeliveryStop>,
        routeSteps: List<RouteStep>,
        departureTime: String,
        routeModeLabel: String
    ): MapsTrafficResult {
        val located = stops.filter { it.latitude != null && it.longitude != null }
        if (located.isEmpty()) {
            return MapsTrafficResult.Error("No pinned stop coordinates available for Google Maps traffic check.")
        }

        val midLat = located.map { it.latitude!! }.average()
        val midLon = located.map { it.longitude!! }.average()

        val prompt = buildTrafficPrompt(
            locatedStops = located,
            routeSteps = routeSteps,
            departureTime = departureTime,
            routeModeLabel = routeModeLabel
        )

        return try {
            val response = withTimeout(45_000L) {
                val model = ai.generativeModel(
                    modelName = MODEL_NAME,
                    tools = listOf(Tool.googleMaps()),
                    toolConfig = ToolConfig(
                        retrievalConfig = retrievalConfig {
                            latLng = LatLng(latitude = midLat, longitude = midLon)
                            languageCode = "en-US"
                        }
                    )
                )
                model.generateContent(prompt)
            }

            val rawText = response.text
            if (rawText.isNullOrBlank()) {
                return MapsTrafficResult.Error("Google Maps traffic check returned an empty response.")
            }

            val places = mutableListOf<GoogleMapsGroundedPlace>()
            val seenTitles = mutableSetOf<String>()
            response.candidates.firstOrNull()?.groundingMetadata?.groundingChunks?.forEach { chunk ->
                chunk.maps?.let { mapsChunk ->
                    val title = mapsChunk.title?.trim().orEmpty()
                    if (title.isNotEmpty() && seenTitles.add(title)) {
                        places.add(
                            GoogleMapsGroundedPlace(
                                title = title,
                                uri = mapsChunk.uri,
                                placeId = mapsChunk.placeId
                            )
                        )
                    }
                }
            }

            val parsed = parseTrafficReportText(
                rawText = rawText,
                groundedPlaces = places,
                routeModeLabel = routeModeLabel
            )
            MapsTrafficResult.Success(parsed)
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Google Maps traffic request timed out", e)
            MapsTrafficResult.Error("Live Google Maps traffic lookup timed out. Tap Retry to check again.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Google Maps traffic request failed", e)
            MapsTrafficResult.Error(
                e.localizedMessage ?: "Failed to query live Google Maps traffic."
            )
        }
    }

    internal fun buildTrafficPrompt(
        locatedStops: List<DeliveryStop>,
        routeSteps: List<RouteStep>,
        departureTime: String,
        routeModeLabel: String
    ): String {
        val stopLines = locatedStops.take(12).mapIndexed { idx, s ->
            val latStr = "%.4f".format(Locale.US, s.latitude!!)
            val lonStr = "%.4f".format(Locale.US, s.longitude!!)
            "${idx + 1}. ${s.address} ($latStr, $lonStr)"
        }.joinToString("\n")

        val corridorRoads = routeSteps.mapNotNull { it.name?.trim() }
            .filter { it.isNotBlank() && it != "Local road" }
            .distinct()
            .take(14)
            .joinToString(", ")

        val nowLabel = SimpleDateFormat("EEEE dd MMM yyyy HH:mm", Locale.US).format(Date())

        return """
            You are a live delivery dispatch traffic analyst using Google Maps data.
            Analyze current and expected live traffic conditions, active roadworks, lane closures, nearby public events (concerts, stadium games, markets, parades), accidents, or disruptions for this suggested delivery route:
            - Current date/time: $nowLabel
            - Planned route mode: $routeModeLabel
            - Departure time: $departureTime
            - Key roads along route: ${corridorRoads.ifBlank { "Local delivery streets" }}
            - Stops corridor:
            $stopLines

            Respond using ONLY the exact labeled lines below (no markdown formatting or extra commentary):
            TRAFFIC_LEVEL: CLEAR | MODERATE | BUSY | SEVERE
            DELAY_MINUTES: <integer estimate of total added traffic/roadworks/event delay in minutes, 0-120>
            TRAFFIC_SUMMARY: <1-2 clear sentences describing current traffic flow along the suggested route>
            ROADWORKS: <concise details of roadworks, utility works, or road closures along or near these roads, or None reported>
            EVENTS_INCIDENTS: <concise details of local events, incidents, or weather congestion nearby, or None reported>
            AFFECTED_ROADS: <comma-separated road names with delays or roadworks, or None>
            DRIVER_ADVICE: <1 actionable sentence for the driver>
        """.trimIndent()
    }

    internal fun parseTrafficReportText(
        rawText: String,
        groundedPlaces: List<GoogleMapsGroundedPlace>,
        routeModeLabel: String,
        updatedAtLabel: String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
    ): GoogleMapsTrafficReport {
        val fields = mutableMapOf<String, String>()
        var currentKey: String? = null

        val knownKeys = listOf(
            "TRAFFIC_LEVEL",
            "DELAY_MINUTES",
            "TRAFFIC_SUMMARY",
            "ROADWORKS",
            "EVENTS_INCIDENTS",
            "AFFECTED_ROADS",
            "DRIVER_ADVICE"
        )

        rawText.lines().forEach { rawLine ->
            val line = rawLine.trim().removePrefix("- ").removePrefix("* ").replace("**", "")
            val matchedKey = knownKeys.firstOrNull { k ->
                line.startsWith("$k:", ignoreCase = true)
            }
            if (matchedKey != null) {
                currentKey = matchedKey
                val value = line.substringAfter(":").trim()
                fields[matchedKey] = value
            } else if (currentKey != null && line.isNotBlank()) {
                fields[currentKey!!] = (fields[currentKey!!].orEmpty() + " " + line).trim()
            }
        }

        val levelStr = fields["TRAFFIC_LEVEL"]?.uppercase(Locale.US).orEmpty()
        val overallLevel = when {
            levelStr.contains("SEVERE") || levelStr.contains("HEAVY") || levelStr.contains("VERY BUSY") -> TrafficLevel.SEVERE
            levelStr.contains("BUSY") || levelStr.contains("HIGH") -> TrafficLevel.BUSY
            levelStr.contains("CLEAR") || levelStr.contains("LIGHT") -> TrafficLevel.CLEAR
            levelStr.contains("MODERATE") -> TrafficLevel.MODERATE
            else -> {
                val lower = rawText.lowercase(Locale.US)
                when {
                    lower.contains("severe") || lower.contains("standstill") || lower.contains("closed") -> TrafficLevel.SEVERE
                    lower.contains("heavy") || lower.contains("busy") || lower.contains("congestion") -> TrafficLevel.BUSY
                    lower.contains("clear") || lower.contains("free-flow") || lower.contains("smooth") -> TrafficLevel.CLEAR
                    else -> TrafficLevel.MODERATE
                }
            }
        }

        val delayRaw = fields["DELAY_MINUTES"].orEmpty()
        val estimatedDelayMinutes = Regex("""\d+""").find(delayRaw)?.value?.toIntOrNull()?.coerceIn(0, 180)
            ?: when (overallLevel) {
                TrafficLevel.CLEAR -> 0
                TrafficLevel.MODERATE -> 6
                TrafficLevel.BUSY -> 14
                TrafficLevel.SEVERE -> 25
            }

        val affectedRoads = fields["AFFECTED_ROADS"]
            ?.split(",")
            ?.map { it.trim() }
            ?.filter { it.isNotBlank() && !it.equals("none", ignoreCase = true) && !it.equals("n/a", ignoreCase = true) }
            ?: emptyList()

        val fallbackSummary = rawText.lineSequence()
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .take(2)
            .joinToString(" ")
            .take(220)

        return GoogleMapsTrafficReport(
            overallLevel = overallLevel,
            estimatedDelayMinutes = estimatedDelayMinutes,
            trafficSummary = fields["TRAFFIC_SUMMARY"]?.ifBlank { null } ?: fallbackSummary,
            roadworksSummary = fields["ROADWORKS"]?.ifBlank { null } ?: "None reported",
            eventsIncidentsSummary = fields["EVENTS_INCIDENTS"]?.ifBlank { null } ?: "None reported",
            delayAdvice = fields["DRIVER_ADVICE"]?.ifBlank { null } ?: "",
            affectedRoads = affectedRoads,
            groundedPlaces = groundedPlaces,
            updatedAtLabel = updatedAtLabel,
            routeModeLabel = routeModeLabel
        )
    }

    /**
     * Merges live Google Maps corridor delays, roadworks, and event flags into the route's
     * segment-level traffic profile and RouteStep severity list.
     */
    fun applyGoogleMapsReportToTraffic(
        segments: List<TrafficRouteSegment>,
        steps: List<RouteStep>,
        report: GoogleMapsTrafficReport
    ): Pair<List<TrafficRouteSegment>, List<RouteStep>> {
        val affectedLower = report.affectedRoads.map { it.lowercase(Locale.US) }.filter { it.length >= 3 }

        val updatedSegments = segments.map { seg ->
            val roadLower = seg.roadName?.lowercase(Locale.US).orEmpty()
            val matchesAffectedRoad = affectedLower.any { aff ->
                roadLower.contains(aff) || aff.contains(roadLower)
            }
            val targetLevel = when {
                matchesAffectedRoad -> maxOf(seg.trafficLevel, maxOf(report.overallLevel, TrafficLevel.BUSY))
                report.overallLevel >= TrafficLevel.BUSY && seg.trafficLevel == TrafficLevel.CLEAR -> TrafficLevel.MODERATE
                else -> maxOf(seg.trafficLevel, if (report.estimatedDelayMinutes >= 15) TrafficLevel.MODERATE else seg.trafficLevel)
            }
            val speedFactor = when (targetLevel) {
                TrafficLevel.CLEAR -> 1.0f
                TrafficLevel.MODERATE -> 0.80f
                TrafficLevel.BUSY -> 0.56f
                TrafficLevel.SEVERE -> 0.34f
            }
            seg.copy(
                trafficLevel = targetLevel,
                expectedSpeedMph = minOf(seg.expectedSpeedMph, (seg.freeFlowSpeedMph * speedFactor).coerceAtLeast(4f)),
                source = "Google Maps + OSRM"
            )
        }

        val updatedSteps = steps.map { step ->
            val stepRoadLower = step.name?.lowercase(Locale.US).orEmpty()
            val matchesAffectedRoad = affectedLower.any { aff ->
                stepRoadLower.contains(aff) || aff.contains(stepRoadLower)
            }
            val targetLevel = if (matchesAffectedRoad) {
                maxOf(step.trafficLevel, maxOf(report.overallLevel, TrafficLevel.BUSY))
            } else {
                step.trafficLevel
            }
            step.copy(trafficLevel = targetLevel)
        }

        return updatedSegments to updatedSteps
    }
}
