package com.possim.sim.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ScenarioTest {
    private fun ctx(t: Double, progress: Double = 0.0, active: Boolean = false, tunnel: Boolean = false, end: Boolean = false) =
        ScenarioContext(t, active, progress, progress * 10, tunnel, end)

    @Test fun jsonRoundTrip() {
        val s = Scenario("x", "d", listOf(
            ScenarioStep(Trigger(TriggerType.TIME, 0.0), ScenarioAction(ActionType.SET_POSITION, mapOf("lat" to "48", "lon" to "11"))),
            ScenarioStep(Trigger(TriggerType.PROGRESS, 50.0), ScenarioAction(ActionType.DEVIATE)),
        ))
        val back = Scenario.fromJson(JSONObject(s.toJson().toString()))
        assertEquals(s, back)
    }

    @Test fun runnerSequencing() {
        val s = Scenario("x", steps = listOf(
            ScenarioStep(Trigger(TriggerType.TIME, 0.0), ScenarioAction(ActionType.MARK, mapOf("text" to "a"))),
            ScenarioStep(Trigger(TriggerType.AFTER_PREVIOUS, 5.0), ScenarioAction(ActionType.WAIT, mapOf("durationS" to "10"))),
            ScenarioStep(Trigger(TriggerType.AFTER_PREVIOUS, 0.0), ScenarioAction(ActionType.MARK, mapOf("text" to "b"))),
            ScenarioStep(Trigger(TriggerType.PROGRESS, 50.0), ScenarioAction(ActionType.MARK, mapOf("text" to "c"))),
            ScenarioStep(Trigger(TriggerType.TUNNEL), ScenarioAction(ActionType.MARK, mapOf("text" to "d"))),
            ScenarioStep(Trigger(TriggerType.ROUTE_END), ScenarioAction(ActionType.MARK, mapOf("text" to "e"))),
        ))
        val r = ScenarioRunner(s)
        assertEquals(1, r.tick(ctx(0.0)).size)
        assertEquals(0, r.tick(ctx(4.0)).size)
        assertEquals(ActionType.WAIT, r.tick(ctx(5.0)).single().action.type)
        assertEquals(0, r.tick(ctx(14.0)).size)
        assertEquals("b", r.tick(ctx(15.0)).single().action.params["text"])
        assertEquals(0, r.tick(ctx(16.0, 60.0, active = false)).size) // progress needs active route
        assertEquals("c", r.tick(ctx(17.0, 60.0, active = true)).single().action.params["text"])
        assertEquals(0, r.tick(ctx(18.0, 61.0, active = true, tunnel = false)).size)
        assertEquals("d", r.tick(ctx(19.0, 62.0, active = true, tunnel = true)).single().action.params["text"])
        assertEquals(0, r.tick(ctx(20.0, 63.0, active = true, tunnel = true)).size)
        assertEquals("e", r.tick(ctx(30.0, 100.0, active = true, end = true)).single().action.params["text"])
        assertTrue(r.finished)
    }

    @Test fun builtInScenariosParse() {
        val dir = File("src/main/assets/scenarios")
        val files = dir.listFiles { f -> f.extension == "json" } ?: emptyArray()
        assertTrue("found ${files.size} scenarios in ${dir.absolutePath}", files.size >= 3)
        files.forEach { f ->
            val s = Scenario.fromJson(JSONObject(f.readText()))
            assertTrue(f.name, s.steps.isNotEmpty())
        }
    }
}
