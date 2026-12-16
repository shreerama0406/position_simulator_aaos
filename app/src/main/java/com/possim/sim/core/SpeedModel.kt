package com.possim.sim.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

enum class SpeedMode { CONSTANT, LIMITS, REALISTIC }

data class SpeedConfig(
    val mode: SpeedMode = SpeedMode.LIMITS,
    val constantKmh: Double = 50.0,
    /** Percentage of the legal limit actually driven, e.g. 100 = at the limit. */
    val limitFactorPct: Double = 100.0,
    val maxAccelMps2: Double = 2.0,
    val maxDecelMps2: Double = 3.0,
    /** Comfortable lateral acceleration used to derive curve speeds. */
    val lateralAccelMps2: Double = 2.5,
    val defaultLimitKmh: Double = 50.0,
    /** When set, replaces the model's target speed. */
    val overrideKmh: Double? = null,
)

object SpeedModel {
    /** Typical limits by Valhalla/OSM road class when the data has no explicit limit. */
    private val classDefaults = mapOf(
        "motorway" to 120.0, "trunk" to 100.0, "primary" to 80.0, "secondary" to 70.0,
        "tertiary" to 60.0, "unclassified" to 50.0, "residential" to 30.0, "service_other" to 20.0,
        "service" to 20.0, "living_street" to 10.0,
    )

    fun legalLimitKmh(route: Route, d: Double, cfg: SpeedConfig): Double {
        val a = route.attrAt(d)
        return a?.speedLimitKmh?.toDouble()
            ?: a?.typicalSpeedKmh
            ?: a?.roadClass?.let { classDefaults[it] }
            ?: cfg.defaultLimitKmh
    }

    private fun baseTargetMps(route: Route, d: Double, cfg: SpeedConfig): Double {
        cfg.overrideKmh?.let { return it / 3.6 }
        return when (cfg.mode) {
            SpeedMode.CONSTANT -> cfg.constantKmh / 3.6
            SpeedMode.LIMITS -> legalLimitKmh(route, d, cfg) * cfg.limitFactorPct / 100.0 / 3.6
            SpeedMode.REALISTIC -> {
                val legal = legalLimitKmh(route, d, cfg) * cfg.limitFactorPct / 100.0 / 3.6
                val k = abs(route.curvatureAt(d))
                val curve = if (k < 1e-4) Double.MAX_VALUE else sqrt(cfg.lateralAccelMps2 / k)
                max(min(legal, curve), 3.0)
            }
        }
    }

    /**
     * Target speed at [d] in m/s. In REALISTIC mode, looks ahead so the vehicle brakes
     * before curves, lower limits, stops and the route end.
     */
    fun targetSpeed(
        route: Route,
        d: Double,
        cfg: SpeedConfig,
        direction: Int = 1,
        stopAheadM: Double? = null,
    ): Double {
        var v = baseTargetMps(route, d, cfg)
        if (cfg.overrideKmh != null) return v
        val decel = cfg.maxDecelMps2 * 0.7
        if (cfg.mode == SpeedMode.REALISTIC || cfg.mode == SpeedMode.LIMITS) {
            val lookahead = if (cfg.mode == SpeedMode.REALISTIC) 400.0 else 300.0
            // Exact distances to upcoming limit changes.
            for (a in route.attrs) {
                val edge = if (direction > 0) a.startM - d else d - a.endM
                if (edge <= 0 || edge > lookahead) continue
                val vt = legalLimitKmh(route, if (direction > 0) a.startM + 0.01 else a.endM - 0.01, cfg) * cfg.limitFactorPct / 100.0 / 3.6
                v = min(v, sqrt(vt * vt + 2 * decel * edge))
            }
            // Sampled curve speeds.
            if (cfg.mode == SpeedMode.REALISTIC) {
                var la = 5.0
                while (la <= lookahead) {
                    val x = d + la * direction
                    if (x < 0 || x > route.length) break
                    val vt = baseTargetMps(route, x, cfg)
                    v = min(v, sqrt(vt * vt + 2 * decel * la))
                    la += 5.0
                }
            }
        }
        // Brake for the end of the route / a stop.
        val toEnd = if (direction > 0) route.length - d else d
        val stopDist = listOfNotNull(stopAheadM, toEnd).minOrNull() ?: toEnd
        v = min(v, sqrt(2 * decel * max(stopDist - 1.0, 0.0)))
        return max(v, 0.0)
    }

    /** Applies acceleration limits. */
    fun approach(current: Double, target: Double, dt: Double, cfg: SpeedConfig): Double =
        if (target > current) min(target, current + cfg.maxAccelMps2 * dt)
        else max(target, current - cfg.maxDecelMps2 * dt)
}
