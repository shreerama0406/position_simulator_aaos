package com.possim.sim.core

import org.json.JSONArray
import org.json.JSONObject
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import javax.xml.parsers.DocumentBuilderFactory

data class TracePoint(val position: LatLon, val timeMs: Long? = null, val altitudeM: Double? = null, val speedMps: Double? = null)

data class Trace(val name: String, val points: List<TracePoint>, val format: String) {
    val hasTiming: Boolean get() = points.size >= 2 && points.all { it.timeMs != null } &&
        points.zipWithNext().all { (a, b) -> b.timeMs!! >= a.timeMs!! } && points.last().timeMs!! > points.first().timeMs!!

    fun toRoute(): Route {
        val pts = points.map { it.position }
        val times = if (hasTiming) points.map { it.timeMs!! } else null
        val r0 = Route(pts, name = name, source = format, timesMs = times)
        // Elevation profile from point altitudes, if present.
        val elev = ArrayList<Pair<Double, Double>>()
        if (points.any { it.altitudeM != null }) {
            var d = 0.0
            var prev: LatLon? = null
            for (p in points) {
                prev?.let { d += Geo.distance(it, p.position) }
                prev = p.position
                p.altitudeM?.let { elev.add(d to it) }
            }
        }
        return if (elev.isEmpty()) r0 else Route(pts, elevations = elev, name = name, source = format, timesMs = times)
    }
}

class TraceParseException(msg: String) : Exception(msg)

/** Parsers for GPX, KML, GeoJSON, NMEA 0183 and CSV traces. */
object TraceParsers {

    fun parse(fileName: String, bytes: ByteArray): Trace {
        val name = fileName.substringAfterLast('/').substringBeforeLast('.')
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val text = String(bytes, Charsets.UTF_8).trimStart('\uFEFF')
        val trace = when (ext) {
            "gpx" -> parseGpx(name, bytes)
            "kml" -> parseKml(name, bytes)
            "geojson", "json" -> parseGeoJson(name, text)
            "nmea", "nma", "log" -> parseNmea(name, text)
            "csv", "txt" -> if (text.trimStart().startsWith("$")) parseNmea(name, text) else parseCsv(name, text)
            else -> sniff(name, bytes, text)
        }
        if (trace.points.size < 2) throw TraceParseException("No usable track points in $fileName")
        return trace
    }

    private fun sniff(name: String, bytes: ByteArray, text: String): Trace {
        val head = text.take(512)
        return when {
            head.contains("<gpx") -> parseGpx(name, bytes)
            head.contains("<kml") -> parseKml(name, bytes)
            head.trimStart().startsWith("{") -> parseGeoJson(name, text)
            head.trimStart().startsWith("$") -> parseNmea(name, text)
            else -> parseCsv(name, text)
        }
    }

