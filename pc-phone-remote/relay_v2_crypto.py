"""Zero-dependency NIST P-256 ECDH + HKDF-SHA256 + AES-256-GCM E2E crypto and RFC 6455 WebSocket framing for Relay v2."""
from __future__ import annotations

import base64
import hashlib
import hmac
import json
import os
import secrets
import socket
import ssl
import struct
import threading
from urllib.parse import urlparse

try:
    from cryptography.hazmat.primitives.asymmetric import ec as _crypto_ec
    from cryptography.hazmat.primitives.ciphers.aead import AESGCM as _CryptoAESGCM
    from cryptography.hazmat.primitives import serialization as _crypto_ser
    _HAS_CRYPTOGRAPHY = True
except ImportError:
    _HAS_CRYPTOGRAPHY = False

E2E_SUITE = "v2-p256-gcm"
WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"

# =============================================================================
# 1. NIST P-256 (secp256r1) ECDH
# =============================================================================

_P256_P = 0xFFFFFFFF00000001000000000000000000000000FFFFFFFFFFFFFFFFFFFFFFFF
_P256_N = 0xFFFFFFFF00000000FFFFFFFFFFFFFFFFBCE6FAADA7179E84F3B9CAC2FC632551
_P256_A = _P256_P - 3
_P256_B = 0x5AC635D8AA3A93E7B3EBBD55769886BC651D06B0CC53B0F63BCE3C3E27D2604B
_P256_GX = 0x6B17D1F2E12C4247F8BCE6E563A440F277037D812DEB33A0F4A13945D898C296
_P256_GY = 0x4FE342E2FE1A7F9B8EE7EB4A7C0F9E162BCE33576B315ECECBB6406837BF51F5


def _p256_is_on_curve(x: int, y: int) -> bool:
    if not (1 <= x < _P256_P and 1 <= y < _P256_P):
        return False
    return (y * y - (x * x * x + _P256_A * x + _P256_B)) % _P256_P == 0


def _jacobian_double(X1: int, Y1: int, Z1: int) -> tuple[int, int, int]:
    if Y1 == 0 or Z1 == 0:
        return (0, 1, 0)
    p = _P256_P
    Y1_sq = (Y1 * Y1) % p
    S = (4 * X1 * Y1_sq) % p
    Z1_sq = (Z1 * Z1) % p
    # Since a = -3 mod p, M = 3*(X1 - Z1^2)*(X1 + Z1^2)
    M = (3 * (X1 - Z1_sq) * (X1 + Z1_sq)) % p
    X3 = (M * M - 2 * S) % p
    Y1_4 = (Y1_sq * Y1_sq) % p
    Y3 = (M * (S - X3) - 8 * Y1_4) % p
    Z3 = (2 * Y1 * Z1) % p
    return (X3, Y3, Z3)


def _jacobian_add(X1: int, Y1: int, Z1: int, X2: int, Y2: int, Z2: int) -> tuple[int, int, int]:
    if Z1 == 0:
        return (X2, Y2, Z2)
    if Z2 == 0:
        return (X1, Y1, Z1)
    p = _P256_P
    Z1_sq = (Z1 * Z1) % p
    Z2_sq = (Z2 * Z2) % p
    U1 = (X1 * Z2_sq) % p
    U2 = (X2 * Z1_sq) % p
    S1 = (Y1 * Z2 * Z2_sq) % p
    S2 = (Y2 * Z1 * Z1_sq) % p
    if U1 == U2:
        if S1 != S2:
            return (0, 1, 0)
        return _jacobian_double(X1, Y1, Z1)
    H = (U2 - U1) % p
    R = (S2 - S1) % p
    H_sq = (H * H) % p
    H_cu = (H * H_sq) % p
    U1_H_sq = (U1 * H_sq) % p
    X3 = (R * R - H_cu - 2 * U1_H_sq) % p
    Y3 = (R * (U1_H_sq - X3) - S1 * H_cu) % p
    Z3 = (H * Z1 * Z2) % p
    return (X3, Y3, Z3)


