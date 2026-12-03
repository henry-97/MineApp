package com.henry.appmanager;

import android.util.Log;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import android.util.Base64;

/**
 * adb 用的 RSA 密钥、自签证书与 TLS 上下文。
 *
 * 两点取舍：
 *   1. **不用 AndroidKeyStore**。实测它的私钥能签名，但 Conscrypt 的 TLS 栈
 *      在握手时用不了（RSA internal error）。所以改成文件里的普通 RSA 密钥。
 *   2. **不引 BouncyCastle**。证书就是一张最小结构的自签 X.509，
 *      自己按 DER 编码写出来，约 100 行，比引一个几 MB 的库划算。
 */
final class AdbKey {

    private static final String TAG = "MineApp";
    private static final String CN = "mineapp";   // 与配对时 PeerInfo 里的名字一致

    private static final String FILE_KEY = "adb_key.der";
    private static final String FILE_CERT = "adb_cert.der";

    private AdbKey() { }

    /** 取回或生成密钥对（首次生成会写两个文件到应用私有目录） */
    static KeyPair ensureKey(File dir) throws Exception {
        // 目录不存在时 writeAll 会抛 FileNotFoundException(ENOENT)，看着像“读不到密钥”，实为写不进去
        if (!dir.exists() && !dir.mkdirs()) {
            throw new java.io.IOException("无法创建目录: " + dir);
        }
        File kf = new File(dir, FILE_KEY);
        File cf = new File(dir, FILE_CERT);
        if (kf.exists()) {
            // 私钥在手就重建证书：证书内容（扩展字段）可能变化，而 adbd 信任的是公钥，
            // 所以换证书不需要重新配对。
            PrivateKey priv = KeyFactory.getInstance("RSA").generatePrivate(
                    new PKCS8EncodedKeySpec(readAll(kf)));
            // 🔴 不能强转 RSAPrivateCrtKey：
            //    Android 10 的 KeyFactory 返回 com.android.org.conscrypt.OpenSSLRSAPrivateKey，
            //    它只实现 RSAPrivateKey（有 modulus），没有 CRT 参数、也没有 publicExponent。
            //    实测强转会抛 ClassCastException，导致 TLS 客户端认证直接失败。
            //    优先从已有证书取公钥；证书缺失时才用标准指数 65537 兜底。
            RSAPublicKey pub;
            if (cf.exists()) {
                X509Certificate old = (X509Certificate) CertificateFactory.getInstance("X.509")
                        .generateCertificate(new ByteArrayInputStream(readAll(cf)));
                pub = (RSAPublicKey) old.getPublicKey();
            } else {
                java.security.interfaces.RSAPrivateKey rk =
                        (java.security.interfaces.RSAPrivateKey) priv;
                pub = (RSAPublicKey) KeyFactory.getInstance("RSA")
                        .generatePublic(new java.security.spec.RSAPublicKeySpec(
                                rk.getModulus(), BigInteger.valueOf(65537)));
            }
            byte[] der = selfSignedCert(pub, priv);
            writeAll(cf, der);
            return new KeyPair(pub, priv);
        }

        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048, new SecureRandom());
        KeyPair kp = g.generateKeyPair();

