package com.possim.sim.net

import com.possim.sim.core.EdgeAttr
import com.possim.sim.core.Geo
import com.possim.sim.core.LatLon
import com.possim.sim.core.Maneuver
import com.possim.sim.core.Route
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

data class Place(val name: String, val detail: String, val position: LatLon) {
    val label: String get() = if (detail.isBlank()) name else "$name, $detail"
}

interface Geocoder {
    val id: String
    /** True when the provider's usage policy allows querying while the user types. */
    val supportsAutocomplete: Boolean
    suspend fun search(query: String, near: LatLon?, lang: String?): List<Place>
    suspend fun reverse(p: LatLon, lang: String?): Place?
}

enum class RouteProfile(val label: String) { FASTEST("Fastest"), SHORTEST("Shortest"), AVOID_HIGHWAYS("No highways"), AVOID_TOLLS("No tolls") }

interface Router {
    val id: String
    suspend fun route(points: List<LatLon>, profile: RouteProfile, lang: String?, startHeading: Double? = null): Route
}

interface ElevationProvider {
    val id: String
    suspend fun elevations(points: List<LatLon>): List<Double?>
}

private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
private fun num(d: Double) = String.format(Locale.US, "%.6f", d)

// ---------------------------------------------------------------- Geocoding

class PhotonGeocoder(private val http: Http, private val baseUrl: String) : Geocoder {
    override val id = "photon"
    override val supportsAutocomplete = true
    private val langs = setOf("en", "de", "fr", "it")

    override suspend fun search(query: String, near: LatLon?, lang: String?): List<Place> {
        val sb = StringBuilder(baseUrl.trimEnd('/')).append("/api/?q=").append(enc(query)).append("&limit=8")
        near?.let { sb.append("&lat=").append(num(it.lat)).append("&lon=").append(num(it.lon)) }
        lang?.takeIf { it in langs }?.let { sb.append("&lang=").append(it) }
        return parse(http.get(sb.toString()))
    }

    override suspend fun reverse(p: LatLon, lang: String?): Place? {
        val url = baseUrl.trimEnd('/') + "/reverse?lat=${num(p.lat)}&lon=${num(p.lon)}" +
            (lang?.takeIf { it in langs }?.let { "&lang=$it" } ?: "")
        return parse(http.get(url)).firstOrNull()
    }

    companion object {
        fun parse(json: String): List<Place> {
            val f = JSONObject(json).optJSONArray("features") ?: return emptyList()
            return (0 until f.length()).mapNotNull { i ->
                val feat = f.getJSONObject(i)
                val c = feat.optJSONObject("geometry")?.optJSONArray("coordinates") ?: return@mapNotNull null
                val p = feat.optJSONObject("properties") ?: JSONObject()
                fun s(k: String) = p.optString(k).takeIf { it.isNotBlank() }
                val street = listOfNotNull(s("street"), s("housenumber")).joinToString(" ").takeIf { it.isNotBlank() }
                val name = s("name") ?: street ?: s("city") ?: return@mapNotNull null
                val detail = listOfNotNull(
                    street?.takeIf { it != name },
                    listOfNotNull(s("postcode"), s("city")).joinToString(" ").takeIf { it.isNotBlank() && it != name },
                    s("countrycode") ?: s("country"),
                ).joinToString(", ")
                Place(name, detail, LatLon(c.getDouble(1), c.getDouble(0)))
            }
        }
    }
}

class NominatimGeocoder(private val http: Http, private val baseUrl: String) : Geocoder {
    override val id = "nominatim"
    override val supportsAutocomplete = false

    override suspend fun search(query: String, near: LatLon?, lang: String?): List<Place> {
        val sb = StringBuilder(baseUrl.trimEnd('/')).append("/search?format=jsonv2&limit=8&q=").append(enc(query))
        lang?.let { sb.append("&accept-language=").append(enc(it)) }
        near?.let {
            // Soft bias: a viewbox around the vehicle without bounding the results.
            sb.append("&viewbox=").append(num(it.lon - 0.5)).append(',').append(num(it.lat + 0.5))
                .append(',').append(num(it.lon + 0.5)).append(',').append(num(it.lat - 0.5))
        }
        return parseSearch(http.get(sb.toString()))
    }

    override suspend fun reverse(p: LatLon, lang: String?): Place? {
        val url = baseUrl.trimEnd('/') + "/reverse?format=jsonv2&lat=${num(p.lat)}&lon=${num(p.lon)}" +
            (lang?.let { "&accept-language=" + enc(it) } ?: "")
        val o = JSONObject(http.get(url))
        if (o.has("error")) return null
        return toPlace(o)
    }

