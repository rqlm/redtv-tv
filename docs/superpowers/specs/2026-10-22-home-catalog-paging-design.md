# 首页「全部影视」目录 Paging 3 改造 — 设计文档

日期：2026-10-22　驱动文件：`D:\Users\Desktop\RedTV_Optimization_Implementation_Plan.docx` §4.1（+ §4.2 作前置）
基线：HEAD `150e3ec`（v0.4.72-offline / versionCode 76，== 交付包）
状态：**待用户确认门**，未批准前不动产品代码

> 本文所有行号均为当场实读 HEAD 所得，未做推测。框架行为均引自**将要引入的那个版本**（paging 3.2.1）的官方 sources.jar / AAR，不是记忆。

---

## 1. 目标与非目标

### 目标

1. **去掉 1500 条硬上限造成的静默截断**。现状 `CatalogWindow.LIMIT = 1500`，触顶只写一行 `Log.w`（`LocalRepository.kt:117`），表头「全部影视 (N部)」跟着少报——用户看到的是"片库少了"，没有任何界面线索。
2. **卡面重字段（title / cover_url / year / category）只在滚到的窗口内驻留**，内存上界由 `PagingConfig.maxSize` 钉住，不再随片库增长。
3. **行为与观感一字不改**：焦点恢复、先滚后聚焦、回顶按钮、行间【左】出口、轮播/最新入库按【下】落进网格首行首张、已看完过滤——全部保持现状语义（AGENTS.md 硬约束：功能不变 + UI 不变）。

### 非目标（本轮明确不做）

- **不动界面**（用户 2026-10-22 裁定）：不加"加载中/已加载全部"提示条、不做触顶可见化、不改卡片样式与文案、不改表头文案格式。
- **不改 Room schema**：不加索引、不 bump DB version、不写迁移、不动 `app/schemas/`。（加索引就要 version 3 + Migration + 新 schema json，与"小步可回滚"冲突；现状排序是全表 filesort，879 行量级不构成瓶颈。）
- **不动** featured / latest / continueWatch 三栏的数据路径与过滤口径。
- **不拆 HomeScreen.kt**、不做 §4.4/§4.5/§5 的分层搬迁与 DI 改造（R-4=A 已裁：不拆 PlayerScreen、不单开重构轮；同一口径适用于此）。
- **不引入** Hilt/Dagger、不拆 Gradle 模块。

---

## 2. 裁定表（用户已确认，实现者不得改判）

| # | 裁定 | 出处 |
|---|---|---|
| D1 | 首页「全部影视」走 Paging 3 全量改造 | 2026-10-22 用户两轮选择（第二轮在看到焦点恢复承重证据后仍选 Paging） |
| D2 | **先出设计再确认**，批准前不动产品代码 | 2026-10-22 用户原话选项 |
| D3 | 本轮**不动界面** | 2026-10-22 用户原话选项 |
| D4 | 刷新入口统一（方案 §4.2）作为本项**前置**，独立提交 | 方案 §6 阶段 2 顺序 |
| D5 | 硬约束：功能不变 + UI 不变 | AGENTS.md |
| D6 | 设备轮**只用雷电**（`25060RK16C` / Android 9 / API 28），atv 读数作废 | 记忆 2026-10-19 重申 |
| D7 | 不 push、不打 tag、是否打版由用户当场放行 | AGENTS.md + 交付态口径 |
| D8 | 禁跑 `connectedAndroidTest`（会清空并卸载包，护片库）；真 SQL 判据走"预置库副本 + node:sqlite 离线验真" | 记忆 `reference-room-instrumentation-testing` |

---

## 3. 现状取证

### 3.1 依赖 `allVideos` 的 7 处落点（全部实读）

| # | 位置 | 用途 | 真正需要什么 |
|---|---|---|---|
| 1 | `HomeGrid.kt:53` | `hasGrid = state.allVideos.isNotEmpty()`（页头项数算术的一个开关） | **有序 id 列表**（是否为空） |
| 2 | `HomeRailFocus.kt:64` | 轮播/最新入库按【下】落进网格：`GRID_PREFIX + allVideos.first().id` | **第一个 id** |
| 3 | `HomeScreen.kt:351` | 返回首页焦点恢复：`HomeGrid.focusKeyToRowItem(key, snapshot.allVideos, headerCount)` | **id → 行号** |
| 4 | `HomeScreen.kt:545` | `rowCount = HomeGrid.gridRowCount(state.allVideos.size)` | **总条数** |
| 5 | `HomeScreen.kt:644/650` | 表头可见性 + 文案 `全部影视 (${state.allVideos.size}部)` | **总条数** |
| 6 | `HomeScreen.kt:666` | `VideoGridRow(videos = HomeGrid.rowSlice(state.allVideos, rowIndex), …)` | **卡面数据（title/cover/year/category）** ← 唯一一处 |
| 7 | `HomeScreen.kt:767` | 回顶按钮按【左】回那一行：`focusKeyToRowIndex(lastFocusedKey, snapshot.allVideos)` | **id → 行号** |

