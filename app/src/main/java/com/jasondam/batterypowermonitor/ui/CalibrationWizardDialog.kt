package com.jasondam.batterypowermonitor.ui

import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jasondam.batterypowermonitor.R
import com.jasondam.batterypowermonitor.domain.QuickCalSample
import com.jasondam.batterypowermonitor.domain.QuickCalibrationResult
import com.jasondam.batterypowermonitor.domain.evaluateQuickCalibration
import kotlinx.coroutines.delay

/**
 * v3.11: Wizard hiệu chuẩn 10 giây — tự thu 10 mẫu CURRENT_NOW + CHARGE_COUNTER
 * ngay lần mở đầu (hoặc khi bấm hiệu chuẩn lại) để xác định đơn vị µA/mA và
 * dấu dòng điện (+/-) theo từng máy Android. Hoạt động ở cả 3 chế độ.
 */
@Composable
fun CalibrationWizardDialog(
    onApply: (scale: Float, sign: Float) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val colors = LocalBpmColors.current

    var elapsedSec by remember { mutableIntStateOf(0) }
    var latestRaw by remember { mutableIntStateOf(0) }
    var latestCharging by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<QuickCalibrationResult?>(null) }

    LaunchedEffect(Unit) {
        val bm = context.getSystemService(BatteryManager::class.java)
        val samples = mutableListOf<QuickCalSample>()
        for (sec in 1..10) {
            val statusIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val status = statusIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL
            val raw = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) ?: 0
            val counter = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
                ?.takeIf { it > 0 }

            latestRaw = raw
            latestCharging = charging
            samples.add(QuickCalSample(raw, charging, counter, System.currentTimeMillis()))
            elapsedSec = sec
            delay(1000L)
        }
        result = evaluateQuickCalibration(samples)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(R.string.wizard_title),
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.wizard_desc),
                    fontSize = 13.sp,
                    color = colors.textSecondary
                )

                val res = result
                if (res == null) {
                    LinearProgressIndicator(
                        progress = { elapsedSec / 10f },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = stringResource(R.string.wizard_progress, elapsedSec, 10),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.accentBlue
                    )
                    Text(
                        text = stringResource(
                            R.string.wizard_live_sample,
                            latestRaw,
                            stringResource(if (latestCharging) R.string.wizard_state_charging else R.string.wizard_state_discharging)
                        ),
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        color = colors.textMuted
                    )
                } else if (res.success) {
                    val unitLabel = if (res.isMicroAmp) "µA (÷1000)" else "mA (×1)"
                    val signLabel = stringResource(
                        if (res.isSignInverted) R.string.wizard_sign_inverted else R.string.wizard_sign_normal
                    )
                    Text(
                        text = stringResource(R.string.wizard_result_ok, unitLabel, signLabel, res.medianRaw),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.accentGreen
                    )
                } else {
                    Text(
                        text = stringResource(R.string.wizard_result_fail),
                        fontSize = 13.sp,
                        color = colors.accentAmber
                    )
                }
            }
        },
        confirmButton = {
            val res = result
            if (res != null && res.success) {
                TextButton(onClick = { onApply(res.scale, res.sign) }) {
                    Text(
                        text = stringResource(R.string.wizard_btn_apply),
                        color = colors.accentGreen,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.wizard_btn_skip))
            }
        }
    )
}
