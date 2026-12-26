# Windows maintainer tool. Run after publishing and verifying the update feed.
[CmdletBinding()]
param([string]$Repository = (Split-Path $PSScriptRoot -Parent), [switch]$Apply)
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path -LiteralPath $Repository).Path
$out = Join-Path $root 'releases'
$dir = Get-Item -LiteralPath $out
if (!$dir.PSIsContainer -or ($dir.Attributes -band [IO.FileAttributes]::ReparsePoint)) { throw 'Expected a local releases directory' }
$tracked = git -C $root ls-files -- releases
if ($LASTEXITCODE -or $tracked) { throw 'Expected an untracked output folder' }
$feed = Get-Content -Raw -LiteralPath (Join-Path $root 'docs\updates.json') | ConvertFrom-Json
$v = [version]$feed.hub
[xml]$manifest = Get-Content -Raw -LiteralPath (Join-Path $root 'tv\AndroidManifest.xml')
$tv = [version]$manifest.manifest.GetAttribute('versionName','http://schemas.android.com/apk/res/android')
$tvHash = ((Get-Content -LiteralPath (Join-Path $root 'docs\tv.sha256') -Raw) -split '\s+')[0]
if ($tvHash -notmatch '^[a-f0-9]{64}$') { throw 'Invalid TV digest' }
$expected = @{
    "Hostia-$v-Windows.zip" = $feed.files.windows.sha256
    "Hostia-$v.apk" = $feed.files.android.sha256
    "Hostia-TV-$tv.apk" = $tvHash
}
if ($feed.files.setup) { $expected["Hostia-$v-Setup.exe"] = $feed.files.setup.sha256 }
$guide = "Hostia-Guide-$v.html"
$old = @()
foreach ($file in Get-ChildItem -LiteralPath $out -File) {
    if ($file.Attributes -band [IO.FileAttributes]::ReparsePoint) { continue }
    if ($file.Name -match '^Hostia-(?:Guide-)?(\d+\.\d+\.\d+)(?:-Windows\.zip|-(?:Linux-(?:arm64|x86_64)|Docker-amd64)\.tar\.gz|\.apk|\.html)$') {
        if ([version]$Matches[1] -lt $v) { $old += $file }
    } elseif ($feed.files.setup -and $file.Name -match '^Hostia-(\d+\.\d+\.\d+)-Setup\.(?:exe|sha256)$') {
        if ([version]$Matches[1] -lt $v) { $old += $file }
    } elseif ($file.Name -match '^Hostia-TV-(\d+\.\d+\.\d+)\.(?:apk|sha256)$') {
        if ([version]$Matches[1] -lt $tv) { $old += $file }
    } elseif ($file.Name -eq 'Hostia-Guide.html') {
        $html = Get-Content -Raw -LiteralPath $file.FullName
        if ($html -match '<title>Hostia (\d+\.\d+\.\d+) ' -and [version]$Matches[1] -lt $v) { $old += $file }
    }
}
Write-Output "Hub $v, TV $tv. Found $($old.Count) superseded outputs in $out."
if (!$Apply) { return }
$release = gh release view "v$v" --repo eddolo/hostia --json assets | ConvertFrom-Json
if ($LASTEXITCODE) { throw 'Could not verify the public release' }
$expected[$guide] = ($release.assets | Where-Object name -eq $guide).digest -replace '^sha256:',''
$base = Join-Path $env:LOCALAPPDATA 'HostiaReleaseArchive'
$batch = Join-Path $base ([Guid]::NewGuid().ToString('N'))
$stage = Join-Path $batch 'verified'
foreach ($name in $expected.Keys) {
    $hash = $expected[$name]
    if ($hash -notmatch '^[a-f0-9]{64}$') { throw "Missing digest for $name" }
    $target = Join-Path $out $name
    if (Test-Path -LiteralPath $target) {
        if (((Get-Item -LiteralPath $target).Attributes -band [IO.FileAttributes]::ReparsePoint) -or (Get-FileHash -LiteralPath $target).Hash -ne $hash) {
            throw "Check existing file before continuing: $target"
        }
        continue
    }
    if (!(Test-Path -LiteralPath $stage)) { New-Item -ItemType Directory -Path $stage | Out-Null }
    $path = Join-Path $stage $name
    if ($name -like 'Hostia-TV-*') {
        Copy-Item -LiteralPath (Join-Path $root 'docs\tv.apk') -Destination $path
    } else {
        gh release download "v$v" --repo eddolo/hostia --pattern $name --dir $stage
        if ($LASTEXITCODE) { throw "Download failed for $name" }
    }
    if ((Get-FileHash -LiteralPath $path).Hash -ne $hash) { throw "Checksum mismatch for $name" }
}
foreach ($name in $expected.Keys) {
    $path = Join-Path $stage $name
    if (Test-Path -LiteralPath $path) { Move-Item -LiteralPath $path -Destination (Join-Path $out $name) }
}
if ($old.Count) {
    $retired = Join-Path $batch "before-$v-tv-$tv"
    New-Item -ItemType Directory -Path $retired | Out-Null
    foreach ($file in $old) {
        $current = Get-Item -LiteralPath $file.FullName
        if ($current.DirectoryName -ne $out -or $current.Length -ne $file.Length -or $current.LastWriteTimeUtc -ne $file.LastWriteTimeUtc -or ($current.Attributes -band [IO.FileAttributes]::ReparsePoint)) { throw 'Output changed during cleanup' }
        Move-Item -LiteralPath $current.FullName -Destination $retired
    }
    Write-Output "Moved $($old.Count) retired files to $retired"
}
Write-Output 'Verified Windows, Android, TV and guide downloads.'
