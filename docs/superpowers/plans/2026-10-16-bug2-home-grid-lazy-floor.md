# BUG-2 首页网格 Dalvik 底座 实施计划

> **取证路径口径（2026-10-19 校正）**：本文 `../.test/…` 指**工作区根** `ae672c2c/.test/`（本仓库上一级，不入库），`.test/…` 指仓库内 `redtv-tv/.test/`；本计划执行时（2026-10-16）的现场产物落在前者。命令块里的绝对路径按当时字面保留，未改写；文中"要创建"的脚本、预写的落盘文件名若按规划名找不到，不代表当时没跑：实际执行的证据件落在 `../.test/qa-20261016-bug2-t7/`（512 个文件），`impl1/SUMMARY.txt` 第 6 行注明"证据件全部在该目录"，命名按轮次段号走——R3 底座轨迹实为 `t7R4-I-trail.txt`，不是 `impl1/bug2_impl1_trail.txt`。`impl1/walk.sh` 盘上不存在，且 2026-10-19 的清理清单里没有它的记录，所以不是清理删的。

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 把首页在 192MB Dalvik 上限上的常驻底座从 **55.5MB 压到 ≤12MB**——整页从「一个非懒 `Column + verticalScroll`、876 张卡全组合」改为「一个 `LazyColumn`、只组合视口内项」，并把返回首页的焦点恢复改成**先滚后聚焦**。

**Architecture:** 新增纯函数 `HomeGrid`（页头项数 / 行数 / 行下标 / 焦点键→下标映射，可 JVM 离线回放）；`HomeScreen` 里 `else -> Column(verticalScroll)` 换成 `LazyColumn(state = homeListState)`，页头五个区块各占一个 `item`，网格按「每 4 张一行」切成 `items(count = rowCount)`；因 Lazy 会卸载滚出视口的项，把三件必须跨滚动保留的状态提升到 `HomeScreen` 层（轮播 `PagerState` + 轮播焦点态 + 两条横向行的 `ScrollState`）；焦点恢复循环由「10 次盲重试 requestFocus」改为「每轮先 `scrollToItem(目标行)` → 要 view 层焦点 → 请求 → 只认那张卡报来的焦点事件」。

**Tech Stack:** Kotlin 1.9.22、Jetpack Compose BOM 2024.02.00（**foundation 1.6.1**：没有 `rememberLazyListState`，必须用 `LazyListState(第一个下标, 偏移)` + `rememberSaveable(saver = LazyListState.Saver)`）、androidx.compose.foundation.lazy.LazyColumn、JUnit **4**（`org.junit.Test` + `org.junit.Assert`）、Gradle 8.7 + JDK17（钉死，升级提示一律不接受）。

**Spec:** `docs/superpowers/specs/2026-10-16-bug2-home-grid-lazy-floor-design.md`（commit `26ebc00`，用户已过审查门）。本计划相对 spec 有四处**就地更正**（spec 的 §4/§6 落点与 API 有出入，实现以本计划为准，见文末「与 spec 的四处偏差」）：断网提示条也是一个 item、`contentPadding` 只给底部 40dp、`ContinueWatchRow` 在 `HomeScreen.kt` 而不是 `Components.kt`、`snapToPage` 在 foundation 1.6.1 不存在（改用 suspend `scrollToPage`）。

---

## Global Constraints

逐条来自 spec 的七项裁定、AGENTS.md 与既定纪律，每个 Task 都隐含包含：

1. **R1**：整页**一个 `LazyColumn`**，4 列网格按「每 4 张一行」切成 item；**不是 `LazyVerticalGrid`**（用户 2026-10-16 裁定）。
2. **R2**：焦点恢复改**先滚后聚焦**；成功判据**只认「那张卡真的报来焦点事件」**，`requestFocus` 不抛异常不算成功（memory #17：Android 9 老设备静默失效）。
3. **R3**：底座验收线 **≤12MB**（14 批 × 45 拍 DPAD_DOWN 到底后的 `dumpsys meminfo` Dalvik Heap Alloc）。
4. **R4**：两处观感偏差已获批——①「回到顶部」出现时机改用 item 下标判据 ②批次「顿一下」的节奏消失改连续滚。**除此之外 UI 逐像素不变**（优化指令硬约束：功能不变 + UI 不变）。
5. **R5**：Lazy 卸载会复位组件内部 `remember`，**必须提升三件状态**到 `HomeScreen`：轮播页码 + 轮播焦点态 + 横向行的横向滚动位置。
6. **R6**：设备验收**两台各一轮**——雷电（Android 9 / API 28）+ `redtv_atv` 模拟器（Android 14），汇报「版本×机型×轮次×落地数」。
7. **R7**：**打版由用户当场放行**；本计划不 bump `versionName/versionCode`、不 `push`、不打 tag。提交一律 `git -c user.name=redtv-dev -c user.email=dev@redtv.local`，且在 `redtv-tv/` 内执行（外层目录不是仓库）。
8. **改动只落 3 个文件**：`HomeScreen.kt`、`HomeGrid.kt`（新增）、`Components.kt`。不动 `VideoCard` 外观、不动详情页选集网格、不动设置页长列表、不动 `SpiderWriteGate`/采集链/片库数据。
9. **明确不做**：不加 `android:largeHeap`；不做 Coil `maxSizePercent`/内存缓存封顶（判别实验证只值 19.8%）；不治「每次详情/播放往返净留 2.4–3.2MB」（工单 #318 另案）。
10. **红线**：非红色主题一律不收，内容裁决权在用户——本工单不碰片库与过滤。release keystore 口令/文件内容绝不进上下文（`assembleRelease` 由 gradle 自己读 `~/.gradle/redtv-signing.properties`，我不打开）。
11. **设备**：没有验证过的备份绝不卸载或 `pm clear`；`127.0.0.1:5555` 是外来 `com.jiandian` 实例，禁止触碰；装新包只用 `adb install -r`（覆盖升级不重拷 asset）。
12. **护片库**：禁跑 `connectedAndroidTest`。**composable 接线本仓库没有 JVM 测试基建**（无 `ui-test-junit4`），所以 T2/T3/T4/T5 的测试口径 = 编译通过 + 全量 JVM 单测保持绿 + 设备轮断言（含负向对照）；纯函数部分（T1）严格 TDD 红-绿。这是获用户批准的 TDD 例外，须显式记录。
13. **门禁**：构建一律 `bash ./gradlew --offline <task>`；`lintRelease` 只看 error，**22 warning 是基线，不去清**。
14. **取证纪律**（memory：测试必须保留运行日志）：一台设备一轮、独立 logcat（`logcat -c` 起手 + 分段 `logcat -d` 落盘）、带时间戳截图、汇总行落盘、起手当场拍 serial + boot_id；0 B 截图要扫。
15. **并行会话纪律**：每个提交步骤前 `git log --oneline -1` 确认上一条是我的 commit；不是就停下来报告，不改写历史。
16. **汇报一律中文**。

---

## 文件结构（先定边界，再拆任务）

**新建**

| 文件 | 职责 | 归属 Task |
|---|---|---|
| `app/src/main/java/com/redtv/tv/feature/home/HomeGrid.kt` | 首页网格的纯定位逻辑：页头项数、行数、行↔item 下标、焦点键→下标、按行切片。零 Compose 依赖，JVM 可直接测 | T1 |
| `app/src/test/java/com/redtv/tv/feature/home/HomeGridTest.kt` | 上述纯函数的 JUnit4 单测（含末行不满、空片库、重复 id、越界、页头键） | T1 |

**修改**

| 文件 | 改什么 | 归属 Task |
|---|---|---|
| `app/src/main/java/com/redtv/tv/ui/components/Components.kt` | `SectionRow` 加可选 `hScrollState: ScrollState? = null`（默认 null＝行为与现状逐字节一致，设置页调用点不受影响） | T2 |
| `app/src/main/java/com/redtv/tv/feature/home/HomeScreen.kt` | ①`ContinueWatchRow` 加同样的可选 `hScrollState` ②`FeaturedBanner` 状态提升 ③整页换 `LazyColumn` + 拆 `GRID_PAGE_SIZE`/`gridShown`/触底续批 + `showBackToTop` 判据 + 滚动位保存 ④恢复焦点改先滚后聚焦 ⑤`AllVideosGrid` 换成单行渲染的 `VideoGridRow` | T2–T5 |

**不动**：`VideoCard`（`Components.kt:46-109`）、`HomeViewModel`、`HomeContract`、`SettingsScreen.kt`、详情页、播放器、采集链。

**item 布局与下标映射**（`headerItemCount` 的实现依据；比 spec §4 多了断网提示条一项）

```
LazyColumn(contentPadding = 底部 40dp，横向 24dp 由各 item 自带——见「与 spec 的四处偏差」②)
  0/—  NoticeBanner 断网提示      ← 仅 !state.isOnline 时发射
  —    app 标题 Text              ← 恒在
  —    FeaturedBanner 轮播        ← 恒在（item 无条件发射；videos 为空只是内容画不出东西，槽位仍占住）
  —    ContinueWatchRow           ← 仅 state.continueWatch 非空时发射
  —    SectionRow 最新入库        ← 恒在（同上：item 无条件发射，latest 为空时槽位仍占住）
  —    「全部影视 (N部)」标题     ← 仅 state.allVideos 非空时发射
  +k   网格第 k 行（≤4 张 VideoCard）
```

恒在 3 项 + 可选 3 项 ⇒ `headerItemCount = 3 + offline + cw + grid`。

> **「恒在」是靠 T4 无条件发射 `item(key = "banner")` / `item(key = "latest")` 保证的，不是靠组件自己会渲染空壳。**
> `FeaturedBanner`（`HomeScreen.kt:509`）和 `SectionRow`（`Components.kt:160`）在数据为空时确实一个像素也不画，
> 但 item 槽位仍然存在、下标仍然占住——这才是 `headerItemCount` 不用 `hasBanner`/`hasLatest` 两个形参的原因。
> 后果：谁要是把这两个 item 包进 `if (…isNotEmpty())`（轮播目标被整批清退时 `state.featured` 会为空，本项目有清退史），
> 整个行下标映射偏移一格，返回首页会滚到相邻行。T4 写这两个 item 时不许加条件，T6 自查逐字 grep。

