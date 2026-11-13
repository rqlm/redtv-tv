package com.redtv.tv.core.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 封面替换表的自校验：表里的文件名就是 assets 里的图片，抄错一个名字老人看到的还是灰底 */
class CoverFixMigrationTest {

    @Test
    fun `校正表无重复键`() {
        val keys = CoverFixMigration.FIXES.map { "${it.title}|${it.year}" }
        assertEquals(keys.size, keys.distinct().size)
    }

    @Test
    fun `图片文件名唯一且为四位以内的数字`() {
        val files = CoverFixMigration.FIXES.map { it.file }
        assertEquals(files.size, files.distinct().size)
        for (file in files) {
            assertTrue("$file 不是 <video id>.jpg 形态", Regex("\\d{1,4}\\.jpg").matches(file))
        }
    }

    @Test
    fun `年份是四位数字`() {
        for (fix in CoverFixMigration.FIXES) {
            assertTrue("${fix.title} 年份异常: ${fix.year}", Regex("\\d{4}").matches(fix.year))
        }
    }

    @Test
    fun `每张表里的图片都真的打进了 assets`() {
        val dir = coversDir()
        for (fix in CoverFixMigration.FIXES) {
            val file = File(dir, fix.file)
            assertTrue("缺图 ${file.absolutePath}", file.isFile)
            // 空文件会被 Coil 解成加载失败，落回灰底，跟没修一样
            assertTrue("${fix.file} 是空文件", file.length() > 1024)
        }
    }

    @Test
    fun `资源 URI 指向 assets 目录`() {
        for (fix in CoverFixMigration.FIXES) {
            assertEquals(
                "file:///android_asset/covers/${fix.file}",
                CoverFixMigration.assetUri(fix.file)
            )
        }
    }

    /** 单测工作目录随运行方式变（模块目录 / 工程根目录），两个位置都认一次 */
    private fun coversDir(): File {
        val base = File(System.getProperty("user.dir"))
        val candidates = listOf(
            File(base, "src/main/assets/${CoverFixMigration.ASSET_DIR}"),
            // L4 阶段 C：测试随数据层搬到 :core:data（工作目录 core/data），封面图仍在 app 的 assets
            File(base, "../../app/src/main/assets/${CoverFixMigration.ASSET_DIR}"),
            File(base, "app/src/main/assets/${CoverFixMigration.ASSET_DIR}")
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: throw IllegalStateException("找不到 ${CoverFixMigration.ASSET_DIR} 目录，基准点：$base")
    }
}
