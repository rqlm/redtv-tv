# r1 · 数据层双轴审查报告（core/data + 启动链）

- 仓库：`C:/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/redtv-tv`，branch `master`，HEAD `351b332`
- 审查方式：只读通读全文（未修改任何文件），产出仅本报告
- 范围：`app/src/main/java/com/redtv/tv/core/data/**`（实体 / DAO / 数据库 / 迁移 / 仓储 / 片库自检与备份恢复 / 目录窗口）、`ServiceLocator.kt`、`RedtvApp.kt`、`DeviceId.kt`；因写闸调用点在范围内，另读了 `core/spider/SpiderWriteGate.kt`、`CollectorService.kt`、`TargetBackfillService.kt` 相关段落
- **范围注记（两处与工单口径不同，先说清楚）**：
  1. 工单把 `SpiderWriteGate` 写在 `core/data/**` 下，实物在 `app/src/main/java/com/redtv/tv/core/spider/SpiderWriteGate.kt:11`（`internal object`），数据层并不持有它。
  2. `app/src/main/java/com/redtv/tv/core/network/` 目录存在但**空（0 个文件）**，工单里"core/net if present"这一项**不适用**；HTTP 栈在 `core/util/HttpClient.kt`、`core/util/NetworkMonitor.kt`（不在本次范围）。
- 证据规则：每条都给了实际读到的 file:line 与原话；凡"数据完整性"类指控，先核对约束是否真的存在（`@PrimaryKey`/`@Index`/是否上闸/是否包事务），有守卫的一律不报，改写入附录「核对为正确」。
- 定级：严重＝会造成数据错误/崩溃/安全，或明确违反仓库硬约束；建议＝可维护性/性能/体积/死代码。

---

## 一、标准轴（仓库自订规则 + Fowler 气味基线）

### [严重] 1 条

1. **恢复盖库的那一刻不复核暂存件，且原库直接 `delete()` 不留任何副本**
   - `core/data/LibraryBackup.kt:242-280`：`applyPendingRestore()` 在盖库前只做了两件事——`if (!staged.exists() || staged.length() <= 0L)`（:245）和一次 `staged.copyTo(preparing, overwrite = true)`（:255）；紧接着 `if (target.exists() && !target.delete()) throw IOException("旧库文件删不掉")`（:256）——**本机那份唯一片库在这一步就没了**，此后才 `preparing.renameTo(target)`（:257）。
   - 五道闸（文件在/读得动/SQLite 头/`integrity_check`/`identity_hash`）**只在暂存时刻跑**：`LibraryBackup.kt:194-221 validateAndRetag()` 由 `stageRestore()`（:164-187）调用，盖库时不再重跑。
   - 仓库自己的规则原话：`docs/route-d-library-backup.md:33`「**覆盖前五道闸，顺序即优先级**……最后一道必须在覆盖**之前**拒——指纹对不上时 Room 是崩在"覆盖之后"的开库那一刻，那时已经不可逆了」；`core/data/LibraryBackupGate.kt:36-37` 同一段判据也写着「必须在覆盖之前拒掉，因为覆盖是不可逆的」。代码把"之前"实现成了"暂存那次之前"，而不是"盖这一下之前"。
   - 后果路径（逐段核对过）：`ServiceLocator.kt:91-93` 是 `backup.applyPendingRestore()` **先于** `LibraryIntegrity.checkAndRecover()`，所以拿一份已烂掉的暂存件盖上去之后，开机体检会把它判成残骸并处置（`LibraryIntegrity.kt:60-63`）——**不会崩成启动死循环**，但本机原库连同全部进度已经在 :256 被 unlink，无从回退；用户只剩"从备份恢复"这一条路，而那条路要的是同一份已经坏掉的 U 盘备份。
   - 触发窗口窄（如实说明）：暂存件写完即 `commit()` 落标记（:183），且 `stageRestore` 只允许在 `validateAndRetag` 返回 `Pass` 之后设标记，所以只有"暂存件在下次开机前自己坏了/被截断了"才撞得上；`copyTo` 没有 `fd.sync()`（对照 `LibrarySelfCheck.copyAside` 是 sync + 长度比对才认成复制成功）。
   - 与同一条链路另一处的谨慎形成反差：`LibraryBackup.kt:239-240` 的注释是"先拷到 .restoring 再改名盖过去，中途任何一步失败，本机原库都还是完整的那一份"——这句对**拷贝/改名失败**成立，对**内容坏掉**不成立，因为它没在原库消失前验一次内容。
   - 不撞「功能不变 + UI 不变」的修法：盖之前对 `staged` 补跑一次 `LibrarySelfCheck.hasSqliteHeader(staged)`（零成本）+ `PRAGMA integrity_check`（恢复本来就是一次性动作，多几百毫秒无所谓）；并把 `target.delete()` 改成 `target.renameTo(File("${target.path}.before-restore"))`，`renameTo(target)` 成功后再删。