def _p256_scalar_mult(k: int, px: int, py: int) -> tuple[int, int]:
    if not (1 <= k < _P256_N):
        raise ValueError("Invalid P-256 scalar")
    if not _p256_is_on_curve(px, py):
        raise ValueError("Point is not on NIST P-256 curve")
    RX, RY, RZ = 0, 1, 0
    QX, QY, QZ = px, py, 1
    scalar = k
    while scalar > 0:
        if scalar & 1:
            RX, RY, RZ = _jacobian_add(RX, RY, RZ, QX, QY, QZ)
        QX, QY, QZ = _jacobian_double(QX, QY, QZ)
        scalar >>= 1
    if RZ == 0:
        raise ValueError("ECDH point at infinity")
    inv_z = pow(RZ, _P256_P - 2, _P256_P)
    inv_z2 = (inv_z * inv_z) % _P256_P
    inv_z3 = (inv_z2 * inv_z) % _P256_P
    return ((RX * inv_z2) % _P256_P, (RY * inv_z3) % _P256_P)


def generate_p256_keypair() -> tuple[bytes, bytes]:
    """Returns (private_scalar_32_bytes, sec1_uncompressed_public_65_bytes)."""
    if _HAS_CRYPTOGRAPHY:
        priv = _crypto_ec.generate_private_key(_crypto_ec.SECP256R1())
        priv_int = priv.private_numbers().private_value
        pub_bytes = priv.public_key().public_bytes(
            _crypto_ser.Encoding.X962,
            _crypto_ser.PublicFormat.UncompressedPoint,
        )
        return priv_int.to_bytes(32, "big"), pub_bytes
    k = secrets.randbelow(_P256_N - 1) + 1
    x, y = _p256_scalar_mult(k, _P256_GX, _P256_GY)
    return k.to_bytes(32, "big"), b"\x04" + x.to_bytes(32, "big") + y.to_bytes(32, "big")


def parse_sec1_public_point(pub_bytes: bytes) -> tuple[int, int]:
    if not isinstance(pub_bytes, (bytes, bytearray)) or len(pub_bytes) != 65 or pub_bytes[0] != 0x04:
        raise ValueError("Expected 65-byte uncompressed P-256 public key")
    x = int.from_bytes(pub_bytes[1:33], "big")
    y = int.from_bytes(pub_bytes[33:65], "big")
    if not _p256_is_on_curve(x, y):
        raise ValueError("Public key point is not on NIST P-256")
    return x, y


def p256_ecdh_shared_secret(priv_32: bytes, peer_pub_65: bytes) -> bytes:
    """Computes the 32-byte ECDH shared X coordinate."""
    if len(priv_32) != 32:
        raise ValueError("Expected 32-byte P-256 private scalar")
    px, py = parse_sec1_public_point(peer_pub_65)
    if _HAS_CRYPTOGRAPHY:
        priv_int = int.from_bytes(priv_32, "big")
        if not (1 <= priv_int < _P256_N):
            raise ValueError("Invalid P-256 private scalar")
        pub_nums = _crypto_ec.EllipticCurvePublicNumbers(px, py, _crypto_ec.SECP256R1())
        priv_key = _crypto_ec.derive_private_key(priv_int, _crypto_ec.SECP256R1())
        return priv_key.exchange(_crypto_ec.ECDH(), pub_nums.public_key())
    k = int.from_bytes(priv_32, "big")
    sx, _ = _p256_scalar_mult(k, px, py)
    return sx.to_bytes(32, "big")


# =============================================================================
# 2. RFC 5869 HKDF-SHA256
# =============================================================================

def hkdf_sha256(ikm: bytes, salt: bytes, info: bytes, length: int = 32) -> bytes:
    actual_salt = salt if salt else (b"\x00" * 32)
    prk = hmac.new(actual_salt, ikm, hashlib.sha256).digest()
    okm = bytearray()
    prev = b""
    counter = 1
    while len(okm) < length:
        prev = hmac.new(prk, prev + info + bytes([counter]), hashlib.sha256).digest()
        okm.extend(prev)
        counter += 1
    return bytes(okm[:length])


