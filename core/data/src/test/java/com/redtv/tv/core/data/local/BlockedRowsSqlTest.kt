package com.redtv.tv.core.data.local

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.sql.DriverManager

/**
 * 拦停分区的 SQL 验真：跑在**预置片库副本**上。
 * 为什么不用 androidTest：护片库是硬约束（禁跑 connectedAndroidTest，见记忆）；
 * 为什么不用 node 脚本：用户永久禁止新建任何脚本文件。所以用已在 classpath 上的 sqlite-jdbc。
 *
 * Room 的 @Query 里带命名参数，JVM 侧执行不了，这里跑同一语义的手写版；
 * 每条都配一句「Daos.kt 源码里必须原样出现这段谓词」的守卫——两份 SQL 一旦漂移，守卫先红。
 *
 * 每条测试各拿一份副本（JUnit4 每个方法一个新实例，`conn` 跟着实例走），所以探针互不污染，
 * `出厂预置库里没有任何拦停行` 才不会被别针测试插的探针假红。
 */
class BlockedRowsSqlTest {

    private val assets by lazy {
        // L4 阶段 C：测试随数据层搬到 :core:data（工作目录 core/data），预置库仍在 app 的 assets
        val dir = listOf("src/main/assets", "../../app/src/main/assets", "app/src/main/assets")
            .map { File(it) }
            .firstOrNull { it.isDirectory } ?: error("找不到 assets 目录，测试须从模块根或仓库根跑")
        dir
    }

    private val daoSource by lazy {
        val parts = listOf("VideoDao.kt", "PlayLineDao.kt", "WatchProgressDao.kt").flatMap { name ->
            listOf("src/main/java/com/redtv/tv/core/data/local/$name",
                "app/src/main/java/com/redtv/tv/core/data/local/$name")
        }
            .map { File(it) }.filter { it.isFile }
            .map { it.readText(Charsets.UTF_8) }
        check(parts.isNotEmpty()) { "找不到拆分后的 DAO 源码文件，守卫失效" }
        parts.joinToString("\n")
    }

    /**
     * 副本连接：第一次用时打开、@After 关掉。
     * 关它不是为了好看——Windows 上连接没关，deleteOnExit 就删不掉那个 15 MB 临时文件。
     */
    private var conn: java.sql.Connection? = null

    private val db: java.sql.Connection
        get() = conn ?: run {
            val copy = File.createTempFile("redtv-blocked", ".db").apply { deleteOnExit() }
            File(assets, "redtv.db").copyTo(copy, overwrite = true)
            DriverManager.getConnection("jdbc:sqlite:" + copy.path.replace('\\', '/')).also {
                // 预置库是 MOD-1C 之前的 v1 库：JVM 侧没有 Room 的迁移链，补上同名的一列才插得进探针
                it.createStatement().use { st ->
                    st.execute("ALTER TABLE tb_video ADD COLUMN mod1_state INTEGER NOT NULL DEFAULT 1")
                }
                conn = it
            }
        }

    @After
    fun closeDb() {
        conn?.close()
        conn = null
    }

    /** 探针行一律 ASCII 题名，绝不与库内 1345 行撞 dedup_key */
    private fun insertProbe(
        tag: String,
        status: Int,
        deleted: Int,
        createTime: Long,
        year: String? = null,
        state: Int = 1
    ): Long {
        val title = "zz-probe-$tag"
        db.prepareStatement(
            "INSERT INTO tb_video (title, year, dedup_key, red_theme, status, create_time, update_time, deleted, mod1_state) " +
                "VALUES (?,?,?,?,?,?,?,?,?)"
        ).use { ps ->
            ps.setString(1, title)
            if (year == null) ps.setNull(2, java.sql.Types.VARCHAR) else ps.setString(2, year)
            ps.setString(3, "$title|"); ps.setInt(4, 1)
            ps.setInt(5, status); ps.setLong(6, createTime); ps.setLong(7, createTime)
            ps.setInt(8, deleted); ps.setInt(9, state); ps.executeUpdate()
        }
        db.prepareStatement("SELECT last_insert_rowid()").use { ps ->
            ps.executeQuery().let { r -> r.next(); return r.getLong(1) }
        }
    }

