package com.possim.sim.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Straight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.possim.sim.PosSimApp
import com.possim.sim.core.EndBehavior
import com.possim.sim.core.SimMode
import com.possim.sim.core.SpeedMode
import com.possim.sim.data.FileEntry
import com.possim.sim.data.Settings
import com.possim.sim.engine.EngineState
import com.possim.sim.engine.PlanStop
import com.possim.sim.net.RouteProfile

@Composable
fun RoutePanel(app: PosSimApp, ui: UiModel, engine: EngineState, settings: Settings) {
    when (engine.vehicle.mode) {
        SimMode.ROUTE, SimMode.TRACE -> DrivePanel(app, engine, settings)
        SimMode.MANUAL -> ManualPanel(app, engine, settings)
        SimMode.STATIC -> PlanPanel(app, ui, engine, settings)
    }
}

@Composable
private fun StopRow(badge: String, badgeColor: Color, title: String, subtitle: String? = null, action: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 54.dp).clip(Radius).background(C.Field).padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.size(30.dp).clip(CircleShape).background(badgeColor), contentAlignment = Alignment.Center) {
            Text(badge, color = C.OnAccent, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        }
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text(title, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, fontSize = 13.sp, color = C.Muted, maxLines = 1)
        }
        action?.invoke()
    }
}

