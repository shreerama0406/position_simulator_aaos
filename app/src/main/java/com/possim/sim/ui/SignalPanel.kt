package com.possim.sim.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.possim.sim.PosSimApp
import com.possim.sim.core.DegradeConfig
import com.possim.sim.core.OutageMode
import com.possim.sim.data.Settings
import com.possim.sim.engine.EngineState
import java.util.Locale

@Composable
fun SignalPanel(app: PosSimApp, engine: EngineState, settings: Settings) {
    val c = app.controller
    val d = settings.degrade
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ToggleRow("GNSS degradation", d.enabled, subtitle = "Noise, bias drift, accuracy, jitter and dropouts") { on -> c.setDegrade { it.copy(enabled = on) } }
        Column {
            SectionLabel("Preset")
            val presets = DegradeConfig.PRESETS.map { it.preset } + "Custom"
            Segmented(presets, if (d.enabled) (presets.firstOrNull { it == d.preset } ?: "Custom") else null, { it }) { name ->
                if (name == "Custom") c.setDegrade { it.copy(enabled = true, preset = "Custom") } else c.applyPreset(name)
            }
        }
        DegradeSlider("Position noise σ", d.noiseSigmaM, 0.0..20.0, "m", d.enabled) { v -> c.setDegrade { it.copy(noiseSigmaM = v, preset = "Custom") } }
        DegradeSlider("Bias drift", d.biasDriftMps, 0.0..3.0, "m/s", d.enabled, 2) { v -> c.setDegrade { it.copy(biasDriftMps = v, preset = "Custom") } }
        DegradeSlider("Reported accuracy", d.reportedAccuracyM, 1.0..50.0, "m", d.enabled) { v -> c.setDegrade { it.copy(reportedAccuracyM = v, preset = "Custom") } }
        DegradeSlider("Update jitter", d.jitterMs, 0.0..500.0, "ms", d.enabled, 0) { v -> c.setDegrade { it.copy(jitterMs = v, preset = "Custom") } }
        DegradeSlider("Fix dropout", d.dropoutPct, 0.0..50.0, "%", d.enabled, 0) { v -> c.setDegrade { it.copy(dropoutPct = v, preset = "Custom") } }
        Column {
            SectionLabel("In tunnels / outages")
            Segmented(OutageMode.entries, d.outageMode, {
                when (it) { OutageMode.STOP_SENDING -> "Stop sending"; OutageMode.FREEZE -> "Freeze last fix"; OutageMode.DEAD_RECKON -> "Dead-reckon" }
            }) { m -> c.setDegrade { it.copy(outageMode = m) } }
        }
        ToggleRow("Automatic outage in tunnels", d.autoTunnelOutage, subtitle = "Uses tunnel flags from the routing data") { on -> c.setDegrade { it.copy(autoTunnelOutage = on) } }
        SectionLabel("One-shot faults")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton("Spike 50 m", Modifier.weight(1f), warn = true, height = 54.dp) { c.spike(50.0) }
            SecondaryButton("Stale time", Modifier.weight(1f), warn = true, height = 54.dp) { c.staleTime() }
            SecondaryButton("Bearing flip", Modifier.weight(1f), warn = true, height = 54.dp) { c.bearingFlip() }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton("Outage 10 s", Modifier.weight(1f), warn = true, height = 54.dp) { c.tunnel(10.0) }
            SecondaryButton("Invalid fix", Modifier.weight(1f), warn = true, height = 54.dp) { c.invalidFix() }
            SecondaryButton("Jump 500 m", Modifier.weight(1f), warn = true, height = 54.dp) { c.jump(500.0) }
        }
    }
}

@Composable
private fun DegradeSlider(title: String, value: Double, range: ClosedFloatingPointRange<Double>, unit: String, enabled: Boolean, decimals: Int = 1, onDone: (Double) -> Unit) {
    var v by remember(value) { mutableFloatStateOf(value.toFloat()) }
    LabeledSlider(
        title, v, range.start.toFloat()..range.endInclusive.toFloat(), "${String.format(Locale.US, "%.${decimals}f", v)} $unit",
        enabled = enabled, onChange = { v = it }, onDone = { onDone(v.toDouble()) },
    )
}

