"""Local security audit feed (bounded ring buffer) and admin-approved local scripts catalog."""
from __future__ import annotations

import json
import os
import re
import subprocess
import threading
import time
import uuid
from pathlib import Path

MAX_AUDIT_ENTRIES = 200
MAX_SCRIPTS = 24
_AUDIT_LOCK = threading.RLock()


def audit_log_path(config_dir: Path) -> Path:
    return config_dir / "audit_log.json"


def _read_events_locked(path: Path) -> list[dict]:
    if not path.exists():
        return []
    try:
        raw = json.loads(path.read_text("utf-8"))
        if isinstance(raw, list):
            return [e for e in raw if isinstance(e, dict)]
    except (OSError, ValueError):
        pass
    return []


def _write_events_locked(path: Path, events: list[dict]) -> None:
    try:
        path.parent.mkdir(parents=True, exist_ok=True)
        tmp = path.with_suffix(".json.tmp")
        tmp.write_text(json.dumps(events[-MAX_AUDIT_ENTRIES:], ensure_ascii=False, indent=2), "utf-8")
        tmp.replace(path)
    except OSError:
        pass


def record_audit_event(
    config_dir: Path,
    category: str,
    action: str,
    *,
    actor: str = "Unknown",
    platform: str = "",
    ip: str = "",
    detail: str = "",
    ok: bool = True,
) -> dict:
    """Append a bounded security/action audit event to `audit_log.json`."""
    entry = {
        "id": uuid.uuid4().hex[:12],
        "ts": int(time.time()),
        "category": (str(category or "system")[:24]),
        "action": (str(action or "")[:64]),
        "actor": (str(actor or "Device")[:64]),
        "platform": (str(platform or "")[:20]),
        "ip": (str(ip or "")[:64]),
        "detail": (str(detail or "")[:180]),
        "ok": bool(ok),
    }
    path = audit_log_path(config_dir)
    with _AUDIT_LOCK:
        events = _read_events_locked(path)
        events.append(entry)
        if len(events) > MAX_AUDIT_ENTRIES:
            events = events[-MAX_AUDIT_ENTRIES:]
        _write_events_locked(path, events)
    return entry


def list_audit_events(config_dir: Path, limit: int = 60) -> list[dict]:
    """Return most recent audit events (newest first)."""
    lim = max(1, min(MAX_AUDIT_ENTRIES, int(limit or 60)))
    path = audit_log_path(config_dir)
    with _AUDIT_LOCK:
        events = _read_events_locked(path)
    return list(reversed(events[-lim:]))


def clear_audit_events(config_dir: Path) -> int:
    """Clear stored audit events and return how many were removed."""
    path = audit_log_path(config_dir)
    with _AUDIT_LOCK:
        events = _read_events_locked(path)
        count = len(events)
        _write_events_locked(path, [])
    return count


def sanitize_scripts_catalog(raw: object) -> list[dict]:
    """Validate admin-configured local script entries (editable only from local /desktop)."""
    if not isinstance(raw, list):
        return []
    out: list[dict] = []
    seen: set[str] = set()
    for item in raw[:MAX_SCRIPTS]:
        if not isinstance(item, dict):
            continue
        sid = re.sub(r"[^a-zA-Z0-9_-]", "", str(item.get("id") or ""))[:32] or f"script_{len(out) + 1}"
        if sid in seen:
            sid = f"{sid}_{len(out) + 1}"
        name = str(item.get("name") or "").strip()[:48]
        description = str(item.get("description") or "").strip()[:140]
        command = str(item.get("command") or "").strip()[:400]
        if not name or not command:
            continue
        try:
            timeout_sec = max(1, min(60, int(item.get("timeout_sec", 15))))
        except (TypeError, ValueError):
            timeout_sec = 15
        require_confirm = bool(item.get("require_confirm", True))
        seen.add(sid)
        out.append({
            "id": sid,
            "name": name,
            "description": description,
            "command": command,
            "timeout_sec": timeout_sec,
            "require_confirm": require_confirm,
        })
    return out


def public_scripts_list(catalog: list[dict]) -> list[dict]:
    """Expose verified scripts metadata without exposing raw privileged commands unnecessarily."""
    return [
        {
            "id": s["id"],
            "name": s["name"],
            "description": s.get("description", ""),
            "timeout_sec": int(s.get("timeout_sec", 15)),
            "require_confirm": bool(s.get("require_confirm", True)),
        }
        for s in sanitize_scripts_catalog(catalog)
    ]


def run_verified_script(catalog: list[dict], script_id: str, confirmed: bool = False) -> dict:
    """Execute one PC-owner-registered script by allowlisted ID."""
    clean_catalog = sanitize_scripts_catalog(catalog)
    entry = next((s for s in clean_catalog if s["id"] == script_id), None)
    if entry is None:
        raise ValueError("Script not found")
    if entry["require_confirm"] and confirmed is not True:
        raise PermissionError("Confirmation required on phone")

    timeout = int(entry.get("timeout_sec", 15))
    cmd = entry["command"]
    if os.name == "nt":
        proc_args = ["powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-Command", cmd]
        kwargs: dict = {"creationflags": subprocess.CREATE_NO_WINDOW}
    else:
        proc_args = ["/bin/sh", "-c", cmd]
        kwargs = {}

    try:
        res = subprocess.run(
            proc_args,
            capture_output=True,
            text=True,
            timeout=timeout,
            encoding="utf-8",
            errors="replace",
            **kwargs,
        )
    except subprocess.TimeoutExpired:
        return {
            "ok": False,
            "id": entry["id"],
            "name": entry["name"],
            "exit_code": -1,
            "stdout": "",
            "stderr": f"Script timed out after {timeout}s",
        }
    return {
        "ok": res.returncode == 0,
        "id": entry["id"],
        "name": entry["name"],
        "exit_code": res.returncode,
        "stdout": (res.stdout or "")[:4000],
        "stderr": (res.stderr or "")[:2000],
    }
