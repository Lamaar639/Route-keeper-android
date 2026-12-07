package com.example.routekeeper.auto

import com.example.routekeeper.data.model.Coordinate
import com.example.routekeeper.data.model.DeliveryStop
import com.example.routekeeper.data.model.RouteDraft
import com.example.routekeeper.data.service.RoutingService
import java.util.Locale

enum class AutoDistanceUnit {
    METERS,
    KILOMETERS,
    MILES
}

data class AutoDistanceSpec(
    val value: Double,
    val unit: AutoDistanceUnit
)

data class AutoStopDisplayItem(
    val stop: DeliveryStop,
    val badge: String,
    val distanceMeters: Double,
    val distanceSpec: AutoDistanceSpec,
    val titleText: String,
    val subtitleText: String,
    val isNextStop: Boolean,
    val isActiveNavigation: Boolean,
    val hasCoordinates: Boolean
)

data class AutoPagedStopsResult(
    val items: List<AutoStopDisplayItem>,
    val totalStopsCount: Int,
    val pageIndex: Int,
    val totalPages: Int,
    val rangeStartOneBased: Int,
    val rangeEndOneBased: Int,
    val hasPreviousPage: Boolean,
    val hasNextPage: Boolean
)

data class AutoMapCamera(
    val centerLat: Double,
    val centerLon: Double,
    val zoom: Float
)

data class AutoPinHit(
    val stopId: String,
    val screenX: Float,
    val screenY: Float,
    val hitRadiusPx: Float
)

object AutoMapMath {
    const val MIN_ZOOM = 4.5f
    const val MAX_ZOOM = 18.0f
    private const val TILE_SIZE = 256.0

    fun lonToWorldX(lon: Double, zoom: Double): Double {
        val scale = TILE_SIZE * Math.pow(2.0, zoom)
        return ((lon + 180.0) / 360.0) * scale
    }

    fun latToWorldY(lat: Double, zoom: Double): Double {
        val clampedLat = lat.coerceIn(-85.0511, 85.0511)
        val latRad = Math.toRadians(clampedLat)
        val scale = TILE_SIZE * Math.pow(2.0, zoom)
        return (1.0 - kotlin.math.ln(kotlin.math.tan(latRad) + 1.0 / kotlin.math.cos(latRad)) / Math.PI) / 2.0 * scale
    }

    fun worldXToLon(worldX: Double, zoom: Double): Double {
        val scale = TILE_SIZE * Math.pow(2.0, zoom)
        return ((worldX / scale) * 360.0 - 180.0).coerceIn(-180.0, 180.0)
    }

    fun worldYToLat(worldY: Double, zoom: Double): Double {
        val scale = TILE_SIZE * Math.pow(2.0, zoom)
        val n = Math.PI - 2.0 * Math.PI * (worldY / scale)
        return Math.toDegrees(kotlin.math.atan(kotlin.math.sinh(n))).coerceIn(-85.0511, 85.0511)
    }

    fun latLonToScreen(
        lat: Double,
        lon: Double,
        camera: AutoMapCamera,
        anchorX: Float,
        anchorY: Float
    ): Pair<Float, Float> {
        val z = camera.zoom.toDouble()
        val cx = lonToWorldX(camera.centerLon, z)
        val cy = latToWorldY(camera.centerLat, z)
        val px = lonToWorldX(lon, z)
        val py = latToWorldY(lat, z)
        return (anchorX + (px - cx)).toFloat() to (anchorY + (py - cy)).toFloat()
    }

    fun panByScrollDelta(
        camera: AutoMapCamera,
        distanceX: Float,
        distanceY: Float
    ): AutoMapCamera {
        val z = camera.zoom.toDouble()
        val cx = lonToWorldX(camera.centerLon, z) + distanceX.toDouble()
        val cy = latToWorldY(camera.centerLat, z) + distanceY.toDouble()
        return camera.copy(
            centerLat = worldYToLat(cy, z),
            centerLon = worldXToLon(cx, z)
        )
    }

