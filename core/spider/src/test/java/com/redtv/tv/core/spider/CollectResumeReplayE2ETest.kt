package com.redtv.tv.core.spider

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import com.redtv.tv.core.data.local.AppDatabase
import com.redtv.tv.core.data.local.PlayLineDao
import com.redtv.tv.core.data.local.SourceCursorDao
import com.redtv.tv.core.data.local.SourceCursorEntity
import com.redtv.tv.core.data.local.SourceSiteDao
import com.redtv.tv.core.data.local.SourceSiteEntity
import com.redtv.tv.core.data.local.VideoDao
import com.redtv.tv.core.data.local.VideoEntity
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * M8：采集 → 断点 → 重放这条链的端到端接线（弱网/预算边界）。
 *
 * 编解码、合并、结论判定已由 [CollectRoundTest] 钉死，取消语义由 [CollectorServiceCancellationTest]
 * 钉死——那些都是"零件"。这里第一次把整条链串起来真跑：段1用完预算把断点写进 prefs、段2从
 * 断点页接着采、两段的账相加、整轮跑完清账。分段续跑的全部风险恰恰在**接线**上：游标存对了
 * 但下一段读错了起步页、前半段的账带丢了、跑完没清账让下一轮接一段不存在的工作——
 * 零件测试全绿也照样在真机上翻车（v0.4.68 前段间隔被线性退避拖成几十小时就是接线事故的实录）。
 *
 * 手法与 [CollectorServiceEmptyPageTest] 同一份：mockk 的 fetcher/db/Context，prefs 用
 * map 背书的假件（照 VersionMarkerTest），段计时用 mockkStatic(SystemClock) 的假表驱动
 * （照 PlaybackGateTest）——预算用完收段这件事必须可控地发生，不能靠真等 5 分钟。
 * 条目一律走"命中已有条目"的判重分支（playUrl 为空、线路插入提前返回），
 * 于是整条链不碰 Room 事务，JVM 侧可跑（计划 Global Constraints #8）。
 */
class CollectResumeReplayE2ETest {

    private val api = "https://example.com/api.php/provide/vod"
    private val site = SourceSiteEntity(id = 1, name = "测试源", apiUrl = api)

    /** 内存版 SharedPreferences：CollectScheduler 的断点账本与 LibraryRecovery 的待处置标记都读它 */
    private val stored = mutableMapOf<String, String?>()
    private val context = mockk<Context>(relaxed = true)
    private val workManager = mockk<WorkManager>(relaxed = true)
    private val clock = AtomicLong(0L)

