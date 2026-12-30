package com.redtv.tv.trainer

import com.redtv.tv.core.common.FilterInput
import com.redtv.tv.core.common.FilterModel
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * gradle 一次调用的结果。放在**顶层**而不是 `Retrain` 里：单测里的假 gradle 要直接构造它
 * （`Run(0, "…", false)`），套一层限定名只会让测试更啰嗦。
 */
internal data class Run(val code: Int, val log: String, val timedOut: Boolean) {
    val ok: Boolean get() = code == 0 && !timedOut
}

/**
 * 重训 + 回测 + 回退（spec §11）。工具不做任何统计：调 gradle、读报告、判门槛。
 *
 * 两条反直觉但写死的口径：
 * 1. **回退只看磁盘**（`needsRollback`）。退出码 0 但门槛没过要回退，退出码非零但一个字节没写
 *    就不回退——gradle 的退出码在超时/守护进程/配置失败这些场景里并不能描述盘上发生了什么。
 * 2. **历史行只在全绿那一次追加**。「最近一次回测绿」是描述现在这块盘的，被回退的尝试没资格写它。
 */
internal object Retrain {

    /** spec §11.5 的账本：一行 = 一次全绿的重训。生成件，人不手改（D12） */
    const val PATH_HISTORY = "docs/superpowers/specs/evidence/2026-10-26-review-loop/retrain_history.tsv"

    val COLUMNS = listOf(
        "time", "model_md5", "model_bytes", "features", "pos", "neg1", "neg2",
        "batch_rejects", "unabsorbed", "holdout_killpos_at_090",
        "suspects_at_090", "control_hit_at_090"
    )
    val HEADER: String = COLUMNS.joinToString("\t")

    /** 回退只恢复这三件；labels / asset / 派生表是人的裁决，工具不动（spec §11.4） */
    val ARTIFACTS = listOf(PATH_MODEL, TrainingCorpus.PATH_OUT, PATH_REPORT)

    /**
     * 这两档数的是**旧 n-gram 通道的非红置信度命中**（`suspectsAt` 里 `>=` 比较，R7 明令不动）：
     * 字面量钉死 `retrain_history.tsv` 的生成口径。B12 把 `ScoreLibrary.DEFAULT_THRESHOLD` 与
     * `ReviewQueue.LINE` 重定成了符合度语义，再拿它们做别名就会悄悄改掉历史行的含义。
     */
    const val LINE_090 = 0.90
    const val LINE_075 = 0.75

    /** spec §11.4：超时就强杀整个进程树，不给"再等等"的余地 */
    const val TIMEOUT_MIN = 10L

    val TRAIN_TASKS = listOf(":tools:trainer:train")
    /**
     * 门槛②③：跑**完整** app 单测。旧版用两个 `--tests` 类级过滤，「门禁绿」只等于 20 条绿，
     * 视野外的真失败一概看不见——smoke.md §7.2 B 就记过这样一茬（那是 2026-10-26 的历史读数，
     * 非现状）：门禁收窄到语义判据后命令本身仍是类级过滤（GAP-GATEFILTER 遗留），当时 4 条失败里
     * 2 条落在门禁视野外。改跑全量后「门禁绿＝全量绿」。
     * 耗时实测依据（本机 HEAD 现跑）：全量 release 单测 `BUILD SUCCESSFUL in 51s`（912 条全绿、0 红），
     * `TIMEOUT_MIN=10` 有约 11 倍余量。
     */
    val GATE_TASKS = listOf(":app:testReleaseUnitTest")

    enum class Phase(val label: String) {
        PREPARING("正在备份原工件，可取消准备"),
        CANCELLED("已取消准备，正在收尾"),
        TRAINING("正在重训，已进入写入阶段，不能取消"),
        BACKTEST("正在回测，不能取消"),
        SAVING("正在核对并保存回测结果，不能取消"),
        ROLLBACK("正在恢复原工件，不能取消")
    }

    class Progress {
        @Volatile var phase = Phase.PREPARING
            private set

        @Synchronized fun cancel(): Boolean {
            if (phase != Phase.PREPARING) return false
            phase = Phase.CANCELLED
            return true
        }

        @Synchronized fun advance(next: Phase) {
            if (phase == Phase.CANCELLED) throw java.util.concurrent.CancellationException()
            phase = next
        }
    }

