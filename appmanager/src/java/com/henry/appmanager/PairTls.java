package com.henry.appmanager;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.PSSParameterSpec;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 纯 Java 最小 TLS 1.3 客户端（RFC 8446），专用于 adb 无线调试配对链路。
 *
 * 相比原先携带 554 KB（压缩 263 KB）的原生 wolfSSL `libpairtls.so`：
 *   - 完全零原生库、零 ABI 限制（arm64 / arm32 / x86_64 / riscv64 通吃）
 *   - 复用系统 JCA（ECDH secp256r1 / AES-128-GCM / SHA-256 / HMAC-SHA256 / RSA-PSS）
 *   - 严格按 RFC 8446 §7.5 导出 10 字节含结尾 NUL 的 `"adb-label\0"` keying material，
 *     在 Android 8 ~ Android 17+ 全版本行为完全一致，不依赖 API 33 才开放的 SSLSockets.exportKeyingMaterial。
 */
final class PairTls {

    private static final int CT_CCS = 0x14;
    private static final int CT_ALERT = 0x15;
    private static final int CT_HANDSHAKE = 0x16;
    private static final int CT_APPDATA = 0x17;

    private static final int HS_CLIENT_HELLO = 0x01;
    private static final int HS_SERVER_HELLO = 0x02;
    private static final int HS_ENCRYPTED_EXTENSIONS = 0x08;
    private static final int HS_CERTIFICATE = 0x0b;
    private static final int HS_CERTIFICATE_REQUEST = 0x0d;
    private static final int HS_CERTIFICATE_VERIFY = 0x0f;
    private static final int HS_FINISHED = 0x14;

    private static final int CIPHER_AES_128_GCM_SHA256 = 0x1301;
    private static final int GROUP_SECP256R1 = 0x0017;
    private static final int SIG_RSA_PSS_RSAE_SHA256 = 0x0804;

    private static final byte[] EMPTY = new byte[0];
    private static final byte[] ZERO32 = new byte[32];
    private static final byte[] EMPTY_SHA256 = sha256(EMPTY);
    private static final byte[] HRR_RANDOM = {
            (byte) 0xcf, 0x21, (byte) 0xad, 0x74, (byte) 0xe5, (byte) 0x9a, 0x61, 0x11,
            (byte) 0xbe, 0x1d, (byte) 0x8c, 0x02, 0x1e, 0x65, (byte) 0xb8, (byte) 0x91,
            (byte) 0xc2, (byte) 0xa2, 0x11, 0x16, 0x7a, (byte) 0xbb, (byte) 0x8c, 0x5e,
            0x07, (byte) 0x9e, 0x09, (byte) 0xe2, (byte) 0xc8, (byte) 0xa8, 0x33, (byte) 0x9c
    };
    private static final byte[] ADB_EXPORT_LABEL = {
            'a', 'd', 'b', '-', 'l', 'a', 'b', 'e', 'l', 0x00
    };

    private final Socket socket;
    private final InputStream in;
    private final OutputStream out;

    private SecretKeySpec cKey;
    private byte[] cIv;
    private long cSeq;

    private SecretKeySpec sKey;
    private byte[] sIv;
    private long sSeq;

    private byte[] exporterMasterSecret;

    private byte[] appBuf = EMPTY;
    private int appOff;

    private PairTls(Socket socket) throws IOException {
        this.socket = socket;
        this.in = socket.getInputStream();
        this.out = socket.getOutputStream();
    }

    /** 配对用：TCP 直连并完成 TLS 1.3 双向握手（不校验对端证书，防 MITM 由上层 SPAKE2 保证） */
    static PairTls open(String host, int port, byte[] certDer, byte[] keyDer) {
        Socket sock = null;
        try {
            sock = new Socket();
            sock.connect(new InetSocketAddress(host, port), 8000);
            sock.setTcpNoDelay(true);
            sock.setSoTimeout(8000);
            PairTls tls = new PairTls(sock);
            tls.handshake(certDer, keyDer);
            return tls;
        } catch (Throwable t) {
            try { android.util.Log.e("PAIRTLS", "TLS 握手失败", t); } catch (Throwable ignored) {
                t.printStackTrace();
            }
            if (sock != null) {
                try { sock.close(); } catch (Throwable ignored) { }
            }
            return null;
        }
    }

