package com.pcphoneremote.app;

import org.json.JSONObject;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

/** A client is bound to one immutable device snapshot, including its session and optional TLS pin. */
public final class RemoteClient {
    public static final int FILE_LIMIT = 8 * 1024 * 1024;
    public static final long STREAM_FILE_LIMIT = 2L * 1024L * 1024L * 1024L;
    private static final String E2E_SUITE = "v2-p256-gcm";
    private final String base;
    private final String relayAgentId;
    private final boolean isRelayMultiPcPath;
    private final String pin;
    private final String expectedTlsFp;
    private final SSLSocketFactory pinnedSslFactory;
    private final String clientDeviceId;
    private final String clientDeviceName;
    private final TokenListener tokenListener;
    private String e2ePublicKeyB64;
    private boolean e2eProbed;
    private String deviceToken;
    private String cookie;

    public interface TokenListener {
        void onTokenIssued(String token);
        void onTokenRevoked();
        default void onE2eKeyDiscovered(String e2ePubB64) {}
    }

    public interface MjpgStreamListener {
        void onMonitorsHeader(String monitorsJson);
        void onFrame(byte[] jpegBytes);
    }

    public interface TransferProgressListener {
        void onProgress(long transferredBytes, long totalBytes);
    }

    /** Raised when an HTTPS server presents a self-signed or mismatched certificate requiring user TOFU confirmation. */
    public static final class UntrustedCertificateException extends SSLHandshakeException {
        public final String sha256;
        public final String subject;
        public final boolean pinMismatch;

        public UntrustedCertificateException(String sha256, String subject, boolean pinMismatch) {
            super(pinMismatch ? "tofuPinMismatchTitle" : "tofuTitle");
            this.sha256 = sha256;
            this.subject = subject != null ? subject : "";
            this.pinMismatch = pinMismatch;
        }
    }

    public RemoteClient(String host, String port, String pin) throws Exception {
        this(host, port, pin, "", false, "", "", "", null);
    }

    public RemoteClient(String host, String port, String pin, String tlsFingerprint) throws Exception {
        this(host, port, pin, tlsFingerprint, false, "", "", "", null);
    }

    public RemoteClient(String host, String port, String pin, String tlsFingerprint, boolean strictHttpsOnly) throws Exception {
        this(host, port, pin, tlsFingerprint, strictHttpsOnly, "", "", "", null);
    }

    public RemoteClient(
        String host,
        String port,
        String pin,
        String tlsFingerprint,
        boolean strictHttpsOnly,
        String deviceToken,
        String clientDeviceId,
        String clientDeviceName,
        TokenListener tokenListener
    ) throws Exception {
        this(host, port, pin, tlsFingerprint, strictHttpsOnly, deviceToken, "", clientDeviceId, clientDeviceName, tokenListener);
    }

    public RemoteClient(
        String host,
        String port,
        String pin,
        String tlsFingerprint,
        boolean strictHttpsOnly,
        String deviceToken,
        String e2ePublicKeyB64,
        String clientDeviceId,
        String clientDeviceName,
        TokenListener tokenListener
    ) throws Exception {
        String address = host.trim();
        if (address.isEmpty()) throw new Exception("missingHost");
        if (!address.startsWith("http://") && !address.startsWith("https://")) {
            if (address.contains(":") && !address.startsWith("[")) address = "[" + address + "]";
            String scheme = (!normalizeFingerprint(tlsFingerprint).isEmpty() || strictHttpsOnly) ? "https://" : "http://";
            address = scheme + address + ":" + (port.isEmpty() ? "8765" : port);
        }
        URL parsed = new URL(address);
        if (parsed.getHost().isEmpty() || parsed.getUserInfo() != null || parsed.getQuery() != null || parsed.getRef() != null)
            throw new Exception("invalidAddress");
        if ("http".equalsIgnoreCase(parsed.getProtocol())) {
            if (strictHttpsOnly) throw new Exception("strictHttpsBlocked");
            if (!isPrivateOrLocalHost(parsed.getHost())) throw new Exception("httpsRequiredPublicHost");
        }
        this.base = address.replaceAll("/+$", "");
        String pathPart = parsed.getPath() != null ? parsed.getPath().replaceAll("/+$", "") : "";
        if (pathPart.startsWith("/pc/") && pathPart.length() > 4) {
            String sub = pathPart.substring(4);
            int sl = sub.indexOf('/');
            this.relayAgentId = sl >= 0 ? sub.substring(0, sl) : sub;
            this.isRelayMultiPcPath = true;
        } else {
            this.relayAgentId = "default";
            this.isRelayMultiPcPath = false;
        }
        this.pin = pin != null ? pin : "";
        this.expectedTlsFp = normalizeFingerprint(tlsFingerprint);
        this.deviceToken = deviceToken != null ? deviceToken.trim() : "";
        this.e2ePublicKeyB64 = e2ePublicKeyB64 != null ? e2ePublicKeyB64.trim() : "";
        this.clientDeviceId = clientDeviceId != null ? clientDeviceId.trim() : "";
        this.clientDeviceName = clientDeviceName != null ? clientDeviceName.trim() : "";
        this.tokenListener = tokenListener;
        this.pinnedSslFactory = "https".equalsIgnoreCase(parsed.getProtocol())
            ? buildSslSocketFactory(this.expectedTlsFp)
            : null;
    }

