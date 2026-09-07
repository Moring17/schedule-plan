# Schedule Plan 后端服务

基于 **Python 3.12 + FastAPI + SQLAlchemy 2.0 + MySQL 8.0** 的个人计划管理后端。

## 功能

- 计划 CRUD（创建 / 查询 / 更新 / 软删除）
- 标签管理
- 统计概览与完成率趋势
- 智能建议（规则引擎）
- 客户端全量数据同步
- Swagger 自动 API 文档

## 快速开始

### 1. 创建虚拟环境并安装依赖

```powershell
cd backend
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r requirements.txt
```

### 2. 配置数据库连接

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

### 3. 初始化数据库

```powershell
.\scripts\setup_db.ps1
```

脚本会创建 `schedule_plan` 数据库（utf8mb4）并执行 Alembic 迁移。

### 4. 启动服务

```powershell
.\scripts\start_backend.ps1
```

服务地址：`http://0.0.0.0:8000`  
API 文档：`http://127.0.0.1:8000/docs`

脚本自带崩溃自重启循环。

> **看门狗已移除（2026-08-30）**：验证确认电脑睡眠后后端会随之停止（属预期行为），且手机端已有「离线直连 DeepSeek」兜底，常驻守护不再必要——需要后端时手动运行本脚本即可。此前的 `watchdog_backend.ps1` + VBS + 计划任务 `SchedulePlan-Backend-Watchdog` 已删除，配方可在 git 历史中找回。

## 常用命令

```powershell
# 手动执行迁移
.\.venv\Scripts\python.exe -m alembic upgrade head

# 生成新的迁移脚本
.\.venv\Scripts\python.exe -m alembic revision --autogenerate -m "描述"

# 运行测试
.\.venv\Scripts\python.exe -m pytest
```

## 目录结构

```
backend/
+-- app/
|   +-- main.py        # FastAPI 入口
|   +-- config.py      # 配置（读取 .env）
|   +-- database.py    # 异步数据库引擎与会话
|   +-- models/        # SQLAlchemy ORM 模型
|   +-- schemas/       # Pydantic 数据模型
|   +-- routers/       # API 路由
|   +-- services/      # 业务逻辑
|   +-- utils/         # 工具函数
+-- alembic/           # 数据库迁移
+-- scripts/           # 启动 / 初始化脚本
+-- tests/             # 单元测试
+-- requirements.txt
+-- .env.example
```

## 注意事项

- 后端仅监听局域网，手机需与电脑连接同一 WiFi 才能访问
- 数据只存在于本机 MySQL，不上传公网
- 同步策略：客户端全量推送，服务端清空重建（当前版本）
