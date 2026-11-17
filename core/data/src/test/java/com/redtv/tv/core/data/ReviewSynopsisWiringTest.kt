package com.redtv.tv.core.data

import com.redtv.tv.core.common.FilterChannel
import com.redtv.tv.core.common.FilterFeatures
import com.redtv.tv.core.common.FilterInput
import com.redtv.tv.core.common.FilterModel
import com.redtv.tv.core.common.FilterRouter
import com.redtv.tv.core.common.Mod1Text
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.sql.DriverManager

/**
 * 「复查这一条链把简介喂进模型」的接线守卫。
 *
 * 为什么用源码文本 + 预置片库副本真跑，而不是行为断言：`LocalRepository` 与 `Daos` 是 Android
 * 接线（Room + Context），本仓的 JVM 单测没有那套基建（见计划 Global Constraints #8），
 * 手法与 `BlockedRowsSqlTest` / `LibraryBackupRowProbeGuardTest` 同一份——
 * Room 的 `@Query` 带命名参数，JVM 侧执行不了，这里跑同一语义的手写版，
 * 再配一句「Daos.kt 源码里必须原样出现这段投影」的守卫：两份一旦漂移，守卫先红。
 *
 * 复查队列与设置页「待查 N 部」现在共用**同一段**谓词：游标之后的活条目里只取 `mod1_state = 2`
 * （模型判待确认）。两条路各写一份谓词就会「页面上写着 3 部、进去却是空的」——所以这里钉的是
 * 「同一段」，不是两个各自正确的数。简介投影宽度必须等于 `Mod1Text.MAX_CHARS`：
 * 采集时按整段简介判、队列按 384 字重算，宽度一变同一个条目就能算出第二个通道。
 *
 * MOD-1C 起计数直接读库内三态，不再逐条跑模型；队列**只对页内展示行**跑一次推理，
 * 且判定与理由必须同源（`FilterRouter.judge` 一次给出），页面那句角标才知道该写「简介里的」还是「题名里的」。
 * 模型没就位时不重算：原样保留库里的三态，避免把待确认行覆盖成旧通道那个恒为「符合」的状态。
 */
class ReviewSynopsisWiringTest {

    private fun repoSource(rel: String): String =
        listOf("src/main/java/com/redtv/tv/core/data/$rel", "app/src/main/java/com/redtv/tv/core/data/$rel")
            .map(::File).firstOrNull { it.isFile }?.readText(Charsets.UTF_8)
            ?: error("找不到 $rel，守卫失效")

    private val daoSource by lazy {
        val parts = listOf("VideoDao.kt", "VideoDaoRows.kt").flatMap { name ->
            listOf("src/main/java/com/redtv/tv/core/data/local/$name",
                "app/src/main/java/com/redtv/tv/core/data/local/$name")
        }
            .map(::File).filter { it.isFile }
            .map { it.readText(Charsets.UTF_8) }
        check(parts.isNotEmpty()) { "找不到拆分后的 DAO 源码文件，守卫失效" }
        parts.joinToString("\n")
    }

    /** [fn] 这一条 @Query 的原文：从它上面最近的一个 `@Query` 切到函数声明那一行 */
    private fun queryOf(fn: String): String {
        val at = daoSource.indexOf("suspend fun $fn(")
        check(at >= 0) { "Daos.kt 里找不到 $fn，守卫失效" }
        val start = daoSource.lastIndexOf("@Query", at)
        check(start >= 0) { "$fn 上面没有 @Query，守卫失效" }
        return daoSource.substring(start, at)
    }

    /** `SUBSTR(v.description, 1, N) AS synopsis` 里的那个 N（一列简介投影在一段查询里只许出现一次） */
    private fun synopsisWidths(query: String): List<String> =
        Regex("""SUBSTR\(v\.description, 1, (\d+)\) AS synopsis""").findAll(query)
            .map { it.groupValues[1] }.toList()

    private val assets by lazy {
        // L4 阶段 C：测试随数据层搬到 :core:data（工作目录 core/data），预置库仍在 app 的 assets
        listOf("src/main/assets", "../../app/src/main/assets", "app/src/main/assets").map(::File)
            .firstOrNull { it.isDirectory } ?: error("找不到 assets 目录，测试须从模块根或仓库根跑")
    }

