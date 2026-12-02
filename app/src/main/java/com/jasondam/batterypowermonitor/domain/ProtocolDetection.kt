package com.jasondam.batterypowermonitor.domain

// Suy luận chuẩn sạc từ telemetry (ngưỡng công suất + cờ kernel).
// Pure Kotlin — chuyển nguyên vẹn từ ChargerCatalogRepository (v3.8),
// tách khỏi catalog để unit test được mà không cần dữ liệu 29 củ sạc.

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
