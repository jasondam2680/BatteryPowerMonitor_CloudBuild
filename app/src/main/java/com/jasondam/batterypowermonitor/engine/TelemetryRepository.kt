package com.jasondam.batterypowermonitor.engine

import android.content.Context
import android.content.Intent
import android.os.Build
import com.jasondam.batterypowermonitor.data.AppDatabase
import com.jasondam.batterypowermonitor.data.ChargerCatalogRepository
import com.jasondam.batterypowermonitor.data.SessionRepository
import com.jasondam.batterypowermonitor.data.SettingsStore
import com.jasondam.batterypowermonitor.domain.*
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

// ============================================================================
// 5. SINGLETON REPOSITORY (GIỮ TRẠNG THÁI QUA XOAY MÀN HÌNH + STREAMING CSV)
// ============================================================================
// v3.9: lịch sử phiên sang Room (SessionRepository), cài đặt sang DataStore
// (SettingsStore). SharedPreferences cũ chỉ còn là nguồn migration 1 lần.
// Lưu ý: DataStore/Room đọc bất đồng bộ — UI nhận giá trị mặc định trước,
// rồi cập nhật khi dữ liệu bền về (khác v3.8 đọc sync trong onCreate).

object TelemetryRepository {
    const val MAX_UI_SAMPLES = 120

    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private lateinit var sessionRepository: SessionRepository
    private lateinit var settingsStore: SettingsStore
    private var initialized = false

    // v3.8 — Hiệu chuẩn đơn vị & dấu dòng theo thiết bị (sửa lỗi ngưỡng 50.000):
    // AOSP quy định CURRENT_NOW là µA, dương khi sạc — nhưng một số máy trả mA
    // hoặc đảo dấu. Học 1 lần theo máy bằng CHARGE_COUNTER, nhớ vào DataStore.
    // v3.9: logic thuần túy nằm ở domain/CurrentUnitCalibrator.kt.
    private val calibrator = CurrentUnitCalibrator(
        onCalibrated = { scale, sign ->
            repoScope.launch {
                if (::settingsStore.isInitialized) {
                    settingsStore.setCurrentCalibration(scale, sign, true)
                }
            }
        }
    )

    /** Khởi tạo 1 lần (idempotent): Room + DataStore + migration cũ → mới. */
    fun init(context: Context) {
        if (initialized) return
        initialized = true
        val appContext = context.applicationContext
        sessionRepository = SessionRepository(AppDatabase.getInstance(appContext).sessionDao(), appContext)
        settingsStore = SettingsStore(appContext)
        repoScope.launch {
            // Migration lỗi không được chặn 2 việc còn lại (load lịch sử +
            // theo dõi cài đặt) — mỗi bước tự chịu lỗi của mình.
            runCatching { settingsStore.migrateFromSharedPreferences() }
            runCatching { _savedSessions.value = sessionRepository.loadSessions() }
            settingsStore.settingsFlow.collect { snap -> applySettingsSnapshot(snap) }
        }
    }

    private fun applySettingsSnapshot(snap: SettingsStore.SettingsSnapshot) {
        _privilegeMode.value = snap.privilegeMode
        _autoRecordEnabled.value = snap.autoRecordEnabled
        _refreshIntervalMs.value = snap.refreshIntervalMs
        _referenceCharger.value = ChargerCatalogRepository.chargers
            .firstOrNull { it.modelCode == snap.referenceChargerModelCode }
            ?: ChargerCatalogRepository.chargers[8]
        _cellSeriesCount.value = snap.cellSeriesCount
        _cellSeriesManual.value = snap.cellSeriesManual
        _voltageCompensationFactor.value = snap.voltageCompensationFactor
        _compensationManual.value = snap.compensationManual
        if (_cellSeriesCount.value == 1) {
            _voltageCompensationFactor.value = 1f
            _compensationManual.value = false
        }
        calibrator.restore(snap.currentScale, snap.currentSign, snap.currentCalibrated)
    }

