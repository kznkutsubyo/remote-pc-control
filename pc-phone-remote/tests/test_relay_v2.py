"""Dedicated unit & security tests for Relay v2 E2E crypto (`relay_v2_crypto.py`) and multi-PC isolation."""
from __future__ import annotations

import base64
import unittest

from relay_v2_crypto import (
    E2E_SUITE,
    aes256_gcm_decrypt,
    aes256_gcm_encrypt,
    generate_p256_keypair,
    hkdf_sha256,
    open_e2e_request,
    open_e2e_response,
    seal_e2e_request,
    seal_e2e_response,
)


class RelayV2CryptoUnitTests(unittest.TestCase):
    def test_e2e_round_trip_and_tamper_rejection(self) -> None:
        agent_priv, agent_pub_bytes = generate_p256_keypair()
        agent_pub_b64 = base64.b64encode(agent_pub_bytes).decode("ascii")

        envelope, resp_key = seal_e2e_request(
            {"action": "keyboard.type", "text": "Секретный текст E2E 🔒"},
            agent_pub_b64,
            "office-pc",
        )
        self.assertEqual(envelope["e2e"], E2E_SUITE)
        self.assertEqual(envelope["agent_id"], "office-pc")

        opened_payload, agent_resp_key, opened_agent_id = open_e2e_request(
            envelope, agent_priv, agent_pub_bytes, "office-pc"
        )
        self.assertEqual(resp_key, agent_resp_key)
        self.assertEqual(opened_agent_id, "office-pc")
        self.assertEqual(opened_payload["text"], "Секретный текст E2E 🔒")

        # Cross-agent replay must fail because agent_id is bound into HKDF info & GCM AAD
        forged_agent = dict(envelope, agent_id="wrong-pc")
        with self.assertRaises(ValueError):
            open_e2e_request(forged_agent, agent_priv, agent_pub_bytes, "wrong-pc")

        # Ciphertext bit-flip must be rejected by GCM authentication tag
        tampered = dict(envelope)
        ct_raw = bytearray(base64.b64decode(tampered["ct"]))
        ct_raw[0] ^= 0x01
        tampered["ct"] = base64.b64encode(bytes(ct_raw)).decode("ascii")
        with self.assertRaises(ValueError):
            open_e2e_request(tampered, agent_priv, agent_pub_bytes, "office-pc")

        # Response round-trip and wrong agent_id AAD rejection
        resp_env = seal_e2e_response({"ok": True, "data": {"sent": True}}, agent_resp_key, "office-pc")
        resp_body = open_e2e_response(resp_env, resp_key, "office-pc")
        self.assertEqual(resp_body, {"ok": True, "data": {"sent": True}})

        with self.assertRaises(ValueError):
            open_e2e_response(resp_env, resp_key, "wrong-pc")

    def test_hkdf_and_aes_gcm_empty_and_multiblock_payloads(self) -> None:
        key = hkdf_sha256(b"shared-secret-material", b"salt-123", b"pcpr-info", 32)
        self.assertEqual(len(key), 32)
        iv = b"\x11" * 12
        for msg in (b"", b"short", b"BlockTest-" * 333):
            sealed = aes256_gcm_encrypt(key, iv, msg, b"aad-header")
            self.assertEqual(aes256_gcm_decrypt(key, iv, sealed, b"aad-header"), msg)
            with self.assertRaises(ValueError):
                aes256_gcm_decrypt(key, iv, sealed, b"wrong-aad")


if __name__ == "__main__":
    unittest.main()
