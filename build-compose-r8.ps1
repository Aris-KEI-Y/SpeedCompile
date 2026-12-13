# 极速编译（Compose 版）R8 收缩构建脚本
# 与 build-compose.ps1 完全相同的资源/Javac/Kotlin 步骤，只把 D8 换成 R8（开 shrinking）
# 产物：SpeedCompile-compose-r8.apk（不覆盖原 APK）
$ErrorActionPreference = "Stop"
$proj = $PSScriptRoot
$t = $env:ANDROID_TOOLCHAIN
if (-not $t) { $t = "D:\android-toolchain" }
$k = "$t\kotlin"
$libDir = "$t\compose\lib"
$resRoot = "$t\compose\res"
$cc = "$t\compose\compiler\compiler-1.5.14.jar"
$androidJar = "$t\android-34\android-34\android.jar"
if (-not (Test-Path $androidJar)) { $androidJar = "$t\android.jar" }
$shizuku = @("$t\api.jar", "$t\provider.jar", "$t\aidl.jar", "$t\shared.jar")

foreach ($need in @($androidJar, "$t\aapt2.exe", "$t\r8-new.jar", $cc, "$k\kotlin-stdlib.jar")) {
    if (-not (Test-Path $need)) { throw "缺少：$need" }
}

$stamp = Get-Date -Format "yyyyMMdd_HHmmss"
$b = "$proj\build\r8_$stamp"
New-Item -ItemType Directory -Force $b | Out-Null
Write-Host "构建目录 $b"

# ---------- 1. 编译库资源 ----------
$resZips = @()
$i = 0
foreach ($d in (Get-ChildItem $resRoot -Directory -ErrorAction SilentlyContinue)) {
    $i++
    $out = "$b\res_$i.zip"
    $src = "$($d.FullName)\res"
    if (-not (Test-Path $src)) { $src = $d.FullName }
    & "$t\aapt2.exe" compile --dir $src -o $out 2>&1 | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "aapt2 compile 失败：$($d.Name)" }
    if ((Get-Item $out).Length -lt 100) { throw "资源编译为空：$($d.Name)" }
    $resZips += $out
}
Write-Host "资源包：$($resZips.Count) 个"

# ---------- 2. 链接 APK + 生成 R.java ----------
$extra = "androidx.core:androidx.activity:androidx.lifecycle.runtime:androidx.lifecycle.viewmodel:" +
         "androidx.savedstate:androidx.startup:androidx.customview.poolingcontainer:" +
         "androidx.compose.ui:androidx.compose.foundation"
$linkArgs = @("link", "-o", "$b\unsigned.apk", "-I", $androidJar, "--manifest", "$proj\AndroidManifest.xml",
    "--min-sdk-version", "26", "--target-sdk-version", "29", "--version-code", "1", "--version-name", "1.1",
    "--auto-add-overlay", "--java", "$b\gen", "--extra-packages", $extra)
foreach ($z in $resZips) { $linkArgs += @("-R", $z) }
& "$t\aapt2.exe" @linkArgs
if ($LASTEXITCODE -ne 0) { throw "aapt2 link 失败" }

# ---------- 3. Java（R.java + Shizuku Provider） ----------
$javaSrc = @("$proj\src\com\watch\speedcompile\LogShizukuProvider.java") +
           (Get-ChildItem "$b\gen" -Recurse -Filter R.java).FullName
$cpJava = (@($androidJar) + $shizuku) -join ';'
& javac --release 11 -encoding UTF-8 -nowarn -cp $cpJava -d "$b\classes" @javaSrc
if ($LASTEXITCODE -ne 0) { throw "javac 失败" }

