package com.possim.sim.engine

import android.content.Context
import android.content.Intent
import android.location.LocationManager
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import com.possim.sim.core.ActionType
import com.possim.sim.core.DegradeConfig
import com.possim.sim.core.Degrader
import com.possim.sim.core.Deviation
import com.possim.sim.core.EndBehavior
import com.possim.sim.core.Fix
import com.possim.sim.core.Geo
import com.possim.sim.core.GnssState
import com.possim.sim.core.LatLon
import com.possim.sim.core.Route
import com.possim.sim.core.Scenario
import com.possim.sim.core.ScenarioAction
import com.possim.sim.core.ScenarioContext
import com.possim.sim.core.ScenarioRunner
import com.possim.sim.core.SimMode
import com.possim.sim.core.SpeedMode
import com.possim.sim.core.Simulator
import com.possim.sim.core.VehicleState
import com.possim.sim.core.with
import com.possim.sim.data.ElevationType
import com.possim.sim.data.GeocoderType
import com.possim.sim.data.RouterType
import com.possim.sim.data.Settings
import com.possim.sim.data.SettingsRepository
import com.possim.sim.data.Storage
import com.possim.sim.net.ElevationProvider
import com.possim.sim.net.Geocoder
import com.possim.sim.net.Http
import com.possim.sim.net.NominatimGeocoder
import com.possim.sim.net.OpenMeteoElevation
import com.possim.sim.net.OpenTopoDataElevation
import com.possim.sim.net.OsrmRouter
import com.possim.sim.net.PhotonGeocoder
import com.possim.sim.net.Router
import com.possim.sim.net.ValhallaRouter
import com.possim.sim.net.profileFor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

data class PlanStop(val label: String, val position: LatLon)

data class RoutePlan(
    /** null = start at the current vehicle position. */
    val start: PlanStop? = null,
    val vias: List<PlanStop> = emptyList(),
    val destination: PlanStop? = null,
)

data class EngineState(
    val sessionActive: Boolean = false,
    val streaming: Boolean = false,
    val intervalS: Double = 1.0,
    val multiplier: Double = 1.0,
    val vehicle: VehicleState,
    val lastFix: Fix? = null,
    val lastFixWallMs: Long = 0,
    val fixesSent: Long = 0,
    val gnssState: GnssState = GnssState.OK,
    val route: Route? = null,
    val plan: RoutePlan = RoutePlan(),
    val planRoute: Route? = null,
    val planTimed: Boolean = false,
    val planBusy: Boolean = false,
    val planError: String? = null,
    val outputs: List<ProviderStatus> = emptyList(),
    val mockAllowed: Boolean = false,
    val recording: String? = null,
    val scenarioName: String? = null,
    val scenarioStep: Int = 0,
    val scenarioTotal: Int = 0,
    val scenarioNext: String? = null,
    val degrade: DegradeConfig = DegradeConfig(),
    val speedOverrideKmh: Double? = null,
    val message: String? = null,
    val messageSeq: Long = 0,
    val extras: Map<String, String> = emptyMap(),
    val busyAction: String? = null,
)

