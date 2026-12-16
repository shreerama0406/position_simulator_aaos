package com.possim.sim.core

import kotlin.math.abs

/** Road attributes valid on [startM, endM) along a route. */
data class EdgeAttr(
    val startM: Double,
    val endM: Double,
    val speedLimitKmh: Int? = null,
    val roadClass: String? = null,
    val tunnel: Boolean = false,
    val bridge: Boolean = false,
    val typicalSpeedKmh: Double? = null,
    val laneCount: Int? = null,
    val name: String? = null,
)

data class Maneuver(
    val distanceM: Double,
    val instruction: String,
    val type: String = "",
    val bearingBefore: Double? = null,
    val bearingAfter: Double? = null,
)

/** A point resolved on a route. */
data class RoutePoint(val position: LatLon, val bearing: Double, val segment: Int)

/**
 * Immutable driving path with cumulative distances and optional per-distance attributes.
 * All lookups are O(log n).
 */
class Route(
    rawPoints: List<LatLon>,
    val attrs: List<EdgeAttr> = emptyList(),
    val maneuvers: List<Maneuver> = emptyList(),
    /** Distances (m) of intermediate stops where the vehicle dwells. */
    val stopDistances: List<Double> = emptyList(),
    val name: String = "",
    val source: String = "",
    /** (distance m, altitude m) samples, ascending by distance. */
    val elevations: List<Pair<Double, Double>> = emptyList(),
    val durationS: Double? = null,
    /** Optional timestamps (ms) per point, for timed trace replay. Same size as points if present. */
    val timesMs: List<Long>? = null,
) {
    val points: List<LatLon>
    val cum: DoubleArray
    private val keptTimes: List<Long>?

    init {
        val pts = ArrayList<LatLon>(rawPoints.size)
        val times = if (timesMs != null && timesMs.size == rawPoints.size) ArrayList<Long>() else null
        rawPoints.forEachIndexed { i, p ->
            if (!p.isValid()) return@forEachIndexed
            if (pts.isEmpty() || Geo.distance(pts.last(), p) > 0.05) {
                pts.add(p)
                times?.add(timesMs!![i])
            }
        }
        require(pts.size >= 2) { "A route needs at least two distinct points" }
        points = pts
        keptTimes = times
        cum = DoubleArray(pts.size)
        for (i in 1 until pts.size) cum[i] = cum[i - 1] + Geo.distance(pts[i - 1], pts[i])
    }

    val length: Double get() = cum.last()
    val start: LatLon get() = points.first()
    val end: LatLon get() = points.last()
    val hasTiming: Boolean get() = keptTimes != null && keptTimes.last() > keptTimes.first()
    val timedDurationS: Double get() = keptTimes?.let { (it.last() - it.first()) / 1000.0 } ?: 0.0

    /** Index of segment containing [d] and fraction within it. */
    fun locate(d: Double): Pair<Int, Double> {
        val dd = d.coerceIn(0.0, length)
        var lo = 0
        var hi = cum.size - 1
        while (hi - lo > 1) {
            val mid = (lo + hi) ushr 1
            if (cum[mid] <= dd) lo = mid else hi = mid
        }
        val segLen = cum[lo + 1] - cum[lo]
        val f = if (segLen <= 0) 0.0 else (dd - cum[lo]) / segLen
        return lo to f.coerceIn(0.0, 1.0)
    }

    fun positionAt(d: Double): LatLon {
        val (i, f) = locate(d)
        return Geo.interpolate(points[i], points[i + 1], f)
    }

    /** Smoothed travel direction at [d] using a short look-around window. */
    fun bearingAt(d: Double, window: Double = 4.0): Double {
        val a = (d - window).coerceIn(0.0, length)
        var b = (d + window).coerceIn(0.0, length)
        if (b - a < 0.5) b = (a + 1.0).coerceAtMost(length)
        val pa = positionAt(a)
        val pb = positionAt(b)
        if (Geo.distance(pa, pb) < 0.01) {
            val (i, _) = locate(d)
            return Geo.bearing(points[i], points[i + 1])
        }
        return Geo.bearing(pa, pb)
    }

    fun resolve(d: Double): RoutePoint {
        val (i, _) = locate(d)
        return RoutePoint(positionAt(d), bearingAt(d), i)
    }

    /** Signed curvature (1/m, positive = right turn) estimated over +/- [window] metres. */
    fun curvatureAt(d: Double, window: Double = 15.0): Double {
        if (length < 2 * window) return 0.0
        val c = d.coerceIn(window, length - window)
        val b1 = Geo.bearing(positionAt(c - window), positionAt(c))
        val b2 = Geo.bearing(positionAt(c), positionAt(c + window))
        val dist1 = Geo.distance(positionAt(c - window), positionAt(c))
        val dist2 = Geo.distance(positionAt(c), positionAt(c + window))
        if (dist1 < 1 || dist2 < 1) return 0.0
        return Math.toRadians(Geo.bearingDiff(b1, b2)) / ((dist1 + dist2) / 2.0)
    }

    fun attrAt(d: Double): EdgeAttr? {
        if (attrs.isEmpty()) return null
        var lo = 0
        var hi = attrs.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val a = attrs[mid]
            when {
                d < a.startM -> hi = mid - 1
                d >= a.endM -> lo = mid + 1
                else -> return a
            }
        }
        return if (d >= length) attrs.lastOrNull() else null
    }

    fun inTunnel(d: Double): Boolean = attrAt(d)?.tunnel == true

    /** Tunnel ranges merged, in metres. */
    fun tunnelRanges(): List<ClosedFloatingPointRange<Double>> {
        val out = ArrayList<ClosedFloatingPointRange<Double>>()
        var s: Double? = null
        var e = 0.0
        for (a in attrs) {
            if (a.tunnel) {
                if (s == null) s = a.startM else if (a.startM - e > 1.0) {
                    out.add(s..e); s = a.startM
                }
                e = a.endM
            }
        }
        if (s != null) out.add(s..e)
        return out
    }

    fun altitudeAt(d: Double): Double? {
        if (elevations.isEmpty()) return null
        if (d <= elevations.first().first) return elevations.first().second
        if (d >= elevations.last().first) return elevations.last().second
        var lo = 0
        var hi = elevations.size - 1
        while (hi - lo > 1) {
            val mid = (lo + hi) ushr 1
            if (elevations[mid].first <= d) lo = mid else hi = mid
        }
        val (d0, a0) = elevations[lo]
        val (d1, a1) = elevations[hi]
        return if (d1 <= d0) a0 else a0 + (a1 - a0) * (d - d0) / (d1 - d0)
    }

    /** Grade in percent at [d] from elevation samples. */
    fun gradePercentAt(d: Double, window: Double = 50.0): Double? {
        val a = altitudeAt((d - window).coerceAtLeast(0.0)) ?: return null
        val b = altitudeAt((d + window).coerceAtMost(length)) ?: return null
        val span = (d + window).coerceAtMost(length) - (d - window).coerceAtLeast(0.0)
        return if (span < 1) 0.0 else (b - a) / span * 100.0
    }

    fun nextManeuver(d: Double): Maneuver? = maneuvers.firstOrNull { it.distanceM > d + 1.0 }

    /** Distance along route at timestamp offset [tS] from trace start (timed replay). */
    fun distanceAtTime(tS: Double): Double {
        val t = keptTimes ?: return 0.0
        val target = t.first() + (tS * 1000).toLong()
        if (target <= t.first()) return 0.0
        if (target >= t.last()) return length
        var lo = 0
        var hi = t.size - 1
        while (hi - lo > 1) {
            val mid = (lo + hi) ushr 1
            if (t[mid] <= target) lo = mid else hi = mid
        }
        val span = (t[hi] - t[lo]).toDouble()
        val f = if (span <= 0) 0.0 else (target - t[lo]) / span
        return cum[lo] + (cum[hi] - cum[lo]) * f
    }

    /** Projects [p] onto the route; returns distance along route of the closest point. */
    fun project(p: LatLon, fromM: Double = 0.0, toM: Double = length): Double {
        var best = fromM
        var bestDist = Double.MAX_VALUE
        val (iStart, _) = locate(fromM)
        val (iEnd, _) = locate(toM)
        for (i in iStart..minOf(iEnd, points.size - 2)) {
            val a = points[i]
            val b = points[i + 1]
            val segLen = cum[i + 1] - cum[i]
            // Local equirectangular projection.
            val kx = Math.cos(Math.toRadians(a.lat)) * Geo.EARTH_RADIUS_M * Math.PI / 180
            val ky = Geo.EARTH_RADIUS_M * Math.PI / 180
            val bx = (b.lon - a.lon) * kx
            val by = (b.lat - a.lat) * ky
            val px = (p.lon - a.lon) * kx
            val py = (p.lat - a.lat) * ky
            val l2 = bx * bx + by * by
            val f = if (l2 <= 0) 0.0 else ((px * bx + py * by) / l2).coerceIn(0.0, 1.0)
            val dx = px - f * bx
            val dy = py - f * by
            val dist = dx * dx + dy * dy
            if (dist < bestDist) {
                bestDist = dist
                best = cum[i] + f * segLen
            }
        }
        return best.coerceIn(fromM, toM)
    }

    /** Points from [fromM] to the end, starting with the interpolated point at [fromM]. */
    fun pointsFrom(fromM: Double): List<LatLon> {
        val (i, _) = locate(fromM)
        val out = ArrayList<LatLon>()
        out.add(positionAt(fromM))
        for (k in i + 1 until points.size) out.add(points[k])
        return out
    }

    fun reversed(): Route {
        val L = length
        return Route(
            rawPoints = points.reversed(),
            attrs = attrs.map { it.copy(startM = L - it.endM, endM = L - it.startM) }.sortedBy { it.startM },
            maneuvers = emptyList(),
            stopDistances = stopDistances.map { L - it }.sorted(),
            name = if (name.isEmpty()) "" else "$name (reverse)",
            source = source,
            elevations = elevations.map { (d, a) -> (L - d) to a }.sortedBy { it.first },
        )
    }

    /** Returns maneuvers with an actual turn after [d]. */
    fun nextTurn(d: Double, minTurnDeg: Double = 30.0): Maneuver? {
        val m = maneuvers.firstOrNull { m ->
            m.distanceM > d + 20 && m.bearingBefore != null && m.bearingAfter != null &&
                abs(Geo.bearingDiff(m.bearingBefore, m.bearingAfter)) >= minTurnDeg
        }
        if (m != null) return m
        // Fall back to geometry: first place where heading changes by > minTurnDeg within 30 m.
        var x = d + 30
        while (x < length - 30) {
            val before = Geo.bearing(positionAt(x - 30), positionAt(x))
            val after = Geo.bearing(positionAt(x), positionAt(x + 30))
            if (abs(Geo.bearingDiff(before, after)) >= minTurnDeg) {
                return Maneuver(x, "turn", "geometry", before, after)
            }
            x += 10
        }
        return null
    }

    companion object {
        fun fromPoints(points: List<LatLon>, name: String = "", source: String = ""): Route =
            Route(points, name = name, source = source)
    }
}

