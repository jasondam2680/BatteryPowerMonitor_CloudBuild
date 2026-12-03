package com.jasondam.batterypowermonitor.engine

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.*
import rikka.shizuku.Shizuku
import com.jasondam.batterypowermonitor.BuildConfig
import com.jasondam.batterypowermonitor.MainActivity
import com.jasondam.batterypowermonitor.R
import com.jasondam.batterypowermonitor.domain.*

// ============================================================================
// 6. FOREGROUND SERVICE (GHI LOG BỀN BỈ KHI TẮT MÀN HÌNH / THOÁT RA NỀN)
// ============================================================================

class ChargingMonitorService : Service() {
    companion object {
        const val CHANNEL_ID = "battery_power_monitor_channel"
        const val NOTIFICATION_ID = 1001
        const val ACTION_STOP_SERVICE = "com.jasondam.batterypowermonitor.STOP_SERVICE"
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var monitorJob: Job? = null

    @Volatile private var latestBatVolt: Float = 0f
    @Volatile private var latestTempC: Float = 0f
    @Volatile private var latestLevelPct: Int = 0
    @Volatile private var latestIsCharging: Boolean = false
    @Volatile private var latestPlugType: String = "Chưa cắm sạc"
    @Volatile private var latestHealth: String = "Tốt"

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent == null) return
            val voltageMv = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0)
            latestBatVolt = if (voltageMv > 100) voltageMv / 1000f else voltageMv.toFloat()

            val tempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)
            latestTempC = tempTenths / 10f

            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, 0)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            latestLevelPct = if (scale > 0) (level * 100) / scale else 0

            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            latestIsCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL

            val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1)
            latestPlugType = when (plugged) {
                BatteryManager.BATTERY_PLUGGED_AC -> getString(R.string.plug_ac)
                BatteryManager.BATTERY_PLUGGED_USB -> getString(R.string.plug_usb)
                BatteryManager.BATTERY_PLUGGED_WIRELESS -> getString(R.string.plug_wireless)
                BatteryManager.BATTERY_PLUGGED_DOCK -> getString(R.string.plug_dock)
                else -> getString(R.string.plug_unplugged)
            }

            val health = intent.getIntExtra(BatteryManager.EXTRA_HEALTH, -1)
            latestHealth = when (health) {
                BatteryManager.BATTERY_HEALTH_GOOD -> getString(R.string.health_good)
                BatteryManager.BATTERY_HEALTH_OVERHEAT -> getString(R.string.health_overheat)
                BatteryManager.BATTERY_HEALTH_DEAD -> getString(R.string.health_dead)
                BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> getString(R.string.health_over_voltage)
                else -> getString(R.string.health_normal)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        // v3.9: service có thể chạy khi Activity chưa mở — khởi tạo repo ở đây
        // (idempotent; ViewModel cũng gọi, lần sau không chạy lại).
        TelemetryRepository.init(applicationContext)
        TelemetryRepository.setServiceRunning(true)
        createNotificationChannel()
        val initialNotification = buildNotification(getString(R.string.notif_initializing))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                initialNotification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, initialNotification)
        }

        registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        startTelemetryLoop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_SERVICE) {
            TelemetryRepository.stopAndFinalizeSession(applicationContext, latestLevelPct)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    private fun startTelemetryLoop() {
        val batteryManager = getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        monitorJob?.cancel()
        monitorJob = serviceScope.launch {
            var tickCount = 0
            var idleTicks = 0
            // v3.5: cache report Shizuku để probe VBUS tối đa 2s/lần (xem dưới).
            var cachedSysReport: SysfsProbeReport? = null
            var cachedMode: AppPrivilegeMode? = null
            while (isActive) {
                val rawCurrent = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
                // CHARGE_COUNTER là µAh; Int.MIN_VALUE / <= 0 = máy không hỗ trợ.
                val chargeCounterMicroAh = batteryManager
                    .getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
                    .takeIf { it > 0 }
                val currentMa = TelemetryRepository.toMa(
                    rawCurrent, latestIsCharging, chargeCounterMicroAh
                )
                val currentAmp = currentMa / 1000f

                // v3.8: tự nhận diện 1S/2S theo V_bat; P_bat = tổng áp × dòng (KHÔNG nhân
                // số cell — V_bat đã là tổng áp; chỉ nhân hệ số bù khi máy 2S báo áp 1 cell).
                // v3.9: công thức thuần túy ở domain/PowerFormulas.kt.
                TelemetryRepository.autoDetectCells(latestBatVolt)
                val cells = TelemetryRepository.cellSeriesCount.value
                val totalBatVolt =
                    applyVoltageCompensation(latestBatVolt, TelemetryRepository.voltageCompensationFactor.value)
                val batPowerW = computeBatPowerW(totalBatVolt, currentAmp)

                val currentMode = TelemetryRepository.privilegeMode.value
                // v3.5/v3.8: VBUS/negotiated chỉ thay đổi khi củ sạc đàm phán lại, còn
                // dumpsys là lệnh nặng và spawn shell 1Hz là 1 phần nguyên nhân
                // gây ngắt Shizuku — nên ở chế độ Shizuku/Root chỉ probe 2s/lần,
                // nhịp lẻ dùng lại report vừa đo. P_bat (qua BatteryManager)
                // vẫn đo mỗi 1s. Đổi chế độ thì probe lại ngay.
                val sysReport = if ((currentMode == AppPrivilegeMode.ADB_SHIZUKU ||
                        currentMode == AppPrivilegeMode.ROOT_FULL) &&
                    cachedSysReport != null && cachedMode == currentMode && tickCount % 2 == 1
                ) {
                    cachedSysReport!!
                } else {
                    PrivilegedTelemetryEngine.probeByMode(currentMode, applicationContext).also {
                        cachedSysReport = it
                        cachedMode = currentMode
                    }
                }

                val vbusPowerW = if (sysReport.vbusVoltageV != null && sysReport.ibusCurrentA != null) {
                    sysReport.vbusVoltageV * sysReport.ibusCurrentA
                } else null

                val snapshot = BatteryTelemetry(
                    batCurrentMa = currentMa,
                    batCurrentAmp = currentAmp,
                    batVoltageVolt = totalBatVolt,
                    cellSeriesCount = cells,
                    effectiveBatPowerW = batPowerW,
                    sysfsReport = sysReport,
                    vbusInputPowerW = vbusPowerW,
                    temperatureC = latestTempC,
                    levelPercent = latestLevelPct,
                    isCharging = latestIsCharging,
                    plugType = latestPlugType,
                    healthStatus = latestHealth
                )

                TelemetryRepository.updateTelemetrySnapshot(
                    applicationContext,
                    snapshot,
                    chargeCounterMicroAh
                )

                // v3.8: FGS chỉ chạy khi sạc/ghi — rút sạc + không ghi thì tự dừng
                // (chờ 3 tick để khỏi giết nhầm lúc service vừa khởi động cho phiên ghi tay).
                if (!latestIsCharging && !TelemetryRepository.isRecording.value) {
                    idleTicks++
                    if (idleTicks >= 3) {
                        stopSelf()
                        return@launch
                    }
                } else {
                    idleTicks = 0
                }

                tickCount++
                if (tickCount % 2 == 0) {
                    val statusPrefix = getString(
                        if (latestIsCharging) R.string.notif_prefix_charging else R.string.notif_prefix_discharging
                    )
                    val powerLabel = if (vbusPowerW != null) {
                        "[${currentMode.shortTitle}] VBUS: ${String.format("%.1fW", vbusPowerW)} | Pin: ${String.format("%.1fW", batPowerW)}"
                    } else {
                        "[${currentMode.shortTitle}] P_pin: ${String.format("%.1fW", batPowerW)} (${String.format("%.2fV", totalBatVolt)} × ${String.format("%.2fA", currentAmp)})"
                    }
                    val notifText = "$statusPrefix • $powerLabel • ${latestLevelPct}%"
                    runCatching {
                        notificationManager.notify(NOTIFICATION_ID, buildNotification(notifText))
                    }
                }

                delay(TelemetryRepository.refreshIntervalMs.value)
            }
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notif_channel_desc)
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(contentText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pendingOpen = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, ChargingMonitorService::class.java).apply {
            action = ACTION_STOP_SERVICE
        }
        val pendingStop = PendingIntent.getService(
            this, 1, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_charging)
            .setContentTitle("Battery Power Monitor v${BuildConfig.VERSION_NAME}")
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pendingOpen)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, getString(R.string.notif_stop_action), pendingStop)
            .build()
    }

    override fun onDestroy() {
        // v3.8: finalize phiên đang ghi trước khi service chết (v3.7 bỏ sót).
        TelemetryRepository.stopAndFinalizeSession(applicationContext, latestLevelPct)
        PrivilegedTelemetryEngine.shutdown()
        TelemetryRepository.setServiceRunning(false)
        monitorJob?.cancel()
        serviceScope.cancel()
        runCatching { unregisterReceiver(batteryReceiver) }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

// ============================================================================
// 7. HỆ THỐNG DESIGN ENGINE CHỦ ĐỀ SÁNG (v3.4, thay Skeuomorphism + Aqua tối)
// Bố cục trở về V2 (Scaffold + TabRow) + chủ đề sáng: nền xám nhạt, card trắng,
// chữ tối. Giữ tên hàm AquaSkeuoCard / AquaSegmentButton để không phải đổi
// ~30 nơi gọi, chỉ đổi ruột thành card sáng.
// ============================================================================

/**
 * Card chủ đề sáng: nền trắng, viền xám nhạt, bóng mờ nhẹ, dải accent 3px ở
 * mép trên (màu specularAccent; mặc định trắng nên không thấy). Các tham số
 * tintColor / glassAlpha cũ được giữ để tương thích chữ ký, nhưng không còn
 * dùng để tô nền tối nữa.
 */
