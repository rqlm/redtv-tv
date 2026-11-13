package com.redtv.tv.core.data

import android.content.Context
import android.content.SharedPreferences
import io.mockk.every
import io.mockk.mockk
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 开机迁移「版本记号」的共享语义。
 *
 * 为什么要钉这一份：五条整型版本迁移（站点角色/片库合并/红线清退/分类校正/封面替换）原先各抄
 * 一遍 `getInt(KEY_DONE, 0) >= VERSION` 的样板。这类样板抄错一个字符就是静默的行为事故：
 * 把 `>=` 抄成 `>` 会让每次开机重跑一遍迁移，把 key 抄错会让迁移永远不跑——两种都不报错。
 *
 * 前五例是纯行为测试（内存版 prefs，不需要 Robolectric）；后两例是源码守卫，
 * 写法照 [CatalogMigrationsTest]：从模块根或仓库根都能定位 `src/main`。
 */
class VersionMarkerTest {

    private val stored = mutableMapOf<String, Int>()
    private val requested = mutableListOf<Pair<String, Int>>()
    private val touched = mutableListOf<String>()
    private val context = mockk<Context>(relaxed = true)
    private val prefs = mockk<SharedPreferences>(relaxed = true)
    private val editor = mockk<SharedPreferences.Editor>(relaxed = true)

    private val mainRoot: File = listOf(File("src/main"), File("app/src/main"))
        .firstOrNull { it.isDirectory }
        ?: error("找不到 src/main，测试须从模块根或仓库根跑")

    init {
        every { context.getSharedPreferences(any(), any()) } answers {
            requested += firstArg<String>() to secondArg<Int>()
            prefs
        }
        every { prefs.getInt(any(), any()) } answers { stored[firstArg<String>()] ?: secondArg() }
        every { prefs.edit() } returns editor
        every { editor.putInt(any(), any()) } answers {
            touched += firstArg<String>()
            stored[firstArg()] = secondArg()
            editor
        }
        every { editor.remove(any<String>()) } answers {
            touched += firstArg<String>()
            stored.remove(firstArg<String>())
            editor
        }
        every { editor.apply() } returns Unit
    }

    private fun marker(version: Int = 7) = VersionMarker("unit_prefs", "unit_version", version)

    @Test
    fun `记号缺失时判定为没跑过`() {
        assertTrue("prefs 里没有记号就必须重跑", marker().isDone(context).not())
    }

    @Test
    fun `记号低于版本要重跑 等于或高于则跳过`() {
        // `>=` 的边界是这条样板最容易抄错的地方，逐档钉住
        stored["unit_version"] = 6
        assertTrue("低于当前版本必须重跑", marker(7).isDone(context).not())
        stored["unit_version"] = 7
        assertTrue("等于当前版本就是「已跑过」，必须跳过", marker(7).isDone(context))
        stored["unit_version"] = 8
        assertTrue("高于当前版本（回滚装机）也不能重跑", marker(7).isDone(context))
    }

    @Test
    fun `写记号用的是本 marker 的 prefs 名 key 与版本`() {
        marker(7).markDone(context)
        assertEquals(7, stored["unit_version"])
        val name = requested.first().first
        val mode = requested.first().second
        assertEquals("prefs 名写错就等于把记号存到别处", "unit_prefs", name)
        assertEquals("必须是私有 prefs", Context.MODE_PRIVATE, mode)
    }

    @Test
    fun `抹记号抹掉的是同一个 key`() {
        marker().markDone(context)
        assertTrue("写完就该判定为已跑过", marker().isDone(context))
        marker().reset(context)
        assertTrue("抹完必须回到没跑过的状态", marker().isDone(context).not())
        // 抹错 key 的后果是「换库后迁移不重跑」，所以断言实际碰过的 key，而不是只断言状态
        assertEquals(listOf("unit_version", "unit_version"), touched)
    }

    @Test
    fun `五条版本型迁移必须走同一份记号实现`() {
        val versionedMigrations = listOf(
            "SiteRoleMigration.kt",
            "LibraryDedupMigration.kt",
            "RedLinePurgeMigration.kt",
            "CategoryFixMigration.kt",
            "CoverFixMigration.kt",
        )
        versionedMigrations.forEach { name ->
            val src = sourceOf(name)
            assertTrue(
                "$name 还自己展开 getInt/putInt 样板：抄错一个字符就是静默的迁移事故",
                src.contains("VersionMarker("),
            )
            assertFalse(
                "$name 还留着展开式判定，语义没收到共享实现里",
                src.contains("prefs.getInt(KEY_DONE, 0) >= VERSION"),
            )
            assertFalse(
                "$name 还留着展开式写回",
                src.contains("prefs.edit().putInt(KEY_DONE, VERSION).apply()"),
            )
        }
    }

    @Test
    fun `六条开机迁移的 prefs 与 key 组合必须互不相同`() {
        // 撞车的后果：后注册的那条一写记号，就把前一条顶成「已跑过」，而它其实没跑
        val pairs = CatalogMigrations.ALL.map { it.label to markerKeyOf(it.label) }
        val offenders = pairs.groupBy { it.second }.filterValues { it.size > 1 }.keys
        assertTrue("这些迁移共用同一个 prefs 记号位：$offenders", offenders.isEmpty())
        assertEquals("清单仍是六条", 6, pairs.size)
    }

    /** 从迁移源文件里读它实际用的 prefs 名 + key，不凭记忆填表 */
    private fun markerKeyOf(label: String): String {
        val file = migrationsByName.getValue(label)
        val src = sourceOf(file)
        val prefs = Regex("""private const val PREFS = "([^"]+)"""").find(src)?.groupValues?.get(1)
            ?: error("$file 里读不到 PREFS 常量")
        val key = Regex("""private const val (?:KEY_DONE|KEY_APPLIED) = "([^"]+)"""").find(src)?.groupValues?.get(1)
            ?: error("$file 里读不到记号 key 常量")
        return "$prefs/$key"
    }

    private fun sourceOf(name: String): String {
        val file = File(mainRoot, "java/com/redtv/tv/core/data/$name")
        assertTrue("找不到 $name，守卫失效", file.isFile)
        return file.readText(Charsets.UTF_8)
    }

    private companion object {
        /** 清单标签 → 源文件，顺序与 CatalogMigrations.ALL 一致 */
        val migrationsByName = mapOf(
            "站点角色" to "SiteRoleMigration.kt",
            "片库合并" to "LibraryDedupMigration.kt",
            "红线清退" to "RedLinePurgeMigration.kt",
            "复查清退" to "ReviewPurgeMigration.kt",
            "分类校正" to "CategoryFixMigration.kt",
            "封面替换" to "CoverFixMigration.kt",
        )
    }
}
