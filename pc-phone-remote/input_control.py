"""Live Unicode keyboard typing, allowlisted hotkeys, and OS clipboard synchronization."""
from __future__ import annotations

import ctypes
import ctypes.wintypes as wintypes
import os
import shutil
import subprocess
import time

MAX_CLIPBOARD_BYTES = 65536
MAX_TYPE_CHARS = 2000

HOTKEYS: dict[str, tuple[list[int], str]] = {
    "alt_tab": ([0x12, 0x09], "alt+Tab"),
    "win_d": ([0x5B, 0x44], "super+d"),
    "win_e": ([0x5B, 0x45], "super+e"),
    "win_l": ([0x5B, 0x4C], "super+l"),
    "alt_f4": ([0x12, 0x73], "alt+F4"),
    "ctrl_shift_esc": ([0x11, 0x10, 0x1B], "ctrl+shift+Escape"),
    "ctrl_c": ([0x11, 0x43], "ctrl+c"),
    "ctrl_v": ([0x11, 0x56], "ctrl+v"),
    "ctrl_x": ([0x11, 0x58], "ctrl+x"),
    "ctrl_z": ([0x11, 0x5A], "ctrl+z"),
    "ctrl_a": ([0x11, 0x41], "ctrl+a"),
    "ctrl_s": ([0x11, 0x53], "ctrl+s"),
    "ctrl_w": ([0x11, 0x57], "ctrl+w"),
    "ctrl_t": ([0x11, 0x54], "ctrl+t"),
    "ctrl_tab": ([0x11, 0x09], "ctrl+Tab"),
    "switch_lang": ([0x12, 0x10], "alt+Shift_L"),
    "enter": ([0x0D], "Return"),
    "backspace": ([0x08], "BackSpace"),
    "tab": ([0x09], "Tab"),
    "esc": ([0x1B], "Escape"),
    "f5": ([0x74], "F5"),
    "f11": ([0x7A], "F11"),
    "print_screen": ([0x2C], "Print"),
}


def type_unicode_text(text: str, run_desktop_fn=None) -> dict:
    """Type arbitrary Unicode text (Cyrillic, Latin, symbols) into the focused window."""
    if not isinstance(text, str) or not text:
        raise ValueError("Text is required")
    if len(text) > MAX_TYPE_CHARS:
        raise ValueError(f"Text exceeds {MAX_TYPE_CHARS} characters")

    if os.name == "nt":
        class _KEYBDINPUT(ctypes.Structure):
            _fields_ = [
                ("wVk", wintypes.WORD),
                ("wScan", wintypes.WORD),
                ("dwFlags", wintypes.DWORD),
                ("time", wintypes.DWORD),
                ("dwExtraInfo", ctypes.c_size_t),
            ]

        class _MOUSEINPUT(ctypes.Structure):
            _fields_ = [
                ("dx", wintypes.LONG),
                ("dy", wintypes.LONG),
                ("mouseData", wintypes.DWORD),
                ("dwFlags", wintypes.DWORD),
                ("time", wintypes.DWORD),
                ("dwExtraInfo", ctypes.c_size_t),
            ]

        class _INPUTUNION(ctypes.Union):
            _fields_ = [("mi", _MOUSEINPUT), ("ki", _KEYBDINPUT)]

        class _INPUT(ctypes.Structure):
            _fields_ = [("type", wintypes.DWORD), ("u", _INPUTUNION)]

        INPUT_KEYBOARD = 1
        KEYEVENTF_KEYUP = 0x0002
        KEYEVENTF_UNICODE = 0x0004

        def _send() -> None:
            user32 = ctypes.windll.user32
            user32.SendInput.argtypes = [wintypes.UINT, ctypes.c_void_p, ctypes.c_int]
            user32.SendInput.restype = wintypes.UINT
            events: list[_INPUT] = []
            for ch in text:
                if ch == "\r":
                    continue
                if ch == "\n":
                    for fl in (0, KEYEVENTF_KEYUP):
                        inp = _INPUT(type=INPUT_KEYBOARD)
                        inp.u.ki.wVk = 0x0D
                        inp.u.ki.dwFlags = fl
                        events.append(inp)
                    continue
                utf16 = ch.encode("utf-16-le")
                for i in range(0, len(utf16), 2):
                    code_unit = int.from_bytes(utf16[i:i + 2], "little")
                    for fl in (KEYEVENTF_UNICODE, KEYEVENTF_UNICODE | KEYEVENTF_KEYUP):
                        inp = _INPUT(type=INPUT_KEYBOARD)
                        inp.u.ki.wVk = 0
                        inp.u.ki.wScan = code_unit
                        inp.u.ki.dwFlags = fl
                        events.append(inp)
            if events:
                arr = (_INPUT * len(events))(*events)
                user32.SendInput(len(events), ctypes.byref(arr), ctypes.sizeof(_INPUT))

        if run_desktop_fn:
            run_desktop_fn(_send)
        else:
            _send()
        return {"sent": True, "length": len(text)}

    from linux_support import linux_type_text
    if not linux_type_text(text):
        raise RuntimeError("Enable xdg-desktop-portal RemoteDesktop or install wtype/xdotool for Linux text typing")
    return {"sent": True, "length": len(text)}


