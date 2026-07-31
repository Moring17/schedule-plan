<#
.SYNOPSIS
Starts the FastAPI backend on 0.0.0.0:8000 so devices on the LAN can reach it.
#>

$ErrorActionPreference = "Stop"

if (-not (Test-Path ".venv\Scripts\python.exe")) {
    Write-Host "[ERROR] Virtual environment not found. Run: python -m venv .venv" -ForegroundColor Red
    exit 1
}

if (-not (Test-Path ".env")) {
    Write-Host "[ERROR] .env not found. Copy .env.example to .env and set MYSQL_PASSWORD." -ForegroundColor Red
    exit 1
}

Write-Host "==> Starting backend: http://0.0.0.0:8000"
Write-Host "    API docs: http://127.0.0.1:8000/docs"
& .\.venv\Scripts\python.exe -m uvicorn app.main:app --host 0.0.0.0 --port 8000 --reload
