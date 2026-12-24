package com.henry.appmanager;

import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509ExtendedKeyManager;
import javax.net.ssl.X509TrustManager;

/**
 * 常驻 PTY 会话：一条 TLS 连接上开一个交互式 shell，后续命令走 stdin，避免每条命令 fork。
 *
 * 协议要点（均实测）：
 *   1) 服务名必须显式带命令：shell,v2,pty:/system/bin/sh -i
 *      只写 shell,v2,pty: 会起登录 shell，部分 ROM 启动即报 "/0: inaccessible or not found"
 *   2) 流控：设备每发一帧 WRTE，我方必须回 OKAY，否则 adbd 不再处理 stdin
 *   3) id 方向：我方发出的包 arg0=我方 localId，arg1=设备 remoteId
 *   4) shell v2 帧：[streamId 1B][length 4B][payload]，stdin=0 stdout=1 stderr=2
 */
final class AdbPty {

    private static final int A_CNXN = 0x4e584e43;
    private static final int A_OPEN = 0x4e45504f;
    private static final int A_OKAY = 0x59414b4f;
    private static final int A_CLSE = 0x45534c43;
    private static final int A_WRTE = 0x45545257;
    private static final int A_STLS = 0x534c5453;

    private static final String TAG = "MineAppPty";

    private Socket raw;
    private SSLSocket ssl;
    private InputStream in;
    private OutputStream out;
    private int localId = 1;
    private int remoteId = -1;
    private int seq = 0;
    // 流式 shell,v2 帧解析状态：单个 A_WRTE 可能拼有多帧，单帧也可能跨多个 A_WRTE。
    private final byte[] v2Hdr = new byte[5];
    private int v2HdrPos = 0;
    private int v2CurSid = -1;
    private int v2CurRem = 0;

    private AdbPty() { }

    /** 建连并打开常驻 shell。 */
    static AdbPty open(File dir, String host, int port) throws Exception {
        AdbPty p = new AdbPty();
        p.connect(dir, host, port);
        return p;
    }

