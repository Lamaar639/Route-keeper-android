package com.example.routekeeper.data.service

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.example.routekeeper.data.model.Coordinate
import com.example.routekeeper.data.model.DeliveryStop
import com.example.routekeeper.data.model.GpsBreadcrumb
import com.example.routekeeper.data.model.VideoExportSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class ExportedVideoResult(
    val file: File,
    val filename: String,
    val durationSeconds: Int,
    val sampleCount: Int,
    val maxSpeedMph: Float,
    val speedingCount: Int
)

internal data class VideoTileCoord(
    val z: Int,
    val x: Int,
    val y: Int
)

internal data class VideoCameraPlan(
    val overviewCenter: Coordinate,
    val overviewZoom: Double,
    val overviewTileZoom: Int,
    val followZoom: Double,
    val followTileZoom: Int,
    val tileCoords: List<VideoTileCoord>
)

internal data class VideoCameraState(
    val centerLat: Double,
    val centerLon: Double,
    val viewZoom: Double,
    val tileZoom: Int,
    val trackFraction: Float
)

internal data class VideoViewportLayout(
    val scale: Float,
    val logicalW: Float,
    val logicalH: Float,
    val hudBottom: Float,
    val panelTop: Float,
    val panelBottom: Float,
    val mapTop: Float,
    val mapBottom: Float,
    val safeCenterX: Float,
    val safeCenterY: Float,
    val safeWidth: Float,
    val safeHeight: Float,
    val hasBottomOverlay: Boolean
)

object RouteVideoExporter {

    private const val MIME_TYPE = MediaFormat.MIMETYPE_VIDEO_AVC
    internal const val FPS = 20
    private const val I_FRAME_INTERVAL = 1
    private const val TILE_SIZE = 256.0
    private const val MAX_VIDEO_TILES = 280
    private const val FOLLOW_TARGET_ZOOM = 17.0
    private const val INTRO_OVERVIEW_END = 0.08f
    private const val ZOOM_IN_END = 0.18f
    private const val ZOOM_OUT_START = 0.82f
    private const val OUTRO_OVERVIEW_START = 0.92f

    internal fun computeTotalFrameCount(durationSeconds: Int, fps: Int = FPS): Int =
        (durationSeconds.coerceIn(5, 60) * fps).coerceIn(100, 1200)

    internal fun computeFramePresentationTimeNs(frameIdx: Int, fps: Int = FPS): Long =
        frameIdx.toLong() * 1_000_000_000L / fps.toLong()

    internal fun computeViewportLayout(
        width: Int,
        height: Int,
        settings: VideoExportSettings
    ): VideoViewportLayout {
        val scale = min(width, height) / 720f
        val logicalW = width / scale
        val logicalH = height / scale
        val hasBottomOverlay = settings.showSpeedTelemetry || settings.showSpeedometer
        val hasFooterBar = settings.showScrubBar || settings.showWatermark

        val hudBottom = if (settings.showCockpitHud) 120f else 20f
        val panelBottom = logicalH - (if (hasFooterBar) 48f else 20f)
        val panelHeight = when {
            settings.showSpeedometer && settings.showSpeedTelemetry -> if (logicalH <= 740f) 204f else 238f
            settings.showSpeedTelemetry -> if (logicalH <= 740f) 160f else 188f
            settings.showSpeedometer -> 108f
            else -> 0f
        }
        val panelTop = if (hasBottomOverlay) panelBottom - panelHeight else panelBottom

        val mapTop = hudBottom + 16f
        val mapBottom = max(mapTop + 140f, if (hasBottomOverlay) panelTop - 16f else panelBottom - 8f)
        val safeWidth = max(logicalW * 0.88f, 220f)
        val safeHeight = max(mapBottom - mapTop, 140f)

        return VideoViewportLayout(
            scale = scale,
            logicalW = logicalW,
            logicalH = logicalH,
            hudBottom = hudBottom,
            panelTop = panelTop,
            panelBottom = panelBottom,
            mapTop = mapTop,
            mapBottom = mapBottom,
            safeCenterX = logicalW / 2f,
            safeCenterY = (mapTop + mapBottom) / 2f,
            safeWidth = safeWidth,
            safeHeight = safeHeight,
            hasBottomOverlay = hasBottomOverlay
        )
    }

    internal fun computeOverviewCamera(
        points: List<Coordinate>,
        safeWidth: Float,
        safeHeight: Float
    ): Pair<Coordinate, Double> {
        if (points.isEmpty()) {
            return Coordinate(51.5074, -0.1278) to 13.0
        }
        val minLat = points.minOf { it.latitude }
        val maxLat = points.maxOf { it.latitude }
        val minLon = points.minOf { it.longitude }
        val maxLon = points.maxOf { it.longitude }
        val center = Coordinate((minLat + maxLat) / 2.0, (minLon + maxLon) / 2.0)

        if (points.size == 1 || (abs(maxLat - minLat) < 0.0004 && abs(maxLon - minLon) < 0.0004)) {
            return center to 15.6
        }

        val targetW = max(safeWidth.toDouble(), 240.0) * 0.82
        val targetH = max(safeHeight.toDouble(), 160.0) * 0.80

        var step = 16.5
        while (step >= 8.0) {
            val dx = abs(OsmTileLoader.lonToWorldX(maxLon, step) - OsmTileLoader.lonToWorldX(minLon, step))
            val dy = abs(OsmTileLoader.latToWorldY(minLat, step) - OsmTileLoader.latToWorldY(maxLat, step))
            if (dx <= targetW && dy <= targetH) {
                return center to step
            }
            step -= 0.15
        }
        return center to 8.0
    }

    internal fun computeVisibleTiles(
        camCenterLat: Double,
        camCenterLon: Double,
        viewZoom: Double,
        tileZoom: Int,
        logicalW: Float,
        logicalH: Float,
        safeCenterX: Float,
        safeCenterY: Float
    ): List<VideoTileCoord> {
        val z = tileZoom.coerceIn(0, 18)
        val maxTile = 1 shl z
        val zoomFactor = 2.0.pow(viewZoom - z.toDouble())
        val camWorldX = OsmTileLoader.lonToWorldX(camCenterLon, z.toDouble())
        val camWorldY = OsmTileLoader.latToWorldY(camCenterLat, z.toDouble())

        val worldLeft = camWorldX + (0.0 - safeCenterX) / zoomFactor
        val worldRight = camWorldX + (logicalW.toDouble() - safeCenterX) / zoomFactor
        val worldTop = camWorldY + (0.0 - safeCenterY) / zoomFactor
        val worldBottom = camWorldY + (logicalH.toDouble() - safeCenterY) / zoomFactor

        val minTx = floor(worldLeft / TILE_SIZE).toInt()
        val maxTx = floor(worldRight / TILE_SIZE).toInt()
        val minTy = floor(worldTop / TILE_SIZE).toInt().coerceIn(0, maxTile - 1)
        val maxTy = floor(worldBottom / TILE_SIZE).toInt().coerceIn(0, maxTile - 1)

        if (minTx > maxTx || minTy > maxTy) return emptyList()
        val result = ArrayList<VideoTileCoord>((maxTx - minTx + 1) * (maxTy - minTy + 1))
        for (ty in minTy..maxTy) {
            for (rawTx in minTx..maxTx) {
                val wrappedX = ((rawTx % maxTile) + maxTile) % maxTile
                result.add(VideoTileCoord(z = z, x = wrappedX, y = ty))
            }
        }
        return result
    }

