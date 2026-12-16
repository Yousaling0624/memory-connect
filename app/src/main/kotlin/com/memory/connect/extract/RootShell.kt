package com.memory.connect.extract

import java.io.IOException
import java.util.concurrent.TimeUnit

data class ShellResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
)

object RootShell {
    private val suCandidates = listOf(
        "su",
        "/system/bin/su",
        "/debug_ramdisk/su",
        "/sbin/su",
        "/su/bin/su",
        "/system/xbin/su",
    )

    fun isRootAvailable(): Boolean = runCatching {
        executeRoot("id", timeoutSeconds = 60).let { it.exitCode == 0 && it.stdout.contains("uid=0") }
    }.getOrDefault(false)

    fun executeRoot(script: String, timeoutSeconds: Long = 120): ShellResult =
        execute(script, timeoutSeconds)

    private fun execute(command: String, timeoutSeconds: Long): ShellResult {
        var lastError: IOException? = null
        var process: Process? = null
        for (candidate in suCandidates) {
            try {
                process = ProcessBuilder(listOf(candidate) + buildSuArguments(command)).start()
                break
            } catch (error: IOException) {
                lastError = error
            }
        }
        if (process == null) {
            throw ExtractionException(
                "无法启动 su，请确认已安装并启用 KernelSU / Magisk 超级用户管理",
                lastError,
            )
        }
        val suProcess = process
        runCatching { suProcess.outputStream.close() }
        val stdout = StringBuilder()
        val stderr = StringBuilder()
        val stdoutThread = Thread {
            runCatching {
                suProcess.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    val buffer = CharArray(4096)
                    while (true) {
                        val read = reader.read(buffer)
                        if (read < 0) break
                        stdout.append(buffer, 0, read)
                    }
                }
            }
        }.apply { isDaemon = true; start() }
        val stderrThread = Thread {
            runCatching {
                suProcess.errorStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    val buffer = CharArray(4096)
                    while (true) {
                        val read = reader.read(buffer)
                        if (read < 0) break
                        stderr.append(buffer, 0, read)
                    }
                }
            }
        }.apply { isDaemon = true; start() }
        val finished = suProcess.waitFor(timeoutSeconds, TimeUnit.SECONDS)
        if (!finished) {
            suProcess.destroyForcibly()
            stdoutThread.join(1000)
            stderrThread.join(1000)
            throw ExtractionException("root 命令执行超时")
        }
        stdoutThread.join(2000)
        stderrThread.join(2000)
        return ShellResult(suProcess.exitValue(), stdout.toString(), stderr.toString())
    }
}

internal fun buildSuArguments(command: String): List<String> =
    listOf("-M", "-c", command)

