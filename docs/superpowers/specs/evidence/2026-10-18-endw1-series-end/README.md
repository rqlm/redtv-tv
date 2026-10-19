# ENDW-1：看到片尾即算看完 —— 片尾补写一条 100% 进度

**工单**：#379「片尾路径不写 finished（PlayerScreen 只提示后返回）——加上」
**日期**：2026-10-18
**设备**：雷电模拟器（Android 9），`emulator-5554`
**包**：工作树 `assembleRelease` 产物，apk md5 `165b41462b4fd5acf098aec77a31ce1d`，versionName `0.4.70-offline` / versionCode 74
**本轮状态**：未打版、未提交、未 push、未动 tag

---

## 1. 缺陷原样（修复前）

片尾那条路径只做提示、一条进度都不写：

- `PlayerScreen.kt:239-240` 退出路径 `reportOnExit()` 写成
  `if (everReady && player.playbackState != Player.STATE_ENDED) reportWatched()`
  ——**刻意跳过 ENDED**（此前裁定：片尾已经播完，退出时再写一次没有意义）
- `PlayerScreen.kt:476-481` FIN-1 的片尾收场只弹「本剧已看完」提示、`FINISH_REDIRECT_MS = 3_000L`
  （`:91`）后 `onBack()`，同样不写
- 周期上报是 `PlayerScreen.kt:485-491`：起手 `FIRST_REPORT_MS = 5_000L`（`:107`）、之后每
  `REPORT_INTERVAL_MS = 15_000L`（`:110`）在 `player.isPlaying` 时写一次

结果：一部剧到底算不算「看完」，全凭播放中那 15 秒一次的周期上报有没有**恰好**撞过 85%
（`WatchProgressRules.kt:15` `FINISHED_RATIO_PERCENT = 85`）。末集看到最后几秒、或最后一集靠 `onNextEpisode()` 失败才停的，
都可能一路播完却不进「已看完」。用户 2026-10-18 第 6 项要求把这条补上。

---

## 2. 改动

判定仍放在纯函数对象里，Compose 侧只负责取时长和调用，便于 JVM 逐分支覆盖：

- `WatchProgressRules.kt:64-70` 新增
  ```kotlin
  fun endOfSeriesPoint(durationSec: Int): Pair<Int, Int>? =
      if (durationSec > 0) durationSec to durationSec else null
  ```
  把**位置写成时长本身**（100%），这样 `isFinished` 一定成立，不再依赖周期上报撞线。
  时长拿不到时返回 `null`：写 `0/0` 既判不成看完，还会把已有的真实续播点冲没。
- `PlayerScreen.kt:294-303` 在既有的片尾分支里补写：
  ```kotlin
  if (playbackState == Player.STATE_ENDED && !viewModel.onNextEpisode()) {
      seriesEnded = true
      WatchProgressRules.endOfSeriesPoint(
          (player.duration.coerceAtLeast(0L) / 1000).toInt()
      )?.let { (positionSec, durationSec) ->
          viewModel.reportProgress(positionSec, durationSec)
      }
  }
  ```
  `PlayerViewModel.kt:115-120` 用当前 `s.episodeIndex`（1 基）落库，与 `isFinished` 的
  `episodeIndex >= episodeCount` 口径一致；`reportOnExit` 跳过 ENDED 的原语义保持不变
  （不重复写第二次）。中间集播完会走 `onNextEpisode()` 续下一集，返回 `true` 就不写，
  所以不会把半部剧标成看完。

---

## 3. JVM 单测

`app/src/test/java/com/redtv/tv/core/data/SeriesEndProgressTest.kt`（4 条）。
刚跑的新鲜结果（`--offline --no-build-cache --rerun`，结果文件 mtime 22:27:58）：

```
SeriesEndProgressTest tests=4 failures=0 errors=0
```

| # | 用例 | 钉住的行为 |
|---|---|---|
| 1 | `片尾把位置写成时长本身` | `endOfSeriesPoint(1200) == 1200 to 1200` |
| 2 | `拿不到时长时一条都不写` | `0` 与 `-1` 都返回 `null`（不冲掉真实续播点） |
| 3 | `补写的这一对数确实判成看完` | 末集喂进 `isFinished` → `true` |
| 4 | `末集之前的片尾不能靠这一对数判成看完` | `episodeIndex=3 / count=8` → `false` |

