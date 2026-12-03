package com.jasondam.batterypowermonitor.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unit test cho v3.12 ProAnalytics: So sánh A/B, Charging Score, đọc CSV & Cáp USB-C. */
class ProAnalyticsTest {

    private val dummyCharger100W = ChargerSpecProfile(
        brand = "Anker",
        productName = "Anker Prime 100W",
        modelCode = "A2343",
        maxPowerW = 100,
        portsConfig = "2C1A",
        dimensionsWeight = "100g",
        primaryControllerIc = "IC1",
        protocolChipIc = "IC2",
        ganPowerFet = "GaN",
        supportedProtocols = listOf("USB PD 3.0", "PPS"),
        pdoProfiles = "5V/3A, 9V/3A, 15V/3A, 20V/5A",
        ppsOrAvsRange = "3.3-21V/5A",
        verificationStatus = "Teardown",
        sourceTitle = "ChargerLAB",
        sourceUrl = "https://example.com",
        accentColorHex = 0xFF0284C7,
    )

    @Test
    fun `compareSessions scores faster cooler charger higher over 20 to 80 range`() {
        val recA = ChargingSessionRecord(
            sessionId = "SES_1000",
            startTime = "10:00",
            endTime = "10:25",
            startLevel = 20,
            endLevel = 80,
            peakBatPowerW = 55f,
            avgBatPowerW = 44f,
            peakVbusPowerW = 58f,
            maxTempC = 37.5f,
            accumulatedMah = 3000f,
            detectedProtocol = "PPS",
            referenceChargerName = "Charger A 65W",
            privilegeModeUsed = "3. Root (Full)",
            samplesCount = 61,
            csvFilePath = "/tmp/a.csv",
        )
        val recB = recA.copy(
            sessionId = "SES_2000",
            referenceChargerName = "Charger B 20W",
            peakBatPowerW = 19f,
            avgBatPowerW = 17f,
            peakVbusPowerW = 20f,
            maxTempC = 43.0f,
        )

        val samplesA = (20..80).map { pct ->
            LogSample(
                timestampMs = (pct - 20) * 25_000L, // ~25 phút cho 60%
                timeFormatted = "10:00:00",
                modeName = "Root",
                batVoltageV = 8.2f,
                batCurrentA = 5.3f,
                batPowerW = 44f,
                vbusVoltageV = 9.0f,
                ibusCurrentA = 5.0f,
                vbusPowerW = 45f,
                tempC = 37.5f,
                levelPct = pct,
                protocolLabel = "PPS",
            )
        }
        val samplesB = (20..80).map { pct ->
            LogSample(
                timestampMs = (pct - 20) * 60_000L, // ~60 phút cho 60%
                timeFormatted = "11:00:00",
                modeName = "Root",
                batVoltageV = 8.0f,
                batCurrentA = 2.1f,
                batPowerW = 17f,
                vbusVoltageV = 9.0f,
                ibusCurrentA = 2.0f,
                vbusPowerW = 18f,
                tempC = 43.0f,
                levelPct = pct,
                protocolLabel = "PD",
            )
        }

        val cmp = compareSessions(recA, samplesA, recB, samplesB, 20, 80)
        assertEquals(20, cmp.rangeStartPct)
        assertEquals(80, cmp.rangeEndPct)
        assertEquals(ComparisonWinner.A, cmp.winner)
        assertTrue(cmp.metricsA.chargingScore > cmp.metricsB.chargingScore + 20)
    }

    @Test
    fun `cable evaluator detects missing E-Marker 3A cap on 100W charger`() {
        val snap = BatteryTelemetry(
            batCurrentMa = 4500f,
            batCurrentAmp = 4.5f,
            batVoltageVolt = 8.2f,
            effectiveBatPowerW = 36.9f,
            isCharging = true,
            levelPercent = 40,
            sysfsReport = SysfsProbeReport(
                activeMode = AppPrivilegeMode.ROOT_FULL,
                isPrivilegeGranted = true,
                vbusVoltageV = 19.6f,
                ibusCurrentA = 2.95f,
                negotiatedVbusV = 20.0f,
                negotiatedIbusA = 3.0f,
            )
        )
        val report = evaluateUsbCableQuality(snap, dummyCharger100W)
        assertEquals(CableFinding.EMARKER_MISSING_3A_CAP, report.finding)
        assertEquals(CableGrade.C, report.grade)
    }

    @Test
    fun `cable evaluator detects abnormal VBUS voltage drop`() {
        val snap = BatteryTelemetry(
            batCurrentMa = 2000f,
            batCurrentAmp = 2.0f,
            batVoltageVolt = 4.1f,
            effectiveBatPowerW = 8.2f,
            isCharging = true,
            levelPercent = 35,
            sysfsReport = SysfsProbeReport(
                activeMode = AppPrivilegeMode.ROOT_FULL,
                isPrivilegeGranted = true,
                vbusVoltageV = 4.10f,
                ibusCurrentA = 2.0f,
                negotiatedVbusV = 5.0f,
                negotiatedIbusA = 3.0f,
            )
        )
        val report = evaluateUsbCableQuality(snap, dummyCharger100W)
        assertEquals(CableFinding.ABNORMAL_VOLTAGE_DROP, report.finding)
        assertEquals(CableGrade.F, report.grade)
        assertNotNull(report.voltageDropV)
        assertTrue(report.voltageDropV!! >= 0.85f)
    }

    @Test
    fun `cable evaluator recognizes 5A E-Marker cable as Grade A`() {
        val snap = BatteryTelemetry(
            batCurrentMa = 8000f,
            batCurrentAmp = 8.0f,
            batVoltageVolt = 8.3f,
            effectiveBatPowerW = 66.4f,
            isCharging = true,
            levelPercent = 30,
            sysfsReport = SysfsProbeReport(
                activeMode = AppPrivilegeMode.ROOT_FULL,
                isPrivilegeGranted = true,
                vbusVoltageV = 19.8f,
                ibusCurrentA = 4.5f,
                negotiatedVbusV = 20.0f,
                negotiatedIbusA = 5.0f,
            )
        )
        val report = evaluateUsbCableQuality(snap, dummyCharger100W)
        assertEquals(CableFinding.EMARKER_5A_VERIFIED, report.finding)
        assertEquals(CableGrade.A, report.grade)
    }

    @Test
    fun `parseCsvToLogSamples parses escaped CSV rows accurately`() {
        val csv = """
            Thoi_Gian,Che_Do,V_Bat(V),I_Bat(A),P_Bat_Est(W),So_Cell,V_Bus(V),I_Bus(A),P_Vbus(W),Nhiet_Do(C),Pin(%),Chuan_Sac,Ap_Dam_Phan(V),Dong_Dam_Phan(A)
            12:00:01,"3. Root (Full)",8.250,3.200,26.40,2S,8.850,3.100,27.44,36.5,45,"USB PD, PPS",9.00,3.00
            12:00:02,"3. Root (Full)",8.260,3.210,26.51,2S,N/A,N/A,N/A,36.6,46,"USB PD",N/A,N/A
        """.trimIndent()

        val parsed = parseCsvToLogSamples(csv, baseEpochMs = 10_000L)
        assertEquals(2, parsed.size)
        assertEquals(45, parsed[0].levelPct)
        assertEquals(27.44f, parsed[0].vbusPowerW!!, 0.01f)
        assertEquals("USB PD, PPS", parsed[0].protocolLabel)
        assertEquals(null, parsed[1].vbusPowerW)
        assertEquals(46, parsed[1].levelPct)
    }
}
