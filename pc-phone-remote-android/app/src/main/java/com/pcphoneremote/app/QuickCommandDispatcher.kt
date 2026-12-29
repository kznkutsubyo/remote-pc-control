package com.pcphoneremote.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

object QuickCommandDispatcher {
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    /** Active profile with a decrypted `pin` (kept in memory only). */
    fun activeProfile(context: Context): JSONObject? {
        val prefs = context.getSharedPreferences(SecureProfileStore.PREFS, Context.MODE_PRIVATE)
        val arr: JSONArray = SecureProfileStore.loadDecrypted(context)
        if (arr.length() == 0) return null
        val idx = prefs.getInt(SecureProfileStore.PREF_SELECTED_PROFILE, 0).coerceIn(0, arr.length() - 1)
        return arr.optJSONObject(idx)
    }

    fun send(context: Context, payload: JSONObject, successLabel: String) {
        val appCtx = context.applicationContext
        val profile = activeProfile(appCtx)
        if (profile == null) {
            mainHandler.post {
                Toast.makeText(appCtx, "PC Phone Remote: Add a PC first", Toast.LENGTH_SHORT).show()
            }
            return
        }
        val profileId = profile.optString("id", "")
        val host = profile.optString("host", "").trim()
        val port = profile.optString("port", "8765").ifBlank { "8765" }
        val pin = profile.optString("pin", "")
        val deviceToken = profile.optString("device_token", "")
        val tlsFp = profile.optString("tls_fp", "")
        val strictHttps = appCtx.getSharedPreferences(SecureProfileStore.PREFS, Context.MODE_PRIVATE)
            .getBoolean("strict_https_only", false)
        val pcName = profile.optString("name", "PC").ifBlank { "PC" }

        executor.execute {
            try {
                val listener = object : RemoteClient.TokenListener {
                    override fun onTokenIssued(token: String) {
                        SecureProfileStore.updateDeviceToken(appCtx, profileId, token, true)
                    }
                    override fun onTokenRevoked() {
                        SecureProfileStore.updateDeviceToken(appCtx, profileId, "", false)
                    }
                }
                RemoteClient(
                    host,
                    port,
                    pin,
                    tlsFp,
                    strictHttps,
                    deviceToken,
                    SecureProfileStore.clientDeviceId(appCtx),
                    SecureProfileStore.clientDeviceName(),
                    listener
                ).call(payload)
                mainHandler.post {
                    Toast.makeText(appCtx, "$pcName: $successLabel", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                mainHandler.post {
                    Toast.makeText(appCtx, "$pcName: ${e.message ?: "Error"}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}
