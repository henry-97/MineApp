package com.henry.appmanager;

/**
 * 最小 TLS 客户端的 Java 封装（实现见 jni/pair_tls.c，底座是裁剪版 wolfSSL）。
 *
 * 两条链路：
 *   ① 配对：TCP 直接 TLS —— {@link #open}
 *   ② 连接：TCP → 明文 CNXN → STLS 协商 → 同 socket 上 TLS —— {@link #openStls}
 *
 * ② 是 adbd 无线调试端口的真实行为：一上来做 TLS 会被对端直接断开。
 */
final class PairTls {

    static {
        try {
            System.loadLibrary("pairtls");
        } catch (Throwable ignored) { }
    }

    private static native long nConnect(String host, int port, byte[] certDer, byte[] keyDer);
    private static native long nConnectTls(String host, int port, byte[] hello,
                                           byte[] certDer, byte[] keyDer);
    private static native byte[] nExportKeyingMaterial(long ssl, int len);
    private static native int nWrite(long ssl, byte[] data);
    private static native int nRead(long ssl, byte[] buf, int off, int len);
    private static native void nClose(long ssl);

    private final long ssl;

    private PairTls(long ssl) { this.ssl = ssl; }

    /** 配对用：直接 TLS */
    static PairTls open(String host, int port, byte[] certDer, byte[] keyDer) {
        long s = nConnect(host, port, certDer, keyDer);
        return s == 0 ? null : new PairTls(s);
    }

    /** 连接用：先 STLS 再 TLS */
    static PairTls openStls(String host, int port, byte[] hello, byte[] certDer, byte[] keyDer) {
        long s = nConnectTls(host, port, hello, certDer, keyDer);
        return s == 0 ? null : new PairTls(s);
    }

    byte[] keyingMaterial(int len) { return nExportKeyingMaterial(ssl, len); }

    void write(byte[] data) throws Exception {
        if (nWrite(ssl, data) < 0) throw new IllegalStateException("写失败");
    }

    byte[] readFully(int n) throws Exception {
        byte[] out = new byte[n];
        int got = 0;
        while (got < n) {
            int r = nRead(ssl, out, got, n - got);
            if (r <= 0) throw new IllegalStateException("读失败 r=" + r + "/" + n);
            got += r;
        }
        return out;
    }

    void close() {
        try { nClose(ssl); } catch (Throwable ignored) { }
    }
}
