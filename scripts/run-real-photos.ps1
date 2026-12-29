param(
    [string]$Adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe",
    [string]$Serial = "143352559A100664",
    [switch]$ComparePack
)
$ErrorActionPreference = 'Stop'
$target = 'com.snaptask.app.testbed'
$runner = "$target.test/androidx.test.runner.AndroidJUnitRunner"
$installed = & $Adb -s $Serial shell pm list instrumentation $target
if ($LASTEXITCODE -or $installed -notcontains "instrumentation:$runner (target=$target)") {
    throw 'Install both isolated QA APKs first.'
}
$arguments = @()
$summary = @()
if ($ComparePack) {
    $arguments = @('-e', 'comparePack', 'true')
    $summary = @('--compare')
}
$result = & $Adb -s $Serial shell am instrument -w -e class com.snaptask.app.vlm.RealPhotoBenchmark @arguments $runner
$code = $LASTEXITCODE
$result
if ($code -or -not ($result -match '^OK \(1 test\)\s*$')) { throw 'RealPhotoBenchmark failed.' }
$directory = Join-Path $PSScriptRoot '..\app\build'
New-Item -ItemType Directory -Force -Path $directory | Out-Null
$report = Join-Path $directory "real-photos-$(Get-Date -Format yyyyMMdd-HHmmss).tsv"
$rows = & $Adb -s $Serial shell run-as $target cat files/real-photos.tsv
if ($LASTEXITCODE) { throw 'Unable to retrieve the QA report.' }
$rows | Set-Content -LiteralPath $report -Encoding ASCII
Write-Output $report
& python (Join-Path $PSScriptRoot 'photo_report.py') $report @summary
if ($LASTEXITCODE) { throw 'Incomplete or invalid QA report.' }
