# Schedule Plan 后端服务

基于 **Python 3.12 + FastAPI + SQLAlchemy 2.0 + MySQL 8.0** 的个人计划管理后端。

> **上游文档：** 根目录《[README](../README.md)》（整体架构、里程碑与目录结构）；《[项目计划说明书](../docs/相关方案/项目计划说明书.md)》（v0.7，后端相关见 §6）。本文件只覆盖后端的安装、运行与目录说明。

## 1. 功能

- 计划 CRUD（创建 / 查询 / 更新 / 删除）
- 标签管理
- 统计概览与完成率趋势
- 智能建议（规则引擎）
- 计划、标签业务接口供客户端逐项同步；遗留全量 `/sync` 接口会清空重建服务端数据，当前 Android 未调用
- **AI 伴侣（Partner）**：SSE 流式聊天、人设与规矩（persona.md / rules.md）、三层记忆库（L1/L2/L3）、日记五视图、悄悄话、工具调用（Function Calling）
- **心跳与推送**：APScheduler 心跳触发主动消息，经 ntfy 推送到手机
- **健康上下文（Gadgetbridge）**：App 将 GB/Room 数据组装为 `health_summary`，随当次在线聊天请求注入 AI 上下文；摘要不落后端库。健康历史与健康页展示由 Android 本地数据链路提供
- 备份与推送服务（backup / push）
- Swagger 自动 API 文档

## 2. 快速开始

### 2.1 创建虚拟环境并安装依赖

```powershell
cd backend
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r requirements.txt
```

### 2.2 配置数据库连接

```powershell
Copy-Item .env.example .env
```

编辑 `.env`，填写 MySQL 密码：

```ini
MYSQL_HOST=127.0.0.1
MYSQL_PORT=3306
MYSQL_USER=root
MYSQL_PASSWORD=你的密码
MYSQL_DATABASE=schedule_plan
```

模型供应商在同一份 `.env` 中分别配置，未填写 Key 的供应商不会在 App 模型页中启用：

```ini
AI_PROVIDER=deepseek
AI_DEEPSEEK_API_KEY=你的_DeepSeek_Key
AI_DEEPSEEK_MODEL=deepseek-v4-flash
AI_GLM_API_KEY=你的_GLM_Key
AI_GLM_MODEL=glm-5.2
AI_GPT_API_KEY=你的_OpenAI_Key
AI_GPT_MODEL=gpt-5
```

服务器只保存后端模型 Key。App 的“模型”页可以切换已配置的后端供应商；手机直连使用另一套保存在 Android Keystore 中的供应商配置。

### 2.3 初始化数据库

```powershell
.\scripts\setup_db.ps1
```

脚本会创建 `schedule_plan` 数据库（utf8mb4）并执行 Alembic 迁移。

### 2.4 启动服务

```powershell
.\scripts\start_backend.ps1
```

服务地址：`http://0.0.0.0:8000`  
API 文档：`http://127.0.0.1:8000/docs`

脚本自带崩溃自重启循环。

> **看门狗已移除（2026-08-30）**：验证确认电脑睡眠后后端会随之停止（属预期行为），且手机端已有「离线直连 DeepSeek」兜底，常驻守护不再必要——需要后端时手动运行本脚本即可。此前的 `watchdog_backend.ps1` + VBS + 计划任务 `SchedulePlan-Backend-Watchdog` 已删除，配方可在 git 历史中找回。

## 3. 常用命令

```powershell
# 手动执行迁移
.\.venv\Scripts\python.exe -m alembic upgrade head

# 生成新的迁移脚本
.\.venv\Scripts\python.exe -m alembic revision --autogenerate -m "描述"

# 运行测试
.\.venv\Scripts\python.exe -m pytest
```

## 4. 目录结构

```
backend/
+-- app/
|   +-- main.py        # FastAPI 入口
|   +-- config.py      # 配置（读取 .env）
|   +-- database.py    # 异步数据库引擎与会话
|   +-- models/        # SQLAlchemy ORM 模型（base / plan / tag / reminder / daily_record / ai）
|   +-- schemas/       # Pydantic 数据模型
|   +-- routers/       # API 路由（plans / tags / stats / sync / ai）
|   +-- services/      # 业务逻辑（plan_service / stats_service / suggest_service / backup / push）
|   +-- ai/            # AI 伴侣（chat / llm / providers / context / memory / tools / heartbeat / summary / embedding + persona.md / rules.md）
|   +-- utils/         # 工具函数
+-- alembic/           # 数据库迁移（0001_initial … 0005_memory_title）
+-- scripts/           # 启动 / 初始化脚本
+-- tests/             # 单元测试
+-- requirements.txt
+-- alembic.ini
+-- .env.example
+-- README.md
```

## 5. 注意事项

- 后端仅监听局域网，手机需与电脑连接同一 WiFi 才能访问
- 业务数据库保存在本机 MySQL；在线 AI 会将选入上下文的数据发送给所配置的模型供应商，启用 ntfy 时推送内容经推送服务传输
- 同步策略：客户端全量推送，服务端清空重建（当前版本）

## QQ 管理桥接（后端已部署，真机已安装并确认读取）

生产与源码 /api/v1/qq-admin 均为11方法白名单，22:59新增runtime已增量部署并通过只读验收，复用App X-API-Key，缺共享密钥也拒绝；QQ Bearer仅在服务端受限文件。10-28 15:38正式部署新增3模块并在远端main/config作最小插入，保留其他正式逻辑和依赖，不发布0010或本地整目录。仅重启scheduleplan.service，PID6434→126199；健康/db、未认证401、capabilities/overview认证200、未知query400通过。原部署未执行QQ写入、模型验收或数据库迁移，其他服务当时PID不变；当前网关已另行迁移SnowLuma，详见使用说明，不沿用旧NapCat PID判断当前状态。

源码及示例默认QQ_ADMIN_ENABLED=false；生产已启用true，QQ_ADMIN_TOKEN_FILE=/etc/scheduleplan-qq-admin/admin-token（0600 scheduleplan:scheduleplan，父目录root:scheduleplan 0750），不放宽QQ目录。私有回退点/var/backups/scheduleplan-qq-admin/20261028-152342，原main/config/.env仅root可读；未做真实回退演练。15:39 Windows原Tailnet HTTPS健康200/无认证401，Clash保持启用，私网维护连接直连。16:23已在PHU110同签名覆盖安装APK，用户确认QQ管理页面正常并能读取配置；生产PATCH真实控制写入尚未验收。

配置示例见 .env.example。实际启用前确认正式服务用户、凭据权限与增量部署范围；不要把 QQ 管理令牌写进 APK、客户端 URL 或日志，不开放任意 URL 代理、发送消息或服务命令。

接口：GET capabilities/overview/runtime，PATCH settings/upgrade/targets/{kind}/{id}，GET/PATCH group-auto 与 context，GET participation；会话型接口显式携带 conversation。runtime已部署：确认目标存在且未移除，查询匹配会话的status，仅投影安全元数据；不回落owner，失配502、目标不存在404。45项QQ隔离测试通过；已仅更新router/service并重启App至PID149134，健康/db、验证群runtime、认证/query门禁与原Tailnet HTTPS通过，QQ配置及其他服务保持。代码回退点`/var/backups/scheduleplan-qq-admin/runtime-20261028-225647`，未改main/config/.env/schema/依赖/令牌、未迁移或安装手机。upgrade/目标/group-auto写入携带对象版本；settings/context没有版本保护，全部写后回读。超时可能已写入，不自动重试或排队。分层状态、影响范围及操作见[QQ移动管理使用说明](../docs/相关方案/QQ移动管理使用说明.md)。
