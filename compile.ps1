# 电脑端批量编译脚本：读取手表"极速编译"导出的包名列表，逐个执行 pm compile -m speed
# 用法：
#   pwsh -File compile.ps1                 # 读取手表上导出的 selected.txt
#   pwsh -File compile.ps1 com.foo com.bar # 直接指定包名
#   pwsh -File compile.ps1 -List           # 只列出第三方应用，不编译
param(
    [switch]$List,
    [Parameter(ValueFromRemainingArguments = $true)][string[]]$Packages
)

$ErrorActionPreference = "Continue"
$adb = "D:\Download\platform-tools-latest-windows (1)\platform-tools\adb.exe"
if (-not (Test-Path $adb)) {
    $adb = (Get-Command adb -ErrorAction SilentlyContinue).Source
}
if (-not $adb) { throw "找不到 adb.exe，请修改脚本开头的 `$adb 路径" }

# 选设备：优先无线，其次 USB
$devices = (& $adb devices) | Select-String "device$" | ForEach-Object { ($_ -split "\s+")[0] }
if (-not $devices) { throw "没有在线的 adb 设备，请先连接手表（adb connect <ip>:5555）" }
$serial = ($devices | Where-Object { $_ -match ":" } | Select-Object -First 1)
if (-not $serial) { $serial = $devices[0] }
Write-Host "设备：$serial" -ForegroundColor Cyan

function Run-Adb([string[]]$args_) {
    & $adb -s $serial @args_
}

if ($List) {
    & $adb -s $serial shell "pm list packages -3" | ForEach-Object { $_ -replace "^package:", "" } | Sort-Object
    exit 0
}

if (-not $Packages -or $Packages.Count -eq 0) {
    $path = "/sdcard/Android/data/com.watch.speedcompile/files/selected.txt"
    $raw = Run-Adb @("shell", "cat $path")
    if ($LASTEXITCODE -ne 0 -or -not $raw) {
        Write-Host "手表上没有找到 $path" -ForegroundColor Yellow
        Write-Host "请先在手表上打开「极速编译」勾选应用并点「执行编译」，或直接用：pwsh -File compile.ps1 com.xxx.aaa" -ForegroundColor Yellow
        exit 1
    }
    $Packages = ($raw | Where-Object { $_ -and $_.Trim() -ne "" }) | ForEach-Object { $_.Trim() }
}

Write-Host "共 $($Packages.Count) 个包，开始 speed 编译（可能需要几分钟）" -ForegroundColor Cyan
$ok = 0; $fail = 0
foreach ($pkg in $Packages) {
    Write-Host -NoNewline "▶ $pkg ... "
    $out = & $adb -s $serial shell "pm compile -m speed $pkg" 2>&1
    if ($LASTEXITCODE -eq 0 -and "$out" -match "Success") {
        Write-Host "OK" -ForegroundColor Green
        $ok++
    } else {
        Write-Host "失败：$out" -ForegroundColor Red
        $fail++
    }
}

Write-Host "`n完成：成功 $ok，失败 $fail" -ForegroundColor Cyan
Write-Host "查看编译状态：$adb -s $serial shell `"dumpsys package dexopt | grep -A2 $($Packages[0])`""
Write-Host "回退到默认：pm compile -m verify $($Packages[0])"