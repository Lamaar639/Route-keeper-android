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

    fun buildPrioritizedStops(
        draft: RouteDraft,
        maxItems: Int,
        useKmh: Boolean
    ): List<AutoStopDisplayItem> {
        val limit = maxItems.coerceIn(1, MAX_CAR_LIST_ITEMS)
        val reference = resolveReferenceCoordinate(draft)
        val nextUndeliveredId = draft.activeNavigatingStopId
            ?: draft.stops.firstOrNull { !it.delivered }?.id

        val orderedStops = (draft.stops.filter { !it.delivered } + draft.stops.filter { it.delivered })
            .take(limit)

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

    fun nextActionableStop(draft: RouteDraft): DeliveryStop? {
        return draft.activeNavigatingStopId?.let { activeId ->
            draft.stops.find { it.id == activeId && !it.delivered }
        } ?: draft.stops.firstOrNull { !it.delivered }
    }
}
