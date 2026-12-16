package com.possim.sim.engine

import com.possim.sim.core.Fix
import com.possim.sim.core.TraceParsers
import com.possim.sim.core.VehicleState
import java.io.BufferedWriter
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Writes every published fix to CSV (truth vs. sent, for later comparison with the
 * map-matched output of the app under test) and to GPX. Events are logged in CSV.
 */
class Recorder(private val dir: File) {
    private var csv: BufferedWriter? = null
    private var gpx: BufferedWriter? = null
    var currentBase: String? = null
        private set
    val active: Boolean get() = csv != null
    private val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }

    @Synchronized
    fun start(label: String = "session"): String {
        stop()
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val base = "${stamp}_${label.replace(Regex("[^A-Za-z0-9_-]"), "_").take(30)}"
        dir.mkdirs()
        csv = File(dir, "$base.csv").bufferedWriter().apply {
            write("wall_time_ms,utc,sim_time_s,seq,event,truth_lat,truth_lon,sent_lat,sent_lon,alt_m,speed_mps,bearing_deg,h_acc_m,gnss_state,satellites,route_m,speed_limit_kmh,in_tunnel,accel_mps2,yaw_rate_dps\n")
        }
        gpx = File(dir, "$base.gpx").bufferedWriter().apply {
            write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<gpx version=\"1.1\" creator=\"PosSim\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n<trk><name>$base</name><trkseg>\n")
        }
        currentBase = base
        return base
    }

    @Synchronized
    fun fix(seq: Long, truth: VehicleState, fix: Fix?) {
        val w = csv ?: return
        val now = System.currentTimeMillis()
        w.write(
            String.format(
                Locale.US,
                "%d,%s,%.2f,%d,,%.7f,%.7f,%s,%s,%.1f,%.2f,%.1f,%s,%s,%s,%.1f,%s,%d,%.2f,%.2f\n",
                now, iso.format(Date(now)), truth.simTimeS, seq, truth.position.lat, truth.position.lon,
                fix?.let { String.format(Locale.US, "%.7f", it.position.lat) } ?: "",
                fix?.let { String.format(Locale.US, "%.7f", it.position.lon) } ?: "",
                fix?.altitudeM ?: truth.altitudeM, fix?.speedMps ?: truth.speedMps, fix?.bearingDeg ?: truth.bearingDeg,
                fix?.let { String.format(Locale.US, "%.1f", it.horizontalAccuracyM) } ?: "",
                fix?.gnssState?.name ?: "NO_FIX", fix?.satellites?.toString() ?: "0",
                truth.distanceM, truth.speedLimitKmh?.let { String.format(Locale.US, "%.0f", it) } ?: "",
                if (truth.inTunnel) 1 else 0, truth.accelMps2, truth.yawRateDps,
            ),
        )
        if (fix != null) {
            gpx?.write(
                String.format(
                    Locale.US, "<trkpt lat=\"%.7f\" lon=\"%.7f\"><ele>%.1f</ele><time>%s</time><speed>%.2f</speed><course>%.1f</course></trkpt>\n",
                    fix.position.lat, fix.position.lon, fix.altitudeM, iso.format(Date(now - fix.timeOffsetMs)), fix.speedMps, fix.bearingDeg,
                ),
            )
        }
        if (seq % 20 == 0L) { w.flush(); gpx?.flush() }
    }

    @Synchronized
    fun event(text: String, simTimeS: Double) {
        val w = csv ?: return
        val now = System.currentTimeMillis()
        val clean = text.replace(',', ';').replace('\n', ' ')
        w.write(String.format(Locale.US, "%d,%s,%.2f,,%s,,,,,,,,,,,,,,,\n", now, iso.format(Date(now)), simTimeS, clean))
        w.flush()
        gpx?.write("<!-- event: ${TraceParsers.escapeXml(clean).replace("--", "-")} -->\n")
    }

    @Synchronized
    fun stop() {
        try { csv?.close() } catch (_: Exception) {}
        try {
            gpx?.write("</trkseg></trk>\n</gpx>\n")
            gpx?.close()
        } catch (_: Exception) {}
        csv = null
        gpx = null
        currentBase = null
    }
}
