package com.possim.sim.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings as AndroidSettings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.possim.sim.BuildConfig
import com.possim.sim.PosSimApp
import com.possim.sim.core.LatLon
import com.possim.sim.data.ElevationType
import com.possim.sim.data.GeocoderType
import com.possim.sim.data.RouterType
import com.possim.sim.data.Settings
import com.possim.sim.data.SettingsRepository
import com.possim.sim.data.TileSource
import com.possim.sim.data.Units
import com.possim.sim.engine.EngineState
import com.possim.sim.net.RouteProfile
import com.possim.sim.remote.RemoteServer
import com.possim.sim.service.SimService
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

enum class SettingsSection(val label: String) {
    OUTPUTS("Outputs & permissions"),
    BACKGROUND("Background & controls"),
    REMOTE("Remote control & API"),
    SERVICES("Map & routing services"),
    SIMULATION("Simulation defaults"),
    UNITS("Units"),
    LOGGING("Logging & files"),
    ABOUT("About"),
}

@Composable
fun SettingsScreen(app: PosSimApp, ui: UiModel, engine: EngineState, settings: Settings, onBack: () -> Unit) {
    Row(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        Column(Modifier.width(300.dp).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SecondaryButton("← Back to simulator", Modifier.fillMaxWidth(), height = 52.dp, onClick = onBack)
            SettingsSection.entries.forEach { s ->
                val on = s == ui.settingsSection
                Surface(
                    onClick = { ui.settingsSection = s }, shape = Radius, color = if (on) C.AccentBg else C.Bg,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
                ) {
                    Row(Modifier.padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(s.label, fontSize = 18.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, color = if (on) C.Text else C.Text2)
                    }
                }
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(ui.settingsSection.label, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            when (ui.settingsSection) {
                SettingsSection.OUTPUTS -> OutputsSection(app, engine, settings)
                SettingsSection.BACKGROUND -> BackgroundSection(app, settings)
                SettingsSection.REMOTE -> RemoteSection(app, settings)
                SettingsSection.SERVICES -> ServicesSection(app, settings)
                SettingsSection.SIMULATION -> SimulationSection(app, settings)
                SettingsSection.UNITS -> Column {
                    SectionLabel("Display units")
                    Segmented(Units.entries, settings.units, { if (it == Units.METRIC) "Metric (km/h, km)" else "Imperial (mph, mi)" }) { u -> app.settings.update { it.copy(units = u) } }
                }
                SettingsSection.LOGGING -> LoggingSection(app, settings)
                SettingsSection.ABOUT -> AboutSection(app)
            }
        }
    }
}

private fun copy(context: Context, text: String) {
    val cm = context.getSystemService(ClipboardManager::class.java)
    cm.setPrimaryClip(ClipData.newPlainText("PosSim", text))
    Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
}

private fun launch(context: Context, intent: Intent, fallback: String) {
    try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, fallback, Toast.LENGTH_LONG).show()
    } catch (e: SecurityException) {
        Toast.makeText(context, fallback, Toast.LENGTH_LONG).show()
    }
}

@Composable
private fun CommandBox(cmd: String) {
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth().clip(Radius).background(C.Bg).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(cmd, Modifier.weight(1f).padding(vertical = 8.dp), fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = C.Text2)
        IconButton(onClick = { copy(context, cmd) }) { Icon(Icons.Filled.ContentCopy, "Copy command", tint = C.Muted) }
    }
}

@Composable
private fun CheckRow(title: String, ok: Boolean, detail: String? = null, action: String? = null, onAction: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(if (ok) Icons.Filled.CheckCircle else Icons.Filled.Warning, null, tint = if (ok) C.Good else C.Warn, modifier = Modifier.size(24.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 17.sp)
            if (detail != null) Text(detail, fontSize = 14.sp, color = C.Muted)
        }
        if (!ok && action != null && onAction != null) ChipButton(action, onClick = onAction)
    }
}