    public static String normalizeFingerprint(String raw) {
        if (raw == null) return "";
        StringBuilder sb = new StringBuilder(64);
        for (int i = 0; i < raw.length(); i++) {
            char c = Character.toLowerCase(raw.charAt(i));
            if ((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f')) sb.append(c);
        }
        return sb.length() == 64 ? sb.toString() : "";
    }

    public static String formatFingerprint(String hex64) {
        String clean = normalizeFingerprint(hex64);
        if (clean.isEmpty()) return hex64 != null ? hex64 : "";
        StringBuilder out = new StringBuilder(80);
        for (int i = 0; i < clean.length(); i += 4) {
            if (i > 0) out.append(':');
            out.append(clean, i, Math.min(clean.length(), i + 4));
        }
        return out.toString().toUpperCase(Locale.ROOT);
    }

    public static String sha256Hex(byte[] data) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(data);
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    /** Allow cleartext HTTP only on loopback, RFC1918, link-local, Tailscale/CGNAT, ULA IPv6, and local mDNS/unqualified LAN names. */
    public static boolean isPrivateOrLocalHost(String rawHost) {
        if (rawHost == null) return false;
        String h = rawHost.trim().toLowerCase(Locale.ROOT);
        if (h.startsWith("[") && h.endsWith("]")) h = h.substring(1, h.length() - 1);
        if (h.isEmpty()) return false;
        if ("localhost".equals(h) || "::1".equals(h) || h.endsWith(".local") || h.endsWith(".lan") || h.endsWith(".home") || h.endsWith(".arpa"))
            return true;
        if (h.startsWith("fe80:") || h.startsWith("fc") || h.startsWith("fd"))
            return true;
        String[] parts = h.split("\\.");
        if (parts.length == 4) {
            try {
                int a = Integer.parseInt(parts[0]);
                int b = Integer.parseInt(parts[1]);
                int c = Integer.parseInt(parts[2]);
                int d = Integer.parseInt(parts[3]);
                if ((a | b | c | d) < 0 || a > 255 || b > 255 || c > 255 || d > 255) return false;
                if (a == 127 || a == 10) return true;
                if (a == 192 && b == 168) return true;
                if (a == 172 && b >= 16 && b <= 31) return true;
                if (a == 169 && b == 254) return true;
                if (a == 100 && b >= 64 && b <= 127) return true;
                return false;
            } catch (NumberFormatException ignored) {
                // Non-numeric 4-label hostname falls through
            }
        }
        // Single-label unqualified NetBIOS/LAN hostnames (no dots, no colons)
        return !h.contains(".") && !h.contains(":");
    }

    private static X509TrustManager systemTrustManager() throws Exception {
        TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init((KeyStore) null);
        for (TrustManager tm : tmf.getTrustManagers()) {
            if (tm instanceof X509TrustManager) return (X509TrustManager) tm;
        }
        throw new IllegalStateException("No system X509TrustManager");
    }

    private static SSLSocketFactory buildSslSocketFactory(final String expectedFp) throws Exception {
        final X509TrustManager sysTm = systemTrustManager();
        TrustManager pinningTm = new X509TrustManager() {
            @Override
            public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
                sysTm.checkClientTrusted(chain, authType);
            }

            @Override
            public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
                if (chain == null || chain.length == 0) {
                    throw new CertificateException("Empty server certificate chain");
                }
                String leafFp;
                try {
                    leafFp = sha256Hex(chain[0].getEncoded());
                } catch (Exception e) {
                    throw new CertificateException("Failed to hash server certificate", e);
                }
                String subj = chain[0].getSubjectX500Principal() != null
                    ? chain[0].getSubjectX500Principal().getName()
                    : "";

                if (!expectedFp.isEmpty()) {
                    if (MessageDigest.isEqual(
                        leafFp.getBytes(StandardCharsets.UTF_8),
                        expectedFp.getBytes(StandardCharsets.UTF_8)
                    )) {
                        return;
                    }
                    UntrustedCertificateException mismatch = new UntrustedCertificateException(leafFp, subj, true);
                    throw new CertificateException(mismatch.getMessage(), mismatch);
                }

                try {
                    sysTm.checkServerTrusted(chain, authType);
                } catch (CertificateException untrusted) {
                    UntrustedCertificateException tofu = new UntrustedCertificateException(leafFp, subj, false);
                    throw new CertificateException(tofu.getMessage(), tofu);
                }
            }

            @Override
            public X509Certificate[] getAcceptedIssuers() {
                return sysTm.getAcceptedIssuers();
            }
        };
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(null, new TrustManager[]{pinningTm}, new SecureRandom());
        return ctx.getSocketFactory();
    }

