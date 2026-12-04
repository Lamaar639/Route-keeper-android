package com.example.routekeeper.data.service

import com.example.routekeeper.data.model.Coordinate
import com.example.routekeeper.data.model.GpsBreadcrumb
import com.example.routekeeper.data.model.VideoExportSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteVideoExporterTest {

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
    fun `buildCameraAndTilePlan covers full route path within tile budget in dynamic-follow mode`() {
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
        assertTrue(plan.followTileZoom >= plan.overviewTileZoom)
        assertTrue(plan.tileCoords.any { it.z == plan.followTileZoom })
        assertTrue("Expected ancestor fallback tiles for patchy networks", plan.tileCoords.any { it.z == plan.overviewTileZoom })
        // Sanity check: even over long multi-mile route, tile budget stays bounded
        assertTrue(plan.tileCoords.size <= 120)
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
