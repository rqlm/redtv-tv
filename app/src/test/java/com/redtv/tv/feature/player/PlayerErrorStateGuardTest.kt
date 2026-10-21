package com.redtv.tv.feature.player

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 错误态落地收单的源码守卫（T8 遗留 标-2）。
 *
 * `fetchDetail`（读详情失败）与 `switchToNextLine`（线路全部判死）此前各写一遍同形的 5 行落地：
 * 置 isLoading=false、摘流（终态必须摘）、用 ErrorClassifier.classify 出 errorMessage。两份复制就是
 * 未来任一侧改动静默漂移的现场。收成一个 `private fun abandonWith(error, fallback)` 之后：
 * classify 判据只此一处调用、abandonWith 定义一份、被两处调用。谁再把它拆回两份，这里先红。
 *
 * 行为等价由 PlayerViewModelTest 的 20 例钉死（错误文案/摘流/不发牌），这里只守结构不复制。
 */
class PlayerErrorStateGuardTest {

    private val source: String = listOf(
        "src/main/java/com/redtv/tv/feature/player/PlayerViewModel.kt",
        "app/src/main/java/com/redtv/tv/feature/player/PlayerViewModel.kt"
    ).map(::File).firstOrNull { it.isFile }?.readText(Charsets.UTF_8)
        ?: error("找不到 PlayerViewModel.kt，守卫失效")

    @Test
    fun `错误态落地函数只定义一份`() {
        val defs = Regex("""fun\s+abandonWith\(""").findAll(source).count()
        assertEquals("abandonWith 只应有一处定义", 1, defs)
    }

    @Test
    fun `错误态落地被两处调用`() {
        val total = Regex("""abandonWith\(""").findAll(source).count()
        val defs = Regex("""fun\s+abandonWith\(""").findAll(source).count()
        assertEquals("读详情失败与线路全部判死两处都要走同一个落地函数", 2, total - defs)
    }

    @Test
    fun `classify 判据在错误态落地里只出现一次`() {
        val n = Regex("""ErrorClassifier\.classify\(""").findAll(source).count()
        assertEquals("错误文案的分类只许集中在 abandonWith 一处", 1, n)
    }
}
