package com.possim.sim.core

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign

enum class SimMode { STATIC, ROUTE, TRACE, MANUAL }
enum class EndBehavior { STOP, LOOP, REVERSE }

/** Ground-truth vehicle state produced by the simulator (before GNSS degradation). */
data class VehicleState(
    val position: LatLon,
    val altitudeM: Double,
    val speedMps: Double,
    val bearingDeg: Double,
    val accelMps2: Double = 0.0,
    val yawRateDps: Double = 0.0,
    val curvature: Double = 0.0,
    val distanceM: Double = 0.0,
    val routeLengthM: Double = 0.0,
    val speedLimitKmh: Double? = null,
    val roadClass: String? = null,
    val inTunnel: Boolean = false,
    val onBridge: Boolean = false,
    val gradePct: Double? = null,
    val laneCount: Int? = null,
    val roadName: String? = null,
    val simTimeS: Double = 0.0,
    val mode: SimMode = SimMode.STATIC,
    val finished: Boolean = false,
    val paused: Boolean = false,
    val nextManeuver: Maneuver? = null,
    val distToManeuverM: Double? = null,
    val holdRemainingS: Double = 0.0,
    val wrongWay: Boolean = false,
    val lateralOffsetM: Double = 0.0,
) {
    val progress: Double get() = if (routeLengthM > 0) (distanceM / routeLengthM).coerceIn(0.0, 1.0) else 0.0
}

/**
 * Deterministic kinematic simulator. Not thread-safe: drive it from a single thread.
 * Call [step] with simulated seconds (already multiplied by the time factor).
 */
class Simulator {
    var mode: SimMode = SimMode.STATIC
        private set
    var speedConfig = SpeedConfig()
    var endBehavior = EndBehavior.STOP
    var laneOffsetM = 0.0
    var waypointDwellS = 0.0

    // Static / manual pose.
    var staticPosition = LatLon(48.137154, 11.576124)
        private set
    var staticAltitudeM = 520.0
        private set
    var staticBearingDeg = 0.0
        private set
    var staticSpeedMps = 0.0
        private set

    var route: Route? = null
        private set
    var distanceM = 0.0
        private set
    var speedMps = 0.0
        private set
    var direction = 1
        private set
    var simTimeS = 0.0
        private set
    var paused = false
    var finished = false
        private set

    private var traceTimeS = 0.0
    private var holdRemainingS = 0.0
    private val dwellDone = HashSet<Int>()
    private var wrongWayRemainingM = 0.0
    private var pendingUTurn = false
    private var inWrongWay = false
    private var driftTargetM = 0.0
    private var driftCurrentM = 0.0
    private var driftRateMps = 0.0
    private var driftHoldS = 0.0

    // Manual drive inputs.
    var manualTargetKmh = 0.0
    var manualSteerDps = 0.0

    private var lastState: VehicleState? = null

    fun setStatic(position: LatLon, altitudeM: Double? = null, bearingDeg: Double? = null, speedMps: Double? = null) {
        mode = SimMode.STATIC
        route = null
        finished = false
        paused = false
        staticPosition = position
        altitudeM?.let { staticAltitudeM = it }
        bearingDeg?.let { staticBearingDeg = Geo.normBearing(it) }
        staticSpeedMps = max(0.0, speedMps ?: 0.0)
        this.speedMps = staticSpeedMps
        resetActions()
        lastState = null
    }

    fun startRoute(r: Route, startDistanceM: Double = 0.0, timed: Boolean = false) {
        route = r
        mode = if (timed && r.hasTiming) SimMode.TRACE else SimMode.ROUTE
        distanceM = startDistanceM.coerceIn(0.0, r.length)
        traceTimeS = 0.0
        direction = 1
        finished = false
        paused = false
        dwellDone.clear()
        resetActions()
        lastState = null
    }

    /** Replaces the route ahead while keeping current speed (used for reroutes/detours). */
    fun replaceRoute(r: Route) {
        route = r
        mode = SimMode.ROUTE
        distanceM = 0.0
        direction = 1
        finished = false
        dwellDone.clear()
        wrongWayRemainingM = 0.0
        pendingUTurn = false
        inWrongWay = false
    }

    fun startManual() {
        val s = state()
        staticPosition = s.position
        staticBearingDeg = s.bearingDeg
        staticAltitudeM = s.altitudeM
        speedMps = s.speedMps
        manualTargetKmh = s.speedMps * 3.6
        manualSteerDps = 0.0
        route = null
        mode = SimMode.MANUAL
        finished = false
        paused = false
        resetActions()
    }

    /** Stops any movement and holds the current position as a static fix. */
    fun stop() {
        val s = state()
        setStatic(s.position, s.altitudeM, s.bearingDeg, 0.0)
    }