    fun zoomAroundFocus(
        camera: AutoMapCamera,
        scaleFactor: Float,
        focusX: Float,
        focusY: Float,
        anchorX: Float,
        anchorY: Float
    ): AutoMapCamera {
        if (scaleFactor <= 0f || scaleFactor.isNaN()) return camera
        val deltaZoom = (kotlin.math.ln(scaleFactor.toDouble()) / kotlin.math.ln(2.0)).toFloat()
        val newZoom = (camera.zoom + deltaZoom).coerceIn(MIN_ZOOM, MAX_ZOOM)
        val oldZ = camera.zoom.toDouble()
        val newZ = newZoom.toDouble()
        val scaleRatio = Math.pow(2.0, newZ - oldZ)

        val oldCx = lonToWorldX(camera.centerLon, oldZ)
        val oldCy = latToWorldY(camera.centerLat, oldZ)
        val focusWorldOldX = oldCx + (focusX - anchorX).toDouble()
        val focusWorldOldY = oldCy + (focusY - anchorY).toDouble()

        val newCx = focusWorldOldX * scaleRatio - (focusX - anchorX).toDouble()
        val newCy = focusWorldOldY * scaleRatio - (focusY - anchorY).toDouble()
        return AutoMapCamera(
            centerLat = worldYToLat(newCy, newZ),
            centerLon = worldXToLon(newCx, newZ),
            zoom = newZoom
        )
    }

    fun computeFitCameraForArea(
        coords: List<Coordinate>,
        visibleWidthPx: Float,
        visibleHeightPx: Float
    ): AutoMapCamera {
        if (coords.isEmpty()) {
            return AutoMapCamera(51.5074, -0.1278, 12.5f)
        }
        val minLat = coords.minOf { it.latitude }
        val maxLat = coords.maxOf { it.latitude }
        val minLon = coords.minOf { it.longitude }
        val maxLon = coords.maxOf { it.longitude }

        val w = kotlin.math.max(visibleWidthPx.toDouble(), 220.0) * 0.76
        val h = kotlin.math.max(visibleHeightPx.toDouble(), 180.0) * 0.74

        if (coords.size == 1 || (maxLat - minLat < 0.0004 && maxLon - minLon < 0.0004)) {
            return AutoMapCamera(
                centerLat = (minLat + maxLat) / 2.0,
                centerLon = (minLon + maxLon) / 2.0,
                zoom = 15.5f
            )
        }

        // Compute true Mercator bounding-box center so northern/southern pins balance evenly on screen
        var chosenZoom = MIN_ZOOM
        var step = 17.5f
        while (step >= MIN_ZOOM) {
            val zD = step.toDouble()
            val dx = kotlin.math.abs(lonToWorldX(maxLon, zD) - lonToWorldX(minLon, zD))
            val dy = kotlin.math.abs(latToWorldY(minLat, zD) - latToWorldY(maxLat, zD))
            if (dx <= w && dy <= h) {
                chosenZoom = step.coerceIn(MIN_ZOOM, 16.5f)
                break
            }
            step -= 0.5f
        }

        val zD = chosenZoom.toDouble()
        val midWorldX = (lonToWorldX(minLon, zD) + lonToWorldX(maxLon, zD)) / 2.0
        val midWorldY = (latToWorldY(minLat, zD) + latToWorldY(maxLat, zD)) / 2.0
        return AutoMapCamera(
            centerLat = worldYToLat(midWorldY, zD),
            centerLon = worldXToLon(midWorldX, zD),
            zoom = chosenZoom
        )
    }

    fun collectAllRouteCoordinates(draft: RouteDraft): List<Coordinate> {
        val pts = mutableListOf<Coordinate>()
        draft.startStop?.let { s ->
            if (s.latitude != null && s.longitude != null) pts.add(Coordinate(s.latitude, s.longitude))
        }
        draft.stops.forEach { stop ->
            if (stop.latitude != null && stop.longitude != null) {
                pts.add(Coordinate(stop.latitude, stop.longitude))
            }
        }
        draft.endStop?.let { e ->
            if (e.latitude != null && e.longitude != null) pts.add(Coordinate(e.latitude, e.longitude))
        }
        draft.actualTrack.lastOrNull()?.let { latest ->
            pts.add(Coordinate(latest.latitude, latest.longitude))
        }
        return pts
    }