    /** Discovery-only HTTPS probe that inspects `/api/discover` and validates `tls_sha256` against the live peer cert. */
    public static JSONObject probeHttpsDiscover(String httpsUrl, int connectTimeoutMs, int readTimeoutMs) {
        HttpsURLConnection conn = null;
        try {
            TrustManager probeTm = new X509TrustManager() {
                @Override public void checkClientTrusted(X509Certificate[] c, String a) {}
                @Override public void checkServerTrusted(X509Certificate[] c, String a) throws CertificateException {
                    if (c == null || c.length == 0) throw new CertificateException("No cert");
                }
                @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
            };
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, new TrustManager[]{probeTm}, new SecureRandom());
            conn = (HttpsURLConnection) new URL(httpsUrl).openConnection();
            conn.setSSLSocketFactory(ctx.getSocketFactory());
            conn.setHostnameVerifier((h, s) -> true);
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(connectTimeoutMs);
            conn.setReadTimeout(readTimeoutMs);
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) return null;
            Certificate[] certs = conn.getServerCertificates();
            if (certs == null || certs.length == 0) return null;
            String liveFp = sha256Hex(certs[0].getEncoded());
            String text = new String(readLimited(conn.getInputStream(), 65536), StandardCharsets.UTF_8);
            JSONObject json = new JSONObject(text);
            String declaredFp = normalizeFingerprint(json.optString("tls_sha256", ""));
            if (!declaredFp.isEmpty() && !declaredFp.equals(liveFp)) return null;
            json.put("https", true);
            json.put("tls_sha256", liveFp);
            return json;
        } catch (Exception ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static Exception unwrapSslException(Exception err) {
        Throwable cur = err;
        while (cur != null) {
            if (cur instanceof UntrustedCertificateException) {
                return (UntrustedCertificateException) cur;
            }
            cur = cur.getCause();
        }
        return err;
    }

    public JSONObject call(JSONObject payload) throws Exception {
        try {
            if ((deviceToken == null || deviceToken.isEmpty()) && cookie == null) login();
            if (e2ePublicKeyB64.isEmpty() && isRelayMultiPcPath && !e2eProbed) {
                probeRelayE2eKey();
            }
            return request(payload, true);
        } catch (Exception e) {
            throw unwrapSslException(e);
        }
    }

    private void probeRelayE2eKey() {
        e2eProbed = true;
        HttpURLConnection conn = null;
        try {
            conn = connectMethod("/api/e2e", "GET", 6000);
            if (deviceToken != null && !deviceToken.isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + deviceToken);
            } else if (cookie != null) {
                conn.setRequestProperty("Cookie", cookie);
            }
            if (conn.getResponseCode() == 200) {
                String txt = new String(readLimited(conn.getInputStream(), 16384), StandardCharsets.UTF_8);
                JSONObject info = new JSONObject(txt);
                String pub = info.optString("e2e_pub", "").trim();
                if (!pub.isEmpty()) {
                    byte[] raw = android.util.Base64.decode(pub, android.util.Base64.DEFAULT);
                    if (raw.length == 65 && raw[0] == 0x04) {
                        e2ePublicKeyB64 = pub;
                        if (tokenListener != null) tokenListener.onE2eKeyDiscovered(pub);
                    }
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static byte[] bigIntTo32(BigInteger v) {
        byte[] raw = v.toByteArray();
        byte[] out = new byte[32];
        int srcPos = Math.max(0, raw.length - 32);
        int len = Math.min(32, raw.length);
        System.arraycopy(raw, srcPos, out, 32 - len, len);
        return out;
    }

    private static byte[] encodeUncompressedPoint(ECPublicKey key) {
        ECPoint w = key.getW();
        byte[] out = new byte[65];
        out[0] = 0x04;
        System.arraycopy(bigIntTo32(w.getAffineX()), 0, out, 1, 32);
        System.arraycopy(bigIntTo32(w.getAffineY()), 0, out, 33, 32);
        return out;
    }

    private static PublicKey decodeSec1PublicKey(byte[] pub65) throws Exception {
        if (pub65 == null || pub65.length != 65 || pub65[0] != 0x04) {
            throw new IllegalArgumentException("Invalid P-256 E2E public key");
        }
        BigInteger x = new BigInteger(1, Arrays.copyOfRange(pub65, 1, 33));
        BigInteger y = new BigInteger(1, Arrays.copyOfRange(pub65, 33, 65));
        AlgorithmParameters params = AlgorithmParameters.getInstance("EC");
        params.init(new ECGenParameterSpec("secp256r1"));
        ECParameterSpec spec = params.getParameterSpec(ECParameterSpec.class);
        return KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(new ECPoint(x, y), spec));
    }

    private static byte[] hkdfSha256(byte[] ikm, byte[] salt, byte[] info, int len) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(salt != null && salt.length > 0 ? salt : new byte[32], "HmacSHA256"));
        byte[] prk = mac.doFinal(ikm);
        byte[] okm = new byte[len];
        byte[] prev = new byte[0];
        int offset = 0;
        int counter = 1;
        while (offset < len) {
            mac.init(new SecretKeySpec(prk, "HmacSHA256"));
            mac.update(prev);
            mac.update(info);
            mac.update((byte) counter);
            prev = mac.doFinal();
            int copy = Math.min(prev.length, len - offset);
            System.arraycopy(prev, 0, okm, offset, copy);
            offset += copy;
            counter++;
        }
        return okm;
    }

    private JSONObject sealE2eEnvelope(JSONObject plainPayload, byte[][] outRespKeyHolder) throws Exception {
        byte[] agentPub65 = android.util.Base64.decode(e2ePublicKeyB64, android.util.Base64.DEFAULT);
        PublicKey peerKey = decodeSec1PublicKey(agentPub65);
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair eph = kpg.generateKeyPair();
        byte[] ephPub65 = encodeUncompressedPoint((ECPublicKey) eph.getPublic());

        KeyAgreement ka = KeyAgreement.getInstance("ECDH");
        ka.init(eph.getPrivate());
        ka.doPhase(peerKey, true);
        byte[] shared = ka.generateSecret();

        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        sha.update(ephPub65);
        sha.update(agentPub65);
        byte[] salt = sha.digest();

        byte[] reqKey = hkdfSha256(shared, salt, ("pcpr-relay-e2e-v2-req:" + relayAgentId).getBytes(StandardCharsets.UTF_8), 32);
        byte[] respKey = hkdfSha256(shared, salt, ("pcpr-relay-e2e-v2-resp:" + relayAgentId).getBytes(StandardCharsets.UTF_8), 32);
        outRespKeyHolder[0] = respKey;

        byte[] iv = new byte[12];
        new SecureRandom().nextBytes(iv);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(reqKey, "AES"), new GCMParameterSpec(128, iv));
        cipher.updateAAD(("pcpr-e2e-req:" + relayAgentId).getBytes(StandardCharsets.UTF_8));
        byte[] ct = cipher.doFinal(plainPayload.toString().getBytes(StandardCharsets.UTF_8));

        return new JSONObject()
            .put("e2e", E2E_SUITE)
            .put("agent_id", relayAgentId)
            .put("eph_pub", android.util.Base64.encodeToString(ephPub65, android.util.Base64.NO_WRAP))
            .put("iv", android.util.Base64.encodeToString(iv, android.util.Base64.NO_WRAP))
            .put("ct", android.util.Base64.encodeToString(ct, android.util.Base64.NO_WRAP));
    }

    private JSONObject openE2eEnvelope(JSONObject env, byte[] respKey) throws Exception {
        byte[] iv = android.util.Base64.decode(env.getString("iv"), android.util.Base64.DEFAULT);
        byte[] ct = android.util.Base64.decode(env.getString("ct"), android.util.Base64.DEFAULT);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(respKey, "AES"), new GCMParameterSpec(128, iv));
        cipher.updateAAD(("pcpr-e2e-resp:" + relayAgentId).getBytes(StandardCharsets.UTF_8));
        byte[] pt = cipher.doFinal(ct);
        JSONObject inner = new JSONObject(new String(pt, StandardCharsets.UTF_8));
        if (!inner.optBoolean("ok", true)) {
            throw new Exception(inner.optString("message", "HTTP " + inner.optInt("status", 500)));
        }
        JSONObject data = inner.optJSONObject("data");
        return data != null ? data : inner;
    }

    private JSONObject request(JSONObject payload, boolean retryAuth) throws Exception {
        boolean useE2e = e2ePublicKeyB64 != null && !e2ePublicKeyB64.isEmpty();
        byte[][] respKeyHolder = new byte[1][];
        JSONObject wirePayload = useE2e ? sealE2eEnvelope(payload, respKeyHolder) : payload;

        HttpURLConnection connection = connect("/api/v2");
        boolean usedBearer = deviceToken != null && !deviceToken.isEmpty();
        try {
            connection.setRequestProperty("Content-Type", "application/json");
            if (usedBearer) {
                connection.setRequestProperty("Authorization", "Bearer " + deviceToken);
            } else if (cookie != null) {
                connection.setRequestProperty("Cookie", cookie);
            }
            send(connection, wirePayload.toString().getBytes(StandardCharsets.UTF_8));
            int code = connection.getResponseCode();
            if (code == 401) {
                connection.disconnect();
                if (usedBearer) {
                    deviceToken = "";
                    cookie = null;
                    if (tokenListener != null) tokenListener.onTokenRevoked();
                    throw new Exception("deviceRevoked");
                }
                if (retryAuth && !pin.isEmpty()) {
                    login();
                    return request(payload, false);
                }
                throw new Exception("deviceRevoked");
            }
            if (code == 404) throw new Exception("updateServer");
            InputStream stream = code >= 400 ? connection.getErrorStream() : connection.getInputStream();
            String text = stream == null ? "" : new String(readLimited(stream, 12 * 1024 * 1024), StandardCharsets.UTF_8);
            JSONObject result;
            try { result = new JSONObject(text); }
            catch (Exception e) { throw new Exception("HTTP " + code); }
            if (code < 200 || code >= 300) throw new Exception(result.optString("message", "HTTP " + code));
            if (useE2e && E2E_SUITE.equals(result.optString("e2e", ""))) {
                return openE2eEnvelope(result, respKeyHolder[0]);
            }
            return result;
        } finally { connection.disconnect(); }
    }

    private void login() throws Exception {
        if (pin.isEmpty()) throw new Exception("deviceRevoked");
        HttpURLConnection connection = connect("/login");
        try {
            connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            StringBuilder form = new StringBuilder("pin=").append(URLEncoder.encode(pin, "UTF-8"));
            if (!clientDeviceId.isEmpty()) {
                form.append("&device_id=").append(URLEncoder.encode(clientDeviceId, "UTF-8"));
                form.append("&device_name=").append(URLEncoder.encode(clientDeviceName.isEmpty() ? "Android" : clientDeviceName, "UTF-8"));
                form.append("&platform=android");
            }
            send(connection, form.toString().getBytes(StandardCharsets.UTF_8));
            int status = connection.getResponseCode();
            String header = connection.getHeaderField("Set-Cookie");
            if (status != 303 || header == null) throw new Exception(status == 429 ? "rateLimited" : "loginFailed");
            cookie = header.split(";", 2)[0];
            String issued = connection.getHeaderField("X-Device-Token");
            if (issued != null && !issued.trim().isEmpty()) {
                deviceToken = issued.trim();
                if (tokenListener != null) tokenListener.onTokenIssued(deviceToken);
            }
        } finally { connection.disconnect(); }
    }

    private HttpURLConnection connect(String path) throws Exception {
        return connectMethod(path, "POST", 30000);
    }

    private HttpURLConnection connectMethod(String path, String method, int readTimeoutMs) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(base + path).openConnection();
        if (connection instanceof HttpsURLConnection && pinnedSslFactory != null) {
            HttpsURLConnection https = (HttpsURLConnection) connection;
            https.setSSLSocketFactory(pinnedSslFactory);
            if (!expectedTlsFp.isEmpty()) {
                https.setHostnameVerifier((hostname, session) -> {
                    try {
                        Certificate[] peers = session.getPeerCertificates();
                        if (peers == null || peers.length == 0) return false;
                        String peerFp = sha256Hex(peers[0].getEncoded());
                        return MessageDigest.isEqual(
                            peerFp.getBytes(StandardCharsets.UTF_8),
                            expectedTlsFp.getBytes(StandardCharsets.UTF_8)
                        );
                    } catch (Exception e) {
                        return false;
                    }
                });
            }
        }
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(6000);
        connection.setReadTimeout(readTimeoutMs);
        connection.setRequestMethod(method);
        if ("POST".equals(method)) {
            connection.setDoOutput(true);
        }
        return connection;
    }

    /**
     * Streams live MJPEG frames from `/api/screen.mjpg` (`multipart/x-mixed-replace; boundary=frame`).
     * Throws `Exception("mjpgUnsupported")` on HTTP 404 (e.g. Relay v1) so callers can fall back to `screen.capture`.
     */
    public void streamMjpg(
        int monitor,
        int fps,
        int quality,
        int maxWidth,
        AtomicBoolean running,
        AtomicReference<HttpURLConnection> connHolder,
        MjpgStreamListener listener
    ) throws Exception {
        try {
            if ((deviceToken == null || deviceToken.isEmpty()) && cookie == null) login();
            streamMjpgAttempt(monitor, fps, quality, maxWidth, running, connHolder, listener, true);
        } catch (Exception e) {
            throw unwrapSslException(e);
        }
    }

    private void streamMjpgAttempt(
        int monitor,
        int fps,
        int quality,
        int maxWidth,
        AtomicBoolean running,
        AtomicReference<HttpURLConnection> connHolder,
        MjpgStreamListener listener,
        boolean retryAuth
    ) throws Exception {
        String path = "/api/screen.mjpg?monitor=" + monitor + "&fps=" + fps + "&q=" + quality + "&w=" + maxWidth;
        HttpURLConnection connection = connectMethod(path, "GET", 8000);
        if (connHolder != null) connHolder.set(connection);
        boolean usedBearer = deviceToken != null && !deviceToken.isEmpty();
        try {
            if (usedBearer) {
                connection.setRequestProperty("Authorization", "Bearer " + deviceToken);
            } else if (cookie != null) {
                connection.setRequestProperty("Cookie", cookie);
            }
            int code = connection.getResponseCode();
            if (code == 401) {
                connection.disconnect();
                if (usedBearer) {
                    deviceToken = "";
                    cookie = null;
                    if (tokenListener != null) tokenListener.onTokenRevoked();
                    throw new Exception("deviceRevoked");
                }
                if (retryAuth && !pin.isEmpty()) {
                    login();
                    streamMjpgAttempt(monitor, fps, quality, maxWidth, running, connHolder, listener, false);
                    return;
                }
                throw new Exception("deviceRevoked");
            }
            if (code == 404) throw new Exception("mjpgUnsupported");
            if (code < 200 || code >= 300) {
                InputStream errStream = connection.getErrorStream();
                String errText = errStream == null ? "" : new String(readLimited(errStream, 65536), StandardCharsets.UTF_8);
                String msg = "HTTP " + code;
                try {
                    msg = new JSONObject(errText).optString("message", msg);
                } catch (Exception ignored) {}
                throw new Exception(msg);
            }

            String monsHeader = connection.getHeaderField("X-Monitors");
            if (monsHeader != null && !monsHeader.isEmpty() && listener != null) {
                listener.onMonitorsHeader(monsHeader);
            }

            try (BufferedInputStream in = new BufferedInputStream(connection.getInputStream(), 32768)) {
                while (running.get()) {
                    int contentLength = -1;
                    boolean sawHeader = false;
                    while (running.get()) {
                        String line = readAsciiLine(in);
                        if (line == null) return;
                        if (line.isEmpty()) {
                            if (sawHeader) break;
                            continue;
                        }
                        sawHeader = true;
                        String lower = line.toLowerCase(Locale.ROOT);
                        if (lower.startsWith("content-length:")) {
                            try {
                                contentLength = Integer.parseInt(line.substring(15).trim());
                            } catch (NumberFormatException ignored) {
                                contentLength = -1;
                            }
                        }
                    }
                    if (!running.get() || contentLength <= 0 || contentLength > FILE_LIMIT) return;
                    byte[] jpeg = readExact(in, contentLength);
                    if (jpeg == null) return;
                    if (running.get() && listener != null) {
                        listener.onFrame(jpeg);
                    }
                }
            }
        } finally {
            if (connHolder != null) connHolder.compareAndSet(connection, null);
            connection.disconnect();
        }
    }

    private static String readAsciiLine(InputStream in) throws Exception {
        ByteArrayOutputStream lineBuf = new ByteArrayOutputStream(64);
        int b;
        boolean readAny = false;
        while ((b = in.read()) != -1) {
            readAny = true;
            if (b == '\n') break;
            if (b != '\r' && lineBuf.size() < 512) {
                lineBuf.write(b);
            }
        }
        if (!readAny && b == -1) return null;
        return new String(lineBuf.toByteArray(), StandardCharsets.US_ASCII);
    }

    private static byte[] readExact(InputStream in, int length) throws Exception {
        byte[] out = new byte[length];
        int offset = 0;
        while (offset < length) {
            int n = in.read(out, offset, length - offset);
            if (n < 0) return null;
            offset += n;
        }
        return out;
    }

    public boolean pingHealth(int timeoutMs) {
        HttpURLConnection conn = null;
        try {
            conn = connectMethod("/health", "GET", timeoutMs);
            conn.setConnectTimeout(timeoutMs);
            int code = conn.getResponseCode();
            return code >= 200 && code < 300;
        } catch (Exception ignored) {
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private void send(HttpURLConnection connection, byte[] bytes) throws Exception {
        connection.setFixedLengthStreamingMode(bytes.length);
        try (OutputStream output = connection.getOutputStream()) { output.write(bytes); }
    }

    public JSONObject uploadFileStream(
        String fileName,
        InputStream source,
        long knownLength,
        AtomicBoolean cancelled,
        AtomicReference<HttpURLConnection> connHolder,
        TransferProgressListener progress
    ) throws Exception {
        if (source == null) throw new Exception("fileUnavailable");
        if (knownLength > STREAM_FILE_LIMIT) throw new Exception("fileLimit");
        try (InputStream in = source) {
            if ((deviceToken == null || deviceToken.isEmpty()) && cookie == null) login();
            String encName = URLEncoder.encode(fileName, "UTF-8");
            HttpURLConnection conn = connectMethod("/api/files/upload?name=" + encName, "POST", 120000);
            if (connHolder != null) connHolder.set(conn);
            boolean usedBearer = deviceToken != null && !deviceToken.isEmpty();
            try {
                conn.setRequestProperty("Content-Type", "application/octet-stream");
                conn.setRequestProperty("X-File-Name", encName);
                if (usedBearer) {
                    conn.setRequestProperty("Authorization", "Bearer " + deviceToken);
                } else if (cookie != null) {
                    conn.setRequestProperty("Cookie", cookie);
                }
                if (knownLength >= 0) {
                    conn.setFixedLengthStreamingMode(knownLength);
                } else {
                    conn.setChunkedStreamingMode(262144);
                }
                try (OutputStream out = conn.getOutputStream()) {
                    byte[] buf = new byte[65536];
                    long sent = 0L;
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        if (cancelled != null && cancelled.get()) throw new Exception("transferCancelled");
                        sent += n;
                        if (sent > STREAM_FILE_LIMIT) throw new Exception("fileLimit");
                        out.write(buf, 0, n);
                        if (progress != null) progress.onProgress(sent, knownLength);
                    }
                    out.flush();
                }
                int code = conn.getResponseCode();
                if (code == 401) {
                    if (usedBearer) {
                        deviceToken = "";
                        cookie = null;
                        if (tokenListener != null) tokenListener.onTokenRevoked();
                    }
                    throw new Exception("deviceRevoked");
                }
                if (code == 404 && conn.getHeaderField("X-PCPR-Stream") == null) {
                    throw new Exception("streamUnsupported");
                }
                InputStream respStream = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
                String text = respStream == null ? "{}" : new String(readLimited(respStream, 65536), StandardCharsets.UTF_8);
                JSONObject res;
                try { res = new JSONObject(text); }
                catch (Exception e) { throw new Exception("HTTP " + code); }
                if (code < 200 || code >= 300) throw new Exception(res.optString("message", "HTTP " + code));
                return res;
            } finally {
                if (connHolder != null) connHolder.compareAndSet(conn, null);
                conn.disconnect();
            }
        } catch (Exception e) {
            if (cancelled != null && cancelled.get()) throw new Exception("transferCancelled");
            throw unwrapSslException(e);
        }
    }

    public void downloadFileStream(
        String fileName,
        OutputStream dest,
        AtomicBoolean cancelled,
        AtomicReference<HttpURLConnection> connHolder,
        TransferProgressListener progress
    ) throws Exception {
        if (dest == null) throw new Exception("fileUnavailable");
        try {
            if ((deviceToken == null || deviceToken.isEmpty()) && cookie == null) login();
            downloadFileStreamAttempt(fileName, dest, cancelled, connHolder, progress, true);
        } catch (Exception e) {
            if (cancelled != null && cancelled.get()) throw new Exception("transferCancelled");
            throw unwrapSslException(e);
        }
    }

    private void downloadFileStreamAttempt(
        String fileName,
        OutputStream dest,
        AtomicBoolean cancelled,
        AtomicReference<HttpURLConnection> connHolder,
        TransferProgressListener progress,
        boolean retryAuth
    ) throws Exception {
        String encName = URLEncoder.encode(fileName, "UTF-8");
        HttpURLConnection conn = connectMethod("/api/files/download?name=" + encName, "GET", 120000);
        if (connHolder != null) connHolder.set(conn);
        boolean usedBearer = deviceToken != null && !deviceToken.isEmpty();
        try {
            if (usedBearer) {
                conn.setRequestProperty("Authorization", "Bearer " + deviceToken);
            } else if (cookie != null) {
                conn.setRequestProperty("Cookie", cookie);
            }
            int code = conn.getResponseCode();
            if (code == 401) {
                conn.disconnect();
                if (usedBearer) {
                    deviceToken = "";
                    cookie = null;
                    if (tokenListener != null) tokenListener.onTokenRevoked();
                    throw new Exception("deviceRevoked");
                }
                if (retryAuth && !pin.isEmpty()) {
                    login();
                    downloadFileStreamAttempt(fileName, dest, cancelled, connHolder, progress, false);
                    return;
                }
                throw new Exception("deviceRevoked");
            }
            if (code == 404 && conn.getHeaderField("X-PCPR-Stream") == null) {
                throw new Exception("streamUnsupported");
            }
            if (code < 200 || code >= 300) {
                InputStream errStream = conn.getErrorStream();
                String errText = errStream == null ? "" : new String(readLimited(errStream, 65536), StandardCharsets.UTF_8);
                String msg = "HTTP " + code;
                try { msg = new JSONObject(errText).optString("message", msg); } catch (Exception ignored) {}
                throw new Exception(msg);
            }
            long total = -1L;
            String cl = conn.getHeaderField("Content-Length");
            if (cl != null) {
                try { total = Long.parseLong(cl.trim()); } catch (NumberFormatException ignored) {}
            }
            try (InputStream in = new BufferedInputStream(conn.getInputStream(), 65536)) {
                byte[] buf = new byte[65536];
                long received = 0L;
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (cancelled != null && cancelled.get()) throw new Exception("transferCancelled");
                    dest.write(buf, 0, n);
                    received += n;
                    if (progress != null) progress.onProgress(received, total);
                }
                dest.flush();
            }
        } finally {
            if (connHolder != null) connHolder.compareAndSet(conn, null);
            conn.disconnect();
        }
    }

    public HttpURLConnection openAuthenticatedGetStream(String pathAndQuery) throws Exception {
        try {
            if ((deviceToken == null || deviceToken.isEmpty()) && cookie == null) login();
            HttpURLConnection conn = connectMethod(pathAndQuery, "GET", 0);
            boolean usedBearer = deviceToken != null && !deviceToken.isEmpty();
            if (usedBearer) {
                conn.setRequestProperty("Authorization", "Bearer " + deviceToken);
            } else if (cookie != null) {
                conn.setRequestProperty("Cookie", cookie);
            }
            int code = conn.getResponseCode();
            if (code == 401) {
                conn.disconnect();
                if (usedBearer) {
                    deviceToken = "";
                    cookie = null;
                    if (tokenListener != null) tokenListener.onTokenRevoked();
                    throw new Exception("deviceRevoked");
                }
                if (!pin.isEmpty()) {
                    login();
                    HttpURLConnection retryConn = connectMethod(pathAndQuery, "GET", 0);
                    if (deviceToken != null && !deviceToken.isEmpty()) {
                        retryConn.setRequestProperty("Authorization", "Bearer " + deviceToken);
                    } else if (cookie != null) {
                        retryConn.setRequestProperty("Cookie", cookie);
                    }
                    int rc = retryConn.getResponseCode();
                    if (rc >= 200 && rc < 300) return retryConn;
                    retryConn.disconnect();
                    throw new Exception(rc == 404 ? "audioUnsupported" : ("HTTP " + rc));
                }
                throw new Exception("deviceRevoked");
            }
            if (code == 404) {
                conn.disconnect();
                throw new Exception("audioUnsupported");
            }
            if (code < 200 || code >= 300) {
                conn.disconnect();
                throw new Exception("HTTP " + code);
            }
            return conn;
        } catch (Exception e) {
            throw unwrapSslException(e);
        }
    }

    public static byte[] readLimited(InputStream input, int limit) throws Exception {
        if (input == null) throw new Exception("fileUnavailable");
        try (InputStream source = input; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[16384];
            int count;
            while ((count = source.read(buffer)) != -1) {
                if (output.size() + count > limit) throw new Exception("fileLimit");
                output.write(buffer, 0, count);
            }
            return output.toByteArray();
        }
    }
}