@Composable
private fun PlanPanel(app: PosSimApp, ui: UiModel, engine: EngineState, settings: Settings) {
    val c = app.controller
    val plan = engine.plan
    var showImport by remember { mutableStateOf(false) }
    var showSaved by remember { mutableStateOf(false) }
    var showSave by remember { mutableStateOf(false) }
    var destQuery by remember { mutableStateOf("") }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Trip", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            ChipButton("Import trace…") { showImport = true }
            ChipButton("Saved routes…") { showSaved = true }
        }
        PlaceSearch(app, destQuery, { destQuery = it }, if (settings.biasSearchNearVehicle) engine.vehicle.position else null, "Search destination…") { p ->
            c.setPlan { it.copy(destination = PlanStop(p.label, p.position)) }
            destQuery = ""
        }
        StopRow("A", C.Accent, plan.start?.label ?: "Current vehicle position", plan.start?.position?.format(5)) {
            if (plan.start != null) IconButton(onClick = { c.setPlan { it.copy(start = null) } }) { Icon(Icons.Filled.Close, "Use current vehicle position", tint = C.Muted) }
        }
        plan.vias.forEachIndexed { i, s ->
            StopRow("${i + 1}", C.Text2, s.label, s.position.format(5) + if (settings.waypointDwellS > 0) " · dwell ${settings.waypointDwellS.toInt()} s" else "") {
                IconButton(onClick = { c.setPlan { p -> p.copy(vias = p.vias.filterIndexed { j, _ -> j != i }) } }) { Icon(Icons.Filled.Close, "Remove waypoint ${i + 1}", tint = C.Muted) }
            }
        }
        StopRow("B", C.Warn, plan.destination?.label ?: "No destination — search, or long-press the map", plan.destination?.position?.format(5)) {
            if (plan.destination != null) IconButton(onClick = { c.setPlan { it.copy(destination = null) } }) { Icon(Icons.Filled.Close, "Clear destination", tint = C.Muted) }
        }
        Column {
            SectionLabel("Routing profile")
            Segmented(RouteProfile.entries, settings.routeProfile, { it.label }) { p -> app.settings.update { it.copy(routeProfile = p) }; c.setPlan { it } }
        }
        engine.planError?.let { Banner(it) }
        engine.planRoute?.let { r ->
            Column(Modifier.fillMaxWidth().clip(Radius).background(Color(0xFF13212E)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(Fmt.dist(r.length, settings.units), fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    val dur = if (engine.planTimed) r.timedDurationS else r.durationS
                    dur?.let { Text(Fmt.duration(it), fontSize = 24.sp, fontWeight = FontWeight.Bold) }
                }
                val tunnels = r.tunnelRanges().size
                Text(
                    listOfNotNull(
                        "$tunnels tunnel${if (tunnels == 1) "" else "s"}",
                        "${r.maneuvers.size} maneuvers".takeIf { r.maneuvers.isNotEmpty() },
                        "speed limits ✓".takeIf { r.attrs.any { it.speedLimitKmh != null } },
                        "elevation ✓".takeIf { r.elevations.isNotEmpty() },
                        r.source,
                    ).joinToString(" · "),
                    fontSize = 15.sp, color = C.Text2,
                )
                if (r.hasTiming) ToggleRow("Replay with original timing", engine.planTimed, subtitle = "Uses the trace timestamps instead of the speed model") { c.setPlanTimed(it) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                SectionLabel("Speed model")
                Segmented(SpeedMode.entries, settings.speedMode, { when (it) { SpeedMode.CONSTANT -> "Const ${Fmt.speedValue(settings.constantKmh / 3.6, settings.units).toInt()}"; SpeedMode.LIMITS -> "Limits"; SpeedMode.REALISTIC -> "Realistic" } }) { c.setSpeedMode(it) }
            }
            Column(Modifier.weight(1f)) {
                SectionLabel("At destination")
                Segmented(EndBehavior.entries, settings.endBehavior, { it.name.lowercase().replaceFirstChar { ch -> ch.uppercase() } }) { c.setEndBehavior(it) }
            }
        }
        if (settings.speedMode == SpeedMode.CONSTANT) {
            var v by remember(settings.constantKmh) { mutableFloatStateOf(Fmt.fromKmh(settings.constantKmh, settings.units).toFloat()) }
            LabeledSlider("Constant speed", v, 5f..200f, "${v.toInt()} ${Fmt.speedUnit(settings.units)}", color = C.Accent,
                onChange = { v = it }, onDone = { app.settings.update { s -> s.copy(constantKmh = Fmt.toKmh(v.toDouble(), settings.units)) } })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            SecondaryButton(if (engine.planRoute == null) "Calculate" else "Recalculate", Modifier.weight(1f), enabled = plan.destination != null && !engine.planBusy) { c.calculateRoute() }
            SecondaryButton("", icon = Icons.Filled.Save, enabled = engine.planRoute != null) { showSave = true }
            PrimaryButton("Start drive", Modifier.weight(1.3f), icon = Icons.Filled.PlayArrow, enabled = engine.planRoute != null && !engine.planBusy) { c.startDrive() }
        }
        if (engine.planBusy) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp); Text("Working…", color = C.Text2)
        }
        SecondaryButton("Free drive (manual control)", Modifier.fillMaxWidth(), icon = Icons.Filled.SportsEsports, height = 52.dp) { c.startManual() }
    }

    if (showImport) FilePickDialog(
        "Import trace", app.storage.listImports(),
        "Copy GPX, KML, GeoJSON, NMEA or CSV files to\n${app.storage.importDir.absolutePath}\n(adb push <file> <path>) or upload them from the web remote.",
        onDismiss = { showImport = false },
    ) { e -> c.loadTrace(e.name); showImport = false }
    if (showSaved) FilePickDialog("Saved routes", app.storage.listRoutes(), "Save a calculated route with the disk button.", onDismiss = { showSaved = false },
        onDelete = { it.file?.delete() }) { e -> c.loadSavedRoute(e.name); showSaved = false }
    if (showSave) TextInputDialog("Save route", "Name", engine.planRoute?.name?.take(40) ?: "route", onDismiss = { showSave = false }) { name ->
        c.savePlanRoute(name); showSave = false
    }
}

@Composable
fun FilePickDialog(title: String, files: List<FileEntry>, hint: String, onDismiss: () -> Unit, onDelete: ((FileEntry) -> Unit)? = null, onPick: (FileEntry) -> Unit) {
    var list by remember { mutableStateOf(files) }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = C.Panel,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (list.isEmpty()) Text("No files found.", color = C.Text2)
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(list) { f ->
                        Row(Modifier.fillMaxWidth().clickable { onPick(f) }.heightIn(min = 54.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(f.name, Modifier.weight(1f), fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (f.builtIn) Text("built-in", fontSize = 13.sp, color = C.Muted)
                            if (onDelete != null && !f.builtIn) IconButton(onClick = { onDelete(f); list = list - f }) {
                                Icon(androidx.compose.material.icons.Icons.Filled.Delete, "Delete ${f.name}", tint = C.Muted)
                            }
                        }
                    }
                }
                Text(hint, fontSize = 13.sp, color = C.Muted)
            }
        },
    )
}

