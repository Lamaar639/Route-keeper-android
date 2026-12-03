package com.example.routekeeper.data.service

import android.content.Context
import com.example.routekeeper.data.model.Coordinate
import com.example.routekeeper.data.model.DeliveryStop
import com.example.routekeeper.data.model.GpsBreadcrumb
import com.example.routekeeper.data.model.QuietWaitStop
import com.example.routekeeper.data.model.RouteStep
import com.example.routekeeper.data.model.RoutingMode
import com.example.routekeeper.data.model.TrafficLevel
import com.example.routekeeper.data.model.TrafficRouteSegment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class RoadNavigationResult(
    val path: List<Coordinate>,
    val steps: List<RouteStep>,
    val trafficSegments: List<TrafficRouteSegment>,
    val distanceMeters: Double,
    val durationSeconds: Double,
    val routingMode: RoutingMode,
    val trafficSummary: String
)

object RoutingService {

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    fun haversineDistanceMeters(c1: Coordinate, c2: Coordinate): Double {
        val r = 6371000.0 // Earth radius in meters
        val dLat = Math.toRadians(c2.latitude - c1.latitude)
        val dLon = Math.toRadians(c2.longitude - c1.longitude)
        val a = sin(dLat / 2) * sin(dLat / 2) +
                cos(Math.toRadians(c1.latitude)) * cos(Math.toRadians(c2.latitude)) *
                sin(dLon / 2) * sin(dLon / 2)
        val c = 2 * atan2(sqrt(a), sqrt(1 - a))
        return r * c
    }

    fun calculatePathDistanceMeters(path: List<Coordinate>): Double {
        var total = 0.0
        for (i in 0 until path.size - 1) {
            total += haversineDistanceMeters(path[i], path[i + 1])
        }
        return total
    }

    fun formatDistance(meters: Double): String {
        if (meters <= 0.0) return "0.0 mi"
        val miles = meters * 0.000621371
        val km = meters / 1000.0
        return if (miles < 0.1) {
            "${meters.roundToInt()} m"
        } else {
            "%.1f mi (%.1f km)".format(miles, km)
        }
    }

    fun formatDuration(seconds: Double): String {
        if (seconds <= 0.0) return "0 min"
        val minutes = (seconds / 60.0).roundToInt()
        if (minutes < 60) {
            return "$minutes min${if (minutes == 1) "" else "s"}"
        }
        val hours = minutes / 60
        val remainingMins = minutes % 60
        return "$hours hr${if (hours == 1) "" else "s"}${if (remainingMins > 0) " $remainingMins min" else ""}"
    }

    suspend fun geocodeStop(
        stop: DeliveryStop,
        context: Context? = null
    ): DeliveryStop = GeocodingService.geocodeStop(stop = stop, context = context)

    suspend fun geocodeStopsWithConsensus(
        stops: List<DeliveryStop>,
        context: Context? = null,
        onProgress: (String) -> Unit = {}
    ): List<DeliveryStop> = GeocodingService.geocodeStopsWithConsensus(
        stops = stops,
        context = context,
        onProgress = onProgress
    )

    suspend fun geocodeStopsStreaming(
        stops: List<DeliveryStop>,
        context: Context? = null,
        onStopUpdated: suspend (index: Int, stop: DeliveryStop, statusMessage: String) -> Unit
    ): List<DeliveryStop> = GeocodingService.geocodeStopsStreaming(
        stops = stops,
        context = context,
        onStopUpdated = onStopUpdated
    )

    suspend fun reverseGeocode(
        lat: Double,
        lon: Double,
        context: Context? = null
    ): String = GeocodingService.reverseGeocode(lat = lat, lon = lon, context = context)

    private fun parseClockMinutes(clock: String): Int? {
        val parts = clock.trim().split(":")
        val h = parts.getOrNull(0)?.toIntOrNull() ?: return null
        val m = parts.getOrNull(1)?.toIntOrNull() ?: 0
        if (h !in 0..23 || m !in 0..59) return null
        return h * 60 + m
    }

