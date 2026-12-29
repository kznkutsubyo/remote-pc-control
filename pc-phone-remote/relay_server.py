"""Multi-PC Relay v2 with bidirectional RFC 6455 WebSocket, HTTP long-poll fallback, chunked streaming, and opaque E2E envelopes."""
from __future__ import annotations

import argparse
import base64
import json
import os
import re
import secrets
import threading
import time
from http.server import ThreadingHTTPServer
from urllib.parse import parse_qs, quote, unquote, urlparse

from app import RemoteHandler, _BoundedRFileReader, _ChunkedRFileReader
from companion import ACTIONS, FeatureError, MAX_BODY, STREAM_CHUNK_SIZE
from pro_features import APP_VERSION
from relay_v2_crypto import (
    E2E_SUITE,
    WebSocketClosed,
    WebSocketConnection,
    compute_ws_accept,
)

AGENT_ID_RE = re.compile(r"^[A-Za-z0-9._-]{1,64}$")
RELAY_STREAM_CHUNK = 512 * 1024


def normalize_agent_id(raw: str | None) -> str:
    val = (raw or "").strip() or "default"
    if not AGENT_ID_RE.fullmatch(val):
        raise FeatureError("Invalid agent_id (use 1..64 chars A-Z, a-z, 0-9, ., _, -)", 400)
    return val


def parse_agent_tokens_map(raw_spec: str | None) -> dict[str, str]:
    """Parses `agent1:token1,agent2:token2` or JSON object mapping agent_id -> token."""
    text = (raw_spec or "").strip()
    if not text:
        return {}
    if text.startswith("{"):
        loaded = json.loads(text)
        if not isinstance(loaded, dict):
            raise ValueError("RELAY_AGENT_TOKENS JSON must be an object")
        return {normalize_agent_id(str(k)): str(v).strip() for k, v in loaded.items() if str(v).strip()}
    out: dict[str, str] = {}
    for entry in text.split(","):
        part = entry.strip()
        if not part or ":" not in part:
            continue
        aid, tok = part.split(":", 1)
        aid_clean = normalize_agent_id(aid)
        tok_clean = tok.strip()
        if tok_clean:
            out[aid_clean] = tok_clean
    return out


