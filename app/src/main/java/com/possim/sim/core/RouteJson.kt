package com.possim.sim.core

import org.json.JSONArray
import org.json.JSONObject

/** Lossless route persistence (geometry + attributes + maneuvers + elevation). */
object RouteJson {
    fun toJson(r: Route): JSONObject = JSONObject().apply {
        put("format", "possim-route")
        put("version", 1)
        put("name", r.name)
        put("source", r.source)
        r.durationS?.let { put("durationS", it) }
        put("polyline6", Geo.encodePolyline(r.points, 6))
        put("stops", JSONArray(r.stopDistances))
        put("attrs", JSONArray().apply {
            r.attrs.forEach { a ->
                put(JSONObject().apply {
                    put("s", a.startM); put("e", a.endM)
                    a.speedLimitKmh?.let { put("limit", it) }
                    a.roadClass?.let { put("class", it) }
                    if (a.tunnel) put("tunnel", true)
                    if (a.bridge) put("bridge", true)
                    a.typicalSpeedKmh?.let { put("speed", it) }
                    a.laneCount?.let { put("lanes", it) }
                    a.name?.let { put("name", it) }
                })
            }
        })
        put("maneuvers", JSONArray().apply {
            r.maneuvers.forEach { m ->
                put(JSONObject().apply {
                    put("d", m.distanceM); put("text", m.instruction); put("type", m.type)
                    m.bearingBefore?.let { put("bb", it) }
                    m.bearingAfter?.let { put("ba", it) }
                })
            }
        })
        put("elev", JSONArray().apply { r.elevations.forEach { (d, a) -> put(JSONArray().put(d).put(a)) } })
    }

    fun fromJson(o: JSONObject): Route {
        require(o.optString("format") == "possim-route") { "Not a PosSim route file" }
        val pts = Geo.decodePolyline(o.getString("polyline6"), 6)
        val attrs = o.optJSONArray("attrs")?.let { arr ->
            (0 until arr.length()).map { i ->
                val a = arr.getJSONObject(i)
                EdgeAttr(
                    a.getDouble("s"), a.getDouble("e"),
                    if (a.has("limit")) a.getInt("limit") else null,
                    a.optString("class").takeIf { it.isNotEmpty() },
                    a.optBoolean("tunnel"), a.optBoolean("bridge"),
                    if (a.has("speed")) a.getDouble("speed") else null,
                    if (a.has("lanes")) a.getInt("lanes") else null,
                    a.optString("name").takeIf { it.isNotEmpty() },
                )
            }
        } ?: emptyList()
        val mans = o.optJSONArray("maneuvers")?.let { arr ->
            (0 until arr.length()).map { i ->
                val m = arr.getJSONObject(i)
                Maneuver(
                    m.getDouble("d"), m.optString("text"), m.optString("type"),
                    if (m.has("bb")) m.getDouble("bb") else null,
                    if (m.has("ba")) m.getDouble("ba") else null,
                )
            }
        } ?: emptyList()
        val stops = o.optJSONArray("stops")?.let { a -> (0 until a.length()).map { a.getDouble(it) } } ?: emptyList()
        val elev = o.optJSONArray("elev")?.let { a ->
            (0 until a.length()).map { val p = a.getJSONArray(it); p.getDouble(0) to p.getDouble(1) }
        } ?: emptyList()
        return Route(
            pts, attrs, mans, stops, o.optString("name"), o.optString("source"), elev,
            if (o.has("durationS")) o.getDouble("durationS") else null,
        )
    }
}