    /**
     * 只读预置片库**副本**：直开 assets 里的库会长出 -wal/-shm 被打进 APK（已踩五次）。
     *
     * 预置库是 MOD-1C 之前的 v1 库，JVM 侧没有 Room 的迁移链，所以先补上生产库同名的
     * `mod1_state` 列（默认 1），才跑得动「只查待确认」那段谓词。补列不等于放宽断言：
     * 状态条件本身由 `队列与计数是同一段待确认谓词` 的源码守卫钉住。
     */
    private fun <T> withLibrary(block: (java.sql.Connection) -> T): T {
        val copy = File.createTempFile("redtv-wiring", ".db").apply { deleteOnExit() }
        File(assets, "redtv.db").copyTo(copy, overwrite = true)
        return DriverManager.getConnection("jdbc:sqlite:" + copy.path.replace('\\', '/')).use { c ->
            c.createStatement().use { st ->
                st.execute("ALTER TABLE tb_video ADD COLUMN mod1_state INTEGER NOT NULL DEFAULT 1")
            }
            block(c)
        }
    }

    // ===================== DAO：队列与计数共用一段「待确认」谓词 =====================

    @Test
    fun `队列投影必须带简介一列`() {
        val widths = synopsisWidths(queryOf("getReviewRows"))
        assertEquals(
            "getReviewRows 必须把简介取进投影（SUBSTR(v.description, 1, N) AS synopsis），实际读到 $widths",
            1, widths.size
        )
        assertTrue("Daos.kt 里没有 data class ReviewRow(，守卫失效", daoSource.contains("data class ReviewRow("))
        val row = daoSource.substringAfter("data class ReviewRow(").substringBefore("\n)")
        assertTrue(
            "ReviewRow 必须有 synopsis 这一列（@ColumnInfo(name = \"synopsis\") val synopsis: String?），读到：$row",
            row.contains("""@ColumnInfo(name = "synopsis")""") && row.contains("val synopsis: String?")
        )
    }

    @Test
    fun `队列与计数是同一段待确认谓词`() {
        val predicate = "WHERE v.deleted = 0 AND v.status = 1 AND v.mod1_state = 2 AND v.create_time > :sinceMs"
        val order = "ORDER BY v.create_time ASC LIMIT :limit"
        val queue = queryOf("getReviewRows")
        assertTrue("getReviewRows 的谓词漂了（必须只取模型判待确认的行）", queue.contains(predicate))
        assertTrue("getReviewRows 必须按入库时间升序取最早一页（DEF-R-A：游标只能往前推）", queue.contains(order))
        assertTrue(
            "countReviewDoubtRows 必须与队列同一段谓词（少一个状态条件，设置页的 N 部就和列表对不上）",
            queryOf("countReviewDoubtRows").contains(
                "SELECT COUNT(*) FROM tb_video WHERE deleted = 0 AND status = 1 AND mod1_state = 2 " +
                    "AND create_time > :sinceMs"
            )
        )
    }