class Broker:
    def __init__(self, timeout: float = 22.0):
        self.condition = threading.Condition()
        self.pending: dict[str, dict] = {}
        self.timeout = timeout
        self._ws_agents: dict[str, WebSocketConnection] = {}
        self._agents_meta: dict[str, dict] = {}

    def has_ws(self, agent_id: str = "default") -> bool:
        aid = normalize_agent_id(agent_id)
        with self.condition:
            ws = self._ws_agents.get(aid)
            return ws is not None and not ws.closed

    def register_ws(self, agent_id: str, ws: WebSocketConnection, meta: dict | None = None) -> None:
        aid = normalize_agent_id(agent_id)
        old_ws: WebSocketConnection | None = None
        with self.condition:
            old_ws = self._ws_agents.get(aid)
            self._ws_agents[aid] = ws
            cur = dict(self._agents_meta.get(aid) or {})
            if meta:
                cur.update({k: v for k, v in meta.items() if v is not None})
            cur["agent_id"] = aid
            cur["transport"] = "ws"
            cur["last_seen"] = time.time()
            self._agents_meta[aid] = cur
            # Immediately push any unclaimed queued jobs waiting for this agent
            unclaimed = [
                job for job in self.pending.values()
                if job["agent_id"] == aid and not job["claimed"] and job["expires_at"] > time.time()
            ]
            for job in unclaimed:
                try:
                    ws.send_json({
                        "type": "job",
                        "id": job["id"],
                        "agent_id": aid,
                        "kind": job["kind"],
                        "payload": job["payload"],
                        "expires_at": job["expires_at"],
                    })
                    job["claimed"] = True
                except Exception:
                    break
            self.condition.notify_all()
        if old_ws is not None and old_ws is not ws:
            old_ws.close()

    def update_agent_meta(self, agent_id: str, meta: dict, transport: str | None = None) -> None:
        aid = normalize_agent_id(agent_id)
        with self.condition:
            cur = dict(self._agents_meta.get(aid) or {"agent_id": aid})
            for key in ("e2e_pub", "e2e_fp", "hostname", "os", "version"):
                if meta.get(key):
                    cur[key] = str(meta[key])
            if transport:
                cur["transport"] = transport
            cur["last_seen"] = time.time()
            self._agents_meta[aid] = cur

    def unregister_ws(self, agent_id: str, ws: WebSocketConnection) -> None:
        aid = normalize_agent_id(agent_id)
        with self.condition:
            if self._ws_agents.get(aid) is ws:
                self._ws_agents.pop(aid, None)
                if aid in self._agents_meta:
                    self._agents_meta[aid]["transport"] = "offline"
                    self._agents_meta[aid]["last_seen"] = time.time()
                # Fail fast any WS-claimed jobs that haven't completed so callers don't wait full timeout
                for job in self.pending.values():
                    if job["agent_id"] == aid and job["claimed"] and not job["event"].is_set():
                        job["result"] = {"ok": False, "status": 502, "message": "Agent WebSocket disconnected"}
                        job["event"].set()
            self.condition.notify_all()

    def get_agent_info(self, agent_id: str = "default") -> dict:
        aid = normalize_agent_id(agent_id)
        now = time.time()
        with self.condition:
            ws = self._ws_agents.get(aid)
            meta = dict(self._agents_meta.get(aid) or {"agent_id": aid})
            ws_alive = ws is not None and not ws.closed
            last_seen = float(meta.get("last_seen") or 0.0)
            poll_alive = (not ws_alive) and (now - last_seen <= 45.0) and meta.get("transport") == "poll"
            transport = "ws" if ws_alive else ("poll" if poll_alive else "offline")
            return {
                "ok": True,
                "agent_id": aid,
                "online": ws_alive or poll_alive,
                "transport": transport,
                "e2e_suite": E2E_SUITE if meta.get("e2e_pub") else "",
                "e2e_pub": str(meta.get("e2e_pub") or ""),
                "e2e_fp": str(meta.get("e2e_fp") or ""),
                "hostname": str(meta.get("hostname") or ""),
                "os": str(meta.get("os") or ""),
                "last_seen": round(last_seen, 1) if last_seen else 0,
            }

    def list_agents(self) -> list[dict]:
        with self.condition:
            ids = sorted(set(self._agents_meta.keys()) | set(self._ws_agents.keys()))
        return [self.get_agent_info(aid) for aid in ids]

    def submit(
        self,
        payload: dict,
        agent_id: str = "default",
        kind: str = "rpc",
        timeout_override: float | None = None,
    ) -> dict:
        aid = normalize_agent_id(agent_id)
        wait_timeout = float(timeout_override if timeout_override is not None else self.timeout)
        identifier = secrets.token_urlsafe(18)
        job = {
            "id": identifier,
            "agent_id": aid,
            "kind": kind,
            "payload": payload,
            "expires_at": time.time() + wait_timeout,
            "event": threading.Event(),
            "result": None,
            "claimed": False,
        }
        ws_to_push: WebSocketConnection | None = None
        with self.condition:
            ws_candidate = self._ws_agents.get(aid)
            if ws_candidate is not None and not ws_candidate.closed:
                ws_to_push = ws_candidate
            max_pending = 64 if ws_to_push is not None else 4
            agent_pending_count = sum(1 for j in self.pending.values() if j["agent_id"] == aid)
            if agent_pending_count >= max_pending:
                raise FeatureError("Relay is busy. Try again shortly.", 429)
            self.pending[identifier] = job
            if ws_to_push is not None:
                job["claimed"] = True
            else:
                self.condition.notify_all()

        if ws_to_push is not None:
            try:
                ws_to_push.send_json({
                    "type": "job",
                    "id": identifier,
                    "agent_id": aid,
                    "kind": kind,
                    "payload": payload,
                    "expires_at": job["expires_at"],
                })
            except Exception:
                # WebSocket died mid-send; unregister and let poll fallback pick it up if agent reconnects
                self.unregister_ws(aid, ws_to_push)
                with self.condition:
                    if identifier in self.pending and not job["event"].is_set():
                        job["result"] = None
                        job["claimed"] = False
                        self.condition.notify_all()

        try:
            if not job["event"].wait(wait_timeout):
                raise FeatureError(
                    "PC did not reply. Check the agent; the action may have completed if the reply was lost.",
                    504,
                )
            result = job["result"] or {}
            if kind == "e2e":
                # Return opaque E2E envelope directly without inspecting plaintext
                env = result.get("e2e_envelope")
                if isinstance(env, dict) and env.get("e2e") == E2E_SUITE:
                    return env
            if not result.get("ok"):
                status = result.get("status", 500)
                raise FeatureError(
                    result.get("message", "PC operation failed"),
                    status if type(status) is int and 400 <= status <= 599 else 500,
                )
            return result.get("data", {})
        finally:
            with self.condition:
                self.pending.pop(identifier, None)

    def poll(self, timeout: float = 20.0, agent_id: str = "default") -> dict | None:
        aid = normalize_agent_id(agent_id)
        deadline = time.monotonic() + timeout
        with self.condition:
            while time.monotonic() < deadline:
                now = time.time()
                for job in self.pending.values():
                    if job["agent_id"] == aid and not job["claimed"] and job["expires_at"] > now:
                        job["claimed"] = True
                        return {
                            "id": job["id"],
                            "agent_id": aid,
                            "kind": job["kind"],
                            "payload": job["payload"],
                            "expires_at": job["expires_at"],
                        }
                self.condition.wait(max(0.0, deadline - time.monotonic()))
        return None

    def finish(self, result: dict) -> None:
        with self.condition:
            identifier = result.get("id")
            if not isinstance(identifier, str):
                raise FeatureError("Invalid job ID")
            job = self.pending.get(identifier)
            if job is None or not job["claimed"] or job["event"].is_set():
                raise FeatureError("Job expired or already completed", 410)
            job["result"] = result
            job["event"].set()


