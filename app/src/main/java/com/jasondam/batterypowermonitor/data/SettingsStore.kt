package com.jasondam.batterypowermonitor.data

import android.content.Context
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.jasondam.batterypowermonitor.domain.AppPrivilegeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * Cài đặt bền vững qua DataStore Preferences (v3.9 thay cho các StateFlow
 * chỉ-trong-bộ-nhớ và SharedPreferences của v3.8).
 *
 * Migration 1 lần: lần đầu chạy, đọc các key cũ trong SharedPreferences
 * "battery_monitor_v3_prefs" (chế độ đặc quyền, số cell + bù áp, kết quả
 * hiệu chuẩn dòng) ghi sang DataStore, đánh dấu đã migrate, rồi xóa các key
 * cũ đó. autoRecord / refreshInterval / referenceCharger ở v3.8 chỉ nằm
 * trong bộ nhớ nên không có gì để migrate — chúng chỉ bắt đầu được lưu
 * bền từ v3.9 trở đi. Sau migration, SharedPreferences cũ trống hoàn toàn
 * (key phiên JSON do [SessionRepository] xóa).
 */
class SettingsStore(private val context: Context) {

    companion object {
        private const val TAG = "SettingsStore"
        private const val DATASTORE_NAME = "bpm_settings"

        val KEY_PRIVILEGE_MODE = intPreferencesKey("privilege_mode_id")
        val KEY_AUTO_RECORD = booleanPreferencesKey("auto_record_enabled")
        val KEY_REFRESH_MS = longPreferencesKey("refresh_interval_ms")
        val KEY_REFERENCE_CHARGER = stringPreferencesKey("reference_charger_model")
        val KEY_CELL_SERIES_COUNT = intPreferencesKey("cell_series_count")
        val KEY_CELL_SERIES_MANUAL = booleanPreferencesKey("cell_series_manual")
        val KEY_VOLTAGE_COMP_FACTOR = floatPreferencesKey("voltage_comp_factor")
        val KEY_COMPENSATION_MANUAL = booleanPreferencesKey("compensation_manual")
        val KEY_CURRENT_SCALE = floatPreferencesKey("current_scale")
        val KEY_CURRENT_SIGN = floatPreferencesKey("current_sign")
        val KEY_CURRENT_CALIBRATED = booleanPreferencesKey("current_calibrated")
        val KEY_SETTINGS_MIGRATED = booleanPreferencesKey("settings_migrated")

        // v3.11: cảnh báo bảo vệ pin + sức khỏe pin không cần Root + Wizard 10s.
        val KEY_ALERTS_ENABLED = booleanPreferencesKey("alerts_enabled")
        val KEY_TARGET_CHARGE_PCT = intPreferencesKey("target_charge_pct")
        val KEY_OVERHEAT_TEMP_C = floatPreferencesKey("overheat_temp_c")
        val KEY_ALERT_DROP_5V = booleanPreferencesKey("alert_drop_5v")
        val KEY_EST_FULL_MAH = floatPreferencesKey("est_full_mah")
        val KEY_HEALTH_CYCLES = intPreferencesKey("health_cycles")
        val KEY_WIZARD_COMPLETED = booleanPreferencesKey("wizard_completed")
        val KEY_HUD_OPACITY = floatPreferencesKey("hud_opacity")

        // Tên key SharedPreferences cũ (v3.8, TelemetryRepository).
        private const val LEGACY_PREFS_NAME = "battery_monitor_v3_prefs"
        private const val LEGACY_KEY_PRIVILEGE_MODE = "selected_privilege_mode_id"
        private const val LEGACY_KEY_CELL_SERIES_COUNT = "cell_series_count"
        private const val LEGACY_KEY_CELL_SERIES_MANUAL = "cell_series_manual"
        private const val LEGACY_KEY_VOLTAGE_COMP_FACTOR = "voltage_compensation_factor"
        private const val LEGACY_KEY_COMPENSATION_MANUAL = "voltage_compensation_manual"
        private const val LEGACY_KEY_CURRENT_SCALE = "current_unit_scale"
        private const val LEGACY_KEY_CURRENT_SIGN = "current_unit_sign"
        private const val LEGACY_KEY_CURRENT_CALIBRATED = "current_unit_calibrated"
    }

