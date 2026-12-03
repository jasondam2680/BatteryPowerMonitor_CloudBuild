package com.jasondam.batterypowermonitor.engine

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.Uri
import android.os.BatteryManager
import android.os.IBinder
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import rikka.shizuku.Shizuku
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import com.jasondam.batterypowermonitor.IShellService
import com.jasondam.batterypowermonitor.domain.*

// ============================================================================
// 3. BỘ THỰC THI ĐA CHẾ ĐỘ: NORMAL API vs ADB (SHIZUKU) vs ROOT (SU)
// ============================================================================

object PrivilegedTelemetryEngine {

    fun checkShizukuStatus(context: Context): ShizukuStatus {
        return try {
            if (!Shizuku.pingBinder()) {
                // Binder chưa có: pingBinder() không phân biệt được "chưa cài"
                // với "đã cài nhưng server chưa chạy" nên trước đây đều báo chung
                // một câu "Shizuku chưa chạy". Dùng cách tra cứu của anh Jason
                // (quyền API_V23) để tìm package Shizuku hiện tại — kể cả khi
                // đã hide/đổi tên package — rồi phân biệt hai trường hợp.
                val managerPkg = context.getShizukuPackageName()
                if (managerPkg != null) {
                    ShizukuStatus(
                        ShizukuState.INSTALLED_NOT_RUNNING,
                        "Shizuku đã cài đặt (đang ẩn, gói $managerPkg) nhưng server chưa chạy — bấm 'Mở Shizuku' bên dưới để khởi động lại, không cần un-hide",
                        managerPkg
                    )
                } else {
                    ShizukuStatus(
                        ShizukuState.NOT_INSTALLED,
                        "Chưa cài đặt Shizuku (Hãy cài app Shizuku rồi bật Wireless Debugging / ADB)"
                    )
                }
            } else if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                ShizukuStatus(
                    ShizukuState.NO_PERMISSION,
                    "Chưa cấp quyền Shizuku (Hãy bấm nút 'Cấp quyền Shizuku' bên dưới)"
                )
            } else {
                val uid = Shizuku.getUid()
                val role = if (uid == 0) "Root-backed Shizuku (UID 0)" else "ADB Shell (UID $uid)"
                ShizukuStatus(ShizukuState.READY, "Đã kết nối Shizuku: $role")
            }
        } catch (e: Throwable) {
            ShizukuStatus(ShizukuState.NOT_INSTALLED, "Shizuku chưa sẵn sàng: ${e.javaClass.simpleName}")
        }
    }

    /** Mở app Shizuku đang ẩn bằng explicit intent theo đúng package hiện tại
     * (đã hide/đổi tên nên không có icon launcher để bấm). Nếu không có launch
     * intent thì fallback sang trang App info trong Cài đặt. Trả về false khi
     * cả hai đều không mở được (vd. package bị disable ở mức hệ thống). */
    fun openShizukuApp(context: Context): Boolean {
        return try {
            val pkg = context.getShizukuPackageName() ?: return false
            val launch = context.packageManager.getLaunchIntentForPackage(pkg)
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launch)
                true
            } else {
                val settings = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:$pkg")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(settings)
                true
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun requestShizukuPermission(requestCode: Int = 2026) {
        try {
            if (Shizuku.pingBinder() && Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                Shizuku.requestPermission(requestCode)
            }
        } catch (_: Throwable) {}
    }

    // ========================================================================
    // v3.5 — SỬA NGẮT KẾT NỐI SHIZUKU LIÊN TỤC (xem ảnh anh Jason gửi 08/11):
    // Cùng 1 củ sạc, cùng 1 phút, lúc đọc được VBUS 4,61V × 0,50A (= 2,31W,
    // "XÁC THỰC QUA ADB"), lúc lại "(Không nhận được phản hồi từ tiến trình
    // shell)" rồi rơi về "ƯỚC TÍNH TỪ P_BAT". Nguyên nhân gốc nằm ở đây:
    //
    // 1. Mỗi lần đo (1 giây/lần) app spawn 1 tiến trình shell MỚI qua Shizuku
    //    (newProcess "sh -c dumpsys battery...") — mỗi lần là 1 giao dịch
    //    binder + 1 phiên shell adbd mới qua Wi-Fi. Chỉ cần 1 lần Wi-Fi/adbd
    //    hiccup là lần spawn đó chết, dù Shizuku binder vẫn sống.
    // 2. `readText()` chờ tới khi process đóng stdout — KHÔNG có timeout thật.
    //    `waitFor(1500ms)` đặt SAU readText() nên không bao giờ có tác dụng:
    //    nếu shell kẹt, cả vòng đo đứng im; nếu dumpsys ghi stderr nhiều,
    //    buffer stderr đầy (không ai xả) còn gây deadlock.
    // 3. Process kẹt không bao giờ bị destroy -> xác shell tồn đọng bên phía
    //    Shizuku, lần spawn sau càng dễ fail.
    // 4. Một lần đọc lỗi là toàn bộ VBUS về null: chẩn đoán lật từ "XÁC THỰC
    //    QUA ADB" sang "ƯỚC TÍNH TỪ P_BAT", và report lỗi dùng NHẦM giá trị
    //    mặc định của chế độ Phổ thông ("Đã tắt ở chế độ Phổ thông") nên nhìn
    //    như app tự nhảy chế độ dù header vẫn ghi chế độ 2.
    //
    // Cách sửa (v3.5):
    // a. Một phiên shell DUY NHẤT, mở 1 lần và tái dùng cho mọi lần đo: gửi
    //    lệnh qua stdin, đọc tới marker có nonce, timeout thật 3s. Shell kẹt/
    //    chết thì hủy hẳn và mở lại (có backoff), không để output thừa.
    // b. Dự phòng one-shot spawn nhưng CÓ timeout thật (waitFor TRƯỚC khi đọc
    //    xong, xả stderr trên thread riêng, destroy khi quá hạn).
    // c. Một lần lỗi không xóa số đo: giữ report tốt cuối cùng (tối đa 60s)
    //    và ghi rõ lý do lỗi + đếm số lần lỗi liên tiếp, thay vì trả report
    //    trống với nhãn chế độ Phổ thông.
    // d. Vòng đo chỉ probe VBUS 2s/lần (xem startTelemetryLoop): dumpsys là
    //    lệnh nặng, giá trị đàm phán thay đổi chậm, không cần 1Hz.
    // ========================================================================

    private data class ShellExecResult(val output: String, val failure: String?)

    private class ShizukuShellSession(private val process: Process) {
        private val writer = process.outputStream.bufferedWriter()
        private val lines = LinkedBlockingQueue<String>()
        private var cmdSeq = 0L
        private val lock = Any()

        private val readerThread = Thread({
            try {
                process.inputStream.bufferedReader().forEachLine { lines.put(it) }
            } catch (_: Throwable) {
            }
            lines.offer(EOF_MARKER)
        }, "bpm-shizuku-shell-reader").apply { isDaemon = true }

        private val stderrThread = Thread({
            try {
                process.errorStream.bufferedReader().forEachLine { }
            } catch (_: Throwable) {
            }
        }, "bpm-shizuku-shell-stderr").apply { isDaemon = true }

        init {
            readerThread.start()
            stderrThread.start()
        }

        val isAlive: Boolean
            get() = try {
                process.isAlive
            } catch (_: Throwable) {
                false
            }

        /** Chạy 1 lệnh trên shell đang mở, chờ tới marker (có nonce) hoặc hết timeout. */
        fun run(script: String, timeoutMs: Long): ShellExecResult {
            synchronized(lock) {
                if (!isAlive) return ShellExecResult("", "SHELL_DEAD")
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
                    return ShellExecResult("", "SHELL_DEAD")
                }
                val out = StringBuilder()
                val deadlineMs = SystemClock.elapsedRealtime() + timeoutMs
                while (true) {
                    val remainingMs = deadlineMs - SystemClock.elapsedRealtime()
                    if (remainingMs <= 0) return ShellExecResult(out.toString(), "TIMEOUT")
                    val line = try {
                        lines.poll(remainingMs, TimeUnit.MILLISECONDS)
                    } catch (_: Throwable) {
                        null
                    } ?: return ShellExecResult(out.toString(), "TIMEOUT")
                    if (line == EOF_MARKER) return ShellExecResult(out.toString(), "SHELL_EOF")
                    if (line.startsWith(marker)) return ShellExecResult(out.toString().trim(), null)
                    out.appendLine(line)
                }
            }
        }

        fun destroy() {
            runCatching { writer.close() }
            runCatching { process.destroy() }
        }

        companion object {
            const val EOF_MARKER = "__BPM_SHELL_EOF__"
        }
    }

    // v3.8: phiên shell Root thường trực — mirror ShizukuShellSession (v3.5):
    // mở 1 lần `su` và tái dùng cho mọi lần đo, thay cho spawn `su -c` mới mỗi
    // giây + readText() trước waitFor() của v3.7 (kẹt timeout, không xả stderr).
    private class RootShellSession(private val process: Process) {
        private val writer = process.outputStream.bufferedWriter()
        private val lines = LinkedBlockingQueue<String>()
        private var cmdSeq = 0L
        private val lock = Any()

        private val readerThread = Thread({
            try {
                process.inputStream.bufferedReader().forEachLine { lines.put(it) }
            } catch (_: Throwable) {
            }
            lines.offer(EOF_MARKER)
        }, "bpm-root-shell-reader").apply { isDaemon = true }

        private val stderrThread = Thread({
            try {
                process.errorStream.bufferedReader().forEachLine { }
            } catch (_: Throwable) {
            }
        }, "bpm-root-shell-stderr").apply { isDaemon = true }

        init {
            readerThread.start()
            stderrThread.start()
        }

        val isAlive: Boolean
            get() = try {
                process.isAlive
            } catch (_: Throwable) {
                false
            }

        /** Chạy 1 lệnh trên shell đang mở, chờ tới marker (có nonce) hoặc hết timeout. */
        fun run(script: String, timeoutMs: Long): ShellExecResult {
            synchronized(lock) {
                if (!isAlive) return ShellExecResult("", "SHELL_DEAD")
                val nonce = ++cmdSeq
                val marker = "__BPM_END_${nonce}__"
                lines.clear()
                try {
                    writer.write(script)
                    writer.newLine()
                    writer.write("echo $marker:\$?")
                    writer.newLine()
                    writer.flush()
                } catch (_: Throwable) {
                    return ShellExecResult("", "SHELL_DEAD")
                }
                val out = StringBuilder()
                val deadlineMs = SystemClock.elapsedRealtime() + timeoutMs
                while (true) {
                    val remainingMs = deadlineMs - SystemClock.elapsedRealtime()
                    if (remainingMs <= 0) return ShellExecResult(out.toString(), "TIMEOUT")
                    val line = try {
                        lines.poll(remainingMs, TimeUnit.MILLISECONDS)
                    } catch (_: Throwable) {
                        null
                    } ?: return ShellExecResult(out.toString(), "TIMEOUT")
                    if (line == EOF_MARKER) return ShellExecResult(out.toString(), "SHELL_EOF")
                    if (line.startsWith(marker)) return ShellExecResult(out.toString().trim(), null)
                    out.appendLine(line)
                }
            }
        }

        fun destroy() {
            runCatching { writer.close() }
            runCatching { process.destroy() }
        }

        companion object {
            const val EOF_MARKER = "__BPM_SHELL_EOF__"
        }
    }

    private var shizukuShell: ShizukuShellSession? = null
    private var rootShell: RootShellSession? = null
    private var shizukuShellFailures = 0
    private var nextShizukuRetryAtMs = 0L
    private var lastGoodShizukuReport: SysfsProbeReport? = null
    private var lastGoodShizukuAtMs = 0L
    private var lastShizukuFailureReason: String = ""
    private const val SHIZUKU_CMD_TIMEOUT_MS = 3000L
    private const val SHIZUKU_MAX_BACKOFF_MS = 8000L
    private const val SHIZUKU_STALE_MAX_AGE_MS = 60_000L
    // v3.9.1: lệnh đọc Root 1,8s -> 5s (máy chậm hay timeout rồi bị báo nhầm "chưa
    // Root"); bắt tay 2s -> 20s (đủ thời gian bấm "Cho phép" ở hộp thoại Superuser).
    private const val ROOT_CMD_TIMEOUT_MS = 5000L
    private const val ROOT_HANDSHAKE_TIMEOUT_MS = 20_000L
    private const val ROOT_STALE_MAX_AGE_MS = 60_000L

    // v3.9.1: từ giờ cả service lẫn vòng poll UI đều có thể probe Root — mọi
    // thao tác với rootShell và trạng thái Root đi qua khóa này.
    private val rootLock = Any()
    private var rootFailures = 0
    private var nextRootRetryAtMs = 0L
    private var lastRootFailureReason = ""
    private var lastGoodRootReport: SysfsProbeReport? = null
    private var lastGoodRootAtMs = 0L

    /** v3.8: hủy mọi shell thường trực (gọi khi service dừng) để không rò tiến trình. */
    fun shutdown() {
        shizukuShell?.destroy()
        shizukuShell = null
        synchronized(rootLock) {
            rootShell?.destroy()
            rootShell = null
        }
    }

    // v3.8: Client cho UserService chính thức (bindUserService). Bind bất đồng bộ:
    // lần probe đầu requestBind, các lần sau dùng service khi đã nối xong; chưa
    // nối xong hoặc lỗi thì rơi về đường reflection cũ — app không brick vì bind lỗi.
    private object ShizukuUserServiceClient {
        @Volatile
        private var service: IShellService? = null
        @Volatile
        private var bindRequested = false

        private val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                if (binder == null) return
                service = IShellService.Stub.asInterface(binder)
                runCatching {
                    binder.linkToDeath(
                        IBinder.DeathRecipient {
                            service = null
                            bindRequested = false
                        },
                        0
                    )
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                service = null
                bindRequested = false
            }
        }

        fun requestBind(context: Context) {
            if (service != null || bindRequested) return
            bindRequested = true
            runCatching {
                val args = Shizuku.UserServiceArgs(
                    ComponentName(context.packageName, ShellUserService::class.java.name)
                ).daemon(true).version(1).tag("bpm-shell")
                Shizuku.bindUserService(args, connection)
            }.onFailure {
                bindRequested = false
            }
        }

        /** null = chưa nối xong hoặc lỗi — caller fallback sang reflection. */
        fun exec(cmd: String, timeoutMs: Long): ShellExecResult? {
            val svc = service ?: return null
            return try {
                val out = svc.exec(cmd, timeoutMs) ?: return null
                ShellExecResult(out, null)
            } catch (_: Throwable) {
                service = null
                bindRequested = false
                null
            }
        }
    }

    private fun openShizukuShell(): ShizukuShellSession? {
        shizukuShell?.let { existing ->
            if (existing.isAlive) return existing
            existing.destroy()
            shizukuShell = null
        }
        return try {
            if (!Shizuku.pingBinder() || Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                return null
            }
            val method = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            )
            method.isAccessible = true
            val process = method.invoke(null, arrayOf("sh"), null, null) as Process
            val session = ShizukuShellSession(process)
            // Bắt tay: shell phải phản hồi thì mới đưa vào dùng.
            val hello = session.run("echo BPM_SHELL_OK", 2000L)
            if (hello.failure != null || !hello.output.contains("BPM_SHELL_OK")) {
                session.destroy()
                null
            } else {
                shizukuShell = session
                session
            }
        } catch (_: Throwable) {
            null
        }
    }

    /** Chạy lệnh qua shell thường trực; mở shell mới không được thì spawn 1 lần có timeout thật. */
    private fun execShizukuCommand(cmd: String): ShellExecResult {
        if (!Shizuku.pingBinder()) return ShellExecResult("", "BINDER_DEAD")
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            return ShellExecResult("", "NO_PERMISSION")
        }
        // v3.8: ưu tiên UserService chính thức (bindUserService); chưa nối xong
        // hoặc lỗi thì rơi về đường reflection cũ (shell thường trực).
        ShizukuUserServiceClient.exec(cmd, SHIZUKU_CMD_TIMEOUT_MS)?.let { return it }
        val session = openShizukuShell()
            ?: return execShizukuOneShot(cmd)
        val result = session.run(cmd, SHIZUKU_CMD_TIMEOUT_MS)
        if (result.failure != null) {
            // Shell đã kẹt/chết: hủy hẳn để lần sau mở shell mới sạch,
            // không để output tới muộn của lệnh cũ làm bẩn lần đọc sau.
            session.destroy()
            shizukuShell = null
        }
        return result
    }

    /** Dự phòng: spawn 1 lần nhưng có timeout THẬT + xả stderr + destroy khi quá hạn. */
    private fun execShizukuOneShot(cmd: String): ShellExecResult {
        return try {
            if (!Shizuku.pingBinder() || Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                return ShellExecResult("", "NO_PERMISSION")
            }
            val method = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            )
            method.isAccessible = true
            val process = method.invoke(null, arrayOf("sh", "-c", cmd), null, null) as Process
            val out = StringBuilder()
            val readerThread = Thread({
                try {
                    process.inputStream.bufferedReader().forEachLine { out.appendLine(it) }
                } catch (_: Throwable) {
                }
            }, "bpm-shizuku-oneshot-reader").apply { isDaemon = true }
            val stderrThread = Thread({
                try {
                    process.errorStream.bufferedReader().forEachLine { }
                } catch (_: Throwable) {
                }
            }, "bpm-shizuku-oneshot-stderr").apply { isDaemon = true }
            readerThread.start()
            stderrThread.start()
            val finished = process.waitFor(SHIZUKU_CMD_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroy()
                runCatching { readerThread.join(300) }
                return ShellExecResult("", "TIMEOUT")
            }
            runCatching { readerThread.join(500) }
            val text = out.toString().trim()
            if (text.isEmpty()) ShellExecResult("", "EMPTY_OUTPUT") else ShellExecResult(text, null)
        } catch (_: Throwable) {
            ShellExecResult("", "SPAWN_FAILED")
        }
    }

    private fun describeShellFailure(failure: String?): String = when (failure) {
        "TIMEOUT" -> "shell không phản hồi sau ${SHIZUKU_CMD_TIMEOUT_MS / 1000}s (dumpsys/Shizuku kẹt) — đã hủy shell cũ, sẽ mở shell mới"
        "SHELL_EOF" -> "tiến trình shell đã chết (đầu đọc đóng)"
        "SHELL_DEAD" -> "shell không còn sống"
        "BINDER_DEAD" -> "Shizuku binder không phản hồi (app Shizuku đã dừng?)"
        "NO_PERMISSION" -> "chưa cấp quyền Shizuku cho app"
        "SPAWN_FAILED" -> "không tạo được tiến trình shell mới qua Shizuku"
        "EMPTY_OUTPUT" -> "shell chạy xong nhưng không trả output"
        else -> "không rõ ($failure)"
    }

    /**
     * Report khi shell lỗi: giữ số đo tốt cuối cùng (tối đa 60s) kèm ghi chú rõ
     * ràng, thay vì trả report trống mang nhãn mặc định của chế độ Phổ thông.
     */
    private fun shizukuStaleReport(note: String, state: ShizukuState, managerPackage: String? = null): SysfsProbeReport {
        val last = lastGoodShizukuReport
        val now = SystemClock.elapsedRealtime()
        if (last != null && now - lastGoodShizukuAtMs <= SHIZUKU_STALE_MAX_AGE_MS) {
            val ageSec = (now - lastGoodShizukuAtMs) / 1000
            val vbusTxt = last.vbusVoltageV?.let { String.format("%.2fV", it) } ?: "N/A"
            val ibusTxt = last.ibusCurrentA?.let { String.format("%.2fA", it) } ?: "N/A"
            return last.copy(
                privilegeStatusText = "Shizuku: $note — đang giữ số đo cuối từ ${ageSec}s trước ($vbusTxt × $ibusTxt), sẽ thử lại",
                // v3.6: đang giữ số đo cũ, không phải đang đo trực tiếp — không còn
                // "granted" nữa để UI hiện màu vàng + đúng nút hành động.
                isPrivilegeGranted = false,
                shizukuState = state,
                shizukuManagerPackage = managerPackage ?: last.shizukuManagerPackage,
                extraDeveloperMetrics = last.extraDeveloperMetrics +
                    " | Lỗi shell: $lastShizukuFailureReason • Lỗi liên tiếp: $shizukuShellFailures"
            )
        }
        return SysfsProbeReport(
            activeMode = AppPrivilegeMode.ADB_SHIZUKU,
            privilegeStatusText = "Shizuku: $note",
            isPrivilegeGranted = false,
            shizukuState = state,
            shizukuManagerPackage = managerPackage,
            vbusSourcePath = "Đang thử kết nối lại Shizuku Shell…",
            ibusSourcePath = "Đang thử kết nối lại Shizuku Shell…",
            kernelProtocolPath = "Đang thử kết nối lại Shizuku Shell…",
            extraDeveloperMetrics = if (state == ShizukuState.NOT_INSTALLED) {
                "Trạng thái Shizuku: $lastShizukuFailureReason • Hướng dẫn: Cài đặt ứng dụng Shizuku, kích hoạt qua Wireless Debugging và bấm nút 'Cấp quyền Shizuku'."
            } else {
                "Trạng thái Shizuku: $lastShizukuFailureReason"
            }
        )
    }

    /**
     * v3.9.1: mở (hoặc tái dùng) shell su. Gọi khi ĐANG giữ [rootLock].
     * - Thử lần lượt [SU_CANDIDATES]; chỉ chuyển sang đường dẫn kế khi spawn
     *   lỗi (không có file). Đã spawn được mà bị từ chối thì dừng luôn — thử tiếp
     *   chỉ làm hiện thêm hộp thoại Superuser.
     * - Bắt tay bằng `id -u` và xác minh UID 0 (trước đây chỉ echo, 2s).
     * - Thất bại thì giãn cách thử lại 5s -> 10s -> 30s.
     */
    private fun openRootShellLocked(): RootShellSession? {
        rootShell?.let { existing ->
            if (existing.isAlive) return existing
            existing.destroy()
            rootShell = null
        }
        if (SystemClock.elapsedRealtime() < nextRootRetryAtMs) return null

        var reason = "Không tìm thấy lệnh su trên máy (máy chưa Root, hoặc trình quản lý Root chưa cho app dùng su)"
        for (suPath in SU_CANDIDATES) {
            val process = try {
                ProcessBuilder(suPath).start()
            } catch (_: Throwable) {
                continue
            }
            val session = RootShellSession(process)
            val hello = session.run(ROOT_HANDSHAKE_SCRIPT, ROOT_HANDSHAKE_TIMEOUT_MS)
            val verdict = parseRootHandshake(hello.output)
            if (hello.failure == null && verdict == RootHandshakeResult.OK) {
                rootShell = session
                rootFailures = 0
                nextRootRetryAtMs = 0L
                lastRootFailureReason = ""
                return session
            }
            session.destroy()
            reason = when {
                hello.failure == "TIMEOUT" ->
                    "su không phản hồi sau ${ROOT_HANDSHAKE_TIMEOUT_MS / 1000}s (chưa bấm 'Cho phép' trong hộp thoại Superuser?)"
                verdict == RootHandshakeResult.NOT_UID0 ->
                    "su chạy nhưng không phải UID 0 ($suPath) — bản su này không cấp quyền Root thật"
                else ->
                    "Trình quản lý Root đã từ chối quyền su ($suPath)"
            }
            break
        }
        rootFailures++
        nextRootRetryAtMs = SystemClock.elapsedRealtime() + rootRetryBackoffMs(rootFailures)
        lastRootFailureReason = reason
        return null
    }

    private sealed class RootExec {
        /** Không mở được shell su UID 0. */
        data class NoRoot(val reason: String) : RootExec()
        /** Đã có Root nhưng lệnh đọc lần này lỗi (timeout/shell chết). */
        data class CommandFailed(val reason: String) : RootExec()
        data class Ok(val output: String) : RootExec()
    }

    // v3.8: chạy lệnh qua shell Root thường trực (timeout thật + xả stderr);
    // shell kẹt/chết thì hủy hẳn để lần sau mở shell mới sạch.
    // v3.9.1: tách "chưa có Root" khỏi "lệnh đọc lỗi", và output rỗng (ROM không
    // xuất node nào) KHÔNG còn bị coi là mất Root.
    private fun execRootCommand(cmd: String): RootExec = synchronized(rootLock) {
        val session = openRootShellLocked()
        if (session == null) {
            val waitMs = nextRootRetryAtMs - SystemClock.elapsedRealtime()
            val retryTxt = if (waitMs > 0) " — tự thử lại sau ${(waitMs + 999) / 1000}s" else ""
            return@synchronized RootExec.NoRoot(lastRootFailureReason + retryTxt)
        }
        val result = session.run(cmd, ROOT_CMD_TIMEOUT_MS)
        if (result.failure != null) {
            session.destroy()
            rootShell = null
            val why = when (result.failure) {
                "TIMEOUT" -> "lệnh đọc không xong sau ${ROOT_CMD_TIMEOUT_MS / 1000}s"
                "SHELL_EOF", "SHELL_DEAD" -> "shell su đã đóng"
                else -> result.failure
            }
            return@synchronized RootExec.CommandFailed(why)
        }
        RootExec.Ok(result.output.trim())
    }

    /** v3.9.1: đã có Root nhưng lần đọc này lỗi — giữ số đo tốt cuối (≤ 60s). */
    private fun rootStaleReport(reason: String): SysfsProbeReport {
        val last = lastGoodRootReport
        val now = SystemClock.elapsedRealtime()
        if (last != null && now - lastGoodRootAtMs <= ROOT_STALE_MAX_AGE_MS) {
            val ageSec = (now - lastGoodRootAtMs) / 1000
            return last.copy(
                privilegeStatusText = "✓ Root UID 0 — lần đọc này lỗi ($reason), đang giữ số đo cuối từ ${ageSec}s trước, sẽ thử lại"
            )
        }
        return SysfsProbeReport(
            activeMode = AppPrivilegeMode.ROOT_FULL,
            privilegeStatusText = "✓ Đã có Root (UID 0) nhưng lệnh đọc sysfs lỗi: $reason — sẽ thử lại",
            isPrivilegeGranted = true,
            vbusSourcePath = "Đang đọc lại với quyền Root…",
            ibusSourcePath = "Đang đọc lại với quyền Root…",
            kernelProtocolPath = "Đang đọc lại với quyền Root…"
        )
    }

    // v3.9: normalizeUnitToVolt/Amp đã chuyển sang domain/UnitNormalizers.kt
    // (dùng chung cho cả 2 site probe) — engine dùng qua import domain.*.

    fun probeByMode(mode: AppPrivilegeMode, context: Context): SysfsProbeReport {
        return when (mode) {
            AppPrivilegeMode.NORMAL_USER -> probeNormalMode()
            AppPrivilegeMode.ADB_SHIZUKU -> probeShizukuAdbMode(context)
            AppPrivilegeMode.ROOT_FULL -> probeRootMode()
        }
    }

    private fun probeNormalMode(): SysfsProbeReport {
        return SysfsProbeReport(
            activeMode = AppPrivilegeMode.NORMAL_USER,
            privilegeStatusText = "Đang chạy Chế độ Phổ thông: Chỉ dùng Android BatteryManager API",
            isPrivilegeGranted = true,
            vbusVoltageV = null,
            ibusCurrentA = null,
            vbusSourcePath = "Bị vô hiệu ở Chế độ Phổ thông (Chuyển sang ADB/Root để mở khóa)",
            ibusSourcePath = "Bị vô hiệu ở Chế độ Phổ thông (Chuyển sang ADB/Root để mở khóa)",
            kernelProtocolRaw = "",
            kernelProtocolPath = "Bị vô hiệu ở Chế độ Phổ thông",
            extraDeveloperMetrics = "Chế độ cơ bản: Không đọc sysfs Kernel. Công suất hiển thị là ước tính phía cell pin (P_bat).",
            isVbusMeasured = false,
            isKernelProtocolVerified = false
        )
    }

    private fun probeShizukuAdbMode(context: Context): SysfsProbeReport {
        val status = checkShizukuStatus(context)
        if (status.state != ShizukuState.READY) {
            // v3.5: Shizuku chưa sẵn sàng cũng không xóa số đo cuối — trả report
            // giữ số đo (nếu có) kèm lý do, thay vì report trống mang nhãn
            // mặc định của chế độ Phổ thông.
            // v3.6: server đã chết thì shell thường trực cũng chết theo — hủy hẳn
            // để lần sau mở shell mới sạch, thay vì giữ xác session cũ.
            shizukuShell?.destroy()
            shizukuShell = null
            lastShizukuFailureReason = status.message
            return shizukuStaleReport(status.message, status.state, status.managerPackage)
        }
        // v3.8: server đang chạy thì xin bind UserService chính thức (bất đồng bộ);
        // lần probe này vẫn đi đường reflection, lần sau (đã nối xong) sẽ dùng service.
        ShizukuUserServiceClient.requestBind(context)
        val statusMsg = status.message

        // Backoff: shell vừa lỗi thì đừng spawn dồn dập — giữ số đo cuối và
        // chờ tới lượt thử lại.
        val nowMs = SystemClock.elapsedRealtime()
        if (nowMs < nextShizukuRetryAtMs) {
            val waitSec = (nextShizukuRetryAtMs - nowMs + 999) / 1000
            return shizukuStaleReport("shell vừa lỗi, thử lại sau ${waitSec}s", ShizukuState.READY)
        }

        val script = """
            dumpsys battery
            echo "===SYSFS==="
            for p in /sys/class/power_supply/usb/voltage_now /sys/class/power_supply/main-charger/voltage_now /sys/class/power_supply/ac/voltage_now; do
              if [ -r "${'$'}p" ]; then echo "VBUS:${'$'}p:${'$'}(cat ${'$'}p 2>/dev/null)"; break; fi
            done
            for p in /sys/class/power_supply/usb/current_now /sys/class/power_supply/usb/input_current_now /sys/class/power_supply/main-charger/current_now; do
              if [ -r "${'$'}p" ]; then echo "IBUS:${'$'}p:${'$'}(cat ${'$'}p 2>/dev/null)"; break; fi
            done
            for p in /sys/class/power_supply/usb/usb_type /sys/class/power_supply/usb/real_type /sys/class/power_supply/usb/pd_active /sys/class/power_supply/bms/charge_type; do
              if [ -r "${'$'}p" ]; then echo "PROTO:${'$'}p:${'$'}(cat ${'$'}p 2>/dev/null)"; fi
            done
        """.trimIndent()

        val execResult = execShizukuCommand(script)
        val rawOut = execResult.output
        if (execResult.failure != null || rawOut.isEmpty()) {
            // v3.5: một lần đọc lỗi KHÔNG xóa số đo. Ghi rõ lý do, tăng backoff
            // (2s -> 4s -> 8s) rồi trả số đo cuối kèm ghi chú.
            shizukuShellFailures++
            lastShizukuFailureReason = describeShellFailure(execResult.failure)
            val backoffMs = minOf(
                SHIZUKU_MAX_BACKOFF_MS,
                1000L * (1L shl minOf(shizukuShellFailures, 3))
            )
            nextShizukuRetryAtMs = SystemClock.elapsedRealtime() + backoffMs
            return shizukuStaleReport("$statusMsg (${lastShizukuFailureReason})", ShizukuState.READY)
        }

        // v3.9: parse output gom về domain/ProbeOutputParser.kt (1 hàm duy
        // nhất cho cả 2 site Shizuku/Root, thay cho 2 khối parse trùng nhau).
        val parsed = parseProbeOutput(rawOut)
        val maxChargingMicroVolt = parsed.maxChargingMicroVolt
        val maxChargingMicroAmp = parsed.maxChargingMicroAmp
        val chargeCounterUah = parsed.chargeCounterUah
        val sysVbus = parsed.sysVbusV
        val sysVbusPath = parsed.sysVbusPath
        val sysIbus = parsed.sysIbusA
        val sysIbusPath = parsed.sysIbusPath
        val protoList = parsed.protoItems.toMutableList()
        var protoPath = parsed.protoPath

        val negotiatedVbus = sysVbus ?: normalizeUnitToVolt(maxChargingMicroVolt)
        val negotiatedIbus = sysIbus ?: normalizeUnitToAmp(maxChargingMicroAmp)

        val vbusLabel = when {
            sysVbus != null -> "$sysVbusPath (Đọc trực tiếp qua Shizuku Shell)"
            negotiatedVbus != null -> "dumpsys battery -> Max charging voltage (Điện áp thương lượng)"
            else -> "ROM ẩn thông số VBUS với quyền ADB Shell (Cần chế độ Root)"
        }

        val ibusLabel = when {
            sysIbus != null -> "$sysIbusPath (Đọc trực tiếp qua Shizuku Shell)"
            negotiatedIbus != null -> "dumpsys battery -> Max charging current (Dòng thương lượng tối đa)"
            else -> "ROM ẩn thông số IBUS với quyền ADB Shell (Cần chế độ Root)"
        }

        if (protoList.isEmpty()) {
            negotiatedProtocolTag(negotiatedVbus)?.let { pdTag ->
                protoList.add(pdTag)
                protoPath = "dumpsys battery (Shizuku ADB)"
            }
        }

        val counterMah = chargeCounterUah?.let { it / 1000 } ?: 0L
        val devExtra = buildString {
            append("Dữ liệu ADB (dumpsys): ")
            append("Dung lượng thực trong pin = ${if (counterMah > 0) "${counterMah} mAh" else "N/A"}")
            if (negotiatedVbus != null) append(" • Áp đàm phán = ${String.format("%.2fV", negotiatedVbus)}")
            if (negotiatedIbus != null) append(" • Dòng đàm phán = ${String.format("%.2fA", negotiatedIbus)}")
        }

        val protoJoined = protoList.joinToString(" | ")
        val report = SysfsProbeReport(
            activeMode = AppPrivilegeMode.ADB_SHIZUKU,
            privilegeStatusText = statusMsg,
            isPrivilegeGranted = true,
            vbusVoltageV = negotiatedVbus,
            ibusCurrentA = negotiatedIbus,
            vbusSourcePath = vbusLabel,
            ibusSourcePath = ibusLabel,
            kernelProtocolRaw = protoJoined,
            kernelProtocolPath = if (protoPath.isNotEmpty()) protoPath else "SELinux chặn usb_type đối với UID 2000",
            extraDeveloperMetrics = devExtra,
            isVbusMeasured = (negotiatedVbus != null && negotiatedVbus >= 3.5f),
            isKernelProtocolVerified = protoJoined.isNotEmpty(),
            shizukuState = ShizukuState.READY,
            // v3.5: IBUS từ dumpsys "Max charging current" là giới hạn đàm phán,
            // không phải dòng thực tế — UI phải ghi rõ để khỏi hiểu nhầm là đo thực.
            isIbusFromNegotiatedCap = (sysIbus == null && negotiatedIbus != null),
            // v3.7: ghi riêng áp/dòng đàm phán để đưa vào CSV.
            negotiatedVbusV = normalizeUnitToVolt(maxChargingMicroVolt),
            negotiatedIbusA = normalizeUnitToAmp(maxChargingMicroAmp)
        )
        // v3.5: đọc thành công thì reset lỗi/backoff và lưu làm "số đo cuối".
        shizukuShellFailures = 0
        nextShizukuRetryAtMs = 0L
        lastGoodShizukuReport = report
        lastGoodShizukuAtMs = SystemClock.elapsedRealtime()
        return report
    }

    private fun probeRootMode(): SysfsProbeReport {
        // v3.9.1: dumpsys battery chỉ gọi 1 lần (trước đây 2 lần -> hay timeout);
        // `true` cuối script để mã thoát luôn 0 dù không tìm thấy node nào.
        val script = """
            d=${'$'}(dumpsys battery 2>/dev/null)
            for p in /sys/class/power_supply/usb/voltage_now /sys/class/power_supply/main-charger/voltage_now /sys/class/power_supply/ac/voltage_now /sys/class/power_supply/charge_pump_master/cp_vbus /sys/class/power_supply/wireless/voltage_now; do
              if [ -f "${'$'}p" ]; then echo "VBUS:${'$'}p:${'$'}(cat ${'$'}p 2>/dev/null)"; break; fi
            done
            for p in /sys/class/power_supply/usb/current_now /sys/class/power_supply/usb/input_current_now /sys/class/power_supply/main-charger/current_now /sys/class/power_supply/charge_pump_master/cp_ibus; do
              if [ -f "${'$'}p" ]; then echo "IBUS:${'$'}p:${'$'}(cat ${'$'}p 2>/dev/null)"; break; fi
            done
            for p in /sys/class/power_supply/usb/usb_type /sys/class/power_supply/usb/real_type /sys/class/power_supply/usb/pd_active /sys/class/power_supply/bms/charge_type /sys/class/power_supply/usb/typec_mode; do
              if [ -f "${'$'}p" ]; then echo "PROTO:${'$'}p:${'$'}(cat ${'$'}p 2>/dev/null)"; fi
            done
            for p in /sys/class/power_supply/battery/cycle_count /sys/class/power_supply/bms/cycle_count; do
              if [ -f "${'$'}p" ]; then echo "CYCLE:${'$'}(cat ${'$'}p 2>/dev/null)"; break; fi
            done
            for p in /sys/class/power_supply/battery/charge_full /sys/class/power_supply/bms/charge_full; do
              if [ -f "${'$'}p" ]; then echo "FULL:${'$'}(cat ${'$'}p 2>/dev/null)"; break; fi
            done
            for p in /sys/class/power_supply/battery/charge_full_design /sys/class/power_supply/bms/charge_full_design; do
              if [ -f "${'$'}p" ]; then echo "DESIGN:${'$'}(cat ${'$'}p 2>/dev/null)"; break; fi
            done
            v=${'$'}(echo "${'$'}d" | grep "Max charging voltage" | cut -d: -f2 | tr -d ' '); [ -n "${'$'}v" ] && echo "NEGV:${'$'}v"
            i=${'$'}(echo "${'$'}d" | grep "Max charging current" | cut -d: -f2 | tr -d ' '); [ -n "${'$'}i" ] && echo "NEGI:${'$'}i"
            true
        """.trimIndent()

        val out = when (val exec = execRootCommand(script)) {
            is RootExec.NoRoot -> return SysfsProbeReport(
                activeMode = AppPrivilegeMode.ROOT_FULL,
                privilegeStatusText = "Chưa lấy được quyền Root: ${exec.reason}",
                isPrivilegeGranted = false,
                vbusSourcePath = "Cần cấp quyền Superuser (su) để đọc",
                ibusSourcePath = "Cần cấp quyền Superuser (su) để đọc",
                kernelProtocolPath = "Cần cấp quyền Superuser (su) để đọc",
                extraDeveloperMetrics = "Mở trình quản lý Root (SukiSU / KernelSU / Magisk / APatch) → Superuser → bật quyền cho 'Đo Công Suất Sạc'; app tự thử lại. Nếu máy chưa Root, hãy chuyển sang 'Chế độ 2: ADB (Shizuku)' hoặc 'Chế độ 1: Phổ thông'."
            )
            is RootExec.CommandFailed -> return rootStaleReport(exec.reason)
            is RootExec.Ok -> exec.output
        }

        // v3.9: parse output gom về domain/ProbeOutputParser.kt.
        val parsed = parseProbeOutput(out)
        val vbusV = parsed.sysVbusV
        val vbusPath = if (vbusV != null) "${parsed.sysVbusPath} (Root UID 0)"
            else "Không tìm thấy node VBUS trên phần cứng này"
        val ibusA = parsed.sysIbusA
        val ibusPath = if (ibusA != null) "${parsed.sysIbusPath} (Root UID 0)"
            else "Không tìm thấy node IBUS trên phần cứng này"
        // v3.7: áp/dòng đàm phán từ dumpsys (để ghi CSV).
        val negVbusV = parsed.negotiatedVbusV
        val negIbusA = parsed.negotiatedIbusA
        val protoItems = parsed.protoItems.toMutableList()
        val protoPath = parsed.protoPath.let { if (it.isNotEmpty()) "$it (Root UID 0)" else "" }
        val cycleCount = parsed.cycleCount
        val chargeFull = parsed.chargeFull
        val chargeDesign = parsed.chargeDesign

        val healthPctStr = if (chargeFull > 0f && chargeDesign > 0f) {
            val pct = (chargeFull / chargeDesign) * 100f
            val fullMah = if (chargeFull > 100_000f) chargeFull / 1000f else chargeFull
            val desMah = if (chargeDesign > 100_000f) chargeDesign / 1000f else chargeDesign
            "Độ chai pin phần cứng: Còn ${String.format("%.1f%%", pct)} (${String.format("%.0f", fullMah)} / ${String.format("%.0f mAh", desMah)})"
        } else "Độ chai pin: ROM không xuất node charge_full"

        val rootExtra = "Root BMS Telemetry: Chu kỳ sạc (Cycle Count) = ${cycleCount.ifEmpty { "N/A" }} • $healthPctStr"
        val protoJoined = protoItems.joinToString(" | ")

        return SysfsProbeReport(
            activeMode = AppPrivilegeMode.ROOT_FULL,
            privilegeStatusText = "✓ Đã kích hoạt Root Toàn Quyền (Superuser UID 0)",
            isPrivilegeGranted = true,
            vbusVoltageV = vbusV,
            ibusCurrentA = ibusA,
            vbusSourcePath = vbusPath,
            ibusSourcePath = ibusPath,
            kernelProtocolRaw = protoJoined,
            kernelProtocolPath = if (protoPath.isNotEmpty()) protoPath else "Đã đọc với quyền Root",
            extraDeveloperMetrics = rootExtra,
            // FIX: vbusV là var bị lambda forEach capture nên Kotlin không smart-cast được
            // sau null-check ("smart cast to 'Float' is impossible"). Dùng Elvis để giữ
            // đúng hành vi cũ: null -> 0f -> false, >= 3.5f -> true.
            isVbusMeasured = (vbusV ?: 0f) >= 3.5f,
            isKernelProtocolVerified = protoJoined.isNotEmpty(),
            // v3.7: áp/dòng đàm phán từ dumpsys (để ghi CSV).
            negotiatedVbusV = negVbusV,
            negotiatedIbusA = negIbusA
        ).also { report ->
            // v3.9.1: lưu làm "số đo tốt cuối" để một lần đọc lỗi không xóa số liệu.
            synchronized(rootLock) {
                lastGoodRootReport = report
                lastGoodRootAtMs = SystemClock.elapsedRealtime()
            }
        }
    }
}
