package com.redtv.tv.core.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 取库调用点的机器强制守卫（P1-2 补齐的那道「无机器强制」）。
 *
 * P1-2 的原始风险：主线程调 [com.redtv.tv.core.data.local.AppDatabase.getDatabase]
 * 会触发 Room 建库/就绪 await，最坏同步阻塞 30 s（ANR 阈 5 s 的 6 倍）。本轮修复把
 * 主线程 await 封顶到 2 s（见 `AppDatabase.kt` 的分档预算 + `LibraryReadiness`），
 * 但「调用点必须包在 IO」这件事当时只落在口头约定——报告原话：「防线仅口头约定，无机器强制」，
 * 并把守卫测试「原计划归 :tools:guard」而从未落地。本测试就是补上它。
 *
 * 本守卫能证与不能证的诚实边界：
 * - **能证（硬）**：① UI/主线程入口层（feature 目录、MainActivity、AppNav）绝不允许出现取库调用，
 *   这是最容易被手滑新增的主线程 ANR 面；② 全仓取库调用点冻结在下面这张已审清单，
 *   新增一个未审文件或给已审文件多加一处，当场变红，逼人来复核线程。
 * - **不能证（故不假装）**：跨作用域证明某处 `getDatabase` 真在 IO 块里，需要调用图与
 *   lazy/provider 的调用方归因——那是报告显式推给 `:tools:guard` 的重活。这里刻意退化成
 *   「符号正则遍历整文件」的稳定形态（照 [com.redtv.tv.core.util.ReleaseLogHygieneGuardTest]
 *   与 [com.redtv.tv.core.data.ReviewPurgeMigrationTest] 的惯例，不用行号、不用固定字符窗口，
 *   源码增删行不会脆断）。数据层这 13 处的 IO 归类是人工核对写死在下表注释里的；
 *   其中 3 处 lazy/provider 的线程取决于首次触碰它的调用方，仍靠调用方审计 + 2 s 封顶兜底。
 */
class DatabaseCallSiteGuardTest {

    private val appMain: File = listOf(File("src/main"), File("app/src/main"))
        .firstOrNull { it.isDirectory }
        ?: error("找不到 app 的 src/main，测试须从模块根或仓库根跑")

    private val tvRoot: File = File(appMain, "java/com/redtv/tv")

    /**
     * L4 阶段 C/D：数据层与采集器源码已拆到 :core:data / :core:spider，取库调用点仍要按「全仓」
     * 一处不漏地审——各模块各扫一遍，rel 前缀各自还原成 core/data/… 与 core/spider/…，下面的已审清单不用重写。
     */
    private val dataRoot: File =
        File(
            listOf(File("../core/data/src/main"), File("core/data/src/main"))
                .firstOrNull { it.isDirectory }
                ?: error("找不到 core/data 的 src/main，测试须从 app 模块根或仓库根跑"),
            "java/com/redtv/tv"
        )

    private val spiderRoot: File =
        File(
            listOf(File("../core/spider/src/main"), File("core/spider/src/main"))
                .firstOrNull { it.isDirectory }
                ?: error("找不到 core/spider 的 src/main，测试须从 app 模块根或仓库根跑"),
            "java/com/redtv/tv"
        )

    /**
     * 抽取器：只认 `AppDatabase.getDatabase(` 这一形态。
     * 它不会误吞：定义 `fun getDatabase(` 无 `AppDatabase.` 前缀；文档引用 `[AppDatabase.getDatabase]` 无左括号；
     * `getDatabasePath(` / `AppDatabase.getDatabasePath(` 在 getDatabase 后紧跟字母而非左括号。
     */
    private val callSite = Regex("""AppDatabase\s*\.\s*getDatabase\s*\(""")

    private fun countCalls(text: String): Int = callSite.findAll(text).count()

    private fun mainSources(): List<File> {
        fun kt(root: File) = root.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        return kt(tvRoot) + kt(dataRoot) + kt(spiderRoot)
    }

    private fun rel(f: File): String = when {
        f.startsWith(dataRoot) -> f.relativeTo(dataRoot).invariantSeparatorsPath
        f.startsWith(spiderRoot) -> f.relativeTo(spiderRoot).invariantSeparatorsPath
        else -> f.relativeTo(tvRoot).invariantSeparatorsPath
    }

