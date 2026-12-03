package com.jasondam.batterypowermonitor.domain

import kotlin.math.abs
import kotlin.math.roundToInt

// ============================================================================
// v3.12 (PRO): Thuật toán thuần Kotlin (0 phụ thuộc Android, 100% unit-testable)
// 1. Đường cong theo % pin, So sánh A/B 2 phiên sạc & chấm điểm Charging Score
// 2. Đọc ngược file CSV sang LogSample (để vẽ đồ thị / so sánh cả phiên cũ)
// 3. Đánh giá chất lượng cáp USB-C (phát hiện thiếu E-Marker kẹt 3A & sụt áp IR)
// ============================================================================

data class LevelCurvePoint(
    val levelPct: Int,
    val avgPowerW: Float,
    val peakPowerW: Float,
    val avgVoltageV: Float,
    val avgCurrentA: Float,
    val maxTempC: Float,
    val firstTimestampMs: Long,
    val lastTimestampMs: Long,
)

enum class ComparisonWinner { A, B, TIE }

data class SessionSideMetrics(
    val sessionId: String,
    val label: String,
    val startPct: Int,
    val endPct: Int,
    val durationMinutes: Float,
    val avgPowerW: Float,
    val peakPowerW: Float,
    val maxTempC: Float,
    val chargingScore: Int,
)

data class SessionComparisonResult(
    val rangeStartPct: Int,
    val rangeEndPct: Int,
    val curveA: List<LevelCurvePoint>,
    val curveB: List<LevelCurvePoint>,
    val metricsA: SessionSideMetrics,
    val metricsB: SessionSideMetrics,
    val winner: ComparisonWinner,
)

/** Gom danh sách mẫu đo theo từng mốc % pin tăng dần. */
fun buildLevelCurve(samples: List<LogSample>): List<LevelCurvePoint> {
    if (samples.isEmpty()) return emptyList()
    return samples
        .groupBy { it.levelPct.coerceIn(0, 100) }
        .entries
        .sortedBy { it.key }
        .map { (pct, group) ->
            val powers = group.map { it.vbusPowerW ?: it.batPowerW }
            LevelCurvePoint(
                levelPct = pct,
                avgPowerW = powers.average().toFloat(),
                peakPowerW = powers.maxOrNull() ?: 0f,
                avgVoltageV = group.map { it.batVoltageV }.average().toFloat(),
                avgCurrentA = group.map { it.batCurrentA }.average().toFloat(),
                maxTempC = group.maxOf { it.tempC },
                firstTimestampMs = group.minOf { it.timestampMs },
                lastTimestampMs = group.maxOf { it.timestampMs },
            )
        }
}

/**
 * Chấm điểm Charging Score (0–100):
 * - Tốc độ & công suất trung bình (tối đa 50 điểm)
 * - Kiểm soát nhiệt độ (tối đa 30 điểm — mát <=36°C trọn 30đ, >42°C bị phạt mạnh)
 * - Công suất đỉnh & duy trì (tối đa 20 điểm)
 */
fun computeChargingScore(
    avgPowerW: Float,
    peakPowerW: Float,
    maxTempC: Float,
    pctPerMinute: Float = 0f,
): Int {
    // 1. Điểm tốc độ / công suất duy trì (0..50)
    val powerComponent = (avgPowerW / 45f * 35f).coerceIn(0f, 35f)
    val speedComponent = if (pctPerMinute > 0f) {
        (pctPerMinute / 2.0f * 15f).coerceIn(0f, 15f)
    } else {
        (avgPowerW / 45f * 15f).coerceIn(0f, 15f)
    }

    // 2. Điểm nhiệt độ (0..30)
    val thermalScore = when {
        maxTempC <= 36.0f -> 30f
        maxTempC <= 40.0f -> 30f - (maxTempC - 36.0f) * 2.5f   // 30 -> 20
        maxTempC <= 44.0f -> 20f - (maxTempC - 40.0f) * 3.5f   // 20 -> 6
        else -> (6f - (maxTempC - 44.0f) * 3.0f).coerceAtLeast(0f)
    }

    // 3. Điểm công suất đỉnh & độ ổn định avg/peak (0..20)
    val peakPoints = (peakPowerW / 60f * 10f).coerceIn(0f, 10f)
    val stabilityRatio = if (peakPowerW > 1f) (avgPowerW / peakPowerW).coerceIn(0f, 1f) else 0.5f
    val stabilityPoints = stabilityRatio * 10f

    return (powerComponent + speedComponent + thermalScore + peakPoints + stabilityPoints)
        .roundToInt()
        .coerceIn(0, 100)
}

