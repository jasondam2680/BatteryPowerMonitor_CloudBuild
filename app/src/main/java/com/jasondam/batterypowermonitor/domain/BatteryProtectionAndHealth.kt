package com.jasondam.batterypowermonitor.domain

import kotlin.math.abs
import kotlin.math.roundToInt

// ============================================================================
// v3.11 — Logic thuần túy cho 4 tính năng mới (hoạt động cả 3 chế độ):
// 1. Cảnh báo bảo vệ pin (80–85%, quá nhiệt >42°C, tụt áp về 5V)
// 2. Ước tính ETA đầy pin & độ chai pin không cần Root
// 3. Wizard hiệu chuẩn 10 giây (tự xác định đơn vị µA/mA & dấu +/-)
// ============================================================================

data class BatteryAlertConfig(
    val alertsEnabled: Boolean = true,
    val targetChargePercent: Int = 80,
    val overheatTempC: Float = 42.0f,
    val alertVoltageDrop5v: Boolean = true,
)

enum class BatteryAlertType {
    CHARGE_LIMIT_REACHED,
    OVERHEAT,
    DROPPED_TO_5V,
}

/**
 * Đánh giá các điều kiện cảnh báo bảo vệ pin có chống spam (edge-trigger +
 * hysteresis). Hoạt động cho cả 3 chế độ (Phổ thông dùng P_bat; ADB/Root dùng VBUS).
 */
class BatteryAlertEvaluator(
    private val nowMs: () -> Long = { System.currentTimeMillis() }
) {
    private var chargeLimitFired = false
    private var overheatFired = false
    private var lastOverheatAtMs = 0L

    private var sawFastVoltage = false
    private var lowVoltageTicks = 0
    private var sawFastPower = false
    private var lowPowerTicks = 0
    private var drop5vFired = false

    fun resetSession() {
        chargeLimitFired = false
        sawFastVoltage = false
        lowVoltageTicks = 0
        sawFastPower = false
        lowPowerTicks = 0
        drop5vFired = false
    }

    fun evaluate(
        config: BatteryAlertConfig,
        isCharging: Boolean,
        levelPercent: Int,
        temperatureC: Float,
        effectiveBatPowerW: Float,
        vbusVoltageV: Float?,
        negotiatedVbusV: Float?,
    ): List<BatteryAlertType> {
        if (!isCharging) {
            resetSession()
        }
        if (!config.alertsEnabled) return emptyList()

        val triggered = mutableListOf<BatteryAlertType>()
        val now = nowMs()

        // 1. Cảnh báo đạt ngưỡng pin 80–85% (hysteresis 3%).
        if (isCharging) {
            if (!chargeLimitFired && levelPercent >= config.targetChargePercent) {
                chargeLimitFired = true
                triggered.add(BatteryAlertType.CHARGE_LIMIT_REACHED)
            } else if (chargeLimitFired && levelPercent <= config.targetChargePercent - 3) {
                chargeLimitFired = false
            }
        }

        // 2. Cảnh báo quá nhiệt (> 42°C, hysteresis 2°C + cooldown 5 phút).
        if (temperatureC > config.overheatTempC) {
            if (!overheatFired && (lastOverheatAtMs == 0L || now - lastOverheatAtMs >= 300_000L)) {
                overheatFired = true
                lastOverheatAtMs = now
                triggered.add(BatteryAlertType.OVERHEAT)
            }
        } else if (temperatureC <= config.overheatTempC - 2.0f) {
            overheatFired = false
        }

        // 3. Cảnh báo củ sạc bị tụt về 5V (ADB/Root theo VBUS; Phổ thông theo P_bat).
        if (config.alertVoltageDrop5v && isCharging && levelPercent < 85 && !drop5vFired) {
            val v = vbusVoltageV ?: negotiatedVbusV
            if (v != null && v >= 3.5f) {
                if (v >= 7.5f) {
                    sawFastVoltage = true
                    lowVoltageTicks = 0
                } else if (sawFastVoltage && v <= 5.6f) {
                    lowVoltageTicks++
                    if (lowVoltageTicks >= 3) {
                        drop5vFired = true
                        triggered.add(BatteryAlertType.DROPPED_TO_5V)
                    }
                } else {
                    lowVoltageTicks = 0
                }
            } else {
                // Chế độ Phổ thông (không có VBUS): phát hiện tụt từ sạc nhanh (>=14W) về <=6.5W.
                if (effectiveBatPowerW >= 14.0f) {
                    sawFastPower = true
                    lowPowerTicks = 0
                } else if (sawFastPower && effectiveBatPowerW in 0.5f..6.5f && levelPercent < 80) {
                    lowPowerTicks++
                    if (lowPowerTicks >= 5) {
                        drop5vFired = true
                        triggered.add(BatteryAlertType.DROPPED_TO_5V)
                    }
                } else {
                    lowPowerTicks = 0
                }
            }
        }

        return triggered
    }
}

