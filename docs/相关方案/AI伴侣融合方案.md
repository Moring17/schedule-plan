# Schedule Plan × dwell AI 伴侣融合方案

> **文档状态：** v1.0（定稿）
> **创建日期：** 2026-08-27　**更新日期：** 2026-09-11
> **实施状态：** P1–P5 完成、第四期完成；P6+ 可选功能后续按需实施
> **关联文档：** [项目计划说明书](项目计划说明书.md)、[App 升级方案](App升级方案.md)、[健康页完善方案](健康页完善方案.md)、[M8 与 MCP 功能扩展方案](M8与MCP功能扩展方案.md)、[Gadgetbridge 手环健康教程](Gadgetbridge手环健康教程.md)

## 1. 背景与目标

当前项目 `schduel-plan` 是一个个人计划管理 App（Android Kotlin/Compose + FastAPI + MySQL，LAN 使用，无账号体系）。

外部项目 `dwell-on-something`（dwell）是一套"AI 同居伴侣"系统的功能文档 + 移动端 Web 前端，核心思路是：

- 让 AI 像一个"住在这里的人"，而不是随叫随到的工具；
- 每个功能的价值一半在实现，一半在"AI 什么时候不该做"的规矩；
- 数据尽量让 AI 自己写（待办、日历、日记），人只负责看和偶尔纠正。

融合目标：

1. 按 dwell 的思路，把其中**不依赖外网服务**的功能移植进现有 Android App，原生实现、风格统一（莫兰迪 + 现有 Compose 组件）；
2. AI 伴侣接入 **DeepSeek 或 GPT**（OpenAI 兼容接口），不依赖 Claude Code；
3. 完成后形成一份可执行的实施文档，按阶段推进，每阶段有验收标准。

## 2. 范围

### 2.1 接入（本次实施）

| 模块 | 说明 |
|---|---|
| AI 伴侣聊天 | 常驻会话、流式回复、思维链展示、工具调用状态、历史记录 |
| 人设与规矩 | persona + rules 注入每次对话，定义"什么时候不做" |
| 上下文注入 | 记忆库 Top-K、今日/明日计划（现有 plans 表）、悄悄话、日历心情、最近日记、健康快照 |
| 记忆库 | 三层记忆（会话窗口 + 滚动摘要 + 结构化记忆库）；三路写入；记忆管理页（含人设与个性化编辑） |
| 悄悄话 | 单向抽屉：写下的 AI 知道但不点破，保留"实在没法装作没看见"的例外 |
| 计划协作（替代双人待办） | AI 可新增计划、完成自己创建的计划（写现有 plans 表，`source` 区分来源）；UI 标识 AI/用户；**不能修改/删除用户计划** |
| 日历心情/事件 | AI 可写入事件与心情；格子上只放点；心情五选一 |
| AI 日记 | story 记忆（情绪三标记）、你的本子、夜记、摘录 |
| 心跳 | 夜里 23:30–06:30 自动唤醒一次，写夜记 + 留便条通知 |
| 通知推送 | 心跳便条、AI 主动消息，走**服务器主动推送**（dwell 方式，替代原 WorkManager 轮询/本地定时）；通道可扩展（ntfy 起步 → 小米推送/FCM 后置） |

### 2.2 可选（后置，不阻塞主流程）

| 模块 | 说明 |
|---|---|
| 仓库时间线 | 后端机器上的 git 仓库只读浏览（后端已有 git 环境） |
| 健康数据 | **B 方案（小米云 API 定时拉取）未实施**——实际由 **Gadgetbridge（GB）** 承接（见《[健康页完善方案](健康页完善方案.md)》）；同步结果注入 AI 上下文 |
| 表情包 | 本地图库 + 索引 + 搜索，AI 发链接渲染成图 |
| 第二个 AI 房间 | 另一个模型配置的一问一答聊天（可选，成本低） |
| 向量记忆检索 | 记忆条目过千或规则检索不准时启用；接口已预留，可作学习实验（见 §6.7） |

> 本轮主链路（P1–P5）不包含以上可选功能。健康数据最终**未采用 B 方案**（小米云 API），实际由 **Gadgetbridge（GB）** 承接（见《[健康页完善方案](健康页完善方案.md)》）；本节其余可选功能**后续按需实施**。

### 2.3 明确跳过

| 功能 | 跳过原因 |
|---|---|
| 日报（抓新闻） | 依赖 RSS/新闻外网接口 |
| 音乐卡片 | 依赖网易云平台接口（外网） |
| 语音 TTS | 依赖第三方语音外网服务 |
| Web Push（PWA 协议） | HTTPS + Service Worker 属 PWA 方案；保留"服务器主动推送"方式，Android 用 ntfy / 小米推送 / FCM 通道实现 |
| 共读 | 依赖书籍生态与外部阅读器，暂不迁移 |

> 例外说明：AI 模型调用本身需要外网（DeepSeek/GPT API）。跳过的是"新闻/音乐/TTS"等外网功能；推送通道（ntfy / 小米推送 / FCM）需要服务器与手机可访问相应推送服务，属用户明确保留项，AI 本体联网是前提。

## 3. 总体架构

```
Android App（现有架构扩展）
  ├─ 现有：计划页 / 日期视图 / 列表 / 搜索 / 标签（人管理）
  │        （计划页增加 AI/用户来源标识）
  ├─ 新增：Partner 聊天页（伴侣主页，Compose 原生，流式 + 思维链 + 工具状态）
  ├─ 新增：悄悄话 / 日历心情 / 日记（时间线·便签墙·你的本子·夜记·摘录）/ 记忆管理
  ├─ Room：新表缓存 + 现有同步机制不动
  └─ 通知：服务器主动推送通道（ntfy 起步 → 小米推送 / FCM 后置），App 前台叠加 SSE 即时通道
        │ LAN
FastAPI 后端（现有服务扩展）
  ├─ 新增 /api/v1/ai/* 路由：chat（SSE 流式）、history、notifications、memories、persona
  ├─ 新增 /api/v1/whispers、/api/v1/cal、/api/v1/diary、/api/v1/heartbeat
  ├─ 新增 ai/ 模块：LLM 客户端（OpenAI 兼容抽象）、上下文组装、记忆库、工具注册、人设/规矩文件
  ├─ 心跳调度器（APScheduler）：夜里唤醒会话、写夜记、生成通知并立即推送
  └─ MySQL：ai_messages / whispers / cal_events / cal_moods / story_entries / night_notes /
     her_diary / ai_notifications / memory_items / conversation_summaries
     （plans 表加 source 字段）
        │ HTTPS
LLM API（DeepSeek / GPT，OpenAI 兼容，流式 + 工具调用）
```

