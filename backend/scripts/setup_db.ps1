<#
.SYNOPSIS
初始化 schedule_plan 数据库并执行 Alembic 迁移。
.DESCRIPTION
1. 创建数据库（utf8mb4）
2. 执行 alembic upgrade head 生成全部表
#>

$ErrorActionPreference = "Stop"

$mysqlPath = "C:\Program Files\MySQL\MySQL Server 8.0\bin\mysql.exe"
if (-not (Test-Path $mysqlPath)) {
    Write-Host "[错误] 未找到 MySQL 客户端，请确认安装路径。" -ForegroundColor Red
    exit 1
}

if (-not (Test-Path ".env")) {
    Write-Host "[错误] 未找到 backend\.env，请先复制 .env.example 为 .env 并填写 MySQL 密码。" -ForegroundColor Red
    exit 1
}

Write-Host "==> 创建数据库 schedule_plan (utf8mb4) ..."
& $mysqlPath -u root -p -e "CREATE DATABASE IF NOT EXISTS schedule_plan CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;"
if ($LASTEXITCODE -ne 0) {
    Write-Host "[错误] 数据库创建失败，请检查 MySQL 密码。" -ForegroundColor Red
    exit $LASTEXITCODE
}

Write-Host "==> 执行数据库迁移 ..."
& .\.venv\Scripts\python.exe -m alembic upgrade head
if ($LASTEXITCODE -ne 0) {
    Write-Host "[错误] 迁移失败。" -ForegroundColor Red
    exit $LASTEXITCODE
}

Write-Host "==> 完成！数据库已就绪。" -ForegroundColor Green
