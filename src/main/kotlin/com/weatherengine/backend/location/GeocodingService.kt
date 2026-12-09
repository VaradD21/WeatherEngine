package com.weatherengine.backend.location

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import org.springframework.web.client.RestClient
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

data class GeocodedLocation(
    val displayName: String,
    val latitude: Double,
    val longitude: Double,
    val timezone: String,
    val country: String? = null
)

sealed class GeocodeResult {
    data class Resolved(val location: GeocodedLocation) : GeocodeResult()
    data class Ambiguous(val query: String, val candidates: List<GeocodedLocation>) : GeocodeResult()
    data class NotFound(val query: String) : GeocodeResult()
}

@JsonIgnoreProperties(ignoreUnknown = true)
data class OpenMeteoGeocodeResponse(
    val results: List<OpenMeteoGeocodeItem>? = null
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class OpenMeteoGeocodeItem(
    val name: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val timezone: String? = null,
    val country: String? = null,
    val admin1: String? = null,
    val population: Long? = null
)

@Service
class GeocodingService(
    @Value("\${app.weather-providers.open-meteo.geocoding-url:https://geocoding-api.open-meteo.com/v1/search}")
    private val geocodingUrl: String
) {
    private val logger = LoggerFactory.getLogger(GeocodingService::class.java)
    private val restClient = RestClient.create()

    fun resolveCity(rawQuery: String): GeocodeResult {
        val cleaned = rawQuery.trim()
        if (cleaned.isBlank()) return GeocodeResult.NotFound(rawQuery)

        return try {
            val encoded = URLEncoder.encode(cleaned, StandardCharsets.UTF_8)
            val url = "$geocodingUrl?name=$encoded&count=5&language=en&format=json"
            val response = restClient.get().uri(url).retrieve().body(OpenMeteoGeocodeResponse::class.java)
            val items = response?.results.orEmpty().filter {
                it.name != null && it.latitude != null && it.longitude != null
            }
            if (items.isEmpty()) return GeocodeResult.NotFound(cleaned)

            val mapped = items.map {
                val label = listOfNotNull(it.name, it.admin1, it.country).distinct().joinToString(", ")
                GeocodedLocation(
                    displayName = label.ifBlank { it.name!! },
                    latitude = it.latitude!!,
                    longitude = it.longitude!!,
                    timezone = it.timezone ?: "UTC",
                    country = it.country
                )
            }

            // If multiple distinct countries/regions have significant population and first isn't overwhelmingly dominant
            val firstPop = items.firstOrNull()?.population ?: 0L
            val secondPop = items.getOrNull(1)?.population ?: 0L
            if (mapped.size > 1 && secondPop > 50_000 && firstPop < secondPop * 3 &&
                items[0].name.equals(items[1].name, ignoreCase = true) &&
                items[0].country != items[1].country
            ) {
                return GeocodeResult.Ambiguous(cleaned, mapped.take(3))
            }

            GeocodeResult.Resolved(mapped.first())
        } catch (ex: Exception) {
            logger.warn("Geocoding lookup failed for '{}': {}", cleaned, ex.message)
            GeocodeResult.NotFound(cleaned)
        }
    }
}
