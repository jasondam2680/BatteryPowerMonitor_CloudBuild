package com.jasondam.batterypowermonitor.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unit test cho parseProbeOutput + negotiatedProtocolTag (domain). */
class ProbeOutputParserTest {

    private val shizukuOutput = """
        Max charging voltage: 9000000
        Max charging current: 3000000
        Charge counter: 1234567
        ===SYSFS===
        VBUS:/sys/class/power_supply/usb/voltage_now:4400000
        IBUS:/sys/class/power_supply/usb/current_now:1500000
        PROTO:/sys/class/power_supply/usb/usb_type:[C] PD
    """.trimIndent()

    @Test
    fun `parses dumpsys battery lines`() {
        val out = parseProbeOutput(shizukuOutput)
        assertEquals(9_000_000f, out.maxChargingMicroVolt!!, 0.001f)
        assertEquals(3_000_000f, out.maxChargingMicroAmp!!, 0.001f)
        assertEquals(1_234_567L, out.chargeCounterUah)
    }

    @Test
    fun `parses sysfs VBUS IBUS PROTO lines`() {
        val out = parseProbeOutput(shizukuOutput)
        assertEquals(4.4f, out.sysVbusV!!, 0.001f)
        assertEquals("/sys/class/power_supply/usb/voltage_now", out.sysVbusPath)
        assertEquals(1.5f, out.sysIbusA!!, 0.001f)
        assertEquals("/sys/class/power_supply/usb/current_now", out.sysIbusPath)
        assertEquals(listOf("usb_type=[C] PD"), out.protoItems)
        assertEquals("/sys/class/power_supply/usb/usb_type", out.protoPath)
    }

    @Test
    fun `parses root-only CYCLE FULL DESIGN NEGV NEGI lines`() {
        val raw = """
            VBUS:/sys/class/power_supply/usb/voltage_now:8800000
            IBUS:/sys/class/power_supply/usb/current_now:2000000
            CYCLE:123
            FULL:4200000
            DESIGN:5000000
            NEGV:9000000
            NEGI:3000000
        """.trimIndent()
        val out = parseProbeOutput(raw)
        assertEquals(8.8f, out.sysVbusV!!, 0.001f)
        assertEquals(2.0f, out.sysIbusA!!, 0.001f)
        assertEquals("123", out.cycleCount)
        assertEquals(4_200_000f, out.chargeFull, 0.001f)
        assertEquals(5_000_000f, out.chargeDesign, 0.001f)
        assertEquals(9.0f, out.negotiatedVbusV!!, 0.001f)
        assertEquals(3.0f, out.negotiatedIbusA!!, 0.001f)
    }

    @Test
    fun `skips Unknown and zero protocol values`() {
        val raw = """
            PROTO:/sys/class/power_supply/usb/usb_type:Unknown
            PROTO:/sys/class/power_supply/usb/pd_active:0
            PROTO:/sys/class/power_supply/usb/real_type:DCP
        """.trimIndent()
        val out = parseProbeOutput(raw)
        assertEquals(listOf("real_type=DCP"), out.protoItems)
        assertEquals("/sys/class/power_supply/usb/real_type", out.protoPath)
    }

    @Test
    fun `garbage VBUS value below 100 microvolts is ignored`() {
        val out = parseProbeOutput("VBUS:/sys/class/power_supply/usb/voltage_now:50")
        assertNull(out.sysVbusV)
        assertEquals("", out.sysVbusPath)
    }

    @Test
    fun `negotiatedProtocolTag thresholds`() {
        assertTrue(negotiatedProtocolTag(20.5f)!!.contains("HV_20V"))
        assertTrue(negotiatedProtocolTag(15.0f)!!.contains("HV_15V"))
        assertTrue(negotiatedProtocolTag(9.0f)!!.contains("FastCharge_9V"))
        assertTrue(negotiatedProtocolTag(5.0f)!!.contains("Standard_5V"))
        assertNull(negotiatedProtocolTag(4.0f))
        assertNull(negotiatedProtocolTag(null))
    }
}