    private fun insertLine(videoId: Long, index: Int, lineName: String? = "probe") {
        db.prepareStatement(
            "INSERT INTO tb_play_line (video_id, source_site_id, line_name, episode_index, episode_name, " +
                "play_url, weight, create_time, update_time, deleted) VALUES (?,?,?,?,?,?,?,?,?,?)"
        ).use { ps ->
            ps.setLong(1, videoId); ps.setLong(2, 1)
            if (lineName == null) ps.setNull(3, java.sql.Types.VARCHAR) else ps.setString(3, lineName)
            ps.setInt(4, index); ps.setString(5, "第${index}集"); ps.setString(6, "https://probe/x.m3u8")
            ps.setInt(7, 0); ps.setLong(8, 0L); ps.setLong(9, 0L); ps.setInt(10, 0)
            ps.executeUpdate()
        }
    }

    private fun count(sql: String): Int = db.prepareStatement(sql).use { ps ->
        ps.executeQuery().let { r -> r.next(); r.getInt(1) }
    }

    private fun maxTime(sql: String): Long = db.prepareStatement(sql).use { ps ->
        ps.executeQuery().let { r -> r.next(); r.getLong(1) }
    }

    private fun idsOf(sql: String): List<Long> = db.prepareStatement(sql).use { ps ->
        ps.executeQuery().let { r -> buildList { while (r.next()) add(r.getLong(1)) } }
    }

    /** 探针时间放在 2100 年，稳超库内任何 create_time（预置库最新入库在 2026 年）：
     *  这样"谁最大""谁在游标之后"测的都是探针之间的先后，不会被存量行盖掉 */
    private val probeBase = 4_102_444_800_000L

    private fun reviewQueueIds(sinceMs: Long) = idsOf(reviewSql("getReviewRows", sinceMs, 0))

    private val reviewQuery by lazy { reviewSql("getReviewRows", 0, 0) }

    private fun reviewPageIds(sinceMs: Long, limit: Int, order: String = "ASC"): List<Long> {
        val sql = reviewSql("getReviewRows", sinceMs, Long.MAX_VALUE, limit)
        return idsOf(sql.replace("v.create_time ASC", "v.create_time $order"))
    }

    /** 直接执行两条生产查询，绑定 Room 的命名参数，不另外手抄分页逻辑。 */
    private fun reviewSql(name: String, time: Long, id: Long, limit: Int = 101): String =
        daoSource.substringBefore("suspend fun $name(").substringAfterLast("@Query(")
            .trim().removeSuffix(")").trim('"')
            .replace(":sinceMs", time.toString()).replace(":sinceId", id.toString()).replace(":limit", limit.toString())

    @Test
    fun `第100和101条同毫秒时下页和角标都剩一条`() {
        val ids = (1..101).map { insertProbe("tie$it", 1, 0, probeBase + minOf(it, 100), state = 2) }
        val page = idsOf(reviewSql("getReviewRows", probeBase, 0)).take(100)
        assertEquals(ids.take(100), page)
        assertEquals(1, count(reviewSql("countReviewDoubtRows", probeBase + 100, page.last())))
        assertEquals(ids.takeLast(1), idsOf(reviewSql("getReviewRows", probeBase + 100, page.last())))
    }

    @Test
    fun `跨三页同一毫秒保守重看旧边界并逐页清零`() {
        val ids = (1..235).map { insertProbe("same$it", 1, 0, probeBase, state = 2) }
        insertProbe("fit", 1, 0, probeBase, state = 1)
        insertProbe("blocked", 0, 0, probeBase, state = 2)
        insertProbe("deleted", 1, 1, probeBase, state = 2)
        val seen = mutableListOf<Long>()
        for (left in listOf(235, 135, 35, 0)) {
            val last = seen.lastOrNull() ?: 0L
            assertEquals(left, count(reviewSql("countReviewDoubtRows", probeBase, last)))
            val rows = idsOf(reviewSql("getReviewRows", probeBase, last))
            assertEquals(minOf(101, left), rows.size)
            seen += rows.take(100)
        }
        assertEquals(ids, seen)
    }

