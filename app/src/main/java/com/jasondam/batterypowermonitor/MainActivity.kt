package com.jasondam.batterypowermonitor

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuProvider
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

// ============================================================================
// 1. BA CHẾ ĐỘ VẬN HÀNH NGƯỜI DÙNG (NORMAL / ADB SHIZUKU / ROOT)
// ============================================================================

enum class AppPrivilegeMode(
    val id: Int,
    val shortTitle: String,
    val fullTitle: String,
    val description: String,
    val badgeColorHex: Long
) {
    NORMAL_USER(
        id = 0,
        shortTitle = "1. Phổ thông",
        fullTitle = "Chế độ 1: Người dùng phổ thông (Standard API)",
        description = "Không truy cập Node trong Kernel (do SELinux chặn). Chỉ dùng Android BatteryManager API cơ bản: tính công suất ước tính phía cell pin (P_bat) và suy luận chuẩn sạc theo ngưỡng công suất.",
        badgeColorHex = 0xFF64748B
    ),
    ADB_SHIZUKU(
        id = 1,
        shortTitle = "2. ADB (Shizuku)",
        fullTitle = "Chế độ 2: ADB qua Shizuku (Quyền Shell UID 2000)",
        description = "Thông qua Shizuku API để chạy lệnh 'dumpsys battery' và đọc các node sysfs cho phép quyền ADB Shell. Lấy được Max Charging Voltage/Current (VBUS/IBUS đàm phán), Charge Counter và trạng thái cổng USB-C chính xác hơn.",
        badgeColorHex = 0xFF0284C7
    ),
    ROOT_FULL(
        id = 2,
        shortTitle = "3. Root (Full)",
        fullTitle = "Chế độ 3: Root Toàn Quyền (Superuser UID 0)",
        description = "Thực thi qua 'su -c' vượt hoàn toàn rào cản SELinux: Đọc trực tiếp mọi node '/sys/class/power_supply/*' (VBUS/IBUS thực, cờ pd_active, usb_type, real_type, charge_pump, cycle_count) để xác thực 100% chuẩn sạc nhanh và công suất đầu vào thực tế.",
        badgeColorHex = 0xFF059669
    );

    companion object {
        fun fromId(id: Int): AppPrivilegeMode = entries.firstOrNull { it.id == id } ?: NORMAL_USER
    }
}

// ============================================================================
// 2. MÔ HÌNH DỮ LIỆU ĐO LƯỜNG (TÁCH BẠCH PHÍA PIN & PHÍA CỔNG VBUS)
// ============================================================================

data class SysfsProbeReport(
    val activeMode: AppPrivilegeMode = AppPrivilegeMode.NORMAL_USER,
    val privilegeStatusText: String = "Chế độ Phổ thông (Không đọc Kernel Node)",
    val isPrivilegeGranted: Boolean = true,
    val vbusVoltageV: Float? = null,
    val ibusCurrentA: Float? = null,
    val vbusSourcePath: String = "Đã tắt ở chế độ Phổ thông",
    val ibusSourcePath: String = "Đã tắt ở chế độ Phổ thông",
    val kernelProtocolRaw: String = "",
    val kernelProtocolPath: String = "Đã tắt ở chế độ Phổ thông",
    val extraDeveloperMetrics: String = "",
    val isVbusMeasured: Boolean = false,
    val isKernelProtocolVerified: Boolean = false,
    // v3.5: true khi IBUS không đọc được từ sysfs mà phải lấy từ dumpsys
    // "Max charging current" — đó là GIỚI HẠN đàm phán, không phải dòng thực tế
    // tức thời (bằng chứng: P_bat 2,61W từng lớn hơn P_vbus 2,31W, điều không
    // thể xảy ra nếu cả hai đều là công suất thực).
    val isIbusFromNegotiatedCap: Boolean = false,
    // v3.6: trạng thái Shizuku lúc probe (null = không áp dụng, vd. chế độ Phổ thông/Root).
    val shizukuState: ShizukuState? = null,
    // v3.6: package hiện tại của app Shizuku (kể cả khi đã hide/đổi tên) — UI dùng
    // để hiện nút "Mở Shizuku".
    val shizukuManagerPackage: String? = null,
    // v3.7: Áp/dòng đàm phán từ dumpsys "Max charging voltage/current"
    // (giới hạn thương lượng với củ sạc, KHÔNG phải giá trị đo thực) — ghi
    // vào CSV để lần sau biết ngay củ sạc đàm phán 5V hay 9V (bằng chứng
    // 10/11: V_Bus sysfs chỉ ~4,4V, không phân biệt được 5V/9V PDO).
    val negotiatedVbusV: Float? = null,
    val negotiatedIbusA: Float? = null
)

data class BatteryTelemetry(
    val batCurrentMa: Float = 0f,
    val batCurrentAmp: Float = 0f,
    val batVoltageVolt: Float = 0f,
    val cellSeriesCount: Int = 1,
    val effectiveBatPowerW: Float = 0f,
    val sysfsReport: SysfsProbeReport = SysfsProbeReport(),
    val vbusInputPowerW: Float? = null,
    val temperatureC: Float = 0f,
    val levelPercent: Int = 0,
    val isCharging: Boolean = false,
    val plugType: String = "Chưa cắm sạc",
    val healthStatus: String = "Tốt"
)

data class LogSample(
    val timestampMs: Long,
    val timeFormatted: String,
    val modeName: String,
    val batVoltageV: Float,
    val batCurrentA: Float,
    val batPowerW: Float,
    val vbusVoltageV: Float?,
    val ibusCurrentA: Float?,
    val vbusPowerW: Float?,
    val tempC: Float,
    val levelPct: Int,
    val protocolLabel: String
)

data class ChargingSessionRecord(
    val sessionId: String,
    val startTime: String,
    var endTime: String,
    val startLevel: Int,
    var endLevel: Int,
    var peakBatPowerW: Float,
    var avgBatPowerW: Float,
    var peakVbusPowerW: Float?,
    var maxTempC: Float,
    var accumulatedMah: Float,
    var detectedProtocol: String,
    var referenceChargerName: String,
    var privilegeModeUsed: String,
    var samplesCount: Int,
    val csvFilePath: String
)

data class ChargerSpecProfile(
    val brand: String,
    val productName: String,
    val modelCode: String,
    val maxPowerW: Int,
    val portsConfig: String,
    val primaryControllerIc: String,
    val protocolChipIc: String,
    val ganPowerFet: String,
    val supportedProtocols: List<String>,
    val pdoProfiles: String,
    val ppsOrAvsRange: String,
    val dimensionsWeight: String,
    val accentColorHex: Long,
    val verificationStatus: String,
    val sourceTitle: String,
    val sourceUrl: String
)

data class ProtocolDetectionResult(
    val isVerifiedFromKernel: Boolean,
    val primaryStandard: String,
    val technicalExplanation: String,
    val powerBasisNote: String,
    val verificationBadge: String
)

// Đoạn mã do anh Jason cung cấp (09/11) — kiểm tra Shizuku đã cài đặt bằng cách
// tra cứu quyền API_V23 trong PackageManager. Cách này vẫn work khi Shizuku bị
// hide: tính năng Hide đổi tên package (vd. moe.shizuku.privileged.api.x7k9p)
// nên mọi cách kiểm tra dựa trên tên package gốc đều báo "không cài đặt"; còn
// bảng đăng ký quyền thì vẫn biết package nào đã khai báo quyền này, dù tên
// package đã đổi. (ShizukuProvider.PERMISSION = "moe.shizuku.manager.permission.API_V23".)
private fun Context.shizukuPermission() =
    runCatching {
        packageManager.getPermissionInfo(ShizukuProvider.PERMISSION, 0)
    }.getOrNull()

fun Context.isShizukuInstalled() =
    shizukuPermission() != null

fun Context.getShizukuPackageName() =
    shizukuPermission()?.packageName

/** Trạng thái Shizuku (v3.6): phân biệt "chưa cài" với "đã cài nhưng server chưa chạy". */
enum class ShizukuState { READY, NOT_INSTALLED, INSTALLED_NOT_RUNNING, NO_PERMISSION }

data class ShizukuStatus(
    val state: ShizukuState,
    val message: String,
    val managerPackage: String? = null
)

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
    private const val ROOT_CMD_TIMEOUT_MS = 1800L

    /** v3.8: hủy mọi shell thường trực (gọi khi service dừng) để không rò tiến trình. */
    fun shutdown() {
        shizukuShell?.destroy()
        shizukuShell = null
        rootShell?.destroy()
        rootShell = null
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

    private fun openRootShell(): RootShellSession? {
        rootShell?.let { existing ->
            if (existing.isAlive) return existing
            existing.destroy()
            rootShell = null
        }
        return try {
            val process = Runtime.getRuntime().exec("su")
            val session = RootShellSession(process)
            // Bắt tay: shell phải phản hồi thì mới đưa vào dùng.
            val hello = session.run("echo BPM_SHELL_OK", 2000L)
            if (hello.failure != null || !hello.output.contains("BPM_SHELL_OK")) {
                session.destroy()
                null
            } else {
                rootShell = session
                session
            }
        } catch (_: Throwable) {
            null
        }
    }

    // v3.8: chạy lệnh qua shell Root thường trực (timeout thật + xả stderr);
    // shell kẹt/chết thì hủy hẳn để lần sau mở shell mới sạch.
    private fun execRootCommand(cmd: String): Pair<Boolean, String> {
        val session = openRootShell() ?: return false to ""
        val result = session.run(cmd, ROOT_CMD_TIMEOUT_MS)
        if (result.failure != null) {
            session.destroy()
            rootShell = null
            return false to ""
        }
        val text = result.output.trim()
        return if (text.isNotBlank()) true to text else false to ""
    }

    // v3.8: Mọi nguồn vào đều là µV theo hợp đồng (sysfs voltage_now và dumpsys
    // "Max charging voltage" đều dùng đơn vị micro) — chia thẳng cho 1e6, KHÔNG
    // đoán đơn vị bằng ngưỡng (thang cũ đọc nhầm 40.000µV thành 40V).
    private fun normalizeUnitToVolt(raw: Float?): Float? {
        if (raw == null) return null
        val v = abs(raw)
        if (v <= 100f) return null // < 100µV: không phải điện áp thật
        return v / 1_000_000f
    }

    // v3.8: như trên — mọi nguồn vào đều là µA (sysfs current_now, dumpsys
    // "Max charging current"). Thang ngưỡng 50.000 cũ đọc nhầm 40.000µA = 40mA
    // thành 40.000mA → công suất ảo ~160W.
    private fun normalizeUnitToAmp(raw: Float?): Float? {
        if (raw == null) return null
        val i = abs(raw)
        if (i <= 1f) return null // < 1µA: không phải dòng thật
        return i / 1_000_000f
    }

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

        var maxChargingMicroVolt: Float? = null
        var maxChargingMicroAmp: Float? = null
        var chargeCounterUah: Long? = null
        var sysVbus: Float? = null
        var sysVbusPath = ""
        var sysIbus: Float? = null
        var sysIbusPath = ""
        val protoList = mutableListOf<String>()
        var protoPath = ""

        rawOut.lineSequence().forEach { line ->
            val t = line.trim()
            when {
                t.startsWith("Max charging voltage:", ignoreCase = true) -> {
                    maxChargingMicroVolt = t.substringAfter(":").trim().toFloatOrNull()
                }
                t.startsWith("Max charging current:", ignoreCase = true) -> {
                    maxChargingMicroAmp = t.substringAfter(":").trim().toFloatOrNull()
                }
                t.startsWith("Charge counter:", ignoreCase = true) -> {
                    chargeCounterUah = t.substringAfter(":").trim().toLongOrNull()
                }
                t.startsWith("VBUS:") -> {
                    val parts = t.split(":")
                    if (parts.size >= 3) {
                        sysVbusPath = parts[1]
                        sysVbus = normalizeUnitToVolt(parts[2].toFloatOrNull())
                    }
                }
                t.startsWith("IBUS:") -> {
                    val parts = t.split(":")
                    if (parts.size >= 3) {
                        sysIbusPath = parts[1]
                        sysIbus = normalizeUnitToAmp(parts[2].toFloatOrNull())
                    }
                }
                t.startsWith("PROTO:") -> {
                    val parts = t.split(":")
                    if (parts.size >= 3) {
                        val v = parts.subList(2, parts.size).joinToString(":").trim()
                        if (v.isNotEmpty() && v != "0" && !v.equals("Unknown", true)) {
                            protoList.add("${File(parts[1]).name}=$v")
                            if (protoPath.isEmpty()) protoPath = parts[1]
                        }
                    }
                }
            }
        }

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

        if (protoList.isEmpty() && negotiatedVbus != null && negotiatedVbus >= 4.5f) {
            val pdTag = when {
                negotiatedVbus >= 19.0f -> "dumpsys_negotiated=HV_20V (${String.format("%.1fV", negotiatedVbus)})"
                negotiatedVbus >= 14.0f -> "dumpsys_negotiated=HV_15V (${String.format("%.1fV", negotiatedVbus)})"
                negotiatedVbus >= 8.5f -> "dumpsys_negotiated=FastCharge_9V (${String.format("%.1fV", negotiatedVbus)})"
                else -> "dumpsys_negotiated=Standard_5V (${String.format("%.1fV", negotiatedVbus)})"
            }
            protoList.add(pdTag)
            protoPath = "dumpsys battery (Shizuku ADB)"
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
        val script = """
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
            v=${'$'}(dumpsys battery 2>/dev/null | grep "Max charging voltage" | cut -d: -f2 | tr -d ' '); [ -n "${'$'}v" ] && echo "NEGV:${'$'}v"
            i=${'$'}(dumpsys battery 2>/dev/null | grep "Max charging current" | cut -d: -f2 | tr -d ' '); [ -n "${'$'}i" ] && echo "NEGI:${'$'}i"
        """.trimIndent()

        val (rootOk, out) = execRootCommand(script)
        if (!rootOk) {
            return SysfsProbeReport(
                activeMode = AppPrivilegeMode.ROOT_FULL,
                privilegeStatusText = "Không lấy được quyền Root (Thiết bị chưa Root hoặc bạn đã từ chối quyền su)",
                isPrivilegeGranted = false,
                vbusSourcePath = "Cần cấp quyền Superuser (su) để đọc",
                ibusSourcePath = "Cần cấp quyền Superuser (su) để đọc",
                kernelProtocolPath = "Cần cấp quyền Superuser (su) để đọc",
                extraDeveloperMetrics = "Nếu máy chưa Root, hãy chuyển sang 'Chế độ 2: ADB (Shizuku)' hoặc 'Chế độ 1: Phổ thông'."
            )
        }

        var vbusV: Float? = null
        var vbusPath = "Không tìm thấy node VBUS trên phần cứng này"
        var ibusA: Float? = null
        var ibusPath = "Không tìm thấy node IBUS trên phần cứng này"
        // v3.7: áp/dòng đàm phán từ dumpsys (để ghi CSV).
        var negVbusV: Float? = null
        var negIbusA: Float? = null
        val protoItems = mutableListOf<String>()
        var protoPath = ""
        var cycleCount = ""
        var chargeFull = 0f
        var chargeDesign = 0f

        out.lineSequence().forEach { line ->
            val t = line.trim()
            when {
                t.startsWith("VBUS:") -> {
                    val parts = t.split(":")
                    if (parts.size >= 3) {
                        val candidate = normalizeUnitToVolt(parts[2].toFloatOrNull())
                        if (candidate != null) {
                            vbusV = candidate
                            vbusPath = "${parts[1]} (Root UID 0)"
                        }
                    }
                }
                t.startsWith("IBUS:") -> {
                    val parts = t.split(":")
                    if (parts.size >= 3) {
                        val candidate = normalizeUnitToAmp(parts[2].toFloatOrNull())
                        if (candidate != null) {
                            ibusA = candidate
                            ibusPath = "${parts[1]} (Root UID 0)"
                        }
                    }
                }
                t.startsWith("PROTO:") -> {
                    val parts = t.split(":")
                    if (parts.size >= 3) {
                        val v = parts.subList(2, parts.size).joinToString(":").trim()
                        if (v.isNotEmpty() && v != "0" && !v.equals("Unknown", true)) {
                            protoItems.add("${File(parts[1]).name}=$v")
                            if (protoPath.isEmpty()) protoPath = "${parts[1]} (Root UID 0)"
                        }
                    }
                }
                t.startsWith("CYCLE:") -> cycleCount = t.substringAfter(":").trim()
                t.startsWith("FULL:") -> chargeFull = t.substringAfter(":").trim().toFloatOrNull() ?: 0f
                t.startsWith("DESIGN:") -> chargeDesign = t.substringAfter(":").trim().toFloatOrNull() ?: 0f
                // v3.7: áp/dòng đàm phán từ dumpsys (để ghi CSV).
                t.startsWith("NEGV:") -> negVbusV = normalizeUnitToVolt(t.substringAfter(":").trim().toFloatOrNull())
                t.startsWith("NEGI:") -> negIbusA = normalizeUnitToAmp(t.substringAfter(":").trim().toFloatOrNull())
            }
        }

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
        )
    }
}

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

// ============================================================================
// 4. DANH MỤC CỦ SẠC THAM KHẢO & ĐỐI CHIẾU THỦ CÔNG (CÓ LINK NGUỒN RÕ RÀNG)
// ============================================================================

