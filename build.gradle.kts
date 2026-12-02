plugins {
    id("com.android.application") version "8.5.2" apply false
    id("org.jetbrains.kotlin.android") version "1.9.24" apply false
    // v3.9: KSP để Room sinh code (AppDatabase_Impl) lúc build — kotlinc CLI
    // không chạy KSP nên code nguồn không được tham chiếu các lớp *_Impl.
    id("com.google.devtools.ksp") version "1.9.24-1.0.20" apply false
}
