# 采集窗口放开 + 分类水位线记账（DEEP-1）Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 让自动采集的窗口等于源站接口自己的最大深度（并按国产剧族放开分类宽度），同时用「站×分类」的时间水位线记住采到哪里，采过的不再重跑。

**Architecture:** 三块。①`CmsFetcher` 补上条目时间 `vod_time` 的解析（今天客户端根本没读它）；②新增 `CategoryScope` 决定候选分类（红色关键词 ∪ 国产剧族五名），`CollectorService` 的分页循环改成「无水位线⇒按接口 `pagecount` 深采到底，有水位线⇒从第 1 页翻到出现早于水位线的条目即停」，水位线落在新表 `tb_source_cursor`；③`tb_source_site` 加一列 `role`，线路取片时按「主源线路优先、备用源线路排最后」两段式排序，实现"只在紧急情况顶上"。

**Tech Stack:** Kotlin + Room 2.6.1(KSP) + kotlinx-coroutines + WorkManager + JUnit4/mockk(JVM) + Room androidTest。

**Spec:** 本文件即规格。裁定出处见项目记忆 `project-optimization-directive.md` 的 2026-10-11 两条（六项裁定 + 取证数据），取证脚本与数据在 `C:/tmp/need1011/`（`order_probe.sh`、`cat_totals.tsv`、`cat_red.pl`、`family_sum.pl`）。

## Global Constraints

以下逐条来自用户既有裁定，每个任务的验收都隐含这一节：

- 硬约束**功能不变 + UI 不变**；本批唯一授权来自 2026-10-11 的四条新要求，不得扩大。
- 红线：非红色主题一律不收。放开分类宽度**只允许扩大候选分类集合**，条目级闸门（`classify`/`TITLE_BLACKLIST`/`NEGATIVE_TITLE`/`SPORT_TITLE`/`TRAILER_TITLE`/`rejectsMovieForm`/`rejectsSingleEpisode`/`SynopsisGate`）一条都不许放松。
- 构建钉死 **Gradle 8.7 + JDK 17**，升级提示一律不接受；门禁 `lintRelease` **只看 error**（22 warning 是基线，不清）。
- 采集分段预算 `SEGMENT_BUDGET_MS = 5 分钟` **不动**（系统对单个 job 有 600 秒硬限时，见 #203 COL-10）。
- Room **不许开** `fallbackToDestructiveMigration`（#184 ZX-2）；`exportSchema = true` 保持。
- 预置 asset 库 `app/src/main/assets/redtv.db` 是设备端唯一片库来源：**不重拷、不删、不改**；老设备覆盖升级走 `install -r`，片库不许丢。
- 未经用户明确要求：不 `push`、不打 tag、不改 git config；提交一律用 `git -c user.name=redtv-dev -c user.email=dev@redtv.local`。
- 绝不卸载 / `pm clear` 有数据的设备；`127.0.0.1:5555` 是外来 `com.jiandian` 实例，禁止触碰。
- 交付包口径：计划落笔时是 v0.4.67-offline（md5 `bb9ac2439727c3c3c01a104755084e5e`）；**2026-10-11 用户已裁定打版——v0.4.68-offline 已出包归档**（8,098,729 B / md5 `c9b41fedd4f0ffb2c4bd2d7a390d21b6`，落版记录见 RELEASES.md 与提交 `3490d69`+`d5991b1`）。
- 对用户汇报一律中文。
- **采集候选口径（2026-10-11 裁定）**：族放开到底 + 全站混排保 200 页不撤。国产剧族按接口自报 `pagecount` 铺（只留 5,000 页硬保险治乱报），`t=0` 全站最新混排维持今天的 200 页并且不撤；另两个方案（全站也放开 / 只走族撤全站）被否。

## 落地状态（截至 2026-10-11）

| 任务 | 提交 | 验证 |
|---|---|---|
| Task 0 血战到底锚死 + 连坐补片单维度 | 已在工作区外提交（见 #210/#211） | 词表连坐核查跑过 |
| Task 1 `vod_time` 解析 | `e464d3b` | `CmsFetcherTest` 含"自报零页与没报页数不能混成同一个数" |
| Task 2 `CategoryScope` 候选分类 | `fa940a4` | `CategoryScopeTest` 全绿 |
| Task 3 水位线纯逻辑 | `e982cf8` | `WatermarkTest` 12 例全绿 |
| Task 4 schema v2 + 迁移 | `f4859e9` | `SchemaMigration1To2Test` 2/2（emulator-5554 单类 connected） |
| Task 5 采集循环接水位线 | `85f3f8a` | `testDebugUnitTest` 全绿（含 `CollectWatermarkTest`、`PageWindowTest` 10 例） |
| Task 6 主/备两段排序 | `62221c3` | `PlayLineOrderTest` 5/5 + `LocalDataDbTest` 23/23（红→绿走满） |
| 收工双轴审查修尾 | `2a3d3a9` | 无 `vod_time` 的源不再按接口深度重铺（回落 200 页头部窗口，`PageWindow.headWindow`）；删掉没接线的 `SourceCursorDao.forgetSite`；`testDebugUnitTest` 全绿 |
| Task 7 门禁 + 装机取证 | 无代码改动（随版 `3490d69`/`d5991b1`） | 门禁过：单测 **434 全绿/44 类**、lint **0 error/22 warning**、release APK 8,098,729 B md5 `c9b41fed…`。雷电（Android 9，`-s 192.168.15.6:5555`）单台装机：`install -r` 覆盖（firstInstallTime 未变、用户停用行原样、**19/19 活跃源**）；Room v1→v2 落盘（`user_version=2`、`tb_source_cursor`+`role` 在、无 FATAL/SQLiteException）；19/19 站「候选分类」日志；游标 **57 行**（19×3 全 `deep_done=1`）。两轮采集 ALL_OK：**A 49,334/475**（5 源）、**B 193,125/169**（19 源，线路 +381,623）。采后待查 **678**（34+581+63）→ 两份人工裁决清单（169 + 补充 509），等回执 |


## 取证结论（动手前必读，别重跑）