object ChargerCatalogRepository {
    val chargers = listOf(
        ChargerSpecProfile(
            brand = "Apple",
            productName = "Apple 20W USB-C Power Adapter",
            modelCode = "A2305 / A2940",
            maxPowerW = 20,
            portsConfig = "1x USB-C",
            primaryControllerIc = "PI InnoSwitch3-Pro (Tùy biến cho Apple)",
            protocolChipIc = "Infineon / Cypress CYPD3135 (USB-IF PD 3.0)",
            ganPowerFet = "Silicon MOSFET truyền thống (Không dùng GaN)",
            supportedProtocols = listOf("USB PD 3.0 (Fixed PDO)", "Apple 2.4A", "USB DCP 5V/1.5A"),
            pdoProfiles = "5V/3A (15W), 9V/2.22A (20W)",
            ppsOrAvsRange = "Không hỗ trợ PPS (Chỉ có 2 mức Fixed PDO)",
            dimensionsWeight = "42 × 42 × 27 mm • 60g",
            accentColorHex = 0xFF38BDF8,
            verificationStatus = "Đã kiểm chứng Teardown (ChargerLAB)",
            sourceTitle = "ChargerLAB: Teardown of New Apple 20W Charger (A2940)",
            sourceUrl = "https://www.chargerlab.com/updated-power-ic-teardown-of-new-apple-20w-charger-a2940"
        ),
        ChargerSpecProfile(
            brand = "Apple",
            productName = "Apple 35W Dual USB-C Port Power Adapter",
            modelCode = "A2676",
            maxPowerW = 35,
            portsConfig = "2x USB-C (Tự động chia tải thông minh)",
            primaryControllerIc = "Power Integrations InnoSwitch4-CZ + ClampZero",
            protocolChipIc = "Infineon EZ-PD CCG3PA (Dual-Port PD 3.0)",
            ganPowerFet = "PowiGaN Integrated Switch",
            supportedProtocols = listOf("USB PD 3.0 (Fixed PDO)", "Apple 2.4A", "DCP"),
            pdoProfiles = "5V/3A, 9V/3A, 15V/2.33A, 20V/1.75A (35W Max)",
            ppsOrAvsRange = "Không hỗ trợ PPS • Chia tải 17.5W + 17.5W hoặc 27.5W + 7.5W",
            dimensionsWeight = "56 × 56 × 28 mm • 115g",
            accentColorHex = 0xFF38BDF8,
            verificationStatus = "Đã kiểm chứng Teardown (ChargerLAB)",
            sourceTitle = "ChargerLAB: Teardown of Apple A2676 35W Dual USB-C Charger",
            sourceUrl = "https://www.chargerlab.com/teardown-of-apple-a2676-35w-charger-dual-usb-c-port-fast-charging"
        ),
        ChargerSpecProfile(
            brand = "Apple",
            productName = "Apple 40W Dynamic Power Adapter (with 60W Max)",
            modelCode = "A3351",
            maxPowerW = 60,
            portsConfig = "1x USB-C (40W liên tục / 60W Peak Dynamic)",
            primaryControllerIc = "Đang cập nhật mã IC cụ thể (Tham khảo tài liệu Apple)",
            protocolChipIc = "USB-PD 3.1 Controller (Hỗ trợ Apple Dynamic Power)",
            ganPowerFet = "Cấu trúc GaN mật độ cao",
            supportedProtocols = listOf("USB PD 3.1", "USB PD 3.0", "Apple 2.4A"),
            pdoProfiles = "5V/3A, 9V/3A, 15V/2.67A (40W) • Peak 20V/3A (60W)",
            ppsOrAvsRange = "Cơ chế Dynamic Power theo tài liệu kỹ thuật iPhone 17 Pro",
            dimensionsWeight = "50 × 50 × 28 mm • 98g",
            accentColorHex = 0xFF0284C7,
            verificationStatus = "Thông số công bố của Apple Support",
            sourceTitle = "Apple Support: iPhone 17 Pro Tech Specs (Model A3351)",
            sourceUrl = "https://support.apple.com/en-us/125091"
        ),
        ChargerSpecProfile(
            brand = "Apple",
            productName = "Apple 140W USB-C GaN Power Adapter",
            modelCode = "A3607 / A2452",
            maxPowerW = 140,
            portsConfig = "1x USB-C (PD 3.1 EPR)",
            primaryControllerIc = "NXP PFC + STMicro / Onsemi LLC Controller",
            protocolChipIc = "Infineon Custom PD 3.1 EPR Controller",
            ganPowerFet = "Infineon Custom CoolGaN + Synchronous Buck",
            supportedProtocols = listOf("USB PD 3.1 EPR", "USB PD 3.0", "AVS 15-28V", "DCP"),
            pdoProfiles = "5V/3A, 9V/3A, 15V/3A, 20V/4.7A, 28V/5A (140W)",
            ppsOrAvsRange = "AVS (Adjustable Voltage Supply): 15V–28V @ 140W Max (Không có PPS 3.3-21V)",
            dimensionsWeight = "95.7 × 74.4 × 28.5 mm • 285g",
            accentColorHex = 0xFF38BDF8,
            verificationStatus = "Đã kiểm chứng Teardown (ChargerLAB)",
            sourceTitle = "ChargerLAB: Teardown of Apple 140W USB-C Power Adapter (A3607)",
            sourceUrl = "https://www.chargerlab.com/teardown-of-apple-140w-usb-c-power-adapter-a3607"
        ),
        ChargerSpecProfile(
            brand = "Baseus",
            productName = "Baseus GaN2 Quick Charger Dual-C 45W",
            modelCode = "CCGAN-M02",
            maxPowerW = 45,
            portsConfig = "2x USB-C (30W + 18W khi cắm 2 cổng)",
            primaryControllerIc = "ON Semiconductor NCP1342 QR PWM (Tham khảo dòng GaN2)",
            protocolChipIc = "iSmartWare SW3516H Dual-Port Buck & Protocol",
            ganPowerFet = "Navitas GaNFast NV6115",
            supportedProtocols = listOf("USB PD 3.0", "PPS", "QC 3.0", "QC 2.0", "SCP", "FCP", "AFC"),
            pdoProfiles = "5V/3A, 9V/3A, 12V/3A, 15V/3A, 20V/2.25A (45W)",
            ppsOrAvsRange = "PPS: 3.3V–11V @ 3A (33W Max)",
            dimensionsWeight = "62 × 32 × 30 mm • 85g",
            accentColorHex = 0xFF38BDF8,
            verificationStatus = "Thông số công bố của hãng (IC tham khảo dòng GaN2)",
            sourceTitle = "Baseus GaN2 45W Dual Type-C Official Specs",
            sourceUrl = "https://lifemobile.lk/product/baseus-gan-45w-dual-type-c-mini-quick-charger/"
        ),
        ChargerSpecProfile(
            brand = "Baseus",
            productName = "Baseus GaN5 Pro Fast Charger 65W (2C1A)",
            modelCode = "CCGAN65C5",
            maxPowerW = 65,
            portsConfig = "2x USB-C + 1x USB-A",
            primaryControllerIc = "iSmartWare SW1125P Integrated GaN Master IC (SR: SW1608)",
            protocolChipIc = "2x iSmartWare SW3516P Buck & Multi-Protocol IC",
            ganPowerFet = "iSmartWare SW1125P Monolithic GaN FET",
            supportedProtocols = listOf("USB PD 3.0", "PPS", "QC 3.0", "QC 2.0", "SCP", "FCP", "AFC"),
            pdoProfiles = "5V/3A, 9V/3A, 12V/3A, 15V/3A, 20V/3.25A (65W)",
            ppsOrAvsRange = "PPS: 3.3V–11V @ 5A (55W) / 3.3V–20V @ 3A",
            dimensionsWeight = "61 × 36 × 32 mm • 120g",
            accentColorHex = 0xFF00E5FF,
            verificationStatus = "Đã kiểm chứng Teardown (ChargerLAB)",
            sourceTitle = "ChargerLAB: Teardown of Baseus 65W GaN5 Pro (CCGAN65C5)",
            sourceUrl = "https://www.chargerlab.com/teardown-of-baseus-65w-gan5-pro-charger-ccgan65c5"
        ),
        ChargerSpecProfile(
            brand = "Baseus",
            productName = "Baseus GaN2 Pro 100W / 120W Fast Charger",
            modelCode = "CCGAN100US / CCGAN-J01",
            maxPowerW = 100,
            portsConfig = "2x USB-C + 2x USB-A (hoặc 2C1A)",
            primaryControllerIc = "NXP TEA2016AAT PFC+LLC Digital Controller",
            protocolChipIc = "Injoinic IP2726S (Chứng nhận Qualcomm QC5)",
            ganPowerFet = "Navitas NV6125 + NV6127 GaNFast",
            supportedProtocols = listOf("USB PD 3.0", "PPS", "QC 5", "QC 4+", "QC 3.0", "SCP", "FCP", "AFC"),
            pdoProfiles = "5V/3A, 9V/3A, 12V/3A, 15V/3A, 20V/5A (100W)",
            ppsOrAvsRange = "PPS: 3.3V–21V @ 5A (100W Max)",
            dimensionsWeight = "94 × 54 × 30 mm • 220g",
            accentColorHex = 0xFF0EA5E9,
            verificationStatus = "Đã kiểm chứng Teardown (ChargerLAB)",
            sourceTitle = "ChargerLAB: Teardown of Baseus 100W GaN II Fast Charger (QC 5.0)",
            sourceUrl = "https://www.chargerlab.com/teardown-of-baseus-100w-gan-ii-fast-charger-qc-5-0"
        ),
        ChargerSpecProfile(
            brand = "Baseus",
            productName = "Baseus GaN5 Pro 140W PD 3.1 Fast Charger",
            modelCode = "CCGAN140C5",
            maxPowerW = 140,
            portsConfig = "2x USB-C + 1x USB-A",
            primaryControllerIc = "ON Semiconductor NCP1623 PFC + NCP1342",
            protocolChipIc = "Weltrend WT6676F PD 3.1 + iSmartWare SW3516H",
            ganPowerFet = "Navitas NV6134A GaNFast IC",
            supportedProtocols = listOf("USB PD 3.1 EPR", "USB PD 3.0", "PPS", "AVS", "QC 4+", "QC 3.0", "SCP", "FCP"),
            pdoProfiles = "5V/3A, 9V/3A, 12V/3A, 15V/3A, 20V/5A, 28V/5A (140W)",
            ppsOrAvsRange = "PPS: 3.3V–21V @ 5A • AVS: 15V–28V @ 140W",
            dimensionsWeight = "90 × 59 × 30 mm • 304g",
            accentColorHex = 0xFFF59E0B,
            verificationStatus = "Đã kiểm chứng Teardown (ChargerLAB)",
            sourceTitle = "ChargerLAB: Teardown of Baseus 140W PD3.1 GaN5 Pro Charger",
            sourceUrl = "https://www.chargerlab.com/teardown-of-baseus-140w-pd3-1-gan-5-pro-fast-charger-2c1a"
        ),
        ChargerSpecProfile(
            brand = "Belkin",
            productName = "Belkin BoostCharge Compact 45W GaN Wall Charger",
            modelCode = "WCA013 (WCA013dqWH / WCA013myWH)",
            maxPowerW = 45,
            portsConfig = "1x USB-C (45W PD 3.1 + PPS)",
            primaryControllerIc = "Integrated QR GaN Controller + Allpower APG077N01G SR",
            protocolChipIc = "Injoinic IP2723T (USB-IF PD 3.0 & PPS TID: 3135)",
            ganPowerFet = "Allpower APNE70R200K GaN Power Device",
            supportedProtocols = listOf("USB PD 3.1 / 3.0", "PPS", "QC 4+", "QC 3.0", "FCP", "SCP", "AFC", "Apple 2.4A"),
            pdoProfiles = "5V/3A, 9V/3A, 12V/3A, 15V/3A, 20V/2.25A (45W)",
            ppsOrAvsRange = "PPS: 5.0V–16.0V @ 2.8A–3.0A (Theo Belkin FAQ & KM003C Test)",
            dimensionsWeight = "39.5 × 34.9 × 34.8 mm • 57g",
            accentColorHex = 0xFF10B981,
            verificationStatus = "Đã kiểm chứng Teardown & Belkin Official FAQ",
            sourceTitle = "ChargerLAB Teardown WCA013 & Belkin Support Article #336958",
            sourceUrl = "https://www.chargerlab.com/teardown-of-belkin-boostcharge-45w-gan-wall-charger-spider-man-limited-edition-wca013yz"
        ),
        ChargerSpecProfile(
            brand = "Belkin",
            productName = "Belkin BoostCharge Pro Dual USB-C 65W GaN Charger",
            modelCode = "WCH013 (WCH013dqWH / BBC013)",
            maxPowerW = 65,
            portsConfig = "2x USB-C (65W Single hoặc 45W + 20W Dual)",
            primaryControllerIc = "Power Integrations InnoSwitch3-Pro / Navitas GaN (Tham khảo)",
            protocolChipIc = "USB-PD 3.0 + PPS Dual-Port Controller",
            ganPowerFet = "Navitas GaNFast Series",
            supportedProtocols = listOf("USB PD 3.0", "PPS", "Apple 2.4A", "DCP"),
            pdoProfiles = "5V/3A, 9V/3A, 15V/3A, 20V/3.25A (65W Max)",
            ppsOrAvsRange = "PPS: 3.3V–21.0V @ 3.25A",
            dimensionsWeight = "58 × 42 × 30 mm • 118g",
            accentColorHex = 0xFF10B981,
            verificationStatus = "Thông số công bố của Belkin Support (#333638)",
            sourceTitle = "Belkin Official Support: WCH013 Power Specifications",
            sourceUrl = "https://www.belkin.com/support-article/?articleNum=333638"
        ),
        ChargerSpecProfile(
            brand = "Belkin",
            productName = "Belkin BoostCharge Pro 140W 4-Port GaN Charger",
            modelCode = "WCH014 (WCH014dqWH / WCH014myWH)",
            maxPowerW = 140,
            portsConfig = "3x USB-C + 1x USB-A (C1: 140W, C2/C3: 65W, A: 12W)",
            primaryControllerIc = "Onsemi NCP1622 PFC + Joulwatt JW1550A (140W) + SouthChip SC3023 (65W)",
            protocolChipIc = "Weltrend WT6676 (C1 PD 3.1) + 2x Canyon CY2333 (C2/C3 QC5/PD3.0)",
            ganPowerFet = "Navitas NV6136C + Innoscience INN650DA260A GaN + BASiC SiC Diode",
            supportedProtocols = listOf("USB PD 3.1 EPR", "USB PD 3.0", "PPS", "QC 5", "QC 3.0", "Apple 2.4A"),
            pdoProfiles = "C1: 5V/3A, 9V/3A, 15V/3A, 20V/5A, 28V/5A (140W) • C2/C3: 20V/3.25A",
            ppsOrAvsRange = "C1 PPS: 5V–21V @ 5A • C2/C3 PPS: 3.3V–21V @ 3.25A",
            dimensionsWeight = "96.0 × 77.3 × 30.9 mm • 327g",
            accentColorHex = 0xFF2563EB,
            verificationStatus = "Đã kiểm chứng Teardown (ChargerLAB)",
            sourceTitle = "ChargerLAB: Teardown of Belkin 140W 4-Port GaN (WCH014)",
            sourceUrl = "https://www.chargerlab.com/teardown-of-belkin-boostcharge-pro-140w-4-port-gan-wall-charger-wch014"
        ),
        ChargerSpecProfile(
            brand = "Xiaomi",
            productName = "Xiaomi 33W USB-A Fast Charger",
            modelCode = "MDY-16-EF / MDY-11-EZ",
            maxPowerW = 33,
            portsConfig = "1x USB-A (Chân đặc trưng Xiaomi hỗ trợ PD & QC)",
            primaryControllerIc = "Power Integrations InnoSwitch3-CP",
            protocolChipIc = "Weltrend WT6615F / Fitipower FP6606C",
            ganPowerFet = "Silicon SuperJunction MOSFET",
            supportedProtocols = listOf("Xiaomi 33W Mi Turbo", "USB PD 3.0", "PPS", "QC 3.0", "QC 2.0"),
            pdoProfiles = "5V/3A, 9V/3A, 12V/2.25A, 20V/1.35A",
            ppsOrAvsRange = "Mi PPS: 3.3V–11V @ 3A (33W Max)",
            dimensionsWeight = "46.8 × 28.0 × 55.4 mm • 82g",
            accentColorHex = 0xFFFF6900,
            verificationStatus = "Đã kiểm chứng Teardown (ChargerLAB)",
            sourceTitle = "ChargerLAB: Teardown of Xiaomi 33W Charger (MDY-16-EF)",
            sourceUrl = "https://www.chargerlab.com/teardown-of-xiaomi-33w-usb-a-charger-mdy-16-ef"
        ),
        ChargerSpecProfile(
            brand = "Xiaomi",
            productName = "Xiaomi 67W GaN 3-Port Charger (2C1A)",
            modelCode = "MDY-19-EA",
            maxPowerW = 67,
            portsConfig = "2x USB-C + 1x USB-A (67W Surge / 65W PD)",
            primaryControllerIc = "HYASiC HYC3657 + HYC906M Integrated GaN Solution",
            protocolChipIc = "2x iSmartWare SW356M Buck & Protocol IC + Vergiga VS3620GEMC",
            ganPowerFet = "HYASiC Integrated GaN FET",
            supportedProtocols = listOf("Xiaomi 67W Surge Turbo", "USB PD 3.0", "PPS", "QC 5", "QC 3.0", "DCP"),
            pdoProfiles = "5V/3A, 9V/3A, 15V/3A, 20V/3.25A (65W PD)",
            ppsOrAvsRange = "PPS 1: 3.6V–11V @ 6.1A (67W) • PPS 2: 3.6V–20V @ 3.25A",
            dimensionsWeight = "50.0 × 50.1 × 30.1 mm • 104g",
            accentColorHex = 0xFFFF6900,
            verificationStatus = "Đã kiểm chứng Teardown (ChargerLAB)",
            sourceTitle = "ChargerLAB: Teardown of Xiaomi 67W GaN Charger (MDY-19-EA)",
            sourceUrl = "https://www.chargerlab.com/teardown-of-xiaomi-67w-gan-charger-mdy-19-ea"
        ),
        ChargerSpecProfile(
            brand = "Xiaomi",
            productName = "Xiaomi 100W GaN Charger (Xiaomi 17 Series)",
            modelCode = "MDY-18-EW",
            maxPowerW = 100,
            portsConfig = "1x USB-C (Zero Standby Power Architecture)",
            primaryControllerIc = "SouthChip SC3005Z Primary Controller + SC3501 SR",
            protocolChipIc = "SouthChip Custom Protocol IC 'C4' (Mi HyperCharge + PD)",
            ganPowerFet = "Navitas NV6144C GaNFast + Silan Synchronous Rectifier",
            supportedProtocols = listOf("Xiaomi 100W HyperCharge", "USB PD 3.0 (65W)", "PPS", "QC 4+", "QC 3.0"),
            pdoProfiles = "5V/3A, 9V/3A, 15V/3A, 20V/3.25A (65W PD) • 20V/5A (100W)",
            ppsOrAvsRange = "Proprietary PPS: 3.6V–20V @ 5A (100W Max)",
            dimensionsWeight = "55 × 49 × 28 mm • 125g",
            accentColorHex = 0xFFFF6900,
            verificationStatus = "Đã kiểm chứng Teardown (ChargerLAB)",
            sourceTitle = "ChargerLAB: Teardown of Xiaomi 100W GaN Charger (MDY-18-EW)",
            sourceUrl = "https://www.chargerlab.com/teardown-of-xiaomi-100w-gan-charger-for-xiaomi-17-series-mdy-18-ew"
        ),
        ChargerSpecProfile(
            brand = "Xiaomi",
            productName = "Xiaomi 120W HyperCharge Combo (Type-A)",
            modelCode = "MDY-14-EE / MDY-14-EG",
            maxPowerW = 120,
            portsConfig = "1x USB-A (Kèm cáp 6A chân C có E-Marker riêng)",
            primaryControllerIc = "ON Semiconductor NCP1342 + Custom PFC (Tham khảo dòng 120W)",
            protocolChipIc = "Weltrend WT6633P (Giao thức mã hóa Xiaomi HyperCharge)",
            ganPowerFet = "Navitas GaNFast NV6127 / Innoscience GaN",
            supportedProtocols = listOf("Xiaomi 120W HyperCharge", "USB PD 3.0 (65W)", "PPS", "QC 3.0", "QC 2.0"),
            pdoProfiles = "5V/3A, 9V/3A, 11V/6A, 20V/6A (120W Max) • PD: 20V/3.25A (65W)",
            ppsOrAvsRange = "Mi PPS: 3.6V–11V @ 6A / 3.6V–20V @ 6A (120W)",
            dimensionsWeight = "56.0 × 60.0 × 28.8 mm • 150g",
            accentColorHex = 0xFFFF5500,
            verificationStatus = "Thông số công bố của Xiaomi Global",
            sourceTitle = "Xiaomi Official: 120W HyperCharge Combo Specifications",
            sourceUrl = "https://www.mi.com/my/product/xiaomi-120w-hypercharge-combo-type-a/"
        ),
        // =====================================================================
        // v3.3 — BỔ SUNG 2023–2026: Anker / Samsung / Cuktech / Ugreen /
        // Nothing + ngoại lệ Baseus GaN2 Lite CCGAN65US.
        // Quy tắc ghi chú (đừng sửa lén): IC nào chưa có teardown thì ghi
        // "Chưa công bố teardown", PPS nào chưa có dải APDO thì ghi
        // "Chưa xác minh", kích thước nào khác nhau theo vùng thì ghi rõ
        // biến thể đã chọn. Ảnh sản phẩm dùng vector nội bộ (v3.8), không
        // hotlink ảnh từ CDN hãng nữa.
        // =====================================================================
        ChargerSpecProfile(
            brand = "Anker",
            productName = "Anker Nano Charger (45W, Smart Display, 180° Foldable)",
            modelCode = "A121D",
            maxPowerW = 45,
            portsConfig = "1x USB-C",
            primaryControllerIc = "Chưa công bố teardown",
            protocolChipIc = "Chưa công bố teardown",
            ganPowerFet = "GaN (chi tiết IC chưa công bố)",
            supportedProtocols = listOf("USB PD 3.0", "PPS 3A (không hỗ trợ PPS 5A)"),
            pdoProfiles = "5V/3A, 9V/3A, 15V/3A, 20V/2,25A (45W)",
            ppsOrAvsRange = "PPS đã đo (LTT Labs): 5–16V/3A; tài liệu hãng nói tới 21V nhưng test 02/2026 chỉ đo tối đa 16V",
            dimensionsWeight = "34 × 35,5 × 40 mm • 75g (bản US chân gập; bản UK 3 chân khác kích thước, đừng trộn)",
            accentColorHex = 0xFF00A9E0,
            verificationStatus = "Thông số công bố của hãng (2025) + đo PPS của LTT Labs (chưa có teardown)",
            sourceTitle = "Anker A121D Official + LTT Labs Testing",
            sourceUrl = "https://www.anker.com/products/a121d-45w-usb-c-fast-charger-foldable-plug-compact"
        ),
        ChargerSpecProfile(
            brand = "Anker",
            productName = "Anker Prime Charger (100W, 3 Ports, GaN)",
            modelCode = "A2688",
            maxPowerW = 100,
            portsConfig = "2x USB-C + 1x USB-A (3 cổng dùng chung tối đa 89W theo hãng)",
            primaryControllerIc = "Chưa công bố teardown",
            protocolChipIc = "Chưa công bố teardown",
            ganPowerFet = "GaN (chi tiết IC chưa công bố)",
            supportedProtocols = listOf("USB PD 3.0 (suy ra từ PDO; QC/PPS chưa xác minh)"),
            pdoProfiles = "C1/C2 riêng: 5V/3A, 9V/3A, 15V/3A, 20V/5A (100W) • A: 5V/3A, 9V/2A, 10V/2,25A, 12V/1,5A (22,5W) • Chia: C1+C2 = 65W+35W; C1/C2+A = 65W+22,5W",
            ppsOrAvsRange = "Chưa xác minh (trang chính hãng không công bố dải PPS cho A2688)",
            dimensionsWeight = "43,5 × 29 × 67,8 mm • 170g (không tính chân cắm)",
            accentColorHex = 0xFF00A9E0,
            verificationStatus = "Thông số công bố của hãng (2024, dòng Prime 07/08/2024; chưa có teardown)",
            sourceTitle = "Anker A2688 Official + MacRumors Prime Launch 07/08/2024",
            sourceUrl = "https://www.anker.com/products/a2688-anker-prime-charger-100w-3-ports-gan"
        ),
        ChargerSpecProfile(
            brand = "Anker",
            productName = "Anker Charger (140W, 4-Port, PD 3.1)",
            modelCode = "A2697 (B2697 là mã bundle củ + cáp)",
            maxPowerW = 140,
            portsConfig = "3x USB-C + 1x USB-A, màn hình hiển thị công suất/nhiệt độ từng cổng (4 cổng cùng lúc 134W)",
            primaryControllerIc = "Chưa công bố teardown",
            protocolChipIc = "Chưa công bố teardown",
            ganPowerFet = "GaN (chi tiết IC chưa công bố)",
            supportedProtocols = listOf("USB PD 3.1", "PPS", "BC1.2, Apple, QC 3.0, FCP, AFC (nguồn thứ cấp Amchoi, không phải bảng chính hãng)"),
            pdoProfiles = "C1/C2 riêng: 9V/3A, 15V/3A, 20V/5A, 28V/5A (140W; chính hãng không liệt kê 5V cho C1/C2 một cổng) • C3: 5V/3A, 9V/3A, 15V/2,65A, 20V/2A (40W) • A1: 5V/3A, 9V/2A, 12V/1,5A, 10V/2,25A, 11V/3A (33W) • Chia: C1+C2 = 70W+70W; C1+C2+C3 = 65W+45W+30W",
            ppsOrAvsRange = "PPS: 4,5–20V/5A (100W) cho C1/C2 (trang chính hãng Anker CA)",
            dimensionsWeight = "69 × 69 × 36 mm • củ 275g, kèm cáp 395g (chính hãng; Amchoi ghi 295g — ưu tiên chính hãng)",
            accentColorHex = 0xFF00A9E0,
            verificationStatus = "Thông số công bố của hãng (CES 2025; chưa có teardown)",
            sourceTitle = "Anker A2697 Official (CA) + Notebookcheck CES 2025",
            sourceUrl = "https://www.anker.com/ca/products/a2697-anker-charger-140w-4-port"
        ),
        ChargerSpecProfile(
            brand = "Samsung",
            productName = "Samsung 25W PD Power Adapter",
            modelCode = "EP-T2510 (kèm cáp US: EP-T2510XBEGUS; chỉ củ: EP-T2510NBEGUS)",
            maxPowerW = 25,
            portsConfig = "1x USB-C",
            primaryControllerIc = "Chưa công bố teardown",
            protocolChipIc = "Chưa công bố teardown",
            ganPowerFet = "GaN Tech (Samsung ZA ghi; có thể khác theo vùng)",
            supportedProtocols = listOf("USB PD 3.0", "PPS", "Samsung Super Fast Charging 25W"),
            pdoProfiles = "5V/3A, 9V/2,77A",
            ppsOrAvsRange = "PPS: 3,3–5,9V/3A hoặc 3,3–11,0V/2,25A",
            dimensionsWeight = "46,0 × 26,2 × 68,9 mm • 73g (bản kèm cáp; bản EU leaflet 38 × 66,9 × 22 mm / 51,6g, bản US đại lý 49,0 × 68,74 × 27,1 mm / 87,7g — đã chọn 1 biến thể)",
            accentColorHex = 0xFF1428A0,
            verificationStatus = "Thông số công bố của Samsung (2023: Amazon US Date First Available 11/10/2023; chưa có teardown)",
            sourceTitle = "Samsung US: 25W PD Power Adapter EP-T2510",
            sourceUrl = "https://www.samsung.com/us/mobile-accessories/25w-pd-power-adapter-with-usb-c-cable-black-sku-ep-t2510xbegus/"
        ),
        ChargerSpecProfile(
            brand = "Samsung",
            productName = "Samsung 45W PD Power Adapter",
            modelCode = "EP-T4511 (kèm cáp 5A US: EP-T4511XBEGUS; chỉ củ: EP-T4511NBEGUS)",
            maxPowerW = 45,
            portsConfig = "1x USB-C",
            primaryControllerIc = "Chưa công bố teardown",
            protocolChipIc = "Chưa công bố teardown",
            ganPowerFet = "Chưa xác minh",
            supportedProtocols = listOf("USB PD 3.0 PDO/PPS", "Samsung Super Fast Charging 2.0 45W"),
            pdoProfiles = "5V/3A, 9V/3A, 15V/3A, 20V/2,25A",
            ppsOrAvsRange = "PPS: 5,0–20,0V/2,25A (TUYỆT ĐỐI không dùng PPS 3,3–21V của mẫu cũ EP-T4510)",
            dimensionsWeight = "48 × 75,6 × 28 mm • 100,1g (Samsung HK, chân HK/UK; biến thể EU 43,5 × 81,8 × 28 mm / 92,5g — đã chọn 1 biến thể)",
            accentColorHex = 0xFF1428A0,
            verificationStatus = "Thông số công bố của Samsung (năm ra mắt CHƯA XÁC MINH chính thức; chưa có teardown)",
            sourceTitle = "Samsung HK: 45W Power Adapter EP-T4511",
            sourceUrl = "https://www.samsung.com/hk_en/mobile-accessories/45w-power-adapter-black-ep-t4511xbeggb/"
        ),
        ChargerSpecProfile(
            brand = "Samsung",
            productName = "Samsung 60W Power Adapter",
            modelCode = "EP-T6010 (bản US: EP-T6010NBEGUS)",
            maxPowerW = 60,
            portsConfig = "1x USB-C",
            primaryControllerIc = "Chưa công bố teardown",
            protocolChipIc = "Chưa công bố teardown",
            ganPowerFet = "Chưa xác minh",
            supportedProtocols = listOf("USB PD 3.1 PDO/PPS", "Samsung Super Fast Charging 3.0 60W"),
            pdoProfiles = "5V/3A, 9V/3A, 15V/3A, 20V/3A",
            ppsOrAvsRange = "PPS: 5–20V/3A",
            dimensionsWeight = "48,0 × 73,7 × 28,0 mm • 121,0g (Samsung UAE; biến thể LB 46,0 × 85,3 × 28 mm / 114,59g, IN 60 × 78,4 × 34 mm / 167g — đã chọn 1 biến thể)",
            accentColorHex = 0xFF1428A0,
            verificationStatus = "Thông số công bố của Samsung (2026: Samsung Ấn Độ Launch date 25/02/2026; chưa có teardown)",
            sourceTitle = "Samsung US: 60W PD Power Adapter EP-T6010",
            sourceUrl = "https://www.samsung.com/us/mobile-accessories/60w-pd-power-adapter-black-sku-ep-t6010nbegus/"
        ),
        ChargerSpecProfile(
            brand = "Cuktech",
            productName = "CUKTECH 15 — 140W GaN Charger (4-Port)",
            modelCode = "AD1404U (bản US: AD1404US)",
            maxPowerW = 140,
            portsConfig = "3x USB-C + 1x USB-A (hướng dẫn: C1/C2 140W, C3 100W, USB-A 33W; đa cổng ví dụ C1+C2 = 100W+33W, 4 cổng = 65W+45W+5V/1,5A+5V/1,5A)",
            primaryControllerIc = "Chưa công bố teardown",
            protocolChipIc = "Chưa công bố teardown",
            ganPowerFet = "GaN (chi tiết IC chưa công bố)",
            supportedProtocols = listOf("USB PD 3.1", "PPS", "QC", "FCP", "SCP", "AFC (theo hướng dẫn)"),
            pdoProfiles = "Chưa xác minh (tài liệu tìm được không liệt kê bảng PDO cố định đầy đủ; chỉ biết điện áp tối đa 28V theo listing và chuẩn PD 3.1)",
            ppsOrAvsRange = "Chưa xác minh (chỉ biết hỗ trợ PPS, không có dải APDO)",
            dimensionsWeight = "79,9 × 65 × 32 mm • 335g (trang chính thức; Notebookcheck ghi ~331g và C3 33W / USB-A 18W — mâu thuẫn, cần đối chiếu nhãn máy thật)",
            accentColorHex = 0xFFFF6D00,
            verificationStatus = "Thông số công bố của hãng (2025, Notebookcheck 24/04/2025; chưa có teardown)",
            sourceTitle = "CUKTECH Official 140W + Notebookcheck 2025",
            sourceUrl = "https://cuktech.com/products/1406"
        ),
        ChargerSpecProfile(
            brand = "Cuktech",
            productName = "CUKTECH 10 Ultra Charger (120W, màn hình TFT)",
            modelCode = "AD1204U",
            maxPowerW = 120,
            portsConfig = "3x USB-C + 1x USB-A, màn hình TFT 1,57 inch, Bluetooth, Mi Home (C1/C2 120W chỉ khi input 200–240V; input 100–130V tối đa 100W; tổng đa cổng 120W với 2 đầu vào / 110W với 1 đầu vào)",
            primaryControllerIc = "Chưa công bố teardown",
            protocolChipIc = "Chưa công bố teardown",
            ganPowerFet = "GaN (chi tiết IC chưa công bố)",
            supportedProtocols = listOf("USB PD", "PPS", "UFCS", "Xiaomi HyperCharge 120W", "Huawei SCP/FCP", "QC (công nghệ ADC2.0)"),
            pdoProfiles = "C1/C2: 5V/3A, 9V/3A, 12V/3A, 15V/3A, 20V/5A, 11V/6A (100W); 20V/6A (120W, chỉ Input 2) • C3: 5V/3A, 9V/3A, 12V/2,5A, 15V/2A, 11V/4A (44W) • USB-A: 5V/3A, 9V/2A, 12V/1,5A, 11V/3A (33W)",
            ppsOrAvsRange = "Chưa xác minh (hướng dẫn chỉ ghi hỗ trợ PPS trong nhóm ADC2.0, không có dải APDO)",
            dimensionsWeight = "67 × 76 × 33 mm • ~234g (TaiwanNews)",
            accentColorHex = 0xFFFF6D00,
            verificationStatus = "Thông số từ hướng dẫn + báo chí (2026, Philippines; chưa tìm thấy trang chính thức cuktech.com cho mẫu này, chưa có teardown — ảnh tạm từ manuals.plus)",
            sourceTitle = "CUKTECH 10 Ultra — Manuals.plus + TaiwanNews 01/06/2026",
            sourceUrl = "https://manuals.plus/ae/1005009872196070"
        ),
        ChargerSpecProfile(
            brand = "Cuktech",
            productName = "CUKTECH Multi-ports GaN Charger 65W (2C1A, A15C)",
            modelCode = "A15CEU (hướng dẫn/FCC: AD653N)",
            maxPowerW = 65,
            portsConfig = "2x USB-C + 1x USB-A (C1/C2 65W, USB-A 5V/3A, 9V/2,5A, 10V/2,25A, 12V/1,87A)",
            primaryControllerIc = "Chưa công bố teardown",
            protocolChipIc = "Chưa công bố teardown",
            ganPowerFet = "GaN (chi tiết IC chưa công bố)",
            supportedProtocols = listOf("USB PD 3.0", "PPS", "QC 4+/3.0", "Samsung Super Fast Charging 2.0", "AFC", "FCP", "SCP"),
            pdoProfiles = "C1/C2: 5V/3A, 9V/3A, 12V/3A, 15V/3A, 20V/3,25A (65W)",
            ppsOrAvsRange = "Chưa xác minh (trang chính hãng chỉ ghi hỗ trợ PPS, không có dải APDO)",
            dimensionsWeight = "53 × 28 × 53,9 mm • 143g (cân nặng theo Digitec, không phải trang chính hãng)",
            accentColorHex = 0xFFFF6D00,
            verificationStatus = "Thông số công bố của hãng (bằng chứng sớm nhất: file hướng dẫn 07/09/2023, chưa có thông cáo ra mắt chính thức; chưa có teardown)",
            sourceTitle = "CUKTECH Official A15C 65W GaN Charger 2C1A",
            sourceUrl = "https://cuktech.com/products/a15c-cuktech-65w-gan-charger-2c1a"
        ),
        ChargerSpecProfile(
            brand = "Ugreen",
            productName = "UGREEN Nexode Pro 100W 3-Port GaN Mini Fast Charger",
            modelCode = "X757 (SKU EU: 15203)",
            maxPowerW = 100,
            portsConfig = "2x USB-C + 1x USB-A",
            primaryControllerIc = "Chưa công bố teardown",
            protocolChipIc = "Chưa công bố teardown",
            ganPowerFet = "GaN (chi tiết IC chưa công bố)",
            supportedProtocols = listOf("USB PD 3.0", "PPS", "QC 4+/3.0/2.0", "SCP (10V/2,25A)", "FCP", "AFC", "Apple 5V/2,4A", "Samsung 5V/2A", "BC1.2"),
            pdoProfiles = "C1: 5V/3A, 9V/3A, 12V/3A, 15V/3A, 20V/5A (100W) • C2: 5V/3A, 9V/3A, 12V/2,5A (30W) • A: 5V/3A, 9V/2A, 12V/1,5A, 10V/2,25A (22,5W)",
            ppsOrAvsRange = "Chưa xác minh (trang chính hãng chỉ ghi có PPS, không công bố dải PPS)",
            dimensionsWeight = "71 × 43 × 33 mm • cân nặng chưa xác minh (trang chính hãng không ghi)",
            accentColorHex = 0xFF2EBD85,
            verificationStatus = "Thông số công bố của hãng (dòng Nexode Pro công bố 20/12/2023; chưa có teardown)",
            sourceTitle = "UGREEN EU: Nexode Pro 100W + Mighty Gadget",
            sourceUrl = "https://eu.ugreen.com/products/ugreen-nexode-pro-100w-gan-fast-charger"
        ),
        ChargerSpecProfile(
            brand = "Ugreen",
            productName = "UGREEN Nexode Pro 160W 4-Port GaN Mini Fast Charger",
            modelCode = "X763 (SKU EU: 25095; bản Ấn Độ: 25877)",
            maxPowerW = 160,
            portsConfig = "3x USB-C + 1x USB-A (tổng 160W, cổng đơn tối đa 140W)",
            primaryControllerIc = "Chưa công bố teardown",
            protocolChipIc = "Chưa công bố teardown",
            ganPowerFet = "GaN (chi tiết IC chưa công bố)",
            supportedProtocols = listOf("UFCS", "USB PD 3.1/3.0", "PPS", "QC 5/QC 4+/QC 3+", "SCP (10V/2,25A)", "FCP", "AFC", "Apple 5V/2,4A", "Samsung 5V/2A", "BC1.2"),
            pdoProfiles = "C1: 5V/3A, 9V/3A, 12V/3A, 15V/3A, 20V/5A, 28V/5A (140W) • C2: 5V/3A, 9V/3A, 12V/3A, 15V/3A, 20V/5A (100W) • C3: 5V/3A, 9V/3A, 12V/2,5A (30W) • A: 5V/3A, 9V/2A, 12V/1,5A, 10V/2,25A (22,5W)",
            ppsOrAvsRange = "Chưa xác minh (trang chính hãng chỉ ghi có PPS, không công bố dải PPS)",
            dimensionsWeight = "70 × 70 × 33 mm • 443g (trang chính hãng EU)",
            accentColorHex = 0xFF2EBD85,
            verificationStatus = "Thông số công bố của hãng (dòng Nexode Pro công bố 20/12/2023; chưa có teardown; Nexode 140W CD289 bị loại vì ra mắt 2022)",
            sourceTitle = "UGREEN EU: Nexode Pro 160W + Mighty Gadget",
            sourceUrl = "https://eu.ugreen.com/de/collections/3c-products/products/ugreen-nexode-pro-160w-gan-fast-charger"
        ),
        ChargerSpecProfile(
            brand = "Ugreen",
            productName = "UGREEN Nexode Air 65W USB-C Charger (GaN, Foldable Plug)",
            modelCode = "X860 (SKU toàn cầu: 95169; SKU US: 75813)",
            maxPowerW = 65,
            portsConfig = "1x USB-C (kèm cáp USB-C 1m 100W trong hộp theo Notebookcheck)",
            primaryControllerIc = "Chưa công bố teardown",
            protocolChipIc = "Chưa công bố teardown",
            ganPowerFet = "GaN (chi tiết IC chưa công bố)",
            supportedProtocols = listOf("USB PD 3.0", "PD 3.2 65W (đo TinkerVault)", "QC 3.0/2.0", "AFC", "FCP", "Apple 5V/2,4A", "BC1.2", "AVS SPR 9–20V/3A (đo TinkerVault)"),
            pdoProfiles = "5V/3A, 9V/3A, 12V/3A, 15V/3A, 20V/3,25A (65W)",
            ppsOrAvsRange = "PPS: 5–11V/5A (đo bằng KM003C, TinkerVault; hãng chỉ ghi chung là có PPS)",
            dimensionsWeight = "~40,5 × 33 × 31 mm • ~73g (Notebookcheck; bản EU TinkerVault: 33 × 31 × 40 mm / 76g — chênh do biến thể phích cắm)",
            accentColorHex = 0xFF2EBD85,
            verificationStatus = "Thông số công bố của hãng + đo kiểm (2026, dòng Nexode Air; chưa có teardown)",
            sourceTitle = "UGREEN US: Nexode Air 65W + Notebookcheck 23/06/2026",
            sourceUrl = "https://us.ugreen.com/products/nexode-air-usb-c-charger-65w-gan-foldable-plug"
        ),
        ChargerSpecProfile(
            brand = "Nothing",
            productName = "Nothing Power (45W) — củ sạc chính hãng duy nhất của Nothing",
            modelCode = "Chưa xác minh (mã model) — các shop ghi mâu thuẫn SH-103 / C347 / C304",
            maxPowerW = 45,
            portsConfig = "1x USB-C (không kèm cáp theo một số listing)",
            primaryControllerIc = "Chưa công bố teardown",
            protocolChipIc = "Chưa công bố teardown",
            ganPowerFet = "Chưa xác minh",
            supportedProtocols = listOf("USB PD 3.0", "PPS", "QC 4.0+", "QC 3.0", "QC 2.0"),
            pdoProfiles = "5V/3A, 9V/3A, 12V/3A, 15V/3A, 20V/2,25A (45W)",
            ppsOrAvsRange = "PPS: 3,3–11V/4,05A và 3,3–21V/2,14A",
            dimensionsWeight = "33,4 × 44,8 × 89,5 mm • 101g (EU; UK 33,4 × 44,8 × 86,4 mm / 113g, US 33,4 × 44,8 × 68,5 mm / 95g, IN 33,4 × 44,8 × 79,6 mm / 121g — theo trang chính thức Nothing)",
            accentColorHex = 0xFF334155,
            verificationStatus = "Thông số công bố của Nothing (trang chính thức; 2022 — giữ vì là củ Nothing duy nhất; chưa có teardown; mã model chưa xác minh)",
            sourceTitle = "Nothing Official: Power 45W",
            sourceUrl = "https://checkout.nothing.tech/products/power-45w"
        ),
        ChargerSpecProfile(
            brand = "Baseus",
            productName = "Baseus GaN2 Lite Quick Charger C+U 65W",
            modelCode = "CCGAN65US",
            maxPowerW = 65,
            portsConfig = "1x USB-C + 1x USB-A (KHÔNG phải single-port; C riêng 65W, A riêng 45W, đồng thời 45W+18W = 63W)",
            primaryControllerIc = "Chưa công bố teardown",
            protocolChipIc = "Chưa công bố teardown",
            ganPowerFet = "GaN2 (chi tiết IC chưa công bố)",
            supportedProtocols = listOf("USB PD 3.0", "QC 3.0", "PPS", "SCP", "FCP", "AFC", "QC 4.0/4.0+ cho cổng USB-A (Baltrade B01)"),
            pdoProfiles = "USB-C: 5V/3A, 9V/3A, 12V/3A, 15V/3A, 20V/3,25A • USB-A: 4,5V/5A, 5V/4,5A, 5V/3A, 9V/3A, 12V/3A, 20V/2,25A (Digitec; Baltrade B01 không liệt kê 4,5V/5A)",
            ppsOrAvsRange = "Chưa xác minh (các nguồn chỉ ghi tên PPS, không có dải APDO cho bản C+U)",
            dimensionsWeight = "100 × 35 × 30 mm • 115g (Digitec B02; B01 ghi 35 × 30 × 99 mm / 110g — cùng thân máy, chênh do cách đo)",
            accentColorHex = 0xFF00E5FF,
            verificationStatus = "Mã CCGAN65US; thông số theo dòng GaN2 Lite C+U 65W; 2022 (ngoài khung 3 năm); chưa có teardown; 'Lite' không có định nghĩa chính thức (nhỏ/nhẹ hơn ~30% theo Baltrade)",
            sourceTitle = "Baseus GaN2 Lite C+U 65W — Digitec + Baltrade (CCGAN2L-B01/B02)",
            sourceUrl = "https://www.digitec.ch/en/s1/product/baseus-gan2-lite-quick-chargercu-65w-eu-white-65-w-1-portion-usb-chargers-21090035"
        )
    )