// ============================================================================
// 2. ƯỚC TÍNH ETA ĐẦY PIN & ĐỘ CHAI PIN KHÔNG CẦN ROOT
// ============================================================================

data class BatteryEtaAndHealth(
    val etaTo80Minutes: Int? = null,
    val etaTo100Minutes: Int? = null,
    val estimatedFullMah: Float = 0f,
    val designCapacityMah: Float = 0f,
    val healthPercent: Float? = null,
    val cyclesSampled: Int = 0,
)

/**
 * Ước tính thời gian sạc tới [targetPercent] (phút).
 * Với mốc 100%, nhân hệ số 1.18 cho đoạn 80%→100% để phản ánh pha giảm dòng CV.
 */
fun estimateChargeEtaMinutes(
    levelPercent: Int,
    isCharging: Boolean,
    currentMa: Float,
    capacityMah: Float,
    targetPercent: Int,
): Int? {
    if (!isCharging || currentMa < 80f || levelPercent >= targetPercent || capacityMah < 500f) {
        return null
    }
    val deltaPct = (targetPercent - levelPercent).coerceAtLeast(1)
    val baseMah = capacityMah * (deltaPct / 100f)
    val effectiveMah = if (targetPercent > 80) {
        val ccPct = (80 - levelPercent).coerceAtLeast(0)
        val cvPct = deltaPct - ccPct
        capacityMah * (ccPct + cvPct * 1.18f) / 100f
    } else {
        baseMah
    }
    val hours = effectiveMah / currentMa
    val mins = (hours * 60f).roundToInt()
    return mins.coerceIn(1, 999)
}

/**
 * Ước lượng dung lượng thực còn lại (mAh) qua nhiều chu kỳ sạc mà không cần Root:
 * - Đường 1 (nhanh): CHARGE_COUNTER (µAh) / (level% / 100) khi pin ở 15–95%.
 * - Đường 2 (tích phân): tổng mAh nạp / delta% khi sạc tăng >= 10%.
 * Làm mượt theo trung bình trượt (EMA) qua nhiều chu kỳ.
 */
class RootlessHealthEstimator(
    private val onHealthUpdated: ((estFullMah: Float, cycles: Int) -> Unit)? = null
) {
    private val lock = Any()
    var estimatedFullMah: Float = 0f
        private set
    var cyclesSampled: Int = 0
        private set

    private var sessionStartLevel: Int = -1
    private var sessionAccumMah: Float = 0f
    private var lastTickMs: Long = 0L
    private var sessionRecorded: Boolean = false

    fun restore(estFullMah: Float, cycles: Int) {
        synchronized(lock) {
            estimatedFullMah = estFullMah.coerceAtLeast(0f)
            cyclesSampled = cycles.coerceAtLeast(0)
        }
    }

    fun recordSample(
        isCharging: Boolean,
        levelPercent: Int,
        currentMa: Float,
        chargeCounterMicroAh: Int?,
        nowMs: Long,
    ) {
        synchronized(lock) {
            // Đường 1: ước lượng tức thời từ CHARGE_COUNTER khi chưa có mẫu nào
            if (cyclesSampled == 0 && chargeCounterMicroAh != null && chargeCounterMicroAh > 100_000 && levelPercent in 15..95) {
                val est = (chargeCounterMicroAh / 1000f) / (levelPercent / 100f)
                if (est in 1000f..15_000f) {
                    estimatedFullMah = est
                    cyclesSampled = 1
                    onHealthUpdated?.invoke(estimatedFullMah, cyclesSampled)
                }
            }

            if (!isCharging) {
                sessionStartLevel = -1
                sessionAccumMah = 0f
                lastTickMs = 0L
                sessionRecorded = false
                return
            }

            if (sessionStartLevel < 0) {
                sessionStartLevel = levelPercent
                sessionAccumMah = 0f
                lastTickMs = nowMs
                sessionRecorded = false
                return
            }

            val dtMs = (nowMs - lastTickMs).coerceIn(0L, 15_000L)
            lastTickMs = nowMs
            if (currentMa > 0f && dtMs > 0L) {
                sessionAccumMah += currentMa * (dtMs / 3_600_000f)
            }

            val deltaPct = levelPercent - sessionStartLevel
            if (!sessionRecorded && deltaPct >= 10 && sessionAccumMah >= 150f) {
                val rawEstimate = sessionAccumMah / (deltaPct / 100f)
                if (rawEstimate in 1000f..15_000f) {
                    estimatedFullMah = if (estimatedFullMah <= 0f) {
                        rawEstimate
                    } else {
                        estimatedFullMah * 0.65f + rawEstimate * 0.35f
                    }
                    cyclesSampled += 1
                    sessionRecorded = true
                    onHealthUpdated?.invoke(estimatedFullMah, cyclesSampled)
                }
            }
        }
    }
}

