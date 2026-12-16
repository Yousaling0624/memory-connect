package com.memory.connect.extract

import java.io.File
import java.util.concurrent.TimeUnit

data class ShellResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
)

object RootShell {
    fun isRootAvailable(): Boolean = runCatching {
        execute("id", timeoutSeconds = 12).let { it.exitCode == 0 && it.stdout.contains("uid=0") }
    }.getOrDefault(false)

    fun executeRoot(script: String, workDir: File, timeoutSeconds: Long = 120): ShellResult {
        workDir.mkdirs()
        val scriptFile = File(workDir, "root-command-${System.nanoTime()}.sh")
        scriptFile.writeText(script, Charsets.UTF_8)
        return try {
            val quoted = scriptFile.absolutePath.replace("'", "'\\''")
            execute("sh '$quoted'", timeoutSeconds)
        } finally {
            scriptFile.delete()
        }
    }

    private fun execute(command: String, timeoutSeconds: Long): ShellResult {
        val process = ProcessBuilder("su", "-c", command).start()
        val stdout = StringBuilder()
        val stderr = StringBuilder()
        val stdoutThread = Thread {
            runCatching {
                process.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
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
                process.errorStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    val buffer = CharArray(4096)
                    while (true) {
                        val read = reader.read(buffer)
                        if (read < 0) break
                        stderr.append(buffer, 0, read)
                    }
                }
            }
        }.apply { isDaemon = true; start() }
        val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
        if (!finished) {
            process.destroyForcibly()
            stdoutThread.join(1000)
            stderrThread.join(1000)
            throw ExtractionException("root 命令执行超时")
        }
        stdoutThread.join(2000)
        stderrThread.join(2000)
        return ShellResult(process.exitValue(), stdout.toString(), stderr.toString())
    }
}

