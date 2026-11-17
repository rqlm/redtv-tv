package com.redtv.tv.core.data.local

import com.redtv.tv.core.data.WatchProgressRules
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.sql.DriverManager

/**
 * 首页目录键查询（`Daos.getCatalogKeys`）的真 SQL 验真：跑在**预置片库副本**上。
 *
 * 为什么不用 androidTest：护片库是硬约束（禁跑 connectedAndroidTest）；
 * 为什么不用 node 脚本：用户永久禁止新建任何脚本文件。所以用已在 classpath 上的 sqlite-jdbc
 * （打法与 [BlockedRowsSqlTest] 一致：Room 的 @Query 带命名参数，JVM 侧跑同语义的手写版，
 *   另配一条「Daos.kt 源码里必须原样出现这段」的漂移守卫）。
 *
 * 分页之下这三件事一旦漂了，用户看到的就是"翻页有重复卡/漏卡"或"表头数字比片库少"：
 * ①取回的集合与旧的整卡查询一致（过滤口径没变）②没有上限（不再静默截断）③顺序确定（有兜底键）。
 */
class CatalogKeysSqlTest {

    private val assets by lazy {
        // L4 阶段 C：测试随数据层搬到 :core:data（工作目录 core/data），预置库仍在 app 的 assets
        listOf("src/main/assets", "../../app/src/main/assets", "app/src/main/assets")
            .map { File(it) }
            .firstOrNull { it.isDirectory } ?: error("找不到 assets 目录，测试须从模块根或仓库根跑")
    }

    private val daoSource by lazy {
        listOf(
            "src/main/java/com/redtv/tv/core/data/local/VideoDao.kt",
            "app/src/main/java/com/redtv/tv/core/data/local/VideoDao.kt"
        ).map { File(it) }.firstOrNull { it.isFile }?.readText(Charsets.UTF_8)
            ?: error("找不到 VideoDao.kt，守卫失效")
    }

    private var conn: java.sql.Connection? = null

    private val db: java.sql.Connection
        get() = conn ?: run {
            val copy = File.createTempFile("redtv-catkeys", ".db").apply { deleteOnExit() }
            File(assets, "redtv.db").copyTo(copy, overwrite = true)
            DriverManager.getConnection("jdbc:sqlite:" + copy.path.replace('\\', '/')).also { conn = it }
        }

    @After
    fun closeDb() {
        conn?.close()
        conn = null
    }

    /** 目录键：与 `Daos.getCatalogKeys` 同语义（`:limit` 换成字面量，其余逐字一致） */
    private fun catalogKeys(orderBy: String = ORDER_WITH_TIEBREAK, limitClause: String = ""): List<CatalogKey> =
        db.prepareStatement(
            """SELECT v.id AS id,
               IFNULL((SELECT MAX(l.episode_index) FROM tb_play_line l WHERE l.video_id = v.id AND l.deleted = 0), 0) AS episodeCount
               FROM tb_video v WHERE v.status = 1 AND v.deleted = 0
               $orderBy$limitClause"""
        ).use { ps ->
            ps.executeQuery().let { r ->
                buildList { while (r.next()) add(CatalogKey(r.getLong(1), r.getInt(2))) }
            }
        }

    /** 旧 `Daos.getCatalogBrief`（S3 已删）的 id 列：留着当"新目录没漏没多"的对照基准 */
    private fun oldCatalogIds(limit: Int): List<Long> = db.prepareStatement(
        """SELECT v.id FROM tb_video v WHERE v.status = 1 AND v.deleted = 0
           ORDER BY v.category ASC, v.create_time DESC LIMIT $limit"""
    ).use { ps -> ps.executeQuery().let { r -> buildList { while (r.next()) add(r.getLong(1)) } } }

    private fun countActive(): Int = db.prepareStatement(
        "SELECT COUNT(*) FROM tb_video WHERE status = 1 AND deleted = 0"
    ).use { ps -> ps.executeQuery().let { r -> r.next(); r.getInt(1) } }

