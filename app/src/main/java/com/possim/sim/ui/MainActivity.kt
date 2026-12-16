package com.possim.sim.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Directions
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.possim.sim.PosSimApp
import com.possim.sim.core.GnssState
import com.possim.sim.core.LatLon
import com.possim.sim.core.SimMode
import com.possim.sim.data.Settings
import com.possim.sim.engine.EngineState
import com.possim.sim.engine.PlanStop
import com.possim.sim.engine.SimController
import kotlinx.coroutines.delay

enum class Tab(val label: String) { POSITION("Position"), ROUTE("Route"), SCENARIO("Scenario"), SIGNAL("Signal") }
enum class Screen { MAIN, SETTINGS }

/** UI-only state shared between the map and the panels. */
class UiModel(s: Settings) {
    var tab by mutableStateOf(Tab.POSITION)
    var screen by mutableStateOf(Screen.MAIN)
    var settingsSection by mutableStateOf(SettingsSection.OUTPUTS)
    var picked by mutableStateOf<PlanStop?>(null)
    var follow by mutableStateOf(true)
    var latText by mutableStateOf(String.format(java.util.Locale.US, "%.6f", s.lastLat))
    var lonText by mutableStateOf(String.format(java.util.Locale.US, "%.6f", s.lastLon))
    var headingText by mutableStateOf("0")
    var speedText by mutableStateOf("0")
    var altText by mutableStateOf(String.format(java.util.Locale.US, "%.0f", s.lastAlt))
    var searchText by mutableStateOf("")

    fun fillFields(p: LatLon) {
        latText = String.format(java.util.Locale.US, "%.6f", p.lat)
        lonText = String.format(java.util.Locale.US, "%.6f", p.lon)
    }
}

class MainActivity : ComponentActivity() {
    private val notifPermission = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as PosSimApp
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        setContent {
            PosSimTheme {
                val ui = remember { UiModel(app.settings.value) }
                AppRoot(app, ui)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        (application as PosSimApp).controller.refreshOutputs()
    }
}

@Composable
fun AppRoot(app: PosSimApp, ui: UiModel) {
    val engine by app.controller.state.collectAsState()
    val settings by app.settings.state.collectAsState()
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(engine.messageSeq) {
        engine.message?.let { snackbar.showSnackbar(it) }
    }

    Box(Modifier.fillMaxSize().background(C.Bg).safeDrawingPadding()) {
        Column(Modifier.fillMaxSize()) {
            StatusBar(engine, settings, onSettings = { ui.screen = if (ui.screen == Screen.MAIN) Screen.SETTINGS else Screen.MAIN }, onFix = {
                ui.screen = Screen.SETTINGS; ui.settingsSection = SettingsSection.OUTPUTS
            })
            when (ui.screen) {
                Screen.SETTINGS -> SettingsScreen(app, ui, engine, settings, onBack = { ui.screen = Screen.MAIN })
                Screen.MAIN -> Row(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(0.62f).fillMaxHeight()) {
                        if (ui.tab == Tab.SIGNAL) {
                            InspectorPane(engine, settings, Modifier.fillMaxSize())
                        } else {
                            MapArea(app, ui, engine, settings)
                        }
                    }
                    Column(Modifier.weight(0.38f).widthIn(min = 420.dp).fillMaxHeight().background(C.Panel)) {
                        TabBar(ui.tab) { ui.tab = it }
                        Box(Modifier.weight(1f)) {
                            when (ui.tab) {
                                Tab.POSITION -> PositionPanel(app, ui, engine, settings)
                                Tab.ROUTE -> RoutePanel(app, ui, engine, settings)
                                Tab.SCENARIO -> ScenarioPanel(app, engine)
                                Tab.SIGNAL -> SignalPanel(app, engine, settings)
                            }
                        }
                    }
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp))
    }
    // Reverse-geocode picked points lazily.
    LaunchedEffect(ui.picked?.position) {
        val p = ui.picked ?: return@LaunchedEffect
        if (p.label.isNotBlank() && !p.label.startsWith("Picked")) return@LaunchedEffect
        delay(300)
        try {
            val place = app.controller.geocoder.reverse(p.position, app.controller.lang)
            if (place != null && ui.picked?.position == p.position) ui.picked = PlanStop(place.label, p.position)
        } catch (_: Exception) {}
    }
}

@Composable
private fun TabBar(selected: Tab, onSelect: (Tab) -> Unit) {
    Row(Modifier.fillMaxWidth().height(64.dp)) {
        Tab.entries.forEach { t ->
            val on = t == selected
            Surface(onClick = { onSelect(t) }, color = C.Panel, modifier = Modifier.weight(1f).fillMaxHeight()) {
                Box(contentAlignment = Alignment.Center) {
                    Text(t.label, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = if (on) C.Text else C.Muted)
                    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp).background(if (on) C.Accent else C.Line))
                }
            }
        }
    }
}

