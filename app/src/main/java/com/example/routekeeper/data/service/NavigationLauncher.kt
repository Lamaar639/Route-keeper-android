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
     * Passes exact latitude/longitude first so Google Maps / Waze on the head unit plots the
     * precise delivery pin, with labeled geo query, pure coordinate geo URI, and address fallback.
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
            val labeledCoordGeo = "geo:$lat,$lon?q=$lat,$lon($encodedLabel)"
            val pureCoordGeo = "geo:$lat,$lon"
            if (preferredPkg != null) {
                candidates.add(NavIntentCandidate(labeledCoordGeo, preferredPkg))
                candidates.add(NavIntentCandidate(pureCoordGeo, preferredPkg))
            }
            candidates.add(NavIntentCandidate(labeledCoordGeo, null))
            candidates.add(NavIntentCandidate(pureCoordGeo, null))
        }
        if (addr.isNotBlank()) {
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
                    candidates.add(NavIntentCandidate("geo:$lat,$lon?q=$lat,$lon($encodedLabel)", null))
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
                    candidates.add(NavIntentCandidate("geo:$lat,$lon?q=$lat,$lon($encodedLabel)", null))
                    candidates.add(NavIntentCandidate("geo:$lat,$lon", null))
                } else if (addr.isNotBlank()) {
                    candidates.add(NavIntentCandidate("geo:0,0?q=$encodedAddr", null))
                }
            }
            else -> {
                if (lat != null && lon != null) {
                    candidates.add(NavIntentCandidate("google.navigation:q=$lat,$lon&mode=d", PKG_GOOGLE_MAPS))
                    candidates.add(NavIntentCandidate("google.navigation:q=$lat,$lon", PKG_GOOGLE_MAPS))
                    candidates.add(NavIntentCandidate("google.navigation:q=$lat,$lon", null))
                    candidates.add(NavIntentCandidate("geo:$lat,$lon?q=$lat,$lon($encodedLabel)", PKG_GOOGLE_MAPS))
                    candidates.add(NavIntentCandidate("geo:$lat,$lon?q=$lat,$lon($encodedLabel)", null))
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
        for (candidate in candidates) {
            val intent = Intent(CarContext.ACTION_NAVIGATE, Uri.parse(candidate.uriString)).apply {
                candidate.packageName?.let { setPackage(it) }
            }
            val succeeded = try {
                carContext.startCarApp(intent)
                true
            } catch (_: HostException) {
                false
            } catch (_: SecurityException) {
                false
            } catch (_: Exception) {
                false
            }
            if (succeeded) return true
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
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(candidate.uriString)).apply {
                candidate.packageName?.let { setPackage(it) }
                if (context !is Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            val launched = runCatching {
                context.startActivity(intent)
            }.isSuccess
            if (launched) return true
        }
        return false
    }
}
