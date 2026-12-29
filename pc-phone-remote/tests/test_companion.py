import base64
import http.client
import json
import os
from pathlib import Path
import tempfile
import threading
import time
import unittest
from unittest.mock import MagicMock, Mock, patch
from http.server import ThreadingHTTPServer

import app
from companion import Companion, FeatureError, MAX_FILE
from relay_server import Broker, RelayHandler


class QuietHandler(app.RemoteHandler):
    def log_message(self, *args):
        pass


class QuietRelay(RelayHandler):
    def log_message(self, *args):
        pass


class CompanionTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.runner = Mock()
        self.features = Companion({"share_dir": self.temp.name}, self.runner)

    def call(self, action, **args):
        return self.features.dispatch({"action": action, **args})

    def test_binary_round_trip_and_no_overwrite(self):
        data = bytes(range(256)) * 10
        payload = base64.b64encode(data).decode()
        self.call("files.put", name="test.bin", data=payload)
        result = self.call("files.get", name="test.bin")
        self.assertEqual(base64.b64decode(result["data"]), data)
        with self.assertRaises(FeatureError) as raised:
            self.call("files.put", name="test.bin", data="")
        self.assertEqual(raised.exception.status, 409)
        self.assertEqual(self.call("files.list")["files"][0]["size"], len(data))

    def test_paths_rejected(self):
        for name in ("../secret", "..\\secret", "C:\\file", "x:secret", "CON", "nul.txt", "file.", " file", "", "a\x00b", "a/b"):
            with self.subTest(name=name), self.assertRaises(FeatureError):
                self.call("files.get", name=name)

    def test_symlink_not_shared(self):
        with tempfile.TemporaryDirectory() as outside:
            target = Path(outside) / "private.txt"
            target.write_text("private")
            link = Path(self.temp.name) / "link.txt"
            try:
                link.symlink_to(target)
            except OSError:
                self.skipTest("Symlink creation unavailable")
            self.assertEqual(self.call("files.list")["files"], [])
            with self.assertRaises(FeatureError):
                self.call("files.get", name="link.txt")

    def test_size_and_encoding_limits(self):
        with self.assertRaises(FeatureError):
            self.call("files.put", name="invalid.bin", data="!!!")
        with self.assertRaises(FeatureError):
            self.call("files.put", name="large.bin", data="a" * ((MAX_FILE + 2) // 3 * 4 + 1))
        with self.assertRaises(FeatureError):
            self.call("note.set", text="x" * 65537)

    def test_shared_text_persists_and_pc_edits_are_visible(self):
        self.call("note.set", text="Hello \u65e5\u672c\u8a9e")
        second = Companion({"share_dir": self.temp.name})
        self.assertEqual(second.dispatch({"action": "note.get"})["text"], "Hello \u65e5\u672c\u8a9e")
        (Path(self.temp.name) / "shared-note.txt").write_text("From PC", "utf-8")
        self.assertEqual(self.call("note.get")["text"], "From PC")

    def test_invalid_actions_and_types(self):
        for payload in ([], None, {}, {"action": []}, {"action": "shell"}, {"action": "command", "command": []}):
            with self.subTest(payload=payload), self.assertRaises(FeatureError):
                self.features.dispatch(payload)
        self.runner.assert_not_called()

    def test_commands_are_allowlisted(self):
        self.call("command", command="lock")
        self.runner.assert_called_once_with("lock")
        with self.assertRaises(FeatureError):
            self.call("command", command="unlock")

    @unittest.skipUnless(os.name == "nt", "Windows only")
    def test_timer_validation_and_cancellation_use_fixed_arguments(self):
        with patch("companion.subprocess.run", return_value=Mock(returncode=0)) as run:
            for minutes in (0, 181, True, "10"):
                with self.assertRaises(FeatureError):
                    self.call("timer.set", minutes=minutes)
            run.assert_not_called()
            self.call("timer.set", minutes=30)
            self.assertEqual(run.call_args.args[0], ["shutdown.exe", "/s", "/t", "1800"])
            self.call("timer.cancel")
            self.assertEqual(run.call_args.args[0], ["shutdown.exe", "/a"])

    def test_wol_magic_packet_and_validation(self):
        with self.assertRaises(FeatureError):
            self.call("wol.wake", mac="invalid-mac")
        with patch("companion.socket.socket") as sock_cls:
            sock = sock_cls.return_value.__enter__.return_value
            res = self.call("wol.wake", mac="AA:BB:CC:DD:EE:FF")
            self.assertTrue(res["sent"])
            packet = sock.sendto.call_args.args[0]
            self.assertEqual(len(packet), 6 + 16 * 6)
            self.assertTrue(packet.startswith(b"\xff" * 6))

    def test_unlock_actions_validation_and_ipc_forwarding(self):
        with self.assertRaises(FeatureError):
            self.call("unlock.enroll", enroll_token="")
        with self.assertRaises(FeatureError):
            self.call("unlock.submit", challenge_id="only-one-field")
        with patch("companion.pipe_transact", return_value={"ok": True, "enrolled": True, "device_id": "dev-1", "qualified_user": "PC\\User"}) as mock_pipe:
            st = self.call("unlock.status")
            self.assertTrue(st["available"])
            self.assertTrue(st["enrolled"])
            self.assertEqual(st["device_id"], "dev-1")
            mock_pipe.assert_called()


class HttpTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        app.SESSIONS.clear()
        app.LOGIN_FAILURES.clear()
        self.server = self.serve(QuietHandler)
        self.server.pin = "test-access"
        self.server.companion = Companion({"share_dir": self.temp.name}, Mock())

    def serve(self, handler):
        server = ThreadingHTTPServer(("127.0.0.1", 0), handler)
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        self.addCleanup(server.server_close)
        self.addCleanup(server.shutdown)
        return server

    def request(self, path, body=None, cookie=None, server=None, headers=None):
        connection = http.client.HTTPConnection("127.0.0.1", (server or self.server).server_port, timeout=5)
        headers = dict(headers or {})
        if cookie:
            headers["Cookie"] = cookie
        if isinstance(body, dict):
            body = json.dumps(body)
            headers["Content-Type"] = "application/json"
        try:
            connection.request("GET" if body is None else "POST", path, body=body, headers=headers)
            response = connection.getresponse()
            return response.status, dict(response.getheaders()), response.read()
        finally:
            connection.close()

    def login(self, server=None):
        status, headers, _ = self.request("/login", "pin=test-access", server=server)
        self.assertEqual(status, 303)
        return headers["Set-Cookie"].split(";")[0]

    def test_authentication_required_for_every_feature(self):
        for action in ("status", "files.list", "files.get", "files.put", "note.get", "note.set", "media", "command", "timer.set"):
            self.assertEqual(self.request("/api/v2", {"action": action})[0], 401)
        self.assertEqual(self.request("/login", "pin=wrong")[0], 403)
        self.assertEqual(self.request("/api/v2", {"action": "files.list"}, self.login())[0], 200)

    def test_pairing_rejects_remote_host_header(self):
        self.assertEqual(self.request("/pair", headers={"Host": "external.invalid"})[0], 403)

    def test_pairing_local_and_share_authenticated(self):
        self.assertEqual(self.request("/pair")[0], 200)
        _, _, page = self.request("/share", cookie=self.login())
        self.assertIn(b"Shared text", page)

    def test_bad_json_and_oversized_request(self):
        cookie = self.login()
        for body in ("[]", "{", '{"action":[]}'):
            self.assertEqual(self.request("/api/v2", body, cookie)[0], 400)
        self.assertEqual(self.request("/api/v2", "", cookie, headers={"Content-Length": "999999999"})[0], 413)

    def test_rate_limit_and_expired_session(self):
        for _ in range(10):
            self.assertEqual(self.request("/login", "pin=wrong")[0], 403)
        self.assertEqual(self.request("/login", "pin=wrong")[0], 429)
        app.LOGIN_FAILURES.clear()
        cookie = self.login()
        app.SESSIONS[cookie.split("=", 1)[1]] = 0
        self.assertEqual(self.request("/api/v2", {"action": "files.list"}, cookie)[0], 401)

    def test_relay_round_trip_with_real_http_agent(self):
        relay = self.serve(QuietRelay)
        relay.pin = "test-access"
        relay.agent_token = "test-agent-token-for-integration"
        relay.broker = Broker(timeout=3)
        cookie = self.login(relay)
        self.assertEqual(self.request("/agent/poll?token=" + relay.agent_token, server=relay)[0], 401)
        agent_headers = {"X-Agent-Token": relay.agent_token}
        failures = []
        def agent():
            try:
                for _ in range(2):
                    status, _, body = self.request("/agent/poll", server=relay, headers=agent_headers)
                    self.assertEqual(status, 200)
                    job = json.loads(body)["command"]
                    data = self.server.companion.dispatch(job["payload"])
                    status, _, _ = self.request("/agent/result", {"id": job["id"], "ok": True, "data": data}, server=relay, headers=agent_headers)
                    self.assertEqual(status, 200)
            except Exception as exc:
                failures.append(exc)
        thread = threading.Thread(target=agent)
        thread.start()
        encoded = base64.b64encode(b"remote transfer").decode()
        self.assertEqual(self.request("/api/v2", {"action": "files.put", "name": "remote.txt", "data": encoded}, cookie, relay)[0], 200)
        status, _, body = self.request("/api/v2", {"action": "files.get", "name": "remote.txt"}, cookie, relay)
        thread.join(5)
        self.assertFalse(thread.is_alive())
        self.assertFalse(failures, failures)
        self.assertEqual(status, 200)
        self.assertEqual(json.loads(body)["data"], encoded)
        self.assertEqual(relay.broker.pending, {})

    def test_offline_relay_drops_unclaimed_commands(self):
        broker = Broker(timeout=0.03)
        with self.assertRaises(FeatureError) as raised:
            broker.submit({"action": "command", "command": "restart"})
        self.assertEqual(raised.exception.status, 504)
        self.assertIsNone(broker.poll(timeout=0.01))
        self.assertEqual(broker.pending, {})

    def test_pin_rotation_revokes_old_pin_aliases_and_sessions(self):
        path = Path(self.temp.name) / "config.json"
        self.server.config_path = path
        path.write_text(json.dumps({"pin": "test-access", "allowed_pins": ["legacy-access"]}), "utf-8")
        cookie = self.login()
        status, _, _ = self.request("/api/local/admin", {"action": "save_config", "pin": "replacement-access", "share_dir": self.temp.name}, headers={"X-Local-Admin": app.LOCAL_ADMIN_TOKEN})
        self.assertEqual(status, 200)
        self.assertNotIn("allowed_pins", json.loads(path.read_text("utf-8")))
        for pin in ("test-access", "legacy-access"):
            self.assertEqual(self.request("/login", "pin=" + pin)[0], 403)
        self.assertEqual(self.request("/login", "pin=replacement-access")[0], 303)
        self.assertEqual(self.request("/api/v2", {"action": "files.list"}, cookie)[0], 401)

    def test_per_device_token_persistence_and_single_device_revocation(self):
        cfg_path = Path(self.temp.name) / "config.json"
        self.server.config_path = cfg_path
        cfg_path.write_text(json.dumps({"pin": "test-access"}), "utf-8")

        # Pair two independent phones using one-time PIN -> device_token exchange
        st_a, hdr_a, _ = self.request(
            "/login",
            "pin=test-access&device_id=phone-alpha&device_name=Pixel+9&platform=android",
        )
        self.assertEqual(st_a, 303)
        tok_a = hdr_a.get("X-Device-Token", "")
        self.assertTrue(tok_a.startswith("pcpr_dt_"))

        st_b, hdr_b, _ = self.request(
            "/login",
            "pin=test-access&device_id=phone-beta&device_name=iPhone+16&platform=ios",
        )
        self.assertEqual(st_b, 303)
        tok_b = hdr_b.get("X-Device-Token", "")
        self.assertTrue(tok_b.startswith("pcpr_dt_"))
        self.assertNotEqual(tok_a, tok_b)

        # Raw tokens must NEVER be stored on disk — only SHA-256 token_hash
        saved_raw = cfg_path.read_text("utf-8")
        self.assertNotIn(tok_a, saved_raw)
        self.assertNotIn(tok_b, saved_raw)
        saved_cfg = json.loads(saved_raw)
        self.assertEqual(len(saved_cfg["paired_devices"]), 2)

        # Simulate server restart: clear in-memory SESSIONS and cached _paired_devices
        app.SESSIONS.clear()
        self.server._paired_devices = None

        # Both Bearer tokens still authenticate from disk without re-sending PIN
        self.assertEqual(
            self.request("/api/v2", {"action": "files.list"}, headers={"Authorization": f"Bearer {tok_a}"})[0],
            200,
        )
        self.assertEqual(
            self.request("/api/v2", {"action": "files.list"}, headers={"Authorization": f"Bearer {tok_b}"})[0],
            200,
        )

        # Admin snapshot lists paired devices without exposing token_hash
        st_adm, _, adm_body = self.request("/api/local/admin")
        self.assertEqual(st_adm, 200)
        adm_json = json.loads(adm_body.decode("utf-8"))
        self.assertEqual(len(adm_json["paired_devices"]), 2)
        for item in adm_json["paired_devices"]:
            self.assertNotIn("token_hash", item)

        # Revoke ONLY phone-alpha via Desktop admin action; phone-beta keeps working
        st_rev, _, rev_body = self.request(
            "/api/local/admin",
            {"action": "revoke_device", "device_id": "phone-alpha"},
            headers={"X-Local-Admin": app.LOCAL_ADMIN_TOKEN},
        )
        self.assertEqual(st_rev, 200)
        self.assertTrue(json.loads(rev_body.decode("utf-8"))["ok"])

        self.assertEqual(
            self.request("/api/v2", {"action": "files.list"}, headers={"Authorization": f"Bearer {tok_a}"})[0],
            401,
        )
        self.assertEqual(
            self.request("/api/v2", {"action": "files.list"}, headers={"Authorization": f"Bearer {tok_b}"})[0],
            200,
        )

    def test_config_pin_reload_replaces_runtime_pin(self):
        path = Path(self.temp.name) / "config.json"
        self.server.config_path = path
        path.write_text(json.dumps({"pin": "file-access", "allowed_pins": ["legacy-access"]}), "utf-8")
        self.assertEqual(self.request("/login", "pin=test-access")[0], 403)
        self.assertEqual(self.request("/login", "pin=legacy-access")[0], 403)
        self.assertEqual(self.request("/login", "pin=file-access")[0], 303)

    def test_discover_and_ios_pwa_routes(self):
        status, _, body = self.request("/api/discover")
        self.assertEqual(status, 200)
        payload = json.loads(body.decode("utf-8"))
        self.assertTrue(payload["ok"])
        self.assertEqual(payload["service"], "pc-phone-remote")

        cookie = self.login()
        status, _, app_html = self.request("/app", cookie=cookie)
        self.assertEqual(status, 200)
        self.assertIn(b"apple-mobile-web-app-capable", app_html)
        self.assertIn(b"appShell", app_html)

        status, _, manifest = self.request("/manifest.json")
        self.assertEqual(status, 200)
        manifest_obj = json.loads(manifest.decode("utf-8"))
        self.assertEqual(manifest_obj["start_url"], "/app")

        status, _, sw_js = self.request("/sw.js")
        self.assertEqual(status, 200)
        self.assertIn(b"self.addEventListener", sw_js)

        status, _, icon_png = self.request("/apple-touch-icon.png")
        self.assertEqual(status, 200)
        self.assertTrue(icon_png.startswith(b"\x89PNG"))

    def test_desktop_ui_qr_and_local_admin_api(self):
        self.server.config_path = Path(self.temp.name) / "config.json"

        status, _, desk_html = self.request("/desktop")
        self.assertEqual(status, 200)
        self.assertIn(b"PC Phone Remote", desk_html)
        self.assertIn(app.LOCAL_ADMIN_TOKEN.encode("utf-8"), desk_html)

        status, hdrs, qr_png = self.request("/api/local/qr?data=pcphone://add?host=127.0.0.1")
        self.assertEqual(status, 200)
        self.assertEqual(hdrs.get("Content-Type"), "image/png")
        self.assertTrue(qr_png.startswith(b"\x89PNG"))

        status, _, admin_raw = self.request("/api/local/admin")
        self.assertEqual(status, 200)
        admin_data = json.loads(admin_raw.decode("utf-8"))
        self.assertTrue(admin_data["ok"])
        self.assertEqual(admin_data["pin"], "test-access")
        self.assertIsInstance(admin_data["ips"], list)
        self.assertIn("telemetry", admin_data)

        # POST without X-Local-Admin token must fail with 403
        status, _, _ = self.request("/api/local/admin", {"action": "save_config", "pin": "111222"})
        self.assertEqual(status, 403)

        # Non-loopback Host header must fail with 403
        status, _, _ = self.request("/desktop", headers={"Host": "evil.example:8765"})
        self.assertEqual(status, 403)
        status, _, _ = self.request("/api/local/admin", headers={"Host": "192.168.1.10:8765"})
        self.assertEqual(status, 403)

        # Valid POST with X-Local-Admin updates server.pin and temp config.json
        status, _, save_resp = self.request(
            "/api/local/admin",
            {"action": "save_config", "pin": "987654", "share_dir": self.temp.name},
            headers={"X-Local-Admin": app.LOCAL_ADMIN_TOKEN},
        )
        self.assertEqual(status, 200)
        self.assertTrue(json.loads(save_resp.decode("utf-8"))["ok"])
        self.assertEqual(self.server.pin, "987654")
        saved_cfg = json.loads((Path(self.temp.name) / "config.json").read_text("utf-8"))
        self.assertEqual(saved_cfg["pin"], "987654")


class LinuxSupportTests(unittest.TestCase):
    def test_linux_media_power_touchpad_and_timer_dispatch(self):
        import linux_support

        def fake_which(cmd):
            available = {"playerctl", "xdotool", "pactl", "systemctl", "shutdown", "loginctl"}
            return f"/usr/bin/{cmd}" if cmd in available else None

        with (
            patch("linux_support.shutil.which", side_effect=fake_which),
            patch("linux_support.subprocess.run", return_value=Mock(returncode=0, stdout="", stderr="")) as run_mock,
            patch("linux_support.subprocess.Popen"),
        ):
            self.assertEqual(linux_support.linux_send_media("play_pause"), {"sent": True})
            run_mock.assert_any_call(
                ["playerctl", "play-pause"],
                capture_output=True,
                text=True,
                timeout=4.0,
                check=False,
            )

            res = linux_support.linux_handle_touchpad({"type": "move", "dx": 12, "dy": -8})
            self.assertEqual(res, {"sent": True})
            run_mock.assert_any_call(
                ["xdotool", "mousemove_relative", "--", "12", "-8"],
                capture_output=True,
                text=True,
                timeout=4.0,
                check=False,
            )

            self.assertEqual(linux_support.linux_schedule_shutdown(15), {"scheduled": True, "minutes": 15})
            self.assertEqual(linux_support.linux_schedule_shutdown(None), {"scheduled": False, "minutes": None})
            self.assertIsNone(linux_support.linux_run_power_command("lock"))
            self.assertIsNone(linux_support.linux_run_power_command("sleep"))

    def test_wayland_portal_backend_monitors_and_system_doctor(self):
        import linux_support

        # 1. Unicode XKB keysym encoding (ASCII + Cyrillic > 0x100)
        self.assertEqual(linux_support._char_to_xkb_keysym("A"), ord("A"))
        self.assertEqual(linux_support._char_to_xkb_keysym("Я"), 0x01000000 + ord("Я"))
        self.assertEqual(linux_support._char_to_xkb_keysym("\n"), 0xFF0D)

        # 2. Pure Wayland session routes touchpad, tap, hotkeys, and typing through WaylandPortalBackend
        portal = linux_support.WaylandPortalBackend()
        portal.session_handle = "/org/freedesktop/portal/desktop/session/1_99/pcpr_test"
        portal.streams = [{
            "id": 0,
            "node_id": 42,
            "name": "Wayland Display 1",
            "left": 0,
            "top": 0,
            "right": 2560,
            "bottom": 1440,
            "width": 2560,
            "height": 1440,
        }]

        gdbus_calls: list[list[str]] = []

        def fake_run_ok(cmd, timeout=4.0):
            gdbus_calls.append(cmd)
            return Mock(returncode=0, stdout="()", stderr="")

        with (
            patch.object(linux_support, "os") as fake_os,
            patch.dict(os.environ, {"XDG_SESSION_TYPE": "wayland", "XDG_CURRENT_DESKTOP": "GNOME", "XDG_SESSION_ID": "3"}, clear=False),
            patch.object(linux_support, "_PORTAL_BACKEND", portal),
            patch("linux_support._run_ok", side_effect=fake_run_ok),
            patch("linux_support.shutil.which", side_effect=lambda b: f"/usr/bin/{b}" if b in {"gdbus", "wpctl", "playerctl", "grim", "wl-copy", "wl-paste", "loginctl", "apt"} else None),
        ):
            fake_os.name = "posix"
            fake_os.environ = os.environ
            fake_os.access.return_value = True
            fake_os.getpid.return_value = 1234

            self.assertTrue(linux_support.is_wayland_session())
            mons = linux_support.linux_list_monitors()
            self.assertEqual(len(mons), 1)
            self.assertEqual(mons[0]["width"], 2560)

            self.assertEqual(linux_support.linux_handle_touchpad({"type": "move", "dx": 15, "dy": -10}), {"sent": True})
            self.assertTrue(any("NotifyPointerMotion" in " ".join(c) for c in gdbus_calls))

            self.assertEqual(linux_support.linux_handle_touchpad({"type": "click", "button": "right"}), {"sent": True})
            self.assertTrue(any("NotifyPointerButton" in " ".join(c) for c in gdbus_calls))

            self.assertTrue(linux_support.linux_tap_screen(0.5, 0.25, mons[0], monitor_idx=0, button="left"))
            self.assertTrue(any("NotifyPointerMotionAbsolute" in " ".join(c) for c in gdbus_calls))

            self.assertTrue(linux_support.linux_send_hotkey("alt+Tab"))
            self.assertTrue(linux_support.linux_type_text("Hi"))
            self.assertTrue(any("NotifyKeyboardKeysym" in " ".join(c) for c in gdbus_calls))

            doc_linux = linux_support.diagnose_system_environment(port=8765)
            self.assertEqual(doc_linux["os"], "linux")
            self.assertEqual(doc_linux["session_type"], "wayland")
            check_ids = {c["id"] for c in doc_linux["checks"]}
            self.assertTrue({"session", "portal", "audio", "media", "screen", "input", "clipboard", "polkit"}.issubset(check_ids))
            formatted = linux_support.format_doctor_report(doc_linux)
            self.assertIn("WAYLAND", formatted)
            self.assertIn("xdg-desktop-portal", formatted)

        # 3. Live host diagnose_system_environment()
        live_doc = linux_support.diagnose_system_environment(port=8765)
        self.assertTrue(live_doc["ok"])
        self.assertGreaterEqual(len(live_doc["checks"]), 4)


class ProFeaturesTests(unittest.TestCase):
    def test_keyboard_and_hotkey_validation(self):
        comp = Companion({"pin": "1234", "share_dir": tempfile.mkdtemp(prefix="pcr-key-")})
        with patch.object(Companion, "session_locked", return_value=False):
            with self.assertRaises(FeatureError) as bad_hk:
                comp.dispatch({"action": "keyboard.hotkey", "hotkey": "rm_rf"})
            self.assertEqual(bad_hk.exception.status, 400)

            with self.assertRaises(FeatureError) as empty_txt:
                comp.dispatch({"action": "keyboard.type", "text": ""})
            self.assertEqual(empty_txt.exception.status, 400)

            with patch("companion.type_unicode_text", return_value={"sent": True, "length": 6}) as m_type:
                res = comp.dispatch({"action": "keyboard.type", "text": "Привет"})
                self.assertEqual(res, {"sent": True, "length": 6})
                m_type.assert_called_once()

            with patch("companion.send_hotkey", return_value={"sent": True, "hotkey": "alt_tab"}) as m_hk:
                res = comp.dispatch({"action": "keyboard.hotkey", "hotkey": "alt_tab"})
                self.assertEqual(res, {"sent": True, "hotkey": "alt_tab"})
                m_hk.assert_called_once()

        with patch.object(Companion, "session_locked", return_value=True):
            with self.assertRaises(FeatureError) as locked_exc:
                comp.dispatch({"action": "screen.capture"})
            self.assertEqual(locked_exc.exception.status, 409)

    def test_clipboard_audio_display_and_screen_dispatch(self):
        comp = Companion({"pin": "1234", "share_dir": tempfile.mkdtemp(prefix="pcr-pro-")})
        with patch.object(Companion, "session_locked", return_value=False):
            with patch("companion.get_clipboard_text", return_value="hello clip"):
                self.assertEqual(comp.dispatch({"action": "clipboard.get"}), {"text": "hello clip"})
            with patch("companion.set_clipboard_text", return_value={"saved": True, "length": 3}) as m_set:
                self.assertEqual(comp.dispatch({"action": "clipboard.set", "text": "abc"}), {"saved": True, "length": 3})
                m_set.assert_called_once_with("abc")

            with patch("companion.capture_screen_jpeg", return_value=(b"\xff\xd8jpg", 640, 360, [{"id": 0, "name": "Monitor 1", "width": 1920, "height": 1080}])):
                cap = comp.dispatch({"action": "screen.capture", "monitor": 0})
                self.assertEqual(cap["mime"], "image/jpeg")
                self.assertEqual(cap["width"], 640)
                self.assertEqual(base64.b64decode(cap["image_b64"]), b"\xff\xd8jpg")

            with patch("companion.tap_screen", return_value={"sent": True, "x": 100, "y": 200, "button": "left", "monitor": 0}) as m_tap:
                res = comp.dispatch({"action": "screen.tap", "nx": 0.25, "ny": 0.5, "monitor": 0, "button": "left"})
                self.assertTrue(res["sent"])
                m_tap.assert_called_once()

            with patch("companion.list_audio_state", return_value={"devices": [{"id": "d1", "name": "Headset", "active": True}], "sessions": []}):
                self.assertEqual(comp.dispatch({"action": "audio.list"})["devices"][0]["id"], "d1")
            with patch("companion.set_audio_output", return_value={"switched": True, "device_id": "d1"}):
                self.assertTrue(comp.dispatch({"action": "audio.set_output", "device_id": "d1"})["switched"])
            with patch("companion.set_app_audio_volume", return_value={"updated": True, "pid": 4321, "volume": 50, "muted": False}):
                self.assertEqual(comp.dispatch({"action": "audio.set_app_volume", "pid": 4321, "volume": 50})["volume"], 50)

            with patch("companion.get_display_brightness", return_value={"supported": True, "brightness": 75, "method": "ddc"}):
                self.assertEqual(comp.dispatch({"action": "display.status"})["brightness"], 75)
            with patch("companion.set_display_brightness", return_value={"updated": True, "brightness": 60}):
                self.assertEqual(comp.dispatch({"action": "display.brightness", "brightness": 60})["brightness"], 60)
            with patch("companion.turn_display_off", return_value={"sent": True, "display_off": True}):
                self.assertTrue(comp.dispatch({"action": "display.off"})["display_off"])

    def test_protected_process_kill_and_custom_buttons(self):
        import pro_features
        for pid in (0, 4, os.getpid()):
            with self.assertRaises(ValueError):
                pro_features.kill_process_safe(pid)

        fake_proc = Mock()
        fake_proc.name.return_value = "csrss.exe"
        with patch("pro_features.psutil.Process", return_value=fake_proc):
            with self.assertRaises(PermissionError):
                pro_features.kill_process_safe(12345)

        buttons = pro_features.sanitize_custom_buttons([
            {"id": "b1", "label": "Good", "icon": "🌐", "kind": "url", "target": "https://example.com"},
            {"id": "bad_js", "label": "Bad", "icon": "!", "kind": "url", "target": "javascript:alert(1)"},
            {"id": "bad_hk", "label": "BadHK", "icon": "!", "kind": "hotkey", "target": "unknown_combo"},
        ])
        self.assertEqual(len(buttons), 1)
        self.assertEqual(buttons[0]["id"], "b1")

        comp = Companion({"pin": "1234", "share_dir": tempfile.mkdtemp(prefix="pcr-cb-"), "custom_buttons": buttons})
        with patch.object(Companion, "session_locked", return_value=False):
            listed = comp.dispatch({"action": "deck.custom_list"})
            self.assertEqual(len(listed["buttons"]), 1)
            with patch("companion.run_custom_button", return_value={"sent": True, "id": "b1"}) as m_run:
                ran = comp.dispatch({"action": "deck.custom_run", "id": "b1"})
                self.assertTrue(ran["sent"])
                m_run.assert_called_once()

    def test_tls_san_builder_wol_diag_and_updates(self):
        import tls_helper, pro_features
        sans = tls_helper._build_san_entries(["192.168.1.50", "not-an-ip", "127.0.0.1"])
        self.assertEqual(sans, ["DNS:localhost", "IP:127.0.0.1", "IP:192.168.1.50"])

        with tempfile.TemporaryDirectory() as td:
            td_path = Path(td)
            cert_p = td_path / "server.crt"
            key_p = td_path / "server.key"
            meta_p = td_path / "server.meta.json"
            with patch.object(tls_helper, "CERTS_DIR", td_path), \
                 patch.object(tls_helper, "CERT_FILE", cert_p), \
                 patch.object(tls_helper, "KEY_FILE", key_p), \
                 patch.object(tls_helper, "META_FILE", meta_p):
                if tls_helper._find_openssl() is not None:
                    tls_helper.ensure_local_tls_cert(["192.168.1.50"])
                    fp1 = tls_helper.cert_sha256_fingerprint()
                    self.assertEqual(len(fp1), 64)
                    self.assertEqual(tls_helper.cert_needs_renewal(["192.168.1.50"]), "")
                    self.assertEqual(tls_helper.cert_needs_renewal(["192.168.1.50", "192.168.1.99"]), "ip_changed")
                    # Auto-renewal on new LAN IP
                    tls_helper.ensure_local_tls_cert(["192.168.1.50", "192.168.1.99"])
                    fp2 = tls_helper.cert_sha256_fingerprint()
                    self.assertEqual(len(fp2), 64)
                    self.assertNotEqual(fp1, fp2)
                    self.assertEqual(tls_helper.cert_needs_renewal(["192.168.1.99"]), "")

                    uri_https = app.setup_uri("123456", 8765, name="DeskPC", https_enabled=True)
                    self.assertIn("https%3A%2F%2F", uri_https)
                    self.assertIn(f"tls_fp={fp2}", uri_https)

                    disc = app.discovery_payload(8765, https_enabled=True)
                    self.assertTrue(disc["https"])
                    self.assertEqual(disc["tls_sha256"], fp2)

        fake_resp = Mock()
        fake_resp.read.return_value = json.dumps({
            "tag_name": "v2.9.0",
            "html_url": "https://github.com/kznkutsubyo/remote-pc-control/releases/tag/v2.9.0",
            "assets": [{"name": "PCPhoneRemote-Setup.exe", "browser_download_url": "https://example.com/setup.exe"}],
            "body": "Notes",
        }).encode("utf-8")
        fake_cm = MagicMock()
        fake_cm.__enter__.return_value = fake_resp
        with patch("pro_features.urllib.request.urlopen", return_value=fake_cm):
            upd = pro_features.check_github_updates(current_version="2.4.0")
            self.assertTrue(upd["ok"])
            self.assertTrue(upd["update_available"])
            self.assertEqual(upd["latest_version"], "2.9.0")


class ProHttpTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.server = ThreadingHTTPServer(("127.0.0.1", 0), QuietHandler)
        self.server.pin = "test-access"
        self.server.https_enabled = False
        self.server.config_path = Path(self.temp.name) / "config.json"
        self.server.companion = Companion({"pin": "test-access", "share_dir": self.temp.name})
        self.port = self.server.server_address[1]
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()
        self.thread.join(timeout=2)
        self.temp.cleanup()

    def test_screen_mjpg_auth_and_admin_pro_fields(self):
        conn = http.client.HTTPConnection("127.0.0.1", self.port, timeout=4)
        conn.request("GET", "/api/screen.mjpg")
        r = conn.getresponse()
        r.read()
        self.assertEqual(r.status, 401)
        conn.close()

        conn2 = http.client.HTTPConnection("127.0.0.1", self.port, timeout=4)
        conn2.request("GET", "/api/local/admin")
        r2 = conn2.getresponse()
        admin_data = json.loads(r2.read().decode("utf-8"))
        self.assertEqual(r2.status, 200)
        self.assertEqual(admin_data["app_version"], app.APP_VERSION)
        self.assertIn("custom_buttons", admin_data)
        self.assertIn("tls", admin_data)
        conn2.close()

        conn3 = http.client.HTTPConnection("127.0.0.1", self.port, timeout=4)
        body = json.dumps({"action": "custom_buttons_save", "buttons": [{"id": "yt", "label": "YouTube", "icon": "▶", "kind": "url", "target": "https://youtube.com"}]}).encode("utf-8")
        conn3.request("POST", "/api/local/admin", body, {"Content-Type": "application/json", "X-Local-Admin": app.LOCAL_ADMIN_TOKEN})
        r3 = conn3.getresponse()
        resp3 = json.loads(r3.read().decode("utf-8"))
        self.assertEqual(r3.status, 200)
        self.assertEqual(len(resp3["buttons"]), 1)
        conn3.request(
            "POST",
            "/api/local/admin",
            json.dumps({"action": "system_doctor"}).encode("utf-8"),
            {"Content-Type": "application/json", "X-Local-Admin": app.LOCAL_ADMIN_TOKEN},
        )
        r_doc = conn3.getresponse()
        doc_payload = json.loads(r_doc.read().decode("utf-8"))
        self.assertEqual(r_doc.status, 200)
        self.assertTrue(doc_payload["ok"])
        self.assertTrue(isinstance(doc_payload.get("checks"), list) and len(doc_payload["checks"]) >= 4)
        conn3.close()

        # Verify Secure cookie attribute is appended when server.https_enabled is True
        self.server.https_enabled = True
        try:
            conn4 = http.client.HTTPConnection("127.0.0.1", self.port, timeout=4)
            conn4.request(
                "POST",
                "/login",
                b"pin=test-access",
                {"Content-Type": "application/x-www-form-urlencoded"},
            )
            r4 = conn4.getresponse()
            r4.read()
            self.assertEqual(r4.status, 303)
            self.assertIn("Secure", r4.getheader("Set-Cookie") or "")
            conn4.close()
        finally:
            self.server.https_enabled = False

        # Verify authenticated /api/screen.mjpg streams multipart JPEG frames + X-Monitors header
        from PIL import Image
        fake_img = Image.new("RGB", (320, 180), (24, 36, 64))
        with patch("pro_features._grab_screen_rgb", return_value=fake_img), \
             patch.object(self.server.companion, "session_locked", return_value=False):
            _, _, _, _, h1 = app.capture_screen_frame(0, max_width=320, quality=50, fast_stream=True)
            # Identical frame with prev_hash skips JPEG re-encoding (returns b"")
            dedup_jpeg, _, _, _, _ = app.capture_screen_frame(
                0, max_width=320, quality=50, fast_stream=True, prev_hash=h1
            )
            self.assertEqual(dedup_jpeg, b"")

            tok, _ = app.issue_device_token(self.server, "mjpg-tester", "Pixel", "android", "127.0.0.1")
            conn5 = http.client.HTTPConnection("127.0.0.1", self.port, timeout=4)
            conn5.request(
                "GET",
                "/api/screen.mjpg?monitor=0&fps=12&q=55&w=480&max_frames=2",
                headers={"Authorization": f"Bearer {tok}"},
            )
            r5 = conn5.getresponse()
            stream_bytes = r5.read()
            self.assertEqual(r5.status, 200)
            self.assertIn("multipart/x-mixed-replace", r5.getheader("Content-Type") or "")
            self.assertTrue((r5.getheader("X-Monitors") or "").startswith("["))
            self.assertEqual(stream_bytes.count(b"--frame\r\nContent-Type: image/jpeg\r\nContent-Length:"), 2)
            conn5.close()

    def test_streaming_large_file_upload_multipart_chunked_and_range_download(self):
        # 1. Auth required on both streaming endpoints (with X-PCPR-Stream marker header)
        c_unauth = http.client.HTTPConnection("127.0.0.1", self.port, timeout=5)
        c_unauth.request("POST", "/api/files/upload?name=test.bin", b"123", {"Content-Length": "3"})
        r_u1 = c_unauth.getresponse()
        r_u1.read()
        self.assertEqual(r_u1.status, 401)
        self.assertEqual(r_u1.getheader("X-PCPR-Stream"), "1")
        c_unauth.request("GET", "/api/files/download?name=test.bin")
        r_u2 = c_unauth.getresponse()
        r_u2.read()
        self.assertEqual(r_u2.status, 401)
        self.assertEqual(r_u2.getheader("X-PCPR-Stream"), "1")
        c_unauth.close()

        tok, _ = app.issue_device_token(self.server, "stream-tester", "Pixel 9", "android", "127.0.0.1")
        auth_hdr = {"Authorization": f"Bearer {tok}"}

        # 2. Stream upload > 8 MiB MAX_FILE (9.5 MiB binary payload) + auto-deduplicate duplicate names
        big_size = 9 * 1024 * 1024 + 512 * 1024
        big_payload = (bytes(range(251)) * ((big_size // 251) + 1))[:big_size]

        conn = http.client.HTTPConnection("127.0.0.1", self.port, timeout=15)
        conn.request(
            "POST",
            "/api/files/upload?name=movie_clip.mp4",
            big_payload,
            {**auth_hdr, "Content-Type": "application/octet-stream", "Content-Length": str(len(big_payload))},
        )
        resp = conn.getresponse()
        meta1 = json.loads(resp.read().decode("utf-8"))
        self.assertEqual(resp.status, 200)
        self.assertEqual(meta1["name"], "movie_clip.mp4")
        self.assertEqual(meta1["size"], big_size)

        # Duplicate upload preserves existing file and saves as movie_clip (1).mp4
        conn.request(
            "POST",
            "/api/files/upload?name=movie_clip.mp4",
            b"second-copy",
            {**auth_hdr, "Content-Type": "application/octet-stream", "Content-Length": "11"},
        )
        resp_dup = conn.getresponse()
        meta2 = json.loads(resp_dup.read().decode("utf-8"))
        self.assertEqual(resp_dup.status, 200)
        self.assertEqual(meta2["name"], "movie_clip (1).mp4")

        # 3. Transfer-Encoding: chunked upload
        conn.putrequest("POST", "/api/files/upload?name=chunked_doc.bin")
        conn.putheader("Authorization", f"Bearer {tok}")
        conn.putheader("Transfer-Encoding", "chunked")
        conn.endheaders()
        part_a = b"HelloChunked-" * 1000
        part_b = b"WorldEnd!" * 1500
        conn.send(f"{len(part_a):x}\r\n".encode("ascii") + part_a + b"\r\n")
        conn.send(f"{len(part_b):x}\r\n".encode("ascii") + part_b + b"\r\n")
        conn.send(b"0\r\n\r\n")
        resp_chk = conn.getresponse()
        meta_chk = json.loads(resp_chk.read().decode("utf-8"))
        self.assertEqual(resp_chk.status, 200)
        self.assertEqual(meta_chk["size"], len(part_a) + len(part_b))

        # 4. multipart/form-data streaming upload
        boundary = "----PCPRStreamBoundary9912"
        mp_content = b"Multipart binary payload \x00\x01\xfe\xff" * 400
        mp_body = (
            f"--{boundary}\r\n"
            f'Content-Disposition: form-data; name="note"\r\n\r\nignore-me\r\n'
            f"--{boundary}\r\n"
            f'Content-Disposition: form-data; name="file"; filename="archive.tar.gz"\r\n'
            f"Content-Type: application/gzip\r\n\r\n"
        ).encode("utf-8") + mp_content + f"\r\n--{boundary}--\r\n".encode("utf-8")
        conn.request(
            "POST",
            "/api/files/upload",
            mp_body,
            {**auth_hdr, "Content-Type": f"multipart/form-data; boundary={boundary}", "Content-Length": str(len(mp_body))},
        )
        resp_mp = conn.getresponse()
        meta_mp = json.loads(resp_mp.read().decode("utf-8"))
        self.assertEqual(resp_mp.status, 200)
        self.assertEqual(meta_mp["name"], "archive.tar.gz")
        self.assertEqual(meta_mp["size"], len(mp_content))

        # 5. Configured streaming cap enforcement + zero leftover .tmp files
        self.server.companion.config["max_stream_file_bytes"] = MAX_FILE
        try:
            conn.request(
                "POST",
                "/api/files/upload?name=too_big.bin",
                b"x",
                {**auth_hdr, "Content-Length": str(MAX_FILE + 1024)},
            )
            resp_cap = conn.getresponse()
            resp_cap.read()
            self.assertEqual(resp_cap.status, 413)
        finally:
            self.server.companion.config.pop("max_stream_file_bytes", None)
        leftover_tmps = list(Path(self.temp.name).glob("*.tmp")) + list(Path(self.temp.name).glob(".*.tmp"))
        self.assertEqual(leftover_tmps, [])

        # 6. Full download + HTTP Range (206 Partial Content, suffix range, and 416 out-of-range)
        conn_dl = http.client.HTTPConnection("127.0.0.1", self.port, timeout=15)
        conn_dl.request("GET", "/api/files/download?name=movie_clip.mp4", headers=auth_hdr)
        r_full = conn_dl.getresponse()
        downloaded_full = r_full.read()
        self.assertEqual(r_full.status, 200)
        self.assertEqual(r_full.getheader("Accept-Ranges"), "bytes")
        self.assertEqual(downloaded_full, big_payload)

        conn_dl.request(
            "GET",
            "/api/files/download?name=movie_clip.mp4",
            headers={**auth_hdr, "Range": "bytes=1024-2047"},
        )
        r_part = conn_dl.getresponse()
        part_bytes = r_part.read()
        self.assertEqual(r_part.status, 206)
        self.assertEqual(r_part.getheader("Content-Range"), f"bytes 1024-2047/{big_size}")
        self.assertEqual(part_bytes, big_payload[1024:2048])

        conn_dl.request(
            "GET",
            "/api/files/download?name=movie_clip.mp4",
            headers={**auth_hdr, "Range": "bytes=-128"},
        )
        r_suf = conn_dl.getresponse()
        suf_bytes = r_suf.read()
        self.assertEqual(r_suf.status, 206)
        self.assertEqual(suf_bytes, big_payload[-128:])

        conn_dl.request(
            "GET",
            "/api/files/download?name=movie_clip.mp4",
            headers={**auth_hdr, "Range": f"bytes={big_size + 10}-{big_size + 50}"},
        )
        r_416 = conn_dl.getresponse()
        r_416.read()
        self.assertEqual(r_416.status, 416)
        conn_dl.close()
        conn.close()


class RelayV2IntegrationTests(unittest.TestCase):
    def setUp(self):
        self.tmp_home = tempfile.TemporaryDirectory()
        self.tmp_work = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp_home.cleanup)
        self.addCleanup(self.tmp_work.cleanup)
        app.SESSIONS.clear()
        app.LOGIN_FAILURES.clear()

        self.relay = ThreadingHTTPServer(("127.0.0.1", 0), QuietRelay)
        self.relay.pin = "relay-v2-pin"
        self.relay.agent_token = ""
        self.relay.agent_tokens = {
            "home-pc": "home-agent-token-0123456789abcdef",
            "work-pc": "work-agent-token-fedcba9876543210",
        }
        self.relay.broker = Broker(timeout=5.0)
        self.relay_port = self.relay.server_address[1]
        self.relay_url = f"http://127.0.0.1:{self.relay_port}"
        self.relay_thread = threading.Thread(target=self.relay.serve_forever, daemon=True)
        self.relay_thread.start()
        self.addCleanup(self.relay.server_close)
        self.addCleanup(self.relay.shutdown)

    def _req(self, method: str, path: str, body: bytes | dict | None = None, headers: dict | None = None):
        conn = http.client.HTTPConnection("127.0.0.1", self.relay_port, timeout=10)
        hdrs = dict(headers or {})
        raw_body = body
        if isinstance(body, dict):
            raw_body = json.dumps(body).encode("utf-8")
            hdrs.setdefault("Content-Type", "application/json")
        try:
            conn.request(method, path, body=raw_body, headers=hdrs)
            resp = conn.getresponse()
            return resp.status, dict(resp.getheaders()), resp.read()
        finally:
            conn.close()

    def test_relay_v2_websocket_multipc_e2e_and_chunked_file_stream(self):
        from relay_agent import RelayAgentSession
        from relay_v2_crypto import (
            E2E_SUITE,
            aes256_gcm_decrypt,
            aes256_gcm_encrypt,
            open_e2e_response,
            seal_e2e_request,
        )

        # Verify NIST SP 800-38D AES-256-GCM Test Case 16
        nist_key = bytes.fromhex("feffe9928665731c6d6a8f9467308308feffe9928665731c6d6a8f9467308308")
        nist_iv = bytes.fromhex("cafebabefacedbaddecaf888")
        nist_pt = bytes.fromhex(
            "d9313225f88406e5a55909c5aff5269a86a7a9531534f7da2e4c303d8a318a72"
            "1c3c0c95956809532fcf0e2449a6b525b16aedf5aa0de657ba637b39"
        )
        nist_aad = bytes.fromhex("feedfacedeadbeeffeedfacedeadbeefabaddad2")
        nist_ct_tag = bytes.fromhex(
            "522dc1f099567d07f47f37a32a84427d643a8cdcbfe5c0c97598a2bd2555d1aa"
            "8cb08e48590dbb3da7b08b1056828838c5f61e6393ba7a0abcc9f662"
            "76fc6ece0f4e1768cddf8853bb2d551b"
        )
        self.assertEqual(aes256_gcm_encrypt(nist_key, nist_iv, nist_pt, nist_aad), nist_ct_tag)
        self.assertEqual(aes256_gcm_decrypt(nist_key, nist_iv, nist_ct_tag, nist_aad), nist_pt)

        comp_home = Companion({"share_dir": self.tmp_home.name}, Mock())
        comp_work = Companion({"share_dir": self.tmp_work.name}, Mock())
        stop_ev = threading.Event()
        self.addCleanup(stop_ev.set)

        agent_home = RelayAgentSession(
            companion=comp_home,
            relay_url=self.relay_url,
            agent_token="home-agent-token-0123456789abcdef",
            agent_id="home-pc",
            e2e_key_path=Path(self.tmp_home.name) / ".e2e_home.json",
        )
        agent_work = RelayAgentSession(
            companion=comp_work,
            relay_url=self.relay_url,
            agent_token="work-agent-token-fedcba9876543210",
            agent_id="work-pc",
            e2e_key_path=Path(self.tmp_work.name) / ".e2e_work.json",
        )

        t_home = threading.Thread(target=agent_home.serve_forever, args=(stop_ev,), daemon=True)
        t_work = threading.Thread(target=agent_work.serve_forever, args=(stop_ev,), daemon=True)
        t_home.start()
        t_work.start()

        # Wait until both WebSocket agents register and complete hello handshake
        deadline = time.monotonic() + 4.0
        while time.monotonic() < deadline:
            h_info = self.relay.broker.get_agent_info("home-pc")
            w_info = self.relay.broker.get_agent_info("work-pc")
            if h_info["online"] and h_info["e2e_pub"] and w_info["online"] and w_info["e2e_pub"]:
                break
            time.sleep(0.03)
        self.assertTrue(self.relay.broker.has_ws("home-pc"))
        self.assertTrue(self.relay.broker.has_ws("work-pc"))

        # Authenticate phone via /pc/home-pc/login -> device Bearer token
        st_login, hdr_login, _ = self._req(
            "POST",
            "/pc/home-pc/login",
            b"pin=relay-v2-pin&device_id=phone-relay-1&device_name=Pixel&platform=android",
            {"Content-Type": "application/x-www-form-urlencoded"},
        )
        self.assertEqual(st_login, 303)
        bearer = hdr_login["X-Device-Token"]
        auth = {"Authorization": f"Bearer {bearer}"}

        # /api/agents lists both PCs with WebSocket transport and distinct E2E keys
        st_ag, _, body_ag = self._req("GET", "/api/agents", headers=auth)
        self.assertEqual(st_ag, 200)
        agents_list = json.loads(body_ag.decode("utf-8"))["agents"]
        self.assertEqual({a["agent_id"] for a in agents_list}, {"home-pc", "work-pc"})
        self.assertTrue(all(a["transport"] == "ws" for a in agents_list))

        # Spy on broker.submit to prove Relay never sees plaintext note content
        seen_wire_payloads: list[str] = []
        orig_submit = self.relay.broker.submit

        def spy_submit(payload, *a, **kw):
            seen_wire_payloads.append(json.dumps(payload))
            return orig_submit(payload, *a, **kw)

        with patch.object(self.relay.broker, "submit", side_effect=spy_submit):
            secret_home_text = "TopSecret-Home-Clipboard-99412"
            req_env, resp_key = seal_e2e_request(
                {"action": "note.set", "text": secret_home_text},
                agent_home.pub_b64,
                agent_id="home-pc",
            )
            st_e2e, _, body_e2e = self._req("POST", "/pc/home-pc/api/v2", req_env, auth)
            self.assertEqual(st_e2e, 200)
            resp_env = json.loads(body_e2e.decode("utf-8"))
            self.assertEqual(resp_env["e2e"], E2E_SUITE)
            self.assertNotIn(secret_home_text, body_e2e.decode("utf-8"))
            self.assertTrue(all(secret_home_text not in w for w in seen_wire_payloads))
            dec_resp = open_e2e_response(resp_env, resp_key, agent_id="home-pc")
            self.assertTrue(dec_resp["ok"])
            self.assertTrue(dec_resp["data"]["saved"])

        # Verify Multi-PC isolation: home-pc has the note, work-pc still has empty note!
        req_w, rkey_w = seal_e2e_request({"action": "note.get"}, agent_work.pub_b64, agent_id="work-pc")
        st_w, _, body_w = self._req("POST", "/pc/work-pc/api/v2", req_w, auth)
        self.assertEqual(st_w, 200)
        dec_w = open_e2e_response(json.loads(body_w.decode("utf-8")), rkey_w, agent_id="work-pc")
        self.assertEqual(dec_w["data"]["text"], "")

        req_h, rkey_h = seal_e2e_request({"action": "note.get"}, agent_home.pub_b64, agent_id="home-pc")
        st_h, _, body_h = self._req("POST", "/pc/home-pc/api/v2", req_h, auth)
        self.assertEqual(st_h, 200)
        dec_h = open_e2e_response(json.loads(body_h.decode("utf-8")), rkey_h, agent_id="home-pc")
        self.assertEqual(dec_h["data"]["text"], secret_home_text)

        # Verify chunked streaming upload + Range download over Relay v2 WebSocket tunnel
        ws_blob = (bytes(range(239)) * 7000)[: 1200 * 1024]  # 1.2 MiB streamed in 512 KiB WS chunks
        st_up, _, body_up = self._req(
            "POST",
            "/pc/work-pc/api/files/upload?name=ws_tunnel.bin",
            ws_blob,
            {**auth, "Content-Type": "application/octet-stream", "Content-Length": str(len(ws_blob))},
        )
        self.assertEqual(st_up, 200)
        self.assertEqual(json.loads(body_up.decode("utf-8"))["size"], len(ws_blob))

        st_dl, hdr_dl, part_dl = self._req(
            "GET",
            "/pc/work-pc/api/files/download?name=ws_tunnel.bin",
            headers={**auth, "Range": "bytes=500000-600000"},
        )
        self.assertEqual(st_dl, 206)
        self.assertEqual(part_dl, ws_blob[500000:600001])

        stop_ev.set()

    def test_mdns_dns_sd_query_matching_and_txt_records(self):
        import struct
        import mdns_helper

        sample_info = {
            "name": "GamingRig",
            "host": "192.168.1.42",
            "port": 8765,
            "https": True,
            "tls_sha256": "a" * 64,
            "mac": "AA:BB:CC:DD:EE:FF",
            "os": "windows",
            "version": "2.4.0",
        }
        # Build standard mDNS PTR query for _pcphoneremote._tcp.local.
        q_pkt = (
            struct.pack(">HHHHHH", 0, 0x0000, 1, 0, 0, 0)
            + mdns_helper.encode_dns_name("_pcphoneremote._tcp.local.")
            + struct.pack(">HH", mdns_helper.QTYPE_PTR, mdns_helper.CLASS_IN)
        )
        reply = mdns_helper.match_mdns_query_and_build_reply(q_pkt, sample_info)
        self.assertIsNotNone(reply)
        _tx, flags, qd, an, _ns, _ar = struct.unpack(">HHHHHH", reply[:12])
        self.assertEqual(flags, 0x8400)
        self.assertEqual(qd, 0)
        self.assertGreaterEqual(an, 4)  # PTR + SRV + TXT + A
        self.assertIn(b"mac=AA:BB:CC:DD:EE:FF", reply)
        self.assertIn(b"https=1", reply)
        self.assertIn(bytes([192, 168, 1, 42]), reply)

        # Unrelated mDNS query (_ipp._tcp.local.) must be ignored
        other_pkt = (
            struct.pack(">HHHHHH", 0, 0x0000, 1, 0, 0, 0)
            + mdns_helper.encode_dns_name("_ipp._tcp.local.")
            + struct.pack(">HH", mdns_helper.QTYPE_PTR, mdns_helper.CLASS_IN)
        )
        self.assertIsNone(mdns_helper.match_mdns_query_and_build_reply(other_pkt, sample_info))


if __name__ == "__main__":
    unittest.main()
