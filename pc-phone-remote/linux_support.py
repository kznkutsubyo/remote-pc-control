"""Cross-distribution Linux backend for audio, media, power, touchpad, scenes, Stream Deck & logind unlock."""
from __future__ import annotations

import getpass
import json
import os
import re
import secrets
import shutil
import subprocess
import sys
import tempfile
import threading
import time
from pathlib import Path
from urllib.parse import unquote, urlparse

try:
    import grp
except ImportError:
    grp = None  # type: ignore[assignment]


def is_linux() -> bool:
    """Return True when running on Linux (or POSIX)."""
    return sys.platform.startswith("linux") or os.name != "nt"


def linux_session_type() -> str:
    """Return normalized desktop session type: 'wayland', 'x11', 'windows', or 'headless'."""
    if os.name == "nt":
        return "windows"
    st = os.environ.get("XDG_SESSION_TYPE", "").strip().lower()
    if st in {"wayland", "x11", "tty", "mir"}:
        return st
    if os.environ.get("WAYLAND_DISPLAY", "").strip():
        return "wayland"
    if os.environ.get("DISPLAY", "").strip():
        return "x11"
    return "headless"


def is_wayland_session() -> bool:
    """Return True when the active Linux desktop session runs on Wayland."""
    return os.name != "nt" and linux_session_type() == "wayland"


def linux_desktop_environment() -> str:
    """Return active desktop environment / compositor name (e.g. 'GNOME', 'KDE', 'Sway', 'Hyprland')."""
    if os.name == "nt":
        return "Windows"
    raw = (
        os.environ.get("XDG_CURRENT_DESKTOP")
        or os.environ.get("DESKTOP_SESSION")
        or os.environ.get("GDMSESSION")
        or ""
    ).strip()
    if raw:
        return raw
    if os.environ.get("HYPRLAND_INSTANCE_SIGNATURE"):
        return "Hyprland"
    if os.environ.get("SWAYSOCK"):
        return "Sway"
    return "Linux"


# ---------------------------------------------------------------------------
# xdg-desktop-portal (ScreenCast + RemoteDesktop + Screenshot) Wayland Backend
# ---------------------------------------------------------------------------
_PORTAL_DEST = "org.freedesktop.portal.Desktop"
_PORTAL_PATH = "/org/freedesktop/portal/desktop"
_PORTAL_RD_IFACE = "org.freedesktop.portal.RemoteDesktop"
_PORTAL_SC_IFACE = "org.freedesktop.portal.ScreenCast"
_PORTAL_SS_IFACE = "org.freedesktop.portal.Screenshot"
_PORTAL_REQ_IFACE = "org.freedesktop.portal.Request"

_EVDEV_BTN_LEFT = 0x110   # 272
_EVDEV_BTN_RIGHT = 0x111  # 273

_XKB_KEYSYMS: dict[str, int] = {
    "space": 0x0020,
    "return": 0xFF0D,
    "enter": 0xFF0D,
    "backspace": 0xFF08,
    "tab": 0xFF09,
    "escape": 0xFF1B,
    "esc": 0xFF1B,
    "left": 0xFF51,
    "up": 0xFF52,
    "right": 0xFF53,
    "down": 0xFF54,
    "prior": 0xFF55,
    "page_up": 0xFF55,
    "next": 0xFF56,
    "page_down": 0xFF56,
    "f5": 0xFFC2,
    "f11": 0xFFC8,
    "print": 0xFF61,
    "print_screen": 0xFF61,
    "alt": 0xFFE9,
    "alt_l": 0xFFE9,
    "ctrl": 0xFFE3,
    "control_l": 0xFFE3,
    "shift": 0xFFE1,
    "shift_l": 0xFFE1,
    "shift_r": 0xFFE2,
    "super": 0xFFEB,
    "super_l": 0xFFEB,
}


def _char_to_xkb_keysym(ch: str) -> int:
    """Translate a single Unicode character into an X11/XKB keysym value."""
    if ch == "\n":
        return 0xFF0D
    if ch == "\t":
        return 0xFF09
    cp = ord(ch)
    if 0x20 <= cp <= 0xFF:
        return cp
    if cp >= 0x100:
        return 0x01000000 + cp
    return 0


def _portal_token_path() -> Path:
    cfg_root = Path(os.environ.get("XDG_CONFIG_HOME") or (Path.home() / ".config"))
    return cfg_root / "pc-phone-remote" / "portal_restore_token"


def _load_portal_restore_token() -> str:
    p = _portal_token_path()
    try:
        if p.exists():
            return p.read_text("utf-8").strip()
    except OSError:
        pass
    return ""


def _save_portal_restore_token(token: str) -> None:
    if not token:
        return
    p = _portal_token_path()
    try:
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(token.strip(), "utf-8")
        try:
            os.chmod(p, 0o600)
        except OSError:
            pass
    except OSError:
        pass


def portal_capabilities() -> dict:
    """Probe session DBus for `xdg-desktop-portal` RemoteDesktop, ScreenCast, and Screenshot support."""
    info = {
        "available": False,
        "remote_desktop": False,
        "screencast": False,
        "screenshot": False,
        "dbus_python": False,
        "gdbus": shutil.which("gdbus") is not None,
        "gstreamer_pipewire": shutil.which("gst-launch-1.0") is not None,
        "restore_token_saved": bool(_load_portal_restore_token()),
    }
    if os.name == "nt":
        return info
    try:
        import dbus  # type: ignore[import-not-found]
        info["dbus_python"] = True
    except ImportError:
        dbus = None  # type: ignore[assignment]

    if info["gdbus"]:
        rd = _run_ok([
            "gdbus", "call", "--session",
            "--dest", _PORTAL_DEST,
            "--object-path", _PORTAL_PATH,
            "--method", "org.freedesktop.DBus.Properties.Get",
            _PORTAL_RD_IFACE, "version",
        ], timeout=2.0)
        sc = _run_ok([
            "gdbus", "call", "--session",
            "--dest", _PORTAL_DEST,
            "--object-path", _PORTAL_PATH,
            "--method", "org.freedesktop.DBus.Properties.Get",
            _PORTAL_SC_IFACE, "version",
        ], timeout=2.0)
        ss = _run_ok([
            "gdbus", "call", "--session",
            "--dest", _PORTAL_DEST,
            "--object-path", _PORTAL_PATH,
            "--method", "org.freedesktop.DBus.Properties.Get",
            _PORTAL_SS_IFACE, "version",
        ], timeout=2.0)
        info["remote_desktop"] = rd is not None
        info["screencast"] = sc is not None
        info["screenshot"] = ss is not None
        info["available"] = bool(rd or sc or ss)
    elif dbus is not None:
        try:
            bus = dbus.SessionBus()
            proxy = bus.get_object(_PORTAL_DEST, _PORTAL_PATH)
            props = dbus.Interface(proxy, "org.freedesktop.DBus.Properties")
            for key, iface in (
                ("remote_desktop", _PORTAL_RD_IFACE),
                ("screencast", _PORTAL_SC_IFACE),
                ("screenshot", _PORTAL_SS_IFACE),
            ):
                try:
                    props.Get(iface, "version")
                    info[key] = True
                    info["available"] = True
                except Exception:
                    pass
        except Exception:
            pass
    return info


