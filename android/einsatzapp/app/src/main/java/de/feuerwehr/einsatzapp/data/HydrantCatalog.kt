package de.feuerwehr.einsatzapp.data

import android.content.Context
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

object HydrantCatalog {

    private const val ROAD_CANDIDATES = 15
    private const val FOOT_TABLE_URL = "https://routing.openstreetmap.de/routed-foot/table/v1/foot/"

    private data class HydrantAsset(
        val id: String? = null,
        val lat: Double = 0.0,
        val lng: Double = 0.0,
        val street: String? = null,
        val houseNumber: String? = null,
        val city: String? = null,
    )

    @Volatile
    private var cached: List<HydrantAsset>? = null
    private val roadCache = ConcurrentHashMap<String, List<NearestHydrantDto>>()
    private val http = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()

    fun nearest(context: Context, lat: Double?, lng: Double?, limit: Int = 3): List<NearestHydrantDto> {
        if (lat == null || lng == null || limit <= 0) {
            return emptyList()
        }
        val cacheKey = String.format(Locale.US, "%.5f,%.5f,%d", lat, lng, limit)
        roadCache[cacheKey]?.let { return it }
        val air = nearestByAir(context, lat, lng, maxOf(limit, ROAD_CANDIDATES))
        val ranked = withRoadDistances(lat, lng, air) ?: return air.take(limit)
        val result = ranked
            .sortedWith(compareBy<NearestHydrantDto> { it.distanceMeters }.thenBy { it.id.orEmpty() })
            .take(limit)
        roadCache[cacheKey] = result
        return result
    }

    private fun nearestByAir(context: Context, lat: Double, lng: Double, limit: Int): List<NearestHydrantDto> {
        return load(context)
            .map { hydrant ->
                NearestHydrantDto(
                    id = hydrant.id,
                    label = label(hydrant.street, hydrant.houseNumber),
                    street = hydrant.street,
                    houseNumber = hydrant.houseNumber,
                    lat = hydrant.lat,
                    lng = hydrant.lng,
                    distanceMeters = distanceMeters(lat, lng, hydrant.lat, hydrant.lng).roundToInt(),
                )
            }
            .sortedWith(compareBy<NearestHydrantDto> { it.distanceMeters }.thenBy { it.id.orEmpty() })
            .take(limit)
    }

    private fun withRoadDistances(
        lat: Double,
        lng: Double,
        candidates: List<NearestHydrantDto>,
    ): List<NearestHydrantDto>? {
        if (candidates.isEmpty()) {
            return emptyList()
        }
        return runCatching {
            val coords = buildString {
                append(formatCoord(lng)).append(',').append(formatCoord(lat))
                candidates.forEach { hydrant ->
                    append(';').append(formatCoord(hydrant.lng)).append(',').append(formatCoord(hydrant.lat))
                }
            }
            val request = Request.Builder()
                .url("$FOOT_TABLE_URL$coords?sources=0&annotations=distance")
                .header("User-Agent", "FeuerwehrManager-EinsatzApp/1.0")
                .get()
                .build()
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return null
                }
                val body = response.body?.string().orEmpty()
                val distances = JSONObject(body).optJSONArray("distances") ?: return null
                val row = distances.optJSONArray(0) ?: return null
                candidates.mapIndexed { index, hydrant ->
                    val road = row.optDouble(index + 1, Double.NaN)
                    if (road.isNaN()) hydrant else hydrant.copy(distanceMeters = road.roundToInt())
                }
            }
        }.getOrNull()
    }

    private fun load(context: Context): List<HydrantAsset> {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val json = context.assets.open("hydrants.json").bufferedReader().use { it.readText() }
            val moshi = Moshi.Builder().add(KotlinJsonAdapterFactory()).build()
            val type = Types.newParameterizedType(List::class.java, HydrantAsset::class.java)
            val loaded = moshi.adapter<List<HydrantAsset>>(type).fromJson(json).orEmpty()
            cached = loaded
            return loaded
        }
    }

    private fun label(street: String?, houseNumber: String?): String {
        val streetName = street?.trim().orEmpty()
        val house = houseNumber?.trim().orEmpty()
        return when {
            streetName.isNotEmpty() && house.isNotEmpty() -> "$streetName $house"
            streetName.isNotEmpty() -> streetName
            else -> "Hydrant ohne Adresse"
        }
    }

    private fun distanceMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val earth = 6371000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val sinLat = sin(dLat / 2)
        val sinLng = sin(dLng / 2)
        val h = sinLat * sinLat + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sinLng * sinLng
        return 2 * earth * asin(min(1.0, sqrt(h)))
    }

    private fun formatCoord(value: Double): String = String.format(Locale.US, "%.7f", value)
}