@Composable
private fun OutputsSection(app: PosSimApp, engine: EngineState, settings: Settings) {
    val context = LocalContext.current
    val pkg = context.packageName
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(2000); tick++ } }
    val pm = context.getSystemService(PowerManager::class.java)
    val batteryOk = remember(tick) { pm.isIgnoringBatteryOptimizations(pkg) }
    val notifOk = remember(tick) { Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED }
    val user = (Process.myUid() / 100000)

    Card {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Setup checks", fontSize = 19.sp, fontWeight = FontWeight.Bold)
            CheckRow(
                "Selected as mock-location app", engine.mockAllowed,
                if (engine.mockAllowed) null else "Developer options › Select mock location app › PosSim, or run the adb command below",
                "Developer options",
            ) { launch(context, Intent(AndroidSettings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS), "Developer options are hidden on this build — use the adb command") }
            if (!engine.mockAllowed) CommandBox("adb shell appops set --user $user $pkg android:mock_location allow")
            val locOn = remember(tick) { app.controller.isLocationEnabled() }
            CheckRow("System location switch on", locOn, if (locOn) null else "Apps receive no location (mock or real) while location is off", "Location settings") {
                launch(context, Intent(AndroidSettings.ACTION_LOCATION_SOURCE_SETTINGS), "Not available — run: adb shell cmd location set-location-enabled true")
            }
            if (!locOn) CommandBox("adb shell cmd location set-location-enabled true")
            CheckRow("Notifications allowed", notifOk, "Needed for the status notification and its controls", "Open settings") {
                launch(context, Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(AndroidSettings.EXTRA_APP_PACKAGE, pkg), "Not available on this build")
            }
            CheckRow("Foreground service running", SimService.running, if (SimService.running) "Keeps simulating while the navigation app is in front" else "Starts automatically when streaming, driving or remote control is active")
            CheckRow("Battery / app-standby exemption", batteryOk, "Prevents the system from pausing PosSim in the background", "Request") {
                @Suppress("BatteryLife")
                launch(context, Intent(AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$pkg")), "Not available — run: adb shell dumpsys deviceidle whitelist +$pkg")
            }
            if (!batteryOk) CommandBox("adb shell dumpsys deviceidle whitelist +$pkg")
            CheckRow("Installed for current user", true, "Android user ${user} (headless-system-user builds use user 10+)")
            engine.outputs.filter { !it.ok }.forEach { CheckRow("Provider “${it.name}”", false, it.error) }
        }
    }
    Card {
        Column {
            Text("Mock location outputs", fontSize = 19.sp, fontWeight = FontWeight.Bold)
            ToggleRow("“gps” test provider", settings.providerGps) { v -> app.settings.update { it.copy(providerGps = v) } }
            ToggleRow("“fused” test provider", settings.providerFused) { v -> app.settings.update { it.copy(providerFused = v) } }
            ToggleRow("“network” test provider (coarse copy)", settings.providerNetwork) { v -> app.settings.update { it.copy(providerNetwork = v) } }
            ToggleRow("Attach extras bundle (possim.* keys)", settings.extrasEnabled, "Acceleration, yaw rate, curvature, speed limit, road class, tunnel, route offset…") { v -> app.settings.update { it.copy(extrasEnabled = v) } }
            ToggleRow("Keep streaming the last position when idle", settings.keepStreamingIdle, "After a drive ends or is stopped") { v -> app.settings.update { it.copy(keepStreamingIdle = v) } }
            ToggleRow("Restore real GPS when stopped", settings.restoreRealOnStop, "Removes the test providers when nothing is simulated") { v -> app.settings.update { it.copy(restoreRealOnStop = v) } }
            IntervalStepper(settings.intervalS) { app.controller.setInterval(it) }
        }
    }
}