@Composable
fun StatusBar(engine: EngineState, settings: Settings, onSettings: () -> Unit, onFix: () -> Unit) {
    val v = engine.vehicle
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(500); now = System.currentTimeMillis() } }
    Row(
        Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("PosSim", fontSize = 21.sp, fontWeight = FontWeight.Bold)
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            when {
                v.mode == SimMode.ROUTE || v.mode == SimMode.TRACE || v.mode == SimMode.MANUAL -> StatusChip(
                    (if (v.paused) "PAUSED" else if (v.mode == SimMode.MANUAL) "MANUAL" else "DRIVING") + " · ×${Fmt.mult(engine.multiplier)} · ${Fmt.seconds(engine.intervalS)}",
                    bg = if (v.paused) C.WarnBg else C.GoodBg, fg = if (v.paused) C.WarnText else C.GoodText, dot = if (v.paused) C.Warn else C.Good,
                )
                engine.streaming -> StatusChip("STREAMING · ${Fmt.seconds(engine.intervalS)}", bg = C.AccentBg, fg = C.AccentText, dot = C.Accent)
                else -> StatusChip("IDLE", dot = C.Muted)
            }
            if (!engine.mockAllowed) {
                StatusChip("Mock location not allowed — fix", bg = C.WarnBg, fg = C.WarnText, onClick = onFix)
            } else if (engine.outputs.isNotEmpty()) {
                val bad = engine.outputs.filter { !it.ok }
                StatusChip(
                    "Mock: " + engine.outputs.joinToString(" · ") { it.name + if (it.ok) " ✓" else " ✗" },
                    bg = if (bad.isEmpty()) C.Chip else C.WarnBg, fg = if (bad.isEmpty()) C.Text2 else C.WarnText,
                    onClick = if (bad.isEmpty()) null else onFix,
                )
            }
            if (engine.gnssState != GnssState.OK && engine.sessionActive && (engine.streaming || v.mode != SimMode.STATIC)) {
                StatusChip("GNSS ${engine.gnssState.name.replace('_', ' ')}", bg = C.WarnBg, fg = C.WarnText)
            }
            if (engine.fixesSent > 0) StatusChip("Fixes ${engine.fixesSent}")
            if (engine.lastFixWallMs > 0 && (engine.streaming || v.mode != SimMode.STATIC)) {
                StatusChip("Last fix ${Fmt.num((now - engine.lastFixWallMs) / 1000.0)} s ago")
            }
            engine.recording?.let { StatusChip("● REC", bg = Color0.RecBg, fg = C.Danger) }
            engine.scenarioName?.let { StatusChip("Scenario ${engine.scenarioStep}/${engine.scenarioTotal}", bg = C.AccentBg, fg = C.AccentText) }
            if (settings.remoteEnabled) StatusChip("Remote :${settings.remotePort}")
        }
        Surface(onClick = onSettings, shape = RoundedCornerShape(12.dp), color = C.Bg, modifier = Modifier.size(48.dp)) {
            Box(contentAlignment = Alignment.Center) { Icon(Icons.Filled.Settings, "Settings", tint = C.Text2, modifier = Modifier.size(28.dp)) }
        }
    }
}

private object Color0 { val RecBg = androidx.compose.ui.graphics.Color(0xFF3A1C1C) }