**关键结论**：7 处里**只有第 6 处**需要重字段，其余 6 处只需要「一份有序的 id 列表」。这决定了方案形状（§4）。

配套纯函数（`HomeGrid.kt`）：`COLUMNS=4`(:28)、`GRID_PREFIX="grid-"`(:31)、`headerItemCount`(:41)、`headerFlags`(:50)、`gridRowCount`(:57)、`rowItemIndex`(:60)、`rowSlice`(:72)、`focusKeyToRowItem`(:81)、`focusKeyToRowIndex`(:98)。
焦点恢复判决（`HomeFocusRestore.kt`）：`CardGone`(:20)、`NeverComposed`(:23)、`NEVER_COMPOSED_STREAK=2`(:32)、`decide`(:34)；`target == null -> CardGone`(:45)。

### 3.2 内存量级（口径与出处）

- 字段长度由预置库 `assets/redtv.db` 实查：title 均长 4、cover_url 均长 69（max 86）、category 2、year 3。
- 单条 `VideoBriefDto` 常驻量 ≈ **300 B**（ART 对象布局**估算**，非 dump 实测）。
- 推算：879 部 ≈ **0.26 MB**；触顶 1500 ≈ 0.44 MB；6000 部 ≈ 1.8 MB。
- 对照已实测量级：首页网格全组合 Dalvik 底座 **55.5 MB**（BUG-2 R20）、开一次播放器常驻 **+9.8 MB**（#318 结案值）。
- **诚实结论**：目录列表本身**不是**内存问题的来源。本项的真实收益是①去掉静默截断②把上界从"随片库线性增长"变成"由 `maxSize` 钉住"，**不是**当前片库下能省出可观内存。

### 3.3 Paging 3.2.1 框架事实（源码级取证）

取自 `maven.aliyun.com/repository/google` 的 `paging-compose-3.2.1-sources.jar`（15,415 B 未压缩，仅 3 个 .kt）与 `paging-common-3.2.1-sources.jar`：

1. **`itemSnapshotList` / `peek()` 不触发加载**——`LazyPagingItems.kt:113-118` 注释原文："accessing the items in a list will not trigger any loads. Use [get] to achieve such behavior"；`:139-142` `get(index)` 内 `pagingDataDiffer[index] // this registers the value load`。
   ⇒ 若按 `itemSnapshotList` 读卡片，**永远不会追加页**，网格滚过首屏就全是空的。这是本次改造最容易踩死的一坑。
2. **3.2.1 没有 `LazyListScope.items(lazyPagingItems)` 扩展**——sources.jar 只有 `LazyFoundationExtensions.kt`(84 行，只有 `itemKey`/`itemContentType`)、`LazyPagingItems.kt`、`PagingPlaceholders.kt`；AAR classes.jar 亦无对应 `*ExtensionsKt`。该 API 是后续版本才有。
   ⇒ 3.2.1 的官方口径本就是 `items(count = …) { lazyPagingItems[i] }`，**与本项目「整页一个 LazyColumn、4 张卡一行、一个 item 一行」的 BUG-2 底座天然吻合**，不需要改用 `LazyVerticalGrid`。
3. **`PagingConfig` 约束**（`PagingConfig.kt`）：`:137` 关占位则 `prefetchDistance` 必须 > 0；`:144` `maxSize != UNBOUNDED` 时必须 `maxSize >= pageSize + 2*prefetchDistance`；`:92` `initialLoadSize` 默认 `pageSize * 3`。
4. **占位（placeholders）要成立必须给总数**：`LoadResult.Page` 需带 `itemsBefore` / `itemsAfter`，否则 Paging 不知道列表总长，`get(far index)` 会越界。
5. **`collectAsLazyPagingItems` 以 flow 实例为 `remember` 键**（`LazyPagingItems.kt:269` `remember(this)`）。
   ⇒ pager flow **必须是 ViewModel 的 `val` 属性**；写成 `get()` 计算属性会每次重组新建 flow → `LazyPagingItems` 反复重建 → 无限重载。
6. **兼容性已核**：`paging-compose` AAR `minSdkVersion=21`、`paging-runtime` AAR `minSdkVersion=14`；项目 `compileSdk=34 / minSdk=21 / targetSdk=34`（`app/build.gradle.kts:51,55,56`）、`kotlinCompilerExtensionVersion=1.5.8`(:102)。
7. **构件可获取**：`paging-compose / paging-runtime-ktx / paging-runtime / paging-common` 的 3.2.1 pom/aar 在阿里云 google 镜像全部 HTTP 200。原始体积：paging-common.jar 721,015 B、paging-runtime.aar 79,324 B、paging-compose.aar 28,648 B、paging-runtime-ktx.aar 2,114 B。
   ⇒ 本地 gradle 缓存当前**没有** `androidx.paging`，**首次构建必须去掉 `--offline`** 填缓存，之后恢复 `--offline`。
