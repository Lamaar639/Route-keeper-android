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

    @Test
    fun `buildPagedStops exposes every single stop across pages without truncation`() {
        val stops = (1..25).map { i ->
            stop(id = "s$i", seq = i, delivered = i <= 3)
        }
        val draft = RouteDraft(
            id = "route-25",
            name = "Full Day Run",
            sourceName = "manifest.pdf",
            createdAt = "Today",
            stops = stops
        )

        val collectedIds = mutableListOf<String>()
        val page0 = AutoRouteMapper.buildPagedStops(draft, maxRowsAllowed = 10, requestedPage = 0, useKmh = false)
        assertEquals(0, page0.pageIndex)
        assertEquals(4, page0.totalPages)
        assertFalse(page0.hasPreviousPage)
        assertTrue(page0.hasNextPage)
        assertEquals(1, page0.rangeStartOneBased)
        assertEquals(8, page0.rangeEndOneBased)
        collectedIds.addAll(page0.items.map { it.stop.id })

        for (p in 1 until page0.totalPages) {
            val page = AutoRouteMapper.buildPagedStops(draft, maxRowsAllowed = 10, requestedPage = p, useKmh = false)
            assertEquals(p, page.pageIndex)
            assertTrue(page.hasPreviousPage)
            assertEquals(p < page.totalPages - 1, page.hasNextPage)
            collectedIds.addAll(page.items.map { it.stop.id })
        }

        assertEquals(25, collectedIds.size)
        assertEquals(25, collectedIds.toSet().size)
    }

    @Test
    fun `fitAllStops frames every route coordinate inside visible bounds and supports pan zoom and tap`() {
        val stops = listOf(
            stop(id = "s1", seq = 1, lat = 51.40, lon = -0.30),
            stop(id = "s2", seq = 2, lat = 51.60, lon = 0.05),
            stop(id = "s3", seq = 3, lat = 51.50, lon = -0.10)
        )
        val draft = RouteDraft(
            id = "route-map",
            name = "Wide London",
            sourceName = "manifest.pdf",
            createdAt = "Today",
            stops = stops
        )

        val visibleW = 700f
        val visibleH = 600f
        val anchorX = 850f
        val anchorY = 360f
        val coords = AutoMapMath.collectAllRouteCoordinates(draft)
        val cam = AutoMapMath.computeFitCameraForArea(coords, visibleW, visibleH)

        // All stops must fall cleanly within the visible rectangle centered around (anchorX, anchorY)
        coords.forEach { pt ->
            val (sx, sy) = AutoMapMath.latLonToScreen(pt.latitude, pt.longitude, cam, anchorX, anchorY)
            assertTrue("X=$sx out of visible area", sx in (anchorX - visibleW / 2f)..(anchorX + visibleW / 2f))
            assertTrue("Y=$sy out of visible area", sy in (anchorY - visibleH / 2f)..(anchorY + visibleH / 2f))
        }

        // Scroll right/up moves center and shifts projected coordinates cleanly
        val panned = AutoMapMath.panByScrollDelta(cam, distanceX = 120f, distanceY = -80f)
        val (origX, origY) = AutoMapMath.latLonToScreen(51.50, -0.10, cam, anchorX, anchorY)
        val (newX, newY) = AutoMapMath.latLonToScreen(51.50, -0.10, panned, anchorX, anchorY)
        assertEquals(origX - 120f, newX, 1.5f)
        assertEquals(origY + 80f, newY, 1.5f)

        // Zooming around a pin focus keeps that pin stationary under the focus point
        val zoomed = AutoMapMath.zoomAroundFocus(
            camera = cam,
            scaleFactor = 2.0f,
            focusX = origX,
            focusY = origY,
            anchorX = anchorX,
            anchorY = anchorY
        )
        val (zoomedPinX, zoomedPinY) = AutoMapMath.latLonToScreen(51.50, -0.10, zoomed, anchorX, anchorY)
        assertEquals(origX, zoomedPinX, 1.5f)
        assertEquals(origY, zoomedPinY, 1.5f)
        assertEquals(cam.zoom + 1.0f, zoomed.zoom, 0.05f)

        // Tap hit test picks closest rendered pin within hit radius
        val hit = AutoMapMath.findHitStop(
            x = origX + 10f,
            y = origY - 8f,
            hits = listOf(
                AutoPinHit("s1", 100f, 100f, 35f),
                AutoPinHit("s3", origX, origY, 35f)
            )
        )
        assertEquals("s3", hit)
    }

    @Test
    fun `list content signature ignores live gps breadcrumbs so scrolling never jumps`() {
        val base = RouteDraft(
            id = "route-scroll",
            name = "Morning Run",
            sourceName = "manifest.pdf",
            createdAt = "Today",
            stops = listOf(
                stop(id = "s1", seq = 1),
                stop(id = "s2", seq = 2)
            ),
            isRecordingGps = true,
            activeNavigatingStopId = "s1"
        )
        val sig1 = AutoRouteMapper.computeListContentSignature(base, useKmh = false, pageIndex = 0)

        // Adding GPS breadcrumbs or changing speed limits / traffic must NOT invalidate the list template
        val withNewGpsBreadcrumbs = base.copy(
            speedLimitMph = 40f,
            trafficSummary = "Moderate delay",
            actualTrack = listOf(
                GpsBreadcrumb("g1", 1000L, "09:00:01", 51.501, -0.120, 10f, 22f, 35f),
                GpsBreadcrumb("g2", 2000L, "09:00:02", 51.502, -0.121, 11f, 24f, 39f)
            )
        )
        val sig2 = AutoRouteMapper.computeListContentSignature(withNewGpsBreadcrumbs, useKmh = false, pageIndex = 0)
        assertEquals(sig1, sig2)

        // Marking a stop delivered or paging DOES trigger a clean template update
        val stopDelivered = withNewGpsBreadcrumbs.copy(
            stops = withNewGpsBreadcrumbs.stops.map {
                if (it.id == "s1") it.copy(delivered = true, deliveredAt = "09:05") else it
            }
        )
        val sig3 = AutoRouteMapper.computeListContentSignature(stopDelivered, useKmh = false, pageIndex = 0)
        assertFalse(sig1 == sig3)
    }

    @Test
    fun `decimateCoordinates caps large polylines while keeping start and end anchors`() {
        val dense = (0..1000).map { i -> Coordinate(51.5 + i * 0.0001, -0.1) }
        val decimated = AutoRouteMapper.decimateCoordinates(dense, maxPoints = 200)
        assertEquals(200, decimated.size)
        assertEquals(dense.first(), decimated.first())
        assertEquals(dense.last(), decimated.last())
    }
}
