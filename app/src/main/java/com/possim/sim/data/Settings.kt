package com.possim.sim.data

import android.content.Context
import android.content.SharedPreferences
import com.possim.sim.core.DegradeConfig
import com.possim.sim.core.EndBehavior
import com.possim.sim.core.OutageMode
import com.possim.sim.core.SpeedConfig
import com.possim.sim.core.SpeedMode
import com.possim.sim.net.RouteProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.security.SecureRandom

enum class TileSource(val label: String) {
    OPENFREEMAP_DARK("OpenFreeMap · dark (vector)"),
    OPENFREEMAP_LIBERTY("OpenFreeMap · liberty (vector)"),
    OSM_RASTER("OpenStreetMap standard (raster, light use)"),
    CUSTOM("Custom style URL / file"),
}

enum class GeocoderType(val label: String) { PHOTON("Photon · results as you type"), NOMINATIM("Nominatim · search on submit") }
enum class RouterType(val label: String) { VALHALLA("Valhalla · limits, road class, tunnels"), OSRM("OSRM · geometry + typical speeds") }
enum class ElevationType(val label: String) { OPEN_METEO("Open-Meteo elevation"), OPENTOPODATA("OpenTopoData (SRTM 90 m)"), OFF("Off (constant altitude)") }
enum class Units { METRIC, IMPERIAL }

data class Settings(
    // Outputs
    val providerGps: Boolean = true,
    val providerFused: Boolean = true,
    val providerNetwork: Boolean = true,
    val extrasEnabled: Boolean = true,
    val keepStreamingIdle: Boolean = true,
    val intervalS: Double = 1.0,
    val laneOffsetM: Double = 0.0,
    val restoreRealOnStop: Boolean = true,
    // Background & controls
    val overlayEnabled: Boolean = false,
    val autoResume: Boolean = true,
    // Remote
    val remoteEnabled: Boolean = false,
    val remotePort: Int = 8765,
    val remoteToken: String = "",
    val vehicleBroadcast: Boolean = false,
    val vehicleBroadcastPackage: String = "",
    // Services
    val tileSource: TileSource = TileSource.OPENFREEMAP_DARK,
    val customStyleUrl: String = "",
    val geocoder: GeocoderType = GeocoderType.PHOTON,
    val photonUrl: String = DEFAULT_PHOTON,
    val nominatimUrl: String = DEFAULT_NOMINATIM,
    val router: RouterType = RouterType.VALHALLA,
    val valhallaUrl: String = DEFAULT_VALHALLA,
    val osrmUrl: String = DEFAULT_OSRM,
    val elevation: ElevationType = ElevationType.OPEN_METEO,
    val userAgentContact: String = "",
    val biasSearchNearVehicle: Boolean = true,
    // Units
    val units: Units = Units.METRIC,
    // Logging
    val recordByDefault: Boolean = false,
    // Simulation defaults
    val routeProfile: RouteProfile = RouteProfile.FASTEST,
    val speedMode: SpeedMode = SpeedMode.LIMITS,
    val constantKmh: Double = 50.0,
    val limitFactorPct: Double = 100.0,
    val endBehavior: EndBehavior = EndBehavior.STOP,
    val waypointDwellS: Double = 30.0,
    val degrade: DegradeConfig = DegradeConfig(),
    // Session
    val lastLat: Double = 48.137154,
    val lastLon: Double = 11.576124,
    val lastAlt: Double = 520.0,
    val lastBearing: Double = 0.0,
    val lastSessionActive: Boolean = false,
) {
    val speedConfig: SpeedConfig get() = SpeedConfig(mode = speedMode, constantKmh = constantKmh, limitFactorPct = limitFactorPct)

    companion object {
        const val DEFAULT_PHOTON = "https://photon.komoot.io"
        const val DEFAULT_NOMINATIM = "https://nominatim.openstreetmap.org"
        const val DEFAULT_VALHALLA = "https://valhalla1.openstreetmap.de"
        const val DEFAULT_OSRM = "https://router.project-osrm.org"
    }
}

