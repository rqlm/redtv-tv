# DEF-QA-ANR-1 根因取证（2026-10-26）

口径：只取证不改码；截图与原始日志按裁定 #481 不入 git，落 `C:/tmp`（文末列路径）。

## 1. 事件清单（来源：`dumpsys dropbox --print` 全量 149 条，导出件 `C:/tmp/anr_dropbox_full_140238.txt`）

| 时间 | 类型 | 归属 | pid | 判据 |
|---|---|---|---|---|
| 2026-10-24 11:25:21 | data_app_anr | com.redtv.tv（v0.4.73） | 11665 | `Input dispatching timed out ... Wait queue length: 1` |
| 2026-10-24 11:29:18 | data_app_anr | com.redtv.tv（v0.4.73） | 11665 | 同上（同一 pid 第二次） |
| 2026-10-26 11:46:01 | data_app_native_crash + SYSTEM_TOMBSTONE | com.redtv.tv v80 (0.4.76-offline) | 3997 | `signal 6 (SIGABRT)`，`Abort message: 'glTexSubImage2D error! GL_OUT_OF_MEMORY (0x505)'` |

三条同属一个机制族：**主线程在 `ThreadedRenderer.nSyncAndDrawFrame → DrawFrameTask::postAndWait()` 等 RenderThread，卡点在 RenderThread 的 GL 调用上**。

## 2. ANR 侧证据（`/data/anr/trace_01`、`trace_03`，`adb root` 后拉取）

- 两次 trace 的 main 线程完全同形：`ThreadedRenderer.nSyncAndDrawFrame` ← `ThreadedRenderer.draw` ← `ViewRootImpl.performTraversals` ← `Choreographer`。主线程没有持任何应用锁、没有忙等，只是同步等渲染完成。
- 两次 trace 的 RenderThread 完全同形：
  - `state=D`（不可中断内核等待），`nice=-10`；
  - `schedstat=( 3861569927 153673718 24506 )`，**11:25:21 与 11:29:18 两次 dump 数值一模一样** ⇒ 这 3 分 57 秒里 RenderThread 一次都没被调度过；
  - `backtrace::Unwind failed for thread ... Thread has not responded to signal in time` ⇒ 连 SIGQUIT 都进不去，AMS 的 trace 里因此只有 system_server，app 栈单独落在 `/data/anr/trace_01|03`。
- 结论：不是应用层死锁（无锁等待），是 **RenderThread 卡在 GL/图形驱动里出不来**，内核态 D 态，驱动不返回。

## 3. 崩溃侧证据（`tombstone_00`，804,206 B）

- 栈：`SkiaOpenGLPipeline::allocateHardwareBitmap` → `GlesErrorCheckWrapper::assertNoErrors` → `abort`。即 RenderThread 在做「软件位图 → GL 纹理上传」时 `glTexSubImage2D` 返回 `GL_OUT_OF_MEMORY (0x505)`。
- 崩溃瞬间主线程仍在 `DrawFrameTask::postAndWait()`，与 ANR 同一等待链。
- 线程清单无 ExoPlayer 线程，有 30 个 `DefaultDispatcher*`、OkHttp 源站线程（`//mtzy2.com/...`）、`WM.task-1..3`、`arch_disk_io_0..3`、`hwuiTask1` ⇒ 后台协程/图片解码/采集调度在跑，图传压力集中在上传路径。

## 4. 环境因素（雷电 25060RK16C / Android 9 / sdk 28）

- 虚拟化 GL 全链：`fastpipe: Connect success`、`HostConnection: HostRPC::connect sucess`、`libGLESv2_adreno.so`、`gles-version 3.1 hostGLVersion:45`。
- `memtrack: Couldn't load memtrack module` ⇒ `dumpsys meminfo` 的 `Graphics:` 恒为 0，**GPU 显存无法直接量**，只能靠行为与 schedstat 推断。
- 同一时段解码为软件路径（`OMX.google.h264.decoder` + `SoftwareRenderer`）。

## 5. 触发与复现轮

