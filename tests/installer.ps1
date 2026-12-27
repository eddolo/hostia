# Disposable GitHub-hosted runner only. Never install over a developer's copy.
$ErrorActionPreference = 'Stop'
if ($env:GITHUB_ACTIONS -ne 'true' -or $env:RUNNER_ENVIRONMENT -ne 'github-hosted') {
    throw 'Run only on a fresh GitHub-hosted Windows runner'
}
$install = Join-Path $env:LOCALAPPDATA 'Programs\Hostia'
$profilePath = Join-Path $env:LOCALAPPDATA 'Hostia'
$desktopLink = Join-Path ([Environment]::GetFolderPath('Desktop')) 'Hostia.lnk'
$startLink = Join-Path ([Environment]::GetFolderPath('Programs')) 'Hostia.lnk'
$loginLink = Join-Path ([Environment]::GetFolderPath('Startup')) 'Hostia Hub.lnk'
$key = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall\Hostia'
foreach ($entry in @($install,$profilePath,$desktopLink,$startLink,$loginLink,$key)) {
    if (Test-Path -LiteralPath $entry) {throw 'Expected an empty Windows profile'}
}
$version = (Get-Content desktop/tauri.conf.json -Raw | ConvertFrom-Json).version
$baseline = Join-Path $env:RUNNER_TEMP 'Setup-110.exe'
Invoke-WebRequest 'https://github.com/eddolo/hostia/releases/download/v1.1.0/Hostia-1.1.0-Setup.exe' -OutFile $baseline
if ((Get-FileHash $baseline).Hash -ne 'c3c35de2b8a1d5cad41a6e5eb6fe74595b0fd7b284fe724799ee23acf3fcf363') { throw 'Setup checksum mismatch' }
function Invoke-HostiaTestInstaller($exe,$expected) {
    $process = Start-Process -FilePath $exe -WindowStyle Hidden -Wait -PassThru -ArgumentList '/S'
    if ($process.ExitCode -ne 0) {throw "Setup failed with $($process.ExitCode)"}
    if (Test-Path -LiteralPath $loginLink) {throw 'Startup must default to off'}
    if ((Get-ItemProperty $key).DisplayVersion -ne $expected) {throw 'Version registration failed'}
    foreach ($link in @($desktopLink,$startLink)) {
        $shortcut = (New-Object -ComObject WScript.Shell).CreateShortcut($link)
        if ($shortcut.TargetPath -ne "$install\Hostia.exe") {throw 'Invalid shortcut'}
    }
}
Invoke-HostiaTestInstaller $baseline '1.1.0'
New-Item -ItemType Directory -Path $profilePath | Out-Null
Set-Content "$profilePath\keep.txt" 'preserve'
Set-Content "$install\personal.txt" 'preserve'
Invoke-HostiaTestInstaller (Resolve-Path "candidate\Hostia-$version-Setup.exe").Path $version
foreach ($file in @('Hostia.exe','hostia-hub.exe','hostia-desktop.exe','Hostia-Guide.html')) {
    if ((Get-FileHash "$install\$file").Hash -ne (Get-FileHash "extracted\Hostia-$version\$file").Hash) { throw "Unexpected $file" }
}
Start-Process -FilePath "$install\Uninstall.exe" -WindowStyle Hidden -ArgumentList '/S' -Wait
foreach ($entry in @("$install\Hostia.exe",$desktopLink,$startLink,$key)) {
    if (Test-Path -LiteralPath $entry) {throw "Uninstall left $entry"}
}
foreach ($entry in @("$install\personal.txt","$profilePath\keep.txt")) {
    if ((Get-Content $entry) -ne 'preserve') {throw 'Personal file changed'}
}
Write-Host 'Installed 1.1, upgraded, matched ZIP, uninstalled and preserved unrelated files'
