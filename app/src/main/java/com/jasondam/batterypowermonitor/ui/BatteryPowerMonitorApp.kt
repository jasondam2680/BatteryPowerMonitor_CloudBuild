package com.jasondam.batterypowermonitor.ui

import android.Manifest
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import com.jasondam.batterypowermonitor.domain.*

// v3.9: MVVM — App chỉ nói chuyện với ViewModel, không chạm TelemetryRepository
// trực tiếp. ViewModel là facade mỏng: state lấy từ repo, action chuyển xuống repo.
@Composable
fun BatteryPowerMonitorApp(viewModel: BatteryMonitorViewModel) {
    // BỐ CỤC V2 (khôi phục từ commit v2.0 72486bd): Scaffold + header trên cùng
    // chứa tiêu đề, pill REC/STANDBY và TabRow; nội dung chỉ 1 cột duy nhất,
    // KHÔNG còn cửa sổ song song tablet/landscape, KHÔNG còn thanh overlay nổi.
    // Chức năng giữ nguyên v3.3.1 (3 chế độ quyền, catalog 29 mẫu, CSV streaming).
    val context = LocalContext.current

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = {}
    )
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    val privilegeMode by viewModel.privilegeMode.collectAsState()
    val telemetry by viewModel.telemetry.collectAsState()
    val batPowerHistory by viewModel.batPowerHistory.collectAsState()
    val vbusPowerHistory by viewModel.vbusPowerHistory.collectAsState()
    val recentSamples by viewModel.recentSamples.collectAsState()
    val isRecording by viewModel.isRecording.collectAsState()
    val autoRecordEnabled by viewModel.autoRecordEnabled.collectAsState()
    val cellSeriesCount by viewModel.cellSeriesCount.collectAsState()
    val voltageCompensationFactor by viewModel.voltageCompensationFactor.collectAsState()
    val refreshIntervalMs by viewModel.refreshIntervalMs.collectAsState()
    val referenceCharger by viewModel.referenceCharger.collectAsState()
    val savedSessions by viewModel.savedSessions.collectAsState()
    val statusBanner by viewModel.statusBanner.collectAsState()
    val serviceRunning by viewModel.serviceRunning.collectAsState()

    // v3.8: FGS chỉ chạy khi sạc/ghi — khi app mở mà service chưa chạy, poll nhẹ
    // sticky ACTION_BATTERY_CHANGED mỗi 1s để UI vẫn sống khi rút sạc. Khi service
    // đã chạy thì service loop nắm quyền cập nhật, poll này nghỉ.
    LaunchedEffect(Unit) {
        val batteryManager = context.getSystemService(BatteryManager::class.java)
        while (true) {
            if (!viewModel.serviceRunning.value) {
                val batteryStatus = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                if (batteryStatus != null) {
                    val voltageMv = batteryStatus.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0)
                    val rawVolt = if (voltageMv > 100) voltageMv / 1000f else voltageMv.toFloat()
                    val rawCurrent = batteryManager
                        ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) ?: 0
                    val counterMicroAh = batteryManager
                        ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
                        ?.takeIf { it > 0 }
                    val status = batteryStatus.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                    val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                            status == BatteryManager.BATTERY_STATUS_FULL
                    val currentMa = viewModel.toMa(rawCurrent, isCharging, counterMicroAh)
                    viewModel.autoDetectCells(rawVolt)
                    val totalVolt = applyVoltageCompensation(rawVolt, viewModel.voltageCompensationFactor.value)
                    val tempTenths = batteryStatus.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)
                    val level = batteryStatus.getIntExtra(BatteryManager.EXTRA_LEVEL, 0)
                    val scale = batteryStatus.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                    val plugged = batteryStatus.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1)
                    val health = batteryStatus.getIntExtra(BatteryManager.EXTRA_HEALTH, -1)
                    // Khi rút sạc thì xóa số đo VBUS cũ để UI khỏi báo "xác thực" bằng số liệu cũ.
                    val lastReport = viewModel.telemetry.value.sysfsReport
                    val report = if (isCharging) lastReport else lastReport.copy(
                        vbusVoltageV = null,
                        ibusCurrentA = null,
                        isVbusMeasured = false,
                        isKernelProtocolVerified = false,
                        negotiatedVbusV = null,
                        negotiatedIbusA = null
                    )
                    viewModel.updateTelemetrySnapshot(
                        context,
                        BatteryTelemetry(
                            batCurrentMa = currentMa,
                            batCurrentAmp = currentMa / 1000f,
                            batVoltageVolt = totalVolt,
                            cellSeriesCount = viewModel.cellSeriesCount.value,
                            effectiveBatPowerW = computeBatPowerW(totalVolt, currentMa / 1000f),
                            sysfsReport = report,
                            temperatureC = tempTenths / 10f,
                            levelPercent = if (scale > 0) (level * 100) / scale else 0,
                            isCharging = isCharging,
                            plugType = when (plugged) {
                                BatteryManager.BATTERY_PLUGGED_AC -> "Bộ sạc AC"
                                BatteryManager.BATTERY_PLUGGED_USB -> "Cổng USB"
                                BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Sạc không dây"
                                BatteryManager.BATTERY_PLUGGED_DOCK -> "Đế sạc (Dock)"
                                else -> "Đang xả pin"
                            },
                            healthStatus = when (health) {
                                BatteryManager.BATTERY_HEALTH_GOOD -> "Tốt"
                                BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Quá nhiệt"
                                BatteryManager.BATTERY_HEALTH_DEAD -> "Hỏng"
                                BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Quá áp"
                                else -> "Bình thường"
                            }
                        )
                    )
                }
            }
            delay(viewModel.refreshIntervalMs.value)
        }
    }

    var selectedTab by remember { mutableIntStateOf(0) }
    var selectedBrandFilter by remember { mutableStateOf("Tất cả") }

    val protocolResult = remember(telemetry) {
        analyzeChargingProtocol(telemetry)
    }

    Scaffold(
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.White)
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "Battery Power & Charger Analyzer",
                            color = Color(0xFF0F172A),
                            fontSize = 18.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = "Đo công suất • Nhận diện củ sạc & chuẩn PD/PPS/QC • Tự động lưu Log",
                            color = Color(0xFF64748B),
                            fontSize = 11.sp
                        )
                    }
                    // Chỉ báo trạng thái tự động ghi log
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = if (isRecording) Color(0xFFDCFCE7) else Color(0xFFF1F5F9)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(if (isRecording) Color(0xFF16A34A) else Color(0xFF94A3B8))
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (isRecording) "REC (${recentSamples.size})" else "STANDBY",
                                color = if (isRecording) Color(0xFF15803D) else Color(0xFF64748B),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Thanh chuyển Tab (kiểu V2, nay trên nền sáng)
                TabRow(
                    selectedTabIndex = selectedTab,
                    containerColor = Color(0xFFF1F5F9),
                    contentColor = Color(0xFF0284C7),
                    modifier = Modifier.clip(RoundedCornerShape(12.dp))
                ) {
                    Tab(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        text = { Text("⚡ Đo & Chuẩn Sạc", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                    )
                    Tab(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        text = { Text("🔌 Củ Sạc (9 Hãng)", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                    )
                    Tab(
                        selected = selectedTab == 2,
                        onClick = { selectedTab = 2 },
                        text = { Text("📈 Nhật Ký Sạc (${recentSamples.size})", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                    )
                }
            }
        },
        containerColor = Color(0xFFF1F5F9)
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (selectedTab) {
                0 -> RealtimeDashboardTab(
                    privilegeMode = privilegeMode,
                    onPrivilegeModeChange = { viewModel.setPrivilegeMode(it) },
                    telemetry = telemetry,
                    protocolResult = protocolResult,
                    referenceCharger = referenceCharger,
                    cellSeriesCount = cellSeriesCount,
                    onCellSeriesChange = { viewModel.setCellSeriesCount(it) },
                    compensationFactor = voltageCompensationFactor,
                    onCompensationChange = { viewModel.setVoltageCompensationFactor(it) },
                    batPowerHistory = batPowerHistory,
                    vbusPowerHistory = vbusPowerHistory,
                    refreshIntervalMs = refreshIntervalMs,
                    onIntervalChange = { viewModel.setRefreshInterval(it) },
                    onOpenChargerCatalog = { selectedTab = 1 }
                )
                1 -> ChargerDatabaseTab(
                    selectedBrand = selectedBrandFilter,
                    onBrandChange = { selectedBrandFilter = it },
                    referenceCharger = referenceCharger,
                    onSelectCharger = { viewModel.setReferenceCharger(it) }
                )
                else -> ChargingLogHistoryTab(
                    autoRecordCharging = autoRecordEnabled,
                    onAutoRecordChange = { viewModel.setAutoRecord(it) },
                    isRecordingSession = isRecording,
                    recentSamples = recentSamples,
                    statusBanner = statusBanner,
                    savedSessions = savedSessions,
                    onManualStartOrStop = {
                        if (isRecording) {
                            viewModel.stopAndFinalizeSession(context, telemetry.levelPercent)
                        } else {
                            viewModel.startStreamingSession(
                                context,
                                telemetry,
                                protocolResult.primaryStandard,
                                manual = true
                            )
                        }
                    },
                    onShareCsv = { path -> shareOrOpenCsvFile(context, path) },
                    onClearHistory = { viewModel.deleteAllSessionsAndCsvFiles(context) }
                )
            }
        }
    }
}
