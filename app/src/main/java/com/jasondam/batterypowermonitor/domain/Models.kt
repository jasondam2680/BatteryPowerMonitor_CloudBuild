package com.jasondam.batterypowermonitor.domain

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
enum class ShizukuState { READY, NOT_INSTALLED, INSTALLED_NOT_RUNNING, NO_PERMISSION }

data class ShizukuStatus(
    val state: ShizukuState,
    val message: String,
    val managerPackage: String? = null
)
