# DEF-Q2A：首页焦点恢复空转 —— 补两条逃逸分支

**工单**：#376「DEF-Q2A 修：焦点恢复空转补逃逸分支」
**日期**：2026-10-18
**设备**：雷电模拟器（Android 9），serial 见下「装机身份」
**包**：工作树 `assembleRelease` 产物，apk md5 `165b41462b4fd5acf098aec77a31ce1d`（8,136,549 B）
**本轮状态**：未打版、未提交、未 push、未动 tag

---

## 1. 缺陷原样（修复前）

### 主证：同一式次的 r1 轮（NAV-1 那对轮次的前一轮）

包 md5 `f9b88a94833dae9a5264bc6024af9ec3`（versionName `0.4.70-offline` / vc74 的**工作树含 Q1–Q5 未提交构建**，不含本次两条逃逸分支，也不是交付包 `6d7339ce…`）。日志在
`docs/superpowers/specs/evidence/2026-10-18-nav1-back-depth/r1-ld/`：

```
10-18 17:08:20.101 D HomeFocus: restore 结束 landed=false attempts=10 key=resume-1388 req=ok
10-18 17:10:38.844 D HomeFocus: restore 结束 landed=false attempts=10 key=resume-1388 req=ok
```

**唯一事件 2 次，两次都跑满 attempts=10**，逐轮明细（同两轮之一）：

```
restore#1  viewFocused=true winFocused=true touch=true req=ok evented=false target=null key=resume-1388
…
restore#10 viewFocused=true winFocused=true touch=true req=ok evented=false target=null key=resume-1388
```

### 旁证：今早 Q1–Q5 设备轮

`docs/superpowers/specs/evidence/2026-10-18-q1-q5-device/`，同一 tag 另 2 次唯一事件（去重后）：

```
06:55:31.810 D HomeFocus: restore 结束 landed=false attempts=10 key=resume-1565  req=IllegalStateException
07:42:00.066 D HomeFocus: restore 结束 landed=false attempts=10 key=latest-1692  req=IllegalStateException
```

**空转的两种形状**：① `target=null`（行号算不出来＝那张卡根本不在当前页窗口里）；② `requestFocus()` 一直抛 `IllegalStateException`（卡组合不出来）。修复前只有 Landed / Yielded / KeyCleared 三条出口，这两种状态都只能一路跑到重试预算 10 次用尽才收。

---

## 2. 改动

判定从 Compose 循环里抽成纯函数对象，便于 JVM 侧逐分支覆盖：

- 新增 `app/src/main/java/com/redtv/tv/feature/home/HomeFocusRestore.kt`
  - `HomeFocusRestore.decide(evented, last, key, target, reqFailed, reqFailStreak)` → 六个出口
  - `HomeFocusRestore.kt:45` **CardGone**：`target == null` → 第一轮即收手
  - `HomeFocusRestore.kt:46` **NeverComposed**：`reqFailed && reqFailStreak >= NEVER_COMPOSED_STREAK`，`NEVER_COMPOSED_STREAK = 2`（`HomeFocusRestore.kt:32`）
  - 抛错要连着两轮才认输：第一轮抛是设计内的——刚 `scrollToItem`，那张卡要下一帧才组合出来
- 接线 `app/src/main/java/com/redtv/tv/feature/home/HomeScreen.kt`
  - `:332` `var reqFailStreak = 0` → `:357` `if (req.isFailure) reqFailStreak += 1 else reqFailStreak = 0`
  - `:362-368` 调 `HomeFocusRestore.decide(...)`
  - `:371/376/381/386/391/396` 六个分支各写各的日志；NeverComposed 那条为 `restore#$attempts 连续$reqFailStreak 轮组合不出来，停止 target=$target`
- 测试 `app/src/test/java/com/redtv/tv/feature/home/HomeFocusRestoreTest.kt`（7 条）

顺序纪律：`Yielded`（用户自己动了焦点要让位）排在两条新逃逸分支之前，所以新分支不会抢掉既有的让位语义——这一条由单测 `用户自己动了焦点时让位优先于新加的逃逸分支` 钉住。

---

## 3. JVM 单测

刚跑的新鲜结果（`--offline --no-build-cache --rerun`，非缓存答复）：

```
tests=7 skipped=0 failures=0 errors=0
```

| # | 用例 | 钉住的分支 |
|---|---|---|
| 1 | `r4 目标卡不在页上，第一轮就收手` | CardGone |
| 2 | `r5 滚到了那一行却连续组合不出来，认输` | NeverComposed |
| 3 | `第一轮抛错不算组合不出来` | streak=1 仍 Retry |
| 4 | `落上仍是唯一成功出口，哪怕算不出行号` | Landed 优先于 CardGone |
| 5 | `用户自己动了焦点时让位优先于新加的逃逸分支` | Yielded 排序 |
| 6 | `键被清空仍然停止` | KeyCleared |
| 7 | `什么都没发生时继续下一轮` | Retry |

