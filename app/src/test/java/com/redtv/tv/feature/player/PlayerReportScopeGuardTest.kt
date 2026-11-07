package com.redtv.tv.feature.player

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 播放器上报作用域的边界守卫。
 *
 * 审计里这条被列为「手工 `reportScope` 无 `onCleared()`，理论泄漏面（实为有界）」，0.3 人日。
 * 实读后的判断是**不能补 `onCleared { reportScope.cancel() }`**：这个 scope 存在的理由
 * （见 `PlayerViewModel.kt:52-53` 注释）就是让退出/切后台时的最后一报不随 viewModelScope 一起被取消，
 * 补上 cancel 等于把「最后一报不丢」这条产品行为砍掉——是回归，不是修复。
 *
 * 那就把「实为有界」从口头论断换成机器核查：这个 scope 只准挂短命的单条上报，
 * 一旦出现循环 / 延迟 / 流收集，泄漏面就真的打开了，本守卫当场拦下。
 */
class PlayerReportScopeGuardTest {

    private val source: String = run {
        val file = listOf(
            "src/main/java/com/redtv/tv/feature/player/PlayerViewModel.kt",
            "app/src/main/java/com/redtv/tv/feature/player/PlayerViewModel.kt",
        ).map(::File).firstOrNull { it.isFile } ?: error("找不到 PlayerViewModel.kt，守卫失效")
        file.readText(Charsets.UTF_8)
    }

    @Test
    fun `上报必须留在独立 scope 里`() {
        assertTrue(
            "reportScope 的定义变了：换成 viewModelScope 会让退出播放时那次进度上报被取消",
            Regex("""private val reportScope = CoroutineScope\(SupervisorJob\(\) \+ Dispatchers\.IO\)""")
                .containsMatchIn(source),
        )
        assertFalse(
            "两条上报里有人被挪回 viewModelScope：最后一报会丢",
            Regex("""viewModelScope\.launch[^{]*\{\s*repository\.report(Progress|LineFail)""")
                .containsMatchIn(source),
        )
    }

    @Test
    fun `reportScope 的每个协程体必须是短命单条上报`() {
        val bodies = launchBodies(source)
        assertEquals("上报调用点应恰好两条（进度 + 线路失败降权）", 2, bodies.size)
        bodies.forEach { body ->
            LONG_LIVED.forEach { shape ->
                assertFalse(
                    "reportScope 里出现了长驻构造「$shape」，「无泄漏」的前提不再成立：$body",
                    body.contains(shape),
                )
            }
            assertEquals(
                "一个上报体里只许一条 repository 调用，多了就该重新评估作用域：$body",
                1,
                Regex("""repository\.""").findAll(body).count(),
            )
        }
    }

    @Test
    fun `抽取器不是永真 长驻体要能被认出来`() {
        // 反向实证：守卫自己的解析器如果恒真，上面那例就只是装饰
        val probe = "    fun x() {\n        reportScope.launch { while (true) { repository.tick() } }\n    }\n"
        val body = launchBodies(probe).single()
        assertTrue("抽取器没把长驻体交给守卫：$body", body.contains("while"))
        assertEquals(1, Regex("""repository\.""").findAll(body).count())
    }

    private companion object {
        val LONG_LIVED = listOf("while", "for (", "do {", "delay(", "repeat(", "collect", "flow {", "Timer", "ticker")
    }
}

/**
 * 从每处 `reportScope.launch {` 起按花括号配对取整段协程体。
 *
 * 不用固定字符窗口：源文件加一行删一行就会让窗口错位，把守卫变成随机通过或随机失败。
 */
internal fun launchBodies(source: String): List<String> {
    val marker = "reportScope.launch {"
    val bodies = mutableListOf<String>()
    var from = 0
    while (true) {
        val start = source.indexOf(marker, from)
        if (start < 0) return bodies
        var depth = 0
        var end = -1
        var i = start + marker.length - 1
        while (i < source.length) {
            when (source[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) {
                        end = i
                    }
                }
            }
            if (end >= 0) break
            i++
        }
        assertTrue("reportScope.launch 的花括号没闭合，抽取器需要重写", end >= 0)
        bodies += source.substring(start + marker.length, end)
        from = end + 1
    }
}
