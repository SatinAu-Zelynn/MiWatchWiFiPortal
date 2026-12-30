$ErrorActionPreference = 'Stop'

$SRC = $PSScriptRoot
$MOD = "$SRC\module"
$BUILD = "$SRC\build"
$REL = "$SRC\releases"

$JAVA_HOME = if ($env:JAVA_HOME) { $env:JAVA_HOME } else { "C:\Program Files\Android\Android Studio\jbr" }
if (-not (Test-Path (Join-Path $JAVA_HOME "bin\javac.exe"))) {
  $foundJavac = Get-Command javac.exe -ErrorAction SilentlyContinue
  if ($foundJavac) {
    $JAVA_HOME = Split-Path (Split-Path $foundJavac.Source -Parent) -Parent
  } else {
    throw "JDK not found. Set JAVA_HOME to your JDK directory."
  }
}
$env:JAVA_HOME = $JAVA_HOME
$env:PATH = "$JAVA_HOME\bin;$env:PATH"
$JAVAC = Join-Path $JAVA_HOME "bin\javac.exe"
$KEYTOOL = Join-Path $JAVA_HOME "bin\keytool.exe"

$ANDROID_SDK = if ($env:ANDROID_HOME) {
  $env:ANDROID_HOME
} elseif ($env:ANDROID_SDK_ROOT) {
  $env:ANDROID_SDK_ROOT
} elseif ($env:LOCALAPPDATA) {
  Join-Path $env:LOCALAPPDATA "Android\Sdk"
} else {
  throw "Android SDK not found. Set ANDROID_HOME or ANDROID_SDK_ROOT."
}
$BT_VER = if ($env:ANDROID_BUILD_TOOLS) { $env:ANDROID_BUILD_TOOLS } else { "36.0.0" }
$PLAT_VER = if ($env:ANDROID_PLATFORM) { $env:ANDROID_PLATFORM } else { "android-37.0" }
$BT = Join-Path $ANDROID_SDK "build-tools\$BT_VER"
$AJAR = Join-Path $ANDROID_SDK "platforms\$PLAT_VER\android.jar"
if (-not (Test-Path $BT)) { throw "Android build-tools not found: $BT (set ANDROID_BUILD_TOOLS)" }
if (-not (Test-Path $AJAR)) { throw "Android platform jar not found: $AJAR (set ANDROID_PLATFORM)" }

$propText = Get-Content "$MOD\module.prop" -Raw
$ver = if ($propText -match 'version=([^\r\n]+)') { $Matches[1].Trim() } else { '0.0.1' }

if (Test-Path $BUILD) { Remove-Item -Recurse -Force $BUILD }
New-Item -ItemType Directory -Force -Path "$BUILD\app_cls", "$BUILD\app_dex", "$MOD\apk", $REL | Out-Null

Write-Host "=== [1] Compile WearCaptivePortalLogin.apk ==="
$appSources = @(Get-ChildItem "$SRC\app\src" -Recurse -Filter *.java | ForEach-Object { $_.FullName })
& $JAVAC --release 11 -encoding UTF-8 -cp $AJAR -d "$BUILD\app_cls" $appSources
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

$appClasses = @(Get-ChildItem "$BUILD\app_cls" -Recurse -Filter *.class | ForEach-Object { $_.FullName })
& "$BT\d8.bat" --min-api 33 --lib $AJAR --output "$BUILD\app_dex" $appClasses
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }

& "$BT\aapt2.exe" link `
  -I $AJAR `
  --manifest "$SRC\app\AndroidManifest.xml" `
  --min-sdk-version 33 `
  --target-sdk-version 35 `
  -o "$BUILD\unaligned.apk"
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }

Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::Open("$BUILD\unaligned.apk", [System.IO.Compression.ZipArchiveMode]::Update)
[System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, "$BUILD\app_dex\classes.dex", "classes.dex", [System.IO.Compression.CompressionLevel]::Optimal) | Out-Null
$zip.Dispose()

& "$BT\zipalign.exe" -f -p 4 "$BUILD\unaligned.apk" "$BUILD\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

$KS = "$SRC\debug_signing.jks"
$KS_PASS = if ($env:KEYSTORE_PASSWORD) { $env:KEYSTORE_PASSWORD } else { "android" }
$KEY_PASS = if ($env:KEY_PASSWORD) { $env:KEY_PASSWORD } else { $KS_PASS }
$KEY_ALIAS = if ($env:KEY_ALIAS) { $env:KEY_ALIAS } else { "lingxi_portal" }
if (-not (Test-Path $KS)) {
  & $KEYTOOL -genkeypair -v `
    -keystore $KS `
    -storepass $KS_PASS -keypass $KEY_PASS `
    -alias $KEY_ALIAS `
    -keyalg RSA -keysize 2048 -validity 10000 `
    -dname "CN=MiWatchWiFiPortal,O=Local,C=CN" | Out-Null
  if ($LASTEXITCODE -ne 0) { throw "keytool failed" }
}

& "$BT\apksigner.bat" sign `
  --ks $KS --ks-pass "pass:$KS_PASS" --key-pass "pass:$KEY_PASS" --ks-key-alias $KEY_ALIAS `
  --out "$MOD\apk\WearCaptivePortalLogin.apk" `
  "$BUILD\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw "apksigner failed" }
if (Test-Path "$MOD\apk\WearCaptivePortalLogin.apk.idsig") { Remove-Item -Force "$MOD\apk\WearCaptivePortalLogin.apk.idsig" }

& "$BT\apksigner.bat" verify --print-certs "$MOD\apk\WearCaptivePortalLogin.apk"
& "$BT\aapt2.exe" dump badging "$MOD\apk\WearCaptivePortalLogin.apk"

Write-Host "=== [2] Normalize LF line endings ==="
Get-ChildItem $MOD -Recurse -File | Where-Object { $_.Extension -in @('.sh', '.prop') } | ForEach-Object {
  $bytes = [System.IO.File]::ReadAllBytes($_.FullName)
  $text = [System.Text.Encoding]::UTF8.GetString($bytes)
  $lf = $text -replace "`r`n", "`n" -replace "`r", "`n"
  [System.IO.File]::WriteAllText($_.FullName, $lf, (New-Object System.Text.UTF8Encoding($false)))
}

Write-Host "=== [3] Package release zip ==="
$OUT_ZIP = "$REL\MiWatchWiFiPortal-$ver.zip"
if (Test-Path $OUT_ZIP) { Remove-Item -Force $OUT_ZIP }
$mzip = [System.IO.Compression.ZipFile]::Open($OUT_ZIP, [System.IO.Compression.ZipArchiveMode]::Create)
$modPrefixLen = (Resolve-Path $MOD).Path.Length + 1
Get-ChildItem $MOD -Recurse -File | Sort-Object FullName | ForEach-Object {
  $rel = $_.FullName.Substring($modPrefixLen).Replace('\', '/')
  [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($mzip, $_.FullName, $rel, [System.IO.Compression.CompressionLevel]::Optimal) | Out-Null
  Write-Host "  added: $rel ($($_.Length) B)"
}
$mzip.Dispose()
Write-Host "Built:" $OUT_ZIP "size:" (Get-Item $OUT_ZIP).Length
