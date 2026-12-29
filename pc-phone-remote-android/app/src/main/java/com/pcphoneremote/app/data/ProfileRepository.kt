package com.pcphoneremote.app.data

import android.content.Context
import android.content.SharedPreferences
import com.pcphoneremote.app.RemoteClient
import com.pcphoneremote.app.RemoteWidgetProvider
import com.pcphoneremote.app.SecureProfileStore
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class ProfileRepository(context: Context) {
    companion object {
        const val PREFS = SecureProfileStore.PREFS
        const val PREF_SELECTED_PROFILE = SecureProfileStore.PREF_SELECTED_PROFILE
        const val PREF_TAB = "selected_tab"
        const val PREF_LIGHT_THEME = "light_theme"
    }

    private val appContext = context.applicationContext
    val prefs: SharedPreferences = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun loadProfiles(): List<DeviceProfileModel> {
        val out = mutableListOf<DeviceProfileModel>()
        try {
            val arr = SecureProfileStore.loadDecrypted(appContext)
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val host = item.optString("host", "").trim()
                if (host.isEmpty()) continue
                out.add(
                    DeviceProfileModel(
                        id = item.optString("id", UUID.randomUUID().toString()),
                        name = item.optString("name", "My PC").ifBlank { "My PC" },
                        host = host,
                        port = item.optString("port", "8765").ifBlank { "8765" },
                        pin = item.optString("pin", ""),
                        mac = item.optString("mac", ""),
                        tlsFingerprint = RemoteClient.normalizeFingerprint(item.optString("tls_fp", "")),
                        deviceToken = item.optString("device_token", ""),
                        e2ePublicKey = item.optString("e2e_pub", "").trim()
                    )
                )
            }
        } catch (_: Exception) {
        }
        return out
    }

    fun saveProfiles(profiles: List<DeviceProfileModel>, selectedIndex: Int) {
        val arr = JSONArray()
        for (p in profiles) {
            arr.put(
                JSONObject()
                    .put("id", p.id)
                    .put("name", p.name)
                    .put("host", p.host)
                    .put("port", p.port)
                    .put("pin", p.pin)
                    .put("mac", p.mac)
                    .put("tls_fp", p.tlsFingerprint)
                    .put("device_token", p.deviceToken)
                    .put("e2e_pub", p.e2ePublicKey)
            )
        }
        SecureProfileStore.saveProfiles(appContext, arr, selectedIndex)
        try {
            RemoteWidgetProvider.updateAllWidgets(appContext)
        } catch (_: Exception) {
        }
    }

    fun updateDeviceToken(profileId: String, token: String, clearPin: Boolean) {
        SecureProfileStore.updateDeviceToken(appContext, profileId, token, clearPin)
    }

    fun clientDeviceId(): String = SecureProfileStore.clientDeviceId(appContext)
    fun clientDeviceName(): String = SecureProfileStore.clientDeviceName()

    fun addHistory(profileId: String, label: String, ok: Boolean) {
        try {
            val prev = JSONArray(prefs.getString("history_$profileId", "[]") ?: "[]")
            val next = JSONArray()
            next.put(JSONObject().put("label", label).put("ok", ok).put("time", System.currentTimeMillis()))
            for (i in 0 until minOf(prev.length(), 19)) {
                next.put(prev.opt(i))
            }
            prefs.edit().putString("history_$profileId", next.toString()).apply()
        } catch (_: Exception) {
        }
    }

    fun getHistory(profileId: String): List<HistoryItem> {
        val out = mutableListOf<HistoryItem>()
        try {
            val arr = JSONArray(prefs.getString("history_$profileId", "[]") ?: "[]")
            for (i in 0 until minOf(arr.length(), 6)) {
                val item = arr.optJSONObject(i) ?: continue
                out.add(
                    HistoryItem(
                        label = item.optString("label", ""),
                        ok = item.optBoolean("ok", true),
                        time = item.optLong("time", 0L)
                    )
                )
            }
        } catch (_: Exception) {
        }
        return out
    }

    fun clearHistory(profileId: String) {
        prefs.edit().remove("history_$profileId").apply()
    }

    fun isTipDismissed(key: String): Boolean = prefs.getBoolean("tip_dismissed_$key", false)

    fun dismissTip(key: String) {
        prefs.edit().putBoolean("tip_dismissed_$key", true).apply()
    }

    fun resetAllTipsAndTour() {
        val edit = prefs.edit()
        for (k in listOf("remote", "studio", "transfer", "settings")) {
            edit.remove("tip_dismissed_$k")
        }
        edit.putBoolean("onboarding_tour_completed_v2", false).apply()
    }
}
