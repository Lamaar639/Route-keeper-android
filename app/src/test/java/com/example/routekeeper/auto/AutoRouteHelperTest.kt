package com.example.routekeeper.auto

import com.example.routekeeper.data.model.Coordinate
import com.example.routekeeper.data.model.DeliveryStop
import com.example.routekeeper.data.model.DeliveryTimeWindow
import com.example.routekeeper.data.model.GeocodeStatus
import com.example.routekeeper.data.model.GpsBreadcrumb
import com.example.routekeeper.data.model.RouteDraft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoRouteHelperTest {

    private fun stop(
        id: String,
        seq: Int,
        dropNumber: String? = seq.toString(),
        delivered: Boolean = false,
        lat: Double? = 51.5000 + seq * 0.01,
        lon: Double? = -0.1200,
        window: DeliveryTimeWindow? = null
    ) = DeliveryStop(
        id = id,
        name = "Stop $seq",
        phone = "0770090000$seq",
        address = "$seq High Street, London",
        sourceSequence = seq,
        dropNumber = dropNumber,
        latitude = lat,
        longitude = lon,
        geocodeStatus = if (lat != null && lon != null) GeocodeStatus.LOCATED else GeocodeStatus.PENDING,
        delivered = delivered,
        deliveredAt = if (delivered) "10:15" else null,
        timeWindow = window
    )

    @Test
    fun `prioritizes undelivered stops before delivered stops and respects car limit`() {
        val stops = (1..8).map { i ->
            stop(id = "s$i", seq = i, delivered = i <= 2)
        }
        val draft = RouteDraft(
            id = "route-1",
            name = "Morning Run",
            sourceName = "manifest.pdf",
            createdAt = "Today",
            stops = stops,
            activeNavigatingStopId = "s4",
            isRecordingGps = true
        )

        val result = AutoRouteMapper.buildPrioritizedStops(draft, maxItems = 10, useKmh = false)
        assertEquals(AutoRouteMapper.MAX_CAR_LIST_ITEMS, result.size)
        assertTrue(result.all { !it.stop.delivered })
        assertEquals(listOf("s3", "s4", "s5", "s6", "s7", "s8"), result.map { it.stop.id })

        val activeItem = result.first { it.stop.id == "s4" }
        assertTrue(activeItem.isActiveNavigation)
        assertTrue(activeItem.titleText.startsWith("NAV · #4"))
        assertTrue(activeItem.subtitleText.contains("GPS Recording"))
    }

    @Test
    fun `places completed stops after remaining stops when under limit`() {
        val stops = listOf(
            stop(id = "s1", seq = 1, delivered = true),
            stop(id = "s2", seq = 2, delivered = false, window = DeliveryTimeWindow("09:00", "11:00")),
            stop(id = "s3", seq = 3, delivered = false)
        )
        val draft = RouteDraft(
            id = "route-2",
            name = "Short Run",
            sourceName = "manifest.pdf",
            createdAt = "Today",
            stops = stops
        )

        val result = AutoRouteMapper.buildPrioritizedStops(draft, maxItems = 6, useKmh = false)
        assertEquals(listOf("s2", "s3", "s1"), result.map { it.stop.id })
        assertTrue(result[0].isNextStop)
        assertTrue(result[0].titleText.startsWith("NEXT · #2"))
        assertTrue(result[0].subtitleText.contains("09:00-11:00"))
        assertEquals("✓", result[2].badge)
    }

    @Test
    fun `place marker badges are always capped to 3 characters`() {
        val longDropStop = stop(id = "s1", seq = 1, dropNumber = "12345")
        val deliveredStop = stop(id = "s2", seq = 2, dropNumber = "999", delivered = true)
        val blankDropStop = stop(id = "s3", seq = 3, dropNumber = "   ")

        assertEquals("123", AutoRouteMapper.formatBadge(longDropStop))
        assertEquals("✓", AutoRouteMapper.formatBadge(deliveredStop))
        assertEquals("•", AutoRouteMapper.formatBadge(blankDropStop))
    }

    @Test
    fun `reference coordinate prefers live gps breadcrumb then active stop then start point`() {
        val s1 = stop(id = "s1", seq = 1, lat = 51.51, lon = -0.10)
        val s2 = stop(id = "s2", seq = 2, lat = 51.52, lon = -0.11)
        val start = stop(id = "start", seq = 0, lat = 51.49, lon = -0.09)

        val withTrack = RouteDraft(
            id = "r1",
            name = "Tracked",
            sourceName = "test",
            createdAt = "Today",
            stops = listOf(s1, s2),
            startStop = start,
            activeNavigatingStopId = "s2",
            actualTrack = listOf(
                GpsBreadcrumb("b1", 1000L, "09:00:00", 51.55, -0.15, 10f, 22f, 35f)
            )
        )
        assertEquals(Coordinate(51.55, -0.15), AutoRouteMapper.resolveReferenceCoordinate(withTrack))

        val withoutTrackWithActive = withTrack.copy(actualTrack = emptyList())
        assertEquals(Coordinate(51.52, -0.11), AutoRouteMapper.resolveReferenceCoordinate(withoutTrackWithActive))

        val withoutTrackOrActive = withoutTrackWithActive.copy(activeNavigatingStopId = null)
        assertEquals(Coordinate(51.49, -0.09), AutoRouteMapper.resolveReferenceCoordinate(withoutTrackOrActive))

        val emptyCoords = RouteDraft(
            id = "r2",
            name = "Empty",
            sourceName = "test",
            createdAt = "Today",
            stops = listOf(stop(id = "u1", seq = 1, lat = null, lon = null))
        )
        assertNull(AutoRouteMapper.resolveReferenceCoordinate(emptyCoords))
    }

    @Test
    fun `distance formatting respects metric and imperial preferences`() {
        val meters = AutoRouteMapper.computeDistanceSpec(450.0, useKmh = true)
        assertEquals(AutoDistanceUnit.METERS, meters.unit)
        assertEquals("450 m", AutoRouteMapper.formatDistanceText(meters))

        val km = AutoRouteMapper.computeDistanceSpec(2500.0, useKmh = true)
        assertEquals(AutoDistanceUnit.KILOMETERS, km.unit)
        assertEquals("2.5 km", AutoRouteMapper.formatDistanceText(km))

        val smallMiles = AutoRouteMapper.computeDistanceSpec(50.0, useKmh = false)
        assertEquals(AutoDistanceUnit.MILES, smallMiles.unit)
        assertEquals("0.1 mi", AutoRouteMapper.formatDistanceText(smallMiles))

        val bigMiles = AutoRouteMapper.computeDistanceSpec(3218.688, useKmh = false)
        assertEquals(AutoDistanceUnit.MILES, bigMiles.unit)
        assertEquals("2.0 mi", AutoRouteMapper.formatDistanceText(bigMiles))
    }

    @Test
    fun `nextActionableStop selects active stop first then first undelivered`() {
        val draft = RouteDraft(
            id = "r1",
            name = "Route",
            sourceName = "test",
            createdAt = "Today",
            stops = listOf(
                stop(id = "s1", seq = 1, delivered = true),
                stop(id = "s2", seq = 2, delivered = false),
                stop(id = "s3", seq = 3, delivered = false)
            ),
            activeNavigatingStopId = "s3"
        )
        assertEquals("s3", AutoRouteMapper.nextActionableStop(draft)?.id)

        val clearedActive = draft.copy(activeNavigatingStopId = null)
        assertEquals("s2", AutoRouteMapper.nextActionableStop(clearedActive)?.id)

        val allDone = clearedActive.copy(stops = clearedActive.stops.map { it.copy(delivered = true) })
        assertNull(AutoRouteMapper.nextActionableStop(allDone))
    }
}
