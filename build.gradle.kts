import org.gradle.api.tasks.testing.Test

// 离线仓库里只有 kotlin-gradle-plugin 本体、没有 org.jetbrains.kotlin.jvm 的 plugin marker，
// plugins 块按 id 解析会失败；改走 buildscript classpath（同一版本，不引新依赖）。
buildscript {
    // 此块没写 repositories{}：classpath 依赖实际靠 settings 的 pluginManagement.repositories
    // 兜底解析（离线可用，但来源是隐式的——别当成漏配仓库）。
    // R5 起版本统一从 libs.versions.kotlin 对账（与 plugins 块同源，避免一处改一处漏）。
    dependencies {
        classpath(libs.kotlin.gradle.plugin)
        // L4 阶段 B：离线仓里没有 com.android.library 的 plugin marker（apply false 也要解析它），
        // :core:util 走本 classpath 按 id 应用——AGP 本体已随 app 的 application marker 缓存，同源同版本
        classpath("com.android.tools.build:gradle:" + libs.versions.agp.get())
        // L4 阶段 C：:core:data 要做 Room 的 KSP 处理，ksp 插件也按 id 应用（本体已随 app 构建缓存）
        classpath("com.google.devtools.ksp:symbol-processing-gradle-plugin:" + libs.versions.ksp.get())
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
}

// mockk 在 JDK 9+ 默认禁止自附加，ByteBuddy 会改起一个外部进程完成 attach；
// 该子进程起不来时（受限环境/CI 无对应 JDK 可执行路径），测试类初始化直接失败，
// 同一批用例在 debug 变体绿、release 变体整类红。允许自附加后 attach 在测试 JVM 内完成，
// 与外界能否起子进程无关——这是跑全模块 test（含 release 变体）的前提。
subprojects {
    tasks.withType<Test>().configureEach {
        jvmArgs("-Djdk.attach.allowAttachSelf=true")
    }

    // P2-2 依赖锁定：锁定各子项目全部配置，生成 gradle.lockfile，依赖图可审计、可复现。
    // 本仓依赖全部钉版本（含版本目录收口），锁定不会引入动态版本漂移；升级依赖须显式改 lockfile。
    dependencyLocking {
        lockAllConfigurations()
    }
}