class WaylandPortalBackend:
    """Thread-safe xdg-desktop-portal RemoteDesktop + ScreenCast session manager.

    Uses `dbus-python` + `GLib` when installed (supporting combined ScreenCast PipeWire FD
    and RemoteDesktop input), or falls back to `gdbus` CLI calls over the user session bus.
    """

    def __init__(self) -> None:
        self._lock = threading.RLock()
        self.session_handle: str = ""
        self.streams: list[dict] = []
        self.pipewire_fd: int | None = None
        self._dbus_bus = None
        self._rd_iface = None
        self._sc_iface = None
        self._last_init_fail_ts: float = 0.0

    def reset(self) -> None:
        with self._lock:
            if self.pipewire_fd is not None:
                try:
                    os.close(self.pipewire_fd)
                except OSError:
                    pass
            self.pipewire_fd = None
            self.session_handle = ""
            self.streams = []
            self._rd_iface = None
            self._sc_iface = None

    def _sender_token(self, unique_name: str) -> str:
        return unique_name.lstrip(":").replace(".", "_")

    def _gdbus_portal_request(self, method_fqn: str, args: list[str], handle_token: str, timeout: float = 15.0) -> tuple[int, str]:
        """Invoke an xdg-desktop-portal Request-returning method via `gdbus` and wait for `Response`."""
        if not shutil.which("gdbus"):
            return 2, ""
        # Start a short-lived signal monitor for our handle_token before issuing the call
        mon_cmd = [
            "gdbus", "monitor", "--session",
            "--dest", _PORTAL_DEST,
        ]
        try:
            mon = subprocess.Popen(
                mon_cmd,
                stdout=subprocess.PIPE,
                stderr=subprocess.DEVNULL,
                text=True,
            )
        except OSError:
            return 2, ""
        try:
            call_cmd = [
                "gdbus", "call", "--session",
                "--dest", _PORTAL_DEST,
                "--object-path", _PORTAL_PATH,
                "--method", method_fqn,
                *args,
            ]
            res = _run_ok(call_cmd, timeout=4.0)
            if res is None:
                return 2, ""
            deadline = time.monotonic() + timeout
            collected: list[str] = []
            assert mon.stdout is not None
            import select
            while time.monotonic() < deadline:
                ready, _, _ = select.select([mon.stdout], [], [], 0.25)
                if not ready:
                    continue
                line = mon.stdout.readline()
                if not line:
                    break
                if handle_token in line and f"{_PORTAL_REQ_IFACE}.Response" in line:
                    collected.append(line)
                    break
            if not collected:
                return 2, ""
            sig_line = collected[0]
            m_code = re.search(r"Response\s*\(\s*(?:uint32\s+)?(\d+)\s*,", sig_line)
            code = int(m_code.group(1)) if m_code else 2
            return code, sig_line
        finally:
            try:
                mon.terminate()
                mon.wait(timeout=1.0)
            except Exception:
                try:
                    mon.kill()
                except Exception:
                    pass

    def ensure_session(self, *, with_screencast: bool = False) -> bool:
        """Ensure an active RemoteDesktop (and optionally ScreenCast) portal session."""
        if os.name == "nt":
            return False
        with self._lock:
            if self.session_handle and (not with_screencast or self.streams):
                return True
            # Avoid hammering user consent dialogs if denied/unavailable in the last 12s
            if time.monotonic() - self._last_init_fail_ts < 12.0:
                return False

            if self._init_via_dbus_python(with_screencast=with_screencast):
                return True
            if self._init_via_gdbus(with_screencast=with_screencast):
                return True

            self._last_init_fail_ts = time.monotonic()
            return False

    def _init_via_dbus_python(self, *, with_screencast: bool) -> bool:
        try:
            import dbus  # type: ignore[import-not-found]
            from dbus.mainloop.glib import DBusGMainLoop  # type: ignore[import-not-found]
            from gi.repository import GLib  # type: ignore[import-not-found]
        except ImportError:
            return False

        try:
            DBusGMainLoop(set_as_default=True)
            bus = dbus.SessionBus()
            portal = bus.get_object(_PORTAL_DEST, _PORTAL_PATH)
            rd = dbus.Interface(portal, _PORTAL_RD_IFACE)
            sc = dbus.Interface(portal, _PORTAL_SC_IFACE)
            sender = self._sender_token(str(bus.get_unique_name()))

            def _call_req(fn, *call_args, token: str, wait_sec: int = 20):
                req_path = f"/org/freedesktop/portal/desktop/request/{sender}/{token}"
                box: dict = {"code": 2, "results": {}}
                loop = GLib.MainLoop()

                def _on_resp(response, results):
                    box["code"] = int(response)
                    box["results"] = dict(results or {})
                    if loop.is_running():
                        loop.quit()

                sig = bus.add_signal_receiver(
                    _on_resp,
                    signal_name="Response",
                    dbus_interface=_PORTAL_REQ_IFACE,
                    bus_name=_PORTAL_DEST,
                    path=req_path,
                )
                timer_id = GLib.timeout_add_seconds(wait_sec, lambda: (loop.quit() if loop.is_running() else None) or False)
                try:
                    fn(*call_args)
                    loop.run()
                finally:
                    try:
                        GLib.source_remove(timer_id)
                    except Exception:
                        pass
                    try:
                        sig.remove()
                    except Exception:
                        pass
                return box["code"], box["results"]

            sess_tok = f"pcpr_s_{secrets.token_hex(4)}"
            t1 = f"pcpr_r_{secrets.token_hex(4)}"
            code, res1 = _call_req(
                rd.CreateSession,
                dbus.Dictionary({"handle_token": t1, "session_handle_token": sess_tok}, signature="sv"),
                token=t1,
                wait_sec=8,
            )
            if code != 0:
                return False
            sess_handle = str(res1.get("session_handle") or f"/org/freedesktop/portal/desktop/session/{sender}/{sess_tok}")

            t2 = f"pcpr_r_{secrets.token_hex(4)}"
            sel_opts: dict = {
                "handle_token": t2,
                "types": dbus.UInt32(3),  # KEYBOARD | POINTER
                "persist_mode": dbus.UInt32(2),
            }
            saved_tok = _load_portal_restore_token()
            if saved_tok:
                sel_opts["restore_token"] = saved_tok
            code2, _ = _call_req(
                rd.SelectDevices,
                dbus.ObjectPath(sess_handle),
                dbus.Dictionary(sel_opts, signature="sv"),
                token=t2,
                wait_sec=8,
            )
            if code2 != 0:
                return False

            if with_screencast:
                t_sc = f"pcpr_r_{secrets.token_hex(4)}"
                sc_opts = {
                    "handle_token": t_sc,
                    "types": dbus.UInt32(1),  # MONITOR
                    "multiple": dbus.Boolean(True),
                    "cursor_mode": dbus.UInt32(2),  # EMBEDDED
                }
                _call_req(
                    sc.SelectSources,
                    dbus.ObjectPath(sess_handle),
                    dbus.Dictionary(sc_opts, signature="sv"),
                    token=t_sc,
                    wait_sec=8,
                )

            t3 = f"pcpr_r_{secrets.token_hex(4)}"
            code3, res3 = _call_req(
                rd.Start,
                dbus.ObjectPath(sess_handle),
                "",
                dbus.Dictionary({"handle_token": t3}, signature="sv"),
                token=t3,
                wait_sec=25,
            )
            if code3 != 0:
                return False

            new_tok = str(res3.get("restore_token") or "")
            if new_tok:
                _save_portal_restore_token(new_tok)

            parsed_streams: list[dict] = []
            raw_streams = res3.get("streams") or []
            for idx, entry in enumerate(raw_streams):
                try:
                    node_id = int(entry[0])
                    props = dict(entry[1] or {})
                    pos = props.get("position") or (0, 0)
                    sz = props.get("size") or (1920, 1080)
                    w = max(1, int(sz[0]))
                    h = max(1, int(sz[1]))
                    lx = int(pos[0])
                    ty = int(pos[1])
                    parsed_streams.append({
                        "id": idx,
                        "node_id": node_id,
                        "name": f"Wayland Display {idx + 1}",
                        "left": lx,
                        "top": ty,
                        "right": lx + w,
                        "bottom": ty + h,
                        "width": w,
                        "height": h,
                    })
                except Exception:
                    continue

            pw_fd: int | None = None
            if parsed_streams:
                try:
                    dbus_fd = sc.OpenPipeWireRemote(dbus.ObjectPath(sess_handle), dbus.Dictionary({}, signature="sv"))
                    pw_fd = int(dbus_fd.take())
                except Exception:
                    pw_fd = None

            self._dbus_bus = bus
            self._rd_iface = rd
            self._sc_iface = sc
            self.session_handle = sess_handle
            self.streams = parsed_streams
            self.pipewire_fd = pw_fd
            return True
        except Exception:
            return False

    def _init_via_gdbus(self, *, with_screencast: bool) -> bool:
        if not shutil.which("gdbus"):
            return False
        sess_tok = f"pcpr_s_{secrets.token_hex(4)}"
        t1 = f"pcpr_r_{secrets.token_hex(4)}"
        code1, sig1 = self._gdbus_portal_request(
            f"{_PORTAL_RD_IFACE}.CreateSession",
            [f"{{'handle_token': <'{t1}'>, 'session_handle_token': <'{sess_tok}'>}}"],
            handle_token=t1,
            timeout=6.0,
        )
        if code1 != 0:
            return False
        m_sh = re.search(r"(/org/freedesktop/portal/desktop/session/[^\s'\"<>]+)", sig1)
        if not m_sh:
            return False
        sess_handle = m_sh.group(1)

        t2 = f"pcpr_r_{secrets.token_hex(4)}"
        saved_tok = _load_portal_restore_token()
        restore_kv = f", 'restore_token': <'{saved_tok}'>" if saved_tok and re.fullmatch(r"[A-Za-z0-9_\-]+", saved_tok) else ""
        code2, _ = self._gdbus_portal_request(
            f"{_PORTAL_RD_IFACE}.SelectDevices",
            [
                sess_handle,
                f"{{'handle_token': <'{t2}'>, 'types': <uint32 3>, 'persist_mode': <uint32 2>{restore_kv}}}",
            ],
            handle_token=t2,
            timeout=6.0,
        )
        if code2 != 0:
            return False

        if with_screencast:
            t_sc = f"pcpr_r_{secrets.token_hex(4)}"
            self._gdbus_portal_request(
                f"{_PORTAL_SC_IFACE}.SelectSources",
                [
                    sess_handle,
                    f"{{'handle_token': <'{t_sc}'>, 'types': <uint32 1>, 'multiple': <true>, 'cursor_mode': <uint32 2>}}",
                ],
                handle_token=t_sc,
                timeout=6.0,
            )

        t3 = f"pcpr_r_{secrets.token_hex(4)}"
        code3, sig3 = self._gdbus_portal_request(
            f"{_PORTAL_RD_IFACE}.Start",
            [sess_handle, "", f"{{'handle_token': <'{t3}'>}}"],
            handle_token=t3,
            timeout=22.0,
        )
        if code3 != 0:
            return False

        m_rt = re.search(r"'restore_token':\s*<'([^']+)'>", sig3)
        if m_rt:
            _save_portal_restore_token(m_rt.group(1))

        parsed_streams: list[dict] = []
        for idx, m_node in enumerate(re.finditer(r"\((?:uint32\s+)?(\d+),\s*\{([^}]*)\}\)", sig3)):
            node_id = int(m_node.group(1))
            meta_txt = m_node.group(2)
            m_sz = re.search(r"'size':\s*<\(\s*(\d+)\s*,\s*(\d+)\s*\)>", meta_txt)
            w = int(m_sz.group(1)) if m_sz else 1920
            h = int(m_sz.group(2)) if m_sz else 1080
            parsed_streams.append({
                "id": idx,
                "node_id": node_id,
                "name": f"Wayland Display {idx + 1}",
                "left": 0,
                "top": 0,
                "right": w,
                "bottom": h,
                "width": w,
                "height": h,
            })

        self.session_handle = sess_handle
        self.streams = parsed_streams
        return True

    def _call_rd(self, method: str, dbus_args: tuple, gdbus_args: list[str]) -> bool:
        with self._lock:
            if not self.ensure_session(with_screencast=False):
                return False
            sh = self.session_handle
            if self._rd_iface is not None:
                try:
                    import dbus  # type: ignore[import-not-found]
                    fn = getattr(self._rd_iface, method)
                    fn(dbus.ObjectPath(sh), dbus.Dictionary({}, signature="sv"), *dbus_args)
                    return True
                except Exception:
                    self.reset()
                    return False
            res = _run_ok([
                "gdbus", "call", "--session",
                "--dest", _PORTAL_DEST,
                "--object-path", _PORTAL_PATH,
                "--method", f"{_PORTAL_RD_IFACE}.{method}",
                sh, "{}", *gdbus_args,
            ], timeout=3.0)
            if res is None:
                self.reset()
                return False
            return True

    def move_relative(self, dx: float, dy: float) -> bool:
        return self._call_rd("NotifyPointerMotion", (float(dx), float(dy)), [str(float(dx)), str(float(dy))])

    def tap_absolute(self, nx: float, ny: float, monitor_idx: int = 0, button: str = "left") -> bool:
        with self._lock:
            if not self.ensure_session(with_screencast=True) or not self.streams:
                return False
            idx = max(0, min(int(monitor_idx or 0), len(self.streams) - 1))
            st = self.streams[idx]
            node_id = int(st["node_id"])
            px = max(0.0, min(float(st["width"] - 1), float(nx) * max(1, st["width"] - 1)))
            py = max(0.0, min(float(st["height"] - 1), float(ny) * max(1, st["height"] - 1)))
            sh = self.session_handle
            moved = False
            if self._rd_iface is not None:
                try:
                    import dbus  # type: ignore[import-not-found]
                    self._rd_iface.NotifyPointerMotionAbsolute(
                        dbus.ObjectPath(sh),
                        dbus.Dictionary({}, signature="sv"),
                        dbus.UInt32(node_id),
                        float(px),
                        float(py),
                    )
                    moved = True
                except Exception:
                    moved = False
            if not moved:
                res = _run_ok([
                    "gdbus", "call", "--session",
                    "--dest", _PORTAL_DEST,
                    "--object-path", _PORTAL_PATH,
                    "--method", f"{_PORTAL_RD_IFACE}.NotifyPointerMotionAbsolute",
                    sh, "{}", f"uint32 {node_id}", str(float(px)), str(float(py)),
                ], timeout=3.0)
                moved = res is not None
            if not moved:
                return False
            return self.click(button)

    def click(self, button: str = "left") -> bool:
        code = _EVDEV_BTN_RIGHT if button == "right" else _EVDEV_BTN_LEFT
        repeats = 2 if button == "double" else 1
        for _ in range(repeats):
            if not self._call_rd("NotifyPointerButton", (int(code), 1), [str(code), "uint32 1"]):
                return False
            if not self._call_rd("NotifyPointerButton", (int(code), 0), [str(code), "uint32 0"]):
                return False
        return True

    def scroll(self, steps: int) -> bool:
        # Discrete scroll: positive steps -> scroll down in portal axis 0 (vertical)
        portal_steps = -int(steps)
        return self._call_rd(
            "NotifyPointerAxisDiscrete",
            (0, portal_steps),
            ["uint32 0", str(portal_steps)],
        )

    def send_keysym(self, keysym: int) -> bool:
        if keysym <= 0:
            return False
        if not self._call_rd("NotifyKeyboardKeysym", (int(keysym), 1), [str(int(keysym)), "uint32 1"]):
            return False
        return self._call_rd("NotifyKeyboardKeysym", (int(keysym), 0), [str(int(keysym)), "uint32 0"])

    def send_combo(self, combo: str) -> bool:
        """Press and release a '+'-separated XKB combo such as 'alt+Tab' or 'ctrl+shift+Escape'."""
        parts = [p.strip() for p in combo.split("+") if p.strip()]
        if not parts:
            return False
        syms: list[int] = []
        for p in parts:
            low = p.lower()
            if low in _XKB_KEYSYMS:
                syms.append(_XKB_KEYSYMS[low])
            elif len(p) == 1:
                syms.append(_char_to_xkb_keysym(p.lower()))
            else:
                return False
        if any(s <= 0 for s in syms):
            return False
        for s in syms:
            if not self._call_rd("NotifyKeyboardKeysym", (s, 1), [str(s), "uint32 1"]):
                return False
        time.sleep(0.02)
        for s in reversed(syms):
            self._call_rd("NotifyKeyboardKeysym", (s, 0), [str(s), "uint32 0"])
        return True

    def type_text(self, text: str) -> bool:
        for ch in text:
            if ch == "\r":
                continue
            sym = _char_to_xkb_keysym(ch)
            if sym and not self.send_keysym(sym):
                return False
        return True

    def grab_screencast_frame(self, monitor_idx: int = 0):
        """Capture one RGB PIL.Image from the active ScreenCast PipeWire stream when available."""
        from PIL import Image

        with self._lock:
            if not self.ensure_session(with_screencast=True) or not self.streams:
                return None
            idx = max(0, min(int(monitor_idx or 0), len(self.streams) - 1))
            node_id = int(self.streams[idx]["node_id"])
            pw_fd = self.pipewire_fd

        if not shutil.which("gst-launch-1.0"):
            return None

        with tempfile.NamedTemporaryFile(suffix=".jpg", delete=False) as tf:
            tmp_jpg = Path(tf.name)
        try:
            src_args = ["pipewiresrc", f"path={node_id}", "num-buffers=1"]
            pass_fds: tuple[int, ...] = ()
            if pw_fd is not None:
                src_args.insert(1, f"fd={pw_fd}")
                pass_fds = (pw_fd,)
            cmd = [
                "gst-launch-1.0", "-q",
                *src_args,
                "!", "videoconvert",
                "!", "jpegenc", "quality=85",
                "!", "filesink", f"location={tmp_jpg}",
            ]
            res = subprocess.run(
                cmd,
                capture_output=True,
                timeout=3.5,
                check=False,
                pass_fds=pass_fds,
            )
            if res.returncode == 0 and tmp_jpg.exists() and tmp_jpg.stat().st_size > 0:
                with Image.open(tmp_jpg) as opened:
                    return opened.convert("RGB")
        except Exception:
            pass
        finally:
            try:
                tmp_jpg.unlink(missing_ok=True)
            except OSError:
                pass
        return None


