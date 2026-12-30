package com.redtv.tv.feature.home

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * P2-4：首页/播放页 UI 结构与文案资源化守卫。
 *
 * 现状问题：HomeSections.kt 801 行超 700 红线；HomeFocusRestorer（约 356 行）留在 HomeScreen.kt 内；
 * 设置/播放页用户可见中文硬编码在源码里，无法低成本扩展语言。
 *
 * 拆分后不变量（源码守卫，同 PlayerRecompositionGuardTest 模式）：
 * 1. home/player 目录下所有 .kt 单文件 ≤700 行。
 * 2. HomeFocusRestorer 独立成 HomeFocusRestorer.kt，HomeScreen.kt 不再声明该类。
 * 3. 用户可见中文文案已迁入 strings.xml（源码里不再硬编码这些用户可见串）。
 */
class HomeUiStructureGuardTest {

    private val featureDir: File = listOf(
        File("src/main/java/com/redtv/tv/feature"),
        File("app/src/main/java/com/redtv/tv/feature")
    ).firstOrNull { it.isDirectory }
        ?: error("找不到 feature 源码目录，测试须从模块根或仓库根跑")

    private val homeDir = featureDir.resolve("home")
    private val playerDir = featureDir.resolve("player")

    /** 用户可见中文文案（第一批资源化目标）：必须出现在 strings.xml，源码里不再硬编码。 */
    private val userVisibleStrings = listOf(
        "加载中", "本剧已看完", "已暂停", "确定　暂停 / 播放", "左 / 右　快退 / 快进 15 秒", "上 / 下　换集",
        "按【确定】重试本集", "按【返回】返回选集", "正在为您找片源", "回到顶部",
        "网络已断开", "全部影视", "设置", "最新入库", "继续观看", "正在初始化片库",
    )

    @Test
    fun `home 与 player 目录下单文件不超过 700 行`() {
        val over = mutableListOf<String>()
        for (dir in listOf(homeDir, playerDir)) {
            for (f in dir.walkTopDown().filter { it.isFile && it.extension == "kt" }) {
                val n = f.readText().lineSequence().count()
                if (n > 700) over.add("${f.name}($n)")
            }
        }
        assertTrue("以下文件超过 700 行，未按分区拆分：$over", over.isEmpty())
    }

    @Test
    fun `HomeFocusRestorer 独立成文件`() {
        assertTrue("找不到 HomeFocusRestorer.kt", File(homeDir, "HomeFocusRestorer.kt").isFile)
        val screen = File(homeDir, "HomeScreen.kt").readText()
        assertFalse("HomeScreen.kt 里仍声明 HomeFocusRestorer，未拆出", screen.contains("class HomeFocusRestorer"))
    }

    @Test
    fun `用户可见中文已资源化到字符串资源`() {
        val strings = readStringsXml()
        val missing = userVisibleStrings.filter { !strings.contains(it) }
        assertTrue("这些用户可见中文未迁入 strings.xml：$missing", missing.isEmpty())
    }

    private fun readStringsXml(): String {
        val candidates = listOf(
            File("src/main/res/values/strings.xml"),
            File("app/src/main/res/values/strings.xml"),
        )
        val f = candidates.firstOrNull { it.isFile } ?: error("找不到 strings.xml")
        return f.readText()
    }
}
