package com.jasondam.batterypowermonitor.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jasondam.batterypowermonitor.R

@Composable
fun AquaSkeuoCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 14.dp,
    @Suppress("UNUSED_PARAMETER") tintColor: Color = Color.White,
    @Suppress("UNUSED_PARAMETER") glassAlpha: Float = 0.52f,
    specularAccent: Color = Color.White,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = LocalBpmColors.current
    val shape = RoundedCornerShape(cornerRadius)
    val baseMod = modifier
        .shadow(
            elevation = if (colors.isDark) 0.dp else 2.dp,
            shape = shape,
            ambientColor = Color.Black.copy(alpha = 0.08f),
            spotColor = Color.Black.copy(alpha = 0.10f)
        )
        .clip(shape)
        .background(colors.cardBackground)
        .border(BorderStroke(1.dp, colors.border), shape = shape)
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
    val colors = LocalBpmColors.current
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = modifier
            .shadow(
                elevation = if (colors.isDark) 0.dp else if (isSelected) 2.dp else 4.dp,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = 0.30f),
                spotColor = Color.Black.copy(alpha = 0.35f)
            )
            .clip(shape)
            .background(
                brush = if (isSelected) {
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.White.copy(alpha = if (colors.isDark) 0.22f else 0.45f),
                            accentColor,
                            accentColor.copy(alpha = 0.78f)
                        )
                    )
                } else {
                    Brush.verticalGradient(
                        colors = listOf(
                            colors.segmentUnselectedTop,
                            colors.segmentUnselectedMid,
                            colors.segmentUnselectedBottom
                        )
                    )
                }
            )
            .border(
                width = 1.dp,
                color = if (isSelected) Color.Black.copy(alpha = 0.40f) else colors.border,
                shape = shape
            )
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = if (isSelected) Color.White else colors.segmentUnselectedText,
            fontSize = 12.sp,
            fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun SysfsStatusRow(label: String, value: String, path: String, isOk: Boolean) {
    val colors = LocalBpmColors.current
    Column(modifier = Modifier.padding(vertical = 4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(text = label, color = colors.textSecondary, fontSize = 12.sp)
            Text(
                text = value,
                color = if (isOk) colors.accentGreen else colors.accentRed,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Text(
            text = path,
            color = colors.textSubtle,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace
        )
    }
}

@Composable
fun MetricCard(
    modifier: Modifier = Modifier,
    title: String,
    mainValue: String,
    subValue: String,
    accentColor: Color
) {
    val colors = LocalBpmColors.current
    AquaSkeuoCard(
        modifier = modifier,
        cornerRadius = 18.dp,
        specularAccent = accentColor
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(text = title, color = colors.textMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = mainValue,
                color = accentColor,
                fontSize = 24.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Text(text = subValue, color = colors.textSecondary, fontSize = 12.sp)
        }
    }
}

@Composable
fun SmallMetricCard(
    modifier: Modifier = Modifier,
    label: String,
    value: String
) {
    val colors = LocalBpmColors.current
    AquaSkeuoCard(
        modifier = modifier,
        cornerRadius = 14.dp,
        specularAccent = colors.accentBlue
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(text = label, color = colors.textMuted, fontSize = 12.sp)
            Spacer(modifier = Modifier.height(3.dp))
            Text(text = value, color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
        }
    }
}

@Composable
fun PowerChart(
    batDataPoints: List<Float>,
    vbusDataPoints: List<Float>,
    modifier: Modifier = Modifier
) {
    val colors = LocalBpmColors.current
    val xAxisLabel = stringResource(R.string.chart_x_axis)
    Canvas(modifier = modifier) {
        val labelPaint = android.graphics.Paint().apply {
            color = colors.chartLabelArgb
            textSize = 12.sp.toPx()
            textAlign = android.graphics.Paint.Align.RIGHT
            isAntiAlias = true
        }
        val leftPad = 42.dp.toPx()
        val bottomPad = 18.dp.toPx()
        val plotW = size.width - leftPad
        val plotH = size.height - bottomPad
        if (plotW <= 0f || plotH <= 0f) return@Canvas

        val allMax = listOfNotNull(
            batDataPoints.maxOrNull(),
            vbusDataPoints.maxOrNull()
        ).maxOrNull() ?: 0f
        val maxVal = allMax.coerceAtLeast(5f) * 1.2f

        for (i in 0..2) {
            val frac = i / 2f
            val y = plotH * (1f - frac)
            drawLine(
                color = colors.chartGrid,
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
        val xPaint = android.graphics.Paint(labelPaint).apply {
            textAlign = android.graphics.Paint.Align.CENTER
        }
        drawContext.canvas.nativeCanvas.drawText(
            xAxisLabel,
            leftPad + plotW / 2f,
            size.height - 2.dp.toPx(),
            xPaint
        )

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
        drawSeries(batDataPoints, colors.accentBlue)  // xanh: P_bat
    }
}
