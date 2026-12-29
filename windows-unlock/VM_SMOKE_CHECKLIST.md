# Windows 11 VM Smoke Checklist & Safe Mode Rollback Guide

> **Safety Rule:** Always validate `PhoneUnlockProvider.dll` inside an isolated **Windows 11 x64 VM** (Hyper-V, VMware, VirtualBox, or QEMU/KVM) with a **pre-registration snapshot** before installing on a physical workstation.

## 1. Pre-Flight Preparation (Host or VM)
1. Create a clean VM checkpoint / snapshot named `Before-PCPhoneRemote-Unlock`.
2. Ensure at least one standard Windows local/Microsoft password or Windows Hello PIN remains active (our Credential Provider never disables built-in Windows providers).
3. Run the non-destructive dry-run check:
   ```powershell
   powershell -NoProfile -ExecutionPolicy Bypass -File .\windows-unlock\smoke-check.ps1
   ```
   Confirm `Is64BitWindows : True`, `ProviderDll64Present : True`, `ServiceExe64Present : True`, and `CryptoSelfTestPassed : True`.

## 2. Live VM Registration & End-to-End Unlock Smoke Test
1. Inside an elevated PowerShell prompt in the Windows 11 VM:
   ```powershell
   powershell -NoProfile -ExecutionPolicy Bypass -File .\windows-unlock\smoke-check.ps1 -IncludeLiveRegistration
   ```
2. Start PC Phone Remote (`python pc-phone-remote\app.py`), open `http://127.0.0.1:8765/desktop#unlock`, verify **Credential Provider: Installed** and **Unlock Service: Active**.
3. Generate an E2E Enrollment QR (`enroll.begin`) and scan it from the Android or iOS app.
4. Lock the Windows 11 VM (`Win + L`):
   - Confirm standard Windows Password / PIN sign-in tiles remain selectable alongside **PC Phone Remote Unlock**.
   - Tap **Sign In / Unlock PC** on the phone, complete Face ID / Fingerprint / Phone PIN, and verify Windows unlocks directly to the desktop without typing on the VM keyboard.
5. Reboot the VM once and verify cold-boot LogonUI sign-in as well.

## 3. Instant Rollback (Normal Desktop, Installer UI, or Safe Mode)

### Option A — From Desktop Control Center (`/desktop`) or WinForms Setup
- In `/desktop` → **Вход с экрана**, click **Откатить / Удалить Credential Provider (UAC)** (`rollback_unlock_provider`), **or**
- Run `PCPhoneRemote-Setup.exe --rollback-unlock` (or click **Rollback Windows Unlock** in the installer).

### Option B — From Administrator PowerShell
```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\windows-unlock\install-unlock.ps1 -Rollback
```

### Option C — Emergency Safe Mode / WinRE Command Prompt Recovery
If `LogonUI.exe` ever fails to load on a custom Windows build:
1. Hold `Shift` while clicking **Restart** on the lock screen → **Troubleshoot → Advanced options → Startup Settings → Restart → 4 (Enable Safe Mode)** (or open **Command Prompt** in WinRE).
2. Run:
   ```cmd
   reg delete "HKLM\SOFTWARE\Microsoft\Windows\CurrentVersion\Authentication\Credential Providers\{D7F4C9E2-54C9-4E6D-9B0C-48E71F6A8C21}" /f
   sc stop PCPhoneRemoteUnlock
   sc delete PCPhoneRemoteUnlock
   ```
3. Reboot normally — Windows immediately returns to stock LogonUI.