    enum class Gate(val label: String) {
        NONE("—"),
        TRAIN("门槛① 训练进程"),
        READOUT("门槛① 读数"),
        APP_TESTS("门槛②③ 出包门"),
        ABSORPTION("门槛④ 吸收闸")
    }

    /** `train` 的 stdout 读数：五项里任何一项读不出都不许给默认值 */
    data class Readout(val pos: Int, val neg: Int, val features: Int, val bytes: Int, val md5: String)

    /** 报告 §1 的三档规模；stdout 只有合计，所以 `neg = neg1 + neg2` 是两份来源唯一的交叉点 */
    data class Textbook(val pos: Int, val neg1: Int, val neg2: Int)

    data class HoldoutRow(val threshold: String, val killPos: Int, val caught: String)

    data class Deltas(
        val suspectsOld: Int,
        val suspectsNew: Int,
        val entered: List<String>,
        val leftByModel: List<String>,
        val leftByVerdict: List<String>,
        val controlOld: Int,
        val controlNew: Int
    )

    data class Result(
        val stamp: String,
        val backupDir: String,
        val gate: Gate,
        val rolledBack: Boolean,
        val logTail: String,
        val md5Before: String,
        val md5Now: String,
        val readout: Readout?,
        val textbookBefore: Textbook?,
        val textbookAfter: Textbook?,
        val killPos: Int,
        val safeLine: Double?,
        val absorption: ReviewAbsorption.Result?,
        val deltas: Deltas?,
        val batchRejects: Int,
        val trainCalls: Int,
        val gateCalls: Int
    ) {
        val kept: Boolean get() = gate == Gate.NONE && !rolledBack
    }

    // ---- 纯读数 ---------------------------------------------------------------

    private val HEX32 = Regex("[0-9a-f]{32}")

    fun parseTrainStdout(text: String): Readout {
        fun raw(key: String): String? =
            text.split(Regex("\\s+")).firstOrNull { it.startsWith("$key=") }
                ?.substringAfter('=')?.takeIf { it.isNotEmpty() }

        fun number(key: String): Int {
            val v = raw(key)
                ?: throw IllegalArgumentException("stdout 缺读数 [$key]：train 的输出格式变了，不许猜（原文 ${text.take(400)}）")
            return v.toIntOrNull()
                ?: throw IllegalArgumentException("stdout 的 [$key] 不是整数：[$v]")
        }

        val pos = number("pos")
        val neg = number("neg")
        val features = number("features")
        val bytes = number("bytes")
        val md5 = raw("md5") ?: throw IllegalArgumentException("stdout 缺读数 [md5]")
        require(md5.matches(HEX32)) { "stdout 的 md5 不是 32 位小写十六进制：[$md5]" }
        return Readout(pos, neg, features, bytes, md5)
    }

    private fun layerCount(md: String, marker: String, label: String): Int {
        val line = md.lines().firstOrNull { it.trimStart().startsWith(marker) }
            ?: throw IllegalArgumentException("报告 §1 读不出「$label」那一行（应是以 [$marker] 开头的表格行）")
        val cells = line.trim().removeSurrounding("|").split("|").map { it.trim() }
        return cells.getOrNull(2)?.toIntOrNull()
            ?: throw IllegalArgumentException("报告 §1「$label」那行的第 3 格不是数：[${line.trim()}]")
    }

    fun textbookCounts(md: String): Textbook = Textbook(
        pos = layerCount(md, "| 正 |", "正样本"),
        neg1 = layerCount(md, "| 负 | ①", "负① 内容非红"),
        neg2 = layerCount(md, "| 负 | ②", "负② 红而用户不收")
    )

