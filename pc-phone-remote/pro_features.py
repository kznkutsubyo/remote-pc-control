"""Facade module re-exporting domain modules (`screen_control`, `input_control`, `audio_windows`, `display_control`, `process_control`)."""
from __future__ import annotations

import urllib.request  # Re-exported so `patch("pro_features.urllib.request.urlopen")` continues to work

from audio_windows import (
    _GUID,
    _PROPERTYKEY,
    _PROPVARIANT,
    _com_release,
    _ole32,
    _vtable_func,
    list_audio_state,
    set_app_audio_volume,
    set_audio_output,
)
from display_control import (
    MONITOR_PROFILES,
    get_display_brightness,
    list_display_modes,
    set_display_brightness,
    set_display_refresh_rate,
    set_monitor_profile,
    set_night_light,
    turn_display_off,
)
from input_control import (
    HOTKEYS,
    MAX_CLIPBOARD_BYTES,
    MAX_TYPE_CHARS,
    get_clipboard_text,
    send_hotkey,
    set_clipboard_text,
    type_unicode_text,
)
from process_control import (
    APP_VERSION,
    GITHUB_REPO,
    PROTECTED_PROCESS_NAMES,
    _parse_ver,
    apply_verified_github_update,
    autofix_wol_windows,
    check_github_updates,
    diagnose_wol,
    kill_process_safe as _kill_process_safe_impl,
    parse_sha256_sums,
    psutil,
    run_custom_button,
    sanitize_custom_buttons,
)
from screen_control import (
    _grab_screen_rgb,
    _mss_mod,
    capture_screen_frame as _capture_screen_frame_impl,
    capture_screen_jpeg as _capture_screen_jpeg_impl,
    list_monitors,
    tap_screen,
)


def capture_screen_frame(
    monitor_idx: int = 0,
    max_width: int = 960,
    quality: int = 60,
    *,
    fast_stream: bool = False,
    prev_hash: bytes | None = None,
) -> tuple[bytes, int, int, list[dict], bytes]:
    return _capture_screen_frame_impl(
        monitor_idx=monitor_idx,
        max_width=max_width,
        quality=quality,
        fast_stream=fast_stream,
        prev_hash=prev_hash,
        grab_fn=_grab_screen_rgb,
    )


def capture_screen_jpeg(
    monitor_idx: int = 0,
    max_width: int = 960,
    quality: int = 60,
    *,
    fast_stream: bool = False,
    prev_hash: bytes | None = None,
) -> tuple[bytes, int, int, list[dict]]:
    return _capture_screen_jpeg_impl(
        monitor_idx=monitor_idx,
        max_width=max_width,
        quality=quality,
        fast_stream=fast_stream,
        prev_hash=prev_hash,
        grab_fn=_grab_screen_rgb,
    )


def kill_process_safe(pid: int) -> dict:
    return _kill_process_safe_impl(pid, psutil_mod=psutil)


__all__ = [
    "APP_VERSION",
    "GITHUB_REPO",
    "HOTKEYS",
    "MAX_CLIPBOARD_BYTES",
    "MAX_TYPE_CHARS",
    "PROTECTED_PROCESS_NAMES",
    "_GUID",
    "_PROPERTYKEY",
    "_PROPVARIANT",
    "_com_release",
    "_grab_screen_rgb",
    "_mss_mod",
    "_ole32",
    "_parse_ver",
    "_vtable_func",
    "apply_verified_github_update",
    "autofix_wol_windows",
    "capture_screen_frame",
    "capture_screen_jpeg",
    "check_github_updates",
    "diagnose_wol",
    "get_clipboard_text",
    "get_display_brightness",
    "kill_process_safe",
    "list_audio_state",
    "list_display_modes",
    "list_monitors",
    "MONITOR_PROFILES",
    "parse_sha256_sums",
    "psutil",
    "run_custom_button",
    "sanitize_custom_buttons",
    "send_hotkey",
    "set_app_audio_volume",
    "set_audio_output",
    "set_clipboard_text",
    "set_display_brightness",
    "set_display_refresh_rate",
    "set_monitor_profile",
    "set_night_light",
    "tap_screen",
    "turn_display_off",
    "type_unicode_text",
    "urllib",
]
