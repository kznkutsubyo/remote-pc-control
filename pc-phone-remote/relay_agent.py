"""PC Phone Remote Relay v2 Agent: persistent WebSocket with HTTP long-poll fallback, multi-PC agent_id, chunked streaming, and E2E P-256 + AES-256-GCM."""
from __future__ import annotations

import argparse
import base64
import json
import os
from pathlib import Path
import re
import socket
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid

from app import run_command
from companion import APP_DIR, Companion, FeatureError, MAX_BODY, load_config
from pro_features import APP_VERSION, capture_screen_jpeg
from relay_v2_crypto import (
    E2E_SUITE,
    WebSocketClosed,
    e2e_public_fingerprint,
    generate_p256_keypair,
    open_e2e_request,
    parse_sec1_public_point,
    seal_e2e_response,
    ws_client_connect,
)


def default_agent_id() -> str:
    raw = re.sub(r"[^A-Za-z0-9._-]", "-", socket.gethostname() or "default").strip("-")
    return (raw[:48] or "default").lower()


def load_or_create_agent_e2e_key(path: Path | None = None) -> tuple[bytes, bytes, str, str]:
    """Returns `(priv32, pub65, pub_b64, sha256_fp_hex)` persisted on disk with restricted permissions."""
    target = path or (APP_DIR / "relay_e2e_key.json")
    if target.exists():
        try:
            obj = json.loads(target.read_text("utf-8"))
            priv = base64.b64decode(str(obj["priv_b64"]))
            pub = base64.b64decode(str(obj["pub_b64"]))
            if len(priv) == 32:
                parse_sec1_public_point(pub)
                return priv, pub, base64.b64encode(pub).decode("ascii"), e2e_public_fingerprint(pub)
        except Exception:
            pass
    priv, pub = generate_p256_keypair()
    pub_b64 = base64.b64encode(pub).decode("ascii")
    fp = e2e_public_fingerprint(pub)
    target.parent.mkdir(parents=True, exist_ok=True)
    tmp = target.with_suffix(".json.tmp")
    tmp.write_text(json.dumps({"suite": E2E_SUITE, "priv_b64": base64.b64encode(priv).decode("ascii"), "pub_b64": pub_b64, "fp": fp}, indent=2), "utf-8")
    try:
        os.chmod(tmp, 0o600)
    except OSError:
        pass
    tmp.replace(target)
    return priv, pub, pub_b64, fp


def request_json(
    url: str,
    token: str,
    payload: dict[str, object] | None = None,
    timeout: int = 35,
    extra_headers: dict[str, str] | None = None,
) -> dict[str, object]:
    data = None
    headers = {"X-Agent-Token": token}
    if extra_headers:
        headers.update(extra_headers)
    if payload is not None:
        data = json.dumps(payload).encode("utf-8")
        headers["Content-Type"] = "application/json"

    request = urllib.request.Request(url, data=data, headers=headers)
    with urllib.request.urlopen(request, timeout=timeout) as response:
        body = response.read(MAX_BODY + 1)
        if len(body) > MAX_BODY:
            raise ValueError("Relay response too large")
        decoded = body.decode("utf-8")
        return json.loads(decoded) if decoded else {}


