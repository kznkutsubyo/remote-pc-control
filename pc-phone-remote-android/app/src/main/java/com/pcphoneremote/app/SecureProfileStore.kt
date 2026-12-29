package com.pcphoneremote.app

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Stores saved PC profiles in SharedPreferences while keeping each server PIN encrypted
 * with a non-exportable AES-256-GCM key in AndroidKeyStore.
 *
 * Stored profile JSON contains `pin_enc` ("enc1:<iv>:<ciphertext>") and never a plaintext `pin`.
 * Legacy profiles with a plaintext `pin` are read transparently and re-encrypted on the next save.
 *
 * The key does not require user authentication, so Quick Settings tiles and the home-screen
 * widget can still send commands while the phone is unlocked in the background.
 */
object SecureProfileStore {
    const val PREFS = "pc_remote_settings"
    const val PREF_PROFILES = "device_profiles"
    const val PREF_SELECTED_PROFILE = "selected_profile"
    private const val PREF_CLIENT_DEVICE_ID = "client_device_id"

    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "pcpr_profile_pin_v1"
    private const val PREFIX = "enc1:"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val B64 = Base64.NO_WRAP
    private val AAD = "pcpr-profile-pin-v1".toByteArray(StandardCharsets.UTF_8)

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    fun encryptPin(pin: String): String {
        if (pin.isEmpty()) return ""
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(AAD)
        val ct = cipher.doFinal(pin.toByteArray(StandardCharsets.UTF_8))
        return PREFIX + Base64.encodeToString(cipher.iv, B64) + ":" + Base64.encodeToString(ct, B64)
    }

    /** Returns the plaintext PIN, or "" when the stored value cannot be decrypted (e.g. key was reset). */
    fun decryptPin(stored: String): String {
        if (stored.isEmpty() || !stored.startsWith(PREFIX)) return ""
        return try {
            val parts = stored.removePrefix(PREFIX).split(":", limit = 2)
            if (parts.size != 2) return ""
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(GCM_TAG_BITS, Base64.decode(parts[0], B64)))
            cipher.updateAAD(AAD)
            String(cipher.doFinal(Base64.decode(parts[1], B64)), StandardCharsets.UTF_8)
        } catch (_: Exception) {
            ""
        }
    }

    /** Stable per-installation phone identifier used for per-device token pairing on the PC. */
    @Synchronized
    fun clientDeviceId(context: Context): String {
        val p = prefs(context)
        val existing = p.getString(PREF_CLIENT_DEVICE_ID, "")?.trim() ?: ""
        if (existing.isNotEmpty()) return existing
        val created = "and-" + UUID.randomUUID().toString()
        p.edit().putString(PREF_CLIENT_DEVICE_ID, created).apply()
        return created
    }

    fun clientDeviceName(): String {
        val mfr = (android.os.Build.MANUFACTURER ?: "").trim()
        val mdl = (android.os.Build.MODEL ?: "").trim()
        val combined = if (mdl.startsWith(mfr, ignoreCase = true)) mdl else "$mfr $mdl".trim()
        return combined.ifEmpty { "Android Phone" }
    }

    /** Resolves the PIN of one stored profile object, accepting both encrypted and legacy plaintext values. */
    fun pinOf(item: JSONObject): String {
        val enc = item.optString("pin_enc", "")
        if (enc.isNotEmpty()) return decryptPin(enc)
        return item.optString("pin", "")
    }

    /** Resolves the per-device Bearer token of one stored profile object. */
    fun deviceTokenOf(item: JSONObject): String {
        val enc = item.optString("tok_enc", "")
        if (enc.isNotEmpty()) return decryptPin(enc)
        return item.optString("device_token", "")
    }

    /** True when the stored profiles still contain a plaintext PIN that must be migrated. */
    fun needsMigration(context: Context): Boolean {
        val arr = readRaw(context)
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            if (item.has("pin") || item.has("device_token")) return true
        }
        return false
    }

    /** Returns stored profile objects with decrypted `pin` and `device_token` fields for in-memory use only. */
    fun loadDecrypted(context: Context): JSONArray {
        val raw = readRaw(context)
        val out = JSONArray()
        for (i in 0 until raw.length()) {
            val item = raw.optJSONObject(i) ?: continue
            val copy = JSONObject(item.toString())
            copy.remove("pin_enc")
            copy.remove("tok_enc")
            copy.put("pin", pinOf(item))
            copy.put("device_token", deviceTokenOf(item))
            out.put(copy)
        }
        return out
    }

    /**
     * Persists profile objects. Any plaintext `pin` or `device_token` is encrypted with AndroidKeyStore and removed.
     * Returns the serialized string that was stored (useful for tests and diagnostics).
     */
    fun saveProfiles(context: Context, profiles: JSONArray, selectedIndex: Int): String {
        val stored = JSONArray()
        for (i in 0 until profiles.length()) {
            val item = profiles.optJSONObject(i) ?: continue
            val copy = JSONObject(item.toString())
            val pin = copy.optString("pin", "")
            val tok = copy.optString("device_token", "")
            copy.remove("pin")
            copy.remove("pin_enc")
            copy.remove("device_token")
            copy.remove("tok_enc")
            if (pin.isNotEmpty()) copy.put("pin_enc", encryptPin(pin))
            if (tok.isNotEmpty()) copy.put("tok_enc", encryptPin(tok))
            stored.put(copy)
        }
        val serialized = stored.toString()
        prefs(context).edit()
            .putString(PREF_PROFILES, serialized)
            .putInt(PREF_SELECTED_PROFILE, selectedIndex)
            .apply()
        return serialized
    }

    /** Atomically updates or clears a single profile's `device_token` (and consumes one-time `pin`) in SharedPreferences. */
    @Synchronized
    fun updateDeviceToken(context: Context, profileId: String, deviceToken: String, clearPin: Boolean) {
        if (profileId.isEmpty()) return
        val raw = readRaw(context)
        var changed = false
        for (i in 0 until raw.length()) {
            val item = raw.optJSONObject(i) ?: continue
            if (item.optString("id") == profileId) {
                item.remove("device_token")
                if (deviceToken.isEmpty()) {
                    item.remove("tok_enc")
                } else {
                    item.put("tok_enc", encryptPin(deviceToken))
                }
                if (clearPin) {
                    item.remove("pin")
                    item.remove("pin_enc")
                }
                changed = true
            }
        }
        if (changed) {
            prefs(context).edit().putString(PREF_PROFILES, raw.toString()).apply()
        }
    }

    private fun readRaw(context: Context): JSONArray =
        try {
            JSONArray(prefs(context).getString(PREF_PROFILES, "[]") ?: "[]")
        } catch (_: Exception) {
            JSONArray()
        }
}