    fun analyzeChargingProtocol(telemetry: BatteryTelemetry): ProtocolDetectionResult {
        if (!telemetry.isCharging) {
            return ProtocolDetectionResult(
                isVerifiedFromKernel = true,
                primaryStandard = "Chưa cắm sạc (Đang xả pin)",
                technicalExplanation = "Thiết bị đang lấy điện từ cell pin. Không có giao tiếp thương lượng nguồn VBUS.",
                powerBasisNote = "P_bat = ${String.format("%.2fW", telemetry.effectiveBatPowerW)} (V_bat = ${String.format("%.2fV", telemetry.batVoltageVolt)})",
                verificationBadge = "Trạng thái chờ"
            )
        }

        val sys = telemetry.sysfsReport
        val pUsed = telemetry.vbusInputPowerW ?: telemetry.effectiveBatPowerW
        val powerSourceStr = if (telemetry.vbusInputPowerW != null) {
            if (sys.isIbusFromNegotiatedCap) {
                // v3.5: IBUS là "Max charging current" từ dumpsys — giới hạn đàm phán,
                // không phải dòng thực tế tức thời, nên P_vbus ở đây là giới hạn trên.
                "Giới hạn đàm phán VBUS×IBUS (≤ ${String.format("%.2fW", pUsed)}) [${sys.activeMode.shortTitle}] — IBUS là Max charging current, không phải dòng thực tế"
            } else {
                "Đo từ VBUS×IBUS (${String.format("%.2fW", pUsed)}) [${sys.activeMode.shortTitle}]"
            }
        } else {
            "Ước tính từ phía cell pin P_bat (${String.format("%.2fW", pUsed)}) [${sys.activeMode.shortTitle}]"
        }

        if (sys.isKernelProtocolVerified) {
            val rawUpper = sys.kernelProtocolRaw.uppercase()
            val parsedName = when {
                rawUpper.contains("PD_PPS") || rawUpper.contains("APDO") ->
                    "USB PD 3.0 / 3.1 — Chế độ PPS (APDO)"
                rawUpper.contains("PD_DRP") || rawUpper.contains("PD_ACTIVE=1") || rawUpper.contains("USB_TYPE=[C] PD") || rawUpper.contains("USB_PD") ->
                    "USB Power Delivery (USB PD Fixed PDO)"
                rawUpper.contains("HVDCP_3P5") -> "Qualcomm Quick Charge 3+ (QC 3.5)"
                rawUpper.contains("HVDCP_3") -> "Qualcomm Quick Charge 3.0"
                rawUpper.contains("HVDCP") -> "Qualcomm Quick Charge 2.0 (HVDCP)"
                rawUpper.contains("DUMPSYS_NEGOTIATED=HV_20V") -> "Sạc nhanh cao áp 20V (Đọc từ ADB dumpsys battery)"
                rawUpper.contains("DUMPSYS_NEGOTIATED=HV_15V") -> "Sạc nhanh 15V PD (Đọc từ ADB dumpsys battery)"
                rawUpper.contains("DUMPSYS_NEGOTIATED=FASTCHARGE_9V") -> "Sạc nhanh 9V PD / QC (Đọc từ ADB dumpsys battery)"
                rawUpper.contains("CDP") -> "USB Charging Downstream Port (CDP 5V/1.5A)"
                rawUpper.contains("DCP") -> "USB Dedicated Charging Port (DCP / Adapter)"
                else -> "Chuẩn báo từ hệ thống: ${sys.kernelProtocolRaw}"
            }

            val badgeText = if (sys.activeMode == AppPrivilegeMode.ROOT_FULL) {
                "✓ XÁC THỰC KERNEL (ROOT)"
            } else {
                "✓ XÁC THỰC QUA ADB (SHIZUKU)"
            }

            return ProtocolDetectionResult(
                isVerifiedFromKernel = true,
                primaryStandard = parsedName,
                technicalExplanation = "Nguồn dữ liệu (${sys.kernelProtocolPath}): [${sys.kernelProtocolRaw}].",
                powerBasisNote = powerSourceStr,
                verificationBadge = badgeText
            )
        }

        val modeHint = when (sys.activeMode) {
            AppPrivilegeMode.NORMAL_USER -> "Đang ở Chế độ 1 (Phổ thông): Không truy cập Kernel Node. Hãy chuyển sang Chế độ 2 (Shizuku) hoặc Chế độ 3 (Root) để đọc VBUS và chuẩn sạc chính xác hơn."
            AppPrivilegeMode.ADB_SHIZUKU -> "Đang ở Chế độ 2 (ADB Shizuku): Hãy đảm bảo Shizuku đang chạy và đã cấp quyền cho ứng dụng."
            AppPrivilegeMode.ROOT_FULL -> "Đang ở Chế độ 3 (Root): Thiết bị chưa cấp quyền 'su' hoặc ROM không xuất cờ giao thức."
        }

        return when {
            pUsed >= 50f -> ProtocolDetectionResult(
                isVerifiedFromKernel = false,
                primaryStandard = "Sạc siêu nhanh công suất cao (>50W tại Pin)",
                technicalExplanation = "$modeHint Với công suất nạp vào cell pin đạt ${String.format("%.1fW", pUsed)}, mạch sạc đang chạy chế độ Charge Pump dòng cao.",
                powerBasisNote = powerSourceStr,
                verificationBadge = "⚠️ ƯỚC TÍNH TỪ P_BAT (${sys.activeMode.shortTitle})"
            )
            pUsed >= 22f -> ProtocolDetectionResult(
                isVerifiedFromKernel = false,
                primaryStandard = "Sạc nhanh USB-PD / PPS (Ngưỡng 22W–50W tại Pin)",
                technicalExplanation = "$modeHint Công suất nạp phía pin đạt ${String.format("%.1fW", pUsed)} (tương đương đầu vào VBUS khoảng ${String.format("%.0fW–%.0fW", pUsed * 1.1f, pUsed * 1.2f)}).",
                powerBasisNote = powerSourceStr,
                verificationBadge = "⚠️ ƯỚC TÍNH TỪ P_BAT (${sys.activeMode.shortTitle})"
            )
            pUsed >= 12f -> ProtocolDetectionResult(
                isVerifiedFromKernel = false,
                primaryStandard = "Sạc nhanh cơ bản 12W–22W (PD 9V / QC 2.0–3.0 / PPS)",
                technicalExplanation = "$modeHint Công suất phía pin (${String.format("%.1fW", pUsed)}) tương ứng cấu hình 9V/2A hoặc giai đoạn giảm dòng khi pin >60%.",
                powerBasisNote = powerSourceStr,
                verificationBadge = "⚠️ ƯỚC TÍNH TỪ P_BAT (${sys.activeMode.shortTitle})"
            )
            else -> {
                val isHighSoc = telemetry.levelPercent >= 75
                ProtocolDetectionResult(
                    isVerifiedFromKernel = false,
                    primaryStandard = if (isHighSoc) "Giai đoạn sạc bão hòa CV Stage (>75% Pin)" else "Sạc tiêu chuẩn 5V (<12W tại Pin)",
                    technicalExplanation = if (isHighSoc) {
                        "Pin đã đạt ${telemetry.levelPercent}%, IC nguồn chủ động hạ dòng nạp xuống ${String.format("%.2fA", telemetry.batCurrentAmp)} để bảo vệ cell pin."
                    } else {
                        "$modeHint Công suất nạp hiện tại là ${String.format("%.1fW", pUsed)}."
                    },
                    powerBasisNote = powerSourceStr,
                    verificationBadge = "⚠️ ƯỚC TÍNH TỪ P_BAT"
                )
            }
        }
    }
}

