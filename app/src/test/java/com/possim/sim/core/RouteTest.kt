package com.possim.sim.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteTest {
    private val a = LatLon(48.0, 11.0)
    /** 1 km north, then 1 km east. */
    fun lRoute(attrs: List<EdgeAttr> = emptyList()): Route {
        val b = Geo.destination(a, 0.0, 1000.0)
        val c = Geo.destination(b, 90.0, 1000.0)
        return Route(listOf(a, b, b, c), attrs)
    }

    @Test fun lengthAndDedupe() {
        val r = lRoute()
        assertEquals(3, r.points.size)
        assertEquals(2000.0, r.length, 0.5)
    }

    @Test fun positionAndBearing() {
        val r = lRoute()
        assertEquals(500.0, Geo.distance(a, r.positionAt(500.0)), 0.5)
        assertEquals(0.0, r.bearingAt(500.0), 0.5)
        assertEquals(90.0, r.bearingAt(1500.0), 0.5)
        assertEquals(r.end.lat, r.positionAt(99999.0).lat, 1e-9)
    }

    @Test fun curvatureSignAtCorner() {
        val r = lRoute()
        assertTrue("right turn is positive", r.curvatureAt(1000.0) > 0.01)
        assertEquals(0.0, r.curvatureAt(400.0), 1e-4)
    }

    @Test fun attributesLookup() {
        val r = lRoute(listOf(EdgeAttr(0.0, 800.0, speedLimitKmh = 50), EdgeAttr(800.0, 1200.0, tunnel = true), EdgeAttr(1200.0, 2000.0, speedLimitKmh = 100)))
        assertEquals(50, r.attrAt(10.0)?.speedLimitKmh)
        assertTrue(r.inTunnel(1000.0))
        assertEquals(100, r.attrAt(1999.0)?.speedLimitKmh)
        assertEquals(1, r.tunnelRanges().size)
        assertEquals(800.0, r.tunnelRanges()[0].start, 1e-9)
    }

    @Test fun reversedRoute() {
        val r = lRoute(listOf(EdgeAttr(0.0, 500.0, speedLimitKmh = 30), EdgeAttr(500.0, r0len(), speedLimitKmh = 80)))
        val rr = r.reversed()
        assertEquals(r.length, rr.length, 1e-6)
        assertEquals(80, rr.attrAt(10.0)?.speedLimitKmh)
        assertEquals(30, rr.attrAt(rr.length - 10)?.speedLimitKmh)
    }
    private fun r0len() = lRoute().length

    @Test fun projection() {
        val r = lRoute()
        val p = Geo.lateralOffset(r.positionAt(700.0), 0.0, 15.0)
        assertEquals(700.0, r.project(p), 1.0)
    }

    @Test fun timedTrace() {
        val b = Geo.destination(a, 0.0, 1000.0)
        val r = Route(listOf(a, b), timesMs = listOf(0L, 100_000L))
        assertTrue(r.hasTiming)
        assertEquals(500.0, r.distanceAtTime(50.0), 0.5)
        assertEquals(1000.0, r.distanceAtTime(500.0), 0.5)
    }

    @Test fun nextTurnFromGeometry() {
        val r = lRoute()
        val m = r.nextTurn(100.0)
        assertTrue(m != null && kotlin.math.abs(m.distanceM - 1000.0) < 40)
        assertNull(r.nextTurn(1300.0))
    }

    @Test fun elevationInterpolation() {
        val r = Route(listOf(a, Geo.destination(a, 0.0, 1000.0)), elevations = listOf(0.0 to 100.0, 1000.0 to 200.0))
        assertEquals(150.0, r.altitudeAt(500.0)!!, 1e-6)
        assertEquals(10.0, r.gradePercentAt(500.0)!!, 0.01)
        assertFalse(r.hasTiming)
    }

    @Test fun routeJsonRoundTrip() {
        val r = Route(lRoute().points, listOf(EdgeAttr(0.0, 2000.0, 70, "primary", tunnel = true, laneCount = 2, name = "Main St")),
            listOf(Maneuver(1000.0, "Turn right", "10", 0.0, 90.0)), listOf(1000.0), "test", "unit", listOf(0.0 to 500.0, 2000.0 to 520.0), 123.0)
        val back = RouteJson.fromJson(org.json.JSONObject(RouteJson.toJson(r).toString()))
        assertEquals(r.length, back.length, 0.5)
        assertEquals(70, back.attrAt(5.0)?.speedLimitKmh)
        assertEquals("Main St", back.attrAt(5.0)?.name)
        assertEquals(1, back.maneuvers.size)
        assertEquals(listOf(1000.0), back.stopDistances)
        assertEquals(510.0, back.altitudeAt(1000.0)!!, 0.5)
        assertEquals(123.0, back.durationS!!, 1e-9)
    }
}
