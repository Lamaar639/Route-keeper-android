package com.example.routekeeper.auto

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.routekeeper.data.repository.RouteRepositoryProvider
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class AutoAllStopsListScreen(carContext: CarContext) : Screen(carContext) {

    private val repository = RouteRepositoryProvider.get(carContext)
    private var currentPageIndex: Int = 0
    private var lastRenderedSignature: AutoListContentSignature? = null
    private var hasRenderedOnce: Boolean = false

    init {
        lifecycleScope.launch {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(repository.activeDraft, repository.preferences) { draft, prefs ->
                    draft to prefs.useKmh
                }.collectLatest { (draft, useKmh) ->
                    val newSig = AutoRouteMapper.computeListContentSignature(draft, useKmh, currentPageIndex)
                    if (hasRenderedOnce && newSig != lastRenderedSignature) {
                        lastRenderedSignature = newSig
                        invalidate()
                    }
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    override fun onGetTemplate(): Template {
        val draft = repository.activeDraft.value
        val prefs = repository.preferences.value
        hasRenderedOnce = true

        if (draft == null || draft.stops.isEmpty()) {
            lastRenderedSignature = null
            return MessageTemplate.Builder("No stops are loaded in the active route.")
                .setTitle("All Deliveries")
                .setHeaderAction(Action.BACK)
                .build()
        }

        val listLimit = resolveListLimit()
        val paged = AutoRouteMapper.buildPagedStops(
            draft = draft,
            maxRowsAllowed = listLimit,
            requestedPage = currentPageIndex,
            useKmh = prefs.useKmh
        )
        currentPageIndex = paged.pageIndex

        val itemListBuilder = ItemList.Builder()
            .setNoItemsMessage("No stops available")

        if (paged.hasPreviousPage) {
            itemListBuilder.addItem(
                Row.Builder()
                    .setTitle("← Previous Stops (Page ${paged.pageIndex}/${paged.totalPages})")
                    .addText("View earlier stops on this route")
                    .setOnClickListener {
                        currentPageIndex = (paged.pageIndex - 1).coerceAtLeast(0)
                        invalidate()
                    }
                    .build()
            )
        }

        paged.items.forEach { item ->
            val distancePrefix = if (item.hasCoordinates) {
                "${AutoRouteMapper.formatDistanceText(item.distanceSpec)} · "
            } else {
                ""
            }
            itemListBuilder.addItem(
                Row.Builder()
                    .setTitle(item.titleText)
                    .addText("$distancePrefix${item.subtitleText}")
                    .setBrowsable(true)
                    .setOnClickListener {
                        repository.updateSessionState {
                            it.copy(
                                autoSelectedStopId = item.stop.id,
                                selectedStopId = item.stop.id
                            )
                        }
                        repository.flushPersistence()
                        screenManager.push(AutoStopDetailScreen(carContext, item.stop.id))
                    }
                    .build()
            )
        }

        if (paged.hasNextPage) {
            itemListBuilder.addItem(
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

        val title = if (paged.totalPages > 1) {
            "All Stops (${paged.rangeStartOneBased}-${paged.rangeEndOneBased} of ${paged.totalStopsCount})"
        } else {
            "All Stops (${paged.totalStopsCount})"
        }

        val builder = ListTemplate.Builder()
            .setTitle(title)
            .setHeaderAction(Action.BACK)
            .setSingleList(itemListBuilder.build())

        AutoRouteMapper.nextActionableStop(draft)?.let { next ->
            val badge = AutoRouteMapper.formatBadge(next)
            builder.setActionStrip(
                ActionStrip.Builder()
                    .addAction(
                        Action.Builder()
                            .setTitle("Next #$badge")
                            .setOnClickListener {
                                repository.updateSessionState {
                                    it.copy(
                                        autoSelectedStopId = next.id,
                                        selectedStopId = next.id
                                    )
                                }
                                repository.flushPersistence()
                                screenManager.push(AutoStopDetailScreen(carContext, next.id))
                            }
                            .build()
                    )
                    .build()
            )
        }

        lastRenderedSignature = AutoRouteMapper.computeListContentSignature(draft, prefs.useKmh, currentPageIndex)
        return builder.build()
    }

    private fun resolveListLimit(): Int {
        return runCatching {
            carContext.getCarService(ConstraintManager::class.java)
                .getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST)
        }.getOrDefault(12).coerceIn(4, 100)
    }
}
