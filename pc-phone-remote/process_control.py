"""Safe process termination, custom Studio Pro buttons, WoL diagnostics/autofix, and GitHub Releases updates."""
from __future__ import annotations

import ctypes
import hashlib
import hmac
import json
import os
import re
import shutil
import subprocess
import tempfile
import urllib.request
from pathlib import Path

from input_control import HOTKEYS, send_hotkey

try:
    import psutil
except ImportError:
    psutil = None

APP_VERSION = "2.5.0"
GITHUB_REPO = "kznkutsubyo/remote-pc-control"

PROTECTED_PROCESS_NAMES = {
    "system",
    "system idle process",
    "registry",
    "smss.exe",
    "csrss.exe",
    "wininit.exe",
    "winlogon.exe",
    "services.exe",
    "lsass.exe",
    "svchost.exe",
    "dwm.exe",
    "fontdrvhost.exe",
    "memory compression",
    "systemd",
    "init",
    "kthreadd",
    "dbus-daemon",
}


def kill_process_safe(pid: int, *, psutil_mod=None) -> dict:
    """Safely terminate a non-system process by PID."""
    ps = psutil if psutil_mod is None else psutil_mod
    if not ps:
        raise RuntimeError("psutil is required to terminate processes")
    if type(pid) is not int or pid <= 4 or pid == os.getpid():
        raise ValueError("Cannot terminate protected or invalid PID")
    try:
        proc = ps.Process(pid)
        pname = (proc.name() or "").strip()
    except ps.NoSuchProcess:
        raise FileNotFoundError(f"Process {pid} no longer exists")
    except ps.AccessDenied:
        raise PermissionError(f"Access denied for process {pid}")

    if pname.lower() in PROTECTED_PROCESS_NAMES:
        raise PermissionError(f"Refusing to terminate critical system process: {pname}")

    try:
        proc.terminate()
    except ps.AccessDenied:
        raise PermissionError(f"Access denied terminating {pname} ({pid})")
    return {"killed": True, "pid": pid, "name": pname}


def sanitize_custom_buttons(raw: object) -> list[dict]:
    """Validate and normalize custom Studio Pro buttons."""
    if not isinstance(raw, list):
        return []
    out: list[dict] = []
    seen: set[str] = set()
    for item in raw[:24]:
        if not isinstance(item, dict):
            continue
        bid = re.sub(r"[^a-zA-Z0-9_-]", "", str(item.get("id") or ""))[:32] or f"btn_{len(out) + 1}"
        if bid in seen:
            bid = f"{bid}_{len(out) + 1}"
        label = str(item.get("label") or "").strip()[:36]
        icon = str(item.get("icon") or "⚡").strip()[:8] or "⚡"
        kind = str(item.get("kind") or "").strip().lower()
        target = str(item.get("target") or "").strip()[:300]
        if not label or not target or kind not in {"url", "app", "hotkey"}:
            continue
        if kind == "url" and not (target.startswith("http://") or target.startswith("https://")):
            continue
        if kind == "hotkey" and target not in HOTKEYS:
            continue
        seen.add(bid)
        out.append({"id": bid, "label": label, "icon": icon, "kind": kind, "target": target})
    return out