    companion object {
        fun toPlace(o: JSONObject): Place? {
            val lat = o.optString("lat").toDoubleOrNull() ?: return null
            val lon = o.optString("lon").toDoubleOrNull() ?: return null
            val display = o.optString("display_name")
            val name = o.optString("name").takeIf { it.isNotBlank() } ?: display.substringBefore(',')
            val detail = display.removePrefix(name).trimStart(',', ' ')
            return Place(name, detail, LatLon(lat, lon))
        }
        fun parseSearch(json: String): List<Place> {
            val a = JSONArray(json)
            return (0 until a.length()).mapNotNull { toPlace(a.getJSONObject(it)) }
        }
    }
}

// ---------------------------------------------------------------- Routing

class ValhallaRouter(private val http: Http, private val baseUrl: String) : Router {
    override val id = "valhalla"

    override suspend fun route(points: List<LatLon>, profile: RouteProfile, lang: String?, startHeading: Double?): Route {
        require(points.size >= 2)
        val body = JSONObject().apply {
            put("locations", JSONArray().apply {
                points.forEachIndexed { i, p ->
                    val loc = JSONObject().put("lat", p.lat).put("lon", p.lon).put("type", "break")
                    if (i == 0 && startHeading != null) loc.put("heading", startHeading.toInt()).put("heading_tolerance", 60)
                    put(loc)
                }
            })
            put("costing", "auto")
            put("costing_options", JSONObject().put("auto", JSONObject().apply {
                when (profile) {
                    RouteProfile.SHORTEST -> put("shortest", true)
                    RouteProfile.AVOID_HIGHWAYS -> put("use_highways", 0.0)
                    RouteProfile.AVOID_TOLLS -> put("use_tolls", 0.0)
                    RouteProfile.FASTEST -> {}
                }
            }))
            put("directions_options", JSONObject().put("units", "kilometers").apply { lang?.let { put("language", it) } })
        }
        val base = parseRoute(http.postJson(baseUrl.trimEnd('/') + "/route", body.toString()))
        val attrs = try { fetchAttributes(base.points) } catch (e: Exception) { emptyList() }
        return Route(base.points, attrs, base.maneuvers, base.stopDistances, base.name, "Valhalla", durationS = base.durationS)
    }

    /** trace_attributes in chunks (public servers limit trace length). */
    private suspend fun fetchAttributes(points: List<LatLon>): List<EdgeAttr> {
        val out = ArrayList<EdgeAttr>()
        var startIdx = 0
        var offsetM = 0.0
        while (startIdx < points.size - 1) {
            var endIdx = startIdx
            var len = 0.0
            while (endIdx < points.size - 1 && len < 120_000 && endIdx - startIdx < 8000) {
                len += Geo.distance(points[endIdx], points[endIdx + 1]); endIdx++
            }
            val chunk = points.subList(startIdx, endIdx + 1)
            val req = JSONObject().apply {
                put("encoded_polyline", Geo.encodePolyline(chunk, 6))
                put("shape_match", "edge_walk")
                put("costing", "auto")
                put("filters", JSONObject().put("action", "include").put("attributes", JSONArray(ATTRS)))
            }
            val resp = try {
                http.postJson(baseUrl.trimEnd('/') + "/trace_attributes", req.toString())
            } catch (e: HttpException) {
                // edge_walk fails if the shape doesn't follow edges exactly; retry with map matching.
                req.put("shape_match", "map_snap")
                http.postJson(baseUrl.trimEnd('/') + "/trace_attributes", req.toString())
            }
            out.addAll(parseAttributes(resp, offsetM, len))
            offsetM += len
            startIdx = endIdx
        }
        return out
    }