    // Solve optimal sequence respecting customer booked time windows + travel distance + optional start/end depot
    fun optimizeTour(
        stops: List<DeliveryStop>,
        departureStartTime: String = "09:00",
        defaultDwellMinutes: Double = 6.5,
        startStop: DeliveryStop? = null,
        endStop: DeliveryStop? = null
    ): List<DeliveryStop> {
        val validStops = stops.filter { it.latitude != null && it.longitude != null }
        val invalidStops = stops.filter { it.latitude == null || it.longitude == null }
        if (validStops.size <= 1) return stops

        val hasAnyTimeWindows = validStops.any { it.timeWindow != null }
        if (!hasAnyTimeWindows) {
            // Greedy Nearest Neighbor + 2-opt when no time windows exist
            val unvisited = validStops.toMutableList()
            val tour = mutableListOf<DeliveryStop>()
            
            val startCoord = if (startStop?.latitude != null && startStop.longitude != null) {
                Coordinate(startStop.latitude, startStop.longitude)
            } else null
            val endCoord = if (endStop?.latitude != null && endStop.longitude != null) {
                Coordinate(endStop.latitude, endStop.longitude)
            } else null

            var current = if (startCoord != null) {
                var bestFirstIdx = 0
                var bestFirstDist = Double.MAX_VALUE
                for (i in unvisited.indices) {
                    val d = haversineDistanceMeters(startCoord, Coordinate(unvisited[i].latitude!!, unvisited[i].longitude!!))
                    if (d < bestFirstDist) {
                        bestFirstDist = d
                        bestFirstIdx = i
                    }
                }
                unvisited.removeAt(bestFirstIdx)
            } else {
                unvisited.removeAt(0)
            }
            tour.add(current)

            while (unvisited.isNotEmpty()) {
                val currentCoord = Coordinate(current.latitude!!, current.longitude!!)
                var bestIdx = 0
                var bestDist = Double.MAX_VALUE
                for (i in unvisited.indices) {
                    val candidateCoord = Coordinate(unvisited[i].latitude!!, unvisited[i].longitude!!)
                    val d = haversineDistanceMeters(currentCoord, candidateCoord)
                    if (d < bestDist) {
                        bestDist = d
                        bestIdx = i
                    }
                }
                current = unvisited.removeAt(bestIdx)
                tour.add(current)
            }

            var improved = true
            var iterations = 0
            while (improved && iterations < 50 && tour.size >= 2) {
                improved = false
                iterations++
                for (i in 0 until tour.size - 1) {
                    for (j in i + 1 until tour.size) {
                        val prevCoord = if (i == 0) startCoord else Coordinate(tour[i - 1].latitude!!, tour[i - 1].longitude!!)
                        val nextCoord = if (j == tour.lastIndex) endCoord else Coordinate(tour[j + 1].latitude!!, tour[j + 1].longitude!!)
                        if (prevCoord == null && nextCoord == null) continue

                        val pI = Coordinate(tour[i].latitude!!, tour[i].longitude!!)
                        val pJ = Coordinate(tour[j].latitude!!, tour[j].longitude!!)

                        val curDist = (if (prevCoord != null) haversineDistanceMeters(prevCoord, pI) else 0.0) +
                            (if (nextCoord != null) haversineDistanceMeters(pJ, nextCoord) else 0.0)
                        val newDist = (if (prevCoord != null) haversineDistanceMeters(prevCoord, pJ) else 0.0) +
                            (if (nextCoord != null) haversineDistanceMeters(pI, nextCoord) else 0.0)

                        if (newDist < curDist - 1.0) {
                            var left = i
                            var right = j
                            while (left < right) {
                                val temp = tour[left]
                                tour[left] = tour[right]
                                tour[right] = temp
                                left++
                                right--
                            }
                            improved = true
                        }
                    }
                }
            }
            return tour + invalidStops
        }

        // Time-Window-Constrained Nearest Neighbor so stops align with their booked slots
        val startMin = (parseClockMinutes(departureStartTime) ?: (9 * 60)).toDouble()
        var simMinutes = startMin
        var current: DeliveryStop? = null
        val unvisited = validStops.toMutableList()
        val tour = mutableListOf<DeliveryStop>()
        val startCoord = if (startStop?.latitude != null && startStop.longitude != null) {
            Coordinate(startStop.latitude, startStop.longitude)
        } else null

        while (unvisited.isNotEmpty()) {
            var bestIdx = 0
            var bestScore = Double.MAX_VALUE
            var bestFinishMinutes = simMinutes

            for (i in unvisited.indices) {
                val cand = unvisited[i]
                val distMeters = if (current == null) {
                    if (startCoord != null) {
                        haversineDistanceMeters(startCoord, Coordinate(cand.latitude!!, cand.longitude!!))
                    } else 0.0
                } else {
                    haversineDistanceMeters(
                        Coordinate(current.latitude!!, current.longitude!!),
                        Coordinate(cand.latitude!!, cand.longitude!!)
                    )
                }
                val travelMins = if (current == null && startCoord == null) 0.0 else (distMeters / 416.0).coerceAtLeast(3.0)
                val rawArrival = simMinutes + travelMins
                val candDwell = cand.serviceTimeMinutes.takeIf { it > 0 } ?: defaultDwellMinutes

                val wStart = cand.timeWindow?.let { parseClockMinutes(it.startTime)?.toDouble() }
                val wEnd = cand.timeWindow?.let { parseClockMinutes(it.endTime)?.toDouble() }

                val serviceStart = if (wStart != null && rawArrival < wStart) wStart else rawArrival
                val waitMins = if (wStart != null && rawArrival < wStart) (wStart - rawArrival) else 0.0
                val lateMins = if (wEnd != null && serviceStart > wEnd) (serviceStart - wEnd) else 0.0
                val finishTime = serviceStart + candDwell

                // Penalize visiting a later-opening stop before an earlier-closing stop
                var earlyJumpPenalty = 0.0
                var causedLatePenalty = 0.0
                for (j in unvisited.indices) {
                    if (j == i) continue
                    val other = unvisited[j]
                    val otherStart = other.timeWindow?.let { parseClockMinutes(it.startTime)?.toDouble() } ?: continue
                    val otherEnd = other.timeWindow.let { parseClockMinutes(it.endTime)?.toDouble() } ?: continue
                    if (wStart != null && otherEnd < wStart) {
                        earlyJumpPenalty += 10_000_000.0
                    } else if (wStart == null && otherStart <= rawArrival + 15.0) {
                        // Prefer already-open timed windows before flexible untimed stops
                        earlyJumpPenalty += 5_000.0
                    }
                    val otherTravel = (haversineDistanceMeters(
                        Coordinate(cand.latitude!!, cand.longitude!!),
                        Coordinate(other.latitude!!, other.longitude!!)
                    ) / 416.0).coerceAtLeast(3.0)
                    val estOtherArr = finishTime + otherTravel
                    if (estOtherArr > otherEnd) {
                        causedLatePenalty += 200_000.0 + (estOtherArr - otherEnd) * 10_000.0
                    }
                }

                val score = distMeters +
                    (waitMins * 600.0) +
                    (lateMins * 20_000.0) +
                    causedLatePenalty +
                    earlyJumpPenalty

                if (score < bestScore) {
                    bestScore = score
                    bestIdx = i
                    bestFinishMinutes = finishTime
                }
            }

            current = unvisited.removeAt(bestIdx)
            tour.add(current)
            simMinutes = bestFinishMinutes
        }

        return tour + invalidStops
    }

    internal fun computeLaybyIndices(stopCount: Int, restStopCount: Int): Set<Int> {
        if (stopCount < 2 || restStopCount <= 0) return emptySet()
        val effectiveCount = restStopCount.coerceAtMost(stopCount - 1)
        val result = linkedSetOf<Int>()
        for (idx in 1..effectiveCount) {
            val raw = ((idx.toDouble() * stopCount) / (effectiveCount + 1)).roundToInt() - 1
            var candidate = raw.coerceIn(0, stopCount - 2)
            while (candidate in result && candidate < stopCount - 2) {
                candidate++
            }
            while (candidate in result && candidate > 0) {
                candidate--
            }
            result.add(candidate)
        }
        return result
    }