### [建议] 13 条

1. **片库导出对"正在被写的库"做热拷，既没走写闸也没停采集**
   - `core/data/LibraryBackup.kt:88-101`：`checkpointVerified()` 三连试成功后，直接 `dbFile.copyTo(part, overwrite = true)`。`SettingsViewModel.kt:224-268 exportLibrary()` 只置一个 UI `busy` 标志，不取 `SpiderWriteGate`、不排空采集段。
   - 同一条链路的另一半是防着的：`docs/route-d-library-backup.md:34`「运行时绝不覆盖正在打开的库——**采集 worker 随时可能持连接**」；`core/spider/SpiderWriteGate.kt:8-9` 也写着 `tb_play_line` 只有非唯一索引、并发窗口下 IGNORE 拦不住。导出读的是同一份正被写的文件：checkpoint 之后采集器仍可提交，攒够页数的自动 checkpoint 会在**拷贝进行中**往主文件回写页面。
   - 定级为建议（不是严重）的理由：失败形态是"交出去的这一份备份作废"，恢复侧五道闸接得住（`LibraryBackupGate.kt:39-52`）；BK-6 已把"静默缺尾帧"那一半修掉了（`RELEASES.md:231-233`）。缺的是"拷一半被撕裂"这一半。
2. **`deleteProgressOfPurged` 的 KDoc 比 SQL 强，且没进源码守卫清单**
   - `core/data/local/Daos.kt:465-470`：注释「**活条目的进度一行都不碰**」，SQL 却是 `WHERE deleted = 1 OR status = 0`——`OR status = 0` 按字面会命中拦停行（`deleted=0 AND status=0`）。
   - 这条已被裁定结案，不要求改代码：`docs/superpowers/plans/2026-10-13-mod1-filter-model.md:2812` Ruling W 给出理由（拦停行进不了详情页）；我独立复核同样成立——喂 UI 的读路径全带 `status = 1`（`Daos.kt:150`、`:147`、`:157`），而全仓唯一把 `status` 写回 0 的语句是 `Daos.kt:244`（只动 `deleted = 1`），拦停行只能诞生在采集入库那一刻（`CollectorService.kt:374-393`），拿不到进度行。
   - 仍建议两点（口径与守卫，不改行为）：KDoc 补一句"拦停形态按 Ruling W 恒零行，谓词留着是保险"，并把这条谓词加进 `BlockedRowsSqlTest.kt:203-216` 那一串「Daos 源码里的谓词与本测试一致」守卫——现在那份守卫逐条点名了 9 句 SQL，唯独漏了这条唯一带 `OR status = 0` 的删语句。