    /** 只认 §4 那一节：§2 和 §3 也是阈值表，列名不同，混着读会读到完全不同的数 */
    fun holdoutRows(md: String): List<HoldoutRow> {
        val start = md.indexOf("\n## 4. ")
        require(start >= 0) { "报告里没有 §4（留出集）小节，读不到留出集误杀数" }
        val section = md.substring(start + 1).let { s ->
            val next = s.indexOf("\n## 5. ", 1)
            if (next >= 0) s.substring(0, next) else s
        }
        val rows = ArrayList<HoldoutRow>()
        for (line in section.lines()) {
            val t = line.trim()
            if (!t.startsWith("|")) continue
            val cells = t.removeSurrounding("|").split("|").map { it.trim() }
            if (cells.size != 3 || cells[0] == "阈值" || cells[0].isEmpty() || cells[0].all { c -> c == '-' }) continue
            val kill = cells[1].toIntOrNull()
                ?: throw IllegalArgumentException("§4 那行的第 2 格不是「误杀留出正样本」：读到 [${cells[1]}]，列序变了不许硬取")
            rows.add(HoldoutRow(cells[0], kill, cells[2]))
        }
        require(rows.isNotEmpty()) { "报告 §4 里一行阈值都没读到" }
        return rows
    }

    fun killAt(rows: List<HoldoutRow>, threshold: String): Int =
        rows.firstOrNull { it.threshold == threshold }?.killPos
            ?: throw IllegalArgumentException("留出集里没有阈值 [$threshold] 那一行（读到的是 ${rows.map { it.threshold }}）")

    /** 误杀为 0 的最高阈值；一行都不为 0 就是 null，交给页面明说「没有可用放行线」 */
    fun bestSafeLine(rows: List<HoldoutRow>): Double? =
        rows.filter { it.killPos == 0 }.mapNotNull { it.threshold.toDoubleOrNull() }.maxOrNull()

    fun previousDiff(md: String): String? =
        md.lines().map { it.trim() }.firstOrNull { it.startsWith("- 与上一版差异") }

    fun crossCheck(r: Readout, t: Textbook) {
        require(r.pos == t.pos) { "pos 对不上：stdout=${r.pos} 报告 §1=${t.pos}" }
        require(r.neg == t.neg1 + t.neg2) { "neg 对不上：stdout=${r.neg} 报告 §1=${t.neg1}+${t.neg2}" }
    }

    /** 存疑侧只看活条目：墓碑是已判死的，它们命中再多也不是模型今天该拦的新东西 */
    fun suspectsAt(m: FilterModel, rows: List<VideoRow>, line: Double): Int =
        rows.count { it.live && m.score(FilterInput(it.title, it.description)) >= line }

    /** 反向对照只看墓碑：这一路是模型成熟度唯一不掺水的读数 */
    fun controlHitAt(m: FilterModel, rows: List<VideoRow>, line: Double): Int =
        rows.count { !it.live && m.score(FilterInput(it.title, it.description)) >= line }

    /**
     * 同一份快照、两个模型的对照。
     *
     * 出队的两部要分开记：被本轮裁决清退的那部**不是模型的功劳**（`leftByVerdict`），
     * 混进 `leftByModel` 就会把"人刚判死"读成"模型学会了"。
     */
    fun compare(before: FilterModel, after: FilterModel, rows: List<VideoRow>, purged: Set<String>): Deltas {
        val live = rows.filter { it.live }
        fun keys(m: FilterModel) =
            live.filter { m.score(FilterInput(it.title, it.description)) >= LINE_075 }.map { it.key }
        val oldKeys = keys(before)
        val newKeys = keys(after)
        return Deltas(
            suspectsOld = oldKeys.size,
            suspectsNew = newKeys.size,
            entered = newKeys.filter { it !in oldKeys.toSet() },
            leftByModel = oldKeys.filter { it !in newKeys.toSet() && it !in purged },
            leftByVerdict = oldKeys.filter { it in purged && it !in newKeys.toSet() },
            controlOld = controlHitAt(before, rows, LINE_090),
            controlNew = controlHitAt(after, rows, LINE_090)
        )
    }

    // ---- 历史表 ---------------------------------------------------------------

    fun historyRow(
        stamp: String,
        md5: String,
        bytes: Int,
        features: Int,
        textbook: Textbook,
        batchRejects: Int,
        unabsorbed: Int,
        killPos: Int,
        suspects: Int,
        controlHit: Int
    ): String {
        val cells = listOf(
            stamp, md5, bytes.toString(), features.toString(),
            textbook.pos.toString(), textbook.neg1.toString(), textbook.neg2.toString(),
            batchRejects.toString(), unabsorbed.toString(), killPos.toString(),
            suspects.toString(), controlHit.toString()
        )
        cells.forEach { c ->
            require(!c.contains('\t') && !c.contains('\n')) { "历史行的一格不能含制表符或换行：[$c]" }
        }
        return cells.joinToString("\t")
    }

