package com.possim.sim.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.possim.sim.core.LatLon
import com.possim.sim.core.Route
import com.possim.sim.core.VehicleState
import com.possim.sim.data.TileSource
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

data class MapMarker(val position: LatLon, val label: String, val kind: String)

private const val SRC_ROUTE = "possim-route"
private const val SRC_DRIVEN = "possim-driven"
private const val SRC_TUNNEL = "possim-tunnel"
private const val SRC_VEHICLE = "possim-vehicle"
private const val SRC_FIX = "possim-fix"
private const val SRC_MARKERS = "possim-markers"

private const val OSM_RASTER_STYLE = """{"version":8,"glyphs":"https://tiles.openfreemap.org/fonts/{fontstack}/{range}.pbf","sources":{"osm":{"type":"raster","tiles":["https://tile.openstreetmap.org/{z}/{x}/{y}.png"],"tileSize":256,"maxzoom":19,"attribution":"© OpenStreetMap contributors"}},"layers":[{"id":"bg","type":"background","paint":{"background-color":"#151A21"}},{"id":"osm","type":"raster","source":"osm","paint":{"raster-brightness-max":0.85,"raster-saturation":-0.3}}]}"""

fun styleFor(source: TileSource, custom: String): Style.Builder = when (source) {
    TileSource.OPENFREEMAP_DARK -> Style.Builder().fromUri("https://tiles.openfreemap.org/styles/dark")
    TileSource.OPENFREEMAP_LIBERTY -> Style.Builder().fromUri("https://tiles.openfreemap.org/styles/liberty")
    TileSource.OSM_RASTER -> Style.Builder().fromJson(OSM_RASTER_STYLE)
    TileSource.CUSTOM -> if (custom.isBlank()) Style.Builder().fromUri("https://tiles.openfreemap.org/styles/dark")
    else if (custom.trimStart().startsWith("{")) Style.Builder().fromJson(custom) else Style.Builder().fromUri(custom.trim())
}

fun attributionFor(source: TileSource): String = when (source) {
    TileSource.OPENFREEMAP_DARK, TileSource.OPENFREEMAP_LIBERTY -> "© OpenStreetMap contributors · OpenFreeMap · OpenMapTiles"
    TileSource.OSM_RASTER -> "© OpenStreetMap contributors"
    TileSource.CUSTOM -> "© OpenStreetMap contributors"
}

private fun arrowBitmap(color: Int): Bitmap {
    val s = 96
    val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
    val c = Canvas(b)
    val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; alpha = 50 }
    c.drawCircle(s / 2f, s / 2f, s / 2f - 2, halo)
    val p = Path().apply {
        moveTo(s / 2f, 14f); lineTo(s - 24f, s - 18f); lineTo(s / 2f, s - 32f); lineTo(24f, s - 18f); close()
    }
    c.drawPath(p, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
    c.drawPath(p, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = 0xFF0E1116.toInt(); style = Paint.Style.STROKE; strokeWidth = 5f })
    return b
}

private fun pt(p: LatLon) = Point.fromLngLat(p.lon, p.lat)
private fun line(points: List<LatLon>) = LineString.fromLngLats(points.map { pt(it) })

/** Simplifies long polylines for rendering (keeps every n-th point). */
private fun thin(points: List<LatLon>, max: Int = 4000): List<LatLon> {
    if (points.size <= max) return points
    val step = points.size / max + 1
    return points.filterIndexed { i, _ -> i % step == 0 || i == points.size - 1 }
}

