package com.harnessmobile.app.agent

import java.io.ByteArrayOutputStream

/**
 * Minimal animated GIF89a writer for the run replay: fixed 256-color palette (6×7×6 color cube + 4 grays), LZW
 * compression, loop forever. Takes plain ARGB pixel arrays so it runs on the JVM in tests and needs no library.
 */
class GifWriter(private val width: Int, private val height: Int) {
    private val out = ByteArrayOutputStream()
    private var frames = 0

    init {
        out.write("GIF89a".toByteArray())
        short(width); short(height)
        out.write(0xF7) // global color table, 8 bits per color, 256 entries
        out.write(0); out.write(0)
        for (i in 0 until 256) { val c = PALETTE[i]; out.write((c shr 16) and 0xFF); out.write((c shr 8) and 0xFF); out.write(c and 0xFF) }
        // NETSCAPE2.0: loop forever.
        out.write(byteArrayOf(0x21, 0xFF.toByte(), 0x0B) + "NETSCAPE2.0".toByteArray() + byteArrayOf(3, 1, 0, 0, 0))
    }

    /** Adds one frame of exactly width×height ARGB pixels, shown for [delayMs]. */
    fun frame(argb: IntArray, delayMs: Int) {
        require(argb.size == width * height) { "frame size" }
        val delay = (delayMs / 10).coerceIn(2, 65535)
        out.write(byteArrayOf(0x21, 0xF9.toByte(), 4, 0)); short(delay); out.write(0); out.write(0)
        out.write(0x2C); short(0); short(0); short(width); short(height); out.write(0)
        val indices = ByteArray(argb.size) { index(argb[it]).toByte() }
        lzw(indices)
        frames++
    }

    fun finish(): ByteArray { out.write(0x3B); return out.toByteArray() }

    val frameCount get() = frames

    private fun short(v: Int) { out.write(v and 0xFF); out.write((v shr 8) and 0xFF) }

    private fun lzw(data: ByteArray) {
        val minCode = 8
        out.write(minCode)
        val clear = 1 shl minCode
        val end = clear + 1
        val block = ByteArrayOutputStream()
        var bitBuf = 0; var bitCount = 0
        fun emit(code: Int, size: Int) {
            bitBuf = bitBuf or (code shl bitCount); bitCount += size
            while (bitCount >= 8) { block.write(bitBuf and 0xFF); bitBuf = bitBuf ushr 8; bitCount -= 8 }
        }
        val dict = HashMap<Int, Int>(8192)
        var next = end + 1
        var size = minCode + 1
        // Same order as the classic encoder: write the code, then widen once the next free code no longer fits.
        fun put(code: Int) {
            emit(code, size)
            if (code == clear) { size = minCode + 1 } else if (next > (1 shl size) - 1 && size < 12) size++
        }
        put(clear)
        var prefix = data[0].toInt() and 0xFF
        for (i in 1 until data.size) {
            val k = data[i].toInt() and 0xFF
            val key = (prefix shl 8) or k
            val found = dict[key]
            if (found != null) { prefix = found; continue }
            put(prefix)
            if (next < 4096) {
                dict[key] = next++
            } else {
                dict.clear(); next = end + 1; put(clear)
            }
            prefix = k
        }
        put(prefix)
        put(end)
        if (bitCount > 0) block.write(bitBuf and 0xFF)
        val bytes = block.toByteArray()
        var pos = 0
        while (pos < bytes.size) {
            val n = minOf(255, bytes.size - pos)
            out.write(n); out.write(bytes, pos, n); pos += n
        }
        out.write(0)
    }

    companion object {
        private val R = intArrayOf(0, 51, 102, 153, 204, 255)
        private val G = intArrayOf(0, 43, 85, 128, 170, 213, 255)
        private val B = intArrayOf(0, 51, 102, 153, 204, 255)
        val PALETTE = IntArray(256).also { p ->
            var i = 0
            for (r in R) for (g in G) for (b in B) p[i++] = (r shl 16) or (g shl 8) or b
            for (v in intArrayOf(34, 68, 187, 238)) p[i++] = (v shl 16) or (v shl 8) or v
        }

        private fun nearest(v: Int, steps: IntArray): Int = steps.indices.minBy { kotlin.math.abs(steps[it] - v) }

        fun index(argb: Int): Int {
            val r = (argb shr 16) and 0xFF; val g = (argb shr 8) and 0xFF; val b = argb and 0xFF
            return nearest(r, R) * 42 + nearest(g, G) * 6 + nearest(b, B)
        }
    }
}
