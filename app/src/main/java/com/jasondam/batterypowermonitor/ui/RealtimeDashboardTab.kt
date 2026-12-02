package com.jasondam.batterypowermonitor.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import rikka.shizuku.Shizuku
import com.jasondam.batterypowermonitor.domain.*
import com.jasondam.batterypowermonitor.engine.PrivilegedTelemetryEngine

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