// ============================================================================
// 5. SINGLETON REPOSITORY (GIỮ TRẠNG THÁI QUA XOAY MÀN HÌNH + STREAMING CSV)
// ============================================================================

object TelemetryRepository {
    private const val PREFS_NAME = "battery_monitor_v3_prefs"
    private const val KEY_SESSIONS = "saved_sessions_v3_json"
    private const val KEY_PRIVILEGE_MODE = "selected_privilege_mode_id"
    private const val KEY_CELL_SERIES_COUNT = "cell_series_count"
    private const val KEY_CELL_SERIES_MANUAL = "cell_series_manual"
    private const val KEY_VOLTAGE_COMP_FACTOR = "voltage_compensation_factor"
    private const val KEY_COMPENSATION_MANUAL = "voltage_compensation_manual"
    private const val KEY_CURRENT_SCALE = "current_unit_scale"
    private const val KEY_CURRENT_SIGN = "current_unit_sign"
    private const val KEY_CURRENT_CALIBRATED = "current_unit_calibrated"
    private const val MAX_UI_SAMPLES = 120

    private val _privilegeMode = MutableStateFlow(AppPrivilegeMode.NORMAL_USER)
    val privilegeMode: StateFlow<AppPrivilegeMode> = _privilegeMode.asStateFlow()

    private val _telemetry = MutableStateFlow(BatteryTelemetry())
    val telemetry: StateFlow<BatteryTelemetry> = _telemetry.asStateFlow()

    // v3.8: tách 2 đường — P_bat (đo từ pin) và P_vbus (đo từ cổng sạc). Trước đây
    // trộn thành 1 đường (vbus ?: bat) nên đồ thị nhảy bậc khó hiểu khi VBUS rớt.
    private val _batPowerHistory = MutableStateFlow<List<Float>>(emptyList())
    val batPowerHistory: StateFlow<List<Float>> = _batPowerHistory.asStateFlow()

    private val _vbusPowerHistory = MutableStateFlow<List<Float>>(emptyList())
    val vbusPowerHistory: StateFlow<List<Float>> = _vbusPowerHistory.asStateFlow()

    private val _recentSamples = MutableStateFlow<List<LogSample>>(emptyList())
    val recentSamples: StateFlow<List<LogSample>> = _recentSamples.asStateFlow()

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    // v3.8: true khi ChargingMonitorService đang chạy — FGS chỉ chạy khi sạc/ghi.
    private val _serviceRunning = MutableStateFlow(false)
    val serviceRunning: StateFlow<Boolean> = _serviceRunning.asStateFlow()

    fun setServiceRunning(running: Boolean) {
        _serviceRunning.value = running
    }

