package com.possim.sim.core

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

enum class TriggerType(val label: String, val unit: String) {
    TIME("At time", "s"),
    AFTER_PREVIOUS("After previous", "s"),
    PROGRESS("At route progress", "%"),
    DISTANCE("At route distance", "m"),
    TUNNEL("On tunnel entry", ""),
    ROUTE_END("At route end", ""),
}

data class Trigger(val type: TriggerType, val value: Double = 0.0) {
    fun describe(): String = when (type) {
        TriggerType.TIME -> formatClock(value)
        TriggerType.AFTER_PREVIOUS -> "+${fmt(value)} s"
        TriggerType.PROGRESS -> "@ ${fmt(value)} %"
        TriggerType.DISTANCE -> "@ ${fmt(value)} m"
        TriggerType.TUNNEL -> "@ tunnel"
        TriggerType.ROUTE_END -> "@ end"
    }
}

/** Definition of each action type and its parameters (drives the editor UI and validation). */
enum class ActionType(val key: String, val label: String, val params: List<String>) {
    SET_POSITION("setPosition", "Set position", listOf("lat", "lon", "heading", "speedKmh", "altitude")),
    START_ROUTE("startRoute", "Start route", listOf("destLat", "destLon", "viaLat", "viaLon", "routeFile", "traceFile", "timed")),
    SET_SPEED_MODE("setSpeedMode", "Speed model", listOf("mode", "kmh")),
    SET_SPEED("setSpeed", "Speed override", listOf("kmh")),
    SET_MULTIPLIER("setMultiplier", "Time multiplier", listOf("value")),
    SET_INTERVAL("setInterval", "Update interval", listOf("seconds")),
    DEGRADE("degrade", "GNSS preset", listOf("preset", "durationS")),
    OUTAGE("outage", "GNSS outage", listOf("durationS")),
    DEVIATE("deviate", "Deviate at next turn", emptyList()),
    WRONG_WAY("wrongWay", "U-turn / wrong way", listOf("meters")),
    STOP("stop", "Stop (traffic)", listOf("durationS")),
    JUMP("jump", "Jump", listOf("meters")),
    DRIFT("drift", "Drift off road", listOf("meters", "durationS")),
    SPIKE("spike", "Position spike", listOf("meters")),
    WAIT("wait", "Wait", listOf("durationS")),
    PAUSE("pause", "Pause", emptyList()),
    RESUME("resume", "Resume", emptyList()),
    STOP_SIMULATION("stopSimulation", "Stop simulation", emptyList()),
    MARK("mark", "Mark event in log", listOf("text"));

    companion object {
        fun of(key: String): ActionType? = entries.firstOrNull { it.key.equals(key, true) }
    }
}

data class ScenarioAction(val type: ActionType, val params: Map<String, String> = emptyMap()) {
    fun d(key: String): Double? = params[key]?.trim()?.replace(',', '.')?.toDoubleOrNull()
    fun s(key: String): String? = params[key]?.trim()?.takeIf { it.isNotEmpty() }

    fun describe(): String {
        val p = params.filterValues { it.isNotBlank() }
        return when (type) {
            ActionType.SET_POSITION -> "Set position ${p["lat"] ?: "?"}, ${p["lon"] ?: "?"}" + (p["heading"]?.let { ", heading $it°" } ?: "")
            ActionType.START_ROUTE -> "Start route " + (p["routeFile"] ?: p["traceFile"] ?: "to ${p["destLat"] ?: "?"}, ${p["destLon"] ?: "?"}")
            ActionType.SET_SPEED_MODE -> "Speed model ${p["mode"] ?: "LIMITS"}" + (p["kmh"]?.let { " $it km/h" } ?: "")
            ActionType.SET_SPEED -> if (p["kmh"] == null) "Clear speed override" else "Speed override ${p["kmh"]} km/h"
            ActionType.SET_MULTIPLIER -> "Time ×${p["value"] ?: "1"}"
            ActionType.SET_INTERVAL -> "Update every ${p["seconds"] ?: "1"} s"
            ActionType.DEGRADE -> "GNSS preset “${p["preset"] ?: "Off"}”" + (p["durationS"]?.let { " for $it s" } ?: "")
            ActionType.OUTAGE -> "No fix for ${p["durationS"] ?: "10"} s"
            ActionType.DEVIATE -> "Deviate at next turn"
            ActionType.WRONG_WAY -> "U-turn, drive back ${p["meters"] ?: "300"} m"
            ActionType.STOP -> "Stop ${p["durationS"] ?: "20"} s"
            ActionType.JUMP -> "Jump ${p["meters"] ?: "500"} m"
            ActionType.DRIFT -> "Drift ${p["meters"] ?: "30"} m off road"
            ActionType.SPIKE -> "Position spike ${p["meters"] ?: "50"} m"
            ActionType.WAIT -> "Wait ${p["durationS"] ?: "10"} s"
            ActionType.PAUSE -> "Pause"
            ActionType.RESUME -> "Resume"
            ActionType.STOP_SIMULATION -> "Stop simulation"
            ActionType.MARK -> "Mark “${p["text"] ?: ""}”"
        }
    }
}