    private fun xml(bytes: ByteArray) = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = false
        try { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) } catch (_: Exception) {}
    }.newDocumentBuilder().parse(ByteArrayInputStream(bytes))

    fun parseTime(s: String?): Long? {
        if (s.isNullOrBlank()) return null
        val t = s.trim()
        return try { Instant.parse(t).toEpochMilli() } catch (_: Exception) {
            try { OffsetDateTime.parse(t).toInstant().toEpochMilli() } catch (_: Exception) {
                t.toDoubleOrNull()?.let { if (it > 1e11) it.toLong() else (it * 1000).toLong() }
            }
        }
    }

    private fun Element.childText(tag: String): String? {
        val nl = getElementsByTagName(tag)
        return if (nl.length > 0) nl.item(0).textContent else null
    }

    fun parseGpx(name: String, bytes: ByteArray): Trace {
        val doc = xml(bytes)
        val pts = ArrayList<TracePoint>()
        for (tag in listOf("trkpt", "rtept", "wpt")) {
            val nl = doc.getElementsByTagName(tag)
            for (i in 0 until nl.length) {
                val e = nl.item(i) as Element
                val lat = e.getAttribute("lat").toDoubleOrNull() ?: continue
                val lon = e.getAttribute("lon").toDoubleOrNull() ?: continue
                pts.add(
                    TracePoint(
                        LatLon(lat, lon), parseTime(e.childText("time")),
                        e.childText("ele")?.trim()?.toDoubleOrNull(), e.childText("speed")?.trim()?.toDoubleOrNull(),
                    ),
                )
            }
            if (pts.size >= 2) break else pts.clear()
        }
        val trackName = (doc.getElementsByTagName("name").item(0)?.textContent)?.trim()?.takeIf { it.isNotEmpty() } ?: name
        return Trace(trackName, pts, "GPX")
    }

    fun parseKml(name: String, bytes: ByteArray): Trace {
        val doc = xml(bytes)
        val pts = ArrayList<TracePoint>()
        // gx:Track with when/coord pairs.
        val whens = doc.getElementsByTagName("when")
        val coords = doc.getElementsByTagName("gx:coord")
        if (coords.length >= 2) {
            for (i in 0 until coords.length) {
                val v = coords.item(i).textContent.trim().split(Regex("\\s+"))
                if (v.size < 2) continue
                val lon = v[0].toDoubleOrNull() ?: continue
                val lat = v[1].toDoubleOrNull() ?: continue
                val t = if (i < whens.length) parseTime(whens.item(i).textContent) else null
                pts.add(TracePoint(LatLon(lat, lon), t, v.getOrNull(2)?.toDoubleOrNull()))
            }
        }
        if (pts.size < 2) {
            pts.clear()
            val nl = doc.getElementsByTagName("LineString")
            val sources = if (nl.length > 0) (0 until nl.length).map { (nl.item(it) as Element).childText("coordinates") }
            else (0 until doc.getElementsByTagName("coordinates").length).map { doc.getElementsByTagName("coordinates").item(it).textContent }
            for (src in sources) {
                src ?: continue
                for (tuple in src.trim().split(Regex("\\s+"))) {
                    val v = tuple.split(',')
                    if (v.size < 2) continue
                    val lon = v[0].toDoubleOrNull() ?: continue
                    val lat = v[1].toDoubleOrNull() ?: continue
                    pts.add(TracePoint(LatLon(lat, lon), null, v.getOrNull(2)?.toDoubleOrNull()))
                }
            }
        }
        return Trace(name, pts, "KML")
    }

    fun parseGeoJson(name: String, text: String): Trace {
        val root = JSONObject(text)
        val pts = ArrayList<TracePoint>()
        fun addLine(coords: JSONArray, times: JSONArray?) {
            for (i in 0 until coords.length()) {
                val c = coords.getJSONArray(i)
                val t = times?.let { if (i < it.length()) parseTime(it.get(i).toString()) else null }
                pts.add(TracePoint(LatLon(c.getDouble(1), c.getDouble(0)), t, if (c.length() > 2) c.optDouble(2).takeIf { !it.isNaN() } else null))
            }
        }
        fun handleGeometry(g: JSONObject, props: JSONObject?) {
            val times = props?.optJSONArray("coordTimes") ?: props?.optJSONArray("times")
            when (g.optString("type")) {
                "LineString" -> addLine(g.getJSONArray("coordinates"), times)
                "MultiLineString" -> {
                    val arr = g.getJSONArray("coordinates")
                    for (i in 0 until arr.length()) addLine(arr.getJSONArray(i), times?.optJSONArray(i))
                }
                "Point" -> {
                    val c = g.getJSONArray("coordinates")
                    pts.add(TracePoint(LatLon(c.getDouble(1), c.getDouble(0)), parseTime(props?.optString("time"))))
                }
            }
        }
        when (root.optString("type")) {
            "FeatureCollection" -> {
                val f = root.getJSONArray("features")
                for (i in 0 until f.length()) {
                    val feat = f.getJSONObject(i)
                    feat.optJSONObject("geometry")?.let { handleGeometry(it, feat.optJSONObject("properties")) }
                }
            }
            "Feature" -> root.optJSONObject("geometry")?.let { handleGeometry(it, root.optJSONObject("properties")) }
            else -> handleGeometry(root, null)
        }
        return Trace(name, pts, "GeoJSON")
    }

    private fun nmeaCoord(v: String, hemi: String): Double? {
        if (v.isEmpty()) return null
        val dot = v.indexOf('.')
        val degLen = (if (dot < 0) v.length else dot) - 2
        if (degLen < 1) return null
        val deg = v.substring(0, degLen).toDoubleOrNull() ?: return null
        val min = v.substring(degLen).toDoubleOrNull() ?: return null
        val r = deg + min / 60.0
        return if (hemi == "S" || hemi == "W") -r else r
    }

    private fun nmeaChecksumOk(line: String): Boolean {
        val star = line.indexOf('*')
        if (star < 0) return true
        val expected = line.substring(star + 1).trim().take(2).toIntOrNull(16) ?: return false
        var cs = 0
        for (ch in line.substring(1, star)) cs = cs xor ch.code
        return cs == expected
    }

    fun parseNmea(name: String, text: String): Trace {
        val pts = ArrayList<TracePoint>()
        var lastAlt: Double? = null
        var lastDate: LocalDate? = null
        for (raw in text.lineSequence()) {
            val line = raw.trim().let { val i = it.indexOf('$'); if (i < 0) "" else it.substring(i) }
            if (line.length < 6 || !nmeaChecksumOk(line)) continue
            val body = line.substringBefore('*')
            val f = body.split(',')
            val type = f[0].takeLast(3)
            when (type) {
                "GGA" -> if (f.size > 9) lastAlt = f[9].toDoubleOrNull()
                "RMC" -> {
                    if (f.size < 10 || f[2] != "A") continue
                    val lat = nmeaCoord(f[3], f[4]) ?: continue
                    val lon = nmeaCoord(f[5], f[6]) ?: continue
                    val speed = f[7].toDoubleOrNull()?.times(0.514444)
                    val date = f[9].takeIf { it.length == 6 }?.let {
                        try { LocalDate.of(2000 + it.substring(4, 6).toInt(), it.substring(2, 4).toInt(), it.substring(0, 2).toInt()) } catch (_: Exception) { null }
                    } ?: lastDate
                    lastDate = date
                    val time = f[1].takeIf { it.length >= 6 }?.let {
                        try {
                            val sec = it.substring(4).toDouble()
                            LocalTime.of(it.substring(0, 2).toInt(), it.substring(2, 4).toInt(), sec.toInt(), ((sec % 1) * 1e9).toInt())
                        } catch (_: Exception) { null }
                    }
                    val ms = if (date != null && time != null) date.atTime(time).toInstant(ZoneOffset.UTC).toEpochMilli() else null
                    pts.add(TracePoint(LatLon(lat, lon), ms, lastAlt, speed))
                }
            }
        }
        // Fix midnight roll-over when the date field is missing.
        return Trace(name, pts, "NMEA")
    }

    fun parseCsv(name: String, text: String): Trace {
        val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.toList()
        if (lines.isEmpty()) return Trace(name, emptyList(), "CSV")
        val sep = when {
            lines[0].count { it == ';' } > lines[0].count { it == ',' } -> ';'
            lines[0].contains('\t') -> '\t'
            else -> ','
        }
        val header = lines[0].split(sep).map { it.trim().trim('"').lowercase() }
        val hasHeader = header.any { h -> h.any { it.isLetter() } }
        fun idx(vararg names: String) = header.indexOfFirst { it in names }
        val iLat = if (hasHeader) idx("lat", "latitude", "truth_lat", "sent_lat") else 0
        val iLon = if (hasHeader) idx("lon", "lng", "long", "longitude", "truth_lon", "sent_lon") else 1
        val iTime = if (hasHeader) idx("time", "timestamp", "utc", "datetime", "wall_time_ms", "time_ms") else 2
        val iAlt = if (hasHeader) idx("alt", "altitude", "ele", "elevation") else 3
        val iSpeed = if (hasHeader) idx("speed", "speed_mps") else -1
        if (iLat < 0 || iLon < 0) throw TraceParseException("CSV needs lat and lon columns")
        val pts = ArrayList<TracePoint>()
        for (l in (if (hasHeader) lines.drop(1) else lines)) {
            val v = l.split(sep).map { it.trim().trim('"') }
            val lat = v.getOrNull(iLat)?.toDoubleOrNull() ?: continue
            val lon = v.getOrNull(iLon)?.toDoubleOrNull() ?: continue
            pts.add(
                TracePoint(
                    LatLon(lat, lon),
                    if (iTime >= 0) parseTime(v.getOrNull(iTime)) else null,
                    if (iAlt >= 0) v.getOrNull(iAlt)?.toDoubleOrNull() else null,
                    if (iSpeed >= 0) v.getOrNull(iSpeed)?.toDoubleOrNull() else null,
                ),
            )
        }
        return Trace(name, pts, "CSV")
    }

    /** Serialises a route as GPX 1.1 (used for saving planned routes). */
    fun toGpx(route: Route): String {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<gpx version=\"1.1\" creator=\"PosSim\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
        sb.append("<trk><name>").append(escapeXml(route.name.ifEmpty { "route" })).append("</name><trkseg>\n")
        route.points.forEachIndexed { i, p ->
            sb.append("<trkpt lat=\"").append(p.lat).append("\" lon=\"").append(p.lon).append("\">")
            route.altitudeAt(route.cum[i])?.let { sb.append("<ele>").append(String.format(java.util.Locale.US, "%.1f", it)).append("</ele>") }
            sb.append("</trkpt>\n")
        }
        sb.append("</trkseg></trk>\n</gpx>\n")
        return sb.toString()
    }

    fun escapeXml(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}