---

## 4. 负向对照（变异，两处各变红才认）

`WatchProgressRules.kt` 基线 md5 `37e444b427b47888838f2a1259592380`（本文件写完时复核仍一致）。

| 变异 | 改法 | 结果 |
|---|---|---|
| MutA | `durationSec to durationSec` → `0 to durationSec` | **2 条 FAILED**（用例 1 + 用例 3） |
| MutB | `durationSec > 0` → `durationSec >= 0` | **1 条 FAILED**（用例 2） |

两处变异分别只打红对应那几条，说明「位置取时长」和「拿不到时长不写」两条都真有牙。
改完从备份复原并核 md5 一致，再跑 4/4 绿（见 §3）。

---

## 5. 设备读数（版本×机型×轮次×落地数）

归档：`r1-ld/` 共 **23 帧三元组**（png + xml + time，70 个文件 / 15M，`-type f -size 0` 计数 0）
＋ `logcat-endw-window.txt`（21:06:25.917–21:07:00，74 行）。每帧由
`.test/qa-endw1/frame.sh` 采集，起手即断言前台是 `com.redtv.tv`，不符直接 ABORT。

| 判据 | 版本 / 包 md5 | 机型 | 轮次 | 落地数 |
|---|---|---|---|---|
| 片尾补写 → 条目进「已看完」 | 工作树修复后 `165b4146…`（vc74） | 雷电 Android 9 | r1-ld | **0 命中＝设备侧未覆盖** |
| 「本剧已看完」提示出现（FIN-1 既有行为） | 同上 | 同上 | r1-ld | 1（`g4_end_1`，21:06:46） |
| 继续观看栏不再屏蔽已看完（属 #375 CW-1，非本工单，附此备查） | 同上 | 同上 | r1-ld | 1（`h1_home_top`，21:08:47：《伟大远征》`content-desc` 卡位 `[53,799][346,1080]`，徽标仍写「看到第2集」`[74,810][248,855]`——条目已在「已看完」计数内却留在续播行，且徽标文案未改成「已看完 第N集」，与用户裁定一致） |

**本轮不宣称 ENDW-1 有设备证据。** 唯一一次让「已看完」计数变化的运行是**混淆样本**，见下。

### 5.1 伟大远征这一跳（21:0x）＝混淆，不能算 ENDW-1 的数

- 计数：20:13:24 / 20:13:35 设置页两帧都是 **5 部**（`a1_settings`、`a2_finished_before`）；
  21:13:09 变 **6 部**，新增的是《伟大远征》（`i3_finished_group`）；22:12:34 / 22:13:01 复查仍 6 部（`w10_set`、`w11_fin`）。
- 混淆点：`g3_near_end`（21:04:04）已经显示 **第2集 · 共2集 + 47:20 / 47:45 = 99.1%**。
  集数已追平、位置远超 85%，也就是**周期上报（15s 一次）自己就能写出一条看完的行**，
  与 ENDW-1 分支无关。恢复播放的按键落在 21:06:25.917（`logcat-endw-window.txt` 第一行
  `keyevent 23`），到 21:06:46 出现「本剧已看完」之间只有 20 秒，一个上报周期正好嵌在窗口里。
- 结论：**这一跳归因不明，记为混淆**，既不当作 ENDW-1 的设备落地，也不当作反证。
  进度写入本身**没有成功日志**（`ioResult` 只在失败时打），所以设备侧无法从 logcat 区分
  到底是哪条路径写的——这是本工单设备取证的根本困难。

### 5.2 四次隔离尝试与死因（都是末集 0%，靠周期上报判不成看完的那种靶子）