def derive_e2e_session_keys(
    shared_secret: bytes,
    eph_pub_65: bytes,
    agent_pub_65: bytes,
    agent_id: str,
) -> tuple[bytes, bytes]:
    salt = hashlib.sha256(eph_pub_65 + agent_pub_65).digest()
    aid = (agent_id or "default").encode("utf-8")
    req_key = hkdf_sha256(shared_secret, salt, b"pcpr-relay-e2e-v2-req:" + aid, 32)
    resp_key = hkdf_sha256(shared_secret, salt, b"pcpr-relay-e2e-v2-resp:" + aid, 32)
    return req_key, resp_key


# =============================================================================
# 3. NIST SP 800-38D AES-256-GCM (hardware C fast-path + pure-Python fallback)
# =============================================================================

_SBOX = (
    0x63, 0x7C, 0x77, 0x7B, 0xF2, 0x6B, 0x6F, 0xC5, 0x30, 0x01, 0x67, 0x2B, 0xFE, 0xD7, 0xAB, 0x76,
    0xCA, 0x82, 0xC9, 0x7D, 0xFA, 0x59, 0x47, 0xF0, 0xAD, 0xD4, 0xA2, 0xAF, 0x9C, 0xA4, 0x72, 0xC0,
    0xB7, 0xFD, 0x93, 0x26, 0x36, 0x3F, 0xF7, 0xCC, 0x34, 0xA5, 0xE5, 0xF1, 0x71, 0xD8, 0x31, 0x15,
    0x04, 0xC7, 0x23, 0xC3, 0x18, 0x96, 0x05, 0x9A, 0x07, 0x12, 0x80, 0xE2, 0xEB, 0x27, 0xB2, 0x75,
    0x09, 0x83, 0x2C, 0x1A, 0x1B, 0x6E, 0x5A, 0xA0, 0x52, 0x3B, 0xD6, 0xB3, 0x29, 0xE3, 0x2F, 0x84,
    0x53, 0xD1, 0x00, 0xED, 0x20, 0xFC, 0xB1, 0x5B, 0x6A, 0xCB, 0xBE, 0x39, 0x4A, 0x4C, 0x58, 0xCF,
    0xD0, 0xEF, 0xAA, 0xFB, 0x43, 0x4D, 0x33, 0x85, 0x45, 0xF9, 0x02, 0x7F, 0x50, 0x3C, 0x9F, 0xA8,
    0x51, 0xA3, 0x40, 0x8F, 0x92, 0x9D, 0x38, 0xF5, 0xBC, 0xB6, 0xDA, 0x21, 0x10, 0xFF, 0xF3, 0xD2,
    0xCD, 0x0C, 0x13, 0xEC, 0x5F, 0x97, 0x44, 0x17, 0xC4, 0xA7, 0x7E, 0x3D, 0x64, 0x5D, 0x19, 0x73,
    0x60, 0x81, 0x4F, 0xDC, 0x22, 0x2A, 0x90, 0x88, 0x46, 0xEE, 0xB8, 0x14, 0xDE, 0x5E, 0x0B, 0xDB,
    0xE0, 0x32, 0x3A, 0x0A, 0x49, 0x06, 0x24, 0x5C, 0xC2, 0xD3, 0xAC, 0x62, 0x91, 0x95, 0xE4, 0x79,
    0xE7, 0xC8, 0x37, 0x6D, 0x8D, 0xD5, 0x4E, 0xA9, 0x6C, 0x56, 0xF4, 0xEA, 0x65, 0x7A, 0xAE, 0x08,
    0xBA, 0x78, 0x25, 0x2E, 0x1C, 0xA6, 0xB4, 0xC6, 0xE8, 0xDD, 0x74, 0x1F, 0x4B, 0xBD, 0x8B, 0x8A,
    0x70, 0x3E, 0xB5, 0x66, 0x48, 0x03, 0xF6, 0x0E, 0x61, 0x35, 0x57, 0xB9, 0x86, 0xC1, 0x1D, 0x9E,
    0xE1, 0xF8, 0x98, 0x11, 0x69, 0xD9, 0x8E, 0x94, 0x9B, 0x1E, 0x87, 0xE9, 0xCE, 0x55, 0x28, 0xDF,
    0x8C, 0xA1, 0x89, 0x0D, 0xBF, 0xE6, 0x42, 0x68, 0x41, 0x99, 0x2D, 0x0F, 0xB0, 0x54, 0xBB, 0x16,
)