1. **列表严格按 `vod_time` 倒序**（15 站三页连采，后一页 max ≤ 前一页 min，无一例外）。⇒ 页号不能当"已采"的键：新片插进头部会把整列往下推，"第 37 页采过了"第二天指向另一批内容，头部新片永久漏采。
2. 19 站 × 194 个"剧"类实测 `pagecount`：**所有"剧"尾 21,900 页 / 只国产系 8,322 页 / 国产+港澳台 9,736 页**。各站父类「电视剧/连续剧」14/19 站 `total=0`（分类本身是空的）。单类最大 2,089 页（樱花 国产剧）。
3. ~~**今天真实窗口不是 200 页，是 1 个分类**~~ → **落地时更正**：`VideoNormalizer.classify(分类名,"","")` 对**所有**分类名都返回 null（只喂分类名、没有标题/年份/地区，判不出任何体裁）。所以「战争片」也从没命中过，`redTypeIds` 一直是空的，今天真实窗口就是**全站最新混排 `t=0` × 200 页**这一条。族分类是这次新加的宽度，不是"从 1 个换成 5 个"。
4. `CmsVideoItem` / `CmsFetcher` 全仓零处解析 `vod_time`（grep 无命中）——水位线的输入今天不存在，必须先补。
5. **`t=` 在这类站上常常是假参数**（并行会话 2026-10-11 对同 19 站的差分实测，见记忆 `reference-cms-collector-apis.md`）：同一 `pg` 换不同 `t=` id 比标题集，30/30 重合即假过滤，而且它会把条目的 `type_name` **改写成你所请求的分类**——"类型对得上"不能当证据。站点自报的 `class[].type_id` 还可能与条目真实 `type_id` 不同源。
   **对本次设计的影响（结论：不推翻，但要说白）**：
   - 族这一趟若撞上假 `t=`，拿到的是全站最新混排——它是 `t=0` 那一趟的超集，内容不亏，只是"这一类的深度"名不副实（自报 pagecount 也是全站的），一趟深采就把 5,000 页硬保险跑到头；`deep_done` 之后不再重跑，成本一次性。
   - 条目级红线闸门（`classify` + 各黑名单 + 简介比对）判的是标题/简介，跟 `t=` 真假无关，宽度放开不会放过非红色内容。
   - 会被影响的只有「分类名落库留痕」（FILTER-F5a 那条 `type_name`）与按类排的采集优先级：**这些行的分类名不可当证据**，排查时按标题判。
6. **公平轮转（Task 5 原文最后一段）落地时删掉**：分段续跑靠 `resumeIndex`（"这个源的第几个候选分类"）定位，而按 `update_time` 重排 `typeIdsToFetch` 会让段与段间的序号指向不同分类，已经落账的分类会被再排进来一遍、计数在同一个 `SiteOutcome` 里翻倍。用户裁定①之后轮次本身不再有过期时间，每个分类迟早都会轮到铺底，轮转要解决的"饿死"问题已经不存在了。
7. **Task 5 Step 3 的签名以落地版为准**：`pageLimit(typeId, pageCount)` 多带 `typeId`（全站混排要单独保 200 页，族按 pagecount），`hitCap(typeId, finishedPage, pageCount)` 同理；`pageCount == 0`（这一类是空的）与 `< 0`（接口压根没报）必须分开，见 `CmsFetcher` 里 `?: -1`。落库口径：`pagecount=0` 的分类仍然只能拿到第 1 页（深度只有从第一页响应才知道），第 2 页起被 `pageLimit` 挡掉。
8. **"源不给条目时间"另开一条上报通道**：原文写的是复用 `pageCountUnknown`（`decision.timeUnknown ⇒ pageCountUnknown = true`），落地时把 `SiteOutcome.noItemTime` 拆成独立字段——两件事的处置不同（一个要说"深度不知道、跑多少算多少"，一个要说"判停失效、每轮都得从头翻头部"），混成一条会把结论写歪。`RoundStateCodec` 因此加一列（`SITE_FIELDS = 12` / `PENDING_FIELDS = 14`）。
9. **收段暂停时刻意不写水位线**：原文 Step 4 的代码是每页都 `upsert`。落地版只在"这一类确实铺到底"（跑满深度 / 撞到空页 / 增量判停）时写行并置 `deep_done = 1`；预算用尽那段只留断点游标，水位线不动——写半截的水位线会让下一段以为头部已覆盖，宁可重跑也不能漏采。
10. **审查补上的第四条退路**（`2a3d3a9`）：源不给 `vod_time` 时 `newestSeenMs` 永远是 0，判停 `decision.stop` 永不成立，`deep_done=1` 之后每轮仍会按接口自报深度重铺（最多 5,000 页）。这类回落到 `PageWindow.headWindow` = 200 页头部窗口，并在第一次收回窗口时打一条日志；代价（深的那一截没拿）由既有的 `noItemTime` 上报通道报出，不悄悄走。



---

### Task 0: 收上一条裁定的尾（血战到底锚死 + 连坐审计补片单维度）

**Files:**
- 已在工作区：`app/src/main/java/com/redtv/tv/core/spider/VideoNormalizer.kt`（`|^血战到底$|`）
- 已在工作区：`app/src/test/java/com/redtv/tv/core/spider/RedLineWordCollateralTest.kt`
- 已在工作区：`app/src/test/java/com/redtv/tv/core/data/RedLinePurgeMigrationTest.kt`（`NARROWING_ANCHORS`）

**Interfaces:**
- Produces: 干净工作区，后续每个任务的 `git diff` 只含自己的改动。

- [ ] **Step 1: 跑门禁**

Run: `./gradlew --offline --offline testDebugUnitTest lintRelease` （在 `redtv-tv/` 内，PATH 需含 JDK17；实际命令 `MSYS_NO_PATHCONV=1 bash ./gradlew --offline testDebugUnitTest assembleDebug`）
Expected: EXIT=0，测试 0 失败，lint 0 error / 22 warning。

- [ ] **Step 2: 提交**

```bash
cd redtv-tv && git add app/src/main/java/com/redtv/tv/core/spider/VideoNormalizer.kt \
  app/src/test/java/com/redtv/tv/core/spider/RedLineWordCollateralTest.kt \
  app/src/test/java/com/redtv/tv/core/data/RedLinePurgeMigrationTest.kt
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "fix(spider): 血战到底裸词锚死为整名，连坐审计补片单标题维度"
```

---

### Task 1: CmsFetcher 解析条目时间 `vod_time`

