package com.jasondam.batterypowermonitor.engine

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.SystemClock
import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import rikka.shizuku.Shizuku
import java.io.BufferedWriter
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import com.jasondam.batterypowermonitor.IShellService

// ============================================================================
// 5b. USER SERVICE SHIZUKU (v3.8) — chạy lệnh shell bằng API chính thức
// bindUserService thay cho reflection Shizuku.newProcess (private API).
// Service chạy trong tiến trình riêng của Shizuku server (UID shell/root),
// KHÔNG phải tiến trình app: chỉ dùng Java thuần, không dùng Context
// (registerReceiver/getContentResolver không chạy được ở đây).
// ============================================================================
class ShellUserService : Service() {
    private var shellProcess: Process? = null
    private var shellWriter: BufferedWriter? = null
    private val lines = LinkedBlockingQueue<String>()
    private var cmdSeq = 0L
    private val lock = Any()
    private var readerThread: Thread? = null
    private var stderrThread: Thread? = null

    private val binder = object : IShellService.Stub() {
        override fun exec(command: String, timeoutMs: Long): String? {
            return runCommand(command, timeoutMs)
        }

        override fun destroy() {
            cleanup()
            // Bắt buộc theo javadoc bindUserService: unbind không giết được
            // service — destroy() phải tự kết thúc tiến trình.
            System.exit(0)
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    private fun ensureShell(): Boolean {
        shellProcess?.let { existing ->
            if (runCatching { existing.isAlive }.getOrDefault(false)) return true
            cleanup()
        }
        return try {
            val process = Runtime.getRuntime().exec("sh")
            shellProcess = process
            shellWriter = process.outputStream.bufferedWriter()
            readerThread = Thread({
                try {
                    process.inputStream.bufferedReader().forEachLine { lines.put(it) }
                } catch (_: Throwable) {
                }
                lines.offer(EOF_MARKER)
            }, "bpm-userservice-shell-reader").apply { isDaemon = true }
            stderrThread = Thread({
                try {
                    process.errorStream.bufferedReader().forEachLine { }
                } catch (_: Throwable) {
                }
            }, "bpm-userservice-shell-stderr").apply { isDaemon = true }
            readerThread?.start()
            stderrThread?.start()
            // Bắt tay: shell phải phản hồi "BPM_SHELL_OK" trong 2s.
            val writer = shellWriter ?: return false
            writer.write("echo BPM_SHELL_OK")
            writer.newLine()
            writer.flush()
            val deadlineMs = SystemClock.elapsedRealtime() + 2000L
            var ok = false
            while (SystemClock.elapsedRealtime() < deadlineMs) {
                val remaining = deadlineMs - SystemClock.elapsedRealtime()
                val line = lines.poll(remaining, TimeUnit.MILLISECONDS) ?: break
                if (line == EOF_MARKER) break
                if (line.contains("BPM_SHELL_OK")) {
                    ok = true
                    break
                }
            }
            if (!ok) cleanup()
            ok
        } catch (_: Throwable) {
            cleanup()
            false
        }
    }

    private fun runCommand(script: String, timeoutMs: Long): String? {
        synchronized(lock) {
            if (!ensureShell()) return null
            val writer = shellWriter ?: return null
            val nonce = ++cmdSeq
            val marker = "__BPM_END_${nonce}__"
            // Xóa output thừa (nếu có) của lệnh trước để không lẫn vào lần này.
            lines.clear()
            try {
                writer.write(script)
                writer.newLine()
                writer.write("echo $marker:\$?")
                writer.newLine()
                writer.flush()
            } catch (_: Throwable) {
                cleanup()
                return null
            }
            val out = StringBuilder()
            val deadlineMs = SystemClock.elapsedRealtime() + timeoutMs
            while (true) {
                val remainingMs = deadlineMs - SystemClock.elapsedRealtime()
                if (remainingMs <= 0) {
                    cleanup()
                    return null
                }
                val line = try {
                    lines.poll(remainingMs, TimeUnit.MILLISECONDS)
                } catch (_: Throwable) {
                    null
                } ?: run {
                    cleanup()
                    return null
                }
                if (line == EOF_MARKER) {
                    cleanup()
                    return null
                }
                if (line.startsWith(marker)) return out.toString().trim()
                out.appendLine(line)
            }
        }
    }

    private fun cleanup() {
        runCatching { shellWriter?.close() }
        shellWriter = null
        runCatching { shellProcess?.destroy() }
        shellProcess = null
    }

    companion object {
        const val EOF_MARKER = "__BPM_SHELL_EOF__"
    }
}
