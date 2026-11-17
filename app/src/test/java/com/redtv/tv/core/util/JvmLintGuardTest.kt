package com.redtv.tv.core.util

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * P2-6：JVM 层 lint 门禁（离线仓无 ktlint/detekt，用源码卫生守卫替代）。
 *
 * 背景：ci.yml 的 lintRelease 只覆盖 Android 模块，:core:common 与 :tools:trainer 这两个
 * 纯 JVM 模块没有 lint 门禁（CI-6）。离线仓拉不到 ktlint/detekt，故用本仓既有的源码扫描
 * 守卫模式，把 JVM 层最关键的卫生规则变成机器强制：
 *
 * 1. :core:common 是纯 JVM 公共层，ARCHITECTURE.md 硬规则——不得引入 android.* 依赖。
 * 2. JVM 模块不得用 android.util.Log（JVM 侧没有该类，且日志应走统一出口）。
 * 3. JVM 模块源码不得残留 TODO/FIXME（本仓「无 TODO 债务」的约定）。
 */
class JvmLintGuardTest {

    /** 定位 JVM 模块源码根：与 ReleaseLogHygieneGuardTest 同模式，兼容从 app 模块根或仓库根跑。 */
    private fun jvmSourceRoot(rel: String): File {
        val candidates = listOf(
            File("../$rel"),
            File(rel),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("找不到 JVM 模块源码目录：$rel（试过 ../$rel 与 $rel）")
    }

    private fun ktFiles(root: File): List<File> =
        root.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()

    @Test
    fun `core common 不得引入 android 依赖`() {
        val commonRoot = jvmSourceRoot("core/common/src/main")
        assertTrue("找不到 core/common 源码目录：${commonRoot.absolutePath}", commonRoot.isDirectory)
        val offenders = ktFiles(commonRoot)
            .filter { it.readText().contains("import android.") }
            .map { it.name }
        assertTrue(":core:common 是纯 JVM 层，出现了 android.* 导入：$offenders", offenders.isEmpty())
    }

    @Test
    fun `JVM 模块不得使用 android util Log`() {
        val roots = listOf(
            jvmSourceRoot("core/common/src/main"),
            jvmSourceRoot("tools/trainer/src/main"),
        )
        val offenders = mutableListOf<String>()
        for (root in roots) {
            for (f in ktFiles(root)) {
                if (Regex("android\\.util\\.Log").containsMatchIn(f.readText())) {
                    offenders.add(f.name)
                }
            }
        }
        assertTrue("JVM 模块使用了 android.util.Log：$offenders", offenders.isEmpty())
    }

    @Test
    fun `JVM 模块源码不得残留 TODO 或 FIXME`() {
        val roots = listOf(
            jvmSourceRoot("core/common/src/main"),
            jvmSourceRoot("tools/trainer/src/main"),
        )
        val offenders = mutableListOf<String>()
        for (root in roots) {
            for (f in ktFiles(root)) {
                if (Regex("\\b(TODO|FIXME)\\b").containsMatchIn(f.readText())) {
                    offenders.add(f.name)
                }
            }
        }
        assertTrue("JVM 模块源码残留 TODO/FIXME：$offenders", offenders.isEmpty())
    }
}