---

## Task 1：`HomeGrid` 纯函数 + JVM 单测（严格 TDD）

**Files:**
- Create: `app/src/main/java/com/redtv/tv/feature/home/HomeGrid.kt`
- Test: `app/src/test/java/com/redtv/tv/feature/home/HomeGridTest.kt`

**Interfaces:**
- Consumes: `com.redtv.tv.core.data.VideoBriefDto`（`data class VideoBriefDto(val id: Long = 0, val title: String = "", val year: String? = null, val category: String? = null, val coverUrl: String? = null, val episodeCount: Int = 0)` — 全字段有默认值，测试可直接构造）
- Produces（T4/T5 逐字引用这些签名）:
  - `internal object HomeGrid`
  - `const val HomeGrid.COLUMNS: Int = 4`
  - `fun headerItemCount(hasOfflineNotice: Boolean, hasContinueWatch: Boolean, hasGrid: Boolean): Int`
  - `fun gridRowCount(total: Int, columns: Int = COLUMNS): Int`
  - `fun rowItemIndex(headerCount: Int, rowIndex: Int): Int`
  - `fun rowSlice(videos: List<VideoBriefDto>, rowIndex: Int, columns: Int = COLUMNS): List<VideoBriefDto>`
  - `fun focusKeyToRowItem(key: String?, videos: List<VideoBriefDto>, headerCount: Int, columns: Int = COLUMNS): Int?`
  - 焦点键前缀常量 `GRID_PREFIX = "grid-"`（`"resume-"`/`"latest-"`/`"banner"`/`"settings"` 一律映射为 `null`＝页头项，不必滚）

- [ ] **Step 1：写失败测试**

创建 `app/src/test/java/com/redtv/tv/feature/home/HomeGridTest.kt`（JUnit **4**，反引号测试名里**不许有 ASCII 句点**——JVM 方法名非法字符）：

```kotlin
package com.redtv.tv.feature.home

import com.redtv.tv.core.data.VideoBriefDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeGridTest {

    private fun videos(count: Int, idBase: Long = 1000L) =
        (0 until count).map { VideoBriefDto(id = idBase + it, title = "片$it") }

    @Test
    fun `只有恒在三项时页头是3`() {
        assertEquals(3, HomeGrid.headerItemCount(hasOfflineNotice = false, hasContinueWatch = false, hasGrid = false))
    }

    @Test
    fun `断网加续播加网格时页头是6`() {
        assertEquals(6, HomeGrid.headerItemCount(hasOfflineNotice = true, hasContinueWatch = true, hasGrid = true))
    }

    @Test
    fun `空片库不占网格标题那一项`() {
        assertEquals(5, HomeGrid.headerItemCount(hasOfflineNotice = true, hasContinueWatch = true, hasGrid = false))
    }

    @Test
    fun `行数向上取整`() {
        assertEquals(0, HomeGrid.gridRowCount(0))
        assertEquals(1, HomeGrid.gridRowCount(1))
        assertEquals(1, HomeGrid.gridRowCount(4))
        assertEquals(2, HomeGrid.gridRowCount(5))
        assertEquals(219, HomeGrid.gridRowCount(876))
    }

    @Test
    fun `行下标从页头之后起算`() {
        assertEquals(6, HomeGrid.rowItemIndex(headerCount = 6, rowIndex = 0))
        assertEquals(7, HomeGrid.rowItemIndex(headerCount = 6, rowIndex = 1))
    }

    @Test
    fun `按行切片每行四张`() {
        val all = videos(9)
        assertEquals(listOf(1000L, 1001L, 1002L, 1003L), HomeGrid.rowSlice(all, 0).map { it.id })
        assertEquals(listOf(1004L, 1005L, 1006L, 1007L), HomeGrid.rowSlice(all, 1).map { it.id })
    }

    @Test
    fun `末行不满四张就几张`() {
        val all = videos(9)
        assertEquals(listOf(1008L), HomeGrid.rowSlice(all, 2).map { it.id })
    }

    @Test
    fun `行起点越界返回空`() {
        assertTrue(HomeGrid.rowSlice(videos(9), 3).isEmpty())
    }

    @Test
    fun `网格键按列表位次映射到所在行`() {
        val all = videos(9)
        // 第 0 张在第一行
        assertEquals(6, HomeGrid.focusKeyToRowItem("grid-1000", all, headerCount = 6))
        // 第 3 张仍在第一行
        assertEquals(6, HomeGrid.focusKeyToRowItem("grid-1003", all, headerCount = 6))
        // 第 4 张起进第二行
        assertEquals(7, HomeGrid.focusKeyToRowItem("grid-1004", all, headerCount = 6))
        // 第 8 张在第三行
        assertEquals(8, HomeGrid.focusKeyToRowItem("grid-1008", all, headerCount = 6))
    }

    @Test
    fun `页头项的键不必滚返回空`() {
        val all = videos(9)
        assertNull(HomeGrid.focusKeyToRowItem("resume-1004", all, headerCount = 6))
        assertNull(HomeGrid.focusKeyToRowItem("latest-1004", all, headerCount = 6))
        assertNull(HomeGrid.focusKeyToRowItem("banner", all, headerCount = 6))
        assertNull(HomeGrid.focusKeyToRowItem("settings", all, headerCount = 6))
    }

    @Test
    fun `空键与非数字键返回空`() {
        val all = videos(9)
        assertNull(HomeGrid.focusKeyToRowItem(null, all, headerCount = 6))
        assertNull(HomeGrid.focusKeyToRowItem("grid-abc", all, headerCount = 6))
        assertNull(HomeGrid.focusKeyToRowItem("grid-", all, headerCount = 6))
    }

    @Test
    fun `片库里查不到的id返回空`() {
        assertNull(HomeGrid.focusKeyToRowItem("grid-77777", videos(9), headerCount = 6))
    }

    @Test
    fun `重复id取第一个命中`() {
        val dup = listOf(
            VideoBriefDto(id = 5L, title = "第一部"),
            VideoBriefDto(id = 9L, title = "夹在中间"),
            VideoBriefDto(id = 5L, title = "第二部同名id")
        )
        // id=5 第一次出现在下标 0 → 第一行
        assertEquals(6, HomeGrid.focusKeyToRowItem("grid-5", dup, headerCount = 6))
    }

    @Test
    fun `每一张卡的键都能被自己的行号找回`() {
        val all = videos(37)
        all.forEachIndexed { index, video ->
            val item = HomeGrid.focusKeyToRowItem("grid-${video.id}", all, headerCount = 6)
            assertEquals(HomeGrid.rowItemIndex(6, index / HomeGrid.COLUMNS), item)
            // 找回的那一行确实包含这张卡
            assertTrue(HomeGrid.rowSlice(all, index / HomeGrid.COLUMNS).any { it.id == video.id })
        }
    }
}
```

- [ ] **Step 2：跑到失败，确认失败原因是「没有这个类」**

```bash
cd "C:/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/redtv-tv"
bash ./gradlew --offline :app:testDebugUnitTest --tests "*HomeGridTest*"
```
预期：`unresolved reference: HomeGrid`（Kotlin 编译失败）。若报的是别的错，先修错再重跑，**不许跳过红**。

- [ ] **Step 3：写最小实现**

创建 `app/src/main/java/com/redtv/tv/feature/home/HomeGrid.kt`：

```kotlin
package com.redtv.tv.feature.home

import com.redtv.tv.core.data.VideoBriefDto

/**
 * 首页网格的「行 ↔ LazyColumn item 下标」定位逻辑。
 *
 * 做成纯函数是为了让"深层卡返回后该滚到第几项"这条判据能在 JVM 里离线回放：
 * HomeScreen 要 Compose 运行环境，而首页焦点是这个项目反复出问题的地方（v0.4.63/65/67 三轮），
 * 不先离线钉住映射就烧设备轮，等于拿真机试错。
 */
internal object HomeGrid {

    /** 栅格列数：与改造前的手动 4 列布局逐像素一致 */
    const val COLUMNS = 4

    /** 只有带这个前缀的焦点键才落在网格行上；其余（resume-/latest-/banner/settings）都在页头 */
    const val GRID_PREFIX = "grid-"

    /**
     * 网格行之前占多少个 item。
     *
     * 恒在三项：app 标题、顶部轮播、最新入库。轮播与最新入库这两项由调用方**无条件发射 item**——
     * 数据为空时内容画不出东西，但槽位还占着，下标才不随数据态漂移（调用方一旦给这两个 item 加 if，
     * 下面所有行下标整体偏移一格）。可选三项：断网提示条、继续观看、"全部影视 (N部)"标题，
     * 后两者为空时整块不发射，所以必须按当期数据现算。
     */
    fun headerItemCount(hasOfflineNotice: Boolean, hasContinueWatch: Boolean, hasGrid: Boolean): Int =
        3 + (if (hasOfflineNotice) 1 else 0) +
            (if (hasContinueWatch) 1 else 0) +
            (if (hasGrid) 1 else 0)

    /** 总行数 = 卡片数向上取整；空片库 0 行（此时标题与行都不发射） */
    fun gridRowCount(total: Int, columns: Int = COLUMNS): Int =
        if (total <= 0) 0 else (total + columns - 1) / columns

    fun rowItemIndex(headerCount: Int, rowIndex: Int): Int = headerCount + rowIndex

    /** 第 rowIndex 行的卡片；末行可以不满 COLUMNS 张，起点越界返回空表 */
    fun rowSlice(videos: List<VideoBriefDto>, rowIndex: Int, columns: Int = COLUMNS): List<VideoBriefDto> =
        videos.drop(rowIndex * columns).take(columns)

    /**
     * 焦点键 → 该卡所在行的 item 下标；返回 null 表示「不必滚」（页头项、键已失效、或静默刷新后位次变了）。
     *
     * 同 id 重复时取第一个命中——当前 `allVideos` 的 SQL 不保证 id 唯一，这里钉住取值口径，
     * 免得滚到后一张重复行、焦点却落在前一张上。
     */
    fun focusKeyToRowItem(
        key: String?,
        videos: List<VideoBriefDto>,
        headerCount: Int,
        columns: Int = COLUMNS
    ): Int? {
        if (key == null || !key.startsWith(GRID_PREFIX)) return null
        val id = key.removePrefix(GRID_PREFIX).toLongOrNull() ?: return null
        val index = videos.indexOfFirst { it.id == id }
        if (index < 0) return null
        return rowItemIndex(headerCount, index / columns)
    }
}
```

