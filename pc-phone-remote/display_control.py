"""Display brightness (WMI, dxva2 DDC/CI, brightnessctl, sysfs), monitor profiles, refresh rate, Night Light, and screen-off."""
from __future__ import annotations

import ctypes
import ctypes.wintypes as wintypes
import os
import re
import shutil
import subprocess
from pathlib import Path


def _windows_ddc_brightness(new_level: int | None = None) -> int | None:
    """Query or set external monitor brightness via Windows dxva2 DDC/CI."""
    try:
        user32 = ctypes.windll.user32
        dxva2 = ctypes.windll.dxva2

        class _PHYSICAL_MONITOR(ctypes.Structure):
            _fields_ = [("hPhysicalMonitor", ctypes.c_void_p), ("szPhysicalMonitorDescription", ctypes.c_wchar * 128)]

        dxva2.GetNumberOfPhysicalMonitorsFromHMONITOR.argtypes = [ctypes.c_void_p, ctypes.POINTER(wintypes.DWORD)]
        dxva2.GetNumberOfPhysicalMonitorsFromHMONITOR.restype = ctypes.c_int
        dxva2.GetPhysicalMonitorsFromHMONITOR.argtypes = [ctypes.c_void_p, wintypes.DWORD, ctypes.c_void_p]
        dxva2.GetPhysicalMonitorsFromHMONITOR.restype = ctypes.c_int
        dxva2.GetMonitorBrightness.argtypes = [ctypes.c_void_p, ctypes.POINTER(wintypes.DWORD), ctypes.POINTER(wintypes.DWORD), ctypes.POINTER(wintypes.DWORD)]
        dxva2.GetMonitorBrightness.restype = ctypes.c_int
        dxva2.SetMonitorBrightness.argtypes = [ctypes.c_void_p, wintypes.DWORD]
        dxva2.SetMonitorBrightness.restype = ctypes.c_int
        dxva2.DestroyPhysicalMonitors.argtypes = [wintypes.DWORD, ctypes.c_void_p]
        dxva2.DestroyPhysicalMonitors.restype = ctypes.c_int

        hmonitors: list[int] = []
        MonitorEnumProc = ctypes.WINFUNCTYPE(ctypes.c_int, ctypes.c_void_p, ctypes.c_void_p, ctypes.c_void_p, ctypes.c_ssize_t)
        user32.EnumDisplayMonitors.argtypes = [ctypes.c_void_p, ctypes.c_void_p, MonitorEnumProc, ctypes.c_ssize_t]
        user32.EnumDisplayMonitors.restype = ctypes.c_int

        def _cb(hmon, hdc, lprect, lparam):
            if hmon:
                hmonitors.append(int(hmon))
            return 1

        user32.EnumDisplayMonitors(None, None, MonitorEnumProc(_cb), 0)
        result_pct: int | None = None
        for hmon in hmonitors:
            cnt = wintypes.DWORD(0)
            if not dxva2.GetNumberOfPhysicalMonitorsFromHMONITOR(ctypes.c_void_p(hmon), ctypes.byref(cnt)) or cnt.value == 0:
                continue
            arr = (_PHYSICAL_MONITOR * cnt.value)()
            if not dxva2.GetPhysicalMonitorsFromHMONITOR(ctypes.c_void_p(hmon), cnt.value, ctypes.byref(arr)):
                continue
            try:
                for i in range(cnt.value):
                    hp = arr[i].hPhysicalMonitor
                    mn, cur, mx = wintypes.DWORD(0), wintypes.DWORD(0), wintypes.DWORD(100)
                    if dxva2.GetMonitorBrightness(hp, ctypes.byref(mn), ctypes.byref(cur), ctypes.byref(mx)):
                        span = max(1, mx.value - mn.value)
                        if new_level is not None:
                            target = int(mn.value + (max(0, min(100, new_level)) / 100.0) * span)
                            dxva2.SetMonitorBrightness(hp, target)
                            result_pct = max(0, min(100, new_level))
                        elif result_pct is None:
                            result_pct = round(((cur.value - mn.value) / float(span)) * 100.0)
            finally:
                dxva2.DestroyPhysicalMonitors(cnt.value, ctypes.byref(arr))
        return result_pct
    except Exception:
        return None