@Composable
fun TextInputDialog(title: String, label: String, initial: String, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = C.Panel,
        confirmButton = { TextButton(onClick = { if (text.isNotBlank()) onOk(text.trim()) }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        title = { Text(title) },
        text = { Field(text, { text = it }, label, Modifier.fillMaxWidth()) },
    )
}

private val MULTIPLIERS = listOf(0.5, 1.0, 2.0, 5.0, 10.0)

@Composable
private fun DrivePanel(app: PosSimApp, engine: EngineState, settings: Settings) {
    val c = app.controller
    val v = engine.vehicle
    var seeking by remember { mutableStateOf<Float?>(null) }
    var showTeleport by remember { mutableStateOf(false) }
    var showMark by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        engine.route?.name?.takeIf { it.isNotBlank() }?.let { Text(it, fontSize = 16.sp, color = C.Text2, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton("", icon = Icons.Filled.Replay) { c.restartDrive() }
            PrimaryButton(if (v.paused) "Resume" else "Pause", Modifier.weight(1f), icon = if (v.paused) Icons.Filled.PlayArrow else Icons.Filled.Pause) { c.togglePause() }
            SecondaryButton("Stop", icon = Icons.Filled.Stop) { c.stopDrive() }
            SecondaryButton("", icon = Icons.Filled.SkipNext, enabled = v.mode == SimMode.ROUTE) { c.skipManeuver() }
        }
        Column {
            Slider(
                value = seeking ?: v.progress.toFloat(), onValueChange = { seeking = it },
                onValueChangeFinished = { seeking?.let { c.seekFraction(it.toDouble()) }; seeking = null },
                colors = SliderDefaults.colors(thumbColor = C.Text, activeTrackColor = C.Good, inactiveTrackColor = C.Raised),
            )
            Row {
                Text("${Fmt.dist(v.distanceM, settings.units)} / ${Fmt.dist(v.routeLengthM, settings.units)} · ${(v.progress * 100).toInt()} %", fontSize = 15.sp, color = C.Text2, modifier = Modifier.weight(1f))
                val remaining = engine.route?.durationS?.let { it * (1 - v.progress) / engine.multiplier }
                Text("Sim ${com.possim.sim.core.formatClock(v.simTimeS)}" + (remaining?.let { " · ~${Fmt.duration(it)} left" } ?: ""), fontSize = 15.sp, color = C.Text2)
            }
        }
        Column {
            SectionLabel("Time multiplier")
            Segmented(MULTIPLIERS, MULTIPLIERS.minByOrNull { kotlin.math.abs(it - engine.multiplier) }, { "×" + Fmt.mult(it) }) { c.setMultiplier(it) }
        }
        Column {
            val override = engine.speedOverrideKmh
            ToggleRow("Speed override", override != null, subtitle = if (override == null) "Following ${settings.speedMode.name.lowercase()} model" else null) { on ->
                c.setSpeedOverride(if (on) (v.speedMps * 3.6).coerceAtLeast(30.0) else null)
            }
            if (override != null) {
                var sv by remember(override) { mutableFloatStateOf(Fmt.fromKmh(override, settings.units).toFloat()) }
                LabeledSlider("Target", sv, 0f..200f, "${sv.toInt()} ${Fmt.speedUnit(settings.units)}", color = C.Accent,
                    onChange = { sv = it }, onDone = { c.setSpeedOverride(Fmt.toKmh(sv.toDouble(), settings.units)) })
            }
        }
        SectionLabel("Test actions (applied live)")
        val actions: List<Triple<String, Boolean, () -> Unit>> = listOf(
            Triple("Deviate at next turn", false) { c.deviate() },
            Triple("U-turn / wrong way", false) { c.wrongWay(300.0) },
            Triple("Stop 20 s (traffic)", false) { c.stopFor(20.0) },
            Triple("Tunnel: no fix 20 s", true) { c.tunnel(20.0) },
            Triple("Jump +500 m", true) { c.jump(500.0) },
            Triple("Drift 30 m off road", true) { c.drift(30.0) },
            Triple("Teleport…", false) { showTeleport = true },
            Triple("Mark event in log", false) { showMark = true },
            Triple(if (engine.recording != null) "Stop recording" else "Record trace", false) {
                if (engine.recording != null) c.stopRecording() else c.startRecording(engine.route?.name ?: "drive")
            },
        )
        actions.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { (label, warn, act) -> SecondaryButton(label, Modifier.weight(1f), warn = warn, height = 56.dp, onClick = act) }
            }
        }
        Text("Tip: long-press the map to reroute via a point or teleport.", fontSize = 13.sp, color = C.Muted)
    }
    if (showTeleport) TextInputDialog("Teleport", "lat, lon", v.position.format(6), onDismiss = { showTeleport = false }) { t ->
        com.possim.sim.core.Geo.parseCoordinates(t)?.let { c.setPosition(it) }
        showTeleport = false
    }
    if (showMark) TextInputDialog("Mark event", "Text", "marker", onDismiss = { showMark = false }) { t -> c.mark(t); showMark = false }
}