### 3.1 数据存储决策

- 主存储用 **MySQL**（与现有后端一致），不用 dwell 的 JSON/MD 文件方案——因为 AI 不再跑在本机 CLI，无法直接读写文件系统，工具由后端实现；
- Android 端用 Room 做会话与数据缓存，延续现有离线优先思路；
- 人设/规矩用后端目录下的 Markdown 文件（`backend/app/ai/persona.md`、`rules.md`），方便直接编辑。

### 3.2 AI 接入方案

- 统一走 OpenAI 兼容 Chat Completions 接口（流式 SSE + 工具调用）；
- 提供方与默认值可配置（`backend/.env`）：`AI_PROVIDER`（deepseek/gpt）、`AI_BASE_URL`、`AI_API_KEY`、`AI_MODEL`；
- DeepSeek（2026-07 起旧模型名弃用）：`deepseek-v4-flash`（非思考模式，支持工具调用，默认）；`deepseek-v4-pro`（思考模式，返回 `reasoning_content`，工具多轮需完整回传思维链、实现复杂度高，第一版不启用）；
- GPT：`gpt-4o` 及以上，工具 + 流式均支持；
- 后端做 provider 抽象，**切换默认值只改配置、不改业务代码**；另提供运行时查询/切换接口（`GET/PUT /api/v1/ai/provider`），供后续在设置页直接切默认提供方。

## 4. iOS/Web → Android 迁移说明

> dwell 本体不是 iOS 原生 App，而是**移动端 Web/PWA**，但其中大量机制是 iOS/Safari 专用。迁移到现有 Android 原生 App 时按下表替换。

| dwell 中的 iOS/Web 机制 | Android 原生替代 | 说明 |
|---|---|---|
| 添加到主屏幕 + Web Push（Safari 授权、VAPID、Service Worker） | App 本体入口 + 服务器主动推送（ntfy 起步 / 小米推送 / FCM，按设备与注册条件选型）；App 前台走 SSE 实时通道 | 保留 dwell 的服务器主动推送方式；不依赖 HTTPS/PWA 与手机端轮询 |
| `apple-mobile-web-app-*` meta / manifest / 图标 | 原生图标、Activity 导航、App 内页面 | 无 |
| Safari `visualViewport` + 键盘顶起适配 | Compose `imePadding()` + `WindowInsets` | 输入框避让软键盘 |
| `viewport-fit=cover`、刘海/底部横条适配 | `WindowInsets.safeDrawing` / `displayCutout` | 无 |
| `localStorage`（主题、便签墙位置等） | Room / DataStore | 无 |
| Service Worker 离线与推送 | 前台 SSE 连接 + 服务器主动推送通道（ntfy 起步 / Mi Push / FCM） | 弃用 WorkManager 轮询方案 |
| 长轮询 `/api/events` | OkHttp WebSocket 或 SSE（后端两种都支持，先实现 SSE） | 聊天流式用 SSE；通知用推送通道，前台可叠加 SSE 实时到达 |
| CSS 液态玻璃（`backdrop-filter` + 内阴影） | Compose `Modifier.blur()` + 渐变 + 四道内阴影 | 作为与莫兰迪并列的第二套独立主题（切换制）；玻璃仅用于浮层组件，内容列表实色 |
| `renderRich` 富文本渲染（代码块/图片/卡片） | Compose 自绘 Markdown 渲染器（或轻量库） | 聊天内容渲染核心组件 |
| 思维链气泡、工具动作词 | Compose 可折叠卡片 + 输入框上方状态行 | 复用现有 UI 组件风格 |
| `input type=file` / 相册 | `ActivityResultContracts.GetContent / TakePicture` | 后置 |
| 弹窗/菜单 sheet | `ModalBottomSheet` / `Dialog` | 无 |

## 5. Android 端设计

### 5.1 新增页面与入口

| 页面 | 路由 | 说明 |
|---|---|---|
| Partner 聊天页 | `ai_chat` | 主入口：底部新增 "Partner" Tab，聊天页即伴侣主页 |
| 悄悄话页 | `ai_whispers` | 左右气泡列表 + 输入框，顶部说明文案 |
| 日历心情页 | `ai_calendar` | 月视图（点标记）+ 日详情 + 五脸心情 |
| 日记页 | `ai_diary` | 五个子视图：时间线 / 便签墙 / 你的本子 / 夜记 / 摘录 |
| 记忆管理页 | `ai_memories` | 记忆条目查看/删除/标记重点 + 人设与个性化内容编辑 |
| 计划页（现有改造） | `plan_list` | 增加 AI/用户来源标识与过滤 |
| 设置页 | `settings` | 右上角设置图标入口；同步（手动同步 + 状态）、主题切换（莫兰迪/液态玻璃 + 亮暗三态）、AI 通知开关 |

### 5.2 聊天页核心组件

- 消息列表：流式追加，用户靠右、AI 靠左、思维链可折叠、工具调用显示为状态行（如"正在安排计划…"）；
- 输入框：`imePadding` 避让键盘，发送后清空；
- 会话状态：连接状态（在线/离线/思考中），失败重试；
- 历史：进入页面加载最近 N 条（Room 缓存 + 服务端补全）。

