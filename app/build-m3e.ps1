# 极速编译 · M3E（material3 1.5.0 + Compose 1.12 + Kotlin 2.3）手工链构建脚本
$ErrorActionPreference = "Stop"
$proj = $PSScriptRoot
$t = "D:\android-toolchain\m3e"
$tools = "D:\android-toolchain"

$libDir = "$t\lib"
$resRoot = "$t\res"
$androidJar = "$t\platform36\android-36\android.jar"
$k = "$t\kotlin"
$cc = "$k\kotlin-compose-compiler-plugin-embeddable-2.3.0.jar"
$shizuku = @("$tools\api.jar", "$tools\provider.jar", "$tools\aidl.jar", "$tools\shared.jar")

foreach ($need in @($androidJar, "$tools\aapt2.exe", "$tools\r8-new.jar", $cc, "$k\kotlin-compiler-embeddable-2.3.0.jar")) {
    if (-not (Test-Path $need)) { throw "缺少：$need" }
}

$stamp = Get-Date -Format "yyyyMMdd_HHmmss"
$b = "$proj\build\m3e_$stamp"
New-Item -ItemType Directory -Force $b | Out-Null
Write-Host "构建目录 $b"

# ---------- 1. 资源 ----------
$resZips = @()
$i = 0
foreach ($d in (Get-ChildItem $resRoot -Directory -ErrorAction SilentlyContinue)) {
    $i++
    $out = "$b\res_$i.zip"
    $src = "$($d.FullName)\res"
    if (-not (Test-Path $src)) { continue }
    & "$tools\aapt2.exe" compile --dir $src -o $out 2>&1 | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "aapt2 compile 失败：$($d.Name)" }
    if ((Get-Item $out).Length -lt 100) { throw "资源编译为空：$($d.Name)" }
    $resZips += $out
}
Write-Host "资源包：$($resZips.Count) 个"

# ---------- 2. link ----------
$pkgs = (Get-Content -LiteralPath "$resRoot\packages.txt") -join ':'
$linkArgs = @("link", "-o", "$b\unsigned.apk", "-I", $androidJar,
    "--manifest", "$proj\AndroidManifest.xml",
    "--min-sdk-version", "26", "--target-sdk-version", "29",
    "--version-code", "3", "--version-name", "1.3",
    "--auto-add-overlay", "--java", "$b\gen", "--extra-packages", $pkgs)
foreach ($z in $resZips) { $linkArgs += @("-R", $z) }
& "$tools\aapt2.exe" @linkArgs
if ($LASTEXITCODE -ne 0) { throw "aapt2 link 失败" }

# ---------- 3. Java ----------
$javaSrc = @("$proj\src\com\watch\speedcompile\LogShizukuProvider.java") +
           (Get-ChildItem "$b\gen" -Recurse -Filter R.java).FullName
$cpJava = (@($androidJar) + $shizuku) -join ';'
& javac --release 11 -encoding UTF-8 -nowarn -cp $cpJava -d "$b\classes" @javaSrc
if ($LASTEXITCODE -ne 0) { throw "javac 失败" }

# ---------- 4. Kotlin + Compose 编译插件 ----------
$libs = (Get-ChildItem $libDir -Filter *.jar).FullName
$ktSrc = @("$proj\src\com\watch\speedcompile\MainActivity.kt", "$proj\src\com\watch\speedcompile\Ui.kt")
$ktCp = ((@($androidJar, "$k\kotlin-stdlib-2.3.0.jar", "$b\classes") + $libs + $shizuku) -join ';')
& "D:\java23\bin\java.exe" -cp "$k\*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler `
    -no-stdlib -no-reflect -jvm-target 17 -Xjvm-default=all `
    -classpath $ktCp -d "$b\kclasses" `
    "-Xplugin=$cc" `
    @ktSrc
if ($LASTEXITCODE -ne 0) { throw "kotlinc 失败" }

# ---------- 5. R8 ----------
$javaExe = "D:\java23\bin\java.exe"
$jarExe = "D:\java23\bin\jar.exe"
& $jarExe --create --file "$b\app.jar" -C "$b\classes" . -C "$b\kclasses" .
New-Item -ItemType Directory -Force "$b\r8out" | Out-Null
$rules = @("$proj\r8-keep.pro")
if (Test-Path "$libDir\consumer-rules.pro") { $rules += "$libDir\consumer-rules.pro" }
$r8Args = @("-cp", "$tools\r8-new.jar", "com.android.tools.r8.R8", "--release", "--min-api", "26",
    "--lib", $androidJar, "--output", "$b\r8out")
foreach ($r in $rules) { $r8Args += @("--pg-conf", $r) }
$r8Args += @("--pg-map-output", "$b\mapping.txt", "$b\app.jar")
$r8Args += $libs
$r8Args += $shizuku
$r8Args += @("$k\kotlin-stdlib-2.3.0.jar", "$k\annotations-13.0.jar")
& $javaExe @r8Args
if ($LASTEXITCODE -ne 0) { throw "R8 失败" }

$r8Dex = Get-ChildItem "$b\r8out" -Filter *.dex
if ($r8Dex.Count -eq 0) { throw "R8 未产出 dex" }
Write-Host "R8 产出 dex：$($r8Dex.Count) 个，合计 $([math]::Round((($r8Dex | Measure-Object Length -Sum).Sum)/1MB,2)) MB"

# ---------- 6. 注入 dex + META-INF/services ----------
Add-Type -AssemblyName System.IO.Compression.FileSystem | Out-Null
$z = [IO.Compression.ZipFile]::Open("$b\unsigned.apk", 'Update')
foreach ($dex in ($r8Dex | Sort-Object Name)) {
    [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($z, $dex.FullName, $dex.Name) | Out-Null
}
$svcCount = 0
foreach ($j in (@($libs) + $shizuku + @("$k\kotlin-stdlib-2.3.0.jar"))) {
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
& $javaExe -jar "$tools\signer.jar" -a "$b\unsigned.apk" --allowResign -o "$b\dist" | Out-Null
$signed = Get-ChildItem "$b\dist" -Filter *.apk | Select-Object -First 1
$target = "$proj\SpeedCompile-m3e.apk"
Copy-Item $signed.FullName $target -Force
Write-Host "完成：$target  $([math]::Round((Get-Item $target).Length/1MB,2)) MB"
& "$tools\aapt2.exe" dump badging $target | Select-String "package:"