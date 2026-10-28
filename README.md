# Schedule Plan —— 个人计划管理 App

一个为自己写的「P 人友好」全栈实战项目：把**计划管理 + AI 伴侣 + 手环健康**装进同一个 Android App，覆盖需求分析、架构设计、Android 客户端、Python 后端与 MySQL 数据库的全流程闭环。

> **更新日期**：2026-09-12
> **仓库**：Moring17/schedule-plan
> **当前状态**：M1–M7 主链路与 M9 已完成（Health Connect 已排除）；AI 伴侣 P0–P5 与第四期完成；健康（第五期）P1–P3 已验收、P4 待在线复验；记忆库（第六期）完成；App 升级 U1–U5 完成；**代码问题与风险修复（1A–5）代码、自动化与设备验收全部完成**（3B 曾于验收中暴露 AI 便条点击崩溃，已修复并真机复验通过）；**M8 专注／统计方案已确认、尚未实施**
> **文档索引入口**：见文末「[文档索引](#8-文档索引)」

## QQ移动管理

QQ管理新增：Partner原生管理页及10方法固定回环桥接已完成，本地35项QQ接口/14项Android测试与review构建通过；桥接已增量部署，健康/db、认证与读取正常，仅App后端重启，QQ配置未变。10-28 16:23:41已在PHU110同签名覆盖安装日用review，首次安装时间不变，未卸载/清数据/迁移；用户确认页面正常、能读取配置。真实控制写入及QQ回复效果待验，其他旧修复不据此扩大验收。Windows已实测Clash与Tailnet直连并存，Android仍需普通VPN切换；[QQ移动管理使用说明](docs/相关方案/QQ移动管理使用说明.md)。

## 1. 功能特性

### 1.1 计划管理

- 创建 / 查看 / 编辑 / 删除计划：标题、描述、起止时间、优先级（高／中／低）、标签
- 状态派生：仅持久化「完成位」，未到开始时间显示「待开始」、已到显示「进行中」、点完成后置为「已完成」（标题划线 + 绿勾，可取消）
- 列表已完成沉底、日期新在前旧在后

### 1.2 视图与搜索

- **日期视图**：年月滚动导航 + 日历 + 选中日期时间轴
- **列表视图**：按日期分组
- **搜索**：独立搜索页，标题关键词 + 优先级／状态／标签组合筛选

### 1.3 标签

- 标签列表、新建 / 编辑 / 删除
- 8 色莫兰迪色板，编辑计划页可直接管理标签

### 1.4 离线优先同步

- 本地 Room 优先，后端可达时自动补推
- WorkManager 周期同步 + 手动同步 + 启动即时检查
- 离线创建 / 删除进入**待补推**队列，联网后自动补推
- 冲突策略：以后端为准

### 1.5 提醒

- 已到结束时间仍未完成：每 20 分钟催办一次（提示超时 X 小时 Y 分钟）
- 每晚 23:00 提醒设定明日计划（Android 13+ 需允许通知）

### 1.6 AI 伴侣（Partner）

- **聊天**：SSE 流式对话，离线可直连供应商
- **人设**：人设卡 + 规矩（`persona.md` / `rules.md`）
- **记忆库**：L1／L2／L3 重要度层级
- **悄悄话**：写下对方「会知道但不说破」的话
- **日历心情**：日历视图叠加每日心情
- **日记五视图**：时间线／便签墙／碎碎念／夜记／摘录
- **心跳（heartbeat）与推送（ntfy）**：主动消息由心跳触发、经 ntfy 推送到手机
- **手机直连 AI**：`DirectChatClient` 走设备侧供应商，Key 存于 Android Keystore；「模型」页可切换后端已配置的供应商

### 1.7 手环健康（Gadgetbridge）

- **Gadgetbridge（GB）为唯一日常健康数据源**（小米／红米手环 → GB → App 导入）
- 专注期实时心率／RR 另走 **XOSS X2 Pro 心率带（BLE）**，与 GB 不混为同一数据源（属 M8 方案，尚未实施）
- 健康日数据落本地 `gb_health_daily`，支持健康趋势与同步页
- **Health Connect（HC，已排除）**：国行设备无数据通道，故不采用

### 1.8 主题个性化

- 莫兰迪主题（亮 / 暗自适应）、多套配色板
- GlassCard 半透明卡片、滚轮时间选择器、统一输入框组件（MorandiTextField）

### 1.9 Review 体验版

- 独立包名 `com.scheduleplan.review` 的体验构建，用于外部体验测试
- 不连接计划后端、不内置 API Key，持久化数据保存在测试设备本机；启用手机直连 AI 后，对话及选入上下文的数据会发送给所配置的供应商

## 2. 技术架构

| 层 | Android 客户端 | 后端服务 |
|---|---|---|
| 语言 | Kotlin 1.9.24 | Python 3.12 |
| 框架 | Jetpack Compose（BOM 2024.05.00）+ Material 3 | FastAPI + SQLAlchemy 2.0 |
| 架构 | MVVM + Repository（Hilt 依赖注入） | 分层：routers ／ services ／ models ／ schemas |
| 本地存储 | **Room v11**，9 张表（`plans`、`tags`、`plan_tag_cross`、`sync_metadata`、`pending_syncs`、`ai_messages`、`ai_cache`、`ai_pending_writes`、`gb_health_daily`） | MySQL 8.0 + Alembic（21 张表 = 业务 6 + AI 15；5 个迁移 `0001_initial`…`0005_memory_title`） |
| 网络 | Retrofit 2.11.0 + OkHttp（含 SSE） | REST `/api/v1`（48 个端点）+ 根级 `/health` |
| 后台任务 | WorkManager 2.9.1（周期同步／催办／每日提醒） | 心跳（heartbeat）+ 推送（ntfy） |
| AI | 伴侣聊天、人设卡、记忆库 L1／L2／L3、手机直连供应商 | `ai/`（chat／llm／providers／context／memory／tools／heartbeat／summary／embedding）+ `persona.md`／`rules.md` |
| 健康数据 | Gadgetbridge 导入（`data/health`） | — |

**计划数据流**：App 读写本地 Room（离线可用）→ 生成待补推队列 → 后端可达时经计划、标签等业务端点逐项推送 → 拉取远端数据对账。冲突策略仍以后端为准；分页完整性与未推送修改保护已修复（完整分页校验、同值排序以 `Plan.id` 兜底、推送串行且旧响应不覆盖后续编辑），详见[风险修复方案](docs/相关方案/代码问题与风险修复方案.md)。遗留 `POST /api/v1/sync`（清空服务端计划相关数据后重建）已退役，固定返回 `410 Gone`，Android 相关调用与契约已移除。

## 3. 目录结构

```text
schedule-plan/
├── README.md
├── THIRD_PARTY_NOTICES.md
├── .gitignore
├── android/                     # Android 客户端（Kotlin + Jetpack Compose）
│   ├── app/
│   │   └── src/main/java/com/scheduleplan/
│   │       ├── ui/
│   │       │   ├── screens/      # plan / home / partner / search / tag / calendar / diary/
│   │       │   │                 # memories / people / whispers / proactivity / model / health / sync / theme
│   │       │   ├── navigation/   # Screen / NavGraph / MainScreen
│   │       │   ├── shell/        # AppShell / FullscreenScaffold
│   │       │   ├── components/   # GlassCard / MorandiTextField / WheelPicker / DateTimeWheelPicker
│   │       │   └── theme/        # Color / Type / Palettes / Theme
│   │       ├── data/
│   │       │   ├── local/        # AppDatabase / entity / dao（Room v11）
│   │       │   ├── remote/       # ApiService / AiApiService / AiChatClient / DirectChatClient / dto
│   │       │   ├── repository/   # PlanRepository / TagRepository / AiFeaturesRepository / AiChatRepository
│   │       │   ├── sync/         # SyncWorker / SyncScheduler / ReminderWorker / DailyPlanReminderWorker
│   │       │   ├── ai/           # 人设卡解析 / 离线队列
│   │       │   ├── health/       # Gadgetbridge 导入 / 快照组装 / 健康上下文
│   │       │   ├── prefs/        # 主题偏好 / 密钥存储 / 直连偏好
│   │       │   └── notification/ # NotificationHelper
│   │       ├── domain/model/     # Plan / Tag / Priority / PlanStatus
│   │       ├── di/               # Hilt 模块（DatabaseModule 等）
│   │       ├── MainActivity.kt
│   │       └── SchedulePlanApp.kt
│   ├── build.gradle.kts
│   ├── settings.gradle.kts
│   ├── gradle.properties
│   ├── gradle/wrapper/
│   └── local.properties
├── backend/                     # FastAPI 后端
│   ├── app/
│   │   ├── main.py
│   │   ├── config.py
│   │   ├── database.py
│   │   ├── models/               # base / plan / tag / reminder / daily_record / ai
│   │   ├── schemas/
│   │   ├── routers/              # plans / tags / stats / sync / ai
│   │   ├── services/             # plan_service / stats_service / suggest_service / backup / push
│   │   └── ai/                   # chat / llm / providers / context / memory / tools /
│   │                             # heartbeat / summary / embedding + persona.md + rules.md
│   ├── alembic/                  # 数据库迁移（0001_initial … 0005_memory_title）
│   ├── scripts/                  # start_backend.ps1 / setup_db.ps1
│   ├── tests/
│   ├── requirements.txt
│   ├── alembic.ini
│   └── README.md
├── docs/                        # 项目文档
│   ├── 相关方案/                 # 计划说明书 / AI 伴侣 / 健康 / M8 与 MCP / App 升级 / UI 规范 / GB 教程 / 源码核对
│   ├── 项目过程记录/             # 进度 / 排障 / 复盘 / 新对话交接
│   ├── 参考项目/                 # dwell-on-something / fuyue 等参考源码
│   ├── hardware/                 # 硬件设计方案
│   └── 学习计划/                 # 学习计划
├── tmp/                         # 临时产物（人设备份 / 记忆快照 / UI dump）
└── .zcode/                      # 工具配置
```

## 4. 环境要求

- JDK 17（`C:\Program Files\Java\jdk-17`）
- Android SDK（含 platform `android-37.0`），AGP 8.13.2，Gradle 8.14.5，Kotlin 1.9.24，KSP 1.9.24-1.0.20
- compileSdk 37 / targetSdk 35 / minSdk 26 / versionName 1.0.0
- Python 3.12+（后端 venv：`backend/.venv`）
- MySQL 8.0（本机 `127.0.0.1:3306`，库名 `schedule_plan`）

## 5. 构建与运行

### 5.1 后端

```powershell
cd backend
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r requirements.txt
Copy-Item .env.example .env        # 填写 MySQL 密码与模型供应商 Key
.\scripts\setup_db.ps1             # 建库（utf8mb4）+ 执行 Alembic 迁移
.\scripts\start_backend.ps1        # 启动服务（自带崩溃自重启循环）
```

服务地址 `http://0.0.0.0:8000`，API 文档 `http://127.0.0.1:8000/docs`（Swagger）。

### 5.2 Android

```powershell
cd android
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-17'
$env:GRADLE_USER_HOME = 'C:\Users\32347\.gradle'
.\gradlew.bat :app:assembleDebug
```

APK 输出：`android/app/build/outputs/apk/debug/app-debug.apk`。

构建变体：`debug`（`com.scheduleplan`，`BACKEND_ENABLED=true`）、`review`（`com.scheduleplan.review`，`BACKEND_ENABLED=false`，用于外部体验测试）、`release`（`com.scheduleplan`，`BACKEND_ENABLED=true`，继承 defaultConfig）。

### 5.3 Review 体验版

```powershell
.\gradlew.bat :app:assembleReview
```

输出到 `android/app/build/outputs/apk/review/app-review.apk`。它使用 `com.scheduleplan.review` 独立包名，不连接计划后端、不内置 API Key，持久化数据保存在测试设备本机；启用手机直连 AI 后，对话及选入上下文的数据会发送给所配置的供应商；正式 `debug`／`release` 构建保持原配置。

### 5.4 局域网配置

真机与电脑处于同一 WiFi，在 `android/local.properties` 配置后端地址（换网络后需确认电脑 IP）：

```properties
apiBaseUrl=http://<电脑局域网 IP>:8000/api/v1/
```

## 6. 使用说明

- **创建计划**：Plan 页右下角 + → 填写标题、时间（点击输入框弹滚轮选择）、优先级、标签 → 创建
- **完成计划**：卡片右侧圆按钮，点按变绿色实心勾；再点取消
- **日期视图**：左侧年月导航栏滚动选月份，日历点某天查看当天时间轴
- **列表视图**：按日期分组浏览
- **搜索**：右上角搜索图标 → 关键词 + 组合筛选
- **同步**：右上角刷新按钮手动同步，或后台自动（周期 30 分钟）；状态条显示已同步／离线
- **提醒**：到结束时间未完成每 20 分钟催办；每日 23:00 提醒设定明日计划（Android 13+ 需允许通知）
- **AI 伴侣**：Partner 页聊天，可切换人设／记忆库／悄悄话；「模型」页切换 AI 供应商
- **手环健康**：先在 Gadgetbridge 中同步小米／红米手环数据，再到健康页导入查看趋势

## 7. 里程碑进度

| 里程碑 | 状态 |
|---|---|
| M1 需求与仓库 | ✅ |
| M2 后端 + MySQL | ✅（FastAPI + Alembic + 测试；`/api/v1` 共 48 个端点 + `/health`；早期核心子集为 13 个 REST 端点） |
| M3 Android 客户端 | ✅ |
| M4 局域网联调 | ✅ |
| M5 数据同步机制 | ✅（含 WorkManager 周期同步修复） |
| M6 UI 设计落地 | ✅（莫兰迪主题） |
| M7-A 标签管理 UI | ✅ |
| M7-B/C 日／月视图 | ✅（合并为日期视图） |
| M7-D 搜索与筛选 | ✅（独立搜索页） |
| M7-E 回收站 | ❌ 取消（删除即永久删除 + 同步推送） |
| M8 专注与统计 | 📋 方案已确认、尚未实施（M8-A…F） |
| M9 打磨收尾 | ✅ 完成 |

### 7.1 后续工作包（已确认、未实施）

> **口径说明**：本文档中「M9」有两个含义——① 经典里程碑 **M9 打磨收尾（已完成）**；②《[M8 与 MCP 功能扩展方案](docs/相关方案/M8与MCP功能扩展方案.md)》中的后续工作包 **M9-A…M9-D（均未实施）**。同理，**M8** 已由「统计与建议」重定义为「**专注与统计（M8-A…F）**」。下列工作包**已确认方案、尚未实施**。

| 工作包 | 内容 | 状态 |
|---|---|---|
| M8-A…F | 专注与统计（专注会话、统计维度扩展等） | 📋 已确认、未实施 |
| M9-A | 来源与纠错、事实／推断分离 | 📋 已确认、未实施 |
| M9-B | 原生手机只读工具 | 📋 已确认、未实施 |
| M9-C | MCP 扩展 | 📋 已确认、未实施 |
| M9-D | Claim／Thread 闭环 | 📋 已确认、未实施 |

## 8. 文档索引

| 文档 | 说明 |
|---|---|
| [项目计划说明书](docs/相关方案/项目计划说明书.md) | 总体需求与设计 |
| [AI 伴侣融合方案](docs/相关方案/AI伴侣融合方案.md) | 伴侣聊天／人设／记忆库／心跳推送 |
| [健康页完善方案](docs/相关方案/健康页完善方案.md) | 手环健康（第五期） |
| [M8 与 MCP 功能扩展方案](docs/相关方案/M8与MCP功能扩展方案.md) | M8-A…F、M9-A…D 工作包 |
| [App 升级方案](docs/相关方案/App升级方案.md) | U1–U5 升级 |
| [UI 设计规范](docs/相关方案/UI设计规范.md) | 莫兰迪主题与组件规范 |
| [Gadgetbridge 手环健康教程](docs/相关方案/Gadgetbridge手环健康教程.md) | GB 接入步骤 |
| [LoverConnect 源码核对记录](docs/相关方案/LoverConnect源码核对记录.md) | 参考实现核对 |
| [Twig Memory 源码核对记录](docs/相关方案/TwigMemory源码核对记录.md) | 参考实现核对 |
| [硬件设计方案](docs/hardware/硬件设计方案.md) | 配套硬件 |
| [项目进度记录](docs/项目过程记录/项目进度记录.md) | 阶段进度 |
| [项目排障记录](docs/项目过程记录/项目排障记录.md) | 问题与解决 |
| [项目复盘](docs/项目过程记录/项目复盘.md) | 阶段复盘 |
| [新对话交接](docs/项目过程记录/新对话交接.md) | 交接上下文 |
| [后端说明](backend/README.md) | 后端安装与运行 |

## 9. 已知限制

- 仅限局域网使用，不上公网、**无账号体系**；后端当前**无鉴权、明文 HTTP，仅限局域网**访问
- 删除为**永久删除（无回收站）**（M7-E 已取消）
- 同步冲突策略简单（以后端为准）；分页对账已稳定（完整分页校验 + `Plan.id` 兜底排序），但**会话／恢复锁仅限单进程**、**协议级重复 POST 幂等仍未实现**，跨进程与崩溃重试场景需另案设计（见[风险修复方案](docs/相关方案/代码问题与风险修复方案.md) 遗留边界）
- 遗留 `/sync` 已退役并固定返回 `410 Gone`，清空重建的旧行为不再可用；历史软删数据未做物理清理，仅保留查询过滤
- 健康数据源为 **Gadgetbridge**；**Health Connect 已排除**（国行设备无数据通道）
- M8 专注／统计（M8-A…F）与 M9-A…D 后续工作包**尚未实施**；健康（第五期）P4 待在线复验