    byte[] keyingMaterial(int len) {
        if (exporterMasterSecret == null || len <= 0 || len > 128) return null;
        try {
            byte[] derived = hkdfExpandLabel(exporterMasterSecret, ADB_EXPORT_LABEL, EMPTY_SHA256, 32);
            return hkdfExpandLabel(derived, ascii("exporter"), EMPTY_SHA256, len);
        } catch (Throwable t) {
            return null;
        }
    }

    void write(byte[] data) throws Exception {
        int off = 0;
        while (off < data.length) {
            int chunk = Math.min(16384, data.length - off);
            byte[] slice = (off == 0 && chunk == data.length)
                    ? data : Arrays.copyOfRange(data, off, off + chunk);
            writeEncryptedRecord(CT_APPDATA, slice);
            off += chunk;
        }
    }

    byte[] readFully(int n) throws Exception {
        byte[] dst = new byte[n];
        int got = 0;
        while (got < n) {
            if (appOff >= appBuf.length) {
                appBuf = readNextAppData();
                appOff = 0;
            }
            int take = Math.min(n - got, appBuf.length - appOff);
            System.arraycopy(appBuf, appOff, dst, got, take);
            appOff += take;
            got += take;
        }
        return dst;
    }

    void close() {
        try {
            if (cKey != null) {
                writeEncryptedRecord(CT_ALERT, new byte[]{1, 0}); // close_notify
            }
        } catch (Throwable ignored) { }
        try { socket.close(); } catch (Throwable ignored) { }
    }

    // ---------------- TLS 1.3 握手 ----------------