    // v3.8: khởi động FGS ngay trước khi mở phiên ghi (cả auto lẫn ghi tay).
    // Không còn tự chạy khi mở app như v3.7.
    fun ensureMonitoringServiceRunning(context: Context) {
        val serviceIntent = Intent(context, ChargingMonitorService::class.java)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(serviceIntent)
            } else {
                context.startService(serviceIntent)
            }
        }
    }

    // v3.8: true khi phiên ghi do người dùng bấm tay (kể cả lúc xả) — phiên này
    // KHÔNG bị auto-stop khi rút sạc; chỉ dừng khi người dùng bấm dừng.
    private val _isManualSession = MutableStateFlow(false)
    val isManualSession: StateFlow<Boolean> = _isManualSession.asStateFlow()

    // v3.8: khóa đồng bộ cho mọi thao tác đổi state phiên ghi (gọi từ cả UI
    // thread và service loop Dispatchers.IO) — sửa lỗi race của v3.7.
    private val sessionLock = Any()

    private val _autoRecordEnabled = MutableStateFlow(true)
    val autoRecordEnabled: StateFlow<Boolean> = _autoRecordEnabled.asStateFlow()

    private val _cellSeriesCount = MutableStateFlow(1)
    val cellSeriesCount: StateFlow<Int> = _cellSeriesCount.asStateFlow()

    // v3.7: true khi người dùng đã chạm tay chọn 1S/2S trong phiên này —
    // lúc đó auto-detect không ghi đè lựa chọn của họ nữa.
    private val _cellSeriesManual = MutableStateFlow(false)
    val cellSeriesManual: StateFlow<Boolean> = _cellSeriesManual.asStateFlow()

    // v3.8: Hệ số bù điện áp — TÁCH KHỎI số cell (sửa lỗi nhân đôi 2S của v3.7).
    // V_bat đọc từ EXTRA_VOLTAGE thường ĐÃ LÀ tổng áp (pin 2S ~7,4–8,8V) nên
    // factor mặc định = 1. Chỉ = 2 khi người dùng bật tay cho máy 2S báo áp 1 cell.
    private val _voltageCompensationFactor = MutableStateFlow(1f)
    val voltageCompensationFactor: StateFlow<Float> = _voltageCompensationFactor.asStateFlow()

    private val _compensationManual = MutableStateFlow(false)
    val compensationManual: StateFlow<Boolean> = _compensationManual.asStateFlow()

    private val _refreshIntervalMs = MutableStateFlow(1000L)
    val refreshIntervalMs: StateFlow<Long> = _refreshIntervalMs.asStateFlow()

    private val _referenceCharger = MutableStateFlow(ChargerCatalogRepository.chargers[8])
    val referenceCharger: StateFlow<ChargerSpecProfile> = _referenceCharger.asStateFlow()

    private val _savedSessions = MutableStateFlow<List<ChargingSessionRecord>>(emptyList())
    val savedSessions: StateFlow<List<ChargingSessionRecord>> = _savedSessions.asStateFlow()

    private val _statusBanner = MutableStateFlow("")
    val statusBanner: StateFlow<String> = _statusBanner.asStateFlow()

    private var activeCsvFile: File? = null
    private var activeCsvWriter: BufferedWriter? = null
    private var activeSessionRecord: ChargingSessionRecord? = null
    private var powerSumW: Double = 0.0
    private var lastSampleTimestampMs: Long = 0L

    // v3.8 — Hiệu chuẩn đơn vị & dấu dòng theo thiết bị (sửa lỗi ngưỡng 50.000):
    // AOSP quy định CURRENT_NOW là µA, dương khi sạc — nhưng một số máy trả mA
    // hoặc đảo dấu. Học 1 lần theo máy bằng cách so dòng thô với delta của
    // CHARGE_COUNTER (µAh) trong lúc sạc, rồi nhớ vào SharedPreferences.
    private data class CurrentSample(val raw: Int, val counterMicroAh: Int, val timeMs: Long)

    private val currentSamples = mutableListOf<CurrentSample>()
    private var currentScale: Float = 1000f // raw là µA → mA = raw / 1000 (mặc định AOSP)
    private var currentSign: Float = 1f
    private var currentCalibrated: Boolean = false

    fun initHistory(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedModeId = prefs.getInt(KEY_PRIVILEGE_MODE, AppPrivilegeMode.NORMAL_USER.id)
        _privilegeMode.value = AppPrivilegeMode.fromId(savedModeId)
        _cellSeriesCount.value = prefs.getInt(KEY_CELL_SERIES_COUNT, 1).coerceIn(1, 2)
        _cellSeriesManual.value = prefs.getBoolean(KEY_CELL_SERIES_MANUAL, false)
        _voltageCompensationFactor.value =
            if (prefs.getFloat(KEY_VOLTAGE_COMP_FACTOR, 1f) == 2f) 2f else 1f
        _compensationManual.value = prefs.getBoolean(KEY_COMPENSATION_MANUAL, false)
        if (_cellSeriesCount.value == 1) {
            _voltageCompensationFactor.value = 1f
            _compensationManual.value = false
        }
        loadCurrentCalibration(context)
        _savedSessions.value = loadSessionsFromDisk(context)
    }

    // v3.8: Đổi dòng thô (CURRENT_NOW) sang mA có dấu (dương = đang sạc).
    // Trước khi hiệu chuẩn xong thì theo hợp đồng AOSP (µA, dương khi sạc).
    fun toMa(
        rawCurrent: Int,
        isCharging: Boolean,
        chargeCounterMicroAh: Int?,
        context: Context?
    ): Float {
        if (isCharging && chargeCounterMicroAh != null) {
            val nowMs = System.currentTimeMillis()
            currentSamples.add(CurrentSample(rawCurrent, chargeCounterMicroAh, nowMs))
            currentSamples.removeAll { nowMs - it.timeMs > 120_000L }
            if (!currentCalibrated && currentSamples.size >= 5) {
                val first = currentSamples.first()
                val last = currentSamples.last()
                val spanSeconds = (last.timeMs - first.timeMs) / 1000f
                // CHARGE_COUNTER là µAh → đổi sang mAh trước khi so với dòng (mA).
                val deltaMah = (last.counterMicroAh - first.counterMicroAh) / 1000f
                if (spanSeconds >= 30f && deltaMah >= 3f) {
                    val trueAvgMa = deltaMah / (spanSeconds / 3600f)
                    val sortedAbs = currentSamples.map { abs(it.raw).toFloat() }.sorted()
                    val medianRaw = sortedAbs[sortedAbs.size / 2]
                    if (medianRaw > 0f && trueAvgMa > 0f) {
                        val r = trueAvgMa / medianRaw
                        // r ≈ 0,001 → raw là µA; r ≈ 1 → raw là mA
                        // (ngưỡng giữa theo log = 0,0316).
                        currentScale = if (r < 0.0316f) 1000f else 1f
                        val sortedSigned = currentSamples.map { it.raw.toFloat() }.sorted()
                        val medianSigned = sortedSigned[sortedSigned.size / 2]
                        // Counter tăng mà dòng thô âm → máy đảo dấu.
                        currentSign = if (medianSigned < 0f) -1f else 1f
                        currentCalibrated = true
                        context?.let { saveCurrentCalibration(it) }
                        currentSamples.clear()
                    }
                }
            }
        }
        return rawCurrent.toFloat() * currentSign / currentScale
    }

    private fun loadCurrentCalibration(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        currentCalibrated = prefs.getBoolean(KEY_CURRENT_CALIBRATED, false)
        if (currentCalibrated) {
            currentScale = if (prefs.getFloat(KEY_CURRENT_SCALE, 1000f) == 1f) 1f else 1000f
            currentSign = if (prefs.getFloat(KEY_CURRENT_SIGN, 1f) < 0f) -1f else 1f
        }
    }

    private fun saveCurrentCalibration(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putFloat(KEY_CURRENT_SCALE, currentScale)
            .putFloat(KEY_CURRENT_SIGN, currentSign)
            .putBoolean(KEY_CURRENT_CALIBRATED, true)
            .apply()
    }

    fun setPrivilegeMode(context: Context, mode: AppPrivilegeMode) {
        _privilegeMode.value = mode
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putInt(KEY_PRIVILEGE_MODE, mode.id).apply()
        if (mode == AppPrivilegeMode.ADB_SHIZUKU) {
            PrivilegedTelemetryEngine.requestShizukuPermission()
        }
    }

    fun setCellSeriesCount(count: Int, context: Context? = null) {
        _cellSeriesManual.value = true
        _cellSeriesCount.value = count.coerceIn(1, 2)
        if (_cellSeriesCount.value == 1) {
            _voltageCompensationFactor.value = 1f
            _compensationManual.value = false
        }
        context?.let { saveCellSettings(it) }
    }

    // v3.8: Bật/tắt bù áp ×2 cho máy 2S báo áp 1 cell. Chỉ có ý nghĩa khi cells == 2.
    fun setVoltageCompensationFactor(factor: Float, context: Context? = null) {
        _voltageCompensationFactor.value = if (factor == 2f) 2f else 1f
        _compensationManual.value = true
        context?.let { saveCellSettings(it) }
    }

    private fun saveCellSettings(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putInt(KEY_CELL_SERIES_COUNT, _cellSeriesCount.value)
            .putBoolean(KEY_CELL_SERIES_MANUAL, _cellSeriesManual.value)
            .putFloat(KEY_VOLTAGE_COMP_FACTOR, _voltageCompensationFactor.value)
            .putBoolean(KEY_COMPENSATION_MANUAL, _compensationManual.value)
            .apply()
    }

    // v3.7: Tự nhận diện số cell theo V_bat (điện áp 1 cell Li-ion 3,0–4,4V;
    // pin 2S báo tổng ~7,4–8,8V qua EXTRA_VOLTAGE). Bằng chứng 10/11:
    // (2a) Plus đọc V_bat 3,70–4,10V nhưng app đang để 2S nên P_bat bị
    // nhân đôi (21,6W ghi vs ~10,8W thật). Chỉ chạy khi chưa chọn tay.
    // v3.8: V_bat đã là tổng áp nên KHÔNG nhân thêm — factor luôn = 1 ở chế độ
    // tự động; chỉ người dùng bật tay mới được ×2 (máy 2S báo áp 1 cell).
    fun autoDetectCells(vBatVolt: Float) {
        if (_cellSeriesManual.value) return
        if (vBatVolt < 2.5f) return // chưa đọc được V_bat hợp lệ
        val detected = if (vBatVolt >= 5.0f) 2 else 1
        if (_cellSeriesCount.value != detected) {
            _cellSeriesCount.value = detected
            _voltageCompensationFactor.value = 1f
            _compensationManual.value = false
        }
    }

    fun setRefreshInterval(ms: Long) {
        _refreshIntervalMs.value = ms
    }

    fun setAutoRecord(enabled: Boolean) {
        _autoRecordEnabled.value = enabled
    }

    fun setReferenceCharger(charger: ChargerSpecProfile) {
        _referenceCharger.value = charger
    }

    fun updateTelemetrySnapshot(context: Context, newSnap: BatteryTelemetry) {
        _telemetry.value = newSnap

        // v3.8: 2 series riêng — P_bat luôn có, P_vbus chỉ thêm điểm khi đo được.
        _batPowerHistory.value = (_batPowerHistory.value + newSnap.effectiveBatPowerW).takeLast(60)
        newSnap.vbusInputPowerW?.let {
            _vbusPowerHistory.value = (_vbusPowerHistory.value + it).takeLast(60)
        }

        val proto = ChargerCatalogRepository.analyzeChargingProtocol(newSnap)

        if (newSnap.isCharging && _autoRecordEnabled.value && !_isRecording.value) {
            startStreamingSession(context, newSnap, proto.primaryStandard)
        } else if (!newSnap.isCharging && _isRecording.value && !_isManualSession.value) {
            // v3.8: chỉ auto-stop phiên TỰ ĐỘNG; phiên ghi tay (kể cả đo xả) thì giữ.
            stopAndFinalizeSession(context, newSnap.levelPercent)
        }

        if (_isRecording.value && (newSnap.isCharging || _isManualSession.value)) {
            appendSampleToCsv(newSnap, proto.primaryStandard)
        }
    }

    fun startStreamingSession(
        context: Context,
        snap: BatteryTelemetry,
        protocolLabel: String,
        manual: Boolean = false
    ) {
        synchronized(sessionLock) {
            if (_isRecording.value) return
            // v3.8: FGS chỉ chạy khi đang ghi — mở service trước khi mở phiên.
            ensureMonitoringServiceRunning(context)
            val sdfFile = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault())
            val sdfHuman = SimpleDateFormat("dd/MM HH:mm:ss", Locale.getDefault())
            val now = Date()

            val dir = context.getExternalFilesDir(null) ?: context.filesDir
            val csvFile = File(dir, "ChargingLog_${sdfFile.format(now)}.csv")

            // v3.8: giữ 1 BufferedWriter mở suốt phiên (flush mỗi 10 mẫu, đóng
            // khi finalize) thay vì mở/đóng FileOutputStream cho từng mẫu.
            val writer = runCatching {
                FileOutputStream(csvFile, false).bufferedWriter().apply {
                    write("Thoi_Gian,Che_Do,V_Bat(V),I_Bat(A),P_Bat_Est(W),So_Cell,V_Bus(V),I_Bus(A),P_Vbus(W),Nhiet_Do(C),Pin(%),Chuan_Sac,Ap_Dam_Phan(V),Dong_Dam_Phan(A)\n")
                    flush()
                }
            }.getOrNull()

            activeCsvFile = csvFile
            activeCsvWriter = writer
            _isManualSession.value = manual
            powerSumW = 0.0
            lastSampleTimestampMs = System.currentTimeMillis()
            _recentSamples.value = emptyList()

            activeSessionRecord = ChargingSessionRecord(
                sessionId = "SES_${System.currentTimeMillis()}",
                startTime = sdfHuman.format(now),
                endTime = "Đang sạc...",
                startLevel = snap.levelPercent,
                endLevel = snap.levelPercent,
                peakBatPowerW = snap.effectiveBatPowerW,
                avgBatPowerW = snap.effectiveBatPowerW,
                peakVbusPowerW = snap.vbusInputPowerW,
                maxTempC = snap.temperatureC,
                accumulatedMah = 0f,
                detectedProtocol = protocolLabel,
                referenceChargerName = "${_referenceCharger.value.brand} ${_referenceCharger.value.modelCode}",
                privilegeModeUsed = _privilegeMode.value.shortTitle,
                samplesCount = 0,
                csvFilePath = csvFile.absolutePath
            )

            _isRecording.value = true
            _statusBanner.value = "Đang ghi trực tiếp (Streaming) vào: ${csvFile.name}"
        }
    }

    // v3.8: escape chuỗi tự do trong CSV theo RFC 4180 (nhân đôi dấu ").
    private fun csvEsc(v: String): String = "\"" + v.replace("\"", "\"\"") + "\""

    private fun appendSampleToCsv(snap: BatteryTelemetry, protocolLabel: String) {
        synchronized(sessionLock) {
            val writer = activeCsvWriter ?: return
            val rec = activeSessionRecord ?: return
            val nowMs = System.currentTimeMillis()
            val sdfTime = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
            val timeStr = sdfTime.format(Date(nowMs))

            val deltaHours = if (lastSampleTimestampMs > 0L) (nowMs - lastSampleTimestampMs) / 3_600_000f else 0f
            lastSampleTimestampMs = nowMs

            rec.samplesCount += 1
            rec.endLevel = snap.levelPercent
            rec.accumulatedMah += snap.batCurrentMa * deltaHours
            powerSumW += snap.effectiveBatPowerW
            rec.avgBatPowerW = (powerSumW / rec.samplesCount).toFloat()
            rec.privilegeModeUsed = _privilegeMode.value.shortTitle

            if (snap.effectiveBatPowerW > rec.peakBatPowerW) rec.peakBatPowerW = snap.effectiveBatPowerW
            if (snap.vbusInputPowerW != null) {
                val curPeakVbus = rec.peakVbusPowerW ?: 0f
                if (snap.vbusInputPowerW > curPeakVbus) rec.peakVbusPowerW = snap.vbusInputPowerW
            }
            if (snap.temperatureC > rec.maxTempC) rec.maxTempC = snap.temperatureC
            rec.detectedProtocol = protocolLabel

            val vbusStr = snap.sysfsReport.vbusVoltageV?.let { String.format(Locale.US, "%.3f", it) } ?: "N/A"
            val ibusStr = snap.sysfsReport.ibusCurrentA?.let { String.format(Locale.US, "%.3f", it) } ?: "N/A"
            val pvbusStr = snap.vbusInputPowerW?.let { String.format(Locale.US, "%.2f", it) } ?: "N/A"
            // v3.7: áp/dòng đàm phán (dumpsys Max charging) — để biết củ sạc đàm phán 5V hay 9V.
            val negVbusStr = snap.sysfsReport.negotiatedVbusV?.let { String.format(Locale.US, "%.2f", it) } ?: "N/A"
            val negIbusStr = snap.sysfsReport.negotiatedIbusA?.let { String.format(Locale.US, "%.2f", it) } ?: "N/A"
            val modeTag = snap.sysfsReport.activeMode.shortTitle

            runCatching {
                writer.write(
                    "$timeStr,${csvEsc(modeTag)},${String.format(Locale.US, "%.3f", snap.batVoltageVolt)}," +
                            "${String.format(Locale.US, "%.3f", snap.batCurrentAmp)}," +
                            "${String.format(Locale.US, "%.2f", snap.effectiveBatPowerW)}," +
                            "${snap.cellSeriesCount}S,$vbusStr,$ibusStr,$pvbusStr," +
                            "${String.format(Locale.US, "%.1f", snap.temperatureC)}," +
                            "${snap.levelPercent},${csvEsc(protocolLabel)},$negVbusStr,$negIbusStr\n"
                )
                if (rec.samplesCount % 10 == 0) writer.flush()
            }

            val sampleObj = LogSample(
                timestampMs = nowMs,
                timeFormatted = timeStr,
                modeName = modeTag,
                batVoltageV = snap.batVoltageVolt,
                batCurrentA = snap.batCurrentAmp,
                batPowerW = snap.effectiveBatPowerW,
                vbusVoltageV = snap.sysfsReport.vbusVoltageV,
                ibusCurrentA = snap.sysfsReport.ibusCurrentA,
                vbusPowerW = snap.vbusInputPowerW,
                tempC = snap.temperatureC,
                levelPct = snap.levelPercent,
                protocolLabel = protocolLabel
            )
            _recentSamples.value = (_recentSamples.value + sampleObj).takeLast(MAX_UI_SAMPLES)
        }
    }

    fun stopAndFinalizeSession(context: Context, finalLevel: Int) {
        val rec: ChargingSessionRecord?
        synchronized(sessionLock) {
            rec = activeSessionRecord
            _isRecording.value = false
            _isManualSession.value = false
            runCatching {
                activeCsvWriter?.flush()
                activeCsvWriter?.close()
            }
            activeCsvWriter = null
            activeCsvFile = null
            activeSessionRecord = null
        }

        if (rec == null || rec.samplesCount == 0) return

        val sdfHuman = SimpleDateFormat("dd/MM HH:mm:ss", Locale.getDefault())
        rec.endTime = sdfHuman.format(Date())
        rec.endLevel = finalLevel
        rec.referenceChargerName = "${_referenceCharger.value.brand} ${_referenceCharger.value.modelCode}"

        saveSessionMetadataToPrefs(context, rec)
        _savedSessions.value = loadSessionsFromDisk(context)
        _statusBanner.value = "Đã lưu hoàn tất phiên sạc (${rec.samplesCount} mẫu) vào: ${File(rec.csvFilePath).name}"
    }

    private fun saveSessionMetadataToPrefs(context: Context, session: ChargingSessionRecord) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val existingJson = prefs.getString(KEY_SESSIONS, "[]") ?: "[]"
        val arr = runCatching { JSONArray(existingJson) }.getOrDefault(JSONArray())

        val obj = JSONObject().apply {
            put("sessionId", session.sessionId)
            put("startTime", session.startTime)
            put("endTime", session.endTime)
            put("startLevel", session.startLevel)
            put("endLevel", session.endLevel)
            put("peakBatPowerW", session.peakBatPowerW.toDouble())
            put("avgBatPowerW", session.avgBatPowerW.toDouble())
            put("peakVbusPowerW", session.peakVbusPowerW?.toDouble() ?: -1.0)
            put("maxTempC", session.maxTempC.toDouble())
            put("accumulatedMah", session.accumulatedMah.toDouble())
            put("detectedProtocol", session.detectedProtocol)
            put("referenceChargerName", session.referenceChargerName)
            put("privilegeModeUsed", session.privilegeModeUsed)
            put("samplesCount", session.samplesCount)
            put("csvFilePath", session.csvFilePath)
        }

        val newArr = JSONArray()
        newArr.put(obj)
        for (idx in 0 until minOf(arr.length(), 49)) {
            newArr.put(arr.getJSONObject(idx))
        }
        prefs.edit().putString(KEY_SESSIONS, newArr.toString()).apply()
    }

    private fun loadSessionsFromDisk(context: Context): List<ChargingSessionRecord> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_SESSIONS, "[]") ?: "[]"
        val list = mutableListOf<ChargingSessionRecord>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val pvbus = o.optDouble("peakVbusPowerW", -1.0)
                list.add(
                    ChargingSessionRecord(
                        sessionId = o.optString("sessionId"),
                        startTime = o.optString("startTime"),
                        endTime = o.optString("endTime"),
                        startLevel = o.optInt("startLevel"),
                        endLevel = o.optInt("endLevel"),
                        peakBatPowerW = o.optDouble("peakBatPowerW", 0.0).toFloat(),
                        avgBatPowerW = o.optDouble("avgBatPowerW", 0.0).toFloat(),
                        peakVbusPowerW = if (pvbus > 0) pvbus.toFloat() else null,
                        maxTempC = o.optDouble("maxTempC", 0.0).toFloat(),
                        accumulatedMah = o.optDouble("accumulatedMah", 0.0).toFloat(),
                        detectedProtocol = o.optString("detectedProtocol"),
                        referenceChargerName = o.optString("referenceChargerName"),
                        privilegeModeUsed = o.optString("privilegeModeUsed", "1. Phổ thông"),
                        samplesCount = o.optInt("samplesCount"),
                        csvFilePath = o.optString("csvFilePath")
                    )
                )
            }
        }
        return list
    }

    fun deleteAllSessionsAndCsvFiles(context: Context) {
        // v3.8: đóng writer trước khi xóa file để khỏi leak handle / xóa trượt.
        synchronized(sessionLock) {
            runCatching {
                activeCsvWriter?.flush()
                activeCsvWriter?.close()
            }
            activeCsvWriter = null
            activeCsvFile = null
            activeSessionRecord = null
            _isRecording.value = false
            _isManualSession.value = false
        }
        val currentList = loadSessionsFromDisk(context)
        var deletedFilesCount = 0
        currentList.forEach { ses ->
            runCatching {
                val f = File(ses.csvFilePath)
                if (f.exists() && f.delete()) deletedFilesCount++
            }
        }
        runCatching {
            val dir = context.getExternalFilesDir(null) ?: context.filesDir
            dir.listFiles()?.forEach { file ->
                if (file.name.startsWith("ChargingLog_") && file.name.endsWith(".csv")) {
                    if (file.delete()) deletedFilesCount++
                }
            }
        }

        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().remove(KEY_SESSIONS).apply()
        _savedSessions.value = emptyList()
        _statusBanner.value = "Đã xóa sạch lịch sử và $deletedFilesCount tệp CSV trong bộ nhớ máy."
    }
}

