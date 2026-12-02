# Battery Power Monitor v3.9 (P1: MVVM + Room + DataStore, R8 + unit test)

## Có gì mới ở v3.9 (xử lý các hạng mục P1 trong file audit thương mại hóa v3.7)

**Tách kiến trúc MVVM + Room + DataStore (P1-1):**
- `MainActivity.kt` 4.341 dòng tách thành các package dưới `com.jasondam.batterypowermonitor`: `data/` (Room + SettingsStore), `domain/` (logic thuần túy), `engine/` (TelemetryRepository, PrivilegedTelemetryEngine, shell Shizuku/Root, ChargingMonitorService), `ui/` (ViewModel + composables). `MainActivity.kt` chỉ còn entry point + theme + tạo ViewModel; không xóa file nào.
- **Room** (`AppDatabase`, `SessionEntity`/`SampleEntity`, `SessionDao`): lịch sử phiên sạc + tối đa 120 mẫu/phiên (đúng số mẫu UI chart giữ; export đầy đủ từng giây vẫn nằm trong CSV). Migration 1 lần lúc mở app lần đầu: đọc chuỗi JSON cũ (`saved_sessions_v3_json` trong SharedPreferences), chèn vào Room, rồi xóa key — JSON hỏng thì bỏ qua, lỗi chèn thì thử lại lần sau.
- **DataStore Preferences** (`SettingsStore`): lưu bền chế độ đặc quyền, auto-record, khoảng refresh, củ sạc tham chiếu (theo modelCode), số cell + bù áp tay, kết quả hiệu chuẩn dòng. Migration 1 lần từ SharedPreferences cũ (đánh dấu `settings_migrated`, xóa key cũ sau khi chép). Sau migration, SharedPreferences cũ trống hoàn toàn. Lưu ý: DataStore/Room đọc bất đồng bộ nên UI nhận giá trị mặc định trước rồi cập nhật khi dữ liệu bền về (khác v3.8 đọc sync trong `onCreate`).
- **Domain thuần túy** (không `android.*`, unit test được): `UnitNormalizers` (chia thẳng 1e6), `ProbeOutputParser` (gom 2 khối parse Shizuku/Root trùng nhau thành 1 hàm + nhãn `dumpsys_negotiated`), `PowerFormulas` (`P_bat = V_tổng × I`, bù áp, nhận diện 1S/2S), `CurrentUnitCalibrator` (học scale/dấu dòng từ `CHARGE_COUNTER`, đồng hồ chích được để test), `CsvUtils` (RFC 4180), `ProtocolDetection` (suy luận chuẩn sạc, chuyển nguyên vẹn khỏi catalog).
- **ViewModel** (`BatteryMonitorViewModel : AndroidViewModel`): facade mỏng — UI chỉ nói chuyện với ViewModel, state là StateFlow từ repo, action chuyển xuống repo. Repo khởi tạo trong `ViewModel.init`; `ChargingMonitorService.onCreate` cũng gọi `TelemetryRepository.init` (idempotent) để service chạy độc lập vẫn có repo.
- Hành vi đo lường giữ nguyên v3.8: FGS chỉ chạy khi sạc/ghi (UI poll sticky `ACTION_BATTERY_CHANGED` khi service chưa chạy), calibrator (≥30s, ≥3 mAh), `bindUserService` trước + reflection fallback, hệ số bù áp (1 tự động, 2 chỉ khi bật tay), CSV `BufferedWriter` + `csvEsc`, đồ thị 2 đường P_bat/P_vbus, catalog 29 mẫu, notification dùng `BuildConfig.VERSION_NAME`, nút xóa lịch sử có `AlertDialog`.