**Files:**
- Modify: `app/src/main/java/com/redtv/tv/core/spider/CmsFetcher.kt:78-92`（`parseResponse` 里构造 `CmsVideoItem` 的那段）
- Modify: `app/src/main/java/com/redtv/tv/core/spider/CmsFetcher.kt:145-157`（`data class CmsVideoItem`）
- Test: `app/src/test/java/com/redtv/tv/core/spider/CmsFetcherParseTest.kt`（已存在，追加用例）

**Interfaces:**
- Produces: `CmsVideoItem.updatedAt: Long`（epoch millis；源没给或读不懂 ⇒ `0L`）；`internal fun parseCmsTime(raw: String?): Long`。

- [ ] **Step 1: 写失败测试**

```kotlin
@Test
fun vodTime解析成epoch_缺字段给0() {
    assertEquals(1_765_000_000_000L / 1000L * 1000L, // 只断言"同一串每次都解成同一个数"，不钉时区
        CmsFetcher.parseCmsTime("2025-12-06 12:26:40"))
    assertEquals(0L, CmsFetcher.parseCmsTime(null))
    assertEquals(0L, CmsFetcher.parseCmsTime(""))
    assertEquals(0L, CmsFetcher.parseCmsTime("2025-12-06"))   // 缺时分秒：宁可当未知
    assertEquals(0L, CmsFetcher.parseCmsTime("not a time"))
}

@Test
fun 条目带上源站时间() {
    val resp = CmsFetcher.parseResponseForTest(
        """{"code":1,"pagecount":3,"total":20,"list":[{"vod_id":"7","vod_name":"亮剑","vod_time":"2026-10-11 08:00:00"}]}"""
    )
    assertEquals(1, resp.items.size)
    assertTrue(resp.items[0].updatedAt > 0L)
}
```

- [ ] **Step 2: 跑到失败** — Run: `bash ./gradlew --offline testDebugUnitTest --tests "*CmsFetcherParseTest*"`；Expected: 编译失败（`parseCmsTime` / `updatedAt` 不存在）。

- [ ] **Step 3: 最小实现**

```kotlin
// CmsVideoItem 追加一个字段（默认值 0L，所有既有构造点不用改）
val updatedAt: Long = 0L,

// parseResponse 的 mapNotNull 里，紧跟 desc 之后加一行
updatedAt = parseCmsTime(j["vod_time"]?.jsonPrimitive?.contentOrNull),

/** 源站时间口径：`2026-10-11 08:00:00`。整串来自源站，读不懂就当未知（0），绝不猜 */
internal fun parseCmsTime(raw: String?): Long {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return 0L
    return runCatching {
        java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.ROOT)
            .apply { isLenient = false }
            .parse(text)!!.time
    }.getOrDefault(0L)
}
```
放在 `CmsFetcher` 的 `companion object` 里；测试用 `parseResponseForTest` 若不存在，就借用已有的解析入口（该类今天已有 mockkConstructor 桩化 OkHttpClient 的测试走 `fetch`，解析测试直接喂 body 字符串走 `internal fun`）。

- [ ] **Step 4: 跑到通过** — Run: 同上；Expected: PASS。

- [ ] **Step 5: 提交**

```bash
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(spider): CmsFetcher 解析条目 vod_time，水位线要有输入"
```

---

### Task 2: CategoryScope——候选分类从「只有红色关键词」改成「关键词 ∪ 国产剧族」

**Files:**
- Create: `app/src/main/java/com/redtv/tv/core/spider/CategoryScope.kt`
- Modify: `app/src/main/java/com/redtv/tv/core/spider/CollectorService.kt:215-227`（`redTypeIds` 那段）
- Test: `app/src/test/java/com/redtv/tv/core/spider/CategoryScopeTest.kt`

**Interfaces:**
- Consumes: `CmsType(id: Int, name: String)`、`VideoNormalizer.classify(title, typeName, area, desc)`。
- Produces: `CategoryScope.dramaTypes(types: List<CmsType>): List<Int>`（返回本轮要遍历的 typeId，顺序稳定）；`CategoryScope.isChineseDramaCategory(name: String): Boolean`。

- [ ] **Step 1: 写失败测试**（词表来自实测分类名全集 `C:/tmp/need1011/cats_dedup.tsv`，892 行）

```kotlin
class CategoryScopeTest {
    private fun t(id: Int, name: String) = CmsType(id, name)

    @Test fun 国产剧族五个名字全收() {
        listOf("国产剧", "大陆剧", "内地剧", "电视剧", "连续剧").forEach {
            assertTrue("$it 应被认作国产剧族", CategoryScope.isChineseDramaCategory(it))
        }
    }

    @Test fun 境外剧族与动漫综艺一律不收() {
        listOf("欧美剧", "韩国剧", "日韩剧", "日本剧", "泰国剧", "香港剧", "台湾剧", "海外剧",
            "AI漫剧", "短剧大全", "国产动漫", "日韩综艺", "电影片", "动作片").forEach {
            assertFalse("$it 不该进候选", CategoryScope.isChineseDramaCategory(it))
        }
    }

    @Test fun 红色关键词命中的分类照旧保留() {
        // 「战争片」不是国产剧族，但它是今天唯一进过门的分类，回归它不能被本次改动弄丢
        val ids = CategoryScope.dramaTypes(listOf(t(15, "战争片"), t(20, "内地剧"), t(36, "日本剧")))
        assertEquals(listOf(15, 20), ids)
    }

    @Test fun 一个都不命中时退回全站遍历() {
        assertEquals(listOf(0), CategoryScope.dramaTypes(listOf(t(1, "电影"), t(2, "综艺"))))
    }

    @Test fun 候选顺序按typeId稳定不随源站分类表顺序抖() {
        val a = CategoryScope.dramaTypes(listOf(t(20, "内地剧"), t(15, "战争片")))
        val b = CategoryScope.dramaTypes(listOf(t(15, "战争片"), t(20, "内地剧")))
        assertEquals(a, b)
    }
}
```

- [ ] **Step 2: 跑到失败** — `bash ./gradlew --offline testDebugUnitTest --tests "*CategoryScopeTest*"`；Expected: 编译失败。

- [ ] **Step 3: 实现**