/**
 * So sánh A/B 2 phiên sạc trong khoảng [preferredMinPct]..[preferredMaxPct] (mặc định 20%→80%).
 * Nếu 2 phiên không phủ đủ 20→80%, tự động dùng khoảng % giao nhau hoặc toàn bộ từng phiên.
 */
fun compareSessions(
    sessionA: ChargingSessionRecord,
    samplesA: List<LogSample>,
    sessionB: ChargingSessionRecord,
    samplesB: List<LogSample>,
    preferredMinPct: Int = 20,
    preferredMaxPct: Int = 80,
): SessionComparisonResult {
    val fullCurveA = buildLevelCurve(samplesA)
    val fullCurveB = buildLevelCurve(samplesB)

    val overlapMin = maxOf(
        preferredMinPct,
        fullCurveA.firstOrNull()?.levelPct ?: sessionA.startLevel,
        fullCurveB.firstOrNull()?.levelPct ?: sessionB.startLevel,
    )
    val overlapMax = minOf(
        preferredMaxPct,
        fullCurveA.lastOrNull()?.levelPct ?: sessionA.endLevel,
        fullCurveB.lastOrNull()?.levelPct ?: sessionB.endLevel,
    )

    val useOverlap = overlapMax > overlapMin
    val rangeStart = if (useOverlap) overlapMin else preferredMinPct
    val rangeEnd = if (useOverlap) overlapMax else preferredMaxPct

    val sliceA = if (useOverlap) {
        fullCurveA.filter { it.levelPct in rangeStart..rangeEnd }.ifEmpty { fullCurveA }
    } else fullCurveA
    val sliceB = if (useOverlap) {
        fullCurveB.filter { it.levelPct in rangeStart..rangeEnd }.ifEmpty { fullCurveB }
    } else fullCurveB

    val mA = summarizeSide(sessionA, sliceA)
    val mB = summarizeSide(sessionB, sliceB)

    val winner = when {
        mA.chargingScore - mB.chargingScore >= 2 -> ComparisonWinner.A
        mB.chargingScore - mA.chargingScore >= 2 -> ComparisonWinner.B
        mA.avgPowerW > mB.avgPowerW + 0.5f -> ComparisonWinner.A
        mB.avgPowerW > mA.avgPowerW + 0.5f -> ComparisonWinner.B
        else -> ComparisonWinner.TIE
    }

    return SessionComparisonResult(
        rangeStartPct = rangeStart,
        rangeEndPct = rangeEnd,
        curveA = sliceA,
        curveB = sliceB,
        metricsA = mA,
        metricsB = mB,
        winner = winner,
    )
}

private fun summarizeSide(
    rec: ChargingSessionRecord,
    curve: List<LevelCurvePoint>,
): SessionSideMetrics {
    if (curve.isEmpty()) {
        val span = (rec.endLevel - rec.startLevel).coerceAtLeast(0)
        val estMin = (rec.samplesCount / 60f).coerceAtLeast(0.1f)
        val pctPerMin = if (estMin > 0f) span / estMin else 0f
        val score = computeChargingScore(rec.avgBatPowerW, rec.peakBatPowerW, rec.maxTempC, pctPerMin)
        return SessionSideMetrics(
            sessionId = rec.sessionId,
            label = rec.referenceChargerName.ifBlank { rec.startTime },
            startPct = rec.startLevel,
            endPct = rec.endLevel,
            durationMinutes = estMin,
            avgPowerW = rec.avgBatPowerW,
            peakPowerW = rec.peakVbusPowerW ?: rec.peakBatPowerW,
            maxTempC = rec.maxTempC,
            chargingScore = score,
        )
    }
    val startPct = curve.first().levelPct
    val endPct = curve.last().levelPct
    val minTs = curve.minOf { it.firstTimestampMs }
    val maxTs = curve.maxOf { it.lastTimestampMs }
    val durMin = ((maxTs - minTs).coerceAtLeast(1000L)) / 60_000f
    val avgW = curve.map { it.avgPowerW }.average().toFloat()
    val peakW = curve.maxOf { it.peakPowerW }
    val maxTemp = curve.maxOf { it.maxTempC }
    val span = (endPct - startPct).coerceAtLeast(0)
    val pctPerMin = if (durMin > 0.05f && span > 0) span / durMin else 0f
    val score = computeChargingScore(avgW, peakW, maxTemp, pctPerMin)
    return SessionSideMetrics(
        sessionId = rec.sessionId,
        label = rec.referenceChargerName.ifBlank { rec.startTime },
        startPct = startPct,
        endPct = endPct,
        durationMinutes = durMin,
        avgPowerW = avgW,
        peakPowerW = peakW,
        maxTempC = maxTemp,
        chargingScore = score,
    )
}