| # | 目标 | 时间 | 死因 |
|---|---|---|---|
| 1 | 《伟大远征》共2集 | 20:52–21:07 | 起手就已是 99.1%（见 5.1），前置条件不干净 |
| 2 | 《伪装者游戏》共1集 | 21:30–21:33 | `q4_endseek` 21:32:57 「所有线路都无法播放」 |
| 3 | 《春的长征》第5集·共5集 | 21:54–21:56 | `r20_dur` 21:56:29 「所有线路都无法播放」 |
| 4 | 《万水千山》第10集·共10集 | 22:02–22:05 | **仪器自伤**：为呼出控制条按了【上】，本 App 上/下＝换集，直接从第10集掉到第9集（`w4_osd` 22:04:27「第9集 · 共10集」+「上一集」聚焦），末集前提被毁；随后 `w5_osd` 22:04:57 也报「所有线路都无法播放」 |

三次「所有线路都无法播放」的错误页 **pngmd5 完全相同**（`6a06740e70af8d09fda449037ad47d6c`）
⇒ 是同一个失败形状，而不是三场各不同的故障。至于是「这台设备在约 40 分钟频繁快进后被源站侧限流」，
本轮**没有留下能证明它的日志**：归档的 `logcat-endw-window.txt`（21:06:25.917–21:07:00，74 行）里
`HlsAdSkimmer` 0 命中，那条 `播放表读取异常，本轮不跳广告: timeout` 是**今早 Q1–Q5 轮**
`.test/qa-q1-q5/r4/log.txt` 里的，不能挪到本轮当证据。所以现在设备侧也无法排除是本机网络/源站的其它原因。
据此**停止继续打源站**——依据是「批量拉站一律串行、不把外部站点打到极限」的既有纪律，
而不是本轮取证；本轮的诚实结论仍是 §5 表格里的**设备侧未覆盖**。

### 5.3 下一轮的复现配方（一条命令起）

```bash
cd redtv-tv && adb -s emulator-5554 shell input keyevent 3   # 先退回干净态
bash .test/qa-endw1/frame.sh emulator-5554 .test/qa-endw1/r2 <tag>   # 每帧带身份断言+落盘三元组
```
要点（缺一即作废该轮）：
1. 换**源站近 24h 内没被这台设备打过**的剧（或隔足够久再试），起手先确认能真播；
2. 起手帧必须拍到「第N集 · 共N集」且**进度条在 0–80% 区间**——越过 85% 的一律不算靶子；
3. **不要用【上】/【下】呼出控制条**（那是换集）；OSD 在开播后自动显示几秒，点开后立刻 dump 读；
4. 快进别贴着时长落点（`PlayerContract.kt:59-62` `peekAt` 用 `target.coerceIn(0L, durationMs)`
   夹落点，`PlayerScreen.kt:204` 取的就是它；HLS 上夹到 duration 会直接报「所有线路都无法播放」），
   留 2–6 秒余量；
5. 中途弃局用 `adb shell am force-stop com.redtv.tv`，别按 BACK——BACK 会触发 `reportOnExit`
   写一条进度，污染「已看完」计数。

---

## 6. 本轮门禁（ENDW-1 所在工作树）

- 全量 JVM 单测：`files=65 tests=592 skipped=0 failures=0 errors=0`（结果目录先删再 `--rerun` 强制新鲜，22:27:58）
- `lintRelease`：**0 error / 13 warning**（22:31 强制 `--rerun-tasks` 重跑；门禁只看 error。
  warning 数与旧记录的 22 基线不一致，此处如实记录不强行对齐，未新增 error 是本轮要证的点）

---

## 7. 遗留

- **设备侧未覆盖**：ENDW-1 分支需要一次「末集从 <85% 一路播到 ENDED（或精准seek到末点）」的干净轮次，
  且要能排除周期上报——可行的做法是先清掉该剧进度、起手帧拍在 0–80%，播完后只看「已看完」计数 +1。
  本轮未达成，记为未覆盖而非通过。
- 进度写入无成功日志，设备侧只能靠计数差判定，天然容易被周期上报混淆；若要长期可取证，
  需要给 `reportProgress` 成功路径加一条带来源标记的日志（属可观测性改造，本工单未做）。
- 片尾补写依赖 `player.duration`；Media3 在个别 HLS 上时长取不到（TIME_UNSET）时本分支按
  设计一条不写，此时「看到片尾即算看完」退化为原来的周期上报口径。