    @Test
    fun `单片清退不能清除其他停用或正常影片的进度`() {
        val repository = File("src/main/java/com/redtv/tv/core/data/ReviewRepository.kt").readText()
        val method = repository.substringAfter("suspend fun purgeReviewed(")
            .substringAfter("progressDao().").substringBefore("(")
        val sql = daoSource.substringBefore("suspend fun $method(").substringAfterLast("@Query(")
            .trim().removeSuffix(")").trim('"').replace(":videoId", "1")
        DriverManager.getConnection("jdbc:sqlite::memory:").use { memory ->
            memory.createStatement().use { st ->
                st.execute("CREATE TABLE tb_video(id INTEGER PRIMARY KEY, deleted, status)")
                st.execute("CREATE TABLE tb_watch_progress(video_id)")
                st.execute("INSERT INTO tb_video VALUES (1,1,0),(2,0,0),(3,0,1)")
                st.execute("INSERT INTO tb_watch_progress VALUES (1),(1),(2),(3)")
                assertEquals(2, st.executeUpdate(sql))
                st.executeQuery("SELECT video_id FROM tb_watch_progress ORDER BY video_id").use { rows ->
                    assertEquals(listOf(2, 3), buildList { while (rows.next()) add(rows.getInt(1)) })
                }
            }
        }
    }

    private fun maxTimeOfIds(ids: List<Long>): Long =
        maxTime("SELECT MAX(create_time) FROM tb_video WHERE id IN (${ids.joinToString(",")})")

    @Test
    fun `出厂预置库里没有任何拦停行`() {
        assertEquals(
            "status=0 且 deleted=0 应当是空闲语义，一旦非空说明本计划的前提变了",
            0, count("SELECT COUNT(*) FROM tb_video WHERE deleted = 0 AND status = 0")
        )
    }

    @Test
    fun `只有模型判待确认的行进复查队列，拦停行与判符合的都不进`() {
        val blocked = insertProbe("q1", status = 0, deleted = 0, createTime = probeBase + 3_000, state = 1)
        val fit = insertProbe("q2", status = 1, deleted = 0, createTime = probeBase + 2_000, state = 1)
        val doubt = insertProbe("q3", status = 1, deleted = 0, createTime = probeBase, state = 2)
        val since = probeBase - 1

        assertEquals("复查队列里应当只剩那条待确认探针", listOf(doubt), reviewQueueIds(since))
        assertFalse("拦停行漏进了复查队列", blocked in reviewQueueIds(since))
        assertFalse("模型判符合的活条目漏进了复查队列", fit in reviewQueueIds(since))
        assertEquals(
            "待查计数与队列必须同口径（拦停行、判符合的都不算待查）",
            1, count(reviewSql("countReviewDoubtRows", since, 0))
        )
        // 三条一起读才见得出牙齿：判符合那条时间最晚，只摘掉 mod1_state 护栏就会被它把游标推走
        assertEquals(
            "带三态护栏的游标只认待确认行",
            probeBase,
            maxTime("SELECT IFNULL(MAX(create_time),0) FROM tb_video WHERE deleted = 0 AND status = 1 AND mod1_state = 2")
        )
        assertEquals(
            "对照：只摘掉 mod1_state 护栏，游标被判符合的活条目推到更晚，说明三态条件真的有用",
            probeBase + 2_000,
            maxTime("SELECT IFNULL(MAX(create_time),0) FROM tb_video WHERE deleted = 0 AND status = 1")
        )
        assertEquals(
            "对照：连 status 护栏一起摘掉时游标被拦停行推得更晚，说明 status 那道也有用",
            probeBase + 3_000,
            maxTime("SELECT IFNULL(MAX(create_time),0) FROM tb_video WHERE deleted = 0")
        )
    }