```kotlin
package com.redtv.tv.core.spider

/**
 * 候选分类。今天只有"分类名撞红色关键词"这一条路，实测 19 个源站每站只命中「战争片」
 * 一个分类（那是电影），抗战剧住着的国产剧族一片都没进过门——所以窗口再深也采不到东西。
 * 这里把宽度补上：国产剧族五个名字 + 原有红色关键词，境外剧族不进来（条目级 area 闸门本来也拒）。
 */
internal object CategoryScope {

    /** 精确整名匹配，不做前缀/模糊：源站分类名里"短剧大全""AI漫剧"这类一沾"剧"字就收会灌进网文短剧 */
    private val CHINESE_DRAMA_NAMES = setOf("国产剧", "大陆剧", "内地剧", "电视剧", "连续剧")

    fun isChineseDramaCategory(name: String): Boolean = name.trim() in CHINESE_DRAMA_NAMES

    fun dramaTypes(types: List<CmsType>): List<Int> {
        val hit = types.filter { type ->
            isChineseDramaCategory(type.name) || VideoNormalizer.classify(type.name, "", "") != null
        }.map { it.id }.distinct().sorted()
        // 零命中仍退回整站遍历：这是既有口径，源站分类名改了写法时不至于一片都采不到
        return hit.ifEmpty { listOf(0) }
    }
}
```

- [ ] **Step 4: 接到 CollectorService**：把 `CollectorService.kt:215-227` 的 `redTypeIds`/`typeIdsToFetch` 两段换成

```kotlin
val typeIdsToFetch = CategoryScope.dramaTypes(types)
android.util.Log.d("CollectorService", "${site.name} 候选分类 $typeIdsToFetch（共 ${types.size} 个分类）")
```
（`redTypeIds` 变量和"如果没有明确的红色分类，则遍历所有页"那段注释一起删掉，判据已由 `CategoryScope` 的注释接管。）

- [ ] **Step 5: 跑到通过 + 提交** — `--tests "*CategoryScopeTest*"` 与 `--tests "*CollectorServiceTest*"` 全绿后：

```bash
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(spider): 候选分类补国产剧族，窗口宽度不再只剩战争片"
```

---

### Task 3: 水位线纯逻辑（判停 + 推进 + 无时间字段的退路）

**Files:**
- Create: `app/src/main/java/com/redtv/tv/core/spider/Watermark.kt`
- Test: `app/src/test/java/com/redtv/tv/core/spider/WatermarkTest.kt`

**Interfaces:**
- Produces:
  - `data class Watermark(val siteId: Long, val typeId: Int, val categoryName: String, val newestSeenMs: Long, val deepDone: Boolean)`
  - `Watermark.decide(itemTimesMs: List<Long>, prev: Long): PageDecision`，`PageDecision(process: Boolean, stop: Boolean, oldestSeenMs: Long)`
  - `Watermark.advance(decision: PageDecision, prev: Watermark?): Watermark`

- [ ] **Step 1: 写失败测试**（断言的就是取证结论 A：列表严格倒序，所以"翻到比水位线老的"即停）

```kotlin
class WatermarkTest {
    /** 深采那一页没有时间字段（老 CMS 不给 vod_time）⇒ 判停不能用水位线，得由 pageCountUnknown 同口径的 timeUnknown 上报 */
    @Test fun 整页无时间字段时不推进也不判停() {
        val d = Watermark.decide(emptyList(), prev = 1000L)
        assertFalse(d.stop); assertTrue(d.timeUnknown)
    }

    @Test fun 增量页里有新有条_只判停不整页跳() {
        // 严格倒序：一旦出现 <= 水位线，后面全是老的，本页处理完就收
        val d = Watermark.decide(listOf(9_000L, 8_000L, 1_000L, 900L), prev = 1_000L)
        assertTrue(d.stop)
        assertEquals(9_000L, d.newestMs)
    }

    @Test fun 水位线推进只认比它新的那批_同秒条目留着重碰() {
        val prev = Watermark(1L, 13, "国产剧", newestSeenMs = 1_000L, deepDone = true)
        val after = Watermark.advance(Watermark.decide(listOf(9_000L, 5_000L), prev = 1_000L), prev)
        assertEquals(9_000L, after.newestSeenMs)   // 新头
        assertTrue(after.deepDone)                  // 深度早就铺完了
        assertEquals(1_000L, Watermark.advance(Watermark.decide(listOf<Long>(), prev = 1_000L), prev).newestSeenMs) // 没有新片就原地不动
    }

    @Test fun 首轮深采建水位线() {
        val w = Watermark.forDeepPass(siteId = 1L, typeId = 13, categoryName = "国产剧", newestSeenMs = 7_000L)
        assertTrue(w.deepDone); assertEquals(7_000L, w.newestSeenMs)
    }

    @Test fun 分类名变了水位线作废() {
        // typeId 只是编号，源站可以把它改挂到别的分类上；名字不同就必须重铺
        val prev = Watermark(1L, 13, "国产剧", 5_000L, deepDone = true)
        assertTrue(Watermark.isStale(prev, categoryName = "TV影院"))
        assertFalse(Watermark.isStale(prev, categoryName = "国产剧"))
    }
}
```

- [ ] **Step 2: 跑到失败** — Expected: 编译失败。

- [ ] **Step 3: 实现**

```kotlin
package com.redtv.tv.core.spider

/**
 * 「站×分类」的时间水位线：记住这个分类已经铺到过多新，下一轮只翻头部。
 *
 * 为什么不用页号记账：实测 15 站的列表严格按 vod_time 倒序（后一页的最大时间不大于前一页的最小时间），
 * 源站随时插新片会把整列往下推——"第 37 页采过了"第二天指向的是另一批内容，头部新片会永久漏采。
 */
data class Watermark(
    val siteId: Long,
    val typeId: Int,
    val categoryName: String,
    /** 已覆盖到的最新一条的源站时间；比它新的一定没采过，比它旧的不必再翻 */
    val newestSeenMs: Long,
    /** 整类是否已按接口 pagecount 铺到底。false 表示下一段还要继续铺深度 */
    val deepDone: Boolean
) {
    companion object {
        fun forDeepPass(siteId: Long, typeId: Int, categoryName: String, newestSeenMs: Long) =
            Watermark(siteId, typeId, categoryName, newestSeenMs, deepDone = true)

        fun isStale(prev: Watermark, categoryName: String): Boolean = prev.categoryName != categoryName

        fun decide(itemTimesMs: List<Long>, prev: Long): PageDecision {
            if (itemTimesMs.isEmpty()) return PageDecision(stop = false, timeUnknown = true, newestMs = 0L)
            val newest = itemTimesMs.max()
            // 同秒（== prev）留着重碰：入库按 vod_id 幂等，多碰不写坏库；反过来用 > 卡会漏掉同一秒里没采到的那条
            return PageDecision(stop = itemTimesMs.any { it <= prev }, newestMs = newest)
        }

        fun advance(decision: PageDecision, prev: Watermark?): Watermark {
            val base = prev?.newestSeenMs ?: 0L
            val newest = maxOf(base, decision.newestMs)
            return (prev ?: Watermark(0L, 0, "", newest, deepDone = false)).copy(newestSeenMs = newest)
        }
    }
}

/** 一页对水位线的判定：要不要停、这一页最新的时刻、这一页压根没时间字段 */
data class PageDecision(
    val stop: Boolean = false,
    val timeUnknown: Boolean = false,
    val newestMs: Long = 0L
)
```

