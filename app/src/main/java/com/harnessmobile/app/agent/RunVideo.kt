package com.harnessmobile.app.agent

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File

/**
 * Replay of a run as a video: every saved print in order, each with a caption bar saying which step it is and what
 * the agent did ("Passo 4 · Tocou em “Enviar”"), failed steps in red, so you can see where it went wrong.
 */
object RunVideo {
    /** One shown picture: frame file, the step it belongs to and whether it is before or after the action. */
    data class Shot(val file: String, val step: Int, val after: Boolean)

    /** What the agent did in [s], in words. Sensitive values are masked like everywhere else. */
    fun caption(s: TraceStep): String {
        val a = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(s.args) as? kotlinx.serialization.json.JsonObject }.getOrNull()
        fun arg(k: String) = (a?.get(k) as? kotlinx.serialization.json.JsonPrimitive)?.content?.let { com.harnessmobile.app.tools.SensitiveData.mask(it) }?.take(40)
        val what = when (s.tool) {
            "open_app" -> "Abriu ${arg("app") ?: "um app"}"
            "find_and_tap" -> "Tocou em “${arg("text")}”"
            "tap_element" -> "Tocou no item ${arg("index")}"
            "tap" -> "Tocou em ${arg("x")}, ${arg("y")}"
            "type_text" -> "Digitou “${arg("text")}”"
            "scroll" -> "Rolou ${if (arg("direction") == "up") "para cima" else "para baixo"}"
            "swipe", "swipe_on" -> "Deslizou"
            "press_key" -> "Apertou ${arg("key")}"
            "open_url" -> "Abriu ${arg("url")}"
            "wait_for_text" -> "Esperou “${arg("text")}”"
            "screenshot" -> "Olhou a tela"
            else -> s.tool
        }
        val tail = when {
            s.decision == "negado" -> " · você negou"
            s.decision == "bloqueado" -> " · bloqueado"
            s.error -> " · falhou: ${s.output.orEmpty().removePrefix("ERRO: ").take(60)}"
            else -> ""
        }
        return "Passo ${s.n} · $what$tail"
    }

    /** Frame names "<order>-s<step><b|a>.jpg" in recording order. */
    fun shots(names: List<String>): List<Shot> = names.sorted().mapNotNull { n ->
        Regex("""-s(\d+)([ba])\.jpg$""").find(n)?.let { Shot(n, it.groupValues[1].toInt(), it.groupValues[2] == "a") }
    }

    /** Draws the caption under the picture: the frame grows by a bar, so nothing on screen is covered. */
    fun captioned(src: Bitmap, text: String, error: Boolean, width: Int): Bitmap {
        val h = (src.height * width.toFloat() / src.width).toInt()
        val bar = (width * 0.11f).toInt().coerceAtLeast(40)
        val out = Bitmap.createBitmap(width, (h + bar + 1) and 1.inv(), Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(Color.parseColor(if (error) "#3A1616" else "#161616"))
        c.drawBitmap(Bitmap.createScaledBitmap(src, width, h, true), 0f, 0f, null)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (error) Color.parseColor("#F28B82") else Color.WHITE; textSize = bar * 0.36f }
        var t = text
        while (t.length > 4 && p.measureText(t) > width - bar * 0.5f) t = t.dropLast(2)
        if (t != text) t = t.dropLast(1) + "…"
        c.drawText(t, bar * 0.25f, h + bar * 0.62f, p)
        return out
    }

    /**
     * Encodes the run's prints as an H.264 MP4 at [fps], each print held [holdFrames] frames. Returns false when there
     * is nothing to encode. Uses the phone's hardware encoder through MediaCodec; no extra library.
     */
    fun mp4(dir: File, trace: RunTrace, out: File, width: Int = 480, fps: Int = 10, holdFrames: Int = 12): Boolean {
        val shots = shots(dir.listFiles { f -> f.extension == "jpg" }.orEmpty().map { it.name })
        if (shots.isEmpty()) return false
        val byStep = trace.steps.associateBy { it.n }
        val frames = shots.mapNotNull { s ->
            val bmp = BitmapFactory.decodeFile(File(dir, s.file).path) ?: return@mapNotNull null
            val step = byStep[s.step]
            val text = (step?.let(::caption) ?: "Passo ${s.step}") + if (s.after) "" else " (antes)"
            captioned(bmp, text, step?.error == true || step?.decision == "negado" || step?.decision == "bloqueado", width)
        }
        if (frames.isEmpty()) return false
        val w = width and 1.inv()
        val h = frames.maxOf { it.height } and 1.inv()
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, 1_500_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        val muxer = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var track = -1
        val info = MediaCodec.BufferInfo()
        val total = frames.size * holdFrames + holdFrames * 2 // the last picture stays longer
        val argb = IntArray(w * h)
        var sent = 0
        var done = false
        try {
            while (!done) {
                if (sent <= total) {
                    val inIndex = codec.dequeueInputBuffer(10_000)
                    if (inIndex >= 0) {
                        if (sent == total) {
                            codec.queueInputBuffer(inIndex, 0, 0, sent * 1_000_000L / fps, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        } else {
                            val frame = frames[(sent / holdFrames).coerceAtMost(frames.lastIndex)]
                            if (sent % holdFrames == 0 || sent / holdFrames > frames.lastIndex) {
                                java.util.Arrays.fill(argb, Color.parseColor("#161616"))
                                frame.getPixels(argb, 0, w, 0, 0, minOf(w, frame.width), minOf(h, frame.height))
                            }
                            val image = codec.getInputImage(inIndex)!!
                            writeYuv(image, argb, w, h)
                            codec.queueInputBuffer(inIndex, 0, w * h * 3 / 2, sent * 1_000_000L / fps, 0)
                        }
                        sent++
                    }
                }
                when (val outIndex = codec.dequeueOutputBuffer(info, 10_000)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> { track = muxer.addTrack(codec.outputFormat); muxer.start() }
                    in 0..Int.MAX_VALUE -> {
                        val buf = codec.getOutputBuffer(outIndex)!!
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                        if (info.size > 0 && track >= 0) muxer.writeSampleData(track, buf, info)
                        codec.releaseOutputBuffer(outIndex, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) done = true
                    }
                }
            }
        } finally {
            runCatching { codec.stop() }; codec.release()
            runCatching { if (track >= 0) muxer.stop() }; muxer.release()
        }
        return true
    }

    /** ARGB → YUV 4:2:0 into whatever plane layout the encoder gave (planar or semi-planar). */
    private fun writeYuv(image: android.media.Image, argb: IntArray, w: Int, h: Int) {
        val (yp, up, vp) = image.planes
        for (j in 0 until h) for (i in 0 until w) {
            val c = argb[j * w + i]
            val r = (c shr 16) and 0xff; val g = (c shr 8) and 0xff; val b = c and 0xff
            yp.buffer.put(j * yp.rowStride + i * yp.pixelStride, (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).toByte())
            if (j % 2 == 0 && i % 2 == 0) {
                val u = ((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128
                val v = ((112 * r - 94 * g - 18 * b + 128) shr 8) + 128
                up.buffer.put((j / 2) * up.rowStride + (i / 2) * up.pixelStride, u.toByte())
                vp.buffer.put((j / 2) * vp.rowStride + (i / 2) * vp.pixelStride, v.toByte())
            }
        }
    }
}