**Build Release, R8 + unit test (P1-2, một phần):**
- `versionCode` 14, `versionName` "3.9"; artifact CI đổi thành `BatteryPowerMonitor-v3.9-debug-apk`.
- **R8 chỉ bật ở bản release** (`isMinifyEnabled = true` + `proguard-rules.pro`): giữ `dev.rikka.shizuku.**` (reflection `Shizuku.newProcess`), `IShellService` + Stub/Proxy/Default (AIDL), `ShellUserService` / `ChargingMonitorService` / `MainActivity` (khai báo trong manifest), Room entity/DAO + data class domain. Debug giữ nguyên không minify.
- **Unit test JUnit4** (`app/src/test/...`, 38 test, chạy bằng `./gradlew testDebugUnitTest`): calibrator (học scale µA/mA + dấu đảo, đồng hồ giả), normalizer (trường hợp 40.000µA/µV của lỗi cũ), công thức P_bat + bù áp + nhận diện cell, protocol detection (cờ kernel PD/QC/dumpsys + ngưỡng công suất), `csvEsc`, parser probe. CI chạy test trước khi build debug, rồi build thêm release **không ký** (`assembleRelease`) để kiểm chứng R8, upload artifact thứ hai `BatteryPowerMonitor-v3.9-release-apk`.
- **Chưa làm (theo quyết định của anh):** không ký `.aab`, không keystore, không GitHub Secrets signing, không Crashlytics/Firebase. Không làm P2 (i18n, Dark Mode, cỡ chữ).

**Giới hạn còn lại (CI cần kiểm chứng):** Room/KSP sinh code (`AppDatabase_Impl`) và R8 chỉ được kiểm chứng thật khi CI build (kotlinc CLI không chạy KSP); `bindUserService` vẫn chưa test trên máy thật (Shizuku ẩn); calibrator cần 30–60s sạc đầu tiên để học theo máy.

## Có gì mới ở v3.8 (xử lý các hạng mục P0 trong file audit thương mại hóa v3.7)

**Định danh & Play Store:**
- `applicationId` đổi từ `com.example.batterypowermonitor` → `com.jasondam.batterypowermonitor` (đổi package + namespace + thư mục mã nguồn). **Cài mới hoàn toàn — máy đã cài bản cũ sẽ KHÔNG update đè lên được.**
- `targetSdk` / `compileSdk` 34 → **35**; `versionCode` 13.
- **Foreground Service chỉ chạy khi đang sạc hoặc đang ghi phiên đo** (trước đây tự chạy ngay khi mở app, `START_STICKY` chạy nền vô hạn). Khi app mở mà service chưa chạy, UI poll nhẹ sticky `ACTION_BATTERY_CHANGED` mỗi 1s để vẫn hiện số liệu khi rút sạc; cắm sạc (hoặc bấm ghi tay) thì service mới khởi động; rút sạc + không ghi thì service tự dừng sau 3 tick. Lưu ý: cắm sạc lúc app chưa từng mở thì không tự ghi — mở app 1 lần rồi cắm sạc (hoặc để service đang chạy) mới ghi tự động.
- **Privacy Policy** mới: `PRIVACY.md` (chưa có URL công khai — đăng lên GitHub Pages của repo rồi điền link vào Play Console).
- Số phiên bản đồng bộ qua `BuildConfig.VERSION_NAME` (tiêu đề notification); label app bỏ số phiên bản; tên artifact CI đổi thành `BatteryPowerMonitor-v3.8-debug-apk`.