- [ ] **Step 4: 跑到通过 + 提交**

```bash
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(spider): 分类水位线纯逻辑（倒序判停/推进/失效）"
```

---

### Task 4: Room schema v2——`tb_source_cursor` 新表 + `tb_source_site.role` 列 + Migration 1→2

**Files:**
- Modify: `app/src/main/java/com/redtv/tv/core/data/local/Entities.kt`（`SourceSiteEntity:156-174` 加列；文件末尾加 `SourceCursorEntity`）
- Modify: `app/src/main/java/com/redtv/tv/core/data/local/Daos.kt:425-439`（`SourceSiteDao` 加水位线读写；或新建 `SourceCursorDao`）
- Create: `app/src/main/java/com/redtv/tv/core/data/local/AppMigrations.kt`
- Modify: `app/src/main/java/com/redtv/tv/core/data/local/AppDatabase.kt:9-26`（entities 追加、`version = 2`、`addMigrations`）
- Generated: `app/schemas/com.redtv.tv.core.data.local.AppDatabase/2.json`
- Test: `app/src/androidTest/java/com/redtv/tv/core/data/local/SchemaMigration1To2Test.kt`

**Interfaces:**
- Produces: `SourceSiteEntity.role: Int`（`0=主源/独立`，`1=备用源`，默认 0 ⇒ 现有行为逐字节不变）；`SourceCursorDao.upsert(w: SourceCursorEntity)`、`getAll(): List<SourceCursorEntity>`、`forget(siteId: Long, typeId: Int)`。

- [ ] **Step 1: 写失败测试（androidTest，内存库不碰真机片库；打法见记忆 [[reference-room-instrumentation-testing]]）**

```kotlin
@RunWith(AndroidJUnit4::class)
class SchemaMigration1To2Test {
    @get:Rule val tmp = TemporaryFolder()

    /** 先用旧 schema 建一份 v1 库、塞一条源，再拿 v2 打开：迁移必须保住原行并补出新列 */
    @Test fun v1升v2保住原有源并补出role与水位线表() = runBlocking {
        val file = tmp.newFile("migrated.db")
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL(V1_VIDEO_SQL); db.execSQL(V1_SOURCE_SITE_SQL)
            db.execSQL("INSERT INTO tb_source_site (name, api_url, type, status, create_time) VALUES('老源','https://x/api',0,1,1)")
            db.execSQL(V1_MASTER_SQL)  // identity_hash 先写占位，Room 迁移成功后会自己改写
            db.execSQL("PRAGMA user_version = 1")
        }
        val db = Room.databaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext(), AppDatabase::class.java, file.absolutePath)
            .addMigrations(AppMigrations.V1_TO_V2).build()
        val sites = db.sourceSiteDao().getAllActive()
        assertEquals(1, sites.size)
        assertEquals(0, sites[0].role)                       // 老行默认主源：线路排序不许因此变化
        db.sourceCursorDao().upsert(SourceCursorEntity(1L, 13, "国产剧", 1_700_000_000_000L, 1))
        assertEquals(13, db.sourceCursorDao().getAll().first().typeId)
        db.close()
    }
}
```

- [ ] **Step 2: 跑到失败** — Run: `bash ./gradlew --offline connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.redtv.tv.core.data.local.SchemaMigration1To2Test`（只在 emulator-5554 上跑，禁跑全量 connectedAndroidTest，见记忆）；Expected: 编译失败。

- [ ] **Step 3: 实体与 DAO**

```kotlin
// Entities.kt — SourceSiteEntity 追加（放在 createTime 之前，保持既有构造点全部靠默认值）
/** 0=主源或独立源，1=备用源。备用源的线路只在这部片没有非备用线路时才顶上（见 PlayLineDao 两段排序） */
@ColumnInfo(name = "role", defaultValue = "0")
val role: Int = 0,

// Entities.kt — 文件末尾
/** 采集水位线：一个「站×分类」一行，记住已经铺到哪里。见 Watermark */
@Entity(
    tableName = "tb_source_cursor",
    primaryKeys = ["site_id", "type_id"]
)
data class SourceCursorEntity(
    @ColumnInfo(name = "site_id") val siteId: Long,
    @ColumnInfo(name = "type_id") val typeId: Int,
    /** 源站分类名。typeId 只是编号，可能被改挂到别的分类；名字不同就重铺（见 Watermark.isStale） */
    @ColumnInfo(name = "category_name") val categoryName: String,
    @ColumnInfo(name = "newest_ms") val newestMs: Long,
    /** 1=整类已按接口 pagecount 铺到底，0=深度还没铺完，下一段接着铺 */
    @ColumnInfo(name = "deep_done") val deepDone: Int,
    @ColumnInfo(name = "update_time") val updateTime: Long = System.currentTimeMillis()
)

// Daos.kt
@Dao
interface SourceCursorDao {
    @Query("SELECT * FROM tb_source_cursor") suspend fun getAll(): List<SourceCursorEntity>

    @Query("SELECT * FROM tb_source_cursor WHERE site_id = :siteId AND type_id = :typeId")
    suspend fun get(siteId: Long, typeId: Int): SourceCursorEntity?

    @Upsert suspend fun upsert(cursor: SourceCursorEntity)

    @Query("DELETE FROM tb_source_cursor WHERE site_id = :siteId") suspend fun forgetSite(siteId: Long)
}
```

- [ ] **Step 4: 迁移与注册**

