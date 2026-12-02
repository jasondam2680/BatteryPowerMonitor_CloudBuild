package com.jasondam.batterypowermonitor.domain

import kotlin.math.abs

// v3.8: Mọi nguồn vào đều là µV theo hợp đồng (sysfs voltage_now và dumpsys
// "Max charging voltage" đều dùng đơn vị micro) — chia thẳng cho 1e6, KHÔNG
// đoán đơn vị bằng ngưỡng (thang cũ đọc nhầm 40.000µV thành 40V).
fun normalizeUnitToVolt(raw: Float?): Float? {
    if (raw == null) return null
    val v = abs(raw)
    if (v <= 100f) return null // < 100µV: không phải điện áp thật
    return v / 1_000_000f
}

// v3.8: như trên — mọi nguồn vào đều là µA (sysfs current_now, dumpsys
// "Max charging current"). Thang ngưỡng 50.000 cũ đọc nhầm 40.000µA = 40mA
// thành 40.000mA → công suất ảo ~160W.
fun normalizeUnitToAmp(raw: Float?): Float? {
    if (raw == null) return null
    val i = abs(raw)
    if (i <= 1f) return null // < 1µA: không phải dòng thật
    return i / 1_000_000f
}
