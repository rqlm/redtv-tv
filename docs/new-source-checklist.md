# 新增采集源 Checklist

> 目标：只加一个 CMS 源，不碰采集主循环，也不让名册在多个文件里漂移。
> 相关：[../ARCHITECTURE.md](../ARCHITECTURE.md) §8、`core/data/.../BuiltinSources.kt`、`core/spider/.../SiteRule.kt`。

## 1. 先验证接口（不写代码）

目标地址形如 `https://<域名>/api.php/provide/vod/`，逐项实测：

- [ ] **https** 可访问，证书链正常（当前全局只收 https）
- [ ] 分类表：`<apiUrl>?ac=list` 返回 JSON，`class` 数组非空
- [ ] 列表：`<apiUrl>?ac=videolist&pg=1` 返回 JSON，`list` 数组非空
- [ ] 分页：`pg=2` 与 `pg=1` 内容不同，`pagecount`/`total` 合理
- [ ] 搜索：`wd=` 可用性单独记录（**不可用不构成拒绝理由**）
- [ ] 视频地址字段：`vod_play_url` 能解析出 m3u8/mp4，且为 https 或允许的明文

把实测时间、URL、返回条数记进提交说明或 `docs/PROJECT_GUIDE.md` 的源站段。

## 2. 定 role

- `role = 0`：主源，只在“守一个内容圈且覆盖稳定”时使用（当前主源：暴风、极速、樱花）
- `role = 1`：备用源，常规新增一律用 1

## 3. 登记名册（唯一改动点）

`core/data/src/main/java/com/redtv/tv/core/data/BuiltinSources.kt` 的 `BUILTIN_SOURCES` 追加一行：

```kotlin
BuiltinSource("源名", "https://xxx/api.php/provide/vod/", role = 1),
```

- [ ] 只加这一行；`DataInitializer.DEFAULT_SOURCES` 与 `SiteRoleMigration.BACKUP_URLS` 自动派生，**不要手改这两个文件**
- [ ] 源名不与既有条目重名（名册按名去重）

## 4. 特殊 HTTP 行为（没有就跳过）

仅当该站与默认行为不同，才在 `core/spider/src/main/java/com/redtv/tv/core/spider/SiteRule.kt` 注册：

```kotlin
object XxxSiteRule : SiteRule {
    override val uaTail = " xxx-client"
    // 其它按需覆写：allowHttp1 / pageParam / typeParam / listAcValue / categoryAcValue
}

SiteRuleRegistry.register("xxx.com", XxxSiteRule)
```

- [ ] 不修改 `CmsFetcher` / `HttpClient` 来给单站开洞
- [ ] 该站若要求 http 明文，先确认是否为唯一方案；当前策略默认拒绝 http

## 5. 测试

```bash
bash ./gradlew --offline :core:data:testDebugUnitTest
bash ./gradlew --offline :core:spider:testDebugUnitTest
```

- [ ] 现有名册派生测试通过（数量、role 分布随新条目更新）
- [ ] 若新增了 `SiteRule`，补一条按域名命中该规则的 CmsFetcher/SiteRuleRegistry 用例
- [ ] `SpiderDependencyGuardTest` 仍通过（不得为加源引入 data → spider 反向依赖）

## 6. 采集冒烟（真机/模拟器）

- [ ] 设置页“影视接口”能看到新源，且可单独触发采集
- [ ] 一轮采集后该源有入库条目（`SiteOutcome` 无连续失败）
- [ ] 断网/超时下该源失败不影响其它源入库
- [ ] 采集断点可续跑（杀进程重启后不从头再来）

## 7. 内容合规

- [ ] 抽 20 条新源条目过红线规则，误收率可接受
- [ ] 进入复查队列的条目有人工裁决口径
- [ ] 明显非红色主题的站点直接拒绝接入（内容底线优先于覆盖率）

## 8. 文档同步

- [ ] `README.md` 的“19 个 CMS 采集接口”数字改为新数量
- [ ] `docs/PROJECT_GUIDE.md` 的源站清单/接口段同步
- [ ] 提交说明写清：源名、实测时间、返回条数、role、是否需要 SiteRule
