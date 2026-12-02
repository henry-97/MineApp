package com.henry.appmanager;

import java.math.BigInteger;

/**
 * Ed25519 的最小群运算实现（纯 Java，零第三方依赖）。
 *
 * 只实现 SPAKE2 需要的那几样：点加、倍点、标量乘、压缩/解压。
 * 用扩展坐标（X:Y:Z:T）避免每次点加都做模逆；只在编码成 32 字节时做一次逆。
 *
 * 参数与 RFC 8032 / BoringSSL 一致：p = 2^255-19，a = -1。
 */
final class Ed25519 {

    static final BigInteger P = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19));
    static final BigInteger L = new BigInteger("7237005577332262213973186563042994240857116359379907606001950938285454250989");
    private static final BigInteger TWO = BigInteger.valueOf(2);
    private static final BigInteger EIGHT = BigInteger.valueOf(8);
    private static final BigInteger THREE = BigInteger.valueOf(3);
    private static final BigInteger FOUR = BigInteger.valueOf(4);

    /** d = -121665/121666 mod p */
    static final BigInteger D = BigInteger.valueOf(-121665)
            .multiply(BigInteger.valueOf(121666).modInverse(P)).mod(P);
    private static final BigInteger D2 = D.shiftLeft(1).mod(P);
    /** sqrt(-1) = 2^((p-1)/4) mod p */
    private static final BigInteger SQRT_M1 = TWO.modPow(P.subtract(BigInteger.ONE).divide(FOUR), P);

    static final class Point {
        final BigInteger x, y, z, t;

        Point(BigInteger x, BigInteger y, BigInteger z, BigInteger t) {
            this.x = x; this.y = y; this.z = z; this.t = t;
        }

        static Point identity() {
            return new Point(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO);
        }

        /** 压缩：32 字节，y 的小端 + 最高位放 x 的奇偶 */
        byte[] encode() {
            BigInteger zi = z.modInverse(P);
            BigInteger ax = x.multiply(zi).mod(P);
            BigInteger ay = y.multiply(zi).mod(P);
            byte[] out = toLittle(ay, 32);
            if (ax.testBit(0)) out[31] |= (byte) 0x80;
            return out;
        }
    }

    static Point add(Point p, Point q) {
        BigInteger a = p.y.subtract(p.x).multiply(q.y.subtract(q.x)).mod(P);
        BigInteger b = p.y.add(p.x).multiply(q.y.add(q.x)).mod(P);
        BigInteger c = p.t.multiply(D2).multiply(q.t).mod(P);
        BigInteger d = p.z.shiftLeft(1).multiply(q.z).mod(P);
        BigInteger e = b.subtract(a);
        BigInteger f = d.subtract(c);
        BigInteger g = d.add(c);
        BigInteger h = b.add(a);
        return new Point(e.multiply(f).mod(P), g.multiply(h).mod(P),
                f.multiply(g).mod(P), e.multiply(h).mod(P));
    }

    static Point dbl(Point p) {
        BigInteger a = p.x.multiply(p.x).mod(P);
        BigInteger b = p.y.multiply(p.y).mod(P);
        BigInteger c = p.z.multiply(p.z).shiftLeft(1).mod(P);
        BigInteger h = a.add(b);
        BigInteger e = h.subtract(p.x.add(p.y).multiply(p.x.add(p.y)).mod(P));
        BigInteger g = a.subtract(b);
        BigInteger f = c.add(g);
        return new Point(e.multiply(f).mod(P), g.multiply(h).mod(P),
                f.multiply(g).mod(P), e.multiply(h).mod(P));
    }

    /** 标量乘：k 个小端字节 */
    static Point mul(byte[] k, Point p) {
        return mul(new BigInteger(1, reverse(k)), p);
    }

    static Point mul(BigInteger k, Point p) {
        Point r = Point.identity();
        for (int i = k.bitLength() - 1; i >= 0; i--) {
            r = dbl(r);
            if (k.testBit(i)) r = add(r, p);
        }
        return r;
    }

    /** 解压；不在曲线上返回 null */
    static Point decode(byte[] b) {
        if (b == null || b.length != 32) return null;
        byte[] yb = b.clone();
        boolean sign = (yb[31] & 0x80) != 0;
        yb[31] &= 0x7f;
        BigInteger y = new BigInteger(1, reverse(yb));
        if (y.compareTo(P) >= 0) return null;

        BigInteger y2 = y.multiply(y).mod(P);
        BigInteger u = y2.subtract(BigInteger.ONE).mod(P);
        BigInteger v = D.multiply(y2).add(BigInteger.ONE).mod(P);
        if (v.signum() == 0) return null;

        BigInteger x2 = u.multiply(v.modInverse(P)).mod(P);
        BigInteger x = x2.modPow(P.add(THREE).divide(EIGHT), P);
        if (!x.multiply(x).subtract(x2).mod(P).equals(BigInteger.ZERO)) {
            x = x.multiply(SQRT_M1).mod(P);
        }
        if (!x.multiply(x).subtract(x2).mod(P).equals(BigInteger.ZERO)) return null;
        if (x.signum() == 0 && sign) return null;
        if (x.testBit(0) != sign) x = P.subtract(x);

        return new Point(x, y, BigInteger.ONE, x.multiply(y).mod(P));
    }

    static final Point BASE = decode(hex("5866666666666666666666666666666666666666666666666666666666666666"));

    /** SPAKE2 的两个固定点，取值与 BoringSSL 的注释一致 */
    static final Point M = decode(hex("5ada7e4bf6ddd9adb6626d32131c6b5c51a1e347a3478f53cfcf441b88eed12e"));
    static final Point N = decode(hex("10e3df0ae37d8e7a99b5fe74b44672103dbddcbd06af680d71329a11693bc778"));

    // ---- 小工具 ----

    static byte[] hex(String s) {
        byte[] o = new byte[s.length() / 2];
        for (int i = 0; i < o.length; i++) {
            o[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        }
        return o;
    }

    static byte[] reverse(byte[] b) {
        byte[] o = new byte[b.length];
        for (int i = 0; i < b.length; i++) o[i] = b[b.length - 1 - i];
        return o;
    }

    /** 大端整数 → 定长小端字节 */
    static byte[] toLittle(BigInteger v, int len) {
        byte[] be = v.toByteArray();
        byte[] out = new byte[len];
        for (int i = 0; i < len && i < be.length; i++) out[i] = be[be.length - 1 - i];
        return out;
    }
}