    internal fun buildCameraAndTilePlan(
        allPoints: List<Coordinate>,
        track: List<GpsBreadcrumb>,
        layout: VideoViewportLayout,
        cameraMode: String
    ): VideoCameraPlan {
        val (overviewCenter, overviewZoom) = computeOverviewCamera(
            points = allPoints,
            safeWidth = layout.safeWidth,
            safeHeight = layout.safeHeight
        )
        val overviewTileZoom = overviewZoom.roundToInt().coerceIn(8, 16)

        val isDynamic = cameraMode == "dynamic-follow" && track.size >= 2
        val followZoom = if (isDynamic) {
            max(overviewZoom + 2.0, FOLLOW_TARGET_ZOOM).coerceIn(16.8, 17.4)
        } else {
            overviewZoom
        }
        val followTileZoom = followZoom.roundToInt().coerceIn(8, 17)

        val uniqueTiles = LinkedHashSet<VideoTileCoord>()

        fun addTileBudgeted(tile: VideoTileCoord) {
            if (uniqueTiles.size < MAX_VIDEO_TILES) {
                uniqueTiles.add(tile)
            }
        }

        // 1. Always collect overview tiles (plus zoom - 1 backup) so overview intro/outro & zooming never leave gaps
        val overviewTiles = computeVisibleTiles(
            camCenterLat = overviewCenter.latitude,
            camCenterLon = overviewCenter.longitude,
            viewZoom = overviewZoom,
            tileZoom = overviewTileZoom,
            logicalW = layout.logicalW,
            logicalH = layout.logicalH,
            safeCenterX = layout.safeCenterX,
            safeCenterY = layout.safeCenterY
        )
        overviewTiles.forEach { addTileBudgeted(it) }
        if (overviewTileZoom > 8) {
            val backupZoom = overviewTileZoom - 1
            for (t in overviewTiles) {
                addTileBudgeted(VideoTileCoord(z = backupZoom, x = t.x / 2, y = t.y / 2))
            }
        }

        if (isDynamic) {
            // 2. Intermediate zoom-in / zoom-out tiles around start & end points for crisp transitions
            val endpoints = listOf(track.first(), track.last())
            for (z in (overviewTileZoom + 1) until followTileZoom) {
                val maxTile = 1 shl z
                for (pt in endpoints) {
                    val cx = floor(OsmTileLoader.lonToWorldX(pt.longitude, z.toDouble()) / TILE_SIZE).toInt()
                    val cy = floor(OsmTileLoader.latToWorldY(pt.latitude, z.toDouble()) / TILE_SIZE).toInt()
                    for (dy in -1..1) {
                        val ty = (cy + dy).coerceIn(0, maxTile - 1)
                        for (dx in -1..1) {
                            val wrappedX = (((cx + dx) % maxTile) + maxTile) % maxTile
                            addTileBudgeted(VideoTileCoord(z = z, x = wrappedX, y = ty))
                        }
                    }
                }
            }

            // 3. Route corridor tiles at z15 (or followTileZoom - 1) so long routes have high-detail fallback everywhere
            val corridorZoom = min(15, followTileZoom - 1).coerceAtLeast(overviewTileZoom)
            if (corridorZoom > overviewTileZoom) {
                val corridorSteps = 24
                for (s in 0 until corridorSteps) {
                    val floatIdx = (s.toDouble() / max(1, corridorSteps - 1)) * (track.size - 1)
                    val idx = floatIdx.toInt().coerceIn(0, track.lastIndex)
                    val pt = track[idx]
                    computeVisibleTiles(
                        camCenterLat = pt.latitude,
                        camCenterLon = pt.longitude,
                        viewZoom = corridorZoom.toDouble(),
                        tileZoom = corridorZoom,
                        logicalW = layout.logicalW,
                        logicalH = layout.logicalH,
                        safeCenterX = layout.safeCenterX,
                        safeCenterY = layout.safeCenterY
                    ).forEach { addTileBudgeted(it) }
                }
            }

            // 4. Collect zoom-17 street tiles: prioritize core 3x3 corridor around the van, then fill viewport edges
            val sampleSteps = 72
            val coreZ17Tiles = LinkedHashSet<VideoTileCoord>()
            val fullZ17Tiles = LinkedHashSet<VideoTileCoord>()
            val maxZ17Tile = 1 shl followTileZoom
            for (s in 0 until sampleSteps) {
                val floatIdx = (s.toDouble() / max(1, sampleSteps - 1)) * (track.size - 1)
                val idx = floatIdx.toInt().coerceIn(0, track.lastIndex)
                val nextIdx = min(idx + 1, track.lastIndex)
                val frac = floatIdx - idx
                val a = track[idx]
                val b = track[nextIdx]
                val interpLat = a.latitude + (b.latitude - a.latitude) * frac
                val interpLon = a.longitude + (b.longitude - a.longitude) * frac

                val cx = floor(OsmTileLoader.lonToWorldX(interpLon, followTileZoom.toDouble()) / TILE_SIZE).toInt()
                val cy = floor(OsmTileLoader.latToWorldY(interpLat, followTileZoom.toDouble()) / TILE_SIZE).toInt()
                for (dy in -1..1) {
                    val ty = (cy + dy).coerceIn(0, maxZ17Tile - 1)
                    for (dx in -1..1) {
                        val wrappedX = (((cx + dx) % maxZ17Tile) + maxZ17Tile) % maxZ17Tile
                        coreZ17Tiles.add(VideoTileCoord(z = followTileZoom, x = wrappedX, y = ty))
                    }
                }

                fullZ17Tiles.addAll(
                    computeVisibleTiles(
                        camCenterLat = interpLat,
                        camCenterLon = interpLon,
                        viewZoom = followZoom,
                        tileZoom = followTileZoom,
                        logicalW = layout.logicalW,
                        logicalH = layout.logicalH,
                        safeCenterX = layout.safeCenterX,
                        safeCenterY = layout.safeCenterY
                    )
                )
            }

            val remainingForCore = (MAX_VIDEO_TILES - uniqueTiles.size).coerceAtLeast(0)
            if (coreZ17Tiles.size <= remainingForCore) {
                coreZ17Tiles.forEach { addTileBudgeted(it) }
            } else if (remainingForCore > 0) {
                val coreList = coreZ17Tiles.toList()
                val stride = coreList.size.toDouble() / remainingForCore.toDouble()
                for (i in 0 until remainingForCore) {
                    val pick = (i * stride).toInt().coerceIn(0, coreList.lastIndex)
                    addTileBudgeted(coreList[pick])
                }
            }
            for (tile in fullZ17Tiles) {
                if (uniqueTiles.size >= MAX_VIDEO_TILES) break
                uniqueTiles.add(tile)
            }
        }

        return VideoCameraPlan(
            overviewCenter = overviewCenter,
            overviewZoom = overviewZoom,
            overviewTileZoom = overviewTileZoom,
            followZoom = followZoom,
            followTileZoom = followTileZoom,
            tileCoords = uniqueTiles.toList()
        )
    }

