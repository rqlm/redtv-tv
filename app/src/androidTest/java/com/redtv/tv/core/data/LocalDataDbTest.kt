package com.redtv.tv.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.redtv.tv.core.data.local.AppDatabase
import com.redtv.tv.core.data.local.PlayLineEntity
import com.redtv.tv.core.data.local.SourceSiteEntity
import com.redtv.tv.core.data.local.VideoEntity
import com.redtv.tv.core.data.local.WatchProgressEntity
import com.redtv.tv.core.data.local.seedProgress
import com.redtv.tv.core.spider.CmsVideoItem
import com.redtv.tv.core.spider.CollectorService
import com.redtv.tv.core.spider.findDuplicate
import com.redtv.tv.core.spider.rejectsMovieForm
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Room 真实 SQL 层（内存库）。通过反射替换 AppDatabase.INSTANCE 单例，
 * 全程不落磁盘，绝不触碰真机 redtv.db 片库数据。
 */
@RunWith(AndroidJUnit4::class)
class LocalDataDbTest {

    private lateinit var appContext: Context
    private lateinit var db: AppDatabase

    private val devA = "utest-device-a"
    private val devB = "utest-device-b"

    @Before
    fun setup() {
        appContext = InstrumentationRegistry.getInstrumentation().targetContext
        db = Room.inMemoryDatabaseBuilder(appContext, AppDatabase::class.java).build()
        swapSingleton(db)
    }

    @After
    fun tearDown() {
        swapSingleton(null)
        db.close()
    }

    private fun swapSingleton(value: AppDatabase?) {
        val f = AppDatabase::class.java.getDeclaredField("INSTANCE")
        f.isAccessible = true
        f.set(null, value)
    }

    private suspend fun video(title: String, dedup: String? = null, category: String? = "抗战",
                              status: Int = 1, deleted: Int = 0, createTime: Long = 1L): Long {
        return db.videoDao().insert(
            VideoEntity(title = title, dedupKey = dedup, category = category,
                status = status, deleted = deleted, createTime = createTime)
        )
    }

    private suspend fun line(videoId: Long, siteId: Long, lineName: String?, ep: Int,
                             url: String = "https://x/$ep.m3u8", weight: Int = 0, deleted: Int = 0): Long {
        return db.playLineDao().insert(
            PlayLineEntity(videoId = videoId, sourceSiteId = siteId, lineName = lineName,
                episodeIndex = ep, playUrl = url, weight = weight, deleted = deleted)
        )
    }

    // ---- VideoDao ----

    @Test
    fun dedupKey唯一索引_IGNORE冲突返回负id且原行不动() = runTest {
        val id1 = video("亮剑", dedup = "k1")
        val id2 = video("亮剑", dedup = "k1")
        assertTrue(id2 < 0)
        assertEquals(id1, db.videoDao().findByDedupKey("k1")?.id)
        assertEquals(1, db.videoDao().countActive())
    }

    @Test
    fun dedupKey为NULL允许多行() = runTest {
        video("无指纹1")
        video("无指纹2")
        assertEquals(2, db.videoDao().countActive())
    }

    @Test
    fun 软删与下架行被所有查询过滤() = runTest {
        val ok = video("在架")
        video("已下架", status = 0)
        video("已删除", deleted = 1)
        assertEquals(listOf(ok), db.videoDao().getLatestBrief(10).map { it.id })
        assertEquals(listOf(ok), db.videoDao().getCatalogBrief(10).map { it.id })
        assertEquals(1, db.videoDao().countActive())
        // getAllDedupKeys 返回全部未删行的指纹列（含 NULL 项）
        video("下架但有指纹", dedup = "k9", status = 0)
        assertEquals(listOf("k9"), db.videoDao().getAllDedupKeys().filterNotNull())
    }