8. **不需要 `room-paging`**：本设计的 `PagingSource` 是自研的（基于已知 id 列表），不走 Room 的 `PagingSource` 工厂。

---

## 4. 方案抉择

### 方案 A（推荐）：id 列表为「序 / 滤 / 计数」权威，Paging 只供卡面

一句话：**目录的"顺序、条数、谁被过滤掉"仍然是一份全量 `List<Long>` 说了算；Paging 只负责把这批 id 对应的卡面按窗口取回来。**

- 顺序与条数：`List<Long>` 全量驻留，879 条 ≈ 30 KB 量级、6000 条 ≈ 200 KB 量级（`ArrayList<Long>` 装箱**估算**），比卡面列表小一个数量级。
- 卡面（title/cover_url 等）：`PagingData<VideoBriefDto>`，只在窗口内驻留，上界 = `maxSize`。

### 方案 B（否决）：Room `PagingSource` + 已看完过滤下推 SQL + rank 查询定行号

三个硬障碍：

1. **口径分叉**。85% 看完判据要在 SQL 里重写一遍。`WatchProgressRules.kt:4-6` 的注释写明"做成纯函数是为了让『看完』这个口径在首页过滤和设置页列表里只有一份实现"；`:42-44` 又写明 DEF-Q2B 的缺陷形态正是"某一栏漏过"。下推 SQL 等于把单一判据劈成两半，且此后每次改判据都要同时改两种语言。
2. **rank 谓词极易写错**。要把"排在这条前面的有多少行"表达成 SQL，得对 `ORDER BY category ASC, create_time DESC, id DESC`（混合升降序）+ `category` 可空（SQLite 里 NULL 排最前）手工展开成 OR/AND 三段式，错一个分支焦点就落到别的行。
3. **API 21 的 SQLite 不支持行值比较**。`(a,b,c) < (x,y,z)` 需 SQLite 3.15+，而 API 21 自带 3.8.4.3 ⇒ 只能走第 2 条的手工展开，没有简写退路。

另外 B 会污染 `CardGone` 语义：`HomeFocusRestore.kt:45` 的 `CardGone` 现在含义是"这张卡真的不在目录里了（被删/被过滤）"；B 之下"页还没加载"也会算不出行号，两种原因混在一起，焦点恢复的判决就不可解释了。

**结论：走 A。** A 让 §3.1 的 6 处依赖**几乎零改动**（只把入参类型从 `List<VideoBriefDto>` 换成 `List<Long>`），把改动面压在第 6 处（卡面）与数据层。

---

## 5. 五处承重依赖的逐条落法

### ① `gridRowCount(allVideos.size)` 的行数来源（`HomeScreen.kt:545`）

- **新落法**：`rowCount = HomeGrid.gridRowCount(state.catalogIds.size)`。
- **为什么不变**：`catalogIds` 是过滤后的**全量** id 列表，长度与今天的 `allVideos.size` 逐条相等（同一 SQL 序 + 同一过滤判据），且**同步可得**——不必等 Paging 首页返回，首帧就能画出正确行数。
- **不能用 `lazyPagingItems.itemCount / 4`**：它在 refresh 完成前是 0，会让首帧行数塌成 0，焦点恢复直接判 `NeverComposed`。

### ② `rowSlice(allVideos, rowIndex)` 的按行取卡（`HomeScreen.kt:666`）

- **新落法**：`HomeGrid.rowSlice` 改收 `List<Long>`，返回该行的 4 个 **id**；卡面在行内容里按窗口取：
  ```kotlin
  val rowIds = HomeGrid.rowSlice(state.catalogIds, rowIndex)          // List<Long>，永远 4 个（末行可能不足）
  val cards = rowIds.mapIndexed { c, id ->
      lazyPagingItems[rowIndex * COLUMNS + c] ?: VideoBriefDto.placeholder(id)   // get() 才注册加载
  }
  VideoGridRow(videos = cards, …)                                      // 签名一字不改
  ```
- **`VideoGridRow` / `VideoCard` 零改动** ⇒ UI 组合树与今天完全一致。
- **必须用 `lazyPagingItems[i]`（`get`），不能 `peek`/`itemSnapshotList`**——见 §3.3-1。
- **未加载的那一格**：用 `VideoBriefDto(id, title="", year=null, category=null, coverUrl=null, episodeCount=0)` 顶位。`coverUrl=null` 走 `AsyncImage` 既有的灰底占位（记忆里"加载失败只露灰底不露黑"就是这条路径），**不新增任何 UI 组件**，且只在"该行首次组合"的一帧内出现。
- **索引不漂移的硬保证**：`PagingSource` 每页返回的条数**必须等于**请求的 id 切片长度。`getBriefByIds`（`Daos.kt:155`）带 `status=1 AND deleted=0`，若某条在"取 id"与"取卡面"之间被打成墓碑就会少一条 ⇒ 该 id 一律补上面那个 placeholder DTO 顶上，绝不缩短页长。（今天同样的竞态下卡片会照旧显示、点进去由 FLOW-17 的"视频不存在"门禁兜底；补位比索引漂移严格更安全。）

