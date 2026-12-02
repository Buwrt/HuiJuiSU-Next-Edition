package com.huijui.sunext.edition.core.root

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap

/** Bounded, non-interactive process IO shared by ordinary and streaming commands. */
internal object BoundedProcessRunner {
    data class Result(
        val exitCode: Int?,
        val stdout: String,
        val stderr: String,
        val durationMs: Long,
        val timedOut: Boolean = false,
        val truncated: Boolean = false,
        val error: String? = null
    ) {
        val outputComplete: Boolean get() = !timedOut && !truncated && error == null
        val success: Boolean get() = exitCode == 0 && outputComplete
        val diagnostic: String? get() = when {
            timedOut -> "命令执行超时；操作可能已部分执行，请核对结果"
            error != null -> error
            truncated -> "命令输出超过完整性限制；不能仅凭退出码确认结果，请核对原管理器"
            else -> null
        }
    }

    private val active = ConcurrentHashMap.newKeySet<Process>()

    suspend fun run(
        argv: List<String>,
        timeoutMs: Long,
        mergeError: Boolean = false,
        maxOutputBytes: Int = 512 * 1024,
        maxLineBytes: Int = 16 * 1024,
        maxLines: Int = 16_384,
        launcher: (List<String>, Boolean) -> Process = { command, merge ->
            ProcessBuilder(command).redirectErrorStream(merge).start()
        },
        onLine: ((String, Boolean) -> Unit)? = null
    ): Result = withContext(Dispatchers.IO) {
        require(argv.isNotEmpty())
        require(maxOutputBytes > 0 && maxLineBytes > 0 && maxLines > 0)
        val started = System.nanoTime()
        val duration = { (System.nanoTime() - started) / 1_000_000L }
        val out = Capture(maxOutputBytes, maxLineBytes, maxLines) { onLine?.invoke(it, false) }
        val err = Capture(maxOutputBytes, maxLineBytes, maxLines) { onLine?.invoke(it, true) }
        var process: Process? = null
        var timedOut = false
        var failure: String? = null
        try {
            currentCoroutineContext().ensureActive()
            val proc = launcher(argv, mergeError)
            process = proc
            active.add(proc)
            // These APIs never accept interactive stdin. Closing it also prevents a child
            // waiting forever for input that no caller can supply.
            proc.outputStream.close()
            val buffer = ByteArray(8192)
            while (true) {
                currentCoroutineContext().ensureActive()
                // available() bounds a single nonblocking read, never total output size.
                // Reading both pipes in one coroutine avoids blocked reader/cleanup threads.
                var read = drainAvailable(proc.inputStream, out, buffer) +
                    if (mergeError) 0 else drainAvailable(proc.errorStream, err, buffer)
                if (!proc.isAlive) {
                    // A child may write its final output after the reads above and before
                    // this exit check. Read again after observing exit before accepting EOF.
                    // Repeated fair batches also drain tails larger than one read batch.
                    read += drainAvailable(proc.inputStream, out, buffer) +
                        if (mergeError) 0 else drainAvailable(proc.errorStream, err, buffer)
                    if (read == 0) break
                }
                if (duration() >= timeoutMs.coerceAtLeast(1)) {
                    timedOut = true
                    break
                }
                if (read == 0) delay(10)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (exception: Exception) {
            failure = if (process == null) "启动命令失败：${exception.message.orEmpty().take(200)}"
                else "命令输出读取失败：${exception.message.orEmpty().take(200)}"
        } finally {
            process?.let { proc ->
                active.remove(proc)
                runCatching { if (proc.isAlive) proc.destroyForcibly() }
                // No other thread is reading these streams; closing cannot wait on a reader.
                runCatching { proc.outputStream.close() }
                runCatching { proc.inputStream.close() }
                runCatching { proc.errorStream.close() }
            }
        }
        try {
            out.finish()
            err.finish()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (exception: Exception) {
            failure = "命令日志处理失败：${exception.message.orEmpty().take(200)}"
        }
        Result(
            exitCode = process?.let { runCatching { it.exitValue() }.getOrNull() },
            stdout = out.text(), stderr = err.text(), durationMs = duration(),
            timedOut = timedOut, truncated = out.truncated || err.truncated, error = failure
        )
    }

    /** A busy stdout must still allow stderr, cancellation and the deadline to progress. */
    private suspend fun drainAvailable(input: InputStream, capture: Capture, buffer: ByteArray): Int {
        var total = 0
        repeat(8) {
            currentCoroutineContext().ensureActive()
            val available = input.available()
            if (available <= 0) return total
            val count = input.read(buffer, 0, minOf(available, buffer.size))
            if (count <= 0) return total
            capture.append(buffer, count)
            total += count
        }
        return total
    }

    fun releaseAll() {
        active.forEach { runCatching { it.destroyForcibly() } }
    }

    private class Capture(
        private val maxBytes: Int,
        private val maxLineBytes: Int,
        private val maxLines: Int,
        private val onLine: (String) -> Unit
    ) {
        private val retained = ByteArrayOutputStream(minOf(maxBytes, 8192))
        private val line = ByteArrayOutputStream(minOf(maxLineBytes, 1024))
        private var lines = 0
        private var lineOverflow = false
        var truncated = false
            private set

        fun append(bytes: ByteArray, count: Int) {
            val keep = minOf(count, maxBytes - retained.size())
            if (keep > 0) retained.write(bytes, 0, keep)
            if (keep < count) truncated = true
            for (index in 0 until count) {
                val byte = bytes[index].toInt() and 0xff
                if (byte == 10) flushLine()
                else if (line.size() < maxLineBytes) line.write(byte)
                else { lineOverflow = true; truncated = true }
            }
        }

        private fun flushLine() {
            if (lines < maxLines) {
                val value = line.toString(Charsets.UTF_8.name()).removeSuffix("\r")
                onLine(if (lineOverflow) "$value …[行日志截断]" else value)
                lines++ // Saturate at the limit; a long noisy command must not wrap Int.
            } else truncated = true
            line.reset()
            lineOverflow = false
        }

        fun finish() { if (line.size() > 0 || lineOverflow) flushLine() }
        fun text(): String = retained.toString(Charsets.UTF_8.name())
    }
}