_PORTAL_BACKEND = WaylandPortalBackend()


def get_wayland_portal() -> WaylandPortalBackend:
    return _PORTAL_BACKEND


def portal_screenshot_rgb():
    """Capture non-interactive desktop screenshot via `org.freedesktop.portal.Screenshot`."""
    from PIL import Image

    if os.name == "nt" or not shutil.which("gdbus"):
        return None
    tok = f"pcpr_ss_{secrets.token_hex(4)}"
    code, sig = _PORTAL_BACKEND._gdbus_portal_request(
        f"{_PORTAL_SS_IFACE}.Screenshot",
        ["", f"{{'handle_token': <'{tok}'>, 'interactive': <false>}}"],
        handle_token=tok,
        timeout=5.0,
    )
    if code != 0:
        return None
    m_uri = re.search(r"'uri':\s*<'(file://[^']+)'>", sig)
    if not m_uri:
        return None
    file_path = Path(unquote(urlparse(m_uri.group(1)).path))
    if not file_path.exists():
        return None
    try:
        with Image.open(file_path) as opened:
            return opened.convert("RGB")
    except Exception:
        return None
    finally:
        try:
            file_path.unlink(missing_ok=True)
        except OSError:
            pass


def linux_list_monitors() -> list[dict]:
    """Enumerate monitors on Linux across Wayland (portal, wlr-randr, swaymsg, kscreen-doctor) and X11 (xrandr)."""
    if is_wayland_session():
        if _PORTAL_BACKEND.streams:
            return [dict(s) for s in _PORTAL_BACKEND.streams]

        sway = _run_ok(["swaymsg", "-t", "get_outputs", "-r"], timeout=2.0)
        if sway:
            try:
                outs = json.loads(sway.stdout)
                mons = []
                for o in outs:
                    if not o.get("active", True):
                        continue
                    rect = o.get("rect") or {}
                    w = max(1, int(rect.get("width") or 1920))
                    h = max(1, int(rect.get("height") or 1080))
                    lx = int(rect.get("x") or 0)
                    ty = int(rect.get("y") or 0)
                    idx = len(mons)
                    mons.append({
                        "id": idx,
                        "name": str(o.get("name") or f"Display {idx + 1}"),
                        "left": lx,
                        "top": ty,
                        "right": lx + w,
                        "bottom": ty + h,
                        "width": w,
                        "height": h,
                    })
                if mons:
                    return mons
            except Exception:
                pass

        wlr = _run_ok(["wlr-randr"], timeout=2.0)
        if wlr:
            mons = []
            cur_name = ""
            cur_w, cur_h, cur_x, cur_y = 0, 0, 0, 0
            for line in wlr.stdout.splitlines():
                if line and not line[0].isspace():
                    if cur_name and cur_w > 0 and cur_h > 0:
                        idx = len(mons)
                        mons.append({
                            "id": idx,
                            "name": cur_name,
                            "left": cur_x,
                            "top": cur_y,
                            "right": cur_x + cur_w,
                            "bottom": cur_y + cur_h,
                            "width": cur_w,
                            "height": cur_h,
                        })
                    cur_name = line.split()[0]
                    cur_w, cur_h, cur_x, cur_y = 0, 0, 0, 0
                else:
                    m_res = re.search(r"(\d+)x(\d+)\s+px.*current", line)
                    if m_res:
                        cur_w, cur_h = int(m_res.group(1)), int(m_res.group(2))
                    m_pos = re.search(r"Position:\s*(-?\d+),(-?\d+)", line)
                    if m_pos:
                        cur_x, cur_y = int(m_pos.group(1)), int(m_pos.group(2))
            if cur_name and cur_w > 0 and cur_h > 0:
                idx = len(mons)
                mons.append({
                    "id": idx,
                    "name": cur_name,
                    "left": cur_x,
                    "top": cur_y,
                    "right": cur_x + cur_w,
                    "bottom": cur_y + cur_h,
                    "width": cur_w,
                    "height": cur_h,
                })
            if mons:
                return mons

        ksc = _run_ok(["kscreen-doctor", "-j"], timeout=2.0)
        if ksc:
            try:
                data = json.loads(ksc.stdout)
                mons = []
                for o in data.get("outputs") or []:
                    if not o.get("enabled", True):
                        continue
                    pos = o.get("pos") or {}
                    sz = o.get("size") or {}
                    w = max(1, int(sz.get("width") or 1920))
                    h = max(1, int(sz.get("height") or 1080))
                    lx = int(pos.get("x") or 0)
                    ty = int(pos.get("y") or 0)
                    idx = len(mons)
                    mons.append({
                        "id": idx,
                        "name": str(o.get("name") or f"Display {idx + 1}"),
                        "left": lx,
                        "top": ty,
                        "right": lx + w,
                        "bottom": ty + h,
                        "width": w,
                        "height": h,
                    })
                if mons:
                    return mons
            except Exception:
                pass

    w, h = 1920, 1080
    xr = _run_ok(["xrandr", "--current"], timeout=2.0)
    if xr:
        mons = []
        for m_con in re.finditer(r"^(\S+)\s+connected(?:\s+primary)?\s+(\d+)x(\d+)\+(-?\d+)\+(-?\d+)", xr.stdout, flags=re.MULTILINE):
            idx = len(mons)
            mw, mh = int(m_con.group(2)), int(m_con.group(3))
            lx, ty = int(m_con.group(4)), int(m_con.group(5))
            mons.append({
                "id": idx,
                "name": m_con.group(1),
                "left": lx,
                "top": ty,
                "right": lx + mw,
                "bottom": ty + mh,
                "width": mw,
                "height": mh,
            })
        if mons:
            return mons
        m_cur = re.search(r"current\s+(\d+)\s*x\s*(\d+)", xr.stdout)
        if m_cur:
            w, h = int(m_cur.group(1)), int(m_cur.group(2))
    return [{"id": 0, "name": "Display 1", "left": 0, "top": 0, "right": w, "bottom": h, "width": w, "height": h}]