    private void connect(File dir, String host, int port) throws Exception {
        KeyPair kp = AdbKey.ensureKey(dir);
        X509Certificate cert = AdbKey.cert(dir);

        raw = new Socket(host, port);
        raw.setTcpNoDelay(true);
        raw.setSoTimeout(15000);
        raw.getOutputStream().write(packet(A_CNXN, 0x01000001, 1024 * 1024, "host::\0".getBytes("UTF-8")));

        Log.i(TAG, "① 已发明文 CNXN");
        byte[] h = new byte[24];
        readFully(raw.getInputStream(), h);
        if (le32(h, 0) != A_STLS) throw new IllegalStateException("期待 STLS");
        byte[] ack = new byte[24];
        System.arraycopy(h, 0, ack, 0, 12);
        putLe32(ack, 20, A_STLS ^ 0xffffffff);
        raw.getOutputStream().write(ack);
        Log.i(TAG, "② 已回 STLS");

        SSLContext ctx = context(kp, cert);
        ssl = (SSLSocket) ctx.getSocketFactory().createSocket(raw, host, port, true);
        ssl.setEnabledProtocols(new String[]{"TLSv1.3"});
        ssl.setSoTimeout(20000);
        in = ssl.getInputStream();
        out = ssl.getOutputStream();
        ssl.startHandshake();
        Log.i(TAG, "③ TLS 握手完成 " + ssl.getSession().getProtocol());

        byte[] h2 = new byte[24];
        readFully(in, h2);
        Log.i(TAG, "④ 收到 TLS 后首包");
        if (le32(h2, 0) != A_CNXN) throw new IllegalStateException("TLS 后期待 CNXN");
        int len = le32(h2, 12);
        if (len > 0) readFully(in, new byte[len]);

        // 打开常驻 shell
        out.write(packet(A_OPEN, localId, 0,
                "shell,v2,pty:/system/bin/sh -i\0".getBytes("UTF-8")));
        out.flush();

        long deadline = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < deadline) {
            Msg m = readMsg(3000);
            if (m == null) continue;
            if (m.cmd == A_OKAY && m.arg1 == localId) {
                remoteId = m.arg0;
                break;
            }
            if (m.cmd == A_CLSE) throw new IllegalStateException("shell 打不开");
        }
        if (remoteId < 0) throw new IllegalStateException("未收到 OKAY");
        Log.i(TAG, "常驻 shell 就绪 remote=" + remoteId);
        readUntilMarker(null, 800);   // 吃掉首个提示符
        // 关掉 PTY 回显与 mksh 80 列行编辑横滚，避免长命令输出大量 '\r ... <' 干扰流控与回显。
        // 即使老机型没有 stty，exec() 仍用引号拆分起止标记隔离回显，双保险。
        try {
            exec("stty -echo 2>/dev/null; set +o emacs 2>/dev/null; set +o vi 2>/dev/null", 3000);
        } catch (Exception initErr) {
            Log.w(TAG, "PTY 初始化静默回显失败（继续沿用标记隔离）: " + initErr);
        }
    }

    /** 执行一条命令，返回 stdout（已去掉回显与提示符）。 */
    String exec(String cmd, int timeoutMs) throws Exception {
        int id = ++seq;
        String bMark = "__B" + id + "__";
        String eMark = "__M" + id + "__";
        // 🔴 必须剥掉结尾的 ';'：上层有若干处按 `xxx;` 循环拼接（补做限制、清任务、
        //    strictBucket 迁移），拼完必然以 ';' 结尾。若直接接 "; echo ..." 会得到
        //    "restricted;; echo __M5__$?"，mksh 在**交互模式**下把顶层的 ';;' 判为语法错误，
        //    整行不执行、标记永不出现（表现为「等待标记超时」，极易误判成分包写入不够）。
        //    普通连接走 `sh -c "...;"`，尾分号无害，所以这个问题只在 PTY 路径暴露。
        String c = cmd.trim();
        while (c.endsWith(";")) c = c.substring(0, c.length() - 1).trim();
        if (c.length() == 0) c = ":";   // 全被剥空时用空命令占位，避免又拼出 "; echo"
        // 用引号拆分起止标记：命令回显里是字面 `"__B"5"__"` / `"__M"5"__$?"`，
        // 不会命中真实的 `__B5__` / `__M5__0`，彻底杜绝 80 列横滚多 '\r' 导致的回显泄漏。
        String line = "echo \"__B\"" + id + "\"__\"; " + c + "; echo \"__M\"" + id + "\"__$?\"\r";
        byte[] body = line.getBytes("UTF-8");

        // 🔴 分包写入 stdin：终端输入缓冲（n_tty 行缓冲 4096B）容量有限，
        // 一次性灌入长命令会被截断或阻塞，表现为标记永远不出现。
        // 每块 512B、块间留 2ms 让内核消化。
        final int CHUNK = 512;
        for (int off = 0; off < body.length; off += CHUNK) {
            int n = Math.min(CHUNK, body.length - off);
            ByteBuffer bb = ByteBuffer.allocate(5 + n).order(ByteOrder.LITTLE_ENDIAN);
            bb.put((byte) 0).putInt(n);          // streamId=0 stdin
            bb.put(body, off, n);
            out.write(packet(A_WRTE, localId, remoteId, bb.array()));
            out.flush();
            if (off + n < body.length) {
                try {
                    Thread.sleep(2);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw ie;
                }
            }
        }

        String rawOut = readUntilMarker(eMark, timeoutMs > 0 ? timeoutMs : 8000);
        if (rawOut == null) throw new IllegalStateException("等待标记超时");
        String extracted = extractBetweenMarkers(rawOut, bMark, eMark);
        if (extracted == null) throw new IllegalStateException("未找到标记");
        return extracted;
    }

    private String readUntilMarker(String mark, int timeoutMs) throws Exception {
        ByteArrayOutputStream outBuf = new ByteArrayOutputStream();
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            Msg m = readMsg(5000);
            if (m == null) continue;
            if (m.cmd == A_CLSE) throw new IllegalStateException("shell 已关闭");
            if (m.cmd != A_WRTE || m.arg1 != localId) {
                if (m.cmd != A_OKAY) {   // OKAY 是正常流控回包，不刷日志
                    Log.d(TAG, "跳过 cmd=0x" + Integer.toHexString(m.cmd) + " a1=" + m.arg1);
                }
                continue;
            }
            if (m.data.length > 0) {
                feedShellV2(m.data, 0, m.data.length, outBuf);
            }
            // 流控：必须回 OKAY，否则 adbd 不再处理后续 stdin
            out.write(packet(A_OKAY, localId, remoteId, new byte[0]));
            out.flush();
            if (mark == null) {
                if (outBuf.size() > 0) return outBuf.toString("UTF-8");
            } else {
                String cur = outBuf.toString("UTF-8");
                if (indexOfMarkerWithDigit(cur, mark) >= 0) return cur;
            }
        }
        String partial = outBuf.toString("UTF-8");
        Log.w(TAG, "标记超时 mark=" + mark + " 已收 " + partial.length() + " 字节: "
                + partial.replace("\r", "\\r").replace("\n", "\\n"));
        return null;
    }

    /**
     * 流式解析 shell,v2 字节流：正确处理「单 A_WRTE 含多条子帧」与「单条子帧跨多个 A_WRTE」。
     * 旧版只按 offset=0 读第一条子帧并丢弃尾部，快输出时直接把 __Mxxx__0 标记吞掉。
     */
    void feedShellV2(byte[] data, int off, int len, ByteArrayOutputStream dst) {
        int pos = off;
        int end = off + len;
        while (pos < end) {
            if (v2CurRem == 0) {
                int need = 5 - v2HdrPos;
                int take = Math.min(need, end - pos);
                System.arraycopy(data, pos, v2Hdr, v2HdrPos, take);
                v2HdrPos += take;
                pos += take;
                if (v2HdrPos == 5) {
                    v2CurSid = v2Hdr[0] & 0xff;
                    v2CurRem = le32(v2Hdr, 1);
                    v2HdrPos = 0;
                    if (v2CurRem < 0 || v2CurRem > (4 << 20)) {
                        throw new IllegalStateException("shell v2 帧长异常: " + v2CurRem);
                    }
                    if (v2CurSid == 3 && v2CurRem == 0) {
                        throw new IllegalStateException("shell 已退出");
                    }
                }
            } else {
                int take = Math.min(v2CurRem, end - pos);
                if (v2CurSid == 1 || v2CurSid == 2) {
                    if (dst.size() + take <= (4 << 20)) {
                        dst.write(data, pos, take);
                    }
                } else if (v2CurSid == 3) {
                    throw new IllegalStateException("shell 已退出");
                }
                pos += take;
                v2CurRem -= take;
            }
        }
    }

    /** 仅测试用构造（不连 socket），用于桌面单测 feedShellV2。 */
    static AdbPty newForTest() {
        return new AdbPty();
    }

    /** 从原始输出中截取 bMark 与 eMark+<数字> 之间的正文，彻底剥离回显与提示符。 */
    static String extractBetweenMarkers(String rawOut, String bMark, String eMark) {
        if (rawOut == null || eMark == null) return null;
        int endIdx = indexOfMarkerWithDigit(rawOut, eMark);
        if (endIdx < 0) return null;
        int start = 0;
        if (bMark != null && !bMark.isEmpty()) {
            int bi = rawOut.indexOf(bMark);
            if (bi >= 0 && bi < endIdx) {
                start = bi + bMark.length();
                while (start < endIdx && (rawOut.charAt(start) == '\r' || rawOut.charAt(start) == '\n')) {
                    start++;
                }
            } else {
                int nl = rawOut.indexOf('\r');
                if (nl >= 0 && nl < endIdx) start = nl + 1;
            }
        }
        String text = rawOut.substring(start, endIdx);
        return text.replace("\r\n", "\n").replace("\r", "\n").trim();
    }

    /** 找到「标记 + 数字」的位置；回显里的字面 "$?" 不会命中。 */
    private static int indexOfMarkerWithDigit(String s, String mark) {
        int from = 0;
        while (true) {
            int i = s.indexOf(mark, from);
            if (i < 0) return -1;
            int j = i + mark.length();
            if (j < s.length() && Character.isDigit(s.charAt(j))) return i;
            from = i + 1;
        }
    }

    /** 连接是否仍然可用（供上层判断要不要重建）。 */
    boolean alive() {
        try {
            return ssl != null && !ssl.isClosed() && ssl.isConnected();
        } catch (Throwable t) {
            return false;
        }
    }

    void close() {
        try { if (ssl != null) ssl.close(); } catch (Throwable ignored) { }
        try { if (raw != null) raw.close(); } catch (Throwable ignored) { }
    }

    // ---------------- 基础 I/O ----------------

    private static final class Msg {
        int cmd, arg0, arg1, len;
        byte[] data = new byte[0];
    }

    private Msg readMsg(int timeoutMs) throws Exception {
        ssl.setSoTimeout(Math.max(3000, timeoutMs));
        byte[] h = new byte[24];
        try {
            readFully(in, h);
        } catch (java.net.SocketTimeoutException e) {
            return null;
        }
        Msg m = new Msg();
        m.cmd = le32(h, 0);
        m.arg0 = le32(h, 4);
        m.arg1 = le32(h, 8);
        m.len = le32(h, 12);
        if (m.len > 0 && m.len < (1 << 20)) {
            m.data = new byte[m.len];
            // 🔴 头部读完后必须放宽超时：若在 TLS 记录中途超时，
            //    SSLSocket 的后续读取会错位，表现为「静默丢一帧」。
            ssl.setSoTimeout(Math.max(10000, timeoutMs));
            readFully(in, m.data);
        }
        return m;
    }

    private static byte[] packet(int command, int arg0, int arg1, byte[] data) {
        ByteBuffer b = ByteBuffer.allocate(24 + data.length).order(ByteOrder.LITTLE_ENDIAN);
        int chk = 0;
        for (byte x : data) chk += (x & 0xff);
        b.putInt(command).putInt(arg0).putInt(arg1).putInt(data.length)
                .putInt(chk).putInt(command ^ 0xffffffff);
        b.put(data);
        return b.array();
    }

    private static void readFully(InputStream in, byte[] buf) throws Exception {
        int got = 0;
        while (got < buf.length) {
            int r = in.read(buf, got, buf.length - got);
            if (r <= 0) throw new java.io.EOFException("读失败 " + got + "/" + buf.length);
            got += r;
        }
    }

    private static int le32(byte[] b, int off) {
        return (b[off] & 0xff) | ((b[off + 1] & 0xff) << 8)
                | ((b[off + 2] & 0xff) << 16) | ((b[off + 3] & 0xff) << 24);
    }

    private static void putLe32(byte[] b, int off, int v) {
        b[off] = (byte) (v & 0xff);
        b[off + 1] = (byte) ((v >> 8) & 0xff);
        b[off + 2] = (byte) ((v >> 16) & 0xff);
        b[off + 3] = (byte) ((v >> 24) & 0xff);
    }

    private static SSLContext context(KeyPair kp, X509Certificate cert) throws Exception {
        final PrivateKey priv = kp.getPrivate();
        final X509Certificate c = cert;
        X509ExtendedKeyManager km = new X509ExtendedKeyManager() {
            @Override public String chooseClientAlias(String[] kt, java.security.Principal[] is, Socket s) { return "k"; }
            @Override public String chooseEngineClientAlias(String[] kt, java.security.Principal[] is, javax.net.ssl.SSLEngine e) { return "k"; }
            @Override public String[] getClientAliases(String kt, java.security.Principal[] is) { return new String[]{"k"}; }
            @Override public String chooseServerAlias(String kt, java.security.Principal[] is, Socket s) { return null; }
            @Override public String[] getServerAliases(String kt, java.security.Principal[] is) { return null; }
            @Override public X509Certificate[] getCertificateChain(String a) { return new X509Certificate[]{c}; }
            @Override public PrivateKey getPrivateKey(String a) { return priv; }
        };
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(new javax.net.ssl.KeyManager[]{km}, new TrustManager[]{TRUST_ALL}, null);
        return ctx;
    }

    private static final X509TrustManager TRUST_ALL = new X509TrustManager() {
        @Override public void checkClientTrusted(X509Certificate[] c, String a) { }
        @Override public void checkServerTrusted(X509Certificate[] c, String a) { }
        @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
    };
}
