package com.harnessmobile.app.agent

import com.harnessmobile.app.HarnessApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Every request the agent ran on this phone, kept as a trace in files/runs/<id>/trace.json. Nothing is uploaded;
 * the history and the per-model scoreboard read from here.
 */
class RunHistory(app: HarnessApp) {
    val store = TraceStore(File(app.filesDir, "runs"))
    private val _version = MutableStateFlow(0L)
    /** Bumped on every change: the UI re-reads the list when it moves. */
    val version: StateFlow<Long> = _version.asStateFlow()
    @Volatile var runs: List<RunSummary> = emptyList(); private set

    init {
        // Up to 0.8.1 the app had a sandbox with fake apps and made-up data; none of it stays on the phone.
        File(app.filesDir, "sandbox").deleteRecursively()
        app.deleteSharedPreferences("sandbox")
        runCatching { prune(store.root) }
        refresh()
    }

    /** Keeps the history small: runs older than 30 days go, and past 200 MB the oldest runs' prints go first. */
    private fun prune(root: File, now: Long = System.currentTimeMillis()) {
        val dirs = root.listFiles { f -> f.isDirectory }.orEmpty().sortedBy { it.name }
        dirs.filter { now - it.lastModified() > 30L * 24 * 3_600_000 }.forEach { it.deleteRecursively() }
        var total = root.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        for (d in root.listFiles { f -> f.isDirectory }.orEmpty().sortedBy { it.name }) {
            if (total <= 200L * 1024 * 1024) break
            val frames = File(d, "frames")
            total -= frames.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            frames.deleteRecursively()
        }
    }

    fun save(trace: RunTrace) { store.save(trace); refresh() }

    fun delete(id: String) { store.delete(id); refresh() }

    fun setVerdict(id: String, verdict: String?) { store.setVerdict(id, verdict); refresh() }

    fun raw(id: String): String? = store.raw(id)

    fun scoreboard(): List<ScoreRow> = Scoreboard.compute(runs)

    /** Dollars spent today (local time) by finished runs, for the daily limit. */
    fun spentToday(): Double {
        val start = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
        return runs.filter { it.startedAt >= start }.sumOf { it.costUsd }
    }

    fun refresh() { runs = store.list(); _version.value = _version.value + 1 }

    companion object {
        fun newId(): String = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + "-" +
            java.util.UUID.randomUUID().toString().take(4)
    }
}
