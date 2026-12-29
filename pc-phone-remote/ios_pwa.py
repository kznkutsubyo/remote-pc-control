"""Mobile Progressive Web App template loader backed by `pc-phone-remote/web/pwa/*`."""
from __future__ import annotations

import html
import json
from pathlib import Path

_WEB_PWA_DIR = Path(__file__).with_name("web") / "pwa"
_CACHE: dict[str, tuple[float, str]] = {}


def _read_cached_text(path: Path) -> str:
    st = path.stat()
    key = str(path)
    hit = _CACHE.get(key)
    if hit and hit[0] == st.st_mtime:
        return hit[1]
    txt = path.read_text("utf-8")
    _CACHE[key] = (st.st_mtime, txt)
    return txt


def pwa_manifest_bytes() -> bytes:
    """Return Web App Manifest JSON from `web/pwa/manifest.json`."""
    return _read_cached_text(_WEB_PWA_DIR / "manifest.json").encode("utf-8")


def pwa_service_worker_bytes() -> bytes:
    """Return Service Worker script from `web/pwa/sw.js`."""
    return _read_cached_text(_WEB_PWA_DIR / "sw.js").encode("utf-8")


def pwa_static_asset(name: str) -> tuple[bytes, str] | None:
    """Return `(bytes, content_type)` for allowlisted static assets under `web/pwa/`."""
    allowed = {
        "styles.css": "text/css; charset=utf-8",
        "app.js": "application/javascript; charset=utf-8",
        "sw.js": "application/javascript; charset=utf-8",
        "manifest.json": "application/manifest+json; charset=utf-8",
        "index.html": "text/html; charset=utf-8",
    }
    ctype = allowed.get(name)
    if not ctype:
        return None
    target = _WEB_PWA_DIR / name
    if not target.is_file():
        return None
    return _read_cached_text(target).encode("utf-8"), ctype


def pwa_html_bytes(authenticated: bool, hostname: str = "My PC", os_name: str = "windows") -> bytes:
    """Render the iOS & mobile PWA interface served at `/app` from `web/pwa/*`."""
    tpl = _read_cached_text(_WEB_PWA_DIR / "index.html")
    css = _read_cached_text(_WEB_PWA_DIR / "styles.css")
    js = _read_cached_text(_WEB_PWA_DIR / "app.js")
    boot_json = json.dumps({"authed": bool(authenticated), "os": str(os_name or "windows")})
    rendered = (
        tpl.replace("/*__STYLES_CSS__*/", css)
        .replace("__HOSTNAME_HTML__", html.escape(hostname or "My PC"))
        .replace("__BOOT_JSON__", boot_json)
        .replace("/*__APP_JS__*/", js)
    )
    return rendered.encode("utf-8")
