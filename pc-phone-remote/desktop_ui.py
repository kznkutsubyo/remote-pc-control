"""Desktop Control Center template loader backed by `pc-phone-remote/web/desktop/*`."""
from __future__ import annotations

import hashlib
import json
from pathlib import Path

_WEB_DESKTOP_DIR = Path(__file__).with_name("web") / "desktop"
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


def compute_etag(payload: bytes) -> str:
    """Return a strong quoted SHA-256 ETag value for `payload`."""
    digest = hashlib.sha256(payload).hexdigest()[:20]
    return f'"pcpr-{digest}"'


def desktop_static_asset(name: str) -> tuple[bytes, str] | None:
    """Return `(bytes, content_type)` for allowlisted static assets under `web/desktop/`."""
    allowed = {
        "styles.css": "text/css; charset=utf-8",
        "app.js": "application/javascript; charset=utf-8",
        "index.html": "text/html; charset=utf-8",
    }
    ctype = allowed.get(name)
    if not ctype:
        return None
    target = _WEB_DESKTOP_DIR / name
    if not target.is_file():
        return None
    return _read_cached_text(target).encode("utf-8"), ctype


def desktop_html_bytes(admin_token: str = "") -> bytes:
    """Render the Desktop Control Center HTML from `web/desktop/{index.html,styles.css,app.js}`."""
    tpl = _read_cached_text(_WEB_DESKTOP_DIR / "index.html")
    css = _read_cached_text(_WEB_DESKTOP_DIR / "styles.css")
    js = _read_cached_text(_WEB_DESKTOP_DIR / "app.js")
    token_js = json.dumps(admin_token or "")
    rendered = (
        tpl.replace("/*__STYLES_CSS__*/", css)
        .replace("__ADMIN_TOKEN_JSON__", token_js)
        .replace("/*__APP_JS__*/", js)
    )
    return rendered.encode("utf-8")
