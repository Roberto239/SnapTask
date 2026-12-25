param(
    [Parameter(Mandatory = $true)][ValidatePattern('^[a-zA-Z0-9][a-zA-Z0-9._-]{0,99}$')][string]$Tag,
    [string]$Title,
    [string]$Body = "",
    [string[]]$Assets = @(),
    [switch]$Delete
)

$ErrorActionPreference = "Stop"
$Owner = "Roberto239"
$Repo = "SnapTask-releases"

if ($Delete) {
    if ($Tag -notmatch '^qa-testbed-[0-9]+$') { throw "Only temporary testbed releases can be removed" }
} else {
    if ($Tag -notmatch '^v[0-9]+\.[0-9]+\.[0-9]+$' -or -not $Title) { throw "Expected vX.Y.Z and -Title" }
    $files = @($Assets | ForEach-Object { Get-Item -LiteralPath $_ })
    $apk = @($files | Where-Object { $_.Name -cmatch '^[0-9a-f]{64}\.apk$' })
    $index = @($files | Where-Object { $_.Name -ceq "update.json" })
    if ($files.Count -ne 2 -or $apk.Count -ne 1 -or $index.Count -ne 1) {
        throw "Expected exactly one <sha256>.apk and one update.json"
    }
    $pin = Join-Path $PSScriptRoot "..\..\..\..\app\src\main\assets\update\public-key.der"
    & python "$PSScriptRoot\verify_update.py" --key $pin --envelope $index[0].FullName --apk $apk[0].FullName --tag $Tag
    if ($LASTEXITCODE -ne 0) { throw "Local verification failed" }
}

function Invoke-WithInput([string]$Program, [string]$Arguments, [string]$Text, [int]$TimeoutMs) {
    # Windows PowerShell may add a BOM when piping text to native programs.
    # Send exact bytes; never put credentials in the process arguments or a file.
    $p = [Diagnostics.Process]::new()
    try {
        $p.StartInfo.FileName = $Program
        $p.StartInfo.Arguments = $Arguments
        $p.StartInfo.UseShellExecute = $false
        $p.StartInfo.RedirectStandardInput = $true
        $p.StartInfo.RedirectStandardOutput = $true
        $previousEncoding = [Console]::InputEncoding
        try {
            # .NET Framework flushes a preamble when it creates the stdin writer.
            [Console]::InputEncoding = [Text.UTF8Encoding]::new($false)
            [void]$p.Start()
        } finally {
            [Console]::InputEncoding = $previousEncoding
        }
        $output = $p.StandardOutput.ReadToEndAsync()
        $bytes = [Text.Encoding]::UTF8.GetBytes($Text)
        $stream = $p.StandardInput.BaseStream
        $stream.Write($bytes, 0, $bytes.Length)
        $stream.Close()
        if (-not $p.WaitForExit($TimeoutMs)) { $p.Kill(); throw "$Program timed out" }
        if ($p.ExitCode -ne 0) { throw "$Program failed ($($p.ExitCode))" }
        return $output.GetAwaiter().GetResult()
    } finally {
        $p.Dispose()
    }
}

function Get-GitHubToken {
    $env:GCM_INTERACTIVE = "never"
    $env:GIT_TERMINAL_PROMPT = "0"
    $lines = Invoke-WithInput "git.exe" "credential fill" "protocol=https`nhost=github.com`n`n" 15000
    foreach ($line in ($lines -split "\r?\n")) {
        if ($line -match '^password=([A-Za-z0-9_]+)$') { return $Matches[1] }
    }
    throw "GitHub credential is unavailable"
}

$token = Get-GitHubToken
$api = "https://api.github.com/repos/$Owner/$Repo"
$headers = @{
    Authorization          = "Bearer $token"
    "User-Agent"           = "snaptask-release"
    "X-GitHub-Api-Version" = "2022-11-28"
    Accept                 = "application/vnd.github+json"
}

function Get-ReleaseByTag {
    try {
        return Invoke-RestMethod -Uri "$api/releases/tags/$Tag" -Headers $headers -Method Get
    } catch {
        if ($_.Exception.Response.StatusCode.value__ -eq 404) { return $null }
        throw
    }
}