- [ ] **Step 4：跑到全绿**

```bash
bash ./gradlew --offline :app:testDebugUnitTest --tests "*HomeGridTest*"
```
预期：14 个测试 `BUILD SUCCESSFUL`，无 warning 新增。

- [ ] **Step 5：变异守卫——证明这套断言有牙**

逐条**单独**改 `HomeGrid.kt`，每次改完跑 Step 4 的命令，必须**变红**，然后 `git checkout` 复原（一次只改一处，避免多个变异互相掩盖）：

| 变异 | 期望变红的测试 |
|---|---|
| `rowItemIndex` 去掉 `+ headerCount`（改成 `= rowIndex`） | `网格键按列表位次映射到所在行`、`行下标从页头之后起算`、`每一张卡的键都能被自己的行号找回` |
| `gridRowCount` 的向上取整改成向下取整（`(total) / columns`） | `行数向上取整`（1/5/876 三处） |
| `headerItemCount` 的恒在基数 3 改成 2 | `只有恒在三项时页头是3` 等三条 |
| `focusKeyToRowItem` 去掉 `startsWith(GRID_PREFIX)` 闸门 | `页头项的键不必滚返回空` |
| `indexOfFirst` 改 `indexOfLast` | `重复id取第一个命中` |

变异取证前先删旧结果目录（编译失败不会重写测试报告，上一轮的 failures 会冒充证据）：
```bash
rm -rf app/build/test-results/testDebugUnitTest app/build/reports/tests/testDebugUnitTest
```

- [ ] **Step 6：确认工作树干净并复原**

```bash
git checkout app/src/main/java/com/redtv/tv/feature/home/HomeGrid.kt
bash ./gradlew --offline :app:testDebugUnitTest --tests "*HomeGridTest*"
git status --porcelain
```
预期：全绿；`git status` 只剩这两个新文件。

- [ ] **Step 7：提交**

```bash
git log --oneline -1   # 必须是 26ebc00 或我自己上一条，否则停下报告
git add app/src/main/java/com/redtv/tv/feature/home/HomeGrid.kt app/src/test/java/com/redtv/tv/feature/home/HomeGridTest.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(home): BUG-2 网格行下标定位纯函数 + JVM 单测"
```

---

## Task 2：横向行的滚动位提到调用方（`SectionRow` / `ContinueWatchRow`）

**Files:**
- Modify: `app/src/main/java/com/redtv/tv/ui/components/Components.kt:152-182`（`SectionRow`）
- Modify: `app/src/main/java/com/redtv/tv/feature/home/HomeScreen.kt:618-662`（`ContinueWatchRow`，**私有在本文件**，不在 Components.kt）

**Interfaces:**
- Consumes: `androidx.compose.foundation.ScrollState`、`androidx.compose.foundation.rememberScrollState`（已 import）
- Produces: `SectionRow(..., hScrollState: ScrollState? = null)`、`ContinueWatchRow(..., hScrollState: ScrollState? = null)`——T3/T4 传 `remember { ScrollState(0) }` 的实例；传 null 时行为与现状**逐字节一致**

**为什么默认必须是 null 而不是必填**：`SettingsScreen.kt:417` 也在用 `SectionRow`（`title = null` 命名参数调用）。加必填参数会波及设置页，属范围蔓延。

- [ ] **Step 1：`Components.kt` 加 import**

在 `Components.kt` 的 import 段（现有 `import androidx.compose.foundation.rememberScrollState` 之上，按字母序）加：

```kotlin
import androidx.compose.foundation.ScrollState
```

- [ ] **Step 2：改 `SectionRow`**

把 `Components.kt:152-182` 整个函数换成：

```kotlin
/** 首页一个板块：标题 + 横向卡片列表。title=null 时不渲染标题行（设置页自己已有板块标题）
 *  [hScrollState] 由调用方持有：首页整页 Lazy 化后这一行滚出视口会被卸载，内部 remember 复位，
 *  横向走到第 3 屏再回顶就回到第 1 屏。传 null 时按今天的本地状态走（设置页等调用点行为不变） */
@Composable
fun SectionRow(
    title: String?,
    videos: List<VideoBriefDto>,
    onVideoClick: (VideoBriefDto) -> Unit,
    modifier: Modifier = Modifier,
    cardModifier: (VideoBriefDto) -> Modifier = { Modifier },
    hScrollState: ScrollState? = null
) {
    if (videos.isEmpty()) return
    val localScrollState = rememberScrollState()
    Column(modifier = modifier.fillMaxWidth()) {
        title?.let { SectionTitle(it) }
        // 手动 Row+全量组合：LazyRow 屏外卡片不组合，焦点恢复 requestFocus 会抛异常；Row 配 horizontalScroll 可 bringIntoView
        Row(
            modifier = Modifier
                .horizontalScroll(hScrollState ?: localScrollState)
                .padding(horizontal = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            videos.forEach { video ->
                // 横向列表中卡片宽度不受约束，给固定宽让海报宽高比生效
                VideoCard(
                    video = video,
                    onClick = { onVideoClick(video) },
                    modifier = Modifier
                        .width(180.dp)
                        .then(cardModifier(video))
                )
            }
        }
    }
}
```

`localScrollState` 无条件组合（不在 elvis 右侧调 composable），避免 `hScrollState` 在 null↔非 null 之间切换时 `remember` 槽位抖动。

- [ ] **Step 3：改 `ContinueWatchRow`（`HomeScreen.kt:618-662`）**

`HomeScreen.kt` import 段加 `import androidx.compose.foundation.ScrollState`（放在 `androidx.compose.foundation.ExperimentalFoundationApi` 之后按字母序）。函数换成：

```kotlin
@Composable
private fun ContinueWatchRow(
    items: List<ProgressItemDto>,
    onResume: (videoId: Long, episodeIndex: Int, positionSec: Int) -> Unit,
    firstCardFocusRequester: FocusRequester? = null,
    firstCardForceHighlight: Boolean = false,
    focusMod: (String) -> Modifier = { Modifier },
    hScrollState: ScrollState? = null
) {
    val localScrollState = rememberScrollState()
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "继续观看",
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(start = 24.dp, top = 20.dp, bottom = 8.dp)
        )
        // 手动 Row+全量组合：LazyRow 屏外卡片不组合，焦点恢复 requestFocus 会抛异常；Row 配 horizontalScroll 可 bringIntoView
        Row(
            modifier = Modifier
                .horizontalScroll(hScrollState ?: localScrollState)
                .padding(horizontal = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            items.forEachIndexed { index, item ->
                VideoCard(
                    video = VideoBriefDto(
                        id = item.videoId,
                        title = item.title,
                        coverUrl = item.coverUrl
                    ),
                    badge = "看到第${item.episodeIndex}集",
                    onClick = { onResume(item.videoId, item.episodeIndex, item.positionSec) },
                    forceFocused = index == 0 && firstCardForceHighlight,
                    modifier = Modifier
                        .width(180.dp)
                        .then(
                            if (index == 0 && firstCardFocusRequester != null)
                                Modifier.focusRequester(firstCardFocusRequester)
                            else Modifier
                        )
                        .then(focusMod("resume-${item.videoId}"))
                )
            }
        }
    }
}
```

- [ ] **Step 4：编译 + 全量单测（此时 `HomeScreen` 里的旧调用点还没传新参数，默认 null 必须照编照跑）**

```bash
bash ./gradlew --offline :app:compileDebugKotlin :app:testDebugUnitTest
```
预期：`BUILD SUCCESSFUL`，既有单测（含 `HomeViewModelTest`）全绿。

- [ ] **Step 5：提交**

```bash
git log --oneline -1
git add app/src/main/java/com/redtv/tv/ui/components/Components.kt app/src/main/java/com/redtv/tv/feature/home/HomeScreen.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(home): BUG-2 横向行滚动位改由调用方持有（默认行为不变）"
```

---

## Task 3：轮播三件状态提升到 `HomeScreen`（R5）

**Files:**
- Modify: `app/src/main/java/com/redtv/tv/feature/home/HomeScreen.kt`（`HomeScreen` 函数体 + `FeaturedBanner` 签名与函数体 :499-616）

**Interfaces:**
- Consumes: `androidx.compose.foundation.pager.PagerState`、`rememberPagerState`（已 import）
- Produces:
  - `HomeScreen` 内：`bannerPagerState: PagerState`、`bannerFocused: Boolean`、`lastBannerPage: Int`、`latestHScroll: ScrollState`、`resumeHScroll: ScrollState`
  - `FeaturedBanner(videos, onVideoClick, pagerState: PagerState, focused: Boolean, onFocusChange: (Boolean) -> Unit, pagerFocusMod, bannerFocusRequester, upFocusRequester, modifier)`

**已核实的 foundation 1.6.1 事实**（决定了可以这样做）：`rememberPagerState` 内部是 `rememberSaveable(saver = PagerState.Saver)`，**并且每次重组都会重新提交 `pageCount` lambda**（字节码里 `pageCountState.setValue(pageCount)`）。所以把 `pageCount = { state.featured.size }` 提到 `HomeScreen` 层后，片库静默刷新会立刻反映到页数，不需要额外重建 state。

- [ ] **Step 1：`HomeScreen` 加 import 与类级 OptIn**

import 段加（`ScrollState` 已由 T2 加过，**不要重复加**）：

```kotlin
import androidx.compose.foundation.pager.PagerState
```

`HomeScreen` 函数现在没有任何注解，`rememberPagerState`/`scrollToPage` 在 1.6.1 是实验 API，必须给它加：

```kotlin
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
```

- [ ] **Step 2：在 `HomeScreen` 里声明提升的五件状态**

插在现有 `val homeScope = rememberCoroutineScope()`（:148）之后、触底续批那个 `LaunchedEffect` 之前，注释照抄：

