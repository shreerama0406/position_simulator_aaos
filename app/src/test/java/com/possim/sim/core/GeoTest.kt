package com.possim.sim.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class GeoTest {
    private val munich = LatLon(48.137154, 11.576124)
    private val berlin = LatLon(52.520008, 13.404954)

    @Test fun distanceMunichBerlin() = assertEquals(504_000.0, Geo.distance(munich, berlin), 2_000.0)

    @Test fun bearingCardinal() {
        assertEquals(0.0, Geo.bearing(LatLon(0.0, 0.0), LatLon(1.0, 0.0)), 1e-6)
        assertEquals(90.0, Geo.bearing(LatLon(0.0, 0.0), LatLon(0.0, 1.0)), 1e-6)
        assertEquals(180.0, Geo.bearing(LatLon(1.0, 0.0), LatLon(0.0, 0.0)), 1e-6)
    }

    @Test fun destinationRoundTrip() {
        val d = Geo.destination(munich, 37.0, 1234.0)
        assertEquals(1234.0, Geo.distance(munich, d), 0.01)
        assertEquals(37.0, Geo.bearing(munich, d), 0.01)
    }

    @Test fun lateralOffsetIsPerpendicular() {
        val p = Geo.lateralOffset(munich, 0.0, 10.0)
        assertEquals(90.0, Geo.bearing(munich, p), 0.1)
        assertEquals(10.0, Geo.distance(munich, p), 0.01)
    }

    @Test fun bearingDiffWraps() {
        assertEquals(20.0, Geo.bearingDiff(350.0, 10.0), 1e-9)
        assertEquals(-20.0, Geo.bearingDiff(10.0, 350.0), 1e-9)
    }

    @Test fun polylineRoundTrip() {
        val pts = listOf(munich, LatLon(48.2, 11.6), LatLon(-33.9, 151.2), LatLon(48.137, -122.4))
        for (prec in listOf(5, 6)) {
            val back = Geo.decodePolyline(Geo.encodePolyline(pts, prec), prec)
            assertEquals(pts.size, back.size)
            pts.zip(back).forEach { (a, b) -> assertEquals(0.0, Geo.distance(a, b), 1.5) }
        }
        // Google's reference example (precision 5).
        val ref = Geo.decodePolyline("_p~iF~ps|U_ulLnnqC_mqNvxq`@", 5)
        assertEquals(38.5, ref[0].lat, 1e-6); assertEquals(-120.2, ref[0].lon, 1e-6)
        assertEquals(43.252, ref[2].lat, 1e-6); assertEquals(-126.453, ref[2].lon, 1e-6)
    }

    @Test fun parsesCoordinateFormats() {
        fun check(s: String, lat: Double, lon: Double) {
            val p = Geo.parseCoordinates(s)
            assertNotNull("parse '$s'", p)
            assertEquals(s, lat, p!!.lat, 1e-5); assertEquals(s, lon, p.lon, 1e-5)
        }
        check("48.137154, 11.576124", 48.137154, 11.576124)
        check("48.137154 11.576124", 48.137154, 11.576124)
        check("-33.8688,151.2093", -33.8688, 151.2093)
        check("48°8'13.8\"N 11°34'34.0\"E", 48.137167, 11.576111)
        check("N 48° 8.230' E 11° 34.567'", 48.137167, 11.576117)
        check("33.8688S 151.2093E", -33.8688, 151.2093)
        check("40°26'46\"N 79°58'56\"W", 40.446111, -79.982222)
        check("geo:48.1,11.5?z=12", 48.1, 11.5)
        assertNull(Geo.parseCoordinates("hello"))
        assertNull(Geo.parseCoordinates("95.0, 10.0"))
        assertNull(Geo.parseCoordinates("48.1"))
    }
}