// ============================================================================
// 2. PARSE FILE CSV CŨ SANG LogSample (HỖ TRỢ ĐỒ THỊ & SO SÁNH CHO PHIÊN CŨ)
// ============================================================================

/**
 * Đọc nội dung file ChargingLog_*.csv (14 cột) thành danh sách [LogSample].
 * Nếu phiên dài > 600 dòng thì tự lấy mẫu đều tối đa [maxPoints] điểm để mượt UI.
 */
fun parseCsvToLogSamples(csvContent: String, baseEpochMs: Long = 0L, maxPoints: Int = 500): List<LogSample> {
    val dataLines = csvContent.lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("Thoi_Gian") }
        .toList()
    if (dataLines.isEmpty()) return emptyList()

    val step = ((dataLines.size + maxPoints - 1) / maxPoints).coerceAtLeast(1)
    val result = ArrayList<LogSample>(minOf(dataLines.size, maxPoints + 2))

    var idx = 0
    while (idx < dataLines.size) {
        val cols = splitCsvLine(dataLines[idx])
        if (cols.size >= 12) {
            val vBat = cols[2].toFloatOrNull() ?: 0f
            val iBat = cols[3].toFloatOrNull() ?: 0f
            val pBat = cols[4].toFloatOrNull() ?: 0f
            val vBus = cols[6].toFloatOrNull()
            val iBus = cols[7].toFloatOrNull()
            val pVbus = cols[8].toFloatOrNull()
            val temp = cols[9].toFloatOrNull() ?: 0f
            val level = cols[10].toIntOrNull() ?: 0
            result.add(
                LogSample(
                    timestampMs = baseEpochMs + idx * 1000L,
                    timeFormatted = cols[0],
                    modeName = cols[1],
                    batVoltageV = vBat,
                    batCurrentA = iBat,
                    batPowerW = pBat,
                    vbusVoltageV = vBus,
                    ibusCurrentA = iBus,
                    vbusPowerW = pVbus,
                    tempC = temp,
                    levelPct = level,
                    protocolLabel = cols[11],
                )
            )
        }
        if (idx < dataLines.lastIndex && idx + step >= dataLines.size) {
            idx = dataLines.lastIndex // luôn giữ điểm cuối cùng của phiên
        } else {
            idx += step
        }
    }
    return result
}

private fun splitCsvLine(line: String): List<String> {
    val out = mutableListOf<String>()
    val cur = StringBuilder()
    var inQuotes = false
    var i = 0
    while (i < line.length) {
        val ch = line[i]
        when {
            ch == '"' -> {
                if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                    cur.append('"')
                    i++
                } else {
                    inQuotes = !inQuotes
                }
            }
            ch == ',' && !inQuotes -> {
                out.add(cur.toString().trim())
                cur.setLength(0)
            }
            else -> cur.append(ch)
        }
        i++
    }
    out.add(cur.toString().trim())
    return out
}

// ============================================================================
// 3. ĐÁNH GIÁ CHẤT LƯỢNG CÁP USB-C (E-MARKER 3A/5A & ĐỘ SỤT ÁP IR DROP)
// ============================================================================

enum class CableGrade { IDLE, A, B, C, F }

enum class CableFinding {
    NOT_CHARGING,
    EMARKER_5A_VERIFIED,
    EMARKER_MISSING_3A_CAP,
    ABNORMAL_VOLTAGE_DROP,
    MILD_VOLTAGE_DROP,
    GOOD_STANDARD_CABLE,
    ESTIMATED_FROM_PBAT,
}

data class CableQualityReport(
    val grade: CableGrade,
    val finding: CableFinding,
    val voltageDropV: Float? = null,
    val estimatedResistanceMilliohm: Int? = null,
    val negotiatedCapAmp: Float? = null,
    val chargerSupports5A: Boolean = false,
)

/**
 * Đánh giá chất lượng cáp USB-C cho cả 3 chế độ:
 * - ADB / Root: đối chiếu VBUS thực vs áp đàm phán PDO để đo sụt áp & nội trở,
 *   và kiểm tra giới hạn dòng IBUS/negotiatedIbus (3A vs 5A E-Marker).
 * - Phổ thông: suy luận từ công suất P_bat so với củ sạc tham chiếu (>60W).
 */