```kotlin
package com.redtv.tv.core.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * schema v1→v2：加采集水位线表 + 给源加主/备角色列。
 *
 * 刻意不开 fallbackToDestructiveMigration——设备端那份片库是唯一副本，真机推不进去。
 * 代价要说白：换 schema 之前用「片库备份」导出的旧包，identity_hash 与本机对不上，
 * 会被 LibraryBackupGate 的 SCHEMA_MISMATCH 闸拒掉，升级后需要重新导出一次。
 */
object AppMigrations {
    val V1_TO_V2 = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `tb_source_cursor` (" +
                    "`site_id` INTEGER NOT NULL, `type_id` INTEGER NOT NULL, " +
                    "`category_name` TEXT NOT NULL, `newest_ms` INTEGER NOT NULL, " +
                    "`deep_done` INTEGER NOT NULL, `update_time` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`site_id`, `type_id`))"
            )
            // defaultValue 必须写：ALTER TABLE ADD COLUMN 不带 DEFAULT 时，老行会是 NULL，
            // 而实体里 role 是非空 Int，读出来当场崩
            db.execSQL("ALTER TABLE `tb_source_site` ADD COLUMN `role` INTEGER NOT NULL DEFAULT 0")
        }
    }
}
```

`AppDatabase`：`entities = [..., SourceCursorEntity::class]`、`version = 2`、builder 上加 `.addMigrations(AppMigrations.V1_TO_V2)`。

- [ ] **Step 5: 验 identity_hash 的三件事**（这条是项目红线，必须逐条留证据）

```bash
bash ./gradlew --offline kspDebugKotlin          # 生成 app/schemas/.../2.json
# (a) asset 库仍是 v1：不重拷、不改（覆盖升级时由 migration 顶上）
# (b) 1.json 未被改写（历史 schema 不能动）
git diff --stat app/schemas/
# (c) 编译期 config 的 hash 来自 2.json；老库 user_version=1 → Room 走 migration → Room 自己改写 room_master_table
```
Expected: `app/schemas/com.redtv.tv.core.data.local.AppDatabase/2.json` 新增、`1.json` 无 diff。

- [ ] **Step 6: 提交**

```bash
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(db): schema v2 加采集水位线表与源主备角色列（含 1→2 迁移）"
```

---

### Task 5: 采集循环接水位线——深采按 pagecount，增量翻到水位线即停

**Files:**
- Modify: `app/src/main/java/com/redtv/tv/core/spider/PageWindow.kt`（`MAX_PAGES` → `HARD_PAGE_CAP = 5000`，`hitCap` 改口径）
- Modify: `app/src/main/java/com/redtv/tv/core/spider/CollectorService.kt:235-360`（`segmentStop@ for` 那段 while 循环）
- Modify: `app/src/main/java/com/redtv/tv/core/spider/CollectRound.kt`（`ROUND_EXPIRY_MS` 及 `roundExpired` 删除；`RoundStateCodec` 里对应的键一起清）
- Modify: `app/src/main/java/com/redtv/tv/core/spider/CollectorService.kt:52-100`（"上一段断点过期⇒整轮重开"那段）
- Test: `app/src/test/java/com/redtv/tv/core/spider/PageWindowTest.kt`（改断言）、`CollectRoundTest.kt`（删过期用例）、新增 `CollectWatermarkTest.kt`

**Interfaces:**
- Consumes: `Watermark`、`CategoryScope.dramaTypes`、`CmsVideoItem.updatedAt`、`SourceCursorDao`。
- Produces: `PageWindow.HARD_PAGE_CAP: Int = 5000`；`PageWindow.pageLimit(pageCount: Int): Int`；`SiteOutcome` 追加 `watermarks: List<Watermark>`（供段间续跑与"本轮铺了哪些类"日志）。

- [ ] **Step 1: 写失败测试**

```kotlin
class PageWindowTest {
    @Test fun 深度跟接口自报pagecount走() {
        assertEquals(2089, PageWindow.pageLimit(2089))   // 樱花实测最大值
        assertEquals(1, PageWindow.pageLimit(1))
    }
    @Test fun 乱报的天文数字由硬保险收住并留痕() {
        assertEquals(PageWindow.HARD_PAGE_CAP, PageWindow.pageLimit(1_000_000_000))
        assertTrue(PageWindow.hitCap(finishedPage = 5000, pageCount = 999_999))
    }
    @Test fun 接口没报总页数时按硬保险铺() { assertEquals(PageWindow.HARD_PAGE_CAP, PageWindow.pageLimit(0)) }
}
```

- [ ] **Step 2: 跑到失败**（`pageLimit` 不存在）

- [ ] **Step 3: PageWindow 改造**

```kotlin
/**
 * 单个分类的深度上限。原先是写死的 200，实测各站接口自报 pagecount 到 2,089 页（樱花 国产剧），
 * 200 页正好卡在内容中间；现在深度以接口自己报的为准，只留一个远大于实测的硬保险治乱报的站。
 */
const val HARD_PAGE_CAP = 5000

fun pageLimit(pageCount: Int): Int = if (pageCount > 0) minOf(pageCount, HARD_PAGE_CAP) else HARD_PAGE_CAP

fun hitCap(finishedPage: Int, pageCount: Int): Boolean =
    finishedPage >= HARD_PAGE_CAP && (pageCount <= 0 || finishedPage < pageCount)
```

- [ ] **Step 4: 循环改造**（`collectFromSite` 内层 `while (hasMore)` 的三条出口：预算 / 判停 / 到头）

