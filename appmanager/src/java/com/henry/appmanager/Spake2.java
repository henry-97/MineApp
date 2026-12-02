package com.henry.appmanager;

import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * SPAKE2 的纯 Java 实现（零第三方依赖），行为与系统 adbd 使用的 BoringSSL
 * spake25519 一致。曲线运算见 {@link Ed25519}。
 *
 * 与 BoringSSL 对齐的细节（写错任何一条都会算不出同一把密钥）：
 *   · 私钥 = 64 字节随机数对群阶取模，再乘 8（清掉余因子）
 *   · 口令标量 = SHA512(password) 对群阶取模；若低三位有 1，则加 l/2l/4l 使其成为 8 的倍数
 *   · 消息 = (私钥·B) + (口令标量·M 或 N)，32 字节压缩点
 *   · 密钥 = SHA512( 长度前缀的名字/消息/共享点/口令哈希 )，长度是 8 字节小端
 *   · 名字带结尾的 NUL（BoringSSL 用的是 sizeof，不是 strlen）
 */
final class Spake2 {

    static final String NAME_CLIENT = "adb pair client";
    static final String NAME_SERVER = "adb pair server";

    static final int PEER_INFO_SIZE = 8192;
    private static final int AES_KEY_LEN = 16;
    private static final String HKDF_INFO = "adb pairing_auth aes-128-gcm key";

    private final boolean isClient;
    private final byte[] myMsg;
    private final BigInteger privScalar;
    private final BigInteger passScalar;
    private final byte[] passHash;

    private SecretKeySpec key;
    private long encSeq, decSeq;

    private Spake2(boolean isClient, byte[] myMsg, BigInteger privScalar,
                   BigInteger passScalar, byte[] passHash) {
        this.isClient = isClient;
        this.myMsg = myMsg;
        this.privScalar = privScalar;
        this.passScalar = passScalar;
        this.passHash = passHash;
    }

    /** 建客户端上下文并生成我方消息 */
    static Spake2 client(byte[] password) {
        return new Spake2(true, null, null, null, null).generate(password);
    }

    private Spake2 generate(byte[] password) {
        // 私钥：64 字节随机 → mod l → ×8
        byte[] seed = new byte[64];
        new SecureRandom().nextBytes(seed);
        BigInteger pv = new BigInteger(1, Ed25519.reverse(seed)).mod(Ed25519.L)
                .multiply(BigInteger.valueOf(8));

        // 口令哈希与标量
        byte[] ph = sha512(password);
        BigInteger ps = new BigInteger(1, Ed25519.reverse(ph)).mod(Ed25519.L);
        if (ps.testBit(0)) ps = ps.add(Ed25519.L);
        if (ps.testBit(1)) ps = ps.add(Ed25519.L.shiftLeft(1));
        if (ps.testBit(2)) ps = ps.add(Ed25519.L.shiftLeft(2));

        Ed25519.Point mine = Ed25519.mul(pv, Ed25519.BASE);
        Ed25519.Point mask = Ed25519.mul(ps, isClient ? Ed25519.M : Ed25519.N);
        byte[] msg = Ed25519.add(mine, mask).encode();

        return new Spake2(isClient, msg, pv, ps, ph);
    }

    byte[] message() {
        return myMsg;
    }

    /** 吃进对端消息并派生 AES 密钥；配对码不对时返回 false */
    boolean finish(byte[] theirMsg) {
        if (myMsg == null || theirMsg == null || theirMsg.length != 32) return false;
        Ed25519.Point q = Ed25519.decode(theirMsg);
        if (q == null) return false;

        Ed25519.Point peersMask = Ed25519.mul(passScalar, isClient ? Ed25519.N : Ed25519.M);
        Ed25519.Point unmasked = Ed25519.add(q, negate(peersMask));
        Ed25519.Point shared = Ed25519.mul(privScalar, unmasked);

        byte[] secret;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-512");
            String myName = (isClient ? NAME_CLIENT : NAME_SERVER) + "\u0000";
            String theirName = (isClient ? NAME_SERVER : NAME_CLIENT) + "\u0000";
            if (isClient) {
                feed(md, myName.getBytes("UTF-8"));
                feed(md, theirName.getBytes("UTF-8"));
                feed(md, myMsg);
                feed(md, theirMsg);
            } else {
                feed(md, theirName.getBytes("UTF-8"));
                feed(md, myName.getBytes("UTF-8"));
                feed(md, theirMsg);
                feed(md, myMsg);
            }
            feed(md, shared.encode());
            feed(md, passHash);
            secret = md.digest();
        } catch (Throwable t) {
            return false;
        }

