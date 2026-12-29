"""Optional self-signed local HTTPS certificate generation & TLS wrapper for LAN PWA."""
from __future__ import annotations

import email.utils
import hashlib
import ipaddress
import json
import os
import shutil
import ssl
import subprocess
import tempfile
import time
from pathlib import Path

APP_DIR = Path(__file__).resolve().parent
CERTS_DIR = APP_DIR / "certs"
CERT_FILE = CERTS_DIR / "server.crt"
KEY_FILE = CERTS_DIR / "server.key"
META_FILE = CERTS_DIR / "server.meta.json"
RENEW_BEFORE_SEC = 7 * 86400
CERT_VALID_DAYS = 825

_LAST_RENEWAL: dict[str, object] = {"auto_renewed": False, "reason": "", "at": 0}


def _find_openssl() -> str | None:
    found = shutil.which("openssl")
    if found:
        return found
    if os.name == "nt":
        for cand in (
            Path(r"C:\Program Files\Git\usr\bin\openssl.exe"),
            Path(r"C:\Program Files\Git\mingw64\bin\openssl.exe"),
            Path(r"C:\Program Files (x86)\Git\usr\bin\openssl.exe"),
            Path(r"C:\Program Files\OpenSSL-Win64\bin\openssl.exe"),
        ):
            if cand.exists():
                return str(cand)
    return None


def _normalize_ips(ips: list[str] | None = None) -> list[str]:
    out = ["127.0.0.1"]
    seen = {"127.0.0.1"}
    for raw in ips or []:
        try:
            ip = str(ipaddress.ip_address(str(raw).strip()))
            if ip not in seen:
                seen.add(ip)
                out.append(ip)
        except ValueError:
            continue
    return out


def _build_san_entries(ips: list[str] | None = None) -> list[str]:
    return ["DNS:localhost"] + [f"IP:{ip}" for ip in _normalize_ips(ips)]


def cert_sha256_fingerprint(cert_path: Path | None = None) -> str:
    """Return lowercase 64-hex SHA-256 fingerprint of the X.509 certificate, or '' if unavailable."""
    target = cert_path or CERT_FILE
    if not target.exists():
        return ""
    try:
        pem_text = target.read_text("ascii", errors="ignore")
        der_bytes = ssl.PEM_cert_to_DER_cert(pem_text)
        return hashlib.sha256(der_bytes).hexdigest().lower()
    except Exception:
        return ""


def _write_meta(cert_path: Path, san_ips: list[str], expires_at: int) -> None:
    meta_path = META_FILE if cert_path == CERT_FILE else cert_path.with_suffix(".meta.json")
    payload = {
        "sha256": cert_sha256_fingerprint(cert_path),
        "san_ips": san_ips,
        "expires_at": int(expires_at),
        "generated_at": int(time.time()),
    }
    try:
        meta_path.write_text(json.dumps(payload, indent=2), encoding="utf-8")
    except OSError:
        pass


def _inspect_cert_meta(cert_path: Path | None = None) -> tuple[list[str], int | None]:
    """Return (san_ips, expires_at_unix) for an existing certificate."""
    target = cert_path or CERT_FILE
    fp = cert_sha256_fingerprint(target)
    if not fp:
        return [], None

    meta_path = META_FILE if target == CERT_FILE else target.with_suffix(".meta.json")
    if meta_path.exists():
        try:
            meta = json.loads(meta_path.read_text("utf-8"))
            if isinstance(meta, dict) and meta.get("sha256") == fp:
                ips = [str(x) for x in (meta.get("san_ips") or []) if isinstance(x, str)]
                exp = meta.get("expires_at")
                return ips, (int(exp) if isinstance(exp, (int, float)) else None)
        except Exception:
            pass

    decoder = getattr(getattr(ssl, "_ssl", None), "_test_decode_cert", None)
    if callable(decoder):
        try:
            decoded = decoder(str(target))
            ips = [val for kind, val in decoded.get("subjectAltName", ()) if kind == "IP Address"]
            not_after = decoded.get("notAfter")
            exp_ts = None
            if isinstance(not_after, str):
                try:
                    exp_ts = int(ssl.cert_time_to_seconds(not_after))
                except Exception:
                    dt = email.utils.parsedate_to_datetime(not_after)
                    exp_ts = int(dt.timestamp())
            return ips, exp_ts
        except Exception:
            pass

    return [], None


def cert_needs_renewal(ips: list[str] | None = None, cert_path: Path | None = None) -> str:
    """Return '' if the certificate covers `ips` and is not expiring soon, else a short reason code."""
    target = cert_path or CERT_FILE
    if not target.exists():
        return "missing"
    if not cert_sha256_fingerprint(target):
        return "corrupt"
    san_ips, expires_at = _inspect_cert_meta(target)
    now = int(time.time())
    if expires_at is not None:
        if expires_at <= now:
            return "expired"
        if expires_at - now <= RENEW_BEFORE_SEC:
            return "expiring_soon"
    if ips:
        wanted = set(_normalize_ips(ips))
        if not san_ips or not wanted.issubset(set(san_ips)):
            return "ip_changed"
    return ""