if ($Delete) {
    $release = Get-ReleaseByTag
    if ($release) {
        Invoke-RestMethod -Uri "$api/releases/$($release.id)" -Headers $headers -Method Delete | Out-Null
        Write-Output "deleted release id=$($release.id) tag=$Tag"
    } else {
        Write-Output "release tag=$Tag not found"
    }
    try {
        Invoke-RestMethod -Uri "$api/git/refs/tags/$Tag" -Headers $headers -Method Delete | Out-Null
        Write-Output "deleted tag ref $Tag"
    } catch {
        if ($_.Exception.Response.StatusCode.value__ -ne 422 -and $_.Exception.Response.StatusCode.value__ -ne 404) { throw }
    }
    exit 0
}

$metadata = Invoke-RestMethod -Uri $api -Headers $headers
if ($metadata.full_name -cne "$Owner/$Repo" -or $metadata.private -ne $false -or $metadata.archived -or $metadata.disabled) {
    throw "Check the release repository name and public visibility before publishing"
}
$release = Get-ReleaseByTag
if ($release -and -not $release.draft) {
    throw "Tag $Tag is already published; refusing to replace assets"
}
if (-not $release) {
    # Draft releases are not always visible through the by-tag endpoint.
    $release = Invoke-RestMethod -Uri "$api/releases?per_page=100" -Headers $headers |
        ForEach-Object { $_ } | Where-Object { $_.tag_name -ceq $Tag -and $_.draft } | Select-Object -First 1
}
if (-not $release) {
    $payload = @{
        tag_name         = $Tag
        target_commitish = "main"
        name             = $Title
        body             = $Body
        draft            = $true
        prerelease       = $false
    } | ConvertTo-Json -Depth 5
    $release = Invoke-RestMethod -Uri "$api/releases" -Headers $headers -Method Post `
        -ContentType "application/json; charset=utf-8" -Body ([Text.Encoding]::UTF8.GetBytes($payload))
    Write-Output "created draft id=$($release.id) tag=$Tag"
} else {
    Write-Output "resuming draft id=$($release.id) tag=$Tag"
}

foreach ($old in $release.assets) {
    if ($old.name -cnotin $files.Name) { throw "Unexpected asset in draft: $($old.name)" }
}
foreach ($file in $files) {
    $name = $file.Name
    $digest = "sha256:" + (Get-FileHash -LiteralPath $file.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
    $existing = @($release.assets) | Where-Object { $_.name -eq $name }
    if ($existing) {
        $uploaded = $existing
    } else {
        $uploadUrl = "https://uploads.github.com/repos/$Owner/$Repo/releases/$($release.id)/assets?name=$([uri]::EscapeDataString($name))"
        Write-Output "uploading $name ($($file.Length) bytes)..."
        $cfgText = 'header = "Authorization: Bearer ' + $token + '"'
        # HTTP/1.1 avoids HTTP/2 stream resets on large assets; speed-limit catches stalls.
        $arguments = '-q --http1.1 -fsS --retry 2 --retry-delay 5 --retry-all-errors ' +
            '--speed-limit 10000 --speed-time 60 --max-time 1800 --config - ' +
            '-H "Content-Type: application/octet-stream" -H "User-Agent: snaptask-release" ' +
            '--data-binary "@' + $file.FullName + '" ' + $uploadUrl
        $raw = Invoke-WithInput "curl.exe" $arguments "$cfgText`n" 1900000
        $uploaded = $raw | ConvertFrom-Json
    }
    if ($uploaded.state -ne "uploaded" -or [long]$uploaded.size -ne $file.Length -or $uploaded.digest -cne $digest) {
        throw "Upload verification failed for $name"
    }
    Write-Output "verified $name size=$($uploaded.size) $digest"
}
$payload = @{ name = $Title; body = $Body; draft = $false; prerelease = $false; make_latest = "true" } | ConvertTo-Json
$published = Invoke-RestMethod -Uri "$api/releases/$($release.id)" -Headers $headers -Method Patch `
    -ContentType "application/json; charset=utf-8" -Body ([Text.Encoding]::UTF8.GetBytes($payload))
Write-Output "published $($published.html_url)"