### ③ `focusKeyToRowIndex` 的 id → 行号（`HomeScreen.kt:351`、`:767`）

- **新落法**：`HomeGrid.focusKeyToRowIndex(key, ids: List<Long>, columns)`，内部仍是 `ids.indexOfFirst { it == id }`（`HomeGrid.kt:98` 的口径原样保留，含"同 id 重复取第一个命中"，见 `:78` 注释）。
- **为什么不变**：id 列表是全量的，**与页加载状态无关**。所以：
  - 焦点键 `grid-<id>` 对目录里每一条都算得出行号 ⇒ **`CardGone` 的语义保持"这张卡真不在目录里"**，不会因为"页没加载"而误判。
  - `HomeFocusRestore.decide` 的六个出口（Landed/Yielded/KeyCleared/CardGone/NeverComposed/Retry）**一个都不用改**。
  - 先滚后聚焦照旧：`scrollToItem(rowItemIndex(headerCount, rowIndex))` 之后，目标行被组合 → `get()` 触发按锚点加载 → 卡面到位 → 抢焦成功。抢焦失败仍由既有 `NeverComposed`/`Retry` 循环承接（`NEVER_COMPOSED_STREAK = 2`）。
- **回归防护**：`HomeGridTest` / `HomeRailFocusTest` 现有用例全部保留，只换入参构造（`videos(n)` → `ids(n)`）；新增"ids 有 6000 条、目标在最后一行"的用例，钉住远行也算得出行号。

### ④ 表头 `全部影视 (N部)` 的计数来源（`HomeScreen.kt:650`）

- **新落法**：`state.catalogIds.size`。
- **顺带修掉的缺陷**：今天 N 最大只能是 1500（触顶即少报）；改造后 N == 过滤后的真实条数，**不再有上限**。
- **不动界面**：文案格式 `全部影视 (${n}部)` 一字不改（D3）。

### ⑤ 已看完过滤与分页共存

- **口径完全不动**：仍是"看到最后一集、且这一集看过 85%"（`WatchProgressRules.kt:15,22-24`），仍走 `hideFinishedInHome` 单一入口（`:47-52`），仍由 `HomeFinishedFilterTest` 逐栏钉住。
- **落法**：过滤发生在**取 id 的那一步**（内存里、分页之前），所以页大小不会漂移，`itemsBefore/itemsAfter` 与 `catalogIds` 的下标严格一致。
- **保持"只有一份判据"**：把 `hideFinished` 泛化成对"任何带 id + episodeCount 的东西"生效，`VideoBriefDto` 与新的 `CatalogKeyRow` 共用同一个实现：
  ```kotlin
  fun <T> hideFinishedBy(rows: List<T>, points: Map<Long, WatchPoint>,
                         idOf: (T) -> Long, episodesOf: (T) -> Int): List<T> =
      rows.filterNot { row ->
          val p = points[idOf(row)]
          p != null && isFinished(p.episodeIndex, episodesOf(row), p.positionSec, p.durationSec)
      }

  fun hideFinished(rows: List<VideoBriefDto>, points: Map<Long, WatchPoint>) =
      hideFinishedBy(rows, points, { it.id }, { it.episodeCount })
  ```
  ⇒ **不下推 SQL**，85% 判据仍然只有 Kotlin 一份（这正是方案 B 被否决的第一条理由）。
- `continueWatch` 仍不进这道过滤（2026-10-18 裁定，`WatchProgressRules.kt:45,55-62`）。

---

## 6. 实现骨架

### 6.1 DAO（`Daos.kt`）

```kotlin
/** 目录键：只要 id + 判"看完"要用的集数，不带 title/cover —— 全量取回也只有几十 KB */
@Query("""SELECT v.id AS id,
    IFNULL((SELECT MAX(l.episode_index) FROM tb_play_line l WHERE l.video_id = v.id AND l.deleted = 0), 0) AS episodeCount
    FROM tb_video v WHERE v.status = 1 AND v.deleted = 0
    ORDER BY v.category ASC, v.create_time DESC, v.id DESC""")
suspend fun getCatalogKeys(): List<CatalogKeyRow>
```

- **新增 `v.id DESC` 兜底排序键**（方案 §4.1 步骤 3）：现状 `Daos.kt:142` 是 `ORDER BY v.category ASC, v.create_time DESC`，同 `create_time` 的条目顺序不确定；分页之下顺序漂移会直接表现为"翻页看到重复卡/漏卡"，所以必须钉死。
- **旧 `getCatalogBrief(limit)`（`:139-143`）删除**（去死代码，符合优化指令）。
- **卡面复用既有 `getBriefByIds`（`:155`）**，不新增查询；返回顺序不保证，调用方按入参 id 序重排（该函数 `:154` 注释已写明这条约定）。