    private val _privilegeMode = MutableStateFlow(AppPrivilegeMode.NORMAL_USER)
    val privilegeMode: StateFlow<AppPrivilegeMode> = _privilegeMode.asStateFlow()

    private val _telemetry = MutableStateFlow(BatteryTelemetry())
    val telemetry: StateFlow<BatteryTelemetry> = _telemetry.asStateFlow()

    // v3.8: tách 2 đường — P_bat (đo từ pin) và P_vbus (đo từ cổng sạc). Trước đây
    // trộn thành 1 đường (vbus ?: bat) nên đồ thị nhảy bậc khó hiểu khi VBUS rớt.
    private val _batPowerHistory = MutableStateFlow<List<Float>>(emptyList())
    val batPowerHistory: StateFlow<List<Float>> = _batPowerHistory.asStateFlow()

    private val _vbusPowerHistory = MutableStateFlow<List<Float>>(emptyList())
    val vbusPowerHistory: StateFlow<List<Float>> = _vbusPowerHistory.asStateFlow()

    private val _recentSamples = MutableStateFlow<List<LogSample>>(emptyList())
    val recentSamples: StateFlow<List<LogSample>> = _recentSamples.asStateFlow()

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    // v3.8: true khi ChargingMonitorService đang chạy — FGS chỉ chạy khi sạc/ghi.
    private val _serviceRunning = MutableStateFlow(false)
    val serviceRunning: StateFlow<Boolean> = _serviceRunning.asStateFlow()

    fun setServiceRunning(running: Boolean) {
        _serviceRunning.value = running
    }