    /** 追加语义：已有内容原样保留，只在尾巴上加一行。表头对不上直接拒绝 */
    fun appendHistory(existing: String?, row: String): String {
        if (existing.isNullOrEmpty()) return "$HEADER\n$row\n"
        val first = existing.substringBefore('\n')
        require(first == HEADER) { "历史表表头和当前 COLUMNS 对不上，先人工对齐再追加：[$first]" }
        val base = if (existing.endsWith("\n")) existing else "$existing\n"
        return "$base$row\n"
    }

    fun lastRow(text: String): List<String>? {
        val line = text.trimEnd('\n').lines().lastOrNull { it.isNotBlank() } ?: return null
        if (line.trim() == HEADER) return null
        val cells = line.split('\t')
        return if (cells.size == COLUMNS.size) cells else null
    }

    /**
     * 「最近一次回测绿」= 末行说的是**现在这块盘**（md5 对得上）且末行未吸收为 0。
     * 只读末行：中间那行曾经绿过，跟当前模型没关系。
     */
    fun gateGreen(historyText: String, currentModelMd5: String): Boolean {
        val row = lastRow(historyText) ?: return false
        return row[1] == currentModelMd5 && row[8] == "0"
    }

    // ---- 判据 ---------------------------------------------------------------

    fun needsRollback(diskWritten: Boolean, gatePassed: Boolean): Boolean = diskWritten && !gatePassed

    /** 三件工件的内容指纹；缺文件记 MISSING，别让"没了"和"没变"长得一样 */
    fun snapshot(root: File): Map<String, String> = ARTIFACTS.associateWith { rel ->
        val f = File(root, rel)
        if (f.isFile) md5(f.readBytes()) else "MISSING"
    }

    /** Windows 目录名不许有冒号，时间戳里有（spec §11.4 的备份目录就叫这个名） */
    fun stampToDir(stamp: String): String = stamp.replace(':', '-')

    /**
     * `--project-cache-dir` 指到仓库外：本工具是从 gradle 里点起来的，同一个工程树再起一次构建会
     * 抢同一份 executionHistory 锁。`--no-daemon` 是为了超时那一下真能杀掉构建（口径 4）。
     */
    fun command(isWindows: Boolean, cacheDir: String, tasks: List<String>): List<String> {
        val head = if (isWindows) listOf("cmd.exe", "/c", "gradlew.bat") else listOf("./gradlew")
        return head + listOf("--offline", "--no-daemon", "--console=plain", "--project-cache-dir", cacheDir) + tasks
    }

    fun logTail(text: String, lines: Int = 20): String {
        if (text.isBlank()) return ""
        return text.trimEnd('\n').lines().takeLast(lines).joinToString("\n")
    }

    // ---- 出盘 ---------------------------------------------------------------

    fun exec(cmd: List<String>, cwd: File, logFile: File, timeoutMin: Long, isWindows: Boolean): Run {
        logFile.parentFile?.mkdirs()
        logFile.writeText("", Charsets.UTF_8)
        val process = ProcessBuilder(cmd).directory(cwd).redirectErrorStream(true).start()
        val pump = Thread({
            process.inputStream.bufferedReader(Charsets.UTF_8).forEachLine { line ->
                runCatching { logFile.appendText("$line\n", Charsets.UTF_8) }
            }
        }, "mod1-retrain-log").apply { isDaemon = true; start() }
        val finished = process.waitFor(timeoutMin, TimeUnit.MINUTES)
        if (!finished) {
            killTree(process, isWindows)
            pump.join(TimeUnit.SECONDS.toMillis(5))
            return Run(-1, logFile.readTextOrNull(), true)
        }
        pump.join(TimeUnit.SECONDS.toMillis(5))
        return Run(process.exitValue(), logFile.readTextOrNull(), false)
    }

    /** 先按进程树杀（Windows 上 gradlew.bat 会再生出一个 java 子进程），再兜一层强杀自己 */
    fun killTree(process: Process, isWindows: Boolean) {
        if (isWindows) {
            runCatching {
                ProcessBuilder("taskkill", "/F", "/T", "/PID", process.pid().toString())
                    .redirectErrorStream(true).start().waitFor(10, TimeUnit.SECONDS)
            }
        }
        runCatching { process.destroyForcibly().waitFor(5, TimeUnit.SECONDS) }
    }

