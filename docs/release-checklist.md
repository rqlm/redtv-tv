# 发布 Checklist

> 目标：任何未参与开发的人，只照本文件也能从 master 产出一个可装机、可回滚的正式包。
> 相关：[ci-signing.md](ci-signing.md)（Secrets）、[DEPLOY-TV.md](DEPLOY-TV.md)（装机取证）、[../ARCHITECTURE.md](../ARCHITECTURE.md)（构建约束）。

## 0. 前置条件

- [ ] 本机 JDK **17**，Gradle 用仓库自带 8.7 wrapper
- [ ] `~/.gradle/gradle.properties` 指向 JDK 17（或 `JAVA_HOME` 正确）
- [ ] 依赖已入离线仓，构建可加 `--offline`
- [ ] 本地发布：`~/.gradle/redtv-signing.properties` 存在且四个字段齐全（`storeFile/storePassword/keyAlias/keyPassword`）
- [ ] CI 发布：仓库已配置 `KEYSTORE_B64`、`STORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD` 四个 Secrets
- [ ] 工作区干净：`git status --short` 无未提交改动（`release/mapping/*.gz` 归档件除外）

## 1. 定版本

- [ ] 改 `app/build.gradle.kts`：`versionCode` +1，`versionName` 按 `0.4.x-offline` 递增
- [ ] tag 名与 `versionName` 一致：`v<versionName>`（例：`v0.4.80-offline`）
- [ ] **不要复用旧 tag**：已存在的 tag 指向旧提交，`release.yml` 会按旧源码构建

## 2. 发布前门禁（必须全绿）

```bash
bash ./gradlew --offline :app:testDebugUnitTest --rerun-tasks
bash ./gradlew --offline :app:lintRelease
bash ./gradlew --offline :app:assembleDebug
```

- [ ] 全量单测 `--rerun-tasks` 通过（不允许只看增量）
- [ ] `lintRelease` **0 error**（warning 不阻断）
- [ ] CI（push 到 `main`/`master`/`develop`）全绿：`.github/workflows/ci.yml` 的 `Lint + Test + Assemble`
- [ ] 若本批改过 `feature/player`，`PlayerFeatureGuardTest` 通过（无死实现）

## 3. 构建正式包

### 3.1 走 CI（推荐）

```bash
git push origin master
git tag v<versionName>
git push origin v<versionName>
```

- [ ] `Release` 工作流 `verify` job 通过（全模块 `lintRelease` + 全模块 `test`，`test` 带 `--no-build-cache` 防缓存假绿）
- [ ] `build-release` job 通过（Secrets 注入 → assembleRelease → apksigner 校验）
- [ ] GitHub Release 已创建并挂上 APK、`mapping.txt`、`SHA256SUMS.txt`
- [ ] `Publish GitHub Release` 未被跳过（只有 tag 触发才执行）

### 3.2 本地构建（备用）

```bash
bash ./gradlew --offline :app:assembleRelease
```

- [ ] 产物存在：`app/build/outputs/apk/release/*.apk`
- [ ] mapping 已归档：`app/build/outputs/mapping/release/mapping.txt`
- [ ] 没有出现“未签名包”或回落到 debug 证书

## 4. 产物验收

```bash
BUILD_TOOLS=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -n 1)
"$BUILD_TOOLS/apksigner" verify --verbose --print-certs <apk>
sha256sum -c SHA256SUMS.txt
```

- [ ] `Verified using v1 scheme: true`、`v2 scheme: true`
- [ ] 证书 SHA-256 与发布证书一致（CI 日志与 `GITHUB_STEP_SUMMARY` 都会打印）
- [ ] APK 大小与本版预期同量级（上一版约 31–34 MB），无异常膨胀
- [ ] `mapping.txt` 与 APK 同批产出，归档进 `release/mapping/`

## 5. 装机验收

按 [DEPLOY-TV.md](DEPLOY-TV.md) 执行，至少确认：

- [ ] `adb install -r` 原地升级成功，片库数据保留
- [ ] `dumpsys package com.redtv.tv` 的 `versionCode`/`versionName`/`lastUpdateTime` 与本次一致
- [ ] 冷启动无 `首帧门禁超时放行（>15000ms）`、无 `迁移链在补拉封顶（30000ms）内仍未收尾`
- [ ] 首页、详情、播放、设置四个主路径可操作
- [ ] 备份导出成功且自验通过（如需验证备份）

## 6. 回滚

- [ ] 保留上一版 APK（同签名），必要时 `adb install -r` 覆盖回退
- [ ] **不要** `pm clear`、不要卸载重装：会丢片库
- [ ] 回滚后确认 `versionCode` 已降回，且片库仍可打开
- [ ] 若本次涉及 Room 迁移，回滚前先导出备份（迁移不可逆）

## 7. 禁止事项

- 禁止静默轮换签名密钥：换 key 会导致已装机无法覆盖升级，必须先导库、再换、再装机
- 禁止用 `bundleRelease`/`assembleRelease` 的无签名产物交付
- 禁止跳过 `--rerun-tasks` 只跑增量测试就发布
- 禁止在日志里回显 `storePassword`/`keyPassword`/keystore Base64
