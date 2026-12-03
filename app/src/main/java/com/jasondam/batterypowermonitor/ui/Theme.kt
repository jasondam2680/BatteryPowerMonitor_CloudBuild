package com.jasondam.batterypowermonitor.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import com.jasondam.batterypowermonitor.R
import com.jasondam.batterypowermonitor.domain.AppPrivilegeMode

/**
 * v3.10 (P2): Bảng màu ngữ nghĩa hỗ trợ tự động Light / Dark Mode theo hệ thống.
 * Toàn bộ UI lấy màu qua [LocalBpmColors] thay vì hardcode Color.White / 0xFF0F172A.
 */
@Immutable
data class BpmColors(
    val isDark: Boolean,
    val pageBackground: Color,
    val cardBackground: Color,
    val surfaceMuted: Color,
    val border: Color,
    val borderSubtle: Color,
    val divider: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val textSubtle: Color,
    val accentBlue: Color,
    val accentGreen: Color,
    val accentAmber: Color,
    val accentOrange: Color,
    val accentRed: Color,
    val accentPurple: Color,
    val recBg: Color,
    val recText: Color,
    val standbyBg: Color,
    val standbyText: Color,
    val segmentUnselectedTop: Color,
    val segmentUnselectedMid: Color,
    val segmentUnselectedBottom: Color,
    val segmentUnselectedText: Color,
    val chartGrid: Color,
    val chartLabelArgb: Int,
)

private val LightBpmColors = BpmColors(
    isDark = false,
    pageBackground = Color(0xFFF1F5F9),
    cardBackground = Color.White,
    surfaceMuted = Color(0xFFF1F5F9),
    border = Color(0xFFE2E8F0),
    borderSubtle = Color(0xFF0F172A).copy(alpha = 0.14f),
    divider = Color(0xFF0F172A).copy(alpha = 0.10f),
    textPrimary = Color(0xFF0F172A),
    textSecondary = Color(0xFF334155),
    textMuted = Color(0xFF475569),
    textSubtle = Color(0xFF64748B),
    accentBlue = Color(0xFF0284C7),
    accentGreen = Color(0xFF16A34A),
    accentAmber = Color(0xFFB45309),
    accentOrange = Color(0xFFEA580C),
    accentRed = Color(0xFFDC2626),
    accentPurple = Color(0xFF9333EA),
    recBg = Color(0xFFDCFCE7),
    recText = Color(0xFF15803D),
    standbyBg = Color(0xFFF1F5F9),
    standbyText = Color(0xFF64748B),
    segmentUnselectedTop = Color.White,
    segmentUnselectedMid = Color(0xFFD7DEE8),
    segmentUnselectedBottom = Color(0xFFB8C4D4),
    segmentUnselectedText = Color(0xFF334155),
    chartGrid = Color(0xFF0F172A).copy(alpha = 0.12f),
    chartLabelArgb = android.graphics.Color.rgb(0x64, 0x74, 0x8B),
)

private val DarkBpmColors = BpmColors(
    isDark = true,
    pageBackground = Color(0xFF0B1120),
    cardBackground = Color(0xFF111827),
    surfaceMuted = Color(0xFF1E293B),
    border = Color(0xFF334155),
    borderSubtle = Color(0xFFE2E8F0).copy(alpha = 0.16f),
    divider = Color(0xFFF8FAFC).copy(alpha = 0.12f),
    textPrimary = Color(0xFFF1F5F9),
    textSecondary = Color(0xFFCBD5E1),
    textMuted = Color(0xFF94A3B8),
    textSubtle = Color(0xFF94A3B8),
    accentBlue = Color(0xFF38BDF8),
    accentGreen = Color(0xFF4ADE80),
    accentAmber = Color(0xFFFBBF24),
    accentOrange = Color(0xFFFB923C),
    accentRed = Color(0xFFF87171),
    accentPurple = Color(0xFFC084FC),
    recBg = Color(0xFF14532D),
    recText = Color(0xFF86EFAC),
    standbyBg = Color(0xFF1E293B),
    standbyText = Color(0xFF94A3B8),
    segmentUnselectedTop = Color(0xFF334155),
    segmentUnselectedMid = Color(0xFF1E293B),
    segmentUnselectedBottom = Color(0xFF0F172A),
    segmentUnselectedText = Color(0xFFE2E8F0),
    chartGrid = Color(0xFFF8FAFC).copy(alpha = 0.14f),
    chartLabelArgb = android.graphics.Color.rgb(0x94, 0xA3, 0xB8),
)

val LocalBpmColors = staticCompositionLocalOf { LightBpmColors }

@Composable
fun BatteryPowerMonitorTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val bpmColors = if (darkTheme) DarkBpmColors else LightBpmColors
    val colorScheme = if (darkTheme) {
        darkColorScheme(
            primary = bpmColors.accentBlue,
            secondary = bpmColors.accentGreen,
            background = bpmColors.pageBackground,
            surface = bpmColors.cardBackground,
            onBackground = bpmColors.textPrimary,
            onSurface = bpmColors.textPrimary,
            surfaceVariant = bpmColors.surfaceMuted,
            onSurfaceVariant = bpmColors.textSecondary,
        )
    } else {
        lightColorScheme(
            primary = bpmColors.accentBlue,
            secondary = bpmColors.accentGreen,
            background = bpmColors.pageBackground,
            surface = bpmColors.cardBackground,
            onBackground = bpmColors.textPrimary,
            onSurface = bpmColors.textPrimary,
            surfaceVariant = bpmColors.surfaceMuted,
            onSurfaceVariant = bpmColors.textSecondary,
        )
    }

    CompositionLocalProvider(LocalBpmColors provides bpmColors) {
        MaterialTheme(colorScheme = colorScheme) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background
            ) {
                content()
            }
        }
    }
}

/** Nhãn ngắn đã bản địa hóa theo ngôn ngữ hệ thống (VI / EN / ZH). */
@Composable
fun AppPrivilegeMode.localizedShortTitle(): String = when (this) {
    AppPrivilegeMode.NORMAL_USER -> stringResource(R.string.mode_normal_short)
    AppPrivilegeMode.ADB_SHIZUKU -> stringResource(R.string.mode_shizuku_short)
    AppPrivilegeMode.ROOT_FULL -> stringResource(R.string.mode_root_short)
}

@Composable
fun AppPrivilegeMode.localizedFullTitle(): String = when (this) {
    AppPrivilegeMode.NORMAL_USER -> stringResource(R.string.mode_normal_full)
    AppPrivilegeMode.ADB_SHIZUKU -> stringResource(R.string.mode_shizuku_full)
    AppPrivilegeMode.ROOT_FULL -> stringResource(R.string.mode_root_full)
}

@Composable
fun AppPrivilegeMode.localizedDescription(): String = when (this) {
    AppPrivilegeMode.NORMAL_USER -> stringResource(R.string.mode_normal_desc)
    AppPrivilegeMode.ADB_SHIZUKU -> stringResource(R.string.mode_shizuku_desc)
    AppPrivilegeMode.ROOT_FULL -> stringResource(R.string.mode_root_desc)
}