def get_display_brightness() -> dict:
    """Return current screen brightness (0..100) or supported=False if unavailable."""
    if os.name == "nt":
        try:
            res = subprocess.run(
                ["powershell", "-NoProfile", "-Command", "(Get-CimInstance -Namespace root/WMI -ClassName WmiMonitorBrightness -ErrorAction SilentlyContinue | Select-Object -First 1 -ExpandProperty CurrentBrightness)"],
                capture_output=True, text=True, timeout=3, creationflags=subprocess.CREATE_NO_WINDOW,
            )
            txt = res.stdout.strip()
            if txt.isdigit():
                return {"supported": True, "brightness": int(txt), "method": "wmi"}
        except Exception:
            pass
        ddc = _windows_ddc_brightness(None)
        if ddc is not None:
            return {"supported": True, "brightness": ddc, "method": "ddc"}
        return {"supported": False, "brightness": None, "method": "none"}

    if shutil.which("brightnessctl"):
        cur = subprocess.run(["brightnessctl", "g"], capture_output=True, text=True, timeout=2).stdout.strip()
        mx = subprocess.run(["brightnessctl", "m"], capture_output=True, text=True, timeout=2).stdout.strip()
        if cur.isdigit() and mx.isdigit() and int(mx) > 0:
            return {"supported": True, "brightness": round(int(cur) * 100 / int(mx)), "method": "brightnessctl"}
    for bl in Path("/sys/class/backlight").glob("*"):
        try:
            cur_v = int((bl / "brightness").read_text().strip())
            max_v = int((bl / "max_brightness").read_text().strip())
            if max_v > 0:
                return {"supported": True, "brightness": round(cur_v * 100 / max_v), "method": "sysfs"}
        except Exception:
            continue
    return {"supported": False, "brightness": None, "method": "none"}


def set_display_brightness(level: int) -> dict:
    """Set display brightness between 0 and 100."""
    lvl = max(0, min(100, int(level)))
    if os.name == "nt":
        wmi_ok = False
        try:
            res = subprocess.run(
                ["powershell", "-NoProfile", "-Command", f"$m = Get-CimInstance -Namespace root/WMI -ClassName WmiMonitorBrightnessMethods -ErrorAction SilentlyContinue; if ($m) {{ $m | Invoke-CimMethod -MethodName WmiSetBrightness -Arguments @{{Timeout=1; Brightness={lvl}}} | Out-Null; 'OK' }}"],
                capture_output=True, text=True, timeout=4, creationflags=subprocess.CREATE_NO_WINDOW,
            )
            wmi_ok = "OK" in res.stdout
        except Exception:
            pass
        ddc_val = _windows_ddc_brightness(lvl)
        if wmi_ok or ddc_val is not None:
            return {"updated": True, "brightness": lvl}
        raise RuntimeError("Monitor does not support WMI or DDC/CI brightness control")

    if shutil.which("brightnessctl"):
        res = subprocess.run(["brightnessctl", "set", f"{lvl}%"], capture_output=True, timeout=3)
        if res.returncode == 0:
            return {"updated": True, "brightness": lvl}
    raise RuntimeError("Install brightnessctl for Linux brightness control")


def turn_display_off(run_desktop_fn=None) -> dict:
    """Turn off monitors without putting the PC to sleep."""
    if os.name == "nt":
        def _off() -> None:
            user32 = ctypes.windll.user32
            user32.SendNotifyMessageW.argtypes = [ctypes.c_void_p, wintypes.UINT, ctypes.c_size_t, ctypes.c_ssize_t]
            user32.SendNotifyMessageW(0xFFFF, 0x0112, 0xF170, 2)
        if run_desktop_fn:
            run_desktop_fn(_off)
        else:
            _off()
        return {"sent": True, "display_off": True}

    for cmd in (["xset", "dpms", "force", "off"], ["wlopm", "--off", "*"]):
        if shutil.which(cmd[0]):
            subprocess.run(cmd, capture_output=True, check=False, timeout=3)
            return {"sent": True, "display_off": True}
    raise RuntimeError("Install xset or wlopm to turn off Linux display")


MONITOR_PROFILES = {"primary", "duplicate", "extend", "second_only"}


def set_monitor_profile(profile: str) -> dict:
    """Switch multi-monitor layout profile (primary, duplicate, extend, second_only)."""
    prof = str(profile or "").strip().lower()
    if prof not in MONITOR_PROFILES:
        raise ValueError(f"Unsupported monitor profile: {prof}")
    if os.name == "nt":
        flag_map = {
            "primary": "/internal",
            "duplicate": "/clone",
            "extend": "/extend",
            "second_only": "/external",
        }
        res = subprocess.run(
            ["DisplaySwitch.exe", flag_map[prof]],
            capture_output=True,
            timeout=5,
            check=False,
            creationflags=subprocess.CREATE_NO_WINDOW,
        )
        return {"ok": res.returncode == 0, "profile": prof, "method": "DisplaySwitch"}

    if shutil.which("xrandr"):
        q = subprocess.run(["xrandr", "--query"], capture_output=True, text=True, timeout=4, check=False).stdout
        outs = re.findall(r"^(\S+)\s+connected", q, flags=re.MULTILINE)
        if not outs:
            raise RuntimeError("No connected displays found via xrandr")
        p0 = outs[0]
        if prof == "primary" or len(outs) == 1:
            cmd = ["xrandr", "--output", p0, "--auto", "--primary"]
            for other in outs[1:]:
                cmd.extend(["--output", other, "--off"])
        elif prof == "second_only":
            cmd = ["xrandr", "--output", outs[1], "--auto", "--primary", "--output", p0, "--off"]
        elif prof == "duplicate":
            cmd = ["xrandr", "--output", p0, "--auto", "--primary", "--output", outs[1], "--auto", "--same-as", p0]
        else:
            cmd = ["xrandr", "--output", p0, "--auto", "--primary", "--output", outs[1], "--auto", "--right-of", p0]
        subprocess.run(cmd, capture_output=True, timeout=4, check=False)
        return {"ok": True, "profile": prof, "method": "xrandr"}
    raise RuntimeError("Install xrandr for Linux monitor profile switching")