    private fun insertProbe(tag: String, createTime: Long, category: String? = null): Long {
        val title = "zz-probe-$tag"
        db.prepareStatement(
            "INSERT INTO tb_video (title, year, category, dedup_key, red_theme, status, create_time, update_time, deleted) " +
                "VALUES (?,?,?,?,1,1,?,?,0)"
        ).use { ps ->
            ps.setString(1, title)
            ps.setNull(2, java.sql.Types.VARCHAR)
            if (category == null) ps.setNull(3, java.sql.Types.VARCHAR) else ps.setString(3, category)
            ps.setString(4, "$title|")
            ps.setLong(5, createTime); ps.setLong(6, createTime)
            ps.executeUpdate()
        }
        return db.prepareStatement("SELECT last_insert_rowid()").use { ps ->
            ps.executeQuery().let { r -> r.next(); r.getLong(1) }
        }
    }

    private fun insertLine(videoId: Long, index: Int) {
        db.prepareStatement(
            "INSERT INTO tb_play_line (video_id, source_site_id, line_name, episode_index, episode_name, " +
                "play_url, weight, create_time, update_time, deleted) VALUES (?,1,'probe',?,?,'https://probe/x.m3u8',0,0,0,0)"
        ).use { ps ->
            ps.setLong(1, videoId); ps.setInt(2, index); ps.setString(3, "第${index}集")
            ps.executeUpdate()
        }
    }

    private fun insertProgress(videoId: Long, episodeIndex: Int, positionSec: Int, durationSec: Int) {
        db.prepareStatement(
            "INSERT INTO tb_watch_progress (device_id, video_id, episode_index, position_sec, duration_sec, update_time) " +
                "VALUES ('probe-device',?,?,?,?,-1)"
        ).use { ps ->
            ps.setLong(1, videoId); ps.setInt(2, episodeIndex)
            ps.setInt(3, positionSec); ps.setInt(4, durationSec)
            ps.executeUpdate()
        }
    }

    /** 一条 SQL 灌 N 行：逐行 INSERT 700 次要跑好几秒，而这里只需要"活条数越过 1500"这个前提 */
    private fun insertBulkProbes(count: Int, createTime: Long) {
        db.prepareStatement(
            "INSERT INTO tb_video (title, year, dedup_key, red_theme, status, create_time, update_time, deleted) " +
                "WITH RECURSIVE s(i) AS (SELECT 1 UNION ALL SELECT i+1 FROM s WHERE i < ?) " +
                "SELECT 'zz-probe-bulk-'||i, NULL, 'zz-probe-bulk-'||i||'|', 1, 1, ?+i, ?+i, 0 FROM s"
        ).use { ps ->
            ps.setInt(1, count); ps.setLong(2, createTime); ps.setLong(3, createTime)
            assertEquals(count, ps.executeUpdate())
        }
    }

    private data class CatalogKey(val id: Long, val episodeCount: Int)

    @Test
    fun `目录键取回的集合与旧的整卡查询完全相同`() {
        // 同一份库副本、同一段过滤谓词：分页改造只换"取什么列"，不换"取哪些条"
        val keys = catalogKeys()
        val old = oldCatalogIds(OLD_CATALOG_LIMIT)
        assertEquals("条数不一致（过滤口径漂了）", old.size, keys.size)
        assertEquals("顺序不一致（排序键漂了）", old, keys.map { it.id })
    }

    @Test
    fun `目录键没有上限 活条数越过旧窗口时一条不少`() {
        val before = countActive()
        assertTrue("前提失效：预置库活条数已越过 $OLD_CATALOG_LIMIT，这个用例的对照组不再成立", before < OLD_CATALOG_LIMIT)

        insertBulkProbes(BULK_PROBES, PROBE_TIME)
        val after = countActive()
        assertTrue("灌完探针仍没越过旧窗口，测不到截断", after > OLD_CATALOG_LIMIT)

        // 正判据：新查询一条不少
        assertEquals("目录键取回条数必须等于库内活条数", after, catalogKeys().size)
        // 负向对照：旧窗口在同一份库上确实截断了——没有这句，上面那条可能只是"本来就没到上限"的假绿
        assertEquals("对照：旧的 LIMIT 查询在这一刻正好截断", OLD_CATALOG_LIMIT, oldCatalogIds(OLD_CATALOG_LIMIT).size)
    }