@Composable
private fun MapArea(app: PosSimApp, ui: UiModel, engine: EngineState, settings: Settings) {
    val v = engine.vehicle
    val c = app.controller
    val markers = buildList {
        val plan = engine.plan
        if (v.mode == SimMode.STATIC || engine.route == null) {
            plan.start?.let { add(MapMarker(it.position, "A", "start")) }
            plan.vias.forEachIndexed { i, s -> add(MapMarker(s.position, "${i + 1}", "via")) }
            plan.destination?.let { add(MapMarker(it.position, "B", "dest")) }
        } else engine.route?.let { add(MapMarker(it.end, "B", "dest")) }
        ui.picked?.let { add(MapMarker(it.position, "", "picked")) }
    }
    MapPane(
        modifier = Modifier.fillMaxSize(),
        vehicle = v,
        sentFix = engine.lastFix?.position,
        route = engine.route,
        preview = if (engine.route == null) engine.planRoute else null,
        markers = markers,
        tileSource = settings.tileSource,
        customStyle = settings.customStyleUrl,
        follow = ui.follow,
        onFollowChange = { ui.follow = it },
        onLongPress = { p ->
            ui.picked = PlanStop("Picked ${p.format(5)}", p)
            if (ui.tab == Tab.POSITION) ui.fillFields(p)
        },
    ) {
        // Next maneuver (simulated route).
        if (v.nextManeuver != null && v.mode == SimMode.ROUTE) {
            Row(
                Modifier.align(Alignment.TopStart).padding(16.dp).clip(RoundedCornerShape(14.dp)).background(C.Bg.copy(alpha = 0.9f)).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Icon(Icons.Filled.Directions, null, tint = C.Text, modifier = Modifier.size(36.dp))
                Column(Modifier.widthIn(max = 420.dp)) {
                    Text(Fmt.dist(v.distToManeuverM ?: 0.0, settings.units), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Text("Sim route: ${v.nextManeuver.instruction}", fontSize = 15.sp, color = C.Text2, maxLines = 2)
                }
            }
        }
        // Picked point actions.
        ui.picked?.let { p ->
            Column(
                Modifier.align(Alignment.TopCenter).padding(top = 16.dp).widthIn(max = 640.dp).clip(RoundedCornerShape(14.dp))
                    .background(C.Chip.copy(alpha = 0.96f)).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(p.label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
                        Text(p.position.format(6), fontSize = 14.sp, color = C.Muted)
                    }
                    Surface(onClick = { ui.picked = null }, shape = RoundedCornerShape(10.dp), color = androidx.compose.ui.graphics.Color.Transparent, modifier = Modifier.size(44.dp)) {
                        Box(contentAlignment = Alignment.Center) { Icon(Icons.Filled.Close, "Dismiss", tint = C.Text2) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val driving = v.mode == SimMode.ROUTE
                    if (driving) {
                        ChipButton("Reroute via here") { c.rerouteVia(p.position); ui.picked = null }
                        ChipButton("Teleport here") { c.setPosition(p.position, label = p.label); ui.picked = null }
                    } else if (ui.tab == Tab.ROUTE) {
                        ChipButton("Destination") { c.setPlan { it.copy(destination = p) }; ui.picked = null }
                        ChipButton("Add waypoint") { c.setPlan { it.copy(vias = it.vias + p) }; ui.picked = null }
                        ChipButton("Start here") { c.setPlan { it.copy(start = p) }; ui.picked = null }
                    } else {
                        ChipButton("Set as vehicle position") {
                            c.setPosition(p.position, ui.altText.toDoubleOrNull(), ui.headingText.toDoubleOrNull(), null, p.label); ui.picked = null
                        }
                        ChipButton("Destination") { c.setPlan { it.copy(destination = p) }; ui.tab = Tab.ROUTE; ui.picked = null }
                        ChipButton("Favorite") { app.storage.addFavorite(p.label, p.position) }
                    }
                }
            }
        }
        // Live readout.
        Row(
            Modifier.align(Alignment.BottomStart).padding(16.dp).clip(RoundedCornerShape(12.dp)).background(C.Bg.copy(alpha = 0.9f))
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(Fmt.speed(v.speedMps, settings.units), fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text("▲ ${Fmt.bearing(v.bearingDeg)}", fontSize = 17.sp)
            Text(v.position.format(5), fontSize = 17.sp)
            Text("alt ${v.altitudeM.toInt()} m", fontSize = 16.sp, color = C.Text2)
            v.speedLimitKmh?.let { Text("limit ${Fmt.speed(it / 3.6, settings.units)}", fontSize = 16.sp, color = C.Text2) }
            if (v.inTunnel) Text("TUNNEL", fontSize = 15.sp, color = C.WarnText, fontWeight = FontWeight.Bold)
            engine.busyAction?.let { Text(it, fontSize = 15.sp, color = C.AccentText) }
        }
    }
}