class RelayHandler(RemoteHandler):
    server_version = f"PCPhoneRelay/{APP_VERSION}"

    def _resolve_route_and_agent(self) -> tuple[str, str, str]:
        """Splits optional `/pc/<agent_id>/...` prefix and resolves `(agent_id, inner_path, query)`."""
        parsed = urlparse(self.path)
        raw_path = parsed.path or "/"
        qs = parse_qs(parsed.query)
        path_agent: str | None = None
        if raw_path.startswith("/pc/"):
            rest = raw_path[4:]
            slash_idx = rest.find("/")
            if slash_idx < 0:
                path_agent = unquote(rest)
                inner_path = "/"
            else:
                path_agent = unquote(rest[:slash_idx])
                inner_path = rest[slash_idx:] or "/"
        else:
            inner_path = raw_path
        hdr_agent = self.headers.get("X-Agent-Id", "").strip()
        qs_agent = (qs.get("agent_id", [""])[0] or "").strip()
        agent_id = normalize_agent_id(path_agent or hdr_agent or qs_agent or "default")
        return agent_id, inner_path, parsed.query

    def agent_allowed(self, agent_id: str = "default") -> bool:
        token = self.headers.get("X-Agent-Token", "")
        if not token:
            return False
        token_map: dict[str, str] = getattr(self.server, "agent_tokens", None) or {}
        if agent_id in token_map:
            return secrets.compare_digest(token.encode("utf-8"), token_map[agent_id].encode("utf-8"))
        shared = getattr(self.server, "agent_token", "") or ""
        if shared:
            return secrets.compare_digest(token.encode("utf-8"), shared.encode("utf-8"))
        return False

    def _capture_poll_agent_headers(self, agent_id: str) -> None:
        e2e_pub = self.headers.get("X-Agent-E2E-Pub", "").strip()
        e2e_fp = self.headers.get("X-Agent-E2E-Fp", "").strip()
        host = self.headers.get("X-Agent-Hostname", "").strip()
        os_name = self.headers.get("X-Agent-Os", "").strip()
        self.server.broker.update_agent_meta(
            agent_id,
            {"e2e_pub": e2e_pub, "e2e_fp": e2e_fp, "hostname": host, "os": os_name},
            transport="poll",
        )

    def do_GET(self) -> None:
        try:
            agent_id, path, query = self._resolve_route_and_agent()
        except FeatureError as exc:
            self.send_json(exc.status, {"message": str(exc)})
            return

        if path == "/health":
            self.send_bytes(200, b"ok", "text/plain")
            return

        if path == "/agent/ws":
            self._handle_agent_websocket(agent_id)
            return

        if path == "/agent/poll":
            if not self.agent_allowed(agent_id):
                self.send_json(401, {"message": "Invalid agent token"})
                return
            self._capture_poll_agent_headers(agent_id)
            self.send_json(200, {"command": self.server.broker.poll(agent_id=agent_id)})
            return

        if path == "/api/agents":
            if not self.is_authenticated():
                self.send_json(401, {"message": "Not authenticated"})
                return
            self.send_json(200, {"ok": True, "agents": self.server.broker.list_agents()})
            return

        if path == "/api/e2e":
            if not self.is_authenticated():
                self.send_json(401, {"message": "Not authenticated"})
                return
            self.send_json(200, self.server.broker.get_agent_info(agent_id))
            return

        if path == "/api/files/download":
            self._handle_relay_file_download(agent_id, query)
            return

        if path == "/api/screen.mjpg":
            self._handle_relay_mjpg(agent_id, query)
            return

        self.send_json(404, {"message": "Not found"})

    def do_POST(self) -> None:
        try:
            agent_id, path, query = self._resolve_route_and_agent()
        except FeatureError as exc:
            self.send_json(exc.status, {"message": str(exc)})
            return

        if path == "/login":
            orig_path = self.path
            self.path = "/login" + (f"?{query}" if query else "")
            try:
                super().do_POST()
            finally:
                self.path = orig_path
            return

        if path == "/api/files/upload":
            self._handle_relay_file_upload(agent_id, query)
            return

        if path not in {"/api/v2", "/api/command", "/agent/result"}:
            self.send_json(404, {"message": "Not found"})
            return

        allowed = self.agent_allowed(agent_id) if path == "/agent/result" else self.is_authenticated()
        if not allowed:
            self.send_json(401, {"message": "Not authenticated"})
            return

        try:
            payload = self.api_request()
            if path == "/agent/result":
                self.server.broker.finish(payload)
                self.send_json(200, {"received": True})
                return

            if path == "/api/command":
                payload = {"action": "command", "command": payload.get("command")}

            # Opaque End-to-End Encrypted Envelope: Relay validates envelope shape only and never decrypts
            if payload.get("e2e") == E2E_SUITE:
                for req_key in ("eph_pub", "iv", "ct"):
                    val = payload.get(req_key)
                    if not isinstance(val, str) or not val or len(val) > MAX_BODY:
                        raise FeatureError(f"Invalid E2E envelope field: {req_key}", 400)
                target_agent = normalize_agent_id(str(payload.get("agent_id") or agent_id))
                payload["agent_id"] = target_agent
                resp_env = self.server.broker.submit(payload, agent_id=target_agent, kind="e2e")
                self.send_json(200, resp_env)
                return

            target_agent = normalize_agent_id(str(payload.get("agent_id") or agent_id))
            if not isinstance(payload.get("action"), str) or payload["action"] not in ACTIONS:
                raise FeatureError("Unsupported action")
            self.send_json(200, self.server.broker.submit(payload, agent_id=target_agent, kind="rpc"))
        except FeatureError as exc:
            self.send_json(exc.status, {"message": str(exc)})

    def _handle_agent_websocket(self, agent_id: str) -> None:
        if not self.agent_allowed(agent_id):
            self.send_json(401, {"message": "Invalid agent token"})
            return
        upgrade = (self.headers.get("Upgrade") or "").lower()
        ws_key = (self.headers.get("Sec-WebSocket-Key") or "").strip()
        if "websocket" not in upgrade or not ws_key:
            self.send_json(400, {"message": "Expected WebSocket Upgrade handshake"})
            return

        accept_val = compute_ws_accept(ws_key)
        raw_101 = (
            "HTTP/1.1 101 Switching Protocols\r\n"
            "Upgrade: websocket\r\n"
            "Connection: Upgrade\r\n"
            f"Sec-WebSocket-Accept: {accept_val}\r\n\r\n"
        ).encode("ascii")
        self.wfile.write(raw_101)
        self.wfile.flush()
        self.close_connection = True

        ws = WebSocketConnection(self.connection, is_client=False)
        init_meta = {
            "e2e_pub": self.headers.get("X-Agent-E2E-Pub", "").strip(),
            "e2e_fp": self.headers.get("X-Agent-E2E-Fp", "").strip(),
            "hostname": self.headers.get("X-Agent-Hostname", "").strip(),
            "os": self.headers.get("X-Agent-Os", "").strip(),
        }
        self.server.broker.register_ws(agent_id, ws, init_meta)
        try:
            while not ws.closed:
                msg = ws.recv_json(max_bytes=MAX_BODY + 2 * 1024 * 1024)
                mtype = str(msg.get("type") or "")
                if mtype == "hello":
                    self.server.broker.update_agent_meta(agent_id, msg, transport="ws")
                    ws.send_json({"type": "hello_ack", "agent_id": agent_id})
                elif mtype == "result":
                    try:
                        self.server.broker.finish(msg)
                    except FeatureError:
                        pass
                elif mtype == "ping":
                    self.server.broker.update_agent_meta(agent_id, {}, transport="ws")
                    ws.send_json({"type": "pong", "ts": time.time()})
        except (WebSocketClosed, OSError, ValueError):
            pass
        finally:
            self.server.broker.unregister_ws(agent_id, ws)
            ws.close()

    def _handle_relay_file_download(self, agent_id: str, query: str) -> None:
        stream_hdr = [("X-PCPR-Stream", "1")]
        if not self.is_authenticated():
            self.send_json(401, {"message": "Not authenticated"}, extra_headers=stream_hdr)
            return
        if not self.server.broker.has_ws(agent_id):
            # Signal 404 without X-PCPR-Stream so clients gracefully fall back to `files.get` over HTTP poll
            self.send_json(404, {"message": "Streaming requires Relay v2 WebSocket agent"})
            return
        req_name = parse_qs(query).get("name", [""])[0]
        try:
            meta = self.server.broker.submit(
                {"op": "relay.file_info", "name": req_name},
                agent_id=agent_id,
                kind="stream",
                timeout_override=15.0,
            )
            file_size = int(meta.get("size", 0))
            clean_name = str(meta.get("name") or req_name)
        except FeatureError as exc:
            self.send_json(exc.status, {"message": str(exc)}, extra_headers=stream_hdr)
            return

        range_hdr = (self.headers.get("Range") or "").strip()
        start = 0
        end = max(0, file_size - 1)
        partial = False
        if range_hdr:
            m = re.fullmatch(r"bytes=(\d*)-(\d*)", range_hdr)
            if not m or (not m.group(1) and not m.group(2)) or file_size == 0:
                self.send_response(416)
                self.send_header("Content-Range", f"bytes */{file_size}")
                self.send_header("Content-Length", "0")
                self.send_header("X-PCPR-Stream", "1")
                self.end_headers()
                return
            g_start, g_end = m.group(1), m.group(2)
            if g_start:
                start = int(g_start)
                end = min(int(g_end) if g_end else file_size - 1, file_size - 1)
            else:
                suffix_len = int(g_end)
                start = max(0, file_size - suffix_len)
                end = file_size - 1
            if start < 0 or start >= file_size or start > end:
                self.send_response(416)
                self.send_header("Content-Range", f"bytes */{file_size}")
                self.send_header("Content-Length", "0")
                self.send_header("X-PCPR-Stream", "1")
                self.end_headers()
                return
            partial = True

        send_len = 0 if file_size == 0 else (end - start + 1)
        ascii_fallback = re.sub(r"[^A-Za-z0-9._ -]", "_", clean_name) or "download.bin"
        utf8_quoted = quote(clean_name, safe="")
        self.send_response(206 if partial else 200)
        self.send_header("Content-Type", "application/octet-stream")
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("X-PCPR-Stream", "1")
        self.send_header(
            "Content-Disposition",
            f'attachment; filename="{ascii_fallback}"; filename*=UTF-8\'\'{utf8_quoted}',
        )
        if partial:
            self.send_header("Content-Range", f"bytes {start}-{end}/{file_size}")
        self.send_header("Content-Length", str(send_len))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()

        offset = start
        remaining = send_len
        try:
            while remaining > 0:
                want = min(RELAY_STREAM_CHUNK, remaining)
                chunk_res = self.server.broker.submit(
                    {"op": "relay.file_read", "name": clean_name, "offset": offset, "length": want},
                    agent_id=agent_id,
                    kind="stream",
                    timeout_override=30.0,
                )
                raw = base64.b64decode(str(chunk_res.get("data_b64") or ""))
                if not raw:
                    break
                self.wfile.write(raw)
                offset += len(raw)
                remaining -= len(raw)
            self.wfile.flush()
        except (FeatureError, BrokenPipeError, ConnectionResetError, OSError):
            pass

    def _handle_relay_file_upload(self, agent_id: str, query: str) -> None:
        stream_hdr = [("X-PCPR-Stream", "1")]
        if not self.is_authenticated():
            self.send_json(401, {"message": "Not authenticated"}, extra_headers=stream_hdr)
            return
        if not self.server.broker.has_ws(agent_id):
            self.send_json(404, {"message": "Streaming requires Relay v2 WebSocket agent"})
            return

        qs_name = parse_qs(query).get("name", [""])[0]
        hdr_name = unquote(self.headers.get("X-File-Name", "")).strip()
        req_name = (qs_name or hdr_name).strip()
        transfer_enc = (self.headers.get("Transfer-Encoding") or "").lower().strip()
        upload_id = ""
        try:
            if transfer_enc == "chunked":
                reader = _ChunkedRFileReader(self.rfile)
                expected_len: int | None = None
            else:
                if "Content-Length" not in self.headers:
                    raise FeatureError("Missing Content-Length header", 411)
                expected_len = int(self.headers.get("Content-Length", "0"))
                reader = _BoundedRFileReader(self.rfile, expected_len)

            begin = self.server.broker.submit(
                {"op": "relay.file_write_begin", "name": req_name, "expected_length": expected_len},
                agent_id=agent_id,
                kind="stream",
                timeout_override=15.0,
            )
            upload_id = str(begin["upload_id"])
            while True:
                chunk = reader.read(RELAY_STREAM_CHUNK)
                if not chunk:
                    break
                self.server.broker.submit(
                    {
                        "op": "relay.file_write_chunk",
                        "upload_id": upload_id,
                        "data_b64": base64.b64encode(chunk).decode("ascii"),
                    },
                    agent_id=agent_id,
                    kind="stream",
                    timeout_override=45.0,
                )
            saved = self.server.broker.submit(
                {"op": "relay.file_write_commit", "upload_id": upload_id},
                agent_id=agent_id,
                kind="stream",
                timeout_override=20.0,
            )
            upload_id = ""
            self.send_json(200, saved, extra_headers=stream_hdr)
        except FeatureError as exc:
            if upload_id:
                try:
                    self.server.broker.submit(
                        {"op": "relay.file_write_abort", "upload_id": upload_id},
                        agent_id=agent_id,
                        kind="stream",
                        timeout_override=5.0,
                    )
                except Exception:
                    pass
            self.send_json(exc.status, {"message": str(exc)}, extra_headers=stream_hdr)
        except Exception:
            if upload_id:
                try:
                    self.server.broker.submit(
                        {"op": "relay.file_write_abort", "upload_id": upload_id},
                        agent_id=agent_id,
                        kind="stream",
                        timeout_override=5.0,
                    )
                except Exception:
                    pass
            self.send_json(500, {"message": "Relay streaming upload failed"}, extra_headers=stream_hdr)

    def _handle_relay_mjpg(self, agent_id: str, query: str) -> None:
        if not self.is_authenticated():
            self.send_json(401, {"message": "Not authenticated"})
            return
        if not self.server.broker.has_ws(agent_id):
            self.send_json(404, {"message": "MJPEG stream requires Relay v2 WebSocket agent"})
            return
        qs = parse_qs(query)
        try:
            mon = max(0, min(7, int(qs.get("monitor", ["0"])[0] or 0)))
            fps = max(1, min(10, int(qs.get("fps", ["5"])[0] or 5)))
            qual = max(25, min(80, int(qs.get("q", ["52"])[0] or 52)))
            width = max(360, min(1440, int(qs.get("w", ["860"])[0] or 860)))
            max_frames = max(0, int(qs.get("max_frames", ["0"])[0] or 0))
        except ValueError:
            mon, fps, qual, width, max_frames = 0, 5, 52, 860, 0

        try:
            first = self.server.broker.submit(
                {"op": "relay.screen_frame", "monitor": mon, "max_width": width, "quality": qual},
                agent_id=agent_id,
                kind="stream",
                timeout_override=10.0,
            )
        except FeatureError as exc:
            self.send_json(exc.status, {"message": str(exc)})
            return

        mons_hdr = json.dumps(first.get("monitors") or [], separators=(",", ":"))
        self.send_response(200)
        self.send_header("Content-Type", "multipart/x-mixed-replace; boundary=frame")
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Monitors", mons_hdr)
        self.end_headers()

        interval = 1.0 / fps
        sent = 0
        pending_frame = first
        try:
            while True:
                t0 = time.monotonic()
                if pending_frame is None:
                    pending_frame = self.server.broker.submit(
                        {"op": "relay.screen_frame", "monitor": mon, "max_width": width, "quality": qual},
                        agent_id=agent_id,
                        kind="stream",
                        timeout_override=8.0,
                    )
                jpeg = base64.b64decode(str(pending_frame.get("image_b64") or ""))
                pending_frame = None
                if jpeg:
                    part = (
                        b"--frame\r\nContent-Type: image/jpeg\r\n"
                        + f"Content-Length: {len(jpeg)}\r\n\r\n".encode("ascii")
                        + jpeg
                        + b"\r\n"
                    )
                    self.wfile.write(part)
                    self.wfile.flush()
                    sent += 1
                    if max_frames > 0 and sent >= max_frames:
                        break
                sleep_for = interval - (time.monotonic() - t0)
                if sleep_for > 0.01:
                    time.sleep(sleep_for)
        except (FeatureError, BrokenPipeError, ConnectionResetError, OSError):
            pass