@Composable
private fun BackgroundSection(app: PosSimApp, settings: Settings) {
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(2000); tick++ } }
    val overlayOk = remember(tick) { AndroidSettings.canDrawOverlays(context) }
    Card {
        Column {
            ToggleRow("Floating mini controller", settings.overlayEnabled && overlayOk, "Drawn over the navigation app. Needs “Display over other apps”.", enabled = overlayOk) { v ->
                app.settings.update { it.copy(overlayEnabled = v) }
                if (v) SimService.start(context)
            }
            if (!overlayOk) {
                CheckRow("Display over other apps", false, "Many AAOS builds hide this setting — use the adb command, or control PosSim from the notification or the web remote.", "Open setting") {
                    launch(context, Intent(AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")), "Blocked on this build — use the adb command")
                }
                CommandBox("adb shell appops set --user ${(Process.myUid() / 100000)} ${context.packageName} SYSTEM_ALERT_WINDOW allow")
            }
            HorizontalDivider(color = C.Line, modifier = Modifier.padding(vertical = 6.dp))
            ToggleRow("Notification controls", true, "Pause · resume · stop · tunnel are always available in the notification", enabled = false) {}
            ToggleRow("Resume last session after reboot / user switch", settings.autoResume, "Restores the last position and keeps streaming") { v -> app.settings.update { it.copy(autoResume = v) } }
        }
    }
}

@Composable
private fun RemoteSection(app: PosSimApp, settings: Settings) {
    val context = LocalContext.current
    val pkg = context.packageName
    val ips = remember(settings.remoteEnabled) { RemoteServer.localAddresses() }
    var vbPkg by remember { mutableStateOf(settings.vehicleBroadcastPackage) }
    Card {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Web remote + REST API", fontSize = 19.sp, fontWeight = FontWeight.Bold)
            ToggleRow("Enable on port ${settings.remotePort}", settings.remoteEnabled, "Control PosSim from a phone or laptop on the same network, or from CI scripts") { v ->
                app.settings.update { it.copy(remoteEnabled = v) }
                if (v) SimService.start(context)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Token: ${settings.remoteToken}", fontSize = 17.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                ChipButton("New token") { app.settings.update { it.copy(remoteToken = SettingsRepository.newToken()) } }
            }
            if (settings.remoteEnabled) {
                if (ips.isEmpty()) Text("No network address found. With USB: adb forward tcp:${settings.remotePort} tcp:${settings.remotePort} and open http://localhost:${settings.remotePort}", color = C.WarnText, fontSize = 14.sp)
                ips.forEach { CommandBox("http://$it:${settings.remotePort}/?t=${settings.remoteToken}") }
                CommandBox("adb forward tcp:${settings.remotePort} tcp:${settings.remotePort}")
                CommandBox("curl -X POST 'http://localhost:${settings.remotePort}/api/cmd/setPosition?t=${settings.remoteToken}&lat=48.137&lon=11.575'")
            }
        }
    }
    Card {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("ADB commands", fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Text("Always available; only the adb shell (or system) may send them.", fontSize = 14.sp, color = C.Muted)
            CommandBox("adb shell am broadcast -a com.possim.sim.COMMAND -p $pkg --es cmd setPosition --ed lat 48.137 --ed lon 11.575")
            CommandBox("adb shell am broadcast -a com.possim.sim.COMMAND -p $pkg --es cmd route --ed destLat 48.2188 --ed destLon 11.6247 --ez start true")
            CommandBox("adb shell am broadcast -a com.possim.sim.COMMAND -p $pkg --es cmd help")
            CommandBox("adb shell am start-foreground-service -n $pkg/com.possim.sim.service.SimService -a com.possim.sim.COMMAND --es cmd stream --ez on true")
        }
    }
    Card {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Vehicle-state side channel", fontSize = 19.sp, fontWeight = FontWeight.Bold)
            ToggleRow("Broadcast com.possim.sim.VEHICLE_STATE every tick", settings.vehicleBroadcast,
                "speedMps, accelMps2, yawRateDps, headingDeg, gear, speedLimitKmh, roadClass, inTunnel, routeOffsetM… for test builds that register a receiver") { v ->
                app.settings.update { it.copy(vehicleBroadcast = v) }
            }
            Field(vbPkg, { vbPkg = it; app.settings.update { s -> s.copy(vehicleBroadcastPackage = it.trim()) } }, "Target package (optional, recommended)", Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun <T> RadioGroup(options: List<T>, selected: T, label: (T) -> String, tag: (T) -> String? = { null }, onSelect: (T) -> Unit) {
    Column {
        options.forEach { o ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 52.dp).selectable(o == selected, role = Role.RadioButton) { onSelect(o) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(o == selected, null, colors = RadioButtonDefaults.colors(selectedColor = C.Accent))
                Text(label(o), Modifier.weight(1f).padding(start = 8.dp), fontSize = 17.sp)
                tag(o)?.let { t ->
                    Text(t, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = if (t == "no key") C.GoodText else C.WarnText,
                        modifier = Modifier.clip(Radius).background(if (t == "no key") C.GoodBg else C.WarnBg).padding(horizontal = 8.dp, vertical = 3.dp))
                }
            }
        }
    }
}

@Composable
private fun ServicesSection(app: PosSimApp, settings: Settings) {
    val scope = rememberCoroutineScope()
    var testResult by remember { mutableStateOf<String?>(null) }
    var customStyle by remember { mutableStateOf(settings.customStyleUrl) }
    var photon by remember { mutableStateOf(settings.photonUrl) }
    var nominatim by remember { mutableStateOf(settings.nominatimUrl) }
    var valhalla by remember { mutableStateOf(settings.valhallaUrl) }
    var osrm by remember { mutableStateOf(settings.osrmUrl) }
    var contact by remember { mutableStateOf(settings.userAgentContact) }

    Banner("All default services are free and need no API key. Their fair-use policies apply: PosSim identifies itself, rate-limits and caches. For heavy team or CI use, self-host the same services and enter their URLs here.", warn = false)
    Card {
        Column {
            Text("Map tiles", fontSize = 19.sp, fontWeight = FontWeight.Bold)
            RadioGroup(TileSource.entries, settings.tileSource, { it.label }, { if (it == TileSource.OSM_RASTER) "light use only" else if (it == TileSource.CUSTOM) null else "no key" }) { v ->
                app.settings.update { it.copy(tileSource = v) }
            }
            if (settings.tileSource == TileSource.CUSTOM) {
                Field(customStyle, { customStyle = it }, "Style URL (https://…/style.json, file:///…/style.json, or inline JSON)", Modifier.fillMaxWidth(),
                    onIme = { app.settings.update { s -> s.copy(customStyleUrl = customStyle) } })
                ChipButton("Apply style") { app.settings.update { s -> s.copy(customStyleUrl = customStyle.trim()) } }
                Text("Offline: put a style.json referencing pmtiles:// or mbtiles:// sources on the device and use its file:// URL.", fontSize = 13.sp, color = C.Muted)
            }
            Text("Attribution (© OpenStreetMap contributors) is always shown on the map.", fontSize = 13.sp, color = C.Muted)
        }
    }
    Card {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Search & reverse geocoding", fontSize = 19.sp, fontWeight = FontWeight.Bold)
            RadioGroup(GeocoderType.entries, settings.geocoder, { it.label }, { "no key" }) { v -> app.settings.update { it.copy(geocoder = v) } }
            Field(photon, { photon = it; app.settings.update { s -> s.copy(photonUrl = it.trim().ifEmpty { Settings.DEFAULT_PHOTON }) } }, "Photon base URL", Modifier.fillMaxWidth())
            Field(nominatim, { nominatim = it; app.settings.update { s -> s.copy(nominatimUrl = it.trim().ifEmpty { Settings.DEFAULT_NOMINATIM }) } }, "Nominatim base URL", Modifier.fillMaxWidth())
            ToggleRow("Bias results around the vehicle position", settings.biasSearchNearVehicle) { v -> app.settings.update { it.copy(biasSearchNearVehicle = v) } }
        }
    }
    Card {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Routing", fontSize = 19.sp, fontWeight = FontWeight.Bold)
            RadioGroup(RouterType.entries, settings.router, { it.label }, { if (it == RouterType.OSRM) "demo use" else "no key" }) { v -> app.settings.update { it.copy(router = v) } }
            Field(valhalla, { valhalla = it; app.settings.update { s -> s.copy(valhallaUrl = it.trim().ifEmpty { Settings.DEFAULT_VALHALLA }) } }, "Valhalla base URL", Modifier.fillMaxWidth())
            Field(osrm, { osrm = it; app.settings.update { s -> s.copy(osrmUrl = it.trim().ifEmpty { Settings.DEFAULT_OSRM }) } }, "OSRM base URL", Modifier.fillMaxWidth())
            Text("Imported GPX / KML / GeoJSON / NMEA / CSV traces work without any service.", fontSize = 13.sp, color = C.Muted)
        }
    }
    Card {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Elevation & fair use", fontSize = 19.sp, fontWeight = FontWeight.Bold)
            RadioGroup(ElevationType.entries, settings.elevation, { it.label }, { if (it == ElevationType.OFF) null else "no key" }) { v -> app.settings.update { it.copy(elevation = v) } }
            Field(contact, { contact = it; app.settings.update { s -> s.copy(userAgentContact = it.trim()) } }, "Contact for User-Agent (e-mail or URL, recommended by OSM policies)", Modifier.fillMaxWidth())
            Text("User-Agent: ${app.userAgent}", fontSize = 13.sp, color = C.Muted, fontFamily = FontFamily.Monospace)
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        PrimaryButton("Test services") {
            testResult = "Testing…"
            scope.launch {
                val c = app.controller
                val out = StringBuilder()
                val probe = LatLon(48.137154, 11.576124)
                val t0 = System.currentTimeMillis()
                out.append(try { c.geocoder.search("Marienplatz", probe, "en"); "Search OK (${System.currentTimeMillis() - t0} ms)" } catch (e: Exception) { "Search FAILED: ${e.message}" })
                val t1 = System.currentTimeMillis()
                out.append("\n").append(try {
                    val r = c.router.route(listOf(probe, LatLon(48.1500, 11.5600)), RouteProfile.FASTEST, "en")
                    String.format(Locale.US, "Routing OK: %.1f km, %d attributes (%d ms)", r.length / 1000, r.attrs.size, System.currentTimeMillis() - t1)
                } catch (e: Exception) { "Routing FAILED: ${e.message}" })
                testResult = out.toString()
            }
        }
        testResult?.let { Text(it, fontSize = 15.sp, color = C.Text2) }
    }
}