**Vá 5 lỗi logic đo lường:**
1. **2S nhân đôi (lần 2):** tách *cấu trúc pin* (1S/2S) khỏi *hệ số bù điện áp* — V_bat đã là tổng áp nên `P_bat = V_tổng × I`, không nhân số cell. Chỉ khi máy 2S báo áp 1 cell (~4V) thì người dùng bật tay toggle "Bù áp ×2" (chỉ hiện khi đang 2S). Lựa chọn cell + hệ số bù được lưu lại khi khởi động lại.
2. **Sai đơn vị µA/mA:** bỏ ngưỡng cứng 50.000 — `CURRENT_NOW` hiệu chuẩn 1 lần theo máy bằng cách so dòng thô với delta `CHARGE_COUNTER` (µAh) trong lúc sạc (học scale µA/mA + dấu đảo, nhớ vào SharedPreferences; trước khi học xong thì theo hợp đồng AOSP: µA, dương khi sạc). `normalizeUnitToAmp/Volt` đổi sang chia thẳng 1e6 (mọi nguồn sysfs/dumpsys đều là µV/µA theo hợp đồng). `accumulatedMah` bỏ `abs()` — xả ròng trừ vào tổng.
3. **Ghi thủ công tự dừng + race:** thêm cờ `_isManualSession` — phiên ghi tay (kể cả đo xả) không bị auto-stop khi rút sạc, và vẫn ghi mẫu lúc xả. Mọi thao tác đổi state phiên ghi bọc `synchronized(sessionLock)` (UI thread + service loop IO). `onDestroy()` của service giờ finalize phiên đang ghi + hủy shell.
4. **Root kẹt timeout + reflection Shizuku:** `RootShellSession` thường trực (mirror `ShizukuShellSession`: 1 process `su`, nonce marker, timeout thật, xả stderr) thay cho spawn `su -c` mỗi giây; probe Root cache 2s/lần như Shizuku. **Shizuku chuyển sang `bindUserService()` chính thức** (`ShellUserService : Service` + `IShellService.aidl` với `destroy() = 16777114`, shell `sh` thường trực trong tiến trình server) — đã kiểm chứng javadoc chính thức; đường reflection cũ giữ làm fallback khi bind chưa xong/lỗi. Cần test trên máy thật (Shizuku ẩn) trước khi coi là xong.
5. **CSV + đồ thị:** 1 `BufferedWriter` giữ mở suốt phiên (flush mỗi 10 mẫu, đóng khi finalize) thay vì mở/đóng file mỗi mẫu; escape dấu `"` theo RFC 4180. Đồ thị tách 2 đường **P_bat (xanh)** và **P_vbus (cam)** kèm nhãn trục Y (W) + trục X (60 mẫu gần nhất) + chú thích màu.

**Làm sạch nội dung & ảnh:**
- Viết lại copy catalog trung lập (bỏ "đừng ghi GaN", "ảnh do anh Jason cung cấp", "ngoại lệ theo yêu cầu", "do anh Jason đính chính").
- Xóa toàn bộ 29 ảnh hotlink CDN hãng; catalog dùng vector nội bộ `ic_charger_generic.xml` tô màu theo hãng. Xóa dependency Coil + quyền `INTERNET` (app không còn dùng mạng).
- Nút "Xóa sạch lịch sử & File CSV" giờ hỏi xác nhận bằng `AlertDialog` trước khi xóa.

**Giới hạn còn lại (cần test trên máy thật):** `bindUserService` chưa được test trên máy (Shizuku ẩn của anh); calibrator đơn vị cần 30–60s sạc đầu tiên để học theo máy; máy 2S báo áp 1 cell cần bật toggle bù áp tay; `normalizeUnitToAmp/Volt` giả định mọi node sysfs trả µV/µA (node nào trả mA/mV sẽ đọc nhỏ hơn 1000 lần — chưa gặp).

## Có gì mới ở v3.7 (sửa P_bat nhân đôi + ghi áp đàm phán vào CSV, theo log sạc ngày 10/11)

**Vấn đề:** log sạc PD 49 phút (23% → 54%) cho thấy P_bat trung bình 21,6W trong khi P_Vbus chỉ 13,1W — công suất ra khỏi pin không thể lớn hơn công suất vào từ củ sạc.

**Nguyên nhân:**
- App đang để 2S nên `P_bat = V_bat × I_bat × 2`, nhưng Nothing Phone (2a) Plus là pin 1S: V_bat đọc được 3,70–4,10V là dải điện áp của 1 cell (pin 2S sẽ báo ~7,4–8,8V). Tính đúng (1S) thì P_bat ~10,8W < 13,1W — hợp lý.
- I_Bus kẹt cứng 2,975A ở 99,9% số mẫu — đó là giới hạn dòng đàm phán, không phải dòng đo thực.
- V_Bus sysfs chỉ ~4,4V (bám V_bat +0,39V, là node hạ áp sau củ sạc) nên không phân biệt được củ sạc đàm phán 5V hay 9V PDO — log cũ không ghi áp đàm phán.
- Sạc chậm (0,63%/phút so với ~2,2%/phút ở 45W) là thật: củ sạc chỉ đàm phán PD 5V/3A ~13–15W. Nhiệt độ 30–34,7°C nên không phải do nóng mà bóp dòng.