    companion object {
        val ATTRS = listOf(
            "edge.speed_limit", "edge.road_class", "edge.tunnel", "edge.bridge", "edge.begin_shape_index",
            "edge.end_shape_index", "edge.speed", "edge.names", "edge.lane_count", "edge.length", "shape",
        )

        /** Parses /route into geometry, maneuvers and leg boundaries (no attributes). */
        fun parseRoute(json: String): Route {
            val trip = JSONObject(json).getJSONObject("trip")
            val legs = trip.getJSONArray("legs")
            val pts = ArrayList<LatLon>()
            val maneuvers = ArrayList<Maneuver>()
            val stops = ArrayList<Double>()
            var offset = 0.0
            for (li in 0 until legs.length()) {
                val leg = legs.getJSONObject(li)
                val shape = Geo.decodePolyline(leg.getString("shape"), 6)
                val cum = DoubleArray(shape.size)
                for (i in 1 until shape.size) cum[i] = cum[i - 1] + Geo.distance(shape[i - 1], shape[i])
                val mans = leg.optJSONArray("maneuvers") ?: JSONArray()
                for (mi in 0 until mans.length()) {
                    val m = mans.getJSONObject(mi)
                    val idx = m.optInt("begin_shape_index", 0).coerceIn(0, shape.size - 1)
                    maneuvers.add(
                        Maneuver(
                            offset + cum[idx], m.optString("instruction"), m.optInt("type").toString(),
                            if (m.has("bearing_before")) m.getDouble("bearing_before") else null,
                            if (m.has("bearing_after")) m.getDouble("bearing_after") else null,
                        ),
                    )
                }
                if (pts.isEmpty()) pts.addAll(shape) else pts.addAll(shape.drop(1))
                offset += cum.last()
                if (li < legs.length() - 1) stops.add(offset)
            }
            val summary = trip.optJSONObject("summary")
            return Route(pts, emptyList(), maneuvers, stops, "", "Valhalla", durationS = summary?.optDouble("time"))
        }

        fun parseAttributes(json: String, offsetM: Double, expectedLenM: Double): List<EdgeAttr> {
            val o = JSONObject(json)
            val shape = Geo.decodePolyline(o.optString("shape"), 6)
            val edges = o.optJSONArray("edges") ?: return emptyList()
            if (shape.size < 2) return emptyList()
            val cum = DoubleArray(shape.size)
            for (i in 1 until shape.size) cum[i] = cum[i - 1] + Geo.distance(shape[i - 1], shape[i])
            val scale = if (cum.last() > 1) expectedLenM / cum.last() else 1.0
            return (0 until edges.length()).map { i ->
                val e = edges.getJSONObject(i)
                val b = e.optInt("begin_shape_index", 0).coerceIn(0, shape.size - 1)
                val en = e.optInt("end_shape_index", b).coerceIn(0, shape.size - 1)
                val limit = e.optInt("speed_limit", 0).takeIf { it in 1..200 }
                val names = e.optJSONArray("names")
                EdgeAttr(
                    startM = offsetM + cum[b] * scale,
                    endM = offsetM + cum[en] * scale,
                    speedLimitKmh = limit,
                    roadClass = e.optString("road_class").takeIf { it.isNotBlank() },
                    tunnel = e.optBoolean("tunnel"),
                    bridge = e.optBoolean("bridge"),
                    typicalSpeedKmh = e.optDouble("speed").takeIf { !it.isNaN() && it > 0 },
                    laneCount = e.optInt("lane_count", 0).takeIf { it > 0 },
                    name = names?.optString(0)?.takeIf { it.isNotBlank() },
                )
            }.filter { it.endM > it.startM }
        }
    }
}

class OsrmRouter(private val http: Http, private val baseUrl: String) : Router {
    override val id = "osrm"

    override suspend fun route(points: List<LatLon>, profile: RouteProfile, lang: String?, startHeading: Double?): Route {
        val coords = points.joinToString(";") { "${num(it.lon)},${num(it.lat)}" }
        val exclude = when (profile) {
            RouteProfile.AVOID_HIGHWAYS -> "&exclude=motorway"
            RouteProfile.AVOID_TOLLS -> "&exclude=toll"
            else -> ""
        }
        val bearings = if (startHeading != null) "&bearings=" + (listOf("${startHeading.toInt()},60") + List(points.size - 1) { "" }).joinToString(";") else ""
        val url = baseUrl.trimEnd('/') + "/route/v1/driving/$coords?overview=full&geometries=polyline6&steps=true&annotations=distance,speed$exclude$bearings"
        return parse(http.get(url))
    }