    @Test
    fun 集数按单线路最大集序号计_多源不重复累加() = runTest {
        val v = video("亮剑")
        line(v, siteId = 1, lineName = "ff", ep = 1); line(v, siteId = 1, lineName = "ff", ep = 2)
        line(v, siteId = 2, lineName = "qq", ep = 1); line(v, siteId = 2, lineName = "qq", ep = 2); line(v, siteId = 2, lineName = "qq", ep = 3)
        val v2 = video("上甘岭")
        line(v2, siteId = 1, lineName = "ff", ep = 1)
        line(v2, siteId = 1, lineName = "ff", ep = 2)

        val v3 = video("无线路")

        val counts = db.videoDao().getCatalogBrief(10).associate { it.id to it.episodeCount }
        assertEquals(3, counts[v])
        assertEquals(2, counts[v2])
        // 无活线路的条目集数为 0，而不是 NULL（IFNULL 兜底，否则卡片徽章会崩）
        assertEquals(0, counts[v3])
    }

    @Test
    fun 集数只按活线路计_软删线路不抬徽章() = runTest {
        val v = video("风声")
        line(v, siteId = 1, lineName = "ff", ep = 1)
        line(v, siteId = 1, lineName = "ff", ep = 2)
        db.playLineDao().softDeleteAllForVideo(v, now = 1L)
        line(v, siteId = 2, lineName = "qq", ep = 1)

        assertEquals(1, db.videoDao().getCatalogBrief(10).first { it.id == v }.episodeCount)
    }

    @Test
    fun 三项两同查重_同名同简介跨年份命中已有行() = runTest {
        val desc = "抗日战争时期敌后武工队在平原地区与日寇展开地道斗争的故事。"
        val v = db.videoDao().insert(
            VideoEntity(title = "血色迷雾", year = "2008", description = desc, dedupKey = "血色迷雾|2008")
        )
        assertEquals(v, db.videoDao().findDuplicate("血色迷雾", "2009", null, null, desc)?.id)
        // 只有简介一项相同，剧名与年份都不同：不判重
        assertEquals(null, db.videoDao().findDuplicate("平原游击队", "1955", null, null, desc))
        // 墓碑行也要被查重命中：调用方据此永久拒绝，避免清退过的剧换个年份重新入库
        val tomb = db.videoDao().insert(
            VideoEntity(title = "刀客家族的女人", year = "2013", description = desc,
                dedupKey = "刀客家族的女人|2013", deleted = 1)
        )
        assertEquals(tomb, db.videoDao().findDuplicate("刀客家族的女人", "2014", null, null, desc)?.id)
    }

    @Test
    fun 剥名变体查重_带年份后缀题名命中已有行_年份守卫挡住连坐() = runTest {
        val v1 = db.videoDao().insert(
            VideoEntity(title = "战火连天", year = "2014", dedupKey = "战火连天|2014")
        )
        // 源站题名带尾部年份的变体：剥名后的模糊前缀捞到候选，年份佐证判同（DEDUP-FIX 第一条盲区）
        assertEquals(v1, db.videoDao().findDuplicate("战火连天2014", "2014", "中国大陆", "抗战", null)?.id)
        val v2 = db.videoDao().insert(
            VideoEntity(title = "潜伏", year = "2008", dedupKey = "潜伏|2008")
        )
        // 剥名后同名但两边年份都非空且不同：守卫必须压住，不得连坐
        assertEquals(null, db.videoDao().findDuplicate("潜伏2009", "2009", "中国大陆", "谍战", null))
        // 真空守卫：证明上面那次 miss 不是"候选根本没捞到"造成的
        assertTrue(db.videoDao().findDedupCandidates("潜伏%|%", "").any { it.id == v2 })
    }

    // ---- PlayLineDao ----

    @Test
    fun getCandidates按权重降序且软删不可见() = runTest {
        val v = video("红色电波")
        line(v, 1, "弱线", 1, weight = 5)
        line(v, 2, "强线", 1, weight = 10)
        line(v, 3, "已删", 1, weight = 99, deleted = 1)
        val c = db.playLineDao().getCandidates(v, 1)
        assertEquals(listOf("强线", "弱线"), c.map { it.lineName })
    }

