package com.harnessmobile.app.linux

import android.content.Context
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

data class LinuxState(val installed: Boolean, val busy: Boolean = false, val message: String? = null)

data class LinuxResult(val exitCode: Int?, val output: String, val timedOut: Boolean)

/**
 * A small Alpine Linux that runs without root, through PRoot: it translates file paths and fakes root with ptrace.
 * PRoot's binaries ship as native libraries because Android only lets apps execute files from there.
 * The root filesystem (about 4 MB) is downloaded on first use and checked against a pinned SHA-256.
 */
class LinuxEnvironment(private val context: Context) {
    private val libDir = File(context.applicationInfo.nativeLibraryDir)
    private val base = File(context.filesDir, "linux")
    val rootfs = File(base, "rootfs")
    private val marker = File(base, "installed")
    private val mutex = Mutex()
    private val http = com.harnessmobile.app.net.CleartextGuard.install(OkHttpClient.Builder()).connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()

    private val _state = MutableStateFlow(LinuxState(installed = isInstalled()))
    val state: StateFlow<LinuxState> = _state.asStateFlow()

    /** PRoot is only bundled for 64-bit ARM, which is practically every phone from the last years. */
    fun supported(): Boolean = Build.SUPPORTED_ABIS.contains("arm64-v8a") && File(libDir, "libproot.so").exists()

    fun isInstalled(): Boolean = marker.exists() && File(rootfs, "bin/busybox").exists()

    fun sizeMb(): Long = if (!isInstalled()) 0 else rootfs.walkTopDown().filter { it.isFile }.sumOf { it.length() } / (1024 * 1024)

    suspend fun install(): Unit = mutex.withLock {
        if (!supported()) throw IOException("Linux embutido não está disponível neste aparelho (precisa de ARM64)")
        if (isInstalled()) return
        _state.update { it.copy(busy = true, message = "Baixando o Alpine Linux…") }
        try {
            withContext(Dispatchers.IO) {
                base.deleteRecursively()
                base.mkdirs()
                val archive = File(context.cacheDir, "alpine-rootfs.tar.gz")
                try {
                    download(archive)
                    _state.update { it.copy(message = "Instalando…") }
                    var count = 0
                    GZIPInputStream(BufferedInputStream(archive.inputStream(), 64 * 1024)).use { gz ->
                        TarExtractor.extract(gz, rootfs) { if (++count % 200 == 0) _state.update { s -> s.copy(message = "Instalando… $count arquivos") } }
                    }
                } finally {
                    archive.delete()
                }
                File(rootfs, "etc").mkdirs()
                File(rootfs, "etc/resolv.conf").writeText("nameserver 1.1.1.1\nnameserver 8.8.8.8\n")
                File(rootfs, "workspace").mkdirs()
                File(rootfs, "tmp").mkdirs()
                if (!File(rootfs, "bin/busybox").exists()) throw IOException("Instalação incompleta")
                marker.writeText(ROOTFS_VERSION)
            }
            _state.value = LinuxState(installed = true, message = "Pronto ($ROOTFS_VERSION)")
        } catch (e: Exception) {
            withContext(Dispatchers.IO) { base.deleteRecursively() }
            _state.value = LinuxState(installed = false, message = "Falhou: ${e.message}")
            throw e
        }
    }

    suspend fun remove(): Unit = mutex.withLock {
        withContext(Dispatchers.IO) { base.deleteRecursively() }
        _state.value = LinuxState(installed = false)
    }

    private fun download(target: File) {
        val response = http.newCall(Request.Builder().url(ROOTFS_URL).build()).execute()
        response.use { res ->
            if (!res.isSuccessful) throw IOException("Download falhou: HTTP ${res.code}")
            val digest = MessageDigest.getInstance("SHA-256")
            target.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                val input = res.body!!.byteStream()
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    digest.update(buf, 0, n)
                    out.write(buf, 0, n)
                }
            }
            val got = digest.digest().joinToString("") { "%02x".format(it) }
            if (got != ROOTFS_SHA256) throw IOException("O arquivo baixado não confere com o hash esperado")
        }
    }

    /** Runs [command] with /bin/sh inside the Linux. Output is capped; the process tree is killed on timeout or cancellation. */
    suspend fun run(command: String, timeoutSeconds: Int = 60, maxChars: Int = 12_000): LinuxResult {
        if (!isInstalled()) install()
        val workspace = File(context.filesDir, "workspace").apply { mkdirs() }
        val tmp = File(context.cacheDir, "proot-tmp").apply { mkdirs() }
        val args = listOf(
            File(libDir, "libproot.so").path, "--kill-on-exit", "-0", "--link2symlink",
            "-r", rootfs.path, "-b", "/dev", "-b", "/proc", "-b", "/sys", "-b", "${workspace.path}:/workspace", "-w", "/root",
            "/usr/bin/env", "-i", "HOME=/root", "USER=root", "TERM=dumb", "LANG=C.UTF-8",
            "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin", "/bin/sh", "-c", command,
        )
        return withContext(Dispatchers.IO) {
            val builder = ProcessBuilder(args).redirectErrorStream(true)
            builder.environment().apply {
                put("PROOT_LOADER", File(libDir, "libproot-loader.so").path)
                put("PROOT_TMP_DIR", tmp.path)
                put("LD_LIBRARY_PATH", libDir.path)
            }
            val process = builder.start()
            val out = StringBuilder()
            val reader = Thread {
                process.inputStream.bufferedReader().use { r ->
                    val buf = CharArray(4096)
                    while (true) {
                        val n = r.read(buf)
                        if (n < 0) break
                        synchronized(out) { if (out.length < maxChars * 2) out.append(buf, 0, n) }
                    }
                }
            }.apply { isDaemon = true; start() }
            val deadline = System.nanoTime() + timeoutSeconds * 1_000_000_000L
            var timedOut = false
            try {
                while (process.isAlive) {
                    ensureActive()
                    if (System.nanoTime() > deadline) { timedOut = true; break }
                    process.waitFor(200, TimeUnit.MILLISECONDS)
                }
            } finally {
                if (process.isAlive) process.destroyForcibly()
            }
            reader.join(2_000)
            val text = synchronized(out) { out.toString() }
            val shown = if (text.length <= maxChars) text else text.take(maxChars) + "\n…[saída truncada]"
            LinuxResult(if (timedOut) null else process.exitValue(), shown, timedOut)
        }
    }

    suspend fun selfTest() {
        _state.update { it.copy(busy = true, message = "Testando…") }
        val message = try {
            val r = run("uname -m; head -n1 /etc/os-release; echo ok", 45)
            if (r.exitCode == 0) r.output.trim().replace("\n", " · ") else "Falhou (código ${r.exitCode}): ${r.output.trim().take(300)}"
        } catch (e: Exception) {
            "Falhou: ${e.message}"
        }
        _state.update { it.copy(busy = false, message = message) }
    }

    companion object {
        const val ROOTFS_VERSION = "Alpine 3.25.0 aarch64"
        const val ROOTFS_URL = "https://dl-cdn.alpinelinux.org/alpine/v3.25/releases/aarch64/alpine-minirootfs-3.25.0-aarch64.tar.gz"
        const val ROOTFS_SHA256 = "d5b86450b26f7c28fd3a9384615e5b7054d1fb16addcabd8444478598dfb7672"
    }
}
