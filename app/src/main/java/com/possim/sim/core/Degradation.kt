package com.possim.sim.core

import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

enum class OutageMode { STOP_SENDING, FREEZE, DEAD_RECKON }
enum class GnssState { OK, DEGRADED, OUTAGE, DEAD_RECKONING }

data class DegradeConfig(
    val enabled: Boolean = false,
    val noiseSigmaM: Double = 3.0,
    val biasDriftMps: Double = 0.5,
    val reportedAccuracyM: Double = 8.0,
    val jitterMs: Double = 80.0,
    val dropoutPct: Double = 2.0,
    val outageMode: OutageMode = OutageMode.STOP_SENDING,
    val autoTunnelOutage: Boolean = true,
    val preset: String = "Urban canyon",
) {
    companion object {
        val OPEN_SKY = DegradeConfig(true, 1.0, 0.05, 3.0, 20.0, 0.0, preset = "Open sky")
        val URBAN_CANYON = DegradeConfig(true, 3.0, 0.5, 8.0, 80.0, 2.0, preset = "Urban canyon")
        val BAD_ANTENNA = DegradeConfig(true, 8.0, 1.5, 20.0, 250.0, 10.0, preset = "Bad antenna")
        val PRESETS = listOf(OPEN_SKY, URBAN_CANYON, BAD_ANTENNA)
        fun preset(name: String): DegradeConfig? = PRESETS.firstOrNull { it.preset.equals(name, true) }
    }
}

/** A fix ready to be handed to the location outputs. */
data class Fix(
    val position: LatLon,
    val altitudeM: Double,
    val speedMps: Double,
    val bearingDeg: Double,
    val horizontalAccuracyM: Double,
    val verticalAccuracyM: Double,
    val speedAccuracyMps: Double,
    val bearingAccuracyDeg: Double,
    val satellites: Int,
    /** Positive = timestamp is this much in the past (stale-time injection). */
    val timeOffsetMs: Long = 0,
    val gnssState: GnssState = GnssState.OK,
    val invalid: Boolean = false,
)

/** Applies configurable GNSS error and outage behaviour to ground-truth states. */
class Degrader(seed: Long = System.nanoTime()) {
    private var rng = Random(seed)
    var config = DegradeConfig()
    private var biasE = 0.0
    private var biasN = 0.0
    private var outageRemainingS = 0.0
    private var lastFix: Fix? = null
    private var drPosition: LatLon? = null
    private var drErrorM = 0.0

    // One-shot injections.
    private var spikeNextM = 0.0
    private var staleNextMs = 0L
    private var bearingFlipNext = false
    private var invalidNext = false

    fun reseed(seed: Long) { rng = Random(seed) }
    fun outage(seconds: Double) { outageRemainingS = max(outageRemainingS, seconds) }
    fun spike(meters: Double = 50.0) { spikeNextM = meters }
    fun staleTime(ms: Long = 5_000) { staleNextMs = ms }
    fun bearingFlip() { bearingFlipNext = true }
    fun invalidFix() { invalidNext = true }
    val inOutage: Boolean get() = outageRemainingS > 0

    fun reset() {
        biasE = 0.0; biasN = 0.0; outageRemainingS = 0.0
        lastFix = null; drPosition = null; drErrorM = 0.0
        spikeNextM = 0.0; staleNextMs = 0; bearingFlipNext = false; invalidNext = false
    }

    private fun gauss(): Double = rng.nextDouble().let { u1 ->
        val u2 = rng.nextDouble()
        Math.sqrt(-2.0 * Math.log(max(u1, 1e-12))) * Math.cos(2 * Math.PI * u2)
    }

