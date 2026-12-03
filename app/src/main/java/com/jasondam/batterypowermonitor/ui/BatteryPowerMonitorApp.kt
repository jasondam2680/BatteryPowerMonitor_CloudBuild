package com.jasondam.batterypowermonitor.ui

import android.Manifest
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.jasondam.batterypowermonitor.R
import com.jasondam.batterypowermonitor.domain.*
import kotlinx.coroutines.*

// v3.9: MVVM — App chỉ nói chuyện với ViewModel.
// v3.10 (P2): Đa ngôn ngữ VI/EN/ZH, Dark Mode theo hệ thống, cỡ chữ >= 12sp.
@Composable
fun BatteryPowerMonitorApp(viewModel: BatteryMonitorViewModel) {
    val context = LocalContext.current
    val colors = LocalBpmColors.current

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
    val alertConfig by viewModel.alertConfig.collectAsState()
    val activeAlertMessage by viewModel.activeAlertMessage.collectAsState()
    val etaAndHealth by viewModel.etaAndHealth.collectAsState()
    val wizardCompleted by viewModel.wizardCompleted.collectAsState()
    val settingsLoaded by viewModel.settingsLoaded.collectAsState()
    val hudRunning by viewModel.hudRunning.collectAsState()
    val hudOpacity by viewModel.hudOpacity.collectAsState()

    var showCalibrationWizard by remember { mutableStateOf(false) }
    LaunchedEffect(settingsLoaded, wizardCompleted) {
        if (settingsLoaded && !wizardCompleted) {
            showCalibrationWizard = true
        }
    }

    // v3.9.1: report đặc quyền do UI tự probe khi service chưa chạy.
    var uiProbeReport by remember { mutableStateOf<SysfsProbeReport?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            val mode = viewModel.privilegeMode.value
            if (!viewModel.serviceRunning.value) {
                uiProbeReport = viewModel.probePrivileged(mode)
            }
            val waitMs = if (mode == AppPrivilegeMode.NORMAL_USER) viewModel.refreshIntervalMs.value
                else maxOf(2000L, viewModel.refreshIntervalMs.value)
            var waited = 0L
            while (waited < waitMs && viewModel.privilegeMode.value == mode) {
                delay(200)
                waited += 200
            }
        }
    }

    // v3.8: FGS chỉ chạy khi sạc/ghi — khi app mở mà service chưa chạy, poll nhẹ
    // sticky ACTION_BATTERY_CHANGED mỗi 1s để UI vẫn sống khi rút sạc.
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
                    val currentMode = viewModel.privilegeMode.value
                    val checkingShort = context.getString(R.string.checking_short)
                    val lastReport = uiProbeReport?.takeIf { it.activeMode == currentMode }
                        ?: viewModel.telemetry.value.sysfsReport.takeIf { it.activeMode == currentMode }
                        ?: SysfsProbeReport(
                            activeMode = currentMode,
                            privilegeStatusText = context.getString(R.string.checking_privilege, currentMode.shortTitle),
                            isPrivilegeGranted = false,
                            vbusSourcePath = checkingShort,
                            ibusSourcePath = checkingShort,
                            kernelProtocolPath = checkingShort
                        )
                    val report = if (isCharging) lastReport else lastReport.copy(
                        vbusVoltageV = null,
                        ibusCurrentA = null,
                        isVbusMeasured = false,
                        isKernelProtocolVerified = false,
                        negotiatedVbusV = null,
                        negotiatedIbusA = null
                    )
                    val vbusPowerW = if (report.vbusVoltageV != null && report.ibusCurrentA != null) {
                        report.vbusVoltageV * report.ibusCurrentA
                    } else null
                    viewModel.updateTelemetrySnapshot(
                        context,
                        BatteryTelemetry(
                            batCurrentMa = currentMa,
                            batCurrentAmp = currentMa / 1000f,
                            batVoltageVolt = totalVolt,
                            cellSeriesCount = viewModel.cellSeriesCount.value,
                            effectiveBatPowerW = computeBatPowerW(totalVolt, currentMa / 1000f),
                            sysfsReport = report,
                            vbusInputPowerW = vbusPowerW,
                            temperatureC = tempTenths / 10f,
                            levelPercent = if (scale > 0) (level * 100) / scale else 0,
                            isCharging = isCharging,
                            plugType = when (plugged) {
                                BatteryManager.BATTERY_PLUGGED_AC -> context.getString(R.string.plug_ac)
                                BatteryManager.BATTERY_PLUGGED_USB -> context.getString(R.string.plug_usb)
                                BatteryManager.BATTERY_PLUGGED_WIRELESS -> context.getString(R.string.plug_wireless)
                                BatteryManager.BATTERY_PLUGGED_DOCK -> context.getString(R.string.plug_dock)
                                else -> context.getString(R.string.plug_unplugged)
                            },
                            healthStatus = when (health) {
                                BatteryManager.BATTERY_HEALTH_GOOD -> context.getString(R.string.health_good)
                                BatteryManager.BATTERY_HEALTH_OVERHEAT -> context.getString(R.string.health_overheat)
                                BatteryManager.BATTERY_HEALTH_DEAD -> context.getString(R.string.health_dead)
                                BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> context.getString(R.string.health_over_voltage)
                                else -> context.getString(R.string.health_normal)
                            }
                        ),
                        chargeCounterMicroAh = counterMicroAh
                    )
                }
            }
            delay(viewModel.refreshIntervalMs.value)
        }
    }

    var selectedTab by remember { mutableIntStateOf(0) }
    var selectedBrandFilter by remember { mutableStateOf(BRAND_ALL_KEY) }

    val protocolResult = remember(telemetry) {
        analyzeChargingProtocol(telemetry)
    }

    Scaffold(
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.cardBackground)
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.app_header_title),
                            color = colors.textPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = stringResource(R.string.app_header_subtitle),
                            color = colors.textSubtle,
                            fontSize = 12.sp
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = if (isRecording) colors.recBg else colors.standbyBg
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(if (isRecording) colors.accentGreen else colors.textSubtle)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (isRecording) {
                                    stringResource(R.string.status_rec, recentSamples.size)
                                } else {
                                    stringResource(R.string.status_standby)
                                },
                                color = if (isRecording) colors.recText else colors.standbyText,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                TabRow(
                    selectedTabIndex = selectedTab,
                    containerColor = colors.surfaceMuted,
                    contentColor = colors.accentBlue,
                    modifier = Modifier.clip(RoundedCornerShape(12.dp))
                ) {
                    Tab(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        text = { Text(stringResource(R.string.tab_dashboard), fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                    )
                    Tab(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        text = { Text(stringResource(R.string.tab_chargers), fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                    )
                    Tab(
                        selected = selectedTab == 2,
                        onClick = { selectedTab = 2 },
                        text = { Text(stringResource(R.string.tab_history, recentSamples.size), fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                    )
                }
            }
        },
        containerColor = colors.pageBackground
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
                    onOpenChargerCatalog = { selectedTab = 1 },
                    alertConfig = alertConfig,
                    onAlertConfigChange = { viewModel.updateAlertConfig(it) },
                    activeAlertMessage = activeAlertMessage,
                    onDismissAlert = { viewModel.dismissActiveAlert() },
                    etaAndHealth = etaAndHealth,
                    onOpenCalibrationWizard = { showCalibrationWizard = true },
                    hudRunning = hudRunning,
                    onToggleHud = { enable ->
                        if (!enable) {
                            viewModel.stopFloatingHud(context)
                        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(context)) {
                            runCatching {
                                val permIntent = Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${context.packageName}")
                                ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                                context.startActivity(permIntent)
                            }
                        } else {
                            viewModel.startFloatingHud(context)
                        }
                    },
                    hudOpacity = hudOpacity,
                    onHudOpacityChange = { viewModel.setHudOpacity(it) },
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
                    onClearHistory = { viewModel.deleteAllSessionsAndCsvFiles(context) },
                    loadSessionSamples = { rec -> viewModel.loadSessionSamples(rec) },
                )
            }
        }
    }

    if (showCalibrationWizard) {
        CalibrationWizardDialog(
            onApply = { scale, sign ->
                viewModel.applyQuickCalibration(scale, sign)
                showCalibrationWizard = false
            },
            onDismiss = {
                viewModel.markWizardCompleted()
                showCalibrationWizard = false
            }
        )
    }
}
