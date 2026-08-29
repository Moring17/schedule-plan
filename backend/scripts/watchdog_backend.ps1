<#
.SYNOPSIS
Ensures the Schedule Plan backend is running.
Designed to be invoked by Windows Task Scheduler every few minutes:
- after machine sleep/wake, if the process was killed, it is started again;
- after reboot + logon, the backend comes up within one watchdog interval.
Exit code 0 means backend is up or was just started.
#>

$ErrorActionPreference = "SilentlyContinue"

$Root = Split-Path -Parent $PSScriptRoot
$Python = Join-Path $Root ".venv\Scripts\python.exe"
$EnvFile = Join-Path $Root ".env"
$OutLog = Join-Path $Root "logs\uvicorn.out.log"
$ErrLog = Join-Path $Root "logs\uvicorn.err.log"

if (-not (Test-Path $Python)) { exit 1 }
if (-not (Test-Path $EnvFile)) { exit 1 }

# 端口已被监听 → 后端健康，直接退出
$listener = Get-NetTCPConnection -LocalPort 8000 -State Listen -ErrorAction SilentlyContinue
if ($listener) { exit 0 }

# 兜底：进程在但端口未监听（启动中/半死）时，尝试一次健康检查
$alive = $false
try {
    $resp = Invoke-WebRequest -Uri "http://127.0.0.1:8000/health" -TimeoutSec 3 -UseBasicParsing
    $alive = $resp.StatusCode -eq 200
} catch {
    $alive = $false
}
if ($alive) { exit 0 }

Start-Process -FilePath $Python -ArgumentList "-m","uvicorn","app.main:app","--host","0.0.0.0","--port","8000" -WorkingDirectory $Root -WindowStyle Hidden -RedirectStandardOutput $OutLog -RedirectStandardError $ErrLog
exit 0