/** SharedPreferences-backed settings exposed as a StateFlow. Thread-safe. */
class SettingsRepository(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("possim_settings", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(load())
    val state: StateFlow<Settings> = _state
    val value: Settings get() = _state.value

    init {
        if (value.remoteToken.isBlank()) update { it.copy(remoteToken = newToken()) }
    }

    @Synchronized
    fun update(transform: (Settings) -> Settings) {
        val n = transform(_state.value)
        if (n != _state.value) {
            _state.value = n
            save(n)
        }
    }

    private inline fun <reified E : Enum<E>> SharedPreferences.enumOf(key: String, def: E): E =
        getString(key, null)?.let { s -> enumValues<E>().firstOrNull { it.name == s } } ?: def

    private fun SharedPreferences.double(key: String, def: Double): Double =
        getString(key, null)?.toDoubleOrNull() ?: def

    private fun load(): Settings {
        val d = Settings()
        val p = prefs
        return Settings(
            providerGps = p.getBoolean("providerGps", d.providerGps),
            providerFused = p.getBoolean("providerFused", d.providerFused),
            providerNetwork = p.getBoolean("providerNetwork", d.providerNetwork),
            extrasEnabled = p.getBoolean("extrasEnabled", d.extrasEnabled),
            keepStreamingIdle = p.getBoolean("keepStreamingIdle", d.keepStreamingIdle),
            intervalS = p.double("intervalS", d.intervalS),
            laneOffsetM = p.double("laneOffsetM", d.laneOffsetM),
            restoreRealOnStop = p.getBoolean("restoreRealOnStop", d.restoreRealOnStop),
            overlayEnabled = p.getBoolean("overlayEnabled", d.overlayEnabled),
            autoResume = p.getBoolean("autoResume", d.autoResume),
            remoteEnabled = p.getBoolean("remoteEnabled", d.remoteEnabled),
            remotePort = p.getInt("remotePort", d.remotePort),
            remoteToken = p.getString("remoteToken", d.remoteToken) ?: "",
            vehicleBroadcast = p.getBoolean("vehicleBroadcast", d.vehicleBroadcast),
            vehicleBroadcastPackage = p.getString("vehicleBroadcastPackage", "") ?: "",
            tileSource = p.enumOf("tileSource", d.tileSource),
            customStyleUrl = p.getString("customStyleUrl", "") ?: "",
            geocoder = p.enumOf("geocoder", d.geocoder),
            photonUrl = p.getString("photonUrl", d.photonUrl) ?: d.photonUrl,
            nominatimUrl = p.getString("nominatimUrl", d.nominatimUrl) ?: d.nominatimUrl,
            router = p.enumOf("router", d.router),
            valhallaUrl = p.getString("valhallaUrl", d.valhallaUrl) ?: d.valhallaUrl,
            osrmUrl = p.getString("osrmUrl", d.osrmUrl) ?: d.osrmUrl,
            elevation = p.enumOf("elevation", d.elevation),
            userAgentContact = p.getString("userAgentContact", "") ?: "",
            biasSearchNearVehicle = p.getBoolean("biasSearchNearVehicle", d.biasSearchNearVehicle),
            units = p.enumOf("units", d.units),
            recordByDefault = p.getBoolean("recordByDefault", d.recordByDefault),
            routeProfile = p.enumOf("routeProfile", d.routeProfile),
            speedMode = p.enumOf("speedMode", d.speedMode),
            constantKmh = p.double("constantKmh", d.constantKmh),
            limitFactorPct = p.double("limitFactorPct", d.limitFactorPct),
            endBehavior = p.enumOf("endBehavior", d.endBehavior),
            waypointDwellS = p.double("waypointDwellS", d.waypointDwellS),
            degrade = DegradeConfig(
                enabled = p.getBoolean("dg.enabled", false),
                noiseSigmaM = p.double("dg.noise", 3.0),
                biasDriftMps = p.double("dg.bias", 0.5),
                reportedAccuracyM = p.double("dg.acc", 8.0),
                jitterMs = p.double("dg.jitter", 80.0),
                dropoutPct = p.double("dg.dropout", 2.0),
                outageMode = p.enumOf("dg.outage", OutageMode.STOP_SENDING),
                autoTunnelOutage = p.getBoolean("dg.tunnel", true),
                preset = p.getString("dg.preset", "Urban canyon") ?: "Custom",
            ),
            lastLat = p.double("lastLat", d.lastLat),
            lastLon = p.double("lastLon", d.lastLon),
            lastAlt = p.double("lastAlt", d.lastAlt),
            lastBearing = p.double("lastBearing", d.lastBearing),
            lastSessionActive = p.getBoolean("lastSessionActive", false),
        )
    }

    private fun save(s: Settings) {
        prefs.edit().apply {
            putBoolean("providerGps", s.providerGps)
            putBoolean("providerFused", s.providerFused)
            putBoolean("providerNetwork", s.providerNetwork)
            putBoolean("extrasEnabled", s.extrasEnabled)
            putBoolean("keepStreamingIdle", s.keepStreamingIdle)
            putString("intervalS", s.intervalS.toString())
            putString("laneOffsetM", s.laneOffsetM.toString())
            putBoolean("restoreRealOnStop", s.restoreRealOnStop)
            putBoolean("overlayEnabled", s.overlayEnabled)
            putBoolean("autoResume", s.autoResume)
            putBoolean("remoteEnabled", s.remoteEnabled)
            putInt("remotePort", s.remotePort)
            putString("remoteToken", s.remoteToken)
            putBoolean("vehicleBroadcast", s.vehicleBroadcast)
            putString("vehicleBroadcastPackage", s.vehicleBroadcastPackage)
            putString("tileSource", s.tileSource.name)
            putString("customStyleUrl", s.customStyleUrl)
            putString("geocoder", s.geocoder.name)
            putString("photonUrl", s.photonUrl)
            putString("nominatimUrl", s.nominatimUrl)
            putString("router", s.router.name)
            putString("valhallaUrl", s.valhallaUrl)
            putString("osrmUrl", s.osrmUrl)
            putString("elevation", s.elevation.name)
            putString("userAgentContact", s.userAgentContact)
            putBoolean("biasSearchNearVehicle", s.biasSearchNearVehicle)
            putString("units", s.units.name)
            putBoolean("recordByDefault", s.recordByDefault)
            putString("routeProfile", s.routeProfile.name)
            putString("speedMode", s.speedMode.name)
            putString("constantKmh", s.constantKmh.toString())
            putString("limitFactorPct", s.limitFactorPct.toString())
            putString("endBehavior", s.endBehavior.name)
            putString("waypointDwellS", s.waypointDwellS.toString())
            putBoolean("dg.enabled", s.degrade.enabled)
            putString("dg.noise", s.degrade.noiseSigmaM.toString())
            putString("dg.bias", s.degrade.biasDriftMps.toString())
            putString("dg.acc", s.degrade.reportedAccuracyM.toString())
            putString("dg.jitter", s.degrade.jitterMs.toString())
            putString("dg.dropout", s.degrade.dropoutPct.toString())
            putString("dg.outage", s.degrade.outageMode.name)
            putBoolean("dg.tunnel", s.degrade.autoTunnelOutage)
            putString("dg.preset", s.degrade.preset)
            putString("lastLat", s.lastLat.toString())
            putString("lastLon", s.lastLon.toString())
            putString("lastAlt", s.lastAlt.toString())
            putString("lastBearing", s.lastBearing.toString())
            putBoolean("lastSessionActive", s.lastSessionActive)
        }.apply()
    }

    companion object {
        fun newToken(): String {
            val chars = "abcdefghjkmnpqrstuvwxyz23456789"
            val r = SecureRandom()
            return (1..10).map { chars[r.nextInt(chars.length)] }.joinToString("")
        }
    }
}
