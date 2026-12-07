# Sticky Kee 原生客户端构建脚本
# 用法：pwsh app-android/scripts/build-android.ps1 [-SkipClean]
param(
    [switch]$SkipClean
)

$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $PSScriptRoot          # app-android/
$gradlew = Join-Path $root 'gradlew.bat'
$versionFile = Join-Path $root 'version.json'

if (-not (Test-Path $versionFile)) { throw "缺少 version.json：$versionFile" }
$version = Get-Content $versionFile -Raw | ConvertFrom-Json
if (-not $version.versionCode -or -not $version.versionName) {
    throw "version.json 必须包含 versionCode 与 versionName"
}
Write-Host "== Sticky Kee Native v$($version.versionName) ($($version.versionCode)) ==" -ForegroundColor Cyan

if (-not (Test-Path $gradlew)) {
    throw "缺少 Gradle Wrapper（gradlew.bat）。请在打包机执行 `gradle wrapper --gradle-version 8.11.1` 生成后提交。"
}

$keystoreProps = Join-Path $root 'keystore/keystore.properties'
if (Test-Path $keystoreProps) {
    Write-Host "签名：使用 app-android/keystore/keystore.properties" -ForegroundColor Green
} else {
    Write-Warning "未找到 keystore/keystore.properties：本次将产出未签名 release 包（无法直接安装分发）。"
    Write-Warning "首次发版先执行：keytool -genkeypair -v -keystore keystore/stickykee-native.jks -alias stickykee -keyalg RSA -keysize 2048 -validity 10000"
    Write-Warning "然后创建 keystore/keystore.properties（storeFile/storePassword/keyAlias/keyPassword）。"
}

if (-not $SkipClean) {
    Write-Host "-- 清理 --" -ForegroundColor Cyan
    & $gradlew -p $root clean
    if ($LASTEXITCODE -ne 0) { throw "clean 失败" }
}

Write-Host "-- assembleRelease --" -ForegroundColor Cyan
& $gradlew -p $root assembleRelease
if ($LASTEXITCODE -ne 0) { throw "assembleRelease 失败" }

$outDir = Join-Path $root 'app/build/outputs/apk/release'
$signed = Join-Path $outDir 'app-release.apk'
$unsigned = Join-Path $outDir 'app-release-unsigned.apk'
$src = if (Test-Path $signed) { $signed } else { $unsigned }
if (-not (Test-Path $src)) { throw "未找到 release 产物：$outDir" }

$distDir = Join-Path $root 'release'
New-Item -ItemType Directory -Force -Path $distDir | Out-Null
$named = Join-Path $distDir "stickykee-native-$($version.versionName).apk"
Copy-Item $src $named -Force
Copy-Item $src (Join-Path $distDir 'stickykee-native.apk') -Force

Write-Host "完成：$named" -ForegroundColor Green
Write-Host "注意：applicationId = cn.stickykee.nativeapp，与旧 APK（cn.stickykee.app）并存安装，互不覆盖。" -ForegroundColor Green
