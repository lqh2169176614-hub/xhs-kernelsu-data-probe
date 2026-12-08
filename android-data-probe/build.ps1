$ErrorActionPreference = 'Stop'
$sdkDir = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
$buildTools = Join-Path $sdkDir 'build-tools\36.0.0'
$androidJar = Join-Path $sdkDir 'platforms\android-36\android.jar'
$projectDir = $PSScriptRoot
$buildDir = Join-Path $projectDir 'build'
New-Item -ItemType Directory -Force -Path $buildDir,(Join-Path $buildDir 'classes'),(Join-Path $buildDir 'dex') | Out-Null
function Check-Step { if ($LASTEXITCODE -ne 0) { throw "Build failed (exit $LASTEXITCODE)" } }
& "$buildTools\aapt.exe" package -f -M "$projectDir\AndroidManifest.xml" -I $androidJar -F "$buildDir\unsigned.apk"
Check-Step
$javaSources = @(Get-ChildItem "$projectDir\src" -Filter '*.java' -Recurse | ForEach-Object FullName)
& javac -encoding UTF-8 -source 8 -target 8 -classpath $androidJar -d "$buildDir\classes" @javaSources
Check-Step
$classFiles = @(Get-ChildItem "$buildDir\classes" -Filter '*.class' -Recurse | ForEach-Object FullName)
& "$buildTools\d8.bat" --lib $androidJar --min-api 26 --output "$buildDir\dex" @classFiles
Check-Step
Push-Location "$buildDir\dex"
try { & "$buildTools\aapt.exe" add "$buildDir\unsigned.apk" classes.dex; Check-Step } finally { Pop-Location }
& "$buildTools\zipalign.exe" -f 4 "$buildDir\unsigned.apk" "$buildDir\aligned.apk"
Check-Step
$keyFile = Join-Path $projectDir 'local-debug.keystore'
if (!(Test-Path -LiteralPath $keyFile)) {
    & keytool -genkeypair -keystore $keyFile -storepass android -keypass android -alias local -keyalg RSA -keysize 2048 -validity 10000 -dname 'CN=Local XHS Schema Diagnostic'
    Check-Step
}
& "$buildTools\apksigner.bat" sign --ks $keyFile --ks-pass pass:android --out "$projectDir\xhs-data-probe.apk" "$buildDir\aligned.apk"
Check-Step
& "$buildTools\apksigner.bat" verify --verbose "$projectDir\xhs-data-probe.apk"
Check-Step
Write-Output "Built: $projectDir\xhs-data-probe.apk"
