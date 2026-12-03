package com.jasondam.batterypowermonitor.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.jasondam.batterypowermonitor.R
import com.jasondam.batterypowermonitor.domain.*

/**
 * v3.12 (PRO): So sánh A/B 2 phiên sạc (củ sạc / cáp) — chồng 2 đường cong
 * theo % pin (20%→80% hoặc toàn phiên) và chấm điểm Charging Score (0–100).
 */
@Composable
fun SessionCompareDialog(
    sessions: List<ChargingSessionRecord>,
    loadSamples: suspend (ChargingSessionRecord) -> List<LogSample>,
    onDismiss: () -> Unit,
) {
    val colors = LocalBpmColors.current
    var indexA by remember { mutableIntStateOf(0) }
    var indexB by remember { mutableIntStateOf(if (sessions.size > 1) 1 else 0) }
    var focus20To80 by remember { mutableStateOf(true) }

    var samplesA by remember { mutableStateOf<List<LogSample>>(emptyList()) }
    var samplesB by remember { mutableStateOf<List<LogSample>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }

    val sessionA = sessions.getOrNull(indexA)
    val sessionB = sessions.getOrNull(indexB)

    LaunchedEffect(sessionA?.sessionId, sessionB?.sessionId) {
        loading = true
        samplesA = sessionA?.let { loadSamples(it) } ?: emptyList()
        samplesB = sessionB?.let { loadSamples(it) } ?: emptyList()
        loading = false
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.96f)
                .fillMaxHeight(0.90f),
            shape = RoundedCornerShape(22.dp),
            color = colors.cardBackground
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.pro_ab_title),
                            color = colors.accentAmber,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = stringResource(R.string.pro_ab_subtitle),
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

                if (sessionA != null && sessionB != null) {
                    // Chọn phiên A và phiên B (chạm để xoay vòng qua các phiên đã lưu)
                    SessionPickerRow(
                        tag = "A",
                        tagColor = Color(0xFF0284C7),
                        session = sessionA,
                        onCycleNext = { indexA = (indexA + 1) % sessions.size }
                    )
                    SessionPickerRow(
                        tag = "B",
                        tagColor = Color(0xFFF97316),
                        session = sessionB,
                        onCycleNext = { indexB = (indexB + 1) % sessions.size }
                    )

                    // Khoảng % pin so sánh
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AquaSegmentButton(
                            text = stringResource(R.string.pro_ab_range_20_80),
                            isSelected = focus20To80,
                            accentColor = Color(0xFF0284C7),
                            onClick = { focus20To80 = true },
                            modifier = Modifier.weight(1f)
                        )
                        AquaSegmentButton(
                            text = stringResource(R.string.pro_ab_range_full),
                            isSelected = !focus20To80,
                            accentColor = Color(0xFF16A34A),
                            onClick = { focus20To80 = false },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    if (loading) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(160.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator()
                        }
                    } else {
                        val cmp = remember(sessionA, samplesA, sessionB, samplesB, focus20To80) {
                            compareSessions(
                                sessionA = sessionA,
                                samplesA = samplesA,
                                sessionB = sessionB,
                                samplesB = samplesB,
                                preferredMinPct = if (focus20To80) 20 else 0,
                                preferredMaxPct = if (focus20To80) 80 else 100,
                            )
                        }

                        // Huy hiệu người thắng
                        val winnerBanner = when (cmp.winner) {
                            ComparisonWinner.A -> stringResource(
                                R.string.pro_ab_winner_a,
                                cmp.metricsA.chargingScore,
                                cmp.metricsB.chargingScore
                            )
                            ComparisonWinner.B -> stringResource(
                                R.string.pro_ab_winner_b,
                                cmp.metricsB.chargingScore,
                                cmp.metricsA.chargingScore
                            )
                            ComparisonWinner.TIE -> stringResource(
                                R.string.pro_ab_winner_tie,
                                cmp.metricsA.chargingScore
                            )
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.surfaceMuted)
                                .border(1.dp, colors.accentGreen.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                                .padding(10.dp)
                        ) {
                            Text(
                                text = "🏆 $winnerBanner",
                                color = colors.accentGreen,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        // Đồ thị chồng 2 đường cong theo trục X = % pin
                        DualCurveOverlayChart(
                            curveA = cmp.curveA,
                            curveB = cmp.curveB,
                            minPct = cmp.rangeStartPct,
                            maxPct = cmp.rangeEndPct,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(200.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.surfaceMuted)
                        )

                        // Bảng đối chiếu chi tiết A vs B
                        ComparisonMetricsTable(cmp.metricsA, cmp.metricsB)
                    }
                }
            }
        }
    }
}

