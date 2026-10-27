package com.redtv.tv.trainer

import com.redtv.tv.core.spider.FilterModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** spec §12.2：这四条边界是「永远不许长出来」的，所以只能靠扫源码钉住，不能靠自觉 */
class ToolBoundaryTest {

    private val bannedInTaskArgs = listOf("git", "push", "commit", "tag", "assemble", "bundle", "install", "adb", "pm")

    /**
     * **任务参数**那条查的是「实际会被执行的字符串」，改一行任务名就红。
     * 它和下面的源码形状检查分工不同：这里认的是 gradle 真会收到的参数。
     */
    @Test
    fun `重训只调训练与出包门不许顺手出包或提交`() {
        (Retrain.TRAIN_TASKS + Retrain.GATE_TASKS).forEach { arg ->
            bannedInTaskArgs.forEach { banned ->
                assertFalse("任务参数里不许出现 [$banned]：$arg", arg.contains(banned, true))
            }
        }
    }

    /**
     * **源码形状**那条只认 ASCII 引号包住的命令词，所以 `println("…不 push…")` 这种中文提示不会误伤——
     * 代价是它抓不到把命令拆成变量拼出来的写法。这就是这条守卫的边界，别当成万能。
     */
    @Test
    fun `trainer 主源码里没有 git 与设备安装的调用形状`() {
        val dir = java.io.File(trainerRepoRoot(), "tools/trainer/src/main/kotlin/com/redtv/tv/trainer")
        val hits = (dir.walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }).flatMap { f ->
            f.readText(Charsets.UTF_8).lineSequence()
                .withIndex()
                .filter { (_, l) ->
                    l.contains("\"git\"") || l.contains("\"push\"") || l.contains("\"installRelease\"") ||
                        l.contains("\"assembleRelease\"") || l.contains("Runtime.getRuntime().exec(")
                }
                .map { (i, l) -> "${f.name}:${i + 1} ${l.trim()}" }
                .toList()
        }.toList()
        assertEquals("出现被禁的调用形状：\n${hits.joinToString("\n")}", emptyList<String>(), hits)
    }

    @Test
    fun `出厂阈值仍然钉死在 1点01`() {
        assertEquals(1.01, FilterModel.DISABLED_THRESHOLD, 1e-9)
    }
}
