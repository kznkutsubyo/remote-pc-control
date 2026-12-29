"""Screen monitor enumeration, frame capture (MSS / ImageGrab / Wayland portal), and normalized coordinate tap."""
from __future__ import annotations

import ctypes
import hashlib
import io
import os
import time

try:
    import mss as _mss_mod
except ImportError:
    _mss_mod = None


def list_monitors() -> list[dict]:
    """Return physical display rectangles for monitor selection."""
    if os.name == "nt":
        monitors: list[dict] = []
        user32 = ctypes.windll.user32

        class _RECT(ctypes.Structure):
            _fields_ = [
                ("left", ctypes.c_long),
                ("top", ctypes.c_long),
                ("right", ctypes.c_long),
                ("bottom", ctypes.c_long),
            ]

        MonitorEnumProc = ctypes.WINFUNCTYPE(
            ctypes.c_int, ctypes.c_void_p, ctypes.c_void_p, ctypes.POINTER(_RECT), ctypes.c_ssize_t
        )
        user32.EnumDisplayMonitors.argtypes = [ctypes.c_void_p, ctypes.c_void_p, MonitorEnumProc, ctypes.c_ssize_t]
        user32.EnumDisplayMonitors.restype = ctypes.c_int

        def _cb(hmon, hdc, lprect, lparam):
            r = lprect.contents
            idx = len(monitors)
            monitors.append({
                "id": idx,
                "name": f"Monitor {idx + 1}",
                "left": int(r.left),
                "top": int(r.top),
                "right": int(r.right),
                "bottom": int(r.bottom),
                "width": max(1, int(r.right - r.left)),
                "height": max(1, int(r.bottom - r.top)),
            })
            return 1

        try:
            try:
                user32.SetProcessDPIAware()
            except Exception:
                pass
            user32.EnumDisplayMonitors(None, None, MonitorEnumProc(_cb), 0)
        except Exception:
            pass
        if monitors:
            return monitors
        w = int(user32.GetSystemMetrics(0) or 1920)
        h = int(user32.GetSystemMetrics(1) or 1080)
        return [{"id": 0, "name": "Monitor 1", "left": 0, "top": 0, "right": w, "bottom": h, "width": w, "height": h}]

    from linux_support import linux_list_monitors
    return linux_list_monitors()


def _grab_screen_rgb(mon: dict, all_monitors: list[dict]):
    """Grab an RGB PIL.Image for `mon`, preferring `mss` when installed for faster frame capture."""
    from PIL import Image, ImageGrab

    if _mss_mod is not None:
        try:
            region = {
                "left": int(mon["left"]),
                "top": int(mon["top"]),
                "width": max(1, int(mon["width"])),
                "height": max(1, int(mon["height"])),
            }
            with _mss_mod.mss() as sct:
                shot = sct.grab(region)
                return Image.frombytes("RGB", shot.size, shot.bgra, "raw", "BGRX")
        except Exception:
            pass

    if os.name == "nt":
        bbox = (mon["left"], mon["top"], mon["right"], mon["bottom"])
        try:
            img = ImageGrab.grab(bbox=bbox, all_screens=True)
        except Exception:
            img = ImageGrab.grab()
        return img.convert("RGB") if img.mode != "RGB" else img

    from linux_support import linux_capture_screen_rgb
    return linux_capture_screen_rgb(mon, monitor_idx=int(mon.get("id", 0)))