private fun installLayers(style: Style, context: android.content.Context) {
    style.addImage("vehicle", arrowBitmap(0xFF5BD68A.toInt()))
    style.addImage("vehicle-static", arrowBitmap(0xFF4FB3FF.toInt()))
    style.addSource(GeoJsonSource(SRC_ROUTE))
    style.addSource(GeoJsonSource(SRC_DRIVEN))
    style.addSource(GeoJsonSource(SRC_TUNNEL))
    style.addSource(GeoJsonSource(SRC_FIX))
    style.addSource(GeoJsonSource(SRC_MARKERS))
    style.addSource(GeoJsonSource(SRC_VEHICLE))
    style.addLayer(LineLayer("possim-route-casing", SRC_ROUTE).withProperties(
        PropertyFactory.lineColor("#0E1116"), PropertyFactory.lineWidth(11f), PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND), PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
    ))
    style.addLayer(LineLayer("possim-route-line", SRC_ROUTE).withProperties(
        PropertyFactory.lineColor("#4FB3FF"), PropertyFactory.lineWidth(7f), PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND), PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
    ))
    style.addLayer(LineLayer("possim-driven-line", SRC_DRIVEN).withProperties(
        PropertyFactory.lineColor("#2F4A63"), PropertyFactory.lineWidth(7f), PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND), PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
    ))
    style.addLayer(LineLayer("possim-tunnel-line", SRC_TUNNEL).withProperties(
        PropertyFactory.lineColor("#FFA94D"), PropertyFactory.lineWidth(7f), PropertyFactory.lineDasharray(arrayOf(1f, 1.2f)),
    ))
    style.addLayer(CircleLayer("possim-fix", SRC_FIX).withProperties(
        PropertyFactory.circleRadius(5f), PropertyFactory.circleColor("#FFA94D"), PropertyFactory.circleStrokeColor("#0E1116"), PropertyFactory.circleStrokeWidth(2f),
    ))
    style.addLayer(CircleLayer("possim-markers", SRC_MARKERS).withProperties(
        PropertyFactory.circleRadius(11f),
        PropertyFactory.circleColor(
            Expression.match(Expression.get("kind"), Expression.literal("#C9D1DB"),
                Expression.stop("start", "#4FB3FF"), Expression.stop("dest", "#FFA94D"), Expression.stop("picked", "#E879A6")),
        ),
        PropertyFactory.circleStrokeColor("#0E1116"), PropertyFactory.circleStrokeWidth(3f),
    ))
    style.addLayer(SymbolLayer("possim-marker-labels", SRC_MARKERS).withProperties(
        PropertyFactory.textField(Expression.get("label")), PropertyFactory.textSize(13f), PropertyFactory.textColor("#08131F"),
        PropertyFactory.textAllowOverlap(true), PropertyFactory.textIgnorePlacement(true),
        PropertyFactory.textFont(arrayOf("Noto Sans Regular")),
    ))
    style.addLayer(SymbolLayer("possim-vehicle", SRC_VEHICLE).withProperties(
        PropertyFactory.iconImage(Expression.get("icon")), PropertyFactory.iconRotate(Expression.get("bearing")),
        PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP), PropertyFactory.iconAllowOverlap(true),
        PropertyFactory.iconIgnorePlacement(true), PropertyFactory.iconSize(0.6f),
    ))
}

/**
 * MapLibre map with route, vehicle, sent-fix and marker overlays.
 * Long-press reports a picked coordinate.
 */
