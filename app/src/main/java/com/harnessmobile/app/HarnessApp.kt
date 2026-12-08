package com.harnessmobile.app

import android.app.Application
import com.harnessmobile.app.agent.AgentSession
import com.harnessmobile.app.data.MemoryStore
import com.harnessmobile.app.data.SettingsRepository
import com.harnessmobile.app.device.HeadlessBrowser
import com.harnessmobile.app.linux.LinuxEnvironment
import com.harnessmobile.app.schedule.ScheduleStore
import com.harnessmobile.app.schedule.Scheduler
import com.harnessmobile.app.update.Updater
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
    lateinit var schedule: ScheduleStore
        private set
    lateinit var linux: LinuxEnvironment
        private set
    lateinit var updater: Updater
        private set
    lateinit var sandbox: com.harnessmobile.app.sandbox.SandboxSession
        private set

    override fun onCreate() {
        super.onCreate()
        settings = SettingsRepository(this)
        updater = Updater(this)
        memory = MemoryStore(File(filesDir, "memory.json"))
        schedule = ScheduleStore(File(filesDir, "schedule.json"))
        linux = LinuxEnvironment(this)
        browser = HeadlessBrowser(this)
        session = AgentSession(this)
        sandbox = com.harnessmobile.app.sandbox.SandboxSession(this)
        // Alarms survive app restarts but not every OS update or restore; re-arm them whenever the process starts.
        Scheduler.rescheduleAll(this, catchUp = false)
    }
}
