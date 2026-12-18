package com.redtv.tv.core.util

import android.util.Log
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.After
import org.junit.Test

/**
 * [PerfLog] 的唯一职责：把读数原样送到 logcat，并且**不被 R8 摘掉**。
 *
 * 为什么要单独钉这个：release 的日志卫生靠 `-assumenosideeffects class android.util.Log`
 * 剥 `v/d/i`，而设备轮的验收线（「版本×机型×轮次×落地数」）读的就是 logcat 里的
 * `HomeFocus` / `HomePerf` / `PlayStart` / 阶段耗时 / 体检结果。这两件事在同一个级别桶里撞车，
 * 唯一的解法是换一条 R8 规则命不中的通道——`Log.println`。
 *
 * 于是 PerfLog 有两种坏法，都在这儿钉：
 * 1) 它自己去调 `Log.d` / `Log.i` —— 锚点随包消失，设备轮读数全瞎；
 * 2) 它改了 tag、级别或正文 —— 历史取证脚本与既有的比对基线会静默错位，比看不见更难查。
 */
class PerfLogTest {

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        // println 是 PerfLog 的底座，给它一个空实现：不桩就是"没答案"抛异常，测不到转发本身
        every { Log.println(any(), any(), any()) } returns 0
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `d 落到 DEBUG 级的 println 且 tag 与正文逐字不变`() {
        PerfLog.d("HomeFocus", "restore 结束 landed=true")
        verify(exactly = 1) { Log.println(Log.DEBUG, "HomeFocus", "restore 结束 landed=true") }
    }

    @Test
    fun `i 落到 INFO 级的 println`() {
        PerfLog.i("HomePerf", "loadHome = 16 ms")
        verify(exactly = 1) { Log.println(Log.INFO, "HomePerf", "loadHome = 16 ms") }
    }

    @Test
    fun `PerfLog 不许经过 v 与 d 与 i 这三个会被剥掉的入口`() {
        // 判据取符号而非行号：加一行注释就会让固定窗口脆断
        val text = listOf(File("src/main/java/com/redtv/tv/core/util/PerfLog.kt"),
            File("app/src/main/java/com/redtv/tv/core/util/PerfLog.kt"),
            // L4 阶段 B：PerfLog.kt 已 git mv 至 :core:util，从 app 跑工作目录是 app/，从仓库根跑是根
            File("../core/util/src/main/java/com/redtv/tv/core/util/PerfLog.kt"),
            File("core/util/src/main/java/com/redtv/tv/core/util/PerfLog.kt"))
            .firstOrNull { it.isFile }
            ?.readText(Charsets.UTF_8)
            ?: error("找不到 PerfLog.kt，测试须从模块根或仓库根跑")
        listOf("v", "d", "i", "wtf").forEach { lvl ->
            assertFalse(
                "PerfLog 内部调了 Log.$lvl：release 剥离规则会连验收锚点一起摘掉",
                Regex("Log\\s*\\.\\s*$lvl\\s*\\(").containsMatchIn(text)
            )
        }
    }
}
