param([switch]$Install)
$ErrorActionPreference = "Stop"

$SRC = $PSScriptRoot
$VERSION_ROOT = $SRC
$OUT = Join-Path $VERSION_ROOT "build"
# GitHub Actions sets these three; on this PC they are empty.
$SDK = if ($env:NANOS_SDK) { $env:NANOS_SDK } else { "D:\GlassTV\sdk" }
$BT = Join-Path $SDK "build-tools\34.0.0"
$JDK = if ($env:NANOS_JDK) { $env:NANOS_JDK } else { "D:\GlassTV\tools\jdk-17.0.20.1+1" }
$ANDROID_JAR = Join-Path $SDK "platforms\android-34\android.jar"
$KEY = if ($env:NANOS_KEY) { $env:NANOS_KEY } else { "D:\GlassTV\tools\material-tv-debug.keystore" }
$ADB = Join-Path $SDK "platform-tools\adb.exe"

$env:JAVA_HOME = $JDK
$env:PATH = "$JDK\bin;$env:PATH"

foreach ($path in @("$BT\aapt2.exe", "$BT\d8.bat", "$BT\zipalign.exe",
                    "$BT\apksigner.bat", "$ANDROID_JAR", "$KEY")) {
    if (-not (Test-Path $path)) { throw "Tidak ditemukan: $path" }
}

if (Test-Path $OUT) { Remove-Item $OUT -Recurse -Force }
$GEN = Join-Path $OUT "gen"
$CLASSES = Join-Path $OUT "classes"
$DEX = Join-Path $OUT "dex"
New-Item -ItemType Directory -Force -Path $OUT,$GEN,$CLASSES,$DEX | Out-Null

Write-Host "[1/5] Compile resources..."
& "$BT\aapt2.exe" compile --dir "$SRC\res" -o "$OUT\resources.zip"
if ($LASTEXITCODE -ne 0) { throw "AAPT2 compile gagal." }

Write-Host "[2/5] Link APK resources..."
$linkArgs = @(
    "link", "-I", $ANDROID_JAR,
    "--manifest", "$SRC\AndroidManifest.xml",
    "-o", "$OUT\base.apk",
    "--java", $GEN,
    "--min-sdk-version", "31",
    "--target-sdk-version", "34",
    "--version-code", "214",
    "--version-name", "0.8.0",
    "-A", "$SRC\assets",
    "-0", "ttf",
    "$OUT\resources.zip"
)
& "$BT\aapt2.exe" @linkArgs
if ($LASTEXITCODE -ne 0) { throw "AAPT2 link gagal." }

Write-Host "[3/5] Compile Java..."
$javaFiles = @(
    Get-ChildItem "$SRC\src","$SRC\third_party",$GEN -Recurse -Filter *.java |
        Select-Object -ExpandProperty FullName
)
if ($javaFiles.Count -eq 0) { throw "Source Java tidak ditemukan." }
$SOURCE_LIST = Join-Path $OUT "java-sources.txt"
$javaFiles | ForEach-Object { '"' + ($_ -replace '\\','/') + '"' } |
    Set-Content -Path $SOURCE_LIST -Encoding ASCII
# PowerShell 5 treats javac's informational stderr notes as NativeCommandError
# when ErrorActionPreference is Stop. Allow stderr while still checking exit code.
$previousErrorActionPreference = $ErrorActionPreference
$ErrorActionPreference = "Continue"
& "$JDK\bin\javac.exe" --release 17 -encoding UTF-8 -nowarn `
    -cp $ANDROID_JAR -d $CLASSES "@$SOURCE_LIST" 2> "$OUT\javac.log"
$javacExitCode = $LASTEXITCODE
$ErrorActionPreference = $previousErrorActionPreference
if ($javacExitCode -ne 0) {
    if (Test-Path "$OUT\javac.log") { Get-Content "$OUT\javac.log" }
    throw "Javac gagal (exit code: $javacExitCode)."
}

Write-Host "[4/5] Build DEX, align, sign..."
& "$JDK\bin\jar.exe" cf "$OUT\classes.jar" -C $CLASSES .
if ($LASTEXITCODE -ne 0) { throw "Pembuatan JAR gagal." }

& "$BT\d8.bat" --min-api 31 --lib $ANDROID_JAR --output $DEX "$OUT\classes.jar"
if ($LASTEXITCODE -ne 0) { throw "D8 gagal." }

& "$JDK\bin\jar.exe" uf "$OUT\base.apk" -C $DEX classes.dex
if ($LASTEXITCODE -ne 0) { throw "Penyisipan DEX gagal." }

& "$BT\zipalign.exe" -f 4 "$OUT\base.apk" "$OUT\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw "Zipalign gagal." }

$APK = Join-Path $OUT "NanOS-0.8.0.apk"
& "$BT\apksigner.bat" sign --ks $KEY --ks-key-alias androiddebugkey `
    --ks-pass pass:android --key-pass pass:android --out $APK "$OUT\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw "Signing gagal." }

& "$BT\apksigner.bat" verify --verbose $APK
if ($LASTEXITCODE -ne 0) { throw "Verifikasi APK gagal." }

Write-Host "`nBUILD BERHASIL: $APK" -ForegroundColor Green

# Install only when asked: .\build.ps1 -Install
if ($Install -and (Test-Path $ADB)) {
    $devices = @(& $ADB devices | Select-String "^\S+\s+device(\s|$)")
    if ($devices.Count -gt 0) {
        Write-Host "[5/5] Installing with adb install -r..."
        & $ADB install -r $APK
        if ($LASTEXITCODE -ne 0) { throw "Instalasi gagal." }
        Write-Host "NanOS 0.8.0 berhasil di-install. Data aplikasi dipertahankan." -ForegroundColor Green
    } else {
        Write-Host "TV belum tersambung. Setelah Wireless ADB tersambung, jalankan:" -ForegroundColor Yellow
        Write-Host "& `"$ADB`" install -r `"$APK`""
    }
}