    @Before
    fun setUp() {
        mockkStatic(SystemClock::class)
        every { SystemClock.elapsedRealtime() } answers { clock.get() }
        mockkStatic(WorkManager::class)
        every { WorkManager.getInstance(any<Context>()) } returns workManager

        val prefs = mockk<SharedPreferences>(relaxed = true)
        val editor = mockk<SharedPreferences.Editor>(relaxed = true)
        every { context.getSharedPreferences(any(), any()) } returns prefs
        every { prefs.getString(any(), any()) } answers { stored[firstArg<String>()] }
        every { prefs.edit() } returns editor
        every { editor.putString(any(), any()) } answers {
            stored[firstArg()] = secondArg<String?>()
            editor
        }
        every { editor.remove(any<String>()) } answers {
            stored.remove(firstArg<String>())
            editor
        }
        every { editor.apply() } returns Unit
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    // ===================== 假件 =====================

    /**
     * 可编程站点：按 `typeId:page` 查响应表，值可以是 CmsResponse（正常页）或 Exception（弱网注入）。
     * 每次请求把假表拨快 [stepMs]——预算用完收段就靠它可控地发生。
     */
    private class FakeSite(
        val api: String,
        val clock: AtomicLong,
        val stepMs: Long,
        val categories: List<CmsType>,
        val pages: Map<String, Any>
    ) {
        val fetcher = mockk<CmsFetcher>()
        init {
            coEvery { fetcher.categories(any()) } returns categories
            coEvery { fetcher.list(any(), any(), any()) } answers {
                clock.addAndGet(stepMs)
                val key = "${arg<Int>(1)}:${arg<Int>(2)}"
                val v = pages[key] ?: error("计划外的请求 $api $key")
                if (v is Exception) throw v
                v as CmsResponse
            }
        }
    }

    /** db 假件：条目永远命中判重（deleted=0 的活条目），采集链因此不进 Room 事务 */
    private fun mockDb(sites: List<SourceSiteEntity>): Triple<AppDatabase, SourceCursorDao, VideoDao> {
        val siteDao = mockk<SourceSiteDao>()
        coEvery { siteDao.getAllActive() } returns sites
        val cursorDao = mockk<SourceCursorDao>(relaxed = true)
        coEvery { cursorDao.getAll() } returns emptyList()
        val videoDao = mockk<VideoDao>(relaxed = true)
        // 页级预取按请求键返回"都在库"的快照；逐条桩只留给同页新增键的兜底路径
        coEvery { videoDao.findByDedupKeys(any()) } answers {
            firstArg<List<String>>().map { key ->
                VideoEntity(id = 100, title = "已在库的剧", dedupKey = key)
            }
        }
        coEvery { videoDao.findByDedupKey(any()) } returns
            VideoEntity(id = 100, title = "已在库的剧")
        val db = mockk<AppDatabase>(relaxed = true)
        every { db.sourceSiteDao() } returns siteDao
        every { db.sourceCursorDao() } returns cursorDao
        every { db.videoDao() } returns videoDao
        every { db.playLineDao() } returns mockk<PlayLineDao>(relaxed = true)
        return Triple(db, cursorDao, videoDao)
    }

    private fun service(db: AppDatabase, fake: FakeSite, policy: CollectorPolicy = CollectorPolicy.DEFAULT) =
        CollectorService(
            context,
            fake.fetcher,
            certCensus = mockk<CertCensus>(relaxed = true),
            databaseProvider = { db },
            policy = policy
        )

    /** 每页 3 条：2 条红色剧（判重命中）+ 1 条非红（classify 拒收） */
    private fun page(pageCount: Int, tag: String) = CmsResponse(
        raw = JsonObject(emptyMap()),
        pageCount = pageCount,
        items = listOf(redItem(tag, 1), badItem(tag), redItem(tag, 2))
    )

    private fun pageOf(pageCount: Int, vararg items: CmsVideoItem) =
        CmsResponse(raw = JsonObject(emptyMap()), pageCount = pageCount, items = items.toList())

    private fun redItem(tag: String, i: Int) = CmsVideoItem(
        vodId = "v$tag$i",
        name = "血火前线$tag$i",
        year = "2015",
        area = "大陆",
        playUrl = "",
        desc = "八路军连队与日寇扫荡部队在前线周旋，炸毁铁路线并掩护群众转移".repeat(2),
        updatedAt = 1_760_000_000_000L + tag.hashCode().toLong() + i
    )

    private fun badItem(tag: String) = CmsVideoItem(
        vodId = "b$tag", name = "总裁的替身$tag", year = "2020", area = "大陆", playUrl = "", desc = ""
    )

    private fun roundState(): RoundState? = RoundStateCodec.decode(stored["round_state"])

    // ===================== 主链路：断点落盘 → 续跑 → 清账 =====================

    @Test
    fun `段预算用完时断点落盘并排上下一段`() = runTest {
        // 族分类 6 页、每页拨表 90 秒：第 4 页采完 360 秒 >= 300 秒预算 → 带断点收段
        val fake = FakeSite(
            api, clock, stepMs = 90_000L,
            categories = listOf(CmsType(1, "国产剧")),
            pages = (1..6).associate { "1:$it" to page(6, "s1p$it") } +
                (1..2).associate { "0:$it" to page(2, "s1f$it") }
        )
        val (db, _, _) = mockDb(listOf(site))

        val r = service(db, fake).collectAll()

        assertEquals(CollectCursor(siteId = 1, typeId = 1, page = 5), r.pausedCursor)
        // 断点账本真的落进了 prefs：typeId=1、下一页是第 5 页
        val state = checkNotNull(roundState()) { "段1收段后断点必须落盘" }
        assertEquals(1, state.pending?.cursor?.typeId)
        assertEquals(5, state.pending?.cursor?.page)
        assertTrue(state.done.isEmpty())
        // 本段的账：4 页 × 3 条，红色 8 判重、非红 4 拒收
        assertEquals(12, r.scanned)
        assertEquals(8, r.duplicates)
        assertEquals(4, r.rejected)
        // 下一段已经排上（scheduleNextSegment 走唯一工单）
        verify(atLeast = 1) {
            workManager.enqueueUniqueWork(any(), any<ExistingWorkPolicy>(), any<OneTimeWorkRequest>())
        }
    }

    @Test
    fun `下一段从断点页续跑不重采整轮账相加跑完清账`() = runTest {
        // 段1：同预算口径跑到第 4 页收段
        val fake1 = FakeSite(
            api, clock, stepMs = 90_000L,
            categories = listOf(CmsType(1, "国产剧")),
            pages = (1..6).associate { "1:$it" to page(6, "a$it") } +
                (1..2).associate { "0:$it" to page(2, "f$it") }
        )
        val (db1, cursorDao, _) = mockDb(listOf(site))
        val r1 = service(db1, fake1).collectAll()
        assertEquals(CollectCursor(1, 1, 5), r1.pausedCursor)

        // 段2：新实例、假表归零、每页 10 秒（不再触预算）；断点账本还在 prefs 里
        clock.set(0L)
        val fake2 = FakeSite(
            api, clock, stepMs = 10_000L,
            categories = listOf(CmsType(1, "国产剧")),
            pages = (1..6).associate { "1:$it" to page(6, "a$it") } +
                (1..2).associate { "0:$it" to page(2, "f$it") }
        )
        val (db2, cursorDao2, _) = mockDb(listOf(site))
        val r2 = service(db2, fake2).collectAll()

        // 续跑从断点页起步：第 1~4 页一次都不许重采
        coVerify(exactly = 0) { fake2.fetcher.list(api, 1, 1) }
        coVerify(exactly = 0) { fake2.fetcher.list(api, 1, 2) }
        coVerify(exactly = 0) { fake2.fetcher.list(api, 1, 3) }
        coVerify(exactly = 0) { fake2.fetcher.list(api, 1, 4) }
        coVerify(exactly = 1) { fake2.fetcher.list(api, 1, 5) }
        coVerify(exactly = 1) { fake2.fetcher.list(api, 1, 6) }

        // 整轮跑完：没有新断点，账本当场清掉
        assertNull(r2.pausedCursor)
        assertNull(stored["round_state"])

        // 两段的账相加：段1 12 条 + 段2 (2+2)页×3 = 24；判重 16、拒收 8
        assertEquals(24, r2.scanned)
        assertEquals(16, r2.duplicates)
        assertEquals(8, r2.rejected)
        assertEquals(CollectVerdict.ALL_OK, r2.verdict)
        val outcome = r2.siteOutcomes.single()
        assertEquals(1L, outcome.siteId)
        assertNull(outcome.stoppedAtPage)
        assertTrue(outcome.failures.isEmpty())

        // 两个分类都铺到底：deepDone=1 的水位线各写一次
        coVerify(exactly = 2) { cursorDao2.upsert(match { it.deepDone == 1 }) }
        coVerify(exactly = 0) { cursorDao.upsert(any()) }
    }

    // ===================== 弱网边界 =====================

    @Test
    fun `单页重试耗尽只记这一截缺失其余分类照跑`() = runTest {
        val fake = FakeSite(
            api, clock, stepMs = 1_000L,
            categories = listOf(CmsType(1, "国产剧")),
            pages = mapOf(
                "1:1" to page(4, "w1"),
                "1:2" to IOException("Connection reset by peer"),
                "1:3" to page(4, "w3"),
                "1:4" to page(4, "w4"),
                "0:1" to pageOf(1, redItem("w5", 1))
            )
        )
        val (db, _, _) = mockDb(listOf(site))

        val r = service(db, fake).collectAll()

        // 一页拿不到就放弃这个分类剩下的页：第 3、4 页不再请求
        coVerify(exactly = 3) { fake.fetcher.list(api, 1, 2) } // ATTEMPTS=3 次重试全失败
        coVerify(exactly = 0) { fake.fetcher.list(api, 1, 3) }
        coVerify(exactly = 0) { fake.fetcher.list(api, 1, 4) }
        // 其他分类照跑：全站混排第 1 页采到了
        coVerify(exactly = 1) { fake.fetcher.list(api, 0, 1) }

        val outcome = r.siteOutcomes.single()
        val interrupted = outcome.failures.single() as? SiteFailure.Interrupted
        checkNotNull(interrupted) { "页中断必须记成 Interrupted，实际：${outcome.failures}" }
        assertEquals(1, interrupted.typeId)
        assertEquals(2, interrupted.page)
        // 缺的那一截跟着结论报出去：有源成了有源缺了，绝不是 ALL_OK
        assertEquals(CollectVerdict.PARTIAL, r.verdict)
        assertTrue(r.siteSummary().orEmpty().contains("中断"))
        assertNull(r.pausedCursor)
    }

    @Test
    fun `整源分类表拉不到记全源不可达判ALL_FAILED`() = runTest {
        val fake = FakeSite(api, clock, stepMs = 1_000L, categories = emptyList(), pages = emptyMap())
        coEvery { fake.fetcher.categories(any()) } throws IOException("Failed to connect to example.com")
        val (db, _, _) = mockDb(listOf(site))

        val r = service(db, fake).collectAll()

        val outcome = r.siteOutcomes.single()
        assertTrue(outcome.failures.single() is SiteFailure.Unreachable)
        assertTrue(outcome.dead)
        assertEquals(CollectVerdict.ALL_FAILED, r.verdict)
        // 一个字节都没进过库：页请求一次都不该发
        coVerify(exactly = 0) { fake.fetcher.list(any(), any(), any()) }
        assertNull(r.pausedCursor)
    }

    // ===================== 断点漂移 =====================

    @Test
    fun `断点分类不在新分类表里整源从第1页重采`() = runTest {
        // 上一段停在 typeId=1 第 3 页；源站把分类改了，这一轮候选只剩 typeId=2
        CollectScheduler.saveRound(
            context,
            RoundState(1L, emptyList(), PendingSite(1, CollectCursor(1, 1, 3), SiteOutcome(siteId = 1, name = "测试源", scanned = 5)))
        )
        val fake = FakeSite(
            api, clock, stepMs = 1_000L,
            categories = listOf(CmsType(2, "大陆剧")),
            pages = mapOf(
                "2:1" to page(1, "m1"),
                "0:1" to pageOf(1, redItem("m2", 1))
            )
        )
        val (db, _, _) = mockDb(listOf(site))

        val r = service(db, fake).collectAll()

        // 宁可重采一遍，也不能把没采的分类当成采过了：旧断点页不许出现
        coVerify(exactly = 0) { fake.fetcher.list(api, 1, 3) }
        coVerify(exactly = 1) { fake.fetcher.list(api, 2, 1) }
        // 前半段的 5 条账带过来相加，不丢
        assertEquals(5 + 4, r.scanned)
        assertNull(r.pausedCursor)
        assertNull(stored["round_state"])
    }

    @Test
    fun `断点源已停用前半段按已采结项`() = runTest {
        // 上一段停在 99 号源（本轮启用列表里已经没有它）
        CollectScheduler.saveRound(
            context,
            RoundState(1L, emptyList(), PendingSite(99, CollectCursor(99, 1, 3), SiteOutcome(siteId = 99, name = "旧源", scanned = 7)))
        )
        val fake = FakeSite(
            api, clock, stepMs = 1_000L,
            categories = listOf(CmsType(1, "国产剧")),
            pages = mapOf(
                "1:1" to page(1, "g1"),
                "0:1" to pageOf(1, redItem("g2", 1))
            )
        )
        val (db, _, _) = mockDb(listOf(site))

        val r = service(db, fake).collectAll()

        // 前半段是真采到的，按已结项落账；孤儿断点不许留下
        val retired = r.siteOutcomes.first { it.siteId == 99L }
        assertEquals(7, retired.scanned)
        assertEquals(4, r.siteOutcomes.first { it.siteId == 1L }.scanned)
        assertNull(r.pausedCursor)
        assertNull(stored["round_state"])
    }

    // ===================== 失败原因脱敏 =====================

    @Test
    fun `HTTP失败只留状态码不带地址`() {
        // 失败原因会进日志、断点账本和 WorkData；CMS 地址的查询串里可能夹着 token
        val reason = CollectorService.failureReason(CmsHttpException(503, "https://a.com/vod?token=secret"))
        assertEquals("HTTP 503", reason)
        assertTrue(!reason.contains("token"))
        assertTrue(CollectorService.failureReason(IOException("timeout")).contains("timeout"))
    }

    /** 结论行走 CollectOutcome.summary：失败源点名，页中断的措辞在这里钉一下防止漂 */
    private fun CollectResult.siteSummary(): String? = CollectOutcome.summary(siteOutcomes)
}
