import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

// L4 阶段 C：数据层（Room 实体/DAO/迁移/本地仓库）从 app 拆出。
// 与 :core:util 同一手法：离线仓没有 com.android.library / kotlin.android 的 plugin marker，
// 插件本体由根 build.gradle.kts 的 buildscript classpath 提供，这里按 id 应用。
apply(plugin = "com.android.library")
apply(plugin = "org.jetbrains.kotlin.android")
apply(plugin = "com.google.devtools.ksp")

configure<com.android.build.gradle.LibraryExtension> {
    namespace = "com.redtv.tv.core.data"
    compileSdk = 34

    defaultConfig {
        minSdk = 21
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // P2-5：主线程取库的 debug 断言需要 BuildConfig.DEBUG，故开 buildConfig。
    buildFeatures {
        buildConfig = true
    }

    // JVM 单测里 mockk 打桩 android.content.Context/SharedPreferences，未桩调用要能回默认值
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

tasks.withType<KotlinCompile>().configureEach {
    kotlinOptions.jvmTarget = "17"
}

// exportSchema = true 要有落盘目录才出得来 JSON；core/data/schemas/ 随源码入库，
// 是将来写 Migration 时的对账依据（改一次表结构就得有一份新旧 schema 可比）。
// apply(plugin) 路线没有 ksp{} 类型访问器，按类型取扩展。
extensions.configure<com.google.devtools.ksp.gradle.KspExtension> {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    // 判据/归一/过滤模型在 :core:common；Dtos 的公开签名里带 FilterModel 等类型，按 api 暴露
    "api"(project(":core:common"))
    // 网络/日志基础层只在实现内部使用（RedLogger/PerfLog/HttpClient）
    "implementation"(project(":core:util"))

    // LibraryBackup 用 ContextCompat 查存储权限；app 侧是经 activity-compose 传递进来的，
    // 拆成独立模块后必须自己声明。版本取离线缓存里已有的 1.12.0（与 app 实际解析到的一致）。
    "implementation"(libs.androidx.core.ktx)
    // LocalRepository 清封面缓存用 Coil.imageLoader；版本仍由 catalog 的 coilCompose 单一来源决定
    "implementation"("io.coil-kt:coil:" + libs.versions.coilCompose.get())
    // 离线仓对账：coil / core-ktx 的元数据里写的是低版本传递依赖（lifecycle 2.6.1、annotation 1.6.0…），
    // 那些 aar 在本机缓存里不存在（app 侧一直被 compose/activity 提升到 2.7.0）。这里显式钉到缓存已有的
    // 2.7.0，与 app 的实际解析结果一致——不引新版本，只是让 :core:data 独立解析时也落到同一版。
    "implementation"(libs.androidx.lifecycle.runtime)
    // 同一笔对账：annotation-jvm 1.6.0 / annotation-experimental 1.3.0 的产物本机没有，钉到已缓存的版本
    "implementation"(libs.androidx.annotation.jvm)
    "implementation"(libs.androidx.annotation.experimental)

    // Room：实体/DAO 类型直接出现在公开 API（LocalRepository 返回值、androidTest 直接用），按 api 暴露
    "api"(libs.androidx.room.runtime)
    "api"(libs.androidx.room.ktx)
    "ksp"(libs.androidx.room.compiler)

    "testImplementation"(libs.junit.junit)
    "testImplementation"(libs.io.mockk.mockk)
    "testImplementation"(libs.org.jetbrains.kotlinx.kotlinx.coroutines.test)
    // 守卫测试要直接读预置片库（Redtv assets/redtv.db），Room 在 JVM 侧没有可用驱动
    "testImplementation"(libs.org.xerial.sqlite.jdbc)
}

// 离线仓对账（续）：coil 的元数据把 androidx.collection:collection 钉在 1.2.0，而这个坐标的产物
// 本机从未下载过——app 侧一直接的是 KMP 产物 collection-jvm:1.4.0。把坐标换到已缓存的同一份实现，
// 版本与 app 实际解析结果一致（不是降级，也不引新库）。
configurations.configureEach {
    resolutionStrategy.dependencySubstitution {
        substitute(module("androidx.collection:collection"))
            .using(module("androidx.collection:collection-jvm:1.4.0"))
        // Room 的 JVM 测试运行时链上会请求 listenablefuture:1.0（空壳 jar），本机缓存里只有
        // Guava 生态通用的 9999.0-empty-to-avoid-conflict-with-guava 空壳——内容等价，换坐标即可。
        substitute(module("com.google.guava:listenablefuture"))
            .using(module("com.google.guava:listenablefuture:9999.0-empty-to-avoid-conflict-with-guava"))
    }
}