@Composable
private fun SimulationSection(app: PosSimApp, settings: Settings) {
    Card {
        Column {
            var lane by remember(settings.laneOffsetM) { mutableFloatStateOf(settings.laneOffsetM.toFloat()) }
            LabeledSlider("Lane offset (right)", lane, -5f..5f, String.format(Locale.US, "%.1f m", lane), color = C.Accent,
                onChange = { lane = it }, onDone = { app.settings.update { it.copy(laneOffsetM = Math.round(lane * 4) / 4.0) } })
            Text("Shifts the driven line from the road centre to a lane: about 1.75 m on a two-lane road (right-hand traffic), negative for left-hand traffic.", fontSize = 13.sp, color = C.Muted)
            var dwell by remember(settings.waypointDwellS) { mutableFloatStateOf(settings.waypointDwellS.toFloat()) }
            LabeledSlider("Waypoint dwell", dwell, 0f..300f, "${dwell.toInt()} s", color = C.Accent,
                onChange = { dwell = it }, onDone = { app.settings.update { it.copy(waypointDwellS = dwell.toDouble()) } })
            var lf by remember(settings.limitFactorPct) { mutableFloatStateOf(settings.limitFactorPct.toFloat()) }
            LabeledSlider("Drive at % of limit", lf, 50f..130f, "${lf.toInt()} %", color = C.Accent,
                onChange = { lf = it }, onDone = { app.settings.update { it.copy(limitFactorPct = lf.toDouble()) } })
            var cs by remember(settings.constantKmh) { mutableFloatStateOf(Fmt.fromKmh(settings.constantKmh, settings.units).toFloat()) }
            LabeledSlider("Constant speed", cs, 5f..200f, "${cs.toInt()} ${Fmt.speedUnit(settings.units)}", color = C.Accent,
                onChange = { cs = it }, onDone = { app.settings.update { it.copy(constantKmh = Fmt.toKmh(cs.toDouble(), settings.units)) } })
        }
    }
}

