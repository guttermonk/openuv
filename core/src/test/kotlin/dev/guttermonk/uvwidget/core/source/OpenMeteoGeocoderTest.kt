package dev.guttermonk.uvwidget.core.source

import java.io.IOException
import java.time.ZoneId
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class OpenMeteoGeocoderTest {

    private fun geocoder(body: String) = OpenMeteoGeocoder(RecordingTransport(body))

    @Test
    fun `results carry the zone of each individual place`() = runBlocking {
        val result = geocoder(Fixtures.load(Fixtures.GEOCODING_DENVER)).search("Denver")

        val places = assertIs<GeocodeResult.Found>(result).places
        assertEquals(5, places.size)

        // Five real places called Denver across four zones. Defaulting the zone to the
        // device's would compute the danger window against the wrong day boundary for four
        // of the five.
        assertEquals(ZoneId.of("America/Denver"), places[0].zone)
        assertEquals(ZoneId.of("America/New_York"), places[1].zone)
        assertEquals(
            listOf("Colorado", "Pennsylvania", "North Carolina", "Iowa", "Indiana"),
            places.map { it.admin1 },
        )
    }

    @Test
    fun `the label carries what distinguishes one result from another`() = runBlocking {
        val places = assertIs<GeocodeResult.Found>(
            geocoder(Fixtures.load(Fixtures.GEOCODING_DENVER)).search("Denver"),
        ).places

        assertEquals("Denver, Colorado, United States", places[0].label)
        assertEquals("Denver, Pennsylvania, United States", places[1].label)
        // Identical names are useless on their own; the labels must differ.
        assertEquals(5, places.map { it.label }.distinct().size)
    }

    @Test
    fun `a response with no results key means no matches, not malformed`() = runBlocking {
        // Open-Meteo omits `results` entirely rather than returning an empty array, so a
        // strict parser would report a typo as an upstream failure.
        val body = Fixtures.load(Fixtures.GEOCODING_EMPTY)
        assertTrue(!body.contains("results"), "fixture should have no results key: $body")

        assertEquals(GeocodeResult.NoMatches, geocoder(body).search("zzzqqqnotaplace"))
    }

    @Test
    fun `an entry with an unresolvable zone is dropped`() = runBlocking {
        val body = """
            {"results":[
              {"name":"Real","latitude":1.0,"longitude":2.0,"timezone":"Europe/Oslo"},
              {"name":"Bogus","latitude":3.0,"longitude":4.0,"timezone":"Mars/Olympus_Mons"}]}
        """.trimIndent()

        val places = assertIs<GeocodeResult.Found>(geocoder(body).search("whatever")).places

        assertEquals(listOf("Real"), places.map { it.name })
    }

    @Test
    fun `results that all drop out degrade to no matches`() = runBlocking {
        val body = """
            {"results":[{"name":"Bogus","latitude":1.0,"longitude":2.0,"timezone":"Nowhere/Nothing"}]}
        """.trimIndent()

        assertEquals(GeocodeResult.NoMatches, geocoder(body).search("bogus"))
    }

    @Test
    fun `short and blank queries never reach the network`() = runBlocking {
        val transport = RecordingTransport(Fixtures.load(Fixtures.GEOCODING_DENVER))
        val geocoder = OpenMeteoGeocoder(transport)

        assertEquals(GeocodeResult.NoMatches, geocoder.search(""))
        assertEquals(GeocodeResult.NoMatches, geocoder.search("   "))
        assertEquals(GeocodeResult.NoMatches, geocoder.search("D"))

        assertEquals(null, transport.url, "a half-typed query is not a search")
    }

    @Test
    fun `the query is URL-encoded`() = runBlocking {
        val transport = RecordingTransport(Fixtures.load(Fixtures.GEOCODING_DENVER))
        OpenMeteoGeocoder(transport).search("San Francisco")

        val url = transport.url
        assertTrue(url != null && url.contains("name=San+Francisco"), "got: $url")
        assertTrue(!url!!.contains("name=San Francisco"), "a raw space breaks the request")
    }

    @Test
    fun `non-ascii queries survive encoding`() = runBlocking {
        val transport = RecordingTransport(Fixtures.load(Fixtures.GEOCODING_DENVER))
        OpenMeteoGeocoder(transport).search("Tromsø")

        assertTrue(transport.url!!.contains("name=Troms%C3%B8"), transport.url!!)
    }

    @Test
    fun `a transport failure is reported, not thrown`() = runBlocking {
        // The config screen has to render this as a line of text, not crash on it.
        val geocoder = OpenMeteoGeocoder(FailingTransport(IOException("no route to host")))

        val result = assertIs<GeocodeResult.Failed>(geocoder.search("Denver"))
        assertEquals("no route to host", result.message)
    }

    @Test
    fun `garbage is reported as a failure`() = runBlocking {
        val result = assertIs<GeocodeResult.Failed>(geocoder("<html>502</html>").search("Denver"))

        assertEquals("unexpected response", result.message)
    }

    @Test
    fun `language falls back to english for anything unusable`() {
        assertEquals("en", OpenMeteoGeocoder.languageFor(Locale.ENGLISH))
        assertEquals("nb", OpenMeteoGeocoder.languageFor(Locale.forLanguageTag("nb-NO")))
        assertEquals("de", OpenMeteoGeocoder.languageFor(Locale.GERMANY))
        assertEquals("en", OpenMeteoGeocoder.languageFor(Locale.forLanguageTag("und")))
    }
}
