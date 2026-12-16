package com.possim.sim.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.possim.sim.PosSimApp
import org.json.JSONObject

/**
 * ADB control: `adb shell am broadcast -a com.possim.sim.COMMAND --es cmd setPosition --ed lat 48.1 --ed lon 11.5`
 * Protected by android.permission.DUMP, which the adb shell holds but ordinary apps cannot get.
 * The JSON result is returned as the broadcast's result data (printed by `am broadcast`).
 */
class CommandReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as PosSimApp
        val cmd = intent.getStringExtra("cmd")
        val result = if (cmd == null) {
            JSONObject().put("ok", false).put("error", "Missing --es cmd <command>. Try --es cmd help")
        } else try {
            app.commands.execute(cmd, extrasToParams(intent))
        } catch (e: Exception) {
            JSONObject().put("ok", false).put("error", e.message ?: e.javaClass.simpleName)
        }
        if (!SimService.running && cmd != null && cmd.lowercase() !in setOf("state", "status", "help")) {
            if (!SimService.start(context)) {
                result.put("warning", "Background start of the PosSim service was refused by Android. Use: adb shell am start-foreground-service -n ${context.packageName}/.service.SimService -a com.possim.sim.COMMAND --es cmd <command> …, or open the app once.")
            }
        }
        Log.i("PosSim.Cmd", "$cmd -> $result")
        if (isOrderedBroadcast) resultData = result.toString()
    }

    companion object {
        fun extrasToParams(intent: Intent): Map<String, String> {
            val out = HashMap<String, String>()
            val b = intent.extras ?: return out
            for (k in b.keySet()) {
                if (k == "cmd") continue
                @Suppress("DEPRECATION")
                b.get(k)?.let { out[k] = it.toString() }
            }
            return out
        }
    }
}

/** Restores the last session after a reboot / user switch, if enabled. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_USER_UNLOCKED -> {}
            else -> return
        }
        val app = context.applicationContext as PosSimApp
        val s = app.settings.value
        when {
            s.autoResume && s.lastSessionActive -> {
                app.controller.resumeLastSession()
                SimService.start(context)
            }
            s.remoteEnabled -> SimService.start(context)
        }
    }
}