    @Test
    fun getExistingEpisodeIndexes_NULL线路名等值匹配() = runTest {
        val v = video("小兵张嘎")
        line(v, 1, null, 1)
        line(v, 1, "qq", 2)
        assertEquals(listOf(1), db.playLineDao().getExistingEpisodeIndexes(v, 1, null))
        assertEquals(listOf(2), db.playLineDao().getExistingEpisodeIndexes(v, 1, "qq"))
        assertTrue(db.playLineDao().getExistingEpisodeIndexes(v, 99, null).isEmpty())
    }

    @Test
    fun updateWeight只作用目标线路并按NULL精准命中() = runTest {
        val v = video("闪闪的红星")
        line(v, 1, null, 1); line(v, 1, "qq", 1); line(v, 2, "qq", 1)
        val n = db.playLineDao().updateWeight(v, 1, null, delta = -25, now = 2L)
        val n2 = db.playLineDao().updateWeight(v, 1, "qq", -25, 3L)
        assertEquals(1, n)
        assertEquals(1, n2)
        assertEquals(-25, db.playLineDao().getByEpisode(v, 1).first { it.lineName == null }.weight)
        assertEquals(-25, db.playLineDao().getByEpisode(v, 1).first { it.sourceSiteId == 1L && it.lineName == "qq" }.weight)
        assertEquals(0, db.playLineDao().getByEpisode(v, 1).first { it.sourceSiteId == 2L }.weight)
    }

    // ---- WatchProgressDao ----

    @Test
    fun 进度upsert按设备隔离_同设备覆写() = runTest {
        val v = video("长征")
        db.seedProgress(WatchProgressEntity(deviceId = devA, videoId = v, episodeIndex = 1, positionSec = 10, updateTime = 1L))
        db.seedProgress(WatchProgressEntity(deviceId = devA, videoId = v, episodeIndex = 2, positionSec = 20, updateTime = 2L))
        db.seedProgress(WatchProgressEntity(deviceId = devB, videoId = v, episodeIndex = 5, positionSec = 50, updateTime = 3L))

        val a = db.progressDao().getProgress(devA, v)!!
        assertEquals(2, a.episodeIndex)
        assertEquals(20, a.positionSec)
        assertEquals(5, db.progressDao().getProgress(devB, v)!!.episodeIndex)
        // 同设备覆写=REPLACE 单行（设备隔离的本意），跨设备互不影响
        assertEquals(1, db.progressDao().getRecent(devA, 12).size)
        assertEquals(1, db.progressDao().getRecent(devB, 12).size)
    }

    @Test
    fun getRecentFlow查询反映最新写入() = runTest {
        val flow = db.progressDao().getRecentFlow(devA, 12)
        assertEquals(0, flow.first().size)
        val v = video("百团大战")
        db.seedProgress(WatchProgressEntity(deviceId = devA, videoId = v, episodeIndex = 1, updateTime = 1L))
        assertEquals(1, flow.first().size)
    }

    // ---- SourceSiteDao / TargetDao ----

    @Test
    fun 站点仅启用可见按id升序() = runTest {
        db.sourceSiteDao().insertAll(listOf(
            SourceSiteEntity(name = "禁用", apiUrl = "https://a", status = 0),
            SourceSiteEntity(name = "启用B", apiUrl = "https://b"),
            SourceSiteEntity(name = "启用A", apiUrl = "https://c")
        ))
        // getAllActive 按 id 升序：autoincrement 跟随插入序，启用B(id1) 在 启用A(id2) 前；禁用被过滤
        assertEquals(listOf("启用B", "启用A"), db.sourceSiteDao().getAllActive().map { it.name })
    }

    /** tb_target_list 由外部迁移脚本直写（DAO 无 insert），测试同路径用裸 SQL 播种 */
    private fun target(videoId: Long, order: Int, status: Int = 1) {
        db.openHelper.writableDatabase.execSQL(
            "INSERT INTO tb_target_list(video_id, sort_order, status, create_time) VALUES(?,?,?,?)",
            arrayOf(videoId, order, status, System.currentTimeMillis())
        )
    }

    @Test
    fun 片单按sort_order升序且过滤停用() = runTest {
        val v1 = video("百团大战")
        val v2 = video("上甘岭")
        val v3 = video("停用片")
        target(v3, order = 0)
        target(v2, order = 1)
        target(v1, order = 2)
        target(v3, order = 3, status = 0)
        assertEquals(listOf(v3, v2, v1), db.targetDao().getFeatured(12).map { it.videoId })
    }

