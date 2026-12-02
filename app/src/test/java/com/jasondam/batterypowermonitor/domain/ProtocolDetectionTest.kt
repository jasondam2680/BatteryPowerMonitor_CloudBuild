package com.jasondam.batterypowermonitor.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unit test cho analyzeChargingProtocol (domain). */
class ProtocolDetectionTest {

    private fun telemetry(
        isCharging: Boolean = true,
        effectiveBatPowerW: Float = 10f,
        vbusInputPowerW: Float? = null,
        levelPercent: Int = 50,
        batCurrentAmp: Float = 2f,
        batVoltageVolt: Float = 5f,
        sysfsReport: SysfsProbeReport = SysfsProbeReport()
    ) = BatteryTelemetry(
        isCharging = isCharging,
        effectiveBatPowerW = effectiveBatPowerW,
        vbusInputPowerW = vbusInputPowerW,
        levelPercent = levelPercent,
        batCurrentAmp = batCurrentAmp,
        batVoltageVolt = batVoltageVolt,
        sysfsReport = sysfsReport
    )

    @Test
    fun `not charging reports discharging state`() {
        val result = analyzeChargingProtocol(telemetry(isCharging = false))
        assertEquals("Chưa cắm sạc (Đang xả pin)", result.primaryStandard)
        assertTrue(result.isVerifiedFromKernel)
    }

    @Test
    fun `kernel PD PPS flag wins over power thresholds`() {
        val sys = SysfsProbeReport(
            isKernelProtocolVerified = true,
            kernelProtocolRaw = "usb_type=[C] PD_PPS",
            kernelProtocolPath = "/sys/class/power_supply/usb/usb_type"
        )
        val result = analyzeChargingProtocol(telemetry(sysfsReport = sys))
        assertTrue(result.isVerifiedFromKernel)
        assertTrue(result.primaryStandard.contains("PPS"))
        assertTrue(result.verificationBadge.contains("XÁC THỰC"))
    }

    @Test
    fun `kernel HVDCP_3 maps to Quick Charge 3`() {
        val sys = SysfsProbeReport(
            isKernelProtocolVerified = true,
            kernelProtocolRaw = "real_type=HVDCP_3"
        )
        val result = analyzeChargingProtocol(telemetry(sysfsReport = sys))
        assertTrue(result.primaryStandard.contains("Quick Charge 3.0"))
    }

    @Test
    fun `kernel dumpsys negotiated 20V tag maps to high voltage charging`() {
        val sys = SysfsProbeReport(
            isKernelProtocolVerified = true,
            kernelProtocolRaw = "dumpsys_negotiated=HV_20V (20.0V)"
        )
        val result = analyzeChargingProtocol(telemetry(sysfsReport = sys))
        assertTrue(result.primaryStandard.contains("20V"))
    }

    @Test
    fun `no kernel flag and 60W falls back to high power estimate`() {
        val result = analyzeChargingProtocol(telemetry(effectiveBatPowerW = 60f))
        assertFalse(result.isVerifiedFromKernel)
        assertTrue(result.primaryStandard.contains(">50W"))
        assertTrue(result.verificationBadge.contains("ƯỚC TÍNH TỪ P_BAT"))
    }

    @Test
    fun `no kernel flag and 25W falls back to PD PPS estimate band`() {
        val result = analyzeChargingProtocol(telemetry(effectiveBatPowerW = 25f))
        assertTrue(result.primaryStandard.contains("22W"))
    }

    @Test
    fun `no kernel flag and 5W at low SoC is standard 5V charging`() {
        val result = analyzeChargingProtocol(telemetry(effectiveBatPowerW = 5f, levelPercent = 50))
        assertTrue(result.primaryStandard.contains("5V"))
    }

    @Test
    fun `no kernel flag and 5W above 75 percent is CV saturation stage`() {
        val result = analyzeChargingProtocol(telemetry(effectiveBatPowerW = 5f, levelPercent = 80))
        assertTrue(result.primaryStandard.contains("CV Stage"))
    }
}
