package com.pcphoneremote.wear

import android.content.Context
import android.os.Bundle
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.security.KeyStore
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private object WearVault {
    private const val ALIAS = "pcpr_wear_secret_v1"
    private const val PREF = "pcpr_wear_prefs"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private fun encrypt(plain: String): String {
        if (plain.isEmpty()) return ""
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val ct = c.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(c.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(ct, Base64.NO_WRAP)
    }

    private fun decrypt(enc: String): String {
        if (enc.isEmpty() || !enc.contains(":")) return ""
        return try {
            val parts = enc.split(":", limit = 2)
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val ct = Base64.decode(parts[1], Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            String(c.doFinal(ct), Charsets.UTF_8)
        } catch (_: Exception) { "" }
    }

    fun save(ctx: Context, host: String, port: String, tokenOrPin: String, mac: String) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putString("host", host.trim())
            .putString("port", port.trim().ifEmpty { "8765" })
            .putString("mac", mac.trim())
            .putString("secret_enc", encrypt(tokenOrPin.trim()))
            .apply()
    }

    fun loadHost(ctx: Context): String = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("host", "") ?: ""
    fun loadPort(ctx: Context): String = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("port", "8765") ?: "8765"
    fun loadMac(ctx: Context): String = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("mac", "") ?: ""
    fun loadSecret(ctx: Context): String = decrypt(ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("secret_enc", "") ?: "")
    fun deviceId(ctx: Context): String {
        val sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        return sp.getString("dev_id", null) ?: ("wear-" + UUID.randomUUID().toString()).also {
            sp.edit().putString("dev_id", it).apply()
        }
    }
}

class WearMainActivity : ComponentActivity() {
    private val http = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFF6D5EF6),
                    background = Color(0xFF08090D),
                    surface = Color(0xFF121420),
                    onBackground = Color(0xFFF4F6FC),
                    onSurface = Color(0xFFF4F6FC)
                )
            ) {
                WearRemoteScreen()
            }
        }
    }

    private fun baseUrl(host: String, port: String): String {
        val h = host.trim().trimEnd('/')
        return if (h.startsWith("http://") || h.startsWith("https://")) h else "http://$h:${port.ifEmpty { "8765" }}"
    }

    private fun sendAction(payload: JSONObject, onResult: (String) -> Unit) {
        val host = WearVault.loadHost(this)
        val port = WearVault.loadPort(this)
        val secret = WearVault.loadSecret(this)
        if (host.isEmpty()) {
            onResult("Set PC IP first")
            return
        }
        Thread {
            try {
                val base = baseUrl(host, port)
                var token = if (secret.startsWith("pcpr_dt_")) secret else ""
                if (token.isEmpty() && secret.isNotEmpty()) {
                    val form = FormBody.Builder()
                        .add("pin", secret)
                        .add("device_id", WearVault.deviceId(this))
                        .add("device_name", "Wear OS Watch")
                        .add("platform", "wearos")
                        .build()
                    val loginReq = Request.Builder().url("$base/login").post(form).build()
                    http.newCall(loginReq).execute().use { resp ->
                        val issued = resp.header("X-Device-Token") ?: ""
                        if (issued.isNotEmpty()) {
                            token = issued
                            WearVault.save(this, host, port, issued, WearVault.loadMac(this))
                        }
                    }
                }
                val reqBuilder = Request.Builder()
                    .url("$base/api/v2")
                    .post(payload.toString().toRequestBody("application/json".toMediaType()))
                if (token.isNotEmpty()) reqBuilder.header("Authorization", "Bearer $token")
                http.newCall(reqBuilder.build()).execute().use { resp ->
                    runOnUiThread { onResult(if (resp.isSuccessful) "Done" else "HTTP ${resp.code}") }
                }
            } catch (e: Exception) {
                runOnUiThread { onResult(e.message ?: "Offline") }
            }
        }.start()
    }

    private fun sendWol(onResult: (String) -> Unit) {
        val mac = WearVault.loadMac(this).replace(Regex("[^0-9A-Fa-f]"), "")
        if (mac.length != 12) {
            sendAction(JSONObject().put("action", "wol.wake"), onResult)
            return
        }
        Thread {
            try {
                val hw = ByteArray(6) { mac.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
                val pkt = ByteArray(102)
                for (i in 0..5) pkt[i] = 0xFF.toByte()
                for (i in 0..15) System.arraycopy(hw, 0, pkt, 6 + i * 6, 6)
                DatagramSocket().use { s ->
                    s.broadcast = true
                    s.send(DatagramPacket(pkt, pkt.size, InetAddress.getByName("255.255.255.255"), 9))
                }
                runOnUiThread { onResult("WoL sent") }
            } catch (e: Exception) {
                runOnUiThread { onResult(e.message ?: "WoL error") }
            }
        }.start()
    }

    @Composable
    private fun WearRemoteScreen() {
        var status by remember { mutableStateOf("PC Remote") }
        var editing by remember { mutableStateOf(WearVault.loadHost(this).isEmpty()) }
        var host by remember { mutableStateOf(WearVault.loadHost(this)) }
        var port by remember { mutableStateOf(WearVault.loadPort(this)) }
        var secret by remember { mutableStateOf("") }
        var mac by remember { mutableStateOf(WearVault.loadMac(this)) }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF08090D)),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 28.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            item(key = "header") {
                Text(status, color = Color(0xFF5EEAD4), fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
            if (editing) {
                item(key = "cfg") {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(value = host, onValueChange = { host = it }, label = { Text("PC IP", fontSize = 11.sp) }, singleLine = true)
                        OutlinedTextField(value = port, onValueChange = { port = it }, label = { Text("Port", fontSize = 11.sp) }, singleLine = true)
                        OutlinedTextField(
                            value = secret,
                            onValueChange = { secret = it },
                            label = { Text("PIN / Token", fontSize = 11.sp) },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true
                        )
                        OutlinedTextField(value = mac, onValueChange = { mac = it }, label = { Text("MAC (WoL)", fontSize = 11.sp) }, singleLine = true)
                        Button(
                            onClick = {
                                WearVault.save(this@WearMainActivity, host, port, secret.ifEmpty { WearVault.loadSecret(this@WearMainActivity) }, mac)
                                editing = false
                                status = "Saved"
                            },
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 44.dp),
                            shape = RoundedCornerShape(999.dp)
                        ) { Text("Save") }
                    }
                }
            } else {
                item(key = "lock") {
                    Button(
                        onClick = { sendAction(JSONObject().put("action", "command").put("command", "lock")) { status = it } },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF6D5EF6)),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 44.dp)
                    ) { Text("Lock PC", color = Color.White, fontWeight = FontWeight.Bold) }
                }
                item(key = "play") {
                    Button(
                        onClick = { sendAction(JSONObject().put("action", "media").put("key", "play_pause")) { status = it } },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1A1D2E)),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 44.dp)
                    ) { Text("Play / Pause", color = Color(0xFFF4F6FC)) }
                }
                item(key = "vol_row") {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            onClick = { sendAction(JSONObject().put("action", "media").put("key", "volume_down")) { status = it } },
                            border = BorderStroke(1.dp, Color(0xFF2B2F45)),
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 44.dp),
                            contentPadding = PaddingValues(0.dp)
                        ) { Text("-", color = Color(0xFFF4F6FC), fontWeight = FontWeight.Bold) }
                        OutlinedButton(
                            onClick = { sendAction(JSONObject().put("action", "media").put("key", "mute")) { status = it } },
                            border = BorderStroke(1.dp, Color(0xFF2B2F45)),
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 44.dp),
                            contentPadding = PaddingValues(0.dp)
                        ) { Text("M", color = Color(0xFFFB7185), fontWeight = FontWeight.Bold) }
                        OutlinedButton(
                            onClick = { sendAction(JSONObject().put("action", "media").put("key", "volume_up")) { status = it } },
                            border = BorderStroke(1.dp, Color(0xFF2B2F45)),
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 44.dp),
                            contentPadding = PaddingValues(0.dp)
                        ) { Text("+", color = Color(0xFFF4F6FC), fontWeight = FontWeight.Bold) }
                    }
                }
                item(key = "wol") {
                    OutlinedButton(
                        onClick = { sendWol { status = it } },
                        border = BorderStroke(1.dp, Color(0xFF5EEAD4)),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 44.dp)
                    ) { Text("Wake PC", color = Color(0xFF5EEAD4)) }
                }
                item(key = "setup") {
                    TextButton(onClick = { editing = true }) {
                        Text("Settings", color = Color(0xFF98A1BD), fontSize = 11.sp)
                    }
                }
            }
        }
    }
}
