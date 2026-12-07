package com.example.routekeeper.data.service

import com.example.routekeeper.data.model.Coordinate
import com.example.routekeeper.data.model.GpsBreadcrumb
import com.example.routekeeper.data.model.VideoExportSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteVideoExporterTest {

    @Test
    fun `computeTotalFrameCount and presentation timestamps match selected durationSeconds`() {
        val frames10 = RouteVideoExporter.computeTotalFrameCount(10)
        val frames40 = RouteVideoExporter.computeTotalFrameCount(40)
        val frames60 = RouteVideoExporter.computeTotalFrameCount(60)

        assertEquals(200, frames10)
        assertEquals(800, frames40)
        assertEquals(1200, frames60)

        assertEquals(0L, RouteVideoExporter.computeFramePresentationTimeNs(0))
        assertEquals(10_000_000_000L, RouteVideoExporter.computeFramePresentationTimeNs(frames10))
        assertEquals(40_000_000_000L, RouteVideoExporter.computeFramePresentationTimeNs(frames40))
        assertEquals(60_000_000_000L, RouteVideoExporter.computeFramePresentationTimeNs(frames60))
    }

    @Test
    fun `buildCameraAndTilePlan covers full viewport with bounded OSM tiles for overview mode`() {
        val settings = VideoExportSettings(
            aspectRatio = "9:16",
            resolution = "1080p",
            cameraMode = "overview"
        )
        val layout = RouteVideoExporter.computeViewportLayout(1080, 1920, settings)
        val points = listOf(
            Coordinate(53.9591, -1.0815),
            Coordinate(53.9640, -1.0720),
            Coordinate(53.9510, -1.0950)
        )
        val track = points.mapIndexed { idx, c ->
            GpsBreadcrumb(
                id = "t-$idx",
                timestampMs = idx * 1000L,
                timeLabel = "09:0$idx:00",
                latitude = c.latitude,
                longitude = c.longitude,
                speedMps = 8f,
                speedMph = 18f,
                speedKmh = 29f
            )
        }

        val plan = RouteVideoExporter.buildCameraAndTilePlan(
            allPoints = points,
            track = track,
            layout = layout,
            cameraMode = "overview"
        )

        assertTrue("Expected at least 4 OSM tiles for overview frame", plan.tileCoords.size >= 4)
        assertTrue(plan.overviewTileZoom in 11..16)
        assertTrue(plan.tileCoords.any { it.z == plan.overviewTileZoom })
        // Check that center point projects into one of the planned tiles
        val centerTileX = kotlin.math.floor(
            OsmTileLoader.lonToWorldX(plan.overviewCenter.longitude, plan.overviewTileZoom.toDouble()) / 256.0
        ).toInt()
        val centerTileY = kotlin.math.floor(
            OsmTileLoader.latToWorldY(plan.overviewCenter.latitude, plan.overviewTileZoom.toDouble()) / 256.0
        ).toInt()
        assertTrue(
            plan.tileCoords.any { it.z == plan.overviewTileZoom && it.x == centerTileX && it.y == centerTileY }
        )
    }

    @Test
    fun `buildCameraAndTilePlan locks cockpit followZoom near 17 and bounds tiles`() {
        val settings = VideoExportSettings(
            aspectRatio = "16:9",
            resolution = "1080p",
            cameraMode = "dynamic-follow"
        )
        val layout = RouteVideoExporter.computeViewportLayout(1920, 1080, settings)
        val points = (0..12).map { step ->
            Coordinate(53.940 + step * 0.005, -1.100 + step * 0.006)
        }
        val track = points.mapIndexed { idx, c ->
            GpsBreadcrumb(
                id = "b-$idx",
                timestampMs = idx * 1000L,
                timeLabel = "10:${"%02d".format(idx)}:00",
                latitude = c.latitude,
                longitude = c.longitude,
                speedMps = 11f,
                speedMph = 25f,
                speedKmh = 40f
            )
        }

        val plan = RouteVideoExporter.buildCameraAndTilePlan(
            allPoints = points,
            track = track,
            layout = layout,
            cameraMode = "dynamic-follow"
        )

        assertTrue(plan.tileCoords.isNotEmpty())
        assertTrue("Expected followZoom around 17, got ${plan.followZoom}", plan.followZoom >= 16.8)
        assertEquals(17, plan.followTileZoom)
        assertTrue(plan.followTileZoom > plan.overviewTileZoom)
        assertTrue(plan.tileCoords.any { it.z == 17 })
        assertTrue("Expected overview fallback tiles", plan.tileCoords.any { it.z == plan.overviewTileZoom })
        assertTrue("Tile budget must remain bounded (<= 280)", plan.tileCoords.size <= 280)
    }

    @Test
    fun `computeVideoCameraState transitions overview to zoom-17 tracking and back to overview`() {
        val settings = VideoExportSettings(
            aspectRatio = "9:16",
            resolution = "1080p",
            cameraMode = "dynamic-follow"
        )
        val layout = RouteVideoExporter.computeViewportLayout(1080, 1920, settings)
        val points = (0..10).map { step ->
            Coordinate(53.940 + step * 0.004, -1.100 + step * 0.005)
        }
        val track = RouteVideoExporter.buildPlannedSimulationTrack(points, speedLimitMph = 30f)
        val plan = RouteVideoExporter.buildCameraAndTilePlan(
            allPoints = points,
            track = track,
            layout = layout,
            cameraMode = "dynamic-follow"
        )

        val intro = RouteVideoExporter.computeVideoCameraState(0.04f, "dynamic-follow", plan, track)
        val zoomingIn = RouteVideoExporter.computeVideoCameraState(0.13f, "dynamic-follow", plan, track)
        val midStart = RouteVideoExporter.computeVideoCameraState(0.25f, "dynamic-follow", plan, track)
        val midEnd = RouteVideoExporter.computeVideoCameraState(0.75f, "dynamic-follow", plan, track)
        val zoomingOut = RouteVideoExporter.computeVideoCameraState(0.87f, "dynamic-follow", plan, track)
        val outro = RouteVideoExporter.computeVideoCameraState(0.96f, "dynamic-follow", plan, track)

        // Phase 1: Overview intro
        assertEquals(plan.overviewZoom, intro.viewZoom, 0.001)
        assertEquals(plan.overviewCenter.latitude, intro.centerLat, 0.0001)
        assertEquals(0f, intro.trackFraction, 0.001f)

        // Phase 2: Zooming into start of route
        assertTrue(zoomingIn.viewZoom > plan.overviewZoom && zoomingIn.viewZoom < plan.followZoom)
        assertEquals(0f, zoomingIn.trackFraction, 0.001f)

        // Phase 3: Tracking van along route at ~zoom 17
        assertEquals(plan.followZoom, midStart.viewZoom, 0.001)
        assertEquals(17, midStart.tileZoom)
        assertEquals(plan.followZoom, midEnd.viewZoom, 0.001)
        assertTrue(midEnd.trackFraction > midStart.trackFraction)
        assertTrue(midEnd.centerLat > midStart.centerLat)
        assertTrue(midEnd.centerLon > midStart.centerLon)

        // Phase 4: Zooming out at end of route
        assertTrue(zoomingOut.viewZoom > plan.overviewZoom && zoomingOut.viewZoom < plan.followZoom)
        assertEquals(1f, zoomingOut.trackFraction, 0.001f)

        // Phase 5: Overview outro showing entire completed route
        assertEquals(plan.overviewZoom, outro.viewZoom, 0.001)
        assertEquals(plan.overviewCenter.latitude, outro.centerLat, 0.0001)
        assertEquals(1f, outro.trackFraction, 0.001f)
    }

    @Test
    fun `buildPlannedSimulationTrack densifies long road segments for smooth cockpit travel`() {
        val sparseRoute = listOf(
            Coordinate(53.9400, -1.1000),
            Coordinate(53.9550, -1.0800),
            Coordinate(53.9700, -1.0600)
        )
        val simTrack = RouteVideoExporter.buildPlannedSimulationTrack(sparseRoute, speedLimitMph = 30f)

        assertTrue("Expected densified simulation breadcrumbs (> 40)", simTrack.size > 40)
        assertEquals(sparseRoute.first().latitude, simTrack.first().latitude, 0.00001)
        assertEquals(sparseRoute.last().latitude, simTrack.last().latitude, 0.00001)
    }

    @Test
    fun `computeVisibleTiles respects zoom and wraps x coordinate cleanly`() {
        val tiles = RouteVideoExporter.computeVisibleTiles(
            camCenterLat = 51.5074,
            camCenterLon = -0.1278,
            viewZoom = 14.0,
            tileZoom = 14,
            logicalW = 720f,
            logicalH = 1280f,
            safeCenterX = 360f,
            safeCenterY = 640f
        )

        assertTrue(tiles.isNotEmpty())
        val maxTile = 1 shl 14
        assertTrue(tiles.all { it.z == 14 && it.x in 0 until maxTile && it.y in 0 until maxTile })
        assertEquals(tiles.distinct(), tiles)
    }

    @Test
    fun `computeOverviewCamera zooms out when depot coordinates widen route bounds`() {
        val tightStops = listOf(
            Coordinate(53.9591, -1.0815),
            Coordinate(53.9610, -1.0790)
        )
        val withFarDepot = tightStops + Coordinate(53.8800, -1.1600)

        val (_, zoomTight) = RouteVideoExporter.computeOverviewCamera(tightStops, 720f, 800f)
        val (centerWide, zoomWide) = RouteVideoExporter.computeOverviewCamera(withFarDepot, 720f, 800f)

        assertTrue("Expected lower zoom when depot widens bounds ($zoomWide < $zoomTight)", zoomWide < zoomTight)
        assertTrue(centerWide.latitude < 53.95)
    }
}
