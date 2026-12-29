# Install, Dry-Run Verify, or Rollback PhoneUnlockService.exe & PhoneUnlockProvider.dll.
# Usage:
#   .\install-unlock.ps1 -DryRun      (Non-destructive pre-flight check; no elevation required)
#   .\install-unlock.ps1              (Requires Administrator elevation; runs dry-run check first)
#   .\install-unlock.ps1 -Rollback    (Requires Administrator elevation; unregisters DLL & removes service)
param(
    [switch]$DryRun,
    [switch]$Rollback
)

$ErrorActionPreference = 'Stop'
$ProviderClsid = '{D7F4C9E2-54C9-4E6D-9B0C-48E71F6A8C21}'
$ProviderRegKey = "HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\Authentication\Credential Providers\$ProviderClsid"
$ClsidRegKey = "Registry::HKEY_CLASSES_ROOT\CLSID\$ProviderClsid"

$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$buildDir = Join-Path $root 'build'
$dllSource = Join-Path $buildDir 'PhoneUnlockProvider.dll'
$svcSource = Join-Path $buildDir 'PhoneUnlockService.exe'
$selfTestExe = Join-Path $buildDir 'PhoneUnlockSelfTest.exe'
$installDir = Join-Path $env:ProgramFiles 'PCPhoneRemote\unlock'
$dllDest = Join-Path $installDir 'PhoneUnlockProvider.dll'
$svcDest = Join-Path $installDir 'PhoneUnlockService.exe'

$isAdmin = ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole(
    [Security.Principal.WindowsBuiltInRole]::Administrator)

if ($Rollback) {
    if (-not $isAdmin) {
        throw "Run install-unlock.ps1 -Rollback from an Administrator PowerShell prompt."
    }
    if (Test-Path -LiteralPath $dllDest) {
        & regsvr32.exe /u /s $dllDest
    }
    Remove-Item -Path $ProviderRegKey -Recurse -Force -ErrorAction SilentlyContinue
    Remove-Item -Path $ClsidRegKey -Recurse -Force -ErrorAction SilentlyContinue

    Stop-Service -Name 'PCPhoneRemoteUnlock' -Force -ErrorAction SilentlyContinue
    Stop-Process -Name 'PhoneUnlockService' -Force -ErrorAction SilentlyContinue
    if (Test-Path -LiteralPath $svcDest) {
        & $svcDest --uninstall
    }
    Write-Host "[ROLLBACK OK] PhoneUnlockProvider unregistered and PCPhoneRemoteUnlock service removed."
    exit 0
}

function Test-Pe64Binary([string]$Path) {
    if (-not (Test-Path -LiteralPath $Path)) { return $false }
    $bytes = [System.IO.File]::ReadAllBytes($Path)
    if ($bytes.Length -lt 256) { return $false }
    if ($bytes[0] -ne 0x4D -or $bytes[1] -ne 0x5A) { return $false } # MZ
    $peOffset = [BitConverter]::ToInt32($bytes, 0x3C)
    if ($peOffset -lt 0 -or ($peOffset + 6) -ge $bytes.Length) { return $false }
    $machine = [BitConverter]::ToUInt16($bytes, $peOffset + 4)
    return ($machine -eq 0x8664) # IMAGE_FILE_MACHINE_AMD64
}

# Build binaries if missing and not yet built
if ((-not (Test-Path -LiteralPath $dllSource) -or -not (Test-Path -LiteralPath $svcSource)) -and -not $DryRun) {
    & (Join-Path $root 'build.ps1') -RunTests
}

$osArchOk = [Environment]::Is64BitOperatingSystem
$dllPeOk = Test-Pe64Binary $dllSource
$svcPeOk = Test-Pe64Binary $svcSource
$selfTestOk = $false
if (Test-Path -LiteralPath $selfTestExe) {
    & $selfTestExe | Out-Null
    $selfTestOk = ($LASTEXITCODE -eq 0)
}

$preflight = [pscustomobject]@{
    Is64BitWindows         = $osArchOk
    IsElevatedAdmin        = $isAdmin
    ProviderDll64Present   = $dllPeOk
    ServiceExe64Present    = $svcPeOk
    CryptoSelfTestPassed   = $selfTestOk
    TargetInstallDir       = $installDir
    CurrentlyRegistered    = (Test-Path -LiteralPath $ProviderRegKey)
}

if ($DryRun) {
    $preflight | Format-List
    if (-not ($osArchOk -and $dllPeOk -and $svcPeOk -and $selfTestOk)) {
        Write-Error "Pre-flight dry-run detected missing x64 binaries or failed crypto self-test. Run .\build.ps1 -RunTests first."
        exit 1
    }
    Write-Host "[DRY-RUN OK] Windows Unlock binaries and E2E crypto self-test verified. No registry or system files were modified."
    exit 0
}

if (-not $isAdmin) {
    throw "Run install-unlock.ps1 from an Administrator PowerShell prompt (create a VM snapshot / System Restore point first)."
}
if (-not ($osArchOk -and $dllPeOk -and $svcPeOk)) {
    throw "Pre-flight verification failed: x64 PhoneUnlockProvider.dll or PhoneUnlockService.exe is missing or invalid."
}
if ((Test-Path -LiteralPath $selfTestExe) -and -not $selfTestOk) {
    throw "Pre-flight PhoneUnlockSelfTest.exe failed; aborting registration."
}

New-Item -ItemType Directory -Force $installDir | Out-Null

Stop-Service -Name 'PCPhoneRemoteUnlock' -Force -ErrorAction SilentlyContinue
Stop-Process -Name 'PhoneUnlockService' -Force -ErrorAction SilentlyContinue
Start-Sleep -Milliseconds 400

icacls $installDir /inheritance:r /grant:r "*S-1-5-18:(OI)(CI)F" "*S-1-5-32-544:(OI)(CI)F" "*S-1-5-32-545:(OI)(CI)RX" | Out-Null

Copy-Item -LiteralPath $dllSource -Destination $dllDest -Force
Copy-Item -LiteralPath $svcSource -Destination $svcDest -Force

& $svcDest --install
& regsvr32.exe /s $dllDest
Write-Host "PC Phone Remote Windows Unlock installed successfully in $installDir"
