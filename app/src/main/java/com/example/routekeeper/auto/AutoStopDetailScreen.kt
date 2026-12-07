package com.example.routekeeper.auto

import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarColor
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.routekeeper.data.model.DeliveryStop
import com.example.routekeeper.data.repository.RouteRepositoryProvider
import com.example.routekeeper.data.service.GpsSessionManager
import com.example.routekeeper.data.service.GpsTrackingCoordinator
import com.example.routekeeper.data.service.NavigationLauncher
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.util.Locale

class AutoStopDetailScreen(
    carContext: CarContext,
    initialStopId: String
) : Screen(carContext) {

    private val repository = RouteRepositoryProvider.get(carContext)
    private var currentStopId: String = initialStopId
    private var lastRenderedSignature: AutoStopDetailSignature? = null
    private var hasRenderedOnce: Boolean = false

    init {
        lifecycleScope.launch {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(repository.activeDraft, repository.preferences) { draft, prefs ->
                    AutoRouteMapper.computeStopDetailSignature(draft, currentStopId, prefs.defaultNavApp)
                }.collectLatest { newSig ->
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
        val stop = draft?.stops?.find { it.id == currentStopId }
        hasRenderedOnce = true
        lastRenderedSignature = AutoRouteMapper.computeStopDetailSignature(
            draft = draft,
            stopId = currentStopId,
            defaultNavApp = repository.preferences.value.defaultNavApp
        )

        if (draft == null || stop == null) {
            return MessageTemplate.Builder("This stop is no longer in the active route.")
                .setTitle("Stop Unavailable")
                .setHeaderAction(Action.BACK)
                .addAction(
                    Action.Builder()
                        .setTitle("Back")
                        .setOnClickListener {
                            repository.updateSessionState { it.copy(autoSelectedStopId = null) }
                            repository.flushPersistence()
                            screenManager.pop()
                        }
                        .build()
                )
                .build()
        }

        val paneBuilder = Pane.Builder()

        val coordsLine = if (stop.latitude != null && stop.longitude != null) {
            String.format(Locale.US, "GPS Pin: %.5f, %.5f", stop.latitude, stop.longitude)
        } else {
            "Coordinates pending · Uses street address"
        }
        paneBuilder.addRow(
            Row.Builder()
                .setTitle("Address")
                .addText(stop.address.ifBlank { "No street address provided" })
                .addText(coordsLine)
                .build()
        )

        val dropLabel = stop.dropNumber?.let { "Drop #$it" } ?: "Stop #${stop.sourceSequence}"
        val statusText = when {
            stop.delivered -> stop.deliveredAt?.let { "Delivered at $it" } ?: "Delivered"
            draft.activeNavigatingStopId == stop.id && draft.isRecordingGps -> "Active GPS Navigation"
            draft.isAutoResumeStandby -> "Auto-Stopped · Drives off to resume"
            stop.timeWindow != null -> "Window ${stop.timeWindow.startTime} - ${stop.timeWindow.endTime}"
            !stop.estimatedArrival.isNullOrBlank() -> "Estimated arrival ${stop.estimatedArrival}"
            else -> "Pending delivery"
        }
        paneBuilder.addRow(
            Row.Builder()
                .setTitle(dropLabel)
                .addText(statusText)
                .build()
        )

        val contactAndNotes = listOfNotNull(
            stop.phone.takeIf { it.isNotBlank() }?.let { "Tel: $it" },
            stop.notes.takeIf { it.isNotBlank() }
        ).joinToString(" · ")
        if (contactAndNotes.isNotBlank()) {
            paneBuilder.addRow(
                Row.Builder()
                    .setTitle("Notes & Contact")
                    .addText(contactAndNotes)
                    .build()
            )
        }

        val preferredAppName = when (repository.preferences.value.defaultNavApp) {
            "waze" -> "Waze"
            "osm" -> "Map App"
            else -> "Maps"
        }

        paneBuilder.addAction(
            Action.Builder()
                .setTitle("Navigate ($preferredAppName)")
                .setBackgroundColor(CarColor.PRIMARY)
                .setOnClickListener {
                    launchCarNavigation(stop)
                }
                .build()
        )

        val toggleTitle = if (stop.delivered) "Undo Delivered" else "Mark Delivered"
        paneBuilder.addAction(
            Action.Builder()
                .setTitle(toggleTitle)
                .setOnClickListener {
                    val update = GpsSessionManager.markStopDelivered(carContext, stop.id)
                    val remainingNext = repository.activeDraft.value?.stops?.firstOrNull { !it.delivered }
                    val toastText = when {
                        update.allDeliveriesCompleted -> "All deliveries completed! Route saved."
                        update.stopNowDelivered && remainingNext != null ->
                            "✓ ${stop.name} done · Next: #${AutoRouteMapper.formatBadge(remainingNext)}"
                        update.stopNowDelivered -> "${stop.name} marked delivered"
                        else -> "${stop.name} marked pending"
                    }
                    CarToast.makeText(carContext, toastText, CarToast.LENGTH_SHORT).show()
                    if (update.stopNowDelivered) {
                        screenManager.pop()
                    } else {
                        invalidate()
                    }
                }
                .build()
        )

        val nextUndelivered = draft.stops.firstOrNull { !it.delivered && it.id != stop.id }
        val paneTemplateBuilder = PaneTemplate.Builder(paneBuilder.build())
            .setTitle(stop.name.ifBlank { dropLabel })
            .setHeaderAction(Action.BACK)

        if (nextUndelivered != null) {
            val nextBadge = AutoRouteMapper.formatBadge(nextUndelivered)
            paneTemplateBuilder.setActionStrip(
                ActionStrip.Builder()
                    .addAction(
                        Action.Builder()
                            .setTitle("Next #$nextBadge")
                            .setOnClickListener {
                                currentStopId = nextUndelivered.id
                                repository.updateSessionState {
                                    it.copy(
                                        autoSelectedStopId = nextUndelivered.id,
                                        selectedStopId = nextUndelivered.id
                                    )
                                }
                                repository.flushPersistence()
                                invalidate()
                            }
                            .build()
                    )
                    .build()
            )
        }

        return paneTemplateBuilder.build()
    }

    private fun launchCarNavigation(stop: DeliveryStop) {
        val trackingStarted = GpsSessionManager.startNavigationTrackingForStop(carContext, stop)
        if (!trackingStarted) {
            CarToast.makeText(
                carContext,
                "Grant location permission on phone for auto-GPS",
                CarToast.LENGTH_SHORT
            ).show()
        }

        if (stop.latitude == null && stop.longitude == null && stop.address.isBlank()) {
            CarToast.makeText(
                carContext,
                "No destination address or coordinates available",
                CarToast.LENGTH_SHORT
            ).show()
            return
        }

        val defaultNavApp = repository.preferences.value.defaultNavApp
        val launched = NavigationLauncher.launchOnCar(carContext, stop, defaultNavApp)
        if (launched) {
            CarToast.makeText(
                carContext,
                "Starting navigation to ${stop.name}",
                CarToast.LENGTH_SHORT
            ).show()
        } else {
            // Fallback: try launching on phone so companion Google Maps / Waze mirrors onto head unit
            val fallbackPhone = NavigationLauncher.launchOnPhone(
                carContext.applicationContext,
                stop,
                defaultNavApp
            )
            val msg = if (fallbackPhone) {
                "Launched navigation on phone/car"
            } else {
                "No Android Auto navigation app found (install Google Maps or Waze)"
            }
            CarToast.makeText(carContext, msg, CarToast.LENGTH_SHORT).show()
        }
    }
}
