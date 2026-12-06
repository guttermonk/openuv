package dev.guttermonk.uvwidget.core.source

import java.net.URLEncoder
import java.time.ZoneId
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString

/**
 * A place that can be forecast for.
 *
 * [zone] comes from the search result rather than the device, and that matters more than it
 * looks: a search for "Denver" returns five real places across four different timezones,
 * the one in Pennsylvania being `America/New_York`. Guessing the zone would silently
 * compute the danger window for the wrong day boundary.
 */
data class GeoPlace(
    val name: String,
    val admin1: String?,
    val country: String?,
    val latitude: Double,
    val longitude: Double,
    val zone: ZoneId,
) {
    /** The parts that actually distinguish one result from another: `Denver, Colorado, United States`. */
    val label: String
        get() = listOfNotNull(
            name.takeIf { it.isNotBlank() },
            admin1?.takeIf { it.isNotBlank() },
            country?.takeIf { it.isNotBlank() },
        ).joinToString(", ")
}

sealed interface GeocodeResult {
    data class Found(val places: List<GeoPlace>) : GeocodeResult

    /** The search ran and matched nothing. Not an error — the usual result of a typo. */
    data object NoMatches : GeocodeResult

    data class Failed(val message: String) : GeocodeResult
}

/**
 * Open-Meteo's geocoding API — key-free, like the forecast endpoint.
 *
 * Returns a [GeocodeResult] rather than throwing, because every outcome here is something
 * the config screen has to render: a list, an empty state, or an error line.
 */
class OpenMeteoGeocoder(private val http: HttpTransport) {

    suspend fun search(
        query: String,
        count: Int = DEFAULT_COUNT,
        language: String = "en",
    ): GeocodeResult {
        val trimmed = query.trim()
        // Open-Meteo wants at least two characters, and a blank box should not fire a
        // request at all while the user is still deleting.
        if (trimmed.length < MIN_QUERY_LENGTH) return GeocodeResult.NoMatches

        val body = try {
            http.getText(url(trimmed, count, language))
        } catch (e: CancellationException) {
            // Debounced searches are cancelled constantly as the user types. Reporting that
            // as a failure would flash an error line on every keystroke.
            throw e
        } catch (e: Exception) {
            return GeocodeResult.Failed(e.message ?: "search failed")
        }

        val response = try {
            uvJson.decodeFromString<Response>(body)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return GeocodeResult.Failed("unexpected response")
        }

        // A no-match response omits `results` entirely — it is literally
        // {"generationtime_ms":0.17}. Absent must mean empty, not malformed.
        val entries = response.results ?: return GeocodeResult.NoMatches

        val places = entries.mapNotNull { entry ->
            // A place whose zone will not resolve cannot be forecast for correctly, so it
            // is dropped rather than quietly defaulted to the device's zone.
            val zone = runCatching { ZoneId.of(entry.timezone) }.getOrNull() ?: return@mapNotNull null
            GeoPlace(
                name = entry.name,
                admin1 = entry.admin1,
                country = entry.country,
                latitude = entry.latitude,
                longitude = entry.longitude,
                zone = zone,
            )
        }

        return if (places.isEmpty()) GeocodeResult.NoMatches else GeocodeResult.Found(places)
    }

    private fun url(query: String, count: Int, language: String): String = buildString {
        append(ENDPOINT)
        // Encoding is not optional: "San Francisco" and any accented name break the URL raw.
        append("?name=").append(URLEncoder.encode(query, "UTF-8"))
        append("&count=").append(count.coerceIn(1, 100))
        append("&language=").append(language)
        append("&format=json")
    }

    @Serializable
    private data class Response(val results: List<Entry>? = null) {
        @Serializable
        data class Entry(
            val name: String,
            val latitude: Double,
            val longitude: Double,
            val timezone: String,
            val admin1: String? = null,
            val country: String? = null,
            @SerialName("country_code") val countryCode: String? = null,
        )
    }

    companion object {
        const val ENDPOINT: String = "https://geocoding-api.open-meteo.com/v1/search"
        const val DEFAULT_COUNT: Int = 8
        const val MIN_QUERY_LENGTH: Int = 2

        /** Open-Meteo's `language` parameter wants a bare two-letter code. */
        fun languageFor(locale: Locale): String =
            locale.language.lowercase(Locale.ROOT).takeIf { it.length == 2 } ?: "en"
    }
}
