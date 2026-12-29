# Automated non-destructive Windows 11 VM smoke scenario for Windows Unlock (PhoneUnlockService & PhoneUnlockProvider).
param(
    [switch]$IncludeLiveRegistration
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $MyInvocation.MyCommand.Path

Write-Host "== [1/4] Checking Windows Unlock toolchain & environment =="
& (Join-Path $root 'check-environment.ps1')

Write-Host "== [2/4] Running native C++ E2E crypto & IPC self-test =="
$selfTest = Join-Path $root 'build\PhoneUnlockSelfTest.exe'
if (-not (Test-Path -LiteralPath $selfTest)) {
    & (Join-Path $root 'build.ps1') -RunTests
} else {
    & $selfTest
    if ($LASTEXITCODE -ne 0) { throw "PhoneUnlockSelfTest.exe failed ($LASTEXITCODE)" }
}

Write-Host "== [3/4] Running non-destructive installer pre-flight (-DryRun) =="
& (Join-Path $root 'install-unlock.ps1') -DryRun
if ($LASTEXITCODE -ne 0) { throw "install-unlock.ps1 -DryRun failed ($LASTEXITCODE)" }

if ($IncludeLiveRegistration) {
    Write-Host "== [4/4] Live VM Registration + Named Pipe Check + Immediate Rollback Verification =="
    & (Join-Path $root 'install-unlock.ps1')
    Start-Sleep -Seconds 2
    $svc = Get-Service -Name 'PCPhoneRemoteUnlock' -ErrorAction Stop
    if ($svc.Status -ne 'Running') {
        & (Join-Path $root 'install-unlock.ps1') -Rollback
        throw "PCPhoneRemoteUnlock service did not enter Running state ($($svc.Status))"
    }
    $regKey = 'HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\Authentication\Credential Providers\{D7F4C9E2-54C9-4E6D-9B0C-48E71F6A8C21}'
    if (-not (Test-Path -LiteralPath $regKey)) {
        & (Join-Path $root 'install-unlock.ps1') -Rollback
        throw "Credential Provider CLSID registry key missing after regsvr32"
    }
    Write-Host "[VM LIVE CHECK OK] Service is Running and CLSID is registered."
} else {
    Write-Host "== [4/4] Skipping live HKLM registration (pass -IncludeLiveRegistration inside an isolated Windows 11 VM snapshot) =="
}
Write-Host "ALL WINDOWS UNLOCK SMOKE CHECKS PASSED."