def capture_screen_frame(
    monitor_idx: int = 0,
    max_width: int = 960,
    quality: int = 60,
    *,
    fast_stream: bool = False,
    prev_hash: bytes | None = None,
    grab_fn=None,
) -> tuple[bytes, int, int, list[dict], bytes]:
    """Capture monitor frame, returning `(jpeg_bytes_or_empty_if_unchanged, w, h, monitors_meta, frame_hash)`."""
    from PIL import Image

    monitors = list_monitors()
    idx = max(0, min(int(monitor_idx or 0), len(monitors) - 1))
    mon = monitors[idx]
    max_w = max(240, min(1920, int(max_width or 960)))
    qual = max(25, min(90, int(quality or 60)))
    mon_meta = [
        {"id": m["id"], "name": m["name"], "width": m["width"], "height": m["height"]} for m in monitors
    ]

    actual_grab = grab_fn or _grab_screen_rgb
    img = actual_grab(mon, monitors)
    if img.width > max_w:
        ratio = max_w / float(img.width)
        resample = Image.Resampling.BILINEAR if hasattr(Image, "Resampling") else Image.BILINEAR
        img = img.resize((max_w, max(1, int(img.height * ratio))), resample)

    frame_hash = hashlib.blake2b(img.tobytes(), digest_size=12).digest()
    if prev_hash is not None and frame_hash == prev_hash:
        return b"", img.width, img.height, mon_meta, frame_hash

    buf = io.BytesIO()
    if fast_stream:
        img.save(buf, format="JPEG", quality=qual, optimize=False, subsampling=2)
    else:
        img.save(buf, format="JPEG", quality=qual, optimize=True)
    return buf.getvalue(), img.width, img.height, mon_meta, frame_hash


def capture_screen_jpeg(
    monitor_idx: int = 0,
    max_width: int = 960,
    quality: int = 60,
    *,
    fast_stream: bool = False,
    prev_hash: bytes | None = None,
    grab_fn=None,
) -> tuple[bytes, int, int, list[dict]]:
    """Capture the requested monitor as a resized JPEG byte stream."""
    jpeg, w, h, mons, _ = capture_screen_frame(
        monitor_idx=monitor_idx,
        max_width=max_width,
        quality=quality,
        fast_stream=fast_stream,
        prev_hash=prev_hash,
        grab_fn=grab_fn,
    )
    return jpeg, w, h, mons


def tap_screen(nx: float, ny: float, monitor_idx: int = 0, button: str = "left", run_desktop_fn=None) -> dict:
    """Click at normalized (nx, ny) coordinates in [0.0, 1.0] on the given monitor."""
    nx_c = max(0.0, min(1.0, float(nx)))
    ny_c = max(0.0, min(1.0, float(ny)))
    monitors = list_monitors()
    idx = max(0, min(int(monitor_idx or 0), len(monitors) - 1))
    mon = monitors[idx]
    abs_x = int(mon["left"] + nx_c * max(1, mon["width"] - 1))
    abs_y = int(mon["top"] + ny_c * max(1, mon["height"] - 1))
    btn = button if button in {"left", "right", "double"} else "left"

    if os.name == "nt":
        def _do() -> None:
            user32 = ctypes.windll.user32
            try:
                user32.SetProcessDPIAware()
            except Exception:
                pass
            user32.SetCursorPos(abs_x, abs_y)
            time.sleep(0.02)
            if btn == "right":
                user32.mouse_event(0x0008, 0, 0, 0, 0)
                user32.mouse_event(0x0010, 0, 0, 0, 0)
            elif btn == "double":
                for _ in range(2):
                    user32.mouse_event(0x0002, 0, 0, 0, 0)
                    user32.mouse_event(0x0004, 0, 0, 0, 0)
            else:
                user32.mouse_event(0x0002, 0, 0, 0, 0)
                user32.mouse_event(0x0004, 0, 0, 0, 0)
        if run_desktop_fn:
            run_desktop_fn(_do)
        else:
            _do()
    else:
        from linux_support import linux_tap_screen
        if not linux_tap_screen(nx_c, ny_c, mon, monitor_idx=idx, button=btn):
            raise RuntimeError("Enable xdg-desktop-portal RemoteDesktop or install ydotool/xdotool for Linux screen tap")

    return {"sent": True, "x": abs_x, "y": abs_y, "button": btn, "monitor": idx}
