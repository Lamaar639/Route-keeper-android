package com.example.routekeeper.data.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GpsAutoTripPolicyTest {

    @Test
    fun `arriving at navigated stop from road auto-stops GPS when slowing inside curb zone`() {
        val targetLat = 51.503364
        val targetLon = -0.127625
        var state = ApproachProgress(
            targetStopId = "stop-1",
            targetLat = targetLat,
            targetLon = targetLon
        )

        // 1. Driving ~350m away -> arms approach monitor, not yet arrived
        val away = GpsAutoTripPolicy.evaluateArrival(
            state = state,
            fixLat = 51.5065,
            fixLon = -0.127625,
            speedMps = 11.0f,
            accuracyMeters = 8f
        )
        state = away.updatedState
        assertFalse(away.hasArrived)
        assertTrue(state.sawFixOutsideTarget)

        // 2. Pulling up ~25m outside the delivery address at low speed -> auto-stops GPS
        val arrived = GpsAutoTripPolicy.evaluateArrival(
            state = state,
            fixLat = 51.50358,
            fixLon = -0.127625,
            speedMps = 2.0f,
            accuracyMeters = 6f
        )
        assertTrue(arrived.hasArrived)
    }

    @Test
    fun `passing nearby stop at highway speed does not false-trigger auto-stop`() {
        var state = ApproachProgress(
            targetStopId = "stop-1",
            targetLat = 51.503364,
            targetLon = -0.127625
        )
        state = GpsAutoTripPolicy.evaluateArrival(
            state = state,
            fixLat = 51.5065,
            fixLon = -0.127625,
            speedMps = 18.0f,
            accuracyMeters = 8f
        ).updatedState

        val passBy = GpsAutoTripPolicy.evaluateArrival(
            state = state,
            fixLat = 51.50355,
            fixLon = -0.127625,
            speedMps = 17.5f, // ~39 mph
            accuracyMeters = 6f
        )
        assertFalse(passBy.hasArrived)
    }

    @Test
    fun `tapping navigate while already parked near adjacent stop does not immediately stop`() {
        val state = ApproachProgress(
            targetStopId = "stop-2",
            targetLat = 51.503364,
            targetLon = -0.127625
        )
        val initialFix = GpsAutoTripPolicy.evaluateArrival(
            state = state,
            fixLat = 51.50350, // ~15m away
            fixLon = -0.127625,
            speedMps = 0.0f,
            accuracyMeters = 6f
        )
        assertFalse(initialFix.hasArrived)
    }

    @Test
    fun `walking to porch does not trigger departure while driving away auto-starts GPS`() {
        val anchorLat = 51.503364
        val anchorLon = -0.127625

        // Walking ~45m to customer's door and back at ~1.3 m/s
        assertFalse(
            GpsAutoTripPolicy.hasDepartedAnchor(
                anchorLat = anchorLat,
                anchorLon = anchorLon,
                fixLat = 51.50377,
                fixLon = -0.127625,
                speedMps = 1.3f,
                accuracyMeters = 8f
            )
        )

        // Driving ~115m away at ~8 m/s (18 mph)
        assertTrue(
            GpsAutoTripPolicy.hasDepartedAnchor(
                anchorLat = anchorLat,
                anchorLon = anchorLon,
                fixLat = 51.50440,
                fixLon = -0.127625,
                speedMps = 8.0f,
                accuracyMeters = 8f
            )
        )

        // Poor cell-tower accuracy (>85m) ignored so stationary drift doesn't false-trigger
        assertFalse(
            GpsAutoTripPolicy.hasDepartedAnchor(
                anchorLat = anchorLat,
                anchorLon = anchorLon,
                fixLat = 51.50500,
                fixLon = -0.127625,
                speedMps = 10.0f,
                accuracyMeters = 120f
            )
        )
    }
}