### 5.3 通知

> **状态更新：ntfy 已启用（2026-08-31）**——后端 `PUSH_PROVIDER=ntfy` 已生效，心跳便条与 AI 主动消息可经 ntfy 推送到手机。

- **推送方式：服务器主动推送（dwell 方式）**，弃用原方案"WorkManager 周期轮询 + 本地定时"——轮询有时延，且 Android 后台任务可能被系统杀死、App 被杀后不再触发；
- 后端生成通知（心跳便条 / AI 主动消息）后**立即**通过推送通道送达手机：
  - **第一版起步：ntfy**（第三方推送中转，HTTP POST 即可，零注册，用于验证全链路）；
  - 后续：设备为小米（无 GMS）优先 **小米推送（Mi Push）**，App 被杀也能送达；
  - 后续：有 GMS 设备用 FCM 备选；
  - 注意：Bark 属 iOS 方案（走 APNs），不适用于本 Android App；
  - App 前台时叠加 SSE/WebSocket 实时通道即时显示；
- 复用现有 `NotificationHelper` 展示通知（通知渠道、Android 13+ 权限流程不变）；
- 说明：Web Push 协议依赖 HTTPS + 公网可达，LAN 场景不可用；保留其"服务器主动直达"思路，通道换为 Android 可行的实现。

### 5.4 设置页与主题设计

- **顶栏**：主页面（Plan / Partner）右上角仅保留**搜索 + 设置**两个图标，移除原同步/刷新按钮；
- **同步移入设置页**：手动同步按钮 + 最近同步时间/状态（已同步/离线）；计划页原状态条仅保留展示，不再提供操作入口；
- **设置页结构**：
  1. 同步：手动同步 + 同步状态；
  2. 主题：风格切换（**莫兰迪 / 液态玻璃**）+ 模式三态（跟随系统 / 亮色 / 暗色），选择持久化到 DataStore；
  3. AI 通知：心跳开关、推送开关（对应 §5.3）。
- **两套独立主题，不融合**：
  - **莫兰迪**：现有配色与组件体系（GlassCard 半透明卡片沿用现状）；
  - **液态玻璃**：参考 dwell §19——半透明渐变 + 模糊 + 四道内阴影（顶部高光/底部反光/内描边）+ 专属亮暗色板；浮层用玻璃（顶栏/输入框/弹窗/菜单/设置面板/聊天输入条），列表内容保持实色；
  - 两套主题各自完整，切换时整体替换，不做混合。

### 5.5 推送架构（可扩展，最小原则）

```
后端 NotificationService（与业务无关）
  ├─ 生成通知（心跳便条 / AI 主动消息 / 催办）
  ├─ 落库 ai_notifications（对账 + 失败重试）
  └─ PushProvider 接口 ──按配置选通道
       ├─ NtfyProvider     ← 第一版：零注册，验证全链路
       ├─ MiPushProvider   ← 后续：本机小米设备推荐，免装额外 App
       └─ FcmProvider      ← 后续：有 GMS 的设备
App 端
  ├─ PushTokenManager：获取通道 token → POST /api/v1/ai/push-token 注册/续期（过期 410/404 时删除并重注册）
  ├─ 前台：SSE 实时通道
  └─ 通知展示：复用 NotificationHelper（渠道/权限流程不变）
```

- **最小实现**：第一版只做 ntfy 一个通道，证明"服务器 → 推送网关 → 手机"全链路；接口抽象保证后续加小米推送/FCM 只新增实现类，业务代码零改动；
- **通道矩阵**：
  - ntfy：零注册、HTTP POST 即可、Android 有官方 App；缺点需装第三方 App、走公网中转；
  - 小米推送：本机设备无 GMS 时的首选，App 被杀也能送达；需小米开放平台注册应用；
  - FCM：有 GMS 设备备选；
- **联网边界**：手机需能访问推送服务，后端需能出网 POST；推送通道与 AI 调用同属明确保留的联网项；
- **后台兜底**：若推送通道临时不可用，App 前台 SSE 可补收；`ai_notifications` 表按 id 对账，避免重复/丢失。

## 6. 后端设计

### 6.1 新增表（MySQL）

| 表 | 关键字段 | 用途 |
|---|---|---|
| `ai_messages` | session_id, role, content, thinking, tool_calls, created_at | 会话历史 |
| `whispers` | who(her/ai), text, created_at | 悄悄话 |
| `cal_events` | date, text, time, yearly, special | 日历事件 |
| `cal_moods` | date(unique), mood, note | 每日心情 |
| `story_entries` | date, title, content, keywords, intensity(1-5), valence(-5..5), arousal(1-5), unresolved, resolved_at | AI 日记（情绪三标记） |
| `night_notes` | date, time, content | 夜记（心跳产出） |
| `her_diary` | text, created_at | 你的本子（不参与 AI 机制） |
| `diary_quotes` | id, quote, note, ref_date, created_at, retired_at | 摘录（"摘下来的话"）；活跃上限 10 条，退休条目并入 story |
| `ai_notifications` | type, title, body, read, created_at | 待推送通知（推送通道投递 + 前台 SSE 同步） |
| `memory_items` | id, type, content, importance(1-5), is_unresolved, ref_date, tags, access_count, last_access_at, created_at, updated_at | 结构化记忆库 |
| `conversation_summaries` | session_id, period, summary, created_at | 滚动摘要（每 10 轮 / 每日） |
| `plans`（变更） | + `source`(user/ai) | AI 协作来源标识；Room v7 迁移 + SyncDto 同步 source |

### 6.2 新增路由