    fun seek(d: Double) {
        val r = route ?: return
        when (mode) {
            SimMode.TRACE -> {
                // Find time for distance by bisection on the monotone distance(time) function.
                var lo = 0.0
                var hi = r.timedDurationS
                repeat(40) {
                    val mid = (lo + hi) / 2
                    if (r.distanceAtTime(mid) < d) lo = mid else hi = mid
                }
                traceTimeS = hi
                distanceM = r.distanceAtTime(traceTimeS)
            }
            else -> distanceM = d.coerceIn(0.0, r.length)
        }
        finished = false
    }

    fun jump(meters: Double) {
        when (mode) {
            SimMode.STATIC, SimMode.MANUAL -> {
                val b = if (mode == SimMode.MANUAL) staticBearingDeg else staticBearingDeg
                staticPosition = Geo.destination(staticPosition, b, meters)
            }
            else -> seek(distanceM + meters * direction)
        }
    }

    fun skipToNextManeuver() {
        val r = route ?: return
        val m = r.nextTurn(distanceM) ?: return
        seek((m.distanceM - 80.0).coerceAtLeast(distanceM))
    }

    fun holdFor(seconds: Double) {
        holdRemainingS = max(holdRemainingS, seconds)
    }

    fun wrongWay(meters: Double) {
        if (route == null || mode == SimMode.TRACE) return
        wrongWayRemainingM = meters
        pendingUTurn = true
    }

    fun drift(meters: Double, rampS: Double = 8.0, holdS: Double = 10.0) {
        driftTargetM = meters
        driftRateMps = abs(meters - driftCurrentM) / max(rampS, 0.5)
        driftHoldS = holdS
    }

    private fun resetActions() {
        holdRemainingS = 0.0
        wrongWayRemainingM = 0.0
        pendingUTurn = false
        inWrongWay = false
        driftTargetM = 0.0
        driftCurrentM = 0.0
        driftHoldS = 0.0
    }

    /** Advances the simulation by [dtS] simulated seconds and returns the new state. */
    fun step(dtS: Double): VehicleState {
        val prev = lastState ?: state()
        if (dtS > 0 && !paused) {
            simTimeS += dtS
            val n = max(1, ceil(dtS / 0.1).toInt())
            val h = dtS / n
            repeat(n) { substep(h) }
        }
        val raw = state()
        val dt = if (paused) 0.0 else dtS
        val accel = if (dt > 0) (raw.speedMps - prev.speedMps) / dt else 0.0
        val yaw = if (dt > 0 && raw.speedMps > 0.3) Geo.bearingDiff(prev.bearingDeg, raw.bearingDeg) / dt else 0.0
        val s = raw.copy(accelMps2 = accel.coerceIn(-15.0, 15.0), yawRateDps = yaw.coerceIn(-90.0, 90.0))
        lastState = s
        return s
    }

    private fun substep(h: Double) {
        updateDrift(h)
        when (mode) {
            SimMode.STATIC -> {}
            SimMode.MANUAL -> {
                speedMps = SpeedModel.approach(speedMps, max(0.0, manualTargetKmh / 3.6), h, speedConfig)
                if (speedMps > 0.1) staticBearingDeg = Geo.normBearing(staticBearingDeg + manualSteerDps * h)
                staticPosition = Geo.destination(staticPosition, staticBearingDeg, speedMps * h)
            }
            SimMode.TRACE -> stepTrace(h)
            SimMode.ROUTE -> stepRoute(h)
        }
    }

    private fun updateDrift(h: Double) {
        if (driftCurrentM != driftTargetM) {
            val delta = driftTargetM - driftCurrentM
            val stepM = driftRateMps * h
            driftCurrentM = if (abs(delta) <= stepM) driftTargetM else driftCurrentM + sign(delta) * stepM
        } else if (driftTargetM != 0.0) {
            driftHoldS -= h
            if (driftHoldS <= 0) {
                driftRateMps = abs(driftTargetM) / 8.0
                driftTargetM = 0.0
            }
        }
    }

    private fun stepTrace(h: Double) {
        val r = route ?: return
        if (finished) return
        if (holdRemainingS > 0) {
            holdRemainingS -= h
            speedMps = 0.0
            return
        }
        val before = distanceM
        traceTimeS += h
        distanceM = r.distanceAtTime(traceTimeS)
        speedMps = if (h > 0) (distanceM - before) / h else 0.0
        if (traceTimeS >= r.timedDurationS) {
            when (endBehavior) {
                EndBehavior.LOOP -> { traceTimeS = 0.0; distanceM = 0.0 }
                else -> { finished = true; speedMps = 0.0 }
            }
        }
    }