    /**
     * DEF-R-A 的方向：队列按入库时间**升序**取最早一页，游标推到本页最新一条后，
     * 下一轮 `> 游标` 正好接上没显示过的那批——418 条分五轮，每轮恰好 100，不漏不重。
     * 负向对照是修复前的 DESC：第一页取到最新两条，游标一推，剩下三条全被压在游标下面，
     * 这就是设备轮「待查 418 → 按两次 → 待查 99」的缩微版。
     */
    @Test
    fun `复查队列升序分页：游标推进后不漏不重`() {
        val since = probeBase - 1
        val p1 = insertProbe("pg1", status = 1, deleted = 0, createTime = probeBase + 1_000, state = 2)
        val p2 = insertProbe("pg2", status = 1, deleted = 0, createTime = probeBase + 2_000, state = 2)
        val p3 = insertProbe("pg3", status = 1, deleted = 0, createTime = probeBase + 3_000, state = 2)
        val p4 = insertProbe("pg4", status = 1, deleted = 0, createTime = probeBase + 4_000, state = 2)
        val p5 = insertProbe("pg5", status = 1, deleted = 0, createTime = probeBase + 5_000, state = 2)

        val first = reviewPageIds(since, 2)
        assertEquals("第一页必须取最早两条", listOf(p1, p2), first)
        val second = reviewPageIds(maxTimeOfIds(first), 2)
        assertEquals("游标推进到本页最新后，正好接上没显示的两条", listOf(p3, p4), second)
        val third = reviewPageIds(maxTimeOfIds(second), 2)
        assertEquals("最后一条也不漏", listOf(p5), third)
        assertEquals("五条探针看完之后队列归零", emptyList<Long>(), reviewPageIds(maxTimeOfIds(third), 2))

        val descFirst = reviewPageIds(since, 2, order = "DESC")
        assertEquals("对照：修复前的 DESC 先取最新两条", listOf(p5, p4), descFirst)
        assertEquals(
            "对照：DESC 页推到本页最新后，三条没显示过的探针全被跳过——这就是 DEF-R-A 本身",
            emptyList<Long>(), reviewPageIds(maxTimeOfIds(descFirst), 2, order = "DESC")
        )
    }


    @Test
    fun `拦停行仍在拒回采名单里`() {
        val blocked = insertProbe("d1", status = 0, deleted = 0, createTime = probeBase)
        val keys = db.prepareStatement("SELECT dedup_key FROM tb_video WHERE deleted = 0").use { ps ->
            ps.executeQuery().let { r -> buildList { while (r.next()) add(r.getString(1)) } }
        }
        assertTrue("dedup_key 名单不许过滤 status：$blocked", keys.contains("zz-probe-d1|"))

        // 判重合池（getActiveForDedup）必须排除拦停行；下面那句不过滤的对照证明"排除"来自护栏而不是探针没插进去
        val pool = idsOf("SELECT id FROM tb_video WHERE deleted = 0 AND status = 1")
        assertFalse("拦停行进了 pickKeeper 的池子，会把已批准的重复行静默合掉", blocked in pool)
        assertTrue("对照：探针确实入库了（不过滤 status 时它在池子里）", blocked in idsOf("SELECT id FROM tb_video WHERE deleted = 0"))
    }

