"""Zero-dependency RFC 6762 / RFC 6763 mDNS & DNS-SD responder for `_pcphoneremote._tcp.local.`."""
from __future__ import annotations

import os
import re
import socket
import struct
import threading
from typing import Callable

MDNS_GROUP = "224.0.0.251"
MDNS_PORT = 5353
SERVICE_TYPE = "_pcphoneremote._tcp.local."
DNS_SD_SERVICES = "_services._dns-sd._udp.local."

QTYPE_A = 1
QTYPE_PTR = 12
QTYPE_TXT = 16
QTYPE_SRV = 33
QTYPE_ANY = 255
CLASS_IN = 1
CLASS_FLUSH = 0x8001


def _sanitize_label(raw: str, fallback: str = "My-PC") -> str:
    cleaned = re.sub(r"[^A-Za-z0-9_-]", "-", (raw or "").strip()).strip("-")
    return (cleaned[:48] or fallback)


def encode_dns_name(fqdn: str) -> bytes:
    parts = [p for p in fqdn.strip(".").split(".") if p]
    out = bytearray()
    for part in parts:
        raw = part.encode("utf-8")[:63]
        out.append(len(raw))
        out.extend(raw)
    out.append(0)
    return bytes(out)


def decode_dns_name(packet: bytes, offset: int) -> tuple[str, int]:
    labels: list[str] = []
    cur = offset
    jumped = False
    next_offset = offset
    seen_offsets: set[int] = set()
    while cur < len(packet):
        if cur in seen_offsets:
            raise ValueError("DNS compression pointer loop")
        seen_offsets.add(cur)
        length = packet[cur]
        if length == 0:
            if not jumped:
                next_offset = cur + 1
            break
        if (length & 0xC0) == 0xC0:
            if cur + 1 >= len(packet):
                raise ValueError("Truncated DNS pointer")
            ptr = ((length & 0x3F) << 8) | packet[cur + 1]
            if not jumped:
                next_offset = cur + 2
                jumped = True
            cur = ptr
            continue
        cur += 1
        if cur + length > len(packet):
            raise ValueError("Truncated DNS label")
        labels.append(packet[cur : cur + length].decode("utf-8", errors="replace"))
        cur += length
    return (".".join(labels) + ".") if labels else ".", next_offset


def parse_dns_questions(packet: bytes) -> list[tuple[str, int]]:
    """Parses DNS query questions `(qname_lower_fqdn, qtype)` from an mDNS UDP datagram."""
    if len(packet) < 12:
        return []
    _txid, flags, qdcount, _ancount, _nscount, _arcount = struct.unpack(">HHHHHH", packet[:12])
    # Ignore responses (QR bit 0x8000 set)
    if flags & 0x8000:
        return []
    questions: list[tuple[str, int]] = []
    off = 12
    for _ in range(min(qdcount, 32)):
        if off >= len(packet):
            break
        try:
            qname, off = decode_dns_name(packet, off)
        except ValueError:
            break
        if off + 4 > len(packet):
            break
        qtype, _qclass = struct.unpack(">HH", packet[off : off + 4])
        off += 4
        questions.append((qname.lower(), qtype))
    return questions


def encode_txt_rdata(txt_map: dict[str, str]) -> bytes:
    out = bytearray()
    for k, v in txt_map.items():
        if v is None:
            continue
        entry = f"{k}={v}".encode("utf-8")
        if len(entry) <= 255:
            out.append(len(entry))
            out.extend(entry)
    return bytes(out) or b"\x00"


def _pack_rr(name: str, rtype: int, rclass: int, ttl: int, rdata: bytes) -> bytes:
    return encode_dns_name(name) + struct.pack(">HHIH", rtype, rclass, ttl, len(rdata)) + rdata