    private void handshake(byte[] certDer, byte[] keyDer) throws Exception {
        if (certDer == null || keyDer == null) {
            throw new IllegalArgumentException("missing client cert/key");
        }
        SecureRandom rng = new SecureRandom();
        MessageDigest transcript = MessageDigest.getInstance("SHA-256");

        // 1. 生成临时 P-256 密钥对并发送 ClientHello
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"), rng);
        KeyPair ephKp = kpg.generateKeyPair();
        ECPublicKey ephPub = (ECPublicKey) ephKp.getPublic();
        byte[] clientPub65 = encodeEcPoint65(ephPub);

        byte[] clientRandom = new byte[32];
        byte[] sessionId = new byte[32];
        rng.nextBytes(clientRandom);
        rng.nextBytes(sessionId);

        byte[] chMsg = buildClientHello(clientRandom, sessionId, clientPub65);
        transcript.update(chMsg);
        writePlainRecord(CT_HANDSHAKE, 0x0301, chMsg);

        // 2. 读取 ServerHello（跳过可能出现的 CCS，忽略分片重组）
        ByteArrayOutputStream hsStream = new ByteArrayOutputStream();
        byte[] shMsg = readPlainHandshakeMsg(hsStream);
        if ((shMsg[0] & 0xFF) != HS_SERVER_HELLO) {
            throw new IOException("expected ServerHello, got " + (shMsg[0] & 0xFF));
        }
        byte[] serverPub65 = parseServerHello(shMsg);
        transcript.update(shMsg);

        // 3. ECDH + 派生握手密钥
        PublicKey serverPub = decodeEcPoint65(serverPub65, ephPub);
        KeyAgreement ka = KeyAgreement.getInstance("ECDH");
        ka.init(ephKp.getPrivate());
        ka.doPhase(serverPub, true);
        byte[] sharedSecret = ka.generateSecret();

        byte[] earlySecret = hkdfExtract(ZERO32, ZERO32);
        byte[] derivedEarly = hkdfExpandLabel(earlySecret, ascii("derived"), EMPTY_SHA256, 32);
        byte[] hsSecret = hkdfExtract(derivedEarly, sharedSecret);

        byte[] chShHash = cloneDigest(transcript);
        byte[] cHsTraffic = hkdfExpandLabel(hsSecret, ascii("c hs traffic"), chShHash, 32);
        byte[] sHsTraffic = hkdfExpandLabel(hsSecret, ascii("s hs traffic"), chShHash, 32);

        setClientTrafficKeys(cHsTraffic);
        setServerTrafficKeys(sHsTraffic);

        // 4. 读取服务端加密握手消息，直到 Server Finished
        boolean certRequested = false;
        byte[] certReqCtx = EMPTY;
        ByteArrayOutputStream encHsBuf = new ByteArrayOutputStream();
        while (true) {
            byte[] hm = readEncryptedHandshakeMsg(encHsBuf);
            int htype = hm[0] & 0xFF;
            if (htype == HS_FINISHED) {
                byte[] sFinKey = hkdfExpandLabel(sHsTraffic, ascii("finished"), EMPTY, 32);
                byte[] expected = hmacSha256(sFinKey, cloneDigest(transcript));
                byte[] actual = Arrays.copyOfRange(hm, 4, hm.length);
                if (!MessageDigest.isEqual(expected, actual)) {
                    throw new IOException("Server Finished verify failed");
                }
                transcript.update(hm);
                break;
            }
            if (htype == HS_CERTIFICATE_REQUEST) {
                certRequested = true;
                int ctxLen = hm[4] & 0xFF;
                certReqCtx = Arrays.copyOfRange(hm, 5, 5 + ctxLen);
            } else if (htype != HS_ENCRYPTED_EXTENSIONS
                    && htype != HS_CERTIFICATE
                    && htype != HS_CERTIFICATE_VERIFY) {
                throw new IOException("unexpected handshake msg " + htype);
            }
            transcript.update(hm);
        }

        // 5. 基于 CH..ServerFinished 派生应用密钥与 exporter_master_secret
        byte[] sfHash = cloneDigest(transcript);
        byte[] derivedHs = hkdfExpandLabel(hsSecret, ascii("derived"), EMPTY_SHA256, 32);
        byte[] masterSecret = hkdfExtract(derivedHs, ZERO32);
        byte[] cApTraffic = hkdfExpandLabel(masterSecret, ascii("c ap traffic"), sfHash, 32);
        byte[] sApTraffic = hkdfExpandLabel(masterSecret, ascii("s ap traffic"), sfHash, 32);
        exporterMasterSecret = hkdfExpandLabel(masterSecret, ascii("exp master"), sfHash, 32);

        // 6. 发送客户端握手加密消息（Certificate + CertificateVerify + Finished）
        ByteArrayOutputStream clientFlight = new ByteArrayOutputStream();
        if (certRequested) {
            byte[] certMsg = buildClientCertificate(certReqCtx, certDer);
            transcript.update(certMsg);
            clientFlight.write(certMsg);

            byte[] cvMsg = buildClientCertificateVerify(keyDer, cloneDigest(transcript));
            transcript.update(cvMsg);
            clientFlight.write(cvMsg);
        }
        byte[] cFinKey = hkdfExpandLabel(cHsTraffic, ascii("finished"), EMPTY, 32);
        byte[] cVerify = hmacSha256(cFinKey, cloneDigest(transcript));
        byte[] cFinMsg = wrapHandshake(HS_FINISHED, cVerify);
        clientFlight.write(cFinMsg);

        writeEncryptedRecord(CT_HANDSHAKE, clientFlight.toByteArray());

        // 7. 切换到应用层流量密钥
        setClientTrafficKeys(cApTraffic);
        setServerTrafficKeys(sApTraffic);
    }

