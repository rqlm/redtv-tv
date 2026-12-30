package com.redtv.tv.trainer

import com.redtv.tv.core.common.FilterModel
import java.awt.Desktop
import java.io.File
import java.net.URI
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.CountDownLatch

/**
 * 窗口入口（spec §6 取库 + §8 窗口）。顺序固定：preflight → 强制拉库 → 合并 → 打分建队 → 起服务。
 *
 * 每一步失败都直接抛，把原因打在人脸上；绝不退回旧库、绝不"先开着窗口再说"。
 * 工具不 git、不装机、不 push（spec §12.2）。
 */
fun main(args: Array<String>) {
    val root = File(System.getProperty("user.dir")).absoluteFile
    fun at(rel: String) = File(root, rel)

    if (args.contains("--derive-table")) {
        deriveTableOnly(::at)
        return
    }
    val outRoot = File(System.getProperty("java.io.tmpdir"), "mod1-review").apply { mkdirs() }

    if (args.contains("--hygiene")) {
        val f = GeneratedHygiene.scan(root)
        println(GeneratedHygiene.format(f))
        if (f.any { it.fatal }) {
            println("hygiene: FAIL（致命 ${f.count { it.fatal }} 条，提示 ${f.count { !it.fatal }} 条）")
            kotlin.system.exitProcess(1)
        }
        println("hygiene: OK")
        return
    }

    val hygiene = GeneratedHygiene.scan(root)
    if (hygiene.isNotEmpty()) println("开工前生成件互校：")
    println(GeneratedHygiene.format(hygiene))
    require(hygiene.none { it.fatal }) {
        "生成件卫生检查没过（致命 ${hygiene.count { it.fatal }} 条）：先弄清是谁手改了哪一件，再开窗口"
    }
    val flow = ProcessFlow.checkReal(root)
    if (flow == null) {
        println("提示：工作区根没有 agents.md（清洁检出），MOD-1 流程节这一轮没被校验")
    } else {
        if (flow.isNotEmpty()) println(ProcessFlow.format(flow))
        require(flow.isEmpty()) { "工作区根 agents.md 的「${ProcessFlow.NAME}」节不完整：照 spec §12.1 补回去" }
    }

    val props = runCatching { File(root, "local.properties").readText(Charsets.UTF_8) }
        .getOrElse { throw IllegalStateException("读不到 local.properties：不知道 SDK 在哪，没法找 adb") }
    val sdkDir = ReviewPreflight.parseLocalProperties(props)["sdk.dir"]
        ?: throw IllegalStateException("local.properties 里没有 sdk.dir")
    val adb = ReviewPreflight.adbCandidatePath(sdkDir, isWindows = !System.getProperty("os.name").contains("Linux"))
    require(adb == "adb" || File(adb).isFile) { "adb 不在 [$adb]" }

    println("复核将停止目标设备上的红色影视，正在观看的内容会中断，采集将在下次打开应用后恢复。")
    val preflight = ReviewPreflight.check(adb, System.getenv("ANDROID_SERIAL"), LibrarySource::exec)
    val serial = preflight.serial
    if (serial == null) {
        println("开不了窗：")
        preflight.problems.forEach { println("  - $it") }
        println("照上面修好再重跑 bash ./gradlew --offline :tools:trainer:review")
        return
    }

    println("已确认目标 $serial，正在停止应用并读取设备片库")
    println("「重训 + 回测」按四条前置（存疑/未裁/欠账/队列）判可用；回测绿不是前置，否则第一次重训永远点不动")
    println("重训的三件旧工件备份在 $outRoot/pre-train-<时间戳>/；被回退的那次不写历史行")
    val device = LibrarySource.pull(adb, serial, outRoot)
    println("设备库：活条目 ${device.liveCount} 条，落在 ${device.dir.path}")
    val assetRows = LibrarySource.readRows(at(TrainingCorpus.PATH_DB))
    val rows = LibrarySource.merge(device.rows, assetRows)
    println("合并后 ${rows.size} 行（活 ${rows.count { it.live }} 条）")

    val evidence = EvidenceIndex.load(at("app/src/main/assets"))
    val ledgerFile = at(ReviewLedger.PATH)
    val tableFile = at(ReviewPurgeTable.PATH)
    val backupRoot = File(outRoot, "asset-backup")
    val session = ReviewSession(
        scoring = Mod1Scoring.load(File(".")),
        rows = rows,
        evidence = evidence,
        writers = Writers(
            readLedger = { ledgerFile.readText(Charsets.UTF_8) },
            writeLedger = { ReviewIo.atomicReplace(ledgerFile, it) },
            readPurgeTable = { if (tableFile.isFile) tableFile.readText(Charsets.UTF_8) else null },
            writePurgeTable = { ReviewIo.atomicReplace(tableFile, it) },
            purgeAsset = { entry ->
                when (val o = AssetTombstone.purge(at(TrainingCorpus.PATH_DB), backupRoot, entry, System.currentTimeMillis())) {
                    is TombstoneOutcome.Refused -> PurgeOutcome.Failed(o.reason)
                    TombstoneOutcome.NotLive -> PurgeOutcome.NotInAsset
                    is TombstoneOutcome.Purged -> PurgeOutcome.Purged
                }
            }
        ),
        assetLiveKeys = { LibrarySource.readRows(at(TrainingCorpus.PATH_DB)).filter { it.live }.map { it.key }.toSet() },
        deviceLiveKeys = device.rows.filter { it.live }.map { it.key }.toSet(),
        deviceKnownKeys = device.rows.map { it.key }.toSet(),
        reviewGate = { ledger -> ReviewGate.read(root, ledger) },
        now = { LocalDateTime.now().format(STAMP) }
    )

    val quit = CountDownLatch(1)
    val retrainCacheDir = File(outRoot, "gradle-cache").apply { mkdirs() }
    val retrainSession = Retrain.Session(root = root, cacheDir = retrainCacheDir, logRoot = outRoot)
    val server = ReviewServer(
        session,
        onQuit = { quit.countDown() },
        retrain = { progress ->
            println("开始准备重训，窗口内可查看重训和回测进度。")
            val before = FilterModel.parse(at(PATH_MODEL).readText(Charsets.UTF_8))
            val r = retrainSession.retrain(before, session.rowsSnapshot(), session.batchSnapshot(), progress)
            println("重训收口：gate=${r.gate.label} rolledBack=${r.rolledBack} kept=${r.kept} 备份=${r.backupDir}")
            r
        }
    )
    server.start()
    val link = ReviewPage.url(server.bootstrap)
    println("窗口起在 ${RequestGuard.hostValue()}，请用浏览器打开这一条一次性链接（打开过一次即失效）：")
    println(link)
    println("服务退出前不要手动改 labels.tsv 或派生表。")
    Runtime.getRuntime().addShutdownHook(Thread { server.stop() })
    openBrowser(link)
    quit.await()
    server.stop()
    println("本轮窗口已关上（裁决都已落盘；重开一次会重新对账）。")
}

/**
 * 只从台账重派生表，不连设备、不起窗口（spec §7.1「派生而非追加」）。
 *
 * 存在的理由有两个：首轮落盘，以及「只改了 labels.tsv、不想为了一张表去连模拟器」。
 * 它写的和窗口每次裁决后写的是同一个 `derive`，所以两条路永远不会推出两张表。
 */
internal fun deriveTableOnly(at: (String) -> File) {
    val negatives = ReviewLedger.negativesOf(
        ReviewLedger.parse(at(ReviewLedger.PATH).readText(Charsets.UTF_8))
    )
    val text = ReviewPurgeTable.derive(negatives)
    ReviewIo.atomicReplace(at(ReviewPurgeTable.PATH), text)
    val rows = text.split("\n").size - 2
    println("derive-table neg=${negatives.size} rows=$rows out=${ReviewPurgeTable.PATH}")
}

private val STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")

private fun openBrowser(url: String) {
    val ok = runCatching {
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
            Desktop.getDesktop().browse(URI(url)); true
        } else false
    }.getOrDefault(false)
    if (!ok) println("自动打开浏览器失败，手动访问：$url")
}