3. **开机迁移的五份样板 + 两处必须同改（重复代码 / 霰弹式修改）**
   - `PREFS` + `KEY_DONE` + `VERSION` + `runIfNeeded` + `resetMarker` 在五个文件各抄一遍：`LibraryDedupMigration.kt:227`、`RedLinePurgeMigration.kt:462`、`CategoryFixMigration.kt:104`、`CoverFixMigration.kt:88`、`SiteRoleMigration.kt:75`。
   - 加第 6 条迁移要同时改两处：挂载点 `ServiceLocator.kt:119-126`（七阶段链）和恢复侧 marker 复位 `LibraryBackup.kt:282-288`（`resetMigrationMarkers()`，注释自己写着"五条"）。漏掉后者的那次就是 `RELEASES.md`/`docs/route-d-library-backup.md:37` 现在停留在"四条"的原因（见规格轴第 2 条）。
4. **同一事务内两次全表标题扫描（性能线）**
   - `core/data/RedLinePurgeMigration.kt:499-504`（赛事清扫）与 `:507-512`（预告物料清扫）各自 `for (row in db.videoDao().getActiveTitleRows())`，同一事务里把 1300+ 行活条目读两遍、判两遍。合并成一次遍历、两个 `continue` 判据即可，行为完全一致。
5. **`RedLinePurgeMigration.kt` 48.9 KB：内容表与迁移逻辑同文件（过大类）**
   - `PURGES` / `RESTORES` 硬编码清单（v1..v21 裁决史，含 `:108-112` 那条用户放行令）与 `runIfNeeded` / `apply()` 挤在一个文件里；`apply()` 从 `:480` 起串了 7 个循环（回退→清退→赛事→预告→集号重排→简介回填→单集清退）再加 `normalizeTombstoneStatus` / `tombstoneOrphanLines` / `deleteProgressOfPurged`（`:547`）。
   - 只建议按"数据表 / 判据 / 落库动作"切文件；**说清楚这不会减包体**（表内容仍是编译期常量），收益全在审查成本与改表时的误伤面。
6. **被测钉住的纯函数不是生产走的那条路（重复代码 + 漂移风险）**
   - `core/data/SiteRoleMigration.kt:61-62` 的 `internal fun selectBackupIds(rows)` 是 `SiteRoleMigrationTest` 钉的对象，而生产 `applyRoles()`（`:84-94`）自己把同一套筛选重写了一遍、`targets` 在函数内本地重算，没有复用 `:55` 的 `BACKUP_TARGETS`。两份逻辑改一处不会让另一处变红。
7. **真死代码一处**
   - `core/data/local/Daos.kt:482-484` `countByUrl`：KDoc 写着「设置页查重：`tb_source_site` 没有唯一索引，重复地址只能靠这里挡」，但 `main` 源集里**零调用**（脚本实测：`app/src/main/java` 内除声明处外无引用；设置页查重走的是 `LocalRepository.kt:437` 的 `getAllActive()` 集合比对）。属 FLOW-15 死代码扫描的漏项——要么把这条 SQL 真正用在查重上（口径比 `getAllActive()` 严，见第 11 条），要么删掉。
8. **绕过 FLOW-7 单调守卫的 DAO 方法留在生产文件里**
   - `core/data/local/Daos.kt:396-397` `@Insert(onConflict = REPLACE) suspend fun upsert(progress)`：不读 `update_time`，直接盖。全仓调用只在 androidTest 播种（`LocalDataDbTest.kt:207` 起、`LibraryDedupMigrationDbTest.kt:76/143-145`）。`reportMonotonic` 那一大段"为什么不能用 UPSERT"的注释（`:399-409`、`:445` 的 `AND update_time <= :updateTime`）才是正路。建议给它加"仅测试播种用"的显式标注（或挪进测试装置），防后来人拿它写播放进度、把 2026-10 的 FLOW-7 回退重新引进来。