@Composable
fun MapPane(
    modifier: Modifier,
    vehicle: VehicleState,
    sentFix: LatLon?,
    route: Route?,
    preview: Route?,
    markers: List<MapMarker>,
    tileSource: TileSource,
    customStyle: String,
    follow: Boolean,
    onFollowChange: (Boolean) -> Unit,
    onLongPress: (LatLon) -> Unit,
    overlay: @Composable BoxScope.() -> Unit = {},
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val mapView = remember { MapView(context).apply { onCreate(null) } }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    val longPress by rememberUpdatedState(onLongPress)
    val followChange by rememberUpdatedState(onFollowChange)
    var lastFitKey by remember { mutableStateOf<Any?>(null) }

    DisposableEffect(lifecycle, mapView) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> {}
            }
        }
        lifecycle.addObserver(obs)
        onDispose {
            lifecycle.removeObserver(obs)
            mapView.onPause(); mapView.onStop(); mapView.onDestroy()
        }
    }

    LaunchedEffect(mapView) {
        mapView.getMapAsync { m ->
            m.uiSettings.isRotateGesturesEnabled = false
            m.uiSettings.isTiltGesturesEnabled = false
            m.uiSettings.isCompassEnabled = false
            m.uiSettings.isLogoEnabled = false
            m.uiSettings.isAttributionEnabled = true
            m.uiSettings.setAttributionMargins(0, 0, 12, 44)
            m.cameraPosition = CameraPosition.Builder().target(LatLng(vehicle.position.lat, vehicle.position.lon)).zoom(14.0).build()
            m.addOnMapLongClickListener { ll -> longPress(LatLon(ll.latitude, ll.longitude)); true }
            m.addOnCameraMoveStartedListener { reason ->
                if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) followChange(false)
            }
            map = m
        }
    }

    LaunchedEffect(map, tileSource, customStyle) {
        val m = map ?: return@LaunchedEffect
        style = null
        m.setStyle(styleFor(tileSource, customStyle)) { s ->
            installLayers(s, context)
            style = s
        }
    }

    // Route geometry.
    LaunchedEffect(style, route, preview) {
        val s = style ?: return@LaunchedEffect
        val r = route ?: preview
        (s.getSource(SRC_ROUTE) as? GeoJsonSource)?.setGeoJson(
            if (r == null) FeatureCollection.fromFeatures(emptyList()) else FeatureCollection.fromFeature(Feature.fromGeometry(line(thin(r.points)))),
        )
        val tunnels = r?.tunnelRanges()?.mapNotNull { range ->
            val pts = ArrayList<LatLon>()
            var d = range.start
            while (d < range.endInclusive) { pts.add(r.positionAt(d)); d += 20.0 }
            pts.add(r.positionAt(range.endInclusive))
            if (pts.size >= 2) Feature.fromGeometry(line(pts)) else null
        } ?: emptyList()
        (s.getSource(SRC_TUNNEL) as? GeoJsonSource)?.setGeoJson(FeatureCollection.fromFeatures(tunnels))
        // Fit the camera to a newly shown preview.
        if (route == null && preview != null && lastFitKey !== preview) {
            lastFitKey = preview
            val b = LatLngBounds.Builder()
            thin(preview.points, 500).forEach { b.include(LatLng(it.lat, it.lon)) }
            try { map?.animateCamera(CameraUpdateFactory.newLatLngBounds(b.build(), 80)) } catch (_: Exception) {}
            followChange(false)
        }
    }

    // Driven part (sampled to keep updates cheap).
    LaunchedEffect(style, route, (vehicle.distanceM / 25).toInt()) {
        val s = style ?: return@LaunchedEffect
        val r = route
        val f = if (r != null && vehicle.distanceM > 1) {
            val (i, _) = r.locate(vehicle.distanceM)
            val pts = thin(r.points.subList(0, i + 1) + r.positionAt(vehicle.distanceM))
            if (pts.size >= 2) FeatureCollection.fromFeature(Feature.fromGeometry(line(pts))) else FeatureCollection.fromFeatures(emptyList())
        } else FeatureCollection.fromFeatures(emptyList())
        (s.getSource(SRC_DRIVEN) as? GeoJsonSource)?.setGeoJson(f)
    }

    // Vehicle + sent fix.
    LaunchedEffect(style, vehicle.position, vehicle.bearingDeg, vehicle.mode, sentFix) {
        val s = style ?: return@LaunchedEffect
        val feat = Feature.fromGeometry(pt(vehicle.position)).apply {
            addNumberProperty("bearing", vehicle.bearingDeg)
            addStringProperty("icon", if (vehicle.mode == com.possim.sim.core.SimMode.STATIC) "vehicle-static" else "vehicle")
        }
        (s.getSource(SRC_VEHICLE) as? GeoJsonSource)?.setGeoJson(feat)
        val fixFeat = sentFix?.takeIf { com.possim.sim.core.Geo.distance(it, vehicle.position) > 1.5 }
            ?.let { FeatureCollection.fromFeature(Feature.fromGeometry(pt(it))) } ?: FeatureCollection.fromFeatures(emptyList())
        (s.getSource(SRC_FIX) as? GeoJsonSource)?.setGeoJson(fixFeat)
        if (follow) map?.animateCamera(CameraUpdateFactory.newLatLng(LatLng(vehicle.position.lat, vehicle.position.lon)), 600)
    }

    LaunchedEffect(style, markers) {
        val s = style ?: return@LaunchedEffect
        val feats = markers.map { m ->
            Feature.fromGeometry(pt(m.position)).apply { addStringProperty("label", m.label); addStringProperty("kind", m.kind) }
        }
        (s.getSource(SRC_MARKERS) as? GeoJsonSource)?.setGeoJson(FeatureCollection.fromFeatures(feats))
    }

    Box(modifier) {
        AndroidView({ mapView }, Modifier.fillMaxSize())
        Column(Modifier.align(Alignment.TopEnd).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            IconAction(Icons.Filled.Add, "Zoom in") { map?.animateCamera(CameraUpdateFactory.zoomIn()) }
            IconAction(Icons.Filled.Remove, "Zoom out") { map?.animateCamera(CameraUpdateFactory.zoomOut()) }
            IconAction(Icons.Filled.MyLocation, if (follow) "Following vehicle" else "Center on vehicle", tint = if (follow) C.Good else C.Text) {
                followChange(true)
                map?.animateCamera(CameraUpdateFactory.newLatLng(LatLng(vehicle.position.lat, vehicle.position.lon)))
            }
            val r = route ?: preview
            if (r != null) IconAction(Icons.Filled.FitScreen, "Fit route") {
                val b = LatLngBounds.Builder()
                thin(r.points, 500).forEach { b.include(LatLng(it.lat, it.lon)) }
                followChange(false)
                try { map?.animateCamera(CameraUpdateFactory.newLatLngBounds(b.build(), 80)) } catch (_: Exception) {}
            }
        }
        Text(
            attributionFor(tileSource), fontSize = 12.sp, color = C.Text2,
            modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp).clip(RoundedCornerShape(6.dp)).background(C.Bg.copy(alpha = 0.8f)).padding(horizontal = 8.dp, vertical = 3.dp),
        )
        overlay()
    }
}