    /**
     * 真跑一遍 `getReviewRows` 的投影形状：状态过滤确实只回待确认行、简介**按源查询里那个宽度截断**。
     * 宽度是从 Daos.kt 现读的，不是这里抄的第二份数——写死一个数就会在有人改窗口时两头一起骗人。
     *
     * 顺带把两种截断口径摆在一起看：SQL 的 `SUBSTR(description, 1, N)` 与推理侧
     * `rawDesc.take(N)`（UTF-16 码元）允许不逐字相等，但差到个位数以上就得停下来查归一化顺序
     * （计划 Step 8 的边界核对就在这句上）。
     */
    @Test
    fun `队列投影只取待确认行，简介也截得对`() {
        val width = synopsisWidths(queryOf("getReviewRows")).first().toInt()
        val projection = "SELECT SUBSTR(v.description, 1, $width) AS synopsis, v.description AS raw " +
            "FROM tb_video v WHERE v.deleted = 0 AND v.status = 1 AND v.mod1_state = 2 " +
            "ORDER BY v.create_time ASC"
        val (rows, marked) = withLibrary { c ->
            // 挑简介最长的 20 条标成待确认：出厂片库的三态一栏全是默认的 1
            c.createStatement().use { st ->
                st.execute(
                    "UPDATE tb_video SET mod1_state = 2 WHERE id IN (" +
                        "SELECT id FROM tb_video WHERE deleted = 0 AND status = 1 " +
                        "ORDER BY LENGTH(description) DESC LIMIT 20)"
                )
            }
            val marked = c.prepareStatement(
                "SELECT COUNT(*) FROM tb_video WHERE deleted = 0 AND status = 1 AND mod1_state = 2"
            ).use { ps -> ps.executeQuery().let { r -> r.next(); r.getInt(1) } }
            val rows = c.prepareStatement(projection).use { ps ->
                ps.executeQuery().let { r ->
                    buildList {
                        while (r.next()) add(
                            ProjectedRow(synopsis = r.getString(1), raw = r.getString(2) ?: "")
                        )
                    }
                }
            }
            rows to marked
        }
        assertTrue("一条待确认行都标不出来，这句守卫空转", marked > 0)
        assertEquals("投影的条数与同一段谓词的条数必须一致（多取一列不许少一行）", marked, rows.size)

        val overlong = rows.count { it.raw.length > width }
        assertTrue("挑出来的都是最长简介，却没有一条超过 $width 字，这句截断守卫空转", overlong > 0)
        assertEquals("超长简介在投影里必须正好被截成 $width 字", overlong, rows.count { it.synopsis?.length == width })
        assertTrue("投影里不许出现超过 $width 字的简介", rows.none { (it.synopsis?.length ?: 0) > width })

        val taken = rows.count { (it.synopsis ?: "") != it.raw.take(width) }
        assertTrue(
            "SQL 截断与推理侧 take($width) 的差异到了 $taken 条，超过个位数——先查归一化顺序再谈接线",
            taken <= 9
        )
    }

    /**
     * 投影必须覆盖**最宽的消费者**：新模型按 `Mod1Text.MAX_CHARS`（384 字）的窗口打分，
     * 旧通道在自己的 `synopsisFeatures` 里再截 200 字。投影比最宽的那个窄，新模型回路就会
     * 算出第二个分——同一个条目两边算出的有效字数不同，就能路由到不同通道
     * （角标那句「简介不足」随即变成谎话）。
     */
    @Test
    fun `简介窗口宽度与推理侧的简介上限同源`() {
        val width = synopsisWidths(queryOf("getReviewRows")).first().toInt()
        assertEquals(
            "Daos 的 SUBSTR 宽度与 Mod1Text.MAX_CHARS 不一致（两处必须一起改，改一处就分通道）",
            Mod1Text.MAX_CHARS, width
        )
    }

    // ===================== Repository：计数读三态，队列只对页内行跑推理 =====================

    /**
     * 取一个函数的源码片段：从 `suspend fun <name>(` 切到下一个空行+块注释或下一个 `suspend fun `。
     * 不整文件 contains——别处出现同名串（注释、别的函数）会让守卫假绿。
     */
    private fun repoFn(name: String): String {
        val source = repoSource("ReviewRepository.kt")
        val start = source.indexOf("suspend fun $name(")
        check(start >= 0) { "ReviewRepository.kt 里找不到 $name，守卫失效" }
        val body = source.substring(start)
        val end = listOf("\n\n    /**", "\n    suspend fun ")
            .map { body.indexOf(it) }
            .filter { it > 0 }
            .minOrNull()
            ?: error("$name 之后找不到下一个函数，守卫失效")
        return body.substring(0, end)
    }

    @Test
    fun `复查队列只对页内行跑推理`() {
        assertTrue(
            "getReviewQueue 必须只对 picked.items 跑推理：整页 rows.map 会让没列出来的行一起算",
            repoSource("ReviewRepository.kt").contains("picked.items.map")
        )
        val fn = repoFn("getReviewQueue")
        assertTrue(
            "getReviewQueue 必须对页内每条调 FilterRouter.judge(title, synopsis, mod1, legacy)，判定与理由同源",
            fn.contains("FilterRouter.judge(dto.title, dto.synopsis, mod1, legacy)")
        )
        assertTrue(
            "推理结果必须经 withVerdict 贴回 DTO（分数、理由、来路、三态同源）",
            fn.contains("dto.withVerdict(")
        )
        assertTrue(
            "模型没就位时必须原样用库内三态，不能拿旧通道把待确认（2）覆盖成符合（1）",
            fn.contains("if (mod1 == null) picked.items")
        )
    }