```kotlin
    // ---- Lazy 化后必须提升到本层的三件状态（滚出视口的 item 会被卸载，组件内 remember 随之复位）----
    // 轮播页码：今天整页一直组合，页码天然保留；Lazy 化后轮播项会被摘掉，state 不提上来就每次回顶都回第 0 页
    val bannerPagerState = rememberPagerState(pageCount = { state.featured.size })
    // 轮播焦点态：自动轮换要跟着焦点停/走，焦点态留在 FeaturedBanner 内部就一起被复位
    var bannerFocused by remember { mutableStateOf(false) }
    // 兜底：PagerState 卸载重挂后页码能否自持，跨 foundation 版本表现不一致，不能假定一定保住。
    // 这里另记一份"离开时那一页"，重挂时按它贴回去（设备轮第 4 项没触发就是白备，不作为失败）
    var lastBannerPage by remember { mutableStateOf(0) }
    // 两条横向行的滚动位：最新入库 / 继续观看
    val latestHScroll = remember { ScrollState(0) }
    val resumeHScroll = remember { ScrollState(0) }

    LaunchedEffect(bannerPagerState.currentPage) {
        lastBannerPage = bannerPagerState.currentPage
    }
    // 焦点未落在轮播上时 5 秒自动轮换（对齐主流TV端banner行为）。效果跟着 pagerState 一起上移，
    // 否则轮播项一被卸载计时就断，深翻再回顶等于重新开始 5 秒
    LaunchedEffect(state.featured.size, bannerFocused) {
        while (isActive && !bannerFocused && bannerPagerState.pageCount > 1) {
            delay(5_000)
            // 页数现读并在取模前复查：delay 期间静默刷新可能把 featured 清空，%0 会抛 ArithmeticException
            val pages = bannerPagerState.pageCount
            if (pages > 1) {
                bannerPagerState.animateScrollToPage((bannerPagerState.currentPage + 1) % pages)
            }
        }
    }
```

- [ ] **Step 3：改 `FeaturedBanner` 签名，删掉内部三件**

`HomeScreen.kt:499-522` 换成（`@OptIn` 保留在它自己的函数上）：

```kotlin
/** 顶部大卡轮播：无焦点时自动轮换，确定键进详情（对齐腾讯/爱奇艺TV端首页）。
 *  pagerState / focused 由调用方持有——整页 Lazy 化后这一项会随滚动进出组合，
 *  内部 remember 一复位就丢页码、丢焦点态、丢轮换计时 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FeaturedBanner(
    videos: List<VideoBriefDto>,
    onVideoClick: (Long) -> Unit,
    pagerState: PagerState,
    focused: Boolean,
    onFocusChange: (Boolean) -> Unit,
    pagerFocusMod: Modifier = Modifier,
    bannerFocusRequester: FocusRequester? = null,
    upFocusRequester: FocusRequester? = null,
    modifier: Modifier = Modifier
) {
    if (videos.isEmpty()) return
    // 焦点实际落在页内容的 clickable 上，接边只挂 pager 节点按"上"是没反应的，两层都要挂
    val upEdge = if (upFocusRequester != null)
        Modifier.focusProperties { up = upFocusRequester } else Modifier
```

并**删除**这两行（原来紧跟 `upEdge` 之前的 `LaunchedEffect(videos.size, focused) { … }` 整块，:516-522）：

```kotlin
    var focused by remember { mutableStateOf(false) }
    val pagerState = rememberPagerState(pageCount = { videos.size })
```

函数体其余部分（`Column`/`HorizontalPager`/两层 `upEdge`/双 `AsyncImage`/指示点）**一行不动**，只有 pager 的 `onFocusChanged` 改为写回调用方：

```kotlin
                .clip(RoundedCornerShape(16.dp))
                .onFocusChanged { onFocusChange(it.hasFocus) }
```

- [ ] **Step 4：编译（这一步**必须**看到编译失败，才证明签名真的改了）**

```bash
bash ./gradlew --offline :app:compileDebugKotlin
```
预期：**失败**，报错形如 `No value passed for parameter 'pagerState'`（`HomeScreen` 里对 `FeaturedBanner(...)` 的旧调用 :353-361 还缺三个必填参数）。若这一步就绿了，说明 Step 3 没生效，回去重做；若报的是别的错（拼写、类型不符），按报错修到「只缺这三个参数」为止，再进 Step 5。

- [ ] **Step 5：给轮播传参 + 把两条横向行的 state 接上**

`HomeScreen.kt:353-379`（轮播 + 继续观看 + 最新入库三处调用）换成：

```kotlin
                FeaturedBanner(
                    videos = state.featured,
                    onVideoClick = onVideoClick,
                    pagerState = bannerPagerState,
                    focused = bannerFocused,
                    onFocusChange = { bannerFocused = it },
                    pagerFocusMod = focusMod("banner"),
                    // 设置按钮悬浮在轮播右上角，只有显式接边才按得到
                    bannerFocusRequester = bannerFocusRequester,
                    upFocusRequester = settingsFocusRequester,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp)
                )

                if (state.continueWatch.isNotEmpty()) {
                    ContinueWatchRow(
                        items = state.continueWatch,
                        onResume = onResumeWatch,
                        firstCardFocusRequester = resumeFocusRequester,
                        // 焦点还没落上来的那一段，这张卡自己按聚焦态画：老人一进首页就看得见"按确定就是它"
                        firstCardForceHighlight = viewModel.coldStartHighlight,
                        focusMod = focusMod,
                        hScrollState = resumeHScroll
                    )
                }

                SectionRow(
                    title = "最新入库",
                    videos = state.latest,
                    onVideoClick = { onVideoClick(it.id) },
                    cardModifier = { focusMod("latest-${it.id}") },
                    hScrollState = latestHScroll
                )
```

- [ ] **Step 6：编译 + 全量单测**

```bash
bash ./gradlew --offline :app:compileDebugKotlin :app:testDebugUnitTest
```
预期：绿。

- [ ] **Step 7：提交**

```bash
git log --oneline -1
git add app/src/main/java/com/redtv/tv/feature/home/HomeScreen.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(home): BUG-2 轮播页码/焦点态/轮换计时提升到 HomeScreen"
```

**注意**：`lastBannerPage` 的 `scrollToPage` 兜底在 T4 的轮播 item 里挂（要跟 item 的重挂时机绑在一起），本 Task 先把 state 记起来，T4 Step 4 消费它。

---

## Task 4：整页换 `LazyColumn`，拆掉批次机制

**Files:**
- Modify: `app/src/main/java/com/redtv/tv/feature/home/HomeScreen.kt`（import 段、:74 常量、:145-162、:296-393、:435-450、:664-724）

**Interfaces:**
- Consumes: `HomeGrid.*`（T1）、`FeaturedBanner(pagerState/focused/onFocusChange)`、`SectionRow(hScrollState=…)`、`ContinueWatchRow(hScrollState=…)`（T2/T3）
- Produces: `VideoGridRow(videos: List<VideoBriefDto>, onVideoClick: (VideoBriefDto) -> Unit, focusMod: (String) -> Modifier, lastColumnEdgeModifier: Modifier, modifier: Modifier = Modifier)`（私有）；`BACK_TO_TOP_AFTER_ITEMS` 常数

- [ ] **Step 1：import 调整**

加（锚点用现有行，本文件 import 段并非严格字母序——`androidx.compose.foundation.layout.*` 一块之后紧接的是 `horizontalScroll`；插在这两者之间即可，`ExperimentalFoundationApi`、`PaddingValues` **已经在了，不要重复加**）：

```kotlin
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
```

参照现状（`HomeScreen.kt:5-26`）：`layout.width`（:19）→ `horizontalScroll`（:20）→ `pager.HorizontalPager`（:21）→ `pager.rememberPagerState`（:22）→ `rememberScrollState`（:23）→ `shape.*`（:24-25）→ `verticalScroll`（:26）。

删（整页唯一用处就是被换掉的根 Column；详情页/设置页各自有 import，不受影响）：

```kotlin
import androidx.compose.foundation.verticalScroll
```

`rememberScrollState`、`horizontalScroll` 仍被 `ContinueWatchRow` 用着，**不许删**。

- [ ] **Step 2：加 `BACK_TO_TOP_AFTER_ITEMS` 常数**

`HomeScreen.kt:74` 的 `GRID_PAGE_SIZE` 声明删掉（见 Step 3），原地换成：

```kotlin
/** 「回到顶部」的出现判据改为 item 下标（Lazy 后拿不到"滚了多少像素"的等价物，用户已批准这处观感偏差）：
 *  第一项完全滚出视口就出现。设备轮要对帧比旧版，偏早就调大这个常数——调常数，不改判据结构 */
private const val BACK_TO_TOP_AFTER_ITEMS = 1
```

- [ ] **Step 3：删批次机制，换滚动容器 state**

分两处删、一处插（**不要**动 `val homeScope = rememberCoroutineScope()`，也不要动 T3 加在它后面的那段提升状态）：

**(a)** 删掉这两行（原 :145-146 与 :147）：

```kotlin
    // 网格已展开的条数：跨导航保留，否则从第 N 页的卡片返回后该卡片已被折叠、焦点无处可回
    var gridShown by rememberSaveable { mutableStateOf(GRID_PAGE_SIZE) }
    val homeScrollState = rememberScrollState()
```
在原位置插入：

```kotlin
    // 滚动位置跨导航保留：这条职责原先由 gridShown 的 rememberSaveable 扛，删了它必须接住。
    // 用 Saver 让 LazyListState 以"离开时的第一个可见项+偏移"作为**构造初值**（不是启动后再滚一次，
    // 否则回首页会先跳顶再闪回）；foundation 1.6.1 还没有 rememberLazyListState，只能这样手搭
    val homeListState = rememberSaveable(saver = LazyListState.Saver) {
        LazyListState(firstVisibleItemIndex = 0, firstVisibleItemScrollOffset = 0)
    }
```

**(b)** 删掉整个触底续批效果（原 :149-162，含它上面两行注释）：

```kotlin
    // 懒加载：滚到距底部不足一屏时自动续批展开，替代"加载更多"按钮；
    // 延迟复查等 layout 稳定，防止 maxValue 未更新时连环触发把千部全部组合
    LaunchedEffect(homeScrollState.value) {
        if (gridShown < state.allVideos.size &&
            homeScrollState.maxValue - homeScrollState.value < 800
        ) {
            delay(300)
            if (gridShown < state.allVideos.size &&
                homeScrollState.maxValue - homeScrollState.value < 800
            ) {
                gridShown += GRID_PAGE_SIZE
            }
        }
    }
```
替代物：无（Lazy 按视口组合，R4 已批「顿一下」的节奏消失改连续滚）。