**Cách sửa:**
- **Tự nhận diện số cell theo V_bat:** V_bat < 5V → 1S; ≥ 5V → 2S. Chạm tay chọn 1S/2S thì lựa chọn đó thắng trong phiên (không bị auto-detect ghi đè). Ghi chú auto-detect hiển thị dưới nút chọn.
- **CSV thêm 2 cột cuối `Ap_Dam_Phan(V)`, `Dong_Dam_Phan(A)`** — lấy từ dumpsys "Max charging voltage/current" (cả chế độ Root lẫn Shizuku). Lần sau nhìn log là biết ngay củ sạc đàm phán 5V hay 9V.
- I_Bat tích phân cao hơn mức pin ~42% (2.196 mAh so với 1.550 mAh) — khả năng do máy đang dùng lúc test (dòng sạc tổng gồm cả tải hệ thống); chưa sửa trong bản này, cần test lại màn hình tắt để khẳng định.

## Có gì mới ở v3.6 (sửa lỗi "Shizuku chưa chạy" khi Shizuku đang ẩn, theo báo cáo ngày 09/11)

**Vấn đề:** anh Jason đã hide Shizuku (tính năng Hide đổi tên package, vd. `moe.shizuku.privileged.api` → `...api.x7k9p`, để app ngân hàng không phát hiện) và không muốn un-hide. App vẫn báo "Shizuku chưa chạy" và đòi mở app Shizuku — mà icon launcher đã mất nên không mở được.

**Nguyên nhân:** `Shizuku.pingBinder()` chỉ trả về true/false, không phân biệt được "chưa cài" với "đã cài nhưng server chưa chạy". Mọi cách kiểm tra dựa trên tên package gốc đều mù khi package đã đổi tên.

**Cách sửa (dùng đoạn mã anh Jason cung cấp):** tra cứu quyền `moe.shizuku.manager.permission.API_V23` trong PackageManager (`getPermissionInfo`) để tìm package Shizuku hiện tại — bảng đăng ký quyền vẫn biết package nào khai báo quyền này dù tên đã đổi. Từ đó app phân biệt 4 trạng thái: chưa cài / đã cài nhưng server chưa chạy / chưa cấp quyền / sẵn sàng.
- **Nút "Mở Shizuku" mới:** hiện khi đã cài nhưng server chưa chạy — mở app Shizuku bằng explicit intent theo đúng package hiện tại (không cần icon launcher, không cần un-hide); nếu không có launch intent thì fallback sang trang App info trong Cài đặt.
- Khi server đã chết thì shell thường trực của v3.5 cũng được hủy hẳn để lần sau mở shell mới sạch.
- Report lỗi lúc Shizuku chưa sẵn sàng giờ mang `isPrivilegeGranted = false` (trước đây v3.5 để true) nên trạng thái hiện màu vàng và đúng nút hành động, thay vì xanh như đang đo tốt.

**Giới hạn cần biết:** đoạn tra cứu chỉ giúp *tìm* Shizuku đang ẩn và *mở* nó để khởi động lại server — server vẫn phải chạy thì app mới đo được VBUS. Nếu bấm "Mở Shizuku" mà không mở được gì (package bị disable ở mức hệ thống, khác với kiểu hide đổi tên), app sẽ mở trang tải Shizuku; lúc đó anh báo lại giúp Bé xem anh hide bằng cách nào.

## Có gì mới ở v3.5 (sửa lỗi ngắt Shizuku liên tục, theo ảnh anh Jason gửi 08/11)

**Triệu chứng:** cùng 1 củ sạc, cùng 1 phút, lúc đọc được VBUS 4,61V × 0,50A (= 2,31W, "XÁC THỰC QUA ADB"), lúc lại "(Không nhận được phản hồi từ tiến trình shell)" rồi rơi về "ƯỚC TÍNH TỪ P_BAT"; mục thông số truy xuất còn hiện "Đã tắt ở chế độ Phổ thông" dù header vẫn ghi chế độ 2.

