<#
.SYNOPSIS
启动 FastAPI 后端服务（监听 0.0.0.0:8000，局域网内手机可访问）。
#>

$ErrorActionPreference = "Stop"

if (-not (Test-Path ".venv\Scripts\python.exe")) {
    Write-Host "[错误] 未找到虚拟环境，请先执行: python -m venv .venv" -ForegroundColor Red
    exit 1
}

if (-not (Test-Path ".env")) {
    Write-Host "[错误] 未找到 .env，请先复制 .env.example 为 .env 并填写 MySQL 密码。" -ForegroundColor Red
    exit 1
}

Write-Host "==> 启动后端服务: http://0.0.0.0:8000"
Write-Host "    API 文档: http://127.0.0.1:8000/docs"
& .\.venv\Scripts\python.exe -m uvicorn app.main:app --host 0.0.0.0 --port 8000 --reload
