package com.henry.appmanager;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.Certificate;
import java.security.spec.ECGenParameterSpec;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 6.5.1 exclusive-feedback client.
 *
 * It keeps the 6.5 single-package lookup protocol as a fallback, then adds:
 * - an Android Keystore P-256 proof-of-possession key;
 * - short-lived signed lookup requests;
 * - an optional Android Key Attestation chain when the device supports it.
 *
 * The key is only a quota/replay control. It is not an "official APK" proof:
 * a determined attacker can generate a key too. The server must still apply
 * quotas, data minimization, and risk controls.
 */
final class ExclusiveClient {
    private static final String TAG = "ExclusiveClient";
    private static final String PREFS = "pkg_safety_pop";
    private static final String KEY_ALIAS = "mineapp_ex_pop_v1";
    private static final String KID = "kid";
    private static final String REG_AT = "reg_at";
    private static final String TIER = "tier";

    private static final String BASE = BuildCfg.EX_BASE_URL;
    private static final String CHALLENGE_URL = BASE + "/v1/ex/challenge";
    private static final String ENROLL_URL = BASE + "/v1/ex/enroll";
    private static final long REG_TTL_MS = 29L * 24L * 60L * 60L * 1000L;
    private static final SecureRandom RNG = new SecureRandom();

    private ExclusiveClient() { }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /**
     * Returns a registered key id, or an empty string when enrollment is
     * unavailable. The caller must preserve the old lookup path in that case.
     */
    static synchronized String ensureRegistered(Context ctx) {
        if (ctx == null) return "";
        SharedPreferences sp = prefs(ctx);
        String oldKid = sp.getString(KID, "");
        long regAt = sp.getLong(REG_AT, 0L);
        if (oldKid != null && oldKid.length() == 64
                && System.currentTimeMillis() - regAt < REG_TTL_MS) {
            return oldKid;
        }

        String challengeId = "";
        byte[] challenge = null;
        try {
            JSONObject c = postJson(CHALLENGE_URL, "{\"v\":1}", null, 4096);
            challengeId = c.optString("cid", "");
            String ch = c.optString("challenge", "");
            if (!ch.isEmpty()) challenge = b64uDecode(ch);
        } catch (Throwable t) {
            Log.i(TAG, "attestation challenge unavailable: " + t.getClass().getSimpleName());
        }

        boolean attested = false;
        try {
            deleteAlias();
            attested = generateKey(challenge);
        } catch (Throwable t) {
            Log.w(TAG, "attestation key generation failed: " + t.getClass().getSimpleName());
            try {
                deleteAlias();
                generateKey(null);
            } catch (Throwable fallback) {
                Log.w(TAG, "PoP key unavailable: " + fallback.getClass().getSimpleName());
                return "";
            }
        }

        try {
            String pub = b64uEncode(publicKeyDer());
            String kid = sha256Hex(Base64.decode(pub, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING));
            long ts = System.currentTimeMillis() / 1000L;
            String nonce = randomHex(16);
            JSONObject req = new JSONObject();
            req.put("v", 1);
            req.put("kid", kid);
            req.put("pub", pub);
            if (challengeId.length() > 0) req.put("cid", challengeId);
            if (attested) {
                JSONArray chain = certificateChain();
                if (chain.length() > 0) req.put("attest", chain);
            }
            String body = req.toString();
            String sig = sign(canonicalEnroll(kid, ts, nonce, body), aliasPrivateKey());
            Map<String, String> headers = proofHeaders(kid, ts, nonce, sig);
            JSONObject res = postJson(ENROLL_URL, body, headers, 8192);
            if (!res.optBoolean("ok", false)) throw new RuntimeException("enroll_rejected");
            String tier = res.optString("tier", attested ? "A" : "B");
            sp.edit()
                    .putString(KID, kid)
                    .putLong(REG_AT, System.currentTimeMillis())
                    .putString(TIER, tier)
                    .apply();
            return kid;
        } catch (Throwable t) {
            Log.w(TAG, "PoP enrollment failed: " + t.getClass().getSimpleName());
            return "";
        }
    }

    /** Returns PoP headers for a lookup body, or an empty map for a legacy request. */
    static Map<String, String> lookupHeaders(Context ctx, String body) {
        Map<String, String> out = new LinkedHashMap<String, String>();
        String kid = ensureRegistered(ctx);
        if (kid.isEmpty()) return out;
        try {
            long ts = System.currentTimeMillis() / 1000L;
            String nonce = randomHex(16);
            String canonical = "MINEAPP-EX-POP1\nPOST\n/v1/ex/lookup\n"
                    + kid + "\n" + ts + "\n" + nonce + "\n" + sha256B64(body);
            String sig = sign(canonical, aliasPrivateKey());
            out.put("X-MineApp-Key", kid);
            out.put("X-MineApp-Ts", Long.toString(ts));
            out.put("X-MineApp-Nonce", nonce);
            out.put("X-MineApp-Sig", sig);
        } catch (Throwable t) {
            Log.w(TAG, "lookup proof failed: " + t.getClass().getSimpleName());
        }
        return out;
    }

