package com.example.routekeeper.data.service

import com.example.routekeeper.data.model.GoogleMapsGroundedPlace
import com.example.routekeeper.data.model.RouteStep
import com.example.routekeeper.data.model.TrafficLevel
import com.example.routekeeper.data.model.TrafficRouteSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleMapsTrafficServiceTest {

    @Test
    fun `parseTrafficReportText parses level delay roadworks events affected roads and places`() {
        val raw = """
            TRAFFIC_LEVEL: BUSY
            DELAY_MINUTES: 18
            TRAFFIC_SUMMARY: Slow southbound queue near Oxford Circus due to lane restrictions.
            ROADWORKS: Utility lane closure on Oxford Street between Regent Street and Bond Street.
            EVENTS_INCIDENTS: Concert crowd dispersal near Soho Square from 17:30.
            AFFECTED_ROADS: Oxford Street, Regent Street
            DRIVER_ADVICE: Approach Oxford Street stops via side streets north of Wigmore Street.
        """.trimIndent()

        val grounded = listOf(
            GoogleMapsGroundedPlace(
                title = "Oxford Street",
                uri = "https://maps.google.com/?q=Oxford+Street",
                placeId = "place_123"
            )
        )

        val report = GoogleMapsTrafficService.parseTrafficReportText(
            rawText = raw,
            groundedPlaces = grounded,
            routeModeLabel = "Fastest Flow",
            updatedAtLabel = "14:20"
        )

        assertEquals(TrafficLevel.BUSY, report.overallLevel)
        assertEquals(18, report.estimatedDelayMinutes)
        assertTrue(report.trafficSummary.contains("Oxford Circus"))
        assertTrue(report.roadworksSummary.contains("Utility lane closure"))
        assertTrue(report.eventsIncidentsSummary.contains("Concert crowd"))
        assertEquals(listOf("Oxford Street", "Regent Street"), report.affectedRoads)
        assertTrue(report.delayAdvice.contains("Wigmore Street"))
        assertEquals(1, report.groundedPlaces.size)
        assertEquals("14:20", report.updatedAtLabel)
        assertEquals("Fastest Flow", report.routeModeLabel)
    }

    @Test
    fun `applyGoogleMapsReportToTraffic upgrades matching affected segments and steps`() {
        val segments = listOf(
            TrafficRouteSegment(
                startLat = 51.514,
                startLon = -0.145,
                endLat = 51.515,
                endLon = -0.142,
                trafficLevel = TrafficLevel.CLEAR,
                roadName = "Oxford Street",
                expectedSpeedMph = 24f,
                freeFlowSpeedMph = 25f
            ),
            TrafficRouteSegment(
                startLat = 51.520,
                startLon = -0.150,
                endLat = 51.521,
                endLon = -0.151,
                trafficLevel = TrafficLevel.CLEAR,
                roadName = "Baker Street",
                expectedSpeedMph = 26f,
                freeFlowSpeedMph = 26f
            )
        )
        val steps = listOf(
            RouteStep("Turn right onto Oxford Street", 500.0, 90.0, "Oxford Street", TrafficLevel.CLEAR),
            RouteStep("Continue onto Baker Street", 400.0, 60.0, "Baker Street", TrafficLevel.CLEAR)
        )

        val report = GoogleMapsTrafficService.parseTrafficReportText(
            rawText = """
                TRAFFIC_LEVEL: MODERATE
                DELAY_MINUTES: 12
                TRAFFIC_SUMMARY: Roadworks on Oxford Street.
                ROADWORKS: Lane closure on Oxford Street.
                EVENTS_INCIDENTS: None reported
                AFFECTED_ROADS: Oxford Street
                DRIVER_ADVICE: Expect 12 minute delay on Oxford Street.
            """.trimIndent(),
            groundedPlaces = emptyList(),
            routeModeLabel = "Fastest"
        )

        val (updatedSegments, updatedSteps) = GoogleMapsTrafficService.applyGoogleMapsReportToTraffic(
            segments = segments,
            steps = steps,
            report = report
        )

        assertEquals(TrafficLevel.BUSY, updatedSegments[0].trafficLevel)
        assertEquals("Google Maps + OSRM", updatedSegments[0].source)
        assertTrue(updatedSegments[0].expectedSpeedMph < 24f)
        assertEquals(TrafficLevel.CLEAR, updatedSegments[1].trafficLevel)

        assertEquals(TrafficLevel.BUSY, updatedSteps[0].trafficLevel)
        assertEquals(TrafficLevel.CLEAR, updatedSteps[1].trafficLevel)
    }
}
