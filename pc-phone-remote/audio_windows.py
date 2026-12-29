"""Audio output device switcher and per-application volume mixer (Windows CoreAudio COM & Linux PipeWire/PulseAudio)."""
from __future__ import annotations

import ctypes
import os
import re
import shutil
import subprocess
import uuid

try:
    import psutil
except ImportError:
    psutil = None


class _GUID(ctypes.Structure):
    _fields_ = [
        ("Data1", ctypes.c_uint32),
        ("Data2", ctypes.c_uint16),
        ("Data3", ctypes.c_uint16),
        ("Data4", ctypes.c_ubyte * 8),
    ]

    @classmethod
    def from_str(cls, text: str) -> "_GUID":
        u = uuid.UUID(text)
        d1, d2, d3 = u.fields[:3]
        return cls(d1, d2, d3, (ctypes.c_ubyte * 8)(*u.bytes[8:]))


class _PROPERTYKEY(ctypes.Structure):
    _fields_ = [("fmtid", _GUID), ("pid", ctypes.c_uint32)]


class _PROPVARIANT(ctypes.Structure):
    _fields_ = [
        ("vt", ctypes.c_uint16),
        ("wReserved1", ctypes.c_uint16),
        ("wReserved2", ctypes.c_uint16),
        ("wReserved3", ctypes.c_uint16),
        ("val", ctypes.c_void_p),
        ("pad", ctypes.c_void_p),
    ]


def _vtable_func(obj_ptr: ctypes.c_void_p, slot: int, restype, *argtypes):
    vtbl = ctypes.cast(obj_ptr, ctypes.POINTER(ctypes.POINTER(ctypes.c_void_p))).contents
    fn_type = ctypes.WINFUNCTYPE(restype, ctypes.c_void_p, *argtypes)
    return fn_type(vtbl[slot])


def _com_release(ptr: ctypes.c_void_p | None) -> None:
    if ptr and ptr.value:
        try:
            _vtable_func(ptr, 2, ctypes.c_ulong)(ptr)
        except Exception:
            pass


def _ole32():
    dll = ctypes.windll.ole32
    dll.CoInitializeEx.argtypes = [ctypes.c_void_p, ctypes.c_uint32]
    dll.CoInitializeEx.restype = ctypes.c_long
    dll.CoCreateInstance.argtypes = [ctypes.c_void_p, ctypes.c_void_p, ctypes.c_uint32, ctypes.c_void_p, ctypes.c_void_p]
    dll.CoCreateInstance.restype = ctypes.c_long
    dll.CoTaskMemFree.argtypes = [ctypes.c_void_p]
    dll.CoTaskMemFree.restype = None
    return dll


