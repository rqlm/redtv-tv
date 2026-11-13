package com.redtv.tv.core.data.local

import java.io.File
import java.sql.DriverManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 预置片库（asset redtv.db）与迁移链的血缘守卫。
 *
 * 起因（2026-11-06）：`AppDatabase` 的 KDoc 原写「该文件的 room_master_table.identity_hash
 * 必须与编译出的 schema 一致」。本测试先把这句话原样钉成断言，跑出来是红的：
 * expected 4caf5941…（当时的 v3 schema）but was e148e706…（asset 实际指纹）。
 * 对照当日设备备份件（identity_hash = 4caf5941…、user_version = 3）才能定下真相：
 * **asset 就该停在它自己那份 schema 版本上**，开库后由迁移链升级，Room 在迁移收尾重写指纹。
 * 手改 asset 指纹去“凑一致”，只会得到一份标着 v3、表结构还是 v1 的坏库。
 *
 * 后续（2026-11-13）：索引是 v3 发出后才加进 @Entity 的，v3 指纹因此从 4caf 变成 4d12；
 * 老设备开新包当场炸（模拟器升级验证复现）。补救是升 v4 + `V3_TO_V4` 补索引——
 * 于是下面这条"每一步都有迁移"的断言必须把 v3→v4 也算进来。
 *
 * 所以这里钉的是那注释背后真正站得住的不变量：
 * 1) asset 的 identity_hash 与它自己 user_version 对应的 schema JSON 自洽（证明是官方产出物、没被手改）；
 * 2) 从 asset 的 user_version 到当前编译 schema 版本，每一步都有迁移覆盖（不开破坏性回退，断一步就是新装首启直接炸库）。
 */
class PresetLibraryLineageTest {

    private val assetFile: File
        get() = listOf("src/main/assets/redtv.db", "../../app/src/main/assets/redtv.db")
            .map(::File).firstOrNull { it.isFile } ?: error("找不到预置库 redtv.db")

    private val schemaDir: File
        get() = listOf("schemas", "core/data/schemas")
            .map { File(it, "com.redtv.tv.core.data.local.AppDatabase") }
            .firstOrNull { it.isDirectory } ?: error("找不到 schema JSON 目录")

    /** 读 room_master_table.identity_hash —— 与 LibraryBackupGate.IDENTITY_HASH_SQL 同一句 */
    private fun identityHash(file: File): String =
        DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { c ->
            c.createStatement().executeQuery(
                "SELECT identity_hash FROM room_master_table LIMIT 1"
            ).use { r ->
                assertTrue("没有 room_master_table，不是 Room 产出的库", r.next())
                r.getString(1)
            }
        }

    private fun userVersion(file: File): Int =
        DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { c ->
            c.createStatement().executeQuery("PRAGMA user_version").use { r ->
                r.next(); r.getInt(1)
            }
        }

    /** schema JSON 里那个 identityHash：不引 JSON 库，正则取单值够用 */
    private fun schemaIdentityHash(version: Int): String {
        val text = File(schemaDir, "$version.json").readText()
        return Regex("\"identityHash\"\\s*:\\s*\"([0-9a-f]+)\"").find(text)?.groupValues?.get(1)
            ?: error("${version}.json 里读不到 identityHash")
    }

    /** 编译出的最新 schema 版本号：schema 目录里最大的那个 <n>.json */
    private fun latestSchemaVersion(): Int =
        requireNotNull(
            schemaDir.listFiles { f -> f.name.matches(Regex("\\d+\\.json")) }
                ?.maxOfOrNull { it.nameWithoutExtension.toInt() }
        ) { "schema 目录里没有任何 <n>.json" }

    /** 迁移链能接上的相邻步：[startVersion, endVersion] */
    private val migrationSteps: List<Pair<Int, Int>> =
        listOf(AppMigrations.V1_TO_V2, AppMigrations.V2_TO_V3, AppMigrations.V3_TO_V4)
            .map { it.startVersion to it.endVersion }

    @Test fun `预置库指纹与它自己那份 schema 版本的 JSON 自洽`() {
        val from = userVersion(assetFile)
        assertEquals(
            "预置库的 identity_hash 必须等于 schemas/" + from + ".json 的指纹，不等就是被人手改过",
            schemaIdentityHash(from), identityHash(assetFile)
        )
    }

    @Test fun `预置库停在旧 schema 版本上是正常的、但绝不能超过当前版本`() {
        val from = userVersion(assetFile)
        val to = latestSchemaVersion()
        assertTrue(
            "预置库 user_version=$from 高于当前编译 schema 版本 $to，降级路径没写迁移",
            from <= to
        )
    }

    @Test fun `从预置库版本到当前版本的每一步都有迁移覆盖`() {
        val start = userVersion(assetFile)
        var from = start
        val to = latestSchemaVersion()
        val walked = mutableListOf<Int>()
        while (from < to) {
            val step = requireNotNull(
                migrationSteps.firstOrNull { (s, _) -> s == from }
            ) { "迁移链在 v" + from + " 断了：预置库升不到 v" + to + "，新装首启会当场炸库" }
            from = step.second
            walked += from
            // 防住写坏了的迁移（start >= end）把门禁跑成死循环
            assertTrue("迁移链不单调递增，步长表写坏了：" + walked, walked.size <= to - start)
        }
        assertEquals(
            "迁移链必须逐格走到当前版本（起点 v" + start + "），且不跳格",
            to, walked.lastOrNull() ?: to
        )
    }
}