// ============================================================================
// 3. WIZARD HIỆU CHUẨN 10 GIÂY (ĐƠN VỊ µA/mA & DẤU +/- THEO TỪNG MÁY)
// ============================================================================

data class QuickCalSample(
    val rawCurrent: Int,
    val isCharging: Boolean,
    val chargeCounterMicroAh: Int?,
    val timeMs: Long,
)

data class QuickCalibrationResult(
    val success: Boolean,
    val scale: Float = CurrentUnitCalibrator.DEFAULT_SCALE,
    val sign: Float = 1f,
    val isMicroAmp: Boolean = true,
    val isSignInverted: Boolean = false,
    val medianRaw: Int = 0,
)

fun evaluateQuickCalibration(samples: List<QuickCalSample>): QuickCalibrationResult {
    val nonZero = samples.filter { it.rawCurrent != 0 }
    if (nonZero.isEmpty()) return QuickCalibrationResult(success = false)

    val sortedSigned = nonZero.map { it.rawCurrent }.sorted()
    val medianSigned = sortedSigned[sortedSigned.size / 2]
    val sortedAbs = nonZero.map { abs(it.rawCurrent) }.sorted()
    val medianAbs = sortedAbs[sortedAbs.size / 2]

    val chargingCount = nonZero.count { it.isCharging }
    val mostlyCharging = chargingCount >= nonZero.size / 2

    // Quy ước chuẩn AOSP: dương khi sạc, âm khi xả.
    val sign = if (mostlyCharging) {
        if (medianSigned < 0) -1f else 1f
    } else {
        if (medianSigned > 0) -1f else 1f
    }

    // Ưu tiên so với delta CHARGE_COUNTER nếu bộ đếm có nhảy >= 1 mAh trong 10s.
    var scale: Float? = null
    val withCounter = nonZero.filter { it.chargeCounterMicroAh != null && it.chargeCounterMicroAh > 0 }
    if (withCounter.size >= 3) {
        val first = withCounter.first()
        val last = withCounter.last()
        val spanSec = (last.timeMs - first.timeMs) / 1000f
        val deltaMah = abs((last.chargeCounterMicroAh!! - first.chargeCounterMicroAh!!) / 1000f)
        if (spanSec >= 3f && deltaMah >= 1f && medianAbs > 0) {
            val trueAvgMa = deltaMah / (spanSec / 3600f)
            val ratio = trueAvgMa / medianAbs.toFloat()
            scale = if (ratio < CurrentUnitCalibrator.UNIT_RATIO_THRESHOLD) {
                CurrentUnitCalibrator.DEFAULT_SCALE
            } else {
                1f
            }
        }
    }

    // Dự phòng bằng biên độ dòng trung vị khi counter không kịp nhảy trong 10s:
    // máy bật màn hình luôn tiêu thụ/nạp >= 50mA (= 50.000µA), không bao giờ 15.000mA (= 15A).
    val finalScale = scale ?: if (medianAbs >= 15_000) CurrentUnitCalibrator.DEFAULT_SCALE else 1f

    return QuickCalibrationResult(
        success = true,
        scale = finalScale,
        sign = sign,
        isMicroAmp = finalScale >= 100f,
        isSignInverted = sign < 0f,
        medianRaw = medianSigned,
    )
}