### 6.2 DTO（`Dtos.kt`）

```kotlin
data class HomeScreenDto(
    val featured: List<VideoBriefDto> = emptyList(),
    val latest: List<VideoBriefDto> = emptyList(),
    val continueWatch: List<ProgressItemDto> = emptyList(),
    val catalogIds: List<Long> = emptyList()      // 取代 allVideos：已过滤已看完、已按目录序
)
```

`HomeUiState.allVideos`（`HomeContract.kt:12`）→ `catalogIds: List<Long>`。

### 6.3 Repository（`LocalRepository.kt`）

```kotlin
suspend fun getHomeScreen(): Result<HomeScreenDto> = ioResult("getHomeScreen") {
    …featured / latest / progresses / watched 均照旧…
    WatchProgressRules.hideFinishedInHome(
        HomeScreenDto(featured = …, latest = …, continueWatch = …,
                      catalogIds = WatchProgressRules.hideFinishedBy(
                          db.videoDao().getCatalogKeys(), watched, { it.id }, { it.episodeCount }
                      ).map { it.id }),
        watched
    )
}

/** 分页取卡面：按入参 id 序重排；查不到的（期间被打成墓碑）由调用方补占位，页长绝不缩短 */
suspend fun catalogCards(ids: List<Long>): List<VideoBriefDto> =
    if (ids.isEmpty()) emptyList()
    else briefByIds(ids).let { byId -> ids.mapNotNull { byId[it]?.toDto() } }
```

- `catalogBriefs()`（`:115-119`）与其 `Log.w` 触顶告警一并删除；`CatalogWindow`（含 `LIMIT`/`isTruncated`）与 `CatalogWindowTest` 成为死代码（见 §11 O4）。
- **新守卫取代旧守卫**：旧守卫钉的是 `LIMIT == 1500`；新守卫钉的是"首页目录条数 == `countActive()`（`Daos.kt:165`）减去已看完条数"——这条比原来强，因为它同时钉住了"不截断"和"过滤没多杀"。

### 6.4 HomeViewModel（含方案 §4.2 的统一刷新入口）

```kotlin
private val catalogRefreshMutex = Mutex()
private val _catalogIds = MutableStateFlow<List<Long>>(emptyList())

/** 必须是 val 属性：collectAsLazyPagingItems 内 remember(this) 以 flow 实例为键（§3.3-5） */
val catalogPager: Flow<PagingData<VideoBriefDto>> = _catalogIds
    .distinctUntilChanged()                                   // ids 没变就不重建，避免每次回前台把窗口打回第 0 页
    .flatMapLatest { ids ->
        Pager(CatalogPagingConfig) { CatalogIdPagingSource(ids, repository) }.flow
    }
    .cachedIn(viewModelScope)

private suspend fun refreshCatalog(showLoading: Boolean) {
    catalogRefreshMutex.withLock {
        if (showLoading) _uiState.update { it.copy(isLoading = true, isInitializing = false, errorMessage = null) }
        repository.getHomeScreen()
            .onSuccess { data ->
                _uiState.update { old -> old.copy(
                    isLoading = false, featured = data.featured, latest = data.latest,
                    catalogIds = data.catalogIds,
                    continueWatch = data.continueWatch,          // ⚠️ 见下
                    errorMessage = null) }
                _catalogIds.value = data.catalogIds
            }
            .onFailure { e -> … showLoading 才写 errorMessage，静默失败保留现画面 … }
    }
}

fun loadHome() = viewModelScope.launch { refreshCatalog(showLoading = true) }
fun quietRefresh() = viewModelScope.launch { refreshCatalog(showLoading = false) }
```

> ⚠️ **对外部方案 §4.2 骨架的一处纠偏（必须照本节做）**：方案给的骨架在 `onSuccess` 里**不写 `continueWatch`**，而现状 `loadHome()`（`HomeViewModel.kt:164`）是写的、`quietRefresh()`（`:184`）是不写的（`:183` 注释："不覆盖 continueWatch：刚上报的进度由常驻 Flow 先到，旧快照压回去就是续播卡片闪回"）。照抄骨架会**改掉 loadHome 的既有语义**，违反 D5。
> **落地口径**：统一入口要保留两者的差异——`refreshCatalog(showLoading=true)` 写 `continueWatch`（== 今天 loadHome 的行为），`showLoading=false` **不写**（== 今天 quietRefresh 的行为）。实现上把 `continueWatch` 的写入挂在 `showLoading` 上，并在 KDoc 里写明这条不对称是既有口径、不是疏漏。

### 6.5 CatalogIdPagingSource（新增，约 40 行）

