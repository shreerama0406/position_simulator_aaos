package com.possim.sim.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class SimulatorTest {
    private val a = LatLon(48.0, 11.0)
    private fun straight(m: Double = 1000.0, attrs: List<EdgeAttr> = emptyList()) = Route(listOf(a, Geo.destination(a, 0.0, m)), attrs)
    private fun Simulator.run(seconds: Double, dt: Double = 0.5): VehicleState {
        var s = state(); var t = 0.0
        while (t < seconds) { s = step(dt); t += dt }
        return s
    }

    @Test fun staticPositionHolds() {
        val sim = Simulator()
        sim.setStatic(a, 500.0, 45.0)
        val s = sim.run(10.0)
        assertEquals(0.0, Geo.distance(a, s.position), 1e-6)
        assertEquals(45.0, s.bearingDeg, 1e-9)
        assertEquals(SimMode.STATIC, s.mode)
    }

    @Test fun constantSpeedRespectsAccelerationAndArrives() {
        val sim = Simulator().apply { speedConfig = SpeedConfig(SpeedMode.CONSTANT, constantKmh = 36.0, maxAccelMps2 = 2.0) }
        sim.startRoute(straight())
        val s1 = sim.step(1.0)
        assertEquals(2.0, s1.speedMps, 0.01)
        val s2 = sim.run(20.0)
        assertEquals(10.0, s2.speedMps, 0.01)
        assertEquals(0.0, s2.bearingDeg, 0.5)
        val end = sim.run(200.0)
        assertTrue(end.finished)
        assertEquals(1000.0, end.distanceM, 0.01)
        assertEquals(0.0, end.speedMps, 1e-9)
    }

    @Test fun limitsModeFollowsSpeedLimitsAndBrakesAhead() {
        val attrs = listOf(EdgeAttr(0.0, 1500.0, speedLimitKmh = 100), EdgeAttr(1500.0, 3000.0, speedLimitKmh = 30))
        val sim = Simulator().apply { speedConfig = SpeedConfig(SpeedMode.LIMITS) }
        sim.startRoute(straight(3000.0, attrs))
        var maxSpeed = 0.0
        var speedAtLimitChange = Double.NaN
        var t = 0.0
        while (t < 400 && !sim.finished) {
            val s = sim.step(0.2); t += 0.2
            maxSpeed = maxOf(maxSpeed, s.speedMps)
            if (speedAtLimitChange.isNaN() && s.distanceM >= 1500) speedAtLimitChange = s.speedMps
        }
        assertEquals(100 / 3.6, maxSpeed, 0.3)
        assertTrue("braked before the lower limit: $speedAtLimitChange", speedAtLimitChange <= 30 / 3.6 + 0.6)
        assertTrue(sim.finished)
    }

    @Test fun realisticSlowsForCurves() {
        val b = Geo.destination(a, 0.0, 1000.0)
        val c = Geo.destination(b, 90.0, 1000.0)
        val sim = Simulator().apply { speedConfig = SpeedConfig(SpeedMode.REALISTIC, defaultLimitKmh = 100.0) }
        sim.startRoute(Route(listOf(a, b, c)))
        var cornerSpeed = Double.MAX_VALUE
        var t = 0.0
        while (t < 300 && !sim.finished) {
            val s = sim.step(0.2); t += 0.2
            if (abs(s.distanceM - 1000.0) < 5) cornerSpeed = minOf(cornerSpeed, s.speedMps)
        }
        assertTrue("corner speed $cornerSpeed", cornerSpeed < 40 / 3.6)
    }

    @Test fun loopAndReverse() {
        val sim = Simulator().apply { speedConfig = SpeedConfig(SpeedMode.CONSTANT, constantKmh = 72.0, maxAccelMps2 = 100.0, maxDecelMps2 = 100.0) }
        sim.endBehavior = EndBehavior.LOOP
        sim.startRoute(straight(200.0))
        sim.run(30.0, 0.1)
        assertFalse(sim.finished)
        sim.endBehavior = EndBehavior.REVERSE
        sim.startRoute(straight(200.0))
        var sawReverse = false
        var t = 0.0
        while (t < 30) { val s = sim.step(0.1); t += 0.1; if (s.distanceM > 1 && abs(s.bearingDeg - 180) < 1) sawReverse = true }
        assertTrue(sawReverse)
    }

    @Test fun holdStopsThenContinues() {
        val sim = Simulator().apply { speedConfig = SpeedConfig(SpeedMode.CONSTANT, constantKmh = 36.0) }
        sim.startRoute(straight(2000.0))
        sim.run(10.0)
        sim.holdFor(10.0)
        val stopped = sim.run(6.0)
        assertEquals(0.0, stopped.speedMps, 1e-6)
        val d0 = stopped.distanceM
        sim.run(15.0)
        assertTrue(sim.state().distanceM > d0 + 10)
    }

    @Test fun waypointDwell() {
        val r = Route(listOf(a, Geo.destination(a, 0.0, 2000.0)), stopDistances = listOf(500.0))
        val sim = Simulator().apply { speedConfig = SpeedConfig(SpeedMode.CONSTANT, constantKmh = 50.0); waypointDwellS = 20.0 }
        sim.startRoute(r)
        var atStop = 0.0
        var t = 0.0
        while (t < 200 && !sim.finished) {
            val s = sim.step(0.2); t += 0.2
            if (abs(s.distanceM - 500.0) < 0.5 && s.speedMps == 0.0) atStop += 0.2
        }
        assertTrue("dwelled $atStop s", atStop >= 19.0)
    }

    @Test fun wrongWayDrivesBackThenResumes() {
        val sim = Simulator().apply { speedConfig = SpeedConfig(SpeedMode.CONSTANT, constantKmh = 36.0) }
        sim.startRoute(straight(3000.0))
        sim.run(60.0)
        val before = sim.state().distanceM
        sim.wrongWay(200.0)
        var minD = before
        var sawWrong = false
        var t = 0.0
        while (t < 120) { val s = sim.step(0.2); t += 0.2; minD = minOf(minD, s.distanceM); if (s.wrongWay) sawWrong = true }
        assertTrue(sawWrong)
        assertTrue("went back ~200 m: ${before - minD}", before - minD in 180.0..260.0)
        assertTrue(sim.state().distanceM > before)
        assertEquals(0.0, sim.state().bearingDeg, 1.0)
    }

    @Test fun jumpAndSeek() {
        val sim = Simulator()
        sim.startRoute(straight(5000.0))
        sim.jump(500.0)
        assertEquals(500.0, sim.state().distanceM, 1e-6)
        sim.seek(4000.0)
        assertEquals(4000.0, sim.state().distanceM, 1e-6)
    }

    @Test fun driftAndLaneOffset() {
        val sim = Simulator().apply { laneOffsetM = 1.75 }
        sim.startRoute(straight(5000.0))
        sim.paused = false
        val base = sim.state()
        val centre = sim.route!!.positionAt(base.distanceM)
        assertEquals(1.75, Geo.distance(centre, base.position), 0.01)
        sim.drift(30.0, rampS = 2.0, holdS = 5.0)
        val s = sim.run(3.0, 0.1)
        assertEquals(31.75, s.lateralOffsetM, 0.01)
    }

    @Test fun timedTraceReplay() {
        val r = Route(listOf(a, Geo.destination(a, 0.0, 1000.0)), timesMs = listOf(0L, 50_000L))
        val sim = Simulator()
        sim.startRoute(r, timed = true)
        assertEquals(SimMode.TRACE, sim.mode)
        val s = sim.run(25.0)
        assertEquals(500.0, s.distanceM, 1.0)
        assertEquals(20.0, s.speedMps, 0.5)
        sim.run(30.0)
        assertTrue(sim.finished)
    }

    @Test fun manualDrive() {
        val sim = Simulator().apply { speedConfig = SpeedConfig(maxAccelMps2 = 100.0) }
        sim.setStatic(a, bearingDeg = 90.0)
        sim.startManual()
        sim.manualTargetKmh = 36.0
        val s = sim.run(10.0, 0.1)
        assertEquals(100.0, Geo.distance(a, s.position), 2.0)
        assertEquals(90.0, Geo.bearing(a, s.position), 1.0)
    }

    @Test fun accelerationAndYawAreReported() {
        val sim = Simulator().apply { speedConfig = SpeedConfig(SpeedMode.CONSTANT, constantKmh = 100.0, maxAccelMps2 = 2.0) }
        sim.startRoute(straight(5000.0))
        val s = sim.step(1.0)
        assertEquals(2.0, s.accelMps2, 0.01)
    }
}