@Composable
private fun SessionPickerRow(
    tag: String,
    tagColor: Color,
    session: ChargingSessionRecord,
    onCycleNext: () -> Unit,
) {
    val colors = LocalBpmColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surfaceMuted)
            .border(1.dp, tagColor.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
            .clickable { onCycleNext() }
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "[$tag] ${session.referenceChargerName} (${session.startLevel}%➔${session.endLevel}%)",
                color = tagColor,
                fontSize = 13.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${session.startTime} • ${session.detectedProtocol}",
                color = colors.textSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = stringResource(R.string.pro_ab_tap_switch),
            color = colors.accentBlue,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun DualCurveOverlayChart(
    curveA: List<LevelCurvePoint>,
    curveB: List<LevelCurvePoint>,
    minPct: Int,
    maxPct: Int,
    modifier: Modifier = Modifier,
) {
    val colors = LocalBpmColors.current
    Canvas(modifier = modifier) {
        val leftPad = 42.dp.toPx()
        val rightPad = 14.dp.toPx()
        val topPad = 12.dp.toPx()
        val bottomPad = 24.dp.toPx()
        val plotW = size.width - leftPad - rightPad
        val plotH = size.height - topPad - bottomPad
        if (plotW <= 0f || plotH <= 0f) return@Canvas

        val maxW = maxOf(
            curveA.maxOfOrNull { it.avgPowerW } ?: 5f,
            curveB.maxOfOrNull { it.avgPowerW } ?: 5f,
            5f
        ) * 1.15f

        val pStart = minOf(
            minPct,
            curveA.firstOrNull()?.levelPct ?: minPct,
            curveB.firstOrNull()?.levelPct ?: minPct
        )
        val pEnd = maxOf(
            maxPct,
            curveA.lastOrNull()?.levelPct ?: maxPct,
            curveB.lastOrNull()?.levelPct ?: maxPct
        ).coerceAtLeast(pStart + 1)

        val paint = android.graphics.Paint().apply {
            color = colors.chartLabelArgb
            textSize = 12.sp.toPx()
            isAntiAlias = true
        }

        paint.textAlign = android.graphics.Paint.Align.RIGHT
        for (i in 0..2) {
            val frac = i / 2f
            val y = topPad + plotH * (1f - frac)
            drawLine(
                color = colors.chartGrid,
                start = Offset(leftPad, y),
                end = Offset(leftPad + plotW, y),
                strokeWidth = 1.dp.toPx()
            )
            drawContext.canvas.nativeCanvas.drawText(
                String.format("%.0fW", maxW * frac),
                leftPad - 4.dp.toPx(),
                y + 4.dp.toPx(),
                paint
            )
        }

        paint.textAlign = android.graphics.Paint.Align.CENTER
        drawContext.canvas.nativeCanvas.drawText("$pStart%", leftPad + 10.dp.toPx(), size.height - 6.dp.toPx(), paint)
        drawContext.canvas.nativeCanvas.drawText("${(pStart + pEnd) / 2}%", leftPad + plotW / 2f, size.height - 6.dp.toPx(), paint)
        drawContext.canvas.nativeCanvas.drawText("$pEnd%", leftPad + plotW - 10.dp.toPx(), size.height - 6.dp.toPx(), paint)

        fun drawCurve(points: List<LevelCurvePoint>, color: Color) {
            if (points.isEmpty()) return
            if (points.size == 1) {
                val pt = points.first()
                val x = leftPad + ((pt.levelPct - pStart).toFloat() / (pEnd - pStart)) * plotW
                val y = topPad + plotH * (1f - (pt.avgPowerW / maxW).coerceIn(0f, 1f))
                drawCircle(color = color, radius = 5.dp.toPx(), center = Offset(x, y))
                return
            }
            val path = Path()
            points.forEachIndexed { i, pt ->
                val x = leftPad + ((pt.levelPct - pStart).toFloat() / (pEnd - pStart)).coerceIn(0f, 1f) * plotW
                val y = topPad + plotH * (1f - (pt.avgPowerW / maxW).coerceIn(0f, 1f))
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, color = color, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round))
        }

        drawCurve(curveA, Color(0xFF0284C7)) // xanh: A
        drawCurve(curveB, Color(0xFFF97316)) // cam: B
    }
}

@Composable
private fun ComparisonMetricsTable(a: SessionSideMetrics, b: SessionSideMetrics) {
    val colors = LocalBpmColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surfaceMuted)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        CompareRow(
            label = stringResource(R.string.pro_ab_row_score),
            valA = "${a.chargingScore}/100",
            valB = "${b.chargingScore}/100",
            bold = true
        )
        HorizontalDivider(color = colors.divider)
        CompareRow(
            label = stringResource(R.string.pro_ab_row_avg_power),
            valA = String.format("%.1f W", a.avgPowerW),
            valB = String.format("%.1f W", b.avgPowerW)
        )
        CompareRow(
            label = stringResource(R.string.pro_ab_row_peak_power),
            valA = String.format("%.1f W", a.peakPowerW),
            valB = String.format("%.1f W", b.peakPowerW)
        )
        CompareRow(
            label = stringResource(R.string.pro_ab_row_max_temp),
            valA = String.format("%.1f °C", a.maxTempC),
            valB = String.format("%.1f °C", b.maxTempC)
        )
        CompareRow(
            label = stringResource(R.string.pro_ab_row_duration),
            valA = String.format("%.1f min", a.durationMinutes),
            valB = String.format("%.1f min", b.durationMinutes)
        )
    }
}

@Composable
private fun CompareRow(label: String, valA: String, valB: String, bold: Boolean = false) {
    val colors = LocalBpmColors.current
    val weight = if (bold) FontWeight.ExtraBold else FontWeight.SemiBold
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(text = label, color = colors.textSecondary, fontSize = 12.sp, modifier = Modifier.weight(1.3f))
        Text(text = "A: $valA", color = Color(0xFF0284C7), fontSize = 12.sp, fontWeight = weight, modifier = Modifier.weight(1f))
        Text(text = "B: $valB", color = Color(0xFFF97316), fontSize = 12.sp, fontWeight = weight, modifier = Modifier.weight(1f))
    }
}
