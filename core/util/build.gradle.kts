// L4 阶段 B：网络/日志基础层拆成独立 Android library。
// 只收 data/spider 真正消费的 7 个文件（HttpClient/NetworkMonitor/CertTrust/RedLogger/
// LogSafe/PerfLog/ErrorClassifier）；ImageLoaderConfig、PlayerDiagnostics、
// BatteryExemptionPlan、ByteFormat 属 UI/播放侧，留在 app。
// 包名保持 com.redtv.tv.core.util 不变，所有 import 原样可用。
//
// 插件挂载走根 buildscript classpath（离线仓没有 com.android.library 的 plugin marker），
// 与 :tools:trainer / :core:common 同一手法。
apply(plugin = "com.android.library")
apply(plugin = "org.jetbrains.kotlin.android")

configure<com.android.build.gradle.LibraryExtension> {
    namespace = "com.redtv.tv.core.util"
    compileSdk = 34

    defaultConfig {
        minSdk = 21
    }

    // RedLogger 的 BuildConfig.DEBUG 闸门：原来吃 app 的 com.redtv.tv.BuildConfig，
    // 拆模块后改吃本模块自己的（debug 构建变体恒随消费者 app 对齐，语义不变）
    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // P2 测试归位（2026-12-18）：本模块单测迁回自有 test 源集；mockk 打桩 android.util.Log 时
    // 未桩调用需要能回默认值。
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

// apply(plugin=…) 路线没有 kotlinOptions 顶层访问器，按任务类型设（与 :core:common 同法）
tasks.withType(org.jetbrains.kotlin.gradle.tasks.KotlinCompile::class.java).configureEach {
    kotlinOptions.jvmTarget = "17"
}

dependencies {
    // HttpClient 用 OkHttp、NetworkMonitor 用 coroutines flow——api 暴露给 spider（阶段 D）
    // 与 app 传递可见，避免每个消费方重复声明
    "api"(libs.com.squareup.okhttp3.okhttp)
    "api"(libs.org.jetbrains.kotlinx.kotlinx.coroutines.android)

    // P2 测试归位（2026-12-18）：CertTrust/ErrorClassifier/HttpClient/LogSafe/NetworkMonitor/PerfLog/
    // RedLogger 的单测从 app 迁回本模块。
    "testImplementation"(libs.junit.junit)
    "testImplementation"(libs.io.mockk.mockk)
    "testImplementation"(libs.org.jetbrains.kotlinx.kotlinx.coroutines.test)
}
