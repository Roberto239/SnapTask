param(
    [Parameter(Mandatory = $true)][ValidatePattern('^v1\.5\.0$')][string]$Tag,
    [Parameter(Mandatory = $true)][string]$Directory
)

# Для версии с фиксированным названием: заменить ассеты уже опубликованного v1.5.0
# только после полной локальной проверки подписанной пары.
$ErrorActionPreference = 'Stop'
$Owner = 'Roberto239'
$Repo = 'SnapTask'
$scriptText = Get-Content -Raw -Encoding utf8 (Join-Path $PSScriptRoot 'publish_github_release.ps1')
. ([ScriptBlock]::Create($scriptText.Substring(
    $scriptText.IndexOf('function Invoke-WithInput'),
    $scriptText.IndexOf('function Get-ReleaseByTag') - $scriptText.IndexOf('function Invoke-WithInput')
)))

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

$token = Get-GitHubToken
$api = "https://api.github.com/repos/$Owner/$Repo"
$headers = @{
    Authorization          = "Bearer $token"
    'User-Agent'           = 'snaptask-release'
    'X-GitHub-Api-Version' = '2022-11-28'
    Accept                 = 'application/vnd.github+json'
}
$release = Invoke-RestMethod -Uri "$api/releases/tags/$Tag" -Headers $headers
if ($release.draft -or $release.assets.Count -lt 2) {
    throw 'Expected a published release with at least two assets'
}
$cfgText = 'header = "Authorization: Bearer ' + $token + '"'
foreach ($old in $release.assets) {
    $null = Invoke-RestMethod -Uri "$api/releases/assets/$($old.id)" -Headers $headers -Method Delete
    Write-Output "deleted old asset $($old.name)"
}
foreach ($file in @($apk, $index)) {
    $hash = (Get-FileHash -LiteralPath $file.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
    $url = "https://uploads.github.com/repos/$Owner/$Repo/releases/$($release.id)/assets?name=$([uri]::EscapeDataString($file.Name))"
    $arguments = '-q --http1.1 -fsS --retry 2 --retry-delay 5 --retry-all-errors ' +
        '--speed-limit 10000 --speed-time 60 --max-time 1800 --config - ' +
        '-H "Content-Type: application/octet-stream" -H "User-Agent: snaptask-release" ' +
        '--data-binary "@' + $file.FullName + '" ' + $url
    $raw = Invoke-WithInput 'curl.exe' $arguments "$cfgText`n" 1900000
    $uploaded = $raw | ConvertFrom-Json
    if ($uploaded.state -ne 'uploaded' -or [long]$uploaded.size -ne $file.Length -or $uploaded.digest -cne "sha256:$hash") {
        throw "Upload verification failed for $($file.Name)"
    }
    Write-Output "verified $($file.Name) size=$($file.Length) sha256=$hash"
}
Write-Output "Replaced published assets in $($release.html_url)"
