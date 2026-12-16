package com.possim.sim.remote

import android.util.Log
import android.content.Context
import com.possim.sim.data.SettingsRepository
import com.possim.sim.data.Storage
import com.possim.sim.engine.CommandDispatcher
import fi.iki.elonen.NanoHTTPD
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.URLDecoder
import java.security.MessageDigest

/**
 * Local REST API + web remote page. All /api calls require the token from Settings › Remote
 * (query `t=` or header `X-PosSim-Token`). Intended for a trusted lab network.
 */
class RemoteServer(
    private val context: Context,
    private val settings: SettingsRepository,
    private val commands: CommandDispatcher,
    private val storage: Storage,
    port: Int,
) : NanoHTTPD(port) {

    fun startServer() = start(SOCKET_READ_TIMEOUT, true)

    private fun authorized(s: IHTTPSession): Boolean {
        val given = s.headers["x-possim-token"] ?: s.parameters["t"]?.firstOrNull() ?: return false
        val expected = settings.value.remoteToken
        return MessageDigest.isEqual(given.toByteArray(), expected.toByteArray())
    }

    private fun json(o: Any, status: Response.Status = Response.Status.OK): Response =
        newFixedLengthResponse(status, "application/json; charset=utf-8", o.toString()).apply {
            addHeader("Cache-Control", "no-store")
        }

    private fun error(status: Response.Status, msg: String) = json(JSONObject().put("ok", false).put("error", msg), status)

    override fun serve(session: IHTTPSession): Response = try {
        route(session)
    } catch (e: Exception) {
        Log.w(TAG, "request failed", e)
        error(Response.Status.INTERNAL_ERROR, e.message ?: e.javaClass.simpleName)
    }

    private fun readBody(s: IHTTPSession): ByteArray {
        val len = s.headers["content-length"]?.toIntOrNull() ?: return ByteArray(0)
        require(len <= MAX_UPLOAD) { "Upload too large (max ${MAX_UPLOAD / 1024 / 1024} MB)" }
        val out = ByteArrayOutputStream(len)
        val buf = ByteArray(16 * 1024)
        var remaining = len
        while (remaining > 0) {
            val n = s.inputStream.read(buf, 0, minOf(buf.size, remaining))
            if (n < 0) break
            out.write(buf, 0, n)
            remaining -= n
        }
        return out.toByteArray()
    }

    private fun route(s: IHTTPSession): Response {
        val uri = s.uri.trimEnd('/').ifEmpty { "/" }
        if (uri == "/" || uri == "/index.html") {
            val html = context.assets.open("web/index.html").bufferedReader().use { it.readText() }
            return newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", html)
        }
        if (!uri.startsWith("/api/")) return error(Response.Status.NOT_FOUND, "Not found")
        if (!authorized(s)) return error(Response.Status.UNAUTHORIZED, "Missing or wrong token")

        val params = HashMap<String, String>()
        s.parameters.forEach { (k, v) -> if (k != "t" && v.isNotEmpty()) params[k] = v.first() }
        return when {
            uri == "/api/state" -> json(commands.stateJson())
            uri == "/api/help" -> json(commands.execute("help", emptyMap()))
            uri.startsWith("/api/cmd/") -> {
                val cmd = URLDecoder.decode(uri.removePrefix("/api/cmd/"), "UTF-8")
                if (s.method == Method.POST) {
                    val body = readBody(s)
                    if (body.isNotEmpty()) {
                        val o = JSONObject(String(body, Charsets.UTF_8))
                        o.keys().forEach { k -> params[k] = o.get(k).toString() }
                    }
                }
                try {
                    json(commands.execute(cmd, params))
                } catch (e: Exception) {
                    error(Response.Status.BAD_REQUEST, e.message ?: "Bad request")
                }
            }
            uri == "/api/files" -> json(JSONObject().apply {
                put("import", JSONArray(storage.listImports().map { it.name }))
                put("routes", JSONArray(storage.listRoutes().map { it.displayName }))
                put("scenarios", JSONArray(storage.listScenarios().map { it.displayName }))
                put("logs", JSONArray(storage.listLogs().map { it.name }))
                put("ok", true)
            })
            uri == "/api/upload" && s.method == Method.POST -> {
                val name = params["name"] ?: return error(Response.Status.BAD_REQUEST, "name required")
                val f = storage.saveImport(name, readBody(s))
                json(JSONObject().put("ok", true).put("saved", f.parentFile?.name + "/" + f.name))
            }
            uri.startsWith("/api/logs/") -> {
                val name = File(URLDecoder.decode(uri.removePrefix("/api/logs/"), "UTF-8")).name
                val f = File(storage.logsDir, name)
                if (!f.isFile) return error(Response.Status.NOT_FOUND, "No such log")
                val mime = if (name.endsWith(".gpx")) "application/gpx+xml" else "text/csv"
                newFixedLengthResponse(Response.Status.OK, mime, FileInputStream(f), f.length()).apply {
                    addHeader("Content-Disposition", "attachment; filename=\"$name\"")
                }
            }
            else -> error(Response.Status.NOT_FOUND, "Unknown endpoint")
        }
    }

    companion object {
        private const val TAG = "PosSim.Remote"
        private const val MAX_UPLOAD = 20 * 1024 * 1024

        /** Non-loopback IPv4 addresses of this device, for display in Settings. */
        fun localAddresses(): List<String> = try {
            NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>().map { it.hostAddress ?: "" }.filter { it.isNotEmpty() }
        } catch (_: Exception) { emptyList() }
    }
}