**Nguyên nhân gốc (trong code v3.4):**
- Mỗi lần đo (1 giây/lần) app spawn 1 tiến trình shell MỚI qua Shizuku để chạy `dumpsys battery` — mỗi lần là 1 giao dịch binder + 1 phiên shell adbd mới qua Wi-Fi, chỉ cần 1 lần hiccup là lần đó chết, dù binder Shizuku vẫn sống ("Đã kết nối Shizuku: ADB Shell (UID 2000)").
- `readText()` chờ tới khi process đóng stdout — KHÔNG có timeout thật; `waitFor(1500ms)` đặt SAU `readText()` nên vô tác dụng. Shell kẹt thì cả vòng đo đứng im; stderr không ai xả nên còn có thể deadlock. Process kẹt không bị destroy nên xác shell tồn đọng, lần sau càng dễ fail.
- Một lần đọc lỗi là toàn bộ VBUS về null, chẩn đoán lật từ "XÁC THỰC QUA ADB" sang "ƯỚC TÍNH TỪ P_BAT"; report lỗi dùng nhầm giá trị mặc định của chế độ Phổ thông nên nhìn như app tự nhảy chế độ.

**Cách sửa:**
- **Shell thường trực:** mở 1 phiên `sh` qua Shizuku và tái dùng cho mọi lần đo (gửi lệnh qua stdin, đọc tới marker có nonce, timeout thật 3s). Shell kẹt/chết thì hủy hẳn và mở lại, có backoff 2s → 4s → 8s. Nếu mở shell thường trực không được, dự phòng spawn 1 lần nhưng có timeout thật + xả stderr + destroy khi quá hạn.
- **Giữ số đo cuối:** một lần đọc lỗi không xóa VBUS — giữ report tốt cuối cùng tối đa 60s, ghi rõ lý do lỗi + số lần lỗi liên tiếp + số giây từ lần đo cuối.
- **Probe VBUS 2s/lần** (P_bat vẫn 1s/lần): giá trị đàm phán thay đổi chậm, `dumpsys` nặng, không cần 1Hz.
- **Nhãn trung thực:** IBUS lấy từ dumpsys "Max charging current" là GIỚI HẠN đàm phán, không phải dòng thực tế tức thời — UI giờ ghi "giới hạn đàm phán". (Bằng chứng: P_bat 2,61W từng lớn hơn P_vbus 2,31W, điều không thể xảy ra nếu cả hai đều là công suất thực.)

**Anh cần chỉnh thêm trong app Shizuku (ảnh 7):** các mục "Bắt đầu khi khởi động", "Chó canh gác", "Chế độ TCP" của anh đã bật đúng — chỉ cần **TẮT "Auto-disable USB debugging"**: đang bật thì mỗi lần Shizuku dừng, USB debugging bị tắt theo, Shizuku không tự khởi động lại được nữa. Lưu ý: sau khi khởi động lại máy, Wireless Debugging mất pairing nên phải mở Shizuku bấm Start lại 1 lần — đó là giới hạn của Android, app giờ chỉ còn giữ số đo cuối trong lúc chờ anh bấm lại.

## Có gì mới ở v3.4 (theo yêu cầu ngày 24/10, sau v3.3.1)

- **Bố cục quay về V2** (khôi phục từ commit v2.0 72486bd): Scaffold với header trên cùng chứa tiêu đề "Battery Power & Charger Analyzer", pill REC/STANDBY và TabRow 3 tab; nội dung chỉ 1 cột duy nhất trên mọi màn hình.
- **Bỏ hẳn**: cửa sổ song song tablet/landscape (split-window) của v3.2, thanh công cụ Aqua overlay nổi của v3.3, nền graphite tối.
- **Chủ đề sáng**: nền xám nhạt `#F1F5F9`, card trắng viền xám nhạt + bóng mờ nhẹ + dải accent 3px ở mép trên, chữ tối (tiêu đề `#0F172A`, chữ phụ slate), xanh lá/xanh dương đậm hơn để đọc được trên nền sáng.
- **Chức năng giữ nguyên v3.3.1**: 3 chế độ quyền (Normal/Shizuku/Root), catalog 29 mẫu, tách P_bat/P_vbus, Foreground Service + CSV streaming, chia sẻ/xóa CSV. Không đổi logic đo, chỉ đổi bố cục + màu sắc.
- Lưu ý: tên hàm `AquaSkeuoCard` / `AquaSegmentButton` vẫn giữ nguyên trong code để khỏi đổi ~30 nơi gọi, nhưng ruột đã là card sáng.



## Có gì mới ở v3.3.1 (sửa theo yêu cầu ngày 24/10, sau commit v3.3)

