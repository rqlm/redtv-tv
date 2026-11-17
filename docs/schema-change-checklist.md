# Schema 变更 Checklist

> 目标：改一次表结构，不漏任何一处，老设备开库不崩、备份恢复不被拒。
> 配套守卫：`SourceContractAndSchemaGuardTest.schemas 目录最大版本等于 AppDatabase 版本`。

改 Room schema（加列/加表/改类型）时，**必须**按顺序完成以下各项。任何一项漏改，
要么老设备开库当场崩（version 与迁移不匹配），要么备份恢复被 `identity_hash` 判为不匹配而拒收。

## 必改清单

- [ ] **Entity 加字段**：在对应 `@Entity` 类里加字段（含 `@ColumnInfo` 命名）
- [ ] **version +1**：`AppDatabase.kt` 的 `@Database(version = N)` 递增
- [ ] **写 Migration**：在 `AppMigrations` 里新增 `V(N-1)_TO_V(N)`，`addMigrations` 里登记
      - 存量升级路径必须覆盖（老库 → 新库）；用 sqlite-jdbc 在预置库副本上跑通
      - **不开** `fallbackToDestructiveMigration`：设备端片库是唯一副本，破坏性回退等于清库
- [ ] **schema JSON**：Room 编译后会在 `core/data/schemas/.../N.json` 落盘，确认入库
- [ ] **备份 identity_hash 提示**：确认恢复侧判据（`LibraryBackupGate.IDENTITY_HASH_SQL`）仍成立
- [ ] **迁移测试**：补一条「老库升级后可读」的测试（sqlite-jdbc 在预置库副本上跑）
- [ ] **守卫一致性**：`schemas/` 最大版本 == `AppDatabase.version`（`SourceContractAndSchemaGuardTest` 会拦）

## 验收

- [ ] `:core:data:testDebugUnitTest` 全绿（含迁移测试与 schema 守卫）
- [ ] 模拟器/真机三路径：存量覆盖升级、全新安装、备份恢复，均通过
- [ ] 无破坏性回退、无 `DROP TABLE`（片库是唯一副本，回退不可逆）

## 反模式（禁止）

- 只改 Entity 不改 version/Migration → 老设备开库崩
- 只改 version 不写 Migration → 开库时 Room 报版本不匹配
- 用 `fallbackToDestructiveMigration` 省事 → 等于把"升级"变成"清库"
- 手改 `schemas/*.json` → schema 与代码分叉，守卫变红