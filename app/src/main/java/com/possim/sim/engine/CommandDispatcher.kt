package com.possim.sim.engine

import com.possim.sim.core.EndBehavior
import com.possim.sim.core.LatLon
import com.possim.sim.core.SpeedMode
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Text command interface shared by ADB broadcasts/intents, the REST API and notification actions.
 * Every command takes string parameters and returns a JSON result.
 */
class CommandDispatcher(private val c: SimController) {

    class CommandException(msg: String) : Exception(msg)

    private fun Map<String, String>.d(k: String): Double? = this[k]?.trim()?.replace(',', '.')?.toDoubleOrNull()
    private fun Map<String, String>.req(k: String): Double = d(k) ?: throw CommandException("Parameter '$k' is required (number)")
    private fun Map<String, String>.bool(k: String, def: Boolean): Boolean = this[k]?.trim()?.lowercase()?.let { it == "true" || it == "1" || it == "on" || it == "yes" } ?: def

    fun execute(command: String, p: Map<String, String>): JSONObject {
        val cmd = command.trim()
        when (cmd.lowercase(Locale.US)) {
            "state", "status" -> return stateJson()
            "help" -> return JSONObject().put("ok", true).put("commands", JSONArray(HELP.keys.toList())).put("help", JSONObject(HELP as Map<*, *>))
            "setposition", "position", "teleport" -> c.setPosition(
                LatLon(p.req("lat"), p.req("lon")), p.d("altitude"), p.d("heading"), p.d("speedKmh"), p["label"],
            )
            "stream" -> {
                p.d("interval")?.let { c.setInterval(it) }
                c.setStreaming(p.bool("on", true))
            }
            "interval" -> c.setInterval(p.req("seconds"))
            "route", "calculateroute" -> {
                val dest = LatLon(p.req("destLat"), p.req("destLon"))
                val via = if (p.d("viaLat") != null) listOf(PlanStop("Via", LatLon(p.req("viaLat"), p.req("viaLon")))) else emptyList()
                val start = if (p.d("startLat") != null) PlanStop("Start", LatLon(p.req("startLat"), p.req("startLon"))) else null
                c.setPlan { RoutePlan(start, via, PlanStop(p["label"] ?: "Destination", dest)) }
                c.calculateRoute(autoStart = p.bool("start", false))
            }
            "startdrive", "drive", "start" -> c.startDrive()
            "loadtrace", "trace" -> {
                c.loadTrace(p["name"] ?: throw CommandException("Parameter 'name' is required"), p.bool("timed", true), p.bool("start", false))
            }
            "loadroute" -> {
                c.loadSavedRoute(p["name"] ?: throw CommandException("Parameter 'name' is required"), p.bool("start", false))
            }
            "pause" -> c.setPaused(true)
            "resume", "play" -> c.setPaused(false)
            "togglepause" -> c.togglePause()
            "stop", "stopdrive" -> c.stopDrive()
            "restart" -> c.restartDrive()
            "seek" -> c.seekFraction((p.d("fraction") ?: (p.req("percent") / 100.0)))
            "skip", "skipmaneuver" -> c.skipManeuver()
            "multiplier", "timescale" -> c.setMultiplier(p.req("value"))
            "speed" -> c.setSpeedOverride(p.d("kmh"))
            "speedmode" -> c.setSpeedMode(SpeedMode.valueOf((p["mode"] ?: "LIMITS").uppercase(Locale.US)), p.d("kmh"))
            "endbehavior" -> c.setEndBehavior(EndBehavior.valueOf((p["value"] ?: "STOP").uppercase(Locale.US)))
            "deviate" -> c.deviate()
            "wrongway", "uturn" -> c.wrongWay(p.d("meters") ?: 300.0)
            "stopfor", "hold" -> c.stopFor(p.d("seconds") ?: 20.0)
            "tunnel", "outage" -> c.tunnel(p.d("seconds") ?: 20.0)
            "jump" -> c.jump(p.d("meters") ?: 500.0)
            "drift" -> c.drift(p.d("meters") ?: 30.0)
            "spike" -> c.spike(p.d("meters") ?: 50.0)
            "staletime" -> c.staleTime()
            "bearingflip" -> c.bearingFlip()
            "invalidfix" -> c.invalidFix()
            "reroutevia", "via" -> c.rerouteVia(LatLon(p.req("lat"), p.req("lon")))
            "mark" -> c.mark(p["text"] ?: "mark")
            "degrade" -> {
                p["preset"]?.let { c.applyPreset(it) }
                c.setDegrade { d ->
                    d.copy(
                        enabled = p.bool("enabled", d.enabled || p["preset"] != null && !p["preset"].equals("off", true)),
                        noiseSigmaM = p.d("noise") ?: d.noiseSigmaM,
                        biasDriftMps = p.d("bias") ?: d.biasDriftMps,
                        reportedAccuracyM = p.d("accuracy") ?: d.reportedAccuracyM,
                        jitterMs = p.d("jitter") ?: d.jitterMs,
                        dropoutPct = p.d("dropout") ?: d.dropoutPct,
                    )
                }
            }
            "scenario", "runscenario" -> {
                val name = p["name"] ?: throw CommandException("Parameter 'name' is required")
                c.runScenario(c.storage.loadScenario(name), (p.d("repeats") ?: 0.0).toInt())
            }
            "stopscenario" -> c.stopScenario()
            "record" -> if (p.bool("on", true)) c.startRecording(p["label"] ?: "remote") else c.stopRecording()
            "manual" -> c.startManual()
            "manualcontrol", "steer" -> c.manualControl(p.d("kmh"), p.d("steer"))
            "shutdown", "exit" -> c.shutdown()
            else -> throw CommandException("Unknown command '$command'. Use 'help'.")
        }
        return JSONObject().put("ok", true).put("command", cmd)
    }

