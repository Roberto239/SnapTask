param(
    [string]$Adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe",
    [string]$Serial = "143352559A100664"
)

$ErrorActionPreference = "Stop"
$target = "com.snaptask.app.testbed"
$runner = "$target.test/androidx.test.runner.AndroidJUnitRunner"
$installed = & $Adb -s $Serial shell pm list instrumentation $target
if ($LASTEXITCODE -or $installed -notcontains "instrumentation:$runner (target=$target)") {
    throw "Install both isolated testbed APKs before running device tests."
}

function Test-Group([string]$Classes, [int]$Expected) {
    $result = & $Adb -s $Serial shell am instrument -w -e class $Classes $runner
    $status = $LASTEXITCODE
    $result
    if ($status -or -not ($result -match "^OK \($Expected tests?\)\s*$")) {
        throw "Expected $Expected passing device test(s): $Classes"
    }
}

$suite = @(
    "com.snaptask.app.update.SignedIndexDeviceTest",
    "com.snaptask.app.ai.EventJsonDeviceTest",
    "com.snaptask.app.ai.PrivateInputDeviceTest",
    "com.snaptask.app.data.local.MigrationsTest",
    "com.snaptask.app.vlm.OfflineAnalysisBenchmark"
)
Test-Group ($suite -join ",") 7
& $Adb -s $Serial logcat -d -s SnapTaskBench:I | Select-Object -Last 4
Test-Group "com.snaptask.app.ui.screens.taskeditor.PhotoTextDialogTest" 1

# On XOS run each model scenario in a fresh process. The repeat test exercises reuse.
$methods = @("callMom", "weeklyTraining", "doctorDecemberFifth", "internetInTwoDays", "groceriesChecklist")
foreach ($method in $methods) {
    Test-Group "com.snaptask.app.voice.GigaAmModelInstrumentedTest#$method" 1
}
Test-Group "com.snaptask.app.voice.GigaAmRepeatInstrumentedTest" 1
Write-Output "OK: 7 device tests + 1 editor test + 6 voice tests on $target"