class RelayAgentSession:
    """Executes Relay v2 jobs (E2E envelopes, legacy RPC, and chunked stream transfers) for one Companion."""

    def __init__(
        self,
        companion: Companion,
        relay_url: str,
        agent_token: str,
        agent_id: str = "default",
        e2e_key_path: Path | None = None,
        prefer_ws: bool = True,
        poll_interval: float = 1.5,
    ):
        self.companion = companion
        self.relay_url = relay_url.rstrip("/")
        self.agent_token = agent_token
        self.agent_id = agent_id or "default"
        self.prefer_ws = prefer_ws
        self.poll_interval = poll_interval
        self.priv32, self.pub65, self.pub_b64, self.pub_fp = load_or_create_agent_e2e_key(e2e_key_path)
        self._uploads_lock = threading.Lock()
        self._open_uploads: dict[str, dict] = {}

    def agent_headers(self) -> dict[str, str]:
        return {
            "X-Agent-Token": self.agent_token,
            "X-Agent-Id": self.agent_id,
            "X-Agent-E2E-Pub": self.pub_b64,
            "X-Agent-E2E-Fp": self.pub_fp,
            "X-Agent-Hostname": socket.gethostname() or "PC",
            "X-Agent-Os": "windows" if os.name == "nt" else "linux",
        }

    def execute_job(self, job: dict) -> dict:
        command_id = str(job.get("id") or "")
        kind = str(job.get("kind") or "rpc")
        payload = job.get("payload")
        if float(job.get("expires_at") or 0) <= time.time():
            return {"type": "result", "id": command_id, "ok": False, "status": 410, "message": "Job expired"}

        if kind == "e2e" or (isinstance(payload, dict) and payload.get("e2e") == E2E_SUITE):
            try:
                inner_req, resp_key, aid = open_e2e_request(
                    payload,
                    self.priv32,
                    self.pub65,
                    default_agent_id=self.agent_id,
                )
            except Exception as exc:
                return {"type": "result", "id": command_id, "ok": False, "status": 400, "message": f"E2E decrypt failed: {exc}"}

            try:
                action_name = inner_req.get("action")
                if not isinstance(action_name, str):
                    raise FeatureError("Unsupported action", 400)
                out_data = self.companion.dispatch(inner_req)
                inner_resp = {"ok": True, "status": 200, "data": out_data}
            except FeatureError as exc:
                inner_resp = {"ok": False, "status": exc.status, "message": str(exc)}
            except Exception:
                inner_resp = {"ok": False, "status": 500, "message": "PC operation failed"}

            sealed = seal_e2e_response(inner_resp, resp_key, agent_id=aid)
            return {"type": "result", "id": command_id, "ok": True, "e2e_envelope": sealed}

        if kind == "stream" and isinstance(payload, dict):
            try:
                stream_data = self._handle_stream_op(payload)
                return {"type": "result", "id": command_id, "ok": True, "data": stream_data}
            except FeatureError as exc:
                return {"type": "result", "id": command_id, "ok": False, "status": exc.status, "message": str(exc)}
            except Exception:
                return {"type": "result", "id": command_id, "ok": False, "status": 500, "message": "Stream operation failed"}

        try:
            data = self.companion.dispatch(payload)
            return {"type": "result", "id": command_id, "ok": True, "data": data}
        except FeatureError as exc:
            return {"type": "result", "id": command_id, "ok": False, "status": exc.status, "message": str(exc)}
        except Exception:
            return {"type": "result", "id": command_id, "ok": False, "status": 500, "message": "PC operation failed"}

    def _handle_stream_op(self, payload: dict) -> dict:
        op = str(payload.get("op") or "")
        if op == "relay.file_info":
            target, size = self.companion.open_download_target(payload.get("name"))
            return {"name": target.name, "size": size}

        if op == "relay.file_read":
            target, size = self.companion.open_download_target(payload.get("name"))
            offset = max(0, int(payload.get("offset") or 0))
            length = max(1, min(1024 * 1024, int(payload.get("length") or 524288)))
            if offset >= size:
                return {"data_b64": "", "eof": True}
            with target.open("rb") as fh:
                fh.seek(offset)
                raw = fh.read(min(length, size - offset))
            return {"data_b64": base64.b64encode(raw).decode("ascii"), "eof": offset + len(raw) >= size}

        if op == "relay.file_write_begin":
            req_name = payload.get("name")
            self.companion.file_path(req_name)
            exp = payload.get("expected_length")
            max_b = self.companion.max_stream_file_bytes()
            if exp is not None:
                exp_int = int(exp)
                if exp_int < 0 or exp_int > max_b:
                    raise FeatureError("File exceeds streaming limit", 413)
            else:
                exp_int = None
            uid = uuid.uuid4().hex
            tmp_path = self.companion.root / f".relay-up-{uid}.tmp"
            fh = tmp_path.open("wb")
            with self._uploads_lock:
                self._open_uploads[uid] = {
                    "name": str(req_name),
                    "tmp_path": tmp_path,
                    "fh": fh,
                    "written": 0,
                    "expected": exp_int,
                    "max_bytes": max_b,
                }
            return {"upload_id": uid}

        if op == "relay.file_write_chunk":
            uid = str(payload.get("upload_id") or "")
            chunk = base64.b64decode(str(payload.get("data_b64") or ""))
            with self._uploads_lock:
                ctx = self._open_uploads.get(uid)
                if not ctx:
                    raise FeatureError("Unknown upload session", 404)
                if ctx["written"] + len(chunk) > ctx["max_bytes"]:
                    self._abort_upload_locked(uid)
                    raise FeatureError("File exceeds streaming limit", 413)
                ctx["fh"].write(chunk)
                ctx["written"] += len(chunk)
                written = ctx["written"]
            return {"written": written}

        if op == "relay.file_write_commit":
            uid = str(payload.get("upload_id") or "")
            with self._uploads_lock:
                ctx = self._open_uploads.pop(uid, None)
            if not ctx:
                raise FeatureError("Unknown upload session", 404)
            tmp_path: Path = ctx["tmp_path"]
            try:
                ctx["fh"].close()
                if ctx["expected"] is not None and ctx["written"] != ctx["expected"]:
                    raise FeatureError("Incomplete file upload", 400)
                with self.companion.lock:
                    final_target = self.companion.unique_file_path(ctx["name"])
                    tmp_path.replace(final_target)
                    dl = self.companion._mirror_saved_file(final_target)
                return {
                    "ok": True,
                    "name": final_target.name,
                    "size": ctx["written"],
                    "share_dir": str(self.companion.root),
                    "downloads_dir": str(dl) if dl else str(self.companion.root),
                }
            except Exception:
                try:
                    tmp_path.unlink(missing_ok=True)
                except OSError:
                    pass
                raise

        if op == "relay.file_write_abort":
            uid = str(payload.get("upload_id") or "")
            with self._uploads_lock:
                self._abort_upload_locked(uid)
            return {"aborted": True}

        if op == "relay.screen_frame":
            if self.companion.session_locked() is True:
                raise FeatureError("Screen stream requires an unlocked session", 409)
            mon = int(payload.get("monitor", 0) or 0)
            max_w = int(payload.get("max_width", 860) or 860)
            qual = int(payload.get("quality", 52) or 52)
            raw_jpeg, w, h, monitors = capture_screen_jpeg(mon, max_width=max_w, quality=qual)
            return {
                "image_b64": base64.b64encode(raw_jpeg).decode("ascii"),
                "width": w,
                "height": h,
                "monitors": monitors,
            }

        raise FeatureError("Unsupported stream operation", 400)

    def _abort_upload_locked(self, uid: str) -> None:
        ctx = self._open_uploads.pop(uid, None)
        if not ctx:
            return
        try:
            ctx["fh"].close()
        except Exception:
            pass
        try:
            ctx["tmp_path"].unlink(missing_ok=True)
        except OSError:
            pass

    def cleanup_open_uploads(self) -> None:
        with self._uploads_lock:
            for uid in list(self._open_uploads.keys()):
                self._abort_upload_locked(uid)

    def run_ws_once(self, stop_event: threading.Event | None = None) -> None:
        ws_url = f"{self.relay_url}/agent/ws?agent_id={urllib.parse.quote(self.agent_id, safe='')}"
        ws = ws_client_connect(ws_url, headers=self.agent_headers(), timeout=15.0)
        ws.sock.settimeout(25.0)
        try:
            ws.send_json({
                "type": "hello",
                "agent_id": self.agent_id,
                "e2e_pub": self.pub_b64,
                "e2e_fp": self.pub_fp,
                "hostname": socket.gethostname() or "PC",
                "os": "windows" if os.name == "nt" else "linux",
                "version": APP_VERSION,
            })
            while stop_event is None or not stop_event.is_set():
                try:
                    msg = ws.recv_json(max_bytes=MAX_BODY + 2 * 1024 * 1024)
                except TimeoutError:
                    ws.send_json({"type": "ping", "ts": time.time()})
                    continue
                mtype = str(msg.get("type") or "")
                if mtype == "job":
                    res = self.execute_job(msg)
                    ws.send_json(res)
                elif mtype in {"hello_ack", "pong"}:
                    continue
        finally:
            self.cleanup_open_uploads()
            ws.close()

    def run_poll_once(self) -> bool:
        q_aid = urllib.parse.quote(self.agent_id, safe="")
        poll_url = f"{self.relay_url}/agent/poll?agent_id={q_aid}"
        payload = request_json(poll_url, self.agent_token, extra_headers=self.agent_headers())
        queued = payload.get("command")
        if not isinstance(queued, dict):
            return False
        result = self.execute_job(queued)
        result.pop("type", None)
        request_json(
            f"{self.relay_url}/agent/result?agent_id={q_aid}",
            self.agent_token,
            result,
            timeout=15,
            extra_headers=self.agent_headers(),
        )
        return True

    def serve_forever(self, stop_event: threading.Event | None = None) -> None:
        while stop_event is None or not stop_event.is_set():
            if self.prefer_ws:
                try:
                    self.run_ws_once(stop_event=stop_event)
                    if stop_event is not None and stop_event.is_set():
                        break
                except (WebSocketClosed, TimeoutError, OSError, ValueError) as ws_exc:
                    if stop_event is not None and stop_event.is_set():
                        break
                    # Fall back to one HTTP long-poll cycle if WS handshake/upgrade was blocked by a proxy
                    try:
                        self.run_poll_once()
                    except (urllib.error.URLError, TimeoutError, ValueError, OSError):
                        print(f"Relay agent reconnect wait ({ws_exc})")
                        time.sleep(self.poll_interval)
                continue

            try:
                self.run_poll_once()
            except (urllib.error.URLError, TimeoutError, ValueError, OSError) as exc:
                if stop_event is not None and stop_event.is_set():
                    break
                print(f"Relay agent poll error: {exc}")
                time.sleep(self.poll_interval)