9. **NULL 匹配在同文件里两套写法，注释只解释了其中一套（发散式变化）**
   - UPDATE 走 IFNULL 哨兵：`Daos.kt:310-312`（附原话「Room 会把 UPDATE 语句里的 `(col=:p OR (col IS NULL AND :p IS NULL))` 保护子句**静默截断**成 `col=:p`」）、`:316`、`:188`、`:195`、`:203`、`:234`。
   - SELECT 却走被截断的那一型：`Daos.kt:320-321` `getExistingEpisodeIndexes` 用 `(line_name = :lineName OR (line_name IS NULL AND :lineName IS NULL))`。它今天是对的（`LocalDataDbTest.kt:180` 专门钉了"NULL 线路名等值匹配"），但同一文件两种 NULL 口径、且注释把"只有 UPDATE 会被截断"讲成了一条看起来只适用于 UPDATE 的规则——下一位照抄 SELECT 那一型去写 UPDATE 就会中招。
10. **`(title, year)` 参数泥团**
    - `Daos.kt:188`、`:195`、`:203`、`:234`（以及 `RedLinePurgeMigration` / `CategoryFixMigration` / `CoverFixMigration` 的每个调用点）都在重复同一对参数 + 同一串 `IFNULL(year, '##NULL##') = IFNULL(:year, '##NULL##')`。抽一个 `TitleYearKey` 值对象（或至少把这句子句常量收敂到一处）能同时压掉"改哨兵字面量要改 N 处"的霰弹面。
11. **`tb_source_site` 的两条写路径都在写闸外做 check-then-insert，而这张表没有唯一索引兜底**
    - `core/data/local/Entities.kt:155` `@Entity(tableName = "tb_source_site")`——`api_url` 上没有任何索引或唯一约束（与 `tb_play_line` 同一类"写入路径要自己保证幂等"）。
    - 补种：`core/data/DataInitializer.kt:103-106` 先 `getAllApiUrls()` 再 `insertAll(seeded)`，中间不取 `SpiderWriteGate`；加源：`core/data/LocalRepository.kt:436-444` 先 `getAllActive()` 判重再 `insert`，注释自己写着「撞车的窗口窄到不值得上事务」。两条链一旦并上（首启补种慢于 8 秒放行、用户同时在设置页加同名地址，`RELEASES.md:1194` 记着那条 8s 放行），同一 URL 会落两行；两行意味着两个 `source_site_id`，而 `deleteReplicatedLines`（`Daos.kt:360`）按 `source_site_id` 分组，跨 id 不并——线路数与"共几条线路"口径会被灌水。上同一道闸（或把加源排进迁移链之后）都不改功能，成本一行判断。
12. **注释描述了一个全仓不可达的状态**
    - `Daos.kt:486-488` 用「用户**停用**过的源行还在（status=0），按活跃源判缺会把它当'没有'再补一行，等于把用户停用的源复活」给 `getAllApiUrls()` 的口径背书；但代码里没有任何语句能把 `tb_source_site.status` 写成 0（全仓对这张表的 UPDATE 只有 `:498` 改 `role`；`SourceSiteEntity.status` 默认 1，`Entities.kt:169-170`）。这条理由今天为真纯属巧合——同一理由在 `addSourceSite`（第 11 条）那边恰恰没被采用。要么补停用入口，要么把注释改成它真正防的东西。
13. **预置片库规模的注释过时**
    - `core/data/local/AppDatabase.kt:30`「预置片库（975 部已审红色内容 + 105 条红线墓碑……）」＝1080 行；同仓 `app/src/test/java/com/redtv/tv/core/data/local/BlockedRowsSqlTest.kt:57` 按「绝不与**库内 1345 行**撞 dedup_key」选探针题名。两次扩张（RULING-1b 的 258 条合成墓碑、SRC-8 全量采集）没回到这行注释上。数字本身不参与判据，但它正是 `CatalogWindow`/体积算式会去参照的那类"库有多大"的口头依据。

---

## 二、规格轴（对照文档需求的忠实度）

### [遗漏] 5 条

