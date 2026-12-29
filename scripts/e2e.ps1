# 端到端测试：在已连接的设备或模拟器上装好两个 APK，逐个打开假广告场景并核对结果
# 用法：scripts\e2e.ps1 -Serial emulator-5560
param(
    [Parameter(Mandatory)][string]$Serial,
    [string[]]$Only
)

$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
$service = 'com.eric.tool/com.eric.tool.skip.SkipService'

function Invoke-Adb { & $adb -s $Serial @args }

# 场景 -> 预期结果。TIMEOUT 表示不应该有任何点击
$cases = [ordered]@{
    clickable        = 'SKIPPED'
    small_parent     = 'SKIPPED'
    touch_only       = 'SKIPPED'
    ignores_action   = 'SKIPPED'
    icon_only        = 'SKIPPED'
    delayed          = 'SKIPPED'
    webview          = 'SKIPPED'
    twice            = 'SKIPPED'
    canvas           = 'TIMEOUT'
    decoy_text       = 'TIMEOUT'
    decoy_onboarding = 'TIMEOUT'
}

Invoke-Adb install -r "$root\dist\EricTool.apk" | Out-Null
Invoke-Adb install -r "$root\testads\build\outputs\apk\debug\testads-debug.apk" | Out-Null
Invoke-Adb shell settings put secure enabled_accessibility_services $service
Invoke-Adb shell settings put secure accessibility_enabled 1
Start-Sleep 3

# 用 powershell -File 调用时，逗号列表会被当成一个字符串传进来
$Only = @($Only | ForEach-Object { $_ -split ',' } | Where-Object { $_ })
$failed = 0
$ran = 0
function Test-Case([string]$name, [string]$expected, [string]$activity, [bool]$fromHome) {
    $script:ran++
    if ($fromHome) {
        Invoke-Adb shell am force-stop com.adkiller.testads
        Invoke-Adb shell input keyevent HOME
        Start-Sleep 2
    }
    Invoke-Adb logcat -c
    Invoke-Adb shell am start -n "com.adkiller.testads/.$activity" --es case $name | Out-Null
    $result = ''
    for ($i = 0; $i -lt 44 -and -not $result; $i++) {
        Start-Sleep -Milliseconds 500
        $result = (Invoke-Adb logcat -d -s TESTADS:I) | Where-Object { $_ -match "TESTADS\s*: $name (SKIPPED|AD_OPENED|WRONG|TIMEOUT|UNKNOWN_CASE)" } | Select-Object -First 1
    }
    Start-Sleep -Milliseconds 800
    $clicks = @((Invoke-Adb logcat -d -s EricTool:I) | Where-Object { $_ -match 'click com' } | ForEach-Object { $_ -replace '.*click com\.adkiller\.testads ', '' })
    $actual = if ($result -match "$name (\w+) (\d+ms)") { $Matches[1]; $time = $Matches[2] } else { 'NO_RESULT'; $time = '-' }
    $ok = $actual -eq $expected -and ($expected -ne 'TIMEOUT' -or $clicks.Count -eq 0)
    if (-not $ok) { $script:failed++ }
    '{0} {1,-18} {2,-10} {3,-8} {4}' -f $(if ($ok) { 'PASS' } else { 'FAIL' }), "$activity/$name".Replace('AdActivity/', ''), $actual, $time, ($clicks -join ' ; ')
}

foreach ($name in $cases.Keys) {
    if ($Only -and $name -notin $Only) { continue }
    Test-Case $name $cases[$name] 'AdActivity' $true
}
# App 已在前台且超过检测时长后，再单独拉起广告页
if (-not $Only -or 'hot' -in $Only) {
    Start-Sleep 11
    Test-Case 'clickable' 'SKIPPED' 'HotSplashActivity' $false
}
# 小程序：同样是 App 已在前台、检测时长已过，再打开类名带 appbrand 的页面
$miniCases = @(
    @('mini', 'SKIPPED'), @('mini_decoy', 'TIMEOUT'), @('mini_then_ride', 'SKIPPED'),
    @('ride', 'SKIPPED'), @('ride_late', 'SKIPPED'), @('ride_decoy', 'TIMEOUT')
)
foreach ($case in $miniCases) {
    if ($Only -and $case[0] -notin $Only) { continue }
    Invoke-Adb shell am start -n com.adkiller.testads/.AdActivity --es case canvas | Out-Null
    Start-Sleep 11
    Test-Case $case[0] $case[1] 'appbrand.AppBrandUI' $false
}

# 普通界面里的"继续骑行"不能点；离开小程序回到宿主的界面后也不能点
foreach ($from in @('AdActivity', 'appbrand.AppBrandUI')) {
    if ($Only -and 'ride_outside' -notin $Only) { continue }
    Invoke-Adb shell am start -n "com.adkiller.testads/.$from" --es case canvas | Out-Null
    Start-Sleep 3
    Test-Case 'ride' 'TIMEOUT' 'AdActivity' $false
}

if ($ran -eq 0) { "没有匹配到任何用例：$Only"; exit 1 }
if ($failed) { "失败 $failed / $ran 个"; exit 1 } else { "$ran 个全部通过" }
