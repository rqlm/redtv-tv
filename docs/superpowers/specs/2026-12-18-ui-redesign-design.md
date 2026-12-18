# UI/UX 重做设计：「放映厅 · 红幕鎏金」

> 日期：2026-12-18
> 用户裁定：使用 apple-design-skill（HIG 评审 + Improvement 模式）重做 UI/UX；**硬约束：不许弄坏任何功能**。
> 覆盖冲突：本文件取代 AGENTS.md「UI 不变」对本次改动的约束；其余硬约束（红线、git、密钥、设备、门禁）不变。

## 1. 目标与边界

- 只改视觉层与信息层级：颜色、字体、间距、圆角、焦点表现、控件外观、文案资源化。
- **不动**：业务逻辑、状态机、导航路由、焦点落点与恢复算法、`testTag`/语义、日志与 `PerfLog` 锚点、数据库/采集/播放链路。
- 保留的约束：`home/player` 目录单文件 ≤700 行；`HomeUiStructureGuardTest` 所列用户可见文案仍在 `strings.xml`。

## 2. Token 体系

### 2.1 颜色（语义单一职责）

| Token | 值 | 语义 | 对比度（对 ink / 白字） |
|---|---|---|---|
| `Ink` | `#0F0B0A` | 页面底 | — |
| `Surface` | `#1C1513` | 卡片/面板 | — |
| `Raised` | `#2A201C` | 浮起表面、输入框、芯片 | — |
| `Hairline` | `#3A2C26` | 分隔线/描边 | — |
| `Ivory` | `#F6EFE4` | 正文 | 17.14:1 |
| `Muted` | `#C9BBAE` | 次要信息 | 10.44:1 |
| `Crimson` | `#C62828` | 品牌/主操作/进度/选中指示 | 白字 5.62:1 |
| `CrimsonDeep` | `#8E1B1B` | 选中/已播底色 | 白字 9.04:1 |
| `CrimsonText` | `#FF8A7A` | 深底上的红色文字（强调值/提示） | 8.55:1 |
| `Gold` | `#E9B44C` | **仅焦点环** | 10.35:1 |
| `Error` | `#FF8A80` | 错误文案 | 8.58:1 |

### 2.2 字阶（系统字体，单字族）

displaySmall 32/40 Bold（页标题、品牌字标）· headlineMedium 30/38 Bold（轮播标题）· headlineSmall 26/34 Bold（板块标题）· titleLarge 26/34 SemiBold · titleMedium 22/30 Medium（卡片标题、按钮）· bodyLarge 22/32 Normal（简介、正文）· bodyMedium 20/30（说明文字）· bodySmall 18/26（次要说明）· labelLarge 22/28 Medium · labelMedium 18/24 Medium（角标/胶囊）· labelSmall 16/22 Medium（最小字，不再更小）。

### 2.3 布局与动效

- 页边距 48dp（10 英尺安全区）；板块间距 20dp；海报圆角 12dp；按钮圆角 14dp；胶囊全圆角。
- 焦点：鎏金 3dp 环 + 1.05 缩放 + 200ms `FastOutSlowIn`；全 App 统一，不再有「按页关环」。
- 不再使用白底黑字标题条：焦点由环 + 缩放 + 字色提亮表达，海报保持完整。

## 3. 分屏改动

| 屏幕 | 改动 |
|---|---|
| 首页 | 页头：象牙白 32sp 品牌字标 + 朱砂印点；搜索/设置改幽灵胶囊（聚焦鎏金环）。轮播：海报直出无外框、标题 30sp、说明暖灰、CTA 改正红胶囊、圆点激活为正红长条。继续观看/最新入库/全部影视：统一 `SectionTitle`（正红竖条 + 26sp），页边距 48dp，卡片统一焦点环。 |
| 海报卡 | 去棕底卡片框；海报 12dp 圆角 + 阴影；聚焦鎏金 3dp 环 + 1.05 缩放 + 标题提亮加粗；角标统一深色 scrim 胶囊（进度左下、集数右下），"当前焦点"改小号 scrim 胶囊保留（不靠颜色单一通道表达焦点）。 |
| 详情 | 返回 → 海报 + 标题（32sp）→ 元信息改三枚胶囊 → 主按钮（正红大按钮）+ 线路提示（暖灰）→「选集」→ 6 列选集格（当前集正红描边 + 金/黄"看到此集"字，聚焦正红底 + 鎏金环）→「简介」22sp/32 行高暖灰。 |
| 播放 OSD | 顶栏：片名 26sp 白 + 集数 scrim 胶囊（不再用金色）；中部：缓冲/已暂停/看完 scrim 大胶囊；底部：26sp 时间 + 8dp 进度条（已播正红、轨道象牙白 22%）+ 三枚按键胶囊「确定 暂停/播放」「左/右 快退/快进 15 秒」「上/下 换集」。 |
| 设置 | 左栏：选中 = `Surface` + 正红指示条；聚焦 = `Raised` + 鎏金环；摘要 16sp 暖灰、警示用 `CrimsonText`。右栏：小节标题 20sp 暖灰、分组 `Surface`、可点行聚焦鎏金环、强调值 `CrimsonText`、反馈 `CrimsonText`；接口列表名称 22sp、URL 18sp 暖灰。 |
| 搜索（新功能） | 页头标题改象牙白；输入框 `Raised` 底、鎏金焦点环；结果卡统一焦点环；提示文字层级与色板对齐。 |
| 复查 | 证据/角标改用 `CrimsonText`/`Muted` 语义色；其余结构不动。 |

## 4. 验证

1. `bash ./gradlew --offline --no-daemon --max-workers=1 :core:data:testDebugUnitTest :core:spider:testDebugUnitTest :app:testDebugUnitTest --continue` 全绿。
2. `bash ./gradlew --offline :app:lintRelease` error=0。
3. `bash ./gradlew --offline :app:assembleDebug` 成功。
4. 视觉口径守卫测试（`VideoCardStyleTest`）与 OSD 仪器测试按新口径更新；设备截图轮次由用户侧模拟器/盒子完成。
