package com.possim.sim.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.possim.sim.PosSimApp
import com.possim.sim.core.Geo
import com.possim.sim.core.LatLon
import com.possim.sim.core.Route
import com.possim.sim.core.SimMode
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Renders every panel and settings section on API 31 to catch composition/runtime errors. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31], qualifiers = "w1920dp-h720dp-land-mdpi", application = TestApp::class)
class UiSmokeTest {
    @get:Rule val rule = createComposeRule()
    private val app: PosSimApp get() = ApplicationProvider.getApplicationContext()

    private fun panel(content: @androidx.compose.runtime.Composable (PosSimApp, UiModel) -> Unit) {
        val ui = UiModel(app.settings.value)
        rule.setContent { PosSimTheme { Box(Modifier.size(1920.dp, 720.dp)) { content(app, ui) } } }
        rule.waitForIdle()
    }

    @Test fun positionPanel() {
        panel { a, ui ->
            val e by a.controller.state.collectAsState()
            val s by a.settings.state.collectAsState()
            PositionPanel(a, ui, e, s)
        }
        rule.onNodeWithText("Set as vehicle position").assertIsDisplayed().performClick()
        rule.onNodeWithText("Places").performClick()
        rule.onNodeWithText("Favorites & recent").assertIsDisplayed()
    }

    @Test fun routePlanAndDrivePanels() {
        val a0 = LatLon(48.0, 11.0)
        app.storage.saveRoute(Route(listOf(a0, Geo.destination(a0, 0.0, 3000.0))), "ui")
        panel { a, ui ->
            val e by a.controller.state.collectAsState()
            val s by a.settings.state.collectAsState()
            RoutePanel(a, ui, e, s)
        }
        rule.onNodeWithText("Trip").assertIsDisplayed()
        app.controller.loadSavedRoute("ui", autoStart = true)
        val end = System.currentTimeMillis() + 5000
        while (app.controller.snapshot().vehicle.mode != SimMode.ROUTE && System.currentTimeMillis() < end) Thread.sleep(20)
        rule.waitForIdle()
        rule.onNodeWithText("Pause").assertIsDisplayed()
        rule.onNodeWithText("Deviate at next turn").assertIsDisplayed()
        app.controller.stopDrive()
    }

    @Test fun scenarioPanel() {
        panel { a, _ -> val e by a.controller.state.collectAsState(); ScenarioPanel(a, e) }
        rule.onNodeWithText("Run scenario").assertIsDisplayed()
        rule.onNodeWithText("Add step").performClick()
        rule.onNodeWithText("Scenario step").assertIsDisplayed()
    }

    @Test fun signalPanelAndInspector() {
        panel { a, _ ->
            val e by a.controller.state.collectAsState()
            val s by a.settings.state.collectAsState()
            androidx.compose.foundation.layout.Row {
                InspectorPane(e, s, Modifier.size(1100.dp, 700.dp))
                SignalPanel(a, e, s)
            }
        }
        rule.onNodeWithText("GNSS degradation").assertIsDisplayed()
        rule.onNodeWithText("Live fix · android.location.Location").assertIsDisplayed()
    }

    @Test fun allSettingsSections() {
        panel { a, ui ->
            ui.screen = Screen.SETTINGS
            val e by a.controller.state.collectAsState()
            val s by a.settings.state.collectAsState()
            SettingsScreen(a, ui, e, s) {}
        }
        for (sec in SettingsSection.entries) {
            rule.onAllNodesWithText(sec.label)[0].performClick()
            rule.waitForIdle()
            assertTrue(rule.onAllNodesWithText(sec.label).fetchSemanticsNodes().size >= 2)
        }
    }

    @Test fun statusBar() {
        panel { a, _ ->
            val e by a.controller.state.collectAsState()
            val s by a.settings.state.collectAsState()
            StatusBar(e, s, {}, {})
        }
        rule.onNodeWithText("PosSim").assertIsDisplayed()
    }
}

/** Application without the native map renderer (not loadable on the JVM). */
class TestApp : PosSimApp() {
    override fun initMapRenderer() {}
}