    private static byte[] buildClientHello(byte[] random, byte[] sessionId, byte[] pub65) {
        ByteArrayOutputStream exts = new ByteArrayOutputStream();
        // supported_versions (0x002b): TLS 1.3 (0x0304)
        writeExt(exts, 0x002b, new byte[]{0x02, 0x03, 0x04});
        // supported_groups (0x000a): secp256r1 (0x0017)
        writeExt(exts, 0x000a, new byte[]{0x00, 0x02, 0x00, 0x17});
        // signature_algorithms (0x000d)
        writeExt(exts, 0x000d, new byte[]{
                0x00, 0x10,
                0x08, 0x04, // rsa_pss_rsae_sha256
                0x08, 0x05, // rsa_pss_rsae_sha384
                0x08, 0x06, // rsa_pss_rsae_sha512
                0x04, 0x03, // ecdsa_secp256r1_sha256
                0x05, 0x03, // ecdsa_secp384r1_sha384
                0x04, 0x01, // rsa_pkcs1_sha256
                0x05, 0x01, // rsa_pkcs1_sha384
                0x06, 0x01  // rsa_pkcs1_sha512
        });
        // key_share (0x0033): single secp256r1 entry
        ByteArrayOutputStream ks = new ByteArrayOutputStream();
        writeU16(ks, 4 + pub65.length);
        writeU16(ks, GROUP_SECP256R1);
        writeU16(ks, pub65.length);
        ks.write(pub65, 0, pub65.length);
        writeExt(exts, 0x0033, ks.toByteArray());

        byte[] extBytes = exts.toByteArray();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        writeU16(body, 0x0303);                     // legacy_version
        body.write(random, 0, 32);
        body.write(sessionId.length);
        body.write(sessionId, 0, sessionId.length);
        writeU16(body, 2);                          // cipher_suites len
        writeU16(body, CIPHER_AES_128_GCM_SHA256);
        body.write(1);                              // compression_methods len
        body.write(0);                              // null
        writeU16(body, extBytes.length);
        body.write(extBytes, 0, extBytes.length);
        return wrapHandshake(HS_CLIENT_HELLO, body.toByteArray());
    }

    private static byte[] parseServerHello(byte[] msg) throws IOException {
        int p = 4; // skip handshake header
        if (msg.length < p + 38) throw new IOException("ServerHello too short");
        p += 2; // legacy_version
        byte[] srvRandom = Arrays.copyOfRange(msg, p, p + 32);
        if (Arrays.equals(srvRandom, HRR_RANDOM)) {
            throw new IOException("unexpected HelloRetryRequest");
        }
        p += 32;
        int sidLen = msg[p++] & 0xFF;
        p += sidLen;
        int suite = u16(msg, p);
        p += 2;
        if (suite != CIPHER_AES_128_GCM_SHA256) {
            throw new IOException("unsupported cipher suite 0x" + Integer.toHexString(suite));
        }
        p += 1; // legacy_compression_method
        int extsLen = u16(msg, p);
        p += 2;
        int end = p + extsLen;
        if (end > msg.length) throw new IOException("ServerHello extensions truncated");

        boolean tls13 = false;
        byte[] peerPub = null;
        while (p + 4 <= end) {
            int etype = u16(msg, p);
            int elen = u16(msg, p + 2);
            p += 4;
            if (p + elen > end) throw new IOException("extension truncated");
            if (etype == 0x002b && elen == 2 && u16(msg, p) == 0x0304) {
                tls13 = true;
            } else if (etype == 0x0033 && elen >= 4) {
                int grp = u16(msg, p);
                int klen = u16(msg, p + 2);
                if (grp == GROUP_SECP256R1 && klen == 65 && 4 + klen <= elen) {
                    peerPub = Arrays.copyOfRange(msg, p + 4, p + 4 + klen);
                }
            }
            p += elen;
        }
        if (!tls13 || peerPub == null) {
            throw new IOException("ServerHello missing TLS 1.3 or P-256 key_share");
        }
        return peerPub;
    }