def build_mdns_service_Packet(info: dict, ttl: int = 120, include_dns_sd_ptr: bool = False) -> bytes:
    """Builds an authoritative RFC 6762 / RFC 6763 mDNS announcement/response packet for `discovery_payload`."""
    pc_name = str(info.get("name") or "My PC").strip() or "My PC"
    host_ip = str(info.get("host") or "").strip()
    port = int(info.get("port") or 8765)
    is_https = bool(info.get("https", False))
    tls_fp = str(info.get("tls_sha256") or "")
    mac = str(info.get("mac") or "")
    os_name = str(info.get("os") or ("windows" if os.name == "nt" else "linux"))
    version = str(info.get("version") or "2.5.0")

    label = _sanitize_label(pc_name)
    instance_fqdn = f"{label}.{SERVICE_TYPE}"
    host_fqdn = f"{label}.local."

    txt_rdata = encode_txt_rdata({
        "txtvers": "1",
        "name": pc_name[:60],
        "host": host_ip,
        "port": str(port),
        "https": "1" if is_https else "0",
        "fp": tls_fp,
        "mac": mac,
        "os": os_name,
        "version": version,
    })
    srv_rdata = struct.pack(">HHH", 0, 0, port) + encode_dns_name(host_fqdn)
    ptr_rdata = encode_dns_name(instance_fqdn)

    answers: list[bytes] = []
    if include_dns_sd_ptr:
        answers.append(_pack_rr(DNS_SD_SERVICES, QTYPE_PTR, CLASS_IN, ttl, encode_dns_name(SERVICE_TYPE)))
    answers.append(_pack_rr(SERVICE_TYPE, QTYPE_PTR, CLASS_IN, ttl, ptr_rdata))
    answers.append(_pack_rr(instance_fqdn, QTYPE_SRV, CLASS_FLUSH, ttl, srv_rdata))
    answers.append(_pack_rr(instance_fqdn, QTYPE_TXT, CLASS_FLUSH, ttl, txt_rdata))

    try:
        ip_bytes = socket.inet_aton(host_ip) if host_ip and host_ip != "127.0.0.1" else b""
    except OSError:
        ip_bytes = b""
    if ip_bytes:
        answers.append(_pack_rr(host_fqdn, QTYPE_A, CLASS_FLUSH, ttl, ip_bytes))

    header = struct.pack(">HHHHHH", 0, 0x8400, 0, len(answers), 0, 0)
    return header + b"".join(answers)


def match_mdns_query_and_build_reply(packet: bytes, info: dict) -> bytes | None:
    """Inspects an incoming mDNS UDP datagram; if it queries our service/host, returns the DNS response bytes."""
    questions = parse_dns_questions(packet)
    if not questions:
        return None
    label = _sanitize_label(str(info.get("name") or "My PC")).lower()
    instance_fqdn = f"{label}.{SERVICE_TYPE}".lower()
    host_fqdn = f"{label}.local.".lower()

    matched = False
    want_dns_sd = False
    for qname, qtype in questions:
        if qname == DNS_SD_SERVICES and qtype in (QTYPE_PTR, QTYPE_ANY):
            matched = True
            want_dns_sd = True
        elif qname == SERVICE_TYPE and qtype in (QTYPE_PTR, QTYPE_ANY):
            matched = True
        elif qname == instance_fqdn and qtype in (QTYPE_SRV, QTYPE_TXT, QTYPE_ANY):
            matched = True
        elif qname == host_fqdn and qtype in (QTYPE_A, QTYPE_ANY):
            matched = True
    if not matched:
        return None
    return build_mdns_service_Packet(info, ttl=120, include_dns_sd_ptr=want_dns_sd)


def start_mdns_responder(
    payload_provider: Callable[[], dict],
    stop_event: threading.Event | None = None,
) -> threading.Thread:
    """Starts a background daemon answering mDNS `_pcphoneremote._tcp.local.` queries on 224.0.0.251:5353."""

    def _serve_mdns() -> None:
        sock: socket.socket | None = None
        try:
            sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM, socket.IPPROTO_UDP)
            sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            if hasattr(socket, "SO_REUSEPORT"):
                try:
                    sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEPORT, 1)
                except OSError:
                    pass
            sock.bind(("", MDNS_PORT))
            mreq = struct.pack("4s4s", socket.inet_aton(MDNS_GROUP), socket.inet_aton("0.0.0.0"))
            sock.setsockopt(socket.IPPROTO_IP, socket.IP_ADD_MEMBERSHIP, mreq)
            sock.setsockopt(socket.IPPROTO_IP, socket.IP_MULTICAST_TTL, 255)
            sock.settimeout(1.5)

            # Initial unsolicited announcement so active browsers see this PC immediately
            try:
                announce = build_mdns_service_Packet(payload_provider(), ttl=120, include_dns_sd_ptr=True)
                sock.sendto(announce, (MDNS_GROUP, MDNS_PORT))
            except Exception:
                pass

            while stop_event is None or not stop_event.is_set():
                try:
                    data, addr = sock.recvfrom(4096)
                except TimeoutError:
                    continue
                except OSError:
                    break
                try:
                    info = payload_provider()
                    reply = match_mdns_query_and_build_reply(data, info)
                    if reply:
                        sock.sendto(reply, (MDNS_GROUP, MDNS_PORT))
                        if addr and addr[1] != MDNS_PORT:
                            sock.sendto(reply, addr)
                except Exception:
                    continue
        except OSError:
            # Port 5353 unavailable or multicast restricted in sandbox; UDP 8766 + HTTP sweep remain active.
            pass
        finally:
            if sock is not None:
                try:
                    sock.close()
                except OSError:
                    pass

    t = threading.Thread(target=_serve_mdns, name="pcpr-mdns-responder", daemon=True)
    t.start()
    return t