**Fallback（仅当编译器拒绝 `saver = LazyListState.Saver` 的类型推导时才用，不许默默改结构）**：

```kotlin
    var savedFirstIndex by rememberSaveable { mutableStateOf(0) }
    var savedFirstOffset by rememberSaveable { mutableStateOf(0) }
    val homeListState = remember {
        LazyListState(firstVisibleItemIndex = savedFirstIndex, firstVisibleItemScrollOffset = savedFirstOffset)
    }
    LaunchedEffect(homeListState) {
        snapshotFlow { homeListState.firstVisibleItemIndex to homeListState.firstVisibleItemScrollOffset }
            .collect { (savedFirstIndex, savedFirstOffset) = it }
    }
```
用 fallback 需在 import 段确认 `import androidx.compose.runtime.snapshotFlow` 在位（**T3 修复轮已为 `lastBannerPage` 引入，勿重复添加**），并在提交信息里注明走了兜底路径。

- [ ] **Step 4：`else ->` 分支换成 LazyColumn**

`HomeScreen.kt:332-393` 整块（从 `else -> Column(` 到该 Column 的收尾 `)`）换成：

```kotlin
            else -> {
                val headerCount = HomeGrid.headerItemCount(
                    hasOfflineNotice = !state.isOnline,
                    hasContinueWatch = state.continueWatch.isNotEmpty(),
                    hasGrid = state.allVideos.isNotEmpty()
                )
                val rowCount = HomeGrid.gridRowCount(state.allVideos.size)
                // 整页一个 LazyColumn：组合数与片库大小彻底解耦（改造前 876 部全组合＝55.5MB 底座）。
                // 横向 24dp 仍由各 item 自带（contentPadding 只给底部，否则和区块自带的 24dp 叠成双重缩进）
                LazyColumn(
                    state = homeListState,
                    contentPadding = PaddingValues(bottom = 40.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    // 断网只影响海报与播放，本地片库照常浏览：顶部提示条告知，不拦路
                    if (!state.isOnline) {
                        item(key = "offlineNotice") {
                            NoticeBanner(
                                text = "网络已断开，海报与播放暂不可用，影视列表仍可正常浏览",
                                modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp)
                            )
                        }
                    }

                    item(key = "title") {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.displaySmall,
                            color = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.padding(start = 24.dp, top = 24.dp)
                        )
                    }

                    item(key = "banner") {
                        // 兜底：轮播项重新进入组合时若页码和记录不一致，按记录那页贴回去（T3 记的 lastBannerPage）
                        LaunchedEffect(bannerPagerState) {
                            val page = lastBannerPage
                            if (page in 0 until bannerPagerState.pageCount &&
                                bannerPagerState.currentPage != page
                            ) {
                                bannerPagerState.scrollToPage(page)
                            }
                        }
                        FeaturedBanner(
                            videos = state.featured,
                            onVideoClick = onVideoClick,
                            pagerState = bannerPagerState,
                            focused = bannerFocused,
                            onFocusChange = { bannerFocused = it },
                            pagerFocusMod = focusMod("banner"),
                            // 设置按钮悬浮在轮播右上角，只有显式接边才按得到
                            bannerFocusRequester = bannerFocusRequester,
                            upFocusRequester = settingsFocusRequester,
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp)
                        )
                    }

                    if (state.continueWatch.isNotEmpty()) {
                        item(key = "continueWatch") {
                            ContinueWatchRow(
                                items = state.continueWatch,
                                onResume = onResumeWatch,
                                firstCardFocusRequester = resumeFocusRequester,
                                // 焦点还没落上来的那一段，这张卡自己按聚焦态画：老人一进首页就看得见"按确定就是它"
                                firstCardForceHighlight = viewModel.coldStartHighlight,
                                focusMod = focusMod,
                                hScrollState = resumeHScroll
                            )
                        }
                    }

                    item(key = "latest") {
                        SectionRow(
                            title = "最新入库",
                            videos = state.latest,
                            onVideoClick = { onVideoClick(it.id) },
                            cardModifier = { focusMod("latest-${it.id}") },
                            hScrollState = latestHScroll
                        )
                    }

                    if (state.allVideos.isNotEmpty()) {
                        // 逐像素对齐改造前：AllVideosGrid 外层 padding(horizontal=24, vertical=24)
                        // + 标题自身 padding(top=20, bottom=8) ⇒ 标题上边距 24+20=44，标题到第一行 8，
                        // 最后一行到下边距 24；行与行之间原来靠 spacedBy(16)，现在逐行自己补
                        item(key = "gridTitle") {
                            Text(
                                text = "全部影视 (${state.allVideos.size}部)",
                                style = MaterialTheme.typography.headlineSmall,
                                color = MaterialTheme.colorScheme.onBackground,
                                modifier = Modifier
                                    .padding(start = 24.dp, end = 24.dp, top = 44.dp, bottom = 8.dp)
                            )
                        }
                        items(
                            count = rowCount,
                            key = { rowIndex -> "gridrow-$rowIndex" },
                            contentType = { "gridRow" }
                        ) { rowIndex ->
                            VideoGridRow(
                                videos = HomeGrid.rowSlice(state.allVideos, rowIndex),
                                onVideoClick = { onVideoClick(it.id) },
                                focusMod = focusMod,
                                // 回顶按钮悬浮在网格右下角，最右列按右才是它
                                lastColumnEdgeModifier = if (showBackToTop)
                                    Modifier.focusProperties { right = backToTopFocusRequester }
                                else Modifier,
                                modifier = Modifier
                                    .padding(
                                        start = 24.dp,
                                        end = 24.dp,
                                        top = if (rowIndex == 0) 0.dp else 16.dp,
                                        bottom = if (rowIndex == rowCount - 1) 24.dp else 0.dp
                                    )
                            )
                        }
                    }
                }
            }
```

- [ ] **Step 5：`AllVideosGrid` 换成单行渲染的 `VideoGridRow`**

`HomeScreen.kt:664-724`（`AllVideosGrid` 整个函数，含它上面那段注释）删掉，换成：

```kotlin
/** 网格的一行：最多 4 张卡，卡片等宽、末列接边到回顶按钮，不满 4 格用等高空 Box 占位保持等宽。
 *  改造前这些行由 AllVideosGrid 在一个 Column 里逐行组合，现在每行是一个 LazyColumn item——
 *  行内的几何（weight(1f) + spacedBy(16) + 200dp 占位）与改造前逐像素一致 */
@Composable
private fun VideoGridRow(
    videos: List<VideoBriefDto>,
    onVideoClick: (VideoBriefDto) -> Unit,
    focusMod: (String) -> Modifier = { Modifier },
    lastColumnEdgeModifier: Modifier = Modifier,
    modifier: Modifier = Modifier
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        for (colIndex in 0 until HomeGrid.COLUMNS) {
            val video = videos.getOrNull(colIndex)
            if (video != null) {
                VideoCard(
                    video = video,
                    onClick = { onVideoClick(video) },
                    modifier = Modifier
                        .weight(1f)
                        .then(if (colIndex == HomeGrid.COLUMNS - 1) lastColumnEdgeModifier else Modifier)
                        .then(focusMod("grid-${video.id}"))
                )
            } else {
                // 空单元格占位，保持等宽
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(200.dp)
                )
            }
        }
    }
}
```

- [ ] **Step 6：`showBackToTop` 与回顶动作改判据**

`HomeScreen.kt:298` 换成：

```kotlin
        val showBackToTop = homeListState.firstVisibleItemIndex > BACK_TO_TOP_AFTER_ITEMS
```

`HomeScreen.kt:435-450` 的 `BackToTopButton` 调用里 `onClick` 换成（其余参数不动）：

```kotlin
                onClick = {
                    homeScope.launch {
                        viewModel.lastFocusedKey = null
                        homeListState.animateScrollToItem(0, 0)
                        runCatching { resumeFocusRequester.requestFocus() }
                    }
                },
```

- [ ] **Step 7：编译 + 全量单测**

```bash
bash ./gradlew --offline :app:compileDebugKotlin :app:testDebugUnitTest
```
预期：绿。若报 `Unresolved reference: items`——`items(count:key:contentType:itemContent:)` 是 `LazyListScope` 的成员函数，不需要 import；报错说明 `count` 重载没匹配上，检查 `key`/`contentType` 的 lambda 参数是否写成 `Int`。

- [ ] **Step 8：包能出**

```bash
bash ./gradlew --offline :app:assembleDebug
```
预期：`BUILD SUCCESSFUL`，产出 `app/build/outputs/apk/debug/app-debug.apk`（T7/T8 装的就是它；正式 release 包留到 T6）。

- [ ] **Step 9：提交**

```bash
git log --oneline -1
git add app/src/main/java/com/redtv/tv/feature/home/HomeScreen.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(home): BUG-2 首页整页改 LazyColumn，拆除批次全量组合"
```

---

## Task 5：返回首页的焦点恢复改「先滚后聚焦」（R2）

**Files:**
- Modify: `app/src/main/java/com/redtv/tv/feature/home/HomeScreen.kt:253-262`

**Interfaces:**
- Consumes: `HomeGrid.headerItemCount`、`HomeGrid.focusKeyToRowItem`、`homeListState`（T4）、既有的 `FOCUS_RETRY_MS` / `FOCUS_LAND_CHECK_MS` / `FOCUS_GIVE_UP_AFTER_USER_FOCUS` / `composeView` / `restoreFocusRequester` / `focusMod`
- Produces: `private const val RESTORE_ATTEMPTS = 10`

