# M8、原生设备工具、MCP 与记忆库扩展方案

> **更新日期：** 2026-09-13
> **状态：** M8-A 直连验收通过，在线验收因后端迁移延期；M8-B 已确认 XOSS X2 Pro 输出设备原生 RR，用户决定结束追加复测；M8-C 进行中。
> **关联文档：** [健康页完善方案](健康页完善方案.md)、[项目进度记录](../项目过程记录/项目进度记录.md)、[LoverConnect 源码核对记录](LoverConnect源码核对记录.md)、[Twig Memory 源码核对记录](TwigMemory源码核对记录.md)
> **M8-A 进度：** 健康页 P1/P2/P3 已验收，P4 手机直连于 2026-09-13 验收通过。在线对照因后端迁移及网络条件延期，由用户决定不阻塞 M8-B；迁移完成后补验。

## 1. 总体决策

后续不安装、不依赖 LoverConnect（LC），也不把 Twig Memory 作为第二套记忆服务运行。

- LC 只作为手机能力清单和交互方式的参考。选中的能力使用 Android 公共 API 在当前 App 内独立实现，不复制 LC 源码。
- Twig Memory 只作为记忆领域模型的参考。保留当前 Python + MySQL 后端、Android Room 缓存、备份恢复和记忆管理页面，在现有模型上补充证据、推断、纠错和未闭合线索。
- 日常步数、睡眠、血氧和手表压力继续由 Gadgetbridge（GB）提供；专注会话的实时心率与 RR 间期由 XOSS X2 Pro 心率带通过标准 BLE Heart Rate Service 直接提供，二者不混为同一数据源。
- MCP 用于后端 AI 访问受控的统计分析能力和独立工具服务。手机本机能力由 App 执行，App 不直接连接 MCP Server。
- M8 先完成健康页遗留验收，再以“计划—专注行为—生理负荷—计划结果”为主线建立可验证闭环。记忆和通用手机工具扩展不作为 M8 前置条件。

推荐顺序：

1. M8-A：关闭健康页 P3/P4 真机验收缺口。
2. M8-B：验证 XOSS X2 Pro 是否输出 RR-Interval。
3. M8-C：完成绑定计划的专注会话与手机限制闭环。
4. M8-D：接入实时心率、HRV 窗口、数据质量与压力趋势。
5. M8-E：同步后端统计，并通过 MCP 向 AI 提供会话复盘与标签比较。
6. M8-F：数据量满足门槛后启用跨会话关联趋势和个体建议。
7. M9-A：记忆来源、纠错历史和事实/推断区分。
8. M9-B：首批原生只读手机工具。
9. M9-C：扩展通用后端 MCP 工具注册与调用框架。
10. M9-D：未闭合线索和反思任务。

## 2. M8：健康页专注功能与统计闭环

### 2.1 目标与判断边界

用户从一项现有计划手动开始专注。系统记录行为专注、实时心率和可用时的 RR/HRV，将计划类型、专注状态、生理负荷和计划结果放在同一条会话记录中，供后续 AI 分析。

- **行为专注是主判断**：有效专注时间、最长连续段、中断、异常退出和开始偏差。
- **生理负荷是解释变量**：心率、RR 数据质量、RMSSD、SDNN 和窗口趋势，用于描述压力变化和提出休息建议，不直接等同于专注度。
- **计划结果是结果变量**：计划是否完成不进入专注分，避免后续分析“专注与完成”的关系时形成循环。
- 不采集开始前或结束后的主观状态评分。

### 2.2 M8-A 健康页遗留收口

- 真机确认 P3 日内曲线、睡眠阶段条和缺失数据提示。
- 分别验证在线 AI 与手机直连 AI 能读取同一份 GB/Room 健康摘要。
- 无数据、部分数据和完整数据分层展示，缺失值不能按 `0` 参与统计。

验收标准：同一天在页面、直连 AI 和在线 AI 中的步数、睡眠、心率口径一致。该阶段只关闭已有第五期缺口，不扩展实时专注采集。

> **当前进度（2026-09-11）：** 健康页 P1/P2/P3 已验收（P3 于 2026-09-07 通过），P4 手机直连通过、在线待主机名版 APK 复验；M8-A 尚余「在线 AI 与直连 AI 读取同一份健康摘要」的真机对照。详见《[健康页完善方案](健康页完善方案.md)》与《[项目进度记录](../项目过程记录/项目进度记录.md)》。

### 2.3 M8-B XOSS 能力验证

> **当前进度（2026-09-13）：** XOSS X2 Pro 真机已发现 `0x180D/0x2A37` 并确认设备原生 RR。完整日志含 5157 个心率通知；去除一次手动关闭通知形成的 5.99 秒间隔后，主连续段为 5150.17 秒，包含 5151 包、7248 个 RR，按 RR 总时长估算覆盖率 99.74%。其中 7 包为 `Flags=0x00` 的偶发 BPM-only，1 个 RR 为 296.88 ms，按 `300–2000 ms` 门限拒绝后异常率约 0.014%；通知平均间隔约 1.001 秒。手动关闭后可重新订阅，但日志没有真实 GATT 断连事件。设备能力和单连接长时稳定性通过；用户决定不再追加独立复测或真实断连验收，M8-B 以能力结论 `RR_PRESENT` 结束并进入 M8-C。该结论只确认设备具备 RR，不替代 M8-D 的运行时数据质量门。原始日志和设备地址不入库。

XOSS X2 Pro 官方确认支持 Bluetooth/ANT+ 和实时心率，但没有明确承诺输出 RR-Interval。开发前先用 nRF Connect 完成一次能力探针：

