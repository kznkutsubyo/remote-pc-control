package com.pcphoneremote.app

import com.pcphoneremote.app.data.DeviceProfileModel
import com.pcphoneremote.app.data.RemoteApiClient
import com.pcphoneremote.app.ui.viewmodel.MainViewModel
import org.junit.Assert.*
import org.junit.Test

class UnlockCryptoAndProfileTest {
    @Test
    fun `fingerprint normalization and formatting enforce 64 hex digits`() {
        val fp = "AA:BB:CC:DD:" + "11".repeat(28)
        val norm = RemoteClient.normalizeFingerprint(fp)
        assertEquals(64, norm.length)
        assertTrue(norm.startsWith("aabbccdd1111"))
        assertTrue(RemoteClient.formatFingerprint(norm).startsWith("AABB:CCDD:1111"))
        assertEquals("", RemoteClient.normalizeFingerprint("deadbeef"))
    }

    @Test
    fun `parseAddProfilePayload parses pcphone deep link and HTTPS PWA URLs`() {
        val fp = "ef".repeat(32)
        val parsedDeepLink = MainViewModel.parseAddProfilePayload(
            "pcphone://add?name=Home+PC&host=192.168.1.50&port=8765&pin=998877&mac=AA:BB:CC:DD:EE:FF&tls_fp=$fp&e2e_pub=PUBKEY123"
        )
        assertEquals("Home PC", parsedDeepLink.getString("name"))
        assertEquals("192.168.1.50", parsedDeepLink.getString("host"))
        assertEquals("8765", parsedDeepLink.getString("port"))
        assertEquals("998877", parsedDeepLink.getString("pin"))
        assertEquals("AA:BB:CC:DD:EE:FF", parsedDeepLink.getString("mac"))
        assertEquals(fp, parsedDeepLink.getString("tls_fp"))
        assertEquals("PUBKEY123", parsedDeepLink.getString("e2e_pub"))

        val parsedHttps = MainViewModel.parseAddProfilePayload(
            "https://relay.example.com:8443/pc/office-pc?pin=445566&e2e_pub=E2EKEY"
        )
        assertEquals("https://relay.example.com:8443", parsedHttps.getString("host"))
        assertEquals("445566", parsedHttps.getString("pin"))
        assertEquals("E2EKEY", parsedHttps.getString("e2e_pub"))
    }

    @Test
    fun `DeviceProfileModel and RemoteApiClient derive HTTPS endpoints from fingerprint`() {
        val fp = "0a".repeat(32)
        val profile = DeviceProfileModel(
            name = "Desk",
            host = "192.168.0.88",
            port = "8765",
            tlsFingerprint = fp
        )
        assertTrue(profile.isHttps)
        assertEquals("https://192.168.0.88:8765", RemoteApiClient.buildBaseUrl(profile))
    }
}
