# BatteryPowerMonitor v3.9 — R8 / ProGuard rules (chỉ bản release).
# Giữ lại những gì R8 không được đổi tên/xóa, vì code gọi tới chúng bằng
# reflection, AIDL, manifest, hoặc Room sinh code từ annotation:
#
# - dev.rikka.shizuku.**: Shizuku.newProcess được gọi qua reflection
#   (fallback khi bindUserService chưa nối xong) — đổi tên là gãy.
# - IShellService (+ Stub/Proxy/Default): AIDL sinh Stub/Proxy theo tên;
#   R8 đổi tên sẽ làm ShizukuUserServiceClient và ShellUserService không
#   khớp transact code.
# - ShellUserService / ChargingMonitorService / MainActivity: khai báo trong
#   AndroidManifest.xml — R8 không được xóa hay đổi tên.
# - Room entity/DAO: Room sinh *_Impl từ annotation @Entity/@Dao lúc build;
#   giữ field + constructor để mapping cột không lệch.
# - ChargerSpecProfile / BatteryTelemetry / LogSample / ChargingSessionRecord:
#   data class dùng khắp UI + repo; giữ để tránh lỗi serialize/mapping lạ.

# v3.9.1: package Java thật của Shizuku là rikka.shizuku.* ("dev.rikka" chỉ là
# group Maven) — rule cũ không giữ được gì, làm gãy reflection newProcess ở release.
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }

-keep class com.jasondam.batterypowermonitor.IShellService { *; }
-keep class com.jasondam.batterypowermonitor.IShellService$* { *; }

-keep class com.jasondam.batterypowermonitor.engine.ShellUserService { *; }
-keep class com.jasondam.batterypowermonitor.engine.ChargingMonitorService { *; }
-keep class com.jasondam.batterypowermonitor.engine.FloatingHudService { *; }
-keep class com.jasondam.batterypowermonitor.MainActivity { *; }

-keep class com.jasondam.batterypowermonitor.data.SessionEntity { *; }
-keep class com.jasondam.batterypowermonitor.data.SampleEntity { *; }
-keep class com.jasondam.batterypowermonitor.data.SessionDao { *; }
-keep class com.jasondam.batterypowermonitor.data.AppDatabase { *; }

-keep class com.jasondam.batterypowermonitor.domain.ChargerSpecProfile { *; }
-keep class com.jasondam.batterypowermonitor.domain.BatteryTelemetry { *; }
-keep class com.jasondam.batterypowermonitor.domain.LogSample { *; }
-keep class com.jasondam.batterypowermonitor.domain.ChargingSessionRecord { *; }
