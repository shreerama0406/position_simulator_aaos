package com.possim.sim.engine

import android.app.AppOpsManager
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.location.provider.ProviderProperties
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.util.Log
import com.possim.sim.core.Fix
import com.possim.sim.core.VehicleState

data class ProviderStatus(val name: String, val enabled: Boolean, val ok: Boolean, val error: String? = null)

/**
 * Publishes fixes through Android's LocationManager test providers.
 * Requires PosSim to be the selected mock-location app (developer options or
 * `adb shell appops set <pkg> android:mock_location allow`). No platform signature needed.
 */
class MockLocationOutput(private val context: Context) {
    private val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val added = LinkedHashSet<String>()
    @Volatile var statuses: List<ProviderStatus> = emptyList()
        private set

    /** Observer of every Location accepted by LocationManager (diagnostics and tests). */
    @Volatile var onPublished: ((String, Location) -> Unit)? = null

    fun isMockAppSelected(): Boolean = try {
        val ops = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_MOCK_LOCATION, Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED
    } catch (e: Exception) { false }

    /** Adds/removes test providers so that exactly [wanted] are active. */
    @Synchronized
    fun configure(wanted: List<String>): List<ProviderStatus> {
        val out = ArrayList<ProviderStatus>()
        for (name in added.toList()) if (name !in wanted) remove(name)
        for (name in wanted) {
            if (name in added) { out.add(ProviderStatus(name, true, true)); continue }
            try {
                try { lm.removeTestProvider(name) } catch (_: Exception) {}
                addProvider(name)
                lm.setTestProviderEnabled(name, true)
                added.add(name)
                out.add(ProviderStatus(name, true, true))
            } catch (e: SecurityException) {
                out.add(ProviderStatus(name, true, false, "Not selected as mock-location app"))
            } catch (e: Exception) {
                Log.w(TAG, "addTestProvider($name) failed", e)
                out.add(ProviderStatus(name, true, false, e.message ?: e.javaClass.simpleName))
            }
        }
        statuses = out
        return out
    }

    @Suppress("DEPRECATION")
    private fun addProvider(name: String) {
        val network = name == LocationManager.NETWORK_PROVIDER
        val gps = name == LocationManager.GPS_PROVIDER
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val props = ProviderProperties.Builder()
                .setHasNetworkRequirement(network)
                .setHasSatelliteRequirement(gps)
                .setHasCellRequirement(false)
                .setHasMonetaryCost(false)
                .setHasAltitudeSupport(!network)
                .setHasSpeedSupport(true)
                .setHasBearingSupport(true)
                .setPowerUsage(if (gps) ProviderProperties.POWER_USAGE_HIGH else ProviderProperties.POWER_USAGE_LOW)
                .setAccuracy(if (network) ProviderProperties.ACCURACY_COARSE else ProviderProperties.ACCURACY_FINE)
                .build()
            lm.addTestProvider(name, props)
        } else {
            lm.addTestProvider(
                name, network, gps, false, false, !network, true, true,
                if (gps) ProviderProperties.POWER_USAGE_HIGH else ProviderProperties.POWER_USAGE_LOW,
                if (network) ProviderProperties.ACCURACY_COARSE else ProviderProperties.ACCURACY_FINE,
            )
        }
    }

    private fun remove(name: String) {
        try {
            lm.setTestProviderEnabled(name, false)
        } catch (_: Exception) {}
        try { lm.removeTestProvider(name) } catch (_: Exception) {}
        added.remove(name)
    }

    @Synchronized
    fun removeAll() {
        for (n in added.toList()) remove(n)
        statuses = emptyList()
    }

    val active: Boolean get() = added.isNotEmpty()

    /** Pushes one fix to every active provider. Returns the number of providers that accepted it. */
    @Synchronized
    fun push(fix: Fix, truth: VehicleState, extras: Bundle?): Int {
        var ok = 0
        val errors = HashMap<String, String>()
        for (name in added) {
            try {
                val loc = buildLocation(name, fix, extras)
                lm.setTestProviderLocation(name, loc)
                onPublished?.invoke(name, loc)
                ok++
            } catch (e: SecurityException) {
                errors[name] = "Not selected as mock-location app"
            } catch (e: Exception) {
                errors[name] = e.message ?: e.javaClass.simpleName
            }
        }
        if (errors.isNotEmpty() || statuses.any { !it.ok }) {
            statuses = added.map { ProviderStatus(it, true, it !in errors, errors[it]) }
        }
        return ok
    }

    private fun buildLocation(provider: String, f: Fix, extras: Bundle?): Location {
        val network = provider == LocationManager.NETWORK_PROVIDER
        return Location(provider).apply {
            latitude = f.position.lat
            longitude = f.position.lon
            accuracy = (if (network) maxOf(f.horizontalAccuracyM * 3, 25.0) else f.horizontalAccuracyM).toFloat()
            if (!f.invalid || !network) {
                altitude = f.altitudeM
                verticalAccuracyMeters = f.verticalAccuracyM.toFloat()
                speed = f.speedMps.toFloat()
                speedAccuracyMetersPerSecond = f.speedAccuracyMps.toFloat()
                bearing = f.bearingDeg.toFloat()
                bearingAccuracyDegrees = f.bearingAccuracyDeg.toFloat()
            }
            if (f.invalid) accuracy = 0f
            time = System.currentTimeMillis() - f.timeOffsetMs
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() - f.timeOffsetMs * 1_000_000
            if (Build.VERSION.SDK_INT >= 33) elapsedRealtimeUncertaintyNanos = 1_000_000.0
            if (Build.VERSION.SDK_INT >= 34) {
                // Approximate geoid separation is not modelled; report MSL equal to ellipsoidal minus 47.4 m
                // only when the caller provided it in extras.
                extras?.getDouble(EXTRA_MSL_ALT, Double.NaN)?.takeIf { !it.isNaN() }?.let {
                    mslAltitudeMeters = it
                    mslAltitudeAccuracyMeters = f.verticalAccuracyM.toFloat()
                }
            }
            if (extras != null) this.extras = Bundle(extras).apply { putInt("satellites", f.satellites) }
            else this.extras = Bundle().apply { putInt("satellites", f.satellites) }
        }
    }

    companion object {
        private const val TAG = "PosSim.Mock"
        const val EXTRA_MSL_ALT = "possim.msl_altitude"
    }
}