        try {
            key = new SecretKeySpec(hkdfSha256(secret, HKDF_INFO, AES_KEY_LEN), "AES");
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    byte[] encrypt(byte[] plain) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, nonce(encSeq++)));
        return c.doFinal(plain);
    }

    byte[] decrypt(byte[] cipherText) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, nonce(decSeq++)));
            return c.doFinal(cipherText);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Ed25519.Point negate(Ed25519.Point p) {
        return new Ed25519.Point(Ed25519.P.subtract(p.x).mod(Ed25519.P), p.y, p.z,
                Ed25519.P.subtract(p.t).mod(Ed25519.P));
    }

    /** 8 字节小端长度 + 数据 */
    private static void feed(MessageDigest md, byte[] data) {
        byte[] len = new byte[8];
        long l = data.length;
        for (int i = 0; i < 8; i++) { len[i] = (byte) (l & 0xff); l >>= 8; }
        md.update(len);
        md.update(data);
    }

    private static byte[] nonce(long seq) {
        byte[] n = new byte[12];
        ByteBuffer.wrap(n, 0, 8).order(ByteOrder.LITTLE_ENDIAN).putLong(seq);
        return n;
    }

    private static byte[] sha512(byte[] in) {
        try {
            return MessageDigest.getInstance("SHA-512").digest(in);
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    static byte[] hkdfSha256(byte[] ikm, String info, int len) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(new byte[32], "HmacSHA256"));
        byte[] prk = mac.doFinal(ikm);
        mac.init(new SecretKeySpec(prk, "HmacSHA256"));
        mac.update(info.getBytes("UTF-8"));
        mac.update((byte) 1);
        return Arrays.copyOf(mac.doFinal(), len);
    }

    /**
     * 离线自检：① M/N 与 BoringSSL 注释里的坐标一致 ② 群律自洽 ③ 双方握手得同一把密钥
     * ④ 错口令得不同密钥。返回 null 表示全通过。
     */
    static String selftest() {
        try {
            Ed25519.Point n = Ed25519.N, m = Ed25519.M;
            String nx = new BigInteger("49918732221787544735331783592030787422991506689877079631459872391322455579424")
                    .compareTo(n.x.mod(Ed25519.P)) == 0 ? "ok" : "x 不符";
            String ny = new BigInteger("54629554431565467720832445949441049581317094546788069926228343916274969994000")
                    .compareTo(n.y.mod(Ed25519.P)) == 0 ? "ok" : "y 不符";
            if (!"ok".equals(nx) || !"ok".equals(ny)) return "N 点坐标与 BoringSSL 注释不一致（" + nx + "/" + ny + "）";

            String mx = new BigInteger("31406539342727633121250288103050113562375374900226415211311216773867585644232")
                    .compareTo(m.x.mod(Ed25519.P)) == 0 ? "ok" : "x 不符";
            String my = new BigInteger("21177308356423958466833845032658859666296341766942662650232962324899758529114")
                    .compareTo(m.y.mod(Ed25519.P)) == 0 ? "ok" : "y 不符";
            if (!"ok".equals(mx) || !"ok".equals(my)) return "M 点坐标与 BoringSSL 注释不一致（" + mx + "/" + my + "）";

            // (l)·B 应该是单位元
            if (!Arrays.equals(Ed25519.mul(Ed25519.L, Ed25519.BASE).encode(),
                    Ed25519.Point.identity().encode())) {
                return "l·B 不是单位元，群运算有误";
            }
            // 2B 往返编解码
            byte[] two = Ed25519.mul(BigInteger.valueOf(2), Ed25519.BASE).encode();
            if (!Arrays.equals(Ed25519.decode(two).encode(), two)) return "点编解码不闭合";

            byte[] pwd = "123456".getBytes("UTF-8");
            Spake2 a = Spake2.client(pwd);
            Spake2 b = new Spake2(false, null, null, null, null).generateForTest(pwd);
            if (a.message().length != 32 || b.message().length != 32) return "消息长度不是 32";
            if (!a.finish(b.message())) return "A 处理 B 的消息失败";
            if (!b.finish(a.message())) return "B 处理 A 的消息失败";

            byte[] probe = new byte[PEER_INFO_SIZE];
            byte[] ct = a.encrypt(probe);
            if (b.decrypt(ct) == null) return "双方密钥不一致（A 加密的数据 B 解不开）";

            Spake2 c = Spake2.client("000000".getBytes("UTF-8"));
            Spake2 d = new Spake2(false, null, null, null, null).generateForTest("111111".getBytes("UTF-8"));
            d.finish(c.message());
            if (c.finish(d.message())) {
                if (c.decrypt(encTry(d)) != null) return "不同口令居然也能对上，链路有误";
            }
            return null;
        } catch (Throwable t) {
            return "异常: " + t;
        }
    }

    private static byte[] encTry(Spake2 s) {
        try { return s.encrypt(new byte[16]); } catch (Throwable t) { return new byte[0]; }
    }

    /** 测试用：以指定角色生成（selftest 需要造一个 bob 上下文） */
    private Spake2 generateForTest(byte[] password) {
        return new Spake2(isClient, null, null, null, null).generate(password);
    }
}