    @Test
    fun `放行只改状态，线路一直都在`() {
        val blocked = insertProbe("r1", status = 0, deleted = 0, createTime = probeBase, state = 0)
        insertLine(blocked, 1); insertLine(blocked, 2)
        assertEquals(2, count("SELECT COUNT(*) FROM tb_play_line WHERE video_id = $blocked AND deleted = 0"))
        assertFalse("放行前它不在复查队列里", blocked in reviewQueueIds(probeBase - 1))

        val changed = db.prepareStatement(
            "UPDATE tb_video SET status = 1, mod1_state = 1, update_time = 7 WHERE id = ? AND deleted = 0 AND status = 0"
        ).use { ps -> ps.setLong(1, blocked); ps.executeUpdate() }
        assertEquals(1, changed)
        assertEquals(
            "放行 UPDATE 必须幂等：第二次改 0 行，不然重复点会把 update_time 反复刷新",
            0,
            db.prepareStatement(
                "UPDATE tb_video SET status = 1, mod1_state = 1, update_time = 8 WHERE id = $blocked AND deleted = 0 AND status = 0"
            ).use { it.executeUpdate() }
        )

        assertEquals(
            "放行必须把三态写成符合：写成别的话目录那条 mod1_state = 1 会让它虽然放行却永远不露面",
            1, count("SELECT mod1_state FROM tb_video WHERE id = $blocked")
        )
        assertFalse("放行＝用户裁定保留（符合），不该再回到待确认队列", blocked in reviewQueueIds(probeBase - 1))
        assertEquals("放行后线路一条都没少", 2, count("SELECT COUNT(*) FROM tb_play_line WHERE video_id = $blocked AND deleted = 0"))
    }

    /**
     * 清退迁移的普查只认活条目：MOD-1 之后 `deleted = 0` **不再等于**「在片库里露着」，
     * 被模型拦停的行同为 `deleted = 0`、只把 `status` 换成 0。少了这道护栏，一次开机普查会把
     * 用户还没裁的拦停行直接写成墓碑，而拦停分区的原话是「可查、可一键复活」。
     *
     * 这里跑的是与三条 @Query 同语义的手写版；真正咬人的是下面那条源码守卫——
     * 两份 SQL 一旦漂移（有人回滚了 status=1），守卫先红。
     */
    @Test
    fun `清退普查只命中活条目不命中拦停行`() {
        val blocked = insertProbe("mig-blk", status = 0, deleted = 0, createTime = probeBase)
        val alive = insertProbe("mig-alive", status = 1, deleted = 0, createTime = probeBase)
        val prefix = "zz-probe-mig"

        assertEquals("带护栏的普查只命中活条目", listOf(alive),
            idsOf("SELECT id FROM tb_video WHERE title LIKE '$prefix%' AND deleted = 0 AND status = 1"))
        assertTrue(
            "对照：护栏摘掉时拦停行确实会被数进去，说明上面那句的排除来自 status=1 而不是探针没插对",
            blocked in idsOf("SELECT id FROM tb_video WHERE title LIKE '$prefix%' AND deleted = 0")
        )
    }

    /**
     * `year IS :year` 是 SQLite 的 NULL 安全比较：传空年只命中空年行，传年份只命中该年行。
     * 生产侧清退普查与墓碑定位（`getActiveIdsByTitleYear` 等）全靠它区分「同名不同年」，
     * Room 只校验语法与列绑定、不校验匹配集，所以在这里真跑一遍。
     * 负向对照是 `year = ?`：三值逻辑下它查空年恒零行——这正是本批把哨兵写法换成 IS 的理由，
     * 也是有人写回 `=` 时这条会当场变红的原因。
     */
    @Test
    fun `year IS 谓词：空年只命中空年，年份互不串门`() {
        val nullYear = insertProbe("year-null", status = 1, deleted = 0, createTime = probeBase)
        val y2021 = insertProbe("year-2021", status = 1, deleted = 0, createTime = probeBase, year = "2021")
        val y2012 = insertProbe("year-2012", status = 1, deleted = 0, createTime = probeBase, year = "2012")

        fun byIs(year: String?): List<Long> = db.prepareStatement(
            "SELECT id FROM tb_video WHERE title LIKE 'zz-probe-year-%' AND year IS ? AND deleted = 0 AND status = 1 ORDER BY id"
        ).use { ps ->
            if (year == null) ps.setNull(1, java.sql.Types.VARCHAR) else ps.setString(1, year)
            ps.executeQuery().let { r -> buildList { while (r.next()) add(r.getLong(1)) } }
        }
        fun byEq(year: String?): List<Long> = db.prepareStatement(
            "SELECT id FROM tb_video WHERE title LIKE 'zz-probe-year-%' AND year = ? AND deleted = 0 AND status = 1 ORDER BY id"
        ).use { ps ->
            if (year == null) ps.setNull(1, java.sql.Types.VARCHAR) else ps.setString(1, year)
            ps.executeQuery().let { r -> buildList { while (r.next()) add(r.getLong(1)) } }
        }

        assertEquals("传空年只该命中空年那行", listOf(nullYear), byIs(null))
        assertEquals("年份 2021 只该命中 2021 那行", listOf(y2021), byIs("2021"))
        assertEquals("年份 2012 只该命中 2012 那行", listOf(y2012), byIs("2012"))
        assertFalse("同名不同年不得互相命中：查 2021 捎上了 2012", y2012 in byIs("2021"))

        assertEquals("对照：`=` 查空年恒零行（三值逻辑），这就是生产谓词必须写 IS 的原因", emptyList<Long>(), byEq(null))
        assertEquals("对照：非空年份上 `=` 与 IS 等价", listOf(y2021), byEq("2021"))
    }