def _windows_audio_list() -> dict:
    clsid_enum = _GUID.from_str("{BCDE0395-E52F-467C-8E3D-C4579291692E}")
    iid_enum = _GUID.from_str("{A95664D2-9614-4F35-A746-DE8DB63617E6}")
    iid_session_mgr2 = _GUID.from_str("{77AA99A0-1BD6-484F-8BC7-2C654C9A9B6F}")
    iid_session_ctl2 = _GUID.from_str("{bfb7ff88-7239-4fc9-8fa2-07c950be9c6d}")
    iid_simple_vol = _GUID.from_str("{87CE5498-68D6-44E5-9215-6DA47EF883D8}")
    pkey_friendly = _PROPERTYKEY(_GUID.from_str("{a45c254e-df1c-4efd-8020-67d146a850e0}"), 14)

    ole32 = _ole32()
    ole32.CoInitializeEx(None, 0)

    devices: list[dict] = []
    sessions: list[dict] = []
    enum_ptr = ctypes.c_void_p()
    coll_ptr = ctypes.c_void_p()
    def_dev_ptr = ctypes.c_void_p()
    default_id = ""

    try:
        if ole32.CoCreateInstance(ctypes.byref(clsid_enum), None, 23, ctypes.byref(iid_enum), ctypes.byref(enum_ptr)) != 0 or not enum_ptr.value:
            return {"devices": [], "sessions": []}

        get_def = _vtable_func(enum_ptr, 4, ctypes.c_long, ctypes.c_uint, ctypes.c_uint, ctypes.POINTER(ctypes.c_void_p))
        if get_def(enum_ptr, 0, 1, ctypes.byref(def_dev_ptr)) == 0 and def_dev_ptr.value:
            get_id = _vtable_func(def_dev_ptr, 5, ctypes.c_long, ctypes.POINTER(ctypes.c_void_p))
            id_ptr = ctypes.c_void_p()
            if get_id(def_dev_ptr, ctypes.byref(id_ptr)) == 0 and id_ptr.value:
                default_id = ctypes.wstring_at(id_ptr.value)
                ole32.CoTaskMemFree(id_ptr)

        enum_ep = _vtable_func(enum_ptr, 3, ctypes.c_long, ctypes.c_uint, ctypes.c_uint, ctypes.POINTER(ctypes.c_void_p))
        if enum_ep(enum_ptr, 0, 1, ctypes.byref(coll_ptr)) == 0 and coll_ptr.value:
            count = ctypes.c_uint(0)
            _vtable_func(coll_ptr, 3, ctypes.c_long, ctypes.POINTER(ctypes.c_uint))(coll_ptr, ctypes.byref(count))
            item_fn = _vtable_func(coll_ptr, 4, ctypes.c_long, ctypes.c_uint, ctypes.POINTER(ctypes.c_void_p))
            for i in range(count.value):
                dev = ctypes.c_void_p()
                if item_fn(coll_ptr, i, ctypes.byref(dev)) != 0 or not dev.value:
                    continue
                try:
                    dev_id = ""
                    id_p = ctypes.c_void_p()
                    if _vtable_func(dev, 5, ctypes.c_long, ctypes.POINTER(ctypes.c_void_p))(dev, ctypes.byref(id_p)) == 0 and id_p.value:
                        dev_id = ctypes.wstring_at(id_p.value)
                        ole32.CoTaskMemFree(id_p)
                    name = dev_id
                    store = ctypes.c_void_p()
                    if _vtable_func(dev, 4, ctypes.c_long, ctypes.c_uint, ctypes.POINTER(ctypes.c_void_p))(dev, 0, ctypes.byref(store)) == 0 and store.value:
                        try:
                            pv = _PROPVARIANT()
                            if _vtable_func(store, 5, ctypes.c_long, ctypes.POINTER(_PROPERTYKEY), ctypes.POINTER(_PROPVARIANT))(store, ctypes.byref(pkey_friendly), ctypes.byref(pv)) == 0:
                                if pv.vt == 31 and pv.val:
                                    name = ctypes.wstring_at(pv.val)
                                    ole32.CoTaskMemFree(pv.val)
                        finally:
                            _com_release(store)
                    if dev_id:
                        devices.append({"id": dev_id, "name": name[:80], "active": dev_id == default_id})
                finally:
                    _com_release(dev)

        if def_dev_ptr.value:
            mgr = ctypes.c_void_p()
            activate = _vtable_func(def_dev_ptr, 3, ctypes.c_long, ctypes.POINTER(_GUID), ctypes.c_uint32, ctypes.c_void_p, ctypes.POINTER(ctypes.c_void_p))
            if activate(def_dev_ptr, ctypes.byref(iid_session_mgr2), 23, None, ctypes.byref(mgr)) == 0 and mgr.value:
                sess_enum = ctypes.c_void_p()
                try:
                    if _vtable_func(mgr, 5, ctypes.c_long, ctypes.POINTER(ctypes.c_void_p))(mgr, ctypes.byref(sess_enum)) == 0 and sess_enum.value:
                        scount = ctypes.c_int(0)
                        _vtable_func(sess_enum, 3, ctypes.c_long, ctypes.POINTER(ctypes.c_int))(sess_enum, ctypes.byref(scount))
                        get_sess = _vtable_func(sess_enum, 4, ctypes.c_long, ctypes.c_int, ctypes.POINTER(ctypes.c_void_p))
                        seen_pids: set[int] = set()
                        for i in range(scount.value):
                            ctl = ctypes.c_void_p()
                            if get_sess(sess_enum, i, ctypes.byref(ctl)) != 0 or not ctl.value:
                                continue
                            ctl2 = ctypes.c_void_p()
                            svol = ctypes.c_void_p()
                            try:
                                qi = _vtable_func(ctl, 0, ctypes.c_long, ctypes.POINTER(_GUID), ctypes.POINTER(ctypes.c_void_p))
                                if qi(ctl, ctypes.byref(iid_session_ctl2), ctypes.byref(ctl2)) != 0 or not ctl2.value:
                                    continue
                                if qi(ctl, ctypes.byref(iid_simple_vol), ctypes.byref(svol)) != 0 or not svol.value:
                                    continue
                                pid = ctypes.c_uint32(0)
                                _vtable_func(ctl2, 14, ctypes.c_long, ctypes.POINTER(ctypes.c_uint32))(ctl2, ctypes.byref(pid))
                                if pid.value == 0 or pid.value in seen_pids:
                                    continue
                                seen_pids.add(pid.value)
                                pname = f"PID {pid.value}"
                                if psutil:
                                    try:
                                        pname = psutil.Process(pid.value).name()
                                    except Exception:
                                        pass
                                vol = ctypes.c_float(1.0)
                                muted = ctypes.c_int(0)
                                _vtable_func(svol, 4, ctypes.c_long, ctypes.POINTER(ctypes.c_float))(svol, ctypes.byref(vol))
                                _vtable_func(svol, 6, ctypes.c_long, ctypes.POINTER(ctypes.c_int))(svol, ctypes.byref(muted))
                                sessions.append({
                                    "pid": int(pid.value),
                                    "name": pname[:48],
                                    "volume": round(float(vol.value) * 100),
                                    "muted": bool(muted.value),
                                })
                            finally:
                                _com_release(svol)
                                _com_release(ctl2)
                                _com_release(ctl)
                finally:
                    _com_release(sess_enum)
                    _com_release(mgr)
    finally:
        _com_release(coll_ptr)
        _com_release(def_dev_ptr)
        _com_release(enum_ptr)

    sessions.sort(key=lambda s: s["name"].casefold())
    return {"devices": devices, "sessions": sessions}


