package com.possim.sim.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.possim.sim.PosSimApp
import com.possim.sim.core.Geo
import com.possim.sim.core.LatLon
import com.possim.sim.core.SimMode
import com.possim.sim.data.SavedPlace
import com.possim.sim.data.Settings
import com.possim.sim.engine.EngineState
import com.possim.sim.engine.PlanStop
import com.possim.sim.net.Place
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Search box with provider-aware autocomplete. Shared by the Position and Route panels. */
@Composable
fun PlaceSearch(
    app: PosSimApp,
    query: String,
    onQuery: (String) -> Unit,
    near: LatLon?,
    placeholder: String,
    onPick: (Place) -> Unit,
) {
    val c = app.controller
    var results by remember { mutableStateOf<List<Place>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var submitted by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()
    val geocoder = c.geocoder

    suspend fun run(q: String) {
        // Coordinates typed into the search box are accepted directly.
        Geo.parseCoordinates(q)?.let { p ->
            results = listOf(Place("Coordinates", p.format(6), p)); return
        }
        busy = true
        error = null
        try {
            results = geocoder.search(q, near, c.lang)
            if (results.isEmpty()) error = "No results"
        } catch (e: Exception) {
            error = "Search failed: ${e.message}"
            results = emptyList()
        } finally { busy = false }
    }

    LaunchedEffect(query, submitted) {
        val q = query.trim()
        if (q.length < 3) { results = emptyList(); error = null; return@LaunchedEffect }
        if (!geocoder.supportsAutocomplete && submitted == 0) return@LaunchedEffect
        delay(if (submitted > 0) 0 else 400)
        run(q)
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Field(
            query, { onQuery(it); submitted = 0 }, placeholder, Modifier.fillMaxWidth(),
            imeAction = ImeAction.Search, onIme = { scope.launch { run(query.trim()) } },
            leading = { Icon(Icons.Filled.Search, null, tint = C.Muted) },
            trailing = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (busy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    if (query.isNotEmpty()) IconButton(onClick = { onQuery(""); results = emptyList(); error = null }) { Icon(Icons.Filled.Clear, "Clear search") }
                    else if (!geocoder.supportsAutocomplete) Text("↵", color = C.Muted, modifier = Modifier.padding(end = 12.dp))
                }
            },
        )
        if (!geocoder.supportsAutocomplete && query.length >= 3 && results.isEmpty() && !busy && error == null) {
            ChipButton("Search “${query.take(30)}”") { submitted++ }
        }
        error?.let { Text(it, color = C.WarnText, fontSize = 14.sp) }
        if (results.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().clip(Radius).background(C.Field)) {
                results.take(6).forEachIndexed { i, p ->
                    if (i > 0) HorizontalDivider(color = C.Line)
                    Column(
                        Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable { onPick(p); results = emptyList() }.padding(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        Text(p.name, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val dist = near?.let { " · " + Fmt.dist(Geo.distance(it, p.position), app.settings.value.units) } ?: ""
                        Text(p.detail + dist, fontSize = 14.sp, color = C.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
fun PositionPanel(app: PosSimApp, ui: UiModel, engine: EngineState, settings: Settings) {
    val c = app.controller
    var showPlaces by remember { mutableStateOf(false) }
    var fieldError by remember { mutableStateOf<String?>(null) }
    val v = engine.vehicle

    fun applyFields() {
        val p = Geo.parseCoordinates("${ui.latText.trim()}, ${ui.lonText.trim()}")
        if (p == null) { fieldError = "Enter a valid latitude (−90…90) and longitude (−180…180)"; return }
        val speed = ui.speedText.replace(',', '.').toDoubleOrNull()?.let { Fmt.toKmh(it, settings.units) }
        fieldError = null
        c.setPosition(p, ui.altText.replace(',', '.').toDoubleOrNull(), ui.headingText.replace(',', '.').toDoubleOrNull(), speed,
            ui.picked?.takeIf { it.position == p }?.label)
        ui.picked = null
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (v.mode != SimMode.STATIC) {
            Banner("A ${if (v.mode == SimMode.MANUAL) "manual drive" else "route drive"} is running. Setting a position stops it.", warn = false)
        }
        PlaceSearch(app, ui.searchText, { ui.searchText = it }, if (settings.biasSearchNearVehicle) v.position else null, "Search place, address or paste “lat, lon”") { place ->
            ui.fillFields(place.position)
            ui.picked = PlanStop(place.label, place.position)
            ui.follow = false
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Field(ui.latText, { t ->
                // Pasting "lat, lon" or DMS into the latitude field fills both.
                val both = if (t.length > 12) Geo.parseCoordinates(t) else null
                if (both != null) ui.fillFields(both) else ui.latText = t
            }, "Latitude (decimal, DMS or “lat, lon”)", Modifier.weight(1f), numeric = false, isError = fieldError != null)
            Field(ui.lonText, { ui.lonText = it }, "Longitude", Modifier.weight(1f), numeric = false, isError = fieldError != null)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Field(ui.headingText, { ui.headingText = it }, "Heading °", Modifier.weight(1f), numeric = true)
            Field(ui.speedText, { ui.speedText = it }, "Speed ${Fmt.speedUnit(settings.units)}", Modifier.weight(1f), numeric = true)
            Field(ui.altText, { ui.altText = it }, "Altitude m", Modifier.weight(1f), numeric = true)
        }
        fieldError?.let { Text(it, color = C.Danger, fontSize = 14.sp) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PrimaryButton("Set as vehicle position", Modifier.weight(1f), icon = Icons.Filled.DirectionsCar) { applyFields() }
            SecondaryButton("Favorite", icon = Icons.Filled.Star) {
                val p = Geo.parseCoordinates("${ui.latText}, ${ui.lonText}")
                if (p == null) fieldError = "Nothing to save" else {
                    app.storage.addFavorite(ui.picked?.takeIf { it.position == p }?.label ?: p.format(5), p)
                    fieldError = null
                }
            }
            SecondaryButton("Places", icon = Icons.Filled.History) { showPlaces = true }
        }
        // Streaming.
        Surface(color = C.Field, shape = Radius) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                ToggleRow(
                    "Stream position", engine.streaming || v.mode != SimMode.STATIC,
                    subtitle = if (v.mode != SimMode.STATIC) "Always on while driving" else "Re-sends the position with a fresh timestamp every interval",
                    enabled = v.mode == SimMode.STATIC,
                ) { c.setStreaming(it) }
                IntervalStepper(engine.intervalS) { c.setInterval(it) }
            }
        }
        Text(
            "Current: ${v.position.format(6)} · ${Fmt.bearing(v.bearingDeg)} · ${Fmt.speed(v.speedMps, settings.units)} · alt ${v.altitudeM.toInt()} m",
            fontSize = 14.sp, color = C.Muted,
        )
        SecondaryButton("Use current vehicle position in fields", Modifier.fillMaxWidth(), height = 48.dp) {
            ui.fillFields(v.position)
            ui.headingText = Fmt.num(v.bearingDeg, 0)
            ui.altText = Fmt.num(v.altitudeM, 0)
        }
    }

    if (showPlaces) PlacesDialog(app, onDismiss = { showPlaces = false }) { place ->
        ui.fillFields(place.position)
        ui.picked = PlanStop(place.name, place.position)
        showPlaces = false
    }
}

val INTERVALS = listOf(0.05, 0.1, 0.2, 0.25, 0.5, 1.0, 2.0, 5.0, 10.0)

@Composable
fun IntervalStepper(current: Double, onChange: (Double) -> Unit) {
    val idx = INTERVALS.indexOfFirst { it >= current - 1e-6 }.let { if (it < 0) INTERVALS.size - 1 else it }
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Update every", fontSize = 17.sp, modifier = Modifier.weight(1f))
        IconAction(androidx.compose.material.icons.Icons.Filled.Remove, "Shorter interval", enabled = idx > 0) { onChange(INTERVALS[(idx - 1).coerceAtLeast(0)]) }
        Text(Fmt.seconds(current), fontSize = 19.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(80.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        IconAction(androidx.compose.material.icons.Icons.Filled.Add, "Longer interval", enabled = idx < INTERVALS.size - 1) { onChange(INTERVALS[(idx + 1).coerceAtMost(INTERVALS.size - 1)]) }
        Text("${Fmt.num(1.0 / current, if (current < 1) 0 else 1)} Hz", fontSize = 15.sp, color = C.Muted, modifier = Modifier.width(60.dp))
    }
}

@Composable
fun PlacesDialog(app: PosSimApp, onDismiss: () -> Unit, onPick: (SavedPlace) -> Unit) {
    var places by remember { mutableStateOf(app.storage.places()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        title = { Text("Favorites & recent") },
        text = {
            if (places.isEmpty()) Text("No saved places yet. Use Favorite, or set a position to add it to the recent list.")
            else LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(places) { p ->
                    Row(Modifier.fillMaxWidth().clickable { onPick(p) }.heightIn(min = 56.dp).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (p.favorite) Icons.Filled.Star else Icons.Filled.History, null, tint = if (p.favorite) C.Warn else C.Muted)
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(p.name, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(p.position.format(5), fontSize = 14.sp, color = C.Muted)
                        }
                        IconButton(onClick = { app.storage.removePlace(p); places = app.storage.places() }) { Icon(Icons.Filled.Delete, "Remove ${p.name}", tint = C.Muted) }
                    }
                }
            }
        },
        containerColor = C.Panel,
    )
}

