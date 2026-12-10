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
    lateinit var runs: com.harnessmobile.app.agent.RunHistory
        private set
    lateinit var shortcuts: com.harnessmobile.app.agent.ShortcutStore
        private set
    lateinit var visual: com.harnessmobile.app.data.VisualMemoryStore
        private set

    override fun onCreate() {
        super.onCreate()
        settings = SettingsRepository(this)
        updater = Updater(this)
        memory = MemoryStore(File(filesDir, "memory.json"))
        visual = com.harnessmobile.app.data.VisualMemoryStore(File(filesDir, "visual"))
        schedule = ScheduleStore(File(filesDir, "schedule.json"))
        linux = LinuxEnvironment(this)
        browser = HeadlessBrowser(this)
        shortcuts = com.harnessmobile.app.agent.ShortcutStore(File(filesDir, "shortcuts.json"))
        shortcuts.onChange = { com.harnessmobile.app.ui.DigitWidget.refresh(this) }
        session = AgentSession(this)
        runs = com.harnessmobile.app.agent.RunHistory(this)
        // Alarms survive app restarts but not every OS update or restore; re-arm them whenever the process starts.
        Scheduler.rescheduleAll(this, catchUp = false)
    }
}
