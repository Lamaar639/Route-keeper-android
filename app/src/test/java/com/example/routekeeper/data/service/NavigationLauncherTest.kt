package com.example.routekeeper.data.service

import com.example.routekeeper.data.model.DeliveryStop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationLauncherTest {

    private fun stop(
        lat: Double? = 51.5074,
        lon: Double? = -0.1278,
        address: String = "10 Downing St, London",
        name: String = "Customer Drop"
    ) = DeliveryStop(
        id = "stop-1",
        name = name,
        phone = "",
        address = address,
        latitude = lat,
        longitude = lon
    )

    @Test
    fun `car candidates prioritize pure exact coordinates first then canonical query and labeled fallback`() {
        val candidates = NavigationLauncher.buildCarNavCandidates(stop(), "google")
        assertTrue(candidates.size >= 5)

        assertEquals("com.google.android.apps.maps", candidates[0].packageName)
        assertEquals("geo:51.5074,-0.1278", candidates[0].uriString)

        assertEquals("com.google.android.apps.maps", candidates[1].packageName)
        assertEquals("geo:0,0?q=51.5074,-0.1278", candidates[1].uriString)

        val implicitPure = candidates.first { it.packageName == null && it.uriString == "geo:51.5074,-0.1278" }
        assertNull(implicitPure.packageName)

        val implicitCanonical = candidates.first { it.packageName == null && it.uriString == "geo:0,0?q=51.5074,-0.1278" }
        assertNull(implicitCanonical.packageName)

        // Ensure pure lat,lon comes strictly before any label-containing geo URI
        val pureIdx = candidates.indexOfFirst { it.packageName == null && it.uriString == "geo:51.5074,-0.1278" }
        val labeledIdx = candidates.indexOfFirst { it.uriString.contains("(") }
        assertTrue(pureIdx in 0 until labeledIdx)
    }

    @Test
    fun `car candidates support waze preference and address fallback when coords missing`() {
        val noCoords = stop(lat = null, lon = null, address = "221B Baker St, London")
        val candidates = NavigationLauncher.buildCarNavCandidates(noCoords, "waze")
        assertEquals(2, candidates.size)
        assertEquals("com.waze", candidates[0].packageName)
        assertTrue(candidates[0].uriString.startsWith("geo:0,0?q=221B%20Baker%20St"))
        assertNull(candidates[1].packageName)
    }

    @Test
    fun `phone candidates pass exact coordinates to google navigation, waze, and osm`() {
        val googleCandidates = NavigationLauncher.buildPhoneNavCandidates(stop(), "google")
        assertEquals("google.navigation:q=51.5074,-0.1278&mode=d", googleCandidates[0].uriString)
        assertEquals("com.google.android.apps.maps", googleCandidates[0].packageName)
        assertFalse(googleCandidates.any { it.uriString.contains("waze") })

        val wazeCandidates = NavigationLauncher.buildPhoneNavCandidates(stop(), "waze")
        assertEquals("waze://?ll=51.5074,-0.1278&navigate=yes", wazeCandidates[0].uriString)
        assertEquals("com.waze", wazeCandidates[0].packageName)
        assertTrue(wazeCandidates.any { it.uriString == "geo:51.5074,-0.1278" })

        val osmCandidates = NavigationLauncher.buildPhoneNavCandidates(stop(), "osm")
        assertEquals("geo:51.5074,-0.1278", osmCandidates[0].uriString)
        assertNull(osmCandidates[0].packageName)
    }
}
