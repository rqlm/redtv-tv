import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

// L4 阶段 D：采集器（抓取/解析/回填/Worker）从 app 拆出。
// 与 :core:util / :core:data 同一手法：离线仓没有 plugin marker，插件按 id 从根 buildscript classpath 应用。
apply(plugin = "com.android.library")
apply(plugin = "org.jetbrains.kotlin.android")

configure<com.android.build.gradle.LibraryExtension> {
    namespace = "com.redtv.tv.core.spider"
    compileSdk = 34

    defaultConfig {
        minSdk = 21
        // FilterModelSource 的唯一开关：随包模型是否参与过滤。取值口径与 app 原来的 buildConfigField 一致，
        // 仍由 -Pmod1.onnx=false 关闭；拆出后字段落在本模块的 BuildConfig 里（包名随 namespace）。
        val mod1Onnx = (project.findProperty("mod1.onnx") as String?)?.toBoolean() ?: true
        buildConfigField("boolean", "MOD1_ENABLED", mod1Onnx.toString())
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

tasks.withType<KotlinCompile>().configureEach {
    kotlinOptions.jvmTarget = "17"
}

// Room 的 JVM 链会请求 listenablefuture:1.0 与 androidx.collection 的 aar 变体，本机离线缓存只有
// 等价的多平台/空壳坐标——与 :core:data 同一处理，换坐标不换内容。
configurations.configureEach {
    resolutionStrategy.dependencySubstitution {
        substitute(module("androidx.collection:collection"))
            .using(module("androidx.collection:collection-jvm:1.4.0"))
        substitute(module("com.google.guava:listenablefuture"))
            .using(module("com.google.guava:listenablefuture:9999.0-empty-to-avoid-conflict-with-guava"))
    }
}

dependencies {
    // 判据/归一/过滤模型：FilterModel/Mod1Scorer 等出现在调用方可见的类型里，按 api 暴露
    "api"(project(":core:common"))
    // 网络/日志基础层：HttpClient/RedLogger 只在采集实现内部使用
    "implementation"(project(":core:util"))
    // M6 之后 spider → data 是单向依赖（端口在 data 侧定义，spider 只实现），这里按 api 暴露端口类型
    "api"(project(":core:data"))

    // 采集调度
    "implementation"(libs.androidx.work.runtime.ktx)
    // CMS/豆瓣响应解析（CmsFetcher 等直接用 Json/jsonArray）
    "implementation"(libs.org.jetbrains.kotlinx.kotlinx.serialization.json)
    // MOD-1 本地过滤模型推理
    "implementation"(libs.com.microsoft.onnxruntime.onnxruntime.android)

    "testImplementation"(libs.junit.junit)
    "testImplementation"(libs.io.mockk.mockk)
    "testImplementation"(libs.org.jetbrains.kotlinx.kotlinx.coroutines.test)
    "testImplementation"(libs.org.xerial.sqlite.jdbc)
    // WorkManager 的方法签名引用 ListenableFuture：打包时由媒体库带入的 Guava 提供，
    // 单测运行时没有，mockk 造 WorkManager 代理会因缺类失败（NoClassDefFoundError）。
    // 版本与本机 app 运行时解析到的 Guava 同源，只补测试期可见性。
    "testImplementation"("com.google.guava:guava:31.1-jre")
}