1. **`RELEASES.md:1206` 声称「`loadHome` 并行化 + 去重复聚合 + 批量化」，实现里没有"并行化"**
   - `core/data/LocalRepository.kt:82-107 getHomeScreen()` 是 5 次串行挂起查询：`getLatestBrief(24)`（:83）→ `getFeatured(12)`（:85）→ `getBriefByIds`（:90）→ `getRecent`（:94）→ `getAllForDevice`（:96）→ `catalogBriefs()`（:103 → :116）；调用侧 `feature/home/HomeViewModel.kt:152-158` 也只是单次 `repository.getHomeScreen()`。
   - 取证：`git log -S"coroutineScope" -- .../LocalRepository.kt` 与 `-S"async(" -- .../LocalRepository.kt` **均无命中**；全仓 `async(` 只有一个提交 `850d573`（v0.4.58 详情页线路测速），与首页无关。
   - "去重复聚合 + 批量化"是真的落了（`briefByIds` 把 N+1 收成一次 IN，`:121-123`；`:103` 的 `catalogBriefs` 让 `getHome`/`getCatalog` 合一）。要补的是那句"并行化"的账：要么按文档补实现，要么把这条摘要改成它实际做到的三件。（注：Room 默认单查询线程池下并行未必有净收益，若如此，就更该改文档而不是改代码。）
2. **`docs/route-d-library-backup.md:37` 写「盖完抹掉四条开机迁移 marker」，代码抹五条**
   - 代码：`core/data/LibraryBackup.kt:282-288` 复位 `LibraryDedup` / `RedLinePurge` / `CategoryFix` / `CoverFix` / `SiteRole` 五条，日志 `:272` 原话「五条开机迁移待重跑」。
   - 文档那句还停在 SRC-6 之前（任务 SRC-6d 才把 `SiteRoleMigration.resetMarker` 挂进来）。**代码是对的**，缺的是文档同步——而这条链路的路径就是"恢复 = 卸载重装语义"，marker 少抹一条会让恢复来的库永远缺一次迁移，这类判据正是那份文档存在的理由。
3. **"导出撞上采集正在跑"没有任何裁定或取证，文档只裁定了恢复侧**
   - `docs/route-d-library-backup.md:48` 未证明点第 5 条原话：「**恢复**没有撞上"采集正在跑"的时刻」——注意只登记了恢复。导出侧连"未证明点"都没列。
   - 唯一的旁证把并发当成既定行为而非风险：`docs/superpowers/specs/evidence/2026-10-13-mod1/T11-machine1-5556-round1.md:72-75`「采后导出的是 10:51 那一刻的快照，采集在那之后仍在续跑……那属于"保留自动采集"的既定行为」。这句话认领了"快照可以是旧的"，**没有**认领"拷贝过程中主文件可能被并发 checkpoint 改写"。
   - 需要一条正式裁定（写进 route-d §3 口径要点 + §4 未证明点），内容大致是"导出不与采集互斥，接受的失败形态是这份备份在恢复闸前被拒"——否则标准轴第 1 条那条建议会反复被重提。
4. **MOD-1 两份文档的行锚全部失效，而它自己立的规矩是"漂移就要红"**
   - `docs/superpowers/specs/2026-10-12-mod1-filter-model-design.md:178` 指 `normalizeTombstoneStatus` 在 `Daos.kt:222` → 实际 `core/data/local/Daos.kt:244`。
   - 同 spec `:168` 指写入点 `CollectorService.kt:337-338` → 实际插入在 `core/spider/CollectorService.kt:380-395`。
   - `docs/superpowers/plans/2026-10-13-mod1-filter-model.md:2812` 指 `Daos.kt:461` → 实际 `:469-470`；指 `LocalRepository.kt:288` → `purgeReviewed` 实际是 `:278-288`。
   - 这批行锚是"改一处守卫先红"那套纪律的载体（对照 `BlockedRowsSqlTest.kt:17`「每条都配一句『Daos.kt 源码里必须原样出现这段谓词』的守卫——两份 SQL 一旦漂移，守卫先红」）：代码侧有防漂移机制，文档侧没有，所以文档在 FIX-①~⑤、MOD-1-T8~T11、PURGE-17 几轮之后整体错位了几十行。建议把这些引用改成"符号名 + 守卫测试名"，别再写行号。
