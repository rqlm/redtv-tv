package com.redtv.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 构建配置可移植性守卫（ZX-1，2026-10-15 用户裁定方案 A）。
 *
 * 钉的是**版本**，不是本机路径：Gradle 仍钉 8.7、JDK 仍钉 17，但表达方式换成
 * 「官方分发地址 + 分发包 SHA-256」+「settings 起手闸门」，这样换一台机器 clone 下来
 * 不用先改两行绝对路径才点得着火。
 *
 * 每条都读仓库里的真文件（跟 BlockedRowsSqlTest 同一套源码守卫路子），所以它测的是
 * 出货仓库的当前状态，不是某个常量。工作目录按 Gradle 起在哪个模块分两种，路径两试。
 */
class BuildConfigPortabilityTest {

    private fun repoFile(rel: String): File =
        listOf(rel, "../$rel").map { File(it) }.firstOrNull { it.isFile }
            ?: error("找不到 $rel——守卫失效（测试须从 app 模块或仓库根跑）")

    /** .properties 里的 `\:` `\=` 是转义，读值时先剥掉反斜杠再比 */
    private fun prop(text: String, key: String): String? =
        text.lineSequence()
            .map { it.trimStart() }
            .filter { !it.startsWith("#") && it.startsWith("$key=") }
            .lastOrNull()
            ?.substringAfter("=")?.trim()?.replace("\\", "")

    private val wrapper = repoFile("gradle/wrapper/gradle-wrapper.properties")
    private val gradleProps = repoFile("gradle.properties")
    private val settings = repoFile("settings.gradle.kts")

    @Test
    fun `分发包走官方地址并且版本钉在 8 7`() {
        assertEquals(
            "distributionUrl 必须是官方地址且版本钉死 8.7（数字变了就是有人在升/降 wrapper，本仓不接受；" +
                "指回 file:/// 本机路径则换机器即挂）",
            "https://services.gradle.org/distributions/gradle-8.7-bin.zip",
            prop(wrapper.readText(Charsets.UTF_8), "distributionUrl")
        )
    }

    @Test
    fun `分发包钉住官方公布的 SHA-256`() {
        assertEquals(
            "官方 gradle-8.7-bin.zip 的 SHA-256（本机 zip 与 services.gradle.org 的 .sha256 逐字符对过）",
            "544c35d6bd849ae8a5ed0bcea39ba677dc40f49df7d1835561582da2009b961d",
            prop(wrapper.readText(Charsets.UTF_8), "distributionSha256Sum")?.lowercase()
        )
    }

    @Test
    fun `入库的 gradle 属性不写死 JDK 绝对路径`() {
        val text = gradleProps.readText(Charsets.UTF_8)
        val live = text.lineSequence()
            .map { it.trimStart() }
            .filter { !it.startsWith("#") && it.startsWith("org.gradle.java.home=") }
            .toList()
        assertTrue(
            "org.gradle.java.home 只能留在各机器自持的 ~/.gradle/gradle.properties 里" +
                "（写进仓库=换机器/换 JDK 补丁号即挂）。JDK 17 这件事由 settings 起手闸门守着。当前多出的行：$live",
            live.isEmpty()
        )
    }

    @Test
    fun `settings 起手有 JDK 17 闸门`() {
        val text = settings.readText(Charsets.UTF_8)
        val at = text.indexOf("""System.getProperty("java.version")""")
        assertTrue(
            "settings.gradle.kts 起手必须读当前 JVM 版本并拦下非 17（本仓钉 JDK 17 是硬约束）",
            at >= 0
        )
        assertTrue(
            "拦停话术里必须写清「钉 JDK 17」和补救办法，否则换机器的人只知道崩了不知道改哪",
            text.contains("钉 JDK 17")
        )
        assertTrue(
            "闸门要抢在 include(\":app\") 之前——脚本评估阶段就拦，别等任务图建好",
            at < text.indexOf("include(\":app\")")
        )
    }

    @Test
    fun `入库构建文件里不出现本机绝对路径或用户名`() {
        val tracked = listOf(
            "build.gradle.kts", "settings.gradle.kts", "gradle.properties",
            "gradle/wrapper/gradle-wrapper.properties", "app/build.gradle.kts",
            "tools/trainer/build.gradle.kts", "gradlew", "gradlew.bat"
        )
        // 剥掉反斜杠后再找「单字母盘符 + 分隔符」：https:// 里的 s: 前一个字符是字母，不会误报
        val drive = Regex("(?<![A-Za-z0-9])[A-Za-z]:[\\\\/]")
        val hits = tracked.flatMap { name ->
            val text = repoFile(name).readText(Charsets.UTF_8).replace("\\", "")
            text.lineSequence().withIndex()
                .filter { (_, line) -> drive.containsMatchIn(line) || line.contains("Administrator") }
                .map { (i, line) -> "$name:${i + 1}: ${line.trim()}" }
                .toList()
        }
        assertTrue("这些行把仓库钉死在本机：\n${hits.joinToString("\n")}", hits.isEmpty())
    }
}
