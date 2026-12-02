package com.jasondam.batterypowermonitor.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Unit test cho normalizeUnitToVolt / normalizeUnitToAmp (domain). */
class UnitNormalizersTest {

    @Test
    fun `volt divides microvolts by 1e6`() {
        assertEquals(4.4f, normalizeUnitToVolt(4_400_000f)!!, 0.001f)
        assertEquals(9.0f, normalizeUnitToVolt(9_000_000f)!!, 0.001f)
    }

    @Test
    fun `volt does not mistake 40000 microvolts for 40V (old threshold bug)`() {
        // 40.000µV = 0,04V — thang ngưỡng cũ đọc nhầm thành 40V.
        assertEquals(0.04f, normalizeUnitToVolt(40_000f)!!, 0.0001f)
    }

    @Test
    fun `volt rejects garbage below 100 microvolts and null`() {
        assertNull(normalizeUnitToVolt(50f))
        assertNull(normalizeUnitToVolt(0f))
        assertNull(normalizeUnitToVolt(null))
    }

    @Test
    fun `volt takes absolute value`() {
        assertEquals(4.4f, normalizeUnitToVolt(-4_400_000f)!!, 0.001f)
    }

    @Test
    fun `amp divides microamps by 1e6`() {
        assertEquals(1.5f, normalizeUnitToAmp(1_500_000f)!!, 0.001f)
        assertEquals(3.0f, normalizeUnitToAmp(3_000_000f)!!, 0.001f)
    }

    @Test
    fun `amp does not mistake 40000 microamps for 40000mA (old threshold bug)`() {
        // 40.000µA = 40mA = 0,04A — thang ngưỡng cũ đọc thành 40.000mA → ~160W ảo.
        assertEquals(0.04f, normalizeUnitToAmp(40_000f)!!, 0.0001f)
    }

    @Test
    fun `amp rejects garbage below 1 microamp and null`() {
        assertNull(normalizeUnitToAmp(0.5f))
        assertNull(normalizeUnitToAmp(0f))
        assertNull(normalizeUnitToAmp(null))
    }

    @Test
    fun `amp takes absolute value`() {
        assertEquals(1.5f, normalizeUnitToAmp(-1_500_000f)!!, 0.001f)
    }
}