5. **lint warning 基线三份口径互相矛盾，未收口**
   - `AGENTS.md:43`「`lintRelease` 只看 error（**22 warning** 是基线，不去清）」；`docs/route-d-library-backup.md:56`「`lintRelease` **0 error / 22 warning**」；`docs/superpowers/specs/2026-10-16-bug2-home-grid-lazy-floor-design.md` 附录 C-6「当前实跑 **0 error / 12 warning**……AGENTS.md 那一行已过时」。
   - 按工单口径（只看 error、不建议清 warning）这里**不构成代码问题**，是规格文档欠一次对齐：BUG-2 spec 已经宣布 AGENTS.md 那行过时，但那份"已裁定"没有回写到 AGENTS.md（我不改它，交用户定），也没回到 route-d §5。**无 spec 出处的那一半**：没有任何一份文档规定"warning 基线数应当以哪份文件为准"，所以三份各说各话这件事本身没人认领。

### [范围蔓延] 0 条（核对为无违例，把嫌疑写清楚）

- 嫌疑一（已排除）：MOD-1 spec `:§12.5` 写「不动片库 schema、不加 Room 迁移版本」，而 `core/data/local/AppDatabase.kt` 是 `version = 2` + `AppMigrations.V1_TO_V2`（建 `tb_source_cursor`、`tb_source_site` 加 `role`）。逐条对表：这两处 schema 变化的出处是 DEEP-1（水位线，任务 #212/#215）与 SRC-6（主/备，#214），`tb_source_cursor` 建表在 `AppMigrations.kt` 里带的注释也指向前者；MOD-1 自己的落点（拦停谓词、放行 UPDATE、DTO）全部落在既有列上。→ **不是 MOD-1 偷渡**。
- 嫌疑二（已排除）：BUG-2 spec `:168` 与 plan `:28` 都钉「不动 `SpiderWriteGate`、采集链、片库数据」。数据层这一侧核对：`SpiderWriteGate.kt` 全文仍是 `AtomicBoolean` tryEnter/leave 三件套（`:11-17`），`LocalRepository`/`CatalogWindow`/`Daos` 里没有任何 BUG-2 引入的改动痕迹（BUG-2 改动面是 `HomeScreen.kt`/`HomeGrid.kt`/`Components.kt` 三个文件）。→ **无违例**。

---

## 三、附录：本次逐条核对为正确 / 已被裁定，不再作为问题提出的项

（列出来是为了让下一位审查者不用重新推一遍，也方便用户核对"哪些硬约束确实有守卫"）