    // Calculate arrival & departure times so deliveries are scheduled during their booked slot (never before)
    fun calculateSchedule(
        stops: List<DeliveryStop>,
        departureStartTime: String = "09:00",
        defaultDwellMinutes: Double = 6.5,
        startStop: DeliveryStop? = null,
        endStop: DeliveryStop? = null,
        restStopCount: Int = 0
    ): List<DeliveryStop> {
        var currentMinutes = parseClockMinutes(departureStartTime) ?: (9 * 60)
        var lastValidCoord: Coordinate? = if (startStop?.latitude != null && startStop.longitude != null) {
            Coordinate(startStop.latitude, startStop.longitude)
        } else null
        val laybyAfterIndices = computeLaybyIndices(stops.size, restStopCount)

        val result = mutableListOf<DeliveryStop>()
        for (i in stops.indices) {
            val stop = stops[i]
            val curLat = stop.latitude
            val curLon = stop.longitude
            if (curLat != null && curLon != null) {
                val curCoord = Coordinate(curLat, curLon)
                val prevCoord = lastValidCoord
                if (prevCoord != null) {
                    val dist = haversineDistanceMeters(prevCoord, curCoord)
                    // Average urban speed ~ 25 km/h (416 m/min)
                    val travelMinutes = (dist / 416.0).coerceAtLeast(3.0)
                    currentMinutes += travelMinutes.roundToInt()
                }
                lastValidCoord = curCoord
            }

            val winStartM = stop.timeWindow?.let { parseClockMinutes(it.startTime) }
            val winEndM = stop.timeWindow?.let { parseClockMinutes(it.endTime) }

            // Wait until the customer's booked slot opens so the route never plans an arrival before the slot
            val plannedArrivalMinutes = if (winStartM != null && currentMinutes < winStartM) {
                winStartM
            } else {
                currentMinutes
            }

            val arrH = (plannedArrivalMinutes / 60) % 24
            val arrM = plannedArrivalMinutes % 60
            val arrivalStr = "%02d:%02d".format(arrH, arrM)

            val dwell = stop.serviceTimeMinutes.takeIf { it > 0 } ?: defaultDwellMinutes
            val depTotalM = plannedArrivalMinutes + dwell.roundToInt()
            val depH = (depTotalM / 60) % 24
            val depM = depTotalM % 60
            val departureStr = "%02d:%02d".format(depH, depM)

            // Window status
            val status = if (winStartM != null && winEndM != null && winEndM >= winStartM) {
                when {
                    plannedArrivalMinutes > winEndM -> "late"
                    else -> "on-time"
                }
            } else {
                "flexible"
            }

            result.add(
                stop.copy(
                    dropNumber = stop.dropNumber ?: stop.sourceSequence.takeIf { it > 0 }?.toString() ?: (i + 1).toString(),
                    estimatedArrival = arrivalStr,
                    estimatedDeparture = departureStr,
                    windowStatus = status
                )
            )

            // If a quiet layby break is scheduled after this stop, factor 15 min break when it won't make the next booked slot late
            var nextStartClock = depTotalM
            if (i in laybyAfterIndices && i + 1 < stops.size) {
                val nextStop = stops[i + 1]
                val nextWinEnd = nextStop.timeWindow?.let { parseClockMinutes(it.endTime) }
                val nextDriveEst = if (lastValidCoord != null && nextStop.latitude != null && nextStop.longitude != null) {
                    (haversineDistanceMeters(lastValidCoord, Coordinate(nextStop.latitude, nextStop.longitude)) / 416.0)
                        .coerceAtLeast(3.0).roundToInt()
                } else 5
                val breakMins = 15
                if (nextWinEnd == null || (depTotalM + breakMins + nextDriveEst) <= nextWinEnd) {
                    nextStartClock += breakMins
                }
            }
            currentMinutes = nextStartClock
        }
        return result
    }

    // Compute Quiet Layby / Wait stops aligned with scheduled gaps and leg midpoints
    fun generateQuietWaitStops(
        stops: List<DeliveryStop>,
        count: Int = 2,
        defaultDwellMinutes: Double = 6.5
    ): List<QuietWaitStop> {
        if (stops.size < 2 || count <= 0) return emptyList()
        val indices = computeLaybyIndices(stops.size, count).sorted()
        val waitStops = mutableListOf<QuietWaitStop>()

        for ((breakIdx, stopIdx) in indices.withIndex()) {
            val st = stops[stopIdx]
            val next = stops.getOrNull(stopIdx + 1) ?: continue

            val coord: Coordinate? = when {
                st.latitude != null && st.longitude != null && next.latitude != null && next.longitude != null -> {
                    val midLat = (st.latitude + next.latitude) / 2.0
                    val midLon = (st.longitude + next.longitude) / 2.0
                    if (haversineDistanceMeters(Coordinate(st.latitude, st.longitude), Coordinate(next.latitude, next.longitude)) < 40.0) {
                        Coordinate(midLat + 0.0004, midLon + 0.0004)
                    } else {
                        Coordinate(midLat, midLon)
                    }
                }
                st.latitude != null && st.longitude != null -> Coordinate(st.latitude + 0.0006, st.longitude + 0.0006)
                next.latitude != null && next.longitude != null -> Coordinate(next.latitude + 0.0006, next.longitude + 0.0006)
                else -> null
            }
            if (coord == null) continue

            val dwell = st.serviceTimeMinutes.takeIf { it > 0 } ?: defaultDwellMinutes
            val prevDepMins = st.estimatedDeparture?.let { parseClockMinutes(it) }
                ?: st.estimatedArrival?.let { parseClockMinutes(it)?.plus(dwell.roundToInt()) }
                ?: (11 * 60 + breakIdx * 75)
            val nextArrMins = next.estimatedArrival?.let { parseClockMinutes(it) }

            val legDriveMins = if (st.latitude != null && st.longitude != null && next.latitude != null && next.longitude != null) {
                (haversineDistanceMeters(Coordinate(st.latitude, st.longitude), Coordinate(next.latitude, next.longitude)) / 416.0)
                    .coerceAtLeast(4.0).roundToInt()
            } else 6
            val halfDrive = (legDriveMins / 2).coerceAtLeast(2)

            val rawGap = if (nextArrMins != null && nextArrMins > prevDepMins) {
                nextArrMins - prevDepMins - legDriveMins
            } else {
                15
            }
            val waitDur = rawGap.coerceIn(10, 45)
            val arrMins = prevDepMins + halfDrive
            val depMins = arrMins + waitDur

            val arrStr = "%02d:%02d".format((arrMins / 60) % 24, arrMins % 60)
            val depStr = "%02d:%02d".format((depMins / 60) % 24, depMins % 60)

            val reason = if (next.timeWindow != null && rawGap >= 15) {
                "Buffer before #${stopIdx + 2} (${next.timeWindow.startTime}–${next.timeWindow.endTime} slot)"
            } else {
                "Planned rest break between #${stopIdx + 1} & #${stopIdx + 2}"
            }

            waitStops.add(
                QuietWaitStop(
                    id = "layby-${stopIdx}-${breakIdx + 1}",
                    name = "Quiet Layby #${breakIdx + 1}",
                    address = "Between ${st.name.take(18)} & ${next.name.take(18)}",
                    latitude = coord.latitude,
                    longitude = coord.longitude,
                    arrivingFromStopIndex = stopIdx,
                    nextStopIndex = stopIdx + 1,
                    suggestedArrivalTime = arrStr,
                    departureTime = depStr,
                    waitDurationMinutes = waitDur,
                    reason = reason
                )
            )
        }
        return waitStops
    }

