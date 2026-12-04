package com.harnessmobile.app

import android.app.Application
import com.harnessmobile.app.agent.AgentSession
import com.harnessmobile.app.data.SettingsRepository

class HarnessApp : Application() {
    lateinit var settings: SettingsRepository
        private set
    lateinit var session: AgentSession
        private set

    override fun onCreate() {
        super.onCreate()
        settings = SettingsRepository(this)
        session = AgentSession(this)
    }
}