    fun findHitStop(x: Float, y: Float, hits: List<AutoPinHit>): String? {
        var bestId: String? = null
        var bestDistSq = Float.MAX_VALUE
        for (hit in hits) {
            val dx = x - hit.screenX
            val dy = y - hit.screenY
            val distSq = dx * dx + dy * dy
            val maxR = hit.hitRadiusPx * hit.hitRadiusPx
            if (distSq <= maxR && distSq < bestDistSq) {
                bestDistSq = distSq
                bestId = hit.stopId
            }
        }
        return bestId
    }
}

object AutoRouteMapper {

    const val MAX_CAR_LIST_ITEMS = 6

    fun resolveReferenceCoordinate(draft: RouteDraft): Coordinate? {
        draft.actualTrack.lastOrNull()?.let {
            return Coordinate(it.latitude, it.longitude)
        }
        draft.activeNavigatingStopId?.let { activeId ->
            draft.stops.find { it.id == activeId }?.let { active ->
                if (active.latitude != null && active.longitude != null) {
                    return Coordinate(active.latitude, active.longitude)
                }
            }
        }
        draft.startStop?.let { start ->
            if (start.latitude != null && start.longitude != null) {
                return Coordinate(start.latitude, start.longitude)
            }
        }
        draft.stops.firstOrNull { !it.delivered && it.latitude != null && it.longitude != null }?.let {
            return Coordinate(it.latitude!!, it.longitude!!)
        }
        return draft.stops.firstOrNull { it.latitude != null && it.longitude != null }?.let {
            Coordinate(it.latitude!!, it.longitude!!)
        }
    }

    fun formatBadge(stop: DeliveryStop): String {
        if (stop.delivered) return "✓"
        val raw = (stop.dropNumber ?: "${stop.sourceSequence}").trim()
        if (raw.isEmpty()) return "•"
        return raw.take(3)
    }

    fun computeDistanceSpec(distanceMeters: Double, useKmh: Boolean): AutoDistanceSpec {
        val safeMeters = distanceMeters.coerceAtLeast(0.0)
        return if (useKmh) {
            if (safeMeters < 1000.0) {
                AutoDistanceSpec(safeMeters, AutoDistanceUnit.METERS)
            } else {
                AutoDistanceSpec(safeMeters / 1000.0, AutoDistanceUnit.KILOMETERS)
            }
        } else {
            val miles = safeMeters / 1609.344
            val adjustedMiles = if (safeMeters > 0.0 && miles < 0.1) 0.1 else miles
            AutoDistanceSpec(adjustedMiles, AutoDistanceUnit.MILES)
        }
    }

    fun formatDistanceText(spec: AutoDistanceSpec): String {
        return when (spec.unit) {
            AutoDistanceUnit.METERS -> "${spec.value.toInt()} m"
            AutoDistanceUnit.KILOMETERS -> String.format(Locale.US, "%.1f km", spec.value)
            AutoDistanceUnit.MILES -> String.format(Locale.US, "%.1f mi", spec.value)
        }
    }