// ============================================================================
// 6. FOREGROUND SERVICE (GHI LOG BỀN BỈ KHI TẮT MÀN HÌNH / THOÁT RA NỀN)
// ============================================================================

class ChargingMonitorService : Service() {
    companion object {
        const val CHANNEL_ID = "battery_power_monitor_channel"
        const val NOTIFICATION_ID = 1001
        const val ACTION_STOP_SERVICE = "com.jasondam.batterypowermonitor.STOP_SERVICE"
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var monitorJob: Job? = null

    @Volatile private var latestBatVolt: Float = 0f
    @Volatile private var latestTempC: Float = 0f
    @Volatile private var latestLevelPct: Int = 0
    @Volatile private var latestIsCharging: Boolean = false
    @Volatile private var latestPlugType: String = "Chưa cắm sạc"
    @Volatile private var latestHealth: String = "Tốt"

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent == null) return
            val voltageMv = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0)
            latestBatVolt = if (voltageMv > 100) voltageMv / 1000f else voltageMv.toFloat()

            val tempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)
            latestTempC = tempTenths / 10f

            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, 0)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            latestLevelPct = if (scale > 0) (level * 100) / scale else 0

            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            latestIsCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL

            val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1)
            latestPlugType = when (plugged) {
                BatteryManager.BATTERY_PLUGGED_AC -> "Bộ sạc AC"
                BatteryManager.BATTERY_PLUGGED_USB -> "Cổng USB"
                BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Sạc không dây"
                BatteryManager.BATTERY_PLUGGED_DOCK -> "Đế sạc (Dock)"
                else -> "Đang xả pin"
            }

            val health = intent.getIntExtra(BatteryManager.EXTRA_HEALTH, -1)
            latestHealth = when (health) {
                BatteryManager.BATTERY_HEALTH_GOOD -> "Tốt"
                BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Quá nhiệt"
                BatteryManager.BATTERY_HEALTH_DEAD -> "Hỏng"
                BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Quá áp"
                else -> "Bình thường"
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        TelemetryRepository.setServiceRunning(true)
        createNotificationChannel()
        val initialNotification = buildNotification("Đang khởi tạo bộ đo công suất...")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                initialNotification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, initialNotification)
        }

        registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        startTelemetryLoop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_SERVICE) {
            TelemetryRepository.stopAndFinalizeSession(applicationContext, latestLevelPct)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    private fun startTelemetryLoop() {
        val batteryManager = getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        monitorJob?.cancel()
        monitorJob = serviceScope.launch {
            var tickCount = 0
            var idleTicks = 0
            // v3.5: cache report Shizuku để probe VBUS tối đa 2s/lần (xem dưới).
            var cachedSysReport: SysfsProbeReport? = null
            var cachedMode: AppPrivilegeMode? = null
            while (isActive) {
                val rawCurrent = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
                // CHARGE_COUNTER là µAh; Int.MIN_VALUE / <= 0 = máy không hỗ trợ.
                val chargeCounterMicroAh = batteryManager
                    .getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
                    .takeIf { it > 0 }
                val currentMa = TelemetryRepository.toMa(
                    rawCurrent, latestIsCharging, chargeCounterMicroAh, applicationContext
                )
                val currentAmp = currentMa / 1000f

                // v3.8: tự nhận diện 1S/2S theo V_bat; P_bat = tổng áp × dòng (KHÔNG nhân
                // số cell — V_bat đã là tổng áp; chỉ nhân hệ số bù khi máy 2S báo áp 1 cell).
                TelemetryRepository.autoDetectCells(latestBatVolt)
                val cells = TelemetryRepository.cellSeriesCount.value
                val totalBatVolt =
                    latestBatVolt * TelemetryRepository.voltageCompensationFactor.value
                val batPowerW = totalBatVolt * currentAmp

                val currentMode = TelemetryRepository.privilegeMode.value
                // v3.5/v3.8: VBUS/negotiated chỉ thay đổi khi củ sạc đàm phán lại, còn
                // dumpsys là lệnh nặng và spawn shell 1Hz là 1 phần nguyên nhân
                // gây ngắt Shizuku — nên ở chế độ Shizuku/Root chỉ probe 2s/lần,
                // nhịp lẻ dùng lại report vừa đo. P_bat (qua BatteryManager)
                // vẫn đo mỗi 1s. Đổi chế độ thì probe lại ngay.
                val sysReport = if ((currentMode == AppPrivilegeMode.ADB_SHIZUKU ||
                        currentMode == AppPrivilegeMode.ROOT_FULL) &&
                    cachedSysReport != null && cachedMode == currentMode && tickCount % 2 == 1
                ) {
                    cachedSysReport!!
                } else {
                    PrivilegedTelemetryEngine.probeByMode(currentMode, applicationContext).also {
                        cachedSysReport = it
                        cachedMode = currentMode
                    }
                }

                val vbusPowerW = if (sysReport.vbusVoltageV != null && sysReport.ibusCurrentA != null) {
                    sysReport.vbusVoltageV * sysReport.ibusCurrentA
                } else null

                val snapshot = BatteryTelemetry(
                    batCurrentMa = currentMa,
                    batCurrentAmp = currentAmp,
                    batVoltageVolt = totalBatVolt,
                    cellSeriesCount = cells,
                    effectiveBatPowerW = batPowerW,
                    sysfsReport = sysReport,
                    vbusInputPowerW = vbusPowerW,
                    temperatureC = latestTempC,
                    levelPercent = latestLevelPct,
                    isCharging = latestIsCharging,
                    plugType = latestPlugType,
                    healthStatus = latestHealth
                )

                TelemetryRepository.updateTelemetrySnapshot(applicationContext, snapshot)

                // v3.8: FGS chỉ chạy khi sạc/ghi — rút sạc + không ghi thì tự dừng
                // (chờ 3 tick để khỏi giết nhầm lúc service vừa khởi động cho phiên ghi tay).
                if (!latestIsCharging && !TelemetryRepository.isRecording.value) {
                    idleTicks++
                    if (idleTicks >= 3) {
                        stopSelf()
                        return@launch
                    }
                } else {
                    idleTicks = 0
                }

                tickCount++
                if (tickCount % 2 == 0) {
                    val statusPrefix = if (latestIsCharging) "⚡ Sạc" else "🔋 Xả"
                    val powerLabel = if (vbusPowerW != null) {
                        "[${currentMode.shortTitle}] VBUS: ${String.format("%.1fW", vbusPowerW)} | Pin: ${String.format("%.1fW", batPowerW)}"
                    } else {
                        "[${currentMode.shortTitle}] P_pin: ${String.format("%.1fW", batPowerW)} (${String.format("%.2fV", totalBatVolt)} × ${String.format("%.2fA", currentAmp)})"
                    }
                    val notifText = "$statusPrefix • $powerLabel • ${latestLevelPct}%"
                    runCatching {
                        notificationManager.notify(NOTIFICATION_ID, buildNotification(notifText))
                    }
                }

                delay(TelemetryRepository.refreshIntervalMs.value)
            }
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Giám sát & Ghi nhật ký công suất sạc",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Giữ tiến trình đo và ghi CSV hoạt động khi tắt màn hình"
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(contentText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pendingOpen = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, ChargingMonitorService::class.java).apply {
            action = ACTION_STOP_SERVICE
        }
        val pendingStop = PendingIntent.getService(
            this, 1, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_charging)
            .setContentTitle("Battery Power Monitor v${BuildConfig.VERSION_NAME}")
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pendingOpen)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Dừng chạy nền", pendingStop)
            .build()
    }

    override fun onDestroy() {
        // v3.8: finalize phiên đang ghi trước khi service chết (v3.7 bỏ sót).
        TelemetryRepository.stopAndFinalizeSession(applicationContext, latestLevelPct)
        PrivilegedTelemetryEngine.shutdown()
        TelemetryRepository.setServiceRunning(false)
        monitorJob?.cancel()
        serviceScope.cancel()
        runCatching { unregisterReceiver(batteryReceiver) }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

// ============================================================================
// 7. HỆ THỐNG DESIGN ENGINE CHỦ ĐỀ SÁNG (v3.4, thay Skeuomorphism + Aqua tối)
// Bố cục trở về V2 (Scaffold + TabRow) + chủ đề sáng: nền xám nhạt, card trắng,
// chữ tối. Giữ tên hàm AquaSkeuoCard / AquaSegmentButton để không phải đổi
// ~30 nơi gọi, chỉ đổi ruột thành card sáng.
// ============================================================================

/**
 * Card chủ đề sáng: nền trắng, viền xám nhạt, bóng mờ nhẹ, dải accent 3px ở
 * mép trên (màu specularAccent; mặc định trắng nên không thấy). Các tham số
 * tintColor / glassAlpha cũ được giữ để tương thích chữ ký, nhưng không còn
 * dùng để tô nền tối nữa.
 */
@Composable
fun AquaSkeuoCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 14.dp,
    tintColor: Color = Color.White,
    glassAlpha: Float = 0.52f,
    specularAccent: Color = Color.White,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    val baseMod = modifier
        .shadow(
            elevation = 2.dp,
            shape = shape,
            ambientColor = Color.Black.copy(alpha = 0.08f),
            spotColor = Color.Black.copy(alpha = 0.10f)
        )
        .clip(shape)
        .background(Color.White)
        .border(BorderStroke(1.dp, Color(0xFFE2E8F0)), shape = shape)
        .let { m -> if (onClick != null) m.clickable { onClick() } else m }

    Box(modifier = baseMod) {
        if (specularAccent != Color.White) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .align(Alignment.TopCenter)
                    .background(specularAccent.copy(alpha = 0.9f))
            )
        }
        Column(
            modifier = Modifier.fillMaxWidth(),
            content = content
        )
    }
}

@Composable
fun AquaSegmentButton(
    text: String,
    isSelected: Boolean,
    accentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    // Nút gel Aqua: khi chọn thì là gel xanh bóng, khi không chọn thì là nút kim loại
    // sáng với chữ tối; khi nhấn (đang chọn) nút trông như bị lõm xuống nhờ viền tối hơn.
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = modifier
            .shadow(
                elevation = if (isSelected) 2.dp else 4.dp,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = 0.30f),
                spotColor = Color.Black.copy(alpha = 0.35f)
            )
            .clip(shape)
            .background(
                brush = if (isSelected) {
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.45f),
                            accentColor,
                            accentColor.copy(alpha = 0.70f)
                        )
                    )
                } else {
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.White,
                            Color(0xFFD7DEE8),
                            Color(0xFFB8C4D4)
                        )
                    )
                }
            )
            .border(
                width = 1.dp,
                color = if (isSelected) Color.Black.copy(alpha = 0.45f) else Color.Black.copy(alpha = 0.30f),
                shape = shape
            )
            .border(
                width = 1.dp,
                color = Color.White.copy(alpha = if (isSelected) 0.35f else 0.65f),
                shape = shape
            )
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = if (isSelected) Color.White else Color(0xFF334155),
            fontSize = 11.sp,
            fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

fun shareOrOpenCsvFile(context: Context, csvPath: String) {
    try {
        val file = File(csvPath)
        if (!file.exists()) return
        val uri: Uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Nhật ký phiên sạc ${file.name}")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(shareIntent, "Chia sẻ hoặc mở file CSV"))
    } catch (_: Exception) {}
}

fun openExternalUrl(context: Context, url: String) {
    runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        context.startActivity(intent)
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TelemetryRepository.initHistory(applicationContext)

        setContent {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = Color(0xFF0284C7),
                    secondary = Color(0xFF16A34A),
                    background = Color(0xFFF1F5F9),
                    surface = Color.White,
                    onBackground = Color(0xFF0F172A),
                    onSurface = Color(0xFF0F172A)
                )
            ) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    BatteryPowerMonitorApp()
                }
            }
        }
    }
}

