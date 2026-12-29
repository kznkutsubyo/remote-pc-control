param(
    [string]$Version = '2.5.0',
    [switch]$BundlePythonEmbed
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$out = Join-Path $root 'release-dist'
New-Item -ItemType Directory -Path $out -Force | Out-Null
$instArgs = @()
if ($BundlePythonEmbed) { $instArgs += '--bundle-python-embed' }
& python (Join-Path $PSScriptRoot 'build_installers.py') @instArgs
if ($LASTEXITCODE -ne 0) { throw 'Installer build failed' }
& python (Join-Path $PSScriptRoot 'release_archives.py') --version $Version
if ($LASTEXITCODE -ne 0) { throw 'Archive packaging failed' }
$apkSrc = Join-Path $root 'pc-phone-remote-android\app\build\outputs\apk\release\app-release.apk'
if (Test-Path $apkSrc) {
    Copy-Item $apkSrc -Destination (Join-Path $out "PCPhoneRemote-v$Version.apk") -Force
}
$wearSrc = Join-Path $root 'pc-phone-remote-android\wear\build\outputs\apk\release\wear-release.apk'
if (Test-Path $wearSrc) {
    Copy-Item $wearSrc -Destination (Join-Path $out "PCPhoneRemote-Wear-v$Version.apk") -Force
}
$ipaPath = Join-Path $out "PCPhoneRemote-v$Version.ipa"
$ipaArgs = @('--version', $Version, '--output', (Join-Path $out 'apps.json'))
if (Test-Path $ipaPath) { $ipaArgs += @('--ipa', $ipaPath) }
& python (Join-Path $PSScriptRoot 'generate_altstore_feed.py') @ipaArgs
if ($LASTEXITCODE -ne 0) { throw 'AltStore feed generation failed' }
$names = @('PCPhoneRemote-Setup.exe','PCPhoneRemote-Linux-Installer.run',"PCPhoneRemote-Windows-v$Version.zip","PCPhoneRemote-Relay-v$Version.zip","PCPhoneRemote-iOS-Source-v$Version.zip","PCPhoneRemote-v$Version.apk","PCPhoneRemote-Wear-v$Version.apk","PCPhoneRemote-v$Version.ipa",'apps.json')
$names | Where-Object { Test-Path (Join-Path $out $_) } | ForEach-Object {
    '{0}  {1}' -f (Get-FileHash (Join-Path $out $_) -Algorithm SHA256).Hash.ToLowerInvariant(),$_
} | Set-Content (Join-Path $out 'SHA256SUMS.txt') -Encoding ascii
