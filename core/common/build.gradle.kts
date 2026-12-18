// L4 阶段 A：core.common 拆成独立纯 JVM 模块。
// 这一层 9 个文件零 Android 依赖（判据/归一/过滤模型/写闸），下游 data/spider/app 与
// :tools:trainer 都从这里取同一份口径——包名保持 com.redtv.tv.core.common 不变，
// 所有 import 原样可用。
//
// 插件挂载与 :tools:trainer 同一手法：离线仓里没有 org.jetbrains.kotlin.jvm 的
// plugin marker，plugins 块解析不到；走根 build.gradle.kts 的 buildscript classpath
// （kotlin-gradle-plugin 本体，已缓存）按 id 应用，不引任何新版本。
apply(plugin = "org.jetbrains.kotlin.jvm")

dependencies {
    // VideoNormalizer 的繁简归一；SynopsisGate（spider）也直接用 opencc4j，
    // 以 api 暴露，spider 经 implementation(project(":core:common")) 传递可见，不必重复声明。
    "api"(libs.com.github.houbb.opencc4j)
    // P2 测试归位（2026-12-18）：纯 JVM 判据/归一/过滤模型/写闸的单测迁回本模块自有 test 源集，
    // 不再寄居 core:spider（消除 NO-SOURCE 盲区）。
    "testImplementation"(libs.junit.junit)
}

// 与 trainer 同一坑：apply(plugin=…) 路线下 kotlin-scripting 残影在离线仓解析不到，
// 本模块全是普通 .kt，解析前摘掉。
configurations.matching { it.name.startsWith("kotlinCompilerPluginClasspath") }.configureEach {
    withDependencies {
        removeAll { d ->
            d.group == "org.jetbrains.kotlin" && d.name.startsWith("kotlin-scripting")
        }
    }
}

// jvmTarget 与 app 同钉 17（构建 JVM 闸门已保证 Gradle 跑在 JDK 17 上）。
// apply(plugin=…) 路线没有 kotlinOptions 顶层访问器，按任务类型设。
tasks.withType(org.jetbrains.kotlin.gradle.tasks.KotlinCompile::class.java).configureEach {
    kotlinOptions.jvmTarget = "17"
}
