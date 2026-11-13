package com.redtv.tv.core.data

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * M6 接口反转的守卫：`core.data` 主源码里不许再出现对 core.spider 的编译期引用
 * （import 或全限定名调用）。数据层要用采集侧能力，走 SpiderPorts 端口，
 * 实现与装配分别钉在 core.spider 与 ServiceLocator.init。
 *
 * 手法与 DatabaseCallSiteGuardTest 同一份：源码文本扫描、从模块根或仓库根跑。
 * 只认 `com.redtv.tv.core.spider` 这个包前缀形态——注释里光写"core.spider"四个字
 * 不算引用，别把解释反转来龙去脉的 KDoc 也拦下来。
 */
class SpiderDependencyGuardTest {

    private val appMain: File = listOf(File("src/main"), File("app/src/main"))
        .firstOrNull { it.isDirectory }
        ?: error("找不到 app 的 src/main，测试须从模块根或仓库根跑")

    @Test
    fun `core data 不再引用 core spider`() {
        val dataDir = File(appMain, "java/com/redtv/tv/core/data")
        assertTrue("core/data 目录不存在，守卫失效", dataDir.isDirectory)
        val offenders = dataDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filter { it.readText().contains("com.redtv.tv.core.spider") }
            .map { it.name }
            .toList()
        assertTrue(
            "core.data 里出现了 core.spider 的编译期引用（接口反转失守，改走 SpiderPorts 端口）: $offenders",
            offenders.isEmpty()
        )
    }
}
