"""Lightweight virtual laser pointer overlay for Presenter Mode."""
from __future__ import annotations

import ctypes
import ctypes.wintypes as wintypes
import os
import shutil
import subprocess
import threading
import time

from screen_control import list_monitors

# Optional test hook: fn(active: bool, nx: float, ny: float, monitor_idx: int) -> dict
_LASER_BACKEND_HOOK = None


class _LaserPointerController:
    """Renders a topmost click-through translucent laser dot on Windows (pure Win32 ctypes)
    or moves the pointer gently on Linux fallback. Auto-hides after 2.5s of inactivity.
    """

    DOT_SIZE = 28

    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._hwnd = None
        self._thread: threading.Thread | None = None
        self._ready = threading.Event()
        self._last_active_ts: float = 0.0
        self._visible = False
        self._watchdog_running = False

    def _ensure_win32_window(self) -> int | None:
        if os.name != "nt":
            return None
        with self._lock:
            if self._hwnd:
                return self._hwnd
            if self._thread is None or not self._thread.is_alive():
                self._ready.clear()
                self._thread = threading.Thread(target=self._win32_loop, name="pcpr-laser-overlay", daemon=True)
                self._thread.start()
        self._ready.wait(timeout=2.0)
        return self._hwnd

    def _win32_loop(self) -> None:
        user32 = ctypes.windll.user32
        gdi32 = ctypes.windll.gdi32
        kernel32 = ctypes.windll.kernel32

        WS_POPUP = 0x80000000
        WS_EX_LAYERED = 0x00080000
        WS_EX_TRANSPARENT = 0x00000020
        WS_EX_TOPMOST = 0x00000008
        WS_EX_TOOLWINDOW = 0x00000080
        WS_EX_NOACTIVATE = 0x08000000
        LWA_COLORKEY = 0x00000001
        LWA_ALPHA = 0x00000002
        WM_PAINT = 0x000F
        WM_DESTROY = 0x0002

        WNDPROCTYPE = ctypes.WINFUNCTYPE(ctypes.c_ssize_t, wintypes.HWND, wintypes.UINT, wintypes.WPARAM, wintypes.LPARAM)

        class _PAINTSTRUCT(ctypes.Structure):
            _fields_ = [
                ("hdc", wintypes.HDC),
                ("fErase", wintypes.BOOL),
                ("rcPaint", wintypes.RECT),
                ("fRestore", wintypes.BOOL),
                ("fIncUpdate", wintypes.BOOL),
                ("rgbReserved", ctypes.c_byte * 32),
            ]

        class _WNDCLASSEXW(ctypes.Structure):
            _fields_ = [
                ("cbSize", wintypes.UINT),
                ("style", wintypes.UINT),
                ("lpfnWndProc", WNDPROCTYPE),
                ("cbClsExtra", ctypes.c_int),
                ("cbWndExtra", ctypes.c_int),
                ("hInstance", wintypes.HINSTANCE),
                ("hIcon", wintypes.HICON),
                ("hCursor", wintypes.HANDLE),
                ("hbrBackground", wintypes.HBRUSH),
                ("lpszMenuName", wintypes.LPCWSTR),
                ("lpszClassName", wintypes.LPCWSTR),
                ("hIconSm", wintypes.HICON),
            ]

        user32.DefWindowProcW.argtypes = [wintypes.HWND, wintypes.UINT, wintypes.WPARAM, wintypes.LPARAM]
        user32.DefWindowProcW.restype = ctypes.c_ssize_t
        user32.BeginPaint.argtypes = [wintypes.HWND, ctypes.POINTER(_PAINTSTRUCT)]
        user32.BeginPaint.restype = wintypes.HDC
        user32.EndPaint.argtypes = [wintypes.HWND, ctypes.POINTER(_PAINTSTRUCT)]
        user32.EndPaint.restype = wintypes.BOOL

        def _wnd_proc(hwnd, msg, wparam, lparam):
            if msg == WM_PAINT:
                ps = _PAINTSTRUCT()
                hdc = user32.BeginPaint(hwnd, ctypes.byref(ps))
                try:
                    # Fill with transparent black key color
                    black_brush = gdi32.CreateSolidBrush(0x000000)
                    rect = wintypes.RECT(0, 0, self.DOT_SIZE, self.DOT_SIZE)
                    user32.FillRect(hdc, ctypes.byref(rect), black_brush)
                    gdi32.DeleteObject(black_brush)
                    # Outer vivid coral/red laser ring (BGR: 0x004433FF -> #FF3344)
                    red_brush = gdi32.CreateSolidBrush(0x004433FF)
                    null_pen = gdi32.GetStockObject(8)
                    old_b = gdi32.SelectObject(hdc, red_brush)
                    old_p = gdi32.SelectObject(hdc, null_pen)
                    gdi32.Ellipse(hdc, 1, 1, self.DOT_SIZE - 1, self.DOT_SIZE - 1)
                    # Inner bright dot
                    white_brush = gdi32.CreateSolidBrush(0x00FFFFFF)
                    gdi32.SelectObject(hdc, white_brush)
                    gdi32.Ellipse(hdc, 9, 9, self.DOT_SIZE - 9, self.DOT_SIZE - 9)
                    gdi32.SelectObject(hdc, old_b)
                    gdi32.SelectObject(hdc, old_p)
                    gdi32.DeleteObject(red_brush)
                    gdi32.DeleteObject(white_brush)
                finally:
                    user32.EndPaint(hwnd, ctypes.byref(ps))
                return 0
            if msg == WM_DESTROY:
                user32.PostQuitMessage(0)
                return 0
            return user32.DefWindowProcW(hwnd, msg, wparam, lparam)

        self._wnd_proc_ref = WNDPROCTYPE(_wnd_proc)
        hinst = kernel32.GetModuleHandleW(None)
        cls_name = f"PCPRLaserOverlay_{os.getpid()}"
        wc = _WNDCLASSEXW()
        wc.cbSize = ctypes.sizeof(_WNDCLASSEXW)
        wc.lpfnWndProc = self._wnd_proc_ref
        wc.hInstance = hinst
        wc.lpszClassName = cls_name
        user32.RegisterClassExW(ctypes.byref(wc))

        ex_style = WS_EX_LAYERED | WS_EX_TRANSPARENT | WS_EX_TOPMOST | WS_EX_TOOLWINDOW | WS_EX_NOACTIVATE
        hwnd = user32.CreateWindowExW(
            ex_style, cls_name, "", WS_POPUP,
            0, 0, self.DOT_SIZE, self.DOT_SIZE,
            None, None, hinst, None,
        )
        if not hwnd:
            self._ready.set()
            return
        user32.SetLayeredWindowAttributes(hwnd, 0x000000, 238, LWA_COLORKEY | LWA_ALPHA)
        with self._lock:
            self._hwnd = hwnd
        self._ready.set()

        msg = wintypes.MSG()
        while user32.GetMessageW(ctypes.byref(msg), None, 0, 0) > 0:
            user32.TranslateMessage(ctypes.byref(msg))
            user32.DispatchMessageW(ctypes.byref(msg))

    def _start_watchdog(self) -> None:
        with self._lock:
            if self._watchdog_running:
                return
            self._watchdog_running = True

        def _watch() -> None:
            while True:
                time.sleep(0.5)
                with self._lock:
                    if not self._visible:
                        self._watchdog_running = False
                        return
                    stale = (time.monotonic() - self._last_active_ts) >= 2.5
                    hwnd = self._hwnd
                    if stale:
                        self._visible = False
                        self._watchdog_running = False
                if stale:
                    if os.name == "nt" and hwnd:
                        ctypes.windll.user32.ShowWindow(hwnd, 0)
                    return

        threading.Thread(target=_watch, name="pcpr-laser-watchdog", daemon=True).start()

    def update(self, active: bool, nx: float = 0.5, ny: float = 0.5, monitor_idx: int = 0) -> dict:
        nx_c = max(0.0, min(1.0, float(nx)))
        ny_c = max(0.0, min(1.0, float(ny)))
        if _LASER_BACKEND_HOOK is not None:
            return _LASER_BACKEND_HOOK(bool(active), nx_c, ny_c, int(monitor_idx))

        mons = list_monitors()
        mon = mons[max(0, min(len(mons) - 1, int(monitor_idx)))]
        tx = int(mon["left"] + nx_c * max(1, mon["width"] - 1))
        ty = int(mon["top"] + ny_c * max(1, mon["height"] - 1))

        if os.name == "nt":
            hwnd = self._ensure_win32_window()
            if not hwnd:
                return {"ok": False, "active": False, "x": tx, "y": ty}
            user32 = ctypes.windll.user32
            if not active:
                with self._lock:
                    self._visible = False
                user32.ShowWindow(hwnd, 0)  # SW_HIDE
                return {"ok": True, "active": False, "x": tx, "y": ty}
            HWND_TOPMOST = ctypes.c_void_p(-1)
            SWP_NOACTIVATE = 0x0010
            SWP_SHOWWINDOW = 0x0040
            half = self.DOT_SIZE // 2
            with self._lock:
                self._last_active_ts = time.monotonic()
                self._visible = True
            user32.SetWindowPos(hwnd, HWND_TOPMOST, tx - half, ty - half, self.DOT_SIZE, self.DOT_SIZE, SWP_NOACTIVATE | SWP_SHOWWINDOW)
            self._start_watchdog()
            return {"ok": True, "active": True, "x": tx, "y": ty}

        # Linux fallback: move cursor gently without clicking
        if active and shutil.which("xdotool"):
            subprocess.run(["xdotool", "mousemove", str(tx), str(ty)], capture_output=True, check=False, timeout=1.5)
        return {"ok": True, "active": bool(active), "x": tx, "y": ty}


_CONTROLLER = _LaserPointerController()


def update_laser(active: bool, nx: float = 0.5, ny: float = 0.5, monitor_idx: int = 0) -> dict:
    """Show, move, or hide the virtual laser pointer overlay on the selected monitor."""
    return _CONTROLLER.update(active=active, nx=nx, ny=ny, monitor_idx=monitor_idx)