@Composable
private fun LoggingSection(app: PosSimApp, settings: Settings) {
    var logs by remember { mutableStateOf(app.storage.listLogs()) }
    Card {
        Column {
            ToggleRow("Record every drive and scenario automatically", settings.recordByDefault, "CSV (truth vs. sent, events) and GPX per session") { v -> app.settings.update { it.copy(recordByDefault = v) } }
            Text("Folder: ${app.storage.logsDir.absolutePath}", fontSize = 14.sp, color = C.Muted)
            CommandBox("adb pull ${app.storage.logsDir.absolutePath} .")
        }
    }
    Card {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Log files (${logs.size})", fontSize = 19.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                ChipButton("Refresh") { logs = app.storage.listLogs() }
            }
            logs.take(50).forEach { f ->
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(f.name, Modifier.weight(1f), fontSize = 15.sp, fontFamily = FontFamily.Monospace)
                    Text("${f.length() / 1024} KB", fontSize = 14.sp, color = C.Muted)
                    IconButton(onClick = { f.delete(); logs = app.storage.listLogs() }) { Icon(Icons.Filled.Delete, "Delete ${f.name}", tint = C.Muted) }
                }
            }
            if (logs.isEmpty()) Text("No logs yet.", color = C.Muted)
        }
    }
    Card {
        Column {
            Text("Folders for exchanging files (adb push / pull)", fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Text("Traces: ${app.storage.importDir.absolutePath}", fontSize = 14.sp, color = C.Text2)
            Text("Routes: ${app.storage.routesDir.absolutePath}", fontSize = 14.sp, color = C.Text2)
            Text("Scenarios: ${app.storage.scenariosDir.absolutePath}", fontSize = 14.sp, color = C.Text2)
        }
    }
}