    fun stateJson(): JSONObject {
        val s = c.snapshot()
        val v = s.vehicle
        return JSONObject().apply {
            put("ok", true)
            put("sessionActive", s.sessionActive)
            put("streaming", s.streaming)
            put("intervalS", s.intervalS)
            put("multiplier", s.multiplier)
            put("mode", v.mode.name)
            put("paused", v.paused)
            put("lat", v.position.lat)
            put("lon", v.position.lon)
            put("altitudeM", v.altitudeM)
            put("speedKmh", v.speedMps * 3.6)
            put("headingDeg", v.bearingDeg)
            put("accelMps2", v.accelMps2)
            put("distanceM", v.distanceM)
            put("routeLengthM", v.routeLengthM)
            put("progressPct", v.progress * 100)
            v.speedLimitKmh?.let { put("speedLimitKmh", it) }
            v.roadClass?.let { put("roadClass", it) }
            put("inTunnel", v.inTunnel)
            v.nextManeuver?.let { put("nextManeuver", it.instruction); put("nextManeuverDistM", v.distToManeuverM) }
            put("gnssState", s.gnssState.name)
            put("fixesSent", s.fixesSent)
            put("lastFixAgeMs", if (s.lastFixWallMs > 0) System.currentTimeMillis() - s.lastFixWallMs else -1)
            put("mockAllowed", s.mockAllowed)
            put("outputs", JSONArray().apply { s.outputs.forEach { o -> put(JSONObject().put("name", o.name).put("ok", o.ok).put("error", o.error ?: JSONObject.NULL)) } })
            put("recording", s.recording ?: JSONObject.NULL)
            put("scenario", s.scenarioName ?: JSONObject.NULL)
            put("scenarioStep", s.scenarioStep)
            put("scenarioTotal", s.scenarioTotal)
            put("routeName", s.route?.name ?: s.planRoute?.name ?: JSONObject.NULL)
            put("planReady", s.planRoute != null)
            put("degradePreset", if (s.degrade.enabled) s.degrade.preset else "Off")
            put("message", s.message ?: JSONObject.NULL)
            s.route?.let { r ->
                // Down-sampled geometry for the web remote's mini map.
                val step = maxOf(1, r.points.size / 300)
                put("routeGeometry", JSONArray().apply { r.points.filterIndexed { i, _ -> i % step == 0 || i == r.points.size - 1 }.forEach { put(JSONArray().put(it.lat).put(it.lon)) } })
            }
        }
    }

    companion object {
        val HELP: Map<String, String> = linkedMapOf(
            "state" to "Current state as JSON",
            "setPosition" to "lat, lon, [heading, speedKmh, altitude, label] — static position",
            "stream" to "on=true|false, [interval=seconds] — periodic sending",
            "interval" to "seconds — update interval (0.05–10)",
            "route" to "destLat, destLon, [viaLat, viaLon, startLat, startLon, start=true] — calculate route",
            "startDrive" to "Start driving the calculated/imported route",
            "loadTrace" to "name (file in import/), [timed=true, start=true]",
            "loadRoute" to "name (saved route), [start=true]",
            "pause / resume / togglePause / stop / restart / skip" to "Playback control",
            "seek" to "fraction=0..1 or percent=0..100",
            "multiplier" to "value — time multiplier",
            "speed" to "kmh — speed override (omit to clear)",
            "speedMode" to "mode=CONSTANT|LIMITS|REALISTIC, [kmh]",
            "endBehavior" to "value=STOP|LOOP|REVERSE",
            "deviate" to "Leave the route at the next turn",
            "wrongWay" to "meters — U-turn and drive back",
            "stopFor" to "seconds — stop (traffic)",
            "tunnel" to "seconds — GNSS outage",
            "jump" to "meters — jump along route",
            "drift" to "meters — drift off road and back",
            "spike / staleTime / bearingFlip / invalidFix" to "One-shot GNSS faults",
            "rerouteVia" to "lat, lon — detour via point",
            "degrade" to "preset=Open sky|Urban canyon|Bad antenna|Off or enabled, noise, bias, accuracy, jitter, dropout",
            "scenario" to "name, [repeats] — run scenario",
            "stopScenario" to "Stop running scenario",
            "record" to "on=true|false, [label] — CSV/GPX log",
            "mark" to "text — mark event in log",
            "manual / manualControl" to "Start manual drive / kmh, steer (deg/s)",
            "shutdown" to "Stop everything and remove mock providers",
        )
    }
}
