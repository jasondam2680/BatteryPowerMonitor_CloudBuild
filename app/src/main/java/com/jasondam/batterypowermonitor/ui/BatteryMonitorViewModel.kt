package com.jasondam.batterypowermonitor.ui

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import com.jasondam.batterypowermonitor.domain.AppPrivilegeMode
import com.jasondam.batterypowermonitor.domain.BatteryTelemetry
import com.jasondam.batterypowermonitor.domain.ChargerSpecProfile
import com.jasondam.batterypowermonitor.domain.ChargingSessionRecord
import com.jasondam.batterypowermonitor.domain.LogSample
import com.jasondam.batterypowermonitor.engine.TelemetryRepository
import kotlinx.coroutines.flow.StateFlow

/**
 * ViewModel mỏng (v3.9, MVVM): UI chỉ nói chuyện với lớp này.
 * State lấy trực tiếp từ TelemetryRepository (StateFlow), action chuyển
 * xuống repo. Khởi tạo repo (Room + DataStore + migration) 1 lần ở đây;
 * ChargingMonitorService cũng gọi TelemetryRepository.init (idempotent)
 * để service chạy độc lập vẫn có repo.
 */
class BatteryMonitorViewModel(application: Application) : AndroidViewModel(application) {

    init {
        TelemetryRepository.init(application.applicationContext)
    }

    val privilegeMode: StateFlow<AppPrivilegeMode> = TelemetryRepository.privilegeMode
    val telemetry: StateFlow<BatteryTelemetry> = TelemetryRepository.telemetry
    val batPowerHistory: StateFlow<List<Float>> = TelemetryRepository.batPowerHistory
    val vbusPowerHistory: StateFlow<List<Float>> = TelemetryRepository.vbusPowerHistory
    val recentSamples: StateFlow<List<LogSample>> = TelemetryRepository.recentSamples
    val isRecording: StateFlow<Boolean> = TelemetryRepository.isRecording
    val isManualSession: StateFlow<Boolean> = TelemetryRepository.isManualSession
    val serviceRunning: StateFlow<Boolean> = TelemetryRepository.serviceRunning
    val autoRecordEnabled: StateFlow<Boolean> = TelemetryRepository.autoRecordEnabled
    val cellSeriesCount: StateFlow<Int> = TelemetryRepository.cellSeriesCount
    val cellSeriesManual: StateFlow<Boolean> = TelemetryRepository.cellSeriesManual
    val voltageCompensationFactor: StateFlow<Float> = TelemetryRepository.voltageCompensationFactor
    val compensationManual: StateFlow<Boolean> = TelemetryRepository.compensationManual
    val refreshIntervalMs: StateFlow<Long> = TelemetryRepository.refreshIntervalMs
    val referenceCharger: StateFlow<ChargerSpecProfile> = TelemetryRepository.referenceCharger
    val savedSessions: StateFlow<List<ChargingSessionRecord>> = TelemetryRepository.savedSessions
    val statusBanner: StateFlow<String> = TelemetryRepository.statusBanner

    fun toMa(rawCurrent: Int, isCharging: Boolean, chargeCounterMicroAh: Int?): Float =
        TelemetryRepository.toMa(rawCurrent, isCharging, chargeCounterMicroAh)

    fun autoDetectCells(vBatVolt: Float) = TelemetryRepository.autoDetectCells(vBatVolt)

    fun updateTelemetrySnapshot(context: Context, newSnap: BatteryTelemetry) =
        TelemetryRepository.updateTelemetrySnapshot(context, newSnap)

    fun setPrivilegeMode(mode: AppPrivilegeMode) = TelemetryRepository.setPrivilegeMode(mode)

    fun setCellSeriesCount(count: Int) = TelemetryRepository.setCellSeriesCount(count)

    fun setVoltageCompensationFactor(factor: Float) =
        TelemetryRepository.setVoltageCompensationFactor(factor)

    fun setRefreshInterval(ms: Long) = TelemetryRepository.setRefreshInterval(ms)

    fun setAutoRecord(enabled: Boolean) = TelemetryRepository.setAutoRecord(enabled)

    fun setReferenceCharger(charger: ChargerSpecProfile) =
        TelemetryRepository.setReferenceCharger(charger)

    fun startStreamingSession(
        context: Context,
        snap: BatteryTelemetry,
        protocolLabel: String,
        manual: Boolean = false
    ) = TelemetryRepository.startStreamingSession(context, snap, protocolLabel, manual)

    fun stopAndFinalizeSession(context: Context, finalLevel: Int) =
        TelemetryRepository.stopAndFinalizeSession(context, finalLevel)

    fun deleteAllSessionsAndCsvFiles(context: Context) =
        TelemetryRepository.deleteAllSessionsAndCsvFiles(context)
}
