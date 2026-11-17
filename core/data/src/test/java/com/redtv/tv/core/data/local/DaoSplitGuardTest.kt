package com.redtv.tv.core.data.local

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * P2-1：DAO 按域拆分守卫。
 *
 * 现状问题：Daos.kt 一个文件塞了 6 个 DAO 接口（652 行），单文件过大、域边界只靠命名。
 * 拆分后不变量：
 * 1. 每个 DAO 接口独占一个以自己命名的文件（VideoDao.kt 等）。
 * 2. local 包内单文件 ≤300 行（拆分验收线）。
 */
class DaoSplitGuardTest {

    private val localDir: File = listOf(
        File("src/main/java/com/redtv/tv/core/data/local"),
        File("core/data/src/main/java/com/redtv/tv/core/data/local")
    ).firstOrNull { it.isDirectory }
        ?: error("找不到 local 源码目录，测试须从模块根或仓库根跑")

    @Test
    fun `每个 DAO 接口都在以自己命名的独立文件里`() {
        val daos = listOf(
            "VideoDao", "PlayLineDao", "WatchProgressDao",
            "SourceSiteDao", "SourceCursorDao", "TargetDao"
        )
        for (dao in daos) {
            val f = File(localDir, "$dao.kt")
            assertTrue("缺少 $dao 的独立文件：${f.absolutePath}", f.isFile)
            val text = f.readText()
            assertTrue("$dao.kt 里没有 interface $dao", text.contains("interface $dao"))
        }
    }

    @Test
    fun `local 包内单文件不超过 300 行`() {
        val over = mutableListOf<String>()
        for (f in localDir.walkTopDown()) {
            if (f.isFile && f.extension == "kt") {
                val n = f.readText().lineSequence().count()
                if (n > 300) over.add(f.name)
            }
        }
        over.sort()
        assertTrue("以下文件超过 300 行，未按域拆分：$over", over.isEmpty())
    }
}