    private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = DATASTORE_NAME)

    data class SettingsSnapshot(
        val privilegeMode: AppPrivilegeMode = AppPrivilegeMode.NORMAL_USER,
        val autoRecordEnabled: Boolean = true,
        val refreshIntervalMs: Long = 1000L,
        val referenceChargerModelCode: String = "",
        val cellSeriesCount: Int = 1,
        val cellSeriesManual: Boolean = false,
        val voltageCompensationFactor: Float = 1f,
        val compensationManual: Boolean = false,
        val currentScale: Float = 1000f,
        val currentSign: Float = 1f,
        val currentCalibrated: Boolean = false,
        val alertsEnabled: Boolean = true,
        val targetChargePercent: Int = 80,
        val overheatTempC: Float = 42.0f,
        val alertVoltageDrop5v: Boolean = true,
        val estimatedFullMah: Float = 0f,
        val healthCyclesCount: Int = 0,
        val wizardCompleted: Boolean = false,
        val hudOpacity: Float = 0.85f,
    )

    val settingsFlow: Flow<SettingsSnapshot> = context.dataStore.data
        .map { prefs ->
            SettingsSnapshot(
                privilegeMode = AppPrivilegeMode.fromId(prefs[KEY_PRIVILEGE_MODE] ?: AppPrivilegeMode.NORMAL_USER.id),
                autoRecordEnabled = prefs[KEY_AUTO_RECORD] ?: true,
                refreshIntervalMs = prefs[KEY_REFRESH_MS] ?: 1000L,
                referenceChargerModelCode = prefs[KEY_REFERENCE_CHARGER] ?: "",
                cellSeriesCount = (prefs[KEY_CELL_SERIES_COUNT] ?: 1).coerceIn(1, 2),
                cellSeriesManual = prefs[KEY_CELL_SERIES_MANUAL] ?: false,
                voltageCompensationFactor = if ((prefs[KEY_VOLTAGE_COMP_FACTOR] ?: 1f) == 2f) 2f else 1f,
                compensationManual = prefs[KEY_COMPENSATION_MANUAL] ?: false,
                currentScale = prefs[KEY_CURRENT_SCALE] ?: 1000f,
                currentSign = prefs[KEY_CURRENT_SIGN] ?: 1f,
                currentCalibrated = prefs[KEY_CURRENT_CALIBRATED] ?: false,
                alertsEnabled = prefs[KEY_ALERTS_ENABLED] ?: true,
                targetChargePercent = (prefs[KEY_TARGET_CHARGE_PCT] ?: 80).coerceIn(70, 95),
                overheatTempC = (prefs[KEY_OVERHEAT_TEMP_C] ?: 42.0f).coerceIn(38f, 50f),
                alertVoltageDrop5v = prefs[KEY_ALERT_DROP_5V] ?: true,
                estimatedFullMah = prefs[KEY_EST_FULL_MAH] ?: 0f,
                healthCyclesCount = prefs[KEY_HEALTH_CYCLES] ?: 0,
                wizardCompleted = prefs[KEY_WIZARD_COMPLETED] ?: false,
                hudOpacity = (prefs[KEY_HUD_OPACITY] ?: 0.85f).coerceIn(0.35f, 1.0f),
            )
        }
        .catch { e ->
            Log.w(TAG, "Đọc DataStore lỗi, dùng mặc định: ${e.message}")
            emit(SettingsSnapshot())
        }

    suspend fun setPrivilegeMode(mode: AppPrivilegeMode) {
        context.dataStore.edit { it[KEY_PRIVILEGE_MODE] = mode.id }
    }

    suspend fun setAutoRecord(enabled: Boolean) {
        context.dataStore.edit { it[KEY_AUTO_RECORD] = enabled }
    }

    suspend fun setRefreshInterval(ms: Long) {
        context.dataStore.edit { it[KEY_REFRESH_MS] = ms }
    }

    suspend fun setReferenceChargerModelCode(modelCode: String) {
        context.dataStore.edit { it[KEY_REFERENCE_CHARGER] = modelCode }
    }

    suspend fun setCellSettings(count: Int, manual: Boolean, compFactor: Float, compManual: Boolean) {
        context.dataStore.edit {
            it[KEY_CELL_SERIES_COUNT] = count.coerceIn(1, 2)
            it[KEY_CELL_SERIES_MANUAL] = manual
            it[KEY_VOLTAGE_COMP_FACTOR] = if (compFactor == 2f) 2f else 1f
            it[KEY_COMPENSATION_MANUAL] = compManual
        }
    }

    suspend fun setCurrentCalibration(scale: Float, sign: Float, calibrated: Boolean) {
        context.dataStore.edit {
            it[KEY_CURRENT_SCALE] = scale
            it[KEY_CURRENT_SIGN] = sign
            it[KEY_CURRENT_CALIBRATED] = calibrated
        }
    }

    suspend fun setAlertSettings(enabled: Boolean, targetPct: Int, overheatC: Float, drop5v: Boolean) {
        context.dataStore.edit {
            it[KEY_ALERTS_ENABLED] = enabled
            it[KEY_TARGET_CHARGE_PCT] = targetPct.coerceIn(70, 95)
            it[KEY_OVERHEAT_TEMP_C] = overheatC.coerceIn(38f, 50f)
            it[KEY_ALERT_DROP_5V] = drop5v
        }
    }

    suspend fun setRootlessHealth(estFullMah: Float, cycles: Int) {
        context.dataStore.edit {
            it[KEY_EST_FULL_MAH] = estFullMah
            it[KEY_HEALTH_CYCLES] = cycles
        }
    }

    suspend fun setWizardCompleted(completed: Boolean) {
        context.dataStore.edit { it[KEY_WIZARD_COMPLETED] = completed }
    }

    suspend fun setHudOpacity(opacity: Float) {
        context.dataStore.edit { it[KEY_HUD_OPACITY] = opacity.coerceIn(0.35f, 1.0f) }
    }

    /** Migration 1 lần từ SharedPreferences cũ; trả true nếu đã migrate. */
    suspend fun migrateFromSharedPreferences(): Boolean {
        val prefs = context.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
        val alreadyMigrated = context.dataStore.data
            .map { it[KEY_SETTINGS_MIGRATED] == true }
            .first()
        if (alreadyMigrated) return false

        val legacyKeys = listOf(
            LEGACY_KEY_PRIVILEGE_MODE, LEGACY_KEY_CELL_SERIES_COUNT,
            LEGACY_KEY_CELL_SERIES_MANUAL, LEGACY_KEY_VOLTAGE_COMP_FACTOR,
            LEGACY_KEY_COMPENSATION_MANUAL, LEGACY_KEY_CURRENT_SCALE,
            LEGACY_KEY_CURRENT_SIGN, LEGACY_KEY_CURRENT_CALIBRATED
        )
        val hasLegacy = legacyKeys.any { prefs.contains(it) }
        context.dataStore.edit { ds ->
            if (hasLegacy) {
                ds[KEY_PRIVILEGE_MODE] = prefs.getInt(LEGACY_KEY_PRIVILEGE_MODE, AppPrivilegeMode.NORMAL_USER.id)
                ds[KEY_CELL_SERIES_COUNT] = prefs.getInt(LEGACY_KEY_CELL_SERIES_COUNT, 1).coerceIn(1, 2)
                ds[KEY_CELL_SERIES_MANUAL] = prefs.getBoolean(LEGACY_KEY_CELL_SERIES_MANUAL, false)
                ds[KEY_VOLTAGE_COMP_FACTOR] = prefs.getFloat(LEGACY_KEY_VOLTAGE_COMP_FACTOR, 1f)
                ds[KEY_COMPENSATION_MANUAL] = prefs.getBoolean(LEGACY_KEY_COMPENSATION_MANUAL, false)
                ds[KEY_CURRENT_SCALE] = prefs.getFloat(LEGACY_KEY_CURRENT_SCALE, 1000f)
                ds[KEY_CURRENT_SIGN] = prefs.getFloat(LEGACY_KEY_CURRENT_SIGN, 1f)
                ds[KEY_CURRENT_CALIBRATED] = prefs.getBoolean(LEGACY_KEY_CURRENT_CALIBRATED, false)
            }
            ds[KEY_SETTINGS_MIGRATED] = true
        }
        if (hasLegacy) {
            prefs.edit().apply {
                legacyKeys.forEach { remove(it) }
            }.apply()
            Log.i(TAG, "Đã migrate cài đặt cũ sang DataStore")
        }
        return hasLegacy
    }
}