    fun buildAllPrioritizedStops(
        draft: RouteDraft,
        useKmh: Boolean
    ): List<AutoStopDisplayItem> {
        val reference = resolveReferenceCoordinate(draft)
        val nextUndeliveredId = draft.activeNavigatingStopId
            ?: draft.stops.firstOrNull { !it.delivered }?.id

        val orderedStops = draft.stops.filter { !it.delivered } + draft.stops.filter { it.delivered }

        return orderedStops.map { stop ->
            val badge = formatBadge(stop)
            val hasCoords = stop.latitude != null && stop.longitude != null
            val distMeters = if (hasCoords && reference != null) {
                RoutingService.haversineDistanceMeters(
                    reference,
                    Coordinate(stop.latitude!!, stop.longitude!!)
                )
            } else {
                0.0
            }
            val distanceSpec = computeDistanceSpec(distMeters, useKmh)
            val isActiveNav = stop.id == draft.activeNavigatingStopId
            val isNext = stop.id == nextUndeliveredId && !stop.delivered

            val prefix = when {
                stop.delivered -> "✓ "
                isActiveNav -> "NAV · #$badge "
                isNext -> "NEXT · #$badge "
                else -> "#$badge "
            }
            val titleText = "$prefix${stop.name}".trim()

            val statusTag = when {
                stop.delivered -> stop.deliveredAt?.let { "Delivered $it" } ?: "Delivered"
                isActiveNav -> "GPS Recording"
                stop.timeWindow != null -> "${stop.timeWindow.startTime}-${stop.timeWindow.endTime}"
                !stop.estimatedArrival.isNullOrBlank() -> "ETA ${stop.estimatedArrival}"
                else -> null
            }
            val subtitleText = listOfNotNull(statusTag, stop.address.takeIf { it.isNotBlank() })
                .joinToString(" · ")
                .ifBlank { "Tap for stop options" }

            AutoStopDisplayItem(
                stop = stop,
                badge = badge,
                distanceMeters = distMeters,
                distanceSpec = distanceSpec,
                titleText = titleText,
                subtitleText = subtitleText,
                isNextStop = isNext,
                isActiveNavigation = isActiveNav,
                hasCoordinates = hasCoords
            )
        }
    }

    fun buildPrioritizedStops(
        draft: RouteDraft,
        maxItems: Int,
        useKmh: Boolean
    ): List<AutoStopDisplayItem> {
        val limit = maxItems.coerceIn(1, MAX_CAR_LIST_ITEMS)
        return buildAllPrioritizedStops(draft, useKmh).take(limit)
    }

    fun buildPagedStops(
        draft: RouteDraft,
        maxRowsAllowed: Int,
        requestedPage: Int,
        useKmh: Boolean
    ): AutoPagedStopsResult {
        val allItems = buildAllPrioritizedStops(draft, useKmh)
        val total = allItems.size
        val safeMaxRows = maxRowsAllowed.coerceAtLeast(3)

        if (total <= safeMaxRows) {
            return AutoPagedStopsResult(
                items = allItems,
                totalStopsCount = total,
                pageIndex = 0,
                totalPages = 1,
                rangeStartOneBased = if (total == 0) 0 else 1,
                rangeEndOneBased = total,
                hasPreviousPage = false,
                hasNextPage = false
            )
        }

        // Reserve up to 2 rows for Prev / Next navigation controls so host row limits are never exceeded
        val stopsPerPage = (safeMaxRows - 2).coerceAtLeast(1)
        val totalPages = ((total + stopsPerPage - 1) / stopsPerPage).coerceAtLeast(1)
        val clampedPage = requestedPage.coerceIn(0, totalPages - 1)
        val start = clampedPage * stopsPerPage
        val end = (start + stopsPerPage).coerceAtMost(total)

        return AutoPagedStopsResult(
            items = allItems.subList(start, end),
            totalStopsCount = total,
            pageIndex = clampedPage,
            totalPages = totalPages,
            rangeStartOneBased = start + 1,
            rangeEndOneBased = end,
            hasPreviousPage = clampedPage > 0,
            hasNextPage = clampedPage < totalPages - 1
        )
    }

    fun nextActionableStop(draft: RouteDraft): DeliveryStop? {
        return draft.activeNavigatingStopId?.let { activeId ->
            draft.stops.find { it.id == activeId && !it.delivered }
        } ?: draft.stops.firstOrNull { !it.delivered }
    }

