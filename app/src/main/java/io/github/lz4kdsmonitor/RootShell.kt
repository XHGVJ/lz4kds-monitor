package io.github.lz4kdsmonitor

import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.UUID

/**
 * 常驻 shell 进程（优先 su），避免每次轮询重复申请 root 导致反复弹授权框。
 * 移植自 memcomp-monitor 的同名实现。
 */
class RootShell {
    private var process: Process? = null
    private var writer: OutputStreamWriter? = null
    private var reader: BufferedReader? = null

    var isRoot: Boolean? = null
        private set

    @Synchronized
    fun run(script: String): String {
        ensureStarted()
        val marker = "__LZ4KDS_END_" + UUID.randomUUID().toString().replace("-", "")
        val w = writer ?: throw IllegalStateException("shell not started")
        val r = reader ?: throw IllegalStateException("shell not started")
        try {
            w.write("{\n$script\n} 2>/dev/null\necho $marker\n")
            w.flush()
            val sb = StringBuilder()
            while (true) {
                val line = r.readLine() ?: throw IllegalStateException("shell exited")
                if (line == marker) break
                sb.append(line).append('\n')
            }
            return sb.toString()
        } catch (e: Exception) {
            close()
            throw e
        }
    }

    private fun ensureStarted() {
        if (process != null) return
        if (!tryStart(listOf("su"), expectRoot = true)) {
            if (!tryStart(listOf("sh"), expectRoot = false)) {
                throw IllegalStateException("cannot start shell")
            }
        }
    }

    private fun tryStart(cmd: List<String>, expectRoot: Boolean): Boolean {
        return try {
            val p = ProcessBuilder(cmd).redirectErrorStream(true).start()
            val w = OutputStreamWriter(p.outputStream)
            val r = BufferedReader(InputStreamReader(p.inputStream))
            w.write("id -u\necho __LZ4KDS_READY\n")
            w.flush()
            var uid: String? = null
            while (true) {
                val line = r.readLine() ?: break
                if (line == "__LZ4KDS_READY") {
                    process = p; writer = w; reader = r
                    isRoot = uid == "0"
                    if (expectRoot && uid != "0") {
                        close()
                        return false
                    }
                    return true
                }
                if (line.trim().isNotEmpty() && line.trim().all { it.isDigit() }) uid = line.trim()
            }
            p.destroy()
            false
        } catch (e: Exception) {
            false
        }
    }

    @Synchronized
    fun close() {
        try { writer?.write("exit\n"); writer?.flush() } catch (_: Exception) {}
        try { process?.destroy() } catch (_: Exception) {}
        process = null; writer = null; reader = null
        isRoot = null
    }
}