def send_hotkey(hotkey: str, run_desktop_fn=None) -> dict:
    """Send an allowlisted keyboard shortcut to the focused PC desktop."""
    if not isinstance(hotkey, str) or hotkey not in HOTKEYS:
        raise ValueError(f"Unsupported hotkey: {hotkey}")
    vk_seq, linux_combo = HOTKEYS[hotkey]
    if os.name == "nt":
        def _send() -> None:
            user32 = ctypes.windll.user32
            for vk in vk_seq:
                user32.keybd_event(vk, 0, 0, 0)
            time.sleep(0.025)
            for vk in reversed(vk_seq):
                user32.keybd_event(vk, 0, 2, 0)
        if run_desktop_fn:
            run_desktop_fn(_send)
        else:
            _send()
        return {"sent": True, "hotkey": hotkey}

    from linux_support import linux_send_hotkey
    if linux_send_hotkey(linux_combo):
        return {"sent": True, "hotkey": hotkey}
    raise RuntimeError("Enable xdg-desktop-portal RemoteDesktop or install wtype/xdotool for Linux hotkeys")


def get_clipboard_text() -> str:
    """Read current Unicode text from the OS clipboard."""
    if os.name == "nt":
        CF_UNICODETEXT = 13
        user32 = ctypes.windll.user32
        kernel32 = ctypes.windll.kernel32
        user32.OpenClipboard.argtypes = [ctypes.c_void_p]
        user32.OpenClipboard.restype = ctypes.c_int
        user32.CloseClipboard.argtypes = []
        user32.CloseClipboard.restype = ctypes.c_int
        user32.IsClipboardFormatAvailable.argtypes = [wintypes.UINT]
        user32.IsClipboardFormatAvailable.restype = ctypes.c_int
        user32.GetClipboardData.argtypes = [wintypes.UINT]
        user32.GetClipboardData.restype = ctypes.c_void_p
        kernel32.GlobalLock.argtypes = [ctypes.c_void_p]
        kernel32.GlobalLock.restype = ctypes.c_void_p
        kernel32.GlobalUnlock.argtypes = [ctypes.c_void_p]
        kernel32.GlobalUnlock.restype = ctypes.c_int

        for _ in range(5):
            if user32.OpenClipboard(None):
                try:
                    if not user32.IsClipboardFormatAvailable(CF_UNICODETEXT):
                        return ""
                    handle = user32.GetClipboardData(CF_UNICODETEXT)
                    if not handle:
                        return ""
                    ptr = kernel32.GlobalLock(handle)
                    if not ptr:
                        return ""
                    try:
                        text = ctypes.wstring_at(ptr)
                        encoded = text.encode("utf-8")
                        if len(encoded) > MAX_CLIPBOARD_BYTES:
                            text = encoded[:MAX_CLIPBOARD_BYTES].decode("utf-8", errors="ignore")
                        return text
                    finally:
                        kernel32.GlobalUnlock(handle)
                finally:
                    user32.CloseClipboard()
            time.sleep(0.04)
        return ""

    for cmd in (["wl-paste", "--no-newline"], ["xclip", "-o", "-selection", "clipboard"], ["xsel", "-ob"]):
        if shutil.which(cmd[0]):
            res = subprocess.run(cmd, capture_output=True, timeout=3)
            if res.returncode == 0:
                return res.stdout[:MAX_CLIPBOARD_BYTES].decode("utf-8", errors="replace")
    return ""


def set_clipboard_text(text: str) -> dict:
    """Write Unicode text directly to the OS clipboard."""
    if not isinstance(text, str) or len(text.encode("utf-8")) > MAX_CLIPBOARD_BYTES:
        raise ValueError("Clipboard text limit is 64 KiB")

    if os.name == "nt":
        CF_UNICODETEXT = 13
        GMEM_MOVEABLE = 0x0002
        user32 = ctypes.windll.user32
        kernel32 = ctypes.windll.kernel32
        user32.OpenClipboard.argtypes = [ctypes.c_void_p]
        user32.OpenClipboard.restype = ctypes.c_int
        user32.EmptyClipboard.argtypes = []
        user32.EmptyClipboard.restype = ctypes.c_int
        user32.CloseClipboard.argtypes = []
        user32.CloseClipboard.restype = ctypes.c_int
        kernel32.GlobalAlloc.argtypes = [wintypes.UINT, ctypes.c_size_t]
        kernel32.GlobalAlloc.restype = ctypes.c_void_p
        kernel32.GlobalLock.argtypes = [ctypes.c_void_p]
        kernel32.GlobalLock.restype = ctypes.c_void_p
        kernel32.GlobalUnlock.argtypes = [ctypes.c_void_p]
        kernel32.GlobalUnlock.restype = ctypes.c_int
        user32.SetClipboardData.argtypes = [wintypes.UINT, ctypes.c_void_p]
        user32.SetClipboardData.restype = ctypes.c_void_p

        raw = (text + "\0").encode("utf-16-le")
        for _ in range(5):
            if user32.OpenClipboard(None):
                try:
                    user32.EmptyClipboard()
                    hmem = kernel32.GlobalAlloc(GMEM_MOVEABLE, len(raw))
                    if not hmem:
                        raise RuntimeError("GlobalAlloc failed")
                    ptr = kernel32.GlobalLock(hmem)
                    ctypes.memmove(ptr, raw, len(raw))
                    kernel32.GlobalUnlock(hmem)
                    if not user32.SetClipboardData(CF_UNICODETEXT, hmem):
                        raise RuntimeError("SetClipboardData failed")
                    return {"saved": True, "length": len(text)}
                finally:
                    user32.CloseClipboard()
            time.sleep(0.04)
        raise RuntimeError("Clipboard is busy")

    for cmd in (["wl-copy"], ["xclip", "-selection", "clipboard"], ["xsel", "-ib"]):
        if shutil.which(cmd[0]):
            res = subprocess.run(cmd, input=text.encode("utf-8"), capture_output=True, timeout=3)
            if res.returncode == 0:
                return {"saved": True, "length": len(text)}
    raise RuntimeError("Install wl-clipboard, xclip, or xsel for Linux clipboard sync")