    private fun File.readTextOrNull(): String = runCatching { readText(Charsets.UTF_8) }.getOrDefault("")

    // ---- 页面（spec §11.5 四块）---------------------------------------------

    fun html(r: Result): String = buildString {
        append("<div class=\"retrain ").append(if (r.kept) "ok" else "no").append("\">")
        append("<h3>")
        if (r.kept) append("旧词表重训 + 回测：四道门槛全绿，新工件已留在盘上")
        else append("本轮旧词表重训没收口：").append(ReviewPage.esc(r.gate.label))
        append("</h3>")
        if (!r.kept) append("<p>请先核对失败门槛和日志，排除原因后重试「重训 + 回测」。</p>")
        append("<p>四道门槛仅覆盖 filter_model.txt 训练流程。本轮未重训 ONNX，也未验收主模型。</p>")
        append("<p>备份目录 <code>").append(ReviewPage.esc(r.backupDir))
            .append("</code>（保存旧工件和已生成的日志，回退只从这儿取）</p>")
        if (r.gate != Gate.NONE && !r.rolledBack) append("<p>磁盘没动过，所以不回退。</p>")
        if (r.rolledBack) append("<p>已按「磁盘被改写」回退：三件工件恢复训练前内容，本轮不写历史行。</p>")
        append("<p>filter_model.txt MD5 训练前 <code>")
            .append(ReviewPage.esc(r.md5Before)).append("</code> → 现在 <code>")
            .append(ReviewPage.esc(r.md5Now)).append("</code></p>")

        r.readout?.let {
            append("<h4>1. stdout 读数</h4><ul>")
            append("<li>教材 pos=").append(it.pos).append(" neg=").append(it.neg)
                .append("（层①+层②） 特征=").append(it.features).append(" 体积=").append(it.bytes).append(" B</li>")
            append("<li>md5 <code>").append(ReviewPage.esc(it.md5)).append("</code></li></ul>")
        }
        val tb = r.textbookAfter
        if (tb != null) {
            append("<h4>2. 教材规模（报告 §1）</h4><ul><li>正 ").append(tb.pos)
                .append(" / 负① ").append(tb.neg1).append(" / 负② ").append(tb.neg2)
                .append("</li>")
                .append("<li>阈值 0.90 留出集误杀 ").append(r.killPos)
                .append("；误杀为 0 的最高阈值 = ")
                .append(if (r.safeLine == null) "无（这一版没有可用放行线）" else r.safeLine.toString())
                .append("</li></ul>")
        }
        r.deltas?.let { d ->
            append("<h4>3. 同一份快照、两版旧词表的对照（非红置信度）</h4><ul>")
            append("<li>存疑（≥").append(LINE_075).append("） ").append(d.suspectsOld).append(" → ")
                .append(d.suspectsNew).append("</li>")
            append("<li>词表新增存疑 ").append(d.entered.size).append(" 部：")
                .append(ReviewPage.esc(d.entered.joinToString("、").ifBlank { "无" })).append("</li>")
            append("<li>词表解除存疑 ").append(d.leftByModel.size).append(" 部：")
                .append(ReviewPage.esc(d.leftByModel.joinToString("、").ifBlank { "无" })).append("</li>")
            append("<li>另有本轮裁决清退且不再存疑 ").append(d.leftByVerdict.size).append(" 部：")
                .append(ReviewPage.esc(d.leftByVerdict.joinToString("、").ifBlank { "无" })).append("</li>")
            append("<li>墓碑对照（≥").append(LINE_090).append("） ").append(d.controlOld).append(" → ")
                .append(d.controlNew).append("</li></ul>")
        }
        r.absorption?.let { a ->
            if (a.unabsorbed.isNotEmpty() || a.unlearnable.isNotEmpty() || a.ruleOnly.isNotEmpty() ||
                a.excludedFromModel.isNotEmpty()
            ) {
                append("<h4>4. 吸收门四种收口</h4><ul>")
                a.unabsorbed.forEach { (title, score) ->
                    append("<li>未吸收：").append(ReviewPage.esc(title)).append(" score=")
                        .append(ReviewIo.formatScore(score)).append("</li>")
                }
                if (a.unlearnable.isNotEmpty()) append("<li>模型学不到（零片段）：")
                    .append(ReviewPage.esc(a.unlearnable.joinToString("、"))).append("</li>")
                if (a.ruleOnly.isNotEmpty()) append("<li>只靠规则（形态拒收，不进教材）：")
                    .append(ReviewPage.esc(a.ruleOnly.joinToString("、"))).append("</li>")
                if (a.excludedFromModel.isNotEmpty()) append("<li>层② 不进教材（红而用户不收，模型可学桶之外）：")
                    .append(ReviewPage.esc(a.excludedFromModel.joinToString("、"))).append("</li>")
                append("</ul>")
            }
        }
        if (r.kept) {
            append("<h4>5. 已写入历史行</h4><p>本轮一行已追加到 <code>")
                .append(ReviewPage.esc(PATH_HISTORY)).append("</code>（共 ")
                .append(COLUMNS.size).append(" 列）</p>")
        }
        if (r.logTail.isNotBlank()) append("<pre class=\"logtail\">")
            .append(ReviewPage.esc(r.logTail)).append("</pre>")
        append("</div>")
    }

