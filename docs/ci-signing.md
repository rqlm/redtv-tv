# CI 签名与发布链路

本文件是 P0-1 的配套说明，对应：

- `.github/workflows/ci.yml`：日常门禁，只跑 lint、单测、debug 组装，不接触正式签名。
- `.github/workflows/release.yml`：正式签名发布，密钥由 GitHub Encrypted Secrets 注入。

## 1. 工作流分工

| 工作流 | 触发 | 产物 | 是否需要签名 Secrets |
|---|---|---|---|
| `ci.yml` | push/PR 到 main/master/develop | lint 报告、单测报告、debug APK | 否 |
| `release.yml` | 推送 `v*` 标签；或手动 `workflow_dispatch` | 签名 release APK、mapping、SHA256SUMS；标签触发时创建 GitHub Release | 是 |

> 日常 CI 不再执行 `assembleRelease`。原因是 `app/build.gradle.kts` 的签名守卫会在缺少
> `~/.gradle/redtv-signing.properties` 时主动让 release 任务失败；PR/fork 环境没有密钥，
> 把 release 放进日常 CI 会让门禁永久变红。

## 2. 必需 Secrets

在 GitHub 仓库：`Settings → Secrets and variables → Actions → New repository secret` 配置：

| Secret | 内容 | 说明 |
|---|---|---|
| `KEYSTORE_B64` | release keystore 的 Base64 单行文本 | 不要带 `data:` 前缀 |
| `STORE_PASSWORD` | keystore 口令 | 原样写入，不做转义 |
| `KEY_ALIAS` | 签名 key alias | 与 keystore 内一致 |
| `KEY_PASSWORD` | key 口令 | 原样写入 |

生成 Base64：

```powershell
# Windows PowerShell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("C:\path\to\redtv-release.jks"))
```

```bash
# Linux / macOS（输出单行）
base64 < /path/to/redtv-release.jks | tr -d '\n'
```

> 不要把 keystore、Base64 文本或口令提交到仓库、Issue、聊天记录或构建日志。

## 3. 触发方式

### 3.1 日常门禁

```bash
git push origin master
```

或在 GitHub 上发起 PR。CI 应全绿：全模块 `lintRelease`、全模块 `test`（聚合 Android 各模块 debug+release 单测与 `tools:trainer`，带 `--no-build-cache` 防缓存假绿）、`assembleDebug`。

### 3.2 正式发布

```bash
git tag v0.4.80
git push origin v0.4.80
```

`release.yml` 会：

1. 先跑全模块 `lintRelease` 与全模块 `test`（`test` 带 `--no-build-cache`，与日常 CI 口径一致，防缓存假绿）；
2. 校验四个 Secrets 是否齐全；
3. 解码 keystore 到 `$RUNNER_TEMP`（权限 600）；
4. 写入 `~/.gradle/redtv-signing.properties`（权限 600）；
5. 执行 `:app:assembleRelease`；
6. 用 `apksigner` 验证签名并输出证书 SHA-256；
7. 生成 `SHA256SUMS.txt`，上传 APK + mapping + 校验和；
8. 标签触发时创建/更新 GitHub Release；
9. 无论成功失败，清理签名配置与 keystore。

手动触发（Actions → Release → Run workflow）只构建并上传 Artifact，不创建 Release，适合预发验证。

## 4. 验收清单

- [ ] `ci.yml` 在 fork/PR（无 Secrets）上全绿。
- [ ] `release.yml` 在配置 Secrets 后产出 APK，且 `apksigner verify` 通过。
- [ ] GitHub Release 资产包含 APK、`mapping.txt`、`SHA256SUMS.txt`。
- [ ] 日志中搜索不到口令、keystore 内容或 Base64 文本。
- [ ] 失败任务结束后，Runner 上 `~/.gradle/redtv-signing.properties` 与临时 keystore 已删除。

## 5. 密钥轮换与回滚（高风险）

> **更换正式签名密钥会导致已安装设备无法覆盖升级。** 必须先让用户导出片库备份，再换签名。
> 历史上未签名包/换签名包直接覆盖安装会报「安装包解析失败」。

- 备份：keystore 与口令离线保存两份，放在不同介质。
- 轮换：先发布「备份提醒」版本 → 用户导出片库 → 再换密钥发布。
- 回滚：代码回滚到上一个 tag 并重新触发 `release.yml`；不要删除旧 keystore。
- 泄露：立即停止 release 工作流，轮换密钥并按上面的迁移流程处理存量设备。

## 6. 常见失败排查

| 现象 | 原因 | 处理 |
|---|---|---|
| `缺少签名 Secrets` | Secrets 未配置或名称拼错 | 按第 2 节补齐四个 Secret |
| `KEYSTORE_B64 解码后为空` | Base64 含换行/前缀或复制不完整 | 用第 2 节命令重新生成单行 Base64 |
| `release 缺少正式签名配置` | `storeFile` 路径不对 | 确认 `storeFile` 为 Runner 上的绝对路径（工作流已写入 `$KEYSTORE_PATH`） |
| `apksigner` 找不到 | Runner 无 build-tools | 检查 `$ANDROID_HOME/build-tools`；GitHub 托管 Runner 默认自带 |
| 覆盖安装失败 | 签名与已装机版本不一致 | 按第 5 节走备份与换签名流程，不要静默换钥 |
