package com.harnessmobile.app.linux

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Paths

/**
 * Minimal tar reader for root filesystems (ustar, GNU long names, pax headers; files, directories, symlinks, hard links).
 * Kept dependency-free on purpose and strict about paths: nothing may be written outside [dest].
 */
object TarExtractor {
    private const val BLOCK = 512
    const val MAX_TOTAL_BYTES = 400L * 1024 * 1024

    class UnsafeEntryException(message: String) : IOException(message)

    fun extract(input: InputStream, dest: File, onEntry: (String) -> Unit = {}) {
        val root = dest.canonicalFile
        root.mkdirs()
        var longName: String? = null
        var longLink: String? = null
        var paxPath: String? = null
        var paxLink: String? = null
        var total = 0L
        val header = ByteArray(BLOCK)

        while (true) {
            if (!readFully(input, header)) return
            if (header.all { it == 0.toByte() }) return

            var name = cString(header, 0, 100)
            val prefix = cString(header, 345, 155)
            if (prefix.isNotEmpty() && String(header, 257, 5) == "ustar") name = "$prefix/$name"
            val mode = octal(header, 100, 8).toInt()
            val size = number(header, 124, 12)
            val type = header[156].toInt().toChar()
            var link = cString(header, 157, 100)

            when (type) {
                'L' -> { longName = String(readData(input, size)).trimEnd('\u0000', '\n'); continue }
                'K' -> { longLink = String(readData(input, size)).trimEnd('\u0000', '\n'); continue }
                'x' -> {
                    val pax = parsePax(readData(input, size))
                    paxPath = pax["path"]; paxLink = pax["linkpath"]
                    continue
                }
                'g' -> { skip(input, padded(size)); continue }
            }
            (paxPath ?: longName)?.let { name = it }
            (paxLink ?: longLink)?.let { link = it }
            longName = null; longLink = null; paxPath = null; paxLink = null

            val target = resolve(root, name)
            if (target == null) throw UnsafeEntryException("Entrada fora da pasta de destino: $name")
            if (target == root) { skip(input, padded(size)); continue }
            onEntry(name)

            when (type) {
                '0', '\u0000', '7' -> {
                    total += size
                    if (total > MAX_TOTAL_BYTES) throw IOException("O sistema de arquivos é maior que o limite")
                    prepareParent(root, target)
                    target.delete()
                    target.outputStream().use { out -> copy(input, out, size) }
                    skip(input, padded(size) - size)
                    applyMode(target, mode)
                }
                '5' -> {
                    prepareParent(root, target)
                    target.mkdirs()
                    // Owner always keeps full access so later entries (and removal) cannot get stuck on a 0555 directory.
                    target.setReadable(true, true); target.setWritable(true, true); target.setExecutable(true, true)
                }
                '2' -> {
                    prepareParent(root, target)
                    target.delete()
                    Files.createSymbolicLink(target.toPath(), Paths.get(link))
                    skip(input, padded(size))
                }
                '1' -> {
                    prepareParent(root, target)
                    val source = resolve(root, link)?.takeIf { it.isFile } ?: throw UnsafeEntryException("Link físico inválido: $name")
                    target.delete()
                    source.copyTo(target)
                    applyMode(target, mode)
                }
                else -> skip(input, padded(size)) // devices, fifos: not needed and not creatable without root
            }
        }
    }

    /** Null when the entry would land outside [root]. */
    internal fun resolve(root: File, name: String): File? {
        val parts = ArrayDeque<String>()
        for (part in name.replace('\\', '/').split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> if (parts.isEmpty()) return null else parts.removeLast()
                else -> parts.addLast(part)
            }
        }
        return parts.fold(root) { dir, part -> File(dir, part) }
    }

    /** Creates missing parents and refuses to write through a symlink, which could redirect the file anywhere on the device. */
    private fun prepareParent(root: File, target: File) {
        var dir: File? = target.parentFile
        val chain = ArrayList<File>()
        while (dir != null && dir != root) { chain += dir; dir = dir.parentFile }
        for (d in chain.asReversed()) {
            if (Files.isSymbolicLink(d.toPath())) throw UnsafeEntryException("Entrada atravessa um link simbólico: ${d.name}")
            if (!d.exists()) {
                d.mkdir()
                d.setReadable(true, true); d.setWritable(true, true); d.setExecutable(true, true)
            }
        }
    }

    private fun applyMode(file: File, mode: Int) {
        file.setReadable(true, true)
        file.setWritable(true, true)
        if (mode and 0b001_001_001 != 0) file.setExecutable(true, true)
    }

    private fun parsePax(data: ByteArray): Map<String, String> {
        val out = HashMap<String, String>()
        val text = String(data, Charsets.UTF_8)
        var i = 0
        while (i < text.length) {
            val space = text.indexOf(' ', i)
            if (space < 0) break
            val len = text.substring(i, space).toIntOrNull() ?: break
            val record = text.substring(space + 1, minOf(text.length, i + len)).trimEnd('\n')
            record.indexOf('=').takeIf { it > 0 }?.let { out[record.substring(0, it)] = record.substring(it + 1) }
            i += len
        }
        return out
    }

    private fun cString(buf: ByteArray, off: Int, len: Int): String {
        var end = off
        while (end < off + len && buf[end] != 0.toByte()) end++
        return String(buf, off, end - off, Charsets.UTF_8)
    }

    private fun octal(buf: ByteArray, off: Int, len: Int): Long =
        cString(buf, off, len).trim().ifEmpty { "0" }.toLong(8)

    /** Octal, or the GNU base-256 form used for sizes above 8 GiB. */
    private fun number(buf: ByteArray, off: Int, len: Int): Long {
        if (buf[off].toInt() and 0x80 == 0) return octal(buf, off, len)
        var v = (buf[off].toInt() and 0x7f).toLong()
        for (i in 1 until len) v = (v shl 8) or (buf[off + i].toLong() and 0xff)
        return v
    }

    private fun padded(size: Long) = (size + BLOCK - 1) / BLOCK * BLOCK

    private fun readData(input: InputStream, size: Long): ByteArray {
        require(size in 0..1_000_000) { "Cabeçalho tar grande demais" }
        val out = ByteArrayOutputStream()
        copy(input, out, size)
        skip(input, padded(size) - size)
        return out.toByteArray()
    }

    private fun copy(input: InputStream, out: java.io.OutputStream, size: Long) {
        val buf = ByteArray(64 * 1024)
        var left = size
        while (left > 0) {
            val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (n < 0) throw IOException("Arquivo tar truncado")
            out.write(buf, 0, n)
            left -= n
        }
    }

    private fun skip(input: InputStream, count: Long) {
        var left = count
        val buf = ByteArray(8192)
        while (left > 0) {
            val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (n < 0) throw IOException("Arquivo tar truncado")
            left -= n
        }
    }

    private fun readFully(input: InputStream, buf: ByteArray): Boolean {
        var read = 0
        while (read < buf.size) {
            val n = input.read(buf, read, buf.size - read)
            if (n < 0) return if (read == 0) false else throw IOException("Arquivo tar truncado")
            read += n
        }
        return true
    }
}
