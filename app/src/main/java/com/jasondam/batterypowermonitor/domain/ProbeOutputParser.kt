package com.jasondam.batterypowermonitor.domain

import java.io.File

/**
 * Kết quả phân tích output của probe script (dumpsys battery + sysfs).
 * Pure Kotlin — không chạm Android API, để unit test được.
 *
 * Gộp 2 khối parse trùng nhau của v3.8 (probeShizukuAdbMode / probeRootMode):
 * cùng một output có thể chứa mọi tiền tố dưới đây; mỗi call site chỉ dùng
 * các trường nó cần. Lưu ý hành vi được giữ nguyên:
 * - VBUS:/IBUS: chỉ nhận path khi giá trị chuẩn hóa != null (ở site Shizuku,
 *   path-khi-null là không quan sát được vì label chỉ dùng path khi có số đo).
 * - "Max charging voltage/current" và "Charge counter:" chỉ xuất hiện trong
 *   dumpsys battery (site Shizuku); NEGV:/NEGI: là cùng 2 giá trị đó nhưng
 *   đã grep sẵn trong script Root.
 */
data class ProbeOutput(
    val maxChargingMicroVolt: Float? = null,
    val maxChargingMicroAmp: Float? = null,
    val chargeCounterUah: Long? = null,
    val sysVbusV: Float? = null,
    val sysVbusPath: String = "",
    val sysIbusA: Float? = null,
    val sysIbusPath: String = "",
    val protoItems: List<String> = emptyList(),
    val protoPath: String = "",
    val cycleCount: String = "",
    val chargeFull: Float = 0f,
    val chargeDesign: Float = 0f,
    val negotiatedVbusV: Float? = null,
    val negotiatedIbusA: Float? = null
)

fun parseProbeOutput(rawOut: String): ProbeOutput {
    var maxChargingMicroVolt: Float? = null
    var maxChargingMicroAmp: Float? = null
    var chargeCounterUah: Long? = null
    var sysVbus: Float? = null
    var sysVbusPath = ""
    var sysIbus: Float? = null
    var sysIbusPath = ""
    val protoList = mutableListOf<String>()
    var protoPath = ""
    var cycleCount = ""
    var chargeFull = 0f
    var chargeDesign = 0f
    var negVbusV: Float? = null
    var negIbusA: Float? = null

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
                    val candidate = normalizeUnitToVolt(parts[2].toFloatOrNull())
                    if (candidate != null) {
                        sysVbus = candidate
                        sysVbusPath = parts[1]
                    }
                }
            }
            t.startsWith("IBUS:") -> {
                val parts = t.split(":")
                if (parts.size >= 3) {
                    val candidate = normalizeUnitToAmp(parts[2].toFloatOrNull())
                    if (candidate != null) {
                        sysIbus = candidate
                        sysIbusPath = parts[1]
                    }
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
            t.startsWith("CYCLE:") -> cycleCount = t.substringAfter(":").trim()
            t.startsWith("FULL:") -> chargeFull = t.substringAfter(":").trim().toFloatOrNull() ?: 0f
            t.startsWith("DESIGN:") -> chargeDesign = t.substringAfter(":").trim().toFloatOrNull() ?: 0f
            t.startsWith("NEGV:") -> negVbusV = normalizeUnitToVolt(t.substringAfter(":").trim().toFloatOrNull())
            t.startsWith("NEGI:") -> negIbusA = normalizeUnitToAmp(t.substringAfter(":").trim().toFloatOrNull())
        }
    }

    return ProbeOutput(
        maxChargingMicroVolt = maxChargingMicroVolt,
        maxChargingMicroAmp = maxChargingMicroAmp,
        chargeCounterUah = chargeCounterUah,
        sysVbusV = sysVbus,
        sysVbusPath = sysVbusPath,
        sysIbusA = sysIbus,
        sysIbusPath = sysIbusPath,
        protoItems = protoList,
        protoPath = protoPath,
        cycleCount = cycleCount,
        chargeFull = chargeFull,
        chargeDesign = chargeDesign,
        negotiatedVbusV = negVbusV,
        negotiatedIbusA = negIbusA
    )
}

// Nhãn suy luận chuẩn sạc từ áp đàm phán (chỉ site Shizuku dùng, khi không
// đọc được cờ giao thức nào từ sysfs mà áp đàm phán >= 4.5V).
// Trả null khi không đủ cơ sở để suy luận.
fun negotiatedProtocolTag(negotiatedVbusV: Float?): String? {
    val v = negotiatedVbusV ?: return null
    if (v < 4.5f) return null
    return when {
        v >= 19.0f -> "dumpsys_negotiated=HV_20V (${String.format("%.1fV", v)})"
        v >= 14.0f -> "dumpsys_negotiated=HV_15V (${String.format("%.1fV", v)})"
        v >= 8.5f -> "dumpsys_negotiated=FastCharge_9V (${String.format("%.1fV", v)})"
        else -> "dumpsys_negotiated=Standard_5V (${String.format("%.1fV", v)})"
    }
}