def _windows_set_audio_output(device_id: str) -> bool:
    clsid_policy = _GUID.from_str("{870af99c-171d-4f9e-af0d-e63df40c2bc9}")
    iids = [
        _GUID.from_str("{f8679f50-850a-41cf-9c72-430f290290c8}"),
        _GUID.from_str("{568b9108-44bf-40b4-9006-86afe5b5a620}"),
    ]
    ole32 = _ole32()
    ole32.CoInitializeEx(None, 0)
    for iid in iids:
        ptr = ctypes.c_void_p()
        if ole32.CoCreateInstance(ctypes.byref(clsid_policy), None, 23, ctypes.byref(iid), ctypes.byref(ptr)) == 0 and ptr.value:
            try:
                set_def = _vtable_func(ptr, 13, ctypes.c_long, ctypes.c_wchar_p, ctypes.c_int)
                ok = True
                for role in (0, 1, 2):
                    if set_def(ptr, device_id, role) != 0:
                        ok = False
                if ok:
                    return True
            finally:
                _com_release(ptr)
    return False


def _windows_set_app_volume(pid: int, volume: int | None = None, muted: bool | None = None) -> bool:
    clsid_enum = _GUID.from_str("{BCDE0395-E52F-467C-8E3D-C4579291692E}")
    iid_enum = _GUID.from_str("{A95664D2-9614-4F35-A746-DE8DB63617E6}")
    iid_session_mgr2 = _GUID.from_str("{77AA99A0-1BD6-484F-8BC7-2C654C9A9B6F}")
    iid_session_ctl2 = _GUID.from_str("{bfb7ff88-7239-4fc9-8fa2-07c950be9c6d}")
    iid_simple_vol = _GUID.from_str("{87CE5498-68D6-44E5-9215-6DA47EF883D8}")

    ole32 = _ole32()
    ole32.CoInitializeEx(None, 0)
    enum_ptr = ctypes.c_void_p()
    def_dev_ptr = ctypes.c_void_p()
    mgr = ctypes.c_void_p()
    sess_enum = ctypes.c_void_p()
    updated = False
    try:
        if ole32.CoCreateInstance(ctypes.byref(clsid_enum), None, 23, ctypes.byref(iid_enum), ctypes.byref(enum_ptr)) != 0:
            return False
        if _vtable_func(enum_ptr, 4, ctypes.c_long, ctypes.c_uint, ctypes.c_uint, ctypes.POINTER(ctypes.c_void_p))(enum_ptr, 0, 1, ctypes.byref(def_dev_ptr)) != 0:
            return False
        if _vtable_func(def_dev_ptr, 3, ctypes.c_long, ctypes.POINTER(_GUID), ctypes.c_uint32, ctypes.c_void_p, ctypes.POINTER(ctypes.c_void_p))(def_dev_ptr, ctypes.byref(iid_session_mgr2), 23, None, ctypes.byref(mgr)) != 0:
            return False
        if _vtable_func(mgr, 5, ctypes.c_long, ctypes.POINTER(ctypes.c_void_p))(mgr, ctypes.byref(sess_enum)) != 0:
            return False
        scount = ctypes.c_int(0)
        _vtable_func(sess_enum, 3, ctypes.c_long, ctypes.POINTER(ctypes.c_int))(sess_enum, ctypes.byref(scount))
        get_sess = _vtable_func(sess_enum, 4, ctypes.c_long, ctypes.c_int, ctypes.POINTER(ctypes.c_void_p))
        for i in range(scount.value):
            ctl = ctypes.c_void_p()
            if get_sess(sess_enum, i, ctypes.byref(ctl)) != 0 or not ctl.value:
                continue
            ctl2 = ctypes.c_void_p()
            svol = ctypes.c_void_p()
            try:
                qi = _vtable_func(ctl, 0, ctypes.c_long, ctypes.POINTER(_GUID), ctypes.POINTER(ctypes.c_void_p))
                if qi(ctl, ctypes.byref(iid_session_ctl2), ctypes.byref(ctl2)) != 0 or not ctl2.value:
                    continue
                if qi(ctl, ctypes.byref(iid_simple_vol), ctypes.byref(svol)) != 0 or not svol.value:
                    continue
                cur_pid = ctypes.c_uint32(0)
                _vtable_func(ctl2, 14, ctypes.c_long, ctypes.POINTER(ctypes.c_uint32))(ctl2, ctypes.byref(cur_pid))
                if int(cur_pid.value) == int(pid):
                    if volume is not None:
                        lvl = max(0.0, min(1.0, float(volume) / 100.0))
                        _vtable_func(svol, 3, ctypes.c_long, ctypes.c_float, ctypes.c_void_p)(svol, ctypes.c_float(lvl), None)
                    if muted is not None:
                        _vtable_func(svol, 5, ctypes.c_long, ctypes.c_int, ctypes.c_void_p)(svol, 1 if muted else 0, None)
                    updated = True
            finally:
                _com_release(svol)
                _com_release(ctl2)
                _com_release(ctl)
    finally:
        _com_release(sess_enum)
        _com_release(mgr)
        _com_release(def_dev_ptr)
        _com_release(enum_ptr)
    return updated


