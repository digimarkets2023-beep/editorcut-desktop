package app.editorcut.desktop.core.media.process

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** Result of running a program. Output is cut off after [ProcessRunner.maxOutputBytes]. */
data class ProcessResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val timedOut: Boolean
) {
    val ok: Boolean get() = exitCode == 0 && !timedOut
}

/**
 * Runs external programs (FFmpeg, FFprobe) safely:
 * - arguments are passed as a list, never through a shell, so file names cannot inject commands;
 * - stdin is closed, stdout and stderr are read at the same time (no dead-lock) and size-limited;
 * - a timeout or a cancelled coroutine kills the program and anything it started.
 */
class ProcessRunner(
    private val maxOutputBytes: Int = 4 * 1024 * 1024
) {
    suspend fun run(
        command: List<String>,
        timeout: Duration = 10.minutes,
        workingDir: File? = null
    ): ProcessResult = withContext(Dispatchers.IO) {
        require(command.isNotEmpty())
        val process = ProcessBuilder(command)
            .directory(workingDir)
            .redirectInput(ProcessBuilder.Redirect.from(nullDevice()))
            .start()
        try {
            coroutineScope {
                val out = async(Dispatchers.IO) { readCapped(process.inputStream) }
                val err = async(Dispatchers.IO) { readCapped(process.errorStream) }
                // Kill before awaiting the readers: they only finish once the program's pipes close.
                val exit = try {
                    withTimeoutOrNull(timeout) { runInterruptible { process.waitFor() } }
                } catch (e: CancellationException) {
                    kill(process)
                    throw e
                }
                if (exit == null) kill(process)
                ProcessResult(
                    exitCode = exit ?: -1,
                    stdout = out.await(),
                    stderr = err.await(),
                    timedOut = exit == null
                )
            }
        } finally {
            // Also runs when the caller's coroutine is cancelled.
            if (process.isAlive) kill(process)
        }
    }

    private fun readCapped(input: InputStream): String = input.use { s ->
        val buf = ByteArrayOutputStream()
        val chunk = ByteArray(16 * 1024)
        while (true) {
            val n = s.read(chunk)
            if (n < 0) break
            val room = maxOutputBytes - buf.size()
            if (room > 0) buf.write(chunk, 0, minOf(n, room)) // keep draining so the program never blocks
        }
        buf.toString(Charsets.UTF_8)
    }

    private fun kill(process: Process) {
        process.descendants().forEach { it.destroyForcibly() }
        process.destroyForcibly()
    }

    private fun nullDevice(): File =
        File(if (System.getProperty("os.name").lowercase().startsWith("windows")) "NUL" else "/dev/null")
}