/** Live view of exactly what is handed to LocationManager (truth vs. sent) plus the extras bundle. */
@Composable
fun InspectorPane(engine: EngineState, settings: Settings, modifier: Modifier) {
    val v = engine.vehicle
    val f = engine.lastFix
    fun n(x: Double, d: Int = 6) = String.format(Locale.US, "%.${d}f", x)
    Column(modifier.background(C.Bg).verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1.3f).clip(Radius).background(C.Panel).padding(16.dp)) {
                Text("Live fix · android.location.Location", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp)) {
                    Text("Field", Modifier.weight(1.1f), color = C.Muted, fontSize = 14.sp)
                    Text("Truth (sim)", Modifier.weight(1f), color = C.Muted, fontSize = 14.sp)
                    Text("Sent", Modifier.weight(1f), color = C.Muted, fontSize = 14.sp)
                }
                HorizontalDivider(color = C.Line)
                val providers = engine.outputs.filter { it.ok }.joinToString(", ") { it.name }.ifEmpty { "—" }
                InspectorRow("provider", "—", providers)
                InspectorRow("latitude", n(v.position.lat), f?.let { n(it.position.lat) } ?: "no fix")
                InspectorRow("longitude", n(v.position.lon), f?.let { n(it.position.lon) } ?: "no fix")
                InspectorRow("altitude", "${n(v.altitudeM, 1)} m", f?.let { "${n(it.altitudeM, 1)} m" } ?: "—")
                InspectorRow("speed", "${n(v.speedMps, 2)} m/s", f?.let { "${n(it.speedMps, 2)} m/s" } ?: "—")
                InspectorRow("bearing", "${n(v.bearingDeg, 1)}°", f?.let { "${n(it.bearingDeg, 1)}°" } ?: "—")
                InspectorRow("accuracy (h)", f?.let { "err ${n(com.possim.sim.core.Geo.distance(v.position, it.position), 1)} m" } ?: "—", f?.let { "${n(it.horizontalAccuracyM, 1)} m" } ?: "—")
                InspectorRow("vert / speed / bearing acc.", "—", f?.let { "${n(it.verticalAccuracyM, 1)} m · ${n(it.speedAccuracyMps, 1)} m/s · ${n(it.bearingAccuracyDeg, 1)}°" } ?: "—")
                InspectorRow("time offset", "—", f?.let { if (it.timeOffsetMs > 0) "−${it.timeOffsetMs} ms (stale)" else "now" } ?: "—")
                InspectorRow("GNSS state", "—", engine.gnssState.name)
                InspectorRow("isMock (set by Android)", "—", "true")
            }
            Column(Modifier.weight(1f).clip(Radius).background(C.Panel).padding(16.dp)) {
                Text("Extras bundle" + if (settings.extrasEnabled) "" else " (disabled)", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp)) {
                    Text("Key", Modifier.weight(1.2f), color = C.Muted, fontSize = 14.sp)
                    Text("Value", Modifier.weight(1f), color = C.Muted, fontSize = 14.sp)
                }
                HorizontalDivider(color = C.Line)
                engine.extras.forEach { (k, value) ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Text(k, Modifier.weight(1.2f), fontSize = 14.sp, color = C.Text2)
                        Text(value, Modifier.weight(1f), fontSize = 13.sp, fontFamily = FontFamily.Monospace, maxLines = 1)
                    }
                }
                if (engine.extras.isEmpty()) Text("Start streaming to see values.", color = C.Muted, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
            }
        }
        Text(
            "Not reachable by an unsigned app: GnssStatus / satellite list, NMEA listener, GnssMeasurements, VHAL vehicle speed / gear / ignition and IMU sensors. " +
                "Apps reading those see the real (idle) hardware. The extras keys and the optional vehicle-state broadcast " +
                "(com.possim.sim.VEHICLE_STATE, Settings › Remote) carry this data to test builds that opt in.",
            fontSize = 14.sp, color = C.Text2, lineHeight = 20.sp,
            modifier = Modifier.fillMaxWidth().clip(Radius).border(1.dp, C.Line, Radius).padding(14.dp),
        )
    }
}

@Composable
private fun InspectorRow(field: String, truth: String, sent: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.Top) {
        Text(field, Modifier.weight(1.1f), fontSize = 15.sp, color = C.Text2)
        Text(truth, Modifier.weight(1f), fontSize = 14.sp, fontFamily = FontFamily.Monospace)
        Text(sent, Modifier.weight(1f), fontSize = 14.sp, fontFamily = FontFamily.Monospace)
    }
}
