# 极速编译 SpeedCompile 一键构建脚本（无需 Android Studio / Gradle）
# 依赖：JDK 11+（javac/java 在 PATH）、网络（首次下载工具链）
# 用法：pwsh -File build.ps1
$ErrorActionPreference = "Stop"
$proj = $PSScriptRoot
$t = $env:ANDROID_TOOLCHAIN
if (-not $t) { $t = "D:\android-toolchain" }
if (-not (Test-Path "$t\aapt2.exe")) { throw "找不到构建工具链：$t（确认 D:\android-toolchain 存在，或设置环境变量 ANDROID_TOOLCHAIN）" }
New-Item -ItemType Directory -Force -Path $t | Out-Null
$ProgressPreference = 'SilentlyContinue'
Add-Type -AssemblyName System.IO.Compression.FileSystem

function Fetch($url, $dest) {
    if (-not (Test-Path $dest)) {
        Write-Host "下载 $url"
        Invoke-WebRequest -Uri $url -OutFile $dest -TimeoutSec 240
    }
}

# 1. 工具链
Fetch "https://dl.google.com/android/repository/build-tools_r34-windows.zip" "$t\bt.zip"
Fetch "https://dl.google.com/android/repository/platform-30_r03.zip" "$t\platform.zip"
Fetch "https://dl.google.com/android/maven2/com/android/tools/r8/8.5.35/r8-8.5.35.jar" "$t\r8-new.jar"
Fetch "https://github.com/patrickfav/uber-apk-signer/releases/download/v1.3.0/uber-apk-signer-1.3.0.jar" "$t\signer.jar"
foreach ($n in @("api","provider","aidl","shared")) {
    Fetch "https://repo1.maven.org/maven2/dev/rikka/shizuku/$n/13.1.5/$n-13.1.5.aar" "$t\$n.aar"
}
if (-not (Test-Path "$t\aapt2.exe")) {
    $z=[System.IO.Compression.ZipFile]::OpenRead("$t\bt.zip")
    $z.Entries | Where-Object { $_.FullName -match 'aapt2\.exe$' } | ForEach-Object {
        [System.IO.Compression.ZipFileExtensions]::ExtractToFile($_, "$t\aapt2.exe", $true) }
    $z.Dispose()
}
if (-not (Test-Path "$t\android.jar")) {
    $z=[System.IO.Compression.ZipFile]::OpenRead("$t\platform.zip")
    $z.Entries | Where-Object { $_.FullName -match 'android\.jar$' } | ForEach-Object {
        [System.IO.Compression.ZipFileExtensions]::ExtractToFile($_, "$t\android.jar", $true) }
    $z.Dispose()
}
foreach ($n in @("api","provider","aidl","shared")) {
    if (-not (Test-Path "$t\$n.jar")) {
        $z=[System.IO.Compression.ZipFile]::OpenRead("$t\$n.aar")
        $z.Entries | Where-Object { $_.FullName -eq 'classes.jar' } | ForEach-Object {
            [System.IO.Compression.ZipFileExtensions]::ExtractToFile($_, "$t\$n.jar", $true) }
        $z.Dispose()
    }
}

# 2. 编译 Java（注意：必须用 D8 8.5+，8.2 处理 JDK21+ 产物会 NPE）
Set-Location $proj
if (Test-Path classes) { Remove-Item classes -Recurse -Force }
$srcs = (Get-ChildItem src -Recurse -Filter *.java).FullName
javac --release 11 -encoding UTF-8 -cp "$t\android.jar;$t\api.jar;$t\provider.jar;$t\aidl.jar;$t\shared.jar" -d classes $srcs
if ($LASTEXITCODE -ne 0) { throw "javac 失败" }

# 3. Dex
if (Test-Path dexout) { Remove-Item dexout -Recurse -Force }
New-Item -ItemType Directory dexout | Out-Null
$cls = (Get-ChildItem classes -Recurse -Filter *.class).FullName
java -cp "$t\r8-new.jar" com.android.tools.r8.D8 --release --min-api 26 --lib "$t\android.jar" --output dexout $cls "$t\api.jar" "$t\provider.jar" "$t\aidl.jar" "$t\shared.jar"
if ($LASTEXITCODE -ne 0) { throw "D8 失败" }

# 4. 打包
if (Test-Path unsigned.apk) { Remove-Item unsigned.apk -Force }
& "$t\aapt2.exe" link -o unsigned.apk -I "$t\android.jar" --manifest AndroidManifest.xml --min-sdk-version 26 --target-sdk-version 29 --version-code 1 --version-name 1.1
if ($LASTEXITCODE -ne 0) { throw "aapt2 失败" }
$z=[System.IO.Compression.ZipFile]::Open("$proj\unsigned.apk",'Update')
[System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($z,"$proj\dexout\classes.dex","classes.dex") | Out-Null
$z.Dispose()

# 5. 对齐 + 签名（debug key，自用足够；上架需换正式 key）
if (Test-Path dist) { Remove-Item dist -Recurse -Force }
java -jar "$t\signer.jar" -a unsigned.apk --allowResign -o dist
Copy-Item "$proj\dist\unsigned-aligned-debugSigned.apk" "$proj\SpeedCompile-v1.1.apk" -Force
Write-Host "完成：$proj\SpeedCompile-v1.1.apk"