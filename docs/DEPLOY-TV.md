# TV 端部署与回滚手册（DEPLOY-TV）

> 汇编件，不是新方法：素材来自 `RELEASES.md` 各版设备段、`docs/superpowers/specs/evidence/` 各轮
> 取证产物、`archive/watermark-20261011/` 的备份/门禁实录，以及代码里已有的闸门语义
> （`core/data/LibraryBackup.kt`、`LibraryBackupGate.kt`、`AppMigrations.kt`、`AppDatabase.kt`）。
> 每条读数后面都标了出处；没出处的写法一律标「待证」，不许当规程念。

## 0. 设备口径（先认清你在动哪台机器）

| 项 | 唯一允许的值 | 说明 |
|---|---|---|
| 序列号 | `emulator-5554` | 雷电 9 实例，全程显式 `-s emulator-5554` |
| 机型 / 系统 | `25060RK16C` / Android 9（`ro.build.version.sdk=28`） | 每次取证起手重认并落 `identity.txt`（含 `boot_id`） |
| adb | `D:\LDPlayer9\adb.exe`（与模拟器同套）或 SDK `platform-tools\adb.exe` | 两套 adb 版本不同时互相会踢设备，同一轮内只用一套 |
| 禁区 | `127.0.0.1:5555` | 外来 `com.jiandian` 实例，任何情况下不碰 |
| 真机 | **0 台** | 所有设备读数只代表雷电 x86_64 + ARM 转换；换机型需重跑（见 §5） |

## 1. 装机前置（顺序不可调）

1. **备份先行**：没有验证过的备份，绝不卸载或 `pm clear` 一台有数据的设备。
   通道只有 app 内「设置 → 片库备份 → 导出」（`/sdcard/...` 落件后 `adb pull`）；
   release 包非 debuggable，`run-as` 与直接取 `/data/data` 都不可用。
   导出件当场自验：SQLite 头 → `PRAGMA integrity_check` → `identity_hash` 与本机库一致
   （`LibraryBackup.kt:138-144`），不合格会被改名 `.rejected` 留痕。
2. **认清设备上现装是哪一版**：
   `dumpsys package com.redtv.tv` 读 `versionCode` / `versionName` / `lastUpdateTime`。
   `lastUpdateTime` 早于本次构建时间 ⇒ 即将测的是旧包，必须先重装。
3. **记录将装文件的字节与摘要**：`Get-Item release\redtv-tv-v<版本>.apk` 的 Length + `Get-FileHash -Algorithm MD5`，
   写进本轮 `summary`，作为"设备上跑的确实是这一份"的锚点（字节相同才算，不看文件名）。

## 2. 装机与首启验证

```powershell
$adb = "D:\LDPlayer9\adb.exe"
& $adb -s emulator-5554 install -r release\redtv-tv-v0.4.79-offline.apk   # 原地更新，保留片库
& $adb -s emulator-5554 shell am force-stop com.redtv.tv
& $adb -s emulator-5554 logcat -c
& $adb -s emulator-5554 shell monkey -p com.redtv.tv -c android.intent.category.LAUNCHER 1
Start-Sleep -Seconds 26                                                    # 覆盖首帧门闩 15s + 余量
& $adb -s emulator-5554 shell dumpsys package com.redtv.tv | Select-String lastUpdateTime
```

首启读这几个锚点（都是 release 包里剩下的 W/E 级或 `PerfLog` 通道，v/d/i 已被 R8 剥掉）：

| 读数 | 出处 tag / 前缀 | 合格口径 |
|---|---|---|
| 冷启动首帧 | `ActivityManager: Displayed com.redtv.tv/.MainActivity` | 稳态 338–579 ms 量级（11-06 三轮实测 387/451/876 ms，876 是装机后首启含 dex 优化） |
| 各阶段耗时 | `I/ServiceLocator: <阶段> 完成，耗时 N ms` | 升级装机：数据初始化 476–721 ms（11-06 实测 561 ms）；**新装首启：9,810 ms**（11-02 08:49 实录） |
| 首帧是否早于迁移收尾 | `W/HomeViewModel: 首帧门禁超时放行（>15000ms）` | 期望 **0 行**；出现即说明门闩又短于实测耗时（P1-1 的回归信号） |
| 迁移是否卡死 | `W/HomeViewModel: 迁移链在补拉封顶（30000ms）内仍未收尾` | 期望 0 行；出现即迁移链没走到 `finish()`，需查 `CatalogMigrations` |
| 无 ANR / 无崩溃 | `ANR in com.redtv.tv`、`E/AndroidRuntime`、`F/` | 全 0 |