1. 连接 BLE Heart Rate Service `0x180D`；
2. 订阅 Heart Rate Measurement `0x2A37`；
3. 检查 Flags 的 RR-Interval present 位；
4. 若存在 RR，按 `1/1024 s` 单位解析并检查连续性、异常值和丢包；
5. 若不存在 RR，首版保留行为专注和实时 BPM，HRV、压力趋势与生理休息建议明确降级为不可用。

不再以 Redmi Watch 6/GB 承担专注期间的实时心率或 HRV。现有 GB 导出数据没有原始 PPI/RR，不能从日内心率点反推可靠 HRV。

### 2.4 M8-C 专注会话与锁定交互

入口放在计划详情和健康页专注卡片。必须绑定一项计划后才能开始；AI 优先匹配已有主标签，需要新标签时先建议，用户一键确认后才创建。一个计划可以包含多次专注会话，每次只确定一个用于统计的主标签，辅助标签仍按现有方式保留。

时长提供 25、45、60 分钟和自定义。状态机固定为：

```text
待开始
  └─ 开始 → 专注中【中断｜完成】
                  ├─ 完成 → 会话完成 + 计划完成
                  └─ 中断 → 暂停中【继续｜结束】
                                ├─ 继续 → 回到专注中
                                └─ 结束 → 会话未完成，计划保持未完成
```

