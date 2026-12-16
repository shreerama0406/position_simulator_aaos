package com.possim.sim.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TraceParsersTest {
    @Test fun gpxTrackWithTimes() {
        val gpx = """<?xml version="1.0"?><gpx version="1.1" creator="x" xmlns="http://www.topografix.com/GPX/1/1">
            <trk><name>Morning</name><trkseg>
            <trkpt lat="48.0" lon="11.0"><ele>500</ele><time>2024-05-01T08:00:00Z</time></trkpt>
            <trkpt lat="48.001" lon="11.0"><ele>502</ele><time>2024-05-01T08:00:10Z</time></trkpt>
            <trkpt lat="48.002" lon="11.0"><ele>504</ele><time>2024-05-01T08:00:20.5Z</time></trkpt>
            </trkseg></trk></gpx>"""
        val t = TraceParsers.parse("a.gpx", gpx.toByteArray())
        assertEquals("Morning", t.name)
        assertEquals(3, t.points.size)
        assertTrue(t.hasTiming)
        val r = t.toRoute()
        assertTrue(r.hasTiming)
        assertEquals(20.5, r.timedDurationS, 1e-6)
        assertEquals(503.0, r.altitudeAt(r.length * 0.75)!!, 0.6)
    }

    @Test fun gpxRouteWithoutTimes() {
        val gpx = """<gpx><rte><rtept lat="1" lon="2"/><rtept lat="1.01" lon="2"/></rte></gpx>"""
        val t = TraceParsers.parse("r.gpx", gpx.toByteArray())
        assertEquals(2, t.points.size)
        assertFalse(t.hasTiming)
    }

    @Test fun kmlLineStringAndGxTrack() {
        val kml = """<kml xmlns="http://www.opengis.net/kml/2.2"><Document><Placemark><LineString><coordinates>
            11.0,48.0,500 11.001,48.0,501
            11.002,48.0,502</coordinates></LineString></Placemark></Document></kml>"""
        val t = TraceParsers.parse("x.kml", kml.toByteArray())
        assertEquals(3, t.points.size)
        assertEquals(11.002, t.points[2].position.lon, 1e-9)
        val gx = """<kml xmlns:gx="http://www.google.com/kml/ext/2.2"><gx:Track>
            <when>2024-01-01T00:00:00Z</when><when>2024-01-01T00:00:05Z</when>
            <gx:coord>11.0 48.0 500</gx:coord><gx:coord>11.001 48.0 500</gx:coord></gx:Track></kml>"""
        val t2 = TraceParsers.parse("t.kml", gx.toByteArray())
        assertTrue(t2.hasTiming)
    }

    @Test fun geoJsonFeatureCollection() {
        val js = """{"type":"FeatureCollection","features":[{"type":"Feature","properties":{"coordTimes":["2024-01-01T00:00:00Z","2024-01-01T00:00:10Z"]},
            "geometry":{"type":"LineString","coordinates":[[11.0,48.0],[11.001,48.001]]}}]}"""
        val t = TraceParsers.parse("x.geojson", js.toByteArray())
        assertEquals(2, t.points.size)
        assertTrue(t.hasTiming)
        assertEquals(48.001, t.points[1].position.lat, 1e-9)
    }

    private fun nmea(body: String): String {
        var cs = 0
        for (c in body) cs = cs xor c.code
        return "$" + body + "*" + String.format("%02X", cs)
    }

    @Test fun nmeaRmcAndGga() {
        val text = listOf(
            nmea("GPGGA,120000.00,4807.038,N,01131.000,E,1,08,0.9,545.4,M,46.9,M,,"),
            nmea("GPRMC,120000.00,A,4807.038,N,01131.000,E,022.4,084.4,230394,003.1,W"),
            nmea("GPRMC,120001.00,A,4807.040,N,01131.010,E,022.4,084.4,230394,003.1,W"),
            "\$GPRMC,120002.00,A,4807.050,N,01131.020,E,022.4,084.4,230394,003.1,W*00", // bad checksum: skipped
            nmea("GPRMC,120003.00,V,,,,,,,230394,,"), // no fix: skipped
        ).joinToString("\r\n")
        val t = TraceParsers.parse("drive.nmea", text.toByteArray())
        assertEquals(2, t.points.size)
        assertEquals(48.1173, t.points[0].position.lat, 1e-4)
        assertEquals(11.516667, t.points[0].position.lon, 1e-5)
        assertEquals(545.4, t.points[0].altitudeM!!, 1e-9)
        assertEquals(22.4 * 0.514444, t.points[0].speedMps!!, 1e-6)
        assertEquals(1000L, t.points[1].timeMs!! - t.points[0].timeMs!!)
    }

    @Test fun csvWithHeaderAndWithout() {
        val csv = "lat;lon;time;alt\n48.0;11.0;1700000000;500\n48.001;11.0;1700000005;501\n"
        val t = TraceParsers.parse("x.csv", csv.toByteArray())
        assertEquals(2, t.points.size)
        assertTrue(t.hasTiming)
        val raw = "48.0,11.0\n48.001,11.0\n48.002,11.0"
        assertEquals(3, TraceParsers.parse("y.csv", raw.toByteArray()).points.size)
    }

    @Test fun possimLogCsvIsReplayable() {
        val csv = "wall_time_ms,utc,sim_time_s,seq,event,truth_lat,truth_lon,sent_lat,sent_lon\n" +
            "1700000000000,x,0,1,,48.0,11.0,48.00001,11.0\n1700000001000,x,1,2,,48.0002,11.0,48.0002,11.0\n"
        val t = TraceParsers.parse("log.csv", csv.toByteArray())
        assertEquals(2, t.points.size)
        assertTrue(t.hasTiming)
    }

    @Test(expected = TraceParseException::class)
    fun emptyFails() { TraceParsers.parse("x.gpx", "<gpx></gpx>".toByteArray()) }
}
