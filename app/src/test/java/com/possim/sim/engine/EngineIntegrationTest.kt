package com.possim.sim.engine

import android.app.AppOpsManager
import android.app.Application
import android.location.Location
import android.location.LocationManager
import android.os.Process
import androidx.test.core.app.ApplicationProvider
import com.possim.sim.core.ActionType
import com.possim.sim.core.EdgeAttr
import com.possim.sim.core.Geo
import com.possim.sim.core.LatLon
import com.possim.sim.core.Route
import com.possim.sim.core.Scenario
import com.possim.sim.core.ScenarioAction
import com.possim.sim.core.ScenarioStep
import com.possim.sim.core.SimMode
import com.possim.sim.core.SpeedMode
import com.possim.sim.core.Trigger
import com.possim.sim.core.TriggerType
import com.possim.sim.data.SettingsRepository
import com.possim.sim.data.Storage
import com.possim.sim.net.Http
import com.possim.sim.remote.RemoteServer
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * End-to-end engine tests on Android 12 (API 31) framework code: commands → simulator →
 * degradation → LocationManager test providers → what a navigation app would read.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31], application = Application::class)
class EngineIntegrationTest {
    private lateinit var ctx: Application
    private lateinit var settings: SettingsRepository
    private lateinit var storage: Storage
    private lateinit var c: SimController
    private lateinit var lm: LocationManager