def run_custom_button(button: dict, run_desktop_fn=None) -> dict:
    """Execute one pre-configured custom Studio Pro button."""
    kind = button.get("kind")
    target = str(button.get("target") or "")
    if kind == "hotkey":
        return send_hotkey(target, run_desktop_fn=run_desktop_fn)
    if kind == "url":
        if not (target.startswith("http://") or target.startswith("https://")):
            raise ValueError("URL must start with http:// or https://")
        if os.name == "nt":
            if run_desktop_fn:
                run_desktop_fn(lambda: os.startfile(target))
            else:
                os.startfile(target)
        else:
            subprocess.Popen(["xdg-open", target], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        return {"sent": True, "id": button.get("id"), "label": button.get("label")}
    if kind == "app":
        if os.name == "nt":
            def _launch() -> None:
                os.startfile(target)
            if run_desktop_fn:
                run_desktop_fn(_launch)
            else:
                _launch()
        else:
            exe = target.split()[0]
            if not shutil.which(exe) and not Path(target).exists():
                raise RuntimeError(f"Application not found: {target}")
            subprocess.Popen([target], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, start_new_session=True)
        return {"sent": True, "id": button.get("id"), "label": button.get("label")}
    raise ValueError("Unsupported custom button kind")


def diagnose_wol() -> dict:
    """Inspect OS network adapter WoL readiness and Fast Startup state."""
    checks: list[dict] = []
    if os.name == "nt":
        ps = r"""
$out = @()
$adapters = Get-NetAdapter -Physical -ErrorAction SilentlyContinue | Where-Object { $_.Status -eq 'Up' }
foreach ($a in $adapters) {
    $props = Get-NetAdapterAdvancedProperty -Name $a.Name -ErrorAction SilentlyContinue
    $wmp = $props | Where-Object { $_.DisplayName -match 'Magic Packet|Wake on Magic' } | Select-Object -First 1
    $eee = $props | Where-Object { $_.DisplayName -match 'Energy[- ]Efficient|Green Ethernet' } | Select-Object -First 1
    $pm = Get-NetAdapterPowerManagement -Name $a.Name -ErrorAction SilentlyContinue
    $out += [PSCustomObject]@{
        name = $a.Name
        desc = $a.InterfaceDescription
        mac = $a.MacAddress
        media = $a.MediaType
        magic_prop = if ($wmp) { "$($wmp.DisplayValue)" } else { "Unknown" }
        eee_prop = if ($eee) { "$($eee.DisplayValue)" } else { "Unknown" }
        pm_magic = if ($pm) { "$($pm.WakeOnMagicPacket)" } else { "Unknown" }
    }
}
$fast = (Get-ItemProperty -Path 'HKLM:\SYSTEM\CurrentControlSet\Control\Session Manager\Power' -Name HiberbootEnabled -ErrorAction SilentlyContinue).HiberbootEnabled
[PSCustomObject]@{ adapters = $out; fast_startup = $fast } | ConvertTo-Json -Depth 4
"""
        try:
            res = subprocess.run(
                ["powershell", "-NoProfile", "-Command", ps],
                capture_output=True, text=True, timeout=8, creationflags=subprocess.CREATE_NO_WINDOW,
            )
            data = json.loads(res.stdout or "{}")
            adapters = data.get("adapters") or []
            if isinstance(adapters, dict):
                adapters = [adapters]
            if not adapters:
                checks.append({
                    "id": "no_adapter",
                    "title": "Активный сетевой адаптер",
                    "ok": False,
                    "value": "Не найден",
                    "hint": "Подключите Ethernet или Wi-Fi адаптер.",
                })
            for a in adapters:
                name = str(a.get("name") or "Adapter")
                mp = str(a.get("magic_prop") or "Unknown")
                pm = str(a.get("pm_magic") or "Unknown")
                eee = str(a.get("eee_prop") or "Unknown")
                magic_ok = any(k in mp.lower() for k in ("enabled", "включ")) or any(k in pm.lower() for k in ("enabled", "true"))
                checks.append({
                    "id": f"wol_{name}",
                    "title": f"{name}: Wake on Magic Packet",
                    "ok": magic_ok,
                    "value": f"Драйвер: {mp} · Питание: {pm}",
                    "hint": "Включите Wake on Magic Packet в диспетчере устройств или нажмите Авто-исправление.",
                })
                if "enabled" in eee.lower() or "включ" in eee.lower():
                    checks.append({
                        "id": f"eee_{name}",
                        "title": f"{name}: Energy-Efficient Ethernet",
                        "ok": False,
                        "value": eee,
                        "hint": "Рекомендуется отключить EEE, если ПК не просыпается из выключенного состояния.",
                    })
            fast = data.get("fast_startup")
            checks.append({
                "id": "fast_startup",
                "title": "Windows Fast Startup (Быстрый запуск)",
                "ok": fast == 0,
                "value": "Выключен (оптимально для WoL)" if fast == 0 else "Включён (может блокировать WoL)",
                "hint": "Быстрый запуск Windows переводит ПК в гибридный сон S4, где многие сетевые карты отключают WoL.",
            })
        except Exception as exc:
            checks.append({"id": "err", "title": "Диагностика WoL", "ok": False, "value": str(exc), "hint": ""})
        return {"ok": True, "os": "windows", "checks": checks, "all_ok": bool(checks) and all(c["ok"] for c in checks)}

    if shutil.which("ethtool"):
        try:
            ifaces = [p.name for p in Path("/sys/class/net").iterdir() if p.name != "lo" and (p / "operstate").read_text().strip() == "up"]
            for iface in ifaces:
                out = subprocess.run(["ethtool", iface], capture_output=True, text=True, timeout=3).stdout
                m = re.search(r"Wake-on:\s*(\S+)", out)
                val = m.group(1) if m else "unknown"
                checks.append({
                    "id": f"wol_{iface}",
                    "title": f"{iface}: Wake-on-LAN",
                    "ok": "g" in val,
                    "value": f"Wake-on: {val}",
                    "hint": f"Выполните: sudo ethtool -s {iface} wol g",
                })
        except Exception as exc:
            checks.append({"id": "err", "title": "ethtool", "ok": False, "value": str(exc), "hint": ""})
    else:
        checks.append({"id": "ethtool", "title": "ethtool", "ok": False, "value": "Не установлен", "hint": "Установите ethtool для проверки WoL."})
    return {"ok": True, "os": "linux", "checks": checks, "all_ok": bool(checks) and all(c["ok"] for c in checks)}


def autofix_wol_windows() -> dict:
    """Request UAC elevation to enable Wake on Magic Packet and disable Fast Startup."""
    if os.name != "nt":
        return {"ok": False, "error": "Авто-исправление UAC доступно только в Windows."}
    ps = (
        "$adapters = Get-NetAdapter -Physical | Where-Object { $_.Status -eq 'Up' }; "
        "foreach ($a in $adapters) { "
        "  try { Set-NetAdapterPowerManagement -Name $a.Name -WakeOnMagicPacket Enabled -ErrorAction SilentlyContinue } catch {}; "
        "  try { Get-NetAdapterAdvancedProperty -Name $a.Name | Where-Object { $_.DisplayName -match 'Magic Packet|Wake on Magic' } | ForEach-Object { Set-NetAdapterAdvancedProperty -Name $a.Name -DisplayName $_.DisplayName -DisplayValue 'Enabled' -ErrorAction SilentlyContinue } } catch {}; "
        "}; "
        "Set-ItemProperty -Path 'HKLM:\\SYSTEM\\CurrentControlSet\\Control\\Session Manager\\Power' -Name HiberbootEnabled -Value 0 -ErrorAction SilentlyContinue"
    )
    rc = ctypes.windll.shell32.ShellExecuteW(None, "runas", "powershell.exe", f'-NoProfile -Command "{ps}"', None, 0)
    if rc <= 32:
        return {"ok": False, "error": "Запрос UAC отклонён пользователем."}
    return {"ok": True, "message": "✅ Запущено авто-исправление WoL и отключение Fast Startup (подтвердите UAC)"}


def _parse_ver(v: str) -> tuple[int, ...]:
    nums = re.findall(r"\d+", v or "")
    return tuple(int(x) for x in nums[:3]) if nums else (0, 0, 0)


def check_github_updates(repo: str = GITHUB_REPO, current_version: str = APP_VERSION) -> dict:
    """Query GitHub Releases API for the latest published version."""
    url = f"https://api.github.com/repos/{repo}/releases/latest"
    req = urllib.request.Request(
        url,
        headers={
            "Accept": "application/vnd.github+json",
            "User-Agent": f"PCPhoneRemote/{current_version}",
        },
    )
    try:
        with urllib.request.urlopen(req, timeout=6) as resp:
            data = json.loads(resp.read().decode("utf-8"))
        latest_tag = str(data.get("tag_name") or "").lstrip("vV")
        release_url = str(data.get("html_url") or f"https://github.com/{repo}/releases/latest")
        assets = data.get("assets") or []
        installer_url = ""
        sha256_sums_url = ""
        for a in assets:
            name = str(a.get("name") or "")
            dl = str(a.get("browser_download_url") or "")
            if name == "SHA256SUMS.txt":
                sha256_sums_url = dl
            elif not installer_url and ((os.name == "nt" and name.endswith(".exe")) or (os.name != "nt" and name.endswith(".run"))):
                installer_url = dl
        update_avail = _parse_ver(latest_tag) > _parse_ver(current_version)
        installer_name = ""
        for a in assets:
            n = str(a.get("name") or "")
            if (os.name == "nt" and n.endswith(".exe")) or (os.name != "nt" and n.endswith(".run")):
                installer_name = n
                break
        return {
            "ok": True,
            "current_version": current_version,
            "latest_version": latest_tag or current_version,
            "update_available": update_avail,
            "release_url": release_url,
            "installer_url": installer_url or release_url,
            "installer_name": installer_name,
            "sha256_sums_url": sha256_sums_url,
            "notes": str(data.get("body") or "")[:600],
        }
    except Exception as exc:
        return {
            "ok": False,
            "current_version": current_version,
            "latest_version": current_version,
            "update_available": False,
            "error": str(exc),
        }


def parse_sha256_sums(sums_text: str) -> dict[str, str]:
    """Parse standard `SHA256SUMS.txt` lines (`<64-hex>  <filename>`) into `{filename: hex64}`."""
    mapping: dict[str, str] = {}
    for raw_line in (sums_text or "").splitlines():
        line = raw_line.strip()
        if not line:
            continue
        m = re.match(r"^([0-9a-fA-F]{64})\s+\*?(.+)$", line)
        if m:
            fname = Path(m.group(2).strip()).name
            mapping[fname] = m.group(1).lower()
    return mapping


def apply_verified_github_update(
    repo: str = GITHUB_REPO,
    current_version: str = APP_VERSION,
    *,
    install_dir: Path | None = None,
    dry_run: bool = False,
) -> dict:
    """Download the latest GitHub Release installer, verify its SHA-256 against `SHA256SUMS.txt`, and launch silent update."""
    info = check_github_updates(repo=repo, current_version=current_version)
    if not info.get("ok"):
        return {"ok": False, "error": str(info.get("error") or "Update check failed")}
    if not info.get("update_available"):
        return {
            "ok": True,
            "updated": False,
            "current_version": current_version,
            "latest_version": info.get("latest_version", current_version),
            "message": f"Установлена актуальная версия v{current_version}",
        }

    installer_url = str(info.get("installer_url") or "")
    installer_name = str(info.get("installer_name") or "")
    sums_url = str(info.get("sha256_sums_url") or "")
    if not installer_name or not installer_url or not sums_url:
        return {
            "ok": False,
            "error": "В релизе отсутствует установочный пакет или файл подписей SHA256SUMS.txt",
        }

    headers = {"User-Agent": f"PCPhoneRemote/{current_version}"}
    try:
        req_sums = urllib.request.Request(sums_url, headers=headers)
        with urllib.request.urlopen(req_sums, timeout=10) as r_sums:
            sums_text = r_sums.read(262144).decode("utf-8", errors="replace")
    except Exception as exc:
        return {"ok": False, "error": f"Не удалось загрузить SHA256SUMS.txt: {exc}"}

    expected_sha = parse_sha256_sums(sums_text).get(installer_name, "")
    if len(expected_sha) != 64:
        return {"ok": False, "error": f"Хеш SHA-256 для {installer_name} не найден в SHA256SUMS.txt"}

    suffix = ".exe" if os.name == "nt" else ".run"
    fd, tmp_str = tempfile.mkstemp(prefix="pcpr-update-", suffix=suffix)
    os.close(fd)
    tmp_file = Path(tmp_str)
    hasher = hashlib.sha256()
    try:
        req_bin = urllib.request.Request(installer_url, headers=headers)
        with urllib.request.urlopen(req_bin, timeout=60) as r_bin, tmp_file.open("wb") as out_fh:
            while True:
                chunk = r_bin.read(262144)
                if not chunk:
                    break
                hasher.update(chunk)
                out_fh.write(chunk)
        actual_sha = hasher.hexdigest().lower()
        if not hmac.compare_digest(actual_sha, expected_sha):
            tmp_file.unlink(missing_ok=True)
            return {
                "ok": False,
                "error": f"Проверка SHA-256 не пройдена (ожидался {expected_sha[:12]}…, получен {actual_sha[:12]}…)",
            }

        if dry_run:
            tmp_file.unlink(missing_ok=True)
            return {
                "ok": True,
                "updated": True,
                "verified_sha256": actual_sha,
                "latest_version": info.get("latest_version"),
                "message": "SHA-256 проверен (dry-run)",
            }

        target_root = install_dir or Path(__file__).resolve().parent.parent
        if os.name == "nt":
            subprocess.Popen(
                [str(tmp_file), "--silent", "--dir", str(target_root)],
                creationflags=subprocess.CREATE_NO_WINDOW,
            )
        else:
            os.chmod(tmp_file, 0o755)
            subprocess.Popen(
                ["bash", str(tmp_file), "--silent", "--dir", str(target_root)],
                stdout=subprocess.DEVNULL,
                stderr=subprocess.DEVNULL,
                start_new_session=True,
            )
        return {
            "ok": True,
            "updated": True,
            "verified_sha256": actual_sha,
            "latest_version": info.get("latest_version"),
            "message": f"SHA-256 подтверждён ({actual_sha[:12]}…). Запущена установка v{info.get('latest_version')}.",
        }
    except Exception as exc:
        tmp_file.unlink(missing_ok=True)
        return {"ok": False, "error": f"Ошибка загрузки обновления: {exc}"}
