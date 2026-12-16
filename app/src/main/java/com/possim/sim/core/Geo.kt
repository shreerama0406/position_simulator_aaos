package com.possim.sim.core

import java.util.Locale
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** WGS84 coordinate in decimal degrees. */
data class LatLon(val lat: Double, val lon: Double) {
    fun isValid(): Boolean = lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0
    fun format(decimals: Int = 6): String = String.format(Locale.US, "%.${decimals}f, %.${decimals}f", lat, lon)
    override fun toString(): String = format()
}

/** Spherical-earth geodesy helpers. Accurate to well below GNSS noise at vehicle scales. */
object Geo {
    const val EARTH_RADIUS_M = 6_371_008.8

    fun toRad(d: Double) = Math.toRadians(d)
    fun toDeg(r: Double) = Math.toDegrees(r)

    fun distance(a: LatLon, b: LatLon): Double {
        val dLat = toRad(b.lat - a.lat)
        val dLon = toRad(b.lon - a.lon)
        val h = sin(dLat / 2).let { it * it } +
            cos(toRad(a.lat)) * cos(toRad(b.lat)) * sin(dLon / 2).let { it * it }
        return 2 * EARTH_RADIUS_M * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }

    /** Initial bearing from [a] to [b], degrees in [0, 360). */
    fun bearing(a: LatLon, b: LatLon): Double {
        val p1 = toRad(a.lat)
        val p2 = toRad(b.lat)
        val dl = toRad(b.lon - a.lon)
        val y = sin(dl) * cos(p2)
        val x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl)
        return normBearing(toDeg(atan2(y, x)))
    }

    fun destination(p: LatLon, bearingDeg: Double, distM: Double): LatLon {
        if (distM == 0.0) return p
        val d = distM / EARTH_RADIUS_M
        val b = toRad(bearingDeg)
        val p1 = toRad(p.lat)
        val l1 = toRad(p.lon)
        val p2 = asin(sin(p1) * cos(d) + cos(p1) * sin(d) * cos(b))
        val l2 = l1 + atan2(sin(b) * sin(d) * cos(p1), cos(d) - sin(p1) * sin(p2))
        var lon = toDeg(l2)
        lon = ((lon + 540.0) % 360.0) - 180.0
        return LatLon(toDeg(p2), lon)
    }

    /** Linear interpolation; adequate for route segments (tens to hundreds of metres). */
    fun interpolate(a: LatLon, b: LatLon, f: Double): LatLon {
        var dLon = b.lon - a.lon
        if (dLon > 180) dLon -= 360 else if (dLon < -180) dLon += 360
        var lon = a.lon + dLon * f
        if (lon > 180) lon -= 360 else if (lon < -180) lon += 360
        return LatLon(a.lat + (b.lat - a.lat) * f, lon)
    }

    fun normBearing(d: Double): Double {
        val r = d % 360.0
        return if (r < 0) r + 360.0 else r
    }

    /** Signed smallest difference b - a in (-180, 180]. */
    fun bearingDiff(a: Double, b: Double): Double {
        var d = (b - a) % 360.0
        if (d > 180) d -= 360.0
        if (d <= -180) d += 360.0
        return d
    }

    /** Offsets [p] perpendicular to [bearingDeg]; positive = to the right of travel direction. */
    fun lateralOffset(p: LatLon, bearingDeg: Double, rightM: Double): LatLon =
        if (rightM == 0.0) p else destination(p, bearingDeg + 90.0, rightM)

    /** Moves a point by east/north metres. */
    fun offsetEN(p: LatLon, eastM: Double, northM: Double): LatLon {
        val dLat = northM / EARTH_RADIUS_M
        val dLon = eastM / (EARTH_RADIUS_M * cos(toRad(p.lat)).coerceAtLeast(1e-6))
        return LatLon(p.lat + toDeg(dLat), p.lon + toDeg(dLon))
    }

    /** Decodes a Google-style encoded polyline (precision 5 = OSRM/Google, 6 = Valhalla). */
    fun decodePolyline(encoded: String, precision: Int = 6): List<LatLon> {
        val factor = Math.pow(10.0, precision.toDouble())
        val out = ArrayList<LatLon>(encoded.length / 4)
        var index = 0
        var lat = 0L
        var lon = 0L
        while (index < encoded.length) {
            for (k in 0..1) {
                var result = 0L
                var shift = 0
                var b: Int
                do {
                    if (index >= encoded.length) return out
                    b = encoded[index++].code - 63
                    result = result or ((b and 0x1f).toLong() shl shift)
                    shift += 5
                } while (b >= 0x20)
                val delta = if (result and 1L != 0L) (result shr 1).inv() else result shr 1
                if (k == 0) lat += delta else lon += delta
            }
            out.add(LatLon(lat / factor, lon / factor))
        }
        return out
    }

    fun encodePolyline(points: List<LatLon>, precision: Int = 6): String {
        val factor = Math.pow(10.0, precision.toDouble())
        val sb = StringBuilder()
        var pLat = 0L
        var pLon = 0L
        for (p in points) {
            val lat = Math.round(p.lat * factor)
            val lon = Math.round(p.lon * factor)
            encodeValue(lat - pLat, sb)
            encodeValue(lon - pLon, sb)
            pLat = lat
            pLon = lon
        }
        return sb.toString()
    }

    private fun encodeValue(v: Long, sb: StringBuilder) {
        var s = if (v < 0) (v shl 1).inv() else v shl 1
        while (s >= 0x20) {
            sb.append(((0x20 or (s and 0x1f).toInt()) + 63).toChar())
            s = s shr 5
        }
        sb.append((s + 63).toInt().toChar())
    }

    /**
     * Parses a coordinate pair typed or pasted by a user. Supports:
     *  "48.137154, 11.576124" · "48.137154 11.576124" · "48°8'13.8\"N 11°34'34.0\"E"
     *  "N 48° 8.230' E 11° 34.567'" · "48.137N 11.576E" · geo:48.1,11.5 URIs.
     */
    fun parseCoordinates(input: String): LatLon? {
        var s = input.trim()
        if (s.isEmpty()) return null
        if (s.startsWith("geo:", ignoreCase = true)) s = s.substring(4).substringBefore('?').substringBefore(';')
        s = s.replace('′', '\'').replace('’', '\'').replace('″', '"').replace("''", "\"")
        // Hemisphere-letter form.
        val hemi = Regex("[NSns]").find(s)
        val parts: List<String> = when {
            hemi != null && Regex("[EWOew]").containsMatchIn(s) -> splitHemisphere(s)
            s.count { it == ',' } == 1 -> s.split(',')
            s.count { it == ';' } == 1 -> s.split(';')
            else -> s.split(Regex("\\s+")).filter { it.isNotBlank() }.let { tok ->
                if (tok.size == 2) tok else return null
            }
        }
        if (parts.size != 2) return null
        val lat = parseSingle(parts[0], isLat = true) ?: return null
        val lon = parseSingle(parts[1], isLat = false) ?: return null
        val r = LatLon(lat, lon)
        return if (r.isValid()) r else null
    }

    private fun splitHemisphere(s: String): List<String> {
        // Split after the N/S letter when it trails, or before E/W letter when it leads.
        val trailing = Regex("^(.*?[0-9.\"'°\\s]+[NSns])\\s*,?\\s*(.+)$").find(s.trim())
        if (trailing != null && Regex("[0-9]").containsMatchIn(trailing.groupValues[2])) {
            return listOf(trailing.groupValues[1], trailing.groupValues[2])
        }
        val leading = Regex("^([NSns].*?)\\s*,?\\s*([EWOew].*)$").find(s.trim())
        if (leading != null) return listOf(leading.groupValues[1], leading.groupValues[2])
        return emptyList()
    }

    /** Parses one decimal / DM / DMS value with optional hemisphere letter. */
    fun parseSingle(token: String, isLat: Boolean): Double? {
        val t = token.trim()
        if (t.isEmpty()) return null
        var sign = 1.0
        val letters = t.filter { it.isLetter() }.uppercase()
        when {
            letters.isEmpty() -> {}
            letters == "S" && isLat -> sign = -1.0
            letters == "N" && isLat -> {}
            letters == "W" && !isLat -> sign = -1.0
            (letters == "E" || letters == "O") && !isLat -> {}
            else -> return null
        }
        val nums = Regex("-?\\d+(?:[.,]\\d+)?").findAll(t).map { it.value.replace(',', '.').toDouble() }.toList()
        if (nums.isEmpty() || nums.size > 3) return null
        if (nums[0] < 0) sign *= -1.0
        val deg = abs(nums[0])
        val min = nums.getOrElse(1) { 0.0 }
        val sec = nums.getOrElse(2) { 0.0 }
        if (min < 0 || min >= 60 || sec < 0 || sec >= 60) return null
        if (nums.size > 1 && deg != Math.floor(deg)) return null
        return sign * (deg + min / 60.0 + sec / 3600.0)
    }
}
