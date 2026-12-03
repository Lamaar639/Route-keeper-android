package com.example.routekeeper.data.service

import com.example.routekeeper.data.model.DeliveryStop
import com.example.routekeeper.data.model.RouteStep
import com.example.routekeeper.data.model.TrafficLevel
import com.example.routekeeper.data.model.TrafficRouteSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenTrafficServiceTest {

    @Test
    fun `parseOverpassCorridorResponse extracts construction roadworks and signal counts`() {
        val json = """
            {
              "elements": [
                {
                  "type": "way",
                  "id": 1001,
                  "tags": {
                    "highway": "construction",
                    "construction": "primary",
                    "name": "High Street"
                  }
                },
                {
                  "type": "node",
                  "id": 2001,
                  "tags": {
                    "highway": "traffic_signals"
                  }
                },
                {
                  "type": "node",
                  "id": 2002,
                  "tags": {
                    "highway": "traffic_signals"
                  }
                }
              ]
            }
        """.trimIndent()

        val scan = OpenTrafficService.parseOverpassCorridorResponse(json)
        assertNotNull(scan)
        assertTrue(scan!!.liveOsmQueried)
        assertEquals(1, scan.roadworksFeatures.size)
        assertEquals("High Street", scan.roadworksFeatures.first().roadName)
        assertEquals(2, scan.signalCount)
    }

    @Test
    fun `buildTrafficReport returns clear schedule when segments flow freely without roadworks`() {
        val stops = listOf(
            DeliveryStop(id = "1", name = "Alice", phone = "", address = "10 Oak Rd", latitude = 51.500, longitude = -0.120),
            DeliveryStop(id = "2", name = "Bob", phone = "", address = "22 Elm Ave", latitude = 51.505, longitude = -0.115)
        )
        val segments = listOf(
            TrafficRouteSegment(
                startLat = 51.500,
                startLon = -0.120,
                endLat = 51.505,
                endLon = -0.115,
                trafficLevel = TrafficLevel.CLEAR,
                roadName = "Oak Road",
                expectedSpeedMph = 30f,
                freeFlowSpeedMph = 30f,
                source = "OSRM + Historic Traffic"
            )
        )

        val report = OpenTrafficService.buildTrafficReport(
            stops = stops,
            trafficSegments = segments,
            routeSteps = emptyList(),
            osmScan = OsmCorridorScan(liveOsmQueried = true),
            departureTime = "10:30"
        )

        assertEquals(TrafficLevel.CLEAR, report.overallLevel)
        assertEquals(0, report.estimatedDelayMinutes)
        assertEquals("OpenStreetMap + OSRM", report.sourceLabel)
        assertTrue(report.osmFeatures.isEmpty())
    }

    @Test
    fun `buildTrafficReport handles slow segments and OSM roadworks gracefully`() {
        val stops = listOf(
            DeliveryStop(id = "1", name = "Alice", phone = "", address = "10 High St", latitude = 51.500, longitude = -0.120),
            DeliveryStop(id = "2", name = "Bob", phone = "", address = "90 Station Rd", latitude = 51.540, longitude = -0.120)
        )
        val segments = listOf(
            TrafficRouteSegment(
                startLat = 51.500,
                startLon = -0.120,
                endLat = 51.540,
                endLon = -0.120,
                trafficLevel = TrafficLevel.BUSY,
                roadName = "High Street",
                expectedSpeedMph = 10f,
                freeFlowSpeedMph = 30f,
                source = "Driver GPS + OSRM"
            )
        )
        val osmScan = OpenTrafficService.parseOverpassCorridorResponse(
            """{"elements":[{"type":"way","id":1,"tags":{"highway":"construction","name":"High Street"}}]}"""
        )!!

        val report = OpenTrafficService.buildTrafficReport(
            stops = stops,
            trafficSegments = segments,
            routeSteps = emptyList(),
            osmScan = osmScan,
            departureTime = "08:30"
        )

        assertTrue(report.estimatedDelayMinutes >= 10)
        assertTrue(report.overallLevel >= TrafficLevel.BUSY)
        assertTrue(report.osmFeatures.any { it.roadName == "High Street" })
        assertTrue(report.sourceLabel.contains("Driver GPS"))
        assertFalse(report.trafficSummary.isBlank())
    }

    @Test
    fun `applyOpenReportToTraffic upgrades segments matching OSM roadwork streets`() {
        val segments = listOf(
            TrafficRouteSegment(
                startLat = 51.50,
                startLon = -0.12,
                endLat = 51.51,
                endLon = -0.11,
                trafficLevel = TrafficLevel.CLEAR,
                roadName = "High Street",
                expectedSpeedMph = 30f,
                freeFlowSpeedMph = 30f,
                source = "OSRM"
            ),
            TrafficRouteSegment(
                startLat = 51.51,
                startLon = -0.11,
                endLat = 51.52,
                endLon = -0.10,
                trafficLevel = TrafficLevel.CLEAR,
                roadName = "Maple Close",
                expectedSpeedMph = 25f,
                freeFlowSpeedMph = 25f,
                source = "OSRM"
            )
        )
        val steps = listOf(
            RouteStep(instruction = "Turn onto High Street", distanceMeters = 300.0, durationSeconds = 40.0, name = "High Street"),
            RouteStep(instruction = "Turn onto Maple Close", distanceMeters = 120.0, durationSeconds = 20.0, name = "Maple Close")
        )
        val report = OpenTrafficService.buildTrafficReport(
            stops = emptyList(),
            trafficSegments = segments,
            routeSteps = steps,
            osmScan = OpenTrafficService.parseOverpassCorridorResponse(
                """{"elements":[{"type":"way","id":1,"tags":{"highway":"construction","name":"High Street"}}]}"""
            )!!,
            departureTime = "09:00"
        )

        val (updatedSegments, updatedSteps) = OpenTrafficService.applyOpenReportToTraffic(segments, steps, report)

        assertEquals(TrafficLevel.BUSY, updatedSegments[0].trafficLevel)
        assertEquals(TrafficLevel.CLEAR, updatedSegments[1].trafficLevel)
        assertEquals(TrafficLevel.BUSY, updatedSteps[0].trafficLevel)
        assertEquals(TrafficLevel.CLEAR, updatedSteps[1].trafficLevel)
    }

    @Test
    fun `buildOverpassCorridorQuery avoids API keys and targets construction highways`() {
        val stops = listOf(
            DeliveryStop(id = "1", name = "A", phone = "", address = "Addr 1", latitude = 51.50, longitude = -0.12),
            DeliveryStop(id = "2", name = "B", phone = "", address = "Addr 2", latitude = 51.52, longitude = -0.10)
        )
        val query = OpenTrafficService.buildOverpassCorridorQuery(stops)
        assertTrue(query.contains("\"highway\"=\"construction\""))
        assertTrue(query.contains("[out:json]"))
        assertFalse(query.contains("key="))
    }

    @Test
    fun `buildTrafficReport keeps long clear corridor CLEAR even with slight speed variance and traffic signals`() {
        val longClearSegments = (0 until 10).map { idx ->
            TrafficRouteSegment(
                startLat = 51.50 + idx * 0.04,
                startLon = -0.12,
                endLat = 51.50 + (idx + 1) * 0.04,
                endLon = -0.12,
                trafficLevel = TrafficLevel.CLEAR,
                roadName = "Station Road",
                expectedSpeedMph = 26.5f,
                freeFlowSpeedMph = 30f,
                source = "Road Profile + Time"
            )
        }

        val report = OpenTrafficService.buildTrafficReport(
            stops = emptyList(),
            trafficSegments = longClearSegments,
            routeSteps = emptyList(),
            osmScan = OsmCorridorScan(signalCount = 18, liveOsmQueried = true),
            departureTime = "10:30"
        )

        assertEquals(TrafficLevel.CLEAR, report.overallLevel)
        assertEquals(0, report.estimatedDelayMinutes)
        assertFalse(report.trafficSummary.contains("open-source", ignoreCase = true))
    }
}