# ---------- 4. Kotlin + Compose ----------
$libs = (Get-ChildItem $libDir -Filter *.jar).FullName
$ktSrc = @("$proj\src\com\watch\speedcompile\MainActivity.kt", "$proj\src\com\watch\speedcompile\Ui.kt")
$ktCp = ((@($androidJar, "$k\kotlin-stdlib.jar", "$b\classes") + $libs + $shizuku) -join ';')
& java -cp "$k\*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler `
    -no-stdlib -no-reflect -jvm-target 1.8 -Xjvm-default=all `
    -classpath $ktCp -d "$b\kclasses" `
    "-Xplugin=$cc" "-P" "plugin:androidx.compose.compiler.plugins.kotlin:suppressKotlinVersionCompatibilityCheck=1.9.24" `
    @ktSrc
if ($LASTEXITCODE -ne 0) { throw "kotlinc 失败" }

# ---------- 5. R8（收缩 + 优化，第一轮不混淆） ----------
$javaExe = "D:\java23\bin\java.exe"
if (-not (Test-Path $javaExe)) { $javaExe = (Get-Command java).Source }
$jarExe = Join-Path (Split-Path $javaExe) "jar.exe"
if (-not (Test-Path $jarExe)) { $jarExe = "D:\java23\bin\jar.exe" }
& $jarExe --create --file "$b\app.jar" -C "$b\classes" . -C "$b\kclasses" .
New-Item -ItemType Directory -Force "$b\r8out" | Out-Null
$r8Args = @("-cp", "$t\r8-new.jar", "com.android.tools.r8.R8", "--release", "--min-api", "26",
    "--lib", $androidJar, "--output", "$b\r8out",
    "--pg-conf", "$proj\r8-keep.pro",
    "--pg-map-output", "$b\mapping.txt",
    "$b\app.jar") + $libs + $shizuku +
    @("$k\kotlin-stdlib.jar", "$k\annotations-13.0.jar")
& $javaExe @r8Args
if ($LASTEXITCODE -ne 0) { throw "R8 失败" }

$r8Dex = Get-ChildItem "$b\r8out" -Filter *.dex
if ($r8Dex.Count -eq 0) { throw "R8 未产出 dex" }
$beforeDex = (Get-ChildItem "$b\r8out" -Filter *.dex | Measure-Object Length -Sum).Sum
Write-Host "R8 产出 dex：$($r8Dex.Count) 个，合计 $([math]::Round($beforeDex/1MB,2)) MB"

# ---------- 6. 注入 dex + 服务描述文件 ----------
Add-Type -AssemblyName System.IO.Compression.FileSystem | Out-Null
$z = [IO.Compression.ZipFile]::Open("$b\unsigned.apk", 'Update')
foreach ($dex in ($r8Dex | Sort-Object Name)) {
    [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($z, $dex.FullName, $dex.Name) | Out-Null
}
# ServiceLoader 依赖 META-INF/services/* 描述文件（如协程的 Main dispatcher），
# 手工链不会自动合并 jar 资源，必须显式打进去，否则运行期报 Main dispatcher missing
$svcCount = 0
foreach ($j in (@($libs) + $shizuku + @("$k\kotlin-stdlib.jar"))) {
    $zj = [IO.Compression.ZipFile]::OpenRead($j)
    foreach ($en in ($zj.Entries | Where-Object { $_.FullName -like "META-INF/services/*" -and $_.Length -gt 0 })) {
        if ($z.GetEntry($en.FullName) -ne $null) { continue }
        $ms = New-Object IO.MemoryStream
        $src = $en.Open(); $src.CopyTo($ms); $src.Dispose()
        $ms.Position = 0
        $entry = $z.CreateEntry($en.FullName, [IO.Compression.CompressionLevel]::Optimal)
        $dst = $entry.Open(); $ms.CopyTo($dst); $dst.Dispose(); $ms.Dispose()
        $svcCount++
    }
    $zj.Dispose()
}
$z.Dispose()
Write-Host "服务描述文件：$svcCount 个"

# ---------- 7. 签名 ----------
& $javaExe -jar "$t\signer.jar" -a "$b\unsigned.apk" --allowResign -o "$b\dist" | Out-Null
$signed = Get-ChildItem "$b\dist" -Filter *.apk | Select-Object -First 1
$target = "$proj\SpeedCompile-compose-r8.apk"
Copy-Item $signed.FullName $target -Force
Write-Host "完成：$target  $([math]::Round((Get-Item $target).Length/1MB,2)) MB"
& "$t\aapt2.exe" dump badging $target | Select-String "package:"
