package com.redtv.tv.core.util

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test

/**
 * release 包的日志卫生与可还原性守卫。
 *
 * 防的是方向相反的两类错：
 *
 * 1) **没摘干净**。`Log.v/d/i` 里躺着 13 处片名打印（《××》并入《××》、已被清退拒收、
 *    回填入库《××》），一次 logcat 抓取就等于一份片单外流；摘掉它们是 R8 一条
 *    `-assumenosideeffects` 的事。
 * 2) **摘过头**。设备轮的验收线是「版本×机型×轮次×落地数」，落地数直接从 logcat 读
 *    `HomeFocus` / `HomePerf` / `PlayStart` / `PlayerStall` / 阶段耗时 / 体检结果。
 *    这些锚点必须走一条不被上面那三条规则命中的通道——[PerfLog] 用的 `Log.println`
 *    不在规则里，日志格式逐字不变，但 R8 摘不到它。
 *
 * 两个方向都要钉死：只钉 1) 会在某次"顺手把日志清干净"里废掉验收线，
 * 只钉 2) 会让敏感内容随包出厂。
 *
 * 判据一律用符号正则，不用行号或固定字符窗口——源码增删行会让固定窗口脆断。
 * 读源文件的方式照 [com.redtv.tv.core.data.ReviewPurgeMigrationTest]：模块根或仓库根跑都能定位。
 */
class ReleaseLogHygieneGuardTest {

    private fun fileAt(vararg candidates: String): File =
        candidates.map(::File).firstOrNull { it.isFile }
            ?: error("找不到 ${candidates.joinToString()} —— 测试须从模块根或仓库根跑")

    private val appMain: File = listOf(File("src/main"), File("app/src/main"))
        .firstOrNull { it.isDirectory }
        ?: error("找不到 app 的 src/main，测试须从模块根或仓库根跑")

    // L4 阶段 C：数据层源码已拆到 :core:data。下面的已审清单仍按 core/data/… 书写，
    // 这里按同一个 rel 在两个模块根上各找一次。
    private val dataMain: File = listOf(File("../core/data/src/main"), File("core/data/src/main"))
        .firstOrNull { it.isDirectory }
        ?: error("找不到 core/data 的 src/main，测试须从模块根或仓库根跑")

    // L4 阶段 D：采集器源码同样已拆出
    private val spiderMain: File = listOf(File("../core/spider/src/main"), File("core/spider/src/main"))
        .firstOrNull { it.isDirectory }
        ?: error("找不到 core/spider 的 src/main，测试须从模块根或仓库根跑")

    private val proguard: File = fileAt("proguard-rules.pro", "app/proguard-rules.pro")
    private val appBuild: File = fileAt("build.gradle.kts", "app/build.gradle.kts")
    private val gitignore: File = fileAt("../.gitignore", ".gitignore")
    private val gitattrs: File = fileAt("../.gitattributes", ".gitattributes")
    private val hookScript: File = fileAt("../tools/git-hooks/pre-commit", "tools/git-hooks/pre-commit")

    private fun src(rel: String): String =
        listOf(appMain, dataMain, spiderMain)
            .map { File(it, "java/com/redtv/tv/$rel") }
            .firstOrNull { it.isFile }
            ?.readText(Charsets.UTF_8)
            ?: error("找不到 $rel（app、core/data、core/spider 三个模块根都试过）")

    // ---- 方向 1：非关键日志必须被 R8 摘掉 ----

    @Test
    fun `非关键日志的剥离块必须存在`() {
        requireStripBlock()
    }

    @Test
    fun `剥离规则覆盖 v 与 d 与 i 三级`() {
        val block = requireStripBlock()
        listOf("v", "d", "i").forEach { lvl ->
            assertTrue(
                "Log.$lvl 没进剥离清单：片名与采集进度仍会随包出厂",
                Regex("public static int $lvl\\(\\.\\.\\.\\)").containsMatchIn(block)
            )
        }
    }

