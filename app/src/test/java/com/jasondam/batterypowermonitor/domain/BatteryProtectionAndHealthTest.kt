package com.jasondam.batterypowermonitor.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unit test cho v3.11: cảnh báo pin, ETA, sức khỏe không cần Root, Wizard 10s. */
class BatteryProtectionAndHealthTest {

    @Test
    fun `charge limit alert fires once and resets after unplug`() {
        val evaluator = BatteryAlertEvaluator()
        val cfg = BatteryAlertConfig(alertsEnabled = true, targetChargePercent = 80)

        assertTrue(evaluator.evaluate(cfg, true, 79, 35f, 18f, 9f, null).isEmpty())
        assertEquals(
            listOf(BatteryAlertType.CHARGE_LIMIT_REACHED),
            evaluator.evaluate(cfg, true, 80, 35f, 18f, 9f, null)
        )
        // Không spam ở tick kế tiếp
        assertTrue(evaluator.evaluate(cfg, true, 81, 35f, 18f, 9f, null).isEmpty())
        // Rút sạc rồi cắm lại -> reset
        evaluator.evaluate(cfg, false, 78, 35f, 0f, null, null)
        assertEquals(
            listOf(BatteryAlertType.CHARGE_LIMIT_REACHED),
            evaluator.evaluate(cfg, true, 80, 35f, 18f, 9f, null)
        )
    }

    @Test
    fun `overheat alert fires above 42C with hysteresis`() {
        var clock = 1_000_000L
        val evaluator = BatteryAlertEvaluator(nowMs = { clock })
        val cfg = BatteryAlertConfig(alertsEnabled = true, overheatTempC = 42.0f)

        assertTrue(evaluator.evaluate(cfg, true, 50, 42.0f, 20f, 9f, null).isEmpty())
        assertEquals(
            listOf(BatteryAlertType.OVERHEAT),
            evaluator.evaluate(cfg, true, 50, 42.5f, 20f, 9f, null)
        )
        // Vẫn nóng -> không spam
        assertTrue(evaluator.evaluate(cfg, true, 50, 43.0f, 20f, 9f, null).isEmpty())
        // Nguội xuống <= 40°C và qua 5 phút -> có thể báo lại nếu nóng lại
        evaluator.evaluate(cfg, true, 50, 39.5f, 20f, 9f, null)
        clock += 310_000L
        assertEquals(
            listOf(BatteryAlertType.OVERHEAT),
            evaluator.evaluate(cfg, true, 50, 42.3f, 20f, 9f, null)
        )
    }

    @Test
    fun `drop to 5V alert fires on VBUS drop from 9V to 5V`() {
        val evaluator = BatteryAlertEvaluator()
        val cfg = BatteryAlertConfig(alertsEnabled = true, alertVoltageDrop5v = true)

        assertTrue(evaluator.evaluate(cfg, true, 40, 34f, 22f, 9.0f, null).isEmpty())
        assertTrue(evaluator.evaluate(cfg, true, 40, 34f, 8f, 5.0f, null).isEmpty())
        assertTrue(evaluator.evaluate(cfg, true, 40, 34f, 8f, 5.0f, null).isEmpty())
        assertEquals(
            listOf(BatteryAlertType.DROPPED_TO_5V),
            evaluator.evaluate(cfg, true, 40, 34f, 8f, 5.0f, null)
        )
    }

    @Test
    fun `eta estimates realistic minutes to 80 and 100`() {
        // 5000mAh, đang 40%, dòng 2500mA -> tới 80% cần 2000mAh = 48 phút
        assertEquals(48, estimateChargeEtaMinutes(40, true, 2500f, 5000f, 80))
        // Tới 100%: 40%->80% (2000mAh) + 80%->100% * 1.18 (1180mAh) = 3180mAh -> ~76 phút
        val eta100 = estimateChargeEtaMinutes(40, true, 2500f, 5000f, 100)
        assertNotNull(eta100)
        assertTrue(eta100!! in 75..78)
        assertNull(estimateChargeEtaMinutes(85, true, 2500f, 5000f, 80))
        assertNull(estimateChargeEtaMinutes(40, false, 2500f, 5000f, 100))
    }

    @Test
    fun `rootless health estimator learns capacity from charge counter and cycle integration`() {
        var savedMah = 0f
        var savedCycles = 0
        val estimator = RootlessHealthEstimator { mah, cyc ->
            savedMah = mah
            savedCycles = cyc
        }

        // CHARGE_COUNTER = 2.400.000 µAh ở 50% -> ~4800 mAh
        estimator.recordSample(true, 50, 2000f, 2_400_000, 1000L)
        assertEquals(4800f, savedMah, 1f)
        assertEquals(1, savedCycles)
    }

    @Test
    fun `quick calibration detects microamp normal and milliamp inverted devices`() {
        val microAmpSamples = (1..10).map { i ->
            QuickCalSample(rawCurrent = 2_200_000, isCharging = true, chargeCounterMicroAh = null, timeMs = i * 1000L)
        }
        val res1 = evaluateQuickCalibration(microAmpSamples)
        assertTrue(res1.success)
        assertTrue(res1.isMicroAmp)
        assertFalse(res1.isSignInverted)
        assertEquals(1000f, res1.scale, 0.01f)
        assertEquals(1f, res1.sign, 0.01f)

        val invertedMaSamples = (1..10).map { i ->
            QuickCalSample(rawCurrent = -1800, isCharging = true, chargeCounterMicroAh = null, timeMs = i * 1000L)
        }
        val res2 = evaluateQuickCalibration(invertedMaSamples)
        assertTrue(res2.success)
        assertFalse(res2.isMicroAmp)
        assertTrue(res2.isSignInverted)
        assertEquals(1f, res2.scale, 0.01f)
        assertEquals(-1f, res2.sign, 0.01f)
    }
}
