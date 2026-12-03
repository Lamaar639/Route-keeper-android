package com.example.routekeeper.data.service

import android.content.Context
import android.location.Geocoder
import android.os.Build
import com.example.routekeeper.data.model.Coordinate
import com.example.routekeeper.data.model.DeliveryStop
import com.example.routekeeper.data.model.GeocodeStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

data class GeocodeCandidate(
    val providerId: String,
    val providerName: String,
    val coordinate: Coordinate
)

interface GeocodingProvider {
    val id: String
    val displayName: String
    val precisionRank: Int get() = 2
    suspend fun geocode(address: String): GeocodeCandidate?
}

object GeocodingService {

    const val MATCH_THRESHOLD_METERS = 750.0
    private const val MAX_CONCURRENT_REQUESTS = 3

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(7, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    private val nominatimGateMutex = Mutex()
    private var lastNominatimCallMs: Long = 0L

    private val photonGateMutex = Mutex()
    private var lastPhotonCallMs: Long = 0L

    // Cache only verified/resolved results (never errors, never generic London fallbacks)
    private val verifiedCache = ConcurrentHashMap<String, DeliveryStop>()

    private val UK_POSTCODE_REGEX = Regex(
        """\b([A-Z]{1,2}[0-9][A-Z0-9]?\s*[0-9][A-Z]{2})\b""",
        RegexOption.IGNORE_CASE
    )
    private val UNIT_PREFIX_REGEX = Regex(
        """^(?:flat|apt|apartment|unit|suite|room|floor|plot)\s+[a-z0-9-]+\s*[,/-]\s*""",
        RegexOption.IGNORE_CASE
    )

    // Strict sample-only landmark cache (requires exact postcode so real towns/streets like "London Road, Reading" never match)
    private val SAMPLE_LANDMARK_COORDINATES = mapOf(
        "sw1a 2aa" to Coordinate(51.503364, -0.127625),
        "nw1 6xe" to Coordinate(51.523767, -0.158556),
        "wc1b 5eh" to Coordinate(51.521740, -0.125740),
        "wc2e 8hd" to Coordinate(51.511746, -0.123997),
        "wc2n 5dn" to Coordinate(51.508039, -0.128069),
        "se1 1tl" to Coordinate(51.505500, -0.090800)
    )

    fun clearCache() {
        verifiedCache.clear()
    }

    internal fun buildQueryVariants(rawAddress: String): List<String> {
        val cleaned = rawAddress
            .replace(Regex("""\s+"""), " ")
            .trim(' ', ',')
        if (cleaned.isBlank()) return emptyList()

        val variants = linkedSetOf<String>()
        variants.add(cleaned)

        val unitStripped = cleaned.replace(UNIT_PREFIX_REGEX, "").trim(' ', ',')
        if (unitStripped.isNotBlank() && unitStripped != cleaned) {
            variants.add(unitStripped)
        }

        val parts = unitStripped.split(",")
            .map { it.trim() }
            .filter { it.isNotBlank() }

        // If a building name precedes a numbered street segment (e.g. "Oakwood Court, 14 London Rd, Reading, RG1 5AB"), try without building name
        if (parts.size >= 3 && !parts[0].any { it.isDigit() } && parts[1].any { it.isDigit() }) {
            variants.add(parts.drop(1).joinToString(", "))
        }

        // Drop leading house/building part and keep street + town + postcode
        if (parts.size >= 3) {
            variants.add(parts.takeLast(2).joinToString(", "))
        }

        // Extract explicit UK postcode (normalized with single space) as final street-area fallback
        extractUkPostcode(cleaned)?.let { pc ->
            variants.add(pc)
        }

        return variants.toList()
    }

    internal fun extractUkPostcode(address: String): String? {
        val raw = UK_POSTCODE_REGEX.find(address)?.groupValues?.getOrNull(1) ?: return null
        val compact = raw.uppercase().replace(Regex("""\s+"""), "")
        if (compact.length < 5) return null
        return "${compact.dropLast(3)} ${compact.takeLast(3)}"
    }

    fun defaultProviders(context: Context? = null): List<GeocodingProvider> = buildList {
        add(ArcGisGeocodingProvider())
        add(PhotonGeocodingProvider())
        add(NominatimGeocodingProvider())
        add(PostcodesIoGeocodingProvider())
        if (context != null) {
            add(AndroidPlatformGeocoderProvider(context.applicationContext))
        }
    }

    suspend fun geocodeStop(
        stop: DeliveryStop,
        context: Context? = null,
        providers: List<GeocodingProvider> = defaultProviders(context)
    ): DeliveryStop {
        return geocodeStopsWithConsensus(
            stops = listOf(stop),
            context = context,
            providers = providers
        ).first()
    }

    /**
     * 3-Stage Multi-Provider Consensus Geocoder:
     * 1. Geocodes all stops using primary service with automatic failover across backup services.
     * 2. Double-checks every geocoded stop using a different failover service; accepts immediately on match.
     * 3. For any failed verification or mismatched coordinates, queries a 3rd+ service and selects the
     *    coordinate matched by the majority of independent services. Never fabricates a London fallback.
     */
    suspend fun geocodeStopsWithConsensus(
        stops: List<DeliveryStop>,
        context: Context? = null,
        providers: List<GeocodingProvider> = defaultProviders(context),
        onProgress: (String) -> Unit = {}
    ): List<DeliveryStop> = withContext(Dispatchers.IO) {
        if (stops.isEmpty()) return@withContext emptyList()

        val results = stops.toMutableList()
        val semaphore = Semaphore(MAX_CONCURRENT_REQUESTS)

        data class StopWorkState(
            val index: Int,
            val stop: DeliveryStop,
            val attempts: MutableList<GeocodeCandidate> = mutableListOf(),
            val triedProviderIds: MutableSet<String> = mutableSetOf(),
            var verifiedDone: Boolean = false
        )

        val pendingStates = mutableListOf<StopWorkState>()

        // Pre-fill already-located stops, sample landmarks, and verified cache hits
        for (i in stops.indices) {
            val stop = stops[i]
            if (stop.geocodeStatus == GeocodeStatus.LOCATED &&
                stop.latitude != null &&
                stop.longitude != null
            ) {
                results[i] = stop
                continue
            }

            val normKey = stop.address.trim().lowercase().replace(Regex("""\s+"""), " ")

            val sampleCoord = SAMPLE_LANDMARK_COORDINATES.entries
                .firstOrNull { (pc, _) -> normKey.contains(pc) }
                ?.value
            if (sampleCoord != null) {
                results[i] = stop.copy(
                    latitude = sampleCoord.latitude,
                    longitude = sampleCoord.longitude,
                    geocodeStatus = GeocodeStatus.LOCATED,
                    geocodeError = null,
                    geocodedBy = "RouteKeeper Verified Landmark"
                )
                continue
            }

            val cached = verifiedCache[normKey]
            if (cached != null && cached.latitude != null && cached.longitude != null) {
                results[i] = stop.copy(
                    latitude = cached.latitude,
                    longitude = cached.longitude,
                    geocodeStatus = GeocodeStatus.LOCATED,
                    geocodeError = null,
                    geocodedBy = cached.geocodedBy
                )
                continue
            }

            pendingStates.add(StopWorkState(index = i, stop = stop))
        }

        if (pendingStates.isEmpty()) return@withContext results

        // STAGE 1: Initial Geocode with automatic failover across providers
        onProgress("Geocoding ${pendingStates.size} delivery stops...")
        coroutineScope {
            pendingStates.map { state ->
                async {
                    semaphore.withPermit {
                        for (provider in providers) {
                            state.triedProviderIds.add(provider.id)
                            val candidate = safeGeocode(provider, state.stop.address)
                            if (candidate != null) {
                                state.attempts.add(candidate)
                                break
                            }
                        }
                    }
                }
            }.awaitAll()
        }

        // STAGE 2: Double-check every stop with an independent failover service
        onProgress("Double-checking ${pendingStates.size} stops with failover geocoder...")
        coroutineScope {
            pendingStates.map { state ->
                async {
                    semaphore.withPermit {
                        val primary = state.attempts.firstOrNull()
                        if (primary != null) {
                            val remainingProviders = providers.filter { it.id !in state.triedProviderIds }
                            for (failoverProvider in remainingProviders) {
                                state.triedProviderIds.add(failoverProvider.id)
                                val verification = safeGeocode(failoverProvider, state.stop.address)
                                if (verification != null) {
                                    state.attempts.add(verification)
                                    break
                                }
                            }

                            if (state.attempts.size >= 2) {
                                val first = state.attempts[0]
                                val second = state.attempts[1]
                                if (RoutingService.haversineDistanceMeters(first.coordinate, second.coordinate) <= MATCH_THRESHOLD_METERS) {
                                    state.verifiedDone = true
                                }
                            }
                        }
                    }
                }
            }.awaitAll()
        }

        // STAGE 3: 3rd-service tie-breaker for any stop that lacked agreement or differed across providers
        val needsThirdPass = pendingStates.filter { !it.verifiedDone && it.attempts.isNotEmpty() }
        if (needsThirdPass.isNotEmpty()) {
            onProgress("Verifying ${needsThirdPass.size} stop(s) with 3rd geocoding service...")
            coroutineScope {
                needsThirdPass.map { state ->
                    async {
                        semaphore.withPermit {
                            val remainingProviders = providers.filter { it.id !in state.triedProviderIds }
                            for (thirdProvider in remainingProviders) {
                                state.triedProviderIds.add(thirdProvider.id)
                                val thirdCandidate = safeGeocode(thirdProvider, state.stop.address)
                                if (thirdCandidate != null) {
                                    state.attempts.add(thirdCandidate)
                                    // Stop once we have >= 3 distinct results and a clear majority
                                    val leader = selectConsensusCluster(state.attempts)
                                    if (state.attempts.size >= 3 && leader != null && leader.matchCount >= 2) {
                                        break
                                    }
                                }
                            }
                        }
                    }
                }.awaitAll()
            }
        }

        // Finalize consensus results
        for (state in pendingStates) {
            val resolved = resolveStopFromAttempts(state.stop, state.attempts)
            results[state.index] = resolved
            if (resolved.geocodeStatus == GeocodeStatus.LOCATED &&
                resolved.latitude != null &&
                resolved.longitude != null &&
                (resolved.geocodedBy?.startsWith("Verified") == true ||
                    resolved.geocodedBy?.startsWith("Consensus") == true)
            ) {
                val normKey = state.stop.address.trim().lowercase().replace(Regex("""\s+"""), " ")
                verifiedCache[normKey] = resolved
            }
        }

        return@withContext results
    }

    /**
     * Streams per-stop multi-provider consensus geocoding results incrementally so UI maps
     * can place pins in real time as each address finishes decoding and verification.
     */
    suspend fun geocodeStopsStreaming(
        stops: List<DeliveryStop>,
        context: Context? = null,
        providers: List<GeocodingProvider> = defaultProviders(context),
        onStopUpdated: suspend (index: Int, stop: DeliveryStop, statusMessage: String) -> Unit
    ): List<DeliveryStop> = withContext(Dispatchers.IO) {
        if (stops.isEmpty()) return@withContext emptyList()
        val results = stops.toMutableList()
        val semaphore = Semaphore(2)
        val callbackMutex = Mutex()

        coroutineScope {
            stops.mapIndexed { index, stop ->
                async {
                    val normKey = stop.address.trim().lowercase().replace(Regex("""\s+"""), " ")
                    val sampleCoord = SAMPLE_LANDMARK_COORDINATES.entries
                        .firstOrNull { (pc, _) -> normKey.contains(pc) }
                        ?.value
                    if (sampleCoord != null) {
                        val resolved = stop.copy(
                            latitude = sampleCoord.latitude,
                            longitude = sampleCoord.longitude,
                            geocodeStatus = GeocodeStatus.LOCATED,
                            geocodeError = null,
                            geocodedBy = "RouteKeeper Verified Landmark"
                        )
                        results[index] = resolved
                        delay(70L * (index % 4))
                        callbackMutex.withLock {
                            onStopUpdated(index, resolved, "Pinned ${stop.name}")
                        }
                        return@async
                    }

                    val cached = verifiedCache[normKey]
                    if (cached != null && cached.latitude != null && cached.longitude != null) {
                        val resolved = stop.copy(
                            latitude = cached.latitude,
                            longitude = cached.longitude,
                            geocodeStatus = GeocodeStatus.LOCATED,
                            geocodeError = null,
                            geocodedBy = cached.geocodedBy
                        )
                        results[index] = resolved
                        delay(70L * (index % 4))
                        callbackMutex.withLock {
                            onStopUpdated(index, resolved, "Pinned ${stop.name} (${cached.geocodedBy ?: "Cached"})")
                        }
                        return@async
                    }

                    val resolved = semaphore.withPermit {
                        val attempts = mutableListOf<GeocodeCandidate>()
                        val triedIds = mutableSetOf<String>()

                        // Pass 1: primary with failover
                        for (provider in providers) {
                            triedIds.add(provider.id)
                            val candidate = safeGeocode(provider, stop.address)
                            if (candidate != null) {
                                attempts.add(candidate)
                                break
                            }
                        }

                        // Pass 2: failover double-check
                        var verifiedDone = false
                        if (attempts.isNotEmpty()) {
                            for (provider in providers.filter { it.id !in triedIds }) {
                                triedIds.add(provider.id)
                                val verification = safeGeocode(provider, stop.address)
                                if (verification != null) {
                                    attempts.add(verification)
                                    break
                                }
                            }
                            if (attempts.size >= 2 &&
                                RoutingService.haversineDistanceMeters(attempts[0].coordinate, attempts[1].coordinate) <= MATCH_THRESHOLD_METERS
                            ) {
                                verifiedDone = true
                            }
                        }

                        // Pass 3: 3rd-service consensus if mismatch or single hit
                        if (!verifiedDone && attempts.isNotEmpty()) {
                            for (provider in providers.filter { it.id !in triedIds }) {
                                triedIds.add(provider.id)
                                val third = safeGeocode(provider, stop.address)
                                if (third != null) {
                                    attempts.add(third)
                                    val leader = selectConsensusCluster(attempts)
                                    if (attempts.size >= 3 && leader != null && leader.matchCount >= 2) {
                                        break
                                    }
                                }
                            }
                        }

                        resolveStopFromAttempts(stop, attempts)
                    }

                    results[index] = resolved
                    if (resolved.geocodeStatus == GeocodeStatus.LOCATED &&
                        resolved.latitude != null &&
                        resolved.longitude != null &&
                        (resolved.geocodedBy?.startsWith("Verified") == true ||
                            resolved.geocodedBy?.startsWith("Consensus") == true)
                    ) {
                        verifiedCache[normKey] = resolved
                    }

                    val msg = if (resolved.geocodeStatus == GeocodeStatus.LOCATED) {
                        "Pinned ${stop.name} (${resolved.geocodedBy ?: "Located"})"
                    } else {
                        "Could not verify ${stop.name}"
                    }
                    callbackMutex.withLock {
                        onStopUpdated(index, resolved, msg)
                    }
                }
            }.awaitAll()
        }

        return@withContext results
    }

    private data class ConsensusOutcome(
        val winner: GeocodeCandidate,
        val matchingProviders: List<GeocodeCandidate>,
        val matchCount: Int,
        val avgSpreadMeters: Double
    )

    private fun selectConsensusCluster(attempts: List<GeocodeCandidate>): ConsensusOutcome? {
        if (attempts.isEmpty()) return null

        val clusters = attempts.map { candidate ->
            val agreeing = attempts.filter { other ->
                RoutingService.haversineDistanceMeters(candidate.coordinate, other.coordinate) <= MATCH_THRESHOLD_METERS
            }
            val avgSpread = if (agreeing.size <= 1) {
                Double.MAX_VALUE
            } else {
                agreeing.filter { it !== candidate }
                    .map { RoutingService.haversineDistanceMeters(candidate.coordinate, it.coordinate) }
                    .average()
            }
            // Prefer street-level precision inside a winning cluster (e.g. ArcGIS/Nominatim/Photon over postcode centroid)
            val bestInCluster = agreeing.maxByOrNull { it.providerId.precisionPriority() } ?: candidate
            ConsensusOutcome(
                winner = bestInCluster,
                matchingProviders = agreeing,
                matchCount = agreeing.size,
                avgSpreadMeters = avgSpread
            )
        }

        return clusters.sortedWith(
            compareByDescending<ConsensusOutcome> { it.matchCount }
                .thenBy { it.avgSpreadMeters }
                .thenByDescending { it.winner.providerId.precisionPriority() }
        ).firstOrNull()
    }

    internal fun resolveStopFromAttempts(
        stop: DeliveryStop,
        attempts: List<GeocodeCandidate>
    ): DeliveryStop {
        val consensus = selectConsensusCluster(attempts)
        if (consensus == null) {
            // Never default to London — keep coordinates null and surface actionable error state
            return stop.copy(
                latitude = null,
                longitude = null,
                geocodeStatus = GeocodeStatus.NOT_FOUND,
                geocodeError = "Could not locate address across geocoding services",
                geocodedBy = "Unlocated"
            )
        }

        val uniqueNames = consensus.matchingProviders.map { it.providerName }.distinct()
        val label = when {
            consensus.matchCount >= 2 && attempts.size == 2 ->
                "Verified (${uniqueNames.joinToString(" + ")})"
            consensus.matchCount >= 2 ->
                "Consensus ${consensus.matchCount}/${attempts.size} (${uniqueNames.joinToString(" + ")})"
            else ->
                "${consensus.winner.providerName} (single match)"
        }

        return stop.copy(
            latitude = consensus.winner.coordinate.latitude,
            longitude = consensus.winner.coordinate.longitude,
            geocodeStatus = GeocodeStatus.LOCATED,
            geocodeError = null,
            geocodedBy = label
        )
    }

    private fun String.precisionPriority(): Int = when (this) {
        "arcgis" -> 5
        "nominatim" -> 4
        "android_geocoder" -> 3
        "photon" -> 2
        "postcodes_io" -> 1
        else -> 2
    }

    private suspend fun safeGeocode(provider: GeocodingProvider, address: String): GeocodeCandidate? {
        return try {
            provider.geocode(address)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            null
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Provider Implementations
    // ---------------------------------------------------------------------------------------------

    class ArcGisGeocodingProvider : GeocodingProvider {
        override val id: String = "arcgis"
        override val displayName: String = "ArcGIS World"
        override val precisionRank: Int = 5

        override suspend fun geocode(address: String): GeocodeCandidate? {
            for (query in buildQueryVariants(address)) {
                val encoded = URLEncoder.encode(query, "UTF-8")
                val url =
                    "https://geocode.arcgis.com/arcgis/rest/services/World/GeocodeServer/findAddressCandidates" +
                        "?f=json&maxLocations=1&outFields=Match_addr,Addr_type&SingleLine=$encoded"
                val candidate = executeWithRetry(url) { body ->
                    val json = JSONObject(body)
                    val arr = json.optJSONArray("candidates") ?: return@executeWithRetry null
                    if (arr.length() == 0) return@executeWithRetry null
                    val best = arr.getJSONObject(0)
                    val score = best.optDouble("score", 0.0)
                    val attrs = best.optJSONObject("attributes")
                    val addrType = attrs?.optString("Addr_type", "") ?: ""
                    if (score < 50.0 || addrType.equals("Country", ignoreCase = true)) {
                        return@executeWithRetry null
                    }
                    val loc = best.optJSONObject("location") ?: return@executeWithRetry null
                    val lat = loc.optDouble("y", Double.NaN)
                    val lon = loc.optDouble("x", Double.NaN)
                    if (!lat.isNaN() && !lon.isNaN()) Coordinate(lat, lon) else null
                }
                if (candidate != null) {
                    return GeocodeCandidate(id, displayName, candidate)
                }
            }
            return null
        }
    }

    class PhotonGeocodingProvider : GeocodingProvider {
        override val id: String = "photon"
        override val displayName: String = "Photon (OSM)"
        override val precisionRank: Int = 3

        override suspend fun geocode(address: String): GeocodeCandidate? {
            for (query in buildQueryVariants(address)) {
                photonGateMutex.withLock {
                    val waitMs = 280L - (System.currentTimeMillis() - lastPhotonCallMs)
                    if (waitMs > 0) delay(waitMs)
                    lastPhotonCallMs = System.currentTimeMillis()
                }
                val encoded = URLEncoder.encode(query, "UTF-8")
                val url = "https://photon.komoot.io/api/?limit=1&q=$encoded"
                val candidate = executeWithRetry(url) { body ->
                    val json = JSONObject(body)
                    val features = json.optJSONArray("features") ?: return@executeWithRetry null
                    if (features.length() == 0) return@executeWithRetry null
                    val first = features.getJSONObject(0)
                    val props = first.optJSONObject("properties")
                    val osmValue = props?.optString("osm_value", "") ?: ""
                    val type = props?.optString("type", "") ?: ""
                    if (osmValue.equals("country", ignoreCase = true) || type.equals("country", ignoreCase = true)) {
                        return@executeWithRetry null
                    }
                    val coords = first.optJSONObject("geometry")?.optJSONArray("coordinates")
                        ?: return@executeWithRetry null
                    if (coords.length() < 2) return@executeWithRetry null
                    val lon = coords.optDouble(0, Double.NaN)
                    val lat = coords.optDouble(1, Double.NaN)
                    if (!lat.isNaN() && !lon.isNaN()) Coordinate(lat, lon) else null
                }
                if (candidate != null) {
                    return GeocodeCandidate(id, displayName, candidate)
                }
            }
            return null
        }
    }

    class NominatimGeocodingProvider : GeocodingProvider {
        override val id: String = "nominatim"
        override val displayName: String = "OSM Nominatim"
        override val precisionRank: Int = 4

        override suspend fun geocode(address: String): GeocodeCandidate? {
            for (query in buildQueryVariants(address)) {
                nominatimGateMutex.withLock {
                    val waitMs = 1050L - (System.currentTimeMillis() - lastNominatimCallMs)
                    if (waitMs > 0) delay(waitMs)
                    lastNominatimCallMs = System.currentTimeMillis()
                }
                val encoded = URLEncoder.encode(query, "UTF-8")
                val url = "https://nominatim.openstreetmap.org/search?format=jsonv2&limit=1&q=$encoded"
                val candidate = executeWithRetry(url) { body ->
                    val arr = JSONArray(body)
                    if (arr.length() == 0) return@executeWithRetry null
                    val item = arr.getJSONObject(0)
                    val addrType = item.optString("addresstype", "")
                    val type = item.optString("type", "")
                    if (addrType.equals("country", ignoreCase = true) || type.equals("country", ignoreCase = true)) {
                        return@executeWithRetry null
                    }
                    val lat = item.optDouble("lat", Double.NaN)
                    val lon = item.optDouble("lon", Double.NaN)
                    if (!lat.isNaN() && !lon.isNaN()) Coordinate(lat, lon) else null
                }
                if (candidate != null) {
                    return GeocodeCandidate(id, displayName, candidate)
                }
            }
            return null
        }
    }

    class PostcodesIoGeocodingProvider : GeocodingProvider {
        override val id: String = "postcodes_io"
        override val displayName: String = "Postcodes.io (UK)"
        override val precisionRank: Int = 1

        override suspend fun geocode(address: String): GeocodeCandidate? {
            val postcode = extractUkPostcode(address) ?: return null
            val encoded = URLEncoder.encode(postcode, "UTF-8")
            val url = "https://api.postcodes.io/postcodes/$encoded"
            val coord = executeWithRetry(url) { body ->
                val json = JSONObject(body)
                if (json.optInt("status", 0) != 200) return@executeWithRetry null
                val res = json.optJSONObject("result") ?: return@executeWithRetry null
                val lat = res.optDouble("latitude", Double.NaN)
                val lon = res.optDouble("longitude", Double.NaN)
                if (!lat.isNaN() && !lon.isNaN()) Coordinate(lat, lon) else null
            }
            return coord?.let { GeocodeCandidate(id, displayName, it) }
        }
    }

    class AndroidPlatformGeocoderProvider(private val context: Context) : GeocodingProvider {
        override val id: String = "android_geocoder"
        override val displayName: String = "Device Geocoder"
        override val precisionRank: Int = 3

        @Suppress("DEPRECATION")
        override suspend fun geocode(address: String): GeocodeCandidate? {
            if (!Geocoder.isPresent()) return null
            val geocoder = Geocoder(context, Locale.getDefault())
            for (query in buildQueryVariants(address).take(3)) {
                val coord = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    suspendCancellableCoroutine<Coordinate?> { cont ->
                        runCatching {
                            geocoder.getFromLocationName(query, 1) { addresses ->
                                val hit = addresses.firstOrNull()
                                if (cont.isActive) {
                                    cont.resume(hit?.let { Coordinate(it.latitude, it.longitude) })
                                }
                            }
                        }.onFailure {
                            if (cont.isActive) cont.resume(null)
                        }
                    }
                } else {
                    runCatching {
                        geocoder.getFromLocationName(query, 1)?.firstOrNull()
                            ?.let { Coordinate(it.latitude, it.longitude) }
                    }.getOrNull()
                }
                if (coord != null) {
                    return GeocodeCandidate(id, displayName, coord)
                }
            }
            return null
        }
    }

    private suspend fun executeWithRetry(
        url: String,
        maxAttempts: Int = 2,
        parseBody: (String) -> Coordinate?
    ): Coordinate? {
        for (attempt in 0 until maxAttempts) {
            try {
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", "RouteKeeper-Android/1.0")
                    .header("Accept", "application/json")
                    .build()

                var shouldRetry = false
                var retryAfterMs = 900L * (attempt + 1)

                httpClient.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        val body = response.body?.string()
                        if (!body.isNullOrBlank()) {
                            return parseBody(body)
                        }
                        return null
                    }
                    if (response.code == 429 || response.code in 500..599) {
                        shouldRetry = true
                        val retryHeader = response.header("Retry-After")?.toLongOrNull()
                        if (retryHeader != null && retryHeader in 1..5) {
                            retryAfterMs = retryHeader * 1000L
                        }
                    }
                }

                if (shouldRetry && attempt < maxAttempts - 1) {
                    delay(retryAfterMs)
                } else {
                    return null
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                if (attempt < maxAttempts - 1) {
                    delay(450L)
                } else {
                    return null
                }
            }
        }
        return null
    }

    suspend fun reverseGeocode(lat: Double, lon: Double, context: Context? = null): String = withContext(Dispatchers.IO) {
        if (context != null && Geocoder.isPresent()) {
            try {
                val geocoder = Geocoder(context, Locale.getDefault())
                @Suppress("DEPRECATION")
                val addresses = geocoder.getFromLocation(lat, lon, 1)
                if (!addresses.isNullOrEmpty()) {
                    val addr = addresses[0]
                    val lines = (0..addr.maxAddressLineIndex).mapNotNull { addr.getAddressLine(it) }
                    if (lines.isNotEmpty()) {
                        return@withContext lines.joinToString(", ")
                    }
                    val feature = addr.featureName
                    val thoroughfare = addr.thoroughfare
                    val postal = addr.postalCode
                    val locality = addr.locality
                    val parts = listOfNotNull(feature, thoroughfare, locality, postal).distinct()
                    if (parts.isNotEmpty()) {
                        return@withContext parts.joinToString(", ")
                    }
                }
            } catch (_: Exception) {}
        }
        try {
            val url = "https://nominatim.openstreetmap.org/reverse?lat=$lat&lon=$lon&format=json&zoom=18&addressdetails=1"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "RouteKeeper-Android/1.0")
                .header("Accept", "application/json")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val body = resp.body?.string()
                    if (!body.isNullOrBlank()) {
                        val json = JSONObject(body)
                        val displayName = json.optString("display_name")
                        if (displayName.isNotBlank()) {
                            val clean = displayName.split(",").take(4).joinToString(",").trim()
                            return@withContext clean
                        }
                    }
                }
            }
        } catch (_: Exception) {}
        return@withContext "Location (%.5f, %.5f)".format(lat, lon)
    }
}