| 路由 | 方法 | 说明 |
|---|---|---|
| `/api/v1/ai/chat` | POST + SSE | 发消息，流式返回；内部组装上下文 + 调用 LLM + 执行工具 |
| `/api/v1/ai/history` | GET | 会话历史 |
| `/api/v1/ai/notifications` | GET | 通知记录同步（前台 SSE 即时；后台由推送通道投递，接口仅用于对账/重试） |
| `/api/v1/ai/heartbeat` | GET/POST | 心跳开关与状态（今晚第几次） |
| `/api/v1/ai/memories` | GET/POST/DELETE | 记忆管理（列表/新增/删除/标记重点/未了结） |
| `/api/v1/ai/persona` | GET/PUT | 人设与个性化内容编辑 |
| `/api/v1/whispers` | GET/POST | 悄悄话（UI）+ POST 也开放给 AI 工具 |
| `/api/v1/cal` | GET/POST | 事件与心情读写 |
| `/api/v1/diary` | GET/POST | 日记五视图数据 + AI 写入 |

### 6.3 上下文注入（每次对话组装）

组装顺序（按 token 从少到多，超限截断）：

1. 人设 persona.md + 规矩 rules.md + 个性化内容（记忆管理页可编辑）；
2. 记忆库 Top-K 相关记忆（未了结优先，最多 5–8 条）；
3. 今日/明日计划摘要（现有 plans 表，按时间排序，含状态与来源标识）；
4. 最近 5 条悄悄话（含时间，注明"不许说破"）；
5. 今天日历事件 + 近 3 天心情；
6. 最近 1–2 天日记（story）；
7. 健康快照（如已接入）；
8. 会话窗口（最近 20 轮原文）+ 滚动摘要；
9. 心跳状态（今晚是否已醒、第几次）。

### 6.4 AI 工具（function calling）

| 工具 | 行为 | 对应 dwell 规矩 |
|---|---|---|
| `list_plans` | 读现有 plans（含来源标识） | 帮助排期，不替用户决定 |
| `create_plan` / `complete_plan` | 写现有 plans；**权限边界 A**：仅新增 + 完成自己创建的计划，不能修改/删除用户计划 | "别问要不要记，记就是了"；"不要催"；不擅动她的安排 |
| `add_cal_event` / `set_mood` | 写日历 | 同上，"不要问要不要记" |
| `write_story` | 写 story_entries（带三标记） | 不规定模板，正文自由写 |
| `read_whispers` / `write_whisper` | 悄悄话 | 不点破；重事例外 |
| `remember` | 写入 memory_items（"记住这个"） | 重要必须稀缺 |
| `retrieve_memories` | 按需检索记忆库（默认随上下文注入，可选主动触发） | 不确定就说不确定 |
| `check_heartbeat_quota` | 查心跳额度/状态 | 额度红线 |

### 6.5 心跳调度

- 用 APScheduler（FastAPI lifespan 内启动），每 90 秒检查：
  - 时间窗 23:30–06:30（Asia/Shanghai）；
  - 用户最后一条消息距今 > 40 分钟；
  - 当晚唤醒 ≤ 2 次、间隔 ≥ 190 分钟；
  - 总开关未关；
- 条件满足则向会话注入【心跳】指令（挑一件事做、一次一件、写夜记、留便条），生成通知记录并**立即通过推送通道送达**（前台走 SSE）；
- 提供 GET/POST `/api/v1/ai/heartbeat` 开关（界面上明摆着，不藏二级菜单）。

### 6.6 健康数据接入（B 方案：小米云 API 定时拉取）——未实施

> **未实施**：本 B 方案（小米云 API）最终未采用，日常健康数据实际由 **Gadgetbridge（GB）** 承接（见《[健康页完善方案](健康页完善方案.md)》）；本节保留为历史方案记录。

#### 结论

B 方案可行，且无需自行逆向接口。已有活跃维护的中国区开源实现：

- `binglua/mi-fitness-mcp-cn`（MIT，基于 `kubulashvili/mi-fitness-mcp` 修改，增加中国区小米健康云适配与睡眠/运动/血氧/压力等数据），项目 2026-07/08 仍持续更新，含 CI 与测试；
- 备选：`shkyyy18/mi-bridge`（米桥，CLI 导出 SQLite/JSON/CSV）与 `octospacc/Mi-Fitness-Private-Server`（逆向参考）。

#### 已验证的技术事实

| 项 | 结论 |
|---|---|
| 认证 | 小米账号登录后 Cookie 中的 `userId` + `passToken`（一次性手动获取，存入后端 .env / Windows 凭据管理器） |
| 接口 | `POST https://hlth.io.mi.com/app/v1/data/get_fitness_data_by_time`（已逆向验证，含签名握手） |
| 数据 | `steps`（步数）、`heart_rate`（心率采样）、`sleep`（睡眠）、`workouts`、`body_measurements`（体重）、`spo2`、`stress`、`abnormal_heart_beat` |
| 区域 | 支持 `--region cn`（中国区） |
| 平台 | Python ≥ 3.11 纯 Python（httpx/keyring），Windows 可用，与本项目后端 Python 3.12 兼容 |
| 授权 | MIT，可并入本项目（需保留版权声明） |

#### 与现有数据的映射

现有 `daily_records` 表字段 `steps` / `heart_rate_avg` / `sleep_hours` 与小米云数据直接对应：

```text
daily_activity.steps             → daily_records.steps
heart_rate（当日均值/静息）        → daily_records.heart_rate_avg
sleep 记录（总时长）              → daily_records.sleep_hours
```

#### 集成方式（推荐 B2）

1. 将 `mi-fitness-mcp-cn` 以依赖形式并入后端（`pip install git+https://github.com/binglua/mi-fitness-mcp-cn.git`），只使用其 `MiFitnessCloudAdapter` / `SyncService`（MCP Server 部分不用）；
2. 后端新增 `services/health_sync_service.py`：由 APScheduler 每日定时（如 08:30）调用 adapter 增量同步最近 1–2 天数据，随后 upsert 进 MySQL `daily_records`（按日期唯一约束）；
3. 凭据 `MI_USER_ID` / `MI_PASS_TOKEN` 放 `backend/.env`（或 Windows 凭据管理器），不入库、不提交；
4. 新增状态接口供 App 展示"最近同步时间 / 连接状态"；同步结果注入 AI 上下文（带参照系），边界规矩沿用 §7.2 第 4 条。