    fun calculateEndReturnEta(
        stops: List<DeliveryStop>,
        endStop: DeliveryStop?,
        departureStartTime: String = "09:00",
        defaultDwellMinutes: Double = 6.5,
        startStop: DeliveryStop? = null
    ): String? {
        if (endStop == null) return null
        val baseStartMins = parseClockMinutes(departureStartTime) ?: (9 * 60)
        val lastStop = stops.lastOrNull()
        val lastDepMins = lastStop?.estimatedDeparture?.let { parseClockMinutes(it) }
            ?: lastStop?.estimatedArrival?.let { arr ->
                parseClockMinutes(arr)?.plus((lastStop.serviceTimeMinutes.takeIf { it > 0 } ?: defaultDwellMinutes).roundToInt())
            }
            ?: baseStartMins

        val fromStop = stops.lastOrNull { it.latitude != null && it.longitude != null }
            ?: startStop?.takeIf { it.latitude != null && it.longitude != null }

        val travelMins = if (fromStop != null && endStop.latitude != null && endStop.longitude != null) {
            val dist = haversineDistanceMeters(
                Coordinate(fromStop.latitude!!, fromStop.longitude!!),
                Coordinate(endStop.latitude, endStop.longitude)
            )
            (dist / 416.0).coerceAtLeast(3.0).roundToInt()
        } else {
            if (stops.isEmpty()) 5 else 8
        }

        val totalMins = lastDepMins + travelMins
        val h = (totalMins / 60) % 24
        val m = totalMins % 60
        return "%02d:%02d".format(h, m)
    }

    /**
     * Strict nearest-neighbor shortest-leg ordering (distinct from 2-Opt Fastest).
     */
    fun optimizeShortestTour(
        stops: List<DeliveryStop>,
        startStop: DeliveryStop? = null,
        endStop: DeliveryStop? = null
    ): List<DeliveryStop> {
        val validStops = stops.filter { it.latitude != null && it.longitude != null }
        val invalidStops = stops.filter { it.latitude == null || it.longitude == null }
        val startCoord = if (startStop?.latitude != null && startStop.longitude != null) {
            Coordinate(startStop.latitude, startStop.longitude)
        } else null
        if (validStops.size <= 1) return stops
        if (validStops.size == 2 && startCoord == null) return stops

        val anchor = startCoord ?: Coordinate(
            validStops.map { it.latitude!! }.average(),
            validStops.map { it.longitude!! }.average()
        )

        val unvisited = validStops.toMutableList()
        val startIdx = unvisited.indices.minByOrNull { idx ->
            haversineDistanceMeters(anchor, Coordinate(unvisited[idx].latitude!!, unvisited[idx].longitude!!))
        } ?: 0

        val tour = mutableListOf<DeliveryStop>()
        var current = unvisited.removeAt(startIdx)
        tour.add(current)

        while (unvisited.isNotEmpty()) {
            val currentCoord = Coordinate(current.latitude!!, current.longitude!!)
            var bestIdx = 0
            var bestDist = Double.MAX_VALUE
            for (i in unvisited.indices) {
                val candidateCoord = Coordinate(unvisited[i].latitude!!, unvisited[i].longitude!!)
                val d = haversineDistanceMeters(currentCoord, candidateCoord)
                if (d < bestDist) {
                    bestDist = d
                    bestIdx = i
                }
            }
            current = unvisited.removeAt(bestIdx)
            tour.add(current)
        }
        return tour + invalidStops
    }

    /**
     * Preserves prior completed delivery states (delivered, deliveredAt, notes)
     * across route mode changes or re-optimization within the same route.
     */
    fun preserveDeliveryStates(
        targetStops: List<DeliveryStop>,
        previousStops: List<DeliveryStop>
    ): List<DeliveryStop> {
        val byId = previousStops.associateBy { it.id }

        return targetStops.map { stop ->
            val match = byId[stop.id]
            if (match != null && (match.delivered || match.notes.isNotBlank())) {
                stop.copy(
                    delivered = match.delivered,
                    deliveredAt = match.deliveredAt,
                    notes = match.notes.ifBlank { stop.notes }
                )
            } else {
                stop
            }
        }
    }

    /**
     * Joins all recorded GPS navigation segments in chronological order into a single
     * continuous track when all deliveries on a route have been completed.
     */
    fun combineTrackSegments(
        segments: List<com.example.routekeeper.data.model.GpsTrackSegment>,
        fallbackBreadcrumbs: List<com.example.routekeeper.data.model.GpsBreadcrumb> = emptyList()
    ): List<com.example.routekeeper.data.model.GpsBreadcrumb> {
        val fromSegments = segments
            .sortedBy { it.segmentIndex }
            .flatMap { it.breadcrumbs }
        val combined = (if (fromSegments.isNotEmpty()) fromSegments else fallbackBreadcrumbs)
            .sortedBy { it.timestampMs }
        if (combined.isEmpty()) return emptyList()

        val deduplicated = mutableListOf<com.example.routekeeper.data.model.GpsBreadcrumb>()
        for (pt in combined) {
            val prev = deduplicated.lastOrNull()
            if (prev == null || prev.id != pt.id && prev.timestampMs != pt.timestampMs) {
                deduplicated.add(pt)
            }
        }
        return deduplicated
    }

    /**
     * Sorts stops into their original paperwork drop number order (numeric dropNumber first,
     * falling back to original sourceSequence).
     */
    fun sortOriginalDropOrder(stops: List<DeliveryStop>): List<DeliveryStop> {
        return stops.withIndex()
            .sortedWith(
                compareBy<IndexedValue<DeliveryStop>>(
                    { it.value.dropNumber?.trim()?.toIntOrNull() ?: Int.MAX_VALUE },
                    { if (it.value.sourceSequence > 0) it.value.sourceSequence else Int.MAX_VALUE },
                    { it.value.dropNumber ?: "" },
                    { it.index }
                )
            )
            .map { it.value }
    }

