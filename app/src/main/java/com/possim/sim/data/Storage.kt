package com.possim.sim.data

import android.content.Context
import com.possim.sim.core.LatLon
import com.possim.sim.core.Route
import com.possim.sim.core.RouteJson
import com.possim.sim.core.Scenario
import com.possim.sim.core.Trace
import com.possim.sim.core.TraceParsers
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class SavedPlace(val name: String, val position: LatLon, val favorite: Boolean, val timeMs: Long = System.currentTimeMillis())

data class FileEntry(val name: String, val file: File?, val builtIn: Boolean = false) {
    val displayName: String get() = name.substringBeforeLast('.')
}

/**
 * File-based persistence. User-visible folders live in the app's external files dir so testers
 * can exchange files with `adb push/pull` without extra permissions:
 *   /sdcard/Android/data/<pkg>/files/{import,routes,scenarios,logs}
 */
class Storage(private val context: Context) {
    private fun ext(name: String): File =
        File(context.getExternalFilesDir(null) ?: context.filesDir, name).apply { mkdirs() }

    val importDir: File get() = ext("import")
    val routesDir: File get() = ext("routes")
    val scenariosDir: File get() = ext("scenarios")
    val logsDir: File get() = ext("logs")
    private val placesFile: File get() = File(context.filesDir, "places.json")

    // ----------------------------------------------------------- places
    @Synchronized
    fun places(): List<SavedPlace> = try {
        if (!placesFile.exists()) emptyList() else {
            val a = JSONArray(placesFile.readText())
            (0 until a.length()).map {
                val o = a.getJSONObject(it)
                SavedPlace(o.getString("name"), LatLon(o.getDouble("lat"), o.getDouble("lon")), o.optBoolean("fav"), o.optLong("t"))
            }
        }
    } catch (_: Exception) { emptyList() }

    @Synchronized
    private fun savePlaces(list: List<SavedPlace>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("name", it.name).put("lat", it.position.lat).put("lon", it.position.lon).put("fav", it.favorite).put("t", it.timeMs)) }
        atomicWrite(placesFile, a.toString())
    }

    @Synchronized
    fun addRecent(name: String, p: LatLon) {
        val list = places().toMutableList()
        list.removeAll { !it.favorite && it.position.format(5) == p.format(5) }
        list.add(0, SavedPlace(name, p, false))
        val recents = list.filter { !it.favorite }.take(20)
        savePlaces(list.filter { it.favorite } + recents)
    }

    @Synchronized
    fun addFavorite(name: String, p: LatLon) {
        val list = places().toMutableList()
        list.removeAll { it.favorite && it.position.format(5) == p.format(5) }
        list.add(0, SavedPlace(name, p, true))
        savePlaces(list)
    }

    @Synchronized
    fun removePlace(place: SavedPlace) {
        savePlaces(places().filterNot { it.position == place.position && it.favorite == place.favorite && it.name == place.name })
    }

    // ----------------------------------------------------------- routes
    fun listRoutes(): List<FileEntry> = routesDir.listFiles { f -> f.extension == "json" }
        ?.sortedByDescending { it.lastModified() }?.map { FileEntry(it.name, it) } ?: emptyList()

    fun saveRoute(route: Route, name: String): File {
        val f = File(routesDir, safeName(name) + ".json")
        atomicWrite(f, RouteJson.toJson(route.let { Route(it.points, it.attrs, it.maneuvers, it.stopDistances, name, it.source, it.elevations, it.durationS) }).toString())
        return f
    }

    fun loadRoute(name: String): Route {
        val f = File(routesDir, if (name.endsWith(".json")) name else "$name.json")
        return RouteJson.fromJson(JSONObject(f.readText()))
    }

    // ----------------------------------------------------------- imports
    fun listImports(): List<FileEntry> = importDir.listFiles { f -> f.isFile && f.extension.lowercase() in IMPORT_EXT }
        ?.sortedByDescending { it.lastModified() }?.map { FileEntry(it.name, it) } ?: emptyList()

    fun loadTrace(name: String): Trace {
        val f = File(importDir, File(name).name)
        require(f.exists()) { "File not found: ${f.name}" }
        return TraceParsers.parse(f.name, f.readBytes())
    }

    fun saveImport(name: String, bytes: ByteArray): File {
        val clean = File(name).name.replace(Regex("[^A-Za-z0-9._-]"), "_")
        require(clean.substringAfterLast('.', "").lowercase() in IMPORT_EXT + "json") { "Unsupported file type" }
        val target = if (clean.endsWith(".json") && String(bytes.take(400).toByteArray()).contains("possim-scenario")) File(scenariosDir, clean)
        else if (clean.endsWith(".json") && String(bytes.take(400).toByteArray()).contains("possim-route")) File(routesDir, clean)
        else File(importDir, clean)
        target.writeBytes(bytes)
        return target
    }

    // ----------------------------------------------------------- scenarios
    fun listScenarios(): List<FileEntry> {
        val builtIn = (context.assets.list("scenarios") ?: emptyArray()).filter { it.endsWith(".json") }
            .sorted().map { FileEntry(it, null, builtIn = true) }
        val user = scenariosDir.listFiles { f -> f.extension == "json" }?.sortedBy { it.name }?.map { FileEntry(it.name, it) } ?: emptyList()
        return user + builtIn.filter { b -> user.none { it.name == b.name } }
    }

    fun loadScenario(entry: FileEntry): Scenario {
        val text = entry.file?.readText() ?: context.assets.open("scenarios/${entry.name}").bufferedReader().use { it.readText() }
        return Scenario.fromJson(JSONObject(text))
    }

    fun loadScenario(name: String): Scenario {
        val n = if (name.endsWith(".json")) name else "$name.json"
        val e = listScenarios().firstOrNull { it.name.equals(n, true) || it.displayName.equals(name, true) }
            ?: throw IllegalArgumentException("Scenario not found: $name")
        return loadScenario(e)
    }

    fun saveScenario(s: Scenario): File {
        val f = File(scenariosDir, safeName(s.name) + ".json")
        atomicWrite(f, s.toJson().toString(2))
        return f
    }

    fun deleteScenario(entry: FileEntry) { entry.file?.delete() }

    // ----------------------------------------------------------- logs
    fun listLogs(): List<File> = logsDir.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() } ?: emptyList()

    companion object {
        val IMPORT_EXT = setOf("gpx", "kml", "geojson", "json", "nmea", "nma", "log", "csv", "txt")
        fun safeName(s: String) = s.trim().replace(Regex("[^A-Za-z0-9 ._-]"), "_").replace(' ', '_').take(60).ifEmpty { "unnamed" }
        fun atomicWrite(f: File, text: String) {
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        }
    }
}
