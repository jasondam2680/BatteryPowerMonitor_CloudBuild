package com.jasondam.batterypowermonitor.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit test cho CurrentUnitCalibrator (domain, pure Kotlin).
 * Đồng hồ chích được qua constructor nên không cần chờ 30s thật.
 * Kịch bản: dòng thật 1500 mA trong 60s → counter tăng 4,167 mAh mỗi 10s.
 */
class CurrentUnitCalibratorTest {

    private fun feedSamples(
        calibrator: CurrentUnitCalibrator,
        nowRef: LongArray,
        rawValues: List<Int>,
        counterStartUah: Int = 1_000_000,
        counterStepUahPer10s: Int = 4_167
    ) {
        var counter = counterStartUah
        rawValues.forEachIndexed { idx, raw ->
            nowRef[0] = idx * 10_000L
            calibrator.toMa(raw, true, counter)
            counter += counterStepUahPer10s
        }
    }

    @Test
    fun `before calibration follows AOSP contract`() {
        val calibrator = CurrentUnitCalibrator(nowMs = { 0L })
        // 500.000µA = 500mA, dương khi sạc.
        assertEquals(500f, calibrator.toMa(500_000, true, 1_000_000), 0.001f)
        assertFalse(calibrator.isCalibrated)
    }

    @Test
    fun `learns microamp scale from charge counter`() {
        var calibrated: Pair<Float, Float>? = null
        val nowRef = longArrayOf(0L)
        val calibrator = CurrentUnitCalibrator(
            nowMs = { nowRef[0] },
            onCalibrated = { scale, sign -> calibrated = scale to sign }
        )
        // 7 mẫu × 10s, dòng thô 1.500.000µA, counter tăng đều.
        feedSamples(calibrator, nowRef, List(7) { 1_500_000 })
        assertTrue(calibrator.isCalibrated)
        assertEquals(1000f, calibrator.currentScale, 0.001f)
        assertEquals(1f, calibrator.currentSign, 0.001f)
        assertEquals(1000f to 1f, calibrated)
        assertEquals(1500f, calibrator.toMa(1_500_000, true, 1_100_000), 0.5f)
    }

    @Test
    fun `learns milliamp scale when raw is already mA`() {
        val nowRef = longArrayOf(0L)
        val calibrator = CurrentUnitCalibrator(nowMs = { nowRef[0] })
        // Máy trả mA: dòng thô 1500 (= 1500mA), counter tăng như trên.
        feedSamples(calibrator, nowRef, List(7) { 1_500 })
        assertTrue(calibrator.isCalibrated)
        assertEquals(1f, calibrator.currentScale, 0.001f)
        assertEquals(1500f, calibrator.toMa(1_500, true, 1_100_000), 0.5f)
    }

    @Test
    fun `learns inverted sign when raw is negative while counter rises`() {
        val nowRef = longArrayOf(0L)
        val calibrator = CurrentUnitCalibrator(nowMs = { nowRef[0] })
        feedSamples(calibrator, nowRef, List(7) { -1_500_000 })
        assertTrue(calibrator.isCalibrated)
        assertEquals(-1f, calibrator.currentSign, 0.001f)
        assertEquals(1500f, calibrator.toMa(-1_500_000, true, 1_100_000), 0.5f)
    }

    @Test
    fun `does not calibrate before 30s span`() {
        val nowRef = longArrayOf(0L)
        val calibrator = CurrentUnitCalibrator(nowMs = { nowRef[0] })
        // 5 mẫu trong 20s, delta counter lớn nhưng span chưa đủ 30s.
        var counter = 1_000_000
        repeat(5) { idx ->
            nowRef[0] = idx * 5_000L
            calibrator.toMa(1_500_000, true, counter)
            counter += 10_000
        }
        assertFalse(calibrator.isCalibrated)
    }

    @Test
    fun `does not calibrate while discharging`() {
        val calibrator = CurrentUnitCalibrator(nowMs = { 0L })
        repeat(10) { calibrator.toMa(-500_000, false, 1_000_000) }
        assertFalse(calibrator.isCalibrated)
        // Xả: dòng âm theo AOSP → -500mA.
        assertEquals(-500f, calibrator.toMa(-500_000, false, 1_000_000), 0.001f)
    }

    @Test
    fun `restore reuses previously learned calibration`() {
        val calibrator = CurrentUnitCalibrator(nowMs = { 0L })
        calibrator.restore(1f, -1f, true)
        assertTrue(calibrator.isCalibrated)
        assertEquals(1500f, calibrator.toMa(-1_500, true, 1_000_000), 0.001f)
    }
}