def list_audio_state() -> dict:
    """List playback audio output devices and active per-application volume sessions."""
    if os.name == "nt":
        return _windows_audio_list()

    devices: list[dict] = []
    sessions: list[dict] = []
    if shutil.which("pactl"):
        def_sink = subprocess.run(["pactl", "get-default-sink"], capture_output=True, text=True, timeout=3).stdout.strip()
        sinks_out = subprocess.run(["pactl", "list", "short", "sinks"], capture_output=True, text=True, timeout=3).stdout
        for line in sinks_out.splitlines():
            parts = line.split("\t")
            if len(parts) >= 2:
                sid = parts[1].strip()
                devices.append({"id": sid, "name": sid[:80], "active": sid == def_sink})
        si_out = subprocess.run(["pactl", "list", "sink-inputs"], capture_output=True, text=True, timeout=3).stdout
        cur: dict | None = None
        for line in si_out.splitlines():
            m_idx = re.match(r"^Sink Input #(\d+)", line.strip())
            if m_idx:
                if cur:
                    sessions.append(cur)
                cur = {"pid": int(m_idx.group(1)), "name": f"Stream #{m_idx.group(1)}", "volume": 100, "muted": False}
            elif cur is not None:
                if "Mute:" in line:
                    cur["muted"] = "yes" in line.lower()
                elif "Volume:" in line:
                    mv = re.search(r"(\d+)%", line)
                    if mv:
                        cur["volume"] = min(150, int(mv.group(1)))
                elif "application.name =" in line:
                    mn = re.search(r'"([^"]+)"', line)
                    if mn:
                        cur["name"] = mn.group(1)[:48]
        if cur:
            sessions.append(cur)
    return {"devices": devices, "sessions": sessions}