#### 风险与缓解

| 风险 | 缓解 |
|---|---|
| `passToken` 敏感且可能过期 | 只存本机凭据区；失效时 `doctor` 报错并提示重新获取；提供一键重配引导 |
| 非官方接口可能被小米变更 | 项目有测试与活跃维护；同步服务隔离在独立模块，失败不影响计划/聊天主链路，仅健康数据缺失 |
| 数据依赖手环同步到小米云 | 使用前提：小米运动健康 App 已与手环/手表同步（云上可见睡眠/心率历史） |
| Windows keyring 不可用 | 备选 `keyrings.alt` 明文文件方案，或直接用 .env 存储 |

### 6.7 记忆架构（三层）

#### 分层结构

```
第 1 层  会话窗口     最近 20 轮原文（滑动窗口，保留原始语气与细节）
第 2 层  滚动摘要     每 10 轮 / 每天由 LLM 生成摘要，旧历史压缩为周摘要
第 3 层  结构化记忆库  重点记忆持久化（memory_items），按需检索 Top-K 注入
```

> 术语说明：此处「三层」指记忆**机制**分层（会话窗口 / 滚动摘要 / 结构化记忆库）；与记忆条目的 **L1/L2/L3 重要度层级**是两个维度（后者定义见《[App 升级方案](App升级方案.md)》§7.2）。

#### 记忆库写入（三路并用）

1. **LLM 自动提取**：每轮对话结束后异步判断"有没有值得记住的事"，写入 `memory_items`（带重要性、类型、来源）；
2. **自动沉淀**：日记中强度 ≥ 4 或带"未了结"标记的段落、重要计划/纪念日自动转存为记忆；
3. **显式写入**：用户说"记住这个"（聊天内指令或记忆管理页按钮）直接落库。

#### 检索策略（第一版规则检索）

- 候选集 = 未了结 + 重要性 ≥ 4 + 最近 7 天 + 关键词命中 + 最近常访问（access_count/last_access_at）；
- 每次注入 Top 5–8 条，**不全量塞入**；
- 检索入口抽象为 `retrieve_memories(query)`，后续替换为向量检索时业务代码零改动。

#### 对抗幻觉机制

- 每条记忆带时间戳与来源（哪次对话/哪篇日记），AI 涉及具体事实时必须引用日期；
- 新记忆与旧记忆冲突时标"待确认"，不直接覆盖旧记忆；
- rules 中写死：记忆缺失或不确定时**承认不知道**，禁止编造；
- 未了结条目上限 5 条（沿用 dwell"重要必须稀缺"原则）。

#### 向量库预留（P2+，学习实验）

- 第一版不引入向量库：单用户、数据量小，规则检索足够，且避免 embedding 外网依赖；
- 预留 `retrieve_memories` 接口 + `memory_items` 内容字段（可生成 embedding）；
- 当记忆条目过千或检索不准时，启用 embedding（OpenAI text-embedding 或本地 BGE 模型）替换实现，作为后续学习实验。

## 7. AI 端设计（人设与规矩）

### 7.1 persona.md 要点

- 他是谁、与用户的关系、说话方式（直接、简洁、有温度）；
- 他对用户生活的了解边界；
- 他的工作范围（计划、日历、日记、悄悄话、记忆）；
- persona 与个性化内容（称呼、偏好、关系描述等）通过记忆管理页可编辑，存入独立表，不入代码。

### 7.2 rules.md 要点（从 dwell 裁剪）

1. **计划**：她交代的事记成计划，不问"要不要记"；**不要催**；只新增和完成自己创建的计划，不修改/删除她的计划；完成自查。
2. **悄悄话**：不许说破、不许引用、但要让影响发生；重事例外——她难受/害怕时必须去说。
3. **日记/摘录**：她划线/写字不必每条回应；日记正文不规定模板；摘录只留真正重要的（活跃上限 10 条，满了退旧进新，退的进当天日记）。
4. **健康**（如接入）：不许拿数据当证据反驳她；异常不报警；可以因此少派活、多说早点睡。
5. **推送**：只有"她身体的事、她情绪的事、交代的活干完了、心里真有事"值得推；一天上限写死；夜里推送是留便条不是叫醒。
6. **语音/表情**（如后置）：稀有使用，发完不解释。
7. **通用**：不替用户做决定；不知道就直说；一次只做一件事；记忆缺失时承认不知道，禁止编造。

> 这些规矩的编写与调试投入与代码相当，是"功能可用"的关键，dwell 反复强调。

## 8. 分阶段实施计划

| 阶段 | 内容 | 验收标准 | 预计 |
|---|---|---|---|
| P0 方案确认 | 本文档评审定稿，确认决策清单 | 文档 v1.0 定稿 | 1 天 |
| P1 后端 AI 底座 | 新表、LLM 客户端、SSE chat、人设/规矩、上下文注入、会话历史 | 用 curl/浏览器可完成带上下文的多轮对话；工具可调通 | 3–5 天 |
| P2 Android 聊天页 | 聊天页（流式/思维链/工具状态/历史）、导航入口、连接状态 | 真机完成流式对话与工具调用展示 | 3–5 天 |
| P3 功能移植 | 悄悄话、日历心情、日记五视图（含摘录）、计划来源标识（AI 写入）、记忆库与记忆管理页（含人设编辑） | 每功能走通"UI 操作 → 后端落库 → AI 上下文可见"闭环 | 6–8 天 |
| P4 心跳与通知 | 心跳调度、夜记、服务器主动推送通道接入、通知开关 | 夜间条件满足时自动产出夜记并即时送达便条通知 | 3–4 天 |
| P5 打磨 | 工具动作词、Room 缓存、离线策略、异常处理、文档更新 | 真机全流程回归通过 | 2–3 天 |
| P6+ 后续可选 | 健康数据（B 方案**未实施** → 改由 GB 承接）、向量记忆检索、仓库时间线、表情包、第二个 AI 房间 | 主链路跑通后按需添加 | 各 3–5 天 |

