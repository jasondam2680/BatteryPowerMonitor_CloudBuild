package com.jasondam.batterypowermonitor.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jasondam.batterypowermonitor.R
import com.jasondam.batterypowermonitor.domain.*
import com.jasondam.batterypowermonitor.engine.PrivilegedTelemetryEngine
import kotlin.math.abs

// ============================================================================
// TAB 1: DASHBOARD ĐO CÔNG SUẤT + BẢO VỆ PIN + ETA/SỨC KHỎE + CHẾ ĐỘ CHUYÊN SÂU
// (v3.11: hỗ trợ đầy đủ 4 tính năng mới cho cả 3 chế độ Phổ thông / ADB / Root)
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
    alertConfig: BatteryAlertConfig,
    onAlertConfigChange: (BatteryAlertConfig) -> Unit,
    activeAlertMessage: String?,
    onDismissAlert: () -> Unit,
    etaAndHealth: BatteryEtaAndHealth,
    onOpenCalibrationWizard: () -> Unit,
    hudRunning: Boolean,
    onToggleHud: (Boolean) -> Unit,
    hudOpacity: Float,
    onHudOpacityChange: (Float) -> Unit,
) {
    val colors = LocalBpmColors.current
    val context = LocalContext.current
    val modeShortTitle = privilegeMode.localizedShortTitle()
    val isAdvancedMode = privilegeMode != AppPrivilegeMode.NORMAL_USER
    var advancedExpanded by remember(privilegeMode) { mutableStateOf(isAdvancedMode) }
    var showStepGuide by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(vertical = 12.dp)
    ) {
        // 0. Banner cảnh báo bảo vệ pin khi có sự kiện (80-85%, >42°C, tụt 5V)
        if (!activeAlertMessage.isNullOrEmpty()) {
            item {
                AquaSkeuoCard(specularAccent = colors.accentRed) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "🔔 $activeAlertMessage",
                            color = colors.accentRed,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        AquaSegmentButton(
                            text = stringResource(R.string.alert_btn_dismiss),
                            isSelected = false,
                            accentColor = Color(0xFFDC2626),
                            onClick = onDismissAlert
                        )
                    }
                }
            }
        }

        // 1. Thẻ Công suất chính (Thân thiện ở chế độ Phổ thông, chi tiết ở ADB/Root)
        item {
            val statusColor = if (telemetry.isCharging) colors.accentGreen else colors.accentOrange
            AquaSkeuoCard(
                cornerRadius = 26.dp,
                specularAccent = statusColor
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = if (telemetry.isCharging) {
                            stringResource(R.string.state_charging, telemetry.plugType)
                        } else {
                            stringResource(R.string.state_discharging)
                        },
                        color = statusColor,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Spacer(modifier = Modifier.height(6.dp))

                    val animatedBatPower by animateFloatAsState(targetValue = telemetry.effectiveBatPowerW, label = "bat_power")
                    Text(
                        text = String.format("%.2f W", animatedBatPower),
                        color = colors.textPrimary,
                        fontSize = 46.sp,
                        fontWeight = FontWeight.ExtraBold
                    )

                    if (isAdvancedMode) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(colors.surfaceMuted)
                                .border(1.dp, colors.accentAmber.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            val compSuffix = if (compensationFactor == 2f) stringResource(R.string.badge_pbat_comp_suffix) else ""
                            Text(
                                text = stringResource(R.string.badge_pbat_formula, compSuffix),
                                color = colors.accentAmber,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    } else {
                        Text(
                            text = stringResource(R.string.friendly_power_subtitle),
                            color = colors.textMuted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    // Khung VBUS chỉ hiện ở chế độ Chuyên sâu (ADB / Root) để màn hình Phổ thông gọn gàng
                    if (isAdvancedMode) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.surfaceMuted)
                                .border(1.dp, colors.borderSubtle, RoundedCornerShape(12.dp))
                                .padding(10.dp)
                        ) {
                            if (telemetry.vbusInputPowerW != null) {
                                val capSuffix = if (telemetry.sysfsReport.isIbusFromNegotiatedCap) {
                                    stringResource(R.string.vbus_negotiated_cap_suffix)
                                } else ""
                                Text(
                                    text = stringResource(
                                        R.string.vbus_power_summary,
                                        modeShortTitle,
                                        String.format("%.2f W", telemetry.vbusInputPowerW),
                                        String.format("%.2fV", telemetry.sysfsReport.vbusVoltageV),
                                        String.format("%.2fA", telemetry.sysfsReport.ibusCurrentA),
                                        capSuffix
                                    ),
                                    color = colors.accentGreen,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            } else {
                                val reasonRes = when {
                                    privilegeMode == AppPrivilegeMode.ADB_SHIZUKU -> R.string.vbus_reason_shizuku
                                    telemetry.sysfsReport.isPrivilegeGranted && !telemetry.isCharging -> R.string.vbus_reason_root_unplugged
                                    telemetry.sysfsReport.isPrivilegeGranted -> R.string.vbus_reason_root_no_ibus
                                    else -> R.string.vbus_reason_root
                                }
                                Text(
                                    text = stringResource(reasonRes),
                                    color = if (privilegeMode == AppPrivilegeMode.ROOT_FULL && telemetry.sysfsReport.isPrivilegeGranted) {
                                        colors.accentGreen
                                    } else {
                                        colors.textSecondary
                                    },
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // Hàng nút Cấu trúc cell pin + Hiệu chuẩn nhanh 10s
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.label_cell_series),
                            color = colors.textMuted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            AquaSegmentButton(
                                text = stringResource(R.string.btn_cell_1s),
                                isSelected = cellSeriesCount == 1,
                                accentColor = Color(0xFF0284C7),
                                onClick = { onCellSeriesChange(1) }
                            )
                            AquaSegmentButton(
                                text = stringResource(R.string.btn_cell_2s),
                                isSelected = cellSeriesCount == 2,
                                accentColor = Color(0xFF16A34A),
                                onClick = { onCellSeriesChange(2) }
                            )
                        }
                    }
                    if (cellSeriesCount == 2) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.label_comp_2s),
                                color = colors.textMuted,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            AquaSegmentButton(
                                text = stringResource(
                                    if (compensationFactor == 2f) R.string.btn_comp_on else R.string.btn_comp_off
                                ),
                                isSelected = compensationFactor == 2f,
                                accentColor = Color(0xFFD97706),
                                onClick = { onCompensationChange(if (compensationFactor == 2f) 1f else 2f) }
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.wizard_recalibrate_hint),
                            color = colors.textSubtle,
                            fontSize = 12.sp,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        AquaSegmentButton(
                            text = stringResource(R.string.wizard_btn_open),
                            isSelected = false,
                            accentColor = Color(0xFF0284C7),
                            onClick = onOpenCalibrationWizard
                        )
                    }
                }
            }
        }

        // 2. Tính năng 2: Ước tính ETA đầy pin & Độ chai pin (không cần Root, dùng chung cả 3 chế độ)
        item {
            AquaSkeuoCard(specularAccent = colors.accentBlue) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = stringResource(R.string.section_eta_health),
                        color = colors.accentBlue,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.surfaceMuted)
                                .padding(10.dp)
                        ) {
                            Column {
                                Text(
                                    text = stringResource(R.string.eta_to_80_label),
                                    color = colors.textMuted,
                                    fontSize = 12.sp
                                )
                                Text(
                                    text = formatEtaMinutes(etaAndHealth.etaTo80Minutes, telemetry.isCharging, telemetry.levelPercent >= 80),
                                    color = colors.textPrimary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.surfaceMuted)
                                .padding(10.dp)
                        ) {
                            Column {
                                Text(
                                    text = stringResource(R.string.eta_to_100_label),
                                    color = colors.textMuted,
                                    fontSize = 12.sp
                                )
                                Text(
                                    text = formatEtaMinutes(etaAndHealth.etaTo100Minutes, telemetry.isCharging, telemetry.levelPercent >= 100),
                                    color = colors.textPrimary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    val healthLine = when {
                        etaAndHealth.estimatedFullMah >= 1000f && etaAndHealth.healthPercent != null ->
                            stringResource(
                                R.string.health_est_with_pct,
                                String.format("%.0f", etaAndHealth.estimatedFullMah),
                                String.format("%.0f", etaAndHealth.designCapacityMah),
                                String.format("%.1f%%", etaAndHealth.healthPercent),
                                etaAndHealth.cyclesSampled
                            )
                        etaAndHealth.estimatedFullMah >= 1000f ->
                            stringResource(
                                R.string.health_est_mah_only,
                                String.format("%.0f", etaAndHealth.estimatedFullMah),
                                etaAndHealth.cyclesSampled
                            )
                        else -> stringResource(R.string.health_est_collecting)
                    }
                    Text(
                        text = healthLine,
                        color = colors.accentGreen,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        // 3. Tính năng 1: Cảnh báo bảo vệ pin (80–85%, quá nhiệt >42°C, tụt về 5V)
        item {
            AquaSkeuoCard(specularAccent = colors.accentAmber) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.section_battery_protection),
                                color = colors.accentAmber,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Text(
                                text = stringResource(R.string.protection_subtitle),
                                color = colors.textMuted,
                                fontSize = 12.sp
                            )
                        }
                        Switch(
                            checked = alertConfig.alertsEnabled,
                            onCheckedChange = { onAlertConfigChange(alertConfig.copy(alertsEnabled = it)) }
                        )
                    }

                    if (alertConfig.alertsEnabled) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.protection_target_label),
                                color = colors.textSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(80, 85, 90).forEach { pct ->
                                    AquaSegmentButton(
                                        text = "$pct%",
                                        isSelected = alertConfig.targetChargePercent == pct,
                                        accentColor = Color(0xFF16A34A),
                                        onClick = { onAlertConfigChange(alertConfig.copy(targetChargePercent = pct)) }
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.protection_rules_summary, alertConfig.overheatTempC.toInt()),
                                color = colors.textSecondary,
                                fontSize = 12.sp,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            AquaSegmentButton(
                                text = stringResource(
                                    if (alertConfig.alertVoltageDrop5v) R.string.protection_5v_on
                                    else R.string.protection_5v_off
                                ),
                                isSelected = alertConfig.alertVoltageDrop5v,
                                accentColor = Color(0xFFD97706),
                                onClick = {
                                    onAlertConfigChange(alertConfig.copy(alertVoltageDrop5v = !alertConfig.alertVoltageDrop5v))
                                }
                            )
                        }
                    }
                }
            }
        }

        // 3B. v3.12 (PRO): ĐÁNH GIÁ CHẤT LƯỢNG CÁP USB-C (E-Marker 3A/5A & sụt áp VBUS)
        item {
            val cableReport = remember(telemetry, referenceCharger) {
                evaluateUsbCableQuality(telemetry, referenceCharger)
            }
            val gradeColor = when (cableReport.grade) {
                CableGrade.A -> colors.accentGreen
                CableGrade.B -> colors.accentBlue
                CableGrade.C -> colors.accentAmber
                CableGrade.F -> colors.accentRed
                CableGrade.IDLE -> colors.textSubtle
            }
            AquaSkeuoCard(specularAccent = gradeColor) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.pro_cable_section_title),
                            color = colors.accentPurple,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(gradeColor.copy(alpha = 0.20f))
                                .border(1.dp, gradeColor.copy(alpha = 0.7f), RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = if (cableReport.grade == CableGrade.IDLE) "--" else stringResource(R.string.pro_cable_grade_badge, cableReport.grade.name),
                                color = gradeColor,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    val (findingTitle, findingDesc) = when (cableReport.finding) {
                        CableFinding.NOT_CHARGING ->
                            stringResource(R.string.pro_cable_idle_title) to stringResource(R.string.pro_cable_idle_desc)
                        CableFinding.EMARKER_5A_VERIFIED ->
                            stringResource(R.string.pro_cable_5a_title) to stringResource(R.string.pro_cable_5a_desc)
                        CableFinding.EMARKER_MISSING_3A_CAP ->
                            stringResource(R.string.pro_cable_3a_cap_title) to stringResource(R.string.pro_cable_3a_cap_desc, referenceCharger.maxPowerW)
                        CableFinding.ABNORMAL_VOLTAGE_DROP ->
                            stringResource(R.string.pro_cable_drop_bad_title) to stringResource(R.string.pro_cable_drop_bad_desc)
                        CableFinding.MILD_VOLTAGE_DROP ->
                            stringResource(R.string.pro_cable_drop_mild_title) to stringResource(R.string.pro_cable_drop_mild_desc)
                        CableFinding.GOOD_STANDARD_CABLE ->
                            stringResource(R.string.pro_cable_good_std_title) to stringResource(R.string.pro_cable_good_std_desc)
                        CableFinding.ESTIMATED_FROM_PBAT ->
                            stringResource(R.string.pro_cable_est_pbat_title) to stringResource(R.string.pro_cable_est_pbat_desc)
                    }
                    Text(
                        text = findingTitle,
                        color = colors.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = findingDesc,
                        color = colors.textSecondary,
                        fontSize = 12.sp
                    )

                    val metricsParts = buildList {
                        cableReport.negotiatedCapAmp?.let { add(stringResource(R.string.pro_cable_metric_cap, String.format("%.2fA", it))) }
                        cableReport.voltageDropV?.let { add(stringResource(R.string.pro_cable_metric_vdrop, String.format("%.2fV", it))) }
                        cableReport.estimatedResistanceMilliohm?.let { add(stringResource(R.string.pro_cable_metric_res, it)) }
                    }
                    if (metricsParts.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = metricsParts.joinToString(" • "),
                            color = gradeColor,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }

        // 3C. v3.12 (PRO): FLOATING OVERLAY HUD + ĐỘ TRONG SUỐT (OPACITY)
        item {
            AquaSkeuoCard(specularAccent = colors.accentPurple) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.pro_hud_section_title),
                                color = colors.accentPurple,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Text(
                                text = stringResource(R.string.pro_hud_subtitle),
                                color = colors.textMuted,
                                fontSize = 12.sp
                            )
                        }
                        Switch(
                            checked = hudRunning,
                            onCheckedChange = onToggleHud
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.pro_hud_opacity_label),
                            color = colors.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(0.45f to "45%", 0.65f to "65%", 0.85f to "85%", 1.0f to "100%").forEach { (op, lbl) ->
                                AquaSegmentButton(
                                    text = lbl,
                                    isSelected = abs(hudOpacity - op) < 0.06f,
                                    accentColor = Color(0xFF9333EA),
                                    onClick = { onHudOpacityChange(op) }
                                )
                            }
                        }
                    }
                }
            }
        }

        // 4. Lưới thông số Điện áp & Dòng điện
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                MetricCard(
                    modifier = Modifier.weight(1f),
                    title = stringResource(R.string.metric_ibat_title),
                    mainValue = String.format("%.3f A", telemetry.batCurrentAmp),
                    subValue = stringResource(R.string.metric_ibat_sub, String.format("%.0f", telemetry.batCurrentMa)),
                    accentColor = colors.accentBlue
                )
                MetricCard(
                    modifier = Modifier.weight(1f),
                    title = stringResource(R.string.metric_vbat_title),
                    mainValue = String.format("%.3f V", telemetry.batVoltageVolt),
                    subValue = stringResource(
                        R.string.metric_vbat_sub,
                        String.format("%.0f", telemetry.batVoltageVolt * 1000 / cellSeriesCount),
                        cellSeriesCount
                    ),
                    accentColor = colors.accentPurple
                )
            }
        }

        // 5. Lưới thông số phụ: Mức pin, Nhiệt độ, Sức khỏe
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SmallMetricCard(
                    modifier = Modifier.weight(1f),
                    label = stringResource(R.string.label_battery_level),
                    value = "${telemetry.levelPercent}%"
                )
                SmallMetricCard(
                    modifier = Modifier.weight(1f),
                    label = stringResource(R.string.label_battery_temp),
                    value = String.format("%.1f °C", telemetry.temperatureC)
                )
                SmallMetricCard(
                    modifier = Modifier.weight(1f),
                    label = stringResource(R.string.label_battery_health),
                    value = telemetry.healthStatus
                )
            }
        }

        // 6. Tính năng 4: CHẾ ĐỘ CHUYÊN SÂU (Shizuku / Root) kèm hướng dẫn từng bước
        item {
            AquaSkeuoCard(specularAccent = Color(privilegeMode.badgeColorHex)) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { advancedExpanded = !advancedExpanded },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.section_advanced_mode),
                                color = colors.accentBlue,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Text(
                                text = stringResource(R.string.advanced_mode_current, modeShortTitle),
                                color = colors.textSecondary,
                                fontSize = 12.sp
                            )
                        }
                        Text(
                            text = if (advancedExpanded) "▲" else "▼",
                            color = colors.accentBlue,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    if (advancedExpanded) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            AppPrivilegeMode.entries.forEach { mode ->
                                AquaSegmentButton(
                                    text = mode.localizedShortTitle(),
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
                                .background(colors.surfaceMuted)
                                .border(1.dp, colors.borderSubtle, RoundedCornerShape(14.dp))
                                .padding(12.dp)
                        ) {
                            Column {
                                Text(
                                    text = privilegeMode.localizedFullTitle(),
                                    color = colors.textPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(modifier = Modifier.height(3.dp))
                                Text(
                                    text = privilegeMode.localizedDescription(),
                                    color = colors.textSecondary,
                                    fontSize = 12.sp
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = stringResource(R.string.status_prefix, telemetry.sysfsReport.privilegeStatusText),
                                    color = if (telemetry.sysfsReport.isPrivilegeGranted) colors.accentGreen else colors.accentAmber,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )

                                if (telemetry.sysfsReport.extraDeveloperMetrics.isNotEmpty() && isAdvancedMode) {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = "🛠️ ${telemetry.sysfsReport.extraDeveloperMetrics}",
                                        color = colors.accentBlue,
                                        fontSize = 12.sp
                                    )
                                }

                                val szState = telemetry.sysfsReport.shizukuState
                                val szPkg = telemetry.sysfsReport.shizukuManagerPackage
                                if (privilegeMode == AppPrivilegeMode.ADB_SHIZUKU && szState != null && szState != ShizukuState.READY) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        if (szPkg != null) {
                                            AquaSegmentButton(
                                                text = stringResource(R.string.btn_open_shizuku),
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
                                                text = stringResource(R.string.btn_grant_shizuku),
                                                isSelected = true,
                                                accentColor = Color(0xFF0284C7),
                                                onClick = { PrivilegedTelemetryEngine.requestShizukuPermission() }
                                            )
                                        }
                                        if (szState == ShizukuState.NOT_INSTALLED) {
                                            AquaSegmentButton(
                                                text = stringResource(R.string.btn_download_shizuku),
                                                isSelected = false,
                                                accentColor = Color(0xFF0284C7),
                                                onClick = { openExternalUrl(context, "https://shizuku.rikka.app/download/") }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Hướng dẫn từng bước kích hoạt Shizuku / Root
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = stringResource(
                                if (showStepGuide) R.string.guide_toggle_hide else R.string.guide_toggle_show
                            ),
                            color = colors.accentBlue,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.clickable { showStepGuide = !showStepGuide }
                        )
                        if (showStepGuide) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(colors.surfaceMuted)
                                    .padding(10.dp)
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        text = stringResource(R.string.guide_shizuku_title),
                                        color = colors.textPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = stringResource(R.string.guide_shizuku_steps),
                                        color = colors.textSecondary,
                                        fontSize = 12.sp
                                    )
                                    HorizontalDivider(color = colors.divider)
                                    Text(
                                        text = stringResource(R.string.guide_root_title),
                                        color = colors.textPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = stringResource(R.string.guide_root_steps),
                                        color = colors.textSecondary,
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 7. Thẻ Chẩn đoán chuẩn sạc (gọn gàng ở Phổ thông, đầy đủ ở ADB/Root)
        item {
            val accent = if (protocolResult.isVerifiedFromKernel) colors.accentGreen else colors.accentAmber
            AquaSkeuoCard(specularAccent = accent) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.section_protocol_diagnosis),
                            color = colors.accentBlue,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        if (isAdvancedMode) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(accent.copy(alpha = 0.22f))
                                    .border(1.dp, accent.copy(alpha = 0.7f), RoundedCornerShape(8.dp))
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    text = protocolResult.verificationBadge,
                                    color = colors.textPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = protocolResult.primaryStandard,
                        color = colors.textPrimary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    if (isAdvancedMode) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = protocolResult.powerBasisNote,
                            color = colors.accentBlue,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = protocolResult.technicalExplanation,
                            color = colors.textSecondary,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }

        // 8. Bảng kiểm tra Node Kernel — chỉ hiện ở Chế độ Chuyên sâu (ADB / Root)
        if (isAdvancedMode) {
            item {
                val unavailable = stringResource(R.string.value_unavailable_restricted)
                AquaSkeuoCard(specularAccent = colors.accentBlue) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = stringResource(R.string.section_sysfs_probe, modeShortTitle.uppercase()),
                            color = colors.textMuted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        SysfsStatusRow(
                            label = stringResource(R.string.label_vbus_voltage),
                            value = telemetry.sysfsReport.vbusVoltageV?.let { String.format("%.2f V", it) } ?: unavailable,
                            path = telemetry.sysfsReport.vbusSourcePath,
                            isOk = telemetry.sysfsReport.vbusVoltageV != null
                        )
                        SysfsStatusRow(
                            label = stringResource(R.string.label_ibus_current),
                            value = telemetry.sysfsReport.ibusCurrentA?.let { String.format("%.2f A", it) } ?: unavailable,
                            path = telemetry.sysfsReport.ibusSourcePath,
                            isOk = telemetry.sysfsReport.ibusCurrentA != null
                        )
                        SysfsStatusRow(
                            label = stringResource(R.string.label_protocol_flags),
                            value = telemetry.sysfsReport.kernelProtocolRaw.ifEmpty { unavailable },
                            path = telemetry.sysfsReport.kernelProtocolPath,
                            isOk = telemetry.sysfsReport.isKernelProtocolVerified
                        )
                    }
                }
            }
        }

        // 9. Thẻ Củ Sạc Đối Chiếu Thủ Công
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
                        modifier = Modifier.size(84.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.section_ref_charger),
                                color = colors.accentAmber,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.btn_change_charger),
                                color = colors.accentBlue,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Text(
                            text = referenceCharger.productName,
                            color = colors.textPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = stringResource(R.string.ref_charger_model_power, referenceCharger.modelCode, referenceCharger.maxPowerW),
                            color = colors.textSecondary,
                            fontSize = 12.sp
                        )
                        Text(
                            text = stringResource(R.string.ref_charger_pdo, referenceCharger.pdoProfiles),
                            color = colors.textMuted,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // 10. Biểu đồ công suất thời gian thực
        item {
            AquaSkeuoCard(
                specularAccent = colors.accentGreen,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(210.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.chart_title),
                            color = colors.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = stringResource(R.string.chart_interval, refreshIntervalMs),
                            color = colors.textMuted,
                            fontSize = 12.sp
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(colors.accentBlue)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = stringResource(R.string.chart_legend_pbat),
                                color = colors.textMuted,
                                fontSize = 12.sp
                            )
                        }
                        if (isAdvancedMode) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFFF97316))
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = stringResource(R.string.chart_legend_pvbus),
                                    color = colors.textMuted,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    PowerChart(
                        batDataPoints = batPowerHistory,
                        vbusDataPoints = if (isAdvancedMode) vbusPowerHistory else emptyList(),
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }

        // 11. Tùy chỉnh tốc độ lấy mẫu
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.label_sampling_interval),
                    color = colors.textMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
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
private fun formatEtaMinutes(minutes: Int?, isCharging: Boolean, alreadyReached: Boolean): String = when {
    alreadyReached -> stringResource(R.string.eta_reached)
    !isCharging -> stringResource(R.string.eta_not_charging)
    minutes == null -> stringResource(R.string.eta_calculating)
    minutes >= 60 -> stringResource(R.string.eta_hours_mins, minutes / 60, minutes % 60)
    else -> stringResource(R.string.eta_mins_only, minutes)
}
