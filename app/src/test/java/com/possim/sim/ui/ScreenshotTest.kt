package com.possim.sim.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.possim.sim.PosSimApp
import com.possim.sim.core.EdgeAttr
import com.possim.sim.core.Geo
import com.possim.sim.core.LatLon
import com.possim.sim.core.Route
import com.possim.sim.core.SimMode
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Renders the head-unit screens to PNG (map area replaced by a placeholder: MapLibre is native).
 * Enabled with -Dpossim.screenshots=<output dir>.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [31], qualifiers = "w1920dp-h720dp-land-mdpi", application = TestApp::class)
class ScreenshotTest {
    @get:Rule val rule = androidx.compose.ui.test.junit4.createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val app: PosSimApp get() = ApplicationProvider.getApplicationContext()
    private val out = System.getProperty("possim.screenshots")

    private fun shot(name: String, tab: Tab?, prepare: () -> Unit = {}) {
        assumeTrue(out != null)
        prepare()
        val ui = UiModel(app.settings.value).apply { if (tab != null) this.tab = tab else screen = Screen.SETTINGS }
        rule.setContent { PosSimTheme { Screen(app, ui) } }
        rule.mainClock.advanceTimeBy(1500)
        Thread.sleep(600)
        rule.mainClock.advanceTimeBy(500)
        val bmp = rule.runOnUiThread {
            val root = rule.activity.window.decorView.rootView
            val b = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            root.draw(android.graphics.Canvas(b))
            b
        }
        File(out!!).mkdirs()
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Composable
    private fun Screen(app: PosSimApp, ui: UiModel) {
        val engine by app.controller.state.collectAsState()
        val settings by app.settings.state.collectAsState()
        Column(Modifier.size(1920.dp, 720.dp).background(C.Bg)) {
            StatusBar(engine, settings, {}, {})
            if (ui.screen == Screen.SETTINGS) SettingsScreen(app, ui, engine, settings) {}
            else Row(Modifier.fillMaxSize()) {
                Box(Modifier.width(1190.dp).fillMaxHeight()) {
                    if (ui.tab == Tab.SIGNAL) InspectorPane(engine, settings, Modifier.fillMaxSize())
                    else Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(0xFF151A21)), contentAlignment = Alignment.Center) {
                        Text("[ MapLibre map — native, not rendered in JVM screenshot ]", color = C.Muted)
                    }
                }
                Column(Modifier.width(730.dp).fillMaxHeight().background(C.Panel)) {
                    Row(Modifier.size(730.dp, 64.dp)) {
                        Tab.entries.forEach { t ->
                            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                                Text(t.label, color = if (t == ui.tab) C.Text else C.Muted)
                            }
                        }
                    }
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

    private fun waitMode(m: SimMode) {
        val end = System.currentTimeMillis() + 5000
        while (app.controller.snapshot().vehicle.mode != m && System.currentTimeMillis() < end) Thread.sleep(20)
    }

    @Test fun position() = shot("1_position", Tab.POSITION) {
        app.controller.setPosition(LatLon(48.137154, 11.576124), 520.0, 90.0)
        app.controller.setStreaming(true)
        Thread.sleep(300)
    }

    @Test fun drive() = shot("3_route_drive", Tab.ROUTE) {
        val a = LatLon(48.137, 11.575)
        val r = Route(listOf(a, Geo.destination(a, 30.0, 5000.0)), listOf(EdgeAttr(0.0, 5000.0, speedLimitKmh = 80, roadClass = "primary")), name = "Marienplatz → Freimann")
        app.storage.saveRoute(r, "shot")
        app.controller.setMultiplier(5.0)
        app.controller.loadSavedRoute("shot", autoStart = true)
        waitMode(SimMode.ROUTE)
        Thread.sleep(1200)
    }

    @Test fun scenario() = shot("4_scenario", Tab.SCENARIO)

    @Test fun signal() = shot("5_signal", Tab.SIGNAL) {
        app.controller.applyPreset("Urban canyon")
        app.controller.setPosition(LatLon(48.137154, 11.576124), 520.0, 90.0)
        app.controller.setStreaming(true)
        Thread.sleep(500)
    }

    @Test fun settings() = shot("6_settings", null)
}
