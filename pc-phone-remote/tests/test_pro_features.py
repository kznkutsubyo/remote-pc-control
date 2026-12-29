"""Unit & HTTP tests for decomposed domain modules (`screen_control`, `input_control`, `audio_windows`,
`display_control`, `process_control`), static web templates + ETag 304 caching, and v3.0 deprecation headers.
"""
from __future__ import annotations

import http.client
import json
import tempfile
import threading
import unittest
from http.server import ThreadingHTTPServer
from pathlib import Path
from unittest.mock import patch

import app
import audio_windows
import display_control
import input_control
import process_control
import screen_control
from companion import Companion


class QuietHandler(app.RemoteHandler):
    def log_message(self, fmt: str, *args: object) -> None:
        pass


class DomainDecompositionAndWebTests(unittest.TestCase):
    def setUp(self) -> None:
        self.temp = tempfile.TemporaryDirectory()
        self.server = ThreadingHTTPServer(("127.0.0.1", 0), QuietHandler)
        self.server.pin = "decomp-pin-42"
        self.server.https_enabled = False
        self.server.config_path = Path(self.temp.name) / "config.json"
        self.server.companion = Companion({"pin": "decomp-pin-42", "share_dir": self.temp.name})
        self.port = self.server.server_address[1]
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()

    def tearDown(self) -> None:
        self.server.shutdown()
        self.server.server_close()
        self.thread.join(timeout=2)
        self.temp.cleanup()

    def test_domain_modules_expose_expected_contracts(self) -> None:
        self.assertIn("alt_tab", input_control.HOTKEYS)
        self.assertGreaterEqual(input_control.MAX_TYPE_CHARS, 1000)
        self.assertIn("csrss.exe", process_control.PROTECTED_PROCESS_NAMES)
        self.assertTrue(callable(screen_control.capture_screen_frame))
        self.assertTrue(callable(audio_windows.list_audio_state))
        self.assertTrue(callable(display_control.get_display_brightness))

        from PIL import Image
        fake_rgb = Image.new("RGB", (400, 200), (12, 34, 56))
        jpeg, w, h, mons, fhash = screen_control.capture_screen_frame(
            0, max_width=320, quality=60, fast_stream=True, grab_fn=lambda _m, _all: fake_rgb
        )
        self.assertTrue(jpeg.startswith(b"\xff\xd8"))
        self.assertEqual(w, 320)
        self.assertEqual(h, 160)
        self.assertGreaterEqual(len(mons), 1)
        same_jpeg, _, _, _, _ = screen_control.capture_screen_frame(
            0, max_width=320, quality=60, fast_stream=True, prev_hash=fhash, grab_fn=lambda _m, _all: fake_rgb
        )
        self.assertEqual(same_jpeg, b"")

    def test_static_web_assets_and_etag_304_caching(self) -> None:
        conn = http.client.HTTPConnection("127.0.0.1", self.port, timeout=4)
        try:
            for path in ("/desktop", "/web/desktop/app.js", "/web/desktop/styles.css", "/app", "/web/pwa/app.js", "/sw.js", "/manifest.json"):
                conn.request("GET", path)
                r1 = conn.getresponse()
                body1 = r1.read()
                self.assertEqual(r1.status, 200, path)
                self.assertGreater(len(body1), 32, path)
                etag = r1.getheader("ETag")
                self.assertTrue(etag and etag.startswith('"pcpr-'), f"Missing ETag on {path}")

                conn.request("GET", path, headers={"If-None-Match": etag})
                r2 = conn.getresponse()
                body2 = r2.read()
                self.assertEqual(r2.status, 304, f"Expected 304 on {path}")
                self.assertEqual(body2, b"")
        finally:
            conn.close()

    def test_legacy_routes_emit_v3_deprecation_and_sunset_headers(self) -> None:
        conn = http.client.HTTPConnection("127.0.0.1", self.port, timeout=4)
        try:
            conn.request("GET", "/pair")
            r_pair = conn.getresponse()
            r_pair.read()
            self.assertEqual(r_pair.status, 200)
            self.assertEqual(r_pair.getheader("Deprecation"), "true")
            self.assertIn("2026", r_pair.getheader("Sunset") or "")
            self.assertIn("/desktop", r_pair.getheader("Link") or "")

            conn.request("GET", "/share")
            r_share = conn.getresponse()
            r_share.read()
            self.assertEqual(r_share.status, 200)
            self.assertEqual(r_share.getheader("Deprecation"), "true")
            self.assertIn("/app", r_share.getheader("Link") or "")

            tok, _ = app.issue_device_token(self.server, "dep-dev", "TestPhone", "android", "127.0.0.1")
            with patch("app.run_command") as m_cmd:
                body = json.dumps({"command": "lock"}).encode("utf-8")
                conn.request(
                    "POST",
                    "/api/command",
                    body,
                    {"Authorization": f"Bearer {tok}", "Content-Type": "application/json", "Content-Length": str(len(body))},
                )
                r_cmd = conn.getresponse()
                r_cmd.read()
                self.assertEqual(r_cmd.status, 200)
                self.assertEqual(r_cmd.getheader("Deprecation"), "true")
                self.assertIn("/api/v2", r_cmd.getheader("Link") or "")
                m_cmd.assert_called_once_with("lock")
        finally:
            conn.close()

    def test_verified_github_update_sha256_check_and_altstore_feed(self) -> None:
        import hashlib
        import io as _io
        import sys as _sys
        from unittest.mock import MagicMock

        fake_installer = b"MZ-FakeInstallerPayload-v2.9.0" * 32
        good_sha = hashlib.sha256(fake_installer).hexdigest()
        asset_name = "PCPhoneRemote-Setup.exe" if app.os.name == "nt" else "PCPhoneRemote-Linux-Installer.run"
        release_json = json.dumps({
            "tag_name": "v2.9.0",
            "html_url": "https://example.com/releases/v2.9.0",
            "assets": [
                {"name": asset_name, "browser_download_url": f"https://example.com/{asset_name}"},
                {"name": "SHA256SUMS.txt", "browser_download_url": "https://example.com/SHA256SUMS.txt"},
            ],
            "body": "Release notes",
        }).encode("utf-8")

        def make_urlopen(sums_body: str):
            def _fake_open(req, timeout=10):
                url = req.full_url if hasattr(req, "full_url") else str(req)
                cm = MagicMock()
                if "releases/latest" in url:
                    cm.__enter__.return_value = _io.BytesIO(release_json)
                elif "SHA256SUMS.txt" in url:
                    cm.__enter__.return_value = _io.BytesIO(sums_body.encode("utf-8"))
                else:
                    cm.__enter__.return_value = _io.BytesIO(fake_installer)
                return cm
            return _fake_open

        # 1. Valid SHA256SUMS.txt passes constant-time verification
        with patch("process_control.urllib.request.urlopen", side_effect=make_urlopen(f"{good_sha}  {asset_name}\n")):
            ok_res = process_control.apply_verified_github_update(current_version="2.4.0", dry_run=True)
            self.assertTrue(ok_res["ok"])
            self.assertTrue(ok_res["updated"])
            self.assertEqual(ok_res["verified_sha256"], good_sha)

        # 2. Tampered SHA256SUMS.txt is rejected cleanly
        bad_sha = "0" * 64
        with patch("process_control.urllib.request.urlopen", side_effect=make_urlopen(f"{bad_sha}  {asset_name}\n")):
            bad_res = process_control.apply_verified_github_update(current_version="2.4.0", dry_run=True)
            self.assertFalse(bad_res["ok"])
            self.assertIn("SHA-256", bad_res["error"])

        # 3. AltStore / SideStore apps.json generator produces valid schema & SHA-256
        tools_dir = str(Path(__file__).resolve().parents[2] / "tools")
        if tools_dir not in _sys.path:
            _sys.path.insert(0, tools_dir)
        import generate_altstore_feed

        with tempfile.TemporaryDirectory() as td:
            ipa_file = Path(td) / "PCPhoneRemote-v2.4.0.ipa"
            ipa_file.write_bytes(b"PK\x03\x04fake-ipa-archive")
            feed = generate_altstore_feed.build_altstore_feed(version="2.4.0", ipa_path=ipa_file)
            self.assertEqual(feed["identifier"], "com.pcphoneremote.altstore")
            self.assertEqual(len(feed["apps"]), 1)
            app_entry = feed["apps"][0]
            self.assertEqual(app_entry["bundleIdentifier"], "com.pcphoneremote.ios")
            ver_entry = app_entry["versions"][0]
            self.assertEqual(ver_entry["version"], "2.4.0")
            self.assertEqual(ver_entry["size"], ipa_file.stat().st_size)
            self.assertEqual(ver_entry["sha256"], hashlib.sha256(b"PK\x03\x04fake-ipa-archive").hexdigest())
            self.assertEqual(ver_entry["minOSVersion"], "16.0")


if __name__ == "__main__":
    unittest.main()
