package com.jasondam.batterypowermonitor.engine

import android.annotation.SuppressLint
import android.app.Service
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.jasondam.batterypowermonitor.R
import com.jasondam.batterypowermonitor.domain.BatteryTelemetry
import com.jasondam.batterypowermonitor.domain.applyVoltageCompensation
import com.jasondam.batterypowermonitor.domain.computeBatPowerW
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * v3.12 (PRO): Floating Overlay HUD — cửa sổ nổi hiển thị công suất, áp, dòng,
 * nhiệt độ và % pin trực tiếp trên màn hình (game / reviewer).
 * - Kéo thả tự do trên màn hình
 * - Chạm nhẹ để thu gọn / mở rộng (Compact Pill <-> Full HUD)
 * - Nút ✕ đóng nhanh
 * - Độ trong suốt (Opacity) cập nhật thời gian thực từ TelemetryRepository.hudOpacity
 * - Tự poll nhẹ BatteryManager 1Hz khi app ở nền & không chạy FGS (đo xả khi chơi game)
 */
class FloatingHudService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var windowManager: WindowManager? = null
    private var rootView: View? = null
    private var bgDrawable: GradientDrawable? = null
    private var isCompact: Boolean = false

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate() {
        super.onCreate()
        TelemetryRepository.init(applicationContext)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            TelemetryRepository.setHudRunning(false)
            stopSelf()
            return
        }

        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        windowManager = wm

        val density = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).roundToInt()

        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(14).toFloat()
            setColor(applyOpacityToBaseColor(TelemetryRepository.hudOpacity.value))
            setStroke(dp(1), Color.argb(110, 56, 189, 248))
        }
        bgDrawable = bg

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = bg
            setPadding(dp(12), dp(8), dp(10), dp(8))
        }

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val powerTv = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            text = "-- W"
        }

        val closeTv = TextView(this).apply {
            text = "  ✕"
            setTextColor(Color.argb(210, 248, 113, 113))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(8), 0, dp(2), 0)
            setOnClickListener {
                TelemetryRepository.setHudRunning(false)
                stopSelf()
            }
        }

        topRow.addView(powerTv)
        topRow.addView(closeTv)

        val detailTv = TextView(this).apply {
            setTextColor(Color.argb(230, 203, 213, 225))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.MONOSPACE
            setPadding(0, dp(2), 0, 0)
        }

        val subTv = TextView(this).apply {
            setTextColor(Color.argb(220, 56, 189, 248))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(1), 0, 0)
        }

        container.addView(topRow)
        container.addView(detailTv)
        container.addView(subTv)

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(16)
            y = dp(110)
        }

        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var dragged = false

        container.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    startX = params.x
                    startY = params.y
                    dragged = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (ev.rawX - downRawX).roundToInt()
                    val dy = (ev.rawY - downRawY).roundToInt()
                    if (abs(dx) > touchSlop || abs(dy) > touchSlop) dragged = true
                    if (dragged) {
                        params.x = startX + dx
                        params.y = startY + dy
                        runCatching { wm.updateViewLayout(container, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragged) {
                        isCompact = !isCompact
                        renderTelemetry(TelemetryRepository.telemetry.value, powerTv, detailTv, subTv)
                    }
                    true
                }
                else -> false
            }
        }

        runCatching {
            wm.addView(container, params)
            rootView = container
            TelemetryRepository.setHudRunning(true)
        }.onFailure {
            TelemetryRepository.setHudRunning(false)
            stopSelf()
            return
        }

        // Lắng nghe thay đổi telemetry + độ trong suốt HUD theo thời gian thực.
        scope.launch {
            combine(
                TelemetryRepository.telemetry,
                TelemetryRepository.hudOpacity
            ) { snap, opacity -> snap to opacity }.collect { (snap, opacity) ->
                bgDrawable?.setColor(applyOpacityToBaseColor(opacity))
                renderTelemetry(snap, powerTv, detailTv, subTv)
            }
        }

        // Vòng poll nhẹ 1Hz trên IO khi FGS không chạy (vd: game thủ đang xả pin chơi game).
        scope.launch(Dispatchers.IO) {
            val bm = getSystemService(BatteryManager::class.java)
            while (true) {
                if (!TelemetryRepository.serviceRunning.value) {
                    val bs = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                    if (bs != null) {
                        val vMv = bs.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0)
                        val rawVolt = if (vMv > 100) vMv / 1000f else vMv.toFloat()
                        val rawCur = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) ?: 0
                        val counter = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)?.takeIf { it > 0 }
                        val st = bs.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                        val charging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL
                        val curMa = TelemetryRepository.toMa(rawCur, charging, counter)
                        TelemetryRepository.autoDetectCells(rawVolt)
                        val totalVolt = applyVoltageCompensation(rawVolt, TelemetryRepository.voltageCompensationFactor.value)
                        val tempC = bs.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f
                        val lvl = bs.getIntExtra(BatteryManager.EXTRA_LEVEL, 0)
                        val scl = bs.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                        val prev = TelemetryRepository.telemetry.value
                        TelemetryRepository.updateTelemetrySnapshot(
                            applicationContext,
                            prev.copy(
                                batCurrentMa = curMa,
                                batCurrentAmp = curMa / 1000f,
                                batVoltageVolt = totalVolt,
                                cellSeriesCount = TelemetryRepository.cellSeriesCount.value,
                                effectiveBatPowerW = computeBatPowerW(totalVolt, curMa / 1000f),
                                temperatureC = tempC,
                                levelPercent = if (scl > 0) (lvl * 100) / scl else 0,
                                isCharging = charging,
                            ),
                            chargeCounterMicroAh = counter
                        )
                    }
                }
                delay(1000L)
            }
        }
    }

    private fun renderTelemetry(
        snap: BatteryTelemetry,
        powerTv: TextView,
        detailTv: TextView,
        subTv: TextView,
    ) {
        val icon = if (snap.isCharging) "⚡" else "🔋"
        val powerColor = if (snap.isCharging) Color.rgb(74, 222, 128) else Color.rgb(251, 146, 60)
        powerTv.setTextColor(powerColor)

        if (isCompact) {
            powerTv.text = String.format("%s %.1fW • %.1f°C • %d%%", icon, snap.effectiveBatPowerW, snap.temperatureC, snap.levelPercent)
            detailTv.visibility = View.GONE
            subTv.visibility = View.GONE
        } else {
            powerTv.text = String.format("%s %.2f W", icon, snap.effectiveBatPowerW)
            detailTv.visibility = View.VISIBLE
            detailTv.text = String.format("%.2fV • %.2fA • %.1f°C • %d%%", snap.batVoltageVolt, snap.batCurrentAmp, snap.temperatureC, snap.levelPercent)
            if (snap.vbusInputPowerW != null) {
                subTv.visibility = View.VISIBLE
                subTv.text = String.format("VBUS: %.1fW (%.2fV)", snap.vbusInputPowerW, snap.sysfsReport.vbusVoltageV ?: 0f)
            } else {
                subTv.visibility = View.VISIBLE
                subTv.text = getString(R.string.hud_tap_hint)
            }
        }
    }

    private fun applyOpacityToBaseColor(opacity: Float): Int {
        val alpha = (opacity.coerceIn(0.35f, 1.0f) * 245f).roundToInt().coerceIn(85, 255)
        return Color.argb(alpha, 15, 23, 42)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        TelemetryRepository.setHudRunning(false)
        rootView?.let { v -> runCatching { windowManager?.removeView(v) } }
        rootView = null
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
