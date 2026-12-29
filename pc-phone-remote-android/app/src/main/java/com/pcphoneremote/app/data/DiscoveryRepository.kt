package com.pcphoneremote.app.data

import android.content.Context
import com.pcphoneremote.app.UnlockCrypto

class DiscoveryRepository(context: Context) {
    private val appContext = context.applicationContext

    fun discoverLocalPcs(timeoutMs: Int = 1800): List<UnlockCrypto.DiscoveredPc> {
        return UnlockCrypto.discoverLocalPcs(timeoutMs, appContext)
    }

    fun sendMagicPacket(mac: String, targetHost: String, lang: String) {
        UnlockCrypto.sendDirectMagicPacket(mac, targetHost, lang)
    }
}
