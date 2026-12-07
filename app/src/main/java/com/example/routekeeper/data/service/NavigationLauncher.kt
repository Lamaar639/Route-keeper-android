package com.example.routekeeper.data.service

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.car.app.CarContext
import androidx.car.app.HostException
import com.example.routekeeper.data.model.DeliveryStop
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

data class NavIntentCandidate(
    val uriString: String,
    val packageName: String? = null
)

object NavigationLauncher {

    private const val PKG_GOOGLE_MAPS = "com.google.android.apps.maps"
    private const val PKG_WAZE = "com.waze"

    fun preferredPackageFor(defaultNavApp: String): String? = when (defaultNavApp.lowercase()) {
        "waze" -> PKG_WAZE
        "google" -> PKG_GOOGLE_MAPS
        else -> null
    }

    private fun encodeComponent(raw: String): String =
        URLEncoder.encode(raw.trim(), StandardCharsets.UTF_8.name())
            .replace("+", "%20")

    fun buildStopLabel(stop: DeliveryStop): String {
        val raw = stop.address.ifBlank { stop.name }.ifBlank { "Delivery Stop" }
        return raw.replace('(', ' ').replace(')', ' ').trim().take(80)
    }

    /**
     * Ordered candidate URIs + target packages for CarContext.ACTION_NAVIGATE on Android Auto.
     * Uses pure coordinates (`geo:lat,lon` then `geo:0,0?q=lat,lon`) so navigation apps route to
     * the exact stored house/pin coordinates instead of re-geocoding or snapping to a main road.
     */
    fun buildCarNavCandidates(
        stop: DeliveryStop,
        defaultNavApp: String
    ): List<NavIntentCandidate> {
        val lat = stop.latitude
        val lon = stop.longitude
        val addr = stop.address.trim()
        val label = buildStopLabel(stop)
        val encodedLabel = encodeComponent(label)
        val preferredPkg = preferredPackageFor(defaultNavApp)

        val candidates = mutableListOf<NavIntentCandidate>()
        if (lat != null && lon != null) {
            val pureCoordGeo = "geo:$lat,$lon"
            val canonicalQueryCoordGeo = "geo:0,0?q=$lat,$lon"
            val labeledCoordGeo = "geo:0,0?q=$lat,$lon($encodedLabel)"

            if (preferredPkg != null) {
                candidates.add(NavIntentCandidate(pureCoordGeo, preferredPkg))
                candidates.add(NavIntentCandidate(canonicalQueryCoordGeo, preferredPkg))
            }
            candidates.add(NavIntentCandidate(pureCoordGeo, null))
            candidates.add(NavIntentCandidate(canonicalQueryCoordGeo, null))
            candidates.add(NavIntentCandidate(labeledCoordGeo, null))
        } else if (addr.isNotBlank()) {
            val encodedAddr = encodeComponent(addr)
            val queryGeo = "geo:0,0?q=$encodedAddr"
            if (preferredPkg != null) {
                candidates.add(NavIntentCandidate(queryGeo, preferredPkg))
            }
            candidates.add(NavIntentCandidate(queryGeo, null))
        }
        return candidates.distinct()
    }

