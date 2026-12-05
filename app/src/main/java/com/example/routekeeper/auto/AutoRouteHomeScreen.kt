package com.example.routekeeper.auto

import android.text.SpannableString
import android.text.Spanned
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarColor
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
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.routekeeper.data.model.RouteDraft
import com.example.routekeeper.data.repository.RouteRepositoryProvider
import com.example.routekeeper.data.service.GpsSessionManager
import com.example.routekeeper.data.service.GpsTrackingCoordinator
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class AutoRouteHomeScreen(carContext: CarContext) : Screen(carContext) {

    private val repository = RouteRepositoryProvider.get(carContext)
    private var handledInitialRestore = false
    private var pushedDetailFromRestore = false

    init {
        GpsSessionManager.registerCarContext(carContext)

        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) {
                val draft = repository.activeDraft.value
                val savedStopId = repository.sessionState.value.autoSelectedStopId
                    ?: draft?.activeNavigatingStopId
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
                invalidate()
            }
        })

        lifecycleScope.launch {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(
                    repository.activeDraft,
                    repository.preferences,
                    repository.sessionState,
                    GpsTrackingCoordinator.isTracking,
                    GpsSessionManager.gpsStatusMessage
                ) { draft, prefs, _, _, _ ->
                    draft to prefs
                }.collectLatest {
                    invalidate()
                }
            }
        }
    }

    override fun onGetTemplate(): Template {
        val draft = repository.activeDraft.value
        val prefs = repository.preferences.value

        if (draft == null || draft.stops.isEmpty()) {
            return buildEmptyTemplate()
        }

        val maxLimit = resolvePlaceListLimit()
        val items = AutoRouteMapper.buildPrioritizedStops(
            draft = draft,
            maxItems = maxLimit,
            useKmh = prefs.useKmh
        )

        val hasLocatedStops = items.any { it.hasCoordinates }
        return if (hasLocatedStops) {
            buildMapTemplate(draft, items)
        } else {
            buildFallbackListTemplate(draft, items)
        }
    }

    private fun resolvePlaceListLimit(): Int {
        return runCatching {
            val constraintManager = carContext.getCarService(ConstraintManager::class.java)
            constraintManager.getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_PLACE_LIST)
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

    @Suppress("DEPRECATION")
    private fun buildMapTemplate(
        draft: RouteDraft,
        items: List<AutoStopDisplayItem>
    ): Template {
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
        val nextLabel = AutoRouteMapper.nextActionableStop(draft)?.let { next ->
            " · #${AutoRouteMapper.formatBadge(next)}"
        }.orEmpty()
        val title = "$deliveredCount/$totalCount Done$nextLabel · $gpsFlag"

        val builder = PlaceListMapTemplate.Builder()
            .setTitle(title)
            .setHeaderAction(Action.APP_ICON)
            .setItemList(listBuilder.build())
            .setCurrentLocationEnabled(GpsSessionManager.hasLocationPermission(carContext))

        buildActionStrip(draft)?.let { builder.setActionStrip(it) }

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
        items: List<AutoStopDisplayItem>
    ): Template {
        val listBuilder = ItemList.Builder()
            .setNoItemsMessage("No stops available")

        items.forEach { item ->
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

        val deliveredCount = draft.stops.count { it.delivered }
        val totalCount = draft.stops.size
        val builder = ListTemplate.Builder()
            .setTitle("${draft.name.take(18)} ($deliveredCount/$totalCount)")
            .setHeaderAction(Action.APP_ICON)
            .setSingleList(listBuilder.build())

        buildActionStrip(draft)?.let { builder.setActionStrip(it) }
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

    private fun buildActionStrip(draft: RouteDraft): ActionStrip? {
        val nextStop = AutoRouteMapper.nextActionableStop(draft)
        val stripBuilder = ActionStrip.Builder()
        var actionCount = 0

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
