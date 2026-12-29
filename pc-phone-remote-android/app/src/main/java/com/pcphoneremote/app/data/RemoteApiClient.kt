package com.pcphoneremote.app.data

import com.pcphoneremote.app.RemoteClient
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/**
 * Data-layer client combining OkHttp connection pooling & TLS certificate pinning
 * with `RemoteClient` (Relay v2 E2E envelope encryption, MJPEG & streaming file I/O).
 */
class RemoteApiClient(
    val profile: DeviceProfileModel,
    strictHttpsOnly: Boolean,
    deviceId: String,
    deviceName: String,
    tokenListener: RemoteClient.TokenListener?
) {
    val delegate = RemoteClient(
        profile.host,
        profile.port,
        profile.pin,
        profile.tlsFingerprint,
        strictHttpsOnly,
        profile.deviceToken,
        profile.e2ePublicKey,
        deviceId,
        deviceName,
        tokenListener
    )

    val okHttpClient: OkHttpClient by lazy {
        buildPinnedOkHttpClient(profile.tlsFingerprint)
    }

    fun call(payload: JSONObject): JSONObject = delegate.call(payload)

    fun pingHealth(timeoutMs: Int = 1200): Boolean {
        val baseUrl = buildBaseUrl(profile)
        return try {
            val client = okHttpClient.newBuilder()
                .connectTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
                .readTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
                .build()
            val req = Request.Builder()
                .url("$baseUrl/health")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                resp.code == 200
            }
        } catch (_: Exception) {
            delegate.pingHealth(timeoutMs)
        }
    }

    fun postJsonWithOkHttp(path: String, payload: JSONObject, bearerToken: String = ""): JSONObject {
        val baseUrl = buildBaseUrl(profile)
        val body = payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        val builder = Request.Builder()
            .url("$baseUrl$path")
            .post(body)
        if (bearerToken.isNotBlank()) {
            builder.header("Authorization", "Bearer $bearerToken")
        }
        okHttpClient.newCall(builder.build()).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            return if (raw.isNotBlank()) JSONObject(raw) else JSONObject().put("status", resp.code)
        }
    }

    fun streamMjpg(
        monitor: Int,
        fps: Int,
        quality: Int,
        maxWidth: Int,
        stopFlag: AtomicBoolean,
        connOut: AtomicReference<HttpURLConnection?>,
        listener: RemoteClient.MjpgStreamListener
    ) {
        delegate.streamMjpg(monitor, fps, quality, maxWidth, stopFlag, connOut, listener)
    }

    fun uploadFileStream(
        fileName: String,
        input: InputStream,
        knownSize: Long,
        cancelFlag: AtomicBoolean,
        connOut: AtomicReference<HttpURLConnection?>,
        listener: RemoteClient.TransferProgressListener?
    ): JSONObject = delegate.uploadFileStream(fileName, input, knownSize, cancelFlag, connOut, listener)

    fun downloadFileStream(
        fileName: String,
        output: OutputStream,
        cancelFlag: AtomicBoolean,
        connOut: AtomicReference<HttpURLConnection?>,
        listener: RemoteClient.TransferProgressListener?
    ) {
        delegate.downloadFileStream(fileName, output, cancelFlag, connOut, listener)
    }

    companion object {
        fun buildBaseUrl(profile: DeviceProfileModel): String {
            val h = profile.host.trim().trimEnd('/')
            if (h.startsWith("http://", true) || h.startsWith("https://", true)) return h
            val scheme = if (profile.tlsFingerprint.isNotEmpty()) "https" else "http"
            val p = profile.port.trim().ifEmpty { "8765" }
            return "$scheme://$h:$p"
        }

        fun buildPinnedOkHttpClient(expectedFingerprint: String): OkHttpClient {
            val pinned = RemoteClient.normalizeFingerprint(expectedFingerprint)
            val builder = OkHttpClient.Builder()
                .connectTimeout(4, TimeUnit.SECONDS)
                .readTimeout(12, TimeUnit.SECONDS)
                .writeTimeout(12, TimeUnit.SECONDS)
            if (pinned.isNotEmpty()) {
                val trustManager = object : X509TrustManager {
                    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                        if (chain.isNullOrEmpty()) throw CertificateException("Empty server certificate chain")
                        val leaf = chain[0]
                        val actualHex = sha256Hex(leaf.encoded)
                        if (! MessageDigest.isEqual(actualHex.toByteArray(Charsets.US_ASCII), pinned.toByteArray(Charsets.US_ASCII))) {
                            throw RemoteClient.UntrustedCertificateException(
                                actualHex,
                                leaf.subjectX500Principal?.name ?: "",
                                true
                            )
                        }
                    }
                    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
                }
                val sslCtx = SSLContext.getInstance("TLS")
                sslCtx.init(null, arrayOf(trustManager), SecureRandom())
                builder.sslSocketFactory(sslCtx.socketFactory, trustManager)
                builder.hostnameVerifier { _, session ->
                    val peerCerts = try { session.peerCertificates } catch (_: Exception) { null }
                    val leaf = peerCerts?.firstOrNull() as? X509Certificate ?: return@hostnameVerifier false
                    val actualHex = sha256Hex(leaf.encoded)
                    MessageDigest.isEqual(actualHex.toByteArray(Charsets.US_ASCII), pinned.toByteArray(Charsets.US_ASCII))
                }
            }
            return builder.build()
        }

        private fun sha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            val sb = StringBuilder(digest.size * 2)
            for (b in digest) sb.append(String.format("%02x", b))
            return sb.toString()
        }
    }
}
