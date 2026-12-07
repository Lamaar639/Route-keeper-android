package com.example.routekeeper.auto

import android.text.SpannableString
import android.text.Spanned
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.annotations.RequiresCarApi
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.CarLocation
import androidx.car.app.model.Distance
import androidx.car.app.model.DistanceSpan
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Metadata
import androidx.car.app.model.Place
import androidx.car.app.model.PlaceListMapTemplate
import androidx.car.app.model.PlaceMarker
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.MapController
import androidx.car.app.navigation.model.MapWithContentTemplate
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.routekeeper.R
import com.example.routekeeper.data.model.MapPreferences
import com.example.routekeeper.data.model.RouteDraft
import com.example.routekeeper.data.repository.RouteRepositoryProvider
import com.example.routekeeper.data.service.GpsSessionManager
import com.example.routekeeper.data.service.GpsTrackingCoordinator
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class AutoRouteHomeScreen(
    carContext: CarContext,
    private val mapRenderer: AutoCarMapRenderer
) : Screen(carContext) {

    private val repository = RouteRepositoryProvider.get(carContext)
    private var handledInitialRestore = false
    private var pushedDetailFromRestore = false
    private var currentPageIndex: Int = 0
    private var lastObservedRouteId: String? = null
    private var lastRenderedSignature: AutoListContentSignature? = null
    private var hasRenderedOnce: Boolean = false

    init {
        GpsSessionManager.registerCarContext(carContext)

        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) {
                val draft = repository.activeDraft.value
                val prefs = repository.preferences.value
                val savedStopId = repository.sessionState.value.autoSelectedStopId
                    ?: draft?.activeNavigatingStopId
                mapRenderer.updateRouteState(draft, savedStopId)
                if (!handledInitialRestore) {
                    handledInitialRestore = true
                    if (draft != null && savedStopId != null && draft.stops.any { it.id == savedStopId }) {
                        pushedDetailFromRestore = true
                        screenManager.push(AutoStopDetailScreen(carContext, savedStopId))
                        return
                    }
                } else {
                    if (pushedDetailFromRestore) {
                        pushedDetailFromRestore = false
                    }
                    if (repository.sessionState.value.autoSelectedStopId != null) {
                        repository.updateSessionState { it.copy(autoSelectedStopId = null) }
                        repository.flushPersistence()
                    }
                }
                val currentSig = AutoRouteMapper.computeListContentSignature(
                    draft = repository.activeDraft.value,
                    useKmh = prefs.useKmh,
                    pageIndex = currentPageIndex
                )
                if (!hasRenderedOnce || currentSig != lastRenderedSignature) {
                    invalidate()
                }
            }
        })

        lifecycleScope.launch {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(
                    repository.activeDraft,
                    repository.preferences,
                    repository.sessionState
                ) { draft, prefs, session ->
                    Triple(draft, prefs.useKmh, session.selectedStopId)
                }.collectLatest { (draft, useKmh, selectedId) ->
                    if (draft?.id != lastObservedRouteId) {
                        lastObservedRouteId = draft?.id
                        currentPageIndex = 0
                    }
                    mapRenderer.updateRouteState(draft, selectedId)
                    val newSignature = AutoRouteMapper.computeListContentSignature(
                        draft = draft,
                        useKmh = useKmh,
                        pageIndex = currentPageIndex
                    )
                    if (hasRenderedOnce && newSignature != lastRenderedSignature) {
                        lastRenderedSignature = newSignature
                        invalidate()
                    }
                }
            }
        }
    }

    override fun onGetTemplate(): Template {
        val draft = repository.activeDraft.value
        val prefs = repository.preferences.value
        hasRenderedOnce = true

        if (draft == null || draft.stops.isEmpty()) {
            lastRenderedSignature = null
            mapRenderer.updateRouteState(null)
            return buildEmptyTemplate()
        }

        val hasLocatedStops = draft.stops.any { it.latitude != null && it.longitude != null }

        val template = when {
            hasLocatedStops && carContext.carAppApiLevel >= 7 -> {
                buildInteractiveMapWithContentTemplate(draft, prefs)
            }
            hasLocatedStops -> {
                buildLegacyPlaceListMapTemplate(draft, prefs)
            }
            else -> {
                buildFallbackListTemplate(draft, prefs)
            }
        }
        lastRenderedSignature = AutoRouteMapper.computeListContentSignature(
            draft = draft,
            useKmh = prefs.useKmh,
            pageIndex = currentPageIndex
        )
        return template
    }

    private fun resolveListLimit(): Int {
        return runCatching {
            carContext.getCarService(ConstraintManager::class.java)
                .getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST)
        }.getOrDefault(12).coerceIn(4, 100)
    }

    private fun resolvePlaceListLimit(): Int {
        return runCatching {
            carContext.getCarService(ConstraintManager::class.java)
                .getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_PLACE_LIST)
        }.getOrDefault(AutoRouteMapper.MAX_CAR_LIST_ITEMS)
            .coerceIn(1, AutoRouteMapper.MAX_CAR_LIST_ITEMS)
    }

    @Suppress("DEPRECATION")
    private fun buildEmptyTemplate(): Template {
        return MessageTemplate.Builder(
            "No active delivery route is loaded yet.\n\nImport a route PDF or add stops on your phone to view stops and auto-GPS status here."
        )
            .setTitle("RouteKeeper")
            .setHeaderAction(Action.APP_ICON)
            .addAction(
                Action.Builder()
                    .setTitle("Refresh")
                    .setOnClickListener { invalidate() }
                    .build()
            )
            .build()
    }

    @RequiresCarApi(7)
    @Suppress("DEPRECATION")
    private fun buildInteractiveMapWithContentTemplate(
        draft: RouteDraft,
        prefs: MapPreferences
    ): Template {
        val listLimit = resolveListLimit()
        val paged = AutoRouteMapper.buildPagedStops(
            draft = draft,
            maxRowsAllowed = listLimit,
            requestedPage = currentPageIndex,
            useKmh = prefs.useKmh
        )
        currentPageIndex = paged.pageIndex

        val listBuilder = ItemList.Builder()
            .setNoItemsMessage("No stops available")

        if (paged.hasPreviousPage) {
            listBuilder.addItem(
                Row.Builder()
                    .setTitle("← Previous Stops (Page ${paged.pageIndex}/${paged.totalPages})")
                    .addText("Show earlier stops on this route")
                    .setOnClickListener {
                        currentPageIndex = (paged.pageIndex - 1).coerceAtLeast(0)
                        invalidate()
                    }
                    .build()
            )
        }

        paged.items.forEach { item ->
            val distPrefix = if (item.hasCoordinates) {
                "${AutoRouteMapper.formatDistanceText(item.distanceSpec)} · "
            } else {
                ""
            }
            listBuilder.addItem(
                Row.Builder()
                    .setTitle(item.titleText)
                    .addText("$distPrefix${item.subtitleText}")
                    .setBrowsable(true)
                    .setOnClickListener {
                        openStopDetail(item.stop.id)
                    }
                    .build()
            )
        }

        if (paged.hasNextPage) {
            listBuilder.addItem(
                Row.Builder()
                    .setTitle("Next Stops (${paged.rangeEndOneBased + 1}–${paged.totalStopsCount}) →")
                    .addText("Page ${paged.pageIndex + 2} of ${paged.totalPages}")
                    .setOnClickListener {
                        currentPageIndex = paged.pageIndex + 1
                        invalidate()
                    }
                    .build()
            )
        }

        val deliveredCount = draft.stops.count { it.delivered }
        val totalCount = draft.stops.size
        val gpsFlag = when {
            draft.isRecordingGps -> "GPS On"
            draft.isAutoResumeStandby -> "Auto-Wait"
            else -> "GPS Off"
        }
        val title = if (paged.totalPages > 1) {
            "$deliveredCount/$totalCount · ${paged.rangeStartOneBased}-${paged.rangeEndOneBased} · $gpsFlag"
        } else {
            "$deliveredCount/$totalCount Done · $gpsFlag"
        }

        val contentList = ListTemplate.Builder()
            .setTitle(title)
            .setHeaderAction(Action.APP_ICON)
            .setSingleList(listBuilder.build())
            .build()

        val mapActionStrip = ActionStrip.Builder()
            .addAction(Action.PAN)
            .addAction(
                Action.Builder()
                    .setIcon(
                        CarIcon.Builder(
                            IconCompat.createWithResource(carContext, R.drawable.ic_auto_zoom_all)
                        ).build()
                    )
                    .setOnClickListener {
                        mapRenderer.fitAllStops(draft)
                        CarToast.makeText(
                            carContext,
                            "Showing all $totalCount deliveries",
                            CarToast.LENGTH_SHORT
                        ).show()
                    }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(
                        CarIcon.Builder(
                            IconCompat.createWithResource(carContext, R.drawable.ic_auto_zoom_in)
                        ).build()
                    )
                    .setOnClickListener {
                        mapRenderer.zoomIn()
                    }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(
                        CarIcon.Builder(
                            IconCompat.createWithResource(carContext, R.drawable.ic_auto_zoom_out)
                        ).build()
                    )
                    .setOnClickListener {
                        mapRenderer.zoomOut()
                    }
                    .build()
            )
            .build()

        val mapController = MapController.Builder()
            .setPanModeListener { _ -> }
            .setMapActionStrip(mapActionStrip)
            .build()

        val templateBuilder = MapWithContentTemplate.Builder()
            .setContentTemplate(contentList)
            .setMapController(mapController)

        buildActionStrip(draft, includeZoomAll = true, includeAllStopsButton = false)?.let {
            templateBuilder.setActionStrip(it)
        }

        return templateBuilder.build()
    }

    @Suppress("DEPRECATION")
    private fun buildLegacyPlaceListMapTemplate(
        draft: RouteDraft,
        prefs: MapPreferences
    ): Template {
        val maxLimit = resolvePlaceListLimit()
        val items = AutoRouteMapper.buildPrioritizedStops(
            draft = draft,
            maxItems = maxLimit,
            useKmh = prefs.useKmh
        )

        val listBuilder = ItemList.Builder()
            .setNoItemsMessage("No stops remaining")

        items.forEach { item ->
            val rowBuilder = Row.Builder()
                .setTitle(item.titleText)
                .setBrowsable(true)
                .setOnClickListener {
                    openStopDetail(item.stop.id)
                }

            if (item.hasCoordinates) {
                val distText = buildDistanceAnnotatedText(item.distanceSpec, item.subtitleText)
                rowBuilder.addText(distText)

                val markerColor = when {
                    item.stop.delivered -> CarColor.GREEN
                    item.isActiveNavigation || item.isNextStop -> CarColor.PRIMARY
                    else -> CarColor.BLUE
                }
                val marker = PlaceMarker.Builder()
                    .setColor(markerColor)
                    .setLabel(item.badge)
                    .build()

                val place = Place.Builder(
                    CarLocation.create(item.stop.latitude!!, item.stop.longitude!!)
                )
                    .setMarker(marker)
                    .build()

                rowBuilder.setMetadata(
                    Metadata.Builder()
                        .setPlace(place)
                        .build()
                )
            } else {
                rowBuilder.addText(item.subtitleText)
            }

            listBuilder.addItem(rowBuilder.build())
        }

        val deliveredCount = draft.stops.count { it.delivered }
        val totalCount = draft.stops.size
        val gpsFlag = when {
            draft.isRecordingGps -> "GPS On"
            draft.isAutoResumeStandby -> "Auto-Wait"
            else -> "GPS Off"
        }
        val title = "$deliveredCount/$totalCount Done · $gpsFlag"

        val builder = PlaceListMapTemplate.Builder()
            .setTitle(title)
            .setHeaderAction(Action.APP_ICON)
            .setItemList(listBuilder.build())
            .setCurrentLocationEnabled(GpsSessionManager.hasLocationPermission(carContext))

        buildActionStrip(
            draft = draft,
            includeZoomAll = false,
            includeAllStopsButton = draft.stops.size > items.size
        )?.let { builder.setActionStrip(it) }

        if (carContext.carAppApiLevel >= 5) {
            builder.setOnContentRefreshListener {
                invalidate()
            }
        }

        return builder.build()
    }

    @Suppress("DEPRECATION")
    private fun buildFallbackListTemplate(
        draft: RouteDraft,
        prefs: MapPreferences
    ): Template {
        val listLimit = resolveListLimit()
        val paged = AutoRouteMapper.buildPagedStops(
            draft = draft,
            maxRowsAllowed = listLimit,
            requestedPage = currentPageIndex,
            useKmh = prefs.useKmh
        )
        currentPageIndex = paged.pageIndex

        val listBuilder = ItemList.Builder()
            .setNoItemsMessage("No stops available")

        if (paged.hasPreviousPage) {
            listBuilder.addItem(
                Row.Builder()
                    .setTitle("← Previous Stops")
                    .addText("Page ${paged.pageIndex} of ${paged.totalPages}")
                    .setOnClickListener {
                        currentPageIndex = (paged.pageIndex - 1).coerceAtLeast(0)
                        invalidate()
                    }
                    .build()
            )
        }

        paged.items.forEach { item ->
            val row = Row.Builder()
                .setTitle(item.titleText)
                .addText(item.subtitleText)
                .setBrowsable(true)
                .setOnClickListener {
                    openStopDetail(item.stop.id)
                }
                .build()
            listBuilder.addItem(row)
        }

        if (paged.hasNextPage) {
            listBuilder.addItem(
                Row.Builder()
                    .setTitle("Next Stops (${paged.rangeEndOneBased + 1}–${paged.totalStopsCount}) →")
                    .addText("Page ${paged.pageIndex + 2} of ${paged.totalPages}")
                    .setOnClickListener {
                        currentPageIndex = paged.pageIndex + 1
                        invalidate()
                    }
                    .build()
            )
        }

        val deliveredCount = draft.stops.count { it.delivered }
        val totalCount = draft.stops.size
        val builder = ListTemplate.Builder()
            .setTitle("${draft.name.take(18)} ($deliveredCount/$totalCount)")
            .setHeaderAction(Action.APP_ICON)
            .setSingleList(listBuilder.build())

        buildActionStrip(draft, includeZoomAll = false, includeAllStopsButton = false)?.let {
            builder.setActionStrip(it)
        }
        return builder.build()
    }

    private fun openStopDetail(stopId: String) {
        repository.updateSessionState {
            it.copy(
                autoSelectedStopId = stopId,
                selectedStopId = stopId
            )
        }
        repository.flushPersistence()
        screenManager.push(AutoStopDetailScreen(carContext, stopId))
    }

    private fun buildActionStrip(
        draft: RouteDraft,
        includeZoomAll: Boolean,
        includeAllStopsButton: Boolean
    ): ActionStrip? {
        val nextStop = AutoRouteMapper.nextActionableStop(draft)
        val stripBuilder = ActionStrip.Builder()
        var actionCount = 0

        if (includeZoomAll) {
            stripBuilder.addAction(
                Action.Builder()
                    .setTitle("Zoom All")
                    .setOnClickListener {
                        mapRenderer.fitAllStops(draft)
                        CarToast.makeText(
                            carContext,
                            "Showing all ${draft.stops.size} deliveries",
                            CarToast.LENGTH_SHORT
                        ).show()
                    }
                    .build()
            )
            actionCount++
        }

        if (includeAllStopsButton) {
            stripBuilder.addAction(
                Action.Builder()
                    .setTitle("All (${draft.stops.size})")
                    .setOnClickListener {
                        screenManager.push(AutoAllStopsListScreen(carContext))
                    }
                    .build()
            )
            actionCount++
        }

        if (nextStop != null) {
            val badge = AutoRouteMapper.formatBadge(nextStop)
            stripBuilder.addAction(
                Action.Builder()
                    .setTitle("Next #$badge")
                    .setOnClickListener {
                        openStopDetail(nextStop.id)
                    }
                    .build()
            )
            actionCount++
        }

        val gpsActionTitle = if (draft.isRecordingGps) "Stop GPS" else "Start GPS"
        stripBuilder.addAction(
            Action.Builder()
                .setTitle(gpsActionTitle)
                .setOnClickListener {
                    if (draft.isRecordingGps) {
                        GpsSessionManager.stopRouteTracking(carContext)
                        CarToast.makeText(carContext, "GPS recording stopped", CarToast.LENGTH_SHORT).show()
                    } else {
                        val started = GpsSessionManager.startRouteTracking(carContext)
                        val msg = if (started) {
                            "GPS recording started"
                        } else {
                            "Grant location permission on phone for GPS"
                        }
                        CarToast.makeText(carContext, msg, CarToast.LENGTH_SHORT).show()
                    }
                    invalidate()
                }
                .build()
        )
        actionCount++

        return if (actionCount > 0) stripBuilder.build() else null
    }

    private fun buildDistanceAnnotatedText(spec: AutoDistanceSpec, detailText: String): CharSequence {
        val unit = when (spec.unit) {
            AutoDistanceUnit.METERS -> Distance.UNIT_METERS
            AutoDistanceUnit.KILOMETERS -> Distance.UNIT_KILOMETERS
            AutoDistanceUnit.MILES -> Distance.UNIT_MILES
        }
        val distance = Distance.create(spec.value, unit)
        val span = DistanceSpan.create(distance)
        val placeholder = "0.0 mi"
        val full = "$placeholder · $detailText"
        return SpannableString(full).apply {
            setSpan(span, 0, placeholder.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
}