    // v3.8: khởi động FGS ngay trước khi mở phiên ghi (cả auto lẫn ghi tay).
    // Không còn tự chạy khi mở app như v3.7.
    fun ensureMonitoringServiceRunning(context: Context) {
        val serviceIntent = Intent(context, ChargingMonitorService::class.java)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(serviceIntent)
            } else {
                context.startService(serviceIntent)
            }
        }
    }

    // v3.8: true khi phiên ghi do người dùng bấm tay (kể cả lúc xả) — phiên này
    // KHÔNG bị auto-stop khi rút sạc; chỉ dừng khi người dùng bấm dừng.
    private val _isManualSession = MutableStateFlow(false)
    val isManualSession: StateFlow<Boolean> = _isManualSession.asStateFlow()

    // v3.8: khóa đồng bộ cho mọi thao tác đổi state phiên ghi (gọi từ cả UI
    // thread và service loop Dispatchers.IO) — sửa lỗi race của v3.7.
    private val sessionLock = Any()

    private val _autoRecordEnabled = MutableStateFlow(true)
    val autoRecordEnabled: StateFlow<Boolean> = _autoRecordEnabled.asStateFlow()

    private val _cellSeriesCount = MutableStateFlow(1)
    val cellSeriesCount: StateFlow<Int> = _cellSeriesCount.asStateFlow()

    // v3.7: true khi người dùng đã chạm tay chọn 1S/2S trong phiên này —
    // lúc đó auto-detect không ghi đè lựa chọn của họ nữa.
    private val _cellSeriesManual = MutableStateFlow(false)
    val cellSeriesManual: StateFlow<Boolean> = _cellSeriesManual.asStateFlow()

    // v3.8: Hệ số bù điện áp — TÁCH KHỎI số cell (sửa lỗi nhân đôi 2S của v3.7).
    // V_bat đọc từ EXTRA_VOLTAGE thường ĐÃ LÀ tổng áp (pin 2S ~7,4–8,8V) nên
    // factor mặc định = 1. Chỉ = 2 khi người dùng bật tay cho máy 2S báo áp 1 cell.
    private val _voltageCompensationFactor = MutableStateFlow(1f)
    val voltageCompensationFactor: StateFlow<Float> = _voltageCompensationFactor.asStateFlow()

    private val _compensationManual = MutableStateFlow(false)
    val compensationManual: StateFlow<Boolean> = _compensationManual.asStateFlow()

    private val _refreshIntervalMs = MutableStateFlow(1000L)
    val refreshIntervalMs: StateFlow<Long> = _refreshIntervalMs.asStateFlow()

    private val _referenceCharger = MutableStateFlow(ChargerCatalogRepository.chargers[8])
    val referenceCharger: StateFlow<ChargerSpecProfile> = _referenceCharger.asStateFlow()

    private val _savedSessions = MutableStateFlow<List<ChargingSessionRecord>>(emptyList())
    val savedSessions: StateFlow<List<ChargingSessionRecord>> = _savedSessions.asStateFlow()

    private val _statusBanner = MutableStateFlow("")
    val statusBanner: StateFlow<String> = _statusBanner.asStateFlow()

    private var activeCsvFile: File? = null
    private var activeCsvWriter: BufferedWriter? = null
    private var activeSessionRecord: ChargingSessionRecord? = null
    private var powerSumW: Double = 0.0
    private var lastSampleTimestampMs: Long = 0L

    // v3.9: Đổi dòng thô (CURRENT_NOW) sang mA có dấu (dương = đang sạc).
    // Trước khi hiệu chuẩn xong thì theo hợp đồng AOSP (µA, dương khi sạc).
    // Không còn tham số context — kết quả hiệu chuẩn lưu qua SettingsStore.
    fun toMa(
        rawCurrent: Int,
        isCharging: Boolean,
        chargeCounterMicroAh: Int?
    ): Float = calibrator.toMa(rawCurrent, isCharging, chargeCounterMicroAh)

    fun setPrivilegeMode(mode: AppPrivilegeMode) {
        _privilegeMode.value = mode
        repoScope.launch {
            if (::settingsStore.isInitialized) settingsStore.setPrivilegeMode(mode)
        }
        if (mode == AppPrivilegeMode.ADB_SHIZUKU) {
            PrivilegedTelemetryEngine.requestShizukuPermission()
        }
    }

    fun setCellSeriesCount(count: Int) {
        _cellSeriesManual.value = true
        _cellSeriesCount.value = count.coerceIn(1, 2)
        if (_cellSeriesCount.value == 1) {
            _voltageCompensationFactor.value = 1f
            _compensationManual.value = false
        }
        persistCellSettings()
    }

    // v3.8: Bật/tắt bù áp ×2 cho máy 2S báo áp 1 cell. Chỉ có ý nghĩa khi cells == 2.
    fun setVoltageCompensationFactor(factor: Float) {
        _voltageCompensationFactor.value = if (factor == 2f) 2f else 1f
        _compensationManual.value = true
        persistCellSettings()
    }

    private fun persistCellSettings() {
        repoScope.launch {
            if (::settingsStore.isInitialized) {
                settingsStore.setCellSettings(
                    _cellSeriesCount.value,
                    _cellSeriesManual.value,
                    _voltageCompensationFactor.value,
                    _compensationManual.value
                )
            }
        }
    }

    // v3.7: Tự nhận diện số cell theo V_bat (điện áp 1 cell Li-ion 3,0–4,4V;
    // pin 2S báo tổng ~7,4–8,8V qua EXTRA_VOLTAGE). Bằng chứng 10/11:
    // (2a) Plus đọc V_bat 3,70–4,10V nhưng app đang để 2S nên P_bat bị
    // nhân đôi (21,6W ghi vs ~10,8W thật). Chỉ chạy khi chưa chọn tay.
    // v3.8: V_bat đã là tổng áp nên KHÔNG nhân thêm — factor luôn = 1 ở chế độ
    // tự động; chỉ người dùng bật tay mới được ×2 (máy 2S báo áp 1 cell).
    // v3.9: luật nhận diện thuần túy ở domain/PowerFormulas.kt.
    fun autoDetectCells(vBatVolt: Float) {
        val detected = detectCellSeries(
            vBatVolt,
            _cellSeriesManual.value,
            _cellSeriesCount.value,
            _cellSeriesCount.value
        )
        if (_cellSeriesCount.value != detected) {
            _cellSeriesCount.value = detected
            _voltageCompensationFactor.value = 1f
            _compensationManual.value = false
        }
    }

    fun setRefreshInterval(ms: Long) {
        _refreshIntervalMs.value = ms
        repoScope.launch {
            if (::settingsStore.isInitialized) settingsStore.setRefreshInterval(ms)
        }
    }

    fun setAutoRecord(enabled: Boolean) {
        _autoRecordEnabled.value = enabled
        repoScope.launch {
            if (::settingsStore.isInitialized) settingsStore.setAutoRecord(enabled)
        }
    }

    fun setReferenceCharger(charger: ChargerSpecProfile) {
        _referenceCharger.value = charger
        repoScope.launch {
            if (::settingsStore.isInitialized) settingsStore.setReferenceChargerModelCode(charger.modelCode)
        }
    }

    fun updateTelemetrySnapshot(context: Context, newSnap: BatteryTelemetry) {
        _telemetry.value = newSnap

        // v3.8: 2 series riêng — P_bat luôn có, P_vbus chỉ thêm điểm khi đo được.
        _batPowerHistory.value = (_batPowerHistory.value + newSnap.effectiveBatPowerW).takeLast(60)
        newSnap.vbusInputPowerW?.let {
            _vbusPowerHistory.value = (_vbusPowerHistory.value + it).takeLast(60)
        }

        val proto = analyzeChargingProtocol(newSnap)

        if (newSnap.isCharging && _autoRecordEnabled.value && !_isRecording.value) {
            startStreamingSession(context, newSnap, proto.primaryStandard)
        } else if (!newSnap.isCharging && _isRecording.value && !_isManualSession.value) {
            // v3.8: chỉ auto-stop phiên TỰ ĐỘNG; phiên ghi tay (kể cả đo xả) thì giữ.
            stopAndFinalizeSession(context, newSnap.levelPercent)
        }

        if (_isRecording.value && (newSnap.isCharging || _isManualSession.value)) {
            appendSampleToCsv(newSnap, proto.primaryStandard)
        }
    }

    fun startStreamingSession(
        context: Context,
        snap: BatteryTelemetry,
        protocolLabel: String,
        manual: Boolean = false
    ) {
        synchronized(sessionLock) {
            if (_isRecording.value) return
            // v3.8: FGS chỉ chạy khi đang ghi — mở service trước khi mở phiên.
            ensureMonitoringServiceRunning(context)
            val sdfFile = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault())
            val sdfHuman = SimpleDateFormat("dd/MM HH:mm:ss", Locale.getDefault())
            val now = Date()

            val dir = context.getExternalFilesDir(null) ?: context.filesDir
            val csvFile = File(dir, "ChargingLog_${sdfFile.format(now)}.csv")

            // v3.8: giữ 1 BufferedWriter mở suốt phiên (flush mỗi 10 mẫu, đóng
            // khi finalize) thay vì mở/đóng FileOutputStream cho từng mẫu.
            val writer = runCatching {
                FileOutputStream(csvFile, false).bufferedWriter().apply {
                    write("Thoi_Gian,Che_Do,V_Bat(V),I_Bat(A),P_Bat_Est(W),So_Cell,V_Bus(V),I_Bus(A),P_Vbus(W),Nhiet_Do(C),Pin(%),Chuan_Sac,Ap_Dam_Phan(V),Dong_Dam_Phan(A)\n")
                    flush()
                }
            }.getOrNull()

            activeCsvFile = csvFile
            activeCsvWriter = writer
            _isManualSession.value = manual
            powerSumW = 0.0
            lastSampleTimestampMs = System.currentTimeMillis()
            _recentSamples.value = emptyList()

            activeSessionRecord = ChargingSessionRecord(
                sessionId = "SES_${System.currentTimeMillis()}",
                startTime = sdfHuman.format(now),
                endTime = "Đang sạc...",
                startLevel = snap.levelPercent,
                endLevel = snap.levelPercent,
                peakBatPowerW = snap.effectiveBatPowerW,
                avgBatPowerW = snap.effectiveBatPowerW,
                peakVbusPowerW = snap.vbusInputPowerW,
                maxTempC = snap.temperatureC,
                accumulatedMah = 0f,
                detectedProtocol = protocolLabel,
                referenceChargerName = "${_referenceCharger.value.brand} ${_referenceCharger.value.modelCode}",
                privilegeModeUsed = _privilegeMode.value.shortTitle,
                samplesCount = 0,
                csvFilePath = csvFile.absolutePath
            )

            _isRecording.value = true
            _statusBanner.value = "Đang ghi trực tiếp (Streaming) vào: ${csvFile.name}"
        }
    }

    private fun appendSampleToCsv(snap: BatteryTelemetry, protocolLabel: String) {
        synchronized(sessionLock) {
            val writer = activeCsvWriter ?: return
            val rec = activeSessionRecord ?: return
            val nowMs = System.currentTimeMillis()
            val sdfTime = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
            val timeStr = sdfTime.format(Date(nowMs))

            val deltaHours = if (lastSampleTimestampMs > 0L) (nowMs - lastSampleTimestampMs) / 3_600_000f else 0f
            lastSampleTimestampMs = nowMs

            rec.samplesCount += 1
            rec.endLevel = snap.levelPercent
            rec.accumulatedMah += snap.batCurrentMa * deltaHours
            powerSumW += snap.effectiveBatPowerW
            rec.avgBatPowerW = (powerSumW / rec.samplesCount).toFloat()
            rec.privilegeModeUsed = _privilegeMode.value.shortTitle

            if (snap.effectiveBatPowerW > rec.peakBatPowerW) rec.peakBatPowerW = snap.effectiveBatPowerW
            if (snap.vbusInputPowerW != null) {
                val curPeakVbus = rec.peakVbusPowerW ?: 0f
                if (snap.vbusInputPowerW > curPeakVbus) rec.peakVbusPowerW = snap.vbusInputPowerW
            }
            if (snap.temperatureC > rec.maxTempC) rec.maxTempC = snap.temperatureC
            rec.detectedProtocol = protocolLabel

            val vbusStr = snap.sysfsReport.vbusVoltageV?.let { String.format(Locale.US, "%.3f", it) } ?: "N/A"
            val ibusStr = snap.sysfsReport.ibusCurrentA?.let { String.format(Locale.US, "%.3f", it) } ?: "N/A"
            val pvbusStr = snap.vbusInputPowerW?.let { String.format(Locale.US, "%.2f", it) } ?: "N/A"
            // v3.7: áp/dòng đàm phán (dumpsys Max charging) — để biết củ sạc đàm phán 5V hay 9V.
            val negVbusStr = snap.sysfsReport.negotiatedVbusV?.let { String.format(Locale.US, "%.2f", it) } ?: "N/A"
            val negIbusStr = snap.sysfsReport.negotiatedIbusA?.let { String.format(Locale.US, "%.2f", it) } ?: "N/A"
            val modeTag = snap.sysfsReport.activeMode.shortTitle

            runCatching {
                writer.write(
                    "$timeStr,${csvEsc(modeTag)},${String.format(Locale.US, "%.3f", snap.batVoltageVolt)}," +
                            "${String.format(Locale.US, "%.3f", snap.batCurrentAmp)}," +
                            "${String.format(Locale.US, "%.2f", snap.effectiveBatPowerW)}," +
                            "${snap.cellSeriesCount}S,$vbusStr,$ibusStr,$pvbusStr," +
                            "${String.format(Locale.US, "%.1f", snap.temperatureC)}," +
                            "${snap.levelPercent},${csvEsc(protocolLabel)},$negVbusStr,$negIbusStr\n"
                )
                if (rec.samplesCount % 10 == 0) writer.flush()
            }

            val sampleObj = LogSample(
                timestampMs = nowMs,
                timeFormatted = timeStr,
                modeName = modeTag,
                batVoltageV = snap.batVoltageVolt,
                batCurrentA = snap.batCurrentAmp,
                batPowerW = snap.effectiveBatPowerW,
                vbusVoltageV = snap.sysfsReport.vbusVoltageV,
                ibusCurrentA = snap.sysfsReport.ibusCurrentA,
                vbusPowerW = snap.vbusInputPowerW,
                tempC = snap.temperatureC,
                levelPct = snap.levelPercent,
                protocolLabel = protocolLabel
            )
            _recentSamples.value = (_recentSamples.value + sampleObj).takeLast(MAX_UI_SAMPLES)
        }
    }

    fun stopAndFinalizeSession(context: Context, finalLevel: Int) {
        val rec: ChargingSessionRecord?
        val samplesSnapshot: List<LogSample>
        synchronized(sessionLock) {
            rec = activeSessionRecord
            samplesSnapshot = _recentSamples.value
            _isRecording.value = false
            _isManualSession.value = false
            runCatching {
                activeCsvWriter?.flush()
                activeCsvWriter?.close()
            }
            activeCsvWriter = null
            activeCsvFile = null
            activeSessionRecord = null
        }

        if (rec == null || rec.samplesCount == 0) return

        val sdfHuman = SimpleDateFormat("dd/MM HH:mm:ss", Locale.getDefault())
        rec.endTime = sdfHuman.format(Date())
        rec.endLevel = finalLevel
        rec.referenceChargerName = "${_referenceCharger.value.brand} ${_referenceCharger.value.modelCode}"

        // v3.9: lưu phiên + mẫu vào Room (bất đồng bộ), rồi tải lại danh sách.
        repoScope.launch {
            if (::sessionRepository.isInitialized) {
                sessionRepository.saveSession(rec, samplesSnapshot)
                _savedSessions.value = sessionRepository.loadSessions()
            }
        }
        _statusBanner.value = "Đã lưu hoàn tất phiên sạc (${rec.samplesCount} mẫu) vào: ${File(rec.csvFilePath).name}"
    }

    fun deleteAllSessionsAndCsvFiles(context: Context) {
        // v3.8: đóng writer trước khi xóa file để khỏi leak handle / xóa trượt.
        synchronized(sessionLock) {
            runCatching {
                activeCsvWriter?.flush()
                activeCsvWriter?.close()
            }
            activeCsvWriter = null
            activeCsvFile = null
            activeSessionRecord = null
            _isRecording.value = false
            _isManualSession.value = false
        }
        val currentList = _savedSessions.value
        var deletedFilesCount = 0
        currentList.forEach { ses ->
            runCatching {
                val f = File(ses.csvFilePath)
                if (f.exists() && f.delete()) deletedFilesCount++
            }
        }
        runCatching {
            val dir = context.getExternalFilesDir(null) ?: context.filesDir
            dir.listFiles()?.forEach { file ->
                if (file.name.startsWith("ChargingLog_") && file.name.endsWith(".csv")) {
                    if (file.delete()) deletedFilesCount++
                }
            }
        }

        // v3.9: xóa Room (JSON cũ đã migrate xong, không còn key để xóa).
        repoScope.launch {
            if (::sessionRepository.isInitialized) {
                sessionRepository.deleteAllSessions()
            }
        }
        _savedSessions.value = emptyList()
        _statusBanner.value = "Đã xóa sạch lịch sử và $deletedFilesCount tệp CSV trong bộ nhớ máy."
    }
}