    /**
     * Orders stops according to mode ("fastest", "shortest", "original") while keeping
     * all prior delivery completion statuses intact.
     */
    fun reorderStopsForMode(
        stops: List<DeliveryStop>,
        baseFastestOrderIds: List<String>,
        modeId: String,
        startStop: DeliveryStop? = null,
        endStop: DeliveryStop? = null
    ): List<DeliveryStop> {
        val byId = stops.associateBy { it.id }
        val fastestBase = if (baseFastestOrderIds.isNotEmpty()) {
            val mapped = baseFastestOrderIds.mapNotNull { byId[it] }
            val remaining = stops.filter { s -> baseFastestOrderIds.none { it == s.id } }
            mapped + remaining
        } else {
            optimizeTour(stops, startStop = startStop, endStop = endStop)
        }

        val reordered = when (modeId.lowercase()) {
            "shortest" -> optimizeShortestTour(fastestBase, startStop = startStop, endStop = endStop)
            "original" -> sortOriginalDropOrder(stops)
            else -> fastestBase // "fastest"
        }

        return preserveDeliveryStates(reordered, stops)
    }

    private const val OSRM_ROUTE_BASE = "https://router.project-osrm.org/route/v1/driving"

    private fun computeWaypointDepartureClockMinutes(
        stops: List<DeliveryStop>,
        departureStartTime: String,
        startStop: DeliveryStop?,
        endStop: DeliveryStop?
    ): List<Int> {
        val baseMin = parseClockMinutes(departureStartTime) ?: (9 * 60)
        val scheduledStops = if (stops.isNotEmpty() && stops.all { it.estimatedDeparture != null }) {
            stops
        } else {
            calculateSchedule(
                stops = stops,
                departureStartTime = departureStartTime,
                startStop = startStop,
                endStop = endStop
            )
        }
        return buildList {
            if (startStop?.latitude != null && startStop.longitude != null) {
                add(baseMin)
            }
            scheduledStops.forEach { st ->
                if (st.latitude != null && st.longitude != null) {
                    val depMin = st.estimatedDeparture?.let { parseClockMinutes(it) }
                        ?: st.estimatedArrival?.let { parseClockMinutes(it)?.plus(6) }
                        ?: baseMin
                    add(depMin)
                }
            }
            if (endStop?.latitude != null && endStop.longitude != null) {
                val endEta = calculateEndReturnEta(scheduledStops, endStop, departureStartTime, 6.5, startStop)
                add(endEta?.let { parseClockMinutes(it) } ?: baseMin)
            }
        }
    }

    /**
     * Fetches an actual road-following navigation route (following one-way rules, turns,
     * roundabouts, and driving restrictions) via OSRM for the stops in the exact selected order,
     * enriched with time-of-day/road-class traffic profiles and any actual measured GPS speeds.
     */
    suspend fun fetchRoadNavigationRoute(
        stops: List<DeliveryStop>,
        departureStartTime: String = "09:00",
        historicalBreadcrumbs: List<GpsBreadcrumb> = emptyList(),
        startStop: DeliveryStop? = null,
        endStop: DeliveryStop? = null
    ): RoadNavigationResult = withContext(Dispatchers.IO) {
        val effectiveStops = buildList {
            if (startStop?.latitude != null && startStop.longitude != null) add(startStop)
            addAll(stops)
            if (endStop?.latitude != null && endStop.longitude != null) add(endStop)
        }
        val located = effectiveStops.filter { it.latitude != null && it.longitude != null }
        if (located.size < 2) {
            val single = located.map { Coordinate(it.latitude!!, it.longitude!!) }
            return@withContext RoadNavigationResult(
                path = single,
                steps = emptyList(),
                trafficSegments = emptyList(),
                distanceMeters = 0.0,
                durationSeconds = 0.0,
                routingMode = RoutingMode.APPROXIMATE,
                trafficSummary = "Need 2+ located stops for road navigation"
            )
        }

        val departureMinutes = parseClockMinutes(departureStartTime) ?: (9 * 60)
        val waypointClockMinutes = computeWaypointDepartureClockMinutes(
            stops = stops,
            departureStartTime = departureStartTime,
            startStop = startStop,
            endStop = endStop
        )

        // Query OSRM in overlapping chunks if route is very long (> 22 stops)
        val combinedPath = mutableListOf<Coordinate>()
        val combinedSteps = mutableListOf<RouteStep>()
        val combinedTraffic = mutableListOf<TrafficRouteSegment>()
        var totalDistance = 0.0
        var totalDuration = 0.0
        var elapsedSeconds = 0.0
        var osrmSucceeded = true

        val maxWaypointsPerCall = 22
        var startIdx = 0
        while (startIdx < located.size - 1) {
            val endIdx = minOf(located.size - 1, startIdx + maxWaypointsPerCall - 1)
            val chunk = located.subList(startIdx, endIdx + 1)
            val chunkLegClocks = if (waypointClockMinutes.size > endIdx) {
                waypointClockMinutes.subList(startIdx, endIdx)
            } else {
                emptyList()
            }
            val chunkBaseClock = chunkLegClocks.firstOrNull()
                ?: (departureMinutes + (elapsedSeconds / 60.0).roundToInt())
            val coordParam = chunk.joinToString(";") { "${it.longitude},${it.latitude}" }
            val url = "$OSRM_ROUTE_BASE/$coordParam?overview=full&geometries=geojson&steps=true&annotations=distance,duration,speed"

            val chunkResult = try {
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", "RouteKeeper-Android/1.0")
                    .header("Accept", "application/json")
                    .build()

                httpClient.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        val body = response.body?.string()
                        if (!body.isNullOrBlank()) {
                            parseOsrmRouteResponse(
                                jsonBody = body,
                                baseClockMinutes = chunkBaseClock,
                                historicalBreadcrumbs = historicalBreadcrumbs,
                                legStartClockMinutes = chunkLegClocks
                            )
                        } else null
                    } else null
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                null
            }

            if (chunkResult == null || chunkResult.path.size < 2) {
                osrmSucceeded = false
                break
            }

            chunkResult.path.forEach { pt ->
                val last = combinedPath.lastOrNull()
                if (last == null || abs(last.latitude - pt.latitude) > 1e-6 || abs(last.longitude - pt.longitude) > 1e-6) {
                    combinedPath.add(pt)
                }
            }
            combinedSteps.addAll(chunkResult.steps)
            combinedTraffic.addAll(chunkResult.trafficSegments)
            totalDistance += chunkResult.distanceMeters
            totalDuration += chunkResult.durationSeconds
            elapsedSeconds += chunkResult.durationSeconds

            startIdx = endIdx
        }

