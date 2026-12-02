package com.huijui.sunext.edition.core

import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Looper
import kotlinx.coroutines.CancellationException
import java.net.SocketTimeoutException
import java.io.Closeable

/** Existing-root transport. SO_PEERCRED on the daemon intentionally rejects an
 * ordinary app UID; this socket is not the first-authorization implementation. */
object HuiJuiSocketClient {
    private const val SOCKET_NAME = "huijui_ghost_socket"
    private const val DEFAULT_TIMEOUT_MS = 15_000

    data class CommandResult(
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

    suspend fun execute(command: String, timeoutMs: Int = DEFAULT_TIMEOUT_MS): CommandResult =
        withInterruptibleResource(::Connection) { executeBlocking(command, timeoutMs, it.socket) }

    /** Compatibility wrapper. Call execute from UI/coroutines to receive full diagnostics. */
    fun sendCommand(command: String): Boolean {
        if (Looper.myLooper() == Looper.getMainLooper()) return false
        return Connection().use { executeBlocking(command, DEFAULT_TIMEOUT_MS, it.socket).success }
    }

    private fun executeBlocking(command: String, timeoutMs: Int, socket: LocalSocket): CommandResult {
        val request = try { HuiDaemonProtocol.request(command, timeoutMs) }
        catch (invalid: IllegalArgumentException) {
            return CommandResult(null, transportError = invalid.message ?: "命令参数无效")
        }
        return try {
            run {
                val deadline = System.nanoTime() + (timeoutMs + 11_000L) * 1_000_000L
                socket.soTimeout = timeoutMs + 11_000
                socket.connect(LocalSocketAddress(SOCKET_NAME, LocalSocketAddress.Namespace.ABSTRACT))
                socket.outputStream.write(request)
                socket.outputStream.flush()
                socket.shutdownOutput()
                val response = HuiDaemonProtocol.readResult(socket.inputStream) {
                    if (Thread.currentThread().isInterrupted) throw InterruptedException("命令已取消")
                    val remaining = (deadline - System.nanoTime()) / 1_000_000L
                    if (remaining <= 0) throw SocketTimeoutException("守护进程响应超时")
                    socket.soTimeout = remaining.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                }
                CommandResult(response.exitCode, response.stdout, response.stderr,
                    response.timedOut, response.truncated, response.errorCode, response.transportError)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            throw interrupted
        } catch (exception: Exception) {
            CommandResult(null, transportError =
                "守护进程通道不可用；调用方必须已具备 Root：${exception.message.orEmpty().take(180)}")
        }
    }

    private class Connection : Closeable {
        val socket = LocalSocket()
        override fun close() {
            // LocalSocket uses native read/write; shutdown wakes a blocked syscall.
            // close(fd) by itself need not wake a read retaining the same open file.
            runCatching { socket.shutdownInput() }
            runCatching { socket.shutdownOutput() }
            socket.close()
        }
    }

    fun pushConfig(gamePkg: String, thermalLimit: Int) {
        require(gamePkg.matches(Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+"))) { "应用包名无效" }
        val cmd = "printf '%s' '$gamePkg' > /sys/kernel/hui/game_pkg; printf '%s' '$thermalLimit' > /sys/kernel/hui/thermal_limit"
        HuiJuiManager.execRootCommand(cmd)
    }
}
