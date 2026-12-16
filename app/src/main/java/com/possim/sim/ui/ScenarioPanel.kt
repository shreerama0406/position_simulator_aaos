package com.possim.sim.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.possim.sim.PosSimApp
import com.possim.sim.core.ActionType
import com.possim.sim.core.Scenario
import com.possim.sim.core.ScenarioAction
import com.possim.sim.core.ScenarioStep
import com.possim.sim.core.Trigger
import com.possim.sim.core.TriggerType
import com.possim.sim.engine.EngineState

@Composable
fun ScenarioPanel(app: PosSimApp, engine: EngineState) {
    val c = app.controller
    var files by remember { mutableStateOf(app.storage.listScenarios()) }
    var selected by remember { mutableStateOf(files.firstOrNull()) }
    var scenario by remember(selected) {
        mutableStateOf(selected?.let { runCatching { app.storage.loadScenario(it) }.getOrNull() } ?: Scenario("New scenario"))
    }
    var dirty by remember(selected) { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Int?>(null) }
    var menu by remember { mutableStateOf(false) }
    var repeats by remember { mutableIntStateOf(0) }
    var showSaveAs by remember { mutableStateOf(false) }
    val loadError by remember(selected) { mutableStateOf(selected?.let { e -> runCatching { app.storage.loadScenario(e) }.exceptionOrNull()?.message }) }
    val running = engine.scenarioName != null

    fun update(s: Scenario) { scenario = s; dirty = true }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (running) {
            Banner("Running “${engine.scenarioName}” · step ${engine.scenarioStep}/${engine.scenarioTotal}" + (engine.scenarioNext?.let { "\nNext: $it" } ?: ""), warn = false,
                action = "Stop") { c.stopScenario() }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                SecondaryButton(scenario.name + if (dirty) " •" else "", Modifier.fillMaxWidth(), height = 56.dp) { menu = true }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    files.forEach { f ->
                        DropdownMenuItem(text = { Text(runCatching { app.storage.loadScenario(f).name }.getOrDefault(f.displayName) + if (f.builtIn) "  (built-in)" else "") }, onClick = { selected = f; menu = false })
                    }
                    DropdownMenuItem(text = { Text("+ New scenario") }, onClick = {
                        selected = null; scenario = Scenario("New scenario"); dirty = true; menu = false
                    })
                }
            }
            Text("${scenario.steps.size} steps", color = C.Muted, fontSize = 15.sp)
        }
        loadError?.let { Banner("Could not load: $it") }
        if (scenario.description.isNotBlank()) Text(scenario.description, fontSize = 15.sp, color = C.Text2)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            scenario.steps.forEachIndexed { i, st ->
                val active = running && engine.scenarioName == scenario.name && engine.scenarioStep == i
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 50.dp).clip(Radius).background(if (active) C.AccentBg else C.Field).clickable { editing = i }
                        .padding(start = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(st.trigger.describe(), Modifier.width(96.dp), color = C.AccentText, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text(st.action.describe(), Modifier.weight(1f), fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    IconButton(onClick = { if (i > 0) update(scenario.copy(steps = scenario.steps.toMutableList().apply { add(i - 1, removeAt(i)) })) }, enabled = i > 0) {
                        Icon(Icons.Filled.ArrowUpward, "Move step up", tint = C.Muted)
                    }
                    IconButton(onClick = { if (i < scenario.steps.size - 1) update(scenario.copy(steps = scenario.steps.toMutableList().apply { add(i + 1, removeAt(i)) })) }, enabled = i < scenario.steps.size - 1) {
                        Icon(Icons.Filled.ArrowDownward, "Move step down", tint = C.Muted)
                    }
                    IconButton(onClick = { update(scenario.copy(steps = scenario.steps.filterIndexed { j, _ -> j != i })) }) {
                        Icon(Icons.Filled.Delete, "Delete step", tint = C.Muted)
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton("Add step", Modifier.weight(1f), icon = Icons.Filled.Add, height = 52.dp) { editing = -1 }
            SecondaryButton("Save", Modifier.weight(1f), icon = Icons.Filled.Save, height = 52.dp) { showSaveAs = true }
            SecondaryButton("Delete", Modifier.weight(1f), icon = Icons.Filled.Delete, height = 52.dp, enabled = selected?.builtIn == false) {
                selected?.let { app.storage.deleteScenario(it) }
                files = app.storage.listScenarios(); selected = files.firstOrNull()
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (running) PrimaryButton("Stop scenario", Modifier.weight(1f), icon = Icons.Filled.Stop) { c.stopScenario() }
            else PrimaryButton("Run scenario", Modifier.weight(1f), icon = Icons.Filled.PlayArrow, enabled = scenario.steps.isNotEmpty()) { c.runScenario(scenario, repeats) }
            SecondaryButton("Repeat ×${repeats + 1}") { repeats = (repeats + 1) % 10 }
        }
        Text(
            "Scenario files (JSON) live in ${app.storage.scenariosDir.absolutePath}. Copy them with adb, or upload from the web remote.",
            fontSize = 13.sp, color = C.Muted,
        )
    }

    editing?.let { idx ->
        StepEditor(
            initial = if (idx >= 0) scenario.steps[idx] else ScenarioStep(Trigger(TriggerType.AFTER_PREVIOUS, 5.0), ScenarioAction(ActionType.MARK, mapOf("text" to "marker"))),
            onDismiss = { editing = null },
        ) { step ->
            val list = scenario.steps.toMutableList()
            if (idx >= 0) list[idx] = step else list.add(step)
            update(scenario.copy(steps = list))
            editing = null
        }
    }
    if (showSaveAs) TextInputDialog("Save scenario", "Name", scenario.name, onDismiss = { showSaveAs = false }) { name ->
        val s = scenario.copy(name = name)
        app.storage.saveScenario(s)
        files = app.storage.listScenarios()
        selected = files.firstOrNull { it.displayName == com.possim.sim.data.Storage.safeName(name) && !it.builtIn }
        scenario = s
        dirty = false
        showSaveAs = false
    }
}

@Composable
private fun StepEditor(initial: ScenarioStep, onDismiss: () -> Unit, onSave: (ScenarioStep) -> Unit) {
    var trigger by remember { mutableStateOf(initial.trigger.type) }
    var triggerValue by remember { mutableStateOf(com.possim.sim.core.fmt(initial.trigger.value)) }
    var action by remember { mutableStateOf(initial.action.type) }
    val params = remember { mutableStateOf(initial.action.params) }
    var tMenu by remember { mutableStateOf(false) }
    var aMenu by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss, containerColor = C.Panel,
        title = { Text("Scenario step") },
        confirmButton = {
            TextButton(onClick = {
                val v = triggerValue.replace(',', '.').toDoubleOrNull() ?: 0.0
                onSave(ScenarioStep(Trigger(trigger, v), ScenarioAction(action, params.value.filterKeys { it in action.params })))
            }) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
                SectionLabel("Trigger")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        SecondaryButton(trigger.label, Modifier.fillMaxWidth(), icon = Icons.Filled.Edit, height = 52.dp) { tMenu = true }
                        DropdownMenu(tMenu, { tMenu = false }) {
                            TriggerType.entries.forEach { t -> DropdownMenuItem(text = { Text(t.label) }, onClick = { trigger = t; tMenu = false }) }
                        }
                    }
                    if (trigger.unit.isNotEmpty()) Field(triggerValue, { triggerValue = it }, "Value (${trigger.unit})", Modifier.width(150.dp), numeric = true)
                }
                SectionLabel("Action")
                Column {
                    SecondaryButton(action.label, Modifier.fillMaxWidth(), icon = Icons.Filled.Edit, height = 52.dp) { aMenu = true }
                    DropdownMenu(aMenu, { aMenu = false }) {
                        ActionType.entries.forEach { a -> DropdownMenuItem(text = { Text(a.label) }, onClick = { action = a; aMenu = false }) }
                    }
                }
                action.params.forEach { key ->
                    Field(params.value[key] ?: "", { params.value = params.value + (key to it) }, paramLabel(key), Modifier.fillMaxWidth())
                }
                if (action == ActionType.START_ROUTE) Text("Give destLat/destLon (routed online), or routeFile (saved route) or traceFile (file in import/).", fontSize = 13.sp, color = C.Muted)
                if (action == ActionType.DEGRADE) Text("Preset: Open sky, Urban canyon, Bad antenna or Off. Optional duration reverts afterwards.", fontSize = 13.sp, color = C.Muted)
            }
        },
    )
}

private fun paramLabel(k: String) = when (k) {
    "lat" -> "Latitude"; "lon" -> "Longitude"; "heading" -> "Heading ° (optional)"; "speedKmh" -> "Speed km/h (optional)"
    "altitude" -> "Altitude m (optional)"; "destLat" -> "Destination latitude"; "destLon" -> "Destination longitude"
    "viaLat" -> "Via latitude (optional)"; "viaLon" -> "Via longitude (optional)"; "routeFile" -> "Saved route name (optional)"
    "traceFile" -> "Trace file in import/ (optional)"; "timed" -> "Use trace timing (true/false)"; "mode" -> "CONSTANT / LIMITS / REALISTIC"
    "kmh" -> "km/h"; "value" -> "Multiplier"; "seconds" -> "Seconds"; "preset" -> "Preset name"; "durationS" -> "Duration s"
    "meters" -> "Meters"; "text" -> "Text"
    else -> k
}

