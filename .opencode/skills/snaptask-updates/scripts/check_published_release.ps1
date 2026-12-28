param(
    [Parameter(Mandatory = $true)][ValidatePattern('^v[0-9]+\.[0-9]+\.[0-9]+$')][string]$Tag,
    [Parameter(Mandatory = $true)][string]$Directory
)

# Exercise the same anonymous entry point as the phone. Do not log redirect URLs.
$ErrorActionPreference = 'Stop'
$repo = 'Roberto239/SnapTask'
$base = "https://github.com/$repo/releases"
$latest = Invoke-RestMethod -Uri "https://api.github.com/repos/$repo/releases/latest" `
    -Headers @{ 'User-Agent' = 'snaptask-check' } -TimeoutSec 30
if ($latest.tag_name -cne $Tag -or $latest.draft -or $latest.prerelease) {
    throw "Expected $Tag as the current public release"
}
$apk = @(Get-ChildItem -LiteralPath $Directory -File | Where-Object { $_.Name -cmatch '^[0-9a-f]{64}\.apk$' })
if ($apk.Count -ne 1) { throw 'Expected a single production APK in the staging directory' }
$apk = $apk[0]
$index = Get-Item -LiteralPath (Join-Path $Directory 'update.json')
$envelope = Get-Content -Raw -Encoding utf8 $index.FullName | ConvertFrom-Json
$manifest = [Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($envelope.payload)) | ConvertFrom-Json
$files = @($apk, $index)
foreach ($pack in $manifest.packs) {
    $packFile = @(Get-ChildItem -LiteralPath $Directory -File | Where-Object { $_.Name -ceq "$($pack.sha256).zip" })
    if ($packFile.Count -ne 1) { throw "Missing staged pack $($pack.sha256).zip" }
    $files += $packFile[0]
}
foreach ($file in $files) {
    $asset = @($latest.assets | Where-Object { $_.name -ceq $file.Name })
    $hash = (Get-FileHash -LiteralPath $file.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($asset.Count -ne 1 -or $asset[0].state -ne 'uploaded' -or
        $asset[0].size -ne $file.Length -or $asset[0].digest -cne "sha256:$hash" -or
        $asset[0].browser_download_url -cnotmatch ("^" + [regex]::Escape("$base/download/$Tag/") + "[A-Za-z0-9._-]+$")) {
        throw "Unexpected asset metadata for $($file.Name)"
    }
    Write-Output "$($file.Name) size=$($file.Length) sha256=$hash"
}

$scratch = Join-Path $Directory ('.check-' + [guid]::NewGuid().ToString('N'))
[void](New-Item -ItemType Directory -Path $scratch)
try {
    # Windows schannel: revocation server offline here; certificate chain still verified by OS.
    $options = @('-q', '-fsSL', '--ssl-no-revoke', '--proto', '=https', '--max-time', '120', '--max-redirs', '5')
    $saved = Join-Path $scratch 'update.json'
    & curl.exe @options --max-filesize 131072 -o $saved "$base/latest/download/update.json"
    if ($LASTEXITCODE -or (Get-FileHash $saved).Hash -ne (Get-FileHash $index.FullName).Hash) {
        throw 'Public update.json unavailable or different from the signed staging copy'
    }
    $pin = Join-Path $PSScriptRoot '..\..\..\..\app\src\main\assets\update\public-key.der'
    & python "$PSScriptRoot\verify_update.py" --key $pin --envelope $saved --apk $apk.FullName --tag $Tag
    if ($LASTEXITCODE) { throw 'Public signature or APK verification failed' }

    $start = $apk.Length - 65536
    $partial = Join-Path $scratch 'tail'
    $headers = & curl.exe @options --range "$start-" --max-filesize 65536 -D - -o $partial "$base/download/$Tag/$($apk.Name)"
    $range = "bytes $start-$($apk.Length - 1)/$($apk.Length)"
    if ($LASTEXITCODE -or -not ($headers -match '^HTTP/\S+\s+206\b') -or
        -not ($headers -match "^content-range:\s+$range\s*$") -or (Get-Item $partial).Length -ne 65536) {
        throw 'The public APK did not return the expected HTTP 206 and Content-Range'
    }
    $stream = $apk.OpenRead()
    try {
        $stream.Position = $start
        $tail = [IO.MemoryStream]::new()
        try {
            $stream.CopyTo($tail)
            $tail.Position = 0
            if ((Get-FileHash -InputStream $tail).Hash -ne (Get-FileHash $partial).Hash) {
                throw 'Partial download differs from the end of the local APK'
            }
        } finally { $tail.Dispose() }
    } finally { $stream.Dispose() }
    Write-Output "Public release $Tag OK; HTTP 206 $range matches the local APK"
    Write-Output $latest.html_url
} finally {
    Remove-Item -LiteralPath $scratch -Recurse -Force
}