def set_night_light(enabled: bool, warmth: int = 65) -> dict:
    """Toggle warm Night Light color temperature via gamma ramp (Windows) or gsettings/sct (Linux)."""
    w = max(20, min(100, int(warmth if warmth is not None else 65)))
    on = bool(enabled)
    if os.name == "nt":
        user32 = ctypes.windll.user32
        gdi32 = ctypes.windll.gdi32
        user32.GetDC.argtypes = [ctypes.c_void_p]
        user32.GetDC.restype = ctypes.c_void_p
        user32.ReleaseDC.argtypes = [ctypes.c_void_p, ctypes.c_void_p]
        gdi32.SetDeviceGammaRamp.argtypes = [ctypes.c_void_p, ctypes.c_void_p]
        gdi32.SetDeviceGammaRamp.restype = ctypes.c_int

        ramp = (wintypes.WORD * (256 * 3))()
        if not on:
            r_scale, g_scale, b_scale = 1.0, 1.0, 1.0
        else:
            t = (w - 20) / 80.0
            r_scale = 1.0
            g_scale = 0.93 - (0.11 * t)
            b_scale = 0.85 - (0.23 * t)
        for i in range(256):
            base = i * 257
            ramp[i] = min(65535, int(base * r_scale))
            ramp[256 + i] = min(65535, int(base * g_scale))
            ramp[512 + i] = min(65535, int(base * b_scale))

        hdc = user32.GetDC(None)
        if not hdc:
            return {"ok": True, "enabled": on, "warmth": w, "method": "unsupported"}
        try:
            rc = gdi32.SetDeviceGammaRamp(hdc, ctypes.byref(ramp))
            return {"ok": True, "enabled": on, "warmth": w, "method": "gamma" if rc else "unsupported"}
        finally:
            user32.ReleaseDC(None, hdc)

    if shutil.which("gsettings"):
        res = subprocess.run(
            ["gsettings", "set", "org.gnome.settings-daemon.plugins.color", "night-light-enabled", "true" if on else "false"],
            capture_output=True, timeout=3, check=False,
        )
        if res.returncode == 0:
            return {"ok": True, "enabled": on, "warmth": w, "method": "gsettings"}
    if shutil.which("sct"):
        temp = 6500 if not on else int(5200 - ((w - 20) / 80.0) * 1600)
        subprocess.run(["sct", str(temp)], capture_output=True, timeout=3, check=False)
        return {"ok": True, "enabled": on, "warmth": w, "method": "sct"}
    return {"ok": False, "enabled": on, "warmth": w, "method": "unsupported"}


class _DEVMODEW(ctypes.Structure):
    _fields_ = [
        ("dmDeviceName", ctypes.c_wchar * 32),
        ("dmSpecVersion", wintypes.WORD),
        ("dmDriverVersion", wintypes.WORD),
        ("dmSize", wintypes.WORD),
        ("dmDriverExtra", wintypes.WORD),
        ("dmFields", wintypes.DWORD),
        ("dmPositionX", wintypes.LONG),
        ("dmPositionY", wintypes.LONG),
        ("dmDisplayOrientation", wintypes.DWORD),
        ("dmDisplayFixedOutput", wintypes.DWORD),
        ("dmColor", ctypes.c_short),
        ("dmDuplex", ctypes.c_short),
        ("dmYResolution", ctypes.c_short),
        ("dmTTOption", ctypes.c_short),
        ("dmCollate", ctypes.c_short),
        ("dmFormName", ctypes.c_wchar * 32),
        ("dmLogPixels", wintypes.WORD),
        ("dmBitsPerPel", wintypes.DWORD),
        ("dmPelsWidth", wintypes.DWORD),
        ("dmPelsHeight", wintypes.DWORD),
        ("dmDisplayFlags", wintypes.DWORD),
        ("dmDisplayFrequency", wintypes.DWORD),
        ("dmICMMethod", wintypes.DWORD),
        ("dmICMIntent", wintypes.DWORD),
        ("dmMediaType", wintypes.DWORD),
        ("dmDitherType", wintypes.DWORD),
        ("dmReserved1", wintypes.DWORD),
        ("dmReserved2", wintypes.DWORD),
        ("dmPanningWidth", wintypes.DWORD),
        ("dmPanningHeight", wintypes.DWORD),
    ]


