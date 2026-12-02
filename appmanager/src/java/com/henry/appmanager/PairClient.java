package com.henry.appmanager;

import android.util.Log;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.interfaces.RSAPublicKey;

/**
 * adb 无线调试的配对客户端 —— 只做「配对」这一件事。
 *
 * 流程：TLS（自带最小实现）→ 导出密钥材料 → 拼密码 → SPAKE2 → 加密交换 PeerInfo。
 * 帧格式：6 字节头（版本/类型/长度）+ 负载。
 */
final class PairClient {

    private static final String TAG = "MineApp";
    static final String TYPE_PAIRING = "_adb-tls-pairing._tcp";
    static final String TYPE_CONNECT = "_adb-tls-connect._tcp";

    private static final byte VERSION = 1;
    private static final byte T_SPAKE2 = 0;
    private static final byte T_PEERINFO = 1;

    private PairClient() { }

    /** 返回 null 表示配对成功，否则是失败原因 */
    static String pair(java.io.File dir, String host, int port, String code, RSAPublicKey pub) {
        byte[] certDer, keyDer;
        try {
            certDer = readAll(new java.io.File(dir, "adb_cert.der"));
            keyDer = readAll(new java.io.File(dir, "adb_key.der"));
        } catch (Throwable t) {
            return "读不到证书/私钥: " + t;
        }
        PairTls tls = PairTls.open(host, port, certDer, keyDer);
        if (tls == null) return "TLS 连接失败（端口可能已关闭）";
        try {
            byte[] km = tls.keyingMaterial(64);
            if (km == null) return "导出密钥材料失败";

            byte[] c = code.getBytes("UTF-8");
            byte[] pwd = new byte[c.length + km.length];
            System.arraycopy(c, 0, pwd, 0, c.length);
            System.arraycopy(km, 0, pwd, c.length, km.length);

            Spake2 sp = Spake2.client(pwd);
            if (sp == null) return "SPAKE2 上下文创建失败";

            tls.write(packet(T_SPAKE2, sp.message()));
            byte[] their = readPacket(tls, T_SPAKE2);
            if (!sp.finish(their)) return "配对码不对（SPAKE2 校验失败）";

            tls.write(packet(T_PEERINFO, sp.encrypt(peerInfo(pub))));
            byte[] back = readPacket(tls, T_PEERINFO);
            if (sp.decrypt(back) == null) return "PeerInfo 解密失败（配对码不对）";

            return null;
        } catch (Throwable t) {
            return "异常: " + t;
        } finally {
            tls.close();
        }
    }

    static byte[] readAll(java.io.File f) throws Exception {
        byte[] buf = new byte[(int) f.length()];
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            int n = 0;
            while (n < buf.length) {
                int r = in.read(buf, n, buf.length - n);
                if (r <= 0) break;
                n += r;
            }
        }
        return buf;
    }

    /** PeerInfo 固定 8192 字节：[类型(1)][数据(8191 补零)] */
    private static byte[] peerInfo(RSAPublicKey pub) throws Exception {
        byte[] blob = AdbKey.adbPublicKey(pub, "mineapp");
        byte[] buf = new byte[Spake2.PEER_INFO_SIZE];
        buf[0] = 0;
        System.arraycopy(blob, 0, buf, 1, Math.min(blob.length, buf.length - 1));
        return buf;
    }

    private static byte[] packet(byte type, byte[] payload) {
        ByteBuffer h = ByteBuffer.allocate(6).order(ByteOrder.BIG_ENDIAN);
        h.put(VERSION).put(type).putInt(payload.length);
        byte[] out = new byte[6 + payload.length];
        System.arraycopy(h.array(), 0, out, 0, 6);
        System.arraycopy(payload, 0, out, 6, payload.length);
        return out;
    }

    private static byte[] readPacket(PairTls tls, byte expect) throws Exception {
        ByteBuffer h = ByteBuffer.wrap(tls.readFully(6)).order(ByteOrder.BIG_ENDIAN);
        byte version = h.get();
        byte type = h.get();
        int len = h.getInt();
        if (version != VERSION) throw new IllegalStateException("版本不符 " + version);
        if (type != expect) throw new IllegalStateException("类型不符 " + type);
        if (len <= 0 || len > 16384) throw new IllegalStateException("长度异常 " + len);
        return tls.readFully(len);
    }
}