    companion object {
        fun parse(json: String): Route {
            val o = JSONObject(json)
            if (o.optString("code") != "Ok") throw IllegalStateException(o.optString("message", o.optString("code")))
            val r = o.getJSONArray("routes").getJSONObject(0)
            val geom = r.get("geometry")
            val pts = if (geom is String) Geo.decodePolyline(geom, 6) else {
                val c = (geom as JSONObject).getJSONArray("coordinates")
                (0 until c.length()).map { LatLon(c.getJSONArray(it).getDouble(1), c.getJSONArray(it).getDouble(0)) }
            }
            val attrs = ArrayList<EdgeAttr>()
            val maneuvers = ArrayList<Maneuver>()
            val stops = ArrayList<Double>()
            val legs = r.getJSONArray("legs")
            var offset = 0.0
            for (li in 0 until legs.length()) {
                val leg = legs.getJSONObject(li)
                leg.optJSONObject("annotation")?.let { a ->
                    val dist = a.optJSONArray("distance")
                    val speed = a.optJSONArray("speed")
                    if (dist != null && speed != null) {
                        var d = offset
                        for (i in 0 until minOf(dist.length(), speed.length())) {
                            val len = dist.getDouble(i)
                            attrs.add(EdgeAttr(d, d + len, typicalSpeedKmh = speed.getDouble(i) * 3.6 * 1.1))
                            d += len
                        }
                    }
                }
                val steps = leg.optJSONArray("steps") ?: JSONArray()
                var d = offset
                for (si in 0 until steps.length()) {
                    val st = steps.getJSONObject(si)
                    val m = st.getJSONObject("maneuver")
                    val type = m.optString("type")
                    val mod = m.optString("modifier")
                    val name = st.optString("name")
                    val text = buildString {
                        append(type.replaceFirstChar { it.uppercase() })
                        if (mod.isNotBlank()) append(' ').append(mod)
                        if (name.isNotBlank()) append(" onto ").append(name)
                    }
                    maneuvers.add(Maneuver(d, text, type, m.optDouble("bearing_before"), m.optDouble("bearing_after")))
                    d += st.optDouble("distance", 0.0)
                }
                offset += leg.optDouble("distance", 0.0)
                if (li < legs.length() - 1) stops.add(offset)
            }
            // Merge consecutive identical-speed segments to keep the attribute table compact.
            val merged = ArrayList<EdgeAttr>()
            for (a in attrs) {
                val last = merged.lastOrNull()
                if (last != null && last.typicalSpeedKmh == a.typicalSpeedKmh && Math.abs(last.endM - a.startM) < 0.5) {
                    merged[merged.size - 1] = last.copy(endM = a.endM)
                } else merged.add(a)
            }
            return Route(pts, merged, maneuvers, stops, "", "OSRM", durationS = r.optDouble("duration"))
        }
    }
}

// ---------------------------------------------------------------- Elevation

class OpenMeteoElevation(private val http: Http, private val baseUrl: String = "https://api.open-meteo.com") : ElevationProvider {
    override val id = "open-meteo"
    override suspend fun elevations(points: List<LatLon>): List<Double?> {
        val out = ArrayList<Double?>()
        for (chunk in points.chunked(100)) {
            val url = baseUrl.trimEnd('/') + "/v1/elevation?latitude=" + chunk.joinToString(",") { num(it.lat) } +
                "&longitude=" + chunk.joinToString(",") { num(it.lon) }
            val a = JSONObject(http.get(url)).getJSONArray("elevation")
            for (i in 0 until a.length()) out.add(a.optDouble(i).takeIf { !it.isNaN() })
        }
        return out
    }
}

class OpenTopoDataElevation(private val http: Http, private val baseUrl: String = "https://api.opentopodata.org") : ElevationProvider {
    override val id = "opentopodata"
    override suspend fun elevations(points: List<LatLon>): List<Double?> {
        val out = ArrayList<Double?>()
        for (chunk in points.chunked(100)) {
            val url = baseUrl.trimEnd('/') + "/v1/srtm90m?locations=" + chunk.joinToString("|") { "${num(it.lat)},${num(it.lon)}" }
            val r = JSONObject(http.get(url)).getJSONArray("results")
            for (i in 0 until r.length()) out.add(r.getJSONObject(i).optDouble("elevation").takeIf { !it.isNaN() })
        }
        return out
    }
}

/** Samples a route at most [maxSamples] times and returns a distance→altitude profile. */
suspend fun ElevationProvider.profileFor(route: Route, maxSamples: Int = 400): List<Pair<Double, Double>> {
    val step = maxOf(50.0, route.length / maxSamples)
    val ds = ArrayList<Double>()
    var d = 0.0
    while (d < route.length) { ds.add(d); d += step }
    ds.add(route.length)
    val alts = elevations(ds.map { route.positionAt(it) })
    return ds.zip(alts).mapNotNull { (dd, a) -> a?.let { dd to it } }
}