- **写闸覆盖采集与回填，且两处都 `finally` 释放**：`core/spider/CollectorService.kt:34-48`（`tryEnter` 失败即 `ERR_IN_PROGRESS`，:41-43 还叠了 `LibraryRecovery.collectionBlocked` 这道"库待处置不许往里写"）、`core/spider/TargetBackfillService.kt:48-56`（回填让路返回 `deferred = true`）。闸门不排队是设计（`SpiderWriteGate.kt:14` 注释"排队会让 8 分钟预算的批次白等"）。
- **`tb_play_line` 无唯一索引这件事是真的，检查-写入也确实同事务**：`Entities.kt:71-77` 只有 `Index(video_id, episode_index)` 与 `Index(source_site_id, line_name)`（都非唯一）；`CollectorService.kt:545-557` 在 `db.withTransaction` 内取 `getExistingEpisodeIndexes` 再插。→ 不报"主键/重复行"类指控。
- **墓碑口径 `deleted=1` 必带 `status=0` 有双向守卫**：写入侧 `Daos.kt:184`（`markTombstone` `SET deleted = 1, status = 0`）+ 归一侧 `Daos.kt:244`（`UPDATE ... SET status = 0 WHERE deleted = 1 AND status = 1`，被 `RedLinePurgeMigration.kt:546` 每轮跑）。
- **清退普查确实排除了拦停行**（FIX-③）：`Daos.kt:203`、`:210`、`:229-231` 三条带 `status = 1`，且 `BlockedRowsSqlTest.kt:183-194`（真跑 SQL + 对照组）与 `:211-216`（源码字面守卫）双重钉住；拦停分区谓词本身也被 `:208-210` 钉着（`Daos.kt:273/278/282`）。
- **`Room exportSchema` / 禁破坏性回退**：`AppDatabase.kt:49-51` 原话「刻意不开 `fallbackToDestructiveMigration`：设备端那一份片库是唯一副本……开了破坏性回退等于把"升级"变成"清库"」。
- **片库窗口上钉测试存在**：`app/src/test/java/com/redtv/tv/core/data/CatalogWindowTest.kt:13`（`assertEquals(1500, CatalogWindow.LIMIT)`）等 5 条；触顶必喊在 `LocalRepository.kt:117`。
- **启动前库自检 + 中断恢复链完整**：`ServiceLocator.kt:91-95`（先同步换库 → 再体检 → 当场把欠账读进 `_libraryRecoveryNotice`）→ `LibraryIntegrity.kt:35-64`（只读探针 + `NO_DELETION_HANDLER`，`:71-76` 记着"默认错误处理器会替我们把证据删掉"那次实测）→ `CollectorService.kt:41-43`（未处置期间采集直接拒）。④"带进度残骸"的处置由裁定 C2 登记在 `RELEASES.md:309-311` 并有两台设备取证（`RELEASES.md:323`，round1~5），所以工单那句「有进度绝不动库」的现版语义（复制留证 + 重铺 + 横幅 + 暂停采集）**不是违例**，只是措辞与实现的历史差——要动的是记忆里那行口径，不是代码。
- **进度单调守卫在位**（FLOW-7）：`Daos.kt:410-432` `@Transaction reportMonotonic` = `insertIfAbsent` + `bumpMonotonic`（`:445` `AND update_time <= :updateTime`），`:399-409` 解释了为什么不能用 UPSERT（minSdk 21 上 Android 9/10 的 SQLite < 3.24，`SQLI-1` 那次现场报错的根因）。
- **主/备选线两段排序**（SRC-6/DEEP-1）：`Daos.kt:300-305` `ORDER BY CASE WHEN IFNULL(s.role,0)=1 THEN 1 ELSE 0 END ASC, l.weight DESC`，仓储侧 `LocalRepository.kt:153` 取 `getBackupIds()`；判据出处 `Entities.kt:172-177`。
- **迁移链的失败面**：`ServiceLocator.kt:110-142` 每条 `runStage` 独立 `runCatching`、`CancellationException` 原样上抛（:138）、`stagesRunning` 原子位挡住首页 5 秒一次的催（:111-114、`:150`）；`_libraryReady` 只表达"链跑完"不表达"库可用"，注释在 `:48-51` 自己写明，属既有裁定。
- **密钥与日志**：本范围内无 token/口令/密钥字面量，无敏感串入日志；播放地址按主机打码（`CollectorService.kt:326` 走 `LogSafe.url`），设备号只在 `DeviceId.kt`（`@SuppressLint("HardwareIds")` + 8..64 长度校验 + 兜底 `"tv-" + UUID`）里生成，日志打的是迁移 Stats 计数。`AppDatabase`/`LibraryBackup` 的日志只出现文件名与字节数。
- **按工单指示不再复审的四项**：`reportScope` 独立于 `viewModelScope`（有意、有注释）；"主键重复行"类指控（实体主键已保证唯一，本轮逐条复核 `Entities.kt` 后同样成立）；PlaybackGate「采集让路」（票 #81/#203/#204 已裁定；本轮在文档侧检索 `让路|PlaybackGate` 于 `*.md` **零命中**，若要把这条算文档缺口，请指认它应当登记在哪一份文件——按现有 spec/RELEASES 检索结果，属"裁定存在但未回写文档"）；`rowEscapeRequesters` 式首页焦点表缓存增长（建议级，且不属数据层范围）。