```kotlin
private class CatalogIdPagingSource(
    private val ids: List<Long>,
    private val repository: LocalRepository
) : PagingSource<Int, VideoBriefDto>() {

    override fun getRefreshKey(state: PagingState<Int, VideoBriefDto>): Int? =
        state.anchorPosition?.let { maxOf(0, it - state.config.initialLoadSize / 2) }

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, VideoBriefDto> {
        val start = (params.key ?: 0).coerceIn(0, ids.size)
        val end = minOf(start + params.loadSize, ids.size)
        val slice = ids.subList(start, end)
        val byId = repository.catalogCards(slice).associateBy { it.id }
        // 页长必须 == slice.size：查不到的补占位，否则 Paging 的下标算术会整体漂移（§5②）
        val data = slice.map { byId[it] ?: VideoBriefDto.placeholder(it) }
        return LoadResult.Page(
            data = data,
            prevKey = if (start > 0) maxOf(0, start - params.loadSize) else null,
            nextKey = if (end < ids.size) end else null,
            itemsBefore = start,                 // 占位成立的前提（§3.3-4）
            itemsAfter = ids.size - end
        )
    }
}
```

### 6.6 配置取值

```kotlin
private val CatalogPagingConfig = PagingConfig(
    pageSize = 40,                 // 10 行
    initialLoadSize = 120,         // 30 行（== 官方默认 pageSize*3）
    prefetchDistance = 40,         // 提前 10 行取
    enablePlaceholders = true,     // 必须 true：远行 get() 才不越界，焦点恢复才能跳到任意行
    maxSize = 400                  // 内存上界；约束 maxSize >= pageSize + 2*prefetch = 120 ✓
)
```

`maxSize = 400` ⇒ 卡面常驻上界 ≈ 400 × 300 B ≈ **0.12 MB**（估算），且**片库涨到 6000 部也不变**。
代价：当前 879 部 > 400，滚到底会丢远页，回滚时那一格先露灰底再补上（一帧量级）。若不接受，改 `maxSize = 1200`（当前片库不丢页，但内存≈现状、上界抬到 0.36 MB）。见 §11 O1。

### 6.7 依赖（`app/build.gradle.kts`）

```kotlin
implementation("androidx.paging:paging-runtime-ktx:3.2.1")
implementation("androidx.paging:paging-compose:3.2.1")
```

- **不加 `room-paging`**（§3.3-8）。
- 版本 3.2.1 与 Compose BOM 2024.02.00 / compose-compiler 1.5.8 同期，不触发 Compose/Lifecycle 连带升级（方案 §9-5：不整套升级）。
- **首次构建去掉 `--offline`** 填缓存，之后恢复 `bash ./gradlew --offline …`。
- **体积必须实测报数**：APK 现为 8,141,785 B。R8 后净增待测（预估 150–350 KB，**未实测，不得当结论引用**）；出包后当场 `ls -l` 前后对比写进 RELEASES.md。
- **R8 风险**：`paging-compose` AAR 内**没有** `proguard.txt`（实测解包只有 AndroidManifest/R.txt/classes.jar/public.txt/res）。所以**必须用 `assembleRelease` 的包在雷电上验翻页**，只验 debug 不算过。

---

## 7. 风险与对策

| # | 风险 | 对策 | 判据 |
|---|---|---|---|
| R1 | 用 `peek`/`itemSnapshotList` 读卡片 → 永不追加页，滚过首屏全空 | 一律用 `lazyPagingItems[i]`（`get`） | 单测 + 设备轮"连按【下】40 次仍有卡" |
| R2 | pager flow 写成计算属性 → `remember(this)` 失效 → 无限重载 | 必须是 VM 的 `val` 属性 | 设备轮 logcat 里 Paging 加载次数有界 |
| R3 | 页长缩短 → 全局下标漂移（重复卡/漏卡/焦点落错行） | 缺卡补 placeholder，页长恒等于切片长 | JVM 单测：`load()` 返回 `data.size == slice.size`（含"墓碑插入"用例） |
| R4 | 静默刷新（回前台）重建 pager → 窗口打回第 0 页 | `_catalogIds.distinctUntilChanged()`；ids 未变不重建 | 单测：同 ids 二次刷新不产生新 PagingData |
| R5 | 焦点恢复到远行时卡面未加载 → 抢焦失败 | 占位 + `get()` 按锚点加载；既有 `NeverComposed`/`Retry` 承接 | 设备轮：进第 200 行某片详情→返回，焦点仍落回原卡 |
| R6 | `CardGone` 语义被"页未加载"污染 | 行号只从全量 `catalogIds` 算，与加载状态无关（§5③） | 单测：ids 含目标但页未加载 ⇒ 不是 `CardGone` |
| R7 | R8 后 Paging 反射/元数据被裁 → release 包网格空 | 用 release 包做设备轮；必要时补 keep 规则 | release 包设备轮通过 |
| R8 | `ORDER BY` 无兜底键 → 同 `create_time` 条目跨页重复/遗漏 | 新增 `v.id DESC`（§6.1） | 离线真 SQL 对照（§8.3） |
| R9 | APK 体积上涨 | 实测前后差并报数；不接受"预估"当结论 | `ls -l` 两个 APK + md5 |