def linux_capture_screen_rgb(mon: dict, monitor_idx: int = 0):
    """Capture an RGB PIL.Image on Linux, prioritizing Wayland ScreenCast / grim / portal on Wayland."""
    from PIL import Image

    wayland = is_wayland_session()
    if wayland:
        pw_img = _PORTAL_BACKEND.grab_screencast_frame(monitor_idx=monitor_idx)
        if pw_img is not None:
            return pw_img

    with tempfile.NamedTemporaryFile(suffix=".png", delete=False) as tf:
        tmp_path = Path(tf.name)

    geom = f"{mon['left']},{mon['top']} {mon['width']}x{mon['height']}"
    candidates: list[list[str]] = []
    if wayland:
        candidates.extend([
            ["grim", "-g", geom, str(tmp_path)],
            ["grim", str(tmp_path)],
            ["spectacle", "-b", "-n", "-o", str(tmp_path)],
            ["gnome-screenshot", "-f", str(tmp_path)],
        ])
    else:
        candidates.extend([
            ["scrot", "-o", str(tmp_path)],
            ["grim", str(tmp_path)],
            ["gnome-screenshot", "-f", str(tmp_path)],
            ["spectacle", "-b", "-n", "-o", str(tmp_path)],
        ])

    img = None
    try:
        for cmd in candidates:
            if shutil.which(cmd[0]):
                res = subprocess.run(cmd, capture_output=True, timeout=5, check=False)
                if res.returncode == 0 and tmp_path.exists() and tmp_path.stat().st_size > 0:
                    with Image.open(tmp_path) as opened:
                        img = opened.convert("RGB")
                    break
        if img is None and wayland:
            img = portal_screenshot_rgb()
    finally:
        try:
            tmp_path.unlink(missing_ok=True)
        except OSError:
            pass

    if img is None:
        raise RuntimeError(
            "Install xdg-desktop-portal + PipeWire (GStreamer), grim, spectacle, or gnome-screenshot for Linux screen capture"
        )
    return img


def linux_tap_screen(nx: float, ny: float, mon: dict, monitor_idx: int = 0, button: str = "left") -> bool:
    """Tap normalized coordinates `(nx, ny)` on Linux Wayland (via RemoteDesktop portal / ydotool) or X11 (`xdotool`)."""
    abs_x = int(mon["left"] + nx * max(1, mon["width"] - 1))
    abs_y = int(mon["top"] + ny * max(1, mon["height"] - 1))
    if is_wayland_session():
        if _PORTAL_BACKEND.tap_absolute(nx, ny, monitor_idx=monitor_idx, button=button):
            return True
        if shutil.which("ydotool"):
            _run_ok(["ydotool", "mousemove", "--absolute", "-x", str(abs_x), "-y", str(abs_y)])
            if button == "right":
                return _run_ok(["ydotool", "click", "0xC1"]) is not None
            if button == "double":
                _run_ok(["ydotool", "click", "0xC0"])
                return _run_ok(["ydotool", "click", "0xC0"]) is not None
            return _run_ok(["ydotool", "click", "0xC0"]) is not None

    if shutil.which("xdotool"):
        subprocess.run(["xdotool", "mousemove", "--", str(abs_x), str(abs_y)], capture_output=True, check=False)
        if button == "right":
            subprocess.run(["xdotool", "click", "3"], capture_output=True, check=False)
        elif button == "double":
            subprocess.run(["xdotool", "click", "--repeat", "2", "1"], capture_output=True, check=False)
        else:
            subprocess.run(["xdotool", "click", "1"], capture_output=True, check=False)
        return True
    return False


def linux_type_text(text: str) -> bool:
    """Type Unicode text on Linux Wayland (`wtype` or `RemoteDesktop` portal) or X11 (`xdotool`)."""
    if is_wayland_session():
        if shutil.which("wtype"):
            res = subprocess.run(["wtype", "--", text], capture_output=True, check=False, timeout=5)
            if res.returncode == 0:
                return True
        if _PORTAL_BACKEND.type_text(text):
            return True
    if shutil.which("wtype"):
        res = subprocess.run(["wtype", "--", text], capture_output=True, check=False, timeout=5)
        if res.returncode == 0:
            return True
    if shutil.which("xdotool"):
        res = subprocess.run(["xdotool", "type", "--clearmodifiers", "--delay", "10", "--", text], capture_output=True, check=False, timeout=8)
        return res.returncode == 0
    return _PORTAL_BACKEND.type_text(text)