    /**
     * `line_name IS :lineName` 是 [Daos.setWeight] / [Daos.updateWeight] 的线路定位条件：
     * 源站没给线路名的那条线路（NULL）只能被空值命中，不能被某个具体线路名捎带。
     * 这里直接跑生产 UPDATE 的形状并读回权重——匹配集错了就是给别的线路改了权重。
     */
    @Test
    fun `line_name IS 谓词：空线路名只被空值命中`() {
        val video = insertProbe("line", status = 1, deleted = 0, createTime = probeBase)
        insertLine(video, 1, lineName = null)
        insertLine(video, 2, lineName = "probe-line")

        fun bump(lineName: String?): Int = db.prepareStatement(
            "UPDATE tb_play_line SET weight = weight + 5 WHERE video_id = ? AND source_site_id = 1 AND line_name IS ? AND deleted = 0"
        ).use { ps ->
            ps.setLong(1, video)
            if (lineName == null) ps.setNull(2, java.sql.Types.VARCHAR) else ps.setString(2, lineName)
            ps.executeUpdate()
        }
        fun weights(): List<Int> = db.prepareStatement(
            "SELECT weight FROM tb_play_line WHERE video_id = $video ORDER BY episode_index"
        ).use { ps -> ps.executeQuery().let { r -> buildList { while (r.next()) add(r.getInt(1)) } } }

        assertEquals("空线路名只该改 1 行", 1, bump(null))
        assertEquals("被改的必须是空名那条", listOf(5, 0), weights())
        assertEquals("具体线路名只该改 1 行", 1, bump("probe-line"))
        assertEquals("各自只涨自己的权重", listOf(5, 5), weights())
        assertEquals(
            "对照：`=` 查空线路名恒零行——写回 = 就会静默改不到源站没给名字的线路",
            0,
            db.prepareStatement(
                "UPDATE tb_play_line SET weight = weight + 9 WHERE video_id = $video AND line_name = NULL"
            ).use { it.executeUpdate() }
        )
        assertEquals("对照执行后权重不变", listOf(5, 5), weights())
    }