> **T4 留下的组合作用域 `headerCount` 由本 Task 删除（裁定，非疏漏）**：T4 在 `else ->` 分支里现算了
> `val headerCount = HomeGrid.headerItemCount(…)`，但它在组合作用域内**没有任何消费者**——网格行用的是
> 下标派生 key（`"gridrow-$rowIndex"`），回顶判据用的是轮播格号，编译器已报 `Variable 'headerCount' is never used`。
> 而本 Task Step 2 的恢复循环**每轮从 `viewModel.uiState.value` 现算**（理由就写在 Step 2 的注释里：继续观看栏
> 在往返途中出现/消失会平移槽位，用进门快照会滚错行）。把组合期那一份递进循环正是 Step 2 点名的 bug，
> 所以它没有合法消费者。T5 连同 `HomeGrid.headerItemCount` 那五行一起删掉；import 不动（`gridRowCount` 还在用）。

- [ ] **Step 1：加常数**

`FOCUS_GIVE_UP_AFTER_USER_FOCUS`（:95）声明之后加：

```kotlin
/** 返回首页恢复焦点最多试几轮：先滚到那一行、再要 view 层焦点、再请求、再看焦点事件，一轮≈620ms。
 *  落地即 break、用户自己动了遥控器也 break，跑满只在真出问题时 */
private const val RESTORE_ATTEMPTS = 10
```

- [ ] **Step 2：替换恢复焦点循环**

`HomeScreen.kt:253-262`（注释「返回首页（从详情/播放页 pop 回来重新组合）时…」到那个 `LaunchedEffect(Unit){…}` 收尾）整块换成：

```kotlin
    // 返回首页（从详情/播放页 pop 回来重新组合）时，把焦点恢复到离开前最后聚焦的卡片。
    // 先滚后聚焦：Lazy 化后那张卡可能根本没被组合，直接 requestFocus 会抛异常（这正是当年判定"Lazy 不可用"
    // 的现象）。所以每轮都先把目标行滚进视口（幂等），再要 view 层焦点，再请求。
    // 成功判据仍然只认"那张卡真的报来焦点事件"——requestFocus 不抛异常不算成功（memory #17：
    // Android 9 上窗口根 View 可能长时间没有 view 层焦点，请求会静默失效）
    val restoreFocusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        val key = viewModel.lastFocusedKey
        if (!viewModel.resumeFocusDone || key == null) return@LaunchedEffect
        var attempts = 0
        while (attempts < RESTORE_ATTEMPTS) {
            attempts += 1
            // 每轮从 VM 现算页头项数与目标行：继续观看栏会在往返途中出现/消失、静默刷新会换掉 allVideos，
            // 槽位随之平移，用进门时快照的 headerCount 会滚错行
            val snapshot = viewModel.uiState.value
            val headerCount = HomeGrid.headerItemCount(
                hasOfflineNotice = !snapshot.isOnline,
                hasContinueWatch = snapshot.continueWatch.isNotEmpty(),
                hasGrid = snapshot.allVideos.isNotEmpty()
            )
            val target = HomeGrid.focusKeyToRowItem(key, snapshot.allVideos, headerCount)
            if (target != null) homeListState.scrollToItem(target)
            if (!composeView.isFocused) composeView.requestFocus()
            val req = runCatching { restoreFocusRequester.requestFocus() }
            delay(FOCUS_LAND_CHECK_MS)
            val last = viewModel.lastFocusedKey
            if (last == key) break
            if (last != null && attempts > FOCUS_GIVE_UP_AFTER_USER_FOCUS) {
                // 焦点落在别的卡上＝用户自己动了遥控器，继续抢会把他的焦点顶掉
                Log.d(TAG_FOCUS, "restore#$attempts 让位于 $last")
                break
            }
            Log.d(
                TAG_FOCUS,
                "restore#$attempts viewFocused=${composeView.isFocused}" +
                    " winFocused=${composeView.hasWindowFocus()}" +
                    " touch=${composeView.isInTouchMode}" +
                    " req=${if (req.isSuccess) "ok" else req.exceptionOrNull()?.javaClass?.simpleName}" +
                    " target=$target key=$key"
            )
            delay(FOCUS_RETRY_MS)
        }
    }
```

**为什么键必须是 `Unit` 而不是 `lastFocusedKey`**（spec §5 的硬约束，写在代码注释里也要留档）：`focusMod` 在每次焦点事件时都会写 `viewModel.lastFocusedKey`（:279）。若把它当 effect 的键，用户在网格里走一步焦点 → effect 重启 → `scrollToItem(他刚走的那一行)` → 列表被硬拉到那一行，自然的连续滚动变成一跳一跳。冷启动那条循环（:163-237）本就是 `LaunchedEffect` 内现读 VM、外面不键控，这里保持一致。

- [ ] **Step 3：不许动的部分（逐条自查）**

- 冷启动抢焦循环 `:163-237` 一行不动（冷启动时列表在第 0 位；页头四项都在首个视口内，不需要滚）
- `resumeFocusDone` 的赋值时机、`ColdStartResume.action` 接管（:239-251）、`coldStartHighlight` 高亮兜底一律不动
- `focusMod` 工厂（:274-294）不动——恢复请求仍由它按「键命中 + resumeFocusDone」挂上

- [ ] **Step 4：编译 + 全量单测**

```bash
bash ./gradlew --offline :app:compileDebugKotlin :app:testDebugUnitTest
```
预期：绿。

- [ ] **Step 5：提交**

```bash
git log --oneline -1
git add app/src/main/java/com/redtv/tv/feature/home/HomeScreen.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(home): BUG-2 返回首页改先滚后聚焦，只认焦点事件落地"
```

---

## Task 6：全量验证 + lint + 出包 + 双轴自查

**Files:** 无新改动（发现问题回到 T1–T5 修）

- [ ] **Step 1：全量 JVM 单测**

```bash
cd "C:/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/redtv-tv"
bash ./gradlew --offline :app:testDebugUnitTest
```
预期：全绿（MOD-1 收工口径 525 + 36 条这一量级，加本工单新增 14 条）。**不许**跑 `connectedAndroidTest`（护片库）。

- [ ] **Step 2：lintRelease 只看 error**

```bash
bash ./gradlew --offline :app:lintRelease
```
预期：0 error；**22 warning 是基线**，若变成 23+ 说明我引入了新 unused import（重点查 `verticalScroll`、`rememberScrollState`、`AllVideosGrid` 残留），清掉自己引入的，不动历史 22 条。

- [ ] **Step 3：出 release 包（正式密钥由 gradle 自读，我不打开那个文件）**

```bash
bash ./gradlew --offline :app:assembleRelease
md5sum app/build/outputs/apk/release/app-release.apk
```
记录 md5 与字节数（对照 v0.4.69 的 8,114,535 B 报增量）。**不 bump 版本号**（R7）。

- [ ] **Step 4：双轴自查（grillme-matt:code-review 的两条轴，独立跑）**

标准轴逐条过：
- 有没有把 `headerItemCount` 的参数顺序/命名写歪（`hasGrid` 管的是标题项，不是行）
- 新增注释是否只讲 WHY（Lazy 卸载复位、键必须是 Unit、页数现读防 %0），不解释 WHAT
- `VideoGridRow` 是否残留 `shown` 参数或 `visible` 变量（拆批次后全是死代码）
- `GRID_PAGE_SIZE`、`gridShown`、`homeScrollState` 是否**一处不剩**：
  ```bash
  grep -n "GRID_PAGE_SIZE\|gridShown\|homeScrollState\|AllVideosGrid\|verticalScroll" app/src/main/java/com/redtv/tv/feature/home/HomeScreen.kt
  ```
  预期：空输出（详情页 `verticalScroll` 在别的文件，不算）

规格轴逐条对 spec：
- §4 item 清单六项 + 行 item 全在，`key="gridrow-$rowIndex"`、`contentType="gridRow"` 照写
- **页头下标契约**：轮播项与最新入库项必须是**无条件** `item{}`（为空时只让内容画不出东西，槽位仍占住）。
  一旦被 `if (…isNotEmpty())` 包住，`headerItemCount` 少算一项，返回首页会滚到相邻行。逐字查：
  ```bash
  grep -n -B2 'item(key = "banner")\|item(key = "latest")' app/src/main/java/com/redtv/tv/feature/home/HomeScreen.kt
  ```
  预期：两行前面都**不是** `if (`（断网/继续观看/网格标题那三项才该有 if）
- §5「先滚后聚焦 + 只认焦点事件 + 键为 Unit + 滚动位作构造初值」四条都在
- §6 三件提升 + 两条兜底（`lastBannerPage` 的 `scrollToPage`、横向 `ScrollState` 提升）都在
- §7 拆除项三项拆净、`showBackToTop` 用 item 下标
- §11 只动了 3 个文件：
  ```bash
  git diff --name-only 26ebc00..HEAD
  ```
  预期只列 `HomeGrid.kt`、`HomeGridTest.kt`、`HomeScreen.kt`、`Components.kt`（外加本计划的 docs 提交）
- §12 没做：`git diff 26ebc00..HEAD -- app/src/main/AndroidManifest.xml app/build.gradle* ` 必须空（没加 largeHeap、没动 Coil）

- [ ] **Step 5：改动若有（自查修的），补一个提交**

```bash
git status --porcelain
# 有内容才提交
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -am "chore(home): BUG-2 双轴自查修正"
```

---

## Task 7：雷电设备轮（Android 9 / API 28）— 第一轮

**Files:** 取证落 `../.test/qa-20261016-bug2/impl1/`（外层工作区，不在 git 仓库内）

**前置认知**（memory + spec）：`adb` 每条命令都要重 export PATH；雷电 IP 会漂，`192.168.1.52:5555` 只是上次实测值；`input keyevent 20` 是把焦点树从触摸模式踢出来的那个键（DPAD_DOWN 才是 20，`KEYCODE_DOWN` 非法）；release/debug 包不可 run-as，**唯一堆仪器是 `dumpsys meminfo`**，Android 9 的列序 `$8=HeapAlloc $7=HeapSize $3=Pss`（`trail.sh` 已按此写好）；`logcat -c` 起手 + 分段 `logcat -d`，后台重定向会静默停止增长。

- [ ] **Step 1：起手身份断言（不许补拍）**

```bash
export PATH="$PATH:/c/Users/Administrator/AppData/Local/Android/Sdk/platform-tools"
export MSYS2_ARG_CONV_EXCL='*'
mkdir -p "C:/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/.test/qa-20261016-bug2/impl1"
adb devices
adb connect <当场读到的 WLAN_IP>:5555
D=<该 serial>
adb -s "$D" shell getprop ro.build.version.release > impl1/identity.txt
adb -s "$D" shell cat /proc/sys/kernel/random/boot_id >> impl1/identity.txt
adb -s "$D" shell pidof com.redtv.tv >> impl1/identity.txt
```
预期：release=9。把 serial/boot_id 抄进汇报，`identity.txt` 与截图同目录留档。