def linux_send_hotkey(linux_combo: str) -> bool:
    """Send an allowlisted keyboard shortcut on Linux Wayland (`RemoteDesktop` portal / `wtype`) or X11 (`xdotool`)."""
    if is_wayland_session():
        if _PORTAL_BACKEND.send_combo(linux_combo):
            return True
        if shutil.which("wtype"):
            parts = [p.strip() for p in linux_combo.split("+") if p.strip()]
            mod_map = {"alt": "alt", "ctrl": "ctrl", "shift": "shift", "super": "logo"}
            w_args = ["wtype"]
            mods_held = []
            key_tok = parts[-1]
            for m in parts[:-1]:
                wm = mod_map.get(m.lower())
                if wm:
                    w_args.extend(["-M", wm])
                    mods_held.append(wm)
            w_args.extend(["-k", key_tok])
            for wm in reversed(mods_held):
                w_args.extend(["-m", wm])
            res = subprocess.run(w_args, capture_output=True, check=False, timeout=4)
            if res.returncode == 0:
                return True
    if shutil.which("xdotool"):
        subprocess.run(["xdotool", "key", "--clearmodifiers", linux_combo], capture_output=True, check=False, timeout=4)
        return True
    return _PORTAL_BACKEND.send_combo(linux_combo)


def _run_ok(cmd: list[str], timeout: float = 4.0) -> subprocess.CompletedProcess | None:
    """Execute `cmd` if the binary exists, returning CompletedProcess on exit code 0."""
    exe = cmd[0]
    if not shutil.which(exe):
        return None
    try:
        res = subprocess.run(cmd, capture_output=True, text=True, timeout=timeout, check=False)
        if res.returncode == 0:
            return res
    except (OSError, subprocess.SubprocessError):
        return None
    return None


def _run_first(candidates: list[list[str]], timeout: float = 4.0) -> subprocess.CompletedProcess | None:
    """Run the first candidate command whose executable is available and succeeds."""
    for cmd in candidates:
        res = _run_ok(cmd, timeout=timeout)
        if res is not None:
            return res
    return None


def _spawn_detached(candidates: list[list[str]]) -> bool:
    """Spawn the first available desktop application or command detached."""
    for cmd in candidates:
        if not shutil.which(cmd[0]):
            continue
        try:
            subprocess.Popen(
                cmd,
                stdout=subprocess.DEVNULL,
                stderr=subprocess.DEVNULL,
                start_new_session=True,
            )
            return True
        except OSError:
            continue
    return False


def linux_session_id() -> str | None:
    """Resolve the active systemd-logind session ID for the current user."""
    env_sid = os.environ.get("XDG_SESSION_ID", "").strip()
    if env_sid:
        return env_sid
    res = _run_ok(["loginctl", "list-sessions", "--no-legend"])
    if not res:
        return None
    user = getpass.getuser()
    first_sid = None
    for line in res.stdout.splitlines():
        parts = line.split()
        if not parts:
            continue
        if first_sid is None:
            first_sid = parts[0]
        if len(parts) >= 3 and parts[2] == user:
            return parts[0]
    return first_sid


def linux_session_locked() -> bool:
    """Return True if the current Linux desktop session appears locked."""
    sid = linux_session_id()
    if sid:
        res = _run_ok(["loginctl", "show-session", sid, "-p", "LockedHint", "--value"])
        if res is not None:
            val = res.stdout.strip().lower()
            if val in {"yes", "true", "1"}:
                return True
            if val in {"no", "false", "0"}:
                return False

    gnome_res = _run_ok([
        "gdbus", "call", "--session",
        "--dest", "org.gnome.ScreenSaver",
        "--object-path", "/org/gnome/ScreenSaver",
        "--method", "org.gnome.ScreenSaver.GetActive",
    ])
    if gnome_res and "true" in gnome_res.stdout.lower():
        return True

    kde_res = _run_ok(["qdbus", "org.freedesktop.ScreenSaver", "/ScreenSaver", "GetActive"])
    if kde_res and "true" in kde_res.stdout.lower():
        return True

    return False


def linux_unlock_session() -> tuple[bool, str]:
    """Unlock the active Linux desktop session via logind / DBus screensaver."""
    sid = linux_session_id()
    unlocked = False
    if sid and _run_ok(["loginctl", "unlock-session", sid]) is not None:
        unlocked = True
    elif _run_ok(["loginctl", "unlock-sessions"]) is not None:
        unlocked = True

    # Wake DPMS display if running on X11 and clear GNOME screensaver lock
    _run_ok(["xset", "dpms", "force", "on"])
    _run_ok([
        "gdbus", "call", "--session",
        "--dest", "org.gnome.ScreenSaver",
        "--object-path", "/org/gnome/ScreenSaver",
        "--method", "org.gnome.ScreenSaver.SetActive", "false",
    ])
    if unlocked:
        return True, "Linux session unlocked via logind"
    return False, "Could not unlock Linux session (ensure loginctl / polkit permissions allow unlock-session)"


def linux_unlock_status() -> dict:
    """Return unlock readiness metadata for Linux sessions."""
    user = getpass.getuser()
    host = os.uname().nodename if hasattr(os, "uname") else "linux"
    return {
        "available": True,
        "enrolled": True,
        "provider_installed": True,
        "device_id": "linux-logind",
        "device_name": host,
        "user_sid": f"linux:{user}",
        "qualified_user": f"{user}@{host}",
        "vault_mode": "linux_logind",
        "pc_pub": "",
        "pc_pub_fp": "",
    }


def _read_linux_audio_state() -> dict:
    """Query current volume percentage and mute flag via wpctl/pactl/amixer."""
    wp = _run_ok(["wpctl", "get-volume", "@DEFAULT_AUDIO_SINK@"])
    if wp:
        m = re.search(r"([0-9]+(?:\.[0-9]+)?)", wp.stdout)
        muted = "[MUTED]" in wp.stdout.upper()
        if m:
            return {"volume": round(float(m.group(1)) * 100), "muted": muted}

    pa = _run_ok(["pactl", "get-sink-volume", "@DEFAULT_SINK@"])
    pm = _run_ok(["pactl", "get-sink-mute", "@DEFAULT_SINK@"])
    if pa:
        m = re.search(r"(\d+)%", pa.stdout)
        muted = bool(pm and "yes" in pm.stdout.lower())
        if m:
            return {"volume": int(m.group(1)), "muted": muted}
    return {}


def linux_send_media(key: str) -> dict:
    """Send volume or MPRIS/X11 media key events on Linux."""
    if key == "mute":
        _run_first([
            ["wpctl", "set-mute", "@DEFAULT_AUDIO_SINK@", "toggle"],
            ["pactl", "set-sink-mute", "@DEFAULT_SINK@", "toggle"],
            ["amixer", "-D", "pulse", "sset", "Master", "toggle"],
            ["amixer", "sset", "Master", "toggle"],
            ["xdotool", "key", "XF86AudioMute"],
        ])
    elif key == "volume_up":
        _run_first([
            ["wpctl", "set-mute", "@DEFAULT_AUDIO_SINK@", "0"],
            ["pactl", "set-sink-mute", "@DEFAULT_SINK@", "0"],
        ])
        _run_first([
            ["wpctl", "set-volume", "-l", "1.0", "@DEFAULT_AUDIO_SINK@", "5%+"],
            ["pactl", "set-sink-volume", "@DEFAULT_SINK@", "+5%"],
            ["amixer", "-D", "pulse", "sset", "Master", "5%+"],
            ["amixer", "sset", "Master", "5%+"],
            ["xdotool", "key", "XF86AudioRaiseVolume"],
        ])
    elif key == "volume_down":
        _run_first([
            ["wpctl", "set-volume", "@DEFAULT_AUDIO_SINK@", "5%-"],
            ["pactl", "set-sink-volume", "@DEFAULT_SINK@", "-5%"],
            ["amixer", "-D", "pulse", "sset", "Master", "5%-"],
            ["amixer", "sset", "Master", "5%-"],
            ["xdotool", "key", "XF86AudioLowerVolume"],
        ])
    elif key in {"play_pause", "next", "previous"}:
        pctl_verb = {"play_pause": "play-pause", "next": "next", "previous": "previous"}[key]
        xkey = {"play_pause": "XF86AudioPlay", "next": "XF86AudioNext", "previous": "XF86AudioPrev"}[key]
        mpris_method = {
            "play_pause": "PlayPause",
            "next": "Next",
            "previous": "Previous",
        }[key]
        _run_first([
            ["playerctl", pctl_verb],
            ["dbus-send", "--print-reply", "--dest=org.mpris.MediaPlayer2.spotify",
             "/org/mpris/MediaPlayer2", f"org.mpris.MediaPlayer2.Player.{mpris_method}"],
            ["xdotool", "key", xkey],
            ["ydotool", "key", xkey],
        ])
    else:
        raise ValueError(f"Unsupported Linux media key: {key}")

    result = {"sent": True}
    if key in {"mute", "volume_up", "volume_down"}:
        result.update(_read_linux_audio_state())
    return result