- **Catalog: bỏ CMF Power 65W GaN** theo yêu cầu (không còn trong dữ liệu, bộ lọc hãng cũng bỏ "CMF by Nothing").
- **Nothing Power 45W:** ảnh đổi sang URL do anh Jason cung cấp: `https://cdn.shopify.com/s/files/1/0586/3270/0077/files/0000s_0002_power-45w-in.png`.
- **Baseus GaN2 Lite:** mã đính chính thành **CCGAN65US** (trước đó ghi nhầm CGAN65US).
- **Icon mới:** nền trắng, củ sạc cách điệu thành nhân vật QC (kiểm tra chất lượng) giúp nhận biết củ sạc tốt — file PNG trong `bpm-v33-icon-white-qc.zip`, vẫn cần copy tay vào repo (xem mục 2).

## Có gì mới ở v3.3

1. **Phong cách thiết kế Skeuomorphism + Aqua (thay hẳn Liquid Glass)**:
   - Thanh công cụ Aqua kiểu macOS X: chrome sáng, dải gloss, segmented control gel, đèn LED trạng thái REC.
   - Panel nội dung graphite chải xước tĩnh (không còn orb chuyển động), viền bevel sáng trên / tối dưới, bóng đổ thật, ô số kiểu LCD lõm.
   - Điều hướng giữ nguyên 3 tab + cửa sổ song song trên tablet/xoay ngang, nhưng nút chuyển tab nay là segmented control Aqua; rãnh phân tách 2 cửa sổ là rãnh kim loại (groove) thay cho dải sáng.
   - Dấu ấn thiết kế của Bé: chrome Aqua sáng + panel graphite tối (như một máy đo để bàn: vỏ chrome, mặt máy tối), để chữ sáng sẵn có trong app vẫn đọc được.
2. **Icon app**: anh Jason đã tự thêm icon QC nền trắng vào repo ngày 24/10 (commit 51e5fe6, "Add iCon App" + manifest icon/roundIcon), nên v3.4 không động tới icon nữa.
3. **Catalog củ sạc: từ 15 lên 29 mẫu** (sau khi bỏ CMF ở v3.3.1):
   - Mới: Anker (A121D 45W, A2688 100W, A2697 140W), Samsung (EP-T2510 25W, EP-T4511 45W, EP-T6010 60W), Cuktech (15 140W, 10 Ultra 120W, A15C 65W), Ugreen (Nexode Pro 100W, Nexode Pro 160W, Nexode Air 65W), Nothing Power 45W, Baseus GaN2 Lite C+U 65W (mã đính chính: CCGAN65US).
   - Quy tắc ghi chú trong code: IC chưa có teardown thì ghi "Chưa công bố teardown", PPS chưa có dải APDO thì ghi "Chưa xác minh", kích thước khác nhau theo vùng thì ghi rõ biến thể đã chọn.
   - Lưu ý phạm vi, đọc kỹ trước khi dùng số liệu: củ Nothing 45W ra mắt 2022 (ngoài khung 3 năm, giữ vì là củ Nothing duy nhất); CMF 65W là thương hiệu con của Nothing, ra mắt 26/09/2023; năm ra mắt Samsung EP-T4511 chưa xác minh chính thức; Baseus CGAN65US chưa xác minh công khai (alias đã xác minh: CCGAN2L-B01/B02, 2022); ảnh CMF lấy từ trang support chính thức CMF (không phải ảnh cắt nền sản phẩm), ảnh Nothing lấy từ trang chính thức nothing.tech; mã model của cả 2 mẫu này đều chưa xác minh (các shop ghi mâu thuẫn).
   - Bộ lọc hãng trong tab tra cứu đã cập nhật đủ 9 hãng + "Tất cả" (đã bỏ CMF). Củ tham chiếu mặc định vẫn là Belkin WCA013 (index 8, không đổi vì mẫu mới chèn sau mẫu cũ).

## Chế độ vận hành (không đổi từ v3.2)

- Chế độ 1 Phổ thông (API Android), chế độ 2 ADB qua Shizuku, chế độ 3 Root (`su -c`).
- Foreground Service + ghi CSV streaming, chia sẻ/xóa CSV qua FileProvider.
- Công suất tách riêng P_bat (V_bat × I_bat × số cell 1S/2S do người dùng chọn) và P_vbus (VBUS × IBUS khi đọc được sysfs), nhãn kernel-verified vs suy luận riêng.
