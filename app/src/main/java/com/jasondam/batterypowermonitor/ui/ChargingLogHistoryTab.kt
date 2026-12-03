package com.jasondam.batterypowermonitor.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jasondam.batterypowermonitor.R
import com.jasondam.batterypowermonitor.domain.*
import java.io.File

// ============================================================================
// TAB 3: NHẬT KÝ SẠC STREAMING CSV + CHIA SẺ FILE (P2: Dark Mode, i18n, >=12sp)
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
    loadSessionSamples: suspend (ChargingSessionRecord) -> List<LogSample>,
) {
    val colors = LocalBpmColors.current
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showCompareDialog by remember { mutableStateOf(false) }
    var showLiveChart by remember { mutableStateOf(false) }
    var chartTargetSession by remember { mutableStateOf<ChargingSessionRecord?>(null) }
    var chartTargetSamples by remember { mutableStateOf<List<LogSample>>(emptyList()) }

    LaunchedEffect(chartTargetSession?.sessionId) {
        val target = chartTargetSession ?: return@LaunchedEffect
        chartTargetSamples = loadSessionSamples(target)
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(vertical = 12.dp)
    ) {
        item {
            AquaSkeuoCard(specularAccent = colors.accentGreen) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.history_streaming_title),
                                color = colors.textPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = stringResource(R.string.history_streaming_desc),
                                color = colors.textMuted,
                                fontSize = 12.sp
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
                            color = colors.accentGreen,
                            fontSize = 12.sp,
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
                            text = stringResource(
                                if (isRecordingSession) R.string.history_status_recording
                                else R.string.history_status_waiting
                            ),
                            color = colors.accentBlue,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        AquaSegmentButton(
                            text = stringResource(
                                if (isRecordingSession) R.string.btn_stop_save_session
                                else R.string.btn_start_manual_session
                            ),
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
            AquaSkeuoCard(specularAccent = colors.accentBlue) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = stringResource(R.string.history_live_stream_title, recentSamples.size),
                        color = colors.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                    if (recentSamples.size >= 2) {
                        Spacer(modifier = Modifier.height(6.dp))
                        AquaSegmentButton(
                            text = stringResource(R.string.pro_btn_open_live_chart),
                            isSelected = false,
                            accentColor = Color(0xFF0284C7),
                            onClick = { showLiveChart = true }
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(colors.surfaceMuted)
                            .padding(vertical = 6.dp, horizontal = 8.dp)
                    ) {
                        Text(stringResource(R.string.col_time), color = colors.textMuted, fontSize = 12.sp, modifier = Modifier.weight(1.2f))
                        Text("V_bat", color = colors.textMuted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        Text("I_bat", color = colors.textMuted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        Text("P_bat", color = colors.textMuted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        Text(stringResource(R.string.col_temp_lvl), color = colors.textMuted, fontSize = 12.sp, modifier = Modifier.weight(1.2f))
                    }

                    if (recentSamples.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = stringResource(R.string.history_empty_samples),
                                color = colors.textSubtle,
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
                                    Text(s.timeFormatted, color = colors.textSecondary, fontSize = 12.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1.2f))
                                    Text(String.format("%.2fV", s.batVoltageV), color = colors.accentPurple, fontSize = 12.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                                    Text(String.format("%.2fA", s.batCurrentA), color = colors.accentBlue, fontSize = 12.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                                    Text(String.format("%.1fW", s.batPowerW), color = colors.accentGreen, fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                                    Text("${String.format("%.1f°", s.tempC)}/${s.levelPct}%", color = colors.textPrimary, fontSize = 12.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1.2f))
                                }
                                HorizontalDivider(color = colors.divider)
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
                            text = stringResource(R.string.history_saved_sessions, savedSessions.size),
                            color = colors.textPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                        if (savedSessions.isNotEmpty()) {
                            Text(
                                text = stringResource(R.string.btn_clear_all_history),
                                color = colors.accentRed,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.clickable { showDeleteConfirm = true }
                            )
                        }
                    }
                    if (savedSessions.size >= 2) {
                        Spacer(modifier = Modifier.height(8.dp))
                        AquaSegmentButton(
                            text = stringResource(R.string.pro_btn_compare_ab),
                            isSelected = true,
                            accentColor = Color(0xFF9333EA),
                            onClick = { showCompareDialog = true },
                            modifier = Modifier.fillMaxWidth()
                        )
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
                                text = stringResource(R.string.history_empty_sessions),
                                color = colors.textSubtle,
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
                                        .background(colors.surfaceMuted)
                                        .border(1.dp, colors.borderSubtle, RoundedCornerShape(12.dp))
                                        .padding(10.dp)
                                ) {
                                    Column {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = "[${ses.privilegeModeUsed}] ${ses.startTime} ➔ ${ses.endTime}",
                                                color = colors.textPrimary,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Text(
                                                text = stringResource(R.string.session_level_range, ses.startLevel, ses.endLevel),
                                                color = colors.accentGreen,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                        Text(
                                            text = stringResource(
                                                R.string.session_stats_line,
                                                String.format("%.1fW", ses.peakBatPowerW),
                                                String.format("%.1fW", ses.avgBatPowerW),
                                                String.format("%.1f°C", ses.maxTempC),
                                                ses.samplesCount
                                            ),
                                            color = colors.accentBlue,
                                            fontSize = 12.sp
                                        )
                                        Spacer(modifier = Modifier.height(6.dp))
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = stringResource(R.string.session_file_label, File(ses.csvFilePath).name),
                                                color = colors.textMuted,
                                                fontSize = 12.sp,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                AquaSegmentButton(
                                                    text = stringResource(R.string.pro_btn_session_chart),
                                                    isSelected = false,
                                                    accentColor = Color(0xFF0284C7),
                                                    onClick = { chartTargetSession = ses }
                                                )
                                                AquaSegmentButton(
                                                    text = stringResource(R.string.btn_share_csv),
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
    }

    // Hộp thoại xác nhận trước khi xóa sạch lịch sử & file CSV.
    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text(text = stringResource(R.string.dialog_delete_title)) },
            text = { Text(text = stringResource(R.string.dialog_delete_body)) },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteConfirm = false
                    onClearHistory()
                }) { Text(text = stringResource(R.string.dialog_delete_confirm), color = colors.accentRed) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text(text = stringResource(R.string.dialog_cancel))
                }
            }
        )
    }

    if (showLiveChart) {
        InteractiveSessionChartDialog(
            title = stringResource(R.string.pro_chart_live_subtitle),
            samples = recentSamples,
            onDismiss = { showLiveChart = false }
        )
    }

    val targetSes = chartTargetSession
    if (targetSes != null) {
        InteractiveSessionChartDialog(
            title = "${targetSes.referenceChargerName} (${targetSes.startLevel}%➔${targetSes.endLevel}%)",
            samples = chartTargetSamples,
            onDismiss = {
                chartTargetSession = null
                chartTargetSamples = emptyList()
            }
        )
    }

    if (showCompareDialog && savedSessions.size >= 2) {
        SessionCompareDialog(
            sessions = savedSessions,
            loadSamples = loadSessionSamples,
            onDismiss = { showCompareDialog = false }
        )
    }
}