/**
 * Owns the simulation, GNSS degradation, outputs, recording and scenarios.
 * All state changes run on one single-threaded dispatcher; public methods are thread-safe.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SimController(
    private val context: Context,
    val settings: SettingsRepository,
    val storage: Storage,
    val http: Http,
    /** Monotonic milliseconds; injectable for tests. */
    private val clock: () -> Long = { SystemClock.elapsedRealtime() },
) {
    private val engine = Dispatchers.Default.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + engine)
    private val sim = Simulator()
    private val degrader = Degrader()
    val output = MockLocationOutput(context)
    private val recorder = Recorder(storage.logsDir)
    private val wake = Channel<Unit>(Channel.CONFLATED)

    private var streaming = false
    private var multiplier = 1.0
    private var fixesSent = 0L
    private var lastFix: Fix? = null
    private var lastFixWallMs = 0L
    private var gnssState = GnssState.OK
    private var plan = RoutePlan()
    private var planRoute: Route? = null
    private var planTimed = false
    private var planBusy = false
    private var planError: String? = null
    private var runner: ScenarioRunner? = null
    private var scenarioRepeatsLeft = 0
    private var scenarioElapsedS = 0.0
    private var routeEverActive = false
    private val simTimers = ArrayList<Pair<Double, () -> Unit>>()
    private var message: String? = null
    private var messageSeq = 0L
    private var lastExtras: Map<String, String> = emptyMap()
    private var lastPersistMs = 0L
    private var busyAction: String? = null
    private var loopJob: Job? = null
    private var lastTickMs = clock()
    private var lastDtSim = 0.0
    private var lastStep: VehicleState? = null

    /** Called when the engine needs the foreground service (set by the Application). */
    var onSessionActiveChanged: ((Boolean) -> Unit)? = null
    private var lastSessionActive = false
    private var lastProducing = false

    private val _state = MutableStateFlow(EngineState(vehicle = sim.state()))
    val state: StateFlow<EngineState> = _state

    init {
        val s = settings.value
        sim.setStatic(LatLon(s.lastLat, s.lastLon), s.lastAlt, s.lastBearing, 0.0)
        applySettings(s)
        scope.launch { settings.state.collect { applySettings(it); emit() } }
        loopJob = scope.launch { loop() }
    }

    private fun applySettings(s: Settings) {
        sim.speedConfig = s.speedConfig.copy(overrideKmh = sim.speedConfig.overrideKmh)
        sim.endBehavior = s.endBehavior
        sim.laneOffsetM = s.laneOffsetM
        sim.waypointDwellS = s.waypointDwellS
        degrader.config = s.degrade
        if (output.active) output.configure(wantedProviders(s))
    }

    // ------------------------------------------------------------------ providers

    val geocoder: Geocoder get() = settings.value.let {
        if (it.geocoder == GeocoderType.PHOTON) PhotonGeocoder(http, it.photonUrl) else NominatimGeocoder(http, it.nominatimUrl)
    }
    val router: Router get() = settings.value.let {
        if (it.router == RouterType.VALHALLA) ValhallaRouter(http, it.valhallaUrl) else OsrmRouter(http, it.osrmUrl)
    }
    private val elevation: ElevationProvider? get() = when (settings.value.elevation) {
        ElevationType.OPEN_METEO -> OpenMeteoElevation(http)
        ElevationType.OPENTOPODATA -> OpenTopoDataElevation(http)
        ElevationType.OFF -> null
    }
    val lang: String get() = Locale.getDefault().language

    private fun wantedProviders(s: Settings = settings.value) = buildList {
        if (s.providerGps) add(LocationManager.GPS_PROVIDER)
        if (s.providerFused) add(LocationManager.FUSED_PROVIDER)
        if (s.providerNetwork) add(LocationManager.NETWORK_PROVIDER)
    }

    // ------------------------------------------------------------------ loop

    private val sessionActive: Boolean
        get() = streaming || sim.mode != SimMode.STATIC || runner != null || settings.value.remoteEnabled

    private val producing: Boolean get() = streaming || sim.mode != SimMode.STATIC || runner != null

    private suspend fun loop() {
        while (scope.isActive) {
            val now = clock()
            val dtReal = ((now - lastTickMs) / 1000.0).coerceIn(0.0, 30.0)
            lastTickMs = now
            try { tick(dtReal) } catch (e: Exception) { Log.e(TAG, "tick failed", e); toast("Engine error: ${e.message}") }
            val interval = settings.value.intervalS.coerceIn(0.05, 10.0)
            val wait = if (producing) (interval * 1000 + degrader.nextJitterMs()).toLong().coerceAtLeast(20) else 1000L
            withTimeoutOrNull(wait) { wake.receive() }
        }
    }

    private suspend fun tick(dtReal: Double) {
        val moving = sim.mode != SimMode.STATIC
        val dtSim = if (sim.paused) 0.0 else dtReal * (if (moving) multiplier else 1.0)
        lastDtSim = dtSim
        val st = sim.step(dtSim)
        lastStep = st

        // Scenario.
        runner?.let { r ->
            if (!sim.paused) scenarioElapsedS += dtSim
            if (st.mode == SimMode.ROUTE || st.mode == SimMode.TRACE) routeEverActive = true
            val ctx = ScenarioContext(
                elapsedS = scenarioElapsedS,
                routeActive = st.mode == SimMode.ROUTE || st.mode == SimMode.TRACE,
                progressPct = st.progress * 100,
                distanceM = st.distanceM,
                inTunnel = st.inTunnel,
                routeFinished = st.finished || (routeEverActive && st.mode == SimMode.STATIC),
            )
            for (step in r.tick(ctx)) {
                event("Scenario step: ${step.trigger.describe()} ${step.action.describe()}")
                executeAction(step.action)
            }
            if (r.finished && simTimers.isEmpty()) {
                if (scenarioRepeatsLeft > 0) {
                    scenarioRepeatsLeft--
                    runner = ScenarioRunner(r.scenario)
                    scenarioElapsedS = 0.0
                    routeEverActive = false
                    event("Scenario repeat")
                } else {
                    runner = null
                    event("Scenario finished: ${r.scenario.name}")
                    toast("Scenario “${r.scenario.name}” finished")
                }
            }
        }
        // Timers (sim time).
        if (simTimers.isNotEmpty()) {
            val due = simTimers.filter { it.first <= sim.simTimeS }
            simTimers.removeAll(due.toSet())
            due.forEach { it.second() }
        }
        // Arrival.
        if (st.finished && (st.mode == SimMode.ROUTE || st.mode == SimMode.TRACE)) {
            event("Arrived at destination")
            toast("Arrived at destination")
            sim.stop()
            streaming = settings.value.keepStreamingIdle
            if (settings.value.recordByDefault && runner == null) stopRecording()
        }

        if (producing) {
            val truth = if (sim.mode == st.mode) st else sim.state()
            val fix = degrader.process(truth, if (moving) dtSim else dtReal)
            publish(truth, fix)
        }
        val nowWall = System.currentTimeMillis()
        if (nowWall - lastPersistMs > 10_000) {
            lastPersistMs = nowWall
            persistPosition()
        }
        emit()
    }

    private fun publish(truth: VehicleState, fix: Fix?) {
        gnssState = fix?.gnssState ?: GnssState.OUTAGE
        val extras = buildExtras(truth, fix)
        if (fix != null) {
            if (!output.active) output.configure(wantedProviders())
            val n = output.push(fix, truth, if (settings.value.extrasEnabled) extras.first else null)
            if (n > 0) {
                fixesSent++
                lastFix = fix
                lastFixWallMs = System.currentTimeMillis()
            }
        }
        lastExtras = extras.second
        recorder.fix(fixesSent, truth, fix)
        if (settings.value.vehicleBroadcast) broadcastVehicleState(truth, fix)
    }

    private fun buildExtras(t: VehicleState, f: Fix?): Pair<Bundle, Map<String, String>> {
        val b = Bundle()
        val m = LinkedHashMap<String, String>()
        fun put(k: String, v: Any?) {
            when (v) {
                null -> return
                is Double -> { b.putDouble(k, v); m[k] = String.format(Locale.US, if (k.endsWith("_lat") || k.endsWith("_lon")) "%.7f" else "%.4f", v) }
                is Int -> { b.putInt(k, v); m[k] = v.toString() }
                is Long -> { b.putLong(k, v); m[k] = v.toString() }
                is Boolean -> { b.putBoolean(k, v); m[k] = v.toString() }
                else -> { b.putString(k, v.toString()); m[k] = v.toString() }
            }
        }
        put("satellites", f?.satellites ?: 0)
        put("possim.seq", fixesSent + 1)
        put("possim.gnss_state", (f?.gnssState ?: GnssState.OUTAGE).name)
        put("possim.sim_time", t.simTimeS)
        put("possim.mode", t.mode.name)
        put("possim.truth_lat", t.position.lat)
        put("possim.truth_lon", t.position.lon)
        put("possim.truth_speed", t.speedMps)
        put("possim.accel_long", t.accelMps2)
        put("possim.yaw_rate", t.yawRateDps)
        put("possim.curvature", t.curvature)
        put("possim.speed_limit", t.speedLimitKmh)
        put("possim.road_class", t.roadClass)
        put("possim.road_name", t.roadName)
        put("possim.lane_count", t.laneCount)
        put("possim.in_tunnel", t.inTunnel)
        put("possim.on_bridge", t.onBridge)
        put("possim.grade_pct", t.gradePct)
        put("possim.lateral_offset", t.lateralOffsetM)
        if (t.routeLengthM > 0) {
            put("possim.route_offset", t.distanceM)
            put("possim.route_length", t.routeLengthM)
        }
        t.nextManeuver?.let { put("possim.next_maneuver", it.instruction); put("possim.next_maneuver_dist", t.distToManeuverM) }
        put(MockLocationOutput.EXTRA_MSL_ALT, t.altitudeM)
        return b to m
    }

    private fun broadcastVehicleState(t: VehicleState, f: Fix?) {
        val i = Intent(ACTION_VEHICLE_STATE).apply {
            settings.value.vehicleBroadcastPackage.takeIf { it.isNotBlank() }?.let { setPackage(it) }
            putExtra("timeMs", System.currentTimeMillis())
            putExtra("speedMps", t.speedMps)
            putExtra("accelMps2", t.accelMps2)
            putExtra("yawRateDps", t.yawRateDps)
            putExtra("headingDeg", t.bearingDeg)
            putExtra("gear", if (t.speedMps > 0.1 || t.mode != SimMode.STATIC) "D" else "P")
            putExtra("lat", t.position.lat)
            putExtra("lon", t.position.lon)
            putExtra("altitudeM", t.altitudeM)
            putExtra("gnssState", (f?.gnssState ?: GnssState.OUTAGE).name)
            t.speedLimitKmh?.let { putExtra("speedLimitKmh", it) }
            t.roadClass?.let { putExtra("roadClass", it) }
            putExtra("inTunnel", t.inTunnel)
            if (t.routeLengthM > 0) {
                putExtra("routeOffsetM", t.distanceM)
                putExtra("routeLengthM", t.routeLengthM)
            }
        }
        try { context.sendBroadcast(i) } catch (e: Exception) { Log.w(TAG, "vehicle broadcast failed", e) }
    }

    private fun emit() {
        val active = sessionActive
        val cb = onSessionActiveChanged
        if (active != lastSessionActive && cb != null) {
            lastSessionActive = active
            cb(active)
        }
        val prod = producing
        if (prod != lastProducing) {
            lastProducing = prod
            settings.update { it.copy(lastSessionActive = prod) }
        }
        val r = runner
        _state.value = EngineState(
            sessionActive = active,
            streaming = streaming,
            intervalS = settings.value.intervalS,
            multiplier = multiplier,
            vehicle = sim.state().let { s ->
                // Keep dynamics from the last step (accel/yaw) for display.
                val last = lastStep
                if (last != null && last.mode == s.mode) s.copy(accelMps2 = last.accelMps2, yawRateDps = last.yawRateDps) else s
            },
            lastFix = lastFix,
            lastFixWallMs = lastFixWallMs,
            fixesSent = fixesSent,
            gnssState = gnssState,
            route = sim.route,
            plan = plan,
            planRoute = planRoute,
            planTimed = planTimed,
            planBusy = planBusy,
            planError = planError,
            outputs = output.statuses,
            mockAllowed = mockAllowedCached(),
            recording = recorder.currentBase,
            scenarioName = r?.scenario?.name,
            scenarioStep = r?.index ?: 0,
            scenarioTotal = r?.scenario?.steps?.size ?: 0,
            scenarioNext = r?.currentStep?.let { "${it.trigger.describe()} · ${it.action.describe()}" },
            degrade = degrader.config,
            speedOverrideKmh = sim.speedConfig.overrideKmh,
            message = message,
            messageSeq = messageSeq,
            extras = lastExtras,
            busyAction = busyAction,
        )
    }


    private var mockCheckedAt = 0L
    private var mockAllowed = false
    private fun mockAllowedCached(): Boolean {
        val now = clock()
        if (now - mockCheckedAt > 2000 || mockCheckedAt == 0L) {
            mockAllowed = output.isMockAppSelected()
            mockCheckedAt = now
        }
        return mockAllowed
    }

    /** True when the system-wide location switch is on (apps get no fixes otherwise). */
    fun isLocationEnabled(): Boolean = try {
        (context.getSystemService(Context.LOCATION_SERVICE) as LocationManager).isLocationEnabled
    } catch (_: Exception) { true }

    private fun toast(msg: String) {
        message = msg
        messageSeq++
    }

    private fun event(text: String) {
        Log.i(TAG, text)
        recorder.event(text, sim.simTimeS)
    }

    private fun persistPosition() {
        val s = sim.state()
        settings.update { it.copy(lastLat = s.position.lat, lastLon = s.position.lon, lastAlt = s.altitudeM, lastBearing = s.bearingDeg) }
    }

    private fun post(block: suspend () -> Unit) {
        scope.launch {
            try { block() } catch (e: Exception) {
                Log.e(TAG, "command failed", e)
                toast(e.message ?: e.javaClass.simpleName)
            }
            emit()
            wake.trySend(Unit)
        }
    }

    /** Publishes the current state immediately (without advancing time). */
    private fun publishNow() {
        val truth = sim.state()
        val fix = degrader.process(truth, 0.0)
        publish(truth, fix)
    }

    // ------------------------------------------------------------------ commands: position

    fun setPosition(p: LatLon, altitudeM: Double? = null, bearingDeg: Double? = null, speedKmh: Double? = null, label: String? = null) = post {
        require(p.isValid()) { "Invalid coordinates" }
        val wasDriving = sim.mode != SimMode.STATIC
        sim.setStatic(p, altitudeM, bearingDeg, speedKmh?.let { it / 3.6 })
        if (wasDriving) event("Drive stopped by position change")
        event("Set position ${p.format()}")
        storage.addRecent(label ?: p.format(5), p)
        degrader.reset()
        publishNow()
        persistPosition()
    }

    fun setStreaming(on: Boolean) = post {
        streaming = on
        if (on) {
            output.configure(wantedProviders())
            publishNow()
        } else if (sim.mode == SimMode.STATIC && runner == null && settings.value.restoreRealOnStop) {
            output.removeAll()
        }
    }

    fun setInterval(s: Double) {
        settings.update { it.copy(intervalS = s.coerceIn(0.05, 10.0)) }
        wake.trySend(Unit)
    }

    // ------------------------------------------------------------------ commands: plan

    fun setPlan(transform: (RoutePlan) -> RoutePlan) = post {
        plan = transform(plan)
        planRoute = null
        planError = null
    }

    fun calculateRoute(autoStart: Boolean = false) = post {
        val dest = plan.destination ?: throw IllegalStateException("Set a destination first")
        val start = plan.start?.position ?: sim.state().position
        val pts = listOf(start) + plan.vias.map { it.position } + dest.position
        planBusy = true
        planError = null
        emit()
        val heading = if (plan.start == null && sim.state().speedMps > 1) sim.state().bearingDeg else null
        try {
            val r = computeRoute(pts, heading)
            val name = "${plan.start?.label ?: "Current position"} → ${dest.label}"
            planRoute = r.with(name = name)
            planTimed = false
            val tunnels = r.tunnelRanges().size
            event(String.format(Locale.US, "Route calculated: %.1f km, %d tunnels (%s)", r.length / 1000, tunnels, r.source))
            if (autoStart) startDriveInternal(planRoute!!, false)
        } catch (e: Exception) {
            planError = "Routing failed: ${e.message}"
            throw e
        } finally {
            planBusy = false
        }
    }

    private suspend fun computeRoute(pts: List<LatLon>, startHeading: Double? = null): Route {
        val s = settings.value
        val r = withContext(Dispatchers.IO) { router.route(pts, s.routeProfile, lang, startHeading) }
        return withElevation(r)
    }

    private suspend fun withElevation(r: Route): Route {
        if (r.elevations.isNotEmpty()) return r
        val e = elevation ?: return r
        return try {
            val prof = withContext(Dispatchers.IO) { e.profileFor(r) }
            if (prof.isEmpty()) r else r.with(elevations = prof)
        } catch (ex: Exception) {
            Log.w(TAG, "elevation failed", ex)
            toast("Elevation unavailable: ${ex.message}")
            r
        }
    }

    fun loadTrace(name: String, timed: Boolean? = null, autoStart: Boolean = false) = post {
        planBusy = true
        emit()
        try {
            val trace = withContext(Dispatchers.IO) { storage.loadTrace(name) }
            val r = withElevation(trace.toRoute())
            planRoute = r
            planTimed = trace.hasTiming && (timed ?: true)
            plan = RoutePlan(destination = PlanStop(trace.name, r.end), start = PlanStop("Trace start", r.start))
            planError = null
            event("Loaded trace ${trace.name} (${trace.format}, ${trace.points.size} points)")
            if (autoStart) startDriveInternal(r, planTimed)
        } finally {
            planBusy = false
        }
    }

    fun loadSavedRoute(name: String, autoStart: Boolean = false) = post {
        val r = withContext(Dispatchers.IO) { storage.loadRoute(name) }
        planRoute = r
        planTimed = false
        plan = RoutePlan(start = PlanStop("Route start", r.start), destination = PlanStop(r.name.ifBlank { name }, r.end))
        planError = null
        if (autoStart) startDriveInternal(r, false)
    }

    fun savePlanRoute(name: String) = post {
        val r = planRoute ?: sim.route ?: throw IllegalStateException("No route to save")
        withContext(Dispatchers.IO) { storage.saveRoute(r, name) }
        toast("Route saved as “$name”")
    }

    fun setPlanTimed(timed: Boolean) = post { planTimed = timed }

    // ------------------------------------------------------------------ commands: driving

    fun startDrive() = post {
        val r = planRoute ?: throw IllegalStateException("Calculate or import a route first")
        startDriveInternal(r, planTimed)
    }

    private fun startDriveInternal(r: Route, timed: Boolean) {
        degrader.reset()
        sim.startRoute(r, timed = timed)
        streaming = true
        if (settings.value.recordByDefault && !recorder.active) startRecordingInternal(r.name.ifBlank { "drive" })
        output.configure(wantedProviders())
        event(String.format(Locale.US, "Drive started: %s (%.1f km%s)", r.name, r.length / 1000, if (timed) ", original timing" else ""))
    }

    fun startManual() = post {
        sim.startManual()
        streaming = true
        output.configure(wantedProviders())
        event("Manual drive started")
    }

    fun manualControl(targetKmh: Double? = null, steerDps: Double? = null) = post {
        targetKmh?.let { sim.manualTargetKmh = it.coerceIn(0.0, 250.0) }
        steerDps?.let { sim.manualSteerDps = it.coerceIn(-45.0, 45.0) }
    }

    fun togglePause() = post { setPausedInternal(!sim.paused) }
    fun setPaused(p: Boolean) = post { setPausedInternal(p) }
    private fun setPausedInternal(p: Boolean) {
        if (sim.mode == SimMode.STATIC) return
        sim.paused = p
        event(if (p) "Paused" else "Resumed")
    }

    fun stopDrive() = post {
        if (sim.mode != SimMode.STATIC) {
            sim.stop()
            event("Drive stopped")
        }
        streaming = settings.value.keepStreamingIdle
        if (runner != null) { runner = null; event("Scenario stopped") }
        simTimers.clear()
        if (settings.value.recordByDefault) stopRecording()
        if (!streaming && settings.value.restoreRealOnStop) output.removeAll()
    }

    fun restartDrive() = post { sim.seek(0.0); event("Restart") }
    fun seekFraction(f: Double) = post { sim.route?.let { sim.seek(it.length * f.coerceIn(0.0, 1.0)) } }
    fun skipManeuver() = post { sim.skipToNextManeuver(); event("Skip to next maneuver") }
    fun setMultiplier(m: Double) = post { multiplier = m.coerceIn(0.1, 50.0) }

    fun setSpeedOverride(kmh: Double?) = post {
        sim.speedConfig = sim.speedConfig.copy(overrideKmh = kmh?.coerceIn(0.0, 300.0))
        event(if (kmh == null) "Speed override cleared" else "Speed override $kmh km/h")
    }

    fun setSpeedMode(mode: SpeedMode, constantKmh: Double? = null) {
        settings.update { it.copy(speedMode = mode, constantKmh = constantKmh ?: it.constantKmh) }
    }

    fun setEndBehavior(b: EndBehavior) = settings.update { it.copy(endBehavior = b) }

    // ------------------------------------------------------------------ commands: test actions

    fun deviate() = post { deviateInternal() }

    private suspend fun deviateInternal() {
        val r = sim.route ?: throw IllegalStateException("Deviation needs an active route")
        val st = sim.state()
        val tgt = Deviation.target(r, sim.distanceM) ?: throw IllegalStateException("No upcoming turn on the route")
        busyAction = "Deviating…"
        emit()
        event("Deviate at next turn (${tgt.second.instruction})")
        try {
            val nr = withContext(Dispatchers.IO) { router.route(listOf(st.position, tgt.first, r.end), settings.value.routeProfile, lang, st.bearingDeg) }
            sim.replaceRoute(withElevation(nr).with(name = r.name + " (detour)", stopDistances = nr.stopDistances.drop(1)))
        } catch (e: Exception) {
            Log.w(TAG, "deviation routing failed, using synthetic detour", e)
            sim.replaceRoute(Deviation.syntheticDetour(r, sim.distanceM, st.position, st.bearingDeg))
            toast("Routing unavailable — using an off-road detour")
        } finally {
            busyAction = null
        }
    }

    fun rerouteVia(p: LatLon) = post {
        val r = sim.route ?: throw IllegalStateException("No active route")
        val st = sim.state()
        busyAction = "Rerouting…"
        emit()
        try {
            val nr = computeRoute(listOf(st.position, p, r.end), st.bearingDeg)
            sim.replaceRoute(nr.with(name = r.name + " (via)"))
            event("Reroute via ${p.format(5)}")
        } finally { busyAction = null }
    }

    fun wrongWay(meters: Double = 300.0) = post { sim.wrongWay(meters); event("U-turn / wrong way ${meters.toInt()} m") }
    fun stopFor(seconds: Double = 20.0) = post { sim.holdFor(seconds); event("Stop ${seconds.toInt()} s") }
    fun tunnel(seconds: Double = 20.0) = post { degrader.outage(seconds); event("GNSS outage ${seconds.toInt()} s") }
    fun jump(meters: Double = 500.0) = post { sim.jump(meters); event("Jump ${meters.toInt()} m") }
    fun drift(meters: Double = 30.0) = post { sim.drift(meters); event("Drift ${meters.toInt()} m off road") }
    fun spike(meters: Double = 50.0) = post { degrader.spike(meters); event("Spike ${meters.toInt()} m") }
    fun staleTime() = post { degrader.staleTime(); event("Stale timestamp") }
    fun bearingFlip() = post { degrader.bearingFlip(); event("Bearing flip") }
    fun invalidFix() = post { degrader.invalidFix(); event("Invalid fix (accuracy 0)") }
    fun mark(text: String) = post { event("MARK: $text"); toast("Marked: $text") }

    // ------------------------------------------------------------------ degradation

    fun setDegrade(transform: (DegradeConfig) -> DegradeConfig) {
        settings.update { it.copy(degrade = transform(it.degrade)) }
    }

    fun applyPreset(name: String) {
        if (name.equals("off", true)) setDegrade { it.copy(enabled = false) }
        else DegradeConfig.preset(name)?.let { p ->
            setDegrade { it.copy(enabled = true, noiseSigmaM = p.noiseSigmaM, biasDriftMps = p.biasDriftMps, reportedAccuracyM = p.reportedAccuracyM, jitterMs = p.jitterMs, dropoutPct = p.dropoutPct, preset = p.preset) }
        } ?: throw IllegalArgumentException("Unknown preset $name")
    }

    // ------------------------------------------------------------------ recording

    fun startRecording(label: String = "session") = post { startRecordingInternal(label) }
    private fun startRecordingInternal(label: String) {
        val base = recorder.start(label)
        toast("Recording to logs/$base.csv")
    }
    fun stopRecording() = scope.launch { if (recorder.active) { recorder.stop(); toast("Recording saved") }; emit() }

    // ------------------------------------------------------------------ scenarios

    fun runScenario(s: Scenario, repeats: Int = 0) = post {
        stopScenarioInternal()
        runner = ScenarioRunner(s)
        scenarioRepeatsLeft = repeats.coerceAtLeast(0)
        scenarioElapsedS = 0.0
        routeEverActive = false
        streaming = true
        output.configure(wantedProviders())
        if (settings.value.recordByDefault && !recorder.active) startRecordingInternal(s.name)
        event("Scenario started: ${s.name}")
    }

    fun stopScenario() = post { stopScenarioInternal() }
    private fun stopScenarioInternal() {
        if (runner != null) event("Scenario stopped")
        runner = null
        simTimers.clear()
    }

    private suspend fun executeAction(a: ScenarioAction) {
        when (a.type) {
            ActionType.SET_POSITION -> {
                val p = LatLon(a.d("lat") ?: error("lat missing"), a.d("lon") ?: error("lon missing"))
                sim.setStatic(p, a.d("altitude"), a.d("heading"), a.d("speedKmh")?.div(3.6))
                degrader.reset()
            }
            ActionType.START_ROUTE -> {
                val route: Route
                var timed = false
                when {
                    a.s("routeFile") != null -> route = withContext(Dispatchers.IO) { storage.loadRoute(a.s("routeFile")!!) }
                    a.s("traceFile") != null -> {
                        val t = withContext(Dispatchers.IO) { storage.loadTrace(a.s("traceFile")!!) }
                        route = withElevation(t.toRoute())
                        timed = a.s("timed")?.toBoolean() == true && t.hasTiming
                    }
                    else -> {
                        val dest = LatLon(a.d("destLat") ?: error("destLat missing"), a.d("destLon") ?: error("destLon missing"))
                        val via = if (a.d("viaLat") != null && a.d("viaLon") != null) listOf(LatLon(a.d("viaLat")!!, a.d("viaLon")!!)) else emptyList()
                        route = computeRoute(listOf(sim.state().position) + via + dest).with(name = "Scenario route")
                    }
                }
                planRoute = route
                startDriveInternal(route, timed)
            }
            ActionType.SET_SPEED_MODE -> setSpeedMode(SpeedMode.valueOf((a.s("mode") ?: "LIMITS").uppercase()), a.d("kmh"))
            ActionType.SET_SPEED -> sim.speedConfig = sim.speedConfig.copy(overrideKmh = a.d("kmh"))
            ActionType.SET_MULTIPLIER -> multiplier = (a.d("value") ?: 1.0).coerceIn(0.1, 50.0)
            ActionType.SET_INTERVAL -> settings.update { it.copy(intervalS = (a.d("seconds") ?: 1.0).coerceIn(0.05, 10.0)) }
            ActionType.DEGRADE -> {
                val previous = settings.value.degrade
                applyPreset(a.s("preset") ?: "Off")
                a.d("durationS")?.let { d -> simTimers.add(sim.simTimeS + d to { settings.update { it.copy(degrade = previous) }; event("GNSS preset reverted") }) }
            }
            ActionType.OUTAGE -> degrader.outage(a.d("durationS") ?: 10.0)
            ActionType.DEVIATE -> try { deviateInternal() } catch (e: Exception) { event("Deviate skipped: ${e.message}") }
            ActionType.WRONG_WAY -> sim.wrongWay(a.d("meters") ?: 300.0)
            ActionType.STOP -> sim.holdFor(a.d("durationS") ?: 20.0)
            ActionType.JUMP -> sim.jump(a.d("meters") ?: 500.0)
            ActionType.DRIFT -> sim.drift(a.d("meters") ?: 30.0, holdS = a.d("durationS") ?: 10.0)
            ActionType.SPIKE -> degrader.spike(a.d("meters") ?: 50.0)
            ActionType.WAIT -> {}
            ActionType.PAUSE -> sim.paused = true
            ActionType.RESUME -> sim.paused = false
            ActionType.STOP_SIMULATION -> { if (sim.mode != SimMode.STATIC) sim.stop() }
            ActionType.MARK -> event("MARK: ${a.s("text") ?: ""}")
        }
    }

    // ------------------------------------------------------------------ lifecycle

    fun refreshOutputs() = post {
        mockCheckedAt = 0L
        if (producing) output.configure(wantedProviders())
    }

    fun clearMessage() { message = null }

    /** Stops everything and restores the real location providers. */
    fun shutdown() = post {
        stopScenarioInternal()
        if (sim.mode != SimMode.STATIC) sim.stop()
        streaming = false
        recorder.stop()
        output.removeAll()
        persistPosition()
        settings.update { it.copy(lastSessionActive = false, remoteEnabled = it.remoteEnabled) }
        event("Shutdown")
    }

    /** Re-applies the last session after a reboot (static position, streaming on). */
    fun resumeLastSession() = post {
        val s = settings.value
        sim.setStatic(LatLon(s.lastLat, s.lastLon), s.lastAlt, s.lastBearing, 0.0)
        streaming = true
        output.configure(wantedProviders())
        publishNow()
        event("Session resumed after restart")
    }

    fun snapshot(): EngineState = _state.value

    companion object {
        private const val TAG = "PosSim"
        const val ACTION_VEHICLE_STATE = "com.possim.sim.VEHICLE_STATE"
    }
}
