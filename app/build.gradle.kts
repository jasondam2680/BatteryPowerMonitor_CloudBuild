plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.jasondam.batterypowermonitor"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.jasondam.batterypowermonitor"
        minSdk = 24
        targetSdk = 35
        versionCode = 19
        versionName = "3.12"
    }

    buildTypes {
        release {
            // v3.9 (P1-2): R8 chỉ bật ở bản release, kèm proguard-rules.pro
            // (giữ Shizuku reflection, IShellService AIDL, service/activity,
            // Room entity/DAO). Debug giữ nguyên không minify để dễ debug.
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        // v3.8: AGP 8.5.2 mặc định TẮT sinh BuildConfig (MainActivity dùng
        // BuildConfig.VERSION_NAME) — phải bật rõ, nếu không CI lỗi
        // "Unresolved reference: BuildConfig".
        buildConfig = true
    }
    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.06.00")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.3")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")

    // v3.9 (P1-1): Room (lịch sử phiên + mẫu đo) + DataStore Preferences
    // (cài đặt bền) + ViewModel (MVVM). Room dùng KSP để sinh code lúc build.
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.3")

    // v3.9 (P1-2): unit test cho logic thuần túy (domain) — JUnit4.
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlin:kotlin-test:1.9.24")
}