    // ---- 一次重训 -----------------------------------------------------------

    /**
     * @param before 本轮开始时的模型（用来做「两个模型打同一份快照」的对照）
     * @param rows   本轮拉库后的全量快照（活条目 + 墓碑都在里面）
     * @param batch  本轮点过的裁决（含改判），门槛④ 的分母只能用这个，不能用整本台账
     */
    class Session(
        private val root: File,
        private val cacheDir: File,
        private val logRoot: File,
        private val isWindows: Boolean = !System.getProperty("os.name").contains("Linux", ignoreCase = true),
        private val runCmd: (List<String>, File) -> Run = { cmd, log -> exec(cmd, root, log, TIMEOUT_MIN, isWindows) },
        private val now: () -> String = {
            java.time.LocalDateTime.now()
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm"))
        },
        private val parseModel: (String) -> FilterModel = { FilterModel.parse(it) }
    ) {

        fun retrain(
            before: FilterModel, rows: List<VideoRow>, batch: List<VerdictRow>,
            progress: Progress = Progress()
        ): Result {
            val stamp = now()
            val prefix = "pre-train-${stampToDir(stamp)}"
            val first = File(logRoot, prefix)
            // 时间戳精确到分钟，立即重试也必须保留上一次的原件和失败日志。
            val backupDir = if (first.mkdirs()) first
                else java.nio.file.Files.createTempDirectory(logRoot.toPath(), "$prefix-").toFile()
            fun at(rel: String) = File(root, rel)
            fun read(rel: String): String = runCatching { at(rel).readText(Charsets.UTF_8) }.getOrDefault("")

            fun runStep(tasks: List<String>, log: String): Run = try {
                runCmd(command(isWindows, cacheDir.path, tasks), File(backupDir, log))
            } catch (_: java.io.IOException) {
                // 回测进程可能在训练已经改写工件后才启动失败，仍需按盘上变化回退。
                Run(-1, "命令启动或日志写入失败，请检查执行环境和可用空间。", false)
            }

            val ledger = at(ReviewLedger.PATH).readText()
            val pre = snapshot(root)
            ARTIFACTS.forEach { rel ->
                val src = at(rel)
                if (src.isFile) src.copyTo(File(backupDir, rel), overwrite = true)
            }
            val textbookBefore = runCatching { textbookCounts(read(PATH_REPORT)) }.getOrNull()

            var gate = Gate.NONE
            var tail = ""
            var trainCalls = 0
            var gateCalls = 0
            var readout: Readout? = null
            var textbookAfter: Textbook? = null
            var absorption: ReviewAbsorption.Result? = null
            var afterModel: FilterModel? = null

            // 原工件备份完成后才跨过写入边界。此后必须走完整的门禁和回退逻辑。
            progress.advance(Phase.TRAINING)
            trainCalls++
            val train = runStep(TRAIN_TASKS, "train.log")
            if (!train.ok) {
                gate = Gate.TRAIN
                tail = logTail(train.log)
            } else {
                runCatching { parseTrainStdout(train.log) }
                    .onSuccess { readout = it }
                    .onFailure { gate = Gate.READOUT; tail = "读数解析失败：${it.message}" }
                if (gate == Gate.NONE) {
                    runCatching { textbookCounts(read(PATH_REPORT)) }
                        .onSuccess { textbookAfter = it }
                        .onFailure { gate = Gate.READOUT; tail = "报告 §1 读数失败：${it.message}" }
                }
                if (gate == Gate.NONE) {
                    runCatching { crossCheck(readout!!, textbookAfter!!) }
                        .onFailure { gate = Gate.READOUT; tail = "stdout 与报告交叉核对不过：${it.message}" }
                }
                if (gate == Gate.NONE) {
                    progress.advance(Phase.BACKTEST)
                    gateCalls++
                    val g = runStep(GATE_TASKS, "app-gates.log")
                    if (!g.ok) { gate = Gate.APP_TESTS; tail = logTail(g.log) }
                }
                if (gate == Gate.NONE) {
                    runCatching { parseModel(read(PATH_MODEL)) }
                        .onSuccess { afterModel = it }
                        .onFailure { gate = Gate.READOUT; tail = "新模型读不回来：${it.message}" }
                }
                if (gate == Gate.NONE) {
                    val a = ReviewAbsorption.gate(afterModel!!, batch)
                    absorption = a
                    if (!a.passed) { gate = Gate.ABSORPTION; tail = logTail(train.log) }
                }
            }

            var killPos = 0
            var safeLine: Double? = null
            var deltas: Deltas? = null
            val batchRejects = batch.count { it.verdict.purge }
            if (gate == Gate.NONE) try {
                progress.advance(Phase.SAVING)
                val report = at(PATH_REPORT).readText()
                val model = at(PATH_MODEL).readBytes()
                val trained = checkNotNull(readout)
                require(trained.bytes == model.size && trained.md5 == md5(model) &&
                    GeneratedHygiene.reportMd5(report) == trained.md5) {
                    "盘上旧词表与训练读数或回测报告不符"
                }
                val holdout = holdoutRows(report)
                killPos = killAt(holdout, "0.90")
                safeLine = bestSafeLine(holdout)
                val m = afterModel!!
                val purged = batch.filter { it.verdict.purge }.map { mergeKey(it.title, it.year) }.toSet()
                deltas = compare(before, m, rows, purged)
                val line = historyRow(
                    stamp = stamp,
                    md5 = trained.md5,
                    bytes = trained.bytes,
                    features = trained.features,
                    textbook = textbookAfter!!,
                    batchRejects = batchRejects,
                    unabsorbed = absorption!!.unabsorbed.size,
                    killPos = killPos,
                    suspects = suspectsAt(m, rows, LINE_090),
                    controlHit = controlHitAt(m, rows, LINE_090)
                )
                val historyFile = at(PATH_HISTORY)
                val history = appendHistory(if (historyFile.exists()) historyFile.readText() else null, line)
                require(ledger == at(ReviewLedger.PATH).readText()) { "回测期间裁决台账已变化，请核对后重试" }
                // 报告先绑定即将发布的历史。历史写失败则回退报告，半途退出也无法与旧末行配对。
                ReviewIo.atomicReplace(at(PATH_REPORT), ReviewGate.bind(report, ledger, history))
                ReviewIo.atomicReplace(historyFile, history)
            } catch (e: Exception) {
                gate = Gate.READOUT
                tail = "回测结果未保存：${e.message}"
            }

            val rolledBack = needsRollback(snapshot(root) != pre, gate == Gate.NONE)
            if (rolledBack) {
                progress.advance(Phase.ROLLBACK)
                ARTIFACTS.forEach { rel ->
                    val b = File(backupDir, rel)
                    if (b.isFile) b.copyTo(at(rel), overwrite = true) else at(rel).delete()
                }
            }

            return Result(
                stamp = stamp,
                backupDir = backupDir.path,
                gate = gate,
                rolledBack = rolledBack,
                logTail = tail,
                md5Before = pre[PATH_MODEL] ?: "MISSING",
                md5Now = snapshot(root)[PATH_MODEL] ?: "MISSING",
                readout = readout,
                textbookBefore = textbookBefore,
                textbookAfter = textbookAfter,
                killPos = killPos,
                safeLine = safeLine,
                absorption = absorption,
                deltas = deltas,
                batchRejects = batchRejects,
                trainCalls = trainCalls,
                gateCalls = gateCalls
            )
        }
    }
}
