$ErrorActionPreference = "Stop"

$Root = Split-Path -Parent $MyInvocation.MyCommand.Path
$Build = Join-Path $Root "build"
$Gen = Join-Path $Build "gen"
$Classes = Join-Path $Build "classes"
$ResFlat = Join-Path $Build "res_flat"

$Sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } elseif ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } else { Join-Path $env:LOCALAPPDATA "Android\Sdk" }
if (-not (Test-Path $Sdk)) { throw "Android SDK not found. Set ANDROID_HOME or install Android SDK." }

$BuildToolsDir = Get-ChildItem -Directory (Join-Path $Sdk "build-tools") | Sort-Object Name -Descending | Select-Object -First 1
if (-not $BuildToolsDir) { throw "No Android build-tools found under $Sdk\build-tools" }
$BuildTools = $BuildToolsDir.FullName

$PlatformDir = Get-ChildItem -Directory (Join-Path $Sdk "platforms") -Filter "android-*" | Sort-Object Name -Descending | Select-Object -First 1
if (-not $PlatformDir) { throw "No Android platform found under $Sdk\platforms" }
$AndroidJar = Join-Path $PlatformDir.FullName "android.jar"

$JavacCmd = Get-Command javac -ErrorAction SilentlyContinue
if ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME "bin\javac.exe"))) {
    $JdkBin = Join-Path $env:JAVA_HOME "bin"
} elseif ($JavacCmd) {
    $JdkBin = Split-Path -Parent $JavacCmd.Source
} else {
    $JdkDir = Get-ChildItem -Directory "C:\Program Files\Java" -Filter "jdk-*" -ErrorAction SilentlyContinue | Sort-Object Name -Descending | Select-Object -First 1
    if (-not $JdkDir) { throw "JDK (javac) not found. Set JAVA_HOME or install JDK 11+." }
    $JdkBin = Join-Path $JdkDir.FullName "bin"
}

$Aapt2 = Join-Path $BuildTools "aapt2.exe"
$D8 = Join-Path $BuildTools "d8.bat"
$Zipalign = Join-Path $BuildTools "zipalign.exe"
$Apksigner = Join-Path $BuildTools "apksigner.bat"
$Javac = Join-Path $JdkBin "javac.exe"
$Jar = Join-Path $JdkBin "jar.exe"
$Keytool = Join-Path $JdkBin "keytool.exe"

if (Test-Path $Build) { Remove-Item -Recurse -Force $Build }
New-Item -ItemType Directory -Force -Path $Gen, $Classes, $ResFlat | Out-Null

Write-Host "[1/6] Compiling resources..."
& $Aapt2 compile --dir (Join-Path $Root "res") -o (Join-Path $ResFlat "res.zip")
if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed" }

Write-Host "[2/6] Linking resources..."
$UnsignedApk = Join-Path $Build "unsigned.apk"
& $Aapt2 link `
    -o $UnsignedApk `
    -I $AndroidJar `
    --manifest (Join-Path $Root "AndroidManifest.xml") `
    --java $Gen `
    --min-sdk-version 26 `
    --target-sdk-version 35 `
    (Join-Path $ResFlat "res.zip")
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }

Write-Host "[3/6] Compiling Java sources..."
$JavaFiles = @(Get-ChildItem -Recurse -Filter "*.java" (Join-Path $Root "src"), $Gen | Select-Object -ExpandProperty FullName)
& $Javac --release 11 -cp $AndroidJar -d $Classes $JavaFiles
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

Write-Host "[4/6] Dexing with d8..."
$ClassFiles = @(Get-ChildItem -Recurse -Filter "*.class" $Classes | Select-Object -ExpandProperty FullName)
& $D8 --min-api 26 --lib $AndroidJar --output $Build $ClassFiles
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }

Write-Host "[5/6] Packaging & zipaligning..."
Push-Location $Build
try {
    & $Jar uf $UnsignedApk "classes.dex"
    if ($LASTEXITCODE -ne 0) { throw "jar uf failed" }
} finally {
    Pop-Location
}

$AlignedApk = Join-Path $Build "aligned.apk"
& $Zipalign -f -p 4 $UnsignedApk $AlignedApk
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

Write-Host "[6/6] Signing APK..."
$Keystore = Join-Path $Root "debug.keystore"
if (-not (Test-Path $Keystore)) {
    & $Keytool -genkeypair -v -keystore $Keystore -storepass android -keypass android `
        -alias n3joystick -keyalg RSA -keysize 2048 -validity 10000 `
        -dname "CN=N3Joystick,O=Local,C=US" | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "keytool failed" }
}

$OutApk = Join-Path $Root "N3Joystick.apk"
& $Apksigner sign --ks $Keystore --ks-pass pass:android --key-pass pass:android --ks-key-alias n3joystick --out $OutApk $AlignedApk
if ($LASTEXITCODE -ne 0) { throw "apksigner failed" }

& $Apksigner verify $OutApk
if ($LASTEXITCODE -ne 0) { throw "apksigner verify failed" }

Write-Host "SUCCESS: $OutApk"
