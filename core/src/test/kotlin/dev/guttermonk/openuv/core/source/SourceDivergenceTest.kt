package dev.guttermonk.openuv.core.source

import dev.guttermonk.openuv.core.DangerWindows
import dev.guttermonk.openuv.core.UvBand
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

/**
 * What the user actually sees when the fallback chain moves on.
 *
 * All three fixtures were captured within minutes of each other for identical coordinates,
 * and they disagree about the same afternoon by more than two UV points. This is not a bug
 * in the adapters and not something the app can reconcile — it is why the widget names the
 * source it drew from.
 */
class SourceDivergenceTest {

    private val sydney = ZoneId.of("Australia/Sydney")
    private val request = UvRequest(-33.8688, 151.2093, sydney)
    private val day = LocalDate.of(2026, 12, 6)

    /** 14:00 Sydney time — the only hour all three fixtures cover. */
    private val sharedHour: Instant = Instant.parse("2026-12-06T03:00:00Z")

    private suspend fun openMeteo() = OpenMeteoSource(
        RecordingTransport(Fixtures.load(Fixtures.OPEN_METEO_SYDNEY)),
        Fixtures.clock,
    ).fetch(request)

    private suspend fun currentUvIndex() = CurrentUvIndexSource(
        RecordingTransport(Fixtures.load(Fixtures.CURRENT_UV_INDEX_SYDNEY)),
        Fixtures.clock,
    ).fetch(request)

    private suspend fun metNo() = MetNoSource(
        RecordingTransport(Fixtures.load(Fixtures.MET_NO_SYDNEY)),
        "openuv/0.1 (+https://github.com/guttermonk/openuv)",
        Fixtures.clock,
    ).fetch(request)

    @Test
    fun `the three sources disagree materially on the same place and hour`() = runBlocking {
        val a = assertNotNull(DangerWindows.uvAt(openMeteo(), sharedHour))
        val b = assertNotNull(DangerWindows.uvAt(currentUvIndex(), sharedHour))
        val c = assertNotNull(DangerWindows.uvAt(metNo(), sharedHour))

        assertEquals(9.15, a, 1e-9)
        assertEquals(11.3, b, 1e-9)
        assertEquals(10.6, c, 1e-9)

        // A 2.15-point spread on a scale whose top band starts at 11.
        assertTrue(abs(b - a) > 2.0, "spread between sources should be material")
    }

    @Test
    fun `switching source can change the band, not just the number`() = runBlocking {
        val a = assertNotNull(DangerWindows.uvAt(openMeteo(), sharedHour))
        val b = assertNotNull(DangerWindows.uvAt(currentUvIndex(), sharedHour))

        // 9.15 and 11.3 straddle the 11.0 boundary, so a fallback does not merely shift the
        // headline figure — it repaints the widget from "Very high" to "Extreme". The user
        // ordering the chain is choosing between models, not between mirrors of one truth.
        assertEquals(UvBand.VERY_HIGH, UvBand.of(a))
        assertEquals(UvBand.EXTREME, UvBand.of(b))
        assertNotEquals(UvBand.of(a), UvBand.of(b))
    }

    @Test
    fun `the spread is model disagreement, not cloud handling`() = runBlocking {
        // If Open-Meteo forecasts no cloud for a given hour, its cloud-adjusted uv_index
        // and its uv_index_clear_sky agree. Where they do agree, met.no reading higher
        // cannot be blamed on its clear-sky-only limitation — and currentuvindex is not
        // clear-sky at all. The models simply differ.
        val hourly = Json { ignoreUnknownKeys = true }
            .decodeFromString<Probe>(Fixtures.load(Fixtures.OPEN_METEO_SYDNEY))
            .hourly

        val dayOne = hourly.time.indices.filter { hourly.time[it].startsWith("2026-12-06") }
        assertEquals(24, dayOne.size)

        val adjusted = dayOne.map { hourly.uvIndex[it] }
        val clearSky = dayOne.map { hourly.uvIndexClearSky[it] }
        assertEquals(clearSky, adjusted, "2026-12-06 should be a cloud-free forecast")

        // The following day is *not* cloud-free, which is what the adjustment looks like
        // when it bites: 8.75 clear-sky against 5.05 adjusted at the same hour.
        val dayTwo = hourly.time.indices.filter { hourly.time[it].startsWith("2026-12-07") }
        assertNotEquals(
            dayTwo.map { hourly.uvIndexClearSky[it] },
            dayTwo.map { hourly.uvIndex[it] },
            "2026-12-07 is cloudy, so the two series must differ",
        )

        val adjustedPeak = assertNotNull(dayTwo.mapNotNull { hourly.uvIndex[it] }.maxOrNull())
        val clearPeak = assertNotNull(dayTwo.mapNotNull { hourly.uvIndexClearSky[it] }.maxOrNull())
        assertTrue(
            clearPeak - adjustedPeak > 1.0,
            "clear-sky overstates a cloudy day: $clearPeak vs $adjustedPeak",
        )
    }

    @Test
    fun `window start differs by source but the 1x1 widget renders both alike`() = runBlocking {
        val first = assertNotNull(DangerWindows.compute(openMeteo(), day))
        val second = assertNotNull(DangerWindows.compute(currentUvIndex(), day))

        // Six minutes apart on the start and forty-nine on the end — close enough that the
        // hour-rounded compact view is identical, even though the peaks are 3.0 apart.
        assertEquals(first.compactStartHour, second.compactStartHour)
        assertEquals(first.compactEndHour, second.compactEndHour)
        assertTrue(second.peak - first.peak > 2.5, "${second.peak} vs ${first.peak}")
    }

    @Serializable
    private data class Probe(val hourly: Hourly) {
        @Serializable
        data class Hourly(
            val time: List<String>,
            @SerialName("uv_index") val uvIndex: List<Double?>,
            @SerialName("uv_index_clear_sky") val uvIndexClearSky: List<Double?>,
        )
    }
}
