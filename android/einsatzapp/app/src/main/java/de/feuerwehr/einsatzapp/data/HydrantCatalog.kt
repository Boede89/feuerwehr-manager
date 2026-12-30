package de.feuerwehr.einsatzapp.data

import android.content.Context
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

object HydrantCatalog {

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

    fun nearest(context: Context, lat: Double?, lng: Double?, limit: Int = 3): List<NearestHydrantDto> {
        if (lat == null || lng == null || limit <= 0) {
            return emptyList()
        }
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
}