    private fun nextStopAhead(r: Route): Pair<Int, Double>? {
        if (waypointDwellS <= 0 || direction < 0) return null
        r.stopDistances.forEachIndexed { i, sd ->
            if (i !in dwellDone && sd >= distanceM - 0.5) return i to sd
        }
        return null
    }

    private fun stepRoute(h: Double) {
        val r = route ?: return
        if (finished) {
            speedMps = 0.0
            return
        }
        val stop = nextStopAhead(r)
        var target = when {
            holdRemainingS > 0 -> 0.0
            pendingUTurn -> 2.0
            else -> SpeedModel.targetSpeed(
                r, distanceM, speedConfig, direction,
                stopAheadM = stop?.let { it.second - distanceM },
            )
        }
        if (inWrongWay) target = min(target, 30 / 3.6)
        speedMps = SpeedModel.approach(speedMps, target, h, speedConfig)
        if (holdRemainingS > 0 && speedMps < 0.2) {
            speedMps = 0.0
            holdRemainingS -= h
            return
        }
        if (pendingUTurn && speedMps <= 2.5) {
            direction = -direction
            pendingUTurn = false
            inWrongWay = wrongWayRemainingM > 0
        }
        val move = speedMps * h
        distanceM += move * direction
        if (inWrongWay) {
            wrongWayRemainingM -= move
            if (wrongWayRemainingM <= 0) {
                wrongWayRemainingM = 0.0
                pendingUTurn = true // turn around again and continue the route
            }
        }
        // Dwell at intermediate stops.
        if (stop != null && (distanceM >= stop.second || (stop.second - distanceM < 3.0 && speedMps < 0.5))) {
            distanceM = stop.second
            dwellDone.add(stop.first)
            speedMps = 0.0
            holdRemainingS = waypointDwellS
        }
        if (direction < 0 && distanceM <= 0.0) {
            distanceM = 0.0
            direction = 1
            inWrongWay = false
            pendingUTurn = false
        }
        val toEnd = r.length - distanceM
        if (direction > 0 && (toEnd <= 0.0 || (toEnd < 3.0 && speedMps < 0.5))) {
            distanceM = r.length
            when (endBehavior) {
                EndBehavior.STOP -> { finished = true; speedMps = 0.0 }
                EndBehavior.LOOP -> { distanceM = 0.0; dwellDone.clear() }
                EndBehavior.REVERSE -> {
                    route = r.reversed()
                    distanceM = 0.0
                    dwellDone.clear()
                }
            }
        }
    }

    /** Current state without advancing time. */
    fun state(): VehicleState {
        val r = route
        if (r == null || mode == SimMode.STATIC || mode == SimMode.MANUAL) {
            val pos = Geo.lateralOffset(staticPosition, staticBearingDeg, driftCurrentM)
            return VehicleState(
                position = pos,
                altitudeM = staticAltitudeM,
                speedMps = if (mode == SimMode.MANUAL) speedMps else staticSpeedMps,
                bearingDeg = staticBearingDeg,
                simTimeS = simTimeS,
                mode = mode,
                paused = paused,
                lateralOffsetM = driftCurrentM,
            )
        }
        val d = distanceM
        var bearing = r.bearingAt(d)
        if (direction < 0) bearing = Geo.normBearing(bearing + 180)
        val lateral = laneOffsetM + driftCurrentM
        val pos = Geo.lateralOffset(r.positionAt(d), bearing, lateral)
        val attr = r.attrAt(d)
        val next = if (direction > 0) r.nextManeuver(d) else null
        return VehicleState(
            position = pos,
            altitudeM = r.altitudeAt(d) ?: staticAltitudeM,
            speedMps = speedMps,
            bearingDeg = bearing,
            curvature = r.curvatureAt(d) * direction,
            distanceM = d,
            routeLengthM = r.length,
            speedLimitKmh = attr?.speedLimitKmh?.toDouble()
                ?: if (r.attrs.isNotEmpty()) SpeedModel.legalLimitKmh(r, d, speedConfig) else null,
            roadClass = attr?.roadClass,
            inTunnel = attr?.tunnel == true,
            onBridge = attr?.bridge == true,
            gradePct = r.gradePercentAt(d)?.let { it * direction },
            laneCount = attr?.laneCount,
            roadName = attr?.name,
            simTimeS = simTimeS,
            mode = mode,
            finished = finished,
            paused = paused,
            nextManeuver = next,
            distToManeuverM = next?.let { it.distanceM - d },
            holdRemainingS = max(0.0, holdRemainingS),
            wrongWay = inWrongWay,
            lateralOffsetM = lateral,
        )
    }
}
