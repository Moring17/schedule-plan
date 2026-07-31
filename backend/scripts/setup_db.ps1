<#
.SYNOPSIS
Creates the schedule_plan database (utf8mb4) and runs Alembic migrations.
#>

$ErrorActionPreference = "Stop"

$mysqlPath = "C:\Program Files\MySQL\MySQL Server 8.0\bin\mysql.exe"
if (-not (Test-Path $mysqlPath)) {
    Write-Host "[ERROR] MySQL client not found. Check the install path." -ForegroundColor Red
    exit 1
}

if (-not (Test-Path ".env")) {
    Write-Host "[ERROR] .env not found. Copy .env.example to .env and set MYSQL_PASSWORD." -ForegroundColor Red
    exit 1
}

Write-Host "==> Creating database schedule_plan (utf8mb4) ..."
& $mysqlPath -u root -p -e "CREATE DATABASE IF NOT EXISTS schedule_plan CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;"
if ($LASTEXITCODE -ne 0) {
    Write-Host "[ERROR] Database creation failed. Check the MySQL password." -ForegroundColor Red
    exit $LASTEXITCODE
}

Write-Host "==> Running Alembic migrations ..."
& .\.venv\Scripts\python.exe -m alembic upgrade head
if ($LASTEXITCODE -ne 0) {
    Write-Host "[ERROR] Migration failed." -ForegroundColor Red
    exit $LASTEXITCODE
}

Write-Host "==> Done. Database is ready." -ForegroundColor Green
