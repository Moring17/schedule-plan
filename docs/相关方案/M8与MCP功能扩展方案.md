# M8、原生设备工具、MCP 与记忆库扩展方案

> 更新日期：2026-09-06
> 状态：方案已确认，尚未实施。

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

### M8-A 健康页遗留收口

- 真机确认 P3 日内曲线、睡眠阶段条和缺失数据提示。
- 分别验证在线 AI 与手机直连 AI 能读取同一份 GB/Room 健康摘要。
- 无数据、部分数据和完整数据分层展示，缺失值不能按 `0` 参与统计。

验收标准：同一天在页面、直连 AI 和在线 AI 中的步数、睡眠、心率口径一致。该阶段只关闭已有第五期缺口，不扩展实时专注采集。

### M8-B XOSS 能力验证

XOSS X2 Pro 官方确认支持 Bluetooth/ANT+ 和实时心率，但没有明确承诺输出 RR-Interval。开发前先用 nRF Connect 完成一次能力探针：

1. 连接 BLE Heart Rate Service `0x180D`；
2. 订阅 Heart Rate Measurement `0x2A37`；
3. 检查 Flags 的 RR-Interval present 位；
4. 若存在 RR，按 `1/1024 s` 单位解析并检查连续性、异常值和丢包；
5. 若不存在 RR，首版保留行为专注和实时 BPM，HRV、压力趋势与生理休息建议明确降级为不可用。

不再以 Redmi Watch 6/GB 承担专注期间的实时心率或 HRV。现有 GB 导出数据没有原始 PPI/RR，不能从日内心率点反推可靠 HRV。

### M8-C 专注会话与锁定交互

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

### M8-D 行为评分、HRV 与休息建议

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

### M8-E 后端存储与 AI/MCP 分析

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

### M8-F 长期统计与启用门槛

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
