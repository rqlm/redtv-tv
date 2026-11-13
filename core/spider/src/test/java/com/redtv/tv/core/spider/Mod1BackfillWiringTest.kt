package com.redtv.tv.core.spider

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 存量补判承重接线的源码文本守卫。
 *
 * 为什么用源码文本而不是行为断言：`Mod1BackfillService` 与 `Mod1Scheduler` 是 Android 接线
 * （Room + Context + WorkManager），本仓的 JVM 单测没有那套基建（计划 Global Constraints #8），
 * 手法与 `ReviewSynopsisWiringTest.repoSource` / `CollectorFilterGateTest` 同一份。
 *
 * 纯函数（`nextCursor`/`isDone`）由 `Mod1BackfillPlanTest` 钉；这里钉四件纯函数测不到的东西：
 * - 每批写完**立刻**落游标（放错次序，工单被杀就从头重跑）；
 * - 写闸 `tryEnter` 必须配 `finally { leave() }`（泄漏一次，采集/回填永远进不来）；
 * - 调度只认 Service 的常量（两处各抄字面量，抄错就变成"完成标记写了没人读"，每次启动重排）；
 * - 唯一工单用 KEEP（叠链会抢同一个游标）、启动链真接上、工厂认得新 Worker
 *   （缺那一支走 `else -> null`，工单当场崩，不是静默失效）。
 */
class Mod1BackfillWiringTest {

    private fun spiderSource(rel: String): String =
        listOf("src/main/java/com/redtv/tv/core/spider/$rel",
            "core/spider/src/main/java/com/redtv/tv/core/spider/$rel",
            "app/src/main/java/com/redtv/tv/core/spider/$rel")
            .map(::File).firstOrNull { it.isFile }?.readText(Charsets.UTF_8)
            ?: error("找不到 $rel，守卫失效")

    private val serviceSource by lazy { spiderSource("Mod1BackfillService.kt") }
    private val schedulerSource by lazy { spiderSource("Mod1Scheduler.kt") }

    @Test fun `每批写完立刻落游标`() {
        assertTrue("Mod1BackfillService.kt 里找不到事务写入锚点，守卫失效",
            serviceSource.contains("applyMod1(id, v.state, v.status, now)"))
        val seg = serviceSource.substringAfter("applyMod1(id, v.state, v.status, now)")
            .substringBefore("judged += rows.size")
        assertTrue("事务写入之后、计数之前没落游标（放这段之外，工单被杀就从头重跑）：$seg",
            seg.contains("putLong(KEY_CURSOR"))
    }

    @Test fun `写闸的 leave 必须落在 finally 里`() {
        assertTrue("Mod1BackfillService.kt 里找不到 try { 锚点，守卫失效",
            serviceSource.contains("try {"))
        val seg = serviceSource.substringAfter("try {").substringBefore("cursor = nextCursor")
        assertTrue("写闸占用段之后没有 finally {：", seg.contains("finally {"))
        // leave() 必须在 `finally {` 与它自己的收尾 `}` **之间**——只查"finally 之后出现过 leave"
        // 会放过"空 finally + leave 挪到块后"的写法（变异取证实测逃过，所以钉到块内容器）
        assertTrue("leave() 不在 finally 块里面（泄漏一次写闸，采集和回填永远进不来）",
            Regex("""finally \{[^}]*SpiderWriteGate\.leave\(\)""").containsMatchIn(serviceSource))
    }

    @Test fun `调度只认 Service 的常量不抄字面量`() {
        assertTrue("Mod1Scheduler 没从 Service 读 PREFS", schedulerSource.contains("Mod1BackfillService.PREFS"))
        assertTrue("Mod1Scheduler 没从 Service 读 KEY_DONE", schedulerSource.contains("Mod1BackfillService.KEY_DONE"))
        assertFalse("Mod1Scheduler 里出现了 getSharedPreferences(\"mod1\" 字面量（抄错就永远重排）",
            schedulerSource.contains("""getSharedPreferences("mod1""""))
    }

    @Test fun `补判工单用 KEEP 不叠链`() {
        assertTrue("Mod1Scheduler 不是 ExistingWorkPolicy.KEEP（后来者会叠第二条链抢游标）",
            schedulerSource.contains("ExistingWorkPolicy.KEEP"))
    }

    @Test fun `启动链接了补判排布`() {
        val source = listOf("src/main/java/com/redtv/tv/RedtvApp.kt",
            "../../app/src/main/java/com/redtv/tv/RedtvApp.kt",
            "app/src/main/java/com/redtv/tv/RedtvApp.kt")
            .map(::File).firstOrNull { it.isFile }?.readText(Charsets.UTF_8)
            ?: error("找不到 RedtvApp.kt，守卫失效")
        assertTrue("RedtvApp 没接 Mod1Scheduler.scheduleIfNeeded（补判永远不会被排上）",
            source.contains("Mod1Scheduler.scheduleIfNeeded"))
    }

    @Test fun `工厂认得补判 Worker`() {
        val source = spiderSource("CollectWorker.kt")
        assertTrue("CollectWorkerFactory 的 when 缺 Mod1BackfillWorker 这一支（走 else -> null 当场崩）",
            source.contains("Mod1BackfillWorker::class.java.name -> Mod1BackfillWorker("))
    }
}