    @Before fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        shadowOf(ctx.getSystemService(AppOpsManager::class.java))
            .setMode(AppOpsManager.OPSTR_MOCK_LOCATION, Process.myUid(), ctx.packageName, AppOpsManager.MODE_ALLOWED)
        lm = ctx.getSystemService(LocationManager::class.java)
        // Listen like a navigation app would (direct executor: delivery on the publishing thread).
        settings = SettingsRepository(ctx)
        settings.update { it.copy(intervalS = 0.05, elevation = com.possim.sim.data.ElevationType.OFF, laneOffsetM = 0.0) }
        storage = Storage(ctx)
        c = SimController(ctx, settings, storage, Http({ "test" }, null), clock = { System.nanoTime() / 1_000_000 })
        c.output.onPublished = { p, l -> received[p] = l }
    }

    @After fun tearDown() { c.shutdown(); Thread.sleep(100) }

    private fun await(timeoutMs: Long = 8000, what: String, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (cond()) return
            Thread.sleep(20)
        }
        throw AssertionError("Timed out waiting for: $what (outputs=${c.output.statuses}, fixes=${c.snapshot().fixesSent}, gpsLast=${last()}, providers=${lm.allProviders})")
    }

    /** Locations exactly as handed to LocationManager.setTestProviderLocation(). */
    private val received = java.util.concurrent.ConcurrentHashMap<String, Location>()

    private fun last(provider: String = LocationManager.GPS_PROVIDER): Location? = received[provider]

    @Test fun staticPositionIsPublishedOnAllProviders() {
        c.setPosition(LatLon(48.1, 11.5), 520.0, 90.0)
        c.setStreaming(true)
        await(what = "gps fix") { last()?.let { kotlin.math.abs(it.latitude - 48.1) < 1e-9 } == true }
        val l = last()!!
        assertEquals(11.5, l.longitude, 1e-9)
        assertEquals(520.0, l.altitude, 1e-9)
        assertEquals(90f, l.bearing, 1e-3f)
        assertEquals(12, l.extras!!.getInt("satellites"))
        assertTrue("framework requires complete fixes", l.isComplete)
        assertEquals(LocationManager.GPS_PROVIDER, l.provider)
        assertEquals("STATIC", l.extras!!.getString("possim.mode"))
        assertNotNull(last(LocationManager.FUSED_PROVIDER))
        assertTrue(last(LocationManager.NETWORK_PROVIDER)!!.accuracy >= 25f)
        assertTrue(c.snapshot().mockAllowed)
        // Streaming re-sends with fresh timestamps.
        val t0 = l.time
        await(what = "fresh timestamp") { (last()?.time ?: 0) > t0 }
    }

    @Test fun drivesRouteWithSpeedLimitsAndArrives() {
        val a = LatLon(48.0, 11.0)
        val r = Route(listOf(a, Geo.destination(a, 0.0, 2000.0)), listOf(EdgeAttr(0.0, 2000.0, speedLimitKmh = 50, roadClass = "secondary")), name = "north")
        storage.saveRoute(r, "north")
        settings.update { it.copy(speedMode = SpeedMode.LIMITS, keepStreamingIdle = true) }
        c.setMultiplier(20.0)
        c.loadSavedRoute("north", autoStart = true)
        await(what = "driving") { c.snapshot().vehicle.distanceM > 300 }
        await(what = "cruise speed") { (last()?.speed ?: 0f) > 13.5f }
        val l = last()!!
        assertEquals(50 / 3.6, l.speed.toDouble(), 0.5)
        assertEquals(0.0, Geo.bearingDiff(0.0, l.bearing.toDouble()), 2.0)
        assertTrue(l.latitude > 48.0)
        assertEquals(50.0, l.extras!!.getDouble("possim.speed_limit"), 1e-9)
        assertEquals("secondary", l.extras!!.getString("possim.road_class"))
        assertTrue(l.extras!!.getDouble("possim.route_offset") > 300)
        await(12000, "arrival") { c.snapshot().vehicle.mode == SimMode.STATIC && c.snapshot().fixesSent > 10 }
        assertEquals(0.0, Geo.distance(r.end, c.snapshot().vehicle.position), 1.0)
        assertTrue(c.snapshot().streaming)
    }

    @Test fun tunnelSuppressesFixesButVehicleKeepsMoving() {
        val a = LatLon(48.0, 11.0)
        val r = Route(listOf(a, Geo.destination(a, 90.0, 3000.0)), listOf(
            EdgeAttr(0.0, 300.0, speedLimitKmh = 50), EdgeAttr(300.0, 3000.0, speedLimitKmh = 50, tunnel = true)))
        storage.saveRoute(r, "tunnel")
        c.setMultiplier(10.0)
        c.loadSavedRoute("tunnel", autoStart = true)
        await(what = "inside tunnel") { c.snapshot().vehicle.inTunnel }
        Thread.sleep(300)
        val sent = c.snapshot().fixesSent
        val d = c.snapshot().vehicle.distanceM
        Thread.sleep(600)
        assertEquals(sent, c.snapshot().fixesSent)
        assertTrue(c.snapshot().vehicle.distanceM > d + 10)
        assertEquals(com.possim.sim.core.GnssState.OUTAGE, c.snapshot().gnssState)
    }

    @Test fun scenarioRunsActionsInOrder() {
        val a = LatLon(48.0, 11.0)
        storage.saveRoute(Route(listOf(a, Geo.destination(a, 0.0, 1500.0))), "scen")
        val s = Scenario("t", steps = listOf(
            ScenarioStep(Trigger(TriggerType.TIME, 0.0), ScenarioAction(ActionType.SET_POSITION, mapOf("lat" to "48.0", "lon" to "11.0"))),
            ScenarioStep(Trigger(TriggerType.AFTER_PREVIOUS, 0.1), ScenarioAction(ActionType.SET_MULTIPLIER, mapOf("value" to "20"))),
            ScenarioStep(Trigger(TriggerType.AFTER_PREVIOUS, 0.0), ScenarioAction(ActionType.START_ROUTE, mapOf("routeFile" to "scen"))),
            ScenarioStep(Trigger(TriggerType.PROGRESS, 30.0), ScenarioAction(ActionType.OUTAGE, mapOf("durationS" to "5"))),
            ScenarioStep(Trigger(TriggerType.ROUTE_END), ScenarioAction(ActionType.MARK, mapOf("text" to "done"))),
        ))
        c.runScenario(s)
        await(what = "route active") { c.snapshot().vehicle.mode == SimMode.ROUTE }
        await(15000, "scenario finished") { c.snapshot().scenarioName == null }
        assertEquals(SimMode.STATIC, c.snapshot().vehicle.mode)
    }

    @Test fun commandDispatcherAndRemoteApi() {
        val d = CommandDispatcher(c)
        d.execute("setPosition", mapOf("lat" to "48.2", "lon" to "11.6", "heading" to "180"))
        await(what = "position") { kotlin.math.abs(c.snapshot().vehicle.position.lat - 48.2) < 1e-9 }
        assertEquals(48.2, d.stateJson().getDouble("lat"), 1e-9)
        try { d.execute("noSuchCommand", emptyMap()); throw AssertionError("expected failure") } catch (e: CommandDispatcher.CommandException) {}
        try { d.execute("setPosition", mapOf("lat" to "x")); throw AssertionError("expected failure") } catch (e: CommandDispatcher.CommandException) {}

        val server = RemoteServer(ctx, settings, d, storage, 0)
        server.startServer()
        try {
            val base = "http://127.0.0.1:${server.listeningPort}"
            val http = OkHttpClient()
            http.newCall(Request.Builder().url("$base/api/state").build()).execute().use { assertEquals(401, it.code) }
            val token = settings.value.remoteToken
            http.newCall(Request.Builder().url("$base/api/state?t=$token").build()).execute().use {
                assertEquals(200, it.code)
                assertTrue(JSONObject(it.body!!.string()).getBoolean("ok"))
            }
            val body = "{\"lat\":48.3,\"lon\":11.7}".toRequestBody("application/json".toMediaType())
            http.newCall(Request.Builder().url("$base/api/cmd/setPosition").header("X-PosSim-Token", token).post(body).build()).execute().use {
                assertEquals(200, it.code)
            }
            await(what = "remote position") { kotlin.math.abs(c.snapshot().vehicle.position.lat - 48.3) < 1e-9 }
            val up = "<gpx><trk><trkseg><trkpt lat=\"48\" lon=\"11\"/><trkpt lat=\"48.01\" lon=\"11\"/></trkseg></trk></gpx>".toRequestBody()
            http.newCall(Request.Builder().url("$base/api/upload?t=$token&name=up.gpx").post(up).build()).execute().use { assertEquals(200, it.code) }
            assertTrue(storage.listImports().any { it.name == "up.gpx" })
            http.newCall(Request.Builder().url("$base/api/cmd/bogus?t=$token").build()).execute().use { assertEquals(400, it.code) }
        } finally { server.stop() }
    }

    @Test fun shutdownRemovesTestProviders() {
        c.setPosition(LatLon(48.1, 11.5))
        c.setStreaming(true)
        await(what = "providers") { c.output.active }
        c.shutdown()
        await(what = "providers removed") { !c.output.active }
        await(what = "streaming off") { !c.snapshot().streaming }
        assertFalse(c.snapshot().sessionActive)
    }
}