    private static byte[] buildClientCertificate(byte[] reqCtx, byte[] certDer) {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(reqCtx.length);
        body.write(reqCtx, 0, reqCtx.length);
        int entryLen = 3 + certDer.length + 2;
        writeU24(body, entryLen);
        writeU24(body, certDer.length);
        body.write(certDer, 0, certDer.length);
        writeU16(body, 0); // cert_extensions
        return wrapHandshake(HS_CERTIFICATE, body.toByteArray());
    }

    private static byte[] buildClientCertificateVerify(byte[] keyDer, byte[] transcriptHash)
            throws Exception {
        PrivateKey priv = KeyFactory.getInstance("RSA")
                .generatePrivate(new PKCS8EncodedKeySpec(keyDer));
        byte[] prefix = ascii("TLS 1.3, client CertificateVerify");
        ByteArrayOutputStream content = new ByteArrayOutputStream(64 + prefix.length + 1 + 32);
        for (int i = 0; i < 64; i++) content.write(0x20);
        content.write(prefix);
        content.write(0x00);
        content.write(transcriptHash);

        Signature sig;
        try {
            sig = Signature.getInstance("SHA256withRSA/PSS");
        } catch (Throwable ignored) {
            sig = Signature.getInstance("RSASSA-PSS");
        }
        sig.setParameter(new PSSParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, 32, 1));
        sig.initSign(priv);
        sig.update(content.toByteArray());
        byte[] sigBytes = sig.sign();

