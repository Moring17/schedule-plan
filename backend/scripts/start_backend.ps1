<#
.SYNOPSIS
Starts the FastAPI backend on 0.0.0.0:8000 so devices on the LAN can reach it.
Process crashes (or the machine waking from sleep) will auto-restart in a loop.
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
while ($true) {
    & .\.venv\Scripts\python.exe -m uvicorn app.main:app --host 0.0.0.0 --port 8000
    Write-Host "[$(Get-Date -Format 'HH:mm:ss')] Backend exited (code $LASTEXITCODE), restarting in 3s..."
    Start-Sleep -Seconds 3
}