def set_audio_output(device_id: str) -> dict:
    """Switch the default audio playback device."""
    if not isinstance(device_id, str) or not device_id.strip():
        raise ValueError("device_id is required")
    clean = device_id.strip()
    if os.name == "nt":
        if not _windows_set_audio_output(clean):
            raise RuntimeError("Could not switch Windows audio output device")
        return {"switched": True, "device_id": clean}
    if shutil.which("pactl"):
        res = subprocess.run(["pactl", "set-default-sink", clean], capture_output=True, timeout=3)
        if res.returncode == 0:
            return {"switched": True, "device_id": clean}
    if shutil.which("wpctl"):
        res = subprocess.run(["wpctl", "set-default", clean], capture_output=True, timeout=3)
        if res.returncode == 0:
            return {"switched": True, "device_id": clean}
    raise RuntimeError("Could not switch Linux audio output device")


def set_app_audio_volume(pid: int, volume: int | None = None, muted: bool | None = None) -> dict:
    """Set per-application volume (0..100) and/or mute state."""
    pid_i = int(pid)
    vol_i = None if volume is None else max(0, min(100, int(volume)))
    muted_b = None if muted is None else bool(muted)
    if os.name == "nt":
        ok = _windows_set_app_volume(pid_i, vol_i, muted_b)
        if not ok:
            raise RuntimeError(f"Audio session for PID {pid_i} not found")
        return {"updated": True, "pid": pid_i, "volume": vol_i, "muted": muted_b}
    if shutil.which("pactl"):
        if vol_i is not None:
            subprocess.run(["pactl", "set-sink-input-volume", str(pid_i), f"{vol_i}%"], capture_output=True, check=False, timeout=3)
        if muted_b is not None:
            subprocess.run(["pactl", "set-sink-input-mute", str(pid_i), "1" if muted_b else "0"], capture_output=True, check=False, timeout=3)
        return {"updated": True, "pid": pid_i, "volume": vol_i, "muted": muted_b}
    raise RuntimeError("Install pactl for Linux per-app audio mixer")