def list_display_modes() -> dict:
    """List current resolution & available refresh rates for the primary display."""
    if os.name == "nt":
        user32 = ctypes.windll.user32
        dm = _DEVMODEW()
        dm.dmSize = ctypes.sizeof(_DEVMODEW)
        if not user32.EnumDisplaySettingsW(None, -1, ctypes.byref(dm)):
            return {"ok": False, "width": 0, "height": 0, "current_hz": 0, "rates": []}
        cur_w, cur_h, cur_bpp, cur_hz = int(dm.dmPelsWidth), int(dm.dmPelsHeight), int(dm.dmBitsPerPel), int(dm.dmDisplayFrequency)
        rates: set[int] = {cur_hz} if cur_hz > 0 else set()
        for idx in range(512):
            probe = _DEVMODEW()
            probe.dmSize = ctypes.sizeof(_DEVMODEW)
            if not user32.EnumDisplaySettingsW(None, idx, ctypes.byref(probe)):
                break
            if int(probe.dmPelsWidth) == cur_w and int(probe.dmPelsHeight) == cur_h and int(probe.dmBitsPerPel) == cur_bpp:
                hz = int(probe.dmDisplayFrequency)
                if 24 <= hz <= 540:
                    rates.add(hz)
        return {"ok": True, "width": cur_w, "height": cur_h, "current_hz": cur_hz, "rates": sorted(rates)}

    if shutil.which("xrandr"):
        q = subprocess.run(["xrandr", "--query"], capture_output=True, text=True, timeout=4, check=False).stdout
        rates_l: set[int] = set()
        cur_hz_l = 0
        cur_w_l, cur_h_l = 0, 0
        in_primary = False
        for line in q.splitlines():
            if " connected" in line:
                in_primary = "primary" in line or not cur_w_l
                continue
            if in_primary and line.startswith("   "):
                if "*" in line:
                    m_res = re.search(r"(\d+)x(\d+)", line)
                    if m_res:
                        cur_w_l, cur_h_l = int(m_res.group(1)), int(m_res.group(2))
                    for m_r in re.finditer(r"(\d+(?:\.\d+)?)(\*|\+)*", line.split()[1:] and " ".join(line.split()[1:]) or ""):
                        hz_v = round(float(m_r.group(1)))
                        if 24 <= hz_v <= 540:
                            rates_l.add(hz_v)
                            if "*" in (m_r.group(2) or ""):
                                cur_hz_l = hz_v
                    break
        return {"ok": bool(cur_w_l), "width": cur_w_l, "height": cur_h_l, "current_hz": cur_hz_l, "rates": sorted(rates_l)}
    return {"ok": False, "width": 0, "height": 0, "current_hz": 0, "rates": []}


def set_display_refresh_rate(hz: int) -> dict:
    """Switch the primary display refresh rate while keeping resolution unchanged."""
    target_hz = int(hz)
    if not 24 <= target_hz <= 540:
        raise ValueError("Refresh rate must be between 24 and 540 Hz")
    if os.name == "nt":
        user32 = ctypes.windll.user32
        dm = _DEVMODEW()
        dm.dmSize = ctypes.sizeof(_DEVMODEW)
        if not user32.EnumDisplaySettingsW(None, -1, ctypes.byref(dm)):
            raise RuntimeError("Could not read current display mode")
        DM_DISPLAYFREQUENCY = 0x00400000
        dm.dmFields = DM_DISPLAYFREQUENCY
        dm.dmDisplayFrequency = target_hz
        rc = user32.ChangeDisplaySettingsW(ctypes.byref(dm), 0)
        if rc != 0:
            raise RuntimeError(f"Windows rejected {target_hz} Hz (code {rc})")
        return {"ok": True, "current_hz": target_hz}

    if shutil.which("xrandr"):
        q = subprocess.run(["xrandr", "--query"], capture_output=True, text=True, timeout=4, check=False).stdout
        outs = re.findall(r"^(\S+)\s+connected", q, flags=re.MULTILINE)
        if not outs:
            raise RuntimeError("No connected display found")
        res = subprocess.run(["xrandr", "--output", outs[0], "--rate", str(target_hz)], capture_output=True, timeout=4, check=False)
        if res.returncode != 0:
            raise RuntimeError(f"xrandr rejected {target_hz} Hz")
        return {"ok": True, "current_hz": target_hz}
    raise RuntimeError("Install xrandr to change Linux refresh rate")