    // ---- LocalRepository 组装层 ----

    private fun repo(): LocalRepository = LocalRepository(appContext)

    @Test
    fun getDetail多源线路聚合_按峰值权重降序_无名线路key留空段() = runTest {
        val v = video("亮剑")
        line(v, 2, "qq", 1, weight = 5); line(v, 2, "qq", 2, weight = 5)
        line(v, 1, "ff", 1, weight = 10)
        line(v, 3, null, 1, weight = 7)

        val d = repo().getDetail(v).getOrThrow()
        assertEquals("亮剑", d.title)
        assertEquals(3, d.lines.size)
        // key 里 NULL 线路名编码为空段（LineKey），显示名才兜底成 line3
        assertEquals(listOf("1#ff", "3#", "2#qq"), d.lines.map { it.lineKey })
        assertEquals("line3", d.lines[1].lineName)
        assertEquals(listOf(10, 7, 5), d.lines.map { it.weight })
        assertEquals(listOf(1, 2), d.lines.last().episodes.map { it.episodeIndex })
    }

    @Test
    fun requestPlay显式选线与权重兜底及未知线key失败() = runTest {
        val v = video("红色摇篮")
        line(v, 1, "ff", 1, url = "https://ff/1.m3u8", weight = 1)
        line(v, 2, "qq", 1, url = "https://qq/1.m3u8", weight = 9)
        line(v, 3, null, 1, url = "https://nl/1.m3u8", weight = 1)

        val byKey = repo().requestPlay(v, 1, "1#ff").getOrThrow()
        assertEquals("https://ff/1.m3u8", byKey.playUrl)
        assertEquals("1#ff", byKey.lineKey)

        // 详情页给出的 key 必须能原样喂回 requestPlay：NULL 线路名此前在这里必然"无可用线路"
        val nullNamed = repo().requestPlay(v, 1, "3#").getOrThrow()
        assertEquals("https://nl/1.m3u8", nullNamed.playUrl)
        assertEquals("3#", nullNamed.lineKey)

        val fallback = repo().requestPlay(v, 1, null).getOrThrow()
        assertEquals("https://qq/1.m3u8", fallback.playUrl)

        assertTrue(repo().requestPlay(v, 1, "9#nope").isFailure)
        assertTrue(repo().requestPlay(v, 1, "garbage").isFailure)
        assertTrue(repo().requestPlay(v, 99, null).isFailure)
    }

    @Test
    fun reportLineFail降权25_畸形lineKey静默成功() = runTest {
        val v = video("激情燃烧的岁月")
        line(v, 1, "ff", 1, weight = 100)
        repo().reportLineFail(v, "1#ff")
        assertEquals(75, db.playLineDao().getByEpisode(v, 1).first().weight)
        // 非 "site#name" 结构：不抛错、不改权重
        repo().reportLineFail(v, "garbage")
        repo().reportLineFail(v, "abc#ff")
        assertEquals(75, db.playLineDao().getByEpisode(v, 1).first().weight)
    }

    @Test
    fun 进度上报回读_详情带续播三元组() = runTest {
        val v = video("太行山上")
        repo().reportProgress(v, episodeIndex = 3, positionSec = 456, durationSec = 2700, lineKey = "2#qq")
        val d = repo().getDetail(v).getOrThrow()
        assertEquals(3, d.resumeEpisodeIndex)
        assertEquals(456, d.resumePositionSec)
        assertEquals("2#qq", d.resumeLineKey)
    }