---

## 8. 测试计划

### 8.1 JVM 单测（新增/改写）

- `HomeGridTest`：入参改 `List<Long>`；**新增**"6000 条、目标在最后一行"、"末行不足 4 张"、"同 id 重复取第一个"。
- `HomeRailFocusTest`：入参改 id 列表，六条既有断言逐条保留。
- `HomeFinishedFilterTest`：**新增** `hideFinishedBy` 对 `CatalogKeyRow` 的用例，与对 `VideoBriefDto` 的用例**判据必须同真同假**（钉住"只有一份判据"）。
- `HomeViewModelTest`：既有 15 条保留（含"静默刷新不用旧快照压掉常驻 Flow 的续播卡片"）；**新增** §4.2 的并发刷新用例（两次刷新同时触发不并行写回、静默失败保留旧画面）+ `continueWatch` 不对称写入的两条用例（loadHome 写 / quietRefresh 不写）。
- **新增** `CatalogIdPagingSourceTest`：页长恒等、`itemsBefore/itemsAfter` 算术、缺卡补占位、`getRefreshKey` 锚点、`prevKey/nextKey` 边界（start=0 / end=ids.size）。
- **新增** 目录条数守卫：`catalogIds.size == countActive() − 已看完条数`（取代 `CatalogWindowTest` 的 `LIMIT == 1500`）。

### 8.2 变异对照（每条新断言必须有牙，跑完立即还原并核 md5）

1. 把 `get()` 换成 `peek()` → 追加页断言必须变红。
2. 页长缩短（缺卡不补占位）→ 下标一致性断言必须变红。
3. 去掉 `distinctUntilChanged()` → 不重建断言必须变红。
4. `hideFinishedBy` 的 85% 判据改 80% → `HomeFinishedFilterTest` 必须变红。
5. `ORDER BY` 去掉 `v.id DESC` → 同 `create_time` 稳定性断言必须变红。
6. `refreshCatalog` 让 quietRefresh 也写 `continueWatch` → 续播闪回用例必须变红。

> 变异版**全绿就说明没测到被改的行为**，不许进包（记忆 `feedback-device-fix-acceptance-bar`）。变异前先删旧结果目录——编译失败不重写 XML，上一轮的 failures 会冒充证据。

### 8.3 离线真 SQL 验真（D8：禁跑 `connectedAndroidTest`）

用**预置库副本 + node:sqlite**（`platform-tools\sqlite3.exe` 亦可）跑三件事：

1. `getCatalogKeys()` 的 SQL 与旧 `getCatalogBrief(1500)` 的 SQL 在**同一份库副本**上取回**同集**（879 条时两者应完全相同）。
2. 加上 `v.id DESC` 后的顺序 == 不加时的顺序**或**差异仅限同 `create_time` 组内部（把差异条数与 ids 打出来，人工看一眼是不是同组）。
3. 目录条数 == `SELECT COUNT(*) FROM tb_video WHERE status=1 AND deleted=0`（`countActive`）减去按 85% 判据算出的已看完条数。

### 8.4 雷电设备轮（D6；报「版本×机型×轮次×落地数」）

每轮：`logcat -c` 起手 + 分段 `logcat -d`（按 pid 过滤）+ 成对截图带时间戳 + 汇总行落盘。**一台设备只跑一轮**；成对截图 md5 相同即判"按键没落地"，重跑。

| 轮 | 判据 |
|---|---|
| P1 | 冷启动首页：表头条数 == 库内活条数（与 `sqlite3` 直查对照）；焦点落在继续观看第一格 |
| P2 | 连按【下】≥60 次穿过首屏：卡片持续有内容（验 R1）；无重复卡、无漏卡 |
| P3 | 滚到**最后一条**：末行卡面完整、表头数字与实际条数一致（验"不截断"） |
| P4 | 进网格深处某片详情 → 返回首页：焦点落回原卡（验 R5，先滚后聚焦） |
| P5 | 回顶按钮：【右】可达、【左】回到进按钮那一行最右一张（验第 7 处依赖） |
| P6 | 轮播/最新入库按【下】落进网格首行首张（验 `HomeRailFocus`） |
| P7 | 退到后台再回前台（触发 quietRefresh）：滚动位置与焦点不被打回顶部（验 R4） |
| P8 | 已看完的剧不出现在网格（验 ⑤ 过滤未变）；继续观看栏仍显示它（2026-10-18 裁定） |
| P9 | **release 包**重跑 P1–P3（验 R7：R8 后仍工作） |
| P10 | 负向对照：装**旧包**跑同一套按键，确认判据在旧包上的读数（区分"本来就这样"与"改出来的"） |

内存读数（可选但建议）：`dumpsys meminfo` 取 Dalvik Heap Alloc，滚到底后与 HEAD 旧包同位置对照；Android 9 列序 `$3=Pss … $8=HeapAlloc`，**定列号前先打印一行核对**。

---

