# Android Environment Setup Script
# Usage: .\setup_env.ps1
# Run this before building the Android project.

 $ANDROID_HOME = "D:\AndroidSDK\Android\sdk"

# Set session-level environment variables
$env:ANDROID_HOME = $ANDROID_HOME
$env:Path = "$ANDROID_HOME\platform-tools;$ANDROID_HOME\cmdline-tools\latest\bin;$env:Path"

Write-Host "=== Android Environment Setup ===" -ForegroundColor Cyan
Write-Host "ANDROID_HOME = $env:ANDROID_HOME" -ForegroundColor Green

# Check Java
Write-Host "Java:" -ForegroundColor Green
java -version 2>&1 | Select-Object -First 1

# Verify adb (may not exist until SDK is downloaded)
if (Test-Path "$ANDROID_HOME\platform-tools\adb.exe") {
    Write-Host "adb:" -ForegroundColor Green
    adb --version 2>&1
} else {
    Write-Host "adb: not yet installed (download SDK platforms first)" -ForegroundColor Yellow
}

# Create local.properties if needed
$localProps = "$PSScriptRoot\local.properties"
if (-not (Test-Path $localProps)) {
    "sdk.dir=D\:\\AndroidSDK\\Android\\sdk" | Out-File -FilePath $localProps -Encoding ascii
    Write-Host "Created local.properties" -ForegroundColor Green
}

# Check gradle-wrapper.jar
$wrapperJar = "$PSScriptRoot\gradle\wrapper\gradle-wrapper.jar"
if (-not (Test-Path $wrapperJar)) {
    Write-Host "gradle-wrapper.jar: NOT found." -ForegroundColor Yellow
    Write-Host "  Open this project in Android Studio to auto-generate it." -ForegroundColor Yellow
} else {
    $size = (Get-Item $wrapperJar).Length
    Write-Host "gradle-wrapper.jar: OK ($size bytes)" -ForegroundColor Green
    Write-Host ""
    Write-Host "To build, run: .\gradlew.bat assembleDebug" -ForegroundColor Cyan
}