    internal fun computeVideoCameraState(
        progress: Float,
        cameraMode: String,
        cameraPlan: VideoCameraPlan,
        track: List<GpsBreadcrumb>
    ): VideoCameraState {
        val p = progress.coerceIn(0f, 1f)
        val isDynamic = cameraMode == "dynamic-follow" && track.size >= 2
        if (!isDynamic) {
            return VideoCameraState(
                centerLat = cameraPlan.overviewCenter.latitude,
                centerLon = cameraPlan.overviewCenter.longitude,
                viewZoom = cameraPlan.overviewZoom,
                tileZoom = cameraPlan.overviewTileZoom,
                trackFraction = p
            )
        }

        val trackFraction = when {
            p <= ZOOM_IN_END -> 0f
            p >= ZOOM_OUT_START -> 1f
            else -> ((p - ZOOM_IN_END) / (ZOOM_OUT_START - ZOOM_IN_END)).coerceIn(0f, 1f)
        }

        val totalPts = track.size
        val floatIdx = trackFraction * (totalPts - 1)
        val curIdx = floatIdx.toInt().coerceIn(0, totalPts - 1)
        val nextIdx = min(curIdx + 1, totalPts - 1)
        val frac = floatIdx - curIdx
        val a = track[curIdx]
        val b = track[nextIdx]
        val curLat = a.latitude + (b.latitude - a.latitude) * frac
        val curLon = a.longitude + (b.longitude - a.longitude) * frac

        return when {
            p <= INTRO_OVERVIEW_END -> VideoCameraState(
                centerLat = cameraPlan.overviewCenter.latitude,
                centerLon = cameraPlan.overviewCenter.longitude,
                viewZoom = cameraPlan.overviewZoom,
                tileZoom = cameraPlan.overviewTileZoom,
                trackFraction = 0f
            )
            p < ZOOM_IN_END -> {
                val u = ((p - INTRO_OVERVIEW_END) / (ZOOM_IN_END - INTRO_OVERVIEW_END)).coerceIn(0f, 1f)
                val (lat, lon, zoom) = interpolateZoomAndPan(
                    overviewCenter = cameraPlan.overviewCenter,
                    overviewZoom = cameraPlan.overviewZoom,
                    targetLat = track.first().latitude,
                    targetLon = track.first().longitude,
                    targetZoom = cameraPlan.followZoom,
                    zoomProgress = u
                )
                VideoCameraState(
                    centerLat = lat,
                    centerLon = lon,
                    viewZoom = zoom,
                    tileZoom = zoom.roundToInt().coerceIn(8, 17),
                    trackFraction = 0f
                )
            }
            p <= ZOOM_OUT_START -> VideoCameraState(
                centerLat = curLat,
                centerLon = curLon,
                viewZoom = cameraPlan.followZoom,
                tileZoom = cameraPlan.followTileZoom,
                trackFraction = trackFraction
            )
            p < OUTRO_OVERVIEW_START -> {
                val u = 1f - ((p - ZOOM_OUT_START) / (OUTRO_OVERVIEW_START - ZOOM_OUT_START)).coerceIn(0f, 1f)
                val (lat, lon, zoom) = interpolateZoomAndPan(
                    overviewCenter = cameraPlan.overviewCenter,
                    overviewZoom = cameraPlan.overviewZoom,
                    targetLat = track.last().latitude,
                    targetLon = track.last().longitude,
                    targetZoom = cameraPlan.followZoom,
                    zoomProgress = u
                )
                VideoCameraState(
                    centerLat = lat,
                    centerLon = lon,
                    viewZoom = zoom,
                    tileZoom = zoom.roundToInt().coerceIn(8, 17),
                    trackFraction = 1f
                )
            }
            else -> VideoCameraState(
                centerLat = cameraPlan.overviewCenter.latitude,
                centerLon = cameraPlan.overviewCenter.longitude,
                viewZoom = cameraPlan.overviewZoom,
                tileZoom = cameraPlan.overviewTileZoom,
                trackFraction = 1f
            )
        }
    }

    private fun interpolateZoomAndPan(
        overviewCenter: Coordinate,
        overviewZoom: Double,
        targetLat: Double,
        targetLon: Double,
        targetZoom: Double,
        zoomProgress: Float
    ): Triple<Double, Double, Double> {
        val t = zoomProgress.coerceIn(0f, 1f).toDouble()
        val eased = t * t * (3.0 - 2.0 * t)
        val z = overviewZoom + (targetZoom - overviewZoom) * eased
        val dzTotal = targetZoom - overviewZoom
        val panT = if (dzTotal > 0.05) {
            val num = 1.0 - 2.0.pow(-(z - overviewZoom))
            val den = 1.0 - 2.0.pow(-dzTotal)
            (num / den).coerceIn(0.0, 1.0)
        } else {
            eased
        }
        val lat = overviewCenter.latitude + (targetLat - overviewCenter.latitude) * panT
        val lon = overviewCenter.longitude + (targetLon - overviewCenter.longitude) * panT
        return Triple(lat, lon, z)
    }

    internal fun buildPlannedSimulationTrack(
        baseCoords: List<Coordinate>,
        speedLimitMph: Float
    ): List<GpsBreadcrumb> {
        if (baseCoords.isEmpty()) return emptyList()
        if (baseCoords.size == 1) {
            val c = baseCoords.first()
            return listOf(
                GpsBreadcrumb(
                    id = "sim-0",
                    timestampMs = 0L,
                    timeLabel = "09:00:00",
                    latitude = c.latitude,
                    longitude = c.longitude,
                    speedMps = 8.94f,
                    speedMph = 20f,
                    speedKmh = 32.2f,
                    speedLimitMph = speedLimitMph,
                    isSpeeding = false
                )
            )
        }

        val segLengths = DoubleArray(baseCoords.size - 1)
        var totalMeters = 0.0
        for (i in 0 until baseCoords.lastIndex) {
            val d = haversineMeters(baseCoords[i], baseCoords[i + 1])
            segLengths[i] = d
            totalMeters += d
        }

        val stepMeters = max(25.0, totalMeters / 320.0)
        val resampled = ArrayList<Coordinate>(baseCoords.size * 2)
        resampled.add(baseCoords.first())
        for (i in 0 until baseCoords.lastIndex) {
            val a = baseCoords[i]
            val b = baseCoords[i + 1]
            val d = segLengths[i]
            val subSteps = if (d > stepMeters) ceil(d / stepMeters).toInt().coerceAtLeast(1) else 1
            for (s in 1..subSteps) {
                val f = s.toDouble() / subSteps.toDouble()
                resampled.add(
                    Coordinate(
                        latitude = a.latitude + (b.latitude - a.latitude) * f,
                        longitude = a.longitude + (b.longitude - a.longitude) * f
                    )
                )
            }
        }

        var cumDist = 0.0
        return resampled.mapIndexed { idx, c ->
            if (idx > 0) cumDist += haversineMeters(resampled[idx - 1], c)
            val elapsedSec = (cumDist / 8.94).roundToInt()
            val hrs = 9 + (elapsedSec / 3600)
            val mins = (elapsedSec % 3600) / 60
            val secs = elapsedSec % 60
            GpsBreadcrumb(
                id = "sim-$idx",
                timestampMs = elapsedSec * 1000L,
                timeLabel = String.format(Locale.US, "%02d:%02d:%02d", hrs % 24, mins, secs),
                latitude = c.latitude,
                longitude = c.longitude,
                speedMps = 8.94f,
                speedMph = 20f,
                speedKmh = 32.2f,
                speedLimitMph = speedLimitMph,
                isSpeeding = false
            )
        }
    }

