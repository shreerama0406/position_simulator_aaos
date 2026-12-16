package com.possim.sim.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class DegraderTest {
    private val truth = VehicleState(LatLon(48.0, 11.0), 500.0, 20.0, 90.0)

    @Test fun disabledPassesThroughTruth() {
        val d = Degrader(1)
        val f = d.process(truth, 1.0)!!
        assertEquals(0.0, Geo.distance(truth.position, f.position), 1e-9)
        assertEquals(20.0, f.speedMps, 1e-9)
        assertEquals(GnssState.OK, f.gnssState)
    }

    @Test fun noiseHasConfiguredSigma() {
        val d = Degrader(42).apply { config = DegradeConfig(true, noiseSigmaM = 5.0, biasDriftMps = 0.0, dropoutPct = 0.0) }
        val errs = (1..4000).map { Geo.distance(truth.position, d.process(truth, 1.0)!!.position) }
        // 2D Gaussian: RMS radial error = sigma * sqrt(2)
        val rms = sqrt(errs.sumOf { it * it } / errs.size)
        assertEquals(5.0 * sqrt(2.0), rms, 0.4)
    }

    @Test fun outageModes() {
        val d = Degrader(3)
        d.process(truth, 1.0)
        d.outage(5.0)
        assertNull(d.process(truth, 1.0))
        d.config = DegradeConfig(outageMode = OutageMode.FREEZE)
        d.outage(5.0)
        val frozen = d.process(truth.copy(position = LatLon(48.1, 11.0)), 1.0)
        assertNotNull(frozen)
        assertEquals(GnssState.OUTAGE, frozen!!.gnssState)
        assertEquals(48.0, frozen.position.lat, 1e-9)
        d.config = DegradeConfig(outageMode = OutageMode.DEAD_RECKON)
        d.outage(5.0)
        val dr = d.process(truth, 1.0)!!
        assertEquals(GnssState.DEAD_RECKONING, dr.gnssState)
        assertTrue(dr.horizontalAccuracyM > 3.0)
    }

    @Test fun tunnelOutageIsAutomatic() {
        val d = Degrader(4).apply { config = DegradeConfig(autoTunnelOutage = true) }
        assertNull(d.process(truth.copy(inTunnel = true), 1.0))
        d.config = DegradeConfig(autoTunnelOutage = false)
        assertNotNull(d.process(truth.copy(inTunnel = true), 1.0))
    }

    @Test fun oneShotFaults() {
        val d = Degrader(5)
        d.spike(100.0)
        assertEquals(100.0, Geo.distance(truth.position, d.process(truth, 1.0)!!.position), 0.5)
        assertEquals(0.0, Geo.distance(truth.position, d.process(truth, 1.0)!!.position), 1e-9)
        d.staleTime(3000)
        assertEquals(3000L, d.process(truth, 1.0)!!.timeOffsetMs)
        d.bearingFlip()
        assertEquals(270.0, d.process(truth, 1.0)!!.bearingDeg, 1e-9)
        d.invalidFix()
        assertTrue(d.process(truth, 1.0)!!.invalid)
    }

    @Test fun fullDropout() {
        val d = Degrader(6).apply { config = DegradeConfig(true, dropoutPct = 100.0) }
        repeat(20) { assertNull(d.process(truth, 1.0)) }
    }
}