def main() -> int:
    parser = argparse.ArgumentParser(description="PC Phone Remote Relay v2 agent")
    parser.add_argument("--relay-url", default=os.environ.get("RELAY_URL", "").rstrip("/"))
    parser.add_argument("--agent-token", default=os.environ.get("RELAY_AGENT_TOKEN", ""))
    parser.add_argument("--agent-id", default=os.environ.get("RELAY_AGENT_ID", "") or default_agent_id())
    parser.add_argument("--e2e-key-file", default=os.environ.get("RELAY_E2E_KEY_FILE", ""))
    parser.add_argument("--no-ws", action="store_true", help="Disable WebSocket and use HTTP long-poll only")
    parser.add_argument("--interval", type=float, default=float(os.environ.get("RELAY_POLL_INTERVAL", "1.5")))
    args = parser.parse_args()

    if not args.relay_url:
        print("Set RELAY_URL, for example: https://your-relay.example.com")
        return 2
    if not args.agent_token:
        print("Set RELAY_AGENT_TOKEN to the same token used by relay_server.py")
        return 2

    companion = Companion(load_config(), run_command)
    key_path = Path(args.e2e_key_file).expanduser() if args.e2e_key_file else None
    agent = RelayAgentSession(
        companion=companion,
        relay_url=args.relay_url,
        agent_token=args.agent_token,
        agent_id=args.agent_id,
        e2e_key_path=key_path,
        prefer_ws=not args.no_ws,
        poll_interval=args.interval,
    )
    pc_endpoint = f"{agent.relay_url}/pc/{urllib.parse.quote(agent.agent_id, safe='')}"
    print(f"Relay v2 agent started (agent_id='{agent.agent_id}', transport={'WebSocket+poll' if agent.prefer_ws else 'HTTP-poll'}).")
    print(f"  Multi-PC Relay URL : {pc_endpoint}")
    print(f"  E2E Public Key B64 : {agent.pub_b64}")
    print(f"  E2E Key SHA-256 FP : {agent.pub_fp}")
    try:
        agent.serve_forever()
    except KeyboardInterrupt:
        print("\nRelay agent stopped.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
