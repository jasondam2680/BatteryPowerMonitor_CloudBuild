package com.jasondam.batterypowermonitor.ui

import android.app.Service
import androidx.compose.animation.core.*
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import rikka.shizuku.Shizuku
import java.io.File
import com.jasondam.batterypowermonitor.domain.*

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
