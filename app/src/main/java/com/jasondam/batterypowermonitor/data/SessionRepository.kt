package com.jasondam.batterypowermonitor.data

import android.content.Context
import android.util.Log
import com.jasondam.batterypowermonitor.domain.ChargingSessionRecord
import com.jasondam.batterypowermonitor.domain.LogSample
import org.json.JSONArray
import org.json.JSONObject

/**
 * Lưu/truy vấn lịch sử phiên sạc qua Room.
 *
 * Migration 1 lần (v3.8 → v3.9): lần đầu [loadSessions] chạy, nếu
 * SharedPreferences còn key JSON cũ ("saved_sessions_v3_json") thì đọc toàn
 * bộ phiên cũ chèn vào Room (REPLACE, giữ thứ tự mới-nhất-trước, tối đa 50),
 * rồi xóa key đó. Lần sau key đã mất nên migration không chạy lại.
 * JSON hỏng → ghi log, xóa key, trả danh sách rỗng (không thử lại mãi).
 * Lỗi chèn Room → giữ key để lần mở app sau thử lại.
 */
class SessionRepository(
    private val dao: SessionDao,
    context: Context
) {
    companion object {
        private const val TAG = "SessionRepository"
        const val LEGACY_PREFS_NAME = "battery_monitor_v3_prefs"
        const val LEGACY_KEY_SESSIONS = "saved_sessions_v3_json"
        const val MAX_SESSIONS = 50
    }

    private val prefs = context.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)

    suspend fun loadSessions(): List<ChargingSessionRecord> {
        migrateLegacyJsonIfNeeded()
        return dao.getSessionsNewestFirst(MAX_SESSIONS).map { it.toRecord() }
    }

    suspend fun saveSession(record: ChargingSessionRecord, samples: List<LogSample>) {
        dao.insertSession(record.toEntity())
        if (samples.isNotEmpty()) {
            dao.insertSamples(samples.map { it.toEntity(record.sessionId) })
        }
    }

    suspend fun deleteSession(sessionId: String) {
        dao.deleteSession(sessionId)
        dao.deleteSamples(sessionId)
    }

    suspend fun deleteAllSessions() {
        dao.deleteAllSessions()
        dao.deleteAllSamples()
    }

    suspend fun getSamples(sessionId: String): List<LogSample> =
        dao.getSamples(sessionId).map { it.toSample() }

    private suspend fun migrateLegacyJsonIfNeeded() {
        val raw = prefs.getString(LEGACY_KEY_SESSIONS, null) ?: return
        val records = runCatching { parseLegacyJson(raw) }.getOrElse {
            Log.w(TAG, "Legacy sessions JSON hỏng, bỏ qua: ${it.message}")
            prefs.edit().remove(LEGACY_KEY_SESSIONS).apply()
            return
        }
        runCatching {
            records.forEach { dao.insertSession(it.toEntity()) }
        }.onFailure {
            Log.w(TAG, "Chèn phiên cũ vào Room lỗi, thử lại lần sau: ${it.message}")
            return
        }
        prefs.edit().remove(LEGACY_KEY_SESSIONS).apply()
        Log.i(TAG, "Đã migrate ${records.size} phiên cũ từ JSON sang Room")
    }

    /** Parse đúng định dạng JSON mà v3.8 ghi (saveSessionMetadataToPrefs). */
    fun parseLegacyJson(raw: String): List<ChargingSessionRecord> {
        val list = mutableListOf<ChargingSessionRecord>()
        val arr = JSONArray(raw)
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val pvbus = o.optDouble("peakVbusPowerW", -1.0)
            list.add(
                ChargingSessionRecord(
                    sessionId = o.optString("sessionId"),
                    startTime = o.optString("startTime"),
                    endTime = o.optString("endTime"),
                    startLevel = o.optInt("startLevel"),
                    endLevel = o.optInt("endLevel"),
                    peakBatPowerW = o.optDouble("peakBatPowerW", 0.0).toFloat(),
                    avgBatPowerW = o.optDouble("avgBatPowerW", 0.0).toFloat(),
                    peakVbusPowerW = if (pvbus > 0) pvbus.toFloat() else null,
                    maxTempC = o.optDouble("maxTempC", 0.0).toFloat(),
                    accumulatedMah = o.optDouble("accumulatedMah", 0.0).toFloat(),
                    detectedProtocol = o.optString("detectedProtocol"),
                    referenceChargerName = o.optString("referenceChargerName"),
                    privilegeModeUsed = o.optString("privilegeModeUsed", "1. Phổ thông"),
                    samplesCount = o.optInt("samplesCount"),
                    csvFilePath = o.optString("csvFilePath")
                )
            )
        }
        return list
    }

    private fun ChargingSessionRecord.toEntity(): SessionEntity = SessionEntity(
        id = sessionId,
        startTimeMillis = sessionId.removePrefix("SES_").toLongOrNull() ?: 0L,
        startTime = startTime,
        endTime = endTime,
        startLevel = startLevel,
        endLevel = endLevel,
        peakBatPowerW = peakBatPowerW,
        avgBatPowerW = avgBatPowerW,
        peakVbusPowerW = peakVbusPowerW,
        maxTempC = maxTempC,
        accumulatedMah = accumulatedMah,
        detectedProtocol = detectedProtocol,
        referenceChargerName = referenceChargerName,
        privilegeModeUsed = privilegeModeUsed,
        samplesCount = samplesCount,
        csvFilePath = csvFilePath
    )

    private fun SessionEntity.toRecord(): ChargingSessionRecord = ChargingSessionRecord(
        sessionId = id,
        startTime = startTime,
        endTime = endTime,
        startLevel = startLevel,
        endLevel = endLevel,
        peakBatPowerW = peakBatPowerW,
        avgBatPowerW = avgBatPowerW,
        peakVbusPowerW = peakVbusPowerW,
        maxTempC = maxTempC,
        accumulatedMah = accumulatedMah,
        detectedProtocol = detectedProtocol,
        referenceChargerName = referenceChargerName,
        privilegeModeUsed = privilegeModeUsed,
        samplesCount = samplesCount,
        csvFilePath = csvFilePath
    )

    private fun LogSample.toEntity(sessionId: String): SampleEntity = SampleEntity(
        sessionId = sessionId,
        timestampMs = timestampMs,
        timeFormatted = timeFormatted,
        modeName = modeName,
        batVoltageV = batVoltageV,
        batCurrentA = batCurrentA,
        batPowerW = batPowerW,
        vbusVoltageV = vbusVoltageV,
        ibusCurrentA = ibusCurrentA,
        vbusPowerW = vbusPowerW,
        tempC = tempC,
        levelPct = levelPct,
        protocolLabel = protocolLabel
    )

    private fun SampleEntity.toSample(): LogSample = LogSample(
        timestampMs = timestampMs,
        timeFormatted = timeFormatted,
        modeName = modeName,
        batVoltageV = batVoltageV,
        batCurrentA = batCurrentA,
        batPowerW = batPowerW,
        vbusVoltageV = vbusVoltageV,
        ibusCurrentA = ibusCurrentA,
        vbusPowerW = vbusPowerW,
        tempC = tempC,
        levelPct = levelPct,
        protocolLabel = protocolLabel
    )
}
