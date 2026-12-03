package com.jasondam.batterypowermonitor.domain

// ============================================================================
// v3.9.1 — Logic thuần túy cho shell Root (không chạm Android API, unit test được).
// Engine (PrivilegedTelemetryEngine) dùng các hàm này để: thử lần lượt các đường
// dẫn su, xác minh shell thật sự là UID 0, và giãn cách thử lại khi thất bại
// (không spam hộp thoại/toast của trình quản lý Root: Magisk/KernelSU/SukiSU/APatch).
// ============================================================================

/** Lệnh bắt tay gửi vào shell su vừa mở. */
const val ROOT_HANDSHAKE_SCRIPT = "id -u 2>/dev/null || id 2>/dev/null; echo BPM_SHELL_OK"

/** Marker in ra cuối lệnh bắt tay — có marker nghĩa là shell đã phản hồi. */
const val ROOT_HANDSHAKE_MARKER = "BPM_SHELL_OK"

/**
 * Các đường dẫn su thử lần lượt. "su" (theo PATH) đứng đầu vì Magisk/KernelSU/
 * SukiSU đều cấp su qua PATH cho app được phép; các đường dẫn tuyệt đối là dự
 * phòng cho ROM/bản root đặt su chỗ khác.
 */
val SU_CANDIDATES: List<String> = listOf(
    "su",
    "/system/bin/su",
    "/system/xbin/su",
    "/sbin/su",
    "/debug_ramdisk/su",
    "/su/bin/su"
)

enum class RootHandshakeResult {
    /** Shell phản hồi và đang chạy với UID 0. */
    OK,
    /** Shell phản hồi nhưng không phải UID 0 (su giả / bị hạ quyền). */
    NOT_UID0,
    /** Không có marker: shell không phản hồi (bị từ chối, đóng ngay, hoặc kẹt). */
    NO_RESPONSE
}

/**
 * Phân tích output lệnh [ROOT_HANDSHAKE_SCRIPT]. Chấp nhận cả dạng `id -u`
 * ("0") lẫn dạng `id` đầy đủ ("uid=0(root) gid=0(root) ...").
 */
fun parseRootHandshake(output: String): RootHandshakeResult {
    val lines = output.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
    if (lines.none { it.contains(ROOT_HANDSHAKE_MARKER) }) return RootHandshakeResult.NO_RESPONSE
    val isUid0 = lines.any { line ->
        line == "0" || line.startsWith("uid=0(") || line == "uid=0"
    }
    return if (isUid0) RootHandshakeResult.OK else RootHandshakeResult.NOT_UID0
}

/**
 * Thời gian chờ trước lần thử mở shell su kế tiếp: 0 khi chưa thất bại,
 * rồi 5s → 10s → 30s (trần).
 */
fun rootRetryBackoffMs(consecutiveFailures: Int): Long = when {
    consecutiveFailures <= 0 -> 0L
    consecutiveFailures == 1 -> 5_000L
    consecutiveFailures == 2 -> 10_000L
    else -> 30_000L
}