    /**
     * 漂移守卫：测试里的手写 SQL 与 Daos.kt 的 @Query 必须是同一段谓词，改一处就要在这里红。
     * 拦停语义（`deleted = 0 AND status = 0`）一旦从某条普查里掉出去，用户在复查页还没看到的条目
     * 就会被开机迁移静默写成墓碑。
     */
    @Test
    fun `Daos 源码里的谓词与本测试一致`() {
        assertTrue(
            "getReviewRows 缺 mod1_state=2（判符合的活条目不该进复查队列）",
            daoSource.contains("WHERE v.deleted = 0 AND v.status = 1 AND v.mod1_state = 2")
        )
        assertTrue(
            "getReviewRows 必须按入库时间升序取最早一页（DEF-R-A：游标只能往前推）",
            reviewQuery.contains("ORDER BY v.create_time ASC, v.id ASC LIMIT 101")
        )
        assertFalse(
            "DESC 会把没显示过的更早条目压在游标下面（设备轮 418→99 已证伪）",
            reviewQuery.contains("ORDER BY v.create_time DESC")
        )
        assertTrue(
            "countReviewDoubtRows 与队列不同谓词（同一段三态条件）",
            reviewSql("countReviewDoubtRows", 10, 20).contains("WHERE v.deleted = 0 AND v.status = 1 AND v.mod1_state = 2")
        )
        assertFalse(
            "旧的 countReviewRows 还在：计数会退回只看新增、与队列不同口径",
            daoSource.contains("suspend fun countReviewRows")
        )
        assertTrue("getActiveForDedup 缺 status=1", daoSource.contains("SELECT id, title, year, description FROM tb_video WHERE deleted = 0 AND status = 1"))
        assertTrue("getAllDedupKeys 不许加 status 过滤", daoSource.contains("SELECT dedup_key FROM tb_video WHERE deleted = 0\""))
        assertTrue("拦停分区谓词漂移", daoSource.contains("WHERE v.deleted = 0 AND v.status = 0"))
        assertTrue("countBlockedRows 缺 status=0", daoSource.contains("SELECT COUNT(*) FROM tb_video WHERE deleted = 0 AND status = 0"))
        assertTrue("放行 UPDATE 漂移", daoSource.contains("SET status = 1, mod1_state = 1, update_time = :now WHERE id = :id AND deleted = 0 AND status = 0"))
        assertTrue("墓碑复活必须重置 mod1_state（残留 0 会让行 status=1 却在目录里永久不可见）",
            daoSource.contains("SET deleted = 0, status = 1, mod1_state = 1, update_time = :now WHERE id = :id"))
        assertTrue("getActiveIdsByTitleYear 缺 status=1（清退普查会把拦停行写成墓碑）",
            daoSource.contains("SELECT id FROM tb_video WHERE title = :title AND year IS :year AND deleted = 0 AND status = 1"))
        assertTrue("getActiveTitleRows 缺 status=1（赛事清扫普查同上）",
            daoSource.contains("SELECT id, title FROM tb_video WHERE deleted = 0 AND status = 1"))
        assertTrue("getActiveSingleEpisodeIds 缺 status=1（单集形态清扫同上）",
            daoSource.contains("SELECT v.id FROM tb_video v WHERE v.deleted = 0 AND v.status = 1"))
        assertTrue("deleteProgressOfPurged 口径漂移（墓碑 deleted=1 与拦停 status=0 都算清退态）",
            daoSource.contains("DELETE FROM tb_watch_progress WHERE video_id IN (SELECT id FROM tb_video WHERE deleted = 1 OR status = 0)"))
        assertTrue("updateWeight 的线路定位漂移（Room 把 IFNULL 哨兵截断成 = 会静默改不到空名线路）",
            daoSource.contains("UPDATE tb_play_line SET weight = weight + :delta, update_time = :now WHERE video_id = :videoId AND source_site_id = :siteId AND IFNULL(line_name, '##NULL##') = IFNULL(:lineName, '##NULL##') AND deleted = 0"))
        assertTrue("setWeight 的线路定位漂移（绝对值写权只碰活线路，墓碑行名下的线路不该被复活）",
            daoSource.contains("UPDATE tb_play_line SET weight = :weight, update_time = :now WHERE video_id = :videoId AND source_site_id = :siteId AND line_name IS :lineName AND deleted = 0"))
    }

    /**
     * 有意留下的例外，写进守卫而不是留给口头解释：`countActiveSeriesWithTitle` 是**采集端形态闸门**
     * 用的（唯一调用方 `VideoDedup.kt:34`），不是清退普查，所以它跟着 `getAllDedupKeys` 的口径走——
     * 拦停行仍然占住自己的题名字段，同名新条目照样拒收。
     * 给它补 `status = 1` 会**当场改掉今天的采集行为**（拦停行不再压住同名多集条目），
     * 那撞的是「功能不变」硬约束，要改得先立任务裁。谁在那条 @Query 里加 status，这里就红。
     */
    @Test
    fun `形态闸门那条查询有意不带 status 过滤`() {
        val formGate = daoSource.substringAfter("形态闸门用").substringBefore("suspend fun countActiveSeriesWithTitle")
        assertTrue("找不到形态闸门那条查询，守卫本身失效了", formGate.isNotEmpty())
        assertFalse(
            "countActiveSeriesWithTitle 加了 status 过滤＝改了采集端今天的拒收口径，需先裁定再动",
            formGate.contains("status")
        )
    }