        byte[] der = selfSignedCert((RSAPublicKey) kp.getPublic(), kp.getPrivate());
        writeAll(kf, kp.getPrivate().getEncoded());
        writeAll(cf, der);
        X509Certificate cert = (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(der));
        return new KeyPair(cert.getPublicKey(), kp.getPrivate());
    }

    static X509Certificate cert(File dir) throws Exception {
        ensureKey(dir);
        return (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(readAll(new File(dir, FILE_CERT))));
    }

    /**
     * 把无线配对用的密钥对导出成 AdbClient 可直接用于 5555 明文 A_AUTH 的 KeyMaterial。
     * SPAKE2 配对已把这把公钥写进设备的 /data/misc/adb/adb_keys，
     * 因此用同一把私钥连 127.0.0.1:5555 可以免弹窗直接通过认证。
     */
    static AdbClient.KeyMaterial loadKeyMaterial(File dir) {
        if (dir == null) return null;
        File kf = new File(dir, FILE_KEY);
        if (!kf.exists()) return null;
        try {
            PrivateKey priv = KeyFactory.getInstance("RSA").generatePrivate(
                    new PKCS8EncodedKeySpec(readAll(kf)));
            RSAPublicKey pub;
            File cf = new File(dir, FILE_CERT);
            if (cf.exists()) {
                X509Certificate old = (X509Certificate) CertificateFactory.getInstance("X.509")
                        .generateCertificate(new ByteArrayInputStream(readAll(cf)));
                pub = (RSAPublicKey) old.getPublicKey();
            } else {
                java.security.interfaces.RSAPrivateKey rk =
                        (java.security.interfaces.RSAPrivateKey) priv;
                pub = (RSAPublicKey) KeyFactory.getInstance("RSA")
                        .generatePublic(new java.security.spec.RSAPublicKeySpec(
                                rk.getModulus(), BigInteger.valueOf(65537)));
            }
            byte[] blob = AdbClient.androidPubKeyBlob(pub);
            String pubStr = Base64.encodeToString(blob, Base64.NO_WRAP) + " " + CN;
            AdbClient.KeyMaterial km = new AdbClient.KeyMaterial();
            km.priv = priv;
            km.blob = blob;
            km.pubStr = pubStr;
            return km;
        } catch (Throwable t) {
            Log.w(TAG, "读取配对密钥材料失败: " + t);
            return null;
        }
    }

    /**
     * adb 协议里的公钥格式：524 字节小端结构，再 base64 并追加 " name\0"。
     * 结构见 system/core/libcrypto_utils/android_pubkey.c。
     */
    static byte[] adbPublicKey(RSAPublicKey k, String name) throws Exception {
        BigInteger n = k.getModulus();
        BigInteger r32 = BigInteger.ONE.shiftLeft(32);
        BigInteger n0inv = n.mod(r32).modInverse(r32).negate().mod(r32);
        BigInteger rr = BigInteger.ONE.shiftLeft(2048).modPow(BigInteger.valueOf(2), n);

        ByteBuffer buf = ByteBuffer.allocate(524).order(ByteOrder.LITTLE_ENDIAN);
        buf.putInt(64);
        buf.putInt(n0inv.intValue());
        putLittle(buf, n);
        putLittle(buf, rr);
        buf.putInt(k.getPublicExponent().intValue());

        byte[] b64 = Base64.encode(buf.array(), Base64.NO_WRAP);
        byte[] nm = (" " + name + "\u0000").getBytes("UTF-8");
        byte[] out = new byte[b64.length + nm.length];
        System.arraycopy(b64, 0, out, 0, b64.length);
        System.arraycopy(nm, 0, out, b64.length, nm.length);
        return out;
    }

    private static void putLittle(ByteBuffer buf, BigInteger v) {
        byte[] be = v.toByteArray();
        byte[] le = new byte[256];
        for (int i = 0; i < be.length && i < 256; i++) le[i] = be[be.length - 1 - i];
        buf.put(le);
    }

    /** 客户端 SSLContext：带我们的证书，对端证书一律信任（防 MITM 靠 SPAKE2） */
    static SSLContext clientContext(File dir) throws Exception {
        final KeyPair kp = ensureKey(dir);
        final X509Certificate c = cert(dir);
        // 🔴 不能只用 KeyManagerFactory 的默认实现：它按 keyType / issuers 匹配别名，
        // 匹配不到就返回 null，客户端于是**根本不发证书**，adbd 回
        // TLSV1_ALERT_CERTIFICATE_REQUIRED（2026-12-02 真机实测）。
        // 模拟器上能连是因为 ro.adb.secure=0，压根不要求客户端证书。
        // Shizuku 的做法就是自定义 X509ExtendedKeyManager、无条件返回唯一别名。
        javax.net.ssl.X509ExtendedKeyManager km = new javax.net.ssl.X509ExtendedKeyManager() {
            private static final String ALIAS = "adb";

            @Override public String[] getClientAliases(String keyType, java.security.Principal[] issuers) {
                return new String[]{ALIAS};
            }
            @Override public String chooseClientAlias(String[] keyType,
                                                      java.security.Principal[] issuers,
                                                      java.net.Socket socket) {
                return ALIAS;
            }
            @Override public String[] getServerAliases(String keyType, java.security.Principal[] issuers) {
                return null;
            }
            @Override public String chooseServerAlias(String keyType,
                                                      java.security.Principal[] issuers,
                                                      java.net.Socket socket) {
                return null;
            }
            @Override public java.security.cert.X509Certificate[] getCertificateChain(String alias) {
                return new java.security.cert.X509Certificate[]{c};
            }
            @Override public java.security.PrivateKey getPrivateKey(String alias) {
                return kp.getPrivate();
            }
        };
        SSLContext sc = SSLContext.getInstance("TLS");
        sc.init(new javax.net.ssl.KeyManager[]{km},
                new javax.net.ssl.TrustManager[]{TRUST_ALL}, new SecureRandom());
        return sc;
    }

    private static final X509TrustManager TRUST_ALL = new X509TrustManager() {
        @Override public void checkClientTrusted(X509Certificate[] c, String a) { }
        @Override public void checkServerTrusted(X509Certificate[] c, String a) { }
        @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
    };

    // ---------- 最小自签证书（DER） ----------

    static byte[] selfSignedCert(RSAPublicKey pub, PrivateKey priv) throws Exception {
        byte[] tbs = tbsCertificate(pub);
        Signature s = Signature.getInstance("SHA256withRSA");
        s.initSign(priv);
        s.update(tbs);
        byte[] sig = s.sign();

        byte[] alg = seq(oid(hexBytes("2a864886f70d01010b")), new byte[]{0x05, 0x00});
        return seq(tbs, alg, bitString(sig));
    }

    private static byte[] tbsCertificate(RSAPublicKey pub) throws Exception {
        byte[] version = ctx(0xa0, integer(BigInteger.valueOf(2).toByteArray()));
        byte[] serial = integer(BigInteger.valueOf(System.currentTimeMillis()).toByteArray());
        byte[] alg = seq(oid(hexBytes("2a864886f70d01010b")), new byte[]{0x05, 0x00});
        byte[] issuer = name(CN);
        byte[] validity = seq(utcTime("000101000000Z"), utcTime("491231235959Z"));
        byte[] subject = name(CN);
        byte[] spki = pub.getEncoded();
        return seq(version, serial, alg, issuer, validity, subject, spki, extensions());
    }

    /**
     * X.509 v3 扩展：keyUsage=digitalSignature（critical）+ extendedKeyUsage=clientAuth。
     * adbd 的连接端口对客户端证书的校验比配对端口严，缺这两个字段会被直接断开。
     */
    private static byte[] extensions() {
        byte[] keyUsage = seq(
                oid(hexBytes("551d0f")),                       // 2.5.29.15 keyUsage
                tlv(0x01, new byte[]{(byte) 0xff}),            // critical = TRUE
                tlv(0x04, tlv(0x03, new byte[]{0x07, (byte) 0x80})));  // BIT STRING: digitalSignature

        byte[] eku = seq(
                oid(hexBytes("551d25")),                       // 2.5.29.37 extKeyUsage
                tlv(0x04, seq(oid(hexBytes("2b06010505070302")))));    // clientAuth

        return ctx(0xa3, seq(keyUsage, eku));                  // [3] EXPLICIT SEQUENCE OF
    }

    /** CN=<cn>，编码成 SEQUENCE{ SET{ SEQUENCE{ OID 2.5.4.3, UTF8String } } } */
    private static byte[] name(String cn) throws Exception {
        byte[] atv = seq(oid(hexBytes("550403")), tlv(0x0c, cn.getBytes("UTF-8")));
        return seq(set(atv));
    }

    private static byte[] tlv(int tag, byte[] body) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(tag);
        int len = body.length;
        if (len < 0x80) {
            out.write(len);
        } else {
            int n = len <= 0xff ? 1 : len <= 0xffff ? 2 : len <= 0xffffff ? 3 : 4;
            out.write(0x80 | n);
            for (int i = n - 1; i >= 0; i--) out.write((len >> (8 * i)) & 0xff);
        }
        out.write(body, 0, len);
        return out.toByteArray();
    }

    private static byte[] seq(byte[]... parts) { return tlv(0x30, concat(parts)); }
    private static byte[] set(byte[]... parts) { return tlv(0x31, concat(parts)); }
    private static byte[] ctx(int tag, byte[] body) { return tlv(tag, body); }
    private static byte[] integer(byte[] v) { return tlv(0x02, v); }
    private static byte[] oid(byte[] v) { return tlv(0x06, v); }
    private static byte[] utcTime(String s) throws Exception { return tlv(0x17, s.getBytes("US-ASCII")); }
    private static byte[] bitString(byte[] v) {
        byte[] body = new byte[v.length + 1];
        body[0] = 0;
        System.arraycopy(v, 0, body, 1, v.length);
        return tlv(0x03, body);
    }

    private static byte[] concat(byte[]... parts) {
        int n = 0;
        for (byte[] p : parts) n += p.length;
        byte[] out = new byte[n];
        int o = 0;
        for (byte[] p : parts) { System.arraycopy(p, 0, out, o, p.length); o += p.length; }
        return out;
    }

    static byte[] hexBytes(String s) {
        byte[] o = new byte[s.length() / 2];
        for (int i = 0; i < o.length; i++) o[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        return o;
    }

    private static byte[] readAll(File f) throws Exception {
        try (InputStream in = new java.io.FileInputStream(f)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    private static void writeAll(File f, byte[] data) throws Exception {
        try (OutputStream out = new FileOutputStream(f)) {
            out.write(data);
        }
    }

    /**
     * 自检：本地起一个要求客户端证书的 TLS 服务端，用我们的自签证书完成双向握手。
     * 验证「文件密钥 + 手写证书」能否被 TLS 栈接受。返回 null 表示通过。
     */
    static String tlsSelftest(File dir) {
        SSLServerSocket server = null;
        try {
            KeyPair kp = ensureKey(dir);
            RSAPublicKey pub = (RSAPublicKey) kp.getPublic();

            KeyStore ks = KeyStore.getInstance("PKCS12");
            ks.load(null, null);
            char[] pw = "adb".toCharArray();
            ks.setKeyEntry("k", kp.getPrivate(), pw,
                    new java.security.cert.Certificate[]{cert(dir)});
            KeyManagerFactory kmf = KeyManagerFactory.getInstance("X509");
            kmf.init(ks, pw);
            SSLContext sc = SSLContext.getInstance("TLS");
            sc.init(kmf.getKeyManagers(), new TrustManager[]{TRUST_ALL}, new SecureRandom());

            server = (SSLServerSocket) sc.getServerSocketFactory()
                    .createServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
            server.setNeedClientAuth(true);
            int port = server.getLocalPort();

            final String[] verdict = new String[1];
            final SSLServerSocket srv = server;
            Thread t = new Thread(new Runnable() {
                @Override public void run() {
                    try {
                        SSLSocket s = (SSLSocket) srv.accept();
                        s.startHandshake();
                        java.security.cert.Certificate[] chain = s.getSession().getPeerCertificates();
                        String got = ((RSAPublicKey) ((X509Certificate) chain[0]).getPublicKey())
                                .getModulus().toString(16);
                        verdict[0] = got.equals(pub.getModulus().toString(16))
                                ? "ok" : "客户端证书公钥与服务端预期不一致";
                        s.getInputStream().read();
                        s.getOutputStream().write(1);
                        s.getOutputStream().flush();
                        s.close();
                    } catch (Throwable e) {
                        verdict[0] = "服务端异常: " + e;
                    }
                }
            });
            t.start();

            String clientErr = null;
            try {
                SSLContext cc = clientContext(dir);
                SSLSocket cs = (SSLSocket) cc.getSocketFactory().createSocket("127.0.0.1", port);
                cs.startHandshake();
                cs.getOutputStream().write(1);
                cs.getOutputStream().flush();
                cs.getInputStream().read();
                cs.close();
            } catch (Throwable e) {
                clientErr = String.valueOf(e);
            }
            t.join(4000);

            if (verdict[0] == null) return "服务端无结论（握手卡住）客户端=" + clientErr;
            if (!"ok".equals(verdict[0])) return "服务端: " + verdict[0] + " | 客户端: " + clientErr;
            return clientErr == null ? null : "客户端异常: " + clientErr;
        } catch (Throwable e) {
            return "异常: " + e;
        } finally {
            try { if (server != null) server.close(); } catch (Throwable ignored) { }
        }
    }
}
