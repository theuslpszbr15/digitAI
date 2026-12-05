package com.harnessmobile.app

import android.app.Application
import com.harnessmobile.app.agent.AgentSession
import com.harnessmobile.app.data.AppUpdater
import com.harnessmobile.app.data.MemoryStore
import com.harnessmobile.app.data.SettingsRepository
import com.harnessmobile.app.device.HeadlessBrowser
import java.io.File

class HarnessApp : Application() {
    lateinit var settings: SettingsRepository
        private set
    lateinit var memory: MemoryStore
        private set
    lateinit var browser: HeadlessBrowser
        private set
    lateinit var session: AgentSession
        private set
    lateinit var updater: AppUpdater
        private set

    override fun onCreate() {
        super.onCreate()
        settings = SettingsRepository(this)
        memory = MemoryStore(File(filesDir, "memory.json"))
        browser = HeadlessBrowser(this)
        session = AgentSession(this)
        updater = AppUpdater(this)
    }
}