    /**
     * 两分区的"线路数"必须是同一段口径。两条 @Query 各抄一遍子查询，抄漏一侧（比如掉了
     * `l.deleted = 0`）就会出现同一部片在复查卡上 2 条、在拦停卡上 5 条——而拦停卡那句
     * 「共几条线路」正是用户决定放不放行的依据。
     */
    @Test
    fun `两分区的线路数子查询逐字相同`() {
        val shared = "IFNULL((SELECT COUNT(*) FROM tb_play_line l WHERE l.video_id = v.id AND l.deleted = 0), 0) AS line_count"
        assertEquals(
            "getReviewRows 与 getBlockedRows 的 line_count 只允许这一种写法（出现次数变了就是有人在某一边改了口径）",
            2, Regex(Regex.escape(shared)).findAll(daoSource).count()
        )
    }

    /** 集数只有复查卡用得上：拦停卡的原话是「它是谁、什么时候进来的、几条线路」，不含选集信息 */
    @Test
    fun `集数口径只出现在复查分区`() {
        val blockedQuery = daoSource.substringAfter("拦停分区的一页").substringBefore("suspend fun getBlockedRows")
        assertTrue("找不到 getBlockedRows 那段 @Query，守卫失效", blockedQuery.contains("SELECT v.id AS video_id"))
        assertFalse("拦停查询里混进了 episode_index（页面没有这一栏，多取一列等于白拉数据）",
            blockedQuery.contains("episode_index"))
    }

    @Test
    fun blockedWindowHandlesFiftyOneTiedRowsWithoutReleasingOrSkipping() {
        val ids = (1..51).map { insertProbe("blocked-page-$it", 0, 0, probeBase) }.reversed()
        insertProbe("blocked-tombstone", 0, 1, probeBase)
        insertProbe("blocked-live", 1, 0, probeBase)
        fun query(time: Long?, id: Long) = reviewSql("getBlockedRows", 0, 0, 51)
            .replace(":beforeMs", time?.toString() ?: "NULL")
            .replace(":beforeId", id.toString())
        val window = idsOf(query(null, 0))
        assertEquals(ids, window)
        assertEquals(ids.takeLast(1), idsOf(query(probeBase, window[49])))
        assertEquals(51, count("SELECT COUNT(*) FROM tb_video WHERE deleted = 0 AND status = 0"))
    }

    @Test
    fun blockedQueryReturnsAvailableEvidenceEvenWithZeroLines() {
        val id = insertProbe("blocked-evidence", 0, 0, probeBase)
        db.createStatement().use { st ->
            st.executeUpdate("UPDATE tb_video SET source_site_id = (SELECT MIN(id) FROM tb_source_site), " +
                "description = 'sample plot', category = 'sample category' WHERE id = $id")
            val sql = reviewSql("getBlockedRows", 0, 0, 51)
                .replace(":beforeMs", "NULL").replace(":beforeId", "0")
            val source = st.executeQuery("SELECT name FROM tb_source_site ORDER BY id LIMIT 1").use {
                assertTrue(it.next())
                it.getString(1)
            }
            st.executeQuery(sql).use {
                assertTrue(it.next())
                assertEquals(id, it.getLong("video_id"))
                assertEquals(0, it.getInt("line_count"))
                assertTrue(it.metaData.columnCount >= 8)
                assertEquals(source, it.getString("source_name"))
                assertEquals("sample plot", it.getString("synopsis"))
                assertEquals("sample category", it.getString("category"))
            }
        }
    }
}
