package com.example.routekeeper.data.service

import com.example.routekeeper.data.model.Coordinate
import com.example.routekeeper.data.model.DeliveryStop
import com.example.routekeeper.data.model.GeocodeStatus
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GeocodingServiceTest {

    private class FakeProvider(
        override val id: String,
        override val displayName: String,
        override val precisionRank: Int = 2,
        private val response: (String) -> Coordinate?
    ) : GeocodingProvider {
        var callCount = 0
        override suspend fun geocode(address: String): GeocodeCandidate? {
            callCount++
            val coord = response(address) ?: return null
            return GeocodeCandidate(id, displayName, coord)
        }
    }

    private fun stop(id: String, address: String) = DeliveryStop(
        id = id,
        name = "Customer $id",
        phone = "",
        address = address
    )

    @Before
    fun resetCache() {
        GeocodingService.clearCache()
    }

    @Test
    fun `address containing london road in another city does not default to Central London`() = runBlocking {
        val readingCoord = Coordinate(51.4543, -0.9781)
        val p1 = FakeProvider("arcgis", "ArcGIS World") { readingCoord }
        val p2 = FakeProvider("photon", "Photon (OSM)") { Coordinate(51.4545, -0.9783) }
        val p3 = FakeProvider("nominatim", "OSM Nominatim") { readingCoord }

        val result = GeocodingService.geocodeStopsWithConsensus(
            stops = listOf(stop("s1", "14 London Road, Reading, RG1 5AB")),
            providers = listOf(p1, p2, p3)
        ).first()

        assertEquals(GeocodeStatus.LOCATED, result.geocodeStatus)
        assertNotNull(result.latitude)
        assertEquals(51.4543, result.latitude!!, 0.002)
        assertEquals(-0.9781, result.longitude!!, 0.002)
        // Central London (~51.5074, -0.1278) is ~59km away from Reading; ensure we didn't match London
        val distFromCentralLondon = RoutingService.haversineDistanceMeters(
            Coordinate(result.latitude!!, result.longitude!!),
            Coordinate(51.5074, -0.1278)
        )
        assertTrue(distFromCentralLondon > 40_000.0)
    }

    @Test
    fun `accepts location immediately after failover double-check matches primary result`() = runBlocking {
        val guildford = Coordinate(51.2362, -0.5704)
        val p1 = FakeProvider("arcgis", "ArcGIS World") { guildford }
        val p2 = FakeProvider("photon", "Photon (OSM)") { Coordinate(51.2365, -0.5701) }
        val p3 = FakeProvider("nominatim", "OSM Nominatim") { guildford }

        val result = GeocodingService.geocodeStopsWithConsensus(
            stops = listOf(stop("s1", "10 High Street, Guildford, GU1 3AA")),
            providers = listOf(p1, p2, p3)
        ).first()

        assertEquals(1, p1.callCount)
        assertEquals(1, p2.callCount)
        assertEquals(0, p3.callCount) // 3rd provider not needed when primary and failover agree
        assertEquals(GeocodeStatus.LOCATED, result.geocodeStatus)
        assertTrue(result.geocodedBy!!.startsWith("Verified"))
    }

    @Test
    fun `fails over when primary hits limit and verifies with remaining service`() = runBlocking {
        val basingstoke = Coordinate(51.2665, -1.0924)
        val p1RateLimited = FakeProvider("arcgis", "ArcGIS World") { null }
        val p2 = FakeProvider("photon", "Photon (OSM)") { basingstoke }
        val p3 = FakeProvider("nominatim", "OSM Nominatim") { Coordinate(51.2668, -1.0920) }

        val result = GeocodingService.geocodeStopsWithConsensus(
            stops = listOf(stop("s1", "8 Winchester Road, Basingstoke, RG21 7HP")),
            providers = listOf(p1RateLimited, p2, p3)
        ).first()

        assertEquals(GeocodeStatus.LOCATED, result.geocodeStatus)
        assertEquals(51.2668, result.latitude!!, 0.001)
        assertEquals(-1.0920, result.longitude!!, 0.001)
        assertTrue(result.geocodedBy!!.contains("Photon") && result.geocodedBy!!.contains("Nominatim"))
    }

    @Test
    fun `uses 3rd service tie-breaker and selects majority matching coordinate`() = runBlocking {
        val reading = Coordinate(51.4543, -0.9781)
        val wrongLondon = Coordinate(51.5074, -0.1278)

        // Provider 1 returns wrong London outlier, Provider 2 & Provider 3 both locate Reading
        val p1 = FakeProvider("arcgis", "ArcGIS World") { wrongLondon }
        val p2 = FakeProvider("photon", "Photon (OSM)") { reading }
        val p3 = FakeProvider("nominatim", "OSM Nominatim") { Coordinate(51.4546, -0.9785) }

        val result = GeocodingService.geocodeStopsWithConsensus(
            stops = listOf(stop("s1", "22 London Street, Reading, RG1 4PN")),
            providers = listOf(p1, p2, p3)
        ).first()

        assertEquals(1, p1.callCount)
        assertEquals(1, p2.callCount)
        assertEquals(1, p3.callCount)
        assertEquals(GeocodeStatus.LOCATED, result.geocodeStatus)
        assertEquals(51.4546, result.latitude!!, 0.002)
        assertEquals(-0.9785, result.longitude!!, 0.002)
        assertTrue(result.geocodedBy!!.startsWith("Consensus 2/3"))
        assertFalse(result.geocodedBy!!.contains("ArcGIS"))
    }

    @Test
    fun `never defaults to London when all geocoding providers fail`() = runBlocking {
        val p1 = FakeProvider("arcgis", "ArcGIS World") { null }
        val p2 = FakeProvider("photon", "Photon (OSM)") { null }
        val p3 = FakeProvider("nominatim", "OSM Nominatim") { null }

        val result = GeocodingService.geocodeStopsWithConsensus(
            stops = listOf(stop("s1", "Unknown Place Nowhere XYZ123")),
            providers = listOf(p1, p2, p3)
        ).first()

        assertEquals(GeocodeStatus.NOT_FOUND, result.geocodeStatus)
        assertNull(result.latitude)
        assertNull(result.longitude)
        assertNotNull(result.geocodeError)
    }

    @Test
    fun `buildQueryVariants simplifies unit prefixes and extracts UK postcode fallback`() {
        val variants = GeocodingService.buildQueryVariants("Flat 4, Oakwood Court, 14 London Road, Reading, RG1 5AB")
        assertTrue(variants.first() == "Flat 4, Oakwood Court, 14 London Road, Reading, RG1 5AB")
        assertTrue(variants.contains("Oakwood Court, 14 London Road, Reading, RG1 5AB"))
        assertTrue(variants.contains("14 London Road, Reading, RG1 5AB"))
        assertTrue(variants.last() == "RG1 5AB")
    }

    @Test
    fun `defaultProviders prioritizes fast providers before rate-limited Nominatim`() {
        val ids = GeocodingService.defaultProviders(null).map { it.id }
        assertEquals(listOf("arcgis", "postcodes_io", "photon", "nominatim"), ids)
    }

    @Test
    fun `geocodeStopsStreaming skips already located stops without calling providers`() = runBlocking {
        val locatedStop = DeliveryStop(
            id = "already-pinned",
            name = "Pinned Stop",
            phone = "",
            address = "14 London Road, Reading, RG1 5AB",
            latitude = 51.4543,
            longitude = -0.9781,
            geocodeStatus = GeocodeStatus.LOCATED
        )
        val p1 = FakeProvider("arcgis", "ArcGIS World") { Coordinate(51.0, 0.0) }
        val p2 = FakeProvider("postcodes_io", "Postcodes.io") { Coordinate(51.0, 0.0) }

        val updates = mutableListOf<DeliveryStop>()
        val results = GeocodingService.geocodeStopsStreaming(
            stops = listOf(locatedStop),
            providers = listOf(p1, p2)
        ) { _, updated, _ ->
            updates.add(updated)
        }

        assertEquals(0, p1.callCount)
        assertEquals(0, p2.callCount)
        assertEquals(1, results.size)
        assertEquals(51.4543, results.first().latitude!!, 0.0001)
        assertEquals(1, updates.size)
    }
}