_RCON = (0x00, 0x01, 0x02, 0x04, 0x08, 0x10, 0x20, 0x40, 0x80, 0x1B, 0x36)
_XTIME = tuple(((i << 1) ^ 0x1B) & 0xFF if (i & 0x80) else (i << 1) for i in range(256))


def _aes256_expand_key(key: bytes) -> list[list[int]]:
    if len(key) != 32:
        raise ValueError("AES-256 requires a 32-byte key")
    w: list[list[int]] = [list(key[i : i + 4]) for i in range(0, 32, 4)]
    for i in range(8, 60):
        temp = list(w[i - 1])
        if i % 8 == 0:
            temp = [_SBOX[temp[1]] ^ _RCON[i // 8], _SBOX[temp[2]], _SBOX[temp[3]], _SBOX[temp[0]]]
        elif i % 8 == 4:
            temp = [_SBOX[b] for b in temp]
        prev = w[i - 8]
        w.append([prev[j] ^ temp[j] for j in range(4)])
    round_keys: list[list[int]] = []
    for r in range(15):
        rk = []
        for c in range(4):
            rk.extend(w[r * 4 + c])
        round_keys.append(rk)
    return round_keys


def _aes256_encrypt_block(block16: bytes, round_keys: list[list[int]]) -> bytes:
    rk0 = round_keys[0]
    s = [block16[i] ^ rk0[i] for i in range(16)]
    sbox = _SBOX
    xt = _XTIME
    for r in range(1, 14):
        rk = round_keys[r]
        # SubBytes + ShiftRows combined
        t0, t1, t2, t3 = sbox[s[0]], sbox[s[5]], sbox[s[10]], sbox[s[15]]
        t4, t5, t6, t7 = sbox[s[4]], sbox[s[9]], sbox[s[14]], sbox[s[3]]
        t8, t9, t10, t11 = sbox[s[8]], sbox[s[13]], sbox[s[2]], sbox[s[7]]
        t12, t13, t14, t15 = sbox[s[12]], sbox[s[1]], sbox[s[6]], sbox[s[11]]
        # MixColumns + AddRoundKey
        u = t0 ^ t1 ^ t2 ^ t3
        s[0] = t0 ^ u ^ xt[t0 ^ t1] ^ rk[0]
        s[1] = t1 ^ u ^ xt[t1 ^ t2] ^ rk[1]
        s[2] = t2 ^ u ^ xt[t2 ^ t3] ^ rk[2]
        s[3] = t3 ^ u ^ xt[t3 ^ t0] ^ rk[3]

        u = t4 ^ t5 ^ t6 ^ t7
        s[4] = t4 ^ u ^ xt[t4 ^ t5] ^ rk[4]
        s[5] = t5 ^ u ^ xt[t5 ^ t6] ^ rk[5]
        s[6] = t6 ^ u ^ xt[t6 ^ t7] ^ rk[6]
        s[7] = t7 ^ u ^ xt[t7 ^ t4] ^ rk[7]

        u = t8 ^ t9 ^ t10 ^ t11
        s[8] = t8 ^ u ^ xt[t8 ^ t9] ^ rk[8]
        s[9] = t9 ^ u ^ xt[t9 ^ t10] ^ rk[9]
        s[10] = t10 ^ u ^ xt[t10 ^ t11] ^ rk[10]
        s[11] = t11 ^ u ^ xt[t11 ^ t8] ^ rk[11]

        u = t12 ^ t13 ^ t14 ^ t15
        s[12] = t12 ^ u ^ xt[t12 ^ t13] ^ rk[12]
        s[13] = t13 ^ u ^ xt[t13 ^ t14] ^ rk[13]
        s[14] = t14 ^ u ^ xt[t14 ^ t15] ^ rk[14]
        s[15] = t15 ^ u ^ xt[t15 ^ t12] ^ rk[15]

    rk14 = round_keys[14]
    return bytes((
        sbox[s[0]] ^ rk14[0], sbox[s[5]] ^ rk14[1], sbox[s[10]] ^ rk14[2], sbox[s[15]] ^ rk14[3],
        sbox[s[4]] ^ rk14[4], sbox[s[9]] ^ rk14[5], sbox[s[14]] ^ rk14[6], sbox[s[3]] ^ rk14[7],
        sbox[s[8]] ^ rk14[8], sbox[s[13]] ^ rk14[9], sbox[s[2]] ^ rk14[10], sbox[s[7]] ^ rk14[11],
        sbox[s[12]] ^ rk14[12], sbox[s[1]] ^ rk14[13], sbox[s[6]] ^ rk14[14], sbox[s[11]] ^ rk14[15],
    ))


def _gf128_mul(x: int, y: int) -> int:
    z = 0
    v = y
    for i in range(127, -1, -1):
        if (x >> i) & 1:
            z ^= v
        if v & 1:
            v = (v >> 1) ^ (0xE1 << 120)
        else:
            v >>= 1
    return z


def _ghash(h_int: int, aad: bytes, ciphertext: bytes) -> int:
    y = 0
    for off in range(0, len(aad), 16):
        blk = aad[off : off + 16]
        if len(blk) < 16:
            blk = blk + b"\x00" * (16 - len(blk))
        y = _gf128_mul(y ^ int.from_bytes(blk, "big"), h_int)
    for off in range(0, len(ciphertext), 16):
        blk = ciphertext[off : off + 16]
        if len(blk) < 16:
            blk = blk + b"\x00" * (16 - len(blk))
        y = _gf128_mul(y ^ int.from_bytes(blk, "big"), h_int)
    len_blk = struct.pack(">QQ", len(aad) * 8, len(ciphertext) * 8)
    y = _gf128_mul(y ^ int.from_bytes(len_blk, "big"), h_int)
    return y


def _aes256_gctr(round_keys: list[list[int]], iv12: bytes, counter_start: int, data: bytes) -> bytes:
    if not data:
        return b""
    out = bytearray(len(data))
    ctr = counter_start
    for off in range(0, len(data), 16):
        cb = iv12 + struct.pack(">I", ctr & 0xFFFFFFFF)
        ctr = (ctr + 1) & 0xFFFFFFFF
        ks = _aes256_encrypt_block(cb, round_keys)
        chunk = data[off : off + 16]
        for j in range(len(chunk)):
            out[off + j] = chunk[j] ^ ks[j]
    return bytes(out)


def aes256_gcm_encrypt(key32: bytes, iv12: bytes, plaintext: bytes, aad: bytes = b"") -> bytes:
    """Returns ciphertext || 16-byte GCM tag."""
    if len(key32) != 32 or len(iv12) != 12:
        raise ValueError("AES-256-GCM requires 32-byte key and 12-byte IV")
    if _HAS_CRYPTOGRAPHY:
        return _CryptoAESGCM(key32).encrypt(iv12, plaintext, aad or None)
    rks = _aes256_expand_key(key32)
    h_int = int.from_bytes(_aes256_encrypt_block(b"\x00" * 16, rks), "big")
    ct = _aes256_gctr(rks, iv12, 2, plaintext)
    s_int = _ghash(h_int, aad, ct)
    j0_enc = int.from_bytes(_aes256_encrypt_block(iv12 + b"\x00\x00\x00\x01", rks), "big")
    tag = (s_int ^ j0_enc).to_bytes(16, "big")
    return ct + tag


def aes256_gcm_decrypt(key32: bytes, iv12: bytes, ct_and_tag: bytes, aad: bytes = b"") -> bytes:
    """Verifies 16-byte GCM tag in constant time and returns plaintext."""
    if len(key32) != 32 or len(iv12) != 12 or len(ct_and_tag) < 16:
        raise ValueError("Invalid AES-256-GCM parameters or ciphertext")
    if _HAS_CRYPTOGRAPHY:
        return _CryptoAESGCM(key32).decrypt(iv12, ct_and_tag, aad or None)
    ct = ct_and_tag[:-16]
    tag = ct_and_tag[-16:]
    rks = _aes256_expand_key(key32)
    h_int = int.from_bytes(_aes256_encrypt_block(b"\x00" * 16, rks), "big")
    s_int = _ghash(h_int, aad, ct)
    j0_enc = int.from_bytes(_aes256_encrypt_block(iv12 + b"\x00\x00\x00\x01", rks), "big")
    expected_tag = (s_int ^ j0_enc).to_bytes(16, "big")
    if not hmac.compare_digest(tag, expected_tag):
        raise ValueError("AES-256-GCM authentication tag mismatch")
    return _aes256_gctr(rks, iv12, 2, ct)


# =============================================================================
# 4. High-Level E2E Envelope Helpers (Client <-> Agent)
# =============================================================================

def e2e_public_fingerprint(pub65: bytes) -> str:
    return hashlib.sha256(pub65).hexdigest()


def seal_e2e_request(
    payload: dict,
    agent_pub_b64: str,
    agent_id: str = "default",
) -> tuple[dict, bytes]:
    """Client seals a JSON request for `agent_pub_b64`. Returns `(envelope_dict, resp_key32)`."""
    agent_pub = base64.b64decode(agent_pub_b64)
    eph_priv, eph_pub = generate_p256_keypair()
    shared = p256_ecdh_shared_secret(eph_priv, agent_pub)
    req_key, resp_key = derive_e2e_session_keys(shared, eph_pub, agent_pub, agent_id)
    iv = os.urandom(12)
    aad = f"pcpr-e2e-req:{agent_id}".encode("utf-8")
    ct = aes256_gcm_encrypt(req_key, iv, json.dumps(payload, separators=(",", ":")).encode("utf-8"), aad)
    envelope = {
        "e2e": E2E_SUITE,
        "agent_id": agent_id,
        "eph_pub": base64.b64encode(eph_pub).decode("ascii"),
        "iv": base64.b64encode(iv).decode("ascii"),
        "ct": base64.b64encode(ct).decode("ascii"),
    }
    return envelope, resp_key


def open_e2e_request(
    envelope: dict,
    agent_priv32: bytes,
    agent_pub65: bytes,
    default_agent_id: str = "default",
) -> tuple[dict, bytes, str]:
    """Agent opens an incoming E2E request envelope. Returns `(payload_dict, resp_key32, agent_id)`."""
    if not isinstance(envelope, dict) or envelope.get("e2e") != E2E_SUITE:
        raise ValueError("Unsupported E2E envelope suite")
    agent_id = str(envelope.get("agent_id") or default_agent_id)
    eph_pub = base64.b64decode(str(envelope.get("eph_pub") or ""))
    iv = base64.b64decode(str(envelope.get("iv") or ""))
    ct = base64.b64decode(str(envelope.get("ct") or ""))
    shared = p256_ecdh_shared_secret(agent_priv32, eph_pub)
    req_key, resp_key = derive_e2e_session_keys(shared, eph_pub, agent_pub65, agent_id)
    aad = f"pcpr-e2e-req:{agent_id}".encode("utf-8")
    pt = aes256_gcm_decrypt(req_key, iv, ct, aad)
    obj = json.loads(pt.decode("utf-8"))
    if not isinstance(obj, dict):
        raise ValueError("Decrypted E2E payload must be a JSON object")
    return obj, resp_key, agent_id


def seal_e2e_response(response_obj: dict, resp_key32: bytes, agent_id: str = "default") -> dict:
    iv = os.urandom(12)
    aad = f"pcpr-e2e-resp:{agent_id}".encode("utf-8")
    ct = aes256_gcm_encrypt(resp_key32, iv, json.dumps(response_obj, separators=(",", ":")).encode("utf-8"), aad)
    return {
        "e2e": E2E_SUITE,
        "agent_id": agent_id,
        "iv": base64.b64encode(iv).decode("ascii"),
        "ct": base64.b64encode(ct).decode("ascii"),
    }


def open_e2e_response(envelope: dict, resp_key32: bytes, agent_id: str = "default") -> dict:
    if not isinstance(envelope, dict) or envelope.get("e2e") != E2E_SUITE:
        raise ValueError("Expected E2E encrypted response envelope")
    iv = base64.b64decode(str(envelope.get("iv") or ""))
    ct = base64.b64decode(str(envelope.get("ct") or ""))
    aad = f"pcpr-e2e-resp:{agent_id}".encode("utf-8")
    pt = aes256_gcm_decrypt(resp_key32, iv, ct, aad)
    obj = json.loads(pt.decode("utf-8"))
    if not isinstance(obj, dict):
        raise ValueError("Invalid E2E response object")
    return obj


# =============================================================================
# 5. RFC 6455 WebSocket Framing & Client/Server Helpers
# =============================================================================

def compute_ws_accept(sec_ws_key: str) -> str:
    digest = hashlib.sha1((sec_ws_key.strip() + WS_GUID).encode("ascii")).digest()
    return base64.b64encode(digest).decode("ascii")


class WebSocketClosed(OSError):
    pass


class WebSocketConnection:
    """Thread-safe RFC 6455 WebSocket connection supporting client (masked) and server (unmasked) roles."""

    def __init__(self, sock: socket.socket, is_client: bool, initial_buffer: bytes = b""):
        self.sock = sock
        self.is_client = is_client
        self._rx_buf = bytearray(initial_buffer)
        self._tx_lock = threading.Lock()
        self._closed = False

    @property
    def closed(self) -> bool:
        return self._closed

    def _recv_exact(self, n: int) -> bytes:
        while len(self._rx_buf) < n:
            chunk = self.sock.recv(max(16384, n - len(self._rx_buf)))
            if not chunk:
                self._closed = True
                raise WebSocketClosed("WebSocket EOF")
            self._rx_buf.extend(chunk)
        out = bytes(self._rx_buf[:n])
        del self._rx_buf[:n]
        return out

    def send_frame(self, opcode: int, payload: bytes = b"") -> None:
        if self._closed:
            raise WebSocketClosed("WebSocket already closed")
        length = len(payload)
        mask_bit = 0x80 if self.is_client else 0x00
        hdr = bytearray([0x80 | (opcode & 0x0F)])
        if length < 126:
            hdr.append(mask_bit | length)
        elif length < 65536:
            hdr.append(mask_bit | 126)
            hdr.extend(struct.pack(">H", length))
        else:
            hdr.append(mask_bit | 127)
            hdr.extend(struct.pack(">Q", length))

        if self.is_client:
            mask = os.urandom(4)
            hdr.extend(mask)
            if payload:
                masked = bytearray(payload)
                m0, m1, m2, m3 = mask[0], mask[1], mask[2], mask[3]
                for i in range(length):
                    r = i & 3
                    masked[i] ^= m0 if r == 0 else (m1 if r == 1 else (m2 if r == 2 else m3))
                frame = bytes(hdr) + bytes(masked)
            else:
                frame = bytes(hdr)
        else:
            frame = bytes(hdr) + payload

        with self._tx_lock:
            try:
                self.sock.sendall(frame)
            except OSError as exc:
                self._closed = True
                raise WebSocketClosed(str(exc)) from exc

    def send_json(self, obj: dict) -> None:
        self.send_frame(0x1, json.dumps(obj, separators=(",", ":")).encode("utf-8"))

    def send_ping(self, data: bytes = b"pcpr") -> None:
        self.send_frame(0x9, data[:125])

    def recv_message(self, max_bytes: int = 16 * 1024 * 1024) -> tuple[int, bytes]:
        msg_opcode: int | None = None
        fragments = bytearray()
        while True:
            b0, b1 = self._recv_exact(2)
            fin = bool(b0 & 0x80)
            opcode = b0 & 0x0F
            masked = bool(b1 & 0x80)
            length = b1 & 0x7F
            if length == 126:
                (length,) = struct.unpack(">H", self._recv_exact(2))
            elif length == 127:
                (length,) = struct.unpack(">Q", self._recv_exact(8))
            if length > max_bytes or len(fragments) + length > max_bytes:
                self.close()
                raise WebSocketClosed("WebSocket frame exceeds maximum size")
            mask_key = self._recv_exact(4) if masked else b""
            data = bytearray(self._recv_exact(length)) if length else bytearray()
            if masked and data:
                m0, m1, m2, m3 = mask_key[0], mask_key[1], mask_key[2], mask_key[3]
                for i in range(length):
                    r = i & 3
                    data[i] ^= m0 if r == 0 else (m1 if r == 1 else (m2 if r == 2 else m3))

            if opcode == 0x8:  # Close
                self._closed = True
                try:
                    self.send_frame(0x8, b"")
                except Exception:
                    pass
                raise WebSocketClosed("Peer closed WebSocket")
            if opcode == 0x9:  # Ping -> auto-Pong
                try:
                    self.send_frame(0xA, bytes(data[:125]))
                except Exception:
                    pass
                continue
            if opcode == 0xA:  # Pong
                continue
            if opcode in (0x1, 0x2):
                msg_opcode = opcode
                fragments.extend(data)
            elif opcode == 0x0:
                if msg_opcode is None:
                    raise WebSocketClosed("Unexpected continuation frame")
                fragments.extend(data)
            else:
                raise WebSocketClosed(f"Unsupported WebSocket opcode {opcode}")

            if fin and msg_opcode is not None:
                return msg_opcode, bytes(fragments)

    def recv_json(self, max_bytes: int = 16 * 1024 * 1024) -> dict:
        _, raw = self.recv_message(max_bytes=max_bytes)
        obj = json.loads(raw.decode("utf-8"))
        if not isinstance(obj, dict):
            raise ValueError("Expected JSON object over WebSocket")
        return obj

    def close(self) -> None:
        if not self._closed:
            try:
                self.send_frame(0x8, b"")
            except Exception:
                pass
        self._closed = True
        try:
            self.sock.close()
        except OSError:
            pass


def ws_client_connect(
    url: str,
    headers: dict[str, str] | None = None,
    timeout: float = 15.0,
    ssl_context: ssl.SSLContext | None = None,
) -> WebSocketConnection:
    """Opens an RFC 6455 client WebSocket connection to ws://, wss://, http://, or https:// URL."""
    parsed = urlparse(url)
    scheme = parsed.scheme.lower()
    use_tls = scheme in {"wss", "https"}
    if scheme not in {"ws", "wss", "http", "https"} or not parsed.hostname:
        raise ValueError(f"Invalid WebSocket URL: {url}")
    port = parsed.port or (443 if use_tls else 80)
    path = parsed.path or "/"
    if parsed.query:
        path = f"{path}?{parsed.query}"

    raw_sock = socket.create_connection((parsed.hostname, port), timeout=timeout)
    try:
        if use_tls:
            ctx = ssl_context or ssl.create_default_context()
            sock: socket.socket = ctx.wrap_socket(raw_sock, server_hostname=parsed.hostname)
        else:
            sock = raw_sock
        ws_key = base64.b64encode(os.urandom(16)).decode("ascii")
        host_hdr = parsed.hostname if (port in (80, 443)) else f"{parsed.hostname}:{port}"
        req_lines = [
            f"GET {path} HTTP/1.1",
            f"Host: {host_hdr}",
            "Upgrade: websocket",
            "Connection: Upgrade",
            f"Sec-WebSocket-Key: {ws_key}",
            "Sec-WebSocket-Version: 13",
        ]
        for hk, hv in (headers or {}).items():
            req_lines.append(f"{hk}: {hv}")
        req_lines.append("\r\n")
        sock.sendall("\r\n".join(req_lines).encode("utf-8"))

        resp_buf = bytearray()
        while b"\r\n\r\n" not in resp_buf:
            chunk = sock.recv(4096)
            if not chunk:
                raise WebSocketClosed("Handshake EOF")
            resp_buf.extend(chunk)
            if len(resp_buf) > 32768:
                raise WebSocketClosed("Oversized handshake headers")

        hdr_end = resp_buf.index(b"\r\n\r\n")
        hdr_block = resp_buf[:hdr_end].decode("iso-8859-1")
        leftover = bytes(resp_buf[hdr_end + 4 :])
        lines = hdr_block.split("\r\n")
        status_line = lines[0]
        parts = status_line.split()
        if len(parts) < 2 or parts[1] != "101":
            raise WebSocketClosed(f"WebSocket upgrade rejected: {status_line}")
        resp_headers: dict[str, str] = {}
        for line in lines[1:]:
            if ":" in line:
                k, v = line.split(":", 1)
                resp_headers[k.strip().lower()] = v.strip()
        if resp_headers.get("sec-websocket-accept") != compute_ws_accept(ws_key):
            raise WebSocketClosed("Invalid Sec-WebSocket-Accept")
        sock.settimeout(None)
        return WebSocketConnection(sock, is_client=True, initial_buffer=leftover)
    except Exception:
        try:
            raw_sock.close()
        except OSError:
            pass
        raise
