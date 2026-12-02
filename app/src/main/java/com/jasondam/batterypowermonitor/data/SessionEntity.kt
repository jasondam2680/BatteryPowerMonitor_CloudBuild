package com.jasondam.batterypowermonitor.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Một phiên sạc đã lưu (v3.9: Room thay cho chuỗi JSON trong SharedPreferences).
 * Ánh xạ 1-1 với [com.jasondam.batterypowermonitor.domain.ChargingSessionRecord];
 * [startTimeMillis] suy ra từ sessionId "SES_<millis>" để sắp xếp mới-nhất-trước.
 */
@Entity(tableName = "sessions")
data class SessionEntity(
    @PrimaryKey val id: String,
    val startTimeMillis: Long,
    val startTime: String,
    val endTime: String,
    val startLevel: Int,
    val endLevel: Int,
    val peakBatPowerW: Float,
    val avgBatPowerW: Float,
    val peakVbusPowerW: Float?,
    val maxTempC: Float,
    val accumulatedMah: Float,
    val detectedProtocol: String,
    val referenceChargerName: String,
    val privilegeModeUsed: String,
    val samplesCount: Int,
    val csvFilePath: String
)

/**
 * Một mẫu đo trong phiên (tối đa 120 mẫu — đúng số mẫu UI chart giữ,
 * [com.jasondam.batterypowermonitor.engine.TelemetryRepository.MAX_UI_SAMPLES]).
 * Export đầy đủ từng giây vẫn nằm trong file CSV; Room chỉ giữ các mẫu
 * hiển thị để xem lại, không thay đổi hành vi streaming CSV của v3.8.
 */
@Entity(
    tableName = "samples",
    foreignKeys = [
        ForeignKey(
            entity = SessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("sessionId")]
)
data class SampleEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val sessionId: String,
    val timestampMs: Long,
    val timeFormatted: String,
    val modeName: String,
    val batVoltageV: Float,
    val batCurrentA: Float,
    val batPowerW: Float,
    val vbusVoltageV: Float?,
    val ibusCurrentA: Float?,
    val vbusPowerW: Float?,
    val tempC: Float,
    val levelPct: Int,
    val protocolLabel: String
)