fun evaluateUsbCableQuality(
    telemetry: BatteryTelemetry,
    referenceCharger: ChargerSpecProfile,
): CableQualityReport {
    if (!telemetry.isCharging) {
        return CableQualityReport(
            grade = CableGrade.IDLE,
            finding = CableFinding.NOT_CHARGING,
        )
    }

    val sys = telemetry.sysfsReport
    val chargerSupports5A = referenceCharger.maxPowerW >= 65 ||
            referenceCharger.pdoProfiles.contains("5A", ignoreCase = true) ||
            referenceCharger.pdoProfiles.contains("4.5A", ignoreCase = true) ||
            referenceCharger.ppsOrAvsRange.contains("5A", ignoreCase = true) ||
            referenceCharger.ppsOrAvsRange.contains("6A", ignoreCase = true)

    val vbus = sys.vbusVoltageV
    val ibus = sys.ibusCurrentA
    val negV = sys.negotiatedVbusV
    val negI = sys.negotiatedIbusA
    val capAmp = negI ?: ibus

    // 1. Tính độ sụt áp VBUS khi có VBUS đo thực (không phải bản sao của negotiatedVbusV)
    var vDrop: Float? = null
    var estMilliohm: Int? = null
    if (vbus != null && vbus >= 3.5f) {
        val nominalV = when {
            negV != null && abs(negV - vbus) > 0.01f -> negV
            vbus in 3.8f..5.3f -> 5.0f
            vbus in 7.6f..9.3f -> 9.0f
            vbus in 10.5f..12.3f -> 12.0f
            vbus in 13.5f..15.3f -> 15.0f
            vbus in 18.0f..20.3f -> 20.0f
            else -> null
        }
        val activeAmp = (ibus?.takeIf { !sys.isIbusFromNegotiatedCap && it >= 0.4f })
            ?: telemetry.batCurrentAmp.takeIf { it >= 0.5f }
        if (nominalV != null && nominalV > vbus) {
            val drop = nominalV - vbus
            vDrop = drop
            if (activeAmp != null && activeAmp >= 0.5f) {
                estMilliohm = ((drop / activeAmp) * 1000f).roundToInt().coerceIn(10, 2000)
            }
        }
    }

    // 2. Phát hiện sụt áp nặng (cáp nội trở cao / tiếp xúc kém)
    if ((vDrop != null && vDrop >= 0.80f) || (vbus != null && vbus in 3.5f..4.50f)) {
        return CableQualityReport(
            grade = CableGrade.F,
            finding = CableFinding.ABNORMAL_VOLTAGE_DROP,
            voltageDropV = vDrop,
            estimatedResistanceMilliohm = estMilliohm,
            negotiatedCapAmp = capAmp,
            chargerSupports5A = chargerSupports5A,
        )
    }

    // 3. Phát hiện cáp 5A E-Marker hoạt động tốt
    if ((capAmp != null && capAmp >= 3.6f) || telemetry.effectiveBatPowerW >= 62f) {
        return CableQualityReport(
            grade = CableGrade.A,
            finding = CableFinding.EMARKER_5A_VERIFIED,
            voltageDropV = vDrop,
            estimatedResistanceMilliohm = estMilliohm,
            negotiatedCapAmp = capAmp,
            chargerSupports5A = chargerSupports5A,
        )
    }

    // 4. Phát hiện thiếu chip E-Marker (kẹt trần 3A dù củ sạc >= 65W / 5A, pin còn dưới 75%)
    val highVoltNegotiated = (negV ?: vbus ?: 0f) >= 13.5f
    if (chargerSupports5A && telemetry.levelPercent < 75 && capAmp != null && capAmp in 2.75f..3.15f && highVoltNegotiated) {
        return CableQualityReport(
            grade = CableGrade.C,
            finding = CableFinding.EMARKER_MISSING_3A_CAP,
            voltageDropV = vDrop,
            estimatedResistanceMilliohm = estMilliohm,
            negotiatedCapAmp = capAmp,
            chargerSupports5A = true,
        )
    }

    // 5. Sụt áp mức vừa (0.50V..0.79V)
    if (vDrop != null && vDrop >= 0.50f) {
        return CableQualityReport(
            grade = CableGrade.C,
            finding = CableFinding.MILD_VOLTAGE_DROP,
            voltageDropV = vDrop,
            estimatedResistanceMilliohm = estMilliohm,
            negotiatedCapAmp = capAmp,
            chargerSupports5A = chargerSupports5A,
        )
    }

    // 6. Chế độ Phổ thông (không có VBUS/IBUS)
    if (vbus == null && capAmp == null) {
        val grade = if (telemetry.effectiveBatPowerW >= 22f) CableGrade.A else CableGrade.B
        return CableQualityReport(
            grade = grade,
            finding = CableFinding.ESTIMATED_FROM_PBAT,
            chargerSupports5A = chargerSupports5A,
        )
    }

    return CableQualityReport(
        grade = if (vDrop != null && vDrop <= 0.30f) CableGrade.A else CableGrade.B,
        finding = CableFinding.GOOD_STANDARD_CABLE,
        voltageDropV = vDrop,
        estimatedResistanceMilliohm = estMilliohm,
        negotiatedCapAmp = capAmp,
        chargerSupports5A = chargerSupports5A,
    )
}