def linux_run_power_command(command: str) -> None:
    """Execute power or session commands (mute, lock, sleep, restart, shutdown) on Linux."""
    if command == "mute":
        linux_send_media("mute")
        return
    if command == "lock":
        sid = linux_session_id()
        candidates = []
        if sid:
            candidates.append(["loginctl", "lock-session", sid])
        candidates.extend([
            ["loginctl", "lock-session"],
            ["xdg-screensaver", "lock"],
            ["dm-tool", "lock"],
            ["dbus-send", "--type=method_call", "--dest=org.gnome.ScreenSaver",
             "/org/gnome/ScreenSaver", "org.gnome.ScreenSaver.Lock"],
            ["qdbus", "org.freedesktop.ScreenSaver", "/ScreenSaver", "Lock"],
        ])
        if _run_first(candidates) is None:
            raise RuntimeError("No Linux screen lock utility (loginctl/xdg-screensaver) available")
        return
    if command == "sleep":
        if _run_first([["systemctl", "suspend"], ["loginctl", "suspend"]]) is None:
            raise RuntimeError("Failed to suspend Linux host (systemctl suspend)")
        return
    if command == "restart":
        if _run_first([["systemctl", "reboot"], ["loginctl", "reboot"], ["sudo", "-n", "reboot"]]) is None:
            raise RuntimeError("Failed to reboot Linux host (systemctl reboot)")
        return
    if command == "shutdown":
        if _run_first([["systemctl", "poweroff"], ["loginctl", "poweroff"], ["sudo", "-n", "poweroff"], ["shutdown", "-h", "now"]]) is None:
            raise RuntimeError("Failed to power off Linux host (systemctl poweroff)")
        return
    raise ValueError(f"Unknown command: {command}")


def linux_schedule_shutdown(minutes: int | None) -> dict:
    """Schedule or cancel a timed Linux shutdown using `shutdown` or `systemd-run --user`."""
    if minutes is None:
        _run_ok(["shutdown", "-c"])
        _run_ok(["systemctl", "--user", "stop", "pc-phone-remote-poweroff.timer"])
        return {"scheduled": False, "minutes": None}

    res = _run_first([
        ["shutdown", "-h", f"+{minutes}"],
        ["systemd-run", "--user", "--unit=pc-phone-remote-poweroff", f"--on-active={minutes * 60}s", "systemctl", "poweroff"],
    ])
    if res is None:
        raise RuntimeError("Linux rejected the shutdown timer (shutdown/systemd-run unavailable or lacks permissions)")
    return {"scheduled": True, "minutes": minutes}


def linux_open_folder(folder: Path) -> dict:
    """Open the shared folder in the user's Linux desktop file manager."""
    target = str(folder)
    opened = _spawn_detached([["xdg-open", target], ["gio", "open", target]])
    return {"opened": opened, "path": target}