- [ ] **Step 2：装机（覆盖升级，不 pm clear）**

```bash
adb -s "$D" install -r app/build/outputs/apk/release/app-release.apk
adb -s "$D" shell dumpsys package com.redtv.tv | grep -E "versionName|versionCode" | head -2
adb -s "$D" shell am start -n com.redtv.tv/.MainActivity
```
红线核对（起手与收工各拍一次，三项读数必须一致）：
```bash
adb -s "$D" shell uiautomator dump /sdcard/w.xml >/dev/null   # 需 MSYS2_ARG_CONV_EXCL
adb -s "$D" shell cat /sdcard/w.xml | grep -o "全部影视 ([0-9]*部)" | head -1
```

- [ ] **Step 3：底座曲线（spec §10 第 1 项，R20 同参数）**

```bash
bash "C:/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/.test/qa-20261016-bug2/trail.sh" \
  "C:/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/.test/qa-20261016-bug2/impl1/bug2_impl1_trail.txt" 14 45
```
预期（对齐 spec §3 推算：到底 ~4MB、回顶 ~6.5MB；R3 验收线 12MB 是留了近三倍余量的最坏线）：
- 逐批 Dalvik `alloc=` 曲线，末态 **≤ 12,288 KB**
- 全程 pid 不变（进程不死）、无 `OutOfMemoryError`
- 与判别包 B 曲线（44,796 KB 到底）对比，报降幅倍数

- [ ] **Step 4：走位脚本先落盘（memory：固定次数按键走位须按当期结构算，不许命令行凭手感）**

网格是 4 列 ⇒ **同一列内从第 r 行走第 k 行 = `k` 次 DPAD_DOWN（20）**；页头（提示条/标题/轮播/继续观看/最新入库）会吃掉进门后的前几拍，所以每一段走位前后都要用 `uiautomator dump` 读 focused 节点校准，并把校准结果写进脚本输出。创建 `../.test/qa-20261016-bug2/impl1/walk.sh`：

```bash
#!/bin/bash
# BUG-2 impl1 走位：以 dump 的 focused 节点为校准点，4 列网格按行算 DOWN 拍数
export PATH="$PATH:/c/Users/Administrator/AppData/Local/Android/Sdk/platform-tools"
export MSYS2_ARG_CONV_EXCL='*'
D=$1; ROWS=$2            # ROWS = 要向下走多少行
focused() {
  adb -s "$D" shell uiautomator dump /sdcard/f.xml >/dev/null
  adb -s "$D" shell cat /sdcard/f.xml | tr '>' '\n' | grep 'focused="true"' | head -1 | grep -o 'text="[^"]*"'
}
echo "before: $(focused)"
for i in $(seq 1 "$ROWS"); do adb -s "$D" shell input keyevent 20; done   # DPAD_DOWN，每拍跨 4 张卡
echo "after${ROWS}row: $(focused)"
```
用法：`bash impl1/walk.sh "$D" 218` ⇒ 从第一行走到底部那一行（876 部＝219 行，`219-1=218`）。**这一步同时是「屏外行确实被组合出来了」的直接证据**（`before/after` 两行 text 都要落盘）。

- [ ] **Step 5：回顶一次，拍「回顶后底座」并截图（R3 的"回顶 ~6.5MB"那一档）**

```bash
# 焦点走到网格后，按【右】进"回到顶部"按钮（最右列接边），按【确定】命中后回顶
adb -s "$D" shell input keyevent 22     # DPAD_RIGHT
adb -s "$D" shell uiautomator dump /sdcard/f.xml >/dev/null
adb -s "$D" shell cat /sdcard/f.xml | tr '>' '\n' | grep 'focused="true"' | grep -o 'text="回到顶部"'
adb -s "$D" shell input keyevent 23     # ENTER = 真的回顶
adb -s "$D" shell dumpsys meminfo com.redtv.tv | grep -E "^  Dalvik Heap"   # 记 alloc=$8
adb -s "$D" shell screencap -p /sdcard/top.png
adb -s "$D" pull /sdcard/top.png "<impl1 绝对目录>/$(date +%H%M%S)_top.png"
adb -s "$D" shell rm /sdcard/top.png /sdcard/f.xml    # 设备侧不留垃圾文件
```
若上面那条 `grep -o 'text="回到顶部"'` 无输出 ⇒ 焦点没落到按钮，先记「未命中」并回 T4 Step 6 查判据，**不许改按【上】硬滚代替**。

- [ ] **Step 6：撞墙路径（spec §10 第 2 项）**

翻到底 → **8 次**「进详情再返回」→ **5 次**「进播放器播 <30s 即退」（红线：播满 30s 会顺带回写片库）→ 全程要求无 FATAL、无 OOM、进程不死：
```bash
adb -s "$D" logcat -c
PID0=$(adb -s "$D" shell pidof com.redtv.tv | tr -d '\r')
# 每次往返都在"底部那一行"就地进详情：焦点已在最后一张卡上，ENTER 即进详情
for i in $(seq 1 8); do
  adb -s "$D" shell input keyevent 23          # ENTER 进详情
  sleep 3
  adb -s "$D" shell input keyevent 4           # BACK 回首页（触发先滚后聚焦）
  sleep 2
  adb -s "$D" shell dumpsys meminfo com.redtv.tv | grep -E "^  Dalvik Heap" | awk -v i=$i '{print "round"i" alloc="$8}' | tee -a impl1/rounds.txt
done
# 播放循环 5 次：详情按【下】到"开始播放"→ ENTER → sleep 25 → BACK（收播放器）→ BACK（回首页）
adb -s "$D" shell input keyevent 20
adb -s "$D" shell uiautomator dump /sdcard/p.xml >/dev/null
adb -s "$D" shell cat /sdcard/p.xml | tr '>' '\n' | grep 'focused="true"' | head -1   # 校准：确认焦点在开始播放上才按 ENTER
adb -s "$D" logcat -d > impl1/logcat_round1.txt
grep -c "OutOfMemoryError\|FATAL EXCEPTION" impl1/logcat_round1.txt
adb -s "$D" shell pidof com.redtv.tv | tr -d '\r'   # 必须仍等于 PID0
```
`rounds.txt` 里每次动作后的 Dalvik alloc 逐行报出来——这条是给 #318 留的证据（"每次往返净留"），**不是**本工单验收项。

- [ ] **Step 7：焦点落地数（spec §10 第 3 项，逐项计数）**

从 logcat 的 `HomeFocus` 标签（`restore#N` / 冷启动那行汇总）+ `uiautomator dump` 的 focused 节点双路计数，逐项报落地数：
1. 深层卡（第 600+ 部）进详情再返回后焦点回位——**必测项**，跑 8 次详情往返，报 `x/8`
2. 冷启动续播卡高亮 + 焦点落地（`am force-stop` 后重启一次即可，不碰数据）
3. 「回到顶部」按钮命中（网格里出现该按钮 → 最右列按【右】落到它 → 按【确定】回顶）
4. 轮播按【上】进设置
5. 页头四项在首屏内可达（断网提示项本轮不制造：不给 app 单独断网，属另一路径，标记「未覆盖」而不是「通过」）

- [ ] **Step 8：三件状态提升（spec §10 第 4 项）**

深翻到底再回顶，检查：轮播**仍在离开那一页**（对帧比离开前后指示点）、最新入库横向行**仍在离开那一屏**（走到第 3 屏 → 下翻 → 上翻回顶 → 截图对比）。截图 + 一句结论落 `impl1/state-hoisting.txt`。

- [ ] **Step 9：时延与按键丢失**

冷启动到首帧（`am start -W` 的 `TotalTime` 连测 3 次取中位）+ 630 拍期间 logcat 里有无 `Input dispatching timed out` / ANR。组合数从 876 降到 ~72，预期变好，**实测为准**。

- [ ] **Step 10：收工核对 + 汇总行落盘**

```bash
echo "ROUND=impl1-ld version=<versionName> device=雷电/API28 round=1 floorKB=<末态Dalvik> limitKB=12288 deepFocus=<x/8> coldFocus=<y> oom=<n> anr=<n>" >> impl1/SUMMARY.txt
```
三项读数（待查/已看完/接口数）与起手一致；`ls -la impl1` 扫 0 B 截图。

---

## Task 8：`redtv_atv` 模拟器设备轮（Android 14）— 第二轮

**Files:** 取证落 `../.test/qa-20261016-bug2/impl2/`

R6 要求两台不同 API 级别各一轮（memory #17：同一段焦点代码在 Android 14 一直对、Android 9 悬空）。

- [ ] **Step 1：起模拟器 + 身份断言**

```bash
# 启动参数按记忆 reference-emulator-tv；端口须现场确认，不许沿用上一轮的
adb devices
E=<emulator-5554 之类当场读到的>
adb -s "$E" shell getprop ro.build.version.release > impl2/identity.txt
adb -s "$E" shell cat /proc/sys/kernel/random/boot_id >> impl2/identity.txt
```
预期：release=14。**Android 14 的 meminfo 列序可能与 Android 9 不同**——先 `dumpsys meminfo com.redtv.tv | grep "Dalvik Heap"` 打印一行核对 `$8` 是不是 HeapSize/HeapSize 再定列号，不许照抄 `trail.sh` 的列。

- [ ] **Step 2：装机 + 底座曲线**

同 T7 Step 2/3，脚本参数一致（14 批 × 45 拍），落 `impl2/bug2_impl2_trail.txt`。预期末态 Dalvik ≤ 12,288 KB；Android 14 位图同样在 native heap，量级应与 T7 同档。

- [ ] **Step 3：焦点落地数**

同 T7 Step 7 的五项，逐项计数落 `impl2/SUMMARY.txt`（格式同 Step 10）。这一轮**必须**与 T7 交叉比对：任何「14 对 9 悬空」的项都要单独列出并写清判据（这是本轮最有价值的产出）。

