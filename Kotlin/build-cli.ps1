param(
    [ValidateSet("debug", "release")]
    [string]$BuildType = "release"
)

$ErrorActionPreference = "Stop"

Write-Host "=== GGSound Android CLI Builder ===" -ForegroundColor Cyan

# 1. Check Java 17+
try {
    $javaVer = java -version 2>&1 | Select-Object -First 1
    Write-Host "[OK] Java detected: $javaVer" -ForegroundColor Green
} catch {
    Write-Host "[ERROR] JDK 17 not found! Install via: winget install EclipseAdoptium.Temurin.17.JDK" -ForegroundColor Red
    exit 1
}

# 2. Check ANDROID_HOME
if (-not $env:ANDROID_HOME) {
    $defaultSdk = "$env:LOCALAPPDATA\Android\Sdk"
    if (Test-Path $defaultSdk) {
        $env:ANDROID_HOME = $defaultSdk
    } else {
        Write-Host "[ERROR] ANDROID_HOME is not set and Android SDK was not found at $defaultSdk" -ForegroundColor Red
        Write-Host "Download Android Command-Line Tools (no Android Studio needed) and run:" -ForegroundColor Yellow
        Write-Host '  sdkmanager "platform-tools" "platforms;android-34" "build-tools;34.0.0"' -ForegroundColor Yellow
        exit 1
    }
}
Write-Host "[OK] ANDROID_HOME = $env:ANDROID_HOME" -ForegroundColor Green

# 3. Find or auto-download Gradle 8.7 locally inside .tools/
$gradleCmd = $null
if (Get-Command gradle -ErrorAction SilentlyContinue) {
    $gradleCmd = "gradle"
} else {
    $localGradle = Join-Path $PSScriptRoot ".tools\gradle-8.7\bin\gradle.bat"
    if (-not (Test-Path $localGradle)) {
        Write-Host "[INFO] Gradle not found globally. Downloading Gradle 8.7 locally..." -ForegroundColor Yellow
        $toolsDir = Join-Path $PSScriptRoot ".tools"
        New-Item -ItemType Directory -Force -Path $toolsDir | Out-Null
        $zipPath = Join-Path $toolsDir "gradle-8.7-bin.zip"
        Invoke-WebRequest -Uri "https://services.gradle.org/distributions/gradle-8.7-bin.zip" -OutFile $zipPath
        Expand-Archive -Path $zipPath -DestinationPath $toolsDir -Force
        Remove-Item $zipPath -Force
    }
    $gradleCmd = $localGradle
}

$task = if ($BuildType -eq "release") { "assembleRelease" } else { "assembleDebug" }
Write-Host "[BUILD] Running $gradleCmd $task ..." -ForegroundColor Cyan
& $gradleCmd $task

$apkPath = if ($BuildType -eq "release") {
    "app\build\outputs\apk\release\app-release.apk"
} else {
    "app\build\outputs\apk\debug\app-debug.apk"
}

if (Test-Path $apkPath) {
    Write-Host "`n[SUCCESS] APK Ready: $apkPath" -ForegroundColor Green
} else {
    Write-Host "[ERROR] Build finished but APK not found at $apkPath" -ForegroundColor Red
    exit 1
}
