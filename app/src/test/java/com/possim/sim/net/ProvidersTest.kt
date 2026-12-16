package com.possim.sim.net

import com.possim.sim.core.LatLon
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProvidersTest {
    private fun fixture(name: String) = javaClass.classLoader!!.getResource("fixtures/$name")!!.readText()

    @Test fun photon() {
        val r = PhotonGeocoder.parse(fixture("photon.json"))
        assertTrue(r.isNotEmpty())
        assertEquals("Marienplatz", r[0].name)
        assertEquals(48.1367, r[0].position.lat, 1e-3)
        assertTrue(r[0].detail.contains("München"))
    }

    @Test fun nominatim() {
        val r = NominatimGeocoder.parseSearch(fixture("nomi.json"))
        assertTrue(r.isNotEmpty())
        assertEquals(48.137, r[0].position.lat, 1e-2)
    }

    @Test fun valhallaRouteAndAttributes() {
        val base = ValhallaRouter.parseRoute(fixture("valhalla_route.json"))
        assertEquals(13693.0, base.length, 150.0) // summary.length = 13.693 km
        assertTrue(base.maneuvers.size > 5)
        assertEquals(1666.9, base.durationS!!, 1.0)
        val attrs = ValhallaRouter.parseAttributes(fixture("valhalla_ta.json"), 0.0, base.length)
        assertTrue(attrs.size > 50)
        assertTrue(attrs.any { it.speedLimitKmh == 50 })
        assertTrue(attrs.any { it.tunnel })
        assertEquals(base.length, attrs.last().endM, 5.0)
        // Attributes are contiguous and ordered.
        attrs.zipWithNext().forEach { (a, b) -> assertTrue(b.startM >= a.startM - 1e-6) }
    }

    @Test fun osrm() {
        val r = OsrmRouter.parse(fixture("osrm.json"))
        assertEquals(13750.8, r.length, 150.0)
        assertTrue(r.attrs.isNotEmpty())
        assertTrue(r.maneuvers.isNotEmpty())
    }

    @Test fun httpSendsUserAgentAndRoutesEndToEnd() = runBlocking {
        val server = MockWebServer()
        val route = fixture("valhalla_route.json")
        val ta = fixture("valhalla_ta.json")
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/route" -> MockResponse().setBody(route)
                "/trace_attributes" -> MockResponse().setBody(ta)
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val http = Http({ "PosSim-Test/1.0" }, null)
            val r = ValhallaRouter(http, server.url("/").toString()).route(
                listOf(LatLon(48.137, 11.575), LatLon(48.2188, 11.6247)), RouteProfile.SHORTEST, "en", 90.0,
            )
            assertTrue(r.attrs.isNotEmpty())
            val req = server.takeRequest()
            assertEquals("PosSim-Test/1.0", req.getHeader("User-Agent"))
            val body = req.body.readUtf8()
            assertTrue(body, body.contains("\"shortest\":true"))
            assertTrue(body, body.contains("\"heading\":90"))
        } finally { server.shutdown() }
    }

    @Test fun rateLimiterSpacesRequests() {
        val limiter = HostRateLimiter { 200L }
        val server = MockWebServer()
        repeat(3) { server.enqueue(MockResponse().setBody("{}")) }
        server.start()
        val client = okhttp3.OkHttpClient.Builder().addInterceptor(limiter).build()
        val t0 = System.currentTimeMillis()
        repeat(3) { client.newCall(okhttp3.Request.Builder().url(server.url("/")).build()).execute().close() }
        assertTrue(System.currentTimeMillis() - t0 >= 400)
        server.shutdown()
    }

    @Test fun elevationProfile() = runBlocking {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val n = request.requestUrl!!.queryParameter("latitude")!!.split(',').size
                return MockResponse().setBody("{\"elevation\":[" + (1..n).joinToString(",") { "500.0" } + "]}")
            }
        }
        server.start()
        val http = Http({ "t" }, null)
        val r = com.possim.sim.core.Route(listOf(LatLon(48.0, 11.0), LatLon(48.1, 11.0)))
        val prof = OpenMeteoElevation(http, server.url("/").toString()).profileFor(r)
        assertTrue(prof.size > 50)
        assertNotNull(prof.first())
        server.shutdown()
    }
}
