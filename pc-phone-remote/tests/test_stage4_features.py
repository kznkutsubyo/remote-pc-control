"""Stage 4 integration and unit tests: audit feed, verified scripts, deck CRUD, display profiles, presenter laser, touchpad gestures, and audio streaming."""
from __future__ import annotations

import base64
import json
import struct
import sys
import tempfile
import threading
import unittest
import urllib.error
import urllib.request
from http.server import ThreadingHTTPServer
from pathlib import Path
from unittest import mock

APP_DIR = Path(__file__).resolve().parent.parent
if str(APP_DIR) not in sys.path:
    sys.path.insert(0, str(APP_DIR))

import app as server_app
import audio_stream
import companion
import presenter_overlay


class Stage4FeaturesTests(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.cfg_dir = Path(self.tmp.name)
        self.cfg_path = self.cfg_dir / "config.json"
        self.share_dir = self.cfg_dir / "shared"
        self.share_dir.mkdir(parents=True, exist_ok=True)
        self.cfg_data = {
            "pin": "87654321",
            "share_dir": str(self.share_dir),
            "custom_buttons": [
                {"id": "existing_app", "label": "Notepad", "icon": "N", "kind": "app", "target": "notepad.exe"},
            ],
            "scripts_catalog": [
                {
                    "id": "echo_ok",
                    "name": "Echo Test",
                    "description": "Prints hello",
                    "command": f'"{sys.executable}" -c "print(\'STAGE4_OK\')"' if server_app.os.name != "nt" else "Write-Output STAGE4_OK",
                    "timeout_sec": 10,
                    "require_confirm": True,
                }
            ],
        }
        self.cfg_path.write_text(json.dumps(self.cfg_data), "utf-8")
        self.comp = companion.Companion(dict(self.cfg_data), command_runner=lambda _c: None, config_path=self.cfg_path)

    def tearDown(self) -> None:
        audio_stream._PCM_SOURCE_OVERRIDE = None
        audio_stream._MIC_WRITE_OVERRIDE = None
        presenter_overlay._LASER_BACKEND_HOOK = None
        self.tmp.cleanup()

    def test_audit_log_ring_buffer_and_clear(self) -> None:
        self.comp.dispatch({"action": "command", "command": "lock"}, client_meta={"actor": "Pixel 9", "platform": "android", "ip": "192.168.1.42"})
        listed = self.comp.dispatch({"action": "audit.list", "limit": 10})
        self.assertTrue(listed["ok"])
        self.assertGreaterEqual(len(listed["events"]), 1)
        ev = listed["events"][0]
        self.assertEqual(ev["action"], "command.lock")
        self.assertEqual(ev["actor"], "Pixel 9")
        self.assertEqual(ev["platform"], "android")
        cleared = self.comp.dispatch({"action": "audit.clear"})
        self.assertGreaterEqual(cleared["cleared"], 1)
        self.assertEqual(self.comp.dispatch({"action": "audit.list"})["events"], [])

    def test_verified_scripts_confirmation_and_execution(self) -> None:
        listing = self.comp.dispatch({"action": "scripts.list"})
        self.assertEqual(len(listing["scripts"]), 1)
        self.assertNotIn("command", listing["scripts"][0])

        with self.assertRaises(companion.FeatureError) as cm_unconf:
            self.comp.dispatch({"action": "scripts.run", "id": "echo_ok", "confirmed": False})
        self.assertEqual(cm_unconf.exception.status, 409)

        with self.assertRaises(companion.FeatureError) as cm_miss:
            self.comp.dispatch({"action": "scripts.run", "id": "missing_id", "confirmed": True})
        self.assertEqual(cm_miss.exception.status, 404)

        res = self.comp.dispatch({"action": "scripts.run", "id": "echo_ok", "confirmed": True}, client_meta={"actor": "iPhone"})
        self.assertTrue(res["ok"])
        self.assertEqual(res["exit_code"], 0)
        self.assertIn("STAGE4_OK", res["stdout"])

    def test_deck_custom_save_delete_and_app_guard(self) -> None:
        # Reject new remote `app` button creation
        with self.assertRaises(companion.FeatureError) as cm:
            self.comp.dispatch({
                "action": "deck.custom_save",
                "button": {"label": "Bad", "kind": "app", "target": "cmd.exe"},
            })
        self.assertEqual(cm.exception.status, 403)

        # Allow creating a hotkey button
        saved = self.comp.dispatch({
            "action": "deck.custom_save",
            "button": {"id": "hk_f5", "label": "Reload", "kind": "hotkey", "target": "f5"},
        })
        self.assertTrue(saved["ok"])
        ids = {b["id"] for b in saved["buttons"]}
        self.assertIn("hk_f5", ids)
        self.assertIn("existing_app", ids)

        # Allow updating label on existing app button with same target
        upd = self.comp.dispatch({
            "action": "deck.custom_save",
            "button": {"id": "existing_app", "label": "Notes", "kind": "app", "target": "notepad.exe"},
        })
        note_btn = next(b for b in upd["buttons"] if b["id"] == "existing_app")
        self.assertEqual(note_btn["label"], "Notes")

        # Delete custom button
        deleted = self.comp.dispatch({"action": "deck.custom_delete", "id": "hk_f5"})
        self.assertTrue(deleted["ok"])
        self.assertNotIn("hk_f5", {b["id"] for b in deleted["buttons"]})

    def test_display_profiles_night_light_and_modes_mocked(self) -> None:
        with mock.patch("companion.set_monitor_profile", return_value={"ok": True, "profile": "extend"}), \
             mock.patch("companion.set_night_light", return_value={"ok": True, "enabled": True, "warmth": 70, "method": "gamma"}), \
             mock.patch("companion.list_display_modes", return_value={"ok": True, "width": 1920, "height": 1080, "current_hz": 60, "rates": [60, 144]}), \
             mock.patch("companion.set_display_refresh_rate", return_value={"ok": True, "current_hz": 144}):
            self.assertEqual(self.comp.dispatch({"action": "display.set_profile", "profile": "extend"})["profile"], "extend")
            self.assertTrue(self.comp.dispatch({"action": "display.night_light", "enabled": True, "warmth": 70})["enabled"])
            self.assertEqual(self.comp.dispatch({"action": "display.modes"})["rates"], [60, 144])
            self.assertEqual(self.comp.dispatch({"action": "display.set_refresh_rate", "hz": 144})["current_hz"], 144)

    def test_presenter_laser_and_audio_stream_endpoints(self) -> None:
        calls: list[tuple[bool, float, float, int]] = []
        presenter_overlay._LASER_BACKEND_HOOK = lambda a, x, y, m: calls.append((a, x, y, m)) or {"ok": True, "active": a}
        with mock.patch.object(self.comp, "session_locked", return_value=False):
            r = self.comp.dispatch({"action": "presenter.laser", "active": True, "nx": 0.25, "ny": 0.75, "monitor": 0})
            self.assertTrue(r["active"])
        self.assertEqual(calls, [(True, 0.25, 0.75, 0)])

        info = self.comp.dispatch({"action": "audio.stream_info"})
        self.assertTrue(info["ok"])
        self.assertEqual(info["format"], "s16le")

        # Streaming WAV header verification
        hdr = audio_stream.build_streaming_wav_header(24000, 1, 16)
        self.assertEqual(len(hdr), 44)
        self.assertEqual(hdr[:4], b"RIFF")
        self.assertEqual(hdr[8:12], b"WAVE")

        # HTTP endpoint tests
        server = ThreadingHTTPServer(("127.0.0.1", 0), server_app.RemoteHandler)
        server.pin = "87654321"
        server.https_enabled = False
        server.config_path = self.cfg_path
        server.devices_config_path = self.cfg_path
        server.companion = self.comp
        port = server.server_address[1]
        t = threading.Thread(target=server.serve_forever, daemon=True)
        t.start()
        try:
            # Pair a device token
            tok, _ = server_app.issue_device_token(server, "test-s4-dev", "Test Phone", "android", "127.0.0.1")
            auth_hdr = {"Authorization": f"Bearer {tok}"}

            # Test GET /api/audio/stream?max_chunks=2
            fake_pcm = struct.pack("<4h", 0, 1000, -1000, 500)
            audio_stream._PCM_SOURCE_OVERRIDE = lambda sr, ch, ms, stop: iter([fake_pcm, fake_pcm])
            req_s = urllib.request.Request(f"http://127.0.0.1:{port}/api/audio/stream?rate=24000&channels=1&max_chunks=2", headers=auth_hdr)
            with urllib.request.urlopen(req_s, timeout=5) as resp:
                self.assertEqual(resp.status, 200)
                self.assertEqual(resp.headers.get("Content-Type"), "audio/wav")
                body = resp.read()
                self.assertEqual(body[:4], b"RIFF")
                self.assertEqual(body[44:], fake_pcm * 2)

            # Test POST /api/audio/mic & audio.mic_chunk
            received_chunks: list[tuple[bytes, int, int]] = []
            audio_stream._MIC_WRITE_OVERRIDE = lambda raw, sr, ch: received_chunks.append((raw, sr, ch)) or {"ok": True, "bytes": len(raw)}
            req_m = urllib.request.Request(
                f"http://127.0.0.1:{port}/api/audio/mic?rate=16000&channels=1",
                data=fake_pcm,
                method="POST",
                headers={**auth_hdr, "Content-Type": "application/octet-stream"},
            )
            with urllib.request.urlopen(req_m, timeout=5) as resp:
                self.assertEqual(resp.status, 200)
            self.assertEqual(len(received_chunks), 1)
            self.assertEqual(received_chunks[0][0], fake_pcm)

            rpc_res = self.comp.dispatch({
                "action": "audio.mic_chunk",
                "rate": 16000,
                "channels": 1,
                "pcm_b64": base64.b64encode(fake_pcm).decode("ascii"),
            })
            self.assertTrue(rpc_res["ok"])
            self.assertEqual(len(received_chunks), 2)
        finally:
            server.shutdown()
            server.server_close()


if __name__ == "__main__":
    unittest.main()
