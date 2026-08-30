# Health Connect 历史归档

> 归档日期：2026-08-30（基线：commit cb922b9）
> 结论：**国行设备没有 Health Connect 数据通道**——此前实验实测验证：授权全链路走通（授权页可弹、可允许）后，HC 内始终无任何数据，步数/距离从未读出。健康数据改由 **Gadgetbridge 通路唯一承载**（见 docs/健康页完善方案.md §2）。
> 本文件夹用途：把 HC 时期的历史遗留代码与排障记录集中归档，供论文/复盘引用；HC 相关排障条目**同时保留**在 docs/项目排障记录.md（编号 4.1–4.5 不变）。

## 归档内容

| 文件 | 说明 |
|------|------|
| `排障与验证存档.md` | HC 时期排障条目副本（4.1–4.5：依赖版本 / 平台命名 / 授权契约 / Manifest 权限 / rationale intent 反编译定位）+ 构建环境变更史 + 真机授权验证记录。主记录见 docs/项目排障记录.md |
| `HealthConnectManager.kt` | HC SDK 可用性检查、权限集维护、授权契约创建（原样快照） |
| `HealthRepository.kt` | 今日步数/距离聚合查询（`readTodayStepsDistance()`，原样快照） |
| `HealthRationaleActivity.kt` | 授权说明页（rationale intent 目标，原样快照） |
| `集成点摘录.md` | 散落在其他文件里的 HC 代码片段快照：HomeViewModel（全量）、HomeScreen 的授权横幅与取数、Manifest 权限/queries/rationale 注册、gradle 依赖 |

## 与应用代码的关系

- **2026-08-30（P1）已完成应用内全部移除**：三个专用 .kt、Manifest 健康权限/queries/rationale 注册、gradle 依赖（connect-client 1.1.0）、HomeViewModel/HomeScreen 的全部 HC 引用均已删除——**本归档即唯一完整副本**；
- 原路径：`android/app/src/main/java/com/scheduleplan/data/health/HealthConnectManager.kt`、`HealthRepository.kt`、`com/scheduleplan/HealthRationaleActivity.kt`；
- 三个 .kt 文件为移除前的原样快照，**不参与编译**（在 docs 下，不在源码树）。

## 如需恢复（假设性场景）

仅当未来换用带 HC 通道的设备（非国行 ROM + 装有可同步数据的健康源）时才有意义：从本文件夹取回三个 .kt 与集成点摘录中的 Manifest/gradle 片段即可重建链路；数据源策略决策仍见 docs/健康页完善方案.md §2。