```kotlin
val cursorDao = db.sourceCursorDao()
// ...每个 typeId 进入前：
val stored = cursorDao.get(site.id, typeId)
val category = types.firstOrNull { it.id == typeId }?.name.orEmpty()
val prev = stored?.takeUnless { Watermark.isStale(it, category) }
val watermarkMs = prev?.newestSeenMs ?: 0L
var needDeepPass = prev == null || !prev.deepDone    // 铺过底的老分类只做增量

// while 里，把条目的源站时间取出来喂判停
val times = response.items.map { it.updatedAt }.filter { it > 0L }
val decision = Watermark.decide(times, watermarkMs)
if (decision.timeUnknown) pageCountUnknown = true     // 沿用既有"源没给总页数"那条上报通道，改成同口径记"没给时间"

hasMore = !decision.stop && page < PageWindow.pageLimit(response.pageCount) && !outOfBudget()
if (decision.stop) break                              // 增量：翻到比水位线老的就收手，剩下的页不必再要

// 段预算用尽时（既有 pausedCursor 分支）水位线不推进，下一段从原断点继续铺深度；
// 一个分类跑到头（或只跑到判停）才落水位线：
val advanced = Watermark.advance(decision, prev).copy(siteId = site.id, typeId = typeId, categoryName = category)
cursorDao.upsert(
    SourceCursorEntity(
        siteId = site.id, typeId = typeId, categoryName = category,
        newestMs = advanced.newestSeenMs,
        deepDone = if (needDeepPass && !hitCap(page, response.pageCount)) 0 else 1,
        updateTime = System.currentTimeMillis()
    )
)
```
`CollectRound` 侧删掉 `ROUND_EXPIRY_MS` / `roundExpired`，`CollectorService` 里"上一段断点已经摊了 N 小时，内容早变了，整轮重开"整段换成按分类续跑：断点游标仍然跨段用，但**一个分类是否"铺到底"记在 `tb_source_cursor.deep_done` 上**，所以整轮被打断多少次都不会归零。~~公平轮转~~（按上面更正 #6 删掉：候选分类固定按 `typeId` 升序、全站混排恒在末尾，段的起点用 `resumeIndex` 定位）。

- [ ] **Step 5: 全量单测 + 提交**

Run: `bash ./gradlew --offline testDebugUnitTest`（Expected: 全绿，其中 `CollectRoundTest` 删掉过期用例后其余不变）

```bash
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(spider): 采集深度按接口pagecount + 分类水位线增量续跑，取消整轮12小时过期"
```

---

### Task 6: 主/备线路排序——备用源只在这部片没有非备用线路时才顶上

**Files:**
- Modify: `app/src/main/java/com/redtv/tv/core/data/local/Daos.kt:250`、`:256`（`PlayLineDao` 两条取线查询）
- Modify: `app/src/main/java/com/redtv/tv/core/data/local/Daos.kt:427`（`SourceSiteDao.getAllActive` 保持 `ORDER BY id`，另加 `role` 可读即可，实体已带）
- Test: `app/src/androidTest/java/com/redtv/tv/core/data/local/PlayLineOrderTest.kt`

**Interfaces:**
- Consumes: `SourceSiteEntity.role`。
- Produces: 同一部片的线路候选按「非备用在前、备用在后」，段内再按 `weight DESC`。

- [ ] **Step 1: 写失败测试**

```kotlin
@Test fun 主源线路永远排在备用源线路之前_段内仍按weight() = runBlocking {
    val videoId = seedVideo()
    db.sourceSiteDao().insert(SourceSiteEntity(name = "主", apiUrl = "https://a/api", role = 0))
    val backupId = db.sourceSiteDao().insert(SourceSiteEntity(name = "备", apiUrl = "https://b/api", role = 1))
    seedLine(videoId, siteId = backupId, name = "b1", weight = 999)   // 备用源权重再高也排最后
    seedLine(videoId, siteId = primaryId, name = "p1", weight = 10)
    seedLine(videoId, siteId = primaryId, name = "p2", weight = 20)
    val names = db.playLineDao().getByVideo(videoId).map { it.lineName }
    assertEquals(listOf("p2", "p1", "b1"), names)
}

@Test fun 只有备用源线路时照样能用_不能因为排序变成无线路() = runBlocking { /* 只塞备用源行，断言候选非空 */ }
```

- [ ] **Step 2: 跑到失败**（连接 emulator-5554 单类跑法同 Task 4 Step 2）

- [ ] **Step 3: SQL 改两段排序**

```kotlin
@Query("""
    SELECT l.* FROM tb_play_line l
    LEFT JOIN tb_source_site s ON s.id = l.source_site_id
    WHERE l.video_id = :videoId AND l.deleted = 0
    ORDER BY CASE WHEN IFNULL(s.role, 0) = 1 THEN 1 ELSE 0 END ASC, l.weight DESC, l.episode_index ASC
""")
suspend fun getByVideo(videoId: Long): List<PlayLineEntity>

@Query("""
    SELECT l.* FROM tb_play_line l
    LEFT JOIN tb_source_site s ON s.id = l.source_site_id
    WHERE l.video_id = :videoId AND l.episode_index = :episodeIndex AND l.deleted = 0
    ORDER BY CASE WHEN IFNULL(s.role, 0) = 1 THEN 1 ELSE 0 END ASC, l.weight DESC
""")
suspend fun getByEpisode(videoId: Long, episodeIndex: Int): List<PlayLineEntity>
```
`LEFT JOIN` + `IFNULL(s.role,0)`：线路的 `source_site_id` 可能为空或指向已删掉的源，那种行必须当主源处理，不能被误降到最后。

- [ ] **Step 4: 跑到通过 + 提交**

```bash
git -c user.name=redtv-dev -c user.email=dev@redtv.local commit -m "feat(db): 线路候选按主/备两段排序，备用源只在主源无可用线路时顶上"
```

---

### Task 7: 门禁 + 装机取证（本轮唯一一次动设备）

**Files:** 无新改动，纯验证。

- [x] **Step 1: 全量门禁**

Run: `bash ./gradlew --offline testDebugUnitTest lintRelease assembleRelease`
Expected: EXIT=0；单测全绿；lint **0 error / 22 warning**（基线，不清）；APK 产出（release 走 `~/.gradle/redtv-signing.properties`，缺文件会 fail —— 不要绕过，找用户）。
**结果（10-11 21:34 出包）：** 单测 **434 全绿 / 44 个类、0 failure / 0 error / 0 skipped**；lintRelease **0 error / 22 warning**；release APK **8,098,729 B** md5 `c9b41fedd4f0ffb2c4bd2d7a390d21b6`，归档 `redtv-tv/release/redtv-tv-v0.4.68-offline.apk`（与构建输出同 md5）。

