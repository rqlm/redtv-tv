# PURGE-17 v21 清退《穿书末世我靠系统囤货逆袭第四季》(2026)（2026-10-19）

用户 2026-10-19 原话第 7 项：「穿书末世我靠系统囤货逆袭第四季 清退」。

## 定性：与 v16 同型，asset 侧无可改

| 证据 | 读数 |
|---|---|
| 预置片库 `assets/redtv.db` 逐条查题名 | 无此行（`C:/tmp/lib_flat.tsv` 1345 行全扫题名零命中） |
| 结论 | 该条只存在于设备自采库，靠来源自报「抗战」过分类器爬上来 |
| 处置 | 只加 `PURGES` 一条 + `VERSION` 20→21，**asset 库一字未动**（v16 同判） |

## 防回采：走体裁词，不走整名黑名单

`NEGATIVE_TITLE` 补 `穿书|末世|囤货`。剧名**没有**进 `TITLE_BLACKLIST`——v10/v16 的教训是
同族标题换一套说辞就会重新上架，抄整名拦不住下一部。

五维连坐普查（修正版脚本 `C:/tmp/census2.pl`，语料 1345 行 / 879 活 / 豆瓣双片单 1501 行 / 简介总表 1140 行）：

| 词 | 活标题 | 活简介 | 片单名 | 总表名 | 总表简介 |
|---|---|---|---|---|---|
| 穿书 | 0 | 0 | 0 | 0 | 0 |
| 末世 | 0 | 0 | 0 | 0 | 0 |
| 囤货 | 0 | 0 | 0 | 0 | 0 |
| 逆袭（候选，未收） | 0 | 0 | 0 | 0 | 0 |
| 系统（候选，**拒收**） | 0 | **5** | 0 | 0 | **2** |

`系统` 的 5 条活简介命中逐条报名（脚本 `C:/tmp/sys_titles.pl` 实跑）：
古城谍影 / 特殊使命 / 决杀 / 誓言 / 谍战之特殊较量；总表 2 条：谍战之特殊较量 / 无懈可击。
全是真谍战剧的正当文案，黑名单连简介一起查，收了就连坐——与「闺秀」「禁军」同判。
`逆袭` 今天五维零命中，但它是普通叙事动词、不是体裁自陈，不值这个风险，同样未收。

**普查踩坑（要记）**：首版 `census.pl` 把简介侧映射回标题再匹配，导致「活简介/总表简介」两列结构性恒 0
（假绿）。是拿已发表基线做 trust check 才发现的（爱情 简介必须 57，实测 0）。修正版先用四条已知事实
（爱情 59/33、禁军 1、闺秀 2、王妃/修仙 0）验过才敢信那三个 0。

`RedLineWordCollateralTest` 10/10 **未改一行就通过**——这本身就是三词零连坐的独立证明。

## TDD 红-绿-变异

RED：`VideoNormalizerTest` 新增「网文囤货短剧即便来源自报抗战也判非红色」等 3 条断言，跑到变红。
GREEN 后聚焦三件套：`VideoNormalizerTest` 49/0/0、`RedLinePurgeMigrationTest` 9/0/0、
`RedLineWordCollateralTest` 10/0/0（读 XML 计数，不看控制台——中文用例名在控制台代码页里会糊）。

变异对照三轮，每轮起手 `rm -rf app/build/test-results/testDebugUnitTest`（编译失败不重写 XML，上一轮 failures 会冒充证据）：

| 轮 | 拆掉什么 | 结果 |
|---|---|---|
| M1 | `NEGATIVE_TITLE` 去掉 `\|穿书\|末世\|囤货` | 68 tests / **1 failed**：`网文囤货短剧即便来源自报抗战也判非红色`（expected null, but was:\<抗战\>） |
| M2 | 删掉 v21 `Entry` | 68 / **3 failed**：`每轮裁决的条目都要落在其中一张表里`、`v21 用户点名的囤货短剧在清退表里`、`每条清退裁决都对得上拒采依据` |
| M3 | 删掉 `NOT_BLACKLISTED` 新键 | 9 / **1 failed**：`每条清退裁决都对得上拒采依据` |

三轮复原后 md5 与 GREEN 基线逐字相同（`C:/tmp/purge17-md5-green.txt`）：
`VideoNormalizer.kt` 2bcd7191695a034e4ba9841ad49dc527 ·
`RedLinePurgeMigration.kt` f10616935c167e528c26aa4cf1fb5d59 ·
`RedLinePurgeMigrationTest.kt` a043d50581854bf911c53ba25ce52b4f

## 全量门禁（实跑数）

- 全量 JVM 单测：BUILD SUCCESSFUL，65 份 XML 汇总 **tests=594 failures=0 errors=0**。
- `lintRelease`：BUILD SUCCESSFUL in 31s，报告尾行 **0 errors, 13 warnings**（口径只看 error，通过）。
  注：与记忆里登记的「22 warning」基线不一致，本轮只读到 13；差异原因未取证，不编解释。
  门禁只看 error ⇒ 0 error 通过；warning 一条没去清。

## 落点

- `app/src/main/java/com/redtv/tv/core/data/RedLinePurgeMigration.kt`：`VERSION=21` + v21 `Entry` + 对象 KDoc 一段
- `app/src/main/java/com/redtv/tv/core/spider/VideoNormalizer.kt`：`NEGATIVE_TITLE` 三词 + 候选词拒收理由
- 测试：`VideoNormalizerTest`（新 3 断言）、`RedLinePurgeMigrationTest`（台账 193、`NOT_BLACKLISTED` 新键、v21 归表）
- 生效范围：`VERSION` bump ⇒ 老设备开机重跑 `apply()` 认领设备行；新装设备无此行，本迁移即足够。
  换年复活的兜底同 v16/v20，走采后复查页人工重审。

本轮**未打版、未提交、未 push、未动 tag**（用户 2026-10-19 计划原话）。