data class ScenarioStep(val trigger: Trigger, val action: ScenarioAction)

data class Scenario(val name: String, val description: String = "", val steps: List<ScenarioStep> = emptyList()) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("format", "possim-scenario")
        put("version", 1)
        put("name", name)
        put("description", description)
        put("steps", JSONArray().apply {
            steps.forEach { st ->
                put(JSONObject().apply {
                    put("trigger", JSONObject().put("type", st.trigger.type.name.lowercase()).put("value", st.trigger.value))
                    put("action", JSONObject().apply {
                        put("type", st.action.type.key)
                        st.action.params.forEach { (k, v) -> if (v.isNotBlank()) put(k, v) }
                    })
                })
            }
        })
    }

    companion object {
        fun fromJson(o: JSONObject): Scenario {
            val steps = ArrayList<ScenarioStep>()
            val arr = o.optJSONArray("steps") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val s = arr.getJSONObject(i)
                val t = s.getJSONObject("trigger")
                val type = TriggerType.entries.firstOrNull { it.name.equals(t.getString("type"), true) }
                    ?: throw IllegalArgumentException("Step ${i + 1}: unknown trigger ${t.getString("type")}")
                val a = s.getJSONObject("action")
                val at = ActionType.of(a.getString("type"))
                    ?: throw IllegalArgumentException("Step ${i + 1}: unknown action ${a.getString("type")}")
                val params = HashMap<String, String>()
                a.keys().forEach { k -> if (k != "type") params[k] = a.get(k).toString() }
                steps.add(ScenarioStep(Trigger(type, t.optDouble("value", 0.0)), ScenarioAction(at, params)))
            }
            return Scenario(o.optString("name", "Scenario"), o.optString("description"), steps)
        }
    }
}

data class ScenarioContext(
    val elapsedS: Double,
    val routeActive: Boolean,
    val progressPct: Double,
    val distanceM: Double,
    val inTunnel: Boolean,
    val routeFinished: Boolean,
)

/** Steps through a scenario; each step is armed once the previous one has fired. */
class ScenarioRunner(val scenario: Scenario) {
    var index = 0
        private set
    var finished = scenario.steps.isEmpty()
        private set
    private var armedAtS = 0.0
    private var blockedUntilS = 0.0
    private var lastInTunnel = false

    val currentStep: ScenarioStep? get() = scenario.steps.getOrNull(index)

    /** Returns the steps that fire now (several can fire in one tick). */
    fun tick(ctx: ScenarioContext): List<ScenarioStep> {
        val fired = ArrayList<ScenarioStep>()
        val enteredTunnel = ctx.inTunnel && !lastInTunnel
        lastInTunnel = ctx.inTunnel
        while (!finished) {
            if (ctx.elapsedS < blockedUntilS) break
            val st = scenario.steps[index]
            val go = when (st.trigger.type) {
                TriggerType.TIME -> ctx.elapsedS >= st.trigger.value
                TriggerType.AFTER_PREVIOUS -> ctx.elapsedS - armedAtS >= st.trigger.value
                TriggerType.PROGRESS -> ctx.routeActive && ctx.progressPct >= st.trigger.value
                TriggerType.DISTANCE -> ctx.routeActive && ctx.distanceM >= st.trigger.value
                TriggerType.TUNNEL -> enteredTunnel && fired.none { it.trigger.type == TriggerType.TUNNEL }
                TriggerType.ROUTE_END -> ctx.routeFinished
            }
            if (!go) break
            fired.add(st)
            if (st.action.type == ActionType.WAIT) {
                blockedUntilS = ctx.elapsedS + (st.action.d("durationS") ?: 10.0)
            }
            armedAtS = maxOf(ctx.elapsedS, blockedUntilS)
            index++
            if (index >= scenario.steps.size) finished = true
        }
        return fired
    }
}

internal fun fmt(v: Double): String =
    if (v == Math.floor(v) && Math.abs(v) < 1e9) v.toLong().toString() else String.format(Locale.US, "%.1f", v)

fun formatClock(seconds: Double): String {
    val s = seconds.toLong().coerceAtLeast(0)
    return if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60)
    else String.format(Locale.US, "%02d:%02d", s / 60, s % 60)
}
