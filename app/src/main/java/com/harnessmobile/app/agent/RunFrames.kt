package com.harnessmobile.app.agent

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File

/**
 * Replay of a run: when "Gravar prints das tarefas" is on, a small masked screenshot is kept after every action that
 * changes the screen (files/runs/<id>/frames, never uploaded), and [gif] stitches them into an animated GIF.
 */
object RunFrames {
    const val MAX_FRAMES = 120
    private const val WIDTH = 360

    /** Tools after which the screen is worth a frame. */
    val SCREEN_CHANGERS = setOf(
        "tap", "tap_element", "find_and_tap", "type_text", "swipe", "swipe_on", "scroll", "press_key", "open_app", "open_url",
        "open_settings", "close_app", "wait_for_text", "screenshot",
    )

    fun dir(store: TraceStore, id: String) = File(store.dir(id), "frames")

    fun count(store: TraceStore, id: String): Int = dir(store, id).listFiles { f -> f.extension == "jpg" }?.size ?: 0

    /** Frame files are "<order>.jpg" or "<order>-s<step><b|a>.jpg" (before/after step n). */
    @Synchronized fun save(store: TraceStore, id: String, jpeg: ByteArray, tag: String? = null) {
        val d = dir(store, id).apply { mkdirs() }
        val n = count(store, id)
        if (n >= MAX_FRAMES) return
        File(d, "%03d".format(n) + (tag?.let { "-$it" } ?: "") + ".jpg").writeBytes(jpeg)
    }

    /** Step number → (before, after) frame file names, for the checklist in Execuções. */
    fun byStep(store: TraceStore, id: String): Map<Int, Pair<String?, String?>> {
        val tagged = dir(store, id).listFiles { f -> f.extension == "jpg" }.orEmpty().mapNotNull { f ->
            Regex("""-s(\d+)([ba])\.jpg$""").find(f.name)?.let { Triple(it.groupValues[1].toInt(), it.groupValues[2], f.name) }
        }
        return tagged.groupBy { it.first }.mapValues { (_, l) -> l.firstOrNull { it.second == "b" }?.third to l.firstOrNull { it.second == "a" }?.third }
    }

    fun frame(store: TraceStore, id: String, name: String): ByteArray? {
        require(Regex("""^[\w-]+\.jpg$""").matches(name)) { "nome inválido" }
        return File(dir(store, id), name).takeIf { it.isFile }?.readBytes()
    }

    /** One frame per second, the last one held longer; null when the run has no frames. */
    fun gif(store: TraceStore, id: String): ByteArray? {
        val files = dir(store, id).listFiles { f -> f.extension == "jpg" }?.sortedBy { it.name }.orEmpty()
        if (files.isEmpty()) return null
        val first = BitmapFactory.decodeFile(files[0].path) ?: return null
        val height = (first.height * WIDTH.toFloat() / first.width).toInt().coerceAtLeast(1)
        val writer = GifWriter(WIDTH, height)
        val pixels = IntArray(WIDTH * height)
        files.forEachIndexed { i, f ->
            val src = BitmapFactory.decodeFile(f.path) ?: return@forEachIndexed
            val scaled = Bitmap.createScaledBitmap(src, WIDTH, height, true)
            scaled.getPixels(pixels, 0, WIDTH, 0, 0, WIDTH, height)
            writer.frame(pixels, if (i == files.lastIndex) 2500 else 1000)
        }
        return writer.finish()
    }
}