@Composable
private fun ManualPanel(app: PosSimApp, engine: EngineState, settings: Settings) {
    val c = app.controller
    val v = engine.vehicle
    var target by remember { mutableFloatStateOf((v.speedMps * 3.6).toFloat()) }
    var steer by remember { mutableFloatStateOf(0f) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Free drive", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        Text("${Fmt.speed(v.speedMps, settings.units)} · heading ${Fmt.bearing(v.bearingDeg)}", fontSize = 24.sp, fontWeight = FontWeight.Bold)
        LabeledSlider("Target speed", Fmt.fromKmh(target.toDouble(), settings.units).toFloat(), 0f..200f,
            "${Fmt.fromKmh(target.toDouble(), settings.units).toInt()} ${Fmt.speedUnit(settings.units)}", color = C.Accent,
            onChange = { target = Fmt.toKmh(it.toDouble(), settings.units).toFloat() }, onDone = { c.manualControl(targetKmh = target.toDouble()) })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(-10, +10).forEach { d ->
                SecondaryButton(if (d < 0) "−10" else "+10", Modifier.weight(1f)) {
                    target = (target + d).coerceIn(0f, 200f); c.manualControl(targetKmh = target.toDouble())
                }
            }
            SecondaryButton("Brake", Modifier.weight(1f), warn = true) { target = 0f; c.manualControl(targetKmh = 0.0) }
        }
        SectionLabel("Steering (turn rate)")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton("Left", Modifier.weight(1f), icon = Icons.AutoMirrored.Filled.ArrowBack) { steer = (steer - 5f).coerceIn(-30f, 30f); c.manualControl(steerDps = steer.toDouble()) }
            SecondaryButton("Straight", Modifier.weight(1f), icon = Icons.Filled.Straight) { steer = 0f; c.manualControl(steerDps = 0.0) }
            SecondaryButton("Right", Modifier.weight(1f), icon = Icons.AutoMirrored.Filled.ArrowForward) { steer = (steer + 5f).coerceIn(-30f, 30f); c.manualControl(steerDps = steer.toDouble()) }
        }
        Text("Turn rate ${steer.toInt()} °/s", color = C.Text2)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton("Tunnel 20 s", Modifier.weight(1f), warn = true) { c.tunnel(20.0) }
            SecondaryButton("Spike", Modifier.weight(1f), warn = true) { c.spike(50.0) }
            SecondaryButton("Stop driving", Modifier.weight(1f), icon = Icons.Filled.Stop) { c.stopDrive() }
        }
        Box(Modifier.height(4.dp))
    }
}