    private fun haversineMeters(a: Coordinate, b: Coordinate): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(b.latitude - a.latitude)
        val dLon = Math.toRadians(b.longitude - a.longitude)
        val lat1 = Math.toRadians(a.latitude)
        val lat2 = Math.toRadians(b.latitude)
        val sinLat = sin(dLat / 2.0)
        val sinLon = sin(dLon / 2.0)
        val h = sinLat * sinLat + cos(lat1) * cos(lat2) * sinLon * sinLon
        return 2.0 * r * atan2(sqrt(h), sqrt(max(0.0, 1.0 - h)))
    }

    suspend fun exportRouteVideo(
        context: Context,
        routeName: String,
        stops: List<DeliveryStop>,
        startStop: DeliveryStop? = null,
        endStop: DeliveryStop? = null,
        plannedPath: List<Coordinate>,
        actualTrack: List<GpsBreadcrumb>,
        speedLimitMph: Float,
        useKmh: Boolean,
        settings: VideoExportSettings,
        onProgress: (Float, String) -> Unit
    ): ExportedVideoResult = withContext(Dispatchers.IO) {
        val useActual = settings.videoSource == "actual" && actualTrack.size >= 2

        val (rawW, rawH, bitrate) = when (settings.resolution) {
            "4K" -> when (settings.aspectRatio) {
                "16:9" -> Triple(3840, 2160, 24_000_000)
                "1:1" -> Triple(2160, 2160, 22_000_000)
                else -> Triple(2160, 3840, 22_000_000)
            }
            "2.5k" -> when (settings.aspectRatio) {
                "16:9" -> Triple(2560, 1440, 12_000_000)
                "1:1" -> Triple(1440, 1440, 10_000_000)
                else -> Triple(1440, 2560, 10_000_000)
            }
            "1080p" -> when (settings.aspectRatio) {
                "16:9" -> Triple(1920, 1080, 6_000_000)
                "1:1" -> Triple(1080, 1080, 5_000_000)
                else -> Triple(1080, 1920, 5_000_000)
            }
            else -> when (settings.aspectRatio) {
                "16:9" -> Triple(1280, 720, 2_400_000)
                "1:1" -> Triple(720, 720, 2_000_000)
                else -> Triple(720, 1280, 2_000_000)
            }
        }
        val width = rawW
        val height = rawH

        val exportsDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val safeName = routeName.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(28)
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val suffix = if (useActual) "incident_actual_gps" else "planned_route"
        val filename = "${safeName}_${suffix}_$stamp.mp4"
        val outFile = File(exportsDir, filename)

        val totalFrames = computeTotalFrameCount(settings.durationSeconds)

        // Build coordinate bounds covering depots, stops, planned path, and actual GPS track
        val allPoints = mutableListOf<Coordinate>()
        startStop?.let { if (it.latitude != null && it.longitude != null) allPoints.add(Coordinate(it.latitude, it.longitude)) }
        stops.forEach { if (it.latitude != null && it.longitude != null) allPoints.add(Coordinate(it.latitude, it.longitude)) }
        endStop?.let { if (it.latitude != null && it.longitude != null) allPoints.add(Coordinate(it.latitude, it.longitude)) }
        allPoints.addAll(plannedPath)
        actualTrack.forEach { allPoints.add(Coordinate(it.latitude, it.longitude)) }

        if (allPoints.isEmpty()) {
            allPoints.add(Coordinate(51.5074, -0.1278))
        }

        // Prepare track points to animate along
        val trackBreadcrumbs: List<GpsBreadcrumb> = if (useActual) {
            actualTrack
        } else {
            val baseCoords = if (plannedPath.size >= 2) {
                plannedPath
            } else {
                buildList {
                    startStop?.let { if (it.latitude != null && it.longitude != null) add(Coordinate(it.latitude, it.longitude)) }
                    stops.forEach { if (it.latitude != null && it.longitude != null) add(Coordinate(it.latitude, it.longitude)) }
                    endStop?.let { if (it.latitude != null && it.longitude != null) add(Coordinate(it.latitude, it.longitude)) }
                }
            }
            buildPlannedSimulationTrack(baseCoords = baseCoords, speedLimitMph = speedLimitMph)
        }

        val layout = computeViewportLayout(width, height, settings)
        val cameraPlan = buildCameraAndTilePlan(
            allPoints = allPoints,
            track = trackBreadcrumbs,
            layout = layout,
            cameraMode = settings.cameraMode
        )

        // Pre-fetch & cache all visible OpenStreetMap street tiles so every frame paints crisp roads & labels
        val loadedTiles = preloadTilesForVideo(
            context = context.applicationContext,
            coords = cameraPlan.tileCoords,
            onProgress = onProgress
        )

        onProgress(0.18f, "Configuring MP4 video encoder (${width}x$height)...")

        val maxSpeedRecorded = if (actualTrack.isNotEmpty()) actualTrack.maxOf { it.speedMph } else 0f
        val speedingCount = actualTrack.count { it.isSpeeding || it.speedMph > it.speedLimitMph }

        val encoderDispatcher = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "RouteVideoEncoder").apply { isDaemon = true }
        }.asCoroutineDispatcher()

        try {
            withContext(encoderDispatcher) {
                var codec: MediaCodec? = null
                var muxer: MediaMuxer? = null
                var inputSurface: android.view.Surface? = null
                var blitter: EglSurfaceBlitter? = null
                var frameBitmap: Bitmap? = null
                var muxerStarted = false
                var trackIndex = -1

                try {
                    val format = MediaFormat.createVideoFormat(MIME_TYPE, width, height).apply {
                        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                        setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                        setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
                        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, I_FRAME_INTERVAL)
                    }

                    codec = MediaCodec.createEncoderByType(MIME_TYPE)
                    codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    inputSurface = codec.createInputSurface()
                    codec.start()

                    blitter = EglSurfaceBlitter(inputSurface = inputSurface, width = width, height = height)
                    frameBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    val frameCanvas = Canvas(frameBitmap)

                    muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                    val bufferInfo = MediaCodec.BufferInfo()

                    val painter = VideoFramePainter(
                        layout = layout,
                        routeName = routeName,
                        stops = stops,
                        startStop = startStop,
                        endStop = endStop,
                        plannedPath = plannedPath,
                        track = trackBreadcrumbs,
                        useActual = useActual,
                        speedLimitMph = speedLimitMph,
                        useKmh = useKmh,
                        settings = settings,
                        cameraPlan = cameraPlan,
                        tileCache = loadedTiles
                    )

                    for (frameIdx in 0..totalFrames) {
                        coroutineContext.ensureActive()

                        val progress = frameIdx.toFloat() / totalFrames.toFloat()
                        painter.drawFrame(frameCanvas, progress)
                        val ptsNs = computeFramePresentationTimeNs(frameIdx)
                        blitter.submitFrame(frameBitmap, ptsNs)

                        // Drain encoded frames
                        drainEncoder(codec, muxer, bufferInfo, endOfStream = false, trackIndexRef = { trackIndex }, onTrackAdded = { idx ->
                            trackIndex = idx
                            muxer.start()
                            muxerStarted = true
                        }, isMuxerStarted = { muxerStarted })

                        if (frameIdx % 10 == 0 || frameIdx == totalFrames) {
                            val pct = 0.20f + (progress * 0.76f)
                            val stage = when {
                                useActual && progress < 0.3f -> "Rendering OSM street tiles & GPS track (${(progress * 100).toInt()}%)..."
                                useActual -> "Embedding speed telemetry & map overlays (${(progress * 100).toInt()}%)..."
                                else -> "Rendering planned route over OSM map (${(progress * 100).toInt()}%)..."
                            }
                            onProgress(pct, stage)
                        }
                    }

                    codec.signalEndOfInputStream()
                    onProgress(0.97f, "Finalizing MP4 video container...")
                    drainEncoder(codec, muxer, bufferInfo, endOfStream = true, trackIndexRef = { trackIndex }, onTrackAdded = { idx ->
                        trackIndex = idx
                        muxer.start()
                        muxerStarted = true
                    }, isMuxerStarted = { muxerStarted })
                } catch (t: Throwable) {
                    outFile.delete()
                    throw t
                } finally {
                    try {
                        blitter?.release()
                    } catch (_: Exception) {
                    }
                    try {
                        frameBitmap?.recycle()
                    } catch (_: Exception) {
                    }
                    try {
                        codec?.stop()
                    } catch (_: Exception) {
                    }
                    try {
                        codec?.release()
                    } catch (_: Exception) {
                    }
                    try {
                        inputSurface?.release()
                    } catch (_: Exception) {
                    }
                    try {
                        if (muxerStarted) muxer?.stop()
                    } catch (_: Exception) {
                    }
                    try {
                        muxer?.release()
                    } catch (_: Exception) {
                    }
                }
            }
        } finally {
            runCatching { encoderDispatcher.close() }
        }

        onProgress(1f, "Video ready for incident review & sharing.")
        ExportedVideoResult(
            file = outFile,
            filename = filename,
            durationSeconds = settings.durationSeconds.coerceIn(5, 60),
            sampleCount = actualTrack.size,
            maxSpeedMph = maxSpeedRecorded,
            speedingCount = speedingCount
        )
    }

    private suspend fun preloadTilesForVideo(
        context: Context,
        coords: List<VideoTileCoord>,
        onProgress: (Float, String) -> Unit
    ): Map<String, Bitmap> {
        if (coords.isEmpty()) return emptyMap()
        val result = HashMap<String, Bitmap>(coords.size)
        val total = coords.size
        var completed = 0

        onProgress(0.03f, "Loading street map tiles (0/$total)...")
        for (batch in coords.chunked(10)) {
            coroutineContext.ensureActive()
            val loadedBatch = coroutineScope {
                batch.map { tile ->
                    async {
                        val bmp = OsmTileLoader.loadTile(
                            context = context,
                            z = tile.z,
                            x = tile.x,
                            y = tile.y,
                            lowDetail = false
                        )
                        tile to bmp
                    }
                }.awaitAll()
            }
            for ((tile, bmp) in loadedBatch) {
                completed++
                if (bmp != null && !bmp.isRecycled) {
                    result[tileKey(tile.z, tile.x, tile.y)] = bmp
                }
            }
            val pct = 0.03f + (completed.toFloat() / total.toFloat()) * 0.14f
            onProgress(pct, "Loading street map tiles ($completed/$total)...")
        }
        return result
    }

    private fun tileKey(z: Int, x: Int, y: Int): String = "$z/$x/$y"

    private fun drainEncoder(
        codec: MediaCodec,
        muxer: MediaMuxer,
        bufferInfo: MediaCodec.BufferInfo,
        endOfStream: Boolean,
        trackIndexRef: () -> Int,
        onTrackAdded: (Int) -> Unit,
        isMuxerStarted: () -> Boolean
    ) {
        val timeoutUs = if (endOfStream) 10_000L else 0L
        var emptyTries = 0
        while (true) {
            val status = codec.dequeueOutputBuffer(bufferInfo, timeoutUs)
            if (status == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!endOfStream) break
                emptyTries++
                if (emptyTries > 150) break
            } else if (status == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                emptyTries = 0
                if (!isMuxerStarted()) {
                    val newIdx = muxer.addTrack(codec.outputFormat)
                    onTrackAdded(newIdx)
                }
            } else if (status >= 0) {
                emptyTries = 0
                val encodedData = codec.getOutputBuffer(status)
                if (encodedData != null) {
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                        bufferInfo.size = 0
                    }
                    if (bufferInfo.size > 0 && isMuxerStarted()) {
                        encodedData.position(bufferInfo.offset)
                        encodedData.limit(bufferInfo.offset + bufferInfo.size)
                        muxer.writeSampleData(trackIndexRef(), encodedData, bufferInfo)
                    }
                }
                codec.releaseOutputBuffer(status, false)
                if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    break
                }
            }
        }
    }

    fun saveVideoToDeviceGallery(context: Context, file: File): Uri? {
        if (!file.exists()) return null
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, file.name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/RouteKeeper")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
        }

        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        return try {
            val outStream = resolver.openOutputStream(uri)
                ?: throw IllegalStateException("Unable to open gallery video output stream")
            outStream.use { out ->
                FileInputStream(file).use { input ->
                    input.copyTo(out)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            uri
        } catch (_: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            null
        }
    }

    fun shareVideoFile(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "RouteKeeper Incident & Speed Telemetry Video")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Share Route Video"))
    }
}