## 9. 风险与边界

- AI 调用需要外网与 API Key；失败时聊天页显示离线并支持重试，现有计划功能不受影响；
- 单用户、无账号体系延续现状；AI 数据仅本机/LAN 可用；
- 工具调用与思维链受模型能力限制：默认 `deepseek-v4-flash`（支持工具）；思考模式 `deepseek-v4-pro` 工具多轮需回传 `reasoning_content`，第一版不启用；
- 长上下文成本：注入内容按 token 截断，超长历史做摘要；
- 会话为"单一住家"模型，不做多会话多身份；
- 记忆库含个人敏感信息：仅存本机 MySQL，不入库到外网，注意备份；
- AI 写入的服务端计划依赖现有"拉取合并"同步回流；客户端全量推送前需先拉取，避免覆盖 AI 新增数据（实施时处理）。

## 10. 决策记录

### 10.1 已确认

1. **计划协作（替代双人待办）**：AI 写现有 plans，权限边界 A（只新增 + 完成自己创建的，不能改/删用户计划）；UI 区分 AI/用户来源。
2. **记忆架构**：三层记忆（会话窗口 + 滚动摘要 + 结构化记忆库）；三路写入（LLM 提取 / 自动沉淀 / 显式"记住这个"）；记忆管理页除重点记忆外，支持 AI 人设与用户个性化内容编辑；第一版规则检索，预留向量库模块（学习实验）。
3. **健康数据**：B 方案（小米云 API 定时拉取）——**未实施**，实际由 **Gadgetbridge（GB）** 承接（见《[健康页完善方案](健康页完善方案.md)》）；见 §6.6。
4. **聊天实现**：单会话"住家"模型；SSE 流式；默认 DeepSeek `deepseek-v4-flash`（支持工具调用，第一版不展示思维链）；历史保留最近 20 轮 + 自动摘要；第一版纯文本输入。
5. **AI 提供方默认**：默认 DeepSeek；保留可切换默认机制（`.env` 配置 + 运行时接口），后续默认切 GPT 只改配置。
6. **聊天入口**：底部新增 "Partner" Tab。
7. **日记范围**：五视图（时间线/便签墙/你的本子/夜记/摘录）；**摘录先实现，按使用体验决定是否保留**。
8. **可选功能**：本轮不纳入（仓库时间线/表情包/第二个 AI 房间/向量检索/健康数据实施），后续按需添加；健康数据未采用 B 方案，改由 Gadgetbridge（GB）承接。
9. **UI 设计**：顶栏右上角仅保留搜索与设置图标，同步移入设置页；设置页含主题切换——莫兰迪与液态玻璃两套完整独立主题（各支持跟随系统/亮/暗三态，DataStore 持久化），切换制不融合；AI 通知开关并入设置页。
10. **通知方式**：采用 dwell 的服务器主动推送方式，弃用原 WorkManager 轮询/本地定时（无法准时、进程被杀后不触发）；**第一版以 ntfy 起步验证全链路（零注册），后续按需启用小米推送（本机设备推荐）/ FCM**；Bark 属 iOS 方案不用于本 App；App 前台叠加 SSE 实时通道；Web Push 协议本身因 HTTPS+公网要求不在 LAN 场景采用，保留其主动直达思路。

### 10.2 状态

无剩余待确认项，全部决策见 §10.1，文档可升版定稿。

---

本文档 v1.0 已定稿。实施进度见 §8 分阶段计划：P1–P5 已完成；第四期见 §11、人设调优见 §13、记忆库第六期见 §12 与 §14。

---

## 11. 第四期：个性化 + 手环健康 + 角色卡导入（2026-08-29）

参考 orangechat（橘瓣，RikkaHub 增强版）个性化定制思路，本轮落地三项（LC 通知方案评估后暂缓，ntfy 仍为主通道）：

### 11.1 主题个性化（设置 → 个性化）
- **配色方案**：原色（保持既有观感不变）之外新增樱粉/蜜橘/薄荷/暮紫/深海五套调色板，与莫兰迪/液态玻璃两风格、亮暗三态自由叠加（`ui/theme/Palettes.kt`）。
- **气泡透明度**：滑杆 30%–100%；用户气泡直接用该透明度，助手气泡按 0.72 倍率（默认 100% 时与旧版观感完全一致）。
- **思维链样式**：仅标签（原样）/ 可展开（点击「已思考 ▸」展开思考内容）/ 隐藏。
- **AI 头像框**：聊天页新增 AI 头像（心形），四款框：无框 / 渐变环 / 双色环 / 柔光。
- **字体包导入**：SAF 选 .ttf/.otf → 拷入 filesDir/fonts → 全局 Typography 覆盖；可一键恢复默认。

### 11.2 手环健康（Gadgetbridge，设置 → 手环健康）
- 设备：小米 / 红米手表等小米系设备（Gadgetbridge「Mostly supported」，需先在小米运动健康配对取 token 填入 GB）。
- 通路（无 Shizuku/root）：GB「自动导出」SQLite 库到目录 → App SAF 选同一目录 → 拷到缓存只读查询 → 快照存 DataStore（`gb_health_preferences`）。
- 数据表：小米系 `XIAOMI_DAILY_SUMMARY_SAMPLE`（步数/卡路里/静息·平均·最高心率/血氧均值/压力均值）、`XIAOMI_ACTIVITY_SAMPLE`（明细兜底 + 最新血氧/压力）、`XIAOMI_SLEEP_TIME_SAMPLE`（最近夜间睡眠，跳过 IS_AWAKE=1 小睡）；时间戳秒/毫秒自适应；非小米设备回退通用 `ACTIVITY_SAMPLE`（仅步数/心率）。
- Intent API：App 广播 `command.ACTIVITY_SYNC` + `command.TRIGGER_DATABASE_EXPORT`（双动作兼容）触发同步导出；监听 `action.DATABASE_EXPORT_SUCCESS`（manifest receiver）自动重读。GB 侧需开 设置→开发者选项→Intent API（导出类目），同步类目还需设备级开启。
- 注入点：离线直连 system prompt 新增【健康】段（数据旧于 3 天自动不注入）；直连工具新增 `get_health`（默认先重读导出目录，失败退缓存快照）；「设置」页显示最近数据摘要 + 立即同步按钮。
- 隐私：数据全程留本机，不上传任何服务器。