- 10-24 ANR 触发序列：11:24:41 `input keyevent 22 22 22 22`（播放器内四连 RIGHT 快进）→ 11:25:11 `Input event injection ... timed out` → 11:25:20 `Application is not responding ... 9013.8ms` → 11:25:42 `ANR in com.redtv.tv`。
- 复现轮 A（`C:/tmp/anr1_r1_home_140637`）：v0.4.76 冷启动首页静置 45s，pid 2978 全程存活，RenderThread 15/15 采样均 `S`，无 FATAL/Abort/GL_OOM/ANR。
- 复现轮 B（`C:/tmp/anr1_r2_player_140822`）：v0.4.76 冷启动 →【确定】续播《弹孔》第1集 → 14:09:05 四连 RIGHT（15:49→16:56 落地，截图 `play_t5.png`）→ 60s 采样。结果：
  - 复现到与 ANR 现场同型的**缓冲风暴**：`PlayerStall` 连续 5 次缓冲、窗口累计 25s，14:09:28 触发换线；
  - 换到 PROGRESSIVE 线后 `ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED`，`候选线路=0 已判死=2`，落错误页（截图 `play_t31.png`，文案与终态日志一致）；
  - **全程无 ANR/FATAL/GL_OOM，进程存活，输入被正常处理**（错误页正常绘制）。

## 6. 结论

1. 三条记录的**直接根因都在 RenderThread 的 GL 路径**：ANR 是驱动侧长时间不返回（D 态、schedstat 冻结、不响应信号），崩溃是驱动侧显存分配失败后 abort。应用层没有死锁、没有主线程忙等、没有应用锁竞争。
2. 该 GL 路径是雷电的虚拟化实现（fastpipe/HostRPC），`memtrack` 缺失导致显存不可量；同一设备上 5 个月的使用里仅 10-24、10-26 两次，且分布在两个不同版本。
3. 应用侧**可能**的加重项（未取得显存读数，只列为假设）：首页轮播 12 页一次性全量组合（`HomeScreen.kt` 非懒 `Row+horizontalScroll`，每页 2 张 `fillMaxSize` AsyncImage）⇒ 最多 24 张全屏纹理同时在场。该项与崩溃路径（`allocateHardwareBitmap`）一致，但与 10-24 的播放器内 ANR 不直接对应（播放器页无图片）。
4. 因此：**不判定为应用代码缺陷**；在雷电上属于环境/驱动侧故障。若在真机上复现，再按应用侧排查。不建议为此改动首页/播放器代码（会触及“功能不变 + UI 不变”硬约束，且现有证据不支持）。

## 7. 未证明点（诚实记录）

- 无 GPU 显存读数（memtrack 缺失），无法证明“纹理耗尽→驱动阻塞”的因果链，只能证明卡点在 GL 路径。
- 10-26 崩溃会话的界面归属未能确认（dropbox 头 `Foreground: No`，tombstone 主线程却在 drawFrame），只能确认其在做纹理上传。
- 两次 ANR 均为 v0.4.73，当前交付包 v0.4.76 的 2 轮复现均未命中；不能据此声称 v0.4.76 已修复，只能声称「在本机 2 轮内未复现」。

## 8. 原始件路径

- `C:/tmp/anr_dropbox_full_140238.txt`（dropbox 全量 149 条）
- `C:/tmp/anr_pull/anr_2026-10-24-11-25-21-005`、`anr_2026-10-24-11-29-18-519`（仅 system_server）
- `C:/tmp/anr_pull/trace_01`、`trace_03`（app 主线程 + RenderThread）
- `C:/tmp/anr_pull/tombstone_00`（native crash 全景）
- `C:/tmp/p1_anr_logcat_112616.txt`（10-24 ANR 当场 logcat）
- `C:/tmp/anr1_r1_home_140637/`（复现轮 A：identity/sample/logcat/shot_end.png）
- `C:/tmp/anr1_r2_player_140822/`（复现轮 B：identity/sample/logcat/play_t5|15|31.png）