- 专注页使用 [Android 屏幕固定/Lock task](https://developer.android.com/work/dpc/dedicated-devices/lock-task-mode) 配合沉浸模式，显示倒计时、心率、连接状态、必要的休息提示和控制按钮。
- 普通个人设备的屏幕固定仍可由用户通过系统操作解除；无法达到企业 DPC/设备所有者模式的绝对封锁。主动解除后，会话继续运行并记录异常退出起止时间，返回时要求重新固定。
- 手动中断和建议休息都停留在锁定页面。建议休息不计作分心；来电等系统事件单列为系统中断。
- 设备断连时行为计时继续，生理数据标记缺测，不使整场会话失败。

必须保存 `planned_start_at`、`target_duration_sec`、`started_at`、`ended_at`、状态事件及其起止时间。开始偏差保留正负值；有效专注时间扣除暂停、建议休息和异常退出时间。

### 2.5 M8-D 行为评分、HRV 与休息建议

行为专注分为 0–100，保留各分项原值：

| 分项 | 权重 | 依据 |
|---|---:|---|
| 有效专注率 | 40 | 有效专注时间占可评价会话时间的比例 |
| 连续性 | 30 | 最长连续专注段与手动中断情况 |
| 分心控制 | 30 | 异常退出次数与异常退出累计时长 |

目标时长达成率、计划开始偏差、实际会话时长、有效专注时长和计划结果单独展示，不塞入综合分。可评价会话时间定义为“结束－开始－建议休息－系统中断”；手动中断和异常退出仍留在分母中。建议休息从有效专注时间与可评价时间两边同时排除，因此不扣分。

生理结果按数据能力分层：

- 无心率：只生成行为结果；
- 有 BPM、无 RR：只生成心率趋势；
- RR 有效覆盖率达到 70%：生成 RMSSD、SDNN、窗口数据质量和压力趋势；
- 覆盖率不足时保留可用心率，HRV 结论标记为不可用，不用零值填补。

参考 [STM32F411 PPG Pulse Monitor（固定 commit）](https://github.com/BruceKe365/STM32F411-PPG-Pulse-Monitor/tree/303f4c070e2563632ab06e6eb1ea4d733556d396) 的 PPI 窗口、RMSSD/SDNN 计算、异常值过滤和低质量时拒绝输出的思路，但不复用其 MAX30102 手指/血氧门控、WESAD 模型权重、标准化参数或压力分数映射。该模型识别的是压力与非压力，并不能直接识别专注。

首版以 60 秒滚动窗口计算趋势，每 30 秒更新一次；只有 RR 质量合格，且连续两个窗口持续恶化时才显示一次“建议休息 3 或 5 分钟”。同一主标签不足 5 次 RR 有效会话时只与本次会话前段基线比较，并标为低置信度；达到门槛后再使用个人标签基线。提醒由 App 本地确定性算法产生，设冷却时间，AI 不参与实时控制。休息期间保持锁定，由用户点击继续或结束。

### 2.6 M8-E 后端存储与 AI/MCP 分析

App 前台服务负责 BLE 连接、持续通知、会话计时、窗口计算和本地休息提醒，通过普通受保护 REST 接口批量同步；高频 BLE 数据不经过 MCP。

后端至少区分以下数据：

- `focus_sessions`：计划、主标签、目标时间、开始偏差、结果和评分分项；
- `focus_events`：中断、建议休息、异常退出、系统中断、重连；
- `focus_hr_samples` / `focus_rr_samples`：原始采样，默认加密保留 30 天；
- `focus_hrv_windows`：HR、RMSSD、SDNN、覆盖率、质量和压力趋势，长期保存；
- AI 建议及其采用时长，长期保存，用于后续评估建议是否有帮助。

统计服务先把原始记录计算成结构化结果，MCP 再向 AI 暴露有限查询工具。AI 不直接读取整批原始 RR，不自动修改计划，也不自动创建标签。

建议的首批工具：

- `get_focus_session_summary(session_id)`；
- `list_focus_history(date_from, date_to, primary_tag_id?)`；
- `compare_focus_by_tag(primary_tag_ids, date_range)`；
- `analyze_health_plan_association(primary_tag_id, date_range)`；
- `get_physiological_load_trend(session_id)`；
- `generate_focus_recommendations(scope)`；
- `propose_plan_tags(plan_id)`。

App AI 的调用链固定为：

```text
App -> 现有后端 AI 接口 -> 模型工具循环 -> 后端 MCP Client
                                            -> focus-analysis MCP Server
                                            -> 统计服务/数据库
                                            -> 工具结果返回模型 -> App
```

### 2.7 M8-F 长期统计与启用门槛

同一主标签至少积累 5 次行为数据有效的会话后，才显示行为专注与计划完成的关联；个体压力基线及生理负荷关联另需至少 5 次 RR 有效会话。样本不足时只显示单次事实与“数据积累中”。所有关系只描述同期变化或观察到的关联，不写成因果结论。

原有周统计保留为后续视图：完成率按“已完成总数 / 有效计划总数”计算；无计划日显示“无计划”，缺测保持为空；睡眠按本地唤醒日与当天计划对齐。AI 先读取确定性统计，再给出最多 3 条可执行建议，建议包括时长时同步保存建议值，供后续按主标签评估。

参考与许可边界：

- [XOSS X2 Pro 官方支持页](https://help.xoss.co/hc/support/articles/1694686144-x2-pro-support)只确认实时心率和 Bluetooth/ANT+；RR 能力以实物探针为准。[Bluetooth HRS 规范](https://www.bluetooth.com/wp-content/uploads/Files/Specification/HTML/HRS_v1.0/out/en/index-en.html)规定 RR 字段可选。
- [Project Lumen](https://github.com/Chloemlla/Project-Lumen)（Apache-2.0）可参考前台计时、恢复和统计；[Zenith](https://github.com/DoomsCoder/Zenith)（Apache-2.0）可参考 UsageStats 分心记录。
- [BLESSED Android Coroutines](https://github.com/weliem/blessed-android-coroutines)（MIT）和 [realtime-heart-rate-monitor](https://github.com/burakyalti/realtime-heart-rate-monitor)（MIT）可参考 BLE HRS、重连、RR 解析和前台服务。
- [Goodtime](https://github.com/adrcotfas/goodtime) 为 GPL-3.0，只借鉴产品交互；[FaceDown](https://github.com/arekbauer/FaceDown)未明确可复用许可，只借鉴概念。

所有代码引入都需在实施时再次核对固定 commit、许可证和与当前 Compose/Room 架构的适配成本。

## 3. LC 启示：改为 App 原生手机工具

### 3.1 能力选择

| 工具 | 实现方式 | 权限与约束 | 阶段 |
|---|---|---|---|
| 电池状态 | `BatteryManager` / `ACTION_BATTERY_CHANGED` | 只读，返回有限字段 | 首批 |
| 屏幕使用总量 | `UsageStatsManager` | 用户单独授予使用情况访问权；固定统计窗口 | 首批 |
| App 使用排行 | `UsageStatsManager` | 只返回前 N 项和汇总 | 首批 |
| App 使用时间线 | `UsageEvents` | 默认关闭；限时段、限条数 | 第二批 |
| 通知 | 复用 `NotificationHelper` 和 ntfy | 由明确业务规则触发 | 不新增通用工具 |
| 步数/睡眠 | 继续读取 Gadgetbridge | 保持唯一数据源 | 不从 LC 借用 |
| 天气 | 独立网络服务或后端 MCP | 需确定数据源和位置策略 | 第二批 |
| 闹钟、音乐、锁屏、截图 | Android Intent/系统 API | 有副作用或敏感权限 | 暂缓 |

首批不需要常驻前台服务。用户在 AI 页面发起请求时按需读取；周期任务继续使用现有 WorkManager/心跳链路。

LC 仓库未发现明确许可证。方案只借鉴“哪些手机信息对 AI 有用”的产品思路，通过 Android 官方 API 和当前项目代码风格重新实现，不复制、移植或改写其源码片段。详细依据见 [LoverConnect 源码核对记录](LoverConnect源码核对记录.md)。

### 3.2 两条调用路径

手机直连模型：

```text
用户 -> DirectChatClient -> 固定工具 Schema -> App 本地执行 -> 工具结果 -> 模型
```

在线后端模型：

```text
用户 -> App -> 后端模型
                |
                +-- device_tool_request（SSE）-> App 本地执行
                <- tool result（受保护接口）--+
```

后端不能直接读取手机 API，因此在线路径需要受控的设备工具桥。请求至少绑定 `turn_id`、`call_id`、工具名、参数和截止时间；结果接口校验用户、设备、调用状态和一次性令牌。工具来自固定白名单，并设置超时、取消和结果长度上限。

模型供应商统一支持 DeepSeek、GLM 和 GPT 三类 OpenAI 兼容接口。后端在 `.env` 中分别保存三套 Base URL、Key 和模型名，数据库只保存当前供应商选择；App 不读取后端 Key。模型页提供三种路由：

- `自动`：优先调用后端，后端不可达且手机直连配置完整时降级。
- `后端在线`：始终调用后端当前选中的模型。
- `手机直连`：绕过后端，使用 Android Keystore 中当前供应商的独立配置。

“手机直连”只表示后端可离线，模型 API 本身仍需互联网。三家手机直连配置相互隔离，切换供应商不会覆盖其他 Key、模型名或 Base URL。

## 4. Twig Memory 启示：增强现有记忆库

详细核对见 [Twig Memory 源码核对记录](TwigMemory源码核对记录.md)。

### 4.1 实际帮助

Twig 把记忆分为原始事件、未闭合线索和对用户的持续理解，并为理解保留证据、置信度、反证和版本。它能补足当前系统四个缺口：

1. `MemoryItem` 已有 `source_message_ids`，但来源尚未形成稳定、可查看的证据链。
2. 事实、偏好、事件和 AI 推断可能存进同一种记录，注入时容易把推断当事实。
3. `is_unresolved` 只能标记单条记忆，不能表示一个问题如何持续、更新和关闭。
4. 当前检索和滚动摘要已经可用，但 `extract_memories` 尚未完成，自动长期记忆链路不完整。

判断：概念价值高、局部实现参考价值中等、直接替换价值低。

### 4.2 保留现有 L1/L2/L3

当前项目的 L1/L2/L3 是记忆重要度/注入层级；Twig 的三层是“事件—线索—理解”的语义分层。两者不是同一维度。现有字段继续保留，新语义通过类型和独立表表达。

### 4.3 第一阶段：来源与纠错

优先完成自动记忆提取，并保证每条 AI 生成记忆都携带消息来源和提取版本。

建议新增：

- `memory_kind`: `fact | preference | event | interpretation`；
- `memory_revisions`: 修改前后内容、操作者、原因和时间；
- 来源查看：记忆页面可展示对应消息摘要；
- 纠错语义：保留原记录和修订记录，当前有效版本单独标记，避免无痕覆盖。

AI 提取的记忆继续先进入待审核。数字、日期、身份信息发生冲突时优先进入待确认状态。

### 4.4 第二阶段：把“理解”从事实中分离

新增 `memory_claims`，字段包括：

- `text`、`boundary`、`conviction`；
- `status`: `pending | active | contested | archived`；
- 证据与反证引用；
- 版本号和复核时间。

Claim 首次生成只进入 `pending`。用户确认后才能进入默认上下文；用户质疑后转为 `contested` 并停止默认注入。提示词使用“可能、目前观察到”等表达，不能把 Claim 陈述为事实。

### 4.5 第三阶段：未闭合线索

新增 `memory_threads` 和证据关联表，描述“一个仍在发展的问题”，而不是继续给单条 Memory 增加布尔字段。至少保存标题、开放问题、状态、最近更新时间、关闭原因和证据引用。

第一版只允许 AI 提议、用户确认合并和关闭。自动聚类、自动重开和复杂反证门槛延后。

### 4.6 上下文包

在现有查询相关检索和滚动摘要之上，生成有上限的结构化上下文：

```text
已确认事实/事件：最多 6 条
相关偏好：最多 3 条
未闭合线索：最多 3 条
已确认的当前理解：最多 3 条，附置信度与边界
近期会话摘要：1 段
```

各部分独立限额，按查询相关性、时间和重要度排序。争议内容、停用内容和无来源的 AI 推断默认不注入。

### 4.7 延后机制与验收

累计一定数量新消息或用户手动触发时，可由现有模型提出 Claim/Thread 变更。任务按消息范围幂等，同一用户串行执行，记录模型、提示词版本、费用和结果。

Twig 的盲推导漂移审计、对照窗口、干预追踪、情感衰减和复杂合并/拆分暂不实施。这些机制成本高，也可能让旧推断自我强化。

建立当前 App 自己的回归集：事实召回、日期/数字冲突、偏好变化、用户纠错、Claim 质疑、未闭合事项关闭，以及上下文长度与延迟。Twig 仓库自报的评测成绩不直接作为本项目效果证明。

## 5. 后端 MCP 服务方案

### 5.1 适用边界

本项目允许两类工具共存：

- 当前后端内部的计划、记忆等低延迟能力继续走 `InternalToolAdapter`；
- 专注统计采用独立的 `focus-analysis` MCP Server，作为第一条可验收的后端 MCP 链路；以后桌面检索、日历、天气等独立能力沿用同一接入方式；
- 手机电池、使用情况和 BLE 采集仍由 App 执行，经 `DeviceToolAdapter` 或普通 REST 同步，不能让后端 MCP 假装拥有手机权限。

```text
App
  -> 现有聊天 API
      -> AI ToolRegistry
          -> InternalToolAdapter（现有计划/记忆工具）
          -> DeviceToolAdapter（通过 App 回调执行）
          -> McpToolAdapter
               -> focus-analysis MCP（专注统计）
               -> 其他白名单 MCP Server
```

App 不直接实现 MCP Client，也不直接访问 MCP 端口。只要现有聊天 API 可达，App 端 AI 就能通过后端的模型工具循环调用 MCP。

在现有 `TOOL_SPECS + _HANDLERS` 基础上抽出统一注册表。工具使用服务命名空间，例如 `focus__get_session_summary`。只有静态配置允许的服务和工具进入模型 Schema；服务返回的工具名不能自动获得信任。

每次调用都做参数 Schema 校验、用户与数据范围校验、超时、返回值截断、错误隔离和结构化审计。写文件、执行命令、发送消息等副作用工具需要单独权限策略，不能向模型暴露任意 Shell、SQL 或目录访问。

### 5.2 创建和运行自建 MCP Server

推荐使用官方 Python SDK v2，MCP 服务与主后端分进程运行。单机先绑定 `127.0.0.1`；跨主机时才启用 HTTPS、鉴权和固定来源。

最小服务：

```python
from mcp.server import MCPServer

mcp = MCPServer("focus-analysis")

@mcp.tool()
def get_focus_session_summary(session_id: str) -> dict:
    """返回当前用户可访问的单次专注会话统计摘要。"""
    return focus_service.get_session_summary(session_id)
```

开发时用 Inspector 验证工具 Schema 和返回值：

```powershell
uv add "mcp[cli]"
uv run mcp dev server.py
```

后端以 Streamable HTTP 运行并仅监听本机地址，实际端口写入环境配置，不硬编码进 App：

```powershell
uv run mcp run server.py --transport streamable-http
```

后端配置至少包含服务名、MCP URL、允许工具、连接超时和调用超时。启动后执行 `initialize -> tools/list`，把白名单交集转换为当前模型 API 的 tool schema；模型返回 tool call 后，后端调用 `tools/call`，再把结构化结果送回同一轮模型。服务不可用时只让该工具失败，聊天仍返回可解释的降级结果。

### 5.3 端到端验收顺序

1. 先实现只读的 `get_focus_session_summary`，使用固定测试会话返回结构化结果。
2. 用 MCP Inspector 直接调用成功。
3. 后端 MCP Client 完成初始化、发现、调用、超时和关闭。
4. ToolRegistry 只注册白名单交集，并完成“模型调用 → MCP → 结果回填 → 模型最终回答”。
5. App 通过现有聊天接口提问某次专注情况，回答能引用该会话的真实分项和数据质量。
6. 断开 MCP 服务后再次提问，App 收到“统计服务暂不可用”的正常回答，后端聊天进程不崩溃。
7. 再增加标签比较、关联分析和建议工具；最后才接入其他用途的 MCP 服务。

官方依据：

- [MCP Python SDK v2](https://github.com/modelcontextprotocol/python-sdk)
- [MCP Client 文档](https://py.sdk.modelcontextprotocol.io/client/)
- [MCP Server 运行方式](https://py.sdk.modelcontextprotocol.io/run/)
- [MCP Transport 规范](https://modelcontextprotocol.io/specification/2026-07-28/basic/transports)

## 6. 工作包与验收

| 工作包 | 结果 | 前置条件 |
|---|---|---|
| M8-A | 健康页 P3/P4 真机闭环 | 当前 Room v11/GB 链路 |
| M8-B | 确认 XOSS 是否提供稳定 RR；形成 BPM-only 降级结论 | nRF Connect + 实物心率带 |
| M8-C | 计划绑定、AI 标签建议确认、锁定计时、中断/继续/结束/完成闭环 | M8-B 可与行为部分并行，但接 BLE 前必须完成能力结论 |
| M8-D | BLE 前台服务、HR/RR 质量、HRV 窗口、行为评分和本地休息建议 | M8-B、M8-C |
| M8-E | 后端存储、统计服务、首个 focus-analysis MCP 工具及 App AI 端到端调用 | M8-D |
| M8-F | 按主标签的长期趋势、计划完成关联和个体建议 | 至少 5 次行为有效会话；生理结论另需 5 次 RR 有效会话 |
| M9-A | 记忆来源、纠错历史、事实/推断分离 | 自动记忆提取设计 |
| M9-B | 电池、屏幕时长、App 排行三个只读工具 | 权限页面和固定 Schema |
| M9-C | 扩展更多白名单 MCP Server | M8-E 的 MCP 闭环稳定 |
| M9-D | Claim 和 Thread 的最小闭环 | M9-A 稳定 |

关键验收：日常健康与实时专注各自只有一个明确数据源；断连和 RR 不可用时能降级；计划结果不进入专注评分；AI 只看到白名单统计工具；App 无需理解 MCP 协议即可在现有对话中获得真实专注分析；记忆中的事实、偏好和 AI 推断能被用户区分、追溯和纠正。

## 7. M8 当前阶段：三仓整合与执行方案

> 调研固定点：STM32 仓库固定在提交 [`303f4c0`](https://github.com/BruceKe365/STM32F411-PPG-Pulse-Monitor/tree/303f4c070e2563632ab06e6eb1ea4d733556d396)；`hrv-analysis` 核对提交 [`4fd889a`](https://github.com/Aura-healthcare/hrv-analysis/tree/4fd889a33c4b78313af924c54ab326622c5a4561)；`XossHrmServer` 核对提交 [`845876c`](https://github.com/troyBORG/XossHrmServer/tree/845876c58a8ece60a4f8f7fa07f0cb536eb370fd)。以下先记录仓库事实，再给出对 M8 的推论，避免把参考实现写成已经验证的 X2 Pro 能力。

### 7.1 STM32 压力指数原型：可复用事实

- 输入不是 BPM 序列，而是从逐搏 PPI 得到的 13 个间期特征：有效间期数、平均心率、平均 PPI、SDNN、RMSSD、SDSD、pNN20、pNN50、PPI 变异系数、相邻差绝对值的中位数/P80/P95、相对中位 PPI 的异常占比。模型是经 `StandardScaler` 标准化后的、类别权重平衡的 Logistic Regression；均值、尺度、系数和截距都固化进 MCU。[训练脚本](https://github.com/BruceKe365/STM32F411-PPG-Pulse-Monitor/blob/303f4c070e2563632ab06e6eb1ea4d733556d396/scripts/train_stress_hrv_model.py) [模型参数](https://github.com/BruceKe365/STM32F411-PPG-Pulse-Monitor/blob/303f4c070e2563632ab06e6eb1ea4d733556d396/training_dataset/models/stress_hrv_model.json)
- 训练源是 WESAD 腕部 BVP（64 Hz），先减中位数并做二阶 `0.5–5 Hz` 带通，再用 `find_peaks` 在正、负极性候选中择优；最小峰距 0.30 秒，prominence 至少为滤波信号标准差的 0.25 倍。仅保留 `300–2200 ms` 的峰间期。训练标签把 WESAD `stress` 当正类、`baseline` 当负类，默认也把 `amusement` 并入负类；40 秒窗口、10 秒步长、至少 28 个间期、主标签纯度至少 80%，并按受试者拆分训练/测试。[训练与窗口源码](https://github.com/BruceKe365/STM32F411-PPG-Pulse-Monitor/blob/303f4c070e2563632ab06e6eb1ea4d733556d396/scripts/train_stress_hrv_model.py)
- 固件实时链路使用 MAX30102 的红光/红外 PPG，采样 100 Hz（10 ms），由固件自身峰值检测产生 PPI；无手指、原始手指判定失败、`finger_score < 4`、心率或血氧无效时不更新。PPI 首先经过 `300–2200 ms` 生理范围和相对当前 BPM 的自适应比例门：常规 `0.70–1.45`，低于 65 bpm 时 `0.58–1.65`，高于 115 bpm 时 `0.64–1.38`；累计至少 6 个候选后，拒绝比例超过 20% 的更新被丢弃。[固件质量门控](https://github.com/BruceKe365/STM32F411-PPG-Pulse-Monitor/blob/303f4c070e2563632ab06e6eb1ea4d733556d396/Core/Src/main.c#L4339-L4426)
- 固件持有最多 80 个 PPI，取末尾覆盖至少 40 秒的数据；至少 28 个有效间期才计算。首次尝试更新间隔 10 秒，已有指数后的常规刷新为 30 秒。心率超过 120 bpm 时界面显示 `-- high HR`，而不是解释为心理压力。[窗口与显示源码](https://github.com/BruceKe365/STM32F411-PPG-Pulse-Monitor/blob/303f4c070e2563632ab06e6eb1ea4d733556d396/Core/Src/main.c#L1460-L1766) [高心率门控](https://github.com/BruceKe365/STM32F411-PPG-Pulse-Monitor/blob/303f4c070e2563632ab06e6eb1ea4d733556d396/Core/Src/main.c#L2650-L2670)
- 输出先是 Logistic 概率，再用训练集中非压力/压力概率中位数 `0.0973/0.8678` 线性映射到指数锚点 `45/82`，加 5 分显示偏移并截断到 `1–99`；显示分段是 `1–29` 放松、`30–59` 正常、`60–79` 中等、`80–99` 偏高。`60` 也被训练报告当压力分类阈值，但这些数字属于该数据、窗口与校准方式，不是通用生理阈值。[模型参数及验证](https://github.com/BruceKe365/STM32F411-PPG-Pulse-Monitor/blob/303f4c070e2563632ab06e6eb1ea4d733556d396/training_dataset/models/stress_hrv_model.json)
- 按受试者隔离的测试集共 842 个窗口，仓库记录 accuracy `0.7411`、precision `0.5498`、recall `0.9275`、specificity `0.6569`、AUC `0.9157`；以指数 60 判断时有 199 个假阳性、19 个假阴性。仓库的本地 MAX30102 数据只作为无压力真值的 smoke test，不能证明模型在新设备或真实使用场景下的压力准确度。[验证记录](https://github.com/BruceKe365/STM32F411-PPG-Pulse-Monitor/blob/303f4c070e2563632ab06e6eb1ea4d733556d396/training_dataset/models/stress_hrv_model.json)
- 模型训练只使用间期特征，没有使用 PPG 波形形态、EDA、呼吸或温度；但从传感器到可用 PPI 的前半段仍与 MAX30102 的光学接触、采样率、峰值检测、手指/血氧质量判断紧密耦合。仓库自身也把功能称为“基于 PPG HRV 的压力指数原型”，不是心理疾病诊断或情绪识别。[项目边界说明](https://github.com/BruceKe365/STM32F411-PPG-Pulse-Monitor/blob/303f4c070e2563632ab06e6eb1ea4d733556d396/README.md)
- 仓库根许可证为 MIT，可在保留版权和许可声明的前提下复用或改写源码。[MIT 许可证](https://github.com/BruceKe365/STM32F411-PPG-Pulse-Monitor/blob/303f4c070e2563632ab06e6eb1ea4d733556d396/LICENSE)

### 7.2 `hrv-analysis`：算法校验工具箱边界

- 该库输入已是 RR/NN 间期，不负责 XOSS BLE 连接，也不输出压力分类。预处理先把默认 `300–2000 ms` 范围外的 RR 置为 NaN，可选择 Malik、Kamath、Karlsson、Acar 或自定义规则移除异位搏动，再做插值；README 明确提醒清洗方法可能显著影响最终特征。[预处理源码](https://github.com/Aura-healthcare/hrv-analysis/blob/4fd889a33c4b78313af924c54ab326622c5a4561/hrvanalysis/preprocessing.py) [README](https://github.com/Aura-healthcare/hrv-analysis/blob/4fd889a33c4b78313af924c54ab326622c5a4561/README.md)
- 它提供 RMSSD、样本 SDNN（`ddof=1`）、SDSD、pNN20/pNN50、平均心率等时域特征，也提供频域、几何和非线性特征。源码说明部分时域特征被用于 1–5 分钟短记录；库本身没有替 M8 证明 40 秒或 60 秒窗口下每种特征都稳定，也没有给出跨设备压力阈值。[时域特征源码](https://github.com/Aura-healthcare/hrv-analysis/blob/4fd889a33c4b78313af924c54ab326622c5a4561/hrvanalysis/extract_features.py#L34-L149)
- 库带有 `is_valid_sample` 辅助判断，其默认规则要求被移除比例不超过 4% 且至少 240 个 NN 间期；这和 M8 计划中的短窗口不是同一口径，不能照搬。M8 应明确自己的覆盖率、拒绝率、连续缺失和最少间期门槛，并通过真实 XOSS 数据校准。[有效样本函数](https://github.com/Aura-healthcare/hrv-analysis/blob/4fd889a33c4b78313af924c54ab326622c5a4561/hrvanalysis/preprocessing.py#L349-L378)
- 该仓库是 GPL-3.0。M8 不把该 Python 包或其源码打进 Android；只在开发阶段作为离线对照工具，Kotlin 端依据公开公式独立实现并用相同 RR 测试向量验证数值一致性，从而隔离运行时与分发许可风险。[GPL-3.0 许可证](https://github.com/Aura-healthcare/hrv-analysis/blob/4fd889a33c4b78313af924c54ab326622c5a4561/LICENSE)

### 7.3 `XossHrmServer`：数据包与连接参考边界

- 该仓库订阅标准 BLE Heart Rate Service `0x180D` 的 Heart Rate Measurement `0x2A37`，按 Flags bit 0 解析 8/16 位 BPM、bit 3 解析 Energy Expended、bit 4 解析零个或多个 RR；每个 RR 原始值按 `raw × 1000 / 1024` 转为毫秒。一个通知包中的多个 RR 会全部保留。[解析源码](https://github.com/troyBORG/XossHrmServer/blob/845876c58a8ece60a4f8f7fa07f0cb536eb370fd/Program.cs#L658-L694)
- 连接层在默认 20 秒无心率通知时先停止并重新开启订阅；仍无数据再走重连。这个顺序可作为 Android 前台服务的恢复策略参考，但具体超时需真机验证，并应把“连接”“已订阅”“最后一包时间”“重订阅次数”“重连次数”做成可观测状态。[重订阅源码](https://github.com/troyBORG/XossHrmServer/blob/845876c58a8ece60a4f8f7fa07f0cb536eb370fd/Program.cs#L500-L527)
- README 明确目标设备是 XOSS X1 或兼容 BLE HRM；示例 `/latest` 的 `rr` 还是空数组。它没有证明 XOSS X2 Pro 会发送 RR，因此对 M8-B 的作用是提供探针和解析参考，不能替代 X2 Pro 实物验证。[README 与空 RR 示例](https://github.com/troyBORG/XossHrmServer/blob/845876c58a8ece60a4f8f7fa07f0cb536eb370fd/README.md#L1-L24)
- `HrMetrics` 在设备没有 RR 时会用 `60000 / BPM` 生成估算 RR；随后仅用“窗口内 RR 是否全部相等”推断是否为估算值。BPM 变化会令估算 RR 也变化，从而可能被当成真实 RR 并产出伪 RMSSD/SDNN；同时同包多个 RR 共用通知到达时间。M8 必须保留 `rrSource=DEVICE|ABSENT`，禁止从 BPM 合成 RR，且 RR 的逐搏时间轴应按间期反推或用序号保持顺序。[存在估算 RR 的指标源码](https://github.com/troyBORG/XossHrmServer/blob/845876c58a8ece60a4f8f7fa07f0cb536eb370fd/HrMetrics.cs#L42-L63) [估算值判定源码](https://github.com/troyBORG/XossHrmServer/blob/845876c58a8ece60a4f8f7fa07f0cb536eb370fd/HrMetrics.cs#L124-L151)
- WebSocket 的心率广播只含 BPM、电量和设备名，RR 只存在于 `/latest` 与 CSV/内部队列；该桌面服务也监听 `0.0.0.0`，不是 Android 正式数据链路。仓库为 MIT，可参考解析和恢复流程并保留许可声明。[广播源码](https://github.com/troyBORG/XossHrmServer/blob/845876c58a8ece60a4f8f7fa07f0cb536eb370fd/Program.cs#L468-L489) [MIT 许可证](https://github.com/troyBORG/XossHrmServer/blob/845876c58a8ece60a4f8f7fa07f0cb536eb370fd/LICENSE)

### 7.4 对 M8 当前阶段的组合推论

| 层次 | 采用内容 | 暂不采用/必须重做 |
|---|---|---|
| XOSS 数据入口 | 标准 HRS/HRS Measurement 订阅、Flags、8/16 位 BPM、一个包多 RR、`1/1024 s` 换算、无数据先重订阅后重连 | 不采用桌面 HTTP/WebSocket 服务；不从 BPM 生成 RR；X2 Pro 是否有 RR 仍以实物为准 |
| RR 质量层 | 生理范围、拒绝率、缺失/断连、有效覆盖率；用离线测试向量对照 `hrv-analysis` | 不直接引入 GPL Python 包；不照搬其 240 间期/4% 默认规则；不插值后伪装成原始 RR |
| HRV 特征层 | 首版仅输出 mean HR、RMSSD/lnRMSSD、样本 SDNN、有效 RR 数、覆盖率和拒绝率 | 频域、LF/HF、复杂度指标延后；数据质量不合格时不出趋势 |
| 压力推断层 | 借鉴 STM32 的 40 秒/至少 28 间期实验窗口、持续窗口判定、高心率隐藏、无效显示和 13 特征离线复现实验 | 不直接复制训练系数、`60` 阈值或 `1–99` 分段作为产品结论；不称心理压力诊断 |
| 产品输出层 | “生理负荷趋势/恢复需求”与行为中断并列显示；连续窗口恶化才提示休息 | 不把单个 HRV 数字等同压力，不让 AI 参与实时阈值判断 |

直接移植 STM32 模型存在明确分布偏移：训练数据来自 WESAD 腕部 BVP，固件验证路径来自 MAX30102 指端 PPG，而 M8 输入来自 XOSS 标准 RR；峰值算法、采样精度、运动伪差和设备过滤均不同。其 `valid_interval_count` 还是标准化模型输入，因此把 40 秒窗口改为现方案 60 秒会改变特征分布，即使其余公式不变也不能继续使用原系数。M8 可以保留两个互不混淆的实验器：一套严格复现 `40 s + 28 RR + 13 特征 + 固定系数`，只做离线兼容性回放；一套产品候选使用个人静息基线和少量稳健特征，不复用模型阈值。

当前工作顺序：M8-B 已通过 X2 Pro 实物探针确认 `RR_PRESENT`，现进入 M8-C 行为专注闭环。M8-D 接入实时生理链路后，再用保存的采集跑 Kotlin 特征实现、`hrv-analysis` 离线对照和 STM32 固定模型回放，比较有效率、RMSSD/SDNN 数值误差及指数稳定性；产品阈值或个体基线仍须通过 M8-D 的运行时质量门。

### 7.5 M8-B 当前执行方案与门槛

M8-B 只解决“X2 Pro 能否稳定提供可用 RR”这一前置问题，不在这一阶段宣称压力识别有效。Android 探针按以下管线工作：

```text
扫描并确认目标设备 -> 连接 GATT -> 发现 0x180D/0x2A37 -> 开启通知
-> 保存原始十六进制包和单调时钟 -> 解析 Flags/BPM/RR
-> 标记 rrSource=DEVICE 或 ABSENT -> 计算连接、包和 RR 质量摘要
```

每条原始记录至少保存 `sessionId`、单调时间、墙上时间、设备地址哈希、连接代次、原始包、Flags、BPM、包内 RR 序号、RR raw、RR ms 和解析错误；连接事件另存扫描、连接、服务发现、订阅、首包、重订阅、断开与重连。健康数据仍只留在 App 数据域，M8-B 不上传原始 RR。

工程门槛分两层：发现任一合法通知满足 Flags bit 4 且含至少一个真实 RR，即确认设备“具备 RR 能力”；要判定“可用于 M8-D”，需完成至少 3 次、每次 10 分钟的静坐采集，每次有效 RR 覆盖率不低于 70%、候选 RR 拒绝率不高于 20%，并通过一次关闭/重开设备或离开/返回蓝牙范围后的重订阅与重连验证。门槛是本项目的首版工程准入线，不是医学标准；实测若显示过严或过松，必须用保留的原始包复盘后再改。

能力探针结果分为 `RR_PRESENT` 与 `BPM_ONLY`：前者允许后续接入真实 RR，后者明确禁用 HRV；两者都不阻塞 M8-C。是否允许 M8-D 输出 HRV 趋势由每个运行窗口的覆盖率、拒绝率、连接连续性等质量门决定。任何结果都禁止用 `60000/BPM` 补 RR。

### 7.6 M8-D 数据与算法管线

```text
DEVICE RR -> 保序与单位换算 -> 生理范围/突变/缺失质量标记
-> 60 s 产品窗口（30 s 步长，至少 28 个真实 RR，覆盖率 >=70%，拒绝率 <=20%）
-> mean HR + RMSSD + lnRMSSD + 样本 SDNN + 质量字段
-> 会话前段合格静息窗口/个人主标签基线 -> 连续两个窗口趋势判断
-> 生理负荷趋势与休息建议 -> 窗口摘要持久化 -> 后端统计/MCP
```

实时产品路径不对坏 RR 做插值后冒充原始值；原始值、接受/拒绝原因和派生窗口分表保存。心率高于 120 bpm、会话处于中断/活动状态、连续断连或质量门不通过时，输出“暂不可判断”，不输出压力等级。达到质量门后，首版只判断相对个人基线的变化方向：lnRMSSD 下降且平均心率上升，并连续两个窗口成立，才标记“生理负荷上升”；绝对变化幅度要在 XOSS 实测数据上标定后写入版本化参数，当前不使用 STM32 的指数 60 或 1–99 分段。

STM32 固定模型仅作为离线实验旁路，严格保持 40 秒窗口、10 秒步长、至少 28 RR、原 13 特征、原 StandardScaler 和系数；其结果不得触发提醒。使用同一份 XOSS RR 回放它的目的，是量化跨设备分布偏移和指数抖动，不能用来绕过个人基线验证。

### 7.7 验收清单

- 数据包：用固定十六进制样例覆盖 8/16 位 BPM、无 RR、单 RR、多 RR、Energy 字段、截断包和未知 Flags；多 RR 顺序与 `raw × 1000 / 1024` 结果正确。
- 来源真实性：`rrSource=DEVICE` 只能由 `0x2A37` 的真实 RR 字段产生；RR 缺失时数据库和 UI 均为空，自动化测试证明不会从 BPM 合成。
- 连接恢复：20 秒无包先重订阅，再重连；每次恢复均记录状态与计数，恢复后不会把跨断连 RR 拼成连续窗口。
- 数值一致性：相同的合成 RR 和脱敏真机 RR 输入 Kotlin 与 `hrv-analysis` 离线对照，RMSSD、样本 SDNN 和平均心率在浮点舍入容差内一致；容差在测试代码中固定并说明单位。
- 质量降级：覆盖率、拒绝率、最少 RR、高心率或中断任一不合格时不产生趋势；连续两个合格窗口才允许提示，冷却期内不重复提醒。
- 真机准入：M8-B 已确认设备具备原生 RR；用户决定结束追加复测。M8-D 生理分支仍须保存会话摘要，并按每个窗口的数据质量决定是否输出指标。
- 许可：Android 产物不含 `hrv-analysis` GPL 代码；若复制 STM32 或 XossHrmServer 的 MIT 实现片段，随项目保留对应版权与许可证文本。

### 7.8 主要风险与控制

| 风险 | 影响 | 当前控制 |
|---|---|---|
| X2 Pro 不发送或间歇发送 RR | HRV 无法计算或窗口稀疏 | M8-B 实物探针先行；BPM-only 不阻塞 M8-C |
| BLE 通知丢包、同包多 RR 和到达时间抖动 | 时间轴失真 | 保存 raw、包内序号和连接代次；按 RR 保序，不按通知时间把同包 RR 合并 |
| XOSS、WESAD BVP、MAX30102 分布不同 | STM32 模型高假阳性或指数漂移 | 固定模型只离线回放；产品路径使用个人基线并独立标定 |
| 短窗口和清洗规则放大指标波动 | 频繁误提醒 | 首版仅稳健时域指标、质量门、连续两窗、冷却和高心率隐藏 |
| 插值或 BPM 估算制造伪 HRV | 产生看似合理的错误结论 | 实时链路禁止伪造 RR；缺失就是缺失，插值只允许离线敏感性分析并显式标记 |
| 将生理负荷写成心理压力或诊断 | 产品含义越界 | UI、AI 与 MCP 统一使用“生理负荷趋势/恢复需求”，同时返回质量和置信度 |
| GPL 代码进入 APK | 分发义务与项目许可冲突 | Python 库仅作开发对照，Kotlin 按公开公式独立实现 |
