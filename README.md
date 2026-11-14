# redtv-tv — 红色主题 Android TV 影视客户端

无服务器的 TV 端影视聚合 App：19 个 CMS 采集接口 + 本地 Room 片库 + Media3 播放器，
遥控器操作，面向红色主题（抗战 / 革命历史 / 军旅）内容。

## 名称口径（四个名字各有所指，本仓文档统一按此表）

| 口径 | 值 | 唯一出处 |
|---|---|---|
| 应用安装显示名（桌面 / 设置里那一行） | **简单点** | `app/src/main/res/values/strings.xml:3` 的 `app_name`，经 `AndroidManifest.xml:25` 的 `android:label` 打进 APK |
| 应用包名 applicationId | `com.redtv.tv` | `app/build.gradle.kts:54` |
| 仓库 / 工程名 / 归档产物名前缀 | `redtv-tv` | `settings.gradle.kts:39` 的 `rootProject.name`；归档件 `release/redtv-tv-v<版本>.apk` |
| 内容定位（对外副标题） | 红色主题（抗战 / 革命历史 / 军旅）Android TV 单机影视客户端 | 本文件首行 |

「简单点」是**装到电视上显示的名字**（用户裁定沿用，`strings.xml` 不动），
`redtv-tv` 是**工程名**，两者并列不是笔误。要改名必须同时改 `strings.xml` + 本表 +
`docs/PROJECT_GUIDE.md` §1 + `RELEASES.md`，并重新出包——只改文档或只改安装包都会让口径再次分裂。

当前交付版本：**v0.4.79-offline（versionCode 83）**

| 项 | 值 |
|---|---|
| APK | `release/redtv-tv-v0.4.79-offline.apk` |
| 大小 | 31,467,845 字节 |
| MD5 | `796b060fae3b9c55b30b3603aec3a31c` |
| 提交 | 轻量 tag `v0.4.79-offline` = 文档提交 `c255821`（未 push） |
| 上一版 | v0.4.78-offline / versionCode 82 / 31,463,748 字节（交付包口径见 RELEASES v0.4.78 段） |

> 本文档描述上表这个**交付包**的源码与行为；`docs/PROJECT_GUIDE.md` 的版本头与 §2/§4/§8 已同步至 v0.4.79 口径，其余小节尚未逐节重写，二者不一致时以本表与 RELEASES 为准。
> 本版内容 = 用户 10-31 八条需求的四屏交互批（#2 标题白底条 / #3 测速排队 / #5 全线路判死退回 / #6 设置页初始焦点 / #7 已看完栏按左 / #8 关于栏纯看 + 同区间早先四条），逐条读数与门禁见 [RELEASES.md](RELEASES.md) 的 v0.4.79-offline 段。

## 快速构建

环境：**JDK 17** + 仓库自带 Gradle 8.7 wrapper。JDK 路径写在仓库外：

```properties
# ~/.gradle/gradle.properties
org.gradle.java.home=C:\\path\\to\\jdk-17
```

```bash
bash ./gradlew --offline :app:assembleDebug
bash ./gradlew --offline :app:testDebugUnitTest
bash ./gradlew --offline :app:lintRelease
bash ./gradlew --offline :app:assembleRelease
```

release 签名从仓库外的 `~/.gradle/redtv-signing.properties` 读取；仓库内不含任何密钥。
安装：`adb install -r release/redtv-tv-v0.4.79-offline.apk`（保留片库数据的原地更新）。

提交前的两道门禁不是“记得就跑”：仓里 `tools/git-hooks/pre-commit` 是快门禁正本（只跑秒级的
守卫测试：日志卫生 / 归档命名 / `.gitattributes` 二进制声明 / 首帧门闩对账），克隆后手动装一次：
`Copy-Item tools/git-hooks/pre-commit .git/hooks/pre-commit -Force`。全量门禁（`--rerun-tasks` 的单测
+ `lintRelease`）仍是出正式包前的硬前置，现行读数不手填，见 [RELEASES.md](RELEASES.md) 顶部
「账本更正与增量登记」第一段。

## 功能一览

- 首页：轮播 / 继续观看 / 全部影视网格 / 搜索 / 回到顶部
- 详情：线路排序、后台测速、选集、续播、顶部返回
- 播放器：单线起播总预算 19 秒（URL 后缀定型免探测、探测独立 4 秒、看门狗吃剩余预算）、自动换线、±15 秒快进、HLS 中插广告结构识别、片尾处理
- 设置：影视接口 / 已看完 / 采集复查 / 存储空间 / 片库备份 / 关于
- 采集：19 站 CMS、600 秒分段续跑、时间水位线、红线过滤 + 人工复查
- 本地小模型：题名 n-gram 分类器，默认只排序不拦截

## 目录

```
app/src/main/            源码、AndroidManifest.xml、assets、res
app/schemas/             Room schema
ARCHITECTURE.md          模块边界、依赖规则、启动装配顺序、变更入口
docs/PROJECT_GUIDE.md    接口文档 / 功能说明 / 播放流程 / JSON 示例 / 已知问题
docs/DEPLOY-TV.md        TV 端装机→备份→回滚→验收手册
docs/release-checklist.md 发布门禁 / 产物验收 / 回滚清单
docs/new-source-checklist.md 新增采集源的验证与登记流程
docs/ci-signing.md       CI 与 release 签名 Secrets 配置
docs/screenshots/        7 张界面截图（本地档案，不入库）
docs/route-d-library-backup.md
RELEASES.md              逐版本发布与验证记录
tools/trainer/           电脑端模型训练器（不参与 APK）
tools/git-hooks/         提交钩子正本（快门禁，需手动装进 .git/hooks）
release/                 当前版本 APK 与混淆地图归档
```

## 界面

截图采集于 2026-10-22（雷电模拟器 / Android 9 / 1920×1080），对应 **v0.4.72-offline**，
随源码包 `redtv-tv-v0.4.72-source-and-docs-20261022.zip` 一并交付；逐张说明见
[docs/PROJECT_GUIDE.md](docs/PROJECT_GUIDE.md) §5。
这 7 张 PNG 按用户 2026-10-23 裁定**不进 git**（`docs/screenshots/` 已写进 `.gitignore`，防止后续批量 `git add` 误收），
所以新克隆里下面的图片链接是空的，看图以上述交付件 zip 为准；要改这个口径需用户重新裁定。

![首页](docs/screenshots/01-home.png)
![播放器](docs/screenshots/05-player-controls.png)

## 已知限制（摘要）

- 只在雷电模拟器（Android 9）完成设备验证，真机 0 台。
- 采后复查仍有大量条目待人工裁决（截图时 417 部），数字随采集变化。
- 19 站中 7 站搜索通道不可用；广告跳过无法保证 100%。
- 预置片库只在首次安装时复制，升级不会覆盖用户片库。
- 视频地址来自第三方接口，本项目不存储、不分发视频文件。

完整说明见 [docs/PROJECT_GUIDE.md](docs/PROJECT_GUIDE.md)，发布记录见 [RELEASES.md](RELEASES.md)。