- [x] **Step 2: 备份先行**（红线：没有验证过的备份绝不覆盖升级）
~~两台设备各走一遍设置页「片库备份」导出 + `run-as` 拉回，`integrity_check=ok`。~~ → **实际口径（裁定后仅雷电单台）**：设置页「片库备份」导出 + `adb pull` 拉回（release 包不可 `run-as`），`integrity_check=ok`。
**注意**：schema 已升 v2，升级前导出的旧备份会被 `SCHEMA_MISMATCH` 拒；本轮取证顺序是"先导出（v1 hash，供回滚）→ 装 v2 包 → 重新导出一次（v2 hash）"。
**结果（单台雷电）：** 升级前导出的 v1 库已拉回核对——`dev-1511.db`（`user_version=1`、无 `tb_source_cursor`、alive=910 / 5 源 / maxid=1132，即升级前状态），本机复跑 `PRAGMA integrity_check` = **ok**，md5 `3a70260a32e10fb863817198d5085b96`，供回滚；装 v2 后重新导出一次成功（截图为证：`s8-4-export.png`、`s8-5-export2.png`、`s9-backup-panel.png`、`s9-export-done.png`）。

- [x] **Step 3: 覆盖升级 + 迁移生效取证**

```bash
MSYS_NO_PATHCONV=1 adb -s 192.168.15.6:5555 install -r app/build/outputs/apk/release/app-release.apk
MSYS_NO_PATHCONV=1 adb -s 192.168.15.6:5555 logcat -d | grep -E "FATAL|SQLiteException|Room" | head
```
Expected: 无 FATAL/SQLiteException；`CollectorService` 日志出现「候选分类 [..]」且**国产剧族的 typeId 在里面**（这是本次改动的正向判据）。
**结果：** 无 FATAL/SQLiteException；`firstInstallTime=10-10 18:31:44` 未变（`install -r` 覆盖不是重装）；库保留（旧包 5 源、用户停用行原样未动），补种后 **19/19 活跃源**；**19/19 站「候选分类」日志在案**（`boot-vc72-2033-full.txt`；各站 typeId 集：多数 [2,13,0]，暴风 [30,31,0]，极速/火狐/虎牙/金鹰 [1,20,0]，红牛 [2,12,0]，魔都 [8,26,0]）。

- [x] **Step 4: 水位线与深度实证**
装包后手动触发一轮采集，按段抓日志（每段 5 分钟，跑到"候选分类里国产剧族出现且扫描数 > 0"为止）；拉回库文件用 `platform-tools/sqlite3.exe` 读 `tb_source_cursor`：Expected 至少一行 `deep_done` 有意义、`category_name` 是「国产剧」这类真实分类名。
**结果：** 两轮全量采集 ALL_OK——**A 轮**（10-11 18:22，5 个既有源）`总计扫描 49334, 新增 475, 重复 2222, 线路 135541, 拒绝 46637`；**B 轮**（10-12 01:25，19 源）`总计扫描 193125, 新增 169, 重复 8643, 线路 381623, 拒绝 184313`。`dev-0128.db`（10-12 01:28 拉回，88.6 MB）：`user_version=2`、`tb_source_cursor` **57 行**（19 站 × 3 类）全 `deep_done=1`，分类名留痕（`6|30 连续剧`、`6|31 国产剧`、`19|2 电视剧`、`19|13 国产剧`…）；天涯 t=0 水位线 `2026-09-09 02:00:21` 与日志逐字对上；无页数源回落 200 页头部窗口（`PageWindow.headWindow` 日志在案）。

- [x] **Step 5: UI 不变取证**
~~两台~~各出一张首页 + 一张详情页带时间戳截图（`MSYS_NO_PATHCONV=1 adb exec-out screencap -p > C:/tmp/xxx.png`），与 v0.4.67 基线逐张比对；`dumpsys package com.redtv.tv | grep flags=` 确认装机态。→ **实际口径（裁定后仅雷电单台）**。
**结果：** 首页/详情/播放截图在案（`s8-1.png`、`s8-2-rail.png`、`s8-3-right.png`、`s9-home.png`、`s9-player.png`、`s9-playing.png`、`clock-1~4.png`、`r0-home.png`、`r1-now.png` 等，均带时间戳），与基线一致；`dumpsys package com.redtv.tv` 装机态（firstInstallTime / lastUpdateTime / flags）已录。

- [x] **Step 6: 采后红线复查**（记忆既有口径：新增必须逐条过复查页）
Expected: 新增条目全部过闸门；若出现非红色条目，立刻按 [[project-red-theme-baseline]] 的清退双路处理，并把误伤词补进连坐审计。
**结果：** 采后待查 **678 条**（复查页口径：alive 且 `create_time` > 游标；三日桶 34+581+63）已全部进两份人工裁决清单——主清单 169 条（`C:/tmp/src8/裁决清单.md`）+ 补充 509 条（`C:/tmp/src8/裁决清单-补充509.md`），逐条等用户回执；条目级闸门零放松（Task 5 测试在案）。

---

## Self-Review

1. **Spec coverage**：需求①「窗口按接口最大」→ Task 5（`pageLimit` 跟 pagecount + 5000 硬保险）；「采过不再采」→ Task 1（补 vod_time）+ Task 3（水位线纯逻辑）+ Task 4（存哪）+ Task 5（接进循环、取消整轮过期）；分类宽度这一层是取证后新增的必要前提 → Task 2。需求②（不以搜索失败掉接口）是评估口径，无代码，归 #213 报告。需求③（主/备、紧急顶上）→ Task 4（`role` 列）+ Task 6（排序）；**角色数据本身**（哪站做备）等 #213 横向对比报告出来后单独一条 boot 迁移落，不在本 plan 内。需求④⑤ → Task 0。
2. **Placeholder scan**：Task 4 Step 1 里的 `V1_VIDEO_SQL`/`V1_SOURCE_SITE_SQL`/`V1_MASTER_SQL` 是"从 `schemas/1.json` 逐字抄旧 schema"的执行说明，不是 TBD——落地时必须真抄，不许 `TODO`。Task 6 Step 1 的"只塞备用源行"用例要写真 body。
3. **Type consistency**：`Watermark.newestSeenMs` 与 `SourceCursorEntity.newestMs` 是两个名字（实体侧带 `deep_done: Int` 因为 Room 存布尔要 `TypeConverter`，项目今天没有任何 TypeConverter，所以整型 0/1 落地、`Watermark` 侧布尔）。`PageWindow.pageLimit`/`hitCap` 在 Task 5 与自检里同名同号。`CategoryScope.dramaTypes` 返回 `List<Int>` 且零命中给 `listOf(0)`，与 `CollectorService` 原 `typeIdsToFetch` 口径一致。

**执行方式待定：** Subagent-Driven（每任务派新 agent + 任务间复审）或 Inline（本会话按 executing-plans 逐段跑、卡点复核）。
