package com.jasondam.batterypowermonitor.domain

import kotlin.math.abs

/**
 * Hiệu chuẩn đơn vị & dấu dòng theo thiết bị (sửa lỗi ngưỡng 50.000 của v3.7).
 * AOSP quy định CURRENT_NOW là µA, dương khi sạc — nhưng một số máy trả mA
 * hoặc đảo dấu. Học 1 lần theo máy bằng cách so dòng thô với delta của
 * CHARGE_COUNTER (µAh) trong lúc sạc, rồi báo ra ngoài qua [onCalibrated]
 * để lớp gọi lưu lại (DataStore).
 *
 * Pure Kotlin — đồng hồ chích được qua [nowMs] để unit test không cần chờ
 * 30s thật. [toMa] được đồng bộ nội bộ vì service loop (IO) và UI poll
 * cùng gọi vào một instance.
 */
class CurrentUnitCalibrator(
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val onCalibrated: ((scale: Float, sign: Float) -> Unit)? = null
) {
    data class CurrentSample(val raw: Int, val counterMicroAh: Int, val timeMs: Long)

    companion object {
        const val WINDOW_MS = 120_000L
        const val MIN_SAMPLES = 5
        const val MIN_SPAN_SECONDS = 30f
        const val MIN_DELTA_MAH = 3f
        // r ≈ 0,001 → raw là µA; r ≈ 1 → raw là mA (ngưỡng giữa theo log = 0,0316).
        const val UNIT_RATIO_THRESHOLD = 0.0316f
        const val DEFAULT_SCALE = 1000f // raw là µA → mA = raw / 1000 (mặc định AOSP)
    }

    private val lock = Any()
    private val samples = mutableListOf<CurrentSample>()

    var currentScale: Float = DEFAULT_SCALE
        private set
    var currentSign: Float = 1f
        private set
    var isCalibrated: Boolean = false
        private set

    /** Khôi phục kết quả đã học lần trước (từ DataStore). */
    fun restore(scale: Float, sign: Float, calibrated: Boolean) {
        synchronized(lock) {
            isCalibrated = calibrated
            if (calibrated) {
                currentScale = if (scale == 1f) 1f else DEFAULT_SCALE
                currentSign = if (sign < 0f) -1f else 1f
            }
        }
    }

    /** v3.11: áp dụng kết quả từ Wizard hiệu chuẩn 10 giây và báo lưu DataStore. */
    fun applyManualCalibration(scale: Float, sign: Float) {
        synchronized(lock) {
            currentScale = if (scale == 1f) 1f else DEFAULT_SCALE
            currentSign = if (sign < 0f) -1f else 1f
            isCalibrated = true
            samples.clear()
        }
        onCalibrated?.invoke(currentScale, currentSign)
    }

    /** Đổi dòng thô (CURRENT_NOW) sang mA có dấu (dương = đang sạc).
     * Trước khi hiệu chuẩn xong thì theo hợp đồng AOSP (µA, dương khi sạc). */
    fun toMa(rawCurrent: Int, isCharging: Boolean, chargeCounterMicroAh: Int?): Float {
        synchronized(lock) {
            if (isCharging && chargeCounterMicroAh != null) {
                val now = nowMs()
                samples.add(CurrentSample(rawCurrent, chargeCounterMicroAh, now))
                samples.removeAll { now - it.timeMs > WINDOW_MS }
                if (!isCalibrated && samples.size >= MIN_SAMPLES) {
                    val first = samples.first()
                    val last = samples.last()
                    val spanSeconds = (last.timeMs - first.timeMs) / 1000f
                    // CHARGE_COUNTER là µAh → đổi sang mAh trước khi so với dòng (mA).
                    val deltaMah = (last.counterMicroAh - first.counterMicroAh) / 1000f
                    if (spanSeconds >= MIN_SPAN_SECONDS && deltaMah >= MIN_DELTA_MAH) {
                        val trueAvgMa = deltaMah / (spanSeconds / 3600f)
                        val sortedAbs = samples.map { abs(it.raw).toFloat() }.sorted()
                        val medianRaw = sortedAbs[sortedAbs.size / 2]
                        if (medianRaw > 0f && trueAvgMa > 0f) {
                            val r = trueAvgMa / medianRaw
                            currentScale = if (r < UNIT_RATIO_THRESHOLD) DEFAULT_SCALE else 1f
                            val sortedSigned = samples.map { it.raw.toFloat() }.sorted()
                            val medianSigned = sortedSigned[sortedSigned.size / 2]
                            // Counter tăng mà dòng thô âm → máy đảo dấu.
                            currentSign = if (medianSigned < 0f) -1f else 1f
                            isCalibrated = true
                            onCalibrated?.invoke(currentScale, currentSign)
                            samples.clear()
                        }
                    }
                }
            }
            return rawCurrent.toFloat() * currentSign / currentScale
        }
    }
}
