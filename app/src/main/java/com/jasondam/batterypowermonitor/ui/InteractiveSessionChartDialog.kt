package com.jasondam.batterypowermonitor.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.jasondam.batterypowermonitor.R
import com.jasondam.batterypowermonitor.domain.LogSample
import kotlin.math.roundToInt

/**
 * v3.12 (PRO): Đồ thị đa trục tương tác — phóng to (pinch-to-zoom 1x..6x),
 * kéo ngang (pan) và chạm/lướt xem W / V / A / °C tại từng mốc % pin ngay trong app.
 */
@Composable
fun InteractiveSessionChartDialog(
    title: String,
    samples: List<LogSample>,
    onDismiss: () -> Unit,
) {
    val colors = LocalBpmColors.current

    var showPower by remember { mutableStateOf(true) }
    var showVolt by remember { mutableStateOf(true) }
    var showAmp by remember { mutableStateOf(false) }
    var showTemp by remember { mutableStateOf(true) }

    var zoom by remember { mutableFloatStateOf(1f) }
    var panOffsetNorm by remember { mutableFloatStateOf(0f) } // 0..1 vị trí cửa sổ nhìn
    var selectedIdx by remember(samples) {
        mutableIntStateOf((samples.size - 1).coerceAtLeast(0))
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.96f)
                .wrapContentHeight(),
            shape = RoundedCornerShape(22.dp),
            color = colors.cardBackground
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.pro_chart_dialog_title),
                            color = colors.accentBlue,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = title,
                            color = colors.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    AquaSegmentButton(
                        text = stringResource(R.string.pro_btn_close),
                        isSelected = false,
                        accentColor = Color(0xFFDC2626),
                        onClick = onDismiss
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                if (samples.size < 2) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(R.string.pro_chart_need_more_samples),
                            color = colors.textSubtle,
                            fontSize = 13.sp
                        )
                    }
                } else {
                    val safeIdx = selectedIdx.coerceIn(0, samples.lastIndex)
                    val sel = samples[safeIdx]
                    val selPower = sel.vbusPowerW ?: sel.batPowerW

                    // Khung đọc thông số tại điểm chạm (Crosshair Inspector)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.surfaceMuted)
                            .border(1.dp, colors.borderSubtle, RoundedCornerShape(12.dp))
                            .padding(10.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = stringResource(R.string.pro_chart_point_header, sel.levelPct, sel.timeFormatted),
                                    color = colors.textPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                                Text(
                                    text = "#${safeIdx + 1}/${samples.size} • ${String.format("%.1fx", zoom)}",
                                    color = colors.textMuted,
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = String.format("⚡ %.2f W", selPower),
                                    color = colors.accentBlue,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace
                                )
                                Text(
                                    text = String.format("🔋 %.2f V", sel.batVoltageV),
                                    color = colors.accentPurple,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace
                                )
                                Text(
                                    text = String.format("🔌 %.2f A", sel.batCurrentA),
                                    color = colors.accentGreen,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace
                                )
                                Text(
                                    text = String.format("🌡️ %.1f°C", sel.tempC),
                                    color = colors.accentOrange,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // Hàng công tắc chọn trục hiển thị + Reset Zoom
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AquaSegmentButton(
                            text = "W",
                            isSelected = showPower,
                            accentColor = Color(0xFF0284C7),
                            onClick = { showPower = !showPower },
                            modifier = Modifier.weight(1f)
                        )
                        AquaSegmentButton(
                            text = "V",
                            isSelected = showVolt,
                            accentColor = Color(0xFF9333EA),
                            onClick = { showVolt = !showVolt },
                            modifier = Modifier.weight(1f)
                        )
                        AquaSegmentButton(
                            text = "A",
                            isSelected = showAmp,
                            accentColor = Color(0xFF16A34A),
                            onClick = { showAmp = !showAmp },
                            modifier = Modifier.weight(1f)
                        )
                        AquaSegmentButton(
                            text = "°C",
                            isSelected = showTemp,
                            accentColor = Color(0xFFEA580C),
                            onClick = { showTemp = !showTemp },
                            modifier = Modifier.weight(1f)
                        )
                        if (zoom > 1.05f) {
                            AquaSegmentButton(
                                text = "1x",
                                isSelected = false,
                                accentColor = Color(0xFF64748B),
                                onClick = {
                                    zoom = 1f
                                    panOffsetNorm = 0f
                                }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // Tính cửa sổ mẫu theo mức zoom & pan
                    val total = samples.size
                    val visibleCount = (total / zoom).roundToInt().coerceIn(2, total)
                    val maxStart = (total - visibleCount).coerceAtLeast(0)
                    val startIndex = (panOffsetNorm * maxStart).roundToInt().coerceIn(0, maxStart)
                    val endIndex = (startIndex + visibleCount - 1).coerceIn(startIndex + 1, total - 1)
                    val visibleSlice = samples.subList(startIndex, endIndex + 1)

                    // Đồ thị tương tác: pinch-to-zoom, pan ngang, tap để dò điểm
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(240.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.surfaceMuted)
                            .pointerInput(total) {
                                detectTransformGestures { _, pan, gestureZoom, _ ->
                                    if (gestureZoom != 1f) {
                                        zoom = (zoom * gestureZoom).coerceIn(1f, 6f)
                                    }
                                    if (zoom > 1f && size.width > 0) {
                                        val deltaNorm = -pan.x / (size.width * zoom)
                                        panOffsetNorm = (panOffsetNorm + deltaNorm * 2.2f).coerceIn(0f, 1f)
                                    } else if (size.width > 0) {
                                        // Ở mức 1x: kéo ngang sẽ trượt điểm dò (scrub) mượt mà
                                        val curVis = (total / zoom).roundToInt().coerceIn(2, total)
                                        val stepPx = size.width.toFloat() / (curVis - 1).coerceAtLeast(1)
                                        val deltaIdx = (pan.x / stepPx).roundToInt()
                                        if (deltaIdx != 0) {
                                            selectedIdx = (selectedIdx + deltaIdx).coerceIn(0, total - 1)
                                        }
                                    }
                                }
                            }
                            .pointerInput(startIndex, endIndex) {
                                detectTapGestures { offset ->
                                    val leftPad = 42.dp.toPx()
                                    val plotW = (size.width - leftPad - 12.dp.toPx()).coerceAtLeast(1f)
                                    val frac = ((offset.x - leftPad) / plotW).coerceIn(0f, 1f)
                                    val localIdx = (frac * (visibleSlice.size - 1)).roundToInt()
                                    selectedIdx = (startIndex + localIdx).coerceIn(0, samples.lastIndex)
                                }
                            }
                    ) {
                        val leftPad = 42.dp.toPx()
                        val rightPad = 12.dp.toPx()
                        val topPad = 12.dp.toPx()
                        val bottomPad = 24.dp.toPx()
                        val plotW = size.width - leftPad - rightPad
                        val plotH = size.height - topPad - bottomPad
                        if (plotW <= 0f || plotH <= 0f) return@Canvas

                        val labelPaint = android.graphics.Paint().apply {
                            color = colors.chartLabelArgb
                            textSize = 12.sp.toPx()
                            isAntiAlias = true
                        }

                        val maxP = visibleSlice.maxOf { it.vbusPowerW ?: it.batPowerW }.coerceAtLeast(5f) * 1.15f
                        val minV = (visibleSlice.minOf { it.batVoltageV } - 0.3f).coerceAtLeast(0f)
                        val maxV = (visibleSlice.maxOf { it.batVoltageV } + 0.3f).coerceAtLeast(minV + 1f)
                        val maxA = visibleSlice.maxOf { kotlin.math.abs(it.batCurrentA) }.coerceAtLeast(1f) * 1.15f
                        val minT = (visibleSlice.minOf { it.tempC } - 2f).coerceAtLeast(15f)
                        val maxT = (visibleSlice.maxOf { it.tempC } + 2f).coerceAtLeast(minT + 5f)

                        // Lưới ngang + trục Y (theo Watt)
                        labelPaint.textAlign = android.graphics.Paint.Align.RIGHT
                        for (i in 0..3) {
                            val frac = i / 3f
                            val y = topPad + plotH * (1f - frac)
                            drawLine(
                                color = colors.chartGrid,
                                start = Offset(leftPad, y),
                                end = Offset(leftPad + plotW, y),
                                strokeWidth = 1.dp.toPx()
                            )
                            drawContext.canvas.nativeCanvas.drawText(
                                String.format("%.0fW", maxP * frac),
                                leftPad - 4.dp.toPx(),
                                y + 4.dp.toPx(),
                                labelPaint
                            )
                        }

                        // Nhãn trục X (% pin đầu - giữa - cuối của vùng đang xem)
                        labelPaint.textAlign = android.graphics.Paint.Align.CENTER
                        val midSlice = visibleSlice[visibleSlice.size / 2]
                        drawContext.canvas.nativeCanvas.drawText(
                            "${visibleSlice.first().levelPct}%",
                            leftPad + 12.dp.toPx(),
                            size.height - 6.dp.toPx(),
                            labelPaint
                        )
                        drawContext.canvas.nativeCanvas.drawText(
                            "${midSlice.levelPct}% (${midSlice.timeFormatted})",
                            leftPad + plotW / 2f,
                            size.height - 6.dp.toPx(),
                            labelPaint
                        )
                        drawContext.canvas.nativeCanvas.drawText(
                            "${visibleSlice.last().levelPct}%",
                            leftPad + plotW - 12.dp.toPx(),
                            size.height - 6.dp.toPx(),
                            labelPaint
                        )

                        fun drawNormalizedSeries(
                            color: Color,
                            minVal: Float,
                            maxVal: Float,
                            selector: (LogSample) -> Float,
                        ) {
                            val span = (maxVal - minVal).coerceAtLeast(0.001f)
                            val path = Path()
                            visibleSlice.forEachIndexed { idx, s ->
                                val x = leftPad + (idx.toFloat() / (visibleSlice.size - 1).coerceAtLeast(1)) * plotW
                                val norm = ((selector(s) - minVal) / span).coerceIn(0f, 1f)
                                val y = topPad + plotH * (1f - norm)
                                if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                            }
                            drawPath(path, color = color, style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round))
                        }

                        if (showTemp) drawNormalizedSeries(Color(0xFFEA580C), minT, maxT) { it.tempC }
                        if (showVolt) drawNormalizedSeries(Color(0xFF9333EA), minV, maxV) { it.batVoltageV }
                        if (showAmp) drawNormalizedSeries(Color(0xFF16A34A), 0f, maxA) { kotlin.math.abs(it.batCurrentA) }
                        if (showPower) drawNormalizedSeries(colors.accentBlue, 0f, maxP) { it.vbusPowerW ?: it.batPowerW }

                        // Đường gióng dọc (Crosshair) tại điểm đang chọn
                        if (safeIdx in startIndex..endIndex) {
                            val local = safeIdx - startIndex
                            val cx = leftPad + (local.toFloat() / (visibleSlice.size - 1).coerceAtLeast(1)) * plotW
                            drawLine(
                                color = colors.textPrimary.copy(alpha = 0.7f),
                                start = Offset(cx, topPad),
                                end = Offset(cx, topPad + plotH),
                                strokeWidth = 1.5.dp.toPx(),
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
                            )
                            val pNorm = (((sel.vbusPowerW ?: sel.batPowerW)) / maxP).coerceIn(0f, 1f)
                            val cy = topPad + plotH * (1f - pNorm)
                            drawCircle(
                                color = colors.accentBlue,
                                radius = 5.dp.toPx(),
                                center = Offset(cx, cy)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.pro_chart_gesture_hint),
                        color = colors.textSubtle,
                        fontSize = 12.sp
                    )
                }
            }
        }
    }
}