def linux_handle_touchpad(payload: dict) -> dict:
    """Handle mouse move, click, scroll, and presentation/navigation keys on Linux (X11/Wayland)."""
    kind = payload.get("type") or payload.get("mode") or payload.get("op")
    wayland = is_wayland_session()
    has_xdotool = shutil.which("xdotool") is not None
    has_ydotool = shutil.which("ydotool") is not None
    has_wtype = shutil.which("wtype") is not None

    if kind == "move":
        dx = max(-400, min(400, int(payload.get("dx", 0))))
        dy = max(-400, min(400, int(payload.get("dy", 0))))
        if wayland and _PORTAL_BACKEND.move_relative(dx, dy):
            return {"sent": True}
        if wayland and has_ydotool:
            _run_ok(["ydotool", "mousemove", "--", str(dx), str(dy)])
            return {"sent": True}
        if has_xdotool:
            _run_ok(["xdotool", "mousemove_relative", "--", str(dx), str(dy)])
        elif has_ydotool:
            _run_ok(["ydotool", "mousemove", "--", str(dx), str(dy)])
        elif _PORTAL_BACKEND.move_relative(dx, dy):
            return {"sent": True}
        else:
            try:
                import pyautogui
                pyautogui.moveRel(dx, dy, _pause=False)
            except Exception as exc:
                raise RuntimeError("Enable xdg-desktop-portal RemoteDesktop or install ydotool/xdotool for Linux touchpad") from exc
        return {"sent": True}

    if kind == "click":
        btn = payload.get("button", "left")
        if wayland and _PORTAL_BACKEND.click(btn):
            return {"sent": True}
        if wayland and has_ydotool:
            if btn == "right":
                _run_ok(["ydotool", "click", "0xC1"])
            elif btn == "double":
                _run_ok(["ydotool", "click", "0xC0"])
                _run_ok(["ydotool", "click", "0xC0"])
            else:
                _run_ok(["ydotool", "click", "0xC0"])
            return {"sent": True}
        if has_xdotool:
            if btn == "right":
                _run_ok(["xdotool", "click", "3"])
            elif btn == "double":
                _run_ok(["xdotool", "click", "--repeat", "2", "1"])
            else:
                _run_ok(["xdotool", "click", "1"])
        elif has_ydotool:
            if btn == "right":
                _run_ok(["ydotool", "click", "0xC1"])
            elif btn == "double":
                _run_ok(["ydotool", "click", "0xC0"])
                _run_ok(["ydotool", "click", "0xC0"])
            else:
                _run_ok(["ydotool", "click", "0xC0"])
        elif _PORTAL_BACKEND.click(btn):
            return {"sent": True}
        else:
            try:
                import pyautogui
                if btn == "right":
                    pyautogui.rightClick(_pause=False)
                elif btn == "double":
                    pyautogui.doubleClick(_pause=False)
                else:
                    pyautogui.click(_pause=False)
            except Exception as exc:
                raise RuntimeError("Enable xdg-desktop-portal RemoteDesktop or install ydotool/xdotool for Linux clicks") from exc
        return {"sent": True}

    if kind == "scroll":
        raw_delta = payload.get("delta")
        dy = int(raw_delta) if raw_delta is not None else int(payload.get("dy", 0)) * 120
        steps = max(1, min(10, abs(dy) // 60 or 2))
        signed_steps = steps if dy > 0 else -steps
        if wayland and _PORTAL_BACKEND.scroll(signed_steps):
            return {"sent": True}
        if wayland and has_ydotool:
            _run_ok(["ydotool", "mousemove", "-w", "--", "0", str(signed_steps)])
            return {"sent": True}
        if has_xdotool:
            btn = "4" if dy > 0 else "5"
            _run_ok(["xdotool", "click", "--repeat", str(steps), btn])
        elif has_ydotool:
            _run_ok(["ydotool", "mousemove", "-w", "--", "0", str(signed_steps)])
        elif _PORTAL_BACKEND.scroll(signed_steps):
            return {"sent": True}
        else:
            try:
                import pyautogui
                pyautogui.scroll(dy, _pause=False)
            except Exception as exc:
                raise RuntimeError("Enable xdg-desktop-portal RemoteDesktop or install ydotool/xdotool for Linux scroll") from exc
        return {"sent": True}

    if kind == "zoom":
        raw_delta = int(payload.get("delta", 120) or 120)
        btn = "4" if raw_delta > 0 else "5"
        if has_xdotool:
            _run_ok(["xdotool", "keydown", "ctrl", "click", btn, "keyup", "ctrl"])
            return {"sent": True}
        if has_wtype:
            _run_ok(["wtype", "-M", "ctrl", "-k", "plus" if raw_delta > 0 else "minus", "-m", "ctrl"])
            return {"sent": True}
        return {"sent": False}

    if kind in {"drag_start", "drag_end"}:
        op = "mousedown" if kind == "drag_start" else "mouseup"
        if has_xdotool:
            _run_ok(["xdotool", op, "1"])
            return {"sent": True, "dragging": kind == "drag_start"}
        if has_ydotool:
            _run_ok(["ydotool", "click", "0x40" if kind == "drag_start" else "0x80"])
            return {"sent": True, "dragging": kind == "drag_start"}
        raise RuntimeError("Install xdotool or ydotool for Linux drag-lock")

    if kind == "gesture":
        g = str(payload.get("gesture") or "")
        combo_map = {
            "three_up": "super",
            "three_down": "super+d",
            "three_left": "ctrl+alt+Right",
            "three_right": "ctrl+alt+Left",
        }
        combo = combo_map.get(g)
        if not combo:
            raise ValueError(f"Unsupported gesture: {g}")
        if has_xdotool:
            _run_ok(["xdotool", "key", combo])
            return {"sent": True, "gesture": g}
        return {"sent": False, "gesture": g}

    if kind == "key":
        key_map = {
            "space": ("space", "space"),
            "enter": ("Return", "Return"),
            "backspace": ("BackSpace", "BackSpace"),
            "escape": ("Escape", "Escape"),
            "esc": ("Escape", "Escape"),
            "left": ("Left", "Left"),
            "up": ("Up", "Up"),
            "right": ("Right", "Right"),
            "down": ("Down", "Down"),
            "page_up": ("Prior", "Prior"),
            "page_down": ("Next", "Next"),
            "f5": ("F5", "F5"),
            "blackout": ("b", "b"),
            "home": ("Home", "Home"),
            "end": ("End", "End"),
        }
        key = payload.get("key")
        if key not in key_map:
            raise ValueError(f"Unsupported key: {key}")
        x_sym, w_sym = key_map[key]
        if wayland and has_wtype:
            _run_ok(["wtype", "-k", w_sym])
            return {"sent": True}
        if wayland and _PORTAL_BACKEND.send_keysym(_XKB_KEYSYMS.get(str(key), 0)):
            return {"sent": True}
        if has_xdotool:
            _run_ok(["xdotool", "key", x_sym])
        elif has_wtype:
            _run_ok(["wtype", "-k", w_sym])
        elif _PORTAL_BACKEND.send_keysym(_XKB_KEYSYMS.get(str(key), 0)):
            return {"sent": True}
        else:
            try:
                import pyautogui
                pyautogui.press(key.replace("page_", "pg").replace("escape", "esc"), _pause=False)
            except Exception as exc:
                raise RuntimeError("Enable xdg-desktop-portal RemoteDesktop or install wtype/xdotool for Linux keyboard") from exc
        return {"sent": True}

    raise ValueError("Unsupported touchpad event")


def linux_run_scene(scene: str, command_runner=None) -> dict:
    """Execute one-tap desktop scenes on Linux."""
    if scene == "away":
        if command_runner:
            command_runner("lock")
        else:
            linux_run_power_command("lock")
    elif scene == "movie":
        for _ in range(3):
            linux_send_media("volume_down")
        linux_send_media("play_pause")
    elif scene == "night":
        linux_send_media("mute")
        linux_schedule_shutdown(60)
    elif scene == "work":
        linux_schedule_shutdown(None)
    elif scene == "presentation":
        linux_handle_touchpad({"mode": "key", "key": "f5"})
    else:
        raise ValueError(f"Unknown scene: {scene}")
    return {"sent": True, "scene": scene}


def linux_run_deck_macro(macro: str, share_dir: Path, downloads_dir: Path | None = None, command_runner=None) -> dict:
    """Execute Stream Deck macros on Linux."""
    if macro == "lock":
        if command_runner:
            command_runner("lock")
        else:
            linux_run_power_command("lock")
        return {"sent": True, "macro": macro}
    if macro == "mute":
        linux_send_media("mute")
        return {"sent": True, "macro": macro}
    if macro == "play_pause":
        linux_send_media("play_pause")
        return {"sent": True, "macro": macro}
    if macro == "desktop":
        if _run_first([["wmctrl", "-k", "on"], ["xdotool", "key", "super+d"], ["xdotool", "key", "ctrl+alt+d"]]) is None:
            raise RuntimeError("Install wmctrl or xdotool for Show Desktop on Linux")
        return {"sent": True, "macro": macro}
    if macro in {"task_manager", "taskmgr"}:
        launched = _spawn_detached([
            ["gnome-system-monitor"],
            ["plasma-systemmonitor"],
            ["ksysguard"],
            ["xfce4-taskmanager"],
            ["mate-system-monitor"],
            ["lxtask"],
            ["x-terminal-emulator", "-e", "htop"],
        ])
        return {"sent": launched, "macro": macro}
    if macro == "explorer":
        _spawn_detached([["xdg-open", str(Path.home())], ["gio", "open", str(Path.home())]])
        return {"sent": True, "macro": macro}
    if macro == "browser":
        _spawn_detached([["xdg-open", "https://www.google.com"]])
        return {"sent": True, "macro": macro}
    if macro == "screenshot":
        fname = f"Screenshot_PC_{int(time.time())}.png"
        out_path = share_dir / fname
        captured = _run_first([
            ["gnome-screenshot", "-f", str(out_path)],
            ["spectacle", "-b", "-n", "-o", str(out_path)],
            ["grim", str(out_path)],
            ["scrot", str(out_path)],
            ["import", "-window", "root", str(out_path)],
        ]) is not None
        if not captured:
            try:
                from PIL import ImageGrab
                img = ImageGrab.grab()
                img.save(out_path, "PNG")
                captured = True
            except Exception:
                pass
        if captured and out_path.exists() and downloads_dir is not None:
            try:
                shutil.copy2(out_path, downloads_dir / fname)
            except OSError:
                pass
        return {"sent": True, "macro": macro, "file": fname if captured else ""}

    raise ValueError(f"Unknown Stream Deck macro: {macro}")


# ---------------------------------------------------------------------------
# System Doctor (--doctor CLI & /desktop System Diagnostics Card)
# ---------------------------------------------------------------------------
def _linux_pkg_install_hint(packages_by_pm: dict[str, str]) -> str:
    for pm, cmd in (
        ("apt", "sudo apt install -y "),
        ("dnf", "sudo dnf install -y "),
        ("pacman", "sudo pacman -S --needed "),
        ("zypper", "sudo zypper install -y "),
    ):
        if shutil.which(pm) and pm in packages_by_pm:
            return cmd + packages_by_pm[pm]
    return "Установите: " + next(iter(packages_by_pm.values()), "")


def _check_polkit_and_permissions() -> tuple[bool, str, str]:
    """Inspect loginctl session access, polkit rule dirs, and /dev/uinput permissions."""
    sid = linux_session_id()
    user = getpass.getuser()
    user_groups: set[str] = set()
    if grp is not None:
        try:
            for g in grp.getgrall():
                if user in g.gr_mem:
                    user_groups.add(g.gr_name)
            if hasattr(os, "getgid"):
                primary_gid = os.getgid()
                user_groups.add(grp.getgrgid(primary_gid).gr_name)
        except Exception:
            pass

    polkit_has_rule = False
    for rdir in (Path("/etc/polkit-1/rules.d"), Path("/usr/share/polkit-1/rules.d")):
        try:
            if rdir.is_dir() and os.access(rdir, os.R_OK):
                for rf in rdir.iterdir():
                    if "pc-phone-remote" in rf.name.lower() or "login1" in rf.name.lower():
                        polkit_has_rule = True
                        break
        except OSError:
            pass

    pkcheck_ok = False
    if shutil.which("pkcheck"):
        res = _run_ok([
            "pkcheck", "--action-id", "org.freedesktop.login1.power-off",
            "--process", str(os.getpid()),
        ], timeout=1.5)
        pkcheck_ok = res is not None

    uinput_p = Path("/dev/uinput")
    uinput_writable = uinput_p.exists() and os.access(uinput_p, os.W_OK)

    parts = [f"loginctl session={sid or 'none'}"]
    if user_groups:
        relevant = sorted(user_groups & {"wheel", "sudo", "input", "uinput", "video", "audio", "plugdev"})
        if relevant:
            parts.append("groups=" + ",".join(relevant))
    parts.append("polkit=" + ("ok" if (polkit_has_rule or pkcheck_ok or sid) else "restricted"))
    if shutil.which("ydotool"):
        parts.append("/dev/uinput=" + ("writable" if uinput_writable else "no-write"))

    ok = bool(shutil.which("loginctl") and sid)
    hint = ""
    if not shutil.which("loginctl"):
        hint = "systemd-logind (loginctl) не найден — блокировка и разблокировка сессии ограничены."
    elif not sid:
        hint = "Активная графическая сессия loginctl не обнаружена (проверьте запуск от имени пользователя рабочего стола)."
    elif shutil.which("ydotool") and not uinput_writable:
        hint = f"Для ydotool добавьте права на /dev/uinput: sudo usermod -aG input {user} && настройте udev правило uinput."
    return ok, " · ".join(parts), hint


def diagnose_system_environment(port: int = 8765) -> dict:
    """Comprehensive system readiness check for Linux (Wayland/X11) and Windows (`--doctor` & `/desktop`)."""
    checks: list[dict] = []
    stype = linux_session_type()
    desktop = linux_desktop_environment()

    if os.name == "nt":
        import platform
        checks.append({
            "id": "session",
            "title": "Сессия и ОС",
            "ok": True,
            "value": f"Windows {platform.release()} ({platform.version()}) · Python {platform.python_version()}",
            "hint": "",
        })
        has_mss = False
        try:
            import mss  # noqa: F401
            has_mss = True
        except ImportError:
            pass
        checks.append({
            "id": "screen",
            "title": "Захват экрана (Live Screen MJPEG)",
            "ok": True,
            "value": "mss (быстрый GDI/DXGI)" if has_mss else "Pillow ImageGrab (стандартный)",
            "hint": "" if has_mss else "Опционально установите pip install mss для ускорения Live Screen до 15 FPS.",
        })
        checks.append({
            "id": "audio_input",
            "title": "Аудио CoreAudio и ввод SendInput",
            "ok": True,
            "value": "Windows CoreAudio COM + Win32 SendInput (Unicode + Hotkeys)",
            "hint": "",
        })
        try:
            from tls_helper import _find_openssl
            openssl_bin = _find_openssl()
        except Exception:
            openssl_bin = None
        checks.append({
            "id": "tls",
            "title": "Локальный HTTPS (OpenSSL)",
            "ok": openssl_bin is not None,
            "value": str(openssl_bin) if openssl_bin else "OpenSSL не найден",
            "hint": "" if openssl_bin else "Установите Git for Windows или OpenSSL для генерации локального сертификата HTTPS.",
        })
        try:
            from unlock_ipc import is_pipe_available
            pipe_ok = is_pipe_available()
        except Exception:
            pipe_ok = False
        checks.append({
            "id": "unlock",
            "title": "Служба разблокировки Windows (PhoneUnlockService)",
            "ok": pipe_ok,
            "value": "Активна (Named Pipe готов)" if pipe_ok else "Служба не установлена (опционально)",
            "hint": "" if pipe_ok else "Для входа с экрана блокировки установите Credential Provider во вкладке «Вход с экрана».",
        })
        all_ok = all(c["ok"] for c in checks if c["id"] != "unlock")
        return {
            "ok": True,
            "os": "windows",
            "session_type": "windows",
            "desktop": "Windows",
            "port": port,
            "all_ok": all_ok,
            "checks": checks,
        }

    # --- Linux (Wayland / X11) Diagnostics ---
    wayland = stype == "wayland"
    checks.append({
        "id": "session",
        "title": "Графическая сессия Linux",
        "ok": stype in {"wayland", "x11"},
        "value": f"{stype.upper()} · {desktop}",
        "hint": "" if stype in {"wayland", "x11"} else "Запустите сервер внутри активной пользовательской сессии Wayland или X11.",
    })

    # 1. xdg-desktop-portal (ScreenCast + RemoteDesktop)
    p_caps = portal_capabilities()
    if wayland:
        portal_ok = bool(p_caps["remote_desktop"] and p_caps["screencast"])
        p_details = [
            f"RemoteDesktop={'yes' if p_caps['remote_desktop'] else 'no'}",
            f"ScreenCast={'yes' if p_caps['screencast'] else 'no'}",
            f"GStreamer={'yes' if p_caps['gstreamer_pipewire'] else 'no'}",
            f"token={'saved' if p_caps['restore_token_saved'] else 'first-prompt'}",
        ]
        checks.append({
            "id": "portal",
            "title": "Wayland xdg-desktop-portal (ScreenCast + RemoteDesktop)",
            "ok": portal_ok,
            "value": " · ".join(p_details),
            "hint": "" if portal_ok else _linux_pkg_install_hint({
                "apt": "xdg-desktop-portal xdg-desktop-portal-gnome xdg-desktop-portal-kde gstreamer1.0-pipewire python3-dbus python3-gi",
                "dnf": "xdg-desktop-portal xdg-desktop-portal-gnome xdg-desktop-portal-kde pipewire-gstreamer python3-dbus python3-gobject",
                "pacman": "xdg-desktop-portal xdg-desktop-portal-gnome xdg-desktop-portal-kde gst-plugin-pipewire python-dbus python-gobject",
            }),
        })

    # 2. Audio (wpctl / pactl / amixer)
    audio_bins = [b for b in ("wpctl", "pactl", "amixer") if shutil.which(b)]
    checks.append({
        "id": "audio",
        "title": "Аудио и микшер (PipeWire / PulseAudio)",
        "ok": bool(shutil.which("wpctl") or shutil.which("pactl")),
        "value": ", ".join(audio_bins) if audio_bins else "Не найдены (wpctl / pactl)",
        "hint": "" if (shutil.which("wpctl") or shutil.which("pactl")) else _linux_pkg_install_hint({
            "apt": "wireplumber pulseaudio-utils",
            "dnf": "wireplumber pulseaudio-utils",
            "pacman": "wireplumber libpulse",
        }),
    })

    # 3. Media MPRIS (playerctl)
    has_pctl = shutil.which("playerctl") is not None
    checks.append({
        "id": "media",
        "title": "Управление медиа MPRIS (playerctl)",
        "ok": has_pctl,
        "value": "playerctl установлен" if has_pctl else "playerctl не найден",
        "hint": "" if has_pctl else _linux_pkg_install_hint({
            "apt": "playerctl",
            "dnf": "playerctl",
            "pacman": "playerctl",
        }),
    })

    # 4. Screen Capture (grim / gnome-screenshot / spectacle / ScreenCast / scrot)
    wayland_shooters = [b for b in ("grim", "spectacle", "gnome-screenshot") if shutil.which(b)]
    if p_caps["screencast"] and p_caps["gstreamer_pipewire"]:
        wayland_shooters.insert(0, "portal-screencast")
    x11_shooters = [b for b in ("scrot", "import") if shutil.which(b)]
    active_shooters = wayland_shooters if wayland else (wayland_shooters + x11_shooters)
    checks.append({
        "id": "screen",
        "title": "Захват экрана (grim / spectacle / gnome-screenshot / portal)",
        "ok": bool(active_shooters),
        "value": ", ".join(active_shooters) if active_shooters else (
            "Только X11 утилиты (" + ", ".join(x11_shooters) + ") — не работают в Wayland" if x11_shooters else "Утилиты захвата не найдены"
        ),
        "hint": "" if active_shooters else _linux_pkg_install_hint({
            "apt": "grim gnome-screenshot kde-spectacle gstreamer1.0-pipewire" if wayland else "scrot gnome-screenshot",
            "dnf": "grim gnome-screenshot spectacle pipewire-gstreamer" if wayland else "scrot gnome-screenshot",
            "pacman": "grim gnome-screenshot spectacle gst-plugin-pipewire" if wayland else "scrot",
        }),
    })

    # 5. Input Injection (RemoteDesktop portal / ydotool / wtype / xdotool)
    wayland_inputs: list[str] = []
    if p_caps["remote_desktop"]:
        wayland_inputs.append("portal-remotedesktop")
    if shutil.which("ydotool") and os.access("/dev/uinput", os.W_OK):
        wayland_inputs.append("ydotool")
    if shutil.which("wtype"):
        wayland_inputs.append("wtype")
    has_xdo = shutil.which("xdotool") is not None
    input_ok = bool(wayland_inputs) if wayland else bool(has_xdo or wayland_inputs)
    input_list = wayland_inputs + (["xdotool (XWayland)" if wayland else "xdotool"] if has_xdo else [])
    checks.append({
        "id": "input",
        "title": "Тачпад и клавиатура (portal / ydotool / wtype / xdotool)",
        "ok": input_ok,
        "value": ", ".join(input_list) if input_list else "Утилиты ввода не найдены",
        "hint": "" if input_ok else _linux_pkg_install_hint({
            "apt": "xdg-desktop-portal-gnome ydotool wtype" if wayland else "xdotool",
            "dnf": "xdg-desktop-portal-gnome ydotool wtype" if wayland else "xdotool",
            "pacman": "xdg-desktop-portal-gnome ydotool wtype" if wayland else "xdotool",
        }),
    })

    # 6. Clipboard (wl-clipboard / xclip / xsel)
    clip_bins = ([b for b in ("wl-copy", "wl-paste") if shutil.which(b)] if wayland
                 else [b for b in ("xclip", "xsel", "wl-copy") if shutil.which(b)])
    checks.append({
        "id": "clipboard",
        "title": "Синхронизация буфера обмена",
        "ok": bool(clip_bins),
        "value": ", ".join(clip_bins) if clip_bins else "Не найдены (wl-clipboard / xclip)",
        "hint": "" if clip_bins else _linux_pkg_install_hint({
            "apt": "wl-clipboard" if wayland else "xclip",
            "dnf": "wl-clipboard" if wayland else "xclip",
            "pacman": "wl-clipboard" if wayland else "xclip",
        }),
    })

    # 7. loginctl, polkit & /dev/uinput permissions
    pk_ok, pk_val, pk_hint = _check_polkit_and_permissions()
    checks.append({
        "id": "polkit",
        "title": "Сессия loginctl, правила polkit и права доступа",
        "ok": pk_ok,
        "value": pk_val,
        "hint": pk_hint,
    })

    return {
        "ok": True,
        "os": "linux",
        "session_type": stype,
        "desktop": desktop,
        "port": port,
        "all_ok": all(c["ok"] for c in checks),
        "checks": checks,
    }


def format_doctor_report(report: dict) -> str:
    """Format `diagnose_system_environment()` as a readable CLI diagnostic report."""
    lines = [
        f"PC Phone Remote — System Doctor ({report.get('os', '').upper()} / {report.get('session_type', '').upper()} · {report.get('desktop', '')})",
        "-" * 78,
    ]
    for chk in report.get("checks") or []:
        badge = "[ OK ]" if chk.get("ok") else "[WARN]"
        lines.append(f"{badge} {chk.get('title')}: {chk.get('value')}")
        if not chk.get("ok") and chk.get("hint"):
            lines.append(f"       -> {chk.get('hint')}")
    lines.append("-" * 78)
    lines.append("Статус: ВСЁ ГОТОВО" if report.get("all_ok") else "Статус: ЕСТЬ РЕКОМЕНДАЦИИ (см. подсказки выше)")
    return "\n".join(lines)