    @Test
    fun getHomeScreen_无片单回落最新且软删进度被联查剔除() = runTest {
        val v1 = video("上甘岭", createTime = 2L)
        val v2 = video("亮剑", createTime = 1L, deleted = 1)
        repo().reportProgress(v1, episodeIndex = 2, positionSec = 30, durationSec = 100, lineKey = null)
        db.seedProgress(WatchProgressEntity(deviceId = devA, videoId = v2, episodeIndex = 1, updateTime = 9L))

        val home = repo().getHomeScreen().getOrThrow()
        // 无 target 片单 → featured 回落 latest 前 12；latest 按 create_time 降序且过滤软删
        assertEquals(listOf("上甘岭"), home.latest.map { it.title })
        assertEquals(listOf("上甘岭"), home.featured.map { it.title })
        // 亮剑已软删 → continueWatch 批量取卡片时被 status/deleted 过滤自然剔除（进度行仍在库）
        assertEquals(listOf("上甘岭"), home.continueWatch.map { it.title })
    }

    @Test
    fun getHomeScreen_有片单时featured按片单顺序_不受create_time影响() = runTest {
        val newer = video("新采集", createTime = 9L)
        val older = video("老片单", createTime = 1L)
        target(older, order = 0)
        target(newer, order = 1)

        val home = repo().getHomeScreen().getOrThrow()
        assertEquals(listOf("老片单", "新采集"), home.featured.map { it.title })
        // latest 仍按 create_time 降序
        assertEquals(listOf("新采集", "老片单"), home.latest.map { it.title })
    }

    // ---- 形态闸门（电视剧形态为先）----

    @Test
    fun 剧集形态活条目会让同名单集来件被拒() = runTest {
        val series = video("小小飞虎队", dedup = "小小飞虎队|2011")
        line(series, siteId = 1, lineName = "ff", ep = 1)
        line(series, siteId = 1, lineName = "ff", ep = 28)

        assertTrue(db.videoDao().rejectsMovieForm("小小飞虎队", episodeCount = 1))
        assertFalse(db.videoDao().rejectsMovieForm("小小飞虎队", episodeCount = 2))
        assertFalse(db.videoDao().rejectsMovieForm("八女投军", episodeCount = 1))
    }

    @Test
    fun 墓碑剧集与软删线路都不算剧集形态() = runTest {
        val tombstone = video("小小飞虎队", dedup = "小小飞虎队|2011", deleted = 1)
        line(tombstone, siteId = 1, lineName = "ff", ep = 20)
        assertFalse(db.videoDao().rejectsMovieForm("小小飞虎队", 1))

        val series = video("小小飞虎队", dedup = "小小飞虎队|2013")
        line(series, siteId = 1, lineName = "ff", ep = 20)
        assertTrue(db.videoDao().rejectsMovieForm("小小飞虎队", 1))

        db.playLineDao().softDeleteAllForVideo(series, now = 1L)
        assertFalse(db.videoDao().rejectsMovieForm("小小飞虎队", 1))
    }

    @Test
    fun 单集条目自己不会被自己挡住() = runTest {
        val movie = video("小小飞虎队", dedup = "小小飞虎队|1995")
        line(movie, siteId = 1, lineName = "ff", ep = 1)

        assertFalse(db.videoDao().rejectsMovieForm("小小飞虎队", 1))
    }

    @Test
    fun 补线路时单集进不了剧集条目_进电影条目照常() = runTest {
        val collector = CollectorService(appContext)
        val movieUrl = "HD中字\$https://a/m.m3u8"
        val seriesUrl = "第1集\$https://a/1.m3u8#第2集\$https://a/2.m3u8"

        val series = video("小小飞虎队", dedup = "小小飞虎队|2011")
        collector.insertPlayLines(series, 1, CmsVideoItem(vodId = "s", name = "小小飞虎队", playUrl = seriesUrl))
        assertEquals(2, db.playLineDao().maxActiveEpisodeIndex(series))

        // 单集（电影形态）线路想并进 2 集的剧集条目：一条都不写
        assertEquals(0, collector.insertPlayLines(series, 1, CmsVideoItem(vodId = "m", name = "小小飞虎队", playUrl = movieUrl)))
        assertEquals(2, db.playLineDao().maxActiveEpisodeIndex(series))

        // 同一部单集线路并进电影形态条目：照常写入
        val movie = video("小小飞虎队", dedup = "小小飞虎队|1995")
        assertEquals(1, collector.insertPlayLines(movie, 1, CmsVideoItem(vodId = "m", name = "小小飞虎队", playUrl = movieUrl)))
    }
}
