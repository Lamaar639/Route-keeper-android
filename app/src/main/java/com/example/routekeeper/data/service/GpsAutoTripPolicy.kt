package com.example.routekeeper.data.service

import com.example.routekeeper.data.model.Coordinate

data class ApproachProgress(
    val targetStopId: String,
    val targetLat: Double,
    val targetLon: Double,
    val sawFixOutsideTarget: Boolean = false,
    val legDistanceMeters: Double = 0.0,
    val maxSpeedMps: Float = 0f,
    val prevLat: Double? = null,
    val prevLon: Double? = null
)

data class ArrivalEvaluation(
    val updatedState: ApproachProgress,
    val hasArrived: Boolean,
    val distanceToTargetMeters: Double
)

object GpsAutoTripPolicy {
    const val MAX_VALID_ACCURACY_METERS = 85f
    const val OUTSIDE_APPROACH_ARM_METERS = 75.0
    const val MIN_LEG_TRAVEL_TO_ARM_METERS = 75.0
    const val MIN_DRIVING_SPEED_TO_ARM_MPS = 4.5f // ~10 mph

    const val ARRIVAL_CURB_RADIUS_METERS = 55.0
    const val ARRIVAL_CURB_MAX_SPEED_MPS = 8.0f // ~18 mph
    const val ARRIVAL_CORE_RADIUS_METERS = 35.0
    const val ARRIVAL_CORE_MAX_SPEED_MPS = 10.5f // ~23.5 mph

    const val BASE_DEPARTURE_RADIUS_METERS = 95.0
    const val DEPARTURE_MIN_SPEED_MPS = 2.5f // ~5.6 mph
    const val UNCONDITIONAL_DEPARTURE_RADIUS_METERS = 145.0

    fun isFixReliable(accuracyMeters: Float): Boolean {
        return accuracyMeters <= 0f || accuracyMeters <= MAX_VALID_ACCURACY_METERS
    }

    fun evaluateArrival(
        state: ApproachProgress,
        fixLat: Double,
        fixLon: Double,
        speedMps: Float,
        accuracyMeters: Float
    ): ArrivalEvaluation {
        val distToTarget = RoutingService.haversineDistanceMeters(
            Coordinate(fixLat, fixLon),
            Coordinate(state.targetLat, state.targetLon)
        )
        if (!isFixReliable(accuracyMeters)) {
            return ArrivalEvaluation(state, hasArrived = false, distanceToTargetMeters = distToTarget)
        }

        val stepDist = if (state.prevLat != null && state.prevLon != null) {
            RoutingService.haversineDistanceMeters(
                Coordinate(state.prevLat, state.prevLon),
                Coordinate(fixLat, fixLon)
            )
        } else 0.0

        val newLegDist = state.legDistanceMeters + stepDist
        val newMaxSpeed = maxOf(state.maxSpeedMps, speedMps)
        val sawOutside = state.sawFixOutsideTarget || distToTarget > OUTSIDE_APPROACH_ARM_METERS

        val updated = state.copy(
            sawFixOutsideTarget = sawOutside,
            legDistanceMeters = newLegDist,
            maxSpeedMps = newMaxSpeed,
            prevLat = fixLat,
            prevLon = fixLon
        )

        val armed = sawOutside ||
            newLegDist >= MIN_LEG_TRAVEL_TO_ARM_METERS ||
            newMaxSpeed >= MIN_DRIVING_SPEED_TO_ARM_MPS

        val insideArrivalZone =
            (distToTarget <= ARRIVAL_CURB_RADIUS_METERS && speedMps <= ARRIVAL_CURB_MAX_SPEED_MPS) ||
                (distToTarget <= ARRIVAL_CORE_RADIUS_METERS && speedMps <= ARRIVAL_CORE_MAX_SPEED_MPS)

        return ArrivalEvaluation(
            updatedState = updated,
            hasArrived = armed && insideArrivalZone,
            distanceToTargetMeters = distToTarget
        )
    }

    fun hasDepartedAnchor(
        anchorLat: Double,
        anchorLon: Double,
        fixLat: Double,
        fixLon: Double,
        speedMps: Float,
        accuracyMeters: Float
    ): Boolean {
        if (!isFixReliable(accuracyMeters)) return false
        val distFromAnchor = RoutingService.haversineDistanceMeters(
            Coordinate(anchorLat, anchorLon),
            Coordinate(fixLat, fixLon)
        )
        val adaptiveRadius = maxOf(
            BASE_DEPARTURE_RADIUS_METERS,
            75.0 + accuracyMeters.coerceAtLeast(0f).coerceAtMost(45f)
        )
        return distFromAnchor >= UNCONDITIONAL_DEPARTURE_RADIUS_METERS ||
            (distFromAnchor >= adaptiveRadius && speedMps >= DEPARTURE_MIN_SPEED_MPS)
    }
}