    @Test
    fun `剥离规则不许碰 w 与 e 与 println`() {
        val block = requireStripBlock()
        // w/e 是异常路径与本轮 ANR 修复的取证通道；println 是 PerfLog 的底座
        listOf("w", "e", "println", "wtf").forEach { lvl ->
            assertFalse(
                "剥离清单里出现了 [$lvl]：release 将无法留下异常痕迹或验收读数",
                Regex("public static (int|void) $lvl\\(").containsMatchIn(block)
            )
        }
    }

    private fun stripBlock(): String? = Regex(
        "-assumenosideeffects\\s+class\\s+android\\.util\\.Log\\s*\\{([^}]*)\\}"
    ).find(proguard.readText(Charsets.UTF_8))?.groupValues?.get(1)

    /**
     * 剥离块的取值入口。缺块必须立刻红，不许让后续断言「无块可查」而空过：
     * 那会让一次「顺手删掉剥离块」的改动变成全绿。
     */
    private fun requireStripBlock(): String {
        val block = stripBlock()
        assertNotNull("release 没配 android.util.Log 的 -assumenosideeffects，196 处 Log 全量随包出厂", block)
        return block!!
    }

    // ---- 方向 2：验收锚点必须走 PerfLog，且原样留在 release ----

    @Test
    fun `首页焦点落地读数全部走 PerfLog`() {
        // P2-4 起 HomeFocusRestorer 独立成文件，焦点读数随类搬走；判据按两个文件合并，
        // 意图不变：焦点锚点必须走 PerfLog（不被 R8 摘掉），且不得有裸 Log.d。
        val home = src("feature/home/HomeScreen.kt") + src("feature/home/HomeFocusRestorer.kt")
        val migrated = Regex("PerfLog\\s*\\.\\s*d\\(").findAll(home).count()
        assertTrue("HomeScreen 的焦点锚点一个都没换通道（应有 14 处 TAG_FOCUS 读数）", migrated >= 14)
        assertFalse(
            "HomeScreen 仍留着 ${Regex("Log\\s*\\.\\s*d\\(").findAll(home).count()} 处 Log.d：会被 release 摘掉，落地数失去读数",
            Regex("(?<!Perf)Log\\s*\\.\\s*d\\(").containsMatchIn(home)
        )
    }

    @Test
    fun `冷启动兜底 首屏耗时 阶段耗时 体检结果 走 PerfLog`() {
        val cases = listOf(
            "MainActivity.kt" to Regex("PerfLog\\s*\\.\\s*d\\(\\s*\"HomeFocus\""),
            "feature/home/HomeViewModel.kt" to Regex("PerfLog\\s*\\.\\s*d\\(\\s*\"HomePerf\""),
            "ServiceLocator.kt" to Regex("PerfLog\\s*\\.\\s*i\\(\\s*TAG,\\s*\\\"?\\\$name 完成"),
            "core/data/LibraryIntegrity.kt" to Regex("PerfLog\\s*\\.\\s*i\\(\\s*TAG,\\s*\"片库体检\\["),
        )
        cases.forEach { (rel, pat) ->
            assertTrue("[$rel] 的验收读数没走 PerfLog，release 里读不到", pat.containsMatchIn(src(rel)))
        }
    }

    @Test
    fun `起播与卡顿读数走 PerfLog`() {
        val ps = src("feature/player/PlayerScreen.kt")
        assertTrue("PlayStart 埋点没走 PerfLog：起播预算设备轮无法直读探测耗时",
            Regex("PerfLog\\s*\\.\\s*i\\(\\s*PLAY_START_TAG").containsMatchIn(ps))
        assertTrue("PlayerStall 量化读数没走 PerfLog：卡顿窗口失去依据",
            Regex("PerfLog\\s*\\.\\s*i\\(\\s*STALL_TAG").containsMatchIn(ps))
    }

    // ---- 方向 3：混淆堆栈必须可还原 ----

    @Test
    fun `构建流程把 mapping 成对归档到 release 目录`() {
        val g = appBuild.readText(Charsets.UTF_8)
        assertTrue("没有 archiveMapping：mapping.txt 只活在 build 目录，一次 clean 就没法还原线上堆栈",
            g.contains("archiveMapping"))
        assertTrue("archiveMapping 没接到 assembleRelease 之后：新包会漏归档",
            Regex("finalizedBy\\(\"archiveMapping\"\\)").containsMatchIn(g))
        assertTrue("mapping 归档点不是 release 目录：包与地图会分家",
            Regex("\"release/mapping\"").containsMatchIn(g))
        // 反模式守卫：地图随包分发 = 混淆归零，任何人解包即可还原全部源码
        assertFalse(
            "mapping 被归档进 src/main/assets：等于把反混淆地图打进 APK 发给每一个拿到包的人",
            Regex("src/main/assets").containsMatchIn(g)
        )
    }

    /**
     * R8 的行号来自输入 class 的 LineNumberTable，而 AGP 的默认文件
     * `proguard-android-optimize.txt`（8.2.2 实测第 24-30 行的 -keepattributes 清单）
     * **不含** SourceFile/LineNumberTable——不显式补上，mapping 里 147766 个条目的原始行号
     * 全成 0，retrace 只能还原到类与方法，线上堆栈仍然指不到具体源码行。
     */
    @Test
    fun `keepattributes 必须保留行号表否则堆栈只到方法名`() {
        val text = proguard.readText(Charsets.UTF_8)
        val keeps = Regex("-keepattributes[^\n]*(?:\n {2,}[^\n]*)*").findAll(text).joinToString("\n") { it.value }
        assertTrue(
            "proguard-rules.pro 没有 -keepattributes SourceFile：release 堆栈只有 SourceFile 占位名",
            keeps.contains("SourceFile")
        )
        assertTrue(
            "proguard-rules.pro 没保留 LineNumberTable：mapping 的原始行号全为 0，线上堆栈无法定位到源码行",
            keeps.contains("LineNumberTable")
        )
    }

    /** 归档件必须能被 retrace 直接吃下去：成对压缩 + 版本命名，且不得把地图打进 APK。 */
    @Test
    fun `mapping 归档必须带版本号并压缩`() {
        val g = appBuild.readText(Charsets.UTF_8)
        assertTrue("archiveMapping 没按版本号命名：多版本地图会同名互相覆盖，线上堆栈对不上账",
            Regex("mapping-\\\$appVersionName-").containsMatchIn(g))
        assertTrue("archiveMapping 没出压缩件：22MiB 级的地图无法进任何版本管理",
            Regex("GZIPOutputStream|CompressionMode").containsMatchIn(g))
    }

    /**
     * 归档必须真的进版本管理。上一版的坑：archiveMapping 落在 release/mapping/，
     * 而 .gitignore 把整目录 `release/` 排除了——表面上“已归档”，实际上地图只活在本机磁盘，
     * 换台机器就再也还原不了线上堆栈。只放 gzip 件（实测 3.0 MiB/版），37 MiB 的原件不入库。
     */
    @Test
    fun `gzip 归档件必须被版本管理跟踪`() {
        val text = gitignore.readText(Charsets.UTF_8)
        assertFalse(
            ".gitignore 仍用 `release/` 整目录排除：归档目录 git 根本不进，mapping 只活在本机",
            Regex("(?m)^release/$").containsMatchIn(text)
        )
        assertTrue(".gitignore 没把 release/mapping/ 从排除里救出来：gzip 地图仍进不了版本库",
            Regex("(?m)^!release/mapping/$").containsMatchIn(text)
        )
        assertTrue(
            ".gitignore 没排除 37MiB 级的原件：一次 git add 就会把仓库体积撞爆",
            Regex("(?m)^release/mapping/\\*\\.txt$").containsMatchIn(text)
        )
    }

    /**
     * 归档名只含 versionName 的坑（本轮实测撞车）：交付包与修复验证包的 versionName 都是
     * 0.4.79-offline，后一次构建把前一次的地图顶掉了。拿顶替后的地图 retrace 线上崩溃，
     * 类名/方法名大致还对、行号是错的（行号与内联布局依赖具体字节码），比没有地图更坏。
     * 因此归档名必须同时带 versionCode 和提交指纹两个判别位。
     */
    @Test
    fun `mapping 归档名必须含 versionCode 与提交指纹防同名顶档`() {
        val g = appBuild.readText(Charsets.UTF_8)
        assertTrue(
            "归档名只有 versionName：同一发布周期内重复构建会互相顶掉地图，retrace 出行号错位的假结果",
            Regex("mapping-\\\$appVersionName-\\\$appVersionCode-").containsMatchIn(g)
        )
        assertTrue(
            "没取 HEAD 短 hash 作为构建指纹：clean 重建/热补重复打版/取证包三个场景无法区分同版号字节码",
            Regex("rev-parse").containsMatchIn(g)
        )
        assertTrue(
            "git 不可用时没有回退名：脚本求值期抛错会把整个 release 构建带挂",
            Regex("nogit").containsMatchIn(g)
        )
    }

    /**
     * 归档件的二进制属性（本轮实测踩过）：.gitattributes 的兜底规则是 `* text eol=lf`，
     * 而 `*.gz` 没被显式标成 binary，本机 core.autocrlf=true——于是 gzip 地图入库时被按
     * 文本做行尾规范化，仓库里的 blob 比工作区文件少 43 字节，gunzip 直接失败。
     * 那行「二进制必须显式标出来」的注释自己就是证据，但注释拦不住下一次漏标，得有测试。
     */
    @Test
    fun `gzip 归档件必须在 gitattributes 里声明为二进制`() {
        val text = gitattrs.readText(Charsets.UTF_8)
        assertTrue(
            ".gitattributes 的兜底 `* text` 规则不见了：下面的 binary 断言失去意义，改了判据请同步本测试",
            Regex("(?m)^\\*\\s+text").containsMatchIn(text)
        )
        assertTrue(
            "*.gz 没标 binary：gzip 地图会被行尾转换当文本处理，入库即损坏（实测 blob 少 43 字节、解不开）",
            Regex("(?m)^[^#\\n]*\\.gz[ \\t]+binary(,[^\\n]*)?$").containsMatchIn(text)
        )
    }

    // ---- 方向 3：门禁得机器强制（P1-5）----
    // 审计里“门禁只靠人记”不是态度问题，是结构问题：交付前两道实测近 4.5 分钟，
    // 而 .git/hooks 里的 pre-commit / post-checkout 实测各 10 字节（就一行 `#!/bin/sh`）。
    // 空壳比没有更险：它让人以为已经挂了。正本进库 + 安装态可测，才能挡住“又漂回空壳”。

    @Test
    fun `快门禁正本必须点名守卫测试且不许自我放行`() {
        val text = hookScript.readText(Charsets.UTF_8)
        assertTrue("pre-commit 正本没跑快门禁（testDebugUnitTest）", text.contains(":app:testDebugUnitTest"))
        assertTrue(
            "pre-commit 没点名日志卫生守卫：它钉的是剥离规则与归档命名，恰是最容易漂回去的一类",
            text.contains("ReleaseLogHygieneGuardTest")
        )
        assertTrue("pre-commit 没点名首帧门闩守卫（P1-1 的对账靠它）", text.contains("LibraryReadinessTest"))
        assertTrue("pre-commit 没点名取库调用点守卫（P1-2 的机器强制靠它）", text.contains("DatabaseCallSiteGuardTest"))
        assertFalse(
            "pre-commit 里出现自我放行的写法（|| true / --no-verify / 提前 exit 0）：钩子形同虚设",
            Regex("--no-verify|\\|\\|\\s*true|^exit 0").containsMatchIn(text)
        )
    }

    /**
     * 采集日志旁路脱敏守卫（R1）：源站 apiUrl 的查询串是 token/签名，不合规原因
     * badAddress 也可能整条是地址。日志里只要出现裸插值的 apiUrl/badAddress
     * （不经 LogSafe.url / LogSafe.message），就等于明文入口又开了一个。
     * 判据覆盖两类明文：裸变量插值（$apiUrl / ${badAddress}）与字面量 http(s) URL。
     */
    @Test
    fun `采集日志旁路不得明文插值源站地址`() {
        val collector = src("core/spider/CollectorService.kt")
        // 裸地址插值：LogSafe.url(site.apiUrl) 传参不带 $，不会被命中
        val plainInterp = Regex("""\$\{?\s*(site\.apiUrl|apiUrl|badAddress)\b""")
        val literalUrl = Regex("""https?://""")
        val offenders = collector.lineSequence()
            .filter { it.contains("Log.") }
            .filter { plainInterp.containsMatchIn(it) || literalUrl.containsMatchIn(it) }
            .toList()
        assertFalse(
            "采集日志出现明文源站地址插值（绕过 LogSafe）：\n${offenders.joinToString("\n")}",
            offenders.isNotEmpty()
        )
    }

    /**
     * H1 收口守卫：三处采集/首启日志（CollectorService / CollectWorker / DataInitializer）
     * 已逐点收敛到 RedLogger，此后不得再出现写入日志的字面 URL。判据只数日志调用行，
     * 源站配置数据（DataInitializer 里的 apiUrl 字面量是业务数据，不是日志）与
     * LogSafe.url()/message() 已包裹处不在射程内。
     */
    @Test
    fun `采集与首启日志不得出现字面 http url`() {
        val files = listOf(
            "core/spider/CollectorService.kt",
            "core/spider/CollectWorker.kt",
            "core/data/DataInitializer.kt",
        )
        val callSite = Regex("""(?:^|\s)(Log|RedLogger)\.[ivdwe]+\s*\(""")
        val offenders = files.flatMap { rel ->
            src(rel).lineSequence()
                .filter { callSite.containsMatchIn(it) }
                .filter { Regex("""https?://""").containsMatchIn(it) }
                .map { "${rel.substringAfterLast('/')}: ${it.trim()}" }
        }
        assertFalse(
            "采集/首启日志调用里出现字面 http(s) URL（应走 LogSafe.url）：\n${offenders.joinToString("\n")}",
            offenders.isNotEmpty()
        )
    }

    /**
     * 安装态。非 git 检出（打包源码、开工作区时）直接跳过，不然清库与交付包构建会因
     * 找不到 .git 而红——这条验的是“本机真挂了钩子”，不是代码正确性。
     */
    @Test
    fun `装到 git 的 pre-commit 不许又变回空壳`() {
        // CI 的 checkout 会建 .git/hooks 目录但只放 *.sample，装钩子是每台开发机自己的事；
        // 这里验的是“本机真挂了钩子”，在 CI 上跳过，否则会把无钩子的 Runner 误判成红。
        Assume.assumeFalse(
            "CI 环境不安装本机钩子，跳过安装态校验",
            System.getenv("CI").equals("true", ignoreCase = true)
        )
        Assume.assumeTrue(
            "不是 git 检出（无 .git/hooks），跳过安装态校验",
            File("../.git/hooks").isDirectory || File(".git/hooks").isDirectory
        )
        val installed = listOf(File("../.git/hooks/pre-commit"), File(".git/hooks/pre-commit")).firstOrNull { it.isFile }
        assertTrue("pre-commit 钩子不存在于 .git/hooks：机器强制还没落下去", installed != null)
        val text = installed?.readText(Charsets.UTF_8) ?: ""
        assertTrue(
            "pre-commit 钩子是空壳（正文 ${text.trim().length} 字节）：实测审计当时就是 10 字节",
            text.trim().length > 200
        )
        assertTrue("装进去的钩子没跑快门禁，与 tools/git-hooks 正本不是同一件", text.contains("testDebugUnitTest"))
    }
}