@Composable
fun BatteryPowerMonitorApp() {
    // BỐ CỤC V2 (khôi phục từ commit v2.0 72486bd): Scaffold + header trên cùng
    // chứa tiêu đề, pill REC/STANDBY và TabRow; nội dung chỉ 1 cột duy nhất,
    // KHÔNG còn cửa sổ song song tablet/landscape, KHÔNG còn thanh overlay nổi.
    // Chức năng giữ nguyên v3.3.1 (3 chế độ quyền, catalog 29 mẫu, CSV streaming).
    val context = LocalContext.current

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = {}
    )
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    val privilegeMode by TelemetryRepository.privilegeMode.collectAsState()
    val telemetry by TelemetryRepository.telemetry.collectAsState()
    val batPowerHistory by TelemetryRepository.batPowerHistory.collectAsState()
    val vbusPowerHistory by TelemetryRepository.vbusPowerHistory.collectAsState()
    val recentSamples by TelemetryRepository.recentSamples.collectAsState()
    val isRecording by TelemetryRepository.isRecording.collectAsState()
    val autoRecordEnabled by TelemetryRepository.autoRecordEnabled.collectAsState()
    val cellSeriesCount by TelemetryRepository.cellSeriesCount.collectAsState()
    val voltageCompensationFactor by TelemetryRepository.voltageCompensationFactor.collectAsState()
    val refreshIntervalMs by TelemetryRepository.refreshIntervalMs.collectAsState()
    val referenceCharger by TelemetryRepository.referenceCharger.collectAsState()
    val savedSessions by TelemetryRepository.savedSessions.collectAsState()
    val statusBanner by TelemetryRepository.statusBanner.collectAsState()
    val serviceRunning by TelemetryRepository.serviceRunning.collectAsState()

    // v3.8: FGS chỉ chạy khi sạc/ghi — khi app mở mà service chưa chạy, poll nhẹ
    // sticky ACTION_BATTERY_CHANGED mỗi 1s để UI vẫn sống khi rút sạc. Khi service
    // đã chạy thì service loop nắm quyền cập nhật, poll này nghỉ.
    LaunchedEffect(Unit) {
        val batteryManager = context.getSystemService(BatteryManager::class.java)
        while (true) {
            if (!TelemetryRepository.serviceRunning.value) {
                val batteryStatus = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                if (batteryStatus != null) {
                    val voltageMv = batteryStatus.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0)
                    val rawVolt = if (voltageMv > 100) voltageMv / 1000f else voltageMv.toFloat()
                    val rawCurrent = batteryManager
                        ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) ?: 0
                    val counterMicroAh = batteryManager
                        ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
                        ?.takeIf { it > 0 }
                    val status = batteryStatus.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                    val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                            status == BatteryManager.BATTERY_STATUS_FULL
                    val currentMa = TelemetryRepository.toMa(rawCurrent, isCharging, counterMicroAh, context)
                    TelemetryRepository.autoDetectCells(rawVolt)
                    val totalVolt = rawVolt * TelemetryRepository.voltageCompensationFactor.value
                    val tempTenths = batteryStatus.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)
                    val level = batteryStatus.getIntExtra(BatteryManager.EXTRA_LEVEL, 0)
                    val scale = batteryStatus.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                    val plugged = batteryStatus.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1)
                    val health = batteryStatus.getIntExtra(BatteryManager.EXTRA_HEALTH, -1)
                    // Khi rút sạc thì xóa số đo VBUS cũ để UI khỏi báo "xác thực" bằng số liệu cũ.
                    val lastReport = TelemetryRepository.telemetry.value.sysfsReport
                    val report = if (isCharging) lastReport else lastReport.copy(
                        vbusVoltageV = null,
                        ibusCurrentA = null,
                        isVbusMeasured = false,
                        isKernelProtocolVerified = false,
                        negotiatedVbusV = null,
                        negotiatedIbusA = null
                    )
                    TelemetryRepository.updateTelemetrySnapshot(
                        context,
                        BatteryTelemetry(
                            batCurrentMa = currentMa,
                            batCurrentAmp = currentMa / 1000f,
                            batVoltageVolt = totalVolt,
                            cellSeriesCount = TelemetryRepository.cellSeriesCount.value,
                            effectiveBatPowerW = totalVolt * (currentMa / 1000f),
                            sysfsReport = report,
                            temperatureC = tempTenths / 10f,
                            levelPercent = if (scale > 0) (level * 100) / scale else 0,
                            isCharging = isCharging,
                            plugType = when (plugged) {
                                BatteryManager.BATTERY_PLUGGED_AC -> "Bộ sạc AC"
                                BatteryManager.BATTERY_PLUGGED_USB -> "Cổng USB"
                                BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Sạc không dây"
                                BatteryManager.BATTERY_PLUGGED_DOCK -> "Đế sạc (Dock)"
                                else -> "Đang xả pin"
                            },
                            healthStatus = when (health) {
                                BatteryManager.BATTERY_HEALTH_GOOD -> "Tốt"
                                BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Quá nhiệt"
                                BatteryManager.BATTERY_HEALTH_DEAD -> "Hỏng"
                                BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Quá áp"
                                else -> "Bình thường"
                            }
                        )
                    )
                }
            }
            delay(TelemetryRepository.refreshIntervalMs.value)
        }
    }

    var selectedTab by remember { mutableIntStateOf(0) }
    var selectedBrandFilter by remember { mutableStateOf("Tất cả") }

    val protocolResult = remember(telemetry) {
        ChargerCatalogRepository.analyzeChargingProtocol(telemetry)
    }

    Scaffold(
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.White)
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "Battery Power & Charger Analyzer",
                            color = Color(0xFF0F172A),
                            fontSize = 18.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = "Đo công suất • Nhận diện củ sạc & chuẩn PD/PPS/QC • Tự động lưu Log",
                            color = Color(0xFF64748B),
                            fontSize = 11.sp
                        )
                    }
                    // Chỉ báo trạng thái tự động ghi log
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = if (isRecording) Color(0xFFDCFCE7) else Color(0xFFF1F5F9)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(if (isRecording) Color(0xFF16A34A) else Color(0xFF94A3B8))
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (isRecording) "REC (${recentSamples.size})" else "STANDBY",
                                color = if (isRecording) Color(0xFF15803D) else Color(0xFF64748B),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Thanh chuyển Tab (kiểu V2, nay trên nền sáng)
                TabRow(
                    selectedTabIndex = selectedTab,
                    containerColor = Color(0xFFF1F5F9),
                    contentColor = Color(0xFF0284C7),
                    modifier = Modifier.clip(RoundedCornerShape(12.dp))
                ) {
                    Tab(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        text = { Text("⚡ Đo & Chuẩn Sạc", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                    )
                    Tab(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        text = { Text("🔌 Củ Sạc (9 Hãng)", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                    )
                    Tab(
                        selected = selectedTab == 2,
                        onClick = { selectedTab = 2 },
                        text = { Text("📈 Nhật Ký Sạc (${recentSamples.size})", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                    )
                }
            }
        },
        containerColor = Color(0xFFF1F5F9)
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (selectedTab) {
                0 -> RealtimeDashboardTab(
                    privilegeMode = privilegeMode,
                    onPrivilegeModeChange = { TelemetryRepository.setPrivilegeMode(context, it) },
                    telemetry = telemetry,
                    protocolResult = protocolResult,
                    referenceCharger = referenceCharger,
                    cellSeriesCount = cellSeriesCount,
                    onCellSeriesChange = { TelemetryRepository.setCellSeriesCount(it, context) },
                    compensationFactor = voltageCompensationFactor,
                    onCompensationChange = { TelemetryRepository.setVoltageCompensationFactor(it, context) },
                    batPowerHistory = batPowerHistory,
                    vbusPowerHistory = vbusPowerHistory,
                    refreshIntervalMs = refreshIntervalMs,
                    onIntervalChange = { TelemetryRepository.setRefreshInterval(it) },
                    onOpenChargerCatalog = { selectedTab = 1 }
                )
                1 -> ChargerDatabaseTab(
                    selectedBrand = selectedBrandFilter,
                    onBrandChange = { selectedBrandFilter = it },
                    referenceCharger = referenceCharger,
                    onSelectCharger = { TelemetryRepository.setReferenceCharger(it) }
                )
                else -> ChargingLogHistoryTab(
                    autoRecordCharging = autoRecordEnabled,
                    onAutoRecordChange = { TelemetryRepository.setAutoRecord(it) },
                    isRecordingSession = isRecording,
                    recentSamples = recentSamples,
                    statusBanner = statusBanner,
                    savedSessions = savedSessions,
                    onManualStartOrStop = {
                        if (isRecording) {
                            TelemetryRepository.stopAndFinalizeSession(context, telemetry.levelPercent)
                        } else {
                            TelemetryRepository.startStreamingSession(
                                context,
                                telemetry,
                                protocolResult.primaryStandard,
                                manual = true
                            )
                        }
                    },
                    onShareCsv = { path -> shareOrOpenCsvFile(context, path) },
                    onClearHistory = { TelemetryRepository.deleteAllSessionsAndCsvFiles(context) }
                )
            }
        }
    }
}

// ============================================================================
// TAB 1: BỘ CHỌN 3 CHẾ ĐỘ + BẢNG ĐO CÔNG SUẤT THỜI GIAN THỰC (SKEUOMORPHISM + AQUA)
// ============================================================================

@Composable
fun RealtimeDashboardTab(
    privilegeMode: AppPrivilegeMode,
    onPrivilegeModeChange: (AppPrivilegeMode) -> Unit,
    telemetry: BatteryTelemetry,
    protocolResult: ProtocolDetectionResult,
    referenceCharger: ChargerSpecProfile,
    cellSeriesCount: Int,
    onCellSeriesChange: (Int) -> Unit,
    compensationFactor: Float,
    onCompensationChange: (Float) -> Unit,
    batPowerHistory: List<Float>,
    vbusPowerHistory: List<Float>,
    refreshIntervalMs: Long,
    onIntervalChange: (Long) -> Unit,
    onOpenChargerCatalog: () -> Unit,
) {
    val context = LocalContext.current

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(vertical = 12.dp)
    ) {
        // 1. Thẻ Chọn 3 Chế Độ Hoạt Động (Panel Skeuo)
        item {
            AquaSkeuoCard(
                specularAccent = Color(privilegeMode.badgeColorHex)
            ) {
                Column(modifier = Modifier.padding(15.dp)) {
                    Text(
                        text = "CHỌN CHẾ ĐỘ QUYỀN TRUY CẬP HỆ THỐNG (3 CHẾ ĐỘ)",
                        color = Color(0xFF0284C7),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AppPrivilegeMode.entries.forEach { mode ->
                            AquaSegmentButton(
                                text = mode.shortTitle,
                                isSelected = privilegeMode == mode,
                                accentColor = Color(mode.badgeColorHex),
                                onClick = { onPrivilegeModeChange(mode) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFFF1F5F9).copy(alpha = 0.58f))
                            .border(1.dp, Color(0xFF0F172A).copy(alpha = 0.14f), RoundedCornerShape(14.dp))
                            .padding(12.dp)
                    ) {
                        Column {
                            Text(
                                text = privilegeMode.fullTitle,
                                color = Color(0xFF0F172A),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = privilegeMode.description,
                                color = Color(0xFF334155),
                                fontSize = 11.sp
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Trạng thái: ${telemetry.sysfsReport.privilegeStatusText}",
                                color = if (telemetry.sysfsReport.isPrivilegeGranted) Color(0xFF16A34A) else Color(0xFFD97706),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )

                            if (telemetry.sysfsReport.extraDeveloperMetrics.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "🛠️ ${telemetry.sysfsReport.extraDeveloperMetrics}",
                                    color = Color(0xFF0284C7),
                                    fontSize = 11.sp
                                )
                            }

                            // v3.6: nút theo đúng trạng thái Shizuku — "Mở Shizuku" chỉ hiện
                            // khi đã cài nhưng server chưa chạy (kể cả khi app Shizuku đang
                            // ẩn/đổi tên package, vì mở bằng explicit intent theo package
                            // tìm được qua quyền API_V23, không cần icon launcher).
                            val szState = telemetry.sysfsReport.shizukuState
                            val szPkg = telemetry.sysfsReport.shizukuManagerPackage
                            if (privilegeMode == AppPrivilegeMode.ADB_SHIZUKU && szState != null && szState != ShizukuState.READY) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (szPkg != null) {
                                        AquaSegmentButton(
                                            text = "Mở Shizuku",
                                            isSelected = true,
                                            accentColor = Color(0xFF0284C7),
                                            onClick = {
                                                if (!PrivilegedTelemetryEngine.openShizukuApp(context)) {
                                                    openExternalUrl(context, "https://shizuku.rikka.app/download/")
                                                }
                                            }
                                        )
                                    }
                                    if (szState == ShizukuState.NO_PERMISSION) {
                                        AquaSegmentButton(
                                            text = "Cấp quyền Shizuku",
                                            isSelected = true,
                                            accentColor = Color(0xFF0284C7),
                                            onClick = { PrivilegedTelemetryEngine.requestShizukuPermission() }
                                        )
                                    }
                                    if (szState == ShizukuState.NOT_INSTALLED) {
                                        AquaSegmentButton(
                                            text = "Tải Shizuku ↗",
                                            isSelected = false,
                                            accentColor = Color(0xFF0284C7),
                                            onClick = { openExternalUrl(context, "https://shizuku.rikka.app/download/") }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. Thẻ Công suất chính — Panel Skeuo
        item {
            val statusColor = if (telemetry.isCharging) Color(0xFF16A34A) else Color(0xFFEA580C)
            AquaSkeuoCard(
                cornerRadius = 26.dp,
                specularAccent = statusColor,
                glassAlpha = 0.56f
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = if (telemetry.isCharging) "⚡ ĐANG SẠC (${telemetry.plugType})" else "🔋 ĐANG XẢ PIN",
                        color = statusColor,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Spacer(modifier = Modifier.height(6.dp))

                    val animatedBatPower by animateFloatAsState(targetValue = telemetry.effectiveBatPowerW, label = "bat_power")
                    Text(
                        text = String.format("%.2f W", animatedBatPower),
                        color = Color(0xFF0F172A),
                        fontSize = 46.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF0F172A).copy(alpha = 0.10f))
                            .border(1.dp, Color(0xFFD97706).copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "CÔNG SUẤT ƯỚC TÍNH TỪ PHÍA CELL PIN (P_bat = V_bat × I_bat${if (compensationFactor == 2f) " ×2 bù áp" else ""})",
                            color = Color(0xFFB45309),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFFF1F5F9).copy(alpha = 0.58f))
                            .border(1.dp, Color(0xFF0F172A).copy(alpha = 0.14f), RoundedCornerShape(12.dp))
                            .padding(10.dp)
                    ) {
                        Column {
                            if (telemetry.vbusInputPowerW != null) {
                                Text(
                                    text = "✓ Công suất cổng sạc VBUS (${privilegeMode.shortTitle}): ${String.format("%.2f W", telemetry.vbusInputPowerW)} " +
                                            "(${String.format("%.2fV", telemetry.sysfsReport.vbusVoltageV)} × ${String.format("%.2fA", telemetry.sysfsReport.ibusCurrentA)})" +
                                            if (telemetry.sysfsReport.isIbusFromNegotiatedCap) " (giới hạn đàm phán)" else "",
                                    color = Color(0xFF16A34A),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            } else {
                                val reasonText = when (privilegeMode) {
                                    AppPrivilegeMode.NORMAL_USER ->
                                        "ℹ️ Bạn đang ở Chế độ 1 (Phổ thông): Ứng dụng chỉ tính công suất từ phía cell pin (luôn thấp hơn công suất đầu ra củ sạc khoảng 10–20% do hao phí mạch sạc). Hãy chọn Chế độ 2 (Shizuku) hoặc Chế độ 3 (Root) để đọc VBUS."
                                    AppPrivilegeMode.ADB_SHIZUKU ->
                                        "ℹ️ Chế độ 2 (ADB Shizuku): Chưa lấy được VBUS/IBUS (Hãy bật Shizuku hoặc cắm sạc để đọc Max Charging Voltage/Current từ dumpsys). Mẹo: trong app Shizuku, tắt 'Auto-disable USB debugging' để Shizuku tự khởi động lại được khi dừng; giữ Wi-Fi ổn định."
                                    AppPrivilegeMode.ROOT_FULL ->
                                        "ℹ️ Chế độ 3 (Root): Thiết bị chưa cấp quyền su hoặc mạch PMIC không xuất thông số IBUS."
                                }
                                Text(
                                    text = reasonText,
                                    color = Color(0xFF334155),
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Cấu trúc cell pin của máy:",
                            color = Color(0xFF475569),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AquaSegmentButton(
                                text = "1S (Pin đơn ~4.4V)",
                                isSelected = cellSeriesCount == 1,
                                accentColor = Color(0xFF0284C7),
                                onClick = { onCellSeriesChange(1) }
                            )
                            AquaSegmentButton(
                                text = "2S (Pin kép ×2)",
                                isSelected = cellSeriesCount == 2,
                                accentColor = Color(0xFF16A34A),
                                onClick = { onCellSeriesChange(2) }
                            )
                        }
                    }
                    // v3.7: ghi rõ auto-detect để khỏi nhầm nút này là cài đặt cố định.
                    Text(
                        text = "Tự nhận diện theo V_bat (1 cell: 3,0–4,4V; pin 2S: ~7,4–8,8V) — chạm nút trên để chọn tay.",
                        color = Color(0xFF64748B),
                        fontSize = 11.sp
                    )
                    // v3.8: chỉ hiện khi đang 2S — bù áp cho máy 2S báo áp 1 cell (~4V).
                    if (cellSeriesCount == 2) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Máy 2S báo áp 1 cell (~4V)?",
                                color = Color(0xFF475569),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            AquaSegmentButton(
                                text = if (compensationFactor == 2f) "Bù áp ×2: BẬT" else "Bù áp ×2: TẮT",
                                isSelected = compensationFactor == 2f,
                                accentColor = Color(0xFFD97706),
                                onClick = { onCompensationChange(if (compensationFactor == 2f) 1f else 2f) }
                            )
                        }
                        Text(
                            text = "Chỉ bật khi máy pin 2S nhưng V_bat chỉ ~4V (báo áp 1 cell) — app sẽ nhân đôi áp để tính đúng P_bat.",
                            color = Color(0xFF64748B),
                            fontSize = 11.sp
                        )
                    }
                }
            }
        }

        // 3. Thẻ Nhận diện Chuẩn Sạc (Panel Skeuo)
        item {
            val accent = if (protocolResult.isVerifiedFromKernel) Color(0xFF16A34A) else Color(0xFFD97706)
            AquaSkeuoCard(
                tintColor = if (protocolResult.isVerifiedFromKernel) Color(0xFF064E3B) else Color(0xFF1E293B),
                specularAccent = accent
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "CHẨN ĐOÁN CƠ CHẾ SẠC",
                            color = Color(0xFF0284C7),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(accent.copy(alpha = 0.28f))
                                .border(1.dp, accent.copy(alpha = 0.8f), RoundedCornerShape(8.dp))
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = protocolResult.verificationBadge,
                                color = Color(0xFF0F172A),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = protocolResult.primaryStandard,
                        color = Color(0xFF0F172A),
                        fontSize = 17.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = protocolResult.powerBasisNote,
                        color = Color(0xFF0284C7),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = protocolResult.technicalExplanation,
                        color = Color(0xFF334155),
                        fontSize = 11.sp
                    )
                }
            }
        }

        // 4. Lưới thông số Điện áp Cell Pin & Dòng điện nạp Pin
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                MetricCard(
                    modifier = Modifier.weight(1f),
                    title = "Dòng nạp tại Pin (I_bat)",
                    mainValue = String.format("%.3f A", telemetry.batCurrentAmp),
                    subValue = String.format("%.0f mA (Sau mạch sạc)", telemetry.batCurrentMa),
                    accentColor = Color(0xFF0284C7)
                )
                MetricCard(
                    modifier = Modifier.weight(1f),
                    title = "Điện áp Cell Pin (V_bat)",
                    mainValue = String.format("%.3f V", telemetry.batVoltageVolt),
                    subValue = "1 Cell: ${String.format("%.0f mV", telemetry.batVoltageVolt * 1000 / cellSeriesCount)} (${cellSeriesCount}S)",
                    accentColor = Color(0xFF9333EA)
                )
            }
        }

        // 5. Bảng kiểm tra trực tiếp trạng thái đọc Node theo Chế độ
        item {
            AquaSkeuoCard(specularAccent = Color(0xFF0284C7)) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = "THÔNG SỐ TRUY XUẤT THEO CHẾ ĐỘ: ${privilegeMode.shortTitle.uppercase()}",
                        color = Color(0xFF475569),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    SysfsStatusRow(
                        label = "Điện áp cổng VBUS:",
                        value = telemetry.sysfsReport.vbusVoltageV?.let { String.format("%.2f V", it) } ?: "Không có (Hạn chế quyền)",
                        path = telemetry.sysfsReport.vbusSourcePath,
                        isOk = telemetry.sysfsReport.vbusVoltageV != null
                    )
                    SysfsStatusRow(
                        label = "Dòng đầu vào IBUS:",
                        value = telemetry.sysfsReport.ibusCurrentA?.let { String.format("%.2f A", it) } ?: "Không có (Hạn chế quyền)",
                        path = telemetry.sysfsReport.ibusSourcePath,
                        isOk = telemetry.sysfsReport.ibusCurrentA != null
                    )
                    SysfsStatusRow(
                        label = "Cờ giao thức PD/QC:",
                        value = telemetry.sysfsReport.kernelProtocolRaw.ifEmpty { "Không có (Hạn chế quyền)" },
                        path = telemetry.sysfsReport.kernelProtocolPath,
                        isOk = telemetry.sysfsReport.isKernelProtocolVerified
                    )
                }
            }
        }

        // 6. Thẻ Củ Sạc Đối Chiếu Thủ Công
        item {
            AquaSkeuoCard(
                specularAccent = Color(referenceCharger.accentColorHex),
                onClick = onOpenChargerCatalog
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CommercialChargerImage(
                        charger = referenceCharger,
                        modifier = Modifier.size(80.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "CỦ SẠC ĐỐI CHIẾU THAM KHẢO (CHỌN TAY)",
                                color = Color(0xFFB45309),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Text(
                                text = "Đổi mẫu ➔",
                                color = Color(0xFF0284C7),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Text(
                            text = referenceCharger.productName,
                            color = Color(0xFF0F172A),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Model: ${referenceCharger.modelCode} • Công bố: ${referenceCharger.maxPowerW}W Max",
                            color = Color(0xFF334155),
                            fontSize = 11.sp
                        )
                        Text(
                            text = "PDO/PPS của củ: ${referenceCharger.pdoProfiles}",
                            color = Color(0xFF475569),
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // 7. Lưới thông số phụ: Mức pin, Nhiệt độ, Sức khỏe
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SmallMetricCard(
                    modifier = Modifier.weight(1f),
                    label = "Mức Pin",
                    value = "${telemetry.levelPercent}%"
                )
                SmallMetricCard(
                    modifier = Modifier.weight(1f),
                    label = "Nhiệt độ Pin",
                    value = String.format("%.1f °C", telemetry.temperatureC)
                )
                SmallMetricCard(
                    modifier = Modifier.weight(1f),
                    label = "Trạng thái Pin",
                    value = telemetry.healthStatus
                )
            }
        }

        // 8. Biểu đồ công suất thời gian thực
        item {
            AquaSkeuoCard(
                specularAccent = Color(0xFF16A34A),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(190.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Đồ thị biến thiên Công suất (60 mẫu gần nhất)",
                            color = Color(0xFF0F172A),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Chu kỳ: ${refreshIntervalMs}ms",
                            color = Color(0xFF475569),
                            fontSize = 11.sp
                        )
                        // v3.8: chú thích 2 đường của đồ thị.
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier.size(8.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF0284C7))
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(text = "P_bat (từ pin)", color = Color(0xFF475569), fontSize = 11.sp)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier.size(8.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFFF97316))
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(text = "P_vbus (từ cổng sạc)", color = Color(0xFF475569), fontSize = 11.sp)
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    PowerChart(
                        batDataPoints = batPowerHistory,
                        vbusDataPoints = vbusPowerHistory,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }

        // 9. Tùy chỉnh tốc độ lấy mẫu
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Chu kỳ lấy mẫu:", color = Color(0xFF475569), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                listOf(500L to "0.5s", 1000L to "1.0s", 2000L to "2.0s").forEach { (ms, label) ->
                    AquaSegmentButton(
                        text = label,
                        isSelected = refreshIntervalMs == ms,
                        accentColor = Color(0xFF16A34A),
                        onClick = { onIntervalChange(ms) }
                    )
                }
            }
        }
    }
}

