package com.harnessmobile.app.linux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files

class TarExtractorTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun entry(name: String, type: Char = '0', content: ByteArray = ByteArray(0), link: String = "", mode: Int = 420): ByteArray {
        val h = ByteArray(512)
        fun put(off: Int, text: String) = text.toByteArray().copyInto(h, off)
        put(0, name.take(100))
        put(100, "%07o".format(mode))
        put(124, "%011o".format(content.size))
        h[156] = type.code.toByte()
        put(157, link)
        put(257, "ustar")
        for (i in 148 until 156) h[i] = ' '.code.toByte()
        put(148, "%06o".format(h.sumOf { it.toInt() and 0xff }) + "\u0000")
        val out = ByteArrayOutputStream()
        out.write(h)
        out.write(content)
        out.write(ByteArray((512 - content.size % 512) % 512))
        return out.toByteArray()
    }

    private fun tar(vararg entries: ByteArray) = ByteArrayInputStream(entries.reduce { a, b -> a + b } + ByteArray(1024))

    @Test
    fun `extracts directories files and the executable bit`() {
        val dest = tmp.newFolder("root")
        TarExtractor.extract(tar(
            entry("./", '5'),
            entry("./bin/", '5', mode = 493),
            entry("./bin/hello", content = "oi".toByteArray(), mode = 493),
            entry("./etc/motd", content = "texto".toByteArray()),
        ), dest)
        assertEquals("oi", dest.resolve("bin/hello").readText())
        assertEquals("texto", dest.resolve("etc/motd").readText())
        assertTrue(dest.resolve("bin/hello").canExecute())
    }

    @Test
    fun `reads long names from a GNU long name header`() {
        val dest = tmp.newFolder("root")
        val long = "./usr/share/" + "a".repeat(120) + "/file.txt"
        TarExtractor.extract(tar(entry("././@LongLink", 'L', (long + "\u0000").toByteArray()), entry("short", content = "x".toByteArray())), dest)
        assertEquals("x", dest.resolve(long.removePrefix("./")).readText())
    }

    @Test
    fun `refuses entries that climb out of the destination`() {
        val dest = tmp.newFolder("root")
        try {
            TarExtractor.extract(tar(entry("../evil.txt", content = "x".toByteArray())), dest)
            fail("deveria recusar")
        } catch (e: TarExtractor.UnsafeEntryException) {
            assertTrue(!dest.parentFile.resolve("evil.txt").exists())
        }
    }

    @Test
    fun `refuses to write through a symlink`() {
        val dest = tmp.newFolder("root")
        val outside = tmp.newFolder("outside")
        val probe = tmp.newFile("probe")
        val supported = try { Files.createSymbolicLink(tmp.root.toPath().resolve("probe-link"), probe.toPath()); true } catch (e: Exception) { false }
        assumeTrue("symlinks need privileges on this OS", supported)
        try {
            TarExtractor.extract(tar(
                entry("etc", '2', link = outside.absolutePath),
                entry("etc/passwd", content = "x".toByteArray()),
            ), dest)
            fail("deveria recusar")
        } catch (e: TarExtractor.UnsafeEntryException) {
            assertTrue(outside.listFiles().isNullOrEmpty())
        }
    }

    @Test
    fun `a truncated archive is an error and not a silent partial install`() {
        val dest = tmp.newFolder("root")
        val bytes = entry("big", content = ByteArray(2000)).copyOf(700)
        try {
            TarExtractor.extract(ByteArrayInputStream(bytes), dest)
            fail("deveria falhar")
        } catch (e: java.io.IOException) {
            assertTrue(e.message!!.contains("truncado"))
        }
    }
}