        ByteArrayOutputStream body = new ByteArrayOutputStream(4 + sigBytes.length);
        writeU16(body, SIG_RSA_PSS_RSAE_SHA256);
        writeU16(body, sigBytes.length);
        body.write(sigBytes, 0, sigBytes.length);
        return wrapHandshake(HS_CERTIFICATE_VERIFY, body.toByteArray());
    }

    // ---------------- 记录层收发 ----------------

    private byte[] readPlainHandshakeMsg(ByteArrayOutputStream buf) throws IOException {
        while (true) {
            byte[] ready = tryPopHandshakeMsg(buf);
            if (ready != null) return ready;
            Record r = readRawRecord();
            if (r.type == CT_CCS) continue;
            if (r.type == CT_ALERT) throw new IOException("TLS alert " + alertDesc(r.payload));
            if (r.type != CT_HANDSHAKE) throw new IOException("unexpected record type " + r.type);
            buf.write(r.payload, 0, r.payload.length);
        }
    }

    private byte[] readEncryptedHandshakeMsg(ByteArrayOutputStream buf) throws Exception {
        while (true) {
            byte[] ready = tryPopHandshakeMsg(buf);
            if (ready != null) return ready;
            Record r = readDecryptedRecord();
            if (r.type == CT_ALERT) throw new IOException("TLS alert " + alertDesc(r.payload));
            if (r.type != CT_HANDSHAKE) throw new IOException("expected handshake, got " + r.type);
            buf.write(r.payload, 0, r.payload.length);
        }
    }

    private byte[] readNextAppData() throws Exception {
        while (true) {
            Record r = readDecryptedRecord();
            if (r.type == CT_APPDATA) {
                if (r.payload.length > 0) return r.payload;
                continue;
            }
            if (r.type == CT_HANDSHAKE) {
                // 握手完成后服务端常发 NewSessionTicket，按规范静默跳过
                continue;
            }
            if (r.type == CT_ALERT) {
                throw new IOException("TLS alert " + alertDesc(r.payload));
            }
        }
    }

    private static byte[] tryPopHandshakeMsg(ByteArrayOutputStream buf) {
        byte[] all = buf.toByteArray();
        if (all.length < 4) return null;
        int len = ((all[1] & 0xFF) << 16) | ((all[2] & 0xFF) << 8) | (all[3] & 0xFF);
        int total = 4 + len;
        if (all.length < total) return null;
        byte[] msg = Arrays.copyOfRange(all, 0, total);
        buf.reset();
        if (all.length > total) {
            buf.write(all, total, all.length - total);
        }
        return msg;
    }

    private static final class Record {
        final int type;
        final byte[] payload;
        Record(int type, byte[] payload) { this.type = type; this.payload = payload; }
    }

    private Record readRawRecord() throws IOException {
        byte[] h = readStreamFully(5);
        int type = h[0] & 0xFF;
        int len = u16(h, 3);
        if (len > 18432) throw new IOException("record too large: " + len);
        return new Record(type, readStreamFully(len));
    }

    private Record readDecryptedRecord() throws Exception {
        while (true) {
            byte[] h = readStreamFully(5);
            int type = h[0] & 0xFF;
            int len = u16(h, 3);
            if (len > 18432) throw new IOException("record too large: " + len);
            byte[] body = readStreamFully(len);
            if (type == CT_CCS) continue;
            if (type == CT_ALERT) return new Record(CT_ALERT, body);
            if (type != CT_APPDATA) throw new IOException("expected encrypted record, got " + type);

            byte[] nonce = makeNonce(sIv, sSeq++);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, sKey, new GCMParameterSpec(128, nonce));
            c.updateAAD(h);
            byte[] plain = c.doFinal(body);

            int end = plain.length - 1;
            while (end >= 0 && plain[end] == 0) end--;
            if (end < 0) throw new IOException("empty TLSInnerPlaintext");
            int innerType = plain[end] & 0xFF;
            return new Record(innerType, Arrays.copyOf(plain, end));
        }
    }

    private void writePlainRecord(int type, int version, byte[] payload) throws IOException {
        byte[] h = new byte[5];
        h[0] = (byte) type;
        h[1] = (byte) (version >> 8);
        h[2] = (byte) version;
        h[3] = (byte) (payload.length >> 8);
        h[4] = (byte) payload.length;
        out.write(h);
        out.write(payload);
        out.flush();
    }

    private void writeEncryptedRecord(int innerType, byte[] content) throws Exception {
        byte[] inner = new byte[content.length + 1];
        System.arraycopy(content, 0, inner, 0, content.length);
        inner[content.length] = (byte) innerType;

        int encLen = inner.length + 16;
        byte[] header = {
                (byte) CT_APPDATA, 0x03, 0x03,
                (byte) (encLen >> 8), (byte) encLen
        };
        byte[] nonce = makeNonce(cIv, cSeq++);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, cKey, new GCMParameterSpec(128, nonce));
        c.updateAAD(header);
        byte[] ct = c.doFinal(inner);

        out.write(header);
        out.write(ct);
        out.flush();
    }

    private byte[] readStreamFully(int n) throws IOException {
        byte[] buf = new byte[n];
        int got = 0;
        while (got < n) {
            int r = in.read(buf, got, n - got);
            if (r < 0) throw new IOException("EOF");
            got += r;
        }
        return buf;
    }

    // ---------------- 密钥派生与工具 ----------------

    private void setClientTrafficKeys(byte[] secret) throws Exception {
        cKey = new SecretKeySpec(hkdfExpandLabel(secret, ascii("key"), EMPTY, 16), "AES");
        cIv = hkdfExpandLabel(secret, ascii("iv"), EMPTY, 12);
        cSeq = 0;
    }

    private void setServerTrafficKeys(byte[] secret) throws Exception {
        sKey = new SecretKeySpec(hkdfExpandLabel(secret, ascii("key"), EMPTY, 16), "AES");
        sIv = hkdfExpandLabel(secret, ascii("iv"), EMPTY, 12);
        sSeq = 0;
    }

    private static byte[] makeNonce(byte[] iv, long seq) {
        byte[] n = Arrays.copyOf(iv, 12);
        for (int i = 0; i < 8; i++) {
            n[11 - i] ^= (byte) (seq >>> (8 * i));
        }
        return n;
    }

    private static byte[] hkdfExtract(byte[] salt, byte[] ikm) throws Exception {
        return hmacSha256(salt, ikm);
    }

    private static byte[] hkdfExpandLabel(byte[] secret, byte[] label, byte[] ctx, int length)
            throws Exception {
        byte[] prefix = ascii("tls13 ");
        int fullLabelLen = prefix.length + label.length;
        ByteArrayOutputStream info = new ByteArrayOutputStream(2 + 1 + fullLabelLen + 1 + ctx.length);
        writeU16(info, length);
        info.write(fullLabelLen);
        info.write(prefix);
        info.write(label);
        info.write(ctx.length);
        info.write(ctx);
        byte[] infoBytes = info.toByteArray();

        byte[] out = new byte[length];
        byte[] prev = EMPTY;
        int pos = 0;
        int counter = 1;
        while (pos < length) {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            mac.update(prev);
            mac.update(infoBytes);
            mac.update((byte) counter++);
            prev = mac.doFinal();
            int take = Math.min(prev.length, length - pos);
            System.arraycopy(prev, 0, out, pos, take);
            pos += take;
        }
        return out;
    }

    private static byte[] hmacSha256(byte[] key, byte[] data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data);
    }

    private static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static byte[] cloneDigest(MessageDigest md) throws CloneNotSupportedException {
        return ((MessageDigest) md.clone()).digest();
    }

    private static byte[] encodeEcPoint65(ECPublicKey pub) {
        ECPoint w = pub.getW();
        byte[] out = new byte[65];
        out[0] = 0x04;
        toFixedUnsigned(w.getAffineX(), out, 1, 32);
        toFixedUnsigned(w.getAffineY(), out, 33, 32);
        return out;
    }

    private static PublicKey decodeEcPoint65(byte[] pt, ECPublicKey template) throws Exception {
        if (pt.length != 65 || pt[0] != 0x04) throw new IOException("invalid P-256 point");
        BigInteger x = new BigInteger(1, Arrays.copyOfRange(pt, 1, 33));
        BigInteger y = new BigInteger(1, Arrays.copyOfRange(pt, 33, 65));
        ECPublicKeySpec spec = new ECPublicKeySpec(new ECPoint(x, y), template.getParams());
        return KeyFactory.getInstance("EC").generatePublic(spec);
    }

    private static void toFixedUnsigned(BigInteger v, byte[] dst, int off, int len) {
        byte[] b = v.toByteArray();
        int srcOff = (b.length > len && b[0] == 0) ? b.length - len : 0;
        int copyLen = Math.min(b.length - srcOff, len);
        System.arraycopy(b, srcOff, dst, off + (len - copyLen), copyLen);
    }

    private static byte[] wrapHandshake(int type, byte[] body) {
        byte[] out = new byte[4 + body.length];
        out[0] = (byte) type;
        out[1] = (byte) (body.length >> 16);
        out[2] = (byte) (body.length >> 8);
        out[3] = (byte) body.length;
        System.arraycopy(body, 0, out, 4, body.length);
        return out;
    }

    private static void writeExt(ByteArrayOutputStream os, int type, byte[] data) {
        writeU16(os, type);
        writeU16(os, data.length);
        os.write(data, 0, data.length);
    }

    private static void writeU16(ByteArrayOutputStream os, int v) {
        os.write((v >> 8) & 0xFF);
        os.write(v & 0xFF);
    }

    private static void writeU24(ByteArrayOutputStream os, int v) {
        os.write((v >> 16) & 0xFF);
        os.write((v >> 8) & 0xFF);
        os.write(v & 0xFF);
    }

    private static int u16(byte[] b, int off) {
        return ((b[off] & 0xFF) << 8) | (b[off + 1] & 0xFF);
    }

    private static byte[] ascii(String s) {
        return s.getBytes(StandardCharsets.US_ASCII);
    }

    private static String alertDesc(byte[] p) {
        if (p == null || p.length < 2) return "?";
        return (p[0] & 0xFF) + "/" + (p[1] & 0xFF);
    }
}
