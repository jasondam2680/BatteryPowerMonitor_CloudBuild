package com.jasondam.batterypowermonitor;

// v3.8: Shell chạy trong tiến trình UserService của Shizuku (UID shell/root),
// gọi bằng API chính thức Shizuku.bindUserService thay cho reflection
// Shizuku.newProcess (private API, dễ hỏng khi API đổi hoặc bật R8).
//
// "destroy" BẮT BUỘC có mã transaction 16777114 (xem javadoc bindUserService
// trong Shizuku.java): unbind không giết được service, destroy() phải tự
// dọn dẹp rồi gọi System.exit(0).
interface IShellService {
    // Chạy 1 lệnh trên shell thường trực, trả output (đã trim).
    // Trả null khi shell lỗi/chết/timeout — client tự fallback sang reflection.
    // AIDL bắt gán id cho TẤT CẢ method nếu 1 method có id: exec = 1 (mặc định),
    // destroy = 16777114 theo javadoc bindUserService.
    String exec(String command, long timeoutMs) = 1;
    void destroy() = 16777114;
}
