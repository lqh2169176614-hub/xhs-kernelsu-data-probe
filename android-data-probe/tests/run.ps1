$ErrorActionPreference = 'Stop'
$projectDir = Split-Path $PSScriptRoot -Parent
$jsonJar = Join-Path $PSScriptRoot 'lib\json-20240303.jar'
if (!(Test-Path -LiteralPath $jsonJar)) {
    New-Item -ItemType Directory -Force (Split-Path $jsonJar -Parent) | Out-Null
    Invoke-WebRequest -Uri 'https://repo.maven.apache.org/maven2/org/json/json/20240303/json-20240303.jar' -OutFile $jsonJar
}
if ((Get-FileHash -LiteralPath $jsonJar -Algorithm SHA256).Hash.ToLowerInvariant() -ne '3cf6cd6892e32e2b4c1c39e0f52f5248a2f5b37646fdfbb79a66b46b618414ed') {
    throw 'Test JSON dependency hash mismatch'
}
$classes = Join-Path $projectDir 'build\host-tests'
New-Item -ItemType Directory -Force $classes | Out-Null
$sources = @('Snapshot.java','ReportDiff.java','ReportFiles.java','ReportView.java','DirectState.java','DirectConfig.java','ScanScope.java','ScanInventory.java','ModuleInfo.java','CloudUpdate.java','NoteCache.java','NoteCounterTracker.java','KnownAccountLookup.java','InteractionCacheProbe.java','LanCrypto.java','LanReaderStartup.java') | ForEach-Object { Join-Path $projectDir "src\local\xhs\dataprobe\$_" }
& javac -encoding UTF-8 -cp $jsonJar -d $classes @sources (Join-Path $PSScriptRoot 'ProbeCoreTest.java') (Join-Path $PSScriptRoot 'NoteCounterTest.java') (Join-Path $PSScriptRoot 'InteractionCacheTest.java') (Join-Path $PSScriptRoot 'ScanInventoryTest.java') (Join-Path $PSScriptRoot 'ReportViewTest.java') (Join-Path $PSScriptRoot 'DirectStateTest.java') (Join-Path $PSScriptRoot 'LanCryptoTest.java') (Join-Path $PSScriptRoot 'LanReaderStartupTest.java') (Join-Path $PSScriptRoot 'DirectConfigTest.java')
if ($LASTEXITCODE -ne 0) { throw 'Host test compilation failed' }
& java -cp "$classes;$jsonJar" ProbeCoreTest
if ($LASTEXITCODE -ne 0) { throw 'Host core tests failed' }
& java -cp "$classes;$jsonJar" NoteCounterTest
if ($LASTEXITCODE -ne 0) { throw 'Direct note-counter tests failed' }
& java -cp "$classes;$jsonJar" InteractionCacheTest
if ($LASTEXITCODE -ne 0) { throw 'Direct identity-source tests failed' }
& java -cp "$classes;$jsonJar" ScanInventoryTest
if ($LASTEXITCODE -ne 0) { throw 'Inventory and module-info tests failed' }
& java -cp "$classes;$jsonJar" ReportViewTest
if ($LASTEXITCODE -ne 0) { throw 'Large report paging tests failed' }
& java -cp "$classes;$jsonJar" DirectStateTest
if ($LASTEXITCODE -ne 0) { throw 'Direct automatic-event state tests failed' }
& java -cp "$classes;$jsonJar" LanCryptoTest
if ($LASTEXITCODE -ne 0) { throw 'Local Wi-Fi crypto tests failed' }
& java -cp "$classes;$jsonJar" LanReaderStartupTest
if ($LASTEXITCODE -ne 0) { throw 'Local Wi-Fi reader startup tests failed' }
& java -cp "$classes;$jsonJar" DirectConfigTest
if ($LASTEXITCODE -ne 0) { throw 'Fixed and all-post reader config tests failed' }