    private static boolean generateKey(byte[] challenge) throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore");
        KeyGenParameterSpec.Builder b = new KeyGenParameterSpec.Builder(
                KEY_ALIAS, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setUserAuthenticationRequired(false);
        if (challenge != null) b.setAttestationChallenge(challenge);
        if (Build.VERSION.SDK_INT >= 28) {
            try {
                b.setIsStrongBoxBacked(true);
                kpg.initialize(b.build());
                kpg.generateKeyPair();
                return certificateChain().length() > 0;
            } catch (Throwable ignored) {
                deleteAlias();
                b = new KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_SIGN)
                        .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                        .setDigests(KeyProperties.DIGEST_SHA256)
                        .setUserAuthenticationRequired(false);
                if (challenge != null) b.setAttestationChallenge(challenge);
            }
        }
        kpg.initialize(b.build());
        kpg.generateKeyPair();
        return challenge != null && certificateChain().length() > 0;
    }

    private static void deleteAlias() {
        try {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            if (ks.containsAlias(KEY_ALIAS)) ks.deleteEntry(KEY_ALIAS);
        } catch (Throwable ignored) { }
    }

    private static PrivateKey aliasPrivateKey() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        return (PrivateKey) ks.getKey(KEY_ALIAS, null);
    }

    private static byte[] publicKeyDer() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        Certificate c = ks.getCertificate(KEY_ALIAS);
        if (c == null) throw new IllegalStateException("missing_certificate");
        return c.getPublicKey().getEncoded();
    }

    private static JSONArray certificateChain() {
        JSONArray out = new JSONArray();
        try {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            Certificate[] chain = ks.getCertificateChain(KEY_ALIAS);
            if (chain == null || chain.length < 2) return out;
            for (Certificate c : chain) {
                out.put(b64uEncode(c.getEncoded()));
            }
        } catch (Throwable ignored) { }
        return out;
    }

    private static String sign(String canonical, PrivateKey key) throws Exception {
        Signature s = Signature.getInstance("SHA256withECDSA");
        s.initSign(key);
        s.update(canonical.getBytes(StandardCharsets.UTF_8));
        return b64uEncode(derToRaw(s.sign()));
    }

    private static Map<String, String> proofHeaders(
            String kid, long ts, String nonce, String sig) {
        Map<String, String> h = new LinkedHashMap<String, String>();
        h.put("X-MineApp-Key", kid);
        h.put("X-MineApp-Ts", Long.toString(ts));
        h.put("X-MineApp-Nonce", nonce);
        h.put("X-MineApp-Sig", sig);
        return h;
    }

    private static String canonicalEnroll(
            String kid, long ts, String nonce, String body) throws Exception {
        return "MINEAPP-EX-ENROLL1\nPOST\n/v1/ex/enroll\n"
                + kid + "\n" + ts + "\n" + nonce + "\n" + sha256B64(body);
    }

    private static JSONObject postJson(
            String url, String body, Map<String, String> headers, int maxBytes) throws Exception {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestMethod("POST");
            c.setConnectTimeout(6000);
            c.setReadTimeout(8000);
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            c.setRequestProperty("User-Agent", "MineApp");
            c.setRequestProperty("X-MineApp-Version", BuildCfg.APP_VERSION);
            c.setRequestProperty("X-MineApp-Version-Code", String.valueOf(BuildCfg.APP_VERSION_CODE));
            if (headers != null) {
                for (Map.Entry<String, String> e : headers.entrySet()) {
                    c.setRequestProperty(e.getKey(), e.getValue());
                }
            }
            byte[] payload = body.getBytes(StandardCharsets.UTF_8);
            c.getOutputStream().write(payload);
            c.getOutputStream().flush();
            int code = c.getResponseCode();
            if (code < 200 || code >= 300) throw new RuntimeException("HTTP " + code);
            InputStream in = c.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream(4096);
            byte[] buf = new byte[4096];
            int n;
            int total = 0;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > maxBytes) throw new RuntimeException("response_too_large");
                out.write(buf, 0, n);
            }
            in.close();
            return new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private static String sha256Hex(byte[] data) throws Exception {
        java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
        byte[] d = md.digest(data);
        StringBuilder sb = new StringBuilder(64);
        for (byte x : d) sb.append(String.format("%02x", x & 0xff));
        return sb.toString();
    }

    private static String sha256B64(String value) throws Exception {
        java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
        return b64uEncode(md.digest(value.getBytes(StandardCharsets.UTF_8)));
    }

    private static String randomHex(int bytes) {
        byte[] b = new byte[bytes];
        RNG.nextBytes(b);
        StringBuilder sb = new StringBuilder(bytes * 2);
        for (byte x : b) sb.append(String.format("%02x", x & 0xff));
        return sb.toString();
    }

    private static String b64uEncode(byte[] data) {
        return Base64.encodeToString(data,
                Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
    }

    private static byte[] b64uDecode(String value) {
        return Base64.decode(value, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
    }

    /** Android Signature returns DER; WebCrypto ECDSA expects r || s (64 bytes). */
    private static byte[] derToRaw(byte[] der) {
        int[] p = new int[] { 0 };
        if (der[p[0]++] != 0x30) throw new IllegalArgumentException("bad_der");
        readLen(der, p);
        byte[] r = readInt(der, p);
        byte[] s = readInt(der, p);
        byte[] out = new byte[64];
        System.arraycopy(r, 0, out, 32 - r.length, r.length);
        System.arraycopy(s, 0, out, 64 - s.length, s.length);
        return out;
    }

    private static int readLen(byte[] der, int[] p) {
        int x = der[p[0]++] & 0xff;
        if ((x & 0x80) == 0) return x;
        int n = x & 0x7f;
        int v = 0;
        for (int i = 0; i < n; i++) v = (v << 8) | (der[p[0]++] & 0xff);
        return v;
    }

    private static byte[] readInt(byte[] der, int[] p) {
        if (der[p[0]++] != 0x02) throw new IllegalArgumentException("bad_int");
        int n = readLen(der, p);
        int off = p[0];
        p[0] += n;
        while (n > 1 && der[off] == 0) {
            off++;
            n--;
        }
        if (n > 32) throw new IllegalArgumentException("int_too_large");
        byte[] out = new byte[n];
        System.arraycopy(der, off, out, 0, n);
        return out;
    }
}