def main() -> None:
    parser = argparse.ArgumentParser(description="PC Phone Remote Relay v2 server")
    parser.add_argument("--host", default=os.environ.get("RELAY_HOST", "0.0.0.0"))
    parser.add_argument("--port", type=int, default=int(os.environ.get("RELAY_PORT", "8080")))
    parser.add_argument("--pin", default=os.environ.get("RELAY_PIN", ""))
    parser.add_argument("--agent-token", default=os.environ.get("RELAY_AGENT_TOKEN", ""))
    parser.add_argument(
        "--agent-tokens",
        default=os.environ.get("RELAY_AGENT_TOKENS", ""),
        help="Optional per-PC tokens: 'home-pc:token1...,work-pc:token2...' or JSON map",
    )
    args = parser.parse_args()
    token_map = parse_agent_tokens_map(args.agent_tokens)
    has_valid_map = bool(token_map) and all(len(v) >= 24 for v in token_map.values())
    if not args.pin or (len(args.agent_token) < 24 and not has_valid_map):
        parser.error("Set RELAY_PIN and a RELAY_AGENT_TOKEN (or RELAY_AGENT_TOKENS) of at least 24 characters")
    server = ThreadingHTTPServer((args.host, args.port), RelayHandler)
    server.pin = args.pin  # type: ignore[attr-defined]
    server.agent_token = args.agent_token  # type: ignore[attr-defined]
    server.agent_tokens = token_map  # type: ignore[attr-defined]
    server.broker = Broker()  # type: ignore[attr-defined]
    print(f"Relay v2 listening on port {args.port} (WebSocket /agent/ws + Multi-PC /pc/<agent_id> + E2E {E2E_SUITE}).")
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()


if __name__ == "__main__":
    main()
