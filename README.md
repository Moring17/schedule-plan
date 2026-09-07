# Schedule Plan —— 个人计划管理 App

一个为自己写的「P 人友好」计划管理应用：**创建 → 执行 → 完成 → 同步**的完整闭环。全栈实战项目，覆盖需求分析、架构设计、Android 客户端、Python 后端、MySQL 数据库全流程。

> 仓库：Moring17/schedule-plan
> 文档状态：M1-M7 功能完成（Health Connect 暂停），M9 打磨收尾中

## 功能特性

- **计划管理**：创建/查看/编辑/删除，标题、描述、起止时间、优先级、标签
- **状态时间派生**：未到开始时间自动「待开始」，已到自动「进行中」，点完成按钮确认「已完成」（标题划线 + 绿勾，可取消）；列表已完成沉底、日期新在前旧在后
- **视图**：日期视图（年月滚动导航 + 日历 + 选中日期时间轴）、列表视图（按日期分组）
- **搜索筛选**：独立搜索页，标题关键词 + 优先级/状态/标签组合筛选
- **标签管理**：标签列表、新建/编辑/删除，8 色莫兰迪色板，编辑计划页可管理
- **数据同步**：本地 Room 优先，后端可达时自动补推（WorkManager 周期同步 + 手动同步 + 启动即时检查）；离线创建/删除待联网补推
- **提醒通知**：已到结束时间未完成 → 每 20 分钟催办（超时 X 小时 Y 分钟）；每晚 23:00 提醒设定明日计划
- **UI 风格**：莫兰迪主题（亮/暗自适应），GlassCard 半透明卡片，滚轮时间选择器，统一输入框组件

## 技术架构

| 层 | 技术 |
|---|---|
| Android | Kotlin + Jetpack Compose + Material 3 |
| 架构 | MVVM + Repository（Hilt 依赖注入） |
| 本地存储 | Room（v6，plans/tags/plan_tag_cross/sync_metadata/pending_syncs） |
| 网络 | Retrofit + OkHttp |
| 后台任务 | WorkManager（周期同步 / 催办 / 每日提醒） |
| 后端 | Python FastAPI + SQLAlchemy 2.0 + Alembic |
| 数据库 | MySQL 8.0（本机 localhost:3306，库名 schedule_plan） |
| 健康数据 | Health Connect（connect-client 1.1.0，暂停） |

数据流：App 读写 Room（离线可用）→ 待同步队列 → 后端 MySQL（持久备份）。简单冲突策略：以后端为准。

## 目录结构

```text
schedule-plan/
├── android/          # Android 客户端
│   └── app/src/main/java/com/scheduleplan/
│       ├── ui/       # Compose 页面（plan/home/search/tag/navigation/theme/components）
│       ├── data/     # Room DAO/Entity、Retrofit、Repository、同步、通知、Health Connect
│       ├── domain/   # 领域模型（Plan/Tag/Priority/PlanStatus）
│       └── di/       # Hilt 模块
├── backend/          # FastAPI 后端
│   └── app/          # routers / services / models / schemas / database
├── docs/             # 项目文档（说明书、进度、排障、UI 规范、复盘）
└── scripts/          # 启动/初始化脚本
```

## 环境要求

- JDK 17（`C:\Program Files\Java\jdk-17`）
- Android SDK（含 platform `android-37.0`），AGP 8.13.2，Gradle 8.14.5
- compileSdk 37 / targetSdk 35 / minSdk 26
- Python 3.12+（后端 venv：`backend/.venv`）
- MySQL 8.0（本机，库 `schedule_plan`）

## 构建与运行

### 后端

```powershell
cd backend
.\venv\Scripts\python.exe -m uvicorn app.main:app --host 0.0.0.0 --port 8000 --app-dir .
```

API 文档：`http://localhost:8000/docs`（Swagger）。

### Android

```powershell
cd android
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-17'
$env:GRADLE_USER_HOME = 'C:\Users\32347\.gradle'
.\gradlew.bat :app:assembleDebug
```

APK 输出：`android/app/build/outputs/apk/debug/app-debug.apk`。

用于外部体验测试的独立构建：

```powershell
.\gradlew.bat :app:assembleReview
```

Review APK 输出到 `android/app/build/outputs/apk/review/app-review.apk`。它使用 `com.scheduleplan.review` 独立包名，不连接计划后端、不内置 API Key，数据只保存在测试设备本机；正式 `debug/release` 构建保持原配置。

### 局域网配置

真机与电脑同一 WiFi，在 `android/local.properties` 配置后端地址（换网络后需确认电脑 IP）：

```properties
apiBaseUrl=http://<电脑局域网IP>:8000/api/v1/
```

## 使用说明

- **创建计划**：Plan 页右下角 + → 填写标题、时间（点击输入框弹滚轮选择）、优先级、标签 → 创建
- **完成计划**：卡片右侧圆按钮，点按变绿色实心勾；再点取消
- **日期视图**：左侧年月导航栏滚动选月份，日历点某天看当天时间轴
- **搜索**：右上角搜索图标 → 关键词 + 组合筛选
- **同步**：右上角刷新按钮手动同步，或后台自动（30 分钟周期）；状态条显示已同步/离线
- **提醒**：到结束时间未完成每 20 分钟催办；每日 23:00 提醒设定明日计划（Android 13+ 需允许通知）

## 里程碑进度

| 里程碑 | 状态 |
|---|---|
| M1 需求与仓库 | ✅ |
| M2 后端 + MySQL | ✅（FastAPI 13 REST 端点 + Alembic + 测试） |
| M3 Android 客户端 | ✅ |
| M4 局域网联调 | ✅ |
| M5 数据同步机制 | ✅（含 WorkManager 周期同步修复） |
| M6 UI 设计落地 | ✅（莫兰迪主题） |
| M7-A 标签管理 UI | ✅ |
| M7-B/C 日/月视图 | ✅（合并为日期视图） |
| M7-D 搜索与筛选 | ✅（独立搜索页） |
| M7-E 回收站 | ❌ 取消（删除即永久删除 + 同步推送） |
| M8 专注与统计 | 📋 方案已确认（健康验收 → XOSS RR → 专注/HRV → AI/MCP） |
| M9 打磨收尾 | ✅ 完成 |

## 文档索引

- [项目计划说明书](docs/相关方案/项目计划说明书.md)（v0.6）
- [项目进度记录](docs/项目过程记录/项目进度记录.md)
- [项目排障记录](docs/项目过程记录/项目排障记录.md)
- [UI 设计规范](docs/相关方案/UI设计规范.md)
- [项目复盘](docs/项目过程记录/项目复盘.md)
- [新对话交接](docs/项目过程记录/新对话交接.md)

## 已知限制

- 仅限局域网使用，不上公网、无账号体系
- 健康数据依赖 Health Connect 数据源，当前小米设备无通道（暂停）
- 同步冲突策略简单（以后端为准），多端同时修改可能覆盖