    /**
     * Ordered candidate URIs + target packages for Intent.ACTION_VIEW on the phone (which also
     * projects to Android Auto when Google Maps or Waze handles the route).
     */
    fun buildPhoneNavCandidates(
        stop: DeliveryStop,
        defaultNavApp: String
    ): List<NavIntentCandidate> {
        val lat = stop.latitude
        val lon = stop.longitude
        val addr = stop.address.trim()
        val label = buildStopLabel(stop)
        val encodedLabel = encodeComponent(label)
        val encodedAddr = if (addr.isNotBlank()) encodeComponent(addr) else encodedLabel

        val candidates = mutableListOf<NavIntentCandidate>()
        when (defaultNavApp.lowercase()) {
            "waze" -> {
                if (lat != null && lon != null) {
                    candidates.add(NavIntentCandidate("waze://?ll=$lat,$lon&navigate=yes", PKG_WAZE))
                    candidates.add(NavIntentCandidate("https://waze.com/ul?ll=$lat,$lon&navigate=yes", PKG_WAZE))
                    candidates.add(NavIntentCandidate("geo:$lat,$lon", PKG_WAZE))
                    candidates.add(NavIntentCandidate("geo:$lat,$lon", null))
                    candidates.add(NavIntentCandidate("https://waze.com/ul?ll=$lat,$lon&navigate=yes", null))
                } else if (addr.isNotBlank()) {
                    candidates.add(NavIntentCandidate("waze://?q=$encodedAddr&navigate=yes", PKG_WAZE))
                    candidates.add(NavIntentCandidate("https://waze.com/ul?q=$encodedAddr&navigate=yes", PKG_WAZE))
                    candidates.add(NavIntentCandidate("geo:0,0?q=$encodedAddr", null))
                    candidates.add(NavIntentCandidate("https://waze.com/ul?q=$encodedAddr&navigate=yes", null))
                }
            }
            "osm" -> {
                if (lat != null && lon != null) {
                    candidates.add(NavIntentCandidate("geo:$lat,$lon", null))
                    candidates.add(NavIntentCandidate("geo:0,0?q=$lat,$lon", null))
                    candidates.add(NavIntentCandidate("geo:0,0?q=$lat,$lon($encodedLabel)", null))
                } else if (addr.isNotBlank()) {
                    candidates.add(NavIntentCandidate("geo:0,0?q=$encodedAddr", null))
                }
            }
            else -> {
                if (lat != null && lon != null) {
                    candidates.add(NavIntentCandidate("google.navigation:q=$lat,$lon&mode=d", PKG_GOOGLE_MAPS))
                    candidates.add(NavIntentCandidate("google.navigation:q=$lat,$lon", PKG_GOOGLE_MAPS))
                    candidates.add(NavIntentCandidate("google.navigation:q=$lat,$lon", null))
                    candidates.add(NavIntentCandidate("geo:$lat,$lon", PKG_GOOGLE_MAPS))
                    candidates.add(NavIntentCandidate("geo:$lat,$lon", null))
                    candidates.add(NavIntentCandidate("geo:0,0?q=$lat,$lon", null))
                } else if (addr.isNotBlank()) {
                    candidates.add(NavIntentCandidate("google.navigation:q=$encodedAddr&mode=d", PKG_GOOGLE_MAPS))
                    candidates.add(NavIntentCandidate("google.navigation:q=$encodedAddr", PKG_GOOGLE_MAPS))
                    candidates.add(NavIntentCandidate("google.navigation:q=$encodedAddr", null))
                    candidates.add(NavIntentCandidate("geo:0,0?q=$encodedAddr", null))
                }
            }
        }
        return candidates.distinct()
    }

    fun launchOnCar(
        carContext: CarContext,
        stop: DeliveryStop,
        defaultNavApp: String
    ): Boolean {
        val candidates = buildCarNavCandidates(stop, defaultNavApp)
        val preferredPkg = preferredPackageFor(defaultNavApp)

        // 1. Try explicit preferred package via CarContext.ACTION_NAVIGATE
        for (candidate in candidates.filter { it.packageName != null }) {
            if (tryStartCarApp(carContext, candidate)) return true
        }

        // 2. If user chose Waze and head-unit rejected explicit package on ACTION_NAVIGATE,
        // try Waze companion deep-link with exact lat/lon so Waze projects onto Android Auto
        // rather than defaulting to another nav app.
        if (preferredPkg == PKG_WAZE) {
            val wazeDirect = buildPhoneNavCandidates(stop, "waze").filter { it.packageName == PKG_WAZE }
            for (candidate in wazeDirect) {
                if (tryStartPhoneActivity(carContext.applicationContext, candidate)) return true
            }
        }

        // 3. Implicit CarContext.ACTION_NAVIGATE (with pure geo:lat,lon first)
        for (candidate in candidates.filter { it.packageName == null }) {
            if (tryStartCarApp(carContext, candidate)) return true
        }
        return false
    }

    fun launchOnPhone(
        context: Context,
        stop: DeliveryStop,
        defaultNavApp: String
    ): Boolean {
        val candidates = buildPhoneNavCandidates(stop, defaultNavApp)
        for (candidate in candidates) {
            if (tryStartPhoneActivity(context, candidate)) return true
        }
        return false
    }

    private fun tryStartCarApp(carContext: CarContext, candidate: NavIntentCandidate): Boolean {
        val intent = Intent(CarContext.ACTION_NAVIGATE, Uri.parse(candidate.uriString)).apply {
            candidate.packageName?.let { setPackage(it) }
        }
        return try {
            carContext.startCarApp(intent)
            true
        } catch (_: HostException) {
            false
        } catch (_: SecurityException) {
            false
        } catch (_: Exception) {
            false
        }
    }

    private fun tryStartPhoneActivity(context: Context, candidate: NavIntentCandidate): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(candidate.uriString)).apply {
            candidate.packageName?.let { setPackage(it) }
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