- [ ] **Step 4：三件状态提升 + 时延**

同 T7 Step 8/9。两轮耗时差要报（迁移首轮耗时须与二轮对照的既有纪律）。

---

## Task 9：负向对照 + 复原核对

**Files:** 临时改 `HomeScreen.kt` 一行，跑完必须复原

spec §10 第 5 项 / memory 硬要求：PASS 必须配负向对照——拆掉被验的那条逻辑，断言要变红，否则测的就不是它。

- [ ] **Step 1：摘掉 `scrollToItem` 那一行**

`HomeScreen.kt` T5 的恢复循环里，把
```kotlin
            if (target != null) homeListState.scrollToItem(target)
```
改成
```kotlin
            // NEGATIVE-CONTROL: scrollToItem 被摘掉，深层卡的 T9 Step 2 断言必须变红
```
（只注释掉，别删语句，复原时最小 diff。）

- [ ] **Step 2：在雷电重跑「深层卡返回后焦点回位」5 次**

```bash
bash ./gradlew --offline :app:assembleRelease
adb -s "$D" install -r app/build/outputs/apk/release/app-release.apk
```
预期：深层卡（第 600+ 部）的往返**焦点回位失败**（`restore#… req=<异常类名>` 或 8 次全落空），浅层卡仍可成功。若深层卡照样成功——说明"先滚后聚焦"这条被验逻辑根本没起作用（可能它已被别的重试兜住），**回 T5 重审，不许直接宣布通过**。

- [ ] **Step 3：复原 + 包一致性核对**

```bash
git checkout app/src/main/java/com/redtv/tv/feature/home/HomeScreen.kt
git status --porcelain   # 必须只剩未跟踪的取证件
bash ./gradlew --offline :app:assembleRelease
md5sum app/build/outputs/apk/release/app-release.apk
adb -s "$D" shell md5sum /data/app/…/base.apk   # 路径当场读，或用 dumpsys package 的 codePath 定位
```
预期：磁盘包 md5 与 T6 Step 3 记录一致（同名源码两次构建的 md5 **可以**不同——这条只能作为辅助；以「本机 md5 == 设备 base.apk」为硬判据，并按 memory 在报告里注明）。装回磁盘包，设备状态回到交付态。

- [ ] **Step 4：负向对照取证落盘**

`impl1/negative-control.txt`：变异点、跑了几次、几次失败、logcat 片段行号。

---

## Task 10：收工——文档、记忆更正、用户放行

- [ ] **Step 1：`RELEASES.md` 记一笔（不打版）**

在最新条目下追加 BUG-2 段落：改动范围（3 文件）、底座实测（两台 × 末态 KB × 对照改造前 55,536 KB）、焦点落地数、APK 字节增量、明确「未 bump 版本号、未 push」。

- [ ] **Step 2：更正两条记忆（旧裁定已作废，必须改否则下轮照旧规范办事）**

1. `…\memory\reference-tv-grid-layout.md`：把「手动 Row/Column 嵌套、每批 60 张、触底自动续批」改成**已落地**的新事实（整页一个 `LazyColumn`；网格每 4 张一行一个 item；`LazyListState` + `rememberSaveable(saver=LazyListState.Saver)` 存滚动位；焦点恢复必须**先滚后聚焦**、只认焦点事件；`showBackToTop` 用 item 下标常数），并把「⚠️ 待批准」的措辞改成落地事实 + commit。
2. `…\memory\MEMORY.md` 第 10 行索引同步。
3. 补一条新事实进同一文件（若实测出差异）：foundation 1.6.1 没有 `rememberLazyListState`、`rememberPagerState` 每次重组重供 `pageCount`。

- [ ] **Step 3：工单收口 + 交回用户**

`#314` 标 completed；`#318`（每次往返净留 2.4–3.2MB）保持 pending，并附本轮采到的「每次往返净留」实测数。**打版走 R7：只在用户当场放行时才 bump versionName**。

> 【2026-10-19 更正，执行计划本身不动】`#318` 已结案：雷电同进程 16 轮播放往返 + 6 轮不开播对照实测**每轮净留 Dalvik +9.8KB / PSS +114~159KB**，「2.4–3.2MB/次」是短窗把"开一次播放器常驻 ~9.8MB"均摊出的假斜率。证据与未证明点见 `docs/superpowers/specs/evidence/2026-10-19-bug2-slope/README.md`。

---

## 与 spec 的四处偏差（实现以本节为准，须向用户报知）

| # | spec 原文 | 实际更正 | 为什么 |
|---|---|---|---|
| ① | §4 item 清单只列了「app 标题 / 轮播 / 继续观看 / 最新入库 / 全部影视标题」 | 断网 `NoticeBanner` 也在滚动容器内（`HomeScreen.kt:339-344`），必须是一个 item；`headerItemCount` 加 `hasOfflineNotice` 参数 | 漏一项则整个下标映射偏移一格，深层卡必滚错行；UI 不变要求它继续随页滚 |
| ② | §4 写 `contentPadding = 横向24 / 底部40` | 只给 `PaddingValues(bottom = 40.dp)`，横向 24dp 仍由各 item 自带 | 每个区块内层已写死 24dp（memory #16 的双重缩进同款坑），contentPadding 再给一遍就变 48dp |
| ③ | §6/§11 把 `ContinueWatchRow` 归到 `Components.kt` | 它是 `HomeScreen.kt:618` 的 `private` composable，改动落在 HomeScreen | 落点写错会让实现者去 Components 找一个不存在的函数 |
| ④ | §6 写 `bannerPagerState.snapToPage(lastBannerPage)` | foundation **1.6.1 没有 `snapToPage`**（1.7 才加）。改用 suspend `scrollToPage(lastBannerPage, 0f)`，包在无副作用的 `LaunchedEffect` 里 | 已用 `javap` 核实（见下节「foundation 1.6.1 已核实签名」）。照 spec 写会直接编不过 |

## 风险登记（照 spec §9 + 本轮新增）

| 风险 | 处置 |
|---|---|
| 冷启动时「继续观看」那张卡不在首个视口内 → 未组合 → 抢焦循环 30 次全抛异常 | T7 Step 7 第 2 项实拍：改造前后各拍一张冷启动首屏，目视确认续播卡在不在屏上。若因 Lazy 掉出组合，**高亮也一并画不出**——但那张卡本就不可见，观感等价；焦点则退回已上线的【确定】接管（FOCUS-4 兜底）。要改结构（给冷启动也先滚）会顶掉轮播＝UI 变化，**必须回 spec 请示用户**，不许自行加滚动 |
| 屏外项未组合 → `requestFocus` 抛异常（当年弃用 Lazy 的裁定理由） | 先滚后聚焦 + 保留重试环 + 只认焦点事件 + T9 负向对照 |
| 跨 API 级别差异（14 对、9 悬空） | T7/T8 两台各一轮，Step 3 强制交叉比对 |
| 静默刷新后焦点键→下标错位 | 与改造前同风险（换数据同样让 `focusMod` 键失配），不新增处理；T7 Step 6 覆盖「看完一集回首页」 |
| 回顶按钮出现时机与旧版不一致 | 常数化判据 `BACK_TO_TOP_AFTER_ITEMS`，设备轮对帧调常数，不改判据结构 |
| 首屏/按键时延回归 | T7 Step 9 + T8 Step 4 实测 |

## foundation 1.6.1 已核实签名（`javap` 直读 `androidx.compose.foundation_foundation-1.6.1.aar` 里的 `classes.jar`，不靠记忆）

计划里所有对 Lazy / Pager API 的调用都限定在这张表内。表外的写法**一律视为编不过**——`LazyVerticalGrid` 的 `rememberLazyGridState`、1.7 的 `snapToPage`、1.5 之前的重载都不在本项目版本里。

| API | 1.6.1 实际签名 | 本计划用法 |
|---|---|---|
| `LazyListState` 构造 | `LazyListState(int firstVisibleItemIndex, int firstVisibleItemScrollOffset)`（公开、非 suspend） | T4 Step 3 的 fallback 初值 `LazyListState(0, 0)` |
| `rememberLazyListState` | **不存在**（1.7 才加） | 不许出现；一律显式构造或 `rememberSaveable(saver = LazyListState.Saver)` |
| `LazyListState.Saver` | `LazyListState$Companion` 上的 `getSaver()`，`SaveableStateHolder` 兼容 | T4 Step 3 的 `rememberSaveable(saver = LazyListState.Saver) { LazyListState(0, 0) }` |
| `firstVisibleItemIndex` / `firstVisibleItemScrollOffset` | 公开属性（非 suspend 可读） | T4 Step 6 回顶判据、T4 Step 4 触底续批改判据 |
| `scrollToItem(index, offset)` | `suspend`，`offset` 有默认值 0 | T5 恢复循环里先滚；在 `LaunchedEffect` 内直接调 |
| `animateScrollToItem(index, offset)` | `suspend` | 本计划**不用**（焦点恢复要确定性落位，动画中途被下一拍打断会误判） |
| `PagerState` 跳页 | 只有 suspend `scrollToPage(int page, float pageOffset)` 与 `animateScrollToPage(int, float, AnimationSpec)`；**没有 `snapToPage`** | T3/T4 轮播兜底用 `scrollToPage(lastBannerPage, 0f)`（见「与 spec 的四处偏差」④） |
| `rememberPagerState(pageCount, offset, defaultPage)` | `rememberPagerState(int pageCount, float offset = 0f, defaultPage: Function0<Integer> = { 0 })`，`pageCount` 是 lambda、每次重组重新提交 | T3 Step 2 提到 `HomeScreen` 层，`pageCount = { state.featured.size }` |
| `ScrollState` 构造 | `ScrollState(int value)`（普通 `remember`，非 saveable） | T2 两处横向行的 `hScrollState` 持有方式（**故意不用 `rememberSaveable`**：今天详情往返本就不保留横向位，保留＝偷改功能） |

> 复核方式（换版本时重跑，别照抄本表）：解出 `classes.jar` 后用
> `/c/Program Files/Eclipse Adoptium/jdk-17.0.20.101-hotspot/bin/javap -classpath <jar> androidx.compose.foundation.lazy.LazyListState`
> 及 `... androidx.compose.foundation.pager.PagerState` 打印 public 成员。

