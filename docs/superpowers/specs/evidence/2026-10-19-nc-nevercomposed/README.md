# NC 轮：焦点恢复循环 NeverComposed 逃逸分支的设备侧负向对照（2026-10-19，雷电，变体包）

**问题**：DEF-Q2A 给焦点恢复循环补了五个逃逸出口（`RestoreOutcome`），其中 `NeverComposed`（连续两轮 `requestFocus` 抛错＝目标行这一帧组合不出来）在生产路径上从未显形过——r5-ld 那轮 16/17 落地覆盖的是 `Landed`/`Yielded`/`KeyCleared`/`CardGone`，`NeverComposed` 只有 JVM 单测（`HomeFocusRestoreTest.kt:29`）在验纯函数，设备侧的接线是空白。

**仪器**：`emulator-5554` ＝ `192.168.1.52:5555`（同一台雷电的两个 transport，`ro.serialno=00efe0af`，boot_id `03d4bd70-bf7c-493a-9df5-90079952867a`，Android 9，model 25060RK16C）
**取证路径口径**：本文 `.test/qa-nc1/…` 按**仓库根**相对，指仓库内 `redtv-tv/.test/qa-nc1/`（不入库）。

## 一、注入点怎么定的（先查存档，不自己猜）

`NeverComposed` 需要的形状是「`target` 非空 + 连续两轮 `reqFocus` 抛错」。存档 `.test/qa-20261016-bug2/impl1/negative-control.txt` §二 的 **M2 格**已经用设备实测打出过这个形状：

> `restore#1..#10 viewFocused=true winFocused=true touch=false req=IllegalStateException evented=false target=30 key=grid-1428` ⇒ `restore 结束 landed=false attempts=10`

M2 = **同时摘掉两条载体**：视口跨导航保位（`HomeScreen.kt:184` `rememberSaveable(saver = LazyListState.Saver)` → `remember`）+ 每轮先滚（`:353` `if (target != null) homeListState.scrollToItem(target)` 摘掉）。那时（2026-10-17）逃逸分支还没写，所以空转跑满十轮；HEAD 已有 `NEVER_COMPOSED_STREAK = 2`，照搬这个配方应当在**第 2 拍**就收手。

我最初猜的配方是「摘保位 + 把前两轮的 `FOCUS_LAND_CHECK_MS`/`FOCUS_RETRY_MS` 清零」，属于时序依赖的自创假设，查到存档后作废——直接用已被设备实证过的 M2。

## 二、结果（版本×机型×轮次×显形数）

| 轮 | 包 | md5 | 有效深层轮 | 显形/落地 |
|---|---|---|---|---|
| r1 变体 V1 | v0.4.71 + 两处变异（vc 仍 75） | `8915a7b8fe6a0ce25c1b9d63facabf8a` | grid-* 3 / 作废 0 | **NeverComposed 显形 3/3**，落地 0 |
| r2 复绿 | v0.4.71 交付态（源码已 `git checkout` 还原，复原重建 md5 逐字节等于交付包） | `4d98c92cc5c013083190d1398437c8a5` | grid-* 2 / 作废 0 | **落地 2/2**（`attempts=1 req=ok`），误显形 0 |

变体轮每轮三行（`.test/qa-nc1/r1/r{1,2,3}-homefocus.txt`，pid 分别为 2844/3092/3332）：

```
restore#1 viewFocused=true winFocused=true touch=false req=IllegalStateException evented=false target=30 key=grid-1422
restore#2 连续2 轮组合不出来，停止 target=30
restore 结束 landed=false attempts=2 key=grid-1422 req=IllegalStateException
```

R2/R3 同形，只是 `target=28 key=grid-1432`。两轮 FATAL 计数均为 0（含 `-b crash`）。

⇒ **判据成立**：摘掉两条载体 ⇒ 恰好第 2 拍从 `NeverComposed` 出口收手（不再空转十拍）；装回交付态 ⇒ 同一套按键 `attempts=1` 落地且该出口零误触发。`NeverComposed` 的设备侧覆盖缺口关闭，同时反向确认 T9 那句结论（两条载体是这条要求的全部通路）。

## 三、三条要写清的缺口

1. **第一次运行是被守卫拦下的，不是变体效果**。脚本起手 `sleep 12` 后断言冷启动成功行，那台机这次到 `14:50:14`（起 app 后约 17s）才出该行，检查点读空 ⇒ 脚本按 `exit 1` 停机，没有把"没日志"当成红。改成条件轮询（≤45s 等成功行、≤20s 等收工行）后重跑 3 轮全绿。**代价**：重跑覆写了同一个 `nc-v1-deep.txt`，首跑那两行作废记录只留在会话里，不在盘上。
2. **成对截图同 md5 的地方有三处**：变体轮 `r{1,2,3}-c-backhome.png` 全为 `12cd6e0e…`（变体下每轮回首页都停在页顶，画面本就应一致，所以这三张不能当三次独立视觉证据；独立证据是三个按 pid 分开的 `r*-homefocus.txt`）；`r2-a`＝`r3-a`（`a574…`，两轮聚焦同一张卡 `grid-1432`，帧身份对得上）。复绿轮 6 张截图 md5 全互不相同。
3. **`进详情后 焦点节点=text=""`** 不作为进详情的判据（详情页焦点节点没有 text 属性）。页面身份由 `r*-b-detail.png` 与收工行的 `key=grid-*` 前缀共同承担——没有真正进详情就不会有恢复循环，也就不会有收工行。

## 四、复原核对

- `git checkout -- app/src/main/java/com/redtv/tv/feature/home/HomeScreen.kt` 后：`git status --porcelain -- app/src` 空；`grep -rn "NEGATIVE-CONTROL" app/src/main/java/` 命中 0 处；`:184`/`:353` 两行逐字回到 HEAD 态（已打印核对）。
- 复原重建 `bash ./gradlew --offline :app:assembleRelease` md5 = `4d98c92cc5c013083190d1398437c8a5`，与 `release/redtv-tv-v0.4.71-offline.apk` 逐字节相同。
- 变体包**未进 `release/` 归档**：它只存在于 `app/build/outputs/apk/release/app-release.apk`，复原构建已把该文件覆写为交付态（上面那条 md5 等式即证据）。设备上现存唯一包是交付包（轮次收工时 `pm path` + `md5sum` 复核为 `4d98c92c`）。
- 装机全程 `adb install -r`，无卸载、无 `pm clear`，片库数据未动。