        if (osrmSucceeded && combinedPath.size >= 2 && combinedTraffic.isNotEmpty()) {
            return@withContext RoadNavigationResult(
                path = combinedPath,
                steps = combinedSteps,
                trafficSegments = combinedTraffic,
                distanceMeters = totalDistance,
                durationSeconds = totalDuration,
                routingMode = RoutingMode.ROAD_NETWORK,
                trafficSummary = buildTrafficSummary(combinedTraffic, historicalBreadcrumbs.isNotEmpty())
            )
        }

        // Offline / rate-limit fallback (explicitly marked APPROXIMATE)
        val fallbackCoords = located.map { Coordinate(it.latitude!!, it.longitude!!) }
        val fallbackDist = calculatePathDistanceMeters(fallbackCoords)
        val fallbackDur = fallbackDist / 416.0 * 60.0
        val fallbackTraffic = buildApproximateTrafficSegments(
            coords = fallbackCoords,
            baseClockMinutes = departureMinutes,
            historicalBreadcrumbs = historicalBreadcrumbs,
            legStartClockMinutes = waypointClockMinutes
        )
        RoadNavigationResult(
            path = fallbackCoords,
            steps = emptyList(),
            trafficSegments = fallbackTraffic,
            distanceMeters = fallbackDist,
            durationSeconds = fallbackDur,
            routingMode = RoutingMode.APPROXIMATE,
            trafficSummary = "Approximate line fallback (road server unreachable)"
        )
    }

    internal fun parseOsrmRouteResponse(
        jsonBody: String,
        baseClockMinutes: Int = 9 * 60,
        historicalBreadcrumbs: List<GpsBreadcrumb> = emptyList(),
        legStartClockMinutes: List<Int> = emptyList()
    ): RoadNavigationResult? {
        val root = try {
            JSONObject(jsonBody)
        } catch (_: Exception) {
            return null
        }
        if (root.optString("code") != "Ok") return null
        val routes = root.optJSONArray("routes") ?: return null
        if (routes.length() == 0) return null

        val routeObj = routes.getJSONObject(0)
        val routeDistance = routeObj.optDouble("distance", 0.0)
        val routeDuration = routeObj.optDouble("duration", 0.0)
        val legs = routeObj.optJSONArray("legs")

        val path = mutableListOf<Coordinate>()
        val steps = mutableListOf<RouteStep>()
        val trafficSegments = mutableListOf<TrafficRouteSegment>()

        var cumulativeMinutes = baseClockMinutes.toDouble()

        if (legs != null && legs.length() > 0) {
            for (legIdx in 0 until legs.length()) {
                val leg = legs.optJSONObject(legIdx) ?: continue
                val legSteps = leg.optJSONArray("steps") ?: continue
                val scheduledLegStart = legStartClockMinutes.getOrNull(legIdx)
                if (scheduledLegStart != null) {
                    cumulativeMinutes = scheduledLegStart.toDouble()
                }

                for (sIdx in 0 until legSteps.length()) {
                    val stepObj = legSteps.optJSONObject(sIdx) ?: continue
                    val stepDist = stepObj.optDouble("distance", 0.0)
                    val stepDur = stepObj.optDouble("duration", 0.0)
                    val rawName = stepObj.optString("name", "").trim()
                    val rawRef = stepObj.optString("ref", "").trim()
                    val roadLabel = when {
                        rawName.isNotBlank() && rawRef.isNotBlank() && !rawName.contains(rawRef) -> "$rawName ($rawRef)"
                        rawName.isNotBlank() -> rawName
                        rawRef.isNotBlank() -> rawRef
                        else -> "Local road"
                    }

                    val maneuver = stepObj.optJSONObject("maneuver")
                    val mType = maneuver?.optString("type", "") ?: ""
                    val mMod = maneuver?.optString("modifier", "") ?: ""
                    val intersections = stepObj.optJSONArray("intersections")
                    val intersectionCount = intersections?.length() ?: 0

                    val stepCoordsJson = stepObj.optJSONObject("geometry")?.optJSONArray("coordinates")
                    val stepCoords = mutableListOf<Coordinate>()
                    if (stepCoordsJson != null) {
                        for (cIdx in 0 until stepCoordsJson.length()) {
                            val pair = stepCoordsJson.optJSONArray(cIdx) ?: continue
                            if (pair.length() >= 2) {
                                val lon = pair.optDouble(0, Double.NaN)
                                val lat = pair.optDouble(1, Double.NaN)
                                if (!lat.isNaN() && !lon.isNaN()) {
                                    stepCoords.add(Coordinate(lat, lon))
                                }
                            }
                        }
                    }

                    stepCoords.forEach { pt ->
                        val last = path.lastOrNull()
                        if (last == null || abs(last.latitude - pt.latitude) > 1e-6 || abs(last.longitude - pt.longitude) > 1e-6) {
                            path.add(pt)
                        }
                    }

                    val stepClockMin = ((cumulativeMinutes.roundToInt()) % (24 * 60) + (24 * 60)) % (24 * 60)
                    val classFreeFlowMph = estimateFreeFlowSpeedMph(roadLabel, mType, intersections)
                    val osrmStepMph = if (stepDur > 1.0 && stepDist > 5.0) {
                        ((stepDist / stepDur) * 2.23694).toFloat().coerceIn(8f, 75f)
                    } else {
                        classFreeFlowMph
                    }
                    // Static OSRM step durations on short/turning steps include junction delays rather than congestion.
                    // On longer unobstructed stretches, OSRM reflects the posted profile speed of that street.
                    val streetBaselineMph = when {
                        mType == "depart" || mType == "arrive" || mType == "roundabout" || mType == "rotary" -> classFreeFlowMph
                        stepDist < 150.0 -> classFreeFlowMph
                        else -> osrmStepMph.coerceIn(15f, classFreeFlowMph)
                    }

                    val stepLevels = mutableListOf<TrafficLevel>()
                    if (stepCoords.size >= 2) {
                        for (i in 0 until stepCoords.size - 1) {
                            val a = stepCoords[i]
                            val b = stepCoords[i + 1]
                            val midLat = (a.latitude + b.latitude) / 2.0
                            val midLon = (a.longitude + b.longitude) / 2.0

                            val assessment = assessSegmentTraffic(
                                midCoord = Coordinate(midLat, midLon),
                                roadLabel = roadLabel,
                                streetBaselineMph = streetBaselineMph,
                                intersectionDensity = intersectionCount,
                                clockMinutes = stepClockMin,
                                historicalBreadcrumbs = historicalBreadcrumbs
                            )
                            stepLevels.add(assessment.level)
                            trafficSegments.add(
                                TrafficRouteSegment(
                                    startLat = a.latitude,
                                    startLon = a.longitude,
                                    endLat = b.latitude,
                                    endLon = b.longitude,
                                    trafficLevel = assessment.level,
                                    roadName = roadLabel,
                                    expectedSpeedMph = assessment.expectedMph,
                                    freeFlowSpeedMph = streetBaselineMph,
                                    source = assessment.source
                                )
                            )
                        }
                    }

                    val worstStepTraffic = stepLevels.maxByOrNull { it.ordinal } ?: TrafficLevel.CLEAR
                    if (stepDist >= 1.0 || mType == "arrive" || mType == "depart") {
                        steps.add(
                            RouteStep(
                                instruction = formatOsrmInstruction(mType, mMod, roadLabel, legIdx + 1),
                                distanceMeters = stepDist,
                                durationSeconds = stepDur,
                                name = roadLabel,
                                trafficLevel = worstStepTraffic,
                                maneuverType = mType
                            )
                        )
                    }

                    cumulativeMinutes += (stepDur / 60.0)
                }
            }
        }

        // Fallback if overview geometry exists without step coordinates
        if (path.size < 2) {
            val overviewCoords = routeObj.optJSONObject("geometry")?.optJSONArray("coordinates")
            if (overviewCoords != null) {
                for (i in 0 until overviewCoords.length()) {
                    val pair = overviewCoords.optJSONArray(i) ?: continue
                    if (pair.length() >= 2) {
                        val lon = pair.optDouble(0, Double.NaN)
                        val lat = pair.optDouble(1, Double.NaN)
                        if (!lat.isNaN() && !lon.isNaN()) {
                            path.add(Coordinate(lat, lon))
                        }
                    }
                }
            }
            if (path.size >= 2 && trafficSegments.isEmpty()) {
                trafficSegments.addAll(
                    buildApproximateTrafficSegments(path, baseClockMinutes, historicalBreadcrumbs, legStartClockMinutes)
                )
            }
        }

        if (path.size < 2) return null

        return RoadNavigationResult(
            path = path,
            steps = steps,
            trafficSegments = trafficSegments,
            distanceMeters = if (routeDistance > 0.0) routeDistance else calculatePathDistanceMeters(path),
            durationSeconds = if (routeDuration > 0.0) routeDuration else (calculatePathDistanceMeters(path) / 416.0 * 60.0),
            routingMode = RoutingMode.ROAD_NETWORK,
            trafficSummary = buildTrafficSummary(trafficSegments, historicalBreadcrumbs.isNotEmpty())
        )
    }

    private data class SegmentTrafficAssessment(
        val level: TrafficLevel,
        val expectedMph: Float,
        val source: String
    )

    private fun assessSegmentTraffic(
        midCoord: Coordinate,
        roadLabel: String,
        streetBaselineMph: Float,
        intersectionDensity: Int,
        clockMinutes: Int,
        historicalBreadcrumbs: List<GpsBreadcrumb>
    ): SegmentTrafficAssessment {
        // 1. Check actual measured driver GPS speeds near this coordinate AND within similar time-of-day (±2 hrs)
        val actualSamples = historicalBreadcrumbs.filter { crumb ->
            val spatialMatch = crumb.speedMph > 1.5f &&
                abs(crumb.latitude - midCoord.latitude) <= 0.0007 &&
                abs(crumb.longitude - midCoord.longitude) <= 0.0009 &&
                haversineDistanceMeters(midCoord, Coordinate(crumb.latitude, crumb.longitude)) <= 65.0
            if (!spatialMatch) {
                false
            } else {
                val crumbMin = parseClockMinutes(crumb.timeLabel.substringBeforeLast(":"))
                if (crumbMin == null) {
                    true
                } else {
                    val diff = abs(crumbMin - clockMinutes)
                    minOf(diff, 24 * 60 - diff) <= 120
                }
            }
        }

        val historicFactor = computeHistoricCongestionFactor(
            roadLabel = roadLabel,
            freeFlowMph = streetBaselineMph,
            intersectionDensity = intersectionDensity,
            clockMinutes = clockMinutes
        )
        val modelExpectedMph = (streetBaselineMph * historicFactor).coerceAtLeast(4f)

        return if (actualSamples.isNotEmpty()) {
            val avgActualMph = actualSamples.map { it.speedMph }.average().toFloat()
            val avgLimitMph = actualSamples.map { it.speedLimitMph }.average().toFloat().coerceAtLeast(streetBaselineMph)
            // Blend 70% actual measured GPS speed + 30% time-of-day historic model
            val blendedMph = avgActualMph * 0.7f + modelExpectedMph * 0.3f
            val ratio = (blendedMph / avgLimitMph.coerceAtLeast(15f)).coerceIn(0.05f, 1.25f)
            SegmentTrafficAssessment(
                level = classifyTrafficLevel(ratio),
                expectedMph = blendedMph.coerceAtLeast(3f),
                source = "Actual GPS + Historic"
            )
        } else {
            val ratio = historicFactor.coerceIn(0.05f, 1.25f)
            SegmentTrafficAssessment(
                level = classifyTrafficLevel(ratio),
                expectedMph = modelExpectedMph,
                source = "Road Profile + Time"
            )
        }
    }

    internal fun classifyTrafficLevel(speedToFreeFlowRatio: Float): TrafficLevel = when {
        speedToFreeFlowRatio < 0.38f -> TrafficLevel.SEVERE
        speedToFreeFlowRatio < 0.58f -> TrafficLevel.BUSY
        speedToFreeFlowRatio < 0.80f -> TrafficLevel.MODERATE
        else -> TrafficLevel.CLEAR
    }

    internal fun computeHistoricCongestionFactor(
        roadLabel: String,
        freeFlowMph: Float,
        intersectionDensity: Int,
        clockMinutes: Int
    ): Float {
        val normalizedMins = ((clockMinutes % (24 * 60)) + (24 * 60)) % (24 * 60)
        val timeOfDayHours = normalizedMins / 60f

        // Smooth time-of-day demand curve (0.02 overnight -> 0.68 evening rush peak)
        val timeDemand = when {
            timeOfDayHours < 6.5f || timeOfDayHours >= 21.0f -> 0.02f
            timeOfDayHours < 7.5f -> 0.12f
            timeOfDayHours < 8.0f -> 0.38f
            timeOfDayHours < 9.0f -> 0.62f
            timeOfDayHours < 9.5f -> 0.38f
            timeOfDayHours < 11.75f -> 0.16f
            timeOfDayHours < 13.75f -> 0.24f
            timeOfDayHours < 15.25f -> 0.18f
            timeOfDayHours < 16.25f -> 0.42f
            timeOfDayHours < 18.25f -> 0.68f
            timeOfDayHours < 19.25f -> 0.34f
            else -> 0.12f
        }

        // Road susceptibility scales with timeDemand: residential side streets remain clear even at peak,
        // while major arterials and city junctions slow noticeably during rush windows and clear off-peak.
        val lower = roadLabel.lowercase()
        val roadSusceptibility = when {
            lower.contains("circus") || lower.contains("square") || lower.contains("bridge") ||
                lower.contains("junction") || lower.contains("ring") || lower.contains("strand") ||
                lower.contains("oxford") || lower.contains("marylebone") || lower.contains("euston") -> 0.88f
            lower.contains("high street") || lower.contains("broadway") || lower.contains("bypass") ||
                lower.contains("parkway") || Regex("""\b[am]\d{1,4}\b""").containsMatchIn(lower) -> 0.72f
            lower.contains("close") || lower.contains("mews") || lower.contains("lane") ||
                lower.contains("gardens") || lower.contains("place") || lower.contains("grove") ||
                lower.contains("court") || lower.contains("crescent") || lower.contains("local road") -> 0.20f
            lower.contains("road") || lower.contains("street") || lower.contains("avenue") ||
                lower.contains("drive") || lower.contains("way") || lower.contains("estimated corridor") -> 0.46f
            freeFlowMph >= 40f -> 0.62f
            else -> 0.38f
        }

        val junctionPenalty = (intersectionDensity.coerceAtMost(6) * 0.014f) * (0.20f + 0.80f * timeDemand)
        return (1.0f - (timeDemand * roadSusceptibility) - junctionPenalty).coerceIn(0.24f, 1.0f)
    }

    private fun estimateFreeFlowSpeedMph(
        roadLabel: String,
        maneuverType: String,
        intersections: JSONArray?
    ): Float {
        if (maneuverType == "roundabout" || maneuverType == "rotary") return 22f
        val lower = roadLabel.lowercase()
        var base = when {
            Regex("""\bm\d{1,3}\b""").containsMatchIn(lower) || lower.contains("motorway") -> 65f
            Regex("""\ba\d{1,4}\b""").containsMatchIn(lower) || lower.contains("way") || lower.contains("bypass") -> 38f
            lower.contains("street") || lower.contains("road") || lower.contains("avenue") || lower.contains("square") -> 28f
            lower.contains("lane") || lower.contains("close") || lower.contains("mews") || lower.contains("court") -> 20f
            else -> 28f
        }
        if (intersections != null && intersections.length() > 0) {
            val classes = intersections.optJSONObject(0)?.optJSONArray("classes")
            if (classes != null) {
                for (i in 0 until classes.length()) {
                    when (classes.optString(i).lowercase()) {
                        "motorway" -> base = maxOf(base, 65f)
                        "tunnel", "bridge" -> base = minOf(base, 30f)
                    }
                }
            }
        }
        return base
    }

    private fun formatOsrmInstruction(
        type: String,
        modifier: String,
        roadName: String,
        legNum: Int
    ): String {
        val cleanMod = modifier.replace('_', ' ').trim()
        val roadSuffix = if (roadName.isNotBlank() && roadName != "Local road") " onto $roadName" else ""
        return when (type.lowercase()) {
            "depart" -> "Start$roadSuffix"
            "arrive" -> "Arrive at Stop #$legNum"
            "roundabout", "rotary" -> "Enter roundabout and exit$roadSuffix"
            "turn" -> if (cleanMod.isNotBlank()) "Turn $cleanMod$roadSuffix" else "Turn$roadSuffix"
            "new name", "continue" -> if (cleanMod.isNotBlank()) "Continue $cleanMod$roadSuffix" else "Continue$roadSuffix"
            "merge" -> "Merge $cleanMod$roadSuffix".trim()
            "on ramp", "off ramp", "fork" -> "Take $cleanMod ramp$roadSuffix".replace("  ", " ").trim()
            "end of road" -> "At end of road, turn $cleanMod$roadSuffix".trim()
            else -> "${type.replaceFirstChar { it.uppercase() }} $cleanMod$roadSuffix".trim()
        }
    }

    private fun buildApproximateTrafficSegments(
        coords: List<Coordinate>,
        baseClockMinutes: Int,
        historicalBreadcrumbs: List<GpsBreadcrumb>,
        legStartClockMinutes: List<Int> = emptyList()
    ): List<TrafficRouteSegment> {
        val list = mutableListOf<TrafficRouteSegment>()
        for (i in 0 until coords.size - 1) {
            val a = coords[i]
            val b = coords[i + 1]
            val clockMin = legStartClockMinutes.getOrNull(i) ?: (baseClockMinutes + i * 6)
            val assessment = assessSegmentTraffic(
                midCoord = Coordinate((a.latitude + b.latitude) / 2.0, (a.longitude + b.longitude) / 2.0),
                roadLabel = "Estimated Corridor",
                streetBaselineMph = 30f,
                intersectionDensity = 3,
                clockMinutes = clockMin,
                historicalBreadcrumbs = historicalBreadcrumbs
            )
            list.add(
                TrafficRouteSegment(
                    startLat = a.latitude,
                    startLon = a.longitude,
                    endLat = b.latitude,
                    endLon = b.longitude,
                    trafficLevel = assessment.level,
                    roadName = "Estimated Corridor",
                    expectedSpeedMph = assessment.expectedMph,
                    freeFlowSpeedMph = 30f,
                    source = assessment.source
                )
            )
        }
        return list
    }

    private fun buildTrafficSummary(
        segments: List<TrafficRouteSegment>,
        hasActualHistory: Boolean
    ): String {
        val severe = segments.count { it.trafficLevel == TrafficLevel.SEVERE }
        val busy = segments.count { it.trafficLevel == TrafficLevel.BUSY }
        val moderate = segments.count { it.trafficLevel == TrafficLevel.MODERATE }
        val prefix = if (hasActualHistory) "Actual GPS + Historic Traffic" else "Live & Historic Road Traffic"
        return when {
            severe > 0 -> "$prefix · $severe heavy, $busy busy road segments"
            busy > 0 -> "$prefix · $busy busy, $moderate moderate segments"
            moderate > 0 -> "$prefix · $moderate moderate segments"
            else -> "$prefix · Mostly clear roads"
        }
    }
}

