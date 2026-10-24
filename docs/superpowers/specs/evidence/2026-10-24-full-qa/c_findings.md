# FULLQA-C 自动采集 + MOD-1 出厂恒关闭 —— 取证报告

- 轮次：FULLQA-C（#498）
- 时间：2026-10-24 21:02–21:04 CST
- 版本：**v0.4.74-offline / versionCode 78**（HEAD 包）
- 包 md5：`a8ddc836e28d1e0493c3145c61682fa8`，8,185,266 B（本轮 `adb pull` 复认）
- 设备：雷电 `emulator-5554` / serial `00efe0af` / 25060RK16C / Android 9 (sdk 28) / 1920×1080 / boot_id `65698d23-2bbd-4725-ab0d-87a215d5d82b`
- 包装机：firstInstallTime `2026-10-10 18:31:44`，lastUpdateTime `2026-10-24 20:44:21`（升级装，数据保留）
- 原始回显：[c_raw.txt](c_raw.txt)

## 结论一览

| # | 判据 | 结果 |
|---|---|---|
| C1 | 随包模型就位，阈值＝出厂恒关闭值 1.01 | **PASS** |
| C2 | `blockingEnabled` 为 false（1.01 > MAX_SCORE 1.0） | **PASS** |
| C3 | 库内无拦停行，存量条目未被模型误杀 | **PASS** |
| C4 | HEAD 包上的自动采集轮 | **未覆盖**（装包后没有跑到采集窗口） |

## C1 随包模型就位

源码侧（HEAD `app/src/main/assets/filter_model.txt`，md5 `9c2b178b06425d4f10a924eb8eeae58e`）：

```
14:feature_count=1500
15:block_threshold=1.01
```

权重段 1500 行，与 `feature_count` 一致。

设备侧（logcat 覆盖 20:56:44 起）：

```
10-24 20:57:25.336 I/FilterModelSource(24035): 过滤模型就位：特征 1500 条，阈值 1.01
```

这条是 `FilterModelSource.report()` 的 info 分支，只有 `weights` 非空才打——说明设备读到的不是空模型，条数与阈值都和随包文件一致。

## C2 出厂恒关闭

`FilterModel.blockingEnabled` 的判据是 `blockThreshold <= MAX_SCORE (1.0)`；出厂 1.01 落在关闭侧。这与 MOD-1 裁定「出厂恒 1.01 关闭」一致。本项是代码级判据，设备侧由 C3 的库状态反向印证。

## C3 存量未被误杀

导出库快照 `exp20261024.db`（20:50 导出）：

| 口径 | 条数 |
|---|---|
| `deleted=0 AND status=1`（活条目，全部 `status=1`） | **1296** |
| `deleted=0 AND status=0`（拦停分区） | **0** |
| `deleted=1`（墓碑，独立一族） | 468 |
| 待查（设置页「待查 418 部」同值） | **418**，全部 `status=1` |

拦停分区为 0，因此复查页也不会出现「模型拦截」分区（`blockedTotal > 0` 才渲染），设备上与源码一致。存量 1296 条全部可播，没有被 1.01 之前的任何阈值误杀。

## C4 自动采集轮：未覆盖

`dumpsys jobscheduler` 的 `com.redtv.tv` 历史只有两次 `SystemJobService`，都早于本次装包（20:44:21）：

| Job | START | STOP | 时长 |
|---|---|---|---|
| `#u0a51/57` | 08:34:23 | 08:35:33 | 70s |
| `#u0a51/58` | 14:39:22 | 14:42:22 | 180s |

换算基准为设备当前时刻 21:02:53（`Current stats at 2026-10-24-14-39-22 (-6h23m31s960ms)`）。两次都是 `app called jobFinished` 正常结束，没有失败/取消记录。

游标侧同口径：`tb_source_cursor` 57 行，最新 `update_time=1792824142963` 即 **2026-10-24 14:42:22**，正好是 job #58 的 STOP 时刻——14:42 之后没有新的采集写入。

**因此本项未覆盖**：HEAD 包装机后还没有跑过一轮采集，无法在设备上正向验证「新采集条目经过 1.01 闸门后仍全部入库、无拦停」。按 6h 周期推算，下一轮最早要到 20:44 之后的窗口；本轮结束时 `dumpsys jobscheduler` 的 Pending queue 为空，无法预知确切触发时刻。收口动作：下一轮采集跑完后（看 `#u0a51` 新 job 历史或 `tb_source_cursor.update_time` 前进），复查 `deleted=0 AND status=0` 仍为 0，并把新 job 的 START/STOP 与入账条数补进本报告。

## 顺带复核（与 DEF-R-A 相关）

本轮复查窗口算术再次确认（详见 [r_findings.md](r_findings.md)）：

- 待查 418，页面显示 100，隐藏 **318**
- 第 100 新 `create_time=1792460810288`（2026-10-20 09:46:50）
- `maxActiveCreateTime()=1792731039777`（2026-10-23 12:50:39），`create_time > 该值` 的条数 = **0**

即：按「本次复查已完成」会把游标推到 10-23 12:50:39，隐藏的 318 条永远不会再列出，与截断提示「先把该退的退完，点『本次复查已完成』后再进来接着看剩下的」矛盾。**取证后未做任何写操作，未按该按钮。**

## 未覆盖 / 缺口

1. **HEAD 包下的采集轮**（C4）：本轮无数据，理由与收口方式见上。
2. **release 包不可 `run-as`**：无法直接读 shared_prefs 里的复查游标；本轮游标值由库算术反推，若要直接读取需另走备份导出通道（本轮未做，避免无关写操作）。
3. **采集分段续跑（600s 上限）**：两次历史 job 都在 70s/180s 内自然结束，未撞到段上限，因此「分段续跑 + 游标接续」在本轮没有设备证据。