    @Test
    fun `计数按库内三态且不再逐条跑模型`() {
        val fn = repoFn("countReviewPending")
        assertTrue(
            "countReviewPending 必须直接读 countReviewDoubtRows（与队列同谓词）",
            fn.contains("db.videoDao().countReviewDoubtRows(reviewSinceMs())")
        )
        assertFalse("countReviewPending 里不许再逐条判证据（needsAttentionOf）", fn.contains("needsAttentionOf("))
        assertFalse("countReviewPending 里不许再逐条打分（model.score）", fn.contains("model.score("))
        assertFalse("countReviewPending 里不许拉一窗行进来逐条数（getReviewKeys）", fn.contains("getReviewKeys("))
        assertFalse(
            "countReviewPending 不再看模型装没装：队列的入选判据在 SQL 上，两边必须同口径",
            fn.contains("FilterModelSource.mod1(")
        )
    }

    // ===================== 证据来源的四级判据（页面那句角标的唯一出处） =====================

    private val dualModel = FilterModel(
        mapOf(FilterFeatures.TITLE_PREFIX + "总裁" to 2.5, FilterFeatures.DESC_PREFIX + "谍战" to 1.8),
        FilterModel.DISABLED_THRESHOLD
    )

    private val legacyModel = FilterModel(
        mapOf(FilterFeatures.TITLE_PREFIX + "总裁" to 2.5), FilterModel.DISABLED_THRESHOLD
    )

    @Test
    fun `命中简介通道的证据来源就是 synopsis`() {
        val s = dualModel.suspectOf(FilterInput("总裁的替身新娘", LONG_SPY_SYNOPSIS))
        assertEquals("走 d 通道时模型必须把通道报成 SYNOPSIS", FilterChannel.SYNOPSIS, s.channel)
        assertEquals("synopsis", FilterRouter.judge("总裁的替身新娘", LONG_SPY_SYNOPSIS, null, dualModel).source)
    }

    @Test
    fun `装了双通道模型但这一条退回题名时要写成 title_fallback`() {
        val s = dualModel.suspectOf(FilterInput("总裁的替身新娘", "简介不够长"))
        assertEquals("简介不足 30 字要退回题名通道", FilterChannel.TITLE, s.channel)
        assertEquals("title_fallback", FilterRouter.judge("总裁的替身新娘", "简介不够长", null, dualModel).source)
    }

    @Test
    fun `旧模型压根没有简介通道时写成 title`() {
        val s = legacyModel.suspectOf(FilterInput("总裁的替身新娘", LONG_SPY_SYNOPSIS))
        assertEquals("旧模型只能走题名通道", FilterChannel.TITLE, s.channel)
        assertEquals("title", FilterRouter.judge("总裁的替身新娘", LONG_SPY_SYNOPSIS, null, legacyModel).source)
    }

    /**
     * 四级而不是两级：`title_fallback` 与 `title` 在**打分上完全一样**（都走题名通道），
     * 在**人的处置上正好相反**——前者是这一条的简介不够长（去补简介），后者是装的模型没有简介通道
     * （该重训/换包）。压成一级，角标就把两种相反的动作说成同一句话。
     * 第四级是「没算」（空模型 / 读坏，[FilterModel.UNSCORED]）：那时页面不挂角标，来源必须留空。
     */
    @Test
    fun `兜底与旧模型分得开而没算时留空`() {
        val fallback = FilterRouter.judge("总裁的替身新娘", "短", null, dualModel).source
        val legacy = FilterRouter.judge("总裁的替身新娘", "", null, legacyModel).source
        assertNotEquals("兜底与旧模型合成一级的话，角标就没法告诉人是哪一种", fallback, legacy)
        assertEquals("", FilterRouter.judge("面具", "", null, FilterModel.EMPTY).source)
        assertEquals("", FilterRouter.judge("面具", LONG_SPY_SYNOPSIS, null, FilterModel.EMPTY).source)
    }
}

/** 投影出来的一行（形状与 ReviewRow 的简介两列一致，raw 用于比两种截断口径） */
private data class ProjectedRow(
    val synopsis: String?,
    val raw: String
)

/** 有效字数 ≥ [FilterFeatures.DESC_MIN_CHARS] 的简介：够长才会走 d 通道，短一句就退回题名 */
private const val LONG_SPY_SYNOPSIS = "谍战剧讲述潜伏在敌后的故事主人公经过重重考验最终完成任务全剧共三十集"
