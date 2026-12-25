param(
    [string]$ResultsDir = (Join-Path $PSScriptRoot "..\..\..\..\app\build\test-results\testDebugUnitTest")
)
$files = Get-ChildItem -Path $ResultsDir -Filter 'TEST-*.xml' -ErrorAction SilentlyContinue
if (-not $files) { Write-Output "No test results in $ResultsDir"; exit 1 }
$rows = foreach ($f in $files) {
    [xml]$x = Get-Content $f.FullName -Encoding UTF8
    [pscustomobject]@{
        Suite = $x.testsuite.name
        Tests = [int]$x.testsuite.tests
        Failures = [int]$x.testsuite.failures
        Errors = [int]$x.testsuite.errors
        Skipped = [int]$x.testsuite.skipped
        Time = [double]$x.testsuite.time
    }
}
$tests = ($rows | Measure-Object Tests -Sum).Sum
$failures = ($rows | Measure-Object Failures -Sum).Sum
$errors = ($rows | Measure-Object Errors -Sum).Sum
$skipped = ($rows | Measure-Object Skipped -Sum).Sum
Write-Output "suites=$($rows.Count) tests=$tests failures=$failures errors=$errors skipped=$skipped"
$bad = $rows | Where-Object { $_.Failures -gt 0 -or $_.Errors -gt 0 }
if ($bad) {
    Write-Output "FAILED SUITES:"
    $bad | ForEach-Object { Write-Output ("  {0}: failures={1} errors={2}" -f $_.Suite, $_.Failures, $_.Errors) }
    exit 1
}
