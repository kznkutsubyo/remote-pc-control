"""Dedicated unit tests for TLS certificate metadata/fingerprinting and per-device token auth & revocation."""
from __future__ import annotations

import hashlib
import json
import tempfile
import threading
import unittest
from http.server import ThreadingHTTPServer
from pathlib import Path

import app
import tls_helper
from companion import Companion


class QuietHandler(app.RemoteHandler):
    def log_message(self, fmt: str, *args: object) -> None:
        pass


class TlsAndDeviceAuthTests(unittest.TestCase):
    def setUp(self) -> None:
        self.temp = tempfile.TemporaryDirectory()
        self.cfg_path = Path(self.temp.name) / "config.json"
        self.server = ThreadingHTTPServer(("127.0.0.1", 0), QuietHandler)
        self.server.pin = "884422"
        self.server.https_enabled = False
        self.server.config_path = self.cfg_path
        self.server.devices_config_path = self.cfg_path
        self.server.companion = Companion({"pin": "884422", "share_dir": self.temp.name})

    def tearDown(self) -> None:
        self.server.server_close()
        self.temp.cleanup()

    def test_device_token_hashes_only_and_revoke_all(self) -> None:
        tok_a, meta_a = app.issue_device_token(self.server, "iphone-15", "iPhone 15 Pro", "ios", "192.168.1.21")
        tok_b, meta_b = app.issue_device_token(self.server, "pixel-9", "Pixel 9", "android", "192.168.1.22")
        self.assertTrue(tok_a.startswith(app.DEVICE_TOKEN_PREFIX))
        self.assertNotEqual(tok_a, tok_b)
        self.assertEqual(meta_a["platform"], "ios")
        self.assertEqual(meta_b["platform"], "android")

        disk_text = self.cfg_path.read_text("utf-8")
        self.assertNotIn(tok_a, disk_text)
        self.assertNotIn(tok_b, disk_text)
        disk_cfg = json.loads(disk_text)
        hashes = {entry["token_hash"] for entry in disk_cfg["paired_devices"]}
        self.assertIn(hashlib.sha256(tok_a.encode("utf-8")).hexdigest(), hashes)
        self.assertIn(hashlib.sha256(tok_b.encode("utf-8")).hexdigest(), hashes)

        self.assertIsNotNone(app.verify_device_token(self.server, tok_a, "192.168.1.21"))
        self.assertIsNotNone(app.verify_device_token(self.server, tok_b, "192.168.1.22"))
        self.assertIsNone(app.verify_device_token(self.server, "pcpr_dt_invalid_token", "192.168.1.21"))

        revoked_count = app.revoke_all_paired_devices(self.server)
        self.assertEqual(revoked_count, 2)
        self.assertIsNone(app.verify_device_token(self.server, tok_a, "192.168.1.21"))
        self.assertIsNone(app.verify_device_token(self.server, tok_b, "192.168.1.22"))

    def test_tls_san_deduplication_and_filtering(self) -> None:
        entries = tls_helper._build_san_entries(["10.0.0.5", "192.168.0.10", "10.0.0.5", "bad host!", "::1"])
        self.assertIn("DNS:localhost", entries)
        self.assertIn("IP:127.0.0.1", entries)
        self.assertIn("IP:10.0.0.5", entries)
        self.assertIn("IP:192.168.0.10", entries)
        self.assertEqual(entries.count("IP:10.0.0.5"), 1)


if __name__ == "__main__":
    unittest.main()
