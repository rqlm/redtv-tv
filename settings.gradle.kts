pluginManagement {
    repositories {
        maven("https://maven.aliyun.com/repository/gradle-plugin")
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/public")
        gradlePluginPortal()
        google()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/public")
        google()
        mavenCentral()
    }
}

// ── 构建 JVM 闸门（ZX-1，2026-10-15 用户裁定方案 A）───────────────────────────
// 本仓钉 JDK 17 + Gradle 8.7，钉的是**版本**不是路径：org.gradle.java.home 已不入库，
// 每台机器把自己的 JDK 17 写进 ~/.gradle/gradle.properties 或 JAVA_HOME。
// 出处：09-20 两次事故（AS 自动升 wrapper；AS 用自带高版本 JDK 起 daemon 产出坏包）。
// 诚实边界：它拦得住「Gradle 起来了但 JVM 不是 17」；若某个 JVM 高到 Gradle 8.7 自己都跑不起来，
// 它会先以自己的方式失败——两条路都是当场拦死，不存在静默出坏包。
val buildJvmVersion = System.getProperty("java.version")
val buildJvmMajor = buildJvmVersion.removePrefix("1.").substringBefore('.').toIntOrNull()
if (buildJvmMajor != 17) {
    error(
        "构建须钉 JDK 17，当前 Gradle 跑在 java.version=$buildJvmVersion 上。" +
            "补救：把 JDK 17 的路径写进仓库外的 ~/.gradle/gradle.properties 的 org.gradle.java.home，" +
            "或在 Android Studio 的 Settings > Build Tools > Gradle > Gradle JVM 里选 17。" +
            "高版本 JVM 上 Gradle 8.7 + AGP 8.2.2 的产物不可信，不接受。"
    )
}

rootProject.name = "redtv-tv"
include(":app")
// 训练器只在电脑上跑，不参与打包
include(":tools:trainer")
