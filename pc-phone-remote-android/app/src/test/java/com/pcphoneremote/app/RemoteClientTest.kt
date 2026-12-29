package com.pcphoneremote.app

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class RemoteClientTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `login exchanges one-time PIN for per-device Bearer token and calls api v2`() {
        server.enqueue(
            MockResponse()
                .setResponseCode(303)
                .addHeader("Location", "/")
                .addHeader("Set-Cookie", "pc_remote_session=pcpr_dt_tok123; Path=/; HttpOnly")
                .addHeader("X-Device-Token", "pcpr_dt_tok123")
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody("""{"cpu": 18, "ram": 42, "os": "windows"}""")
        )

        var issuedToken = ""
        val listener = object : RemoteClient.TokenListener {
            override fun onTokenIssued(token: String) {
                issuedToken = token
            }
            override fun onTokenRevoked() {}
        }

        val client = RemoteClient(
            "127.0.0.1",
            server.port.toString(),
            "654321",
            "",
            false,
            "",
            "dev-uuid-1",
            "Pixel Test",
            listener
        )

        val status = client.call(JSONObject().put("action", "status"))
        assertEquals("pcpr_dt_tok123", issuedToken)
        assertEquals(18, status.getInt("cpu"))

        val loginReq = server.takeRequest()
        assertEquals("/login", loginReq.path)
        assertTrue(loginReq.body.readUtf8().contains("device_id=dev-uuid-1"))

        val apiReq = server.takeRequest()
        assertEquals("/api/v2", apiReq.path)
        assertEquals("Bearer pcpr_dt_tok123", apiReq.getHeader("Authorization"))
    }

    @Test
    fun `streaming upload and download transfer binary payloads cleanly`() {
        val payloadBytes = ByteArray(128 * 1024) { (it % 251).toByte() }
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("X-PCPR-Stream", "1")
                .addHeader("Content-Type", "application/json")
                .setBody("""{"name": "clip.bin", "size": 131072}""")
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("X-PCPR-Stream", "1")
                .addHeader("Content-Length", payloadBytes.size.toString())
                .setBody(okio.Buffer().write(payloadBytes))
        )

        val client = RemoteClient(
            "127.0.0.1",
            server.port.toString(),
            "",
            "",
            false,
            "pcpr_dt_prepaired",
            "dev-uuid-2",
            "Pixel Test",
            null
        )

        val upMeta = client.uploadFileStream(
            "clip.bin",
            ByteArrayInputStream(payloadBytes),
            payloadBytes.size.toLong(),
            AtomicBoolean(false),
            AtomicReference(null),
            null
        )
        assertEquals("clip.bin", upMeta.getString("name"))

        val out = ByteArrayOutputStream()
        client.downloadFileStream(
            "clip.bin",
            out,
            AtomicBoolean(false),
            AtomicReference(null),
            null
        )
        assertArrayEquals(payloadBytes, out.toByteArray())
    }

    @Test
    fun `cleartext HTTP is blocked on public internet hosts and strict HTTPS mode`() {
        assertTrue(RemoteClient.isPrivateOrLocalHost("192.168.1.25"))
        assertTrue(RemoteClient.isPrivateOrLocalHost("100.74.12.9"))
        assertTrue(RemoteClient.isPrivateOrLocalHost("desk.local"))
        assertFalse(RemoteClient.isPrivateOrLocalHost("relay.public-cloud.example"))

        try {
            RemoteClient("http://relay.public-cloud.example:8080", "8080", "123456")
            fail("Expected public HTTP host to be rejected")
        } catch (e: Exception) {
            assertEquals("httpsRequiredPublicHost", e.message)
        }

        try {
            RemoteClient("192.168.1.25", "8765", "123456", "", true)
            // With strictHttpsOnly=true and no scheme, constructor upgrades scheme to https://
        } catch (_: Exception) {
            fail("Implicit scheme with strictHttpsOnly should upgrade to https://")
        }

        try {
            RemoteClient("http://192.168.1.25:8765", "8765", "123456", "", true)
            fail("Explicit http:// URL must be rejected when strictHttpsOnly=true")
        } catch (e: Exception) {
            assertEquals("strictHttpsBlocked", e.message)
        }
    }
}