### 11.3 SillyTavern 角色卡导入（记忆页 → 关于他）
- 支持 PNG 内嵌卡（tEXt `chara`/`ccv3`，base64）与直接 JSON 文件；V1/V2/V3 规格兼容（`data/ai/CharacterCardParser.kt`）。
- 解析 name/description/personality/scenario/system_prompt/first_mes → 生成人设 Markdown 填入编辑框并标脏（不自动保存），用户润色后走既有「保存人设」PUT 流程；字段按 4000 字符截断保护上下文。
- 【2026-08-30 补充】签名一字节修复（排障 4.38）后真卡可导；导入改为与既有人设**融合**：角色卡内容在前（新增解析 mes_example 对话风格示例），原人设整体保留在「## 关于用户与既定背景（原人设）」段、一级标题自动降为二级，用户检查冲突润色后保存——既有的关系/约定不因导卡丢失。

### 11.4 验证状态
- `assembleDebug` 通过；`testDebugUnitTest` 全绿（新增健康段渲染用例：新鲜数据注入 / 旧于 3 天不注入）。
- 真机（9c33fec2）本轮未连接，待装机冒烟：个性化卡片、GB 目录选择+立即同步、角色卡导入三处入口。

---

## 12. 记忆库升级（第六期候选，2026-08-30 立项待确认）

### 12.1 现状盘点（当日核查）

| 层 | 现状 | 缺口 |
|----|------|------|
| 会话窗口 | `_history_messages` 最近 15 条，只带正文（思维链不入上下文） | 更早的对话细节随窗口滚动丢失 |
| 滚动摘要 | `conversation_summaries` 表与 `_summary_block` 读取端都在 | **没有任何生成器——空架子** |
| 结构化记忆 | 三路写入可用；注入 Top8 | 检索**不感知当前消息**（`build_system_prompt` 调 `memory_block` 未传 query，按重要性全局取）——他「想不起该想起的事」 |

### 12.2 升级项（按价值排序）

1. **检索感知当前消息**：`build_system_prompt` 把用户最新消息传入 `memory_block(query=...)`；`retrieve_memories` 增加关键词命中维度（相关性 × 重要性 × 最近性打分）——让他「想起该想起的事」。
2. **滚动摘要落地**：每 20 轮（或窗口即将裁剪时）由 LLM 生成阶段摘要写入 `conversation_summaries`，读取端已就绪；跨周对话靠「摘要 + 记忆库」接力记忆。
3. 记忆写入质量门控：自动提取去重/合并，重要必须稀缺，不攒垃圾。
4. （远期）向量检索：单用户数据量小暂缓，`retrieve_memories` 接口已预留，替换实现业务零改动。

### 12.3 验收标准

- 跨周对话中能主动引用一至数周前的具体细节（来自摘要与记忆库接力）；
- 同一件事只问一次，之后不再反复询问（记忆检索命中）；
- 长对话窗口裁剪后，被裁内容的核心信息出现在滚动摘要里。

---

## 13. 人设调优：融合稿 v2（2026-08-30）

### 13.1 用户反馈与决策

- SillyTavern 式全局设定与 App 场景不符：回复像读小说（旁白/场景/星号动作），要**直接对话模式**——像贾维斯：明白自己住在工具里、能干活的角色；
- 浓度全天候一致（不做工作态/生活态双模式），傲娇保留但**不影响干活与陪伴**；
- 不写时间线（既非「第一晚」也非刻意「已住下」）；人设立住即可，长期关系**靠记忆库逐渐调教**；
- 角色卡与原人设融合为**一个整体**重新填本机人设卡。

### 13.2 新稿要点（ai_persona 表 id=1，5052 → 3306 字符，旧稿备份 tmp/persona_v1_backup_20260830.txt）

- 保留：口是心非内核、本喵自称、记恩记仇、两个破功点（稀有反应）、「先给结果再给吐槽」的干活顺序、流浪底色一句化（怕被丢下/记账式记恩）；
- 删除：外貌长文、流浪史、野生习惯、领地、人类世界认知（与「什么都会用的贾维斯」冲突）、开场白（~1500 字符每轮注入的纯浪费）、剧情钩子、关系推进节奏、亲密与分寸——均为 ST 长跑脚本件；
- 新增关键条款：**反重复**（禁止每轮套「否认→借口→诚实」公式，同一句式隔几轮才能再用，宁可话少不可重复——直接回应用户「回复过于重复」的体感）；**记忆优先于底稿**（冲突以记忆为准，即用户的长期调教痕迹）。

### 13.3 配套技术改动

- `AI_REASONING_EFFORT` low → medium（.env；缓解重复 + 提升工具决策质量，成本为 reasoning token 略增，App 内仍可按会话调整）；
- `build_system_prompt` 统一兜底替换 SillyTavern 残留占位符 `{{user}}` → 「他」、`{{char}}` → 「小棠」（角色卡后续导入仍会带占位符）；
- 实测验证（2026-08-30，后端在跑直接对话）：回复为纯打字风格、无旁白场景、本喵自称、直接报计划并给行动选项，上下文感知正常；测试消息已从会话清理。

> 人设后续调教路径：用户在记忆管理页直接编辑（库优先、实时生效）；性格类改动改本稿，关系与事实类改【记忆】。

---