    fun computeListContentSignature(
        draft: RouteDraft?,
        useKmh: Boolean,
        pageIndex: Int
    ): AutoListContentSignature? {
        if (draft == null) return null
        return AutoListContentSignature(
            routeId = draft.id,
            routeName = draft.name,
            stopsSignature = draft.stops.map { stop ->
                AutoStopRowSignature(
                    id = stop.id,
                    name = stop.name,
                    address = stop.address,
                    dropNumber = stop.dropNumber,
                    sourceSequence = stop.sourceSequence,
                    delivered = stop.delivered,
                    deliveredAt = stop.deliveredAt,
                    hasCoordinates = stop.latitude != null && stop.longitude != null,
                    timeWindowStart = stop.timeWindow?.startTime,
                    timeWindowEnd = stop.timeWindow?.endTime,
                    estimatedArrival = stop.estimatedArrival
                )
            },
            activeNavigatingStopId = draft.activeNavigatingStopId,
            isRecordingGps = draft.isRecordingGps,
            isAutoResumeStandby = draft.isAutoResumeStandby,
            useKmh = useKmh,
            pageIndex = pageIndex
        )
    }

    fun computeStopDetailSignature(
        draft: RouteDraft?,
        stopId: String,
        defaultNavApp: String
    ): AutoStopDetailSignature? {
        val stop = draft?.stops?.find { it.id == stopId } ?: return null
        return AutoStopDetailSignature(
            routeId = draft.id,
            stopId = stop.id,
            name = stop.name,
            address = stop.address,
            phone = stop.phone,
            notes = stop.notes,
            latitude = stop.latitude,
            longitude = stop.longitude,
            dropNumber = stop.dropNumber,
            sourceSequence = stop.sourceSequence,
            delivered = stop.delivered,
            deliveredAt = stop.deliveredAt,
            timeWindowStart = stop.timeWindow?.startTime,
            timeWindowEnd = stop.timeWindow?.endTime,
            estimatedArrival = stop.estimatedArrival,
            isActiveNavigating = draft.activeNavigatingStopId == stop.id && draft.isRecordingGps,
            isAutoResumeStandby = draft.isAutoResumeStandby,
            nextUndeliveredId = draft.stops.firstOrNull { !it.delivered && it.id != stop.id }?.id,
            defaultNavApp = defaultNavApp
        )
    }

    fun decimateCoordinates(coords: List<Coordinate>, maxPoints: Int): List<Coordinate> {
        if (maxPoints < 2 || coords.size <= maxPoints) return coords
        val step = (coords.size - 1).toDouble() / (maxPoints - 1).toDouble()
        val sampled = ArrayList<Coordinate>(maxPoints)
        for (i in 0 until maxPoints - 1) {
            sampled.add(coords[(i * step).toInt()])
        }
        sampled.add(coords.last())
        return sampled
    }
}

data class AutoStopRowSignature(
    val id: String,
    val name: String,
    val address: String,
    val dropNumber: String?,
    val sourceSequence: Int,
    val delivered: Boolean,
    val deliveredAt: String?,
    val hasCoordinates: Boolean,
    val timeWindowStart: String?,
    val timeWindowEnd: String?,
    val estimatedArrival: String?
)

data class AutoListContentSignature(
    val routeId: String,
    val routeName: String,
    val stopsSignature: List<AutoStopRowSignature>,
    val activeNavigatingStopId: String?,
    val isRecordingGps: Boolean,
    val isAutoResumeStandby: Boolean,
    val useKmh: Boolean,
    val pageIndex: Int
)

data class AutoStopDetailSignature(
    val routeId: String,
    val stopId: String,
    val name: String,
    val address: String,
    val phone: String,
    val notes: String,
    val latitude: Double?,
    val longitude: Double?,
    val dropNumber: String?,
    val sourceSequence: Int,
    val delivered: Boolean,
    val deliveredAt: String?,
    val timeWindowStart: String?,
    val timeWindowEnd: String?,
    val estimatedArrival: String?,
    val isActiveNavigating: Boolean,
    val isAutoResumeStandby: Boolean,
    val nextUndeliveredId: String?,
    val defaultNavApp: String
)
