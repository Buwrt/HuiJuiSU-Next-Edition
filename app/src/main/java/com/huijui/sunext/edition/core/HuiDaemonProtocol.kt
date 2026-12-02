package com.huijui.sunext.edition.core

import java.io.EOFException
import java.io.InputStream
import java.net.ProtocolException

/** Wire contract shared with huijuisud.c; no output text is a success signal. */
internal object HuiDaemonProtocol {
    const val MAX_COMMAND_BYTES = 4096
    const val MAX_OUTPUT_BYTES = 64 * 1024
    const val MAX_TIMEOUT_MS = 30_000
    private const val MAX_HEADER_BYTES = 127
    private val resultHeader = Regex("HUI/1 RESULT (-1|[0-9]{1,3}) ([01]) ([01]) ([0-5]) ([0-9]{1,5}) ([0-9]{1,5})")

    data class Result(
        val exitCode: Int?,
        val stdout: String = "",
        val stderr: String = "",
        val timedOut: Boolean = false,
        val truncated: Boolean = false,
        val errorCode: Int = 0,
        val transportError: String? = null
    ) {
        val success: Boolean get() = exitCode == 0 && !timedOut && !truncated &&
            errorCode == 0 && transportError == null
    }

    fun request(command: String, timeoutMs: Int): ByteArray {
        require(timeoutMs in 1..MAX_TIMEOUT_MS) { "命令超时必须为 1–30000 毫秒" }
        require(command.isNotBlank() && '\u0000' !in command) { "命令为空或包含 NUL" }
        val bytes = command.toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_COMMAND_BYTES) { "命令超过 4096 字节" }
        return "HUI/1 EXEC $timeoutMs ${bytes.size}\n".toByteArray(Charsets.US_ASCII) + bytes
    }

    /** beforeRead lets the transport enforce one overall deadline, not a timeout
     * that an unbounded trickle of bytes could reset after every read. */
    fun readResult(input: InputStream, beforeRead: () -> Unit = {}): Result {
        val header = StringBuilder()
        while (true) {
            beforeRead()
            val next = input.read()
            if (next < 0) throw EOFException("守护进程未返回完整响应头")
            if (next == 10) break
            if (next !in 32..126 || header.length >= MAX_HEADER_BYTES)
                throw ProtocolException("守护进程响应头无效")
            header.append(next.toChar())
        }
        val fields = resultHeader.matchEntire(header)?.groupValues
            ?: throw ProtocolException("不支持的守护进程响应协议")
        val exit = fields[1].toInt()
        if (exit !in -1..255) throw ProtocolException("守护进程退出码无效")
        val outSize = fields[5].toInt()
        val errSize = fields[6].toInt()
        if (outSize > MAX_OUTPUT_BYTES || errSize > MAX_OUTPUT_BYTES)
            throw ProtocolException("守护进程响应超过限制")
        fun readBytes(count: Int): String {
            val bytes = ByteArray(count)
            var used = 0
            while (used < count) {
                beforeRead()
                val got = input.read(bytes, used, count - used)
                if (got < 0) throw EOFException("守护进程响应被截断")
                if (got == 0) throw ProtocolException("守护进程响应没有读取进展")
                used += got
            }
            return bytes.toString(Charsets.UTF_8)
        }
        val out = readBytes(outSize)
        val err = readBytes(errSize)
        beforeRead()
        if (input.read() != -1) throw ProtocolException("守护进程响应包含多余数据")
        return Result(exitCode = exit.takeIf { it >= 0 }, stdout = out, stderr = err,
            timedOut = fields[2] == "1", truncated = fields[3] == "1", errorCode = fields[4].toInt())
    }
}
