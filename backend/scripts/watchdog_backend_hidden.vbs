' watchdog_backend_hidden.vbs
' Task Scheduler wrapper: runs watchdog_backend.ps1 with a hidden window,
' so no console window flashes on the desktop.
Option Explicit
Dim shell, psCmd
Set shell = CreateObject("WScript.Shell")
psCmd = "powershell.exe -NoProfile -ExecutionPolicy Bypass -File ""E:\codex-resposity\schduel-plan\backend\scripts\watchdog_backend.ps1"""
shell.Run psCmd, 0, False
Set shell = Nothing