@Composable
private fun AboutSection(app: PosSimApp) {
    val context = LocalContext.current
    Card {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("PosSim ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Text("Vehicle position simulator for testing navigation and electronic-horizon apps on Android Automotive. Injects positions through LocationManager test providers; no platform signature required.", fontSize = 15.sp, color = C.Text2)
            Text("Package: ${context.packageName} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})", fontSize = 14.sp, color = C.Muted)
        }
    }
    Card {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Data & open-source notices", fontSize = 19.sp, fontWeight = FontWeight.Bold)
            listOf(
                "Map data © OpenStreetMap contributors, ODbL 1.0 — openstreetmap.org/copyright",
                "Map tiles: OpenFreeMap (openfreemap.org), OpenMapTiles schema",
                "Geocoding: Photon (komoot), Nominatim (OSM Foundation) — usage policies apply",
                "Routing: Valhalla (FOSSGIS e.V. public server), OSRM demo server",
                "Elevation: Open-Meteo (CC BY 4.0), OpenTopoData (SRTM)",
                "MapLibre Native (BSD-2-Clause), OkHttp (Apache-2.0), NanoHTTPD (BSD-3-Clause)",
                "AndroidX, Jetpack Compose, Kotlin, kotlinx.coroutines (Apache-2.0)",
            ).forEach { Text("• $it", fontSize = 14.sp, color = C.Text2) }
        }
    }
    Text(app.userAgent, fontSize = 13.sp, color = C.Muted, fontFamily = FontFamily.Monospace)
}
