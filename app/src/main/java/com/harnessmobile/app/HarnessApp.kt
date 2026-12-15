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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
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
    lateinit var lessons: com.harnessmobile.app.data.LessonStore
        private set
    lateinit var pc: com.harnessmobile.app.pc.PcLink
        private set

    override fun onCreate() {
        super.onCreate()
        settings = SettingsRepository(this)
        com.harnessmobile.app.llm.OnDeviceModels.appContext = this
        updater = Updater(this)
        memory = MemoryStore(File(filesDir, "memory.json"))
        visual = com.harnessmobile.app.data.VisualMemoryStore(File(filesDir, "visual"))
        lessons = com.harnessmobile.app.data.LessonStore(File(filesDir, "lessons.json"))
        pc = com.harnessmobile.app.pc.PcLink(settings)
        schedule = ScheduleStore(File(filesDir, "schedule.json"))
        linux = LinuxEnvironment(this)
        browser = HeadlessBrowser(this)
        shortcuts = com.harnessmobile.app.agent.ShortcutStore(File(filesDir, "shortcuts.json"))
        shortcuts.onChange = { com.harnessmobile.app.ui.DigitWidget.refresh(this) }
        session = AgentSession(this)
        runs = com.harnessmobile.app.agent.RunHistory(this)
        // The routines widget redraws whenever the list or its state changes, from the app, the agent or a backup.
        kotlinx.coroutines.MainScope().launch {
            settings.settings.map { s -> s.routines.map { Triple(it.id, it.name, it.enabled) } }.distinctUntilChanged()
                .collect { runCatching { com.harnessmobile.app.ui.RoutinesWidget.refresh(this@HarnessApp) } }
        }
        // Alarms survive app restarts but not every OS update or restore; re-arm them whenever the process starts.
        Scheduler.rescheduleAll(this, catchUp = false)
        // The on-device model holds hundreds of MB: free it once neither the main nor the backup model is the local one.
        kotlinx.coroutines.MainScope().launch {
            settings.settings.map { s ->
                s.providers.any { (it.id == s.activeProviderId || it.id == s.fallbackProviderId) && it.kind == com.harnessmobile.app.llm.ProviderKind.ON_DEVICE }
            }.distinctUntilChanged().collect { needed ->
                if (!needed && com.harnessmobile.app.llm.OnDeviceClient.loaded) launch(kotlinx.coroutines.Dispatchers.IO) { com.harnessmobile.app.llm.OnDeviceClient.release() }
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Android is short of memory and Digit is in the background: drop the local model unless a task is using it.
        if (level >= TRIM_MEMORY_BACKGROUND && ::session.isInitialized && !session.running.value && com.harnessmobile.app.llm.OnDeviceClient.loaded) {
            kotlinx.coroutines.MainScope().launch(kotlinx.coroutines.Dispatchers.IO) { com.harnessmobile.app.llm.OnDeviceClient.release() }
        }
    }
}