## 9. 实施顺序（每步独立提交、可回滚）

| 步 | 内容 | 提交粒度 |
|---|---|---|
| S0 | 方案 §4.2：`refreshCatalog(showLoading)` + Mutex 串行化（**保留 continueWatch 不对称口径**）+ 并发/时序单测 + 变异对照 | 1 个提交，UI 零变化，可单独发布 |
| S1 | 加 `CatalogKeyRow` + `getCatalogKeys()`（带 `v.id DESC`）+ `hideFinishedBy` 泛化；**不改 UI**；离线真 SQL 对照（§8.3） | 1 个提交 |
| S2 | `HomeScreenDto.catalogIds` / `HomeUiState.catalogIds` / `CatalogIdPagingSource` / VM pager / HomeScreen 接线 / 纯函数入参换 id；删 `allVideos` 全链路 | 1 个原子提交（拆开会编译不过） |
| S3 | 删 `CatalogWindow` + `CatalogWindowTest` + `catalogBriefs()` + `getCatalogBrief()`；加新条数守卫 | 1 个提交 |
| S4 | 全量验证（`assembleDebug` + `testDebugUnitTest` + `lintRelease` 只看 error=0）→ `assembleRelease` 出包 → 体积实测 → 雷电设备轮 P1–P10 | 证据落盘，**不打版** |
| S5 | `RELEASES.md` / `docs/PROJECT_GUIDE.md` 记录（含体积差、设备轮落地数、已知空窗行为） | 1 个提交 |
| S6 | 是否 bump 版本 / 打 tag：**等用户当场放行**（D7） | — |

---

## 10. 预期收益与代价（一句话结算）

- **修掉的真缺陷**：1500 条静默截断 + 表头少报（今天片库 879 部，离触顶还有 621 部的余量，但夜间采集在涨）。
- **得到的上界**：卡面常驻从"随片库线性增长"变成 `maxSize` 钉死（≈0.12 MB）。
- **当前片库下的内存收益**：**接近 0**（879 部本来只有 ≈0.26 MB）——§3.2 已量，不粉饰。
- **付出的代价**：新增 2 个依赖构件、APK 体积净增（待实测）、S2 那一次原子改动触及 7 处承重点、必须重跑一轮焦点设备轮。

---

## 11. 开放项（需用户拍板，未拍不动）

| # | 开放项 | 推荐 | 备选 |
|---|---|---|---|
| O1 | `maxSize` 取值 | **400**（内存上界 0.12 MB，当前片库滚到底会丢远页、回滚有一帧灰底） | 1200（当前片库不丢页，内存≈现状、上界 0.36 MB） |
| O2 | 未加载那一格的灰底占位算不算"动界面"（D3） | **不算**：复用同一个 `VideoCard`、走 `AsyncImage` 既有灰底、只在行首次组合的一帧内 | 算 ⇒ 需另找不引入空窗的方案（等于放弃 Paging 的窗口化，回到全量列表） |
| O3 | 删除 `CatalogWindow` + `CatalogWindowTest`（ZX-3 #185 的产物）是否放行 | **放行**：上限取消后二者是死代码，且新守卫（条数 == countActive − 已看完）比旧的 `LIMIT == 1500` 更强 | 保留 `CatalogWindow` 作常量容器（会留下无人调用的死代码） |
| O4 | S0（§4.2 刷新统一）是否单独发布 | **单独提交、可单独发布**（UI 零变化、风险最低，方案 §10 也建议它当第一张工单） | 与 S2 合并成一批（回滚粒度变粗） |

---

## 12. 与外部方案的分歧点（已按本项目裁定纠偏）

| 方案原文 | 本设计的处置 | 理由 |
|---|---|---|
| §4.1 "优先使用 Room + Paging 3，让 DAO 返回 `PagingSource`" | **不用 Room PagingSource**，用自研 id 列表 PagingSource | §4 方案 B 的三个硬障碍；且不需要 `room-paging` 依赖 |
| §4.1 "将已看完过滤移入分页目录的统一过滤流程" | **不下推 SQL**，过滤仍在分页之前的内存里、仍走 `WatchProgressRules` 单一判据 | 口径分叉风险；`WatchProgressRules.kt:4-6,42-44` 的设计意图 |
| §4.2 骨架 `onSuccess` 不写 `continueWatch` | **保留 loadHome 写 / quietRefresh 不写**的不对称 | 照抄会改既有语义，违反 D5（详见 §6.4 ⚠️） |
| §4.1 示例 DAO 用 `pagingActiveCatalog(): PagingSource<Int, VideoBriefRow>` | 改为 `getCatalogKeys(): List<CatalogKeyRow>` + 复用 `getBriefByIds` | 同上 |
| §4.1 "增加超过 1500 条的测试数据" | 用**离线真 SQL + JVM 单测**造 6000 条 id 覆盖，不在设备上灌库 | D8：禁跑会清空/卸载包的 instrumentation；灌库会污染唯一片库 |
