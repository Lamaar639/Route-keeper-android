package com.example.routekeeper.auto

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import androidx.car.app.CarContext
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import com.example.routekeeper.data.model.Coordinate
import com.example.routekeeper.data.model.RouteDraft
import com.example.routekeeper.data.service.OsmTileLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.floor
import kotlin.math.pow

class AutoCarMapRenderer(
    private val carContext: CarContext,
    private val onStopPinClicked: (String) -> Unit
) : SurfaceCallback {

    private data class RenderSnapshot(
        val draft: RouteDraft?,
        val camera: AutoMapCamera,
        val highlightedStopId: String?,
        val visibleArea: Rect,
        val isDark: Boolean
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val renderExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "AutoCarMapRenderThread").apply { isDaemon = true }
    }

    private val surfaceLock = Any()
    private val stateLock = Any()
    private val renderQueued = AtomicBoolean(false)
    private val isDisposed = AtomicBoolean(false)

    private var surfaceContainer: SurfaceContainer? = null
    private var visibleArea: Rect = Rect()
    private var stableArea: Rect = Rect()

    private var currentDraft: RouteDraft? = null
    private var highlightedStopId: String? = null
    private var lastRouteId: String? = null
    private var lastVisualSignature: AutoListContentSignature? = null
    private var lastPathSize: Int = -1
    private var lastTrackSize: Int = -1
    private var lastTrackRedrawMs: Long = 0L
    private var hasFittedInitialCamera: Boolean = false
    private var userHasCustomCamera: Boolean = false

    private var camera: AutoMapCamera = AutoMapCamera(51.5074, -0.1278, 12.5f)

    @Volatile
    private var renderedPinHits: List<AutoPinHit> = emptyList()

    private val pendingTileKeys = ConcurrentHashMap.newKeySet<String>()
    private var flingJob: Job? = null
    private var tileCoalesceJob: Job? = null

    // Paint and Path instances belong exclusively to renderExecutor thread
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val tilePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val darkTileFilter = ColorMatrixColorFilter(
        ColorMatrix(
            floatArrayOf(
                -0.82f, 0f, 0f, 0f, 232f,
                0f, -0.80f, 0f, 0f, 238f,
                0f, 0f, -0.74f, 0f, 246f,
                0f, 0f, 0f, 1f, 0f
            )
        )
    )
    private val roadCasingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val roadLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val trackLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val pinFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val pinStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val pinTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val chipBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val chipTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val routePath = Path()
    private val trackPath = Path()
    private val tileDestRect = RectF()
    private val tileSrcRect = Rect()

    override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
        synchronized(surfaceLock) {
            this.surfaceContainer = surfaceContainer
        }
        synchronized(stateLock) {
            if (!hasFittedInitialCamera || !userHasCustomCamera) {
                currentDraft?.let { fitAllStopsLocked(it, resetCustomFlag = false) }
            }
        }
        render()
    }

    override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) {
        flingJob?.cancel()
        synchronized(surfaceLock) {
            if (this.surfaceContainer === surfaceContainer) {
                this.surfaceContainer = null
            }
        }
    }

    override fun onVisibleAreaChanged(visibleArea: Rect) {
        var shouldRender = false
        synchronized(stateLock) {
            if (this.visibleArea != visibleArea) {
                this.visibleArea = Rect(visibleArea)
                if (!userHasCustomCamera) {
                    currentDraft?.let { fitAllStopsLocked(it, resetCustomFlag = false) }
                }
                shouldRender = true
            }
        }
        if (shouldRender) {
            render()
        }
    }

    override fun onStableAreaChanged(stableArea: Rect) {
        synchronized(stateLock) {
            this.stableArea = Rect(stableArea)
        }
    }

    override fun onScroll(distanceX: Float, distanceY: Float) {
        flingJob?.cancel()
        synchronized(stateLock) {
            userHasCustomCamera = true
            camera = AutoMapMath.panByScrollDelta(camera, distanceX, distanceY)
        }
        render()
    }

    override fun onFling(velocityX: Float, velocityY: Float) {
        flingJob?.cancel()
        synchronized(stateLock) {
            userHasCustomCamera = true
        }
        flingJob = scope.launch {
            var vx = -velocityX * 0.016f
            var vy = -velocityY * 0.016f
            var frames = 0
            while (isActive && frames < 28 && (kotlin.math.abs(vx) > 0.6f || kotlin.math.abs(vy) > 0.6f)) {
                synchronized(stateLock) {
                    camera = AutoMapMath.panByScrollDelta(camera, vx, vy)
                }
                render()
                vx *= 0.86f
                vy *= 0.86f
                frames++
                delay(16L)
            }
        }
    }

    override fun onScale(focusX: Float, focusY: Float, scaleFactor: Float) {
        flingJob?.cancel()
        synchronized(stateLock) {
            userHasCustomCamera = true
            val (anchorX, anchorY) = anchorPointLocked()
            camera = AutoMapMath.zoomAroundFocus(
                camera = camera,
                scaleFactor = scaleFactor,
                focusX = focusX,
                focusY = focusY,
                anchorX = anchorX,
                anchorY = anchorY
            )
        }
        render()
    }

    override fun onClick(x: Float, y: Float) {
        val hitStopId = AutoMapMath.findHitStop(x, y, renderedPinHits)
        if (hitStopId != null) {
            synchronized(stateLock) {
                highlightedStopId = hitStopId
            }
            onStopPinClicked(hitStopId)
            render()
        }
    }

    fun updateRouteState(draft: RouteDraft?, selectedStopId: String? = null) {
        val shouldRender: Boolean
        synchronized(stateLock) {
            val newVisualSig = AutoRouteMapper.computeListContentSignature(draft, useKmh = false, pageIndex = 0)
            val newPathSize = draft?.path?.size ?: 0
            val newTrackSize = draft?.actualTrack?.size ?: 0
            val highlightChanged = selectedStopId != null && selectedStopId != highlightedStopId

            val routeChanged = draft?.id != lastRouteId
            val majorVisualChanged = routeChanged ||
                newVisualSig != lastVisualSignature ||
                newPathSize != lastPathSize ||
                highlightChanged

            currentDraft = draft
            if (selectedStopId != null) {
                highlightedStopId = selectedStopId
            }

            if (draft == null) {
                lastRouteId = null
                hasFittedInitialCamera = false
                userHasCustomCamera = false
                lastVisualSignature = null
                lastPathSize = -1
                lastTrackSize = -1
                shouldRender = majorVisualChanged
            } else {
                val shouldRefit = routeChanged || !hasFittedInitialCamera
                lastRouteId = draft.id
                if (shouldRefit && AutoMapMath.collectAllRouteCoordinates(draft).isNotEmpty()) {
                    fitAllStopsLocked(draft, resetCustomFlag = routeChanged)
                }

                val now = System.currentTimeMillis()
                val trackChangedEnough = newTrackSize != lastTrackSize && (now - lastTrackRedrawMs >= 1000L)
                shouldRender = majorVisualChanged || trackChangedEnough
                if (shouldRender) {
                    lastVisualSignature = newVisualSig
                    lastPathSize = newPathSize
                    lastTrackSize = newTrackSize
                    if (newTrackSize > 0) lastTrackRedrawMs = now
                }
            }
        }
        if (shouldRender) {
            render()
        }
    }

    fun fitAllStops(draft: RouteDraft? = null) {
        flingJob?.cancel()
        synchronized(stateLock) {
            val target = draft ?: currentDraft
            if (target != null) {
                currentDraft = target
                fitAllStopsLocked(target, resetCustomFlag = true)
            }
        }
        render()
    }

    fun zoomIn() {
        flingJob?.cancel()
        synchronized(stateLock) {
            userHasCustomCamera = true
            camera = camera.copy(zoom = (camera.zoom + 1.0f).coerceIn(AutoMapMath.MIN_ZOOM, AutoMapMath.MAX_ZOOM))
        }
        render()
    }

    fun zoomOut() {
        flingJob?.cancel()
        synchronized(stateLock) {
            userHasCustomCamera = true
            camera = camera.copy(zoom = (camera.zoom - 1.0f).coerceIn(AutoMapMath.MIN_ZOOM, AutoMapMath.MAX_ZOOM))
        }
        render()
    }

    fun onConfigurationChanged() {
        render()
    }

    fun render() {
        if (isDisposed.get()) return
        if (renderQueued.compareAndSet(false, true)) {
            runCatching {
                renderExecutor.execute {
                    drainRenderLoop()
                }
            }
        }
    }

    fun destroy() {
        isDisposed.set(true)
        flingJob?.cancel()
        tileCoalesceJob?.cancel()
        scope.cancel()
        synchronized(surfaceLock) {
            surfaceContainer = null
        }
        runCatching { renderExecutor.shutdownNow() }
    }

    private fun drainRenderLoop() {
        while (!isDisposed.get() && renderQueued.getAndSet(false)) {
            val snapshot = synchronized(stateLock) {
                RenderSnapshot(
                    draft = currentDraft,
                    camera = camera,
                    highlightedStopId = highlightedStopId,
                    visibleArea = Rect(visibleArea),
                    isDark = carContext.isDarkMode
                )
            }

            synchronized(surfaceLock) {
                val sc = surfaceContainer ?: return@synchronized
                val surface = sc.surface ?: return@synchronized
                if (!surface.isValid || sc.width <= 0 || sc.height <= 0) return@synchronized

                val canvas = try {
                    surface.lockCanvas(null)
                } catch (_: Exception) {
                    null
                } ?: return@synchronized

                try {
                    drawMapFrame(canvas, sc.width, sc.height, sc.dpi, snapshot)
                } finally {
                    try {
                        if (surface.isValid) {
                            surface.unlockCanvasAndPost(canvas)
                        }
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    private fun fitAllStopsLocked(draft: RouteDraft, resetCustomFlag: Boolean) {
        val coords = AutoMapMath.collectAllRouteCoordinates(draft)
        if (coords.isEmpty()) return
        val rect = effectiveVisibleRectLocked()
        camera = AutoMapMath.computeFitCameraForArea(
            coords = coords,
            visibleWidthPx = rect.width().toFloat(),
            visibleHeightPx = rect.height().toFloat()
        )
        hasFittedInitialCamera = true
        if (resetCustomFlag) {
            userHasCustomCamera = false
        }
    }

    private fun effectiveVisibleRectLocked(): Rect {
        val sc = synchronized(surfaceLock) { surfaceContainer }
        val width = sc?.width ?: 1280
        val height = sc?.height ?: 720
        return if (!visibleArea.isEmpty && visibleArea.width() > 60 && visibleArea.height() > 60) {
            visibleArea
        } else {
            Rect(0, 0, width, height)
        }
    }

    private fun anchorPointLocked(): Pair<Float, Float> {
        val rect = effectiveVisibleRectLocked()
        return rect.exactCenterX() to rect.exactCenterY()
    }

    private fun drawMapFrame(
        canvas: Canvas,
        width: Int,
        height: Int,
        dpi: Int,
        snapshot: RenderSnapshot
    ) {
        val isDark = snapshot.isDark
        val density = (dpi / 160f).coerceIn(0.85f, 2.5f)
        val visRect = if (!snapshot.visibleArea.isEmpty &&
            snapshot.visibleArea.width() > 60 &&
            snapshot.visibleArea.height() > 60
        ) {
            snapshot.visibleArea
        } else {
            Rect(0, 0, width, height)
        }
        val anchorX = visRect.exactCenterX()
        val anchorY = visRect.exactCenterY()
        val cam = snapshot.camera
        val draft = snapshot.draft

        bgPaint.color = if (isDark) Color.rgb(18, 24, 34) else Color.rgb(228, 234, 240)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        drawOsmTiles(canvas, width, height, anchorX, anchorY, cam, isDark)

        if (draft == null) {
            renderedPinHits = emptyList()
            return
        }

        // Draw planned road path (decimated cleanly so large OSRM routes stay ultra-fast)
        val pathCoords = AutoRouteMapper.decimateCoordinates(draft.path, maxPoints = 260)
        if (pathCoords.size >= 2) {
            routePath.rewind()
            pathCoords.forEachIndexed { idx, coord ->
                val (sx, sy) = AutoMapMath.latLonToScreen(coord.latitude, coord.longitude, cam, anchorX, anchorY)
                if (idx == 0) routePath.moveTo(sx, sy) else routePath.lineTo(sx, sy)
            }
            roadCasingPaint.color = if (isDark) Color.argb(210, 15, 23, 42) else Color.argb(210, 255, 255, 255)
            roadCasingPaint.strokeWidth = 9f * density
            canvas.drawPath(routePath, roadCasingPaint)

            roadLinePaint.color = if (isDark) Color.rgb(56, 189, 248) else Color.rgb(37, 99, 235)
            roadLinePaint.strokeWidth = 5.5f * density
            canvas.drawPath(routePath, roadLinePaint)
        } else {
            val stopCoords = draft.stops.mapNotNull { s ->
                if (s.latitude != null && s.longitude != null) Coordinate(s.latitude, s.longitude) else null
            }
            if (stopCoords.size >= 2) {
                routePath.rewind()
                stopCoords.forEachIndexed { idx, coord ->
                    val (sx, sy) = AutoMapMath.latLonToScreen(coord.latitude, coord.longitude, cam, anchorX, anchorY)
                    if (idx == 0) routePath.moveTo(sx, sy) else routePath.lineTo(sx, sy)
                }
                roadLinePaint.color = if (isDark) Color.argb(170, 96, 165, 250) else Color.argb(170, 59, 130, 246)
                roadLinePaint.strokeWidth = 4f * density
                canvas.drawPath(routePath, roadLinePaint)
            }
        }

        // Draw live driven GPS trail (decimated to <= 320 points)
        if (draft.actualTrack.size >= 2) {
            val rawTrack = draft.actualTrack.map { Coordinate(it.latitude, it.longitude) }
            val trackCoords = AutoRouteMapper.decimateCoordinates(rawTrack, maxPoints = 320)
            trackPath.rewind()
            trackCoords.forEachIndexed { idx, pt ->
                val (sx, sy) = AutoMapMath.latLonToScreen(pt.latitude, pt.longitude, cam, anchorX, anchorY)
                if (idx == 0) trackPath.moveTo(sx, sy) else trackPath.lineTo(sx, sy)
            }
            trackLinePaint.color = Color.rgb(16, 185, 129)
            trackLinePaint.strokeWidth = 5.5f * density
            canvas.drawPath(trackPath, trackLinePaint)
        }

        // Draw Start / Finish anchors
        draft.startStop?.let { start ->
            if (start.latitude != null && start.longitude != null) {
                drawAnchorBadge(
                    canvas = canvas,
                    width = width,
                    height = height,
                    lat = start.latitude,
                    lon = start.longitude,
                    label = "S",
                    fillColor = Color.rgb(22, 163, 74),
                    cam = cam,
                    anchorX = anchorX,
                    anchorY = anchorY,
                    density = density
                )
            }
        }
        draft.endStop?.let { end ->
            if (end.latitude != null && end.longitude != null) {
                drawAnchorBadge(
                    canvas = canvas,
                    width = width,
                    height = height,
                    lat = end.latitude,
                    lon = end.longitude,
                    label = "E",
                    fillColor = Color.rgb(220, 38, 38),
                    cam = cam,
                    anchorX = anchorX,
                    anchorY = anchorY,
                    density = density
                )
            }
        }

        // Draw ALL geocoded delivery stops
        val nextStopId = draft.activeNavigatingStopId
            ?: draft.stops.firstOrNull { !it.delivered }?.id
        val focusStopId = snapshot.highlightedStopId ?: nextStopId

        val newHits = ArrayList<AutoPinHit>(draft.stops.size)
        val deliveredStops = draft.stops.filter { it.delivered && it.latitude != null && it.longitude != null }
        val pendingStops = draft.stops.filter { !it.delivered && it.id != focusStopId && it.latitude != null && it.longitude != null }
        val focusedStops = draft.stops.filter { !it.delivered && it.id == focusStopId && it.latitude != null && it.longitude != null }

        deliveredStops.forEach { stop ->
            drawStopPin(
                canvas = canvas,
                width = width,
                height = height,
                stopId = stop.id,
                lat = stop.latitude!!,
                lon = stop.longitude!!,
                badge = "✓",
                fillColor = Color.rgb(16, 185, 129),
                haloColor = null,
                radiusPx = 13f * density,
                cam = cam,
                anchorX = anchorX,
                anchorY = anchorY,
                density = density,
                hitsOut = newHits,
                caption = null,
                isDark = isDark
            )
        }

        pendingStops.forEach { stop ->
            drawStopPin(
                canvas = canvas,
                width = width,
                height = height,
                stopId = stop.id,
                lat = stop.latitude!!,
                lon = stop.longitude!!,
                badge = AutoRouteMapper.formatBadge(stop),
                fillColor = Color.rgb(37, 99, 235),
                haloColor = null,
                radiusPx = 15.5f * density,
                cam = cam,
                anchorX = anchorX,
                anchorY = anchorY,
                density = density,
                hitsOut = newHits,
                caption = null,
                isDark = isDark
            )
        }

        focusedStops.forEach { stop ->
            val isNav = stop.id == draft.activeNavigatingStopId
            drawStopPin(
                canvas = canvas,
                width = width,
                height = height,
                stopId = stop.id,
                lat = stop.latitude!!,
                lon = stop.longitude!!,
                badge = AutoRouteMapper.formatBadge(stop),
                fillColor = if (isNav) Color.rgb(234, 88, 12) else Color.rgb(14, 165, 233),
                haloColor = if (isNav) Color.argb(90, 251, 146, 60) else Color.argb(85, 56, 189, 248),
                radiusPx = 18.5f * density,
                cam = cam,
                anchorX = anchorX,
                anchorY = anchorY,
                density = density,
                hitsOut = newHits,
                caption = "#${AutoRouteMapper.formatBadge(stop)} ${stop.name.take(18)}",
                isDark = isDark
            )
        }

        renderedPinHits = newHits

        // Draw current driver GPS position dot on top
        draft.actualTrack.lastOrNull()?.let { gps ->
            val (gx, gy) = AutoMapMath.latLonToScreen(gps.latitude, gps.longitude, cam, anchorX, anchorY)
            if (gx in -40f..(width + 40f) && gy in -40f..(height + 40f)) {
                pinFillPaint.color = Color.argb(65, 37, 99, 235)
                canvas.drawCircle(gx, gy, 18f * density, pinFillPaint)
                pinFillPaint.color = Color.rgb(37, 99, 235)
                canvas.drawCircle(gx, gy, 8.5f * density, pinFillPaint)
                pinStrokePaint.color = Color.WHITE
                pinStrokePaint.strokeWidth = 3f * density
                canvas.drawCircle(gx, gy, 8.5f * density, pinStrokePaint)
            }
        }

        // Subtle visible-area badge showing total mapped pins
        val totalLocated = draft.stops.count { it.latitude != null && it.longitude != null }
        val remainingLocated = draft.stops.count { !it.delivered && it.latitude != null && it.longitude != null }
        if (totalLocated > 0) {
            val statusText = "$remainingLocated/$totalLocated pins mapped"
            chipTextPaint.textSize = 12f * density
            chipTextPaint.color = if (isDark) Color.rgb(226, 232, 240) else Color.rgb(15, 23, 42)
            val textW = chipTextPaint.measureText(statusText)
            val padH = 10f * density
            val padV = 6f * density
            val left = (visRect.left + 12f * density).coerceAtLeast(12f * density)
            val bottom = (visRect.bottom - 12f * density).coerceAtMost(height - 12f * density)
            val top = bottom - 22f * density
            val chipRect = RectF(left, top, left + textW + padH * 2f, bottom)
            chipBgPaint.color = if (isDark) Color.argb(205, 15, 23, 42) else Color.argb(215, 255, 255, 255)
            canvas.drawRoundRect(chipRect, 12f * density, 12f * density, chipBgPaint)
            canvas.drawText(statusText, chipRect.left + padH, chipRect.bottom - padV, chipTextPaint)
        }
    }

    private fun drawAnchorBadge(
        canvas: Canvas,
        width: Int,
        height: Int,
        lat: Double,
        lon: Double,
        label: String,
        fillColor: Int,
        cam: AutoMapCamera,
        anchorX: Float,
        anchorY: Float,
        density: Float
    ) {
        val (sx, sy) = AutoMapMath.latLonToScreen(lat, lon, cam, anchorX, anchorY)
        if (sx < -60f || sx > width + 60f || sy < -60f || sy > height + 60f) return
        val r = 13f * density
        pinFillPaint.color = fillColor
        canvas.drawCircle(sx, sy, r, pinFillPaint)
        pinStrokePaint.color = Color.WHITE
        pinStrokePaint.strokeWidth = 2.5f * density
        canvas.drawCircle(sx, sy, r, pinStrokePaint)
        pinTextPaint.textSize = 11f * density
        val yOffset = -(pinTextPaint.descent() + pinTextPaint.ascent()) / 2f
        canvas.drawText(label, sx, sy + yOffset, pinTextPaint)
    }

    private fun drawStopPin(
        canvas: Canvas,
        width: Int,
        height: Int,
        stopId: String,
        lat: Double,
        lon: Double,
        badge: String,
        fillColor: Int,
        haloColor: Int?,
        radiusPx: Float,
        cam: AutoMapCamera,
        anchorX: Float,
        anchorY: Float,
        density: Float,
        hitsOut: MutableList<AutoPinHit>,
        caption: String?,
        isDark: Boolean
    ) {
        val (sx, sy) = AutoMapMath.latLonToScreen(lat, lon, cam, anchorX, anchorY)
        val margin = 80f * density
        if (sx < -margin || sx > width + margin || sy < -margin || sy > height + margin) {
            return
        }

        if (haloColor != null) {
            pinFillPaint.color = haloColor
            canvas.drawCircle(sx, sy, radiusPx * 1.45f, pinFillPaint)
        }
        pinFillPaint.color = fillColor
        canvas.drawCircle(sx, sy, radiusPx, pinFillPaint)
        pinStrokePaint.color = Color.WHITE
        pinStrokePaint.strokeWidth = 2.6f * density
        canvas.drawCircle(sx, sy, radiusPx, pinStrokePaint)

        pinTextPaint.textSize = (if (badge.length >= 3) 9.5f else 11.5f) * density
        val yOffset = -(pinTextPaint.descent() + pinTextPaint.ascent()) / 2f
        canvas.drawText(badge, sx, sy + yOffset, pinTextPaint)

        if (!caption.isNullOrBlank()) {
            chipTextPaint.textSize = 11.5f * density
            chipTextPaint.color = if (isDark) Color.WHITE else Color.rgb(15, 23, 42)
            val tw = chipTextPaint.measureText(caption)
            val padH = 8f * density
            val boxH = 20f * density
            val rect = RectF(
                sx - tw / 2f - padH,
                sy - radiusPx - boxH - 6f * density,
                sx + tw / 2f + padH,
                sy - radiusPx - 6f * density
            )
            chipBgPaint.color = if (isDark) Color.argb(225, 15, 23, 42) else Color.argb(235, 255, 255, 255)
            canvas.drawRoundRect(rect, 8f * density, 8f * density, chipBgPaint)
            val textY = rect.centerY() - (chipTextPaint.descent() + chipTextPaint.ascent()) / 2f
            canvas.drawText(caption, rect.left + padH, textY, chipTextPaint)
        }

        hitsOut.add(
            AutoPinHit(
                stopId = stopId,
                screenX = sx,
                screenY = sy,
                hitRadiusPx = kotlin.math.max(radiusPx * 1.6f, 30f * density)
            )
        )
    }

    private fun drawOsmTiles(
        canvas: Canvas,
        width: Int,
        height: Int,
        anchorX: Float,
        anchorY: Float,
        cam: AutoMapCamera,
        isDark: Boolean
    ) {
        val tileZoom = floor(cam.zoom).toInt().coerceIn(4, 18)
        val scaleAtZoom = 2.0.pow(cam.zoom.toDouble() - tileZoom.toDouble())
        val tileSizePx = (256.0 * scaleAtZoom).toFloat()

        val centerWorldX = AutoMapMath.lonToWorldX(cam.centerLon, tileZoom.toDouble())
        val centerWorldY = AutoMapMath.latToWorldY(cam.centerLat, tileZoom.toDouble())

        val originScreenX = anchorX - (centerWorldX * scaleAtZoom).toFloat()
        val originScreenY = anchorY - (centerWorldY * scaleAtZoom).toFloat()

        val minTileX = floor((-originScreenX / tileSizePx).toDouble()).toInt()
        val maxTileX = floor(((width - originScreenX) / tileSizePx).toDouble()).toInt()
        val minTileY = floor((-originScreenY / tileSizePx).toDouble()).toInt()
        val maxTileY = floor(((height - originScreenY) / tileSizePx).toDouble()).toInt()

        val maxGrid = 1 shl tileZoom
        tilePaint.colorFilter = if (isDark) darkTileFilter else null

        for (tx in minTileX..maxTileX) {
            for (ty in minTileY..maxTileY) {
                if (ty < 0 || ty >= maxGrid) continue
                val wrappedX = ((tx % maxGrid) + maxGrid) % maxGrid
                val left = originScreenX + tx * tileSizePx
                val top = originScreenY + ty * tileSizePx
                tileDestRect.set(left, top, left + tileSizePx + 0.5f, top + tileSizePx + 0.5f)

                val bmp = OsmTileLoader.getMemoryTile(tileZoom, wrappedX, ty, lowDetail = false)
                if (bmp != null && !bmp.isRecycled) {
                    canvas.drawBitmap(bmp, null, tileDestRect, tilePaint)
                } else {
                    if (tileZoom > 4) {
                        val parentZ = tileZoom - 1
                        val parentX = wrappedX shr 1
                        val parentY = ty shr 1
                        val parentBmp = OsmTileLoader.getMemoryTile(parentZ, parentX, parentY, lowDetail = false)
                        if (parentBmp != null && !parentBmp.isRecycled) {
                            val halfW = parentBmp.width / 2
                            val halfH = parentBmp.height / 2
                            val qx = (wrappedX and 1) * halfW
                            val qy = (ty and 1) * halfH
                            tileSrcRect.set(qx, qy, qx + halfW, qy + halfH)
                            canvas.drawBitmap(parentBmp, tileSrcRect, tileDestRect, tilePaint)
                        }
                    }
                    requestTileAsync(tileZoom, wrappedX, ty)
                }
            }
        }
    }

    private fun requestTileAsync(z: Int, x: Int, y: Int) {
        if (isDisposed.get()) return
        val key = "$z/$x/$y"
        if (!pendingTileKeys.add(key)) return
        scope.launch {
            try {
                val bmp = OsmTileLoader.loadTile(carContext, z, x, y, lowDetail = false)
                if (bmp != null && !isDisposed.get()) {
                    scheduleCoalescedTileRedraw()
                }
            } finally {
                pendingTileKeys.remove(key)
            }
        }
    }

    private fun scheduleCoalescedTileRedraw() {
        if (tileCoalesceJob?.isActive == true) return
        tileCoalesceJob = scope.launch {
            delay(45L)
            render()
        }
    }
}
