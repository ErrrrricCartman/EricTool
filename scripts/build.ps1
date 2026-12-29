# 跑单测并编译正式 APK，产物复制到 dist\EricTool.apk
# 额外参数会原样传给 Gradle，例如：scripts\build.ps1 :testads:assembleDebug
param([Parameter(ValueFromRemainingArguments)][string[]]$Tasks)

$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent

if (-not $env:JAVA_HOME) {
    $jdk = Join-Path $env:USERPROFILE '.jdks\temurin-17'
    if (Test-Path "$jdk\bin\java.exe") {
        $env:JAVA_HOME = $jdk
    } elseif (-not (Get-Command java.exe -ErrorAction SilentlyContinue)) {
        throw '请安装 JDK 17 并配置 JAVA_HOME 或 PATH。'
    }
}

# 避免 Windows 的 TEMP 短路径导致 JDK 无法创建本地套接字
$tmp = Join-Path $root '.gradle\tmp'
New-Item -ItemType Directory -Force $tmp | Out-Null
$env:TEMP = $tmp
$env:TMP = $tmp

if (-not $Tasks) { $Tasks = ':app:testDebugUnitTest', ':app:assembleRelease' }
Push-Location $root
try {
    & "$root\gradlew.bat" @Tasks --console=plain
    if ($LASTEXITCODE -ne 0) { throw "Gradle 构建失败，退出码 $LASTEXITCODE" }
    $apk = "$root\.build\app\outputs\apk\release\app-release.apk"
    if ($Tasks -contains ':app:assembleRelease') {
        New-Item -ItemType Directory -Force "$root\dist" | Out-Null
        Copy-Item $apk "$root\dist\EricTool.apk" -Force
        Write-Output "APK: $root\dist\EricTool.apk ($([math]::Round((Get-Item $apk).Length / 1KB)) KB)"
    }
} finally {
    Pop-Location
}