## 4. 负向对照（变异，两处各变红才认）

基线备份 `/tmp/hfr.bak`，md5 `89b57667ad5ef25c4e859282ada13988`。

| 变异 | 改法 | 结果 |
|---|---|---|
| MutA | `reqFailed && reqFailStreak >= NEVER_COMPOSED_STREAK` → `false` | `r5 滚到了那一行却连续组合不出来，认输` FAILED（7 tests, 1 failed） |
| MutB | `target == null` → `false` | `r4 目标卡不在页上，第一轮就收手` FAILED（7 tests, 1 failed） |

两处变异各自只打红对应那一条，说明两条新出口都真有牙。改完从备份复原并核 md5 一致，再跑一轮 7/7 绿（见 §3）。

---

## 5. 设备读数（版本×机型×轮次×落地数）

**计数口径更正**：取证脚本每帧一次 `logcat -d`，分段之间缓冲区互相重叠，一条事件会在多个 `log-*.txt` 里以**同一时间戳**重复出现。本轮所有计数一律**按时间戳去重后**统计（早前直接 `grep | wc -l` 会把 2 次事件虚报成 7 次，本文件已按去重结果写）。

### 修复后 · r2-ld 轮（21 帧，同 NAV-1 那轮共用日志）

| 判据 | 唯一事件 | 时间戳 |
|---|---|---|
| `restore#1 目标卡不在页上，停止`（CardGone） | **2** | 19:18:07.947 / 19:21:08.288 |
| `restore 结束 landed=false attempts=1 … req=ok` | **2** | 同上 |
| `attempts` 大于 1 的 restore 结束 | **0** | — |
| `req=fail` | **0** | — |
| `组合不出来`（NeverComposed） | **0** | — |

```
19:18:07.947 D HomeFocus: restore#1 目标卡不在页上，停止 key=resume-1727
19:18:07.947 D HomeFocus: restore 结束 landed=false attempts=1 key=resume-1727 req=ok
```

**落地数：CardGone 逃逸 2/2**（同机型同一路径，修复前那轮是 `attempts=10`，修复后这轮是 `attempts=1` 即停——空转到底 0 次）。

### 验收表（版本×机型×轮次×落地数）

| 判据 | 版本 / 包 md5 | 机型 | 轮次 | 落地数 |
|---|---|---|---|---|
| `target=null` 第一轮即逃逸 | 工作树修复后 `165b4146…` | 雷电 Android 9 | r2-ld | **2/2**（`attempts=1`） |
| 空转到底 | 工作树 Q1–Q5 态 `f9b88a94…` | 雷电 Android 9 | r1-ld | 2/2 跑到 `attempts=10`（缺陷复现，作前对照） |
| 空转到底 | 修复后包 | 雷电 Android 9 | r2-ld | **0** |
| NeverComposed（连续抛错认输） | 修复后包 | 雷电 Android 9 | r2-ld | **0 命中＝设备侧未覆盖** |

### NeverComposed 分支＝设备侧未覆盖

该分支要的是「`target` 算得出、滚也滚了，但 `requestFocus()` 连续抛错」这一状态。r2 轮的 2 次恢复都是 `target=null` 且 `req=ok`，`req=fail` 全轮 0 命中，所以设备上**没有**走进 NeverComposed。本轮不宣称它有设备证据，只认 §3/§4 的 JVM 覆盖 + 变异。
同一 tag 下的另一条线是冷启动抢焦兜底（FOCUS-4 家族，不属于本工单），本轮 3 次唯一事件：`冷启动聚焦续播卡 未落地（30 次；重试次数用尽），改走【确定】兜底`（19:31:38.155 / 19:32:46.394 / 19:34:11.048）。

---

## 6. 本轮门禁（DEF-Q2A 所在工作树）

- 全量 JVM 单测：`592 tests / 0 failures / 0 errors / 0 skipped`（65 个结果文件；其中 HomeFocusRestoreTest 7）
- `lintRelease`：**0 error** / 13 warning（门禁只看 error；warning 数与旧基线 22 不一致，此处如实记录不强行对齐）

## 7. 遗留

- NeverComposed 需要一次「播放中把卡片从首页挤掉 / 或注入 requestFocus 抛错」的定向设备轮才算设备覆盖；本轮未做，记为未覆盖而非已通过。
- r2 轮 2 次恢复最终都 `landed=false`：逃逸只是不再空转，不等于焦点落上。落上与否属 FOCUS 家族，本工单不主张。
