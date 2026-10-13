// 离线仓库里只有 kotlin-gradle-plugin 本体、没有 org.jetbrains.kotlin.jvm 的 plugin marker，
// plugins 块按 id 解析会失败；改走 buildscript classpath（同一版本，不引新依赖）。
buildscript {
    // 此块没写 repositories{}：classpath 依赖实际靠 settings 的 pluginManagement.repositories
    // 兜底解析（离线可用，但来源是隐式的——别当成漏配仓库）。
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:1.9.22")
    }
}

plugins {
    id("com.android.application") version "8.2.2" apply false
    id("org.jetbrains.kotlin.android") version "1.9.22" apply false
}
