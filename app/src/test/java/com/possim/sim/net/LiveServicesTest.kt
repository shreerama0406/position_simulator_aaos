package com.possim.sim.net

import com.possim.sim.core.LatLon
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Hits the real public services. Run with: ./gradlew testDebugUnitTest -Dpossim.live=true */
class LiveServicesTest {
    private val enabled = System.getProperty("possim.live") == "true"
    private val http = Http({ "PosSim-CI/1.0 (Android Automotive test tool)" }, null)
    private val a = LatLon(48.137154, 11.576124)
    private val b = LatLon(48.2188, 11.6247)

    @Test fun photon() = runBlocking {
        assumeTrue(enabled)
        assertTrue(PhotonGeocoder(http, "https://photon.komoot.io").search("Marienplatz München", a, "de").isNotEmpty())
        assertTrue(PhotonGeocoder(http, "https://photon.komoot.io").reverse(a, "de") != null)
    }

    @Test fun nominatim() = runBlocking {
        assumeTrue(enabled)
        assertTrue(NominatimGeocoder(http, "https://nominatim.openstreetmap.org").search("Marienplatz München", a, "de").isNotEmpty())
    }

    @Test fun valhalla() = runBlocking {
        assumeTrue(enabled)
        val r = ValhallaRouter(http, "https://valhalla1.openstreetmap.de").route(listOf(a, b), RouteProfile.FASTEST, "en", 0.0)
        println("Valhalla: ${r.length} m, ${r.attrs.size} attrs, limits=${r.attrs.count { it.speedLimitKmh != null }}, tunnels=${r.tunnelRanges().size}")
        assertTrue(r.length > 10_000 && r.attrs.isNotEmpty())
    }

    @Test fun osrm() = runBlocking {
        assumeTrue(enabled)
        val r = OsrmRouter(http, "https://router.project-osrm.org").route(listOf(a, b), RouteProfile.FASTEST, "en", 0.0)
        println("OSRM: ${r.length} m, ${r.attrs.size} attrs")
        assertTrue(r.length > 10_000)
    }

    @Test fun elevation() = runBlocking {
        assumeTrue(enabled)
        val e = OpenMeteoElevation(http).elevations(listOf(a, b))
        println("Open-Meteo: $e")
        assertTrue(e.all { it != null && it > 400 })
    }
}
