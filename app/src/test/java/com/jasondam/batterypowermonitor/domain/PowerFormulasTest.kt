package com.jasondam.batterypowermonitor.domain

import org.junit.Assert.assertEquals
import org.junit.Test

/** Unit test cho công thức P_bat + hệ số bù áp + nhận diện số cell (domain). */
class PowerFormulasTest {

    @Test
    fun `P_bat is total voltage times current with no cell multiply`() {
        // Pin 2S báo tổng áp 8V × 1,5A = 12W — KHÔNG nhân thêm số cell
        // (lỗi nhân đôi của v3.7 cho ra 24W).
        assertEquals(12f, computeBatPowerW(8.0f, 1.5f), 0.001f)
        assertEquals(13.5f, computeBatPowerW(4.5f, 3.0f), 0.001f)
        assertEquals(0f, computeBatPowerW(0f, 3.0f), 0.001f)
    }

    @Test
    fun `voltage compensation factor 1 by default, 2 only when enabled`() {
        assertEquals(4.0f, applyVoltageCompensation(4.0f, 1f), 0.001f)
        // Máy 2S báo áp 1 cell: 4V × 2 = 8V tổng.
        assertEquals(8.0f, applyVoltageCompensation(4.0f, 2f), 0.001f)
    }

    @Test
    fun `detectCellSeries uses 5V threshold`() {
        assertEquals(2, detectCellSeries(8.0f, manual = false, manualCount = 1, currentCount = 1))
        assertEquals(2, detectCellSeries(5.0f, manual = false, manualCount = 1, currentCount = 1))
        assertEquals(1, detectCellSeries(4.4f, manual = false, manualCount = 1, currentCount = 2))
        assertEquals(1, detectCellSeries(3.7f, manual = false, manualCount = 1, currentCount = 1))
    }

    @Test
    fun `detectCellSeries keeps current count when voltage is invalid`() {
        assertEquals(2, detectCellSeries(2.0f, manual = false, manualCount = 1, currentCount = 2))
        assertEquals(1, detectCellSeries(0f, manual = false, manualCount = 1, currentCount = 1))
    }

    @Test
    fun `detectCellSeries respects manual choice`() {
        assertEquals(1, detectCellSeries(8.0f, manual = true, manualCount = 1, currentCount = 1))
        assertEquals(2, detectCellSeries(4.0f, manual = true, manualCount = 2, currentCount = 1))
    }
}