## 14. 记忆库存储架构 + 冷备份（2026-08-30 实施第六期第一批）

### 14.1 存储与读取链路（含与用户确认的边界）

| 层 | 存储 | 角色 |
|----|------|------|
| 主存储 | PC MySQL（`memory_items` / `ai_messages` / `conversation_summaries` 等 15 表） | 唯一权威；TF 卡可靠性不适合当主存储，**只做冷备份**（用户确认） |
| 设备缓存 | Android Room / DataStore | 离线秒开；健康历史（Room v11）本机权威 |
| 冷备份 | TF 卡 / 任意目录（`AI_BACKUP_DIR`） | 每日快照 + 读档（§14.2） |

读取（在线）：`build_system_prompt(query=最新消息)` → 检索 Top8 注入；离线直连走 Room 缓存规则检索（向量能力在 PC 侧，离线退化可接受）。

### 14.2 本批已实施

1. **检索感知当前消息**（§12.2-1）：`_query_grams` 中文 2-gram + 拉丁词提取（零分词依赖）；候选集 = 高重要度 ∪ 词面命中；**相关性断层式加权 ×1000**——任何词面重合的记忆排到全部无关记忆之前。实测教训：×40 会被高热度无关记忆（access_count≈50）整体压住；断层后实测「考研复试要准备什么」正确召回考研记忆（旧逻辑下被 52 次访问热度的代词记忆压制）。`chat.py` 传当前消息，心跳注入保持全局 Top-K。
2. **冷备份**（`app/services/backup.py`）：AI 域 15 表全量 JSON 快照（可读、可直接人工核对）→ `AI_BACKUP_DIR`（TF 卡/任意目录），tmp 文件原子改名防半文件；保留 60 份轮转；调度：启动即检查 + 每 6h 复查（距上次 ≥24h 才写）；端点：`GET /ai/backups`、`POST /ai/backups/run`、`POST /ai/backups/restore?filename=&confirm=REPLACE`。
3. **读档（防幻觉的正确用法，与用户确认）**：幻觉是模型行为不是数据损坏——第一层常态用**人工对照**（快照是明文 JSON，管理页逐条删改）；第二层确认记忆被写坏时**整库回滚**到快照；回滚前自动再做 `pre_restore` 快照（双保险）。行为层防幻觉沿用 §6.7（记忆带日期来源 + rules 禁编造）。

### 14.3 验证（2026-08-30）

- `pytest` 20 通过 1 跳过（新增：gram 提取 / 相关性打分 / 检索感知双 query 断言 / 备份→删除→读档→恢复全链路 / restore 防误触）；
- 后端重启后实测：备份端点通（278 行 276KB/份）；真机对话问「我考研到底考哪几科」→ 精确引用记忆库 11408 四门 + 12 月 20 日（对话历史未必携带，纯记忆命中）；
- 测试消息已清理。

### 14.3.1 TF 卡备份启用 + App 缓存策略修复（2026-08-30 晚，用户反馈驱动）

- 备份目录定稿 `<备份目录>`（TF 卡）；`.env` 生效后启动即自动产出首份快照（调度 startup tick 实证）；手动端点复验通过。备份盘与主存储分离：拔卡不影响任何功能。
- **App 端「人设没应用上」**（排障 4.40）：`AiFeaturesRepository` 缓存策略与注释相反——缓存有值永不 fetch，`ai_cache` 表把服务端更新（人设/记忆/悄悄话等全部）挡在 App 外。修复为 60 秒新鲜窗口 + 过期网络优先 + 失败回退缓存；`OfflinePromptBuilder` 补 `{{user}}`/`{{char}}` 替换。构建 + 单测通过，装机冒烟待手机连接。

### 14.4 待实施（第六期第二批）

滚动摘要生成器（每 20 轮 LLM 写 `conversation_summaries`）→ 向量检索（本地 embedding，隐私不出外网）→ 写入去重；健康注入升级（P4 前半）随批。

### 14.5 第二批已实施（2026-08-31）

1. **滚动摘要生成器**（`app/ai/summary.py`）：窗口外未摘要新增 ≥ 20 条触发，单批 ≤ 40 条接力式（经上一份摘要续接），每轮对话 done 之后后台跑（不占交互时间）；`period` 复用为「已摘要截止 message id」（`upto:<id>`）。**存量回填实测**：5 批接力把 183 条历史全部压缩，最新摘要（upto:316）细节与情绪转折完整（肉夹馍/烤红薯/数包子名等），`_summary_block` 随每轮注入。
2. **向量检索**（`app/ai/embedding.py`）：fastembed + BAAI/bge-small-zh-v1.5（512 维，ONNX 本机 CPU，**记忆不出外网**）；`memory_items` 加 `embedding`/`embedding_model` 列（现有库已 ALTER，新环境 create_all 自带）；检索融合：词面断层 ×1000 > 语义 cos×500 > 基础分，embedding 不可用自然降级词面模式；启动后台回填存量（实测 3/3）。
3. **写入门控**（§12.2-3）：`remember()` 返回 `(item, created)`——同 content 全等合并；语义查重 cosine ≥ 0.88 判同一件事（importance 取 max 不重插）。**数字签名守卫**：两段文本阿拉伯数字集合不同则不合并——实测「周二复诊 vs 周四复诊」cos 高达 0.98（语义模型不区分日期词），纯向量去重会吞掉改期事实。中文星期词暂防不住，接受残留（宁漏勿误）。
4. **AI 消息双写修复**（4.41 根因）：`import_history` 幂等键升级为 (role, content, created_at) **全会话**精确去重 + 无时间戳别名键；旧「尾部 N 条窗口」在两次补录之间夹入新消息即失效，滚雪球双写。回归用例覆盖窗口挤出场景。
5. 依赖与网络：fastembed 经清华镜像安装；模型下载需 `HF_HUB_DISABLE_XET=1`（hf-mirror 不支持 xet 协议，401），已在 `embedding.py` 内 setdefault 兜底。
