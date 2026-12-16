package com.possim.sim

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import com.possim.sim.data.SettingsRepository
import com.possim.sim.data.Storage
import com.possim.sim.engine.CommandDispatcher
import com.possim.sim.engine.SimController
import com.possim.sim.net.Http
import com.possim.sim.service.SimService
import okhttp3.OkHttpClient
import org.maplibre.android.MapLibre
import org.maplibre.android.module.http.HttpRequestUtil

open class PosSimApp : Application() {
    lateinit var settings: SettingsRepository
        private set
    lateinit var storage: Storage
        private set
    lateinit var http: Http
        private set
    lateinit var controller: SimController
        private set
    lateinit var commands: CommandDispatcher
        private set

    val userAgent: String
        get() {
            val contact = settings.value.userAgentContact.trim()
            return "PosSim/${BuildConfig.VERSION_NAME} (Android Automotive position simulator${if (contact.isNotEmpty()) "; $contact" else ""})"
        }

    override fun onCreate() {
        super.onCreate()
        instance = this
        settings = SettingsRepository(this)
        storage = Storage(this)
        http = Http({ userAgent }, cacheDir)
        initMapRenderer()
        createChannels()
        controller = SimController(this, settings, storage, http)
        commands = CommandDispatcher(controller)
        controller.onSessionActiveChanged = { active -> if (active) SimService.start(this) }
    }

    /** Initialises MapLibre (native). Overridden in JVM tests, where native code is unavailable. */
    protected open fun initMapRenderer() {
        MapLibre.getInstance(this)
        // Tile requests must identify the app too (OSM tile usage policy).
        HttpRequestUtil.setOkHttpClient(
            OkHttpClient.Builder().addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().header("User-Agent", userAgent).build())
            }.build(),
        )
    }

    private fun createChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_STATUS, getString(R.string.channel_status), NotificationManager.IMPORTANCE_LOW).apply {
                description = getString(R.string.channel_status_desc)
                setShowBadge(false)
            },
        )
    }

    companion object {
        const val CHANNEL_STATUS = "status"
        lateinit var instance: PosSimApp
            private set
    }
}