    /**
     * 已审取库清单（relpath → 出现次数）。IO 归类是人工核对写死的：
     * 带 (io) 的是同行或外层 `withContext(Dispatchers.IO)` 支配；带 (lazy) 的线程取决于调用方。
     */
    private val auditedCallSites: Map<String, Int> = mapOf(
        "core/data/CategoryFixMigration.kt" to 1,      // (io)  withContext 同行包裹
        "core/data/CoverFixMigration.kt" to 1,         // (io)  withContext 同行包裹
        "core/data/DataInitializer.kt" to 1,           // (io)  = withContext(IO) 外层支配
        "core/data/LibraryBackup.kt" to 2,             // (io)  两处均在 backup 的 withContext 块内
        "core/data/LibraryDedupMigration.kt" to 1,     // (io)  withContext 同行包裹
        "core/data/RepositorySupport.kt" to 1,         // (lazy) by lazy，实现在 IO 方法里被首次触碰（P2-1 拆分后由 LocalRepository 迁入基类）
        "core/data/RedLinePurgeMigration.kt" to 1,     // (io)  withContext 块内
        "core/data/ReviewPurgeMigration.kt" to 1,      // (io)  withContext 同行包裹
        "core/data/SiteRoleMigration.kt" to 1,         // (io)  withContext 同行包裹
        "core/spider/CollectorService.kt" to 1,        // (provider) 默认注入 lambda，生产走 IO 调用方
        "core/spider/Mod1BackfillService.kt" to 1,     // (io)  = withContext(IO) 外层支配
        "core/spider/TargetBackfillService.kt" to 1,   // (lazy) by lazy
    )

    @Test
    fun `全仓取库调用点必须落在已审清单，新增未审站点当场变红`() {
        val actual: Map<String, Int> = mainSources()
            .map { rel(it) to countCalls(it.readText(Charsets.UTF_8)) }
            .filter { it.second > 0 }
            .toMap()

        val unexpected = actual.filterKeys { !auditedCallSites.containsKey(it) }
        val missing = auditedCallSites.keys - actual.keys
        val changed = auditedCallSites.keys.filter {
            it in actual && actual.getValue(it) != auditedCallSites.getValue(it)
        }
        assertTrue(
            "出现未审的取库调用点，先确认它在 IO 上再加进清单：新增文件 ${unexpected.keys}；" +
                "清单里有但源码已无 $missing；次数对不上 $changed" +
                "（实测 ${actual} 对 预期 $auditedCallSites）",
            unexpected.isEmpty() && missing.isEmpty() && changed.isEmpty()
        )
        // 兜底：总数钉死，防止把某处从 A 文件挪到 B 文件而两边计数恰好仍对得上
        assertEquals("全仓取库调用点总数漂移", auditedCallSites.values.sum(), actual.values.sum())
    }

    @Test
    fun `UI 与主线程入口层绝不许直接取库`() {
        val uiFiles = tvRoot.resolve("feature").walkTopDown().filter { it.isFile && it.extension == "kt" }.toList() +
            listOf(tvRoot.resolve("MainActivity.kt"), tvRoot.resolve("AppNav.kt"))
        val offenders = uiFiles
            .filter { it.isFile }
            .map { rel(it) to countCalls(it.readText(Charsets.UTF_8)) }
            .filter { it.second > 0 }
        assertTrue(
            "UI/主线程入口里出现了 AppDatabase.getDatabase —— 这是把取库放回主线程、" +
                "直接顶到 ANR 的写法，取库必须留在数据层 IO 调用点：$offenders",
            offenders.isEmpty()
        )
    }

    /**
     * 反向实证：证明上面的抽取器不是永真——它对最危险的那句真的会命中，
     * 对容易混的路径型调用真的不误吞。没有这一条，前两个断言可能只是「恰好没匹配到任何东西」。
     */
    @Test
    fun `抽取器对危险写法有效且不误吞路径型调用`() {
        // 危险形态：Composable / ViewModel 体内直接取库（主线程）——必须命中 1
        assertEquals(
            "抽取器漏掉了 Composable 里取库这种最该拦的写法",
            1, countCalls("@Composable fun Screen(ctx: Context) { val db = AppDatabase.getDatabase(ctx) }")
        )
        // 同行 withContext 包裹也是取库，一样要计数（守卫不区分包裹，只冻结调用点归属）
        assertEquals(1, countCalls("withContext(Dispatchers.IO) { apply(AppDatabase.getDatabase(context)) }"))
        // 路径型与文档引用形态：一律不误吞
        assertEquals(0, countCalls("val f = context.getDatabasePath(AppDatabase.DB_NAME)"))
        assertEquals(0, countCalls("AppDatabase.getDatabasePath(\"x\")"))
        assertEquals(0, countCalls("见文档 [AppDatabase.getDatabase] 的说明"))
        assertEquals(0, countCalls("fun getDatabase(context: Context): AppDatabase {"))
    }
}
