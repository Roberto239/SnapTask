param(
    [Parameter(Mandatory = $true)][ValidatePattern('^v1\.5\.0$')][string]$Tag,
    [Parameter(Mandatory = $true)][string]$Directory
)

# Для версии с фиксированным названием: заменить ассеты уже опубликованного v1.5.0
# только после полной локальной проверки подписанной пары.
$ErrorActionPreference = 'Stop'
$Owner = 'Roberto239'
$Repo = 'SnapTask'
$files = @(Get-ChildItem -LiteralPath $Directory -File)
$apk = @($files | Where-Object { $_.Name -cmatch '^[0-9a-f]{64}\.apk$' })
$index = @($files | Where-Object { $_.Name -ceq 'update.json' })
$packs = @($files | Where-Object { $_.Name -cmatch '^[0-9a-f]{64}\.zip$' })
if ($apk.Count -ne 1 -or $index.Count -ne 1 -or $files.Count -ne 2 + $packs.Count) {
    throw 'Expected one <sha256>.apk, one update.json and optional <sha256>.zip pack files'
}
$apk = $apk[0]
$index = $index[0]
$envelope = Get-Content -Raw -Encoding utf8 $index.FullName | ConvertFrom-Json
$manifest = [Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($envelope.payload)) | ConvertFrom-Json
$declaredPacks = @($manifest.packs | ForEach-Object { "$($_.sha256).zip" })
if ($declaredPacks.Count -ne $packs.Count -or @($packs | Where-Object { $_.Name -cnotin $declaredPacks }).Count -ne 0) {
    throw 'Staging directory must contain every pack declared in update.json'
}
foreach ($file in $packs) {
    $expected = (Get-FileHash -LiteralPath $file.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($file.Name -cne "$expected.zip") { throw "Pack name does not match its SHA-256: $($file.Name)" }
}
$pin = Join-Path $PSScriptRoot '..\..\..\..\app\src\main\assets\update\public-key.der'
& python "$PSScriptRoot\verify_update.py" --key $pin --envelope $index.FullName --apk $apk.FullName --tag $Tag
if ($LASTEXITCODE -ne 0) { throw 'Local verification failed' }

$scriptText = Get-Content -Raw -Encoding utf8 (Join-Path $PSScriptRoot 'publish_github_release.ps1')
. ([ScriptBlock]::Create($scriptText.Substring(
    $scriptText.IndexOf('function Invoke-WithInput'),
    $scriptText.IndexOf('if ($Delete) {', $scriptText.IndexOf('function Get-ReleaseByTag')) - $scriptText.IndexOf('function Invoke-WithInput')
)))

$release = Get-ReleaseByTag
if ($release.draft -or $release.prerelease -or $release.immutable -or $release.tag_name -cne $Tag) {
    throw 'Expected an existing mutable production release'
}
$cfgText = 'header = "Authorization: Bearer ' + $token + '"'

function Confirm-Asset($Asset, $File, [string]$Digest) {
    if ($Asset.state -ne 'uploaded' -or [long]$Asset.size -ne $File.Length -or $Asset.digest -cne "sha256:$Digest") {
        throw "Unexpected metadata for $($File.Name)"
    }
}

# Upload content-addressed binaries first. Do not remove any live files on upload failure.
function Publish-Asset($File, [string]$Name, [string]$Digest) {
    if ($Name -cnotmatch '^[A-Za-z0-9._-]+$') { throw 'Invalid asset name' }
    $asset = $release.assets | Where-Object { $_.name -ceq $Name }
    if (-not $asset) {
        $url = "https://uploads.github.com/repos/$Owner/$Repo/releases/$($release.id)/assets?name=$Name"
        $arguments = '-q --http1.1 -fsS --retry 5 --retry-delay 5 --retry-all-errors ' +
            '--speed-limit 10000 --speed-time 90 --max-time 1800 --config - ' +
            '-H "Content-Type: application/octet-stream" -H "User-Agent: snaptask-release" ' +
            '-X POST --upload-file "' + $File.FullName + '" ' + $url
        $asset = (Invoke-WithInput 'curl.exe' $arguments "$cfgText`n" 1900000) | ConvertFrom-Json
    }
    Confirm-Asset $asset $File $Digest
    Write-Host "Verified $Name, $($File.Length) bytes"
    return $asset
}

function Rename-Asset($Asset, [string]$Name) {
    $data = @{ name = $Name } | ConvertTo-Json -Compress
    $result = Invoke-RestMethod "$api/releases/assets/$($Asset.id)" -Method Patch -Headers $headers `
        -Body $data -ContentType 'application/json'
    if ($result.name -cne $Name -or $result.digest -cne $Asset.digest) { throw 'Unexpected renamed asset' }
}

$old = $release.assets | Where-Object { $_.name -ceq 'update.json' }
if (-not $old -or $old.digest -cnotmatch '^sha256:[a-f0-9]{64}$') { throw 'Missing live index or digest' }
foreach ($pack in $packs) {
    $entry = $manifest.packs | Where-Object { $_.sha256 -ceq $pack.BaseName }
    if ($entry.size -ne $pack.Length -or $entry.url -cne "https://github.com/$Owner/$Repo/releases/download/$Tag/$($pack.Name)") {
        throw 'Model metadata does not match the signed catalog'
    }
    $null = Publish-Asset $pack $pack.Name $pack.BaseName
}
$null = Publish-Asset $apk $apk.Name $apk.BaseName
$digest = (Get-FileHash -LiteralPath $index.FullName).Hash.ToLowerInvariant()
if ($old.digest -ceq "sha256:$digest") {
    Confirm-Asset $old $index $digest
    Write-Output 'Signed index already current'
    return
}
$staged = Publish-Asset $index "next-$digest.json" $digest
$current = (Get-ReleaseByTag).assets | Where-Object { $_.name -ceq 'update.json' }
if ($current.id -ne $old.id -or $current.digest -cne $old.digest) { throw 'Release changed during upload' }
$backupName = "previous-$($old.digest.Substring(7)).json"
try {
    Rename-Asset $old $backupName
    Rename-Asset $staged 'update.json'
} catch {
    # A timeout may happen after a successful rename. Re-read before attempting rollback.
    $live = (Get-ReleaseByTag).assets | Where-Object { $_.name -ceq 'update.json' }
    if (-not $live) { Rename-Asset $old 'update.json' }
    if ($live.id -ne $staged.id) { throw }
}
Confirm-Asset ((Get-ReleaseByTag).assets | Where-Object { $_.name -ceq 'update.json' }) $index $digest
Write-Output "Published $($release.html_url). Verify anonymous downloads before retiring $backupName and the previous APK."