    @Test
    fun `同 create_time 的条目按 id DESC 定序`() {
        val a = insertProbe("tie-a", PROBE_TIME, category = "zzz")
        val b = insertProbe("tie-b", PROBE_TIME, category = "zzz")
        assertTrue("前提失效：两条探针应当同组同时刻", a != b)

        fun idsIn(orderBy: String): List<Long> =
            catalogKeys(orderBy).filter { it.id == a || it.id == b }.map { it.id }

        // 分页之下顺序必须确定：同组同刻的两条若顺序随查询计划漂，翻页就会看到重复卡与漏卡
        assertEquals("带兜底键时后来者在前", listOf(b, a), idsIn(ORDER_WITH_TIEBREAK))
        // 负向对照：去掉兜底键顺序就翻过来了，证明上面那条断言咬的是 v.id DESC 而不是巧合
        assertEquals("对照：没有兜底键时是 id 升序", listOf(a, b), idsIn(ORDER_WITHOUT_TIEBREAK))
    }

    @Test
    fun `目录条数等于活条数减去已看完条数`() {
        val finishedVideo = insertProbe("fin", PROBE_TIME, category = "zzz")
        insertLine(finishedVideo, 1)
        insertProgress(finishedVideo, episodeIndex = 1, positionSec = 600, durationSec = 600)
        val unfinishedVideo = insertProbe("half", PROBE_TIME, category = "zzz")
        insertLine(unfinishedVideo, 1)
        insertProgress(unfinishedVideo, episodeIndex = 1, positionSec = 100, durationSec = 600)

        val active = countActive()
        val keys = catalogKeys()
        assertEquals("取键这一步不做任何进度过滤", active, keys.size)

        val points = progressPoints()
        val kept = WatchProgressRules.hideFinishedBy(keys, points, { it.id }, { it.episodeCount })

        // 这条取代旧的 `LIMIT == 1500` 守卫：它同时钉住"不截断"和"过滤没多杀/没少杀"
        assertEquals("目录条数必须等于活条数减去按 85% 判据算出的已看完条数", active - 1, kept.size)
        assertFalse("看完的那部仍在目录里", kept.any { it.id == finishedVideo })
        assertTrue("只看到 100/600 秒的那部不该被剔掉", kept.any { it.id == unfinishedVideo })
    }

    private fun progressPoints(): Map<Long, WatchProgressRules.WatchPoint> = db.prepareStatement(
        "SELECT video_id, episode_index, position_sec, duration_sec FROM tb_watch_progress WHERE device_id = 'probe-device'"
    ).use { ps ->
        ps.executeQuery().let { r ->
            buildMap {
                while (r.next()) {
                    put(
                        r.getLong(1),
                        WatchProgressRules.WatchPoint(r.getInt(2), r.getInt(3), r.getInt(4))
                    )
                }
            }
        }
    }

    /**
     * 漂移守卫：本测试跑的是手写版，生产跑的是 @Query，两份一旦漂了上面的断言就只是自我印证。
     * 顺带钉住"目录键查询不许带 LIMIT"——截断是这次改造要修掉的缺陷本身，不能再被人加回来。
     */
    @Test
    fun `Daos 源码里的目录键查询与本测试一致`() {
        assertTrue(
            "getCatalogKeys 的排序键漂移（少了 v.id DESC 就会翻页重复/漏卡）",
            daoSource.contains(ORDER_WITH_TIEBREAK.trim())
        )
        val query = daoSource.substringAfter("suspend fun getCatalogKeys").let { after ->
            daoSource.substringBefore("suspend fun getCatalogKeys").substringAfterLast("@Query") + after.substringBefore("(")
        }
        assertTrue("找不到 getCatalogKeys 的 @Query，守卫本身失效了", query.contains("tb_video"))
        assertFalse("目录键查询带了 LIMIT＝把静默截断又加回来了", query.uppercase().contains("LIMIT"))
        assertTrue(
            "过滤谓词漂移（必须与 countActive 同口径，否则表头数字与库内条数对不上）",
            query.contains("WHERE v.status = 1 AND v.deleted = 0")
        )
    }

    private companion object {
        const val ORDER_WITH_TIEBREAK = "ORDER BY v.category ASC, v.create_time DESC, v.id DESC"
        const val ORDER_WITHOUT_TIEBREAK = "ORDER BY v.category ASC, v.create_time DESC"

        /** 旧口径的封顶条数（`CatalogWindow.LIMIT`，S3 已删）：只留这个数，用作"超量目录被截断"的对照基准 */
        const val OLD_CATALOG_LIMIT = 1500
        const val BULK_PROBES = 700
        const val PROBE_TIME = 4_102_444_800_000L
    }
}