    /**
     * Produces the fix to send for [truth], or null when nothing should be sent.
     * [dtS] is the simulated time since the previous call.
     */
    fun process(truth: VehicleState, dtS: Double): Fix? {
        val c = config
        val tunnelOutage = c.autoTunnelOutage && truth.inTunnel
        if (outageRemainingS > 0) outageRemainingS -= dtS
        val outage = outageRemainingS > 0 || tunnelOutage

        if (outage) {
            return when (c.outageMode) {
                OutageMode.STOP_SENDING -> { drPosition = null; null }
                OutageMode.FREEZE -> lastFix?.copy(
                    speedMps = 0.0, satellites = 0, gnssState = GnssState.OUTAGE,
                    horizontalAccuracyM = (lastFix?.horizontalAccuracyM ?: 10.0),
                )
                OutageMode.DEAD_RECKON -> {
                    // Integrate truth motion with a slowly growing heading error.
                    val start = drPosition ?: lastFix?.position ?: truth.position
                    drErrorM += truth.speedMps * dtS * 0.03 + 0.2 * dtS
                    val p = Geo.destination(start, truth.bearingDeg + 1.5, truth.speedMps * dtS)
                    drPosition = p
                    Fix(
                        p, truth.altitudeM, truth.speedMps, truth.bearingDeg,
                        horizontalAccuracyM = (lastFix?.horizontalAccuracyM ?: 5.0) + drErrorM,
                        verticalAccuracyM = 30.0, speedAccuracyMps = 1.0, bearingAccuracyDeg = 10.0,
                        satellites = 0, gnssState = GnssState.DEAD_RECKONING,
                    )
                }
            }
        }
        drPosition = null
        drErrorM = 0.0

        if (!c.enabled) {
            val f = Fix(
                truth.position, truth.altitudeM, truth.speedMps, truth.bearingDeg,
                horizontalAccuracyM = 3.0, verticalAccuracyM = 5.0, speedAccuracyMps = 0.2,
                bearingAccuracyDeg = if (truth.speedMps > 1) 1.0 else 30.0, satellites = 12,
            ).let { applyOneShots(it) }
            lastFix = f
            return f
        }

        if (c.dropoutPct > 0 && rng.nextDouble() * 100.0 < c.dropoutPct) return null

        // Bias random walk, bounded to a few sigma.
        val walk = c.biasDriftMps * Math.sqrt(max(dtS, 0.0))
        val bound = max(c.noiseSigmaM * 3, 1.0)
        biasE = (biasE + gauss() * walk).coerceIn(-bound, bound)
        biasN = (biasN + gauss() * walk).coerceIn(-bound, bound)
        val e = biasE + gauss() * c.noiseSigmaM
        val n = biasN + gauss() * c.noiseSigmaM
        val pos = Geo.offsetEN(truth.position, e, n)
        val speedNoise = gauss() * min(0.5, c.noiseSigmaM * 0.05)
        val bearingNoise = if (truth.speedMps > 2) gauss() * min(10.0, c.noiseSigmaM * 0.5) else gauss() * 20
        val sats = when {
            c.noiseSigmaM <= 1.5 -> 12 + rng.nextInt(4)
            c.noiseSigmaM <= 5 -> 6 + rng.nextInt(4)
            else -> 4 + rng.nextInt(3)
        }
        val f = Fix(
            position = pos,
            altitudeM = truth.altitudeM + gauss() * c.noiseSigmaM * 1.5,
            speedMps = max(0.0, truth.speedMps + speedNoise),
            bearingDeg = Geo.normBearing(truth.bearingDeg + bearingNoise),
            horizontalAccuracyM = max(0.5, c.reportedAccuracyM),
            verticalAccuracyM = max(1.0, c.reportedAccuracyM * 1.5),
            speedAccuracyMps = max(0.1, c.noiseSigmaM * 0.1),
            bearingAccuracyDeg = if (truth.speedMps > 2) max(0.5, c.noiseSigmaM * 0.6) else 45.0,
            satellites = sats,
            gnssState = if (c.noiseSigmaM > 1.5) GnssState.DEGRADED else GnssState.OK,
        ).let { applyOneShots(it) }
        lastFix = f
        return f
    }

    private fun applyOneShots(f0: Fix): Fix {
        var f = f0
        if (spikeNextM > 0) {
            val dir = rng.nextDouble() * 360
            f = f.copy(position = Geo.destination(f.position, dir, spikeNextM))
            spikeNextM = 0.0
        }
        if (staleNextMs > 0) {
            f = f.copy(timeOffsetMs = staleNextMs)
            staleNextMs = 0
        }
        if (bearingFlipNext) {
            f = f.copy(bearingDeg = Geo.normBearing(f.bearingDeg + 180))
            bearingFlipNext = false
        }
        if (invalidNext) {
            f = f.copy(invalid = true, horizontalAccuracyM = 0.0)
            invalidNext = false
        }
        return f
    }

    /** Random timing jitter (ms) to add to the next output tick. */
    fun nextJitterMs(): Long {
        if (!config.enabled || config.jitterMs <= 0) return 0
        return (gauss() * config.jitterMs).toLong().coerceIn((-config.jitterMs * 2).toLong(), (config.jitterMs * 3).toLong())
    }
}