## 3. `identity_hash` 不匹配的处置（最常见的"备份还在但用不了"）

现象：设置页备份列表里能看到那份导出件、条数也显示（例如"里面有 872 部"），但恢复按钮不可点。
判读与处置：

1. 这是 `LibraryBackupGate` 五道闸里的 `SCHEMA_MISMATCH`（`LibraryBackupGate.kt:33-54`）在覆盖**之前**
   主动拒收。顺序：`NO_FILE → NOT_READABLE → NOT_SQLITE → CORRUPT → SCHEMA_MISMATCH → OK`。
2. 根因几乎只有一种：**换 schema（Room 版本升级）之前导出的备份**，指纹与新库对不上
   （`AppMigrations.kt:9-14` 刻意不开 `fallbackToDestructiveMigration`，因为设备端那份库是唯一副本）。
3. 处置：不要试图绕过闸门。用当前版本重新导出一次作为新基线；旧导出件留档不删（历史内容唯一凭证）。
   任何"改 `identity_hash` 硬塞"的做法等同于把不可逆覆盖变成赌博。
4. 列表阶段只比 `identity_hash` 不做 `integrity_check`（`LibraryBackup.kt:208-214`，逐条开库代价）；
   真正的 `integrity_check` 在恢复/盖库前按**盘上当前的字节**再跑一遍（`LibraryBackup.kt:359-365`），
   所以"暂存时通过、盖库时被拒"是合法结果，不是 bug。

## 4. 回滚

1. 先查目标包的提交与地图：`RELEASES.md` 顶部「APK ↔ 提交 对照表」（30 份归档件逐份对应 bump 提交与
   tag；v0.4.74 无件无 tag，v0.4.62 的 bump 未命中——这两份不可归因，回滚请绕开）。
2. 回滚 = `install -r` 旧包（同签名允许降级安装时）或卸载后装旧包 + 恢复备份。
   卸载会带走 `/data/data` 里的库与续播进度，**前提是 §1 的备份已验证**。
3. 装回后必须重跑 §2 的五个锚点，并按 §5 的表头记一轮。
4. 崩溃还原用仓库里的地图，不依赖本机磁盘：
   `git cat-file blob HEAD:release/mapping/mapping-<版本>-<code>-<指纹>.txt.gz` → gunzip → SDK 的
   `cmdline-tools\latest\bin\retrace.bat`（11-06 已实跑闭环，`.test/retrace_from_repo_1106.ps1`）。
   注意 `.gz` 必须在 `.gitattributes` 里声明 `binary`，否则入库即损坏（P1-11 实测：blob 少 43 字节、CRC 不匹配）。

## 5. 验收记录模板（行为类改动每轮一份，独立不许并笔）

```
版本 × 机型 × 轮次 × 落地数
  versionName/versionCode：
  机型/系统/boot_id：
  轮次：r<n>（同日多轮按 r1..rN 独立编号，一轮一个目录）
  落地数：<按读数锚点逐条填，例：超时放行 0 行 / ANR 0 / 崩溃 0 / Displayed 451ms>
  产物：summary_r<n>.txt、logcat_r<n>.txt、am_r<n>.txt、screen_r<n>_<HHmmss>.png、identity.txt
```

- 截图必须设备端 `screencap -p /sdcard/x.png` 落盘再 `adb pull`：PowerShell 的 `>` 会按控制台码页
  重编码，PNG 与中文片名都会毁掉。
- 「一次成功不算修好」：行为类改动至少三轮，且每轮独立 logcat + 带时间戳截图。
- 焦点类读数注意：本应用 Compose 组件不把 focused/selected 暴露给 uiautomator，
  判读只能靠截图金色焦点环 + 逐帧 md5 比对；进设置页后需等 ≥8 秒让抢焦退避协程 settle。

## 6. 明确不在本手册能力范围内的事

- 真机（含最低配机型）验证：0 台，任何"低端机能跑"的结论都还没有设备证据。
- 全量门禁与交付判定：两道门禁（`:app:testDebugUnitTest --rerun-tasks` + `:app:lintRelease`）
  必须在出正式包前人工跑；`pre-commit` 只挂秒级守卫，不替代它。
- MOD-1 内容闭环（裁决 → 双路清退 → 重训 → 回测四门槛）：只由内容改动触发，与部署动作无关。
