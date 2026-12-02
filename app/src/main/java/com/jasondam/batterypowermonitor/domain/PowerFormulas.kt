package com.jasondam.batterypowermonitor.domain

// v3.8: P_bat = tổng áp × dòng (KHÔNG nhân số cell — V_bat từ EXTRA_VOLTAGE
// thường ĐÃ LÀ tổng áp; nhân thêm số cell là lỗi nhân đôi của v3.7).
fun computeBatPowerW(totalBatVolt: Float, currentAmp: Float): Float =
    totalBatVolt * currentAmp

// Hệ số bù điện áp — TÁCH KHỎI số cell. Mặc định = 1 (V_bat đã là tổng áp).
// Chỉ = 2 khi người dùng bật tay cho máy 2S báo áp 1 cell.
fun applyVoltageCompensation(latestBatVolt: Float, compensationFactor: Float): Float =
    latestBatVolt * compensationFactor

// Tự nhận diện số cell theo V_bat (điện áp 1 cell Li-ion 3,0–4,4V;
// pin 2S báo tổng ~7,4–8,8V qua EXTRA_VOLTAGE).
// manual = người dùng đã chạm tay chọn → giữ lựa chọn của họ.
// V_bat < 2.5V = chưa đọc được giá trị hợp lệ → giữ số cell hiện tại.
fun detectCellSeries(
    vBatVolt: Float,
    manual: Boolean,
    manualCount: Int,
    currentCount: Int
): Int {
    if (manual) return manualCount
    if (vBatVolt < 2.5f) return currentCount
    return if (vBatVolt >= 5.0f) 2 else 1
}