private class VideoFramePainter(
    private val layout: VideoViewportLayout,
    private val routeName: String,
    private val stops: List<DeliveryStop>,
    private val startStop: DeliveryStop?,
    private val endStop: DeliveryStop?,
    private val plannedPath: List<Coordinate>,
    private val track: List<GpsBreadcrumb>,
    private val useActual: Boolean,
    private val speedLimitMph: Float,
    private val useKmh: Boolean,
    private val settings: VideoExportSettings,
    private val cameraPlan: VideoCameraPlan,
    private val tileCache: Map<String, Bitmap>
) {
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#EEF2EA") }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#DCE4D4")
        strokeWidth = 2f
    }
    private val tilePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        isDither = true
    }
    private val plannedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#2563EB")
        strokeWidth = 7f
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val trackSafePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#10B981")
        strokeWidth = 10f
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val trackNearPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F59E0B")
        strokeWidth = 10f
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val trackSpeedingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#EF4444")
        strokeWidth = 12f
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val hudCardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(232, 26, 46, 39)
    }
    private val alertCardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(240, 220, 38, 38)
    }
    private val whiteTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val mintTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#D5EA83")
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val pinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1E453B")
    }
    private val pinRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
    }
    private val vanPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1E453B")
    }
    private val headlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(120, 250, 204, 21)
    }
    private val labelBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(232, 255, 255, 255)
    }
    private val labelTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1A2E27")
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val osmBadgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(190, 255, 255, 255)
    }
    private val osmBadgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1F2937")
        textSize = 11f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
    }
    private val slotBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#4F46E5")
    }
    private val limitLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(190, 255, 255, 255)
        strokeWidth = 2.5f
        style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(8f, 6f), 0f)
    }
    private val graphLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#D5EA83")
        strokeWidth = 4f
        style = Paint.Style.STROKE
    }
    private val barTrackPaint = Paint().apply {
        color = Color.argb(90, 255, 255, 255)
        strokeWidth = 6f
        strokeCap = Paint.Cap.ROUND
    }
    private val barFillPaint = Paint().apply {
        color = Color.parseColor("#D5EA83")
        strokeWidth = 6f
        strokeCap = Paint.Cap.ROUND
    }

    private val peakTrackLimit = if (track.isNotEmpty()) max(track.maxOf { it.speedLimitMph }, speedLimitMph) else speedLimitMph
    private val maxGraphSpeed = if (track.isNotEmpty()) max(peakTrackLimit * 1.35f, track.maxOf { it.speedMph } + 5f) else peakTrackLimit * 1.35f

    private val srcRect = Rect()
    private val dstRect = RectF()

    fun drawFrame(canvas: Canvas, progress: Float) {
        val logicalW = layout.logicalW
        val logicalH = layout.logicalH
        val hudBottom = layout.hudBottom
        val panelTop = layout.panelTop
        val panelBottom = layout.panelBottom
        val mapTop = layout.mapTop
        val mapBottom = layout.mapBottom

        canvas.save()
        canvas.scale(layout.scale, layout.scale)
        canvas.drawRect(0f, 0f, logicalW, logicalH, bgPaint)

        // Fallback street grid beneath tiles (shown only for areas without cached/network tiles)
        val step = 72f
        var gx = 0f
        while (gx < logicalW) {
            canvas.drawLine(gx, 0f, gx, logicalH, gridPaint)
            gx += step
        }
        var gy = 0f
        while (gy < logicalH) {
            canvas.drawLine(0f, gy, logicalW, gy, gridPaint)
            gy += step
        }

        // Compute camera state (Overview -> Zoom-in to ~17 -> Van Follow -> Zoom-out back to Overview)
        val camState = RouteVideoExporter.computeVideoCameraState(
            progress = progress,
            cameraMode = settings.cameraMode,
            cameraPlan = cameraPlan,
            track = track
        )

        // Interpolate current index along track using camera's travel progress
        val totalPts = track.size
        val floatIdx = if (totalPts > 1) camState.trackFraction * (totalPts - 1) else 0f
        val curIdx = floatIdx.toInt().coerceIn(0, max(0, totalPts - 1))
        val nextIdx = min(curIdx + 1, max(0, totalPts - 1))
        val frac = floatIdx - curIdx

        val curCrumb = track.getOrNull(curIdx)
        val nextCrumb = track.getOrNull(nextIdx)

        val curLat = if (curCrumb != null && nextCrumb != null) {
            curCrumb.latitude + (nextCrumb.latitude - curCrumb.latitude) * frac
        } else curCrumb?.latitude ?: cameraPlan.overviewCenter.latitude

        val curLon = if (curCrumb != null && nextCrumb != null) {
            curCrumb.longitude + (nextCrumb.longitude - curCrumb.longitude) * frac
        } else curCrumb?.longitude ?: cameraPlan.overviewCenter.longitude

        val curSpeedMph = if (curCrumb != null && nextCrumb != null) {
            curCrumb.speedMph + (nextCrumb.speedMph - curCrumb.speedMph) * frac
        } else curCrumb?.speedMph ?: 0f

        val curSpeedKmh = curSpeedMph * 1.60934f

        val camCenterLat = camState.centerLat
        val camCenterLon = camState.centerLon
        val viewZoom = camState.viewZoom
        val tileZoom = camState.tileZoom

        val zoomFactor = 2.0.pow(viewZoom - tileZoom.toDouble())
        val camWorldX = OsmTileLoader.lonToWorldX(camCenterLon, tileZoom.toDouble())
        val camWorldY = OsmTileLoader.latToWorldY(camCenterLat, tileZoom.toDouble())

        // 0. Draw real OpenStreetMap street tiles across the full frame
        val drewAnyTile = drawOsmTileLayer(
            canvas = canvas,
            tileZoom = tileZoom,
            zoomFactor = zoomFactor,
            camWorldX = camWorldX,
            camWorldY = camWorldY,
            logicalW = logicalW,
            logicalH = logicalH
        )

        fun toScreen(lat: Double, lon: Double): Pair<Float, Float> {
            val wx = OsmTileLoader.lonToWorldX(lon, tileZoom.toDouble())
            val wy = OsmTileLoader.latToWorldY(lat, tileZoom.toDouble())
            val sx = layout.safeCenterX + ((wx - camWorldX) * zoomFactor).toFloat()
            val sy = layout.safeCenterY + ((wy - camWorldY) * zoomFactor).toFloat()
            return sx to sy
        }

        // Clip map entities cleanly between HUD header and bottom telemetry card
        canvas.save()
        canvas.clipRect(0f, hudBottom, logicalW, if (layout.hasBottomOverlay) panelTop else logicalH)

        // 1. Draw planned reference route
        val refCoords = if (plannedPath.size >= 2) plannedPath else stops.mapNotNull {
            if (it.latitude != null && it.longitude != null) Coordinate(it.latitude, it.longitude) else null
        }
        if (refCoords.size >= 2) {
            val pPath = Path()
            refCoords.forEachIndexed { idx, c ->
                val (sx, sy) = toScreen(c.latitude, c.longitude)
                if (idx == 0) pPath.moveTo(sx, sy) else pPath.lineTo(sx, sy)
            }
            canvas.drawPath(pPath, plannedPaint)
        }

        // 2. Draw actual driven GPS trail (or simulated trail) color-coded by per-road OSM speed limit
        if (settings.showTrail && totalPts >= 2) {
            for (i in 0 until curIdx) {
                val a = track[i]
                val b = track[i + 1]
                val (x1, y1) = toScreen(a.latitude, a.longitude)
                val (x2, y2) = toScreen(b.latitude, b.longitude)
                val segSpeed = max(a.speedMph, b.speedMph)
                val segLimit = max(a.speedLimitMph, b.speedLimitMph)
                val segPaint = when {
                    a.isSpeeding || b.isSpeeding || segSpeed > segLimit -> trackSpeedingPaint
                    segSpeed >= segLimit * 0.85f -> trackNearPaint
                    else -> trackSafePaint
                }
                canvas.drawLine(x1, y1, x2, y2, segPaint)
            }
            if (curIdx < totalPts - 1) {
                val a = track[curIdx]
                val (x1, y1) = toScreen(a.latitude, a.longitude)
                val (x2, y2) = toScreen(curLat, curLon)
                val curSegLimit = a.speedLimitMph
                val segPaint = if (curSpeedMph > curSegLimit) trackSpeedingPaint else trackSafePaint
                canvas.drawLine(x1, y1, x2, y2, segPaint)
            }
        }

        // 3. Draw Depot & Stop Pins, Names & Booked Time Slots
        if (settings.showStopPins) {
            fun drawDepotPin(depot: DeliveryStop?, badge: String, colorHex: String) {
                if (depot?.latitude != null && depot.longitude != null) {
                    val (dx, dy) = toScreen(depot.latitude, depot.longitude)
                    pinPaint.color = Color.parseColor(colorHex)
                    canvas.drawCircle(dx, dy, 17f, pinPaint)
                    canvas.drawCircle(dx, dy, 12.5f, pinRingPaint)
                    canvas.drawCircle(dx, dy, 9.5f, pinPaint)
                    whiteTextPaint.textSize = 13f
                    whiteTextPaint.textAlign = Paint.Align.CENTER
                    canvas.drawText(badge, dx, dy + 4.5f, whiteTextPaint)
                }
            }
            drawDepotPin(startStop, "S", "#0D9488")
            drawDepotPin(endStop, "E", "#475569")

            stops.forEachIndexed { idx, stop ->
                if (stop.latitude != null && stop.longitude != null) {
                    val (sx, sy) = toScreen(stop.latitude, stop.longitude)
                    pinPaint.color = when {
                        stop.delivered -> Color.parseColor("#10B981")
                        stop.isRolledOrder -> Color.parseColor("#D97706")
                        else -> Color.parseColor("#1E453B")
                    }
                    canvas.drawCircle(sx, sy, 18f, pinPaint)
                    canvas.drawCircle(sx, sy, 13f, pinRingPaint)
                    canvas.drawCircle(sx, sy, 10f, pinPaint)

                    whiteTextPaint.textSize = 14f
                    whiteTextPaint.textAlign = Paint.Align.CENTER
                    canvas.drawText(stop.dropNumber ?: "${idx + 1}", sx, sy + 5f, whiteTextPaint)

                    if (settings.showStopNames) {
                        val label = stop.name.take(18)
                        labelTextPaint.textSize = 16f
                        val textW = labelTextPaint.measureText(label)
                        val boxRect = RectF(sx - textW / 2f - 10f, sy - 48f, sx + textW / 2f + 10f, sy - 22f)
                        canvas.drawRoundRect(boxRect, 8f, 8f, labelBgPaint)
                        canvas.drawText(label, sx - textW / 2f, sy - 29f, labelTextPaint)
                    }

                    if (settings.showTimeWindows && stop.timeWindow != null) {
                        val slot = stop.timeWindow.label ?: "${stop.timeWindow.startTime}-${stop.timeWindow.endTime}"
                        val slotShort = slot.take(15)
                        whiteTextPaint.textSize = 13f
                        whiteTextPaint.textAlign = Paint.Align.LEFT
                        val slotW = whiteTextPaint.measureText(slotShort)
                        val slotRect = RectF(sx - slotW / 2f - 8f, sy + 22f, sx + slotW / 2f + 8f, sy + 44f)
                        canvas.drawRoundRect(slotRect, 6f, 6f, slotBgPaint)
                        canvas.drawText(slotShort, sx - slotW / 2f, sy + 38f, whiteTextPaint)
                    }
                }
            }
        }

        // 4. Draw Moving Delivery Van + Headlights
        if (settings.showVan && curCrumb != null) {
            val (vx, vy) = toScreen(curLat, curLon)
            val headingRad = if (nextCrumb != null && curIdx != nextIdx) {
                val (nx, ny) = toScreen(nextCrumb.latitude, nextCrumb.longitude)
                atan2((ny - vy).toDouble(), (nx - vx).toDouble())
            } else if (totalPts >= 2) {
                val prev = track[totalPts - 2]
                val endPt = track[totalPts - 1]
                val (px, py) = toScreen(prev.latitude, prev.longitude)
                val (ex, ey) = toScreen(endPt.latitude, endPt.longitude)
                atan2((ey - py).toDouble(), (ex - px).toDouble())
            } else 0.0

            canvas.save()
            canvas.translate(vx, vy)
            canvas.rotate(Math.toDegrees(headingRad).toFloat())

            // Headlight cone
            val cone = Path().apply {
                moveTo(14f, -6f)
                lineTo(54f, -22f)
                lineTo(54f, 22f)
                lineTo(14f, 6f)
                close()
            }
            canvas.drawPath(cone, headlightPaint)

            // Van body
            val curRoadLimitMph = curCrumb.speedLimitMph
            vanPaint.color = if (curSpeedMph > curRoadLimitMph) Color.parseColor("#DC2626") else Color.parseColor("#1E453B")
            canvas.drawRoundRect(RectF(-18f, -12f, 18f, 12f), 6f, 6f, vanPaint)
            canvas.drawRoundRect(RectF(6f, -9f, 15f, 9f), 3f, 3f, pinRingPaint)
            canvas.restore()
        }

        // Subtle OpenStreetMap attribution inside clear map area
        if (drewAnyTile) {
            val attrText = "© OpenStreetMap"
            val tw = osmBadgeTextPaint.measureText(attrText)
            val rightX = logicalW - 14f
            val bottomY = mapBottom + 6f
            val attrRect = RectF(rightX - tw - 12f, bottomY - 18f, rightX, bottomY)
            canvas.drawRoundRect(attrRect, 6f, 6f, osmBadgePaint)
            canvas.drawText(attrText, attrRect.left + 6f, attrRect.bottom - 5f, osmBadgeTextPaint)
        }

        canvas.restore()

        // 5. Top Cockpit / Incident Header HUD
        if (settings.showCockpitHud) {
            val hudRect = RectF(24f, 20f, logicalW - 24f, hudBottom)
            canvas.drawRoundRect(hudRect, 20f, 20f, hudCardPaint)

            mintTextPaint.textSize = 18f
            mintTextPaint.textAlign = Paint.Align.LEFT
            val headerTag = if (useActual) "ACTUAL GPS TRACK · INCIDENT REVIEW" else "PLANNED ROUTE SIMULATION"
            canvas.drawText(headerTag, 46f, 52f, mintTextPaint)

            whiteTextPaint.textSize = 26f
            whiteTextPaint.textAlign = Paint.Align.LEFT
            canvas.drawText(routeName.take(22), 46f, 88f, whiteTextPaint)

            val timeText = curCrumb?.timeLabel ?: "--:--:--"
            whiteTextPaint.textSize = 22f
            whiteTextPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText(timeText, logicalW - 46f, 84f, whiteTextPaint)
        }

        // 6. Speeding Alert Banner + Speedometer + Embedded Speed Timeline Graph
        if (layout.hasBottomOverlay) {
            val curRoadLimitMph = curCrumb?.speedLimitMph ?: speedLimitMph
            val curRoadLabel = curCrumb?.roadName?.take(16)?.let { " · $it" } ?: ""
            val isOverLimit = curSpeedMph > curRoadLimitMph
            val panelRect = RectF(24f, panelTop, logicalW - 24f, panelBottom)
            canvas.drawRoundRect(panelRect, 22f, 22f, if (isOverLimit) alertCardPaint else hudCardPaint)

            val speedDisplay = if (useKmh) "${curSpeedKmh.roundToInt()} km/h" else "${curSpeedMph.roundToInt()} mph"
            val limitDisplay = if (useKmh) "${(curRoadLimitMph * 1.60934f).roundToInt()} km/h" else "${curRoadLimitMph.roundToInt()} mph"

            val statusStr = if (isOverLimit) {
                val over = if (useKmh) {
                    ((curSpeedMph - curRoadLimitMph) * 1.60934f).roundToInt().coerceAtLeast(1)
                } else {
                    (curSpeedMph - curRoadLimitMph).roundToInt().coerceAtLeast(1)
                }
                val unit = if (useKmh) "KM/H" else "MPH"
                "⚠ SPEEDING (+$over $unit · OSM $limitDisplay$curRoadLabel)"
            } else {
                "OSM LIMIT: $limitDisplay$curRoadLabel · WITHIN LIMIT"
            }

            if (settings.showSpeedometer) {
                whiteTextPaint.textSize = 40f
                whiteTextPaint.textAlign = Paint.Align.LEFT
                canvas.drawText(speedDisplay, 46f, panelTop + 48f, whiteTextPaint)

                mintTextPaint.textSize = 17f
                mintTextPaint.textAlign = Paint.Align.LEFT
                canvas.drawText(statusStr, 46f, panelTop + 76f, mintTextPaint)

                whiteTextPaint.textSize = 15f
                whiteTextPaint.textAlign = Paint.Align.RIGHT
                canvas.drawText("${"%.5f".format(curLat)}, ${"%.5f".format(curLon)}", logicalW - 46f, panelTop + 42f, whiteTextPaint)
            } else if (settings.showSpeedTelemetry) {
                mintTextPaint.textSize = 17f
                mintTextPaint.textAlign = Paint.Align.LEFT
                canvas.drawText(statusStr, 46f, panelTop + 34f, mintTextPaint)

                whiteTextPaint.textSize = 15f
                whiteTextPaint.textAlign = Paint.Align.RIGHT
                canvas.drawText("${"%.5f".format(curLat)}, ${"%.5f".format(curLon)}", logicalW - 46f, panelTop + 34f, whiteTextPaint)
            }

            // Mini embedded speed timeline graph inside bottom panel
            if (settings.showSpeedTelemetry && totalPts >= 2) {
                val gLeft = 46f
                val gRight = logicalW - 46f
                val gTop = if (settings.showSpeedometer) panelTop + 92f else panelTop + 50f
                val gBottom = panelBottom - 16f
                val gHeight = max(32f, gBottom - gTop)

                // Per-road stepped OSM speed limit dashed curve
                val lPath = Path()
                track.forEachIndexed { idx, crumb ->
                    val x = gLeft + (idx.toFloat() / max(1, totalPts - 1)) * (gRight - gLeft)
                    val y = gBottom - (crumb.speedLimitMph / maxGraphSpeed) * gHeight
                    if (idx == 0) lPath.moveTo(x, y) else lPath.lineTo(x, y)
                }
                canvas.drawPath(lPath, limitLinePaint)

                // Speed curve up to curIdx
                val sPath = Path()
                for (i in 0..curIdx) {
                    val x = gLeft + (i.toFloat() / max(1, totalPts - 1)) * (gRight - gLeft)
                    val y = gBottom - (track[i].speedMph / maxGraphSpeed) * gHeight
                    if (i == 0) sPath.moveTo(x, y) else sPath.lineTo(x, y)
                }
                canvas.drawPath(sPath, graphLinePaint)
            }
        }

        // 7. Bottom Scrub Progress Bar
        if (settings.showScrubBar) {
            val barY = logicalH - 24f
            val barRight = if (settings.showWatermark) logicalW - 250f else logicalW - 46f
            canvas.drawLine(46f, barY, barRight, barY, barTrackPaint)
            canvas.drawLine(46f, barY, 46f + (barRight - 46f) * progress, barY, barFillPaint)
        }

        // 8. Watermark
        if (settings.showWatermark) {
            whiteTextPaint.textSize = 14f
            whiteTextPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText("RouteKeeper · Telemetry Log", logicalW - 46f, logicalH - 20f, whiteTextPaint)
        }

        canvas.restore()
    }

    private fun drawOsmTileLayer(
        canvas: Canvas,
        tileZoom: Int,
        zoomFactor: Double,
        camWorldX: Double,
        camWorldY: Double,
        logicalW: Float,
        logicalH: Float
    ): Boolean {
        if (tileCache.isEmpty()) return false
        val maxTile = 1 shl tileZoom
        val worldLeft = camWorldX + (0.0 - layout.safeCenterX) / zoomFactor
        val worldRight = camWorldX + (logicalW.toDouble() - layout.safeCenterX) / zoomFactor
        val worldTop = camWorldY + (0.0 - layout.safeCenterY) / zoomFactor
        val worldBottom = camWorldY + (logicalH.toDouble() - layout.safeCenterY) / zoomFactor

        val minTx = floor(worldLeft / 256.0).toInt()
        val maxTx = floor(worldRight / 256.0).toInt()
        val minTy = floor(worldTop / 256.0).toInt().coerceIn(0, maxTile - 1)
        val maxTy = floor(worldBottom / 256.0).toInt().coerceIn(0, maxTile - 1)

        var drewAny = false
        for (ty in minTy..maxTy) {
            for (rawTx in minTx..maxTx) {
                val wrappedX = ((rawTx % maxTile) + maxTile) % maxTile
                val left = layout.safeCenterX + ((rawTx * 256.0 - camWorldX) * zoomFactor).toFloat()
                val top = layout.safeCenterY + ((ty * 256.0 - camWorldY) * zoomFactor).toFloat()
                val right = layout.safeCenterX + (((rawTx + 1) * 256.0 - camWorldX) * zoomFactor).toFloat() + 0.75f
                val bottom = layout.safeCenterY + (((ty + 1) * 256.0 - camWorldY) * zoomFactor).toFloat() + 0.75f
                dstRect.set(left, top, right, bottom)

                val exactBmp = tileCache["$tileZoom/$wrappedX/$ty"]
                    ?: OsmTileLoader.getMemoryTile(tileZoom, wrappedX, ty, lowDetail = false)
                    ?: OsmTileLoader.getMemoryTile(tileZoom, wrappedX, ty, lowDetail = true)
                if (exactBmp != null && !exactBmp.isRecycled) {
                    canvas.drawBitmap(exactBmp, null, dstRect, tilePaint)
                    drewAny = true
                } else {
                    // Fallback to cached ancestor zoom tile cropped to the exact sub-quadrant
                    if (drawAncestorTileFallback(canvas, tileZoom, wrappedX, ty, dstRect)) {
                        drewAny = true
                    }
                }
            }
        }
        return drewAny
    }

    private fun drawAncestorTileFallback(
        canvas: Canvas,
        z: Int,
        x: Int,
        y: Int,
        targetRect: RectF
    ): Boolean {
        for (delta in 1..9) {
            val az = z - delta
            if (az < 0) break
            val ax = x shr delta
            val ay = y shr delta
            val ancestorBmp = tileCache["$az/$ax/$ay"]
                ?: OsmTileLoader.getMemoryTile(az, ax, ay, lowDetail = false)
                ?: OsmTileLoader.getMemoryTile(az, ax, ay, lowDetail = true)
                ?: continue
            if (ancestorBmp.isRecycled) continue

            val divisor = 1 shl delta
            val subX = x and (divisor - 1)
            val subY = y and (divisor - 1)
            val cw = ancestorBmp.width.toFloat() / divisor
            val ch = ancestorBmp.height.toFloat() / divisor
            srcRect.set(
                (subX * cw).roundToInt(),
                (subY * ch).roundToInt(),
                ((subX + 1) * cw).roundToInt().coerceAtMost(ancestorBmp.width),
                ((subY + 1) * ch).roundToInt().coerceAtMost(ancestorBmp.height)
            )
            canvas.drawBitmap(ancestorBmp, srcRect, targetRect, tilePaint)
            return true
        }
        return false
    }
}