@Composable
fun SysfsStatusRow(label: String, value: String, path: String, isOk: Boolean) {
    Column(modifier = Modifier.padding(vertical = 3.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(text = label, color = Color(0xFF334155), fontSize = 11.sp)
            Text(
                text = value,
                color = if (isOk) Color(0xFF16A34A) else Color(0xFFDC2626),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Text(
            text = path,
            color = Color(0xFF94A3B8),
            fontSize = 9.sp,
            fontFamily = FontFamily.Monospace
        )
    }
}

// ============================================================================
// TAB 2: THƯ VIỆN TRA CỨU CỦ SẠC & NGUỒN TEARDOWN KIỂM CHỨNG (SKEUOMORPHISM + AQUA)
// ============================================================================

@Composable
fun ChargerDatabaseTab(
    selectedBrand: String,
    onBrandChange: (String) -> Unit,
    referenceCharger: ChargerSpecProfile,
    onSelectCharger: (ChargerSpecProfile) -> Unit,
) {
    val context = LocalContext.current
    val brands = listOf("Tất cả", "Apple", "Baseus", "Belkin", "Xiaomi", "Anker", "Samsung", "Cuktech", "Ugreen", "Nothing")
    val filteredChargers = remember(selectedBrand) {
        if (selectedBrand == "Tất cả") ChargerCatalogRepository.chargers
        else ChargerCatalogRepository.chargers.filter { it.brand == selectedBrand }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(vertical = 12.dp)
    ) {
        item {
            AquaSkeuoCard(
                tintColor = Color(0xFF172554),
                specularAccent = Color(0xFF0284C7)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = "ℹ️ Lưu ý kỹ thuật về Thư viện Củ sạc & Mã IC",
                        color = Color(0xFF0284C7),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Giao thức USB-C PD không truyền tên thương mại hay mã IC bên trong củ sạc sang điện thoại. Danh mục dưới đây là thư viện tra cứu kỹ thuật từ tài liệu hãng & báo cáo mổ xẻ (Teardown) của ChargerLAB để bạn chọn thủ công mẫu củ sạc đang test và đối chiếu thông số PDO/PPS.",
                        color = Color(0xFF334155),
                        fontSize = 11.sp
                    )
                }
            }
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                brands.forEach { brand ->
                    AquaSegmentButton(
                        text = brand,
                        isSelected = selectedBrand == brand,
                        accentColor = Color(0xFF0284C7),
                        onClick = { onBrandChange(brand) }
                    )
                }
            }
        }

        items(filteredChargers) { item ->
            val isSelected = item.modelCode == referenceCharger.modelCode
            ChargerDetailSpecCard(
                charger = item,
                isSelected = isSelected,
                onClick = { onSelectCharger(item) },
                onOpenSource = { openExternalUrl(context, item.sourceUrl) }
            )
        }
    }
}

@Composable
fun ChargerDetailSpecCard(
    charger: ChargerSpecProfile,
    isSelected: Boolean,
    onClick: () -> Unit,
    onOpenSource: () -> Unit
) {
    AquaSkeuoCard(
        tintColor = if (isSelected) Color(0xFF064E3B) else Color(0xFF1E293B),
        specularAccent = if (isSelected) Color(0xFF16A34A) else Color(charger.accentColorHex),
        onClick = onClick
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CommercialChargerImage(
                    charger = charger,
                    modifier = Modifier.size(82.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "${charger.brand.uppercase()} • ${charger.maxPowerW}W MAX",
                            color = Color(charger.accentColorHex),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        if (isSelected) {
                            Text(
                                text = "✓ ĐANG ĐỐI CHIẾU",
                                color = Color(0xFF16A34A),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }
                    Text(
                        text = charger.productName,
                        color = Color(0xFF0F172A),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Mã Model: ${charger.modelCode}",
                        color = Color(0xFF0284C7),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Kiểm chứng: ${charger.verificationStatus}",
                        color = Color(0xFFB45309),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Divider(color = Color(0xFF0F172A).copy(alpha = 0.12f))
            Spacer(modifier = Modifier.height(8.dp))

            SpecRowItem("Cấu hình cổng & Kích thước:", "${charger.portsConfig} (${charger.dimensionsWeight})")
            SpecRowItem("IC Nguồn chính (PWM/PFC):", charger.primaryControllerIc)
            SpecRowItem("IC Giao thức (Protocol IC):", charger.protocolChipIc)
            SpecRowItem("Bán dẫn công suất (GaN/MOS):", charger.ganPowerFet)
            SpecRowItem("Các mức PDO công bố:", charger.pdoProfiles)
            SpecRowItem("Dải PPS / AVS:", charger.ppsOrAvsRange)

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "🔗 Nguồn: ${charger.sourceTitle}",
                    color = Color(0xFF0284C7),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onOpenSource() }
                )
                Spacer(modifier = Modifier.width(8.dp))
                AquaSegmentButton(
                    text = "Mở nguồn ↗",
                    isSelected = false,
                    accentColor = Color(0xFF0284C7),
                    onClick = onOpenSource
                )
            }
        }
    }
}

@Composable
fun SpecRowItem(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
    ) {
        Text(
            text = label,
            color = Color(0xFF475569),
            fontSize = 11.sp,
            modifier = Modifier.width(165.dp)
        )
        Text(
            text = value,
            color = Color(0xFF0F172A),
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
fun CommercialChargerImage(
    charger: ChargerSpecProfile,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White)
            .border(1.5.dp, Color(charger.accentColorHex).copy(alpha = 0.6f), RoundedCornerShape(16.dp)),
        contentAlignment = Alignment.Center
    ) {
        // v3.8: ảnh vector nội bộ thay cho ảnh hotlink từ CDN hãng
        // (bản quyền + link-rot khi thu phí) — tô màu theo hãng.
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Image(
                painter = painterResource(R.drawable.ic_charger_generic),
                contentDescription = charger.productName,
                colorFilter = ColorFilter.tint(Color(charger.accentColorHex)),
                modifier = Modifier.size(40.dp)
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = charger.brand.uppercase(),
                color = Color(0xFF0F172A),
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Text(
                text = "${charger.maxPowerW}W",
                color = Color(charger.accentColorHex),
                fontSize = 16.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Text(
                text = charger.modelCode.split(" ").first(),
                color = Color(0xFF475569),
                fontSize = 9.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

// ============================================================================
// TAB 3: NHẬT KÝ SẠC STREAMING CSV + CHIA SẺ FILE (SKEUOMORPHISM + AQUA)
// ============================================================================

@Composable
fun ChargingLogHistoryTab(
    autoRecordCharging: Boolean,
    onAutoRecordChange: (Boolean) -> Unit,
    isRecordingSession: Boolean,
    recentSamples: List<LogSample>,
    statusBanner: String,
    savedSessions: List<ChargingSessionRecord>,
    onManualStartOrStop: () -> Unit,
    onShareCsv: (String) -> Unit,
    onClearHistory: () -> Unit,
) {
    var showDeleteConfirm by remember { mutableStateOf(false) }
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(vertical = 12.dp)
    ) {
        item {
            AquaSkeuoCard(specularAccent = Color(0xFF16A34A)) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Ghi Streaming trực tiếp ra đĩa (Foreground Service)",
                                color = Color(0xFF0F172A),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Mỗi mẫu đo (kèm Chế độ Phổ thông / Shizuku / Root) được ghi nối tiếp ngay vào file .csv trên bộ nhớ",
                                color = Color(0xFF475569),
                                fontSize = 11.sp
                            )
                        }
                        Switch(
                            checked = autoRecordCharging,
                            onCheckedChange = onAutoRecordChange
                        )
                    }

                    if (statusBanner.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "📁 $statusBanner",
                            color = Color(0xFF16A34A),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isRecordingSession) "Trạng thái: Đang ghi trực tiếp vào CSV..." else "Trạng thái: Đang chờ cắm sạc",
                            color = Color(0xFF0284C7),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                        AquaSegmentButton(
                            text = if (isRecordingSession) "Đóng & Lưu phiên ngay" else "Bắt đầu ghi thủ công",
                            isSelected = true,
                            accentColor = if (isRecordingSession) Color(0xFFD97706) else Color(0xFF16A34A),
                            onClick = onManualStartOrStop
                        )
                    }
                }
            }
        }

        // Bảng mẫu đo gần nhất
        item {
            AquaSkeuoCard(specularAccent = Color(0xFF0284C7)) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = "Dòng dữ liệu trực tiếp (${recentSamples.size}/120 mẫu hiển thị — Toàn bộ mẫu đã nằm trong CSV)",
                        color = Color(0xFF0F172A),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFFF1F5F9).copy(alpha = 0.65f))
                            .padding(vertical = 6.dp, horizontal = 8.dp)
                    ) {
                        Text("Giờ", color = Color(0xFF475569), fontSize = 11.sp, modifier = Modifier.weight(1.2f))
                        Text("V_bat", color = Color(0xFF475569), fontSize = 11.sp, modifier = Modifier.weight(1f))
                        Text("I_bat", color = Color(0xFF475569), fontSize = 11.sp, modifier = Modifier.weight(1f))
                        Text("P_bat", color = Color(0xFF475569), fontSize = 11.sp, modifier = Modifier.weight(1f))
                        Text("Nhiệt/Pin", color = Color(0xFF475569), fontSize = 11.sp, modifier = Modifier.weight(1.2f))
                    }

                    if (recentSamples.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Cắm sạc hoặc bấm 'Bắt đầu ghi thủ công' để ghi mẫu...",
                                color = Color(0xFF94A3B8),
                                fontSize = 12.sp
                            )
                        }
                    } else {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            recentSamples.asReversed().take(15).forEach { s ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp, horizontal = 8.dp)
                                ) {
                                    Text(s.timeFormatted, color = Color(0xFF334155), fontSize = 11.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1.2f))
                                    Text(String.format("%.2fV", s.batVoltageV), color = Color(0xFF9333EA), fontSize = 11.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                                    Text(String.format("%.2fA", s.batCurrentA), color = Color(0xFF0284C7), fontSize = 11.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                                    Text(String.format("%.1fW", s.batPowerW), color = Color(0xFF16A34A), fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                                    Text("${String.format("%.1f°", s.tempC)}/${s.levelPct}%", color = Color(0xFF0F172A), fontSize = 11.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1.2f))
                                }
                                Divider(color = Color(0xFF0F172A).copy(alpha = 0.06f))
                            }
                        }
                    }
                }
            }
        }

        // Danh sách các phiên sạc đã lưu
        item {
            AquaSkeuoCard(specularAccent = Color(0xFF8B5CF6)) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Các phiên sạc đã lưu (${savedSessions.size})",
                            color = Color(0xFF0F172A),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                        if (savedSessions.isNotEmpty()) {
                            Text(
                                text = "🗑️ Xóa sạch lịch sử & File CSV",
                                color = Color(0xFFDC2626),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.clickable { showDeleteConfirm = true }
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))

                    if (savedSessions.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 20.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Chưa có phiên sạc nào được lưu.",
                                color = Color(0xFF94A3B8),
                                fontSize = 12.sp
                            )
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            savedSessions.forEach { ses ->
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(Color(0xFFF1F5F9).copy(alpha = 0.62f))
                                        .border(1.dp, Color(0xFF0F172A).copy(alpha = 0.14f), RoundedCornerShape(12.dp))
                                        .padding(10.dp)
                                ) {
                                    Column {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = "[${ses.privilegeModeUsed}] ${ses.startTime} ➔ ${ses.endTime}",
                                                color = Color(0xFF0F172A),
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Text(
                                                text = "Pin: ${ses.startLevel}% ➔ ${ses.endLevel}%",
                                                color = Color(0xFF16A34A),
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                        Text(
                                            text = "P_bat đỉnh: ${String.format("%.1fW", ses.peakBatPowerW)} • P_bat TB: ${String.format("%.1fW", ses.avgBatPowerW)} • Nhiệt max: ${String.format("%.1f°C", ses.maxTempC)} • ${ses.samplesCount} mẫu",
                                            color = Color(0xFF0284C7),
                                            fontSize = 11.sp
                                        )
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "File: ${File(ses.csvFilePath).name}",
                                                color = Color(0xFF475569),
                                                fontSize = 10.sp,
                                                modifier = Modifier.weight(1f)
                                            )
                                            AquaSegmentButton(
                                                text = "📤 Chia sẻ / Mở CSV",
                                                isSelected = true,
                                                accentColor = Color(0xFF16A34A),
                                                onClick = { onShareCsv(ses.csvFilePath) }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // v3.8: hỏi xác nhận trước khi xóa sạch lịch sử & file CSV.
    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text(text = "Xóa sạch lịch sử?") },
            text = {
                Text(text = "Toàn bộ phiên sạc đã lưu và file CSV sẽ bị xóa khỏi máy và không khôi phục được.")
            },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteConfirm = false
                    onClearHistory()
                }) { Text(text = "Xóa", color = Color(0xFFDC2626)) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text(text = "Hủy") }
            }
        )
    }
}

// ============================================================================
// CÁC COMPONENT DÙNG CHUNG (SKEUOMORPHISM + AQUA)
// ============================================================================

@Composable
fun MetricCard(
    modifier: Modifier = Modifier,
    title: String,
    mainValue: String,
    subValue: String,
    accentColor: Color
) {
    AquaSkeuoCard(
        modifier = modifier,
        cornerRadius = 18.dp,
        specularAccent = accentColor
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(text = title, color = Color(0xFF475569), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = mainValue,
                color = accentColor,
                fontSize = 24.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Text(text = subValue, color = Color(0xFF0F172A).copy(alpha = 0.8f), fontSize = 11.sp)
        }
    }
}

@Composable
fun SmallMetricCard(
    modifier: Modifier = Modifier,
    label: String,
    value: String
) {
    AquaSkeuoCard(
        modifier = modifier,
        cornerRadius = 14.dp,
        specularAccent = Color(0xFF0284C7)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(text = label, color = Color(0xFF475569), fontSize = 11.sp)
            Spacer(modifier = Modifier.height(3.dp))
            Text(text = value, color = Color(0xFF0F172A), fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
        }
    }
}

@Composable
fun PowerChart(
    batDataPoints: List<Float>,
    vbusDataPoints: List<Float>,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val labelPaint = android.graphics.Paint().apply {
            color = android.graphics.Color.rgb(0x64, 0x74, 0x8B)
            textSize = 10.dp.toPx()
            textAlign = android.graphics.Paint.Align.RIGHT
            isAntiAlias = true
        }
        val leftPad = 36.dp.toPx()
        val bottomPad = 16.dp.toPx()
        val plotW = size.width - leftPad
        val plotH = size.height - bottomPad
        if (plotW <= 0f || plotH <= 0f) return@Canvas

        val allMax = listOfNotNull(
            batDataPoints.maxOrNull(),
            vbusDataPoints.maxOrNull()
        ).maxOrNull() ?: 0f
        val maxVal = allMax.coerceAtLeast(5f) * 1.2f

        // Lưới + nhãn trục Y (0, max/2, max — đơn vị W).
        for (i in 0..2) {
            val frac = i / 2f
            val y = plotH * (1f - frac)
            drawLine(
                color = Color(0xFF0F172A).copy(alpha = 0.12f),
                start = Offset(leftPad, y),
                end = Offset(size.width, y),
                strokeWidth = 1.dp.toPx()
            )
            drawContext.canvas.nativeCanvas.drawText(
                String.format("%.0f", maxVal * frac) + " W",
                leftPad - 4.dp.toPx(),
                y + 4.dp.toPx(),
                labelPaint
            )
        }
        // Nhãn trục X.
        val xPaint = android.graphics.Paint(labelPaint).apply {
            textAlign = android.graphics.Paint.Align.CENTER
        }
        drawContext.canvas.nativeCanvas.drawText(
            "60 mẫu gần nhất",
            leftPad + plotW / 2f,
            size.height - 4.dp.toPx(),
            xPaint
        )

        // Vẽ từng đường, căn điểm mới nhất về mép phải.
        fun drawSeries(points: List<Float>, color: Color) {
            if (points.size < 2) return
            val stepX = plotW / 59f
            val path = Path()
            points.forEachIndexed { index, value ->
                val x = leftPad + plotW - (points.lastIndex - index) * stepX
                val y = plotH - (value.coerceAtLeast(0f) / maxVal) * plotH
                if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, color = color, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round))
        }

        drawSeries(vbusDataPoints, Color(0xFFF97316)) // cam: P_vbus
        drawSeries(batDataPoints, Color(0xFF0284C7)) // xanh: P_bat
    }
}