def ensure_local_tls_cert(ips: list[str] | None = None, force_regen: bool = False) -> tuple[Path, Path]:
    """Ensure a local self-signed RSA-2048 X.509 cert + private key exist with current LAN SANs."""
    CERTS_DIR.mkdir(parents=True, exist_ok=True)
    norm_ips = _normalize_ips(ips)

    if not force_regen and CERT_FILE.exists() and KEY_FILE.exists():
        reason = cert_needs_renewal(norm_ips, CERT_FILE)
        if not reason:
            return CERT_FILE, KEY_FILE
        _LAST_RENEWAL.update({"auto_renewed": True, "reason": reason, "at": int(time.time())})

    san = ",".join(_build_san_entries(norm_ips))
    expires_at = int(time.time()) + CERT_VALID_DAYS * 86400
    openssl = _find_openssl()
    if openssl:
        cnf_text = (
            "[req]\n"
            "distinguished_name = dn\n"
            "x509_extensions = v3_ext\n"
            "prompt = no\n"
            "[dn]\n"
            "CN = PC Phone Remote Local\n"
            "[v3_ext]\n"
            "basicConstraints = CA:FALSE\n"
            "keyUsage = digitalSignature, keyEncipherment\n"
            "extendedKeyUsage = serverAuth\n"
            f"subjectAltName = {san}\n"
        )
        with tempfile.NamedTemporaryFile("w", suffix=".cnf", delete=False, encoding="utf-8") as tf:
            tf.write(cnf_text)
            cnf_path = Path(tf.name)
        try:
            res = subprocess.run(
                [
                    openssl, "req", "-x509", "-newkey", "rsa:2048", "-nodes",
                    "-days", str(CERT_VALID_DAYS),
                    "-keyout", str(KEY_FILE),
                    "-out", str(CERT_FILE),
                    "-config", str(cnf_path),
                ],
                capture_output=True, text=True, timeout=20,
                creationflags=subprocess.CREATE_NO_WINDOW if os.name == "nt" else 0,
            )
            if res.returncode == 0 and CERT_FILE.exists() and KEY_FILE.exists():
                _write_meta(CERT_FILE, norm_ips, expires_at)
                return CERT_FILE, KEY_FILE
            raise RuntimeError(res.stderr.strip() or "OpenSSL certificate generation failed")
        finally:
            try:
                cnf_path.unlink(missing_ok=True)
            except OSError:
                pass

    try:
        import datetime
        from cryptography import x509
        from cryptography.hazmat.primitives import hashes, serialization
        from cryptography.hazmat.primitives.asymmetric import rsa
        from cryptography.x509.oid import NameOID

        key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
        subject = issuer = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, "PC Phone Remote Local")])
        san_objs: list[x509.GeneralName] = [x509.DNSName("localhost")]
        for ip_txt in norm_ips:
            san_objs.append(x509.IPAddress(ipaddress.ip_address(ip_txt)))
        now = datetime.datetime.now(datetime.timezone.utc)
        cert = (
            x509.CertificateBuilder()
            .subject_name(subject)
            .issuer_name(issuer)
            .public_key(key.public_key())
            .serial_number(x509.random_serial_number())
            .not_valid_before(now - datetime.timedelta(days=1))
            .not_valid_after(now + datetime.timedelta(days=CERT_VALID_DAYS))
            .add_extension(x509.SubjectAlternativeName(san_objs), critical=False)
            .sign(key, hashes.SHA256())
        )
        KEY_FILE.write_bytes(
            key.private_bytes(
                serialization.Encoding.PEM,
                serialization.PrivateFormat.TraditionalOpenSSL,
                serialization.NoEncryption(),
            )
        )
        CERT_FILE.write_bytes(cert.public_bytes(serialization.Encoding.PEM))
        _write_meta(CERT_FILE, norm_ips, expires_at)
        return CERT_FILE, KEY_FILE
    except ImportError:
        pass

    raise RuntimeError("Install OpenSSL (or Git for Windows / python cryptography) to generate a local HTTPS certificate")


def wrap_server_ssl(http_server, cert_path: Path = CERT_FILE, key_path: Path = KEY_FILE) -> None:
    """Wrap a ThreadingHTTPServer socket with TLS."""
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ctx.load_cert_chain(certfile=str(cert_path), keyfile=str(key_path))
    http_server.socket = ctx.wrap_socket(http_server.socket, server_side=True)


def tls_status_snapshot(current_ips: list[str] | None = None) -> dict:
    exists = CERT_FILE.exists() and KEY_FILE.exists()
    fp = cert_sha256_fingerprint(CERT_FILE) if exists else ""
    san_ips, expires_at = _inspect_cert_meta(CERT_FILE) if exists else ([], None)
    needs_renewal = cert_needs_renewal(current_ips, CERT_FILE) if (exists and current_ips) else ""
    return {
        "cert_exists": exists,
        "cert_path": str(CERT_FILE),
        "openssl_available": _find_openssl() is not None,
        "sha256": fp,
        "san_ips": san_ips,
        "expires_at": expires_at,
        "needs_renewal": needs_renewal,
        "auto_renewed": bool(_LAST_RENEWAL.get("auto_renewed", False)),
        "renew_reason": str(_LAST_RENEWAL.get("reason", "")),
    }