/** Copies a route, replacing selected metadata. Geometry and timing are preserved. */
fun Route.with(
    name: String = this.name,
    elevations: List<Pair<Double, Double>> = this.elevations,
    stopDistances: List<Double> = this.stopDistances,
    source: String = this.source,
): Route = Route(points, attrs, maneuvers, stopDistances, name, source, elevations, durationS, null)

/** Helpers for the "deviate at next turn" test action. */
object Deviation {
    /**
     * Returns a point the vehicle should drive to instead of taking the next turn:
     * [straightM] metres beyond the turn along the incoming direction.
     */
    fun target(route: Route, d: Double, straightM: Double = 450.0): Pair<LatLon, Maneuver>? {
        val m = route.nextTurn(d) ?: return null
        val at = route.positionAt(m.distanceM)
        val dir = m.bearingBefore ?: route.bearingAt(m.distanceM - 15)
        return Geo.destination(at, dir, straightM) to m
    }

    /** Offline fallback: synthetic straight detour that later rejoins the route. */
    fun syntheticDetour(route: Route, d: Double, current: LatLon, bearing: Double): Route {
        val m = route.nextTurn(d)
        val turnAt = m?.distanceM ?: (d + 100.0).coerceAtMost(route.length)
        val turnPos = route.positionAt(turnAt)
        val dir = m?.bearingBefore ?: bearing
        val out = Geo.destination(turnPos, dir, 300.0)
        val rejoinD = (turnAt + 600.0).coerceAtMost(route.length)
        val pts = ArrayList<LatLon>()
        pts.add(current)
        for (i in route.points.indices) {
            if (route.cum[i] > d && route.cum[i] < turnAt) pts.add(route.points[i])
        }
        pts.add(turnPos)
        pts.add(out)
        pts.addAll(route.pointsFrom(rejoinD))
        return Route(pts, name = route.name, source = "detour")
    }
}
