package com.henry.appmanager;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 应用管理器的数据层：把早期 Python 服务端的取数与批量操作逐条移植过来。
 *
 * 与原实现的差异仅在于传输层 —— 不再走 HTTP，直接调用 {@link AdbClient}。
 * 排序规则、解析逻辑、成功判定全部保持一致。
 */
public class AdbService {

    private static final String TAG = "AdbService";
    /** 正式版关掉逐条命令日志；Log.w 的异常告警保留，方便用户报 bug 时抓 */
    private static final boolean DEBUG = false;
    /** 包名快照必须看到设备端结束标记才算完整，不能用“取 3 次里最长”赌运气。 */
    private static final String PKG_SNAPSHOT_SENTINEL = "__MINEAPP_PKGS_END__=";
    private static final int PKG_SNAPSHOT_TRIES = 3;
    private static final int PKG_SNAPSHOT_MIN_ROWS = 8;
    private static final String HOST = "127.0.0.1";

    /** Android 11+ 的 adbd 均支持 shell protocol v2；legacy shell 在部分 ROM 会丢多行输出。 */
    private static boolean useShellV2() {
        return android.os.Build.VERSION.SDK_INT >= 30;
    }
    /**
     * adbd 的 TCP 端口。默认 5555 —— 绝大多数用户不用改，保持旧版体验。
     *
     * 只有用户主动在「操作指引」里点「自定义其他 adb tcp 端口」才会改成别的值，
     * 存在 SharedPreferences（adb_port）里，重启 App 后仍然生效。
     * 🔴 改端口后必须 drop() 断开旧连接，否则 conn() 会一直复用连在旧端口上的 transport。
     */
    private volatile int port = 5555;
    /** 端口合法区间：1024 以下需要 root，adb tcpip 会直接失败 */
    public static final int PORT_MIN = 1024;
    public static final int PORT_MAX = 65535;

    /**
     * 全量 AOT 编译建议预留的可用内存（MB）。
     *
     * 实测抖音极速版编译时 dex2oat 的 RSS 峰值 2.2GB，期间 lmkd 连杀十几个后台进程。
     * 留 2.5GB 作为门槛：低于这个数基本必然失败，提前拦住比让用户干等 10 分钟好。
     */
    private static final int AOT_NEED_MB = 2560;

    /** 设计容量缓存：-1 = 还没探测 */
    private volatile int designMahCache = -1;
    /** user / auto / device / default —— 界面据此提示数据来源 */
    private volatile String designSrc = "default";
    /** 探测不到、用户也没填时的兜底值 */
    private static final int DESIGN_FALLBACK_MAH = 5000;

    private static final Map<Integer, String> HEALTH_TEXT = new HashMap<Integer, String>();
    static {
        HEALTH_TEXT.put(1, "未知");
        HEALTH_TEXT.put(2, "良好");
        HEALTH_TEXT.put(3, "过热");
        HEALTH_TEXT.put(4, "损坏");
        HEALTH_TEXT.put(5, "过压");
        HEALTH_TEXT.put(6, "故障");
        HEALTH_TEXT.put(7, "过冷");
    }

    private static final Pattern MEM_TOTAL =
            Pattern.compile("MemTotal:\\s+(\\d+)\\s+kB");
    private static final Pattern MEM_AVAIL =
            Pattern.compile("MemAvailable:\\s+(\\d+)\\s+kB");

    private final AdbClient.Log log;
    private AdbClient.KeyMaterial key;
    /** 最近一次全量刷新读到的限制名单，供补做复用一个来源，不重复跑 appops 查询 */
    private Set<String> lastRestricted = new HashSet<String>();
    /** 本地增删限制名单的版本号，防止并发查询用旧结果覆盖（见 markRestricted） */
    private volatile int restrictEpoch = 0;

    public AdbService(AdbClient.Log log) {
        this.log = log;
    }

    /**
     * 全进程共用同一个实例。
     *
     * MainActivity 与 KeepAliveService 若各建一个实例，就是两条独立的 transport，
     * 未授权时各弹一次授权框 —— 这也是「连续弹好几次」的来源之一。
     */
    private static AdbService shared;
    /** ApplicationContext，只用于 PackageManager 取应用名 */
    private static android.content.Context appCtx;

    public static synchronized AdbService shared(android.content.Context ctx, AdbClient.Log log) {
        if (shared == null) {
            AdbService s = new AdbService(log);
            // 保留 ApplicationContext：取应用名要用 PackageManager，不能持有 Activity
            appCtx = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
            try {
                s.initKey(ctx.getFilesDir());
            } catch (Exception e) {
                Log.w(TAG, "密钥初始化失败: " + e);
            }
            // 读回通道配置。明文端口存 adb_port，无线（TLS）端口单独存 wifi_port，
            // 两者不能混用——无线端口是 mDNS 发现的，和 5555 语义完全不同。
            try {
                android.content.SharedPreferences sp =
                        appCtx.getSharedPreferences("app", 0);
                s.tlsMode = sp.getBoolean("adb_tls", false);
                s.tlsDir = new java.io.File(appCtx.getFilesDir(), "pair");
                if (s.tlsMode) {
                    // 0 表示还没发现过：conn() 会现做一次 mDNS
                    int wp = sp.getInt("wifi_port", 0);
                    if (wp < PORT_MIN) {
                        // 旧版本把无线端口混存在 adb_port 里（当时没有独立的 wifi_port），
                        // 升级后做一次迁移，否则会读到 0、白等一轮 mDNS 超时。
                        int legacy = sp.getInt("adb_port", 0);
                        if (legacy >= PORT_MIN && legacy != 5555) {
                            wp = legacy;
                            try { sp.edit().putInt("wifi_port", wp).commit(); }
                            catch (Throwable ignored) { }
                        }
                    }
                    s.port = wp;
                } else {
                    int tp = sp.getInt("tcp_port", -1);
                    if (tp >= PORT_MIN && tp <= PORT_MAX) {
                        s.port = tp;
                    } else {
                        int saved = sp.getInt("adb_port", 5555);
                        int wp = sp.getInt("wifi_port", 0);
                        // 兼容修复：旧版 conn() 曾误把动态无线端口写进 adb_port，遇到与 wifi_port 相同时回退 5555
                        if (saved >= PORT_MIN && saved <= PORT_MAX && saved != wp) s.port = saved;
                        else s.port = 5555;
                    }
                }
            } catch (Throwable ignored) { }
            shared = s;
        }
        return shared;
    }

    public void initKey(java.io.File dir) throws Exception {
        AdbClient tmp = new AdbClient(log);
        tmp.initKey(dir);
        key = tmp.exportKey();
    }

    // ---------- 连接管理 ----------
    //
    // 整个进程只维持一条到 adbd 的连接，所有命令复用它。
    //
    // 之前是「每条命令重新建连接」，代价很大：127.0.0.1:5555 上每个 TCP 连接
    // 在 adbd 眼里都是一条独立的 transport，未授权的密钥会为**每一条** transport
    // 单独弹一次「允许 USB 调试吗」。一次首屏加载要跑 6~8 条命令，于是用户会
    // 连续看到好几次授权框。
    //
    // 改成复用后：一次授权（勾选「一律允许」后永久有效），之后不再弹框。
    // 串行由 lock 保证；读命令在「流还没开起来」时自动重连重试一次，
    // 写命令不重试，避免 pm disable-user 被执行两遍。

    private AdbClient conn;
    private final Object lock = new Object();

    /** 无线调试（_adb-tls-connect）模式：走 TLS + 客户端证书，不再走 5555 明文 */
    private volatile boolean tlsMode;
    /** 配对与 TLS 用的密钥目录（files/pair） */
    private java.io.File tlsDir;
    /** 端口重发现的退避：同一端口 10 秒内只查一次，避免失败即重查的重试风暴 */
    private long lastRediscoverAt;
    private int lastRediscoverPort = -1;
    /** 避免重复在后台尝试将无线 TLS 升级为 tcpip:5555 */
    private static volatile boolean idlePromoteTried;
    /** 避免重复在后台尝试由 Shizuku 升级/预热持久 tcpip:5555 保活通道 */
    private static volatile boolean shizukuPromoteTried;

    /**
     * 为明文 TCP 连接装载密钥：优先使用无线配对密钥（files/pair/adb_key.der，
     * SPAKE2 配对后公钥已在设备 /data/misc/adb/adb_keys 中，可免弹窗直接通过 5555 认证），
     * 并把历史 USB 密钥（files/adbkey.pk8）设为备用密钥，保证老用户 USB 授权也零弹窗。
     */
    private void applyTcpKeys(AdbClient c) {
        java.io.File dir = tlsDir != null
                ? tlsDir : (appCtx != null ? new java.io.File(appCtx.getFilesDir(), "pair") : null);
        AdbClient.KeyMaterial pairKm = AdbKey.loadKeyMaterial(dir);
        if (pairKm != null) {
            c.applyKey(pairKm);
            if (key != null) c.applyAltKey(key);
        } else if (key != null) {
            c.applyKey(key);
        }
    }

    /** 常驻 PTY 会话（无线模式下的小命令专用，单条约 2ms，省掉每条一次完整往返） */
    private AdbPty pty;
    private final Object ptyLock = new Object();
    /** 只打一次「为什么没走 PTY」，避免刷屏 */
    private boolean ptySkipLogged;

    /** 建连失败（命令尚未发出）才允许回退普通连接；exec 失败绝不重试，避免写命令执行两遍 */
    private static final class PtyUnavailableException extends Exception {
        PtyUnavailableException(Throwable cause) { super(cause); }
    }

    /**
     * 大输出命令不能走 PTY：本端若提前放弃读取，设备子进程会永久卡在
     * n_tty_write，攒几条后 adbd 就不再回应新的 OPEN（历史踩过）。
     */
    private static final String[] PTY_BLOCK = {
            "dumpsys", "logcat", "ps -a", "ps -e", "pm list", "cat /proc",
            "df ", "du ", "ls -l", "cmd package compile", "pm compile",
            "pm install", "cmd package install", "mineapp_local_install",
            "app_process", "cmd appops "
    };

    /** 限制/归档等关键操作的内存诊断环（最近 100 条），避免被 ROM logcat 刷屏挤掉。 */
    private static final int OP_DIAG_MAX = 100;
    private static final java.util.ArrayDeque<String> OP_DIAG_RING =
            new java.util.ArrayDeque<String>();

    private static void opDiag(String msg) {
        if (msg == null || msg.isEmpty()) return;
        String ts = new java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.US)
                .format(new java.util.Date());
        synchronized (OP_DIAG_RING) {
            OP_DIAG_RING.addLast(ts + "  " + msg);
            while (OP_DIAG_RING.size() > OP_DIAG_MAX) OP_DIAG_RING.removeFirst();
        }
    }

    /** 给 LogShareProvider 导出用，独立于系统 logcat 缓冲区。 */
    static String opDiagTail() {
        StringBuilder sb = new StringBuilder();
        synchronized (OP_DIAG_RING) {
            for (String s : OP_DIAG_RING) sb.append(s).append('\n');
        }
        return sb.toString();
    }

    private String currentChannelName() {
        if (ShizukuShell.active()) return "shizuku";
        if (RootShell.active()) return "root";
        return tlsMode ? "wifi_adb" : "tcp_adb";
    }

    private int resolvePkgUid(String pkg) {
        if (appCtx == null || pkg == null || pkg.isEmpty()) return -1;
        try {
            android.content.pm.ApplicationInfo ai =
                    appCtx.getPackageManager().getApplicationInfo(pkg, 0);
            return ai != null ? ai.uid : -1;
        } catch (Throwable ignored) {
            return -1;
        }
    }

    private static boolean ptySuitable(String cmd) {
        if (cmd == null || cmd.length() == 0) return false;
        // 长命令留在普通连接：终端行缓冲上限 4096，超过必被截断。
        // AdbPty 内部已按 512B 分包写 stdin，3800 以下是安全的。
        if (cmd.length() > 3800) return false;
        String c = cmd.toLowerCase(java.util.Locale.ROOT);
        for (String k : PTY_BLOCK) {
            if (c.contains(k)) return false;
        }
        return true;
    }

    private AdbClient conn() throws Exception {
        if (conn != null && conn.isConnected()) return conn;
        if (conn != null) { conn.close(); conn = null; }
        AdbClient c = new AdbClient(log);
        if (tlsMode) {
            java.io.File dir = tlsDir != null
                    ? tlsDir : new java.io.File(appCtx.getFilesDir(), "pair");
            // 端口未知（刚切到无线通道、或缓存被清）时先发现一次
            if (port < PORT_MIN) {
                Log.i(TAG, "无线通道但端口未知，先做 mDNS 发现");
                int p = rediscoverConnectPort();
                if (p >= PORT_MIN) {
                    port = p;
                    try {
                        appCtx.getSharedPreferences("app", 0).edit()
                                .putInt("wifi_port", p).commit();
                    } catch (Throwable ignored) { }
                } else {
                    throw new java.io.IOException(
                            "无线调试端口未知：请先在设置里点「配对」建立无线连接");
                }
            }
            Log.i(TAG, "TLS 连接尝试 port=" + port + " dir=" + dir);
            try {
                c.connectTls(dir, HOST, port);
                markPairOk(true);          // 真的连上了 = 设备侧确实信任这把密钥
            } catch (Exception first) {
                // _adb-tls-connect 的端口每次开关无线调试 / 换网都会变
                // （2026-12-02 实测：缓存的 39115 失效，实际变成 42917）。
                // 缓存值连不上时重新用 mDNS 发现一次；拿不到新端口就抛原异常。
                Log.w(TAG, "TLS 连接 " + port + " 失败: " + first);
                // 端口没人监听 ≠ 配对失效（多半是无线调试被关/端口变了），不要误判；
                // 其余（TLS 握手被拒、握手后被立刻断开）才是设备不认这把密钥 ——
                // 典型场景：用户在系统里「清除配对的设备」后，本地密钥文件还在。
                if (!(first instanceof java.net.ConnectException)) markPairOk(false);
                // 同一端口 10 秒内只重发现一次：mDNS 命中同一端口只需约 40ms，
                // 不设退避的话，每次连接失败都会触发一轮发现，形成重试风暴。
                long nowMs = System.currentTimeMillis();
                if (lastRediscoverPort == port && nowMs - lastRediscoverAt < 10000) {
                    throw first;
                }
                lastRediscoverAt = nowMs;
                lastRediscoverPort = port;
                int fresh = rediscoverConnectPort();
                Log.i(TAG, "重发现端口结果: " + fresh + "（原 " + port + "）");
                if (fresh <= 0 || fresh == port) {
                    if (AdbAutoRecover.isEnabled(appCtx)
                            && AdbAutoRecover.isReady(appCtx)
                            && isWifiConnected(appCtx)
                            && AdbAutoRecover.recoverBlocking(appCtx, "conn-tls", false)
                            && conn != null && conn.isConnected()) {
                        return conn;
                    }
                    throw first;
                }
                Log.i(TAG, "端口 " + port + " 连不上，重新发现为 " + fresh);
                try { c.close(); } catch (Throwable ignored) { }
                port = fresh;
                try {
                    appCtx.getSharedPreferences("app", 0).edit()
                            .putInt("wifi_port", fresh).commit();
                } catch (Throwable ignored) { }
                c = new AdbClient(log);
                c.connectTls(dir, HOST, fresh);
                markPairOk(true);
            }
        } else {
            Log.i(TAG, "明文连接尝试 port=" + port);
            applyTcpKeys(c);
            try {
                c.connect(HOST, port);
            } catch (java.net.ConnectException ce) {
                // 5555 未监听（典型：手机刚重启）且本机曾完成无线配对、当前已连 WLAN：
                // 若用户此时已打开无线调试，自动重发现无线端口连上并异步升回持久 tcpip:5555。
                java.io.File dir = tlsDir != null
                        ? tlsDir : (appCtx != null ? new java.io.File(appCtx.getFilesDir(), "pair") : null);
                long nowMs = System.currentTimeMillis();
                if (dir != null && new java.io.File(dir, "adb_key.der").exists()
                        && isWifiConnected(appCtx)
                        && (lastRediscoverPort != -5555 || nowMs - lastRediscoverAt >= 10000)) {
                    lastRediscoverPort = -5555;
                    lastRediscoverAt = nowMs;
                    boolean wifiAdbOn = false;
                    try {
                        wifiAdbOn = android.provider.Settings.Global.getInt(
                                appCtx.getContentResolver(), "adb_wifi_enabled", 0) == 1;
                    } catch (Throwable ignored) { }
                    // 若无线调试本来就是关的（典型：手机刚重启）且具备自动恢复条件，
                    // 直接跳过 6 秒无意义的 mDNS 空等，立刻自动拉起无线调试并恢复 tcpip:5555。
                    if (!wifiAdbOn
                            && AdbAutoRecover.isEnabled(appCtx)
                            && AdbAutoRecover.isReady(appCtx)
                            && AdbAutoRecover.recoverBlocking(appCtx, "conn", false)
                            && conn != null && conn.isConnected()) {
                        return conn;
                    }
                    int fresh = rediscoverConnectPort();
                    if (fresh >= PORT_MIN) {
                        Log.i(TAG, "本地 " + port + " 未开，自动发现无线调试端口 " + fresh + " 接续");
                        try { c.close(); } catch (Throwable ignored) { }
                        AdbClient wc = new AdbClient(log);
                        try {
                            wc.connectTls(dir, HOST, fresh);
                            markPairOk(true);
                            tlsMode = true;
                            port = fresh;
                            try {
                                appCtx.getSharedPreferences("app", 0).edit()
                                        .putInt("wifi_port", fresh)
                                        .putBoolean("adb_tls", true)
                                        .putString("execChannel", "wifi")
                                        .commit();
                            } catch (Throwable ignored) { }
                            idlePromoteTried = false;
                            c = wc;
                        } catch (Exception we) {
                            try { wc.close(); } catch (Throwable ignored) { }
                            throw ce;
                        }
                    } else if (AdbAutoRecover.isEnabled(appCtx)
                            && AdbAutoRecover.isReady(appCtx)
                            && AdbAutoRecover.recoverBlocking(appCtx, "conn", false)
                            && conn != null && conn.isConnected()) {
                        return conn;
                    } else {
                        throw ce;
                    }
                } else {
                    throw ce;
                }
            }
        }
        conn = c;
        if (DEBUG) Log.i(TAG, "新建 adbd 连接，后续命令复用这条 transport");
        return c;
    }

    /**
     * 重新用 mDNS 找 _adb-tls-connect 端口；找不到返回 0。
     *
     * 只能在 worker 线程调用：NsdManager 的服务回调投递在主线程，
     * 这里阻塞等待时主线程仍能处理回调，因此不会死锁；反过来就会。
     */
    private int rediscoverConnectPort() {
        return discoverFreshWirelessPort(6000);
    }

    int discoverFreshWirelessPort(long timeoutMs) {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            Log.w(TAG, "主线程不做端口重新发现（会死锁）");
            return 0;
        }
        final java.util.concurrent.CountDownLatch latch =
                new java.util.concurrent.CountDownLatch(1);
        final int[] found = {0};
        Mdns mdns = new Mdns(appCtx, PairClient.TYPE_CONNECT, new Mdns.OnPort() {
            @Override public void onPort(int p, String host) {
                found[0] = p;
                latch.countDown();
            }
            @Override public void onFail(String why) {
                Log.w(TAG, "重新发现端口失败: " + why);
                latch.countDown();
            }
        });
        try {
            mdns.start(timeoutMs);
            latch.await(timeoutMs + 2000L, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        } catch (Throwable t) {
            Log.w(TAG, "重新发现端口异常: " + t);
        } finally {
            try { mdns.stop(); } catch (Throwable ignored) { }
        }
        return found[0];
    }

    /**
     * 与 AOSP AdbWirelessDebuggingPreferenceController.isWifiConnected() 同口径的无 Root 预检：
     * 检查是否存在活跃的 TRANSPORT_WIFI 网络（不要求具备外网连通性）。
     */
    public static boolean isWifiConnected(android.content.Context ctx) {
        if (ctx == null) return true;
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager)
                    ctx.getSystemService(android.content.Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            android.net.Network[] nets = cm.getAllNetworks();
            if (nets == null) return false;
            for (android.net.Network n : nets) {
                android.net.NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                if (nc != null && nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)) {
                    return true;
                }
            }
            return false;
        } catch (Throwable ignored) {
            return true;
        }
    }

    /** 配对成功后调用：切到无线调试端口，并断开旧的明文连接。 */
    public static void enableWireless(android.content.Context ctx, int connectPort) {
        android.content.Context c = ctx.getApplicationContext() != null
                ? ctx.getApplicationContext() : ctx;
        try {
            c.getSharedPreferences("app", 0).edit()
                    .putInt("wifi_port", connectPort)
                    .putBoolean("adb_tls", true)
                    .putString("execChannel", "wifi")
                    .commit();
        } catch (Throwable ignored) { }
        AdbService s = shared;
        if (s != null) {
            s.port = connectPort;
            s.tlsMode = true;
            s.tlsDir = new java.io.File(c.getFilesDir(), "pair");
            idlePromoteTried = false;
            synchronized (s.lock) { s.drop(); }
            Log.i(TAG, "已切换到无线调试端口 " + connectPort);
        }
    }

    /**
     * 通过已授权的无线调试 TLS 通道主动发送 ADB 协议 `tcpip:<port>`（默认 5555），
     * 让 adbd 在无需 Root、无需电脑的前提下重启并持久监听本地 TCP 端口。
     *
     * 为什么必须做这一步：
     *   Android / HyperOS 会在换网、熄屏或一段时间后自动关闭无线调试（adb_wifi_enabled=0），
     *   导致退出 App 一段时间后直接掉线；而一旦通过无线调试开启 127.0.0.1:5555，
     *   即使无线调试随后关闭、Wi-Fi 断开甚至无障碍被系统回收，5555 通道依然持续有效直到手机重启。
     *   同时因为 SPAKE2 配对已把 files/pair/adb_key.der 公钥写入设备 adb_keys，
     *   静默探针连接 5555 可零弹窗认证；若个别 ROM 不支持则无损保留无线 TLS 通道。
     */
    public static boolean promoteWirelessToTcpip(android.content.Context ctx) {
        return promoteWirelessToTcpip(ctx, false);
    }

    /**
     * @param keepChannel true 时只把本地 tcpip:5555 升级并预热为保活备用通道，
     *                    不覆写用户选中的 execChannel（例如 Shizuku 通道保活）。
     */
    private static boolean promoteWirelessToTcpip(android.content.Context ctx, boolean keepChannel) {
        return promoteWirelessToTcpip(ctx, keepChannel, 0);
    }

    static boolean promoteWirelessToTcpip(android.content.Context ctx, boolean keepChannel, int knownWifiPort) {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            Log.w(TAG, "主线程不做 tcpip 升级");
            return false;
        }
        AdbService s = shared;
        if (s == null || ctx == null) return false;
        android.content.Context c = ctx.getApplicationContext() != null
                ? ctx.getApplicationContext() : ctx;
        int targetPort = s.tcpPort();
        if (targetPort < PORT_MIN || targetPort > PORT_MAX) targetPort = 5555;

        // 1) 若 5555 已经在监听且静默认证直接通过，无需重启 adbd，直接切过去
        AdbClient already = s.tryConnectTcpSilent(targetPort);
        if (already != null) {
            switchToTcpChannel(c, s, targetPort, already, keepChannel);
            Log.i(TAG, "本地 tcpip:" + targetPort + " 已就绪，"
                    + (keepChannel ? "已绑定为保活热备通道" : "直接切到持久本地 ADB 通道"));
            return true;
        }

        // 2) 通过已配对的无线 TLS 通道向 adbd 发送协议级 tcpip:<targetPort>
        java.io.File pairDir = s.tlsDir != null
                ? s.tlsDir : new java.io.File(c.getFilesDir(), "pair");
        if (!new java.io.File(pairDir, "adb_key.der").exists()) {
            Log.w(TAG, "缺少配对密钥，跳过 tcpip 升级");
            return false;
        }
        int wifiPort = knownWifiPort >= PORT_MIN
                ? knownWifiPort
                : (s.tlsMode ? s.port : c.getSharedPreferences("app", 0).getInt("wifi_port", 0));
        if (wifiPort < PORT_MIN) wifiPort = s.rediscoverConnectPort();
        if (wifiPort < PORT_MIN) {
            Log.w(TAG, "未发现无线调试端口，跳过 tcpip 升级");
            return false;
        }

        AdbClient tls = new AdbClient(s.log);
        boolean sent = false;
        try {
            try {
                tls.connectTls(pairDir, HOST, wifiPort);
            } catch (Exception first) {
                try { tls.close(); } catch (Throwable ignored) { }
                int fresh = s.rediscoverConnectPort();
                if (fresh < PORT_MIN || fresh == wifiPort) throw first;
                wifiPort = fresh;
                tls = new AdbClient(s.log);
                tls.connectTls(pairDir, HOST, wifiPort);
            }
            s.markPairOk(true);
            String reply = tls.tcpip(targetPort);
            Log.i(TAG, "已通过无线 TLS 发送 tcpip:" + targetPort + " 响应=" + reply);
            sent = true;
        } catch (Throwable t) {
            Log.w(TAG, "通过无线 TLS 发送 tcpip:" + targetPort + " 失败: " + t);
        } finally {
            try { tls.close(); } catch (Throwable ignored) { }
        }
        if (!sent) return false;

        // adbd 正在重启：先清掉旧连接，再轮询等待 127.0.0.1:<targetPort> 静默握手通过
        synchronized (s.lock) { s.drop(); }
        for (int i = 0; i < 16; i++) {
            try { Thread.sleep(i == 0 ? 450 : 300); } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                break;
            }
            AdbClient tcp = s.tryConnectTcpSilent(targetPort);
            if (tcp != null) {
                switchToTcpChannel(c, s, targetPort, tcp, keepChannel);
                Log.i(TAG, "tcpip:" + targetPort + " 静默认证成功（第 " + (i + 1)
                        + " 次探测），" + (keepChannel ? "已就绪为保活通道" : "已切到持久本地 ADB 通道"));
                AdbAutoRecover.onWirelessPromoted(c, s);
                Bridge.notifyRecovered();
                return true;
            }
        }

        // 兜底：若该 ROM 拒绝了 5555 或未静默放行，重发现新的无线 TLS 端口并保持无线通道可用
        if (!keepChannel) {
            Log.w(TAG, "tcpip:" + targetPort + " 未在 5 秒内静默就绪，回退保持无线 TLS 通道");
            int freshWifi = s.rediscoverConnectPort();
            if (freshWifi >= PORT_MIN) {
                enableWireless(c, freshWifi);
            }
        }
        return false;
    }

    /** 供常驻服务在空闲时把旧版遗留的无线 TLS 会话一次性静默升级为持久 tcpip:5555。 */
    public static void promoteIfWirelessIdle(android.content.Context ctx) {
        if (idlePromoteTried || compilingPkg != null) return;
        AdbService s = shared;
        if (s == null || !s.tlsMode || ctx == null) return;
        if (ShizukuShell.active() || RootShell.active()) return;
        idlePromoteTried = true;
        final android.content.Context app = ctx.getApplicationContext() != null
                ? ctx.getApplicationContext() : ctx;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    promoteWirelessToTcpip(app);
                } catch (Throwable t) {
                    Log.w(TAG, "后台升级 tcpip 异常: " + t);
                }
            }
        }, "tcpip-promote").start();
    }

    /**
     * 获得 Shizuku 授权后，后台自动升级并预热持久 tcpip:5555 保活通道：
     * 这样即便 Shizuku 稍后被系统杀掉或用户手动退出，AdbService 也能零弹窗无缝切到
     * 127.0.0.1:5555 继续保活（包括归档快捷方式 10s 自动回档与后台守护）。
     *
     * 三路自适应：
     *  1) 本地 5555 已通且静默认证通过 → 直接绑定为保活热备；
     *  2) Shizuku 以 Root（uid=0）运行 → 幂等写入 MineApp 公钥至 /data/misc/adb/adb_keys
     *     并 setprop service.adb.tcp.port 5555 + ctl.restart adbd → 静默认证验证通过；
     *  3) Shizuku 以非 Root shell（uid=2000）运行且本机已有无线配对密钥 → 若无线调试关闭
     *     且已连 Wi-Fi，临时借 WRITE_SECURE_SETTINGS 拉起 adb_wifi_enabled=1，走协议级
     *     tcpip:5555 升级后再恢复原开关状态。
     */
    public static void promoteFromShizukuAsync(android.content.Context ctx, boolean force) {
        if (ctx == null || compilingPkg != null) return;
        if (!force && shizukuPromoteTried) return;
        if (!ShizukuShell.enabled) return;
        shizukuPromoteTried = true;
        final android.content.Context app = ctx.getApplicationContext() != null
                ? ctx.getApplicationContext() : ctx;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    promoteFromShizuku(app);
                } catch (Throwable t) {
                    Log.w(TAG, "Shizuku 升级 tcpip:5555 异常: " + t);
                }
            }
        }, "shizuku-tcpip-promote").start();
    }

    public static void promoteIfShizukuIdle(android.content.Context ctx) {
        if (shizukuPromoteTried || compilingPkg != null) return;
        if (ctx == null || !ShizukuShell.active()) return;
        promoteFromShizukuAsync(ctx, false);
    }

    public static boolean promoteFromShizuku(android.content.Context ctx) {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) return false;
        AdbService s = shared;
        if (s == null || ctx == null) return false;
        if (!ShizukuShell.usable()) return false;

        android.content.Context app = ctx.getApplicationContext() != null
                ? ctx.getApplicationContext() : ctx;
        int targetPort = s.tcpPort();
        if (targetPort < PORT_MIN || targetPort > PORT_MAX) targetPort = 5555;

        // 1) 5555 已经就绪且静默认证直接通过：绑定热备，确保 Shizuku 退出后立刻接管
        AdbClient already = s.tryConnectTcpSilent(targetPort);
        if (already != null) {
            switchToTcpChannel(app, s, targetPort, already, true);
            Log.i(TAG, "Shizuku 保活检查：tcpip:" + targetPort + " 已就绪，Shizuku 退出后将无缝接管");
            return true;
        }

        // 2) 检查 Shizuku 实际运行身份（uid=0 Root 模式 vs uid=2000 ADB Shell 模式）
        String uid = "";
        try {
            uid = ShizukuShell.run("id -u", 3000).trim();
        } catch (Throwable ignored) { }

        if ("0".equals(uid)) {
            // Root 模式 Shizuku：可直接写入本机公钥（零弹窗）并开启 tcpip:<targetPort>
            String pubLine = s.exportAdbPubKeyLine();
            if (pubLine != null && !pubLine.isEmpty()) {
                String safePub = pubLine.replace("'", "'\"'\"'");
                try {
                    ShizukuShell.run(
                            "mkdir -p /data/misc/adb && "
                            + "touch /data/misc/adb/adb_keys && "
                            + "(grep -Fq '" + safePub + "' /data/misc/adb/adb_keys "
                            + "|| printf '%s\\n' '" + safePub + "' >> /data/misc/adb/adb_keys) && "
                            + "chown system:shell /data/misc/adb/adb_keys 2>/dev/null; "
                            + "chmod 0640 /data/misc/adb/adb_keys 2>/dev/null; true", 5000);
                } catch (Throwable t) {
                    Log.w(TAG, "Shizuku(root) 写入 adb_keys 失败: " + t);
                }
            }
            try {
                ShizukuShell.run("setprop service.adb.tcp.port " + targetPort
                        + " ; setprop ctl.restart adbd", 8000);
            } catch (Throwable t) {
                Log.w(TAG, "Shizuku(root) 重启 adbd 失败: " + t);
                return false;
            }
            for (int i = 0; i < 16; i++) {
                try { Thread.sleep(i == 0 ? 450 : 300); } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
                AdbClient tcp = s.tryConnectTcpSilent(targetPort);
                if (tcp != null) {
                    switchToTcpChannel(app, s, targetPort, tcp, true);
                    Log.i(TAG, "Shizuku(root) 已成功升级持久 tcpip:" + targetPort
                            + "（第 " + (i + 1) + " 次探测），Shizuku 退出后仍可保活");
                    return true;
                }
            }
            Log.w(TAG, "Shizuku(root) 已执行 tcpip:" + targetPort + "，但静默认证未在 5s 内就绪");
            return false;
        }

        // 3) 非 Root Shizuku（uid=2000）：SELinux 禁止 shell 直接改 service.adb.tcp.port；
        //    若本机已有无线配对密钥（files/pair/adb_key.der），借助 Shizuku 的 WRITE_SECURE_SETTINGS
        //    在连 Wi-Fi 时临时拉起无线调试，发送协议级 tcpip:<targetPort>，完成后恢复无线调试原状态。
        java.io.File pairDir = s.tlsDir != null
                ? s.tlsDir : new java.io.File(app.getFilesDir(), "pair");
        if (new java.io.File(pairDir, "adb_key.der").exists() && isWifiConnected(app)) {
            boolean turnedWifiAdbOn = false;
            try {
                String cur = ShizukuShell.run("settings get global adb_wifi_enabled", 3000).trim();
                if (!"1".equals(cur)) {
                    ShizukuShell.run("settings put global adb_wifi_enabled 1", 3000);
                    turnedWifiAdbOn = true;
                    try { Thread.sleep(1500); } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                    }
                }
                boolean ok = promoteWirelessToTcpip(app, true);
                if (ok) {
                    Log.i(TAG, "Shizuku(shell) 已借无线配对密钥静默升级持久 tcpip:" + targetPort
                            + "，Shizuku 退出后仍可保活");
                    return true;
                }
            } catch (Throwable t) {
                Log.w(TAG, "Shizuku(shell) 经无线调试升级 tcpip 失败: " + t);
            } finally {
                if (turnedWifiAdbOn) {
                    try { ShizukuShell.run("settings put global adb_wifi_enabled 0", 3000); }
                    catch (Throwable ignored) { }
                }
            }
        } else {
            Log.i(TAG, "Shizuku 为非 Root(uid=" + uid
                    + ") 且缺少本地无线配对密钥，SELinux 不允许 shell 直接开 5555（无线配对一次即可支持自动保活）");
        }
        return false;
    }

    /** 构造本应用标准 adb_keys 公钥行（用于 Root Shizuku 静默预授权 5555）。 */
    private String exportAdbPubKeyLine() {
        try {
            if (key != null) {
                if (key.pubStr != null && !key.pubStr.trim().isEmpty()) {
                    return key.pubStr.trim();
                }
                if (key.blob != null && key.blob.length > 0) {
                    return android.util.Base64.encodeToString(key.blob, android.util.Base64.NO_WRAP)
                            + " app@android";
                }
            }
        } catch (Throwable ignored) { }
        return null;
    }

    AdbClient probeTcpSilent(int tcpPort) {
        return tryConnectTcpSilent(tcpPort);
    }

    void attachLiveTcp(android.content.Context c, int tcpPort, AdbClient liveConn, boolean keepChannel) {
        switchToTcpChannel(c, this, tcpPort, liveConn, keepChannel);
    }

    private AdbClient tryConnectTcpSilent(int tcpPort) {
        AdbClient c = new AdbClient(log);
        try {
            applyTcpKeys(c);
            c.connect(HOST, tcpPort, false);
            return c;
        } catch (Throwable ignored) {
            try { c.close(); } catch (Throwable ignored2) { }
            return null;
        }
    }

    private static void switchToTcpChannel(android.content.Context c, AdbService s,
                                           int tcpPort, AdbClient liveConn) {
        switchToTcpChannel(c, s, tcpPort, liveConn, false);
    }

    private static void switchToTcpChannel(android.content.Context c, AdbService s,
                                           int tcpPort, AdbClient liveConn, boolean keepChannel) {
        synchronized (s.lock) {
            s.drop();
            s.tlsMode = false;
            s.port = tcpPort;
            s.conn = liveConn;
        }
        try {
            android.content.SharedPreferences.Editor ed = c.getSharedPreferences("app", 0).edit()
                    .putBoolean("adb_tls", false)
                    .putBoolean("adb_pair_ok", true)
                    .putInt("tcp_port", tcpPort)
                    .putInt("adb_port", tcpPort);
            if (!keepChannel) ed.putString("execChannel", "adb");
            ed.commit();
        } catch (Throwable ignored) { }
        AdbAutoRecover.ensurePermissionAsync(c);
    }

    /**
     * 配对完成后把用户带回当前 MineApp 包名对应的主界面。
     *
     * MIUI 会拦截 AccessibilityService 发起的后台 startActivity，但 shell 通道
     * 建立后可以执行 `am start`；这里复用当前 AdbService 的单例连接，并只对
     * “连接尚未就绪”做有限重试，避免把同一条写命令无限重复执行。
     */
    public static boolean bringSelfToFront(android.content.Context ctx) {
        AdbService s = shared;
        if (s == null || ctx == null) return false;
        String pkg = ctx.getPackageName();
        String cmd = "am start -n " + pkg + "/com.henry.appmanager.MainActivity";
        for (int i = 0; i < 6; i++) {
            String out = s.shellQuick(cmd, 8000);
            String text = out == null ? "" : out.trim();
            if (text.contains("Starting:")
                    || text.contains("Activity not started")
                    || text.contains("Warning:")) {
                Log.i(TAG, "shell 已把 App 拉回前台: " + text.replace('\n', ' '));
                return true;
            }
            if (!text.isEmpty()) {
                Log.w(TAG, "shell 拉回 App 未确认: " + text.replace('\n', ' '));
            }
            try {
                Thread.sleep(600);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }

    /**
     * 切到「无线 ADB」通道（TLS）。端口用缓存的 wifi_port；
     * 没缓存就留 0，由 conn() 首次连接时现做一次 mDNS 发现。
     */
    public static void enableWirelessMode(android.content.Context ctx) {
        android.content.Context c = ctx.getApplicationContext() != null
                ? ctx.getApplicationContext() : ctx;
        int saved = 0;
        try {
            android.content.SharedPreferences sp = c.getSharedPreferences("app", 0);
            saved = sp.getInt("wifi_port", 0);
            if (saved < PORT_MIN) {
                // 兼容旧版本：无线端口当时混存在 adb_port 里
                int legacy = sp.getInt("adb_port", 0);
                if (legacy >= PORT_MIN && legacy != 5555) {
                    saved = legacy;
                    sp.edit().putInt("wifi_port", saved).commit();
                }
            }
            sp.edit().putBoolean("adb_tls", true).commit();
        } catch (Throwable ignored) { }
        AdbService s = shared;
        if (s != null) {
            s.tlsMode = true;
            s.tlsDir = new java.io.File(c.getFilesDir(), "pair");
            s.port = saved;          // 0 表示待发现
            synchronized (s.lock) { s.drop(); }
            Log.i(TAG, "已切到无线 ADB 通道，缓存端口=" + saved);
        }
    }

    /** 当前是否处于无线 TLS 模式（供冷启动中转页判断通道状态，避免无故断开已有连接）。 */
    boolean isTlsMode() {
        return tlsMode;
    }

    /**
     * 临时还原已归档应用（用于「建标」创建的桌面快捷方式）：
     *   - 单次 shell 探测禁用 / 未安装 / 暂停三种状态，兼容复合状态逐层解除；
     *   - 系统应用通过 L2 uninstall / L3 Binder 卸载归档 → cmd package install-existing，
     *     按记录返回 "binder" 或 "uninstall"（L3 退台直达 Binder，省掉必败的 L2 尝试）；
     *   - 已通过 disable-user 归档 → pm enable，返回 "disable"；
     *   - 通过 cmd package suspend --user 0 暂停归档 → cmd package unsuspend，返回 "suspend"；
     *   - 本身已处于启用状态 → 返回 "already_active"；
     *   - 调试通道未连接或执行失败 → 返回 null。
     */
    String wakeTempArchived(String pkg) {
        if (pkg == null || pkg.isEmpty() || !pkg.matches("[a-zA-Z0-9._]+")) return null;
        if (!"ok".equals(state())) return null;
        try {
            String probe = sh("pm list packages -d --user 0 " + pkg
                    + " ; echo ===ACTIVE=== ; pm list packages --user 0 " + pkg
                    + " ; echo ===USER0=== ; dumpsys package " + pkg + " | grep 'User 0:'");
            boolean isDisabled = false;
            boolean isActive = false;
            boolean isSuspended = false;
            int section = 0; // 0=disabled, 1=active, 2=user0
            String want = "package:" + pkg;
            if (probe != null) {
                for (String raw : probe.split("\n")) {
                    String line = raw.trim();
                    if ("===ACTIVE===".equals(line)) { section = 1; continue; }
                    if ("===USER0===".equals(line)) { section = 2; continue; }
                    if (section == 0 && want.equals(line)) {
                        isDisabled = true;
                    } else if (section == 1 && want.equals(line)) {
                        isActive = true;
                    } else if (section == 2 && line.contains("User 0:") && line.contains("suspended=true")) {
                        isSuspended = true;
                    }
                }
            }
            if (isActive && !isDisabled && !isSuspended) {
                return "already_active";
            }

            String primaryMode = null;
            if (!isActive) {
                String r = sh("cmd package install-existing " + pkg).toLowerCase(java.util.Locale.ROOT);
                if (!r.contains("installed for user") && !r.contains("success")) {
                    // Android 7.x（API 24–25）尚未把 install-existing 迁入 cmd package，回退 pm install-existing
                    r = sh("pm install-existing " + pkg).toLowerCase(java.util.Locale.ROOT);
                }
                if (!r.contains("installed for user") && !r.contains("success")) {
                    return null;
                }
                String tier = getArchiveTier(pkg);
                primaryMode = ArchiveShortcut.MODE_BINDER.equals(tier)
                        ? ArchiveShortcut.MODE_BINDER : ArchiveShortcut.MODE_UNINSTALL;
                // install-existing 后复查是否仍残留禁用或暂停态（复合状态兜底）
                if (!isDisabled && isPkgDisabledForUser0(pkg)) isDisabled = true;
                if (!isSuspended && isPkgSuspendedForUser0(pkg)) isSuspended = true;
            }
            if (isDisabled) {
                String r = sh("pm enable " + pkg).toLowerCase(java.util.Locale.ROOT);
                if (!r.contains("enabled") && !r.contains("success")) {
                    return null;
                }
                if (primaryMode == null) primaryMode = ArchiveShortcut.MODE_DISABLE;
            }
            if (isSuspended) {
                String r = sh("cmd package unsuspend --user 0 " + pkg).toLowerCase(java.util.Locale.ROOT);
                if (!r.contains("new suspended state: false") && isPkgSuspendedForUser0(pkg)) {
                    return null;
                }
                if (primaryMode == null) primaryMode = ArchiveShortcut.MODE_SUSPEND;
            }
            return primaryMode != null ? primaryMode : "already_active";
        } catch (Throwable t) {
            Log.w(TAG, "临时还原失败 " + pkg + ": " + t);
            return null;
        }
    }

    /** 按原归档方式重新归档（供退台自动归档调用，自动支持 L1→L2→L3→L4 跨系统升级）。 */
    boolean archiveOneWithMode(String pkg, String mode) {
        if (pkg == null || pkg.isEmpty() || !pkg.matches("[a-zA-Z0-9._]+")) return false;
        if (appCtx != null && pkg.equals(appCtx.getPackageName())) return false;
        if (!"ok".equals(state())) return false;
        try {
            return freezeOne(pkg, null, mode, true);
        } catch (Throwable t) {
            Log.w(TAG, "自动重归档失败 " + pkg + ": " + t);
            return false;
        }
    }

    /** 读取当前顶层焦点的 Activity 包名（抗输入法/音量条/Toast 干扰）；读不到返回 null。 */
    String detectTopFocusedPkg() {
        try {
            String out = sh("dumpsys window displays 2>/dev/null | grep -E 'mFocusedApp|mCurrentFocus'");
            if (out == null || out.isEmpty()) return null;
            String fromFocus = null;
            Pattern pat = Pattern.compile("\\bu\\d+\\s+([a-zA-Z0-9._]+)/");
            for (String line : out.split("\n")) {
                if (line.contains("mFocusedApp=")) {
                    Matcher m = pat.matcher(line);
                    if (m.find()) return m.group(1);
                } else if (fromFocus == null && line.contains("mCurrentFocus=")) {
                    Matcher m = pat.matcher(line);
                    if (m.find()) fromFocus = m.group(1);
                }
            }
            return fromFocus;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 关掉无线调试模式，回到 5555 明文（USB / 已升级的 tcpip）。 */
    public static void disableWireless(android.content.Context ctx) {
        android.content.Context c = ctx.getApplicationContext() != null
                ? ctx.getApplicationContext() : ctx;
        try {
            c.getSharedPreferences("app", 0).edit().putBoolean("adb_tls", false).commit();
        } catch (Throwable ignored) { }
        AdbService s = shared;
        if (s != null) {
            s.tlsMode = false;
            int tp = s.tcpPort();
            s.port = (tp >= PORT_MIN && tp <= PORT_MAX) ? tp : 5555;
            synchronized (s.lock) { s.drop(); }
        }
    }

    private void drop() {
        if (conn != null) {
            conn.close();
            conn = null;
        }
        // 🔴 pty 属于另一把锁：持 lock 无条件关会在别的线程 pty.exec() 中途掐断会话，
        //    命令可能已经执行却被判失败，而按设计写命令不重试 —— 等于静默漏执行。
        //    锁序固定为 lock → ptyLock → slowLock → longLock（三者内部均不碰 lock），不会死锁。
        synchronized (ptyLock) { closePtyQuiet(); }
        // 换端口/切通道后重查询连接与长连接同样要断，否则会继续连在旧端口/旧协议上
        synchronized (slowLock) {
            if (slowConn != null) {
                try { slowConn.close(); } catch (Throwable ignored) { }
                slowConn = null;
            }
        }
        synchronized (longLock) {
            if (longConn != null) {
                try { longConn.close(); } catch (Throwable ignored) { }
                longConn = null;
            }
        }
    }

    private void closePtyQuiet() {
        if (pty != null) {
            try { pty.close(); } catch (Throwable ignored) { }
            pty = null;
        }
    }

    /**
     * 走常驻 PTY 执行一条小命令。
     *
     * 只有「建连失败」抛 PtyUnavailableException —— 此时命令还没发出去，
     * 调用方回退到普通连接是安全的。一旦进入 exec，失败就直接往外抛：
     * 命令可能已经执行，再重试会让写命令跑两遍。
     */
    private String execPty(String cmd, int timeoutMs) throws Exception {
        long tEnter = System.currentTimeMillis();
        synchronized (ptyLock) {
            // 排队时长单独打：用来区分「这条命令自己慢」和「被前面某条命令堵住」。
            // 只看 Long monitor contention 是分不出来的（它只说等了多久，不说谁占着）。
            long waited = System.currentTimeMillis() - tEnter;
            if (waited > 500) Log.i(TAG, "PTY 排队 " + waited + "ms: " + brief(cmd));
            if (pty == null || !pty.alive()) {
                closePtyQuiet();
                java.io.File dir = tlsDir != null
                        ? tlsDir : new java.io.File(appCtx.getFilesDir(), "pair");
                try {
                    pty = AdbPty.open(dir, HOST, port);
                    Log.i(TAG, "PTY 会话建立 port=" + port);
                } catch (Exception e) {
                    throw new PtyUnavailableException(e);
                }
            }
            long t0 = System.currentTimeMillis();
            try {
                String r = pty.exec(cmd, timeoutMs);
                long dt = System.currentTimeMillis() - t0;
                if (dt > 1000) Log.i(TAG, "PTY 慢命令 " + dt + "ms: " + brief(cmd));
                return r;
            } catch (Exception e) {
                // 超时/断连后这条会话不可再信：丢弃，下次重建。
                // 不在这里重试 —— 命令可能已经执行过，重试会让写命令跑两遍。
                Log.w(TAG, "PTY 执行失败（" + (System.currentTimeMillis() - t0) + "ms），丢弃会话: " + e);
                closePtyQuiet();
                throw e;
            }
        }
    }

    /** 日志用：截断长命令，避免一条日志几百字符。 */
    private static String brief(String cmd) {
        if (cmd == null) return "null";
        String one = cmd.replace('\n', ' ').replace('\r', ' ');
        return one.length() > 70 ? one.substring(0, 70) + "…(" + cmd.length() + ")" : one;
    }

    /**
     * 写操作专用非 PTY 通道：在 ADB 无线/有线模式下优先直走 shell,v2,raw（零 PTY 回显、
     * 零 mksh 80 列行编辑横滚、严格单次执行不重试），Shizuku/Root 通道照常直通。
     */
    private String shWrite(String cmd, int timeoutMs) throws Exception {
        if (ShizukuShell.active()) {
            return ShizukuShell.run(cmd, timeoutMs);
        }
        if (RootShell.active()) {
            return RootShell.run(cmd, timeoutMs);
        }
        if (useShellV2()) {
            try {
                return shV2(cmd, timeoutMs, false).combined;
            } catch (AdbClient.AuthPendingException e) {
                throw e;
            } catch (AdbClient.StreamNotOpenedException e) {
                Log.w(TAG, "写命令 shell v2 未打开，回退 legacy: " + e);
            }
        }
        synchronized (lock) {
            try {
                return exec(cmd, timeoutMs, false);
            } catch (AdbClient.AuthPendingException e) {
                drop();
                throw e;
            } catch (AdbClient.StreamNotOpenedException e) {
                drop();
                return exec(cmd, timeoutMs, false);
            } catch (Exception e) {
                drop();
                throw e;
            }
        }
    }

    /** 归档写命令诊断：保留 shell v2 的 stdout / stderr / exitCode 分离结果。 */
    private static final class ShellDiag {
        final String stdout;
        final String stderr;
        final String combined;
        final int exitCode;
        final boolean v2;

        ShellDiag(String stdout, String stderr, String combined, int exitCode, boolean v2) {
            this.stdout = stdout == null ? "" : stdout;
            this.stderr = stderr == null ? "" : stderr;
            this.combined = combined == null ? "" : combined;
            this.exitCode = exitCode;
            this.v2 = v2;
        }
    }

    private static int logLen(String s) {
        return s == null ? 0 : s.length();
    }

    /** 日志安全截断：压成单行、去掉控制字符，避免 PM 输出把导出日志撑爆。 */
    private static String logClip(String s, int max) {
        if (s == null || s.isEmpty() || max <= 0) return "";
        StringBuilder b = new StringBuilder(Math.min(s.length(), max + 4));
        boolean lastSpace = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            char out = (c == '\r' || c == '\n' || c == '\t' || c < 0x20 || c == 0x7f)
                    ? ' ' : c;
            if (out == ' ') {
                if (!lastSpace && b.length() > 0) b.append(' ');
                lastSpace = true;
            } else {
                b.append(out);
                lastSpace = false;
            }
            if (b.length() >= max) return b.toString().trim() + "…";
        }
        return b.toString().trim();
    }

    /** 当前使用的 adbd 端口（默认 5555）。 */
    public int getPort() {
        return port;
    }

    /**
     * 当前是否有一条可用的普通连接（只读状态，不发起连接）。
     *
     * 给设置页判断「无线 ADB 已连接 / 未连接」用。不能用 state()：那会真的去连，
     * 断网时一次阻塞 5 秒，设置页就卡住了。
     */
    public boolean isLive() {
        try {
            return conn != null && conn.isConnected();
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 记录「设备侧是否认这把密钥」。
     *
     * 🔴 不能只看本地 `pair/adb_key.der` 在不在：用户在系统里清除配对设备后，
     *    本地密钥文件仍然存在，界面会显示「已配对」，实际每次连接都被 adbd 拒掉。
     *    所以 true 只在 TLS 连接成功后写，false 在握手被拒/被断开时写。
     */
    private void markPairOk(boolean ok) {
        try {
            if (appCtx == null) return;
            android.content.SharedPreferences sp = appCtx.getSharedPreferences("app", 0);
            if (sp.getBoolean("adb_pair_ok", true) == ok) return;
            sp.edit().putBoolean("adb_pair_ok", ok).apply();
            Log.i(TAG, "配对状态更新: " + ok);
        } catch (Throwable ignored) { }
    }

    /**
     * 改端口。只接受 1024–65535，越界直接忽略并返回 false。
     *
     * 🔴 必须 drop()：conn() 只在「连接已断开」时才重建，不断开的话会继续复用
     *    连在旧端口上的 transport，用户改了端口却毫无效果。
     */
    public boolean setPort(int p) {
        if (p < PORT_MIN || p > PORT_MAX) return false;
        boolean changed = (p != port);
        port = p;
        try {
            if (appCtx != null) {
                appCtx.getSharedPreferences("app", 0).edit()
                        .putInt("adb_port", p)
                        .putInt("tcp_port", p)
                        .apply();
            }
        } catch (Throwable ignored) { }
        if (changed) {
            synchronized (lock) { drop(); }
            Log.i(TAG, "端口改为 " + p + "，已断开旧连接");
        }
        return true;
    }

    /** 明文 adb tcp 端口；无线 TLS 使用动态端口，不能混用这两个值。 */
    public int tcpPort() {
        try {
            if (appCtx != null) {
                android.content.SharedPreferences sp = appCtx.getSharedPreferences("app", 0);
                int saved = sp.getInt("tcp_port", -1);
                if (saved >= PORT_MIN && saved <= PORT_MAX) return saved;
                // 兼容旧版明文自定义端口。无线模式下 adb_port 可能是动态 TLS 端口，
                // 绝不能把它显示成电脑要执行的 `adb tcpip` 端口。
                int legacy = sp.getInt("adb_port", 5555);
                if (!tlsMode && legacy >= PORT_MIN && legacy <= PORT_MAX) return legacy;
            }
        } catch (Throwable ignored) { }
        return 5555;
    }

    /**
     * 旁路命令：走**普通连接**（lock），和定位/索引用的长连接（longLock）互不阻塞。
     * 给「触摸监听」这类后台探活用 —— 它会阻塞几秒，绝不能占长连接。
     */
    public String shellQuick(String cmd, int timeoutMs) {
        try {
            return sh(cmd, timeoutMs);
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * 静默后台单次 shell（供息屏自动清理使用）：
     * 仅在当前已有可用通道（Root / Shizuku / 已连 ADB / 可静默直连本地 tcpip 端口）时执行，
     * 绝不触发无线调试自动恢复弹窗或 mDNS 扫描，避免息屏误唤醒。
     */
    boolean runQuietShell(String cmd, int timeoutMs) {
        try {
            if (RootShell.active() || ShizukuShell.active() || isLive()) {
                sh(cmd, timeoutMs, false);
                return true;
            }
            if (!tlsMode && appCtx != null) {
                int p = tcpPort();
                AdbClient tcp = tryConnectTcpSilent(p);
                if (tcp != null) {
                    switchToTcpChannel(appCtx, this, p, tcp, true);
                    sh(cmd, timeoutMs, false);
                    return true;
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "静默后台命令失败: " + t);
        }
        return false;
    }

    /** 带异常抛出的单次写命令入口（绝不重试），供本机 APK 安装区分断连/超时与 pm 输出。 */
    String shellOrThrow(String cmd, int timeoutMs) throws Exception {
        return sh(cmd, timeoutMs, false);
    }

    private String sh(String cmd) throws Exception {
        return sh(cmd, 30000, false);
    }

    /** 编译类命令可能耗时数十秒，需要单独放宽读超时。 */
    private String sh(String cmd, int timeoutMs) throws Exception {
        return sh(cmd, timeoutMs, false);
    }

    /**
     * @param retry 仅对幂等的读命令置 true：连接断了会重连再跑一次。
     *              写命令绝不能重试，否则可能重复执行。
     */
    private String sh(String cmd, int timeoutMs, boolean retry) throws Exception {
        return sh4(cmd, timeoutMs, retry, false, true);
    }

    /** 强制走 legacy 路径，供包快照做 v2/raw/PTY 三路交叉验证。 */
    private String shLegacy(String cmd, int timeoutMs, boolean retry, boolean raw) throws Exception {
        return sh4(cmd, timeoutMs, retry, raw, false);
    }

    private String sh4(String cmd, int timeoutMs, boolean retry, boolean raw, boolean allowV2)
            throws Exception {
        // 多通道版选了 Shizuku 通道且已授权 → 优先走 Shizuku；
        // 若 Shizuku 恰好在中途退出（binder 断开），无缝回退到已预热的本地 tcpip:5555 保活通道。
        if (ShizukuShell.active()) {
            try {
                return ShizukuShell.run(cmd, timeoutMs);
            } catch (Exception se) {
                if (ShizukuShell.alive() || !retry) throw se;
                Log.w(TAG, "Shizuku 已退出，自动切回持久本地 ADB 保活通道: " + se);
            }
        }
        // 选了 Root 通道 → 走本机 su，同样不依赖 ADB（以前只给 launcher.db 提权，
        // 其余命令仍走 ADB，没连 ADB 时 Root 通道等于不可用）
        if (RootShell.active()) {
            return RootShell.run(cmd, timeoutMs);
        }
        // 无线模式：小命令走常驻 PTY（单条约 2ms，省掉每条一次完整 TLS 往返）。
        // 大输出命令（dumpsys / ps / pm list…）留在下面的普通连接，
        // 否则本端提前放弃读取会把设备子进程卡在 n_tty_write。
        if (!raw && tlsMode && ptySuitable(cmd)) {
            try {
                return execPty(cmd, timeoutMs);
            } catch (PtyUnavailableException e) {
                Log.w(TAG, "PTY 不可用，回退普通连接: " + e.getCause());
            }
        }

        if (allowV2 && useShellV2()) {
            try {
                return shV2(cmd, timeoutMs, retry).combined;
            } catch (AdbClient.AuthPendingException e) {
                throw e;
            } catch (AdbClient.StreamNotOpenedException e) {
                // 流没打开 = 命令没执行，回退 legacy 是安全的
                Log.w(TAG, "shell v2 未打开，回退 legacy: " + e);
            } catch (Exception e) {
                Log.w(TAG, "shell v2 执行失败: " + e);
                if (!retry) throw e;
                // 读命令幂等，允许再用 legacy 试一次
            }
        }

        if (!raw && !ptySkipLogged) {
            ptySkipLogged = true;
            Log.i(TAG, "PTY 跳过: tlsMode=" + tlsMode
                    + " suitable=" + ptySuitable(cmd)
                    + " len=" + (cmd == null ? 0 : cmd.length())
                    + " cmd=" + (cmd == null ? "null" : cmd.substring(0, Math.min(60, cmd.length()))));
        }
        synchronized (lock) {
            try {
                return exec(cmd, timeoutMs, raw);
            } catch (AdbClient.AuthPendingException e) {
                // 手机上还挂着授权框，重试只会再弹一个，直接抛给上层提示用户
                drop();
                throw e;
            } catch (AdbClient.StreamNotOpenedException e) {
                // 流没开起来就断了 = 命令从未执行，任何命令重试都安全
                drop();
                Log.w(TAG, "连接失效，重连后重试: " + cmd);
                return exec(cmd, timeoutMs, raw);
            } catch (Exception e) {
                drop();
                if (!retry) throw e;
                return exec(cmd, timeoutMs, raw);
            }
        }
    }

    /**
     * ADB shell v2 一次性命令。HyperOS 4 / Android 17 的 legacy shell 会丢多行正文，
     * v2 由 adbd 显式分帧 stdout/stderr/exit code，不再依赖 legacy 输出路径。
     */
    private AdbClient.ShellV2Result shV2(String cmd, int timeoutMs, boolean retry) throws Exception {
        synchronized (lock) {
            for (int pass = 0; pass < 2; pass++) {
                try {
                    return conn().shellV2Raw(cmd, timeoutMs);
                } catch (AdbClient.AuthPendingException e) {
                    drop();
                    throw e;
                } catch (AdbClient.StreamNotOpenedException e) {
                    drop();
                    if (pass >= 1) throw e;
                } catch (Exception e) {
                    drop();
                    if (!retry || pass >= 1) throw e;
                }
            }
        }
        throw new IOException("shell v2 重试耗尽");
    }

    /**
     * 归档/还原写命令专用：与 sh() 的通道选择一致，但在 shell v2 可用时保留
     * stdout / stderr / 退出码分开供诊断日志使用。写命令默认 retry=false，绝不双执行。
     */
    private ShellDiag shDiag(String cmd, int timeoutMs, boolean retry) throws Exception {
        if (ShizukuShell.active() || RootShell.active()
                || (tlsMode && ptySuitable(cmd)) || !useShellV2()) {
            String out = sh(cmd, timeoutMs, retry);
            return new ShellDiag(out, "", out, -1, false);
        }
        try {
            AdbClient.ShellV2Result r = shV2(cmd, timeoutMs, retry);
            return new ShellDiag(r.stdout, r.stderr, r.combined, r.exitCode, true);
        } catch (AdbClient.AuthPendingException e) {
            throw e;
        } catch (AdbClient.StreamNotOpenedException e) {
            Log.w(TAG, "shell v2 未打开，回退 legacy: " + e);
        } catch (Exception e) {
            Log.w(TAG, "shell v2 执行失败: " + e);
            if (!retry) throw e;
        }
        String out = shLegacy(cmd, timeoutMs, retry, false);
        return new ShellDiag(out, "", out, -1, false);
    }

    /**
     * 大输出命令走 raw（管道）模式。
     *
     * PTY 下如果本端提前放弃读取，设备上的子进程会永久卡在 n_tty_write，
     * 留下无法回收的 dumpsys；攒几条之后 adbd 就不再回应新的 OPEN，
     * 表现为「刷新几次之后运存数据取不到」。
     */
    private String exec(String cmd, int timeoutMs, boolean raw) throws Exception {
        AdbClient c = conn();
        String out = c.shell(cmd, timeoutMs, raw);
        int nl = out.indexOf('\n');
        String head = nl > 0 ? out.substring(0, nl) : out;
        if (head.length() > 50) head = head.substring(0, 50);
        if (DEBUG) Log.i(TAG, "CMD[" + cmd + "] len=" + out.length() + " head=" + head);
        return out;
    }

    // ---------- 长任务专用连接 ----------

    /**
     * AOT 编译这类命令一跑就是几分钟到十几分钟。如果和普通命令共用同一条
     * transport + 同一把锁，编译期间「进性能调优页」「刷新列表」全部排队，
     * 界面表现为卡死。
     *
     * adbd 支持多条 transport，用同一把已授权的密钥再开一条专供长任务，
     * 普通命令立刻就能执行；密钥已在手机上「一律允许」，新连接不会再弹框。
     */
    private AdbClient longConn;
    private final Object longLock = new Object();

    /**
     * 重查询专用连接。
     *
     * 🔴 为什么必须单独一条：`reassertRestrictions` 里那句
     *    `printf … | xargs -P 4 … am get-standby-bucket …` 要跑 112 个包，
     *    实测单条 6~15 秒。它放普通连接会堵住 dumpsys / pm list 这些刷新主命令
     *    （实测 `Long monitor contention … sh() for 6.017s`），
     *    放 PTY 会堵住所有小命令（实测 ptyLock 被占 15.5 秒）。
     *    两条路都是用户可感知的卡顿，所以单开一条 transport + 一把锁。
     *
     * 不复用 `longLock`：那条连接给 `input tap/swipe` 触摸监听用，
     * 让点击排在批量查询后面 15 秒是不可接受的。
     */
    private AdbClient slowConn;
    private final Object slowLock = new Object();

    /** 给外部（如 aotsync 等只读重查询）用的独立重查询入口，不与 AOT 编译抢 longLock。 */
    public String shellSlow(String cmd, int timeoutMs) {
        try {
            return shSlow(cmd, timeoutMs);
        } catch (Exception e) {
            return "ERR: " + e;
        }
    }

    private String shSlow(String cmd, int timeoutMs) throws Exception {
        if (ShizukuShell.active()) {
            return ShizukuShell.run(cmd, timeoutMs);
        }
        if (RootShell.active()) {
            return RootShell.run(cmd, timeoutMs);
        }
        synchronized (slowLock) {
            if (slowConn == null || !slowConn.isConnected()) {
                if (slowConn != null) {
                    try { slowConn.close(); } catch (Throwable ignored) { }
                    slowConn = null;
                }
                AdbClient c = new AdbClient(log);
                if (tlsMode) {
                    java.io.File dir = tlsDir != null
                            ? tlsDir : new java.io.File(appCtx.getFilesDir(), "pair");
                    c.connectTls(dir, HOST, port);
                } else {
                    applyTcpKeys(c);
                    c.connect(HOST, port);
                }
                slowConn = c;
                Log.i(TAG, "重查询连接建立 port=" + port + " tls=" + tlsMode);
            }
            if (useShellV2()) {
                try {
                    return slowConn.shellV2Raw(cmd, timeoutMs).combined;
                } catch (AdbClient.StreamNotOpenedException e) {
                    Log.w(TAG, "重查询 shell v2 未打开，回退 legacy: " + e);
                } catch (Exception e) {
                    try { slowConn.close(); } catch (Throwable ignored) { }
                    slowConn = null;
                    throw e;
                }
            }
            try {
                return slowConn.shell(cmd, timeoutMs, false);
            } catch (Exception e) {
                // 乱了就丢掉，下次重建；不重试（查询幂等，但重试会拖更久）
                try { slowConn.close(); } catch (Throwable ignored) { }
                slowConn = null;
                throw e;
            }
        }
    }

    /** 给外部（自更新流程、AOT 保持等）用的长命令入口，走同一套连接和超时。 */
    public String shellLong(String cmd) {
        try {
            return shLong(cmd);
        } catch (Exception e) {
            return "ERR: " + e;
        }
    }

    private String shLong(String cmd) throws Exception {
        if (ShizukuShell.active()) {
            return ShizukuShell.run(cmd, 0);
        }
        if (RootShell.active()) {
            return RootShell.run(cmd, 0);
        }
        synchronized (longLock) {
            if (longConn == null || !longConn.isConnected()) {
                if (longConn != null) {
                    try { longConn.close(); } catch (Exception ignored) { }
                    longConn = null;
                }
                AdbClient c = new AdbClient(log);
                if (tlsMode) {
                    java.io.File dir = tlsDir != null
                            ? tlsDir : new java.io.File(appCtx.getFilesDir(), "pair");
                    try {
                        c.connectTls(dir, HOST, port);
                    } catch (Exception first) {
                        try { c.close(); } catch (Throwable ignored) { }
                        int fresh = rediscoverConnectPort();
                        if (fresh < PORT_MIN || fresh == port) throw first;
                        port = fresh;
                        try {
                            appCtx.getSharedPreferences("app", 0).edit()
                                    .putInt("wifi_port", fresh).commit();
                        } catch (Throwable ignored) { }
                        c = new AdbClient(log);
                        c.connectTls(dir, HOST, fresh);
                    }
                } else {
                    applyTcpKeys(c);
                    c.connect(HOST, port);
                }
                longConn = c;
            }
            if (useShellV2()) {
                try {
                    return longConn.shellV2Raw(cmd, 0).combined;
                } catch (AdbClient.StreamNotOpenedException e) {
                    Log.w(TAG, "长任务 shell v2 未打开，回退 legacy: " + e);
                } catch (Exception e) {
                    try { longConn.close(); } catch (Throwable ignored) { }
                    longConn = null;
                    throw e;
                }
            }
            try {
                return longConn.shell(cmd, 0, false);
            } catch (Exception e) {
                try { longConn.close(); } catch (Throwable ignored) { }
                longConn = null;
                throw e;
            }
        }
    }

    /** 读命令：断线自动重连重试一次。 */
    private String shR(String cmd) throws Exception {        return sh(cmd, 30000, true);
    }

    /** 同包模块（如 AppOpsPower）按需执行诊断查询，走独立重查询连接，不阻塞主列表刷新。 */
    String shDiag(String cmd, int timeoutMs) throws Exception {
        return shSlow(cmd, timeoutMs);
    }

    /** 对应早期 Python 服务端的 adb_state：返回 ok / unauthorized / disconnected。 */
    public String state() {
        // Shizuku 通道下没有 ADB 连接是正常的：只要拿到 binder 且已授权就是「可用」，
        // 否则界面会一直挂「调试未连接」（用户反馈的实际问题）。
        if (ShizukuShell.enabled) {
            // binder 可能还没送达（冷启动瞬间），给它 1.5 秒，别一上来就判死。
            // 只等一次：没装 Shizuku 的用户也在「自动」通道里，不能每次刷新都卡 1.5 秒。
            boolean ready = ShizukuShell.waitBinderOnce(1500);
            if (ready && ShizukuShell.usable()) return "ok";
        }
        // Root 通道同样不依赖 ADB：su 存在即可用（首次调用会弹 Magisk 授权框）
        if (RootShell.active()) return "ok";
        synchronized (lock) {
            try {
                conn();
                return "ok";
            } catch (AdbClient.AuthPendingException e) {
                drop();
                return "unauthorized";
            } catch (Exception e) {
                drop();
                return "disconnected";
            }
        }
    }

    // ---------- 取数 ----------

    static final class PkgSnapshotParse {
        final boolean ended;
        final int exitCode;
        final int expectedRows;
        final int expectedBytes;
        final Set<String> packages;
        final int bodyBytes;

        PkgSnapshotParse(boolean ended, int exitCode, int expectedRows, int expectedBytes,
                         Set<String> packages, int bodyBytes) {
            this.ended = ended;
            this.exitCode = exitCode;
            this.expectedRows = expectedRows;
            this.expectedBytes = expectedBytes;
            this.packages = packages;
            this.bodyBytes = bodyBytes;
        }
    }

    /**
     * 解析带结束标记的包名快照。标记行格式：
     * __MINEAPP_PKGS_END__=<pm exit code>,<device package line count>,<device bytes>
     */
    static PkgSnapshotParse parsePkgSnapshot(String out) {
        Set<String> cur = new HashSet<String>();
        boolean ended = false;
        int exitCode = -1;
        int expectedRows = -1;
        int expectedBytes = -1;
        int bodyBytes = 0;
        if (out != null) {
            for (String raw : out.split("\n")) {
                String line = raw.trim();
                if (line.startsWith(PKG_SNAPSHOT_SENTINEL)) {
                    ended = true;
                    String meta = line.substring(PKG_SNAPSHOT_SENTINEL.length()).trim();
                    String[] parts = meta.split(",", -1);
                    if (parts.length == 3) {
                        try {
                            exitCode = Integer.parseInt(parts[0].trim());
                            expectedRows = Integer.parseInt(parts[1].trim());
                            expectedBytes = Integer.parseInt(parts[2].trim());
                            if (expectedRows < 0 || expectedBytes < 0) {
                                exitCode = -2;
                                expectedRows = -2;
                                expectedBytes = -2;
                            }
                        } catch (Throwable ignored) {
                            exitCode = -2;
                            expectedRows = -2;
                            expectedBytes = -2;
                        }
                    } else {
                        exitCode = -2;
                        expectedRows = -2;
                        expectedBytes = -2;
                    }
                    break;
                }
                if (line.startsWith("package:")) {
                    String name = line.substring(8).trim();
                    if (!name.isEmpty()) {
                        cur.add(name);
                        bodyBytes += line.length() + 1;  // 原行末尾换行
                    }
                }
            }
        }
        return new PkgSnapshotParse(ended, exitCode, expectedRows, expectedBytes, cur, bodyBytes);
    }

    /**
     * 取包名列表。
     *
     * 实测 `pm list packages` 的输出会偶发截断（19703 → 13824 字节），且截断后
     * 仍可能以换行结尾。只在设备端输出显式结束标记且 pm 退出码为 0 时接受结果；
     * 否则最多重试 3 次，全部不完整就抛错，绝不把残缺集合当全量。
     */
    private Set<String> pkgs(String... extra) throws Exception {
        return pkgsInternal(0, extra);
    }

    /** 对“至少应有多个包”的全量快照额外加最小行数保护。 */
    private Set<String> pkgsMin(int minRows, String... extra) throws Exception {
        return pkgsInternal(minRows, extra);
    }

    private Set<String> pkgsInternal(int minRows, String... extra) throws Exception {
        StringBuilder base = new StringBuilder("pm list packages");
        for (String e : extra) base.append(' ').append(e);
        // 先把结果写设备端文件，再由设备端计算真实 package 行数并放进哨兵。
        // 即使 PTY 丢掉正文只剩尾部哨兵，行数也会对不上而触发重试；
        // 第二次尝试强制走 shell,raw:，绕开 Android 17 的 PTY 截断路径。
        final String cmd = "__mp=/data/local/tmp/mineapp_pkgs.$$"
                + "; " + base + " > \"$__mp\" 2>/dev/null"
                + "; __rc=$?; __rows=$(grep -c '^package:' \"$__mp\" 2>/dev/null)"
                + "; __bytes=$(wc -c < \"$__mp\" 2>/dev/null)"
                + "; cat \"$__mp\""
                + "; printf '\\n" + PKG_SNAPSHOT_SENTINEL
                + "%s,%s,%s\\n' \"$__rc\" \"$__rows\" \"$__bytes\""
                + "; rm -f \"$__mp\" >/dev/null 2>&1";
        String lastErr = "";
        boolean v2Possible = !ShizukuShell.active() && !RootShell.active()
                && android.os.Build.VERSION.SDK_INT >= 30;
        for (int attempt = 1; attempt <= PKG_SNAPSHOT_TRIES; attempt++) {
            String mode;
            if (v2Possible) {
                mode = attempt == 1 ? "v2" : (attempt == 2 ? "raw" : "pty");
            } else {
                mode = attempt == 2 ? "raw" : "pty";
            }
            int v2Exit = -1;
            int v2ErrChars = -1;
            try {
                String out;
                if ("v2".equals(mode)) {
                    AdbClient.ShellV2Result r = shV2(cmd, 30000, true);
                    out = r.stdout == null ? "" : r.stdout;
                    v2Exit = r.exitCode;
                    v2ErrChars = r.stderr == null ? 0 : r.stderr.length();
                } else {
                    boolean useRaw = "raw".equals(mode);
                    // 包快照的后续两路必须强制 legacy，不能又被 sh() 自动切回 v2
                    out = shLegacy(cmd, useRaw ? 15000 : 30000, true, useRaw);
                    if (out == null) out = "";
                }
                PkgSnapshotParse parsed = parsePkgSnapshot(out);
                boolean rowsMatch = parsed.expectedRows >= 0
                        && parsed.packages.size() == parsed.expectedRows;
                boolean bytesMatch = parsed.expectedBytes >= 0
                        && parsed.bodyBytes == parsed.expectedBytes;
                boolean minMatch = minRows <= 0 || parsed.packages.size() >= minRows;
                boolean protoMatch = v2Exit < 0 || v2Exit == 0;
                String proto = v2Exit >= 0
                        ? " v2rc=" + v2Exit + " err=" + v2ErrChars : "";
                if (parsed.ended && parsed.exitCode == 0 && protoMatch
                        && rowsMatch && bytesMatch && minMatch) {
                    Log.i(TAG, "包快照完成 " + base + " mode=" + mode
                            + " rows=" + parsed.packages.size() + "/" + parsed.expectedRows
                            + " bytes=" + parsed.bodyBytes + "/" + parsed.expectedBytes
                            + " out=" + out.length() + proto
                            + " attempt=" + attempt);
                    return parsed.packages;
                }
                Log.w(TAG, "包快照不完整 " + base + " mode=" + mode + " attempt=" + attempt
                        + " out=" + out.length() + proto
                        + " ended=" + parsed.ended + " rc=" + parsed.exitCode
                        + " rows=" + parsed.packages.size() + "/" + parsed.expectedRows
                        + " bytes=" + parsed.bodyBytes + "/" + parsed.expectedBytes
                        + " min=" + minRows);
            } catch (Exception e) {
                lastErr = String.valueOf(e);
                Log.w(TAG, "包快照读取失败 " + base + " mode=" + mode
                        + " attempt=" + attempt + ": " + e);
            }
        }
        Log.w(TAG, "包快照 ADB 三路均失败，尝试本机 PackageManager 兜底: " + base);
        Set<String> local = localPackageSnapshot(extra);
        if (local != null && (minRows <= 0 || local.size() >= minRows)) {
            Log.w(TAG, "包快照本机兜底生效: " + base + " rows=" + local.size());
            return local;
        }
        throw new IOException("package snapshot incomplete: " + base
                + (lastErr.isEmpty() ? "" : " (" + lastErr + ")")
                + (local == null ? "" : " localRows=" + local.size()));
    }

    /**
     * ADB legacy/v2 都读不出完整快照时的只读兜底。
     * 只在本机 ADB 已连接、但系统 shell 输出异常时到达；不影响正常设备的权威快照。
     */
    private Set<String> localPackageSnapshot(String... extra) {
        if (appCtx == null) return null;
        try {
            boolean wantDisabled = false, wantUninstalled = false, wantSystem = false;
            for (String e : extra) {
                if ("-d".equals(e)) wantDisabled = true;
                else if ("-u".equals(e)) wantUninstalled = true;
                else if ("-s".equals(e)) wantSystem = true;
            }
            android.content.pm.PackageManager pm = appCtx.getPackageManager();
            if (pm == null) return null;
            int installedFlags = android.content.pm.PackageManager.MATCH_DISABLED_COMPONENTS;
            List<android.content.pm.PackageInfo> installed = pm.getInstalledPackages(installedFlags);
            Set<String> installedSet = new HashSet<String>();
            Set<String> disabledSet = new HashSet<String>();
            for (android.content.pm.PackageInfo pi : installed) {
                if (pi == null || pi.packageName == null) continue;
                installedSet.add(pi.packageName);
                android.content.pm.ApplicationInfo ai = pi.applicationInfo;
                if (wantDisabled && ai != null && !ai.enabled) disabledSet.add(pi.packageName);
            }
            if (wantDisabled && !wantUninstalled && !wantSystem) return disabledSet;
            if (!wantUninstalled && !wantSystem) return installedSet;

            int allFlags = installedFlags
                    | android.content.pm.PackageManager.MATCH_UNINSTALLED_PACKAGES;
            List<android.content.pm.PackageInfo> all = pm.getInstalledPackages(allFlags);
            Set<String> out = new HashSet<String>();
            for (android.content.pm.PackageInfo pi : all) {
                if (pi == null || pi.packageName == null) continue;
                android.content.pm.ApplicationInfo ai = pi.applicationInfo;
                if (wantSystem && (ai == null || (ai.flags
                        & android.content.pm.ApplicationInfo.FLAG_SYSTEM) == 0)) continue;
                out.add(pi.packageName);
            }
            return out;
        } catch (Throwable t) {
            Log.w(TAG, "本机 PackageManager 包快照兜底失败: " + t);
            return null;
        }
    }

    /** Snapshot of installed package names for local dictionary pruning. */
    public Set<String> packageNamesSnapshot() throws Exception {
        return pkgsMin(PKG_SNAPSHOT_MIN_ROWS);
    }

    /** 解析 dumpsys meminfo 的 Total PSS by process；同一应用的子进程累加。 */
    /** getPss 的结果：每个包的 PSS、活动标记、累计 CPU 时间 */
    static final class PssInfo {
        final Map<String, Long> pss = new HashMap<String, Long>();
        /** 存在 cached / empty 之外进程的包 —— 即真正还在活动 */
        final Set<String> active = new HashSet<String>();
        /** 累计 CPU 时间（毫秒）= 该包所有进程 utime + stime 之和 */
        final Map<String, Long> cpuMs = new HashMap<String, Long>();
        /** PID → 包名（供夹心二次 /proc/<pid>/stat 采样复用） */
        final Map<Integer, String> pkgByPid = new HashMap<Integer, String>();
        /** 首拍各 PID 累计 CPU 时间（毫秒） */
        final Map<Integer, Long> pidCpuMs = new HashMap<Integer, Long>();
        /** 首拍时间戳（elapsedRealtime） */
        long cpuSampleTsMs = 0L;
    }

    /** 分批单次读取给定 PID 集合的 /proc/<pid>/stat，返回 PID → (utime+stime) 毫秒。 */
    private Map<Integer, Long> readPidCpuMs(Set<Integer> pids) {
        Map<Integer, Long> out = new HashMap<Integer, Long>();
        if (pids == null || pids.isEmpty()) return out;
        try {
            List<Integer> list = new ArrayList<Integer>(pids);
            for (int off = 0; off < list.size(); off += 150) {
                int end = Math.min(off + 150, list.size());
                StringBuilder cmd = new StringBuilder("cat");
                int count = 0;
                for (int idx = off; idx < end; idx++) {
                    int p = list.get(idx).intValue();
                    if (p <= 0) continue;
                    cmd.append(" /proc/").append(p).append("/stat");
                    count++;
                }
                if (count == 0) continue;
                cmd.append(" 2>/dev/null; true");
                String allStat = shR(cmd.toString());
                for (String line : allStat.split("\n")) {
                    int rp = line.lastIndexOf(')');
                    int sp = line.indexOf(' ');
                    if (rp < 0 || sp < 0 || sp > rp) continue;
                    int pid;
                    try {
                        pid = Integer.parseInt(line.substring(0, sp));
                    } catch (Exception e) {
                        continue;
                    }
                    String[] rest = line.substring(rp + 1).trim().split("\\s+");
                    // rest[0]=state ... rest[11]=utime rest[12]=stime（jiffies，Android 用户态 100Hz）
                    if (rest.length < 13) continue;
                    try {
                        long u = Long.parseLong(rest[11]);
                        long st2 = Long.parseLong(rest[12]);
                        out.put(Integer.valueOf(pid), Long.valueOf((u + st2) * 10L));
                    } catch (Exception ignored) { }
                }
            }
        } catch (Throwable ignored) { }
        return out;
    }

    private PssInfo getPss() throws Exception {
        // 用 -c（紧凑机器可读格式）。整份输出只有 ~42KB，可以整段取回后本地过滤；
        // 不再走管道：`| grep` 在 PTY 下只会回前 56 字节（实测），拿不到数据。
        String best = shR("dumpsys meminfo -c");

        // ⚠️ 关键：`dumpsys meminfo -c` 会把**同一个 pid 输出两行**（实测 718 行只有
        // 359 个唯一 pid，init 出现两次：6932 与 7761）。早先的实现直接按包名累加，
        // 等于把每个进程算了两遍 —— 所有应用的运存数字都虚高近一倍
        // （抖音极速版显示 2848MB，而 ps 实测只有 566MB）。
        //
        // 正确做法：先按 pid 去重（同一 pid 取较小值，那才是真实 PSS；另一行是
        // 同一进程的另一份统计），再把同一包名的**不同 pid** 加起来。
        Map<Integer, Long> pssByPid = new HashMap<Integer, Long>();
        Map<Integer, String> pkgByPid = new HashMap<Integer, String>();
        Map<Integer, Boolean> liveByPid = new HashMap<Integer, Boolean>();
        for (String line : best.split("\n")) {
            line = line.trim();
            if (!line.startsWith("proc,")) continue;
            String[] f = line.split(",");
            if (f.length < 5) continue;
            String cat = f[1].trim();
            if (cat.equals("native") || cat.equals("system")) continue;
            String name = f[2].trim();
            String base = name.split(":")[0];
            if (!base.contains(".")) continue;   // 排除 system / init 等非包名进程
            int pid;
            long kb;
            try {
                pid = Integer.parseInt(f[3].trim());
                kb = Long.parseLong(f[4].trim());
            } catch (NumberFormatException e) {
                continue;
            }
            Long old = pssByPid.get(pid);
            if (old == null || kb < old) pssByPid.put(pid, kb);
            pkgByPid.put(pid, base);
            // meminfo -c 的第 2 个字段是系统给的 oom 档位：
            //   fore / vis / percept / service* / home / pers / prev … = 进程还在跑
            //   cached / empty                                        = 只是被缓存着
            // 🔴 prev（刚用完退到后台）也算活动：进程列表里它是活的（oom < 900），
            //    应用行不亮就会出现「进程有绿点、包名没绿点」的矛盾。
            boolean live = !(cat.equals("cached") || cat.equals("empty"));
            Boolean was = liveByPid.get(pid);
            liveByPid.put(pid, was == null ? live : (was || live));
        }

        PssInfo out = new PssInfo();
        for (Map.Entry<Integer, Long> e : pssByPid.entrySet()) {
            String base = pkgByPid.get(e.getKey());
            if (base == null) continue;
            Long old = out.pss.get(base);
            out.pss.put(base, (old == null ? 0 : old) + e.getValue());
            if (Boolean.TRUE.equals(liveByPid.get(e.getKey()))) out.active.add(base);
        }

        // 累计 CPU 时间：按上面已有的 pid→包名 映射，分批单次 `cat /proc/<pid>/stat` 读取。
        // 相比旧版 `for f in /proc/[0-9]*/stat; do cat $f; done`（对全机数百进程逐个 fork cat，
        // 耗时 18~25 秒且绕过 PTY_BLOCK("cat /proc") 堵死 ptyLock），单次 cat 不会插文件名头、
        // 命中 PTY_BLOCK 走普通连接，且只读目标应用 PID，耗时从 20s+ 降到几十毫秒。
        out.pkgByPid.putAll(pkgByPid);
        if (!pkgByPid.isEmpty()) {
            Map<Integer, Long> perPid = readPidCpuMs(pkgByPid.keySet());
            out.cpuSampleTsMs = android.os.SystemClock.elapsedRealtime();
            out.pidCpuMs.putAll(perPid);
            for (Map.Entry<Integer, Long> e : perPid.entrySet()) {
                String base = pkgByPid.get(e.getKey());
                if (base == null) continue;
                long ms = e.getValue().longValue();
                Long oldC = out.cpuMs.get(base);
                out.cpuMs.put(base, (oldC == null ? 0 : oldC) + ms);
            }
        }
        return out;
    }

    /**
     * 每个包的 alarm 唤醒次数（开机以来累计）。
     *
     * 数据来自 `dumpsys alarm` 的 Alarm Stats 区，例如：
     *   1000:com.android.settings +1s99ms running, 48 wakeups:
     *   u0a327:com.google.android.gms +11s852ms running, 528 wakeups:
     * 只统计走过 AlarmManager 的唤醒，不是 wakelock 总数 —— 但对「谁在偷偷定时醒来」
     * 这个用途足够了，而且无需 root。
     */
    private Map<String, Integer> getWakeups() {
        Map<String, Integer> out = new HashMap<String, Integer>();
        try {
            String dump = shR("dumpsys alarm");
            int i = dump.indexOf("Alarm Stats:");
            if (i < 0) return out;
            for (String raw : dump.substring(i).split("\n")) {
                String t = raw.trim();
                int c1 = t.indexOf(':');
                if (c1 <= 0) continue;
                String uid = t.substring(0, c1);
                // 系统 UID (<10000) 是纯数字（如 1000 / 1073），
                // 普通应用、双开及多数系统组件是 u0a234 / u999a123 / u0i15 / u0s1000。
                if (!uid.matches("\\d+|u\\d+[a-z]+\\d+")) continue;
                int sp = t.indexOf(' ', c1 + 1);
                if (sp < 0) continue;
                String pkg = t.substring(c1 + 1, sp);
                if (pkg.indexOf('.') < 0) continue;
                if (t.indexOf(" running, ", sp) < 0) continue;
                int w = t.indexOf(" wakeup");
                if (w < 0) continue;
                int comma = t.lastIndexOf(',', w);
                if (comma < 0 || comma > w) continue;
                try {
                    int n = Integer.parseInt(t.substring(comma + 1, w).trim());
                    if (n <= 0) continue;
                    Integer oldW = out.get(pkg);
                    out.put(pkg, oldW == null ? n : oldW + n);
                } catch (Exception ignored) { }
            }
        } catch (Throwable ignored) { }
        return out;
    }

    private long[] getMemInfo() throws Exception {
        // 🔴 优先用系统 API 读内存：微秒级、不需要 shell。
        //    以前这里跑 `cat /proc/meminfo`，而后台每 3 秒就要调一次 ——
        //    走 Shizuku 时等于每 3 秒 fork 一个进程，是后台能耗的大头。
        //    ActivityManager.MemoryInfo 读的是系统侧同一份数据，零进程开销。
        try {
            if (appCtx != null) {
                android.app.ActivityManager am = (android.app.ActivityManager)
                        appCtx.getSystemService(android.content.Context.ACTIVITY_SERVICE);
                if (am != null) {
                    android.app.ActivityManager.MemoryInfo mi =
                            new android.app.ActivityManager.MemoryInfo();
                    am.getMemoryInfo(mi);
                    if (mi.totalMem > 0) {
                        // 对外单位保持 KB，与原先 /proc/meminfo 的口径一致
                        return new long[]{ mi.totalMem / 1024, mi.availMem / 1024 };
                    }
                }
            }
        } catch (Throwable ignored) { }

        // 兜底：系统 API 拿不到时才退回 shell
        long total = 0, avail = 0;
        for (String line : shR("cat /proc/meminfo").split("\n")) {
            Matcher m = MEM_TOTAL.matcher(line);
            if (m.find()) { total = Long.parseLong(m.group(1)); continue; }
            m = MEM_AVAIL.matcher(line);
            if (m.find()) avail = Long.parseLong(m.group(1));
        }
        return new long[]{total, avail};
    }

    /**
     * 被 disable-user 归档的应用（数据保留）。
     *
     * 说明：`pm list packages -d` 也会列出系统出厂就禁用的应用（如 devicelockcontroller）。
     * 曾尝试用 `dumpsys package <pkg> | grep -m1 'enabled=3'` 精确区分，但 grep -m1
     * 提前退出会让上游 dumpsys 收到 SIGPIPE 并卡死（实测挂住整条链路），
     * 故放弃该方案，接受这一处误报 —— 代价仅为列表里多显示一个系统组件。
     */
    private Set<String> getDisabled() throws Exception {
        // 必须复用带结束标记校验的 pkgs()，不能再直接 shR 裸命令。
        return pkgs("-d", "--user", "0");
    }

    /**
     * 持久化记录非默认归档层级（"uninstall" / "binder" / "suspend"）：
     *  1) 供 L3 建标退台直达 Binder 卸载，免去每次必败的 L2 探测；
     *  2) 供 getSuspended() 发现「本地 PackageManager 过滤掉 FLAG_SUSPENDED」的 ROM 并自动切到 shell 兜底，
     *     而在正常设备上保持 0 shell 开销。
     */
    private static final String KEY_ARCHIVE_TIER = "archive_tier_map";
    private static final Object TIER_LOCK = new Object();
    private static Map<String, String> archiveTierCache = null;
    private static volatile boolean localSuspendUnreliable = false;

    private Map<String, String> ensureArchiveTierMapLocked() {
        if (archiveTierCache != null) return archiveTierCache;
        Map<String, String> map = new HashMap<String, String>();
        if (appCtx != null) {
            try {
                String raw = appCtx.getSharedPreferences("app", 0).getString(KEY_ARCHIVE_TIER, "");
                if (raw != null && !raw.isEmpty()) {
                    JSONObject obj = new JSONObject(raw);
                    java.util.Iterator<String> it = obj.keys();
                    while (it.hasNext()) {
                        String k = it.next();
                        String v = obj.optString(k, "");
                        if (k != null && !k.isEmpty()
                                && (ArchiveShortcut.MODE_UNINSTALL.equals(v)
                                || ArchiveShortcut.MODE_BINDER.equals(v)
                                || ArchiveShortcut.MODE_SUSPEND.equals(v))) {
                            map.put(k, v);
                        }
                    }
                }
            } catch (Throwable ignored) { }
        }
        archiveTierCache = map;
        return map;
    }

    private void saveArchiveTierMapLocked() {
        if (appCtx == null || archiveTierCache == null) return;
        try {
            JSONObject obj = new JSONObject();
            for (Map.Entry<String, String> e : archiveTierCache.entrySet()) {
                obj.put(e.getKey(), e.getValue());
            }
            appCtx.getSharedPreferences("app", 0).edit()
                    .putString(KEY_ARCHIVE_TIER, obj.toString()).apply();
        } catch (Throwable ignored) { }
    }

    private void recordArchiveTier(String pkg, String mode) {
        if (pkg == null || pkg.isEmpty()) return;
        synchronized (TIER_LOCK) {
            Map<String, String> map = ensureArchiveTierMapLocked();
            if (ArchiveShortcut.MODE_DISABLE.equals(mode) || mode == null || mode.isEmpty()) {
                if (map.remove(pkg) != null) saveArchiveTierMapLocked();
            } else {
                String prev = map.put(pkg, mode);
                if (!mode.equals(prev)) saveArchiveTierMapLocked();
            }
        }
    }

    private void clearArchiveTier(String pkg) {
        recordArchiveTier(pkg, null);
    }

    private String getArchiveTier(String pkg) {
        if (pkg == null || pkg.isEmpty()) return null;
        synchronized (TIER_LOCK) {
            return ensureArchiveTierMapLocked().get(pkg);
        }
    }

    private Set<String> recordedSuspendedPackages() {
        Set<String> out = new HashSet<String>();
        synchronized (TIER_LOCK) {
            for (Map.Entry<String, String> e : ensureArchiveTierMapLocked().entrySet()) {
                if (ArchiveShortcut.MODE_SUSPEND.equals(e.getValue())) out.add(e.getKey());
            }
        }
        return out;
    }

    /**
     * 被 cmd package suspend --user 0 暂停归档的应用（L4 兜底）。
     * 优先走本机 PackageManager 读取 ApplicationInfo.FLAG_SUSPENDED（零 shell、毫秒级）；
     * 若本机读取异常，或发现本应用记录的 L4 暂停包在本机读不到但 shell 实际为 suspended=true
     * （部分 ROM 对普通进程隐藏 FLAG_SUSPENDED），自动切换到 shell 权威读取并自愈。
     */
    private Set<String> getSuspended() {
        if (localSuspendUnreliable) {
            return getSuspendedShell();
        }
        Set<String> local = getSuspendedLocal();
        if (local == null) {
            return getSuspendedShell();
        }
        Set<String> recorded = recordedSuspendedPackages();
        if (!recorded.isEmpty()) {
            Set<String> tempAwake = ArchiveShortcut.tempAwakePackages(appCtx);
            for (String p : recorded) {
                if (local.contains(p) || tempAwake.contains(p)) continue;
                // 仅对「我们记为 L4 暂停但本地未检出」的极少数包做单包 shell 复核：
                //  - 若 shell 证实仍 suspended=true → 本地 PM 隐藏了 FLAG_SUSPENDED，立刻切 shell 全量读；
                //  - 若 shell 证实已非 suspended（外部已还原）→ 顺手清理陈旧记录，后续保持 0 shell。
                if (isPkgSuspendedForUser0(p)) {
                    localSuspendUnreliable = true;
                    Log.w(TAG, "检测到本机 PackageManager 未暴露 FLAG_SUSPENDED (" + p + ")，切换 shell 读取暂停应用");
                    return getSuspendedShell();
                } else {
                    clearArchiveTier(p);
                }
            }
        }
        return local;
    }

    private Set<String> getSuspendedLocal() {
        if (appCtx == null) return null;
        try {
            android.content.pm.PackageManager pm = appCtx.getPackageManager();
            if (pm == null) return null;
            List<android.content.pm.ApplicationInfo> list = pm.getInstalledApplications(
                    android.content.pm.PackageManager.MATCH_DISABLED_COMPONENTS);
            Set<String> out = new HashSet<String>();
            if (list != null) {
                for (android.content.pm.ApplicationInfo ai : list) {
                    if (ai != null && ai.packageName != null
                            && (ai.flags & android.content.pm.ApplicationInfo.FLAG_SUSPENDED) != 0) {
                        out.add(ai.packageName);
                    }
                }
            }
            return out;
        } catch (Throwable t) {
            Log.w(TAG, "本机读取暂停应用失败: " + t);
            return null;
        }
    }

    private Set<String> getSuspendedShell() {
        Set<String> out = new HashSet<String>();
        try {
            String dump = shR("dumpsys package packages | grep -E 'Package \\[|User 0:.*suspended=true'");
            if (dump == null || dump.isEmpty()) return out;
            String curPkg = null;
            for (String raw : dump.split("\n")) {
                String s = raw.trim();
                if (s.startsWith("Package [")) {
                    int end = s.indexOf(']');
                    if (end > 9) curPkg = s.substring(9, end).trim();
                } else if (curPkg != null && s.contains("User 0:") && s.contains("suspended=true")) {
                    out.add(curPkg);
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "shell 读取暂停应用失败: " + t);
        }
        return out;
    }

    /** 精确复核单个包在 user 0 是否仍处于已安装状态（精确行匹配，避免子串误伤）。 */
    private boolean isPkgInstalledForUser0(String pkg) {
        try {
            String out = shR("pm list packages --user 0 " + pkg);
            if (out != null) {
                String want = "package:" + pkg;
                for (String raw : out.split("\n")) {
                    if (want.equals(raw.trim())) return true;
                }
                return false;
            }
        } catch (Throwable t) {
            Log.w(TAG, "复核包安装状态失败 " + pkg + ": " + t);
        }
        return true;
    }

    /** 复核单个包在 user 0 是否已禁用（优先本机 PackageManager，极快；失败退回 pm list -d）。 */
    private boolean isPkgDisabledForUser0(String pkg) {
        if (appCtx != null) {
            try {
                int st = appCtx.getPackageManager().getApplicationEnabledSetting(pkg);
                if (st == android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                        || st == android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
                        || st == android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED) {
                    return true;
                }
            } catch (Throwable ignored) { }
        }
        try {
            String out = shR("pm list packages -d --user 0 " + pkg);
            if (out != null) {
                String want = "package:" + pkg;
                for (String raw : out.split("\n")) {
                    if (want.equals(raw.trim())) return true;
                }
            }
        } catch (Throwable ignored) { }
        return false;
    }

    /** 精确复核单个包在 user 0 是否处于 suspended=true（shell 权威判定，不依赖本地 PM 缓存）。 */
    private boolean isPkgSuspendedForUser0(String pkg) {
        try {
            String out = shR("dumpsys package " + pkg + " | grep 'User 0:'");
            if (out != null) {
                for (String raw : out.split("\n")) {
                    String s = raw.trim();
                    if (s.contains("User 0:") && s.contains("suspended=true")) return true;
                }
                return false;
            }
        } catch (Throwable t) {
            Log.w(TAG, "复核暂停状态失败 " + pkg + ": " + t);
        }
        if (appCtx != null) {
            try {
                android.content.pm.ApplicationInfo ai = appCtx.getPackageManager()
                        .getApplicationInfo(pkg, android.content.pm.PackageManager.MATCH_DISABLED_COMPONENTS);
                return ai != null && (ai.flags & android.content.pm.ApplicationInfo.FLAG_SUSPENDED) != 0;
            } catch (Throwable ignored) { }
        }
        return false;
    }

    /** 判定是否为系统应用（fail-closed：未知一律按非系统处理，绝不对第三方应用走卸载命令）。 */
    private boolean isSystemPackage(String pkg, Set<String> systemSet) {
        if (systemSet != null) {
            return systemSet.contains(pkg);
        }
        if (appCtx != null) {
            try {
                android.content.pm.ApplicationInfo ai = appCtx.getPackageManager()
                        .getApplicationInfo(pkg, android.content.pm.PackageManager.MATCH_DISABLED_COMPONENTS);
                if (ai != null) {
                    return (ai.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0;
                }
            } catch (Throwable ignored) { }
        }
        return false;
    }

    /** 返回本应用已安装 APK 的绝对路径，供 L3 app_process 作为 CLASSPATH 加载 BinderUninstaller。 */
    private String resolveSelfApkPath() {
        if (appCtx == null) return null;
        try {
            android.content.pm.ApplicationInfo ai = appCtx.getApplicationInfo();
            String p = ai != null ? ai.sourceDir : null;
            if (p == null) return null;
            p = p.trim();
            if (!p.endsWith(".apk") || p.indexOf('\'') >= 0
                    || p.indexOf('\n') >= 0 || p.indexOf('\r') >= 0) {
                return null;
            }
            if (new java.io.File(p).isFile()) return p;
        } catch (Throwable ignored) { }
        return null;
    }

    private static boolean hasPmError(String lower) {
        if (lower == null || lower.isEmpty()) return false;
        return lower.contains("exception")
                || lower.contains("cannot disable")
                || lower.contains("failure")
                || lower.contains("unknown command")
                || lower.contains("permission denial")
                || lower.contains("not allowed");
    }

    /** 从多行键值输出中提取最后一条以 prefix 开头的行（跳过命令回显与杂项噪音）。 */
    static String extractKvLine(String out, String prefix) {
        if (out == null || prefix == null) return "";
        String found = "";
        for (String raw : out.split("\n")) {
            String line = raw.trim();
            if (line.startsWith(prefix)) {
                found = line.substring(prefix.length()).trim();
            }
        }
        return found;
    }

    /**
     * 判定 `am get-standby-bucket` 输出是否处于 RESTRICTED（45）档。
     * 兼容纯数字 "45"、"45 (RESTRICTED)" 与纯文本 "RESTRICTED"，拒绝 "UNRESTRICTED" 及报错文本。
     */
    static boolean isRestrictedBucket(String val) {
        if (val == null) return false;
        String s = val.trim().toLowerCase(java.util.Locale.ROOT);
        if (s.isEmpty()
                || s.contains("error")
                || s.contains("exception")
                || s.contains("unknown")
                || s.contains("usage:")
                || s.contains("unrestricted")
                || s.contains("not restricted")) {
            return false;
        }
        if ("45".equals(s) || s.startsWith("45 ") || s.startsWith("45(") || s.startsWith("45:")) {
            return true;
        }
        return "restricted".equals(s)
                || Pattern.compile("(^|[^a-z])restricted([^a-z]|$)").matcher(s).find();
    }

    private static final Pattern APPOP_PREFIX_PAT =
            Pattern.compile("^(?:android:)?[a-z0-9_]+\\s*:(.*)$");
    private static final Pattern LEADING_WORD_PAT =
            Pattern.compile("^([a-z]+)(?:[^a-z]|$)");

    /**
     * 严格判定 `cmd appops get <pkg> <OP>` 回读（支持多行以 ~ / \t 拼接，兼容 Android 7–17
     * 同时存在 "Uid mode: ..."、包级状态行、带时间戳冒号或逗号分隔格式）是否处于目标模式。
     * 拒绝 "No operations."、"Default mode:"、"Access:"/"Reject:" 历史行、报错与命令回显。
     */
    static boolean isAppOpMode(String val, String mode) {
        if (val == null || mode == null || mode.isEmpty()) return false;
        String m = mode.toLowerCase(java.util.Locale.ROOT);
        for (String seg : val.split("[~\t\r\n]+")) {
            String lower = seg.trim().toLowerCase(java.util.Locale.ROOT);
            if (lower.isEmpty()
                    || lower.contains("no operations")
                    || lower.startsWith("default mode:")
                    || lower.startsWith("access:")
                    || lower.startsWith("reject:")
                    || lower.contains("unknown")
                    || lower.contains("error")
                    || lower.contains("exception")
                    || lower.contains("usage:")) {
                continue;
            }
            String rest = lower;
            if (rest.startsWith("uid mode:")) {
                rest = rest.substring("uid mode:".length()).trim();
                if (rest.isEmpty()) continue;
            }
            java.util.regex.Matcher pm = APPOP_PREFIX_PAT.matcher(rest);
            if (pm.matches()) {
                rest = pm.group(1).trim();
            }
            if (rest.isEmpty()) continue;
            java.util.regex.Matcher wm = LEADING_WORD_PAT.matcher(rest);
            if (wm.find()) {
                String word = wm.group(1);
                if (word.equals(m)) return true;
                if ("mode".equals(word) && (rest.startsWith("mode=" + m)
                        && (rest.length() == 5 + m.length()
                            || !Character.isLetter(rest.charAt(5 + m.length()))))) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 解析 `cmd appops query-op <OP> ignore` 的包名输出；若子命令不支持返回 null。 */
    static Set<String> parseQueryOpPackages(String rawOut) {
        String lower = rawOut == null ? "" : rawOut.toLowerCase(java.util.Locale.ROOT);
        if (lower.contains("unknown command") || lower.contains("usage:")
                || lower.contains("unknown operation") || lower.contains("error:")) {
            return null;
        }
        Set<String> s = new HashSet<String>();
        for (String raw : (rawOut == null ? "" : rawOut).split("\n")) {
            String line = raw.trim();
            if (!line.isEmpty() && line.contains(".") && !line.contains(" ") && !line.contains(":")) {
                s.add(line);
            }
        }
        return s;
    }

    /** 解析 `CHK|pkg|bucket|rany|rbg|sfg|wl` 批量核验输出，返回仍在生效的包集合与已核查集合。 */
    static void parseRestrictVerifyLines(String out, Set<String> confirmed, Set<String> checked) {
        if (out == null) return;
        for (String raw : out.split("\n")) {
            String line = raw.trim();
            if (!line.startsWith("CHK|")) continue;
            String[] parts = line.split("\\|", -1);
            if (parts.length < 7) continue;
            String pkg = parts[1].trim();
            if (pkg.isEmpty() || !pkg.contains(".")) continue;
            checked.add(pkg);
            boolean active = isRestrictedBucket(parts[2])
                    || isAppOpMode(parts[3], "ignore")
                    || isAppOpMode(parts[4], "ignore")
                    || isAppOpMode(parts[5], "ignore")
                    || isAppOpMode(parts[6], "ignore");
            if (active) confirmed.add(pkg);
        }
    }

    private Set<String> getRestricted() throws Exception {
        Set<String> s = new HashSet<String>();
        boolean usedQueryOp = false;
        int qRbgCnt = -1, qRanyCnt = -1;
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            String rawOut = shR("cmd appops query-op RUN_IN_BACKGROUND ignore 2>&1");
            Set<String> parsed = parseQueryOpPackages(rawOut);
            if (parsed != null) {
                s.addAll(parsed);
                qRbgCnt = parsed.size();
                usedQueryOp = true;
            }
        }
        if (!usedQueryOp) {
            // Android 7–9（API 24–28）尚无 `cmd appops query-op` 子命令：
            // 用 grep 过滤 dumpsys appops 后在纯 Java 中解析（不依赖 awk，兼容 Android 7.0 原厂环境）。
            String dump = shR("dumpsys appops 2>/dev/null | grep -E '^[[:space:]]*(Uid |Package |RUN_IN_BACKGROUND|RUN_ANY_IN_BACKGROUND)'");
            if (dump != null) {
                String curPkg = null;
                boolean uidIgnored = false;
                for (String raw : dump.split("\n")) {
                    String line = raw.trim();
                    if (line.isEmpty()) continue;
                    if (line.startsWith("Uid ")) {
                        curPkg = null;
                        uidIgnored = false;
                    } else if (line.startsWith("Package ") && line.endsWith(":")) {
                        String p = line.substring(8, line.length() - 1).trim();
                        if (!p.isEmpty() && p.contains(".") && !p.contains(" ")) {
                            curPkg = p;
                            if (uidIgnored) s.add(curPkg);
                        } else {
                            curPkg = null;
                        }
                    } else if ((line.startsWith("RUN_IN_BACKGROUND") || line.startsWith("RUN_ANY_IN_BACKGROUND"))
                            && (line.contains("ignore")
                                || line.contains("mode=1;")
                                || line.endsWith("mode=1")
                                || line.contains("mode=1 "))) {
                        if (curPkg != null) s.add(curPkg);
                        else uidIgnored = true;
                    }
                }
            }
        }

        // 部分新系统 / 厂商 ROM（实测 vivo OriginOS Android 17）会静默丢弃或忽略已废弃的
        // RUN_IN_BACKGROUND（回读 "No operations."），但 RUN_ANY_IN_BACKGROUND / WAKE_LOCK /
        // START_FOREGROUND / standby-bucket 实际生效。若只查 RUN_IN_BACKGROUND，限制计数恒为 0。
        //
        // 策略（零误报 + 零额外开销于常规 ROM）：
        //  1) 若 RUN_IN_BACKGROUND 返回空集，取 RUN_ANY_IN_BACKGROUND=ignore ∩ WAKE_LOCK=ignore：
        //     系统自带省电策略不会同时把 WAKE_LOCK 设为 ignore，可自动找回旧版已限制的应用；
        //  2) 对本机持久化追踪名单（PREF_RESTRICT_TRACKED）中未出现在 s 的包，先查
        //     RUN_ANY_IN_BACKGROUND，仍未命中的分批（每批 30 包，走非 PTY 原始通道）回读真实
        //     系统态（含 --user 0 / --uid / START_FOREGROUND / WAKE_LOCK / bucket=45）；
        //     已全部失效的自动剔除，绝不造假状态。
        Set<String> tracked = getTrackedRestricted();
        Set<String> missing = new HashSet<String>(tracked);
        missing.removeAll(s);

        if (usedQueryOp && (s.isEmpty() || !missing.isEmpty())) {
            Set<String> ranySet = parseQueryOpPackages(
                    shR("cmd appops query-op RUN_ANY_IN_BACKGROUND ignore 2>&1"));
            if (ranySet != null) qRanyCnt = ranySet.size();
            if (ranySet != null && !ranySet.isEmpty()) {
                if (!missing.isEmpty()) {
                    for (String p : new ArrayList<String>(missing)) {
                        if (ranySet.contains(p)) {
                            s.add(p);
                            missing.remove(p);
                        }
                    }
                }
                if (s.isEmpty()) {
                    Set<String> wlSet = parseQueryOpPackages(
                            shR("cmd appops query-op WAKE_LOCK ignore 2>&1"));
                    if (wlSet != null && !wlSet.isEmpty()) {
                        for (String p : ranySet) {
                            if (wlSet.contains(p)) {
                                s.add(p);
                                missing.remove(p);
                            }
                        }
                    }
                }
            }
        }

        int totalConfirmed = 0;
        Set<String> stale = new HashSet<String>();
        String staleSample = "";
        if (!missing.isEmpty()) {
            List<String> list = new ArrayList<String>();
            for (String p : missing) {
                if (p != null && p.matches("[a-zA-Z0-9._]+")) list.add(p);
            }
            boolean hasUidFlag = android.os.Build.VERSION.SDK_INT >= 29;
            final int CHUNK = 30;
            for (int off = 0; off < list.size(); off += CHUNK) {
                int end = Math.min(off + CHUNK, list.size());
                StringBuilder q = new StringBuilder();
                for (int i = off; i < end; i++) {
                    String p = list.get(i);
                    q.append("b=$(am get-standby-bucket ").append(p).append(" 2>/dev/null | head -1);")
                     .append("o=$(cmd appops get --user 0 ").append(p).append(" RUN_ANY_IN_BACKGROUND 2>/dev/null | tr '\\n' '~');");
                    if (hasUidFlag) {
                        q.append("case \"$o\" in *ignore*) ;; *) o=\"$o~$(cmd appops get --uid ")
                         .append(p).append(" RUN_ANY_IN_BACKGROUND 2>/dev/null | tr '\\n' '~')\" ;; esac;");
                    }
                    q.append("g=$(cmd appops get --user 0 ").append(p).append(" RUN_IN_BACKGROUND 2>/dev/null | tr '\\n' '~');")
                     .append("f=$(cmd appops get --user 0 ").append(p).append(" START_FOREGROUND 2>/dev/null | tr '\\n' '~');")
                     .append("w=$(cmd appops get --user 0 ").append(p).append(" WAKE_LOCK 2>/dev/null | tr '\\n' '~');")
                     .append("echo \"CHK|").append(p).append("|$b|$o|$g|$f|$w\";");
                }
                // 走非 PTY 原始通道，避免无线 ADB 走 AdbPty 发生截断或回显干扰
                String vOut = sh4(q.toString(), 30000, true, true, true);
                Set<String> confirmed = new HashSet<String>();
                Set<String> checked = new HashSet<String>();
                parseRestrictVerifyLines(vOut, confirmed, checked);
                s.addAll(confirmed);
                totalConfirmed += confirmed.size();
                for (String p : checked) {
                    if (!confirmed.contains(p)) stale.add(p);
                }
                if (!stale.isEmpty() && staleSample.isEmpty() && vOut != null) {
                    for (String raw : vOut.split("\n")) {
                        String line = raw.trim();
                        if (!line.startsWith("CHK|")) continue;
                        String[] pts = line.split("\\|", -1);
                        if (pts.length >= 2 && stale.contains(pts[1].trim())) {
                            staleSample = logClip(line, 180);
                            break;
                        }
                    }
                }
            }
            if (!stale.isEmpty()) forgetTrackedRestrictedAll(stale);
        }
        if (!tracked.isEmpty() || !stale.isEmpty()) {
            String summary = "getRestricted chan=" + currentChannelName()
                    + " qRbg=" + qRbgCnt + " qRany=" + qRanyCnt
                    + " tracked=" + tracked.size() + " chkOk=" + totalConfirmed
                    + " stale=" + stale.size() + " final=" + s.size()
                    + (staleSample.isEmpty() ? "" : " staleSample=" + staleSample);
            opDiag(summary);
            if (!stale.isEmpty()) Log.w(TAG, summary);
        }
        return s;
    }

    /**
     * 读取系统学习到的满电容量，返回 {last, min, max}（mAh）。每次刷新都重新取。
     *
     * 注意：grep 不能加 -m1 —— 提前退出会让上游 dumpsys 收到 SIGPIPE，
     * 实测会导致 shell 挂住。让它读完整个输出更稳。
     */
    private int[] getLearnedCapacity() {
        int last = 0, min = 0, max = 0;
        try {
            String out = shR("dumpsys batterystats | grep 'learned battery capacity'");
            for (String line : out.split("\n")) {
                java.util.regex.Matcher m =
                        Pattern.compile("(\\d+)\\s*mAh").matcher(line);
                if (!m.find()) continue;
                int v = Integer.parseInt(m.group(1));
                if (line.contains("Last learned")) last = v;
                else if (line.contains("Min learned")) min = v;
                else if (line.contains("Max learned")) max = v;
            }
        } catch (Exception e) {
            Log.w(TAG, "读取满电容量失败: " + e);
        }
        return new int[]{last, min, max};
    }

    /**
     * 电池设计容量（mAh）。四级来源，按优先级排序：
     *
     *   ① 用户在设置里手动填的值 —— 最高优先级。部分双电芯机型内核节点只报单电芯容量
     *      （例如 2371 mAh），必须允许用户手动覆盖；留空（mah=0）则删除配置回到自动探测。
     *   ② 系统节点 charge_full_design（µAh）—— 单电芯机型通常最准。但很多机型对 shell
     *      直接 Permission denied（实测 Redmi Note 12 Turbo / HyperOS 整个目录都读不了）。
     *   ③ 内置机型表 DESIGN_TABLE —— 返回 design_src=device。
     *   ④ 兜底 5000 —— 返回 design_src=default，界面提示「按 5000 mAh 估算」。
     *
     * 为什么不能写死：5000 只对一部分机型成立。换 4500 的机器健康度会虚低 10%，
     * 换 6000 的会虚高 20%，而且用户完全看不出来。
     */
    /**
     * 常见机型的标称容量（mAh）。键是 ro.product.device（代号，跨地区版本稳定）。
     *
     * 🔴 加新条目之前请核对官方参数页。填错比不填更糟 —— 用户看到「93%」不会怀疑
     * 这个分母本身是错的。界面会显示来源「按机型表」，所以错了至少是可见的。
     *
     * 只收本应用真正会遇到的机型（小米 / 红米 / POCO，走 MIUI / HyperOS）。
     */
    private static final Map<String, Integer> DESIGN_TABLE = new HashMap<String, Integer>();
    static {
        DESIGN_TABLE.put("marble", 5000);    // Redmi Note 12 Turbo / POCO F5 —— 本机「我的设备」页实测
        DESIGN_TABLE.put("fuxi", 4500);      // Xiaomi 13
        DESIGN_TABLE.put("ishtar", 4820);    // Xiaomi 13 Pro
        DESIGN_TABLE.put("nuwa", 4500);      // Xiaomi 13 Lite
        DESIGN_TABLE.put("mayfly", 4500);    // Xiaomi 12S
        DESIGN_TABLE.put("thor", 4860);      // Xiaomi 12S Ultra
        DESIGN_TABLE.put("unicorn", 4600);   // Xiaomi 12S Pro
        DESIGN_TABLE.put("zeus", 4600);      // Xiaomi 12 Pro
        DESIGN_TABLE.put("cupid", 4500);     // Xiaomi 12
        DESIGN_TABLE.put("mondrian", 5500);  // Redmi K60
        DESIGN_TABLE.put("rembrandt", 5000); // Redmi K60 Pro
        DESIGN_TABLE.put("socrates", 5500);  // Redmi K60E
        DESIGN_TABLE.put("sweet", 5020);     // Redmi Note 10 Pro
        DESIGN_TABLE.put("curtana", 5020);   // Redmi Note 9S / 9 Pro (India)
        DESIGN_TABLE.put("vili", 5000);      // Xiaomi 11T
        DESIGN_TABLE.put("umi", 4780);       // Xiaomi 10
        DESIGN_TABLE.put("cmi", 4500);       // Xiaomi 10 Pro
    }

    /** 机型表命中的容量；没命中返回 0 */
    private int designFromTable() {
        try {
            String dev = shR("getprop ro.product.device").trim();
            if (dev.isEmpty()) return 0;
            Integer v = DESIGN_TABLE.get(dev);
            return v == null ? 0 : v;
        } catch (Throwable e) {
            return 0;
        }
    }

    private int designMah() {
        if (designMahCache >= 0) return designMahCache;
        // ① 用户手动设置最高优先级（允许覆盖双电芯等内核节点失真读数）
        if (appCtx != null) {
            try {
                int v = appCtx.getSharedPreferences("app", 0).getInt("design_mah", 0);
                if (v >= 1000 && v <= 30000) {
                    designMahCache = v;
                    designSrc = "user";
                    return designMahCache;
                }
            } catch (Throwable ignored) { }
        }
        // ② 系统节点 charge_full_design（µAh）
        try {
            String out = shR("cat /sys/class/power_supply/battery/charge_full_design 2>/dev/null;"
                           + " cat /sys/class/power_supply/bms/charge_full_design 2>/dev/null");
            for (String line : out.split("\n")) {
                String t = line.trim();
                if (!t.matches("\\d+")) continue;
                long v = Long.parseLong(t);
                if (v >= 1000000L) {                 // µAh；小于 1Ah 的肯定是坏数据
                    designMahCache = (int) (v / 1000);
                    designSrc = "auto";
                    return designMahCache;
                }
            }
        } catch (Throwable ignored) { }
        // ③ 机型表
        int fromTable = designFromTable();
        if (fromTable > 0) {
            designMahCache = fromTable;
            designSrc = "device";
            return designMahCache;
        }
        // ④ 兜底
        designMahCache = DESIGN_FALLBACK_MAH;
        designSrc = "default";
        return designMahCache;
    }

    /** 用户在设置里改设计容量后调用：更新缓存 + 同步落盘；mah <= 0 时清除手动值回到自动探测 */
    public void setDesignMah(int mah) {
        if (mah >= 1000 && mah <= 30000) {
            designMahCache = mah;
            designSrc = "user";
            if (appCtx != null) {
                try {
                    appCtx.getSharedPreferences("app", 0).edit()
                            .putInt("design_mah", mah).commit();
                } catch (Throwable ignored) { }
            }
        } else {
            designMahCache = -1;
            designSrc = "default";
            if (appCtx != null) {
                try {
                    appCtx.getSharedPreferences("app", 0).edit()
                            .remove("design_mah").commit();
                } catch (Throwable ignored) { }
            }
        }
    }

    private JSONObject getBattery() throws Exception {
        JSONObject o = new JSONObject();
        Map<String, String> info = new HashMap<String, String>();
        for (String line : shR("dumpsys battery").split("\n")) {
            int i = line.indexOf(':');
            if (i > 0) info.put(line.substring(0, i).trim(), line.substring(i + 1).trim());
        }
        int level = (int) num(info, "level", 1.0);
        int health = (int) num(info, "health", 1.0);
        double temp = Math.round(num(info, "temperature", 10.0) * 10.0) / 10.0;
        int charge = (int) num(info, "Charge counter", 1.0);
        int[] cap = getLearnedCapacity();
        int learnedLast = cap[0], learnedMin = cap[1], learnedMax = cap[2];
        // 健康度：Last + EMA 平滑（α=0.3）。
        // 规则：默认只降不升（老化）；唯一例外是「平滑值比基线高 ≥5%」→ 视为换电池/重校准，
        // 重设基线并进入 24h 校准期，允许继续上升直到稳定，之后恢复只降。
        //   · 不用 Min：它是历史最低，换电池后不会上升（实测 4310 一直不变）
        //   · 不用 Max 直接当显示值：单次过读会永久抬高（实测 Max=4786）
        int capBase = 0;
        int capSmooth = 0;
        int designMah = designMah();
        if (learnedLast > 0 && designMah > 0 && appCtx != null) {
            boolean plausible = learnedLast <= designMah * 1.10;   // 过滤异常过读
            if (plausible) {
                try {
                    android.content.SharedPreferences sp =
                            appCtx.getSharedPreferences("app", 0);
                    int smooth = sp.getInt("cap_smooth", 0);
                    int base = sp.getInt("cap_base", 0);
                    long baseMs = sp.getLong("cap_base_ms", 0L);
                    if (smooth <= 0) smooth = sp.getInt("cap_min", learnedLast);  // 兼容旧口径
                    if (smooth <= 0) smooth = learnedLast;
                    smooth = (int) Math.round(smooth * 0.7 + learnedLast * 0.3);
                    if (base <= 0) base = smooth;
                    long now = System.currentTimeMillis();
                    boolean calibrating = baseMs > 0 && (now - baseMs) < 24L * 3600L * 1000L;
                    if (smooth > base * 1.05) {
                        base = smooth;                 // 升高 ≥5% → 换电池，重设基线
                        baseMs = now;
                        calibrating = true;
                    } else if (calibrating && smooth > base) {
                        base = smooth;                 // 校准期内允许继续上升
                    } else if (smooth < base) {
                        base = smooth;                 // 正常老化：只降
                    }
                    sp.edit().putInt("cap_smooth", smooth).putInt("cap_base", base)
                            .putLong("cap_base_ms", baseMs).apply();
                    capSmooth = smooth;
                    capBase = base;
                } catch (Throwable ignored) { }
            }
        }
        // 没有上下文（极少数调用路径）时退回 Last，保证仍能出数
        if (capBase <= 0 && learnedLast > 0) capBase = learnedLast;
        int rawPct = (capBase > 0 && designMah > 0)
                ? (int) Math.round(capBase * 100.0 / designMah) : 0;
        // 🔴 必须封顶 100：设计容量是用户手填的（允许 1000~30000），
        //    填成 1000 而学习容量是 4270 时会算出 427%（实测确认）。
        int healthPct = Math.min(100, rawPct);
        // 明显超过 100% 说明「设计容量填小了」，界面要提示用户核对而不是假装正常
        boolean designLow = rawPct > 103;
        try {
            o.put("level", level);
            o.put("health", health);
            o.put("health_text", HEALTH_TEXT.containsKey(health) ? HEALTH_TEXT.get(health) : "未知");
            o.put("health_pct", healthPct);
            o.put("temp", temp);
            o.put("charge", charge);
            o.put("learned_last", learnedLast);
            o.put("learned_min", learnedMin);
            o.put("learned_max", learnedMax);
            o.put("cap_base", capBase);
            o.put("cap_smooth", capSmooth);
            o.put("design_mah", designMah);
            o.put("design_src", designSrc);
            o.put("design_low", designLow);
            AppOpsPower.attachLivePower(appCtx, o);
        } catch (Exception ignored) { }
        return o;
    }

    private static double num(Map<String, String> info, String key, double div) {
        try {
            return Double.parseDouble(info.get(key)) / div;
        } catch (Exception e) {
            return 0;
        }
    }

    /** 常驻通知用的精简状态：电池 + 归档数 + 限制数。 */
    /**
     * 常驻通知用的摘要。
     *
     * @param full true = 完整取数（电池 + 归档/限制计数 + 内存）；
     *             false = **只读内存**，用于高频刷新。
     *
     * 常驻通知每 3 秒刷一次内存，但电池段要跑 `dumpsys battery` 加
     * `dumpsys batterystats | grep`（后者输出很大、解析也慢），归档/限制还要
     * 再跑 4 条 pm / appops。这些数据本来几十秒才变一次，没必要每 3 秒全跑一遍 ——
     * 拆成「3 秒只读 /proc/meminfo、60 秒全量」后，高频路径只剩一条极轻的命令。
     */
    public String summaryJson(boolean full) {
        JSONObject o = new JSONObject();
        try {
            if (!full) {
                putMem(o);
                return o.toString();
            }
            o.put("battery", getBattery());
            // 归档包含三种状态：disable-user、uninstall/Binder 卸载当前用户、suspend 暂停归档；
            // 通过桌面快捷方式临时唤醒的应用仍保持归档计数与标志。
            Set<String> archived = new HashSet<String>(getDisabled());
            Set<String> active = pkgsMin(PKG_SNAPSHOT_MIN_ROWS, "--user", "0");
            Set<String> all = pkgsMin(PKG_SNAPSHOT_MIN_ROWS, "-u", "--user", "0");
            if (all.isEmpty()) all = active;
            for (String p : all) {
                if (!active.contains(p)) archived.add(p);
            }
            archived.addAll(getSuspended());
            archived.addAll(ArchiveShortcut.tempAwakePackages(appCtx));
            o.put("archived", archived.size());
            // 🔴 带版本号写入：getRestricted() 要跑一次 shell（约 0.5 秒），
            //    这期间用户可能刚好点了「限制 / 解限」，本地缓存已经改过。
            //    这时如果无条件覆盖，刚做的改动就被这次查询的旧结果盖回去了
            //    （表现为「解限后几秒又被复原」）。所以期间有本地改动就丢弃本次结果，
            //    等下一轮 full 再对齐。
            int ep = restrictEpoch;
            Set<String> fresh = getRestricted();
            if (ep == restrictEpoch) {
                lastRestricted = fresh;
                o.put("restricted", fresh.size());
            } else {
                o.put("restricted", lastRestricted.size());
            }
            putMem(o);
        } catch (Exception e) {
            Log.w(TAG, "summary 失败: " + e);
        }
        return o.toString();
    }

    /** 内存占用：`cat /proc/meminfo` 极轻，是高频刷新唯一要跑的命令。 */
    private void putMem(JSONObject o) throws Exception {
        long[] mem = getMemInfo();
        if (mem[0] > 0) {
            o.put("mem_total", mem[0]);
            o.put("mem_avail", mem[1]);
            o.put("mem_pct", Math.round((mem[0] - mem[1]) * 1000.0 / mem[0]) / 10.0);
        }
    }

    // ---------- AOT 预编译 ----------

    /**
     * 读取某个包真实的编译状态（主 apk 的 compiler filter）。
     * 输出形如 `arm64: [status=speed] [reason=cmdline] [primary-abi]`，
     * 取值：speed / speed-profile / verify / extract / quicken / ""。
     */
    public String aotStatus(String pkg) {
        try {
            String d = shR("dumpsys package " + pkg);
            int i = d.indexOf("Dexopt state:");
            if (i < 0) return "";
            int s = d.indexOf("[status=", i);
            if (s < 0) return "";
            int e = d.indexOf(']', s);
            if (e < 0) return "";
            return d.substring(s + 8, e).trim();
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * 预编译 / 取消预编译。
     *   on  : cmd package compile -m speed  <pkg>   —— 全量 AOT，大应用可达数分钟
     *   off : cmd package compile -m verify <pkg>   —— 只校验不编译，释放 oat 产物
     *
     * 三个要点：
     * 1. **不加 -f**：已经是目标 filter 时系统会直接跳过，不会重复写盘。加了 -f 每次
     *    都强制重编，白耗时间与 IO（产物是原地替换，不会翻倍占空间，但也没必要）。
     * 2. **不设超时**（timeout=0）：大应用 speed 编译可能跑十几分钟，任何固定超时
     *    都会把「其实成功了」误报成失败。连接真断了会抛 IOException，不会永远卡住。
     * 3. 成败一律以编译后的**真实 status** 为准，不解析命令输出。
     */
    /**
     * 正在编译的包名（null = 空闲）。
     *
     * 同一时刻只允许一个 dexopt。WebView 重载后前端的 aotBusy 会归零，
     * 用户再点一次就会发出第二条 compile —— 两条 dexopt 抢同一把系统锁，
     * 后发的那条会失败，表现为「明明还在编译，却又报编译失败」。
     */
    private static volatile String compilingPkg;

    static boolean isCompiling() {
        return compilingPkg != null;
    }

    /** 供 AotKeeper 夜间自动补编占用编译互斥锁，避免与手动 AOT 并发抢 dex2oat。 */
    static boolean tryBeginAutoCompile(String pkg) {
        synchronized (AdbService.class) {
            if (compilingPkg != null) return false;
            compilingPkg = pkg;
            return true;
        }
    }

    static void endAutoCompile(String pkg) {
        synchronized (AdbService.class) {
            if (pkg != null && pkg.equals(compilingPkg)) compilingPkg = null;
        }
    }

    public String setAot(String pkg, boolean on) {
        JSONObject o = new JSONObject();
        synchronized (AdbService.class) {
            if (compilingPkg != null) {
                try {
                    o.put("ok", false);
                    o.put("busy", true);
                    o.put("pkg", compilingPkg);
                    o.put("msg", "busy: " + compilingPkg);
                } catch (Exception ignored) { }
                return o.toString();
            }
            compilingPkg = pkg;
        }
        try {
            // 全量 speed 编译时 dex2oat 的 RSS 能涨到 2GB 以上。实测抖音极速版编译期间
            // MemFree 掉到 129MB，lmkd 连杀十几个后台进程，最后 dexopt status=FAILED
            // （日志里 dex2oatWallTimeMillis=0，说明不是被时间掐断的）。
            // 内存不够时提前拦住，比让用户干等 10 分钟再看失败好。
            if (on) {
                long[] mem = getMemInfo();
                long availMb = mem[1] / 1024;
                if (availMb > 0 && availMb < AOT_NEED_MB) {
                    o.put("ok", false);
                    o.put("lowmem", true);
                    o.put("avail_mb", availMb);
                    o.put("need_mb", AOT_NEED_MB);
                    o.put("msg", "全量编译需要约 " + (AOT_NEED_MB / 1024) + "GB 可用内存，"
                            + "当前只有 " + availMb + "MB。请先清理后台再试。");
                    return o.toString();
                }
            }
            String before = aotStatus(pkg);
            // 两个方向都要短路，别白跑一次编译：
            //   开：已经是 speed → 什么都不用做
            //   关：本来就不是 speed → 也没有「全量编译」可取消
            // 之前只做了「开」的方向，导致对 speed-profile 的应用点「关」也会跑一次
            // verify 编译，大应用还容易撞 570 秒超时，表现为「一会成功一会失败」。
            if (on && "speed".equals(before)) {
                AotKeeper.onManualAotOn(appCtx, pkg);
                o.put("ok", true);
                o.put("aot", true);
                o.put("skipped", true);
                o.put("msg", "already speed");
                return o.toString();
            }
            if (!on && !"speed".equals(before)) {
                AotKeeper.onManualAotOff(appCtx, pkg);
                o.put("ok", true);
                o.put("aot", false);
                o.put("skipped", true);
                o.put("status", before);
                o.put("msg", "not speed");
                return o.toString();
            }
            // 「取消」用 --reset 而不是 -m verify：
            //   -m verify 会强制把产物做成「只校验、不含机器码」，比系统默认还差；
            //   --reset 只是撤掉我们那次显式 compile，回到安装时的默认状态，
            //   之后系统自己的 bg-dexopt 会照常把它优化成 speed-profile。
            //   实测 --reset 对小应用 2.8 秒完成，也几乎不会撞超时。
            String cmd = on
                    ? "cmd package compile -m speed " + pkg
                    : "cmd package compile --reset " + pkg;
            long t0 = System.currentTimeMillis();
            String r = shLong(cmd).trim();
            long elapsedMs = System.currentTimeMillis() - t0;
            o.put("elapsed_ms", elapsedMs);
            String after = aotStatus(pkg);
            boolean ok = on ? "speed".equals(after) : !"speed".equals(after);
            if (ok) {
                if (on) AotKeeper.onManualAotOn(appCtx, pkg);
                else AotKeeper.onManualAotOff(appCtx, pkg);
            }
            o.put("ok", ok);
            o.put("aot", on && ok);
            o.put("status", after);
            String msg = r.trim();
            if (!ok) {
                // dex2oat 对超大应用会直接放弃，命令只回一个 "Failure"，
                // 光把这个词弹给用户没有任何信息量。这里翻译成人话。
                if (msg.isEmpty() || msg.equalsIgnoreCase("Failure")
                        || msg.startsWith("Error")) {
                    // 这句话会原样进 toast，太长会顶成一条竖长条 —— 只留有用的信息
                    // ArtService 给 dex2oat 子进程设了 570 秒硬上限（不可配置），
                    // 撞上去的表现就是「跑满 9 分半然后回 Failure」，和内存无关。
                    if (elapsedMs >= 560000L) {
                        o.put("timeout", true);
                        msg = "编译超时：系统给 dex2oat 的上限是 9.5 分钟，这个应用太大编不完"
                                + "（已保持 " + after + "）。这是系统的硬限制。";
                    } else {
                        msg = "系统没能完成全量编译（内存不足或应用过大），已保持 " + after
                                + "。日常启动已经够快，不必强求 speed。";
                    }
                }
            }
            o.put("msg", ok ? msg : msg);
        } catch (Exception e) {
            try {
                o.put("ok", false);
                o.put("aot", !on);
                o.put("msg", String.valueOf(e.getMessage()));
            } catch (Exception ignored) { }
        } finally {
            synchronized (AdbService.class) {
                compilingPkg = null;
            }
        }
        return o.toString();
    }

    // ---------- 单应用清理 ----------

    /**
     * 只清理某个应用的**后台**进程。
     *
     * 用 `am kill` 而不是 `am force-stop`：
     *   · am kill 只杀后台进程，不改变应用的启用状态、不影响自启动与推送，
     *     下次启动依然是冷启动而不是「被强行停止」的异常状态；
     *   · am force-stop 会把应用标记为 stopped，自启动和推送都会被系统拦住，
     *     那是「停用」而不是「清理内存」，与这里的语义不符。
     *
     * 前台应用不会被杀掉（系统行为），返回 ok 但实际什么也没做 —— 这是预期。
     */
    public String killApp(String pkg, long beforeKb) {
        JSONObject o = new JSONObject();
        // beforeKb < 0：前端只要「杀掉」，不要释放量。
        // 这时跳过 pssOf（全量 meminfo，1~2 秒）和轮询等待，kill 完直接返回。
        boolean calcFreed = beforeKb >= 0;
        try {
            // 「清理前」直接用列表里已经显示的那个 PSS —— 用户点之前看到的就是它，
            // 释放量跟屏幕上的数字自然对得上。省掉一次全量 meminfo（约 0.5s）。
            long before = calcFreed ? (beforeKb > 0 ? beforeKb : pssOf(pkg)) : 0L;

            // 🔴 用 am force-stop 而不是 kill -9 / am kill：
            //    - kill -9 对别的 uid 直接 Operation not permitted（实测），
            //      shell 用户无权杀其他应用的进程；
            //    - am kill 只杀得掉「后台」进程，带 started service 的会留下来
            //      （实测菜鸟 4 个进程只掉了 1 个）；
            //    - am force-stop 走 AMS，能把这个应用的所有进程、服务、闹钟
            //      一起停掉（实测 4 个进程全部消失）。
            sh("am force-stop " + pkg);

            // 🔴 force-stop 只杀进程，最近任务里的卡片还留着（实测：进程 0 个，
            //    多任务界面仍有它）。这里按包名找出该应用的 taskId 再删掉。
            //    `am stack remove <taskId>` 是唯一可用的公开命令（am task remove 不存在）。
            try {
                String rec = sh("dumpsys activity recents 2>/dev/null");
                java.util.regex.Matcher tm = java.util.regex.Pattern
                        .compile("Task\\{[0-9a-f]+ #(\\d+) type=[^ ]* A=\\d+:"
                                + java.util.regex.Pattern.quote(pkg) + "\\}")
                        .matcher(rec);
                StringBuilder rm = new StringBuilder();
                while (tm.find()) rm.append("am stack remove ").append(tm.group(1)).append(";");
                if (rm.length() > 0) sh(rm.toString());
            } catch (Throwable ignored) { }

            // 轮询等进程退出，而不是死等：通常 100~300ms 就干净了。
            // 这里用 ps 判断而不是 pidof —— pidof 按进程名精确匹配，看不到 :pushservice。
            boolean gone = false;
            if (calcFreed) {
                for (int i = 0; i < 8; i++) {
                    try { Thread.sleep(100); } catch (InterruptedException ignored) { }
                    boolean any = false;
                    try {
                        for (String line : sh("ps -A -o NAME 2>/dev/null").split("\n")) {
                            String s = line.trim();
                            if (s.equals(pkg) || s.startsWith(pkg + ":")) { any = true; break; }
                        }
                    } catch (Exception e) {
                        break;                  // 读不到就当还活着，退回实测路径
                    }
                    if (!any) { gone = true; break; }
                }
            }

            // 进程全没了 → 释放的就是清理前那些；还有存活进程才实测一次
            long freed = !calcFreed ? 0L
                    : (gone ? before : Math.max(0, before - pssOf(pkg)));

            o.put("ok", true);
            o.put("pkg", pkg);
            o.put("before_kb", before);
            o.put("freed_kb", freed);
        } catch (Exception e) {
            try {
                o.put("ok", false);
                o.put("pkg", pkg);
                o.put("msg", String.valueOf(e.getMessage()));
            } catch (Exception ignored) { }
        }
        return o.toString();
    }

    /** 取单个包当前的 PSS（KB），拿不到就返回 0。 */
    private long pssOf(String pkg) {
        try {
            Long v = getPss().pss.get(pkg);
            return v == null ? 0L : v;
        } catch (Exception e) {
            return 0L;
        }
    }

    // ---------- 使用记录 ----------

    /**
     * 各应用最后一次被切到前台的时间（毫秒）。
     *
     * 原来用 `UsageStatsManager.queryUsageStats`，但它需要用户在设置里单独授予
     * 「使用情况访问权限」（PACKAGE_USAGE_STATS）；没授予时返回**空列表**，
     * 表现为所有应用都显示「从未打开」——微信也一样，明显不合理。
     *
     * 我们本来就有 adbd，直接读 `dumpsys usagestats` 更稳，也不用多要一个权限。
     * 设备端先 grep 过滤：原始 3.6MB，只剩 ACTIVITY_RESUMED 后约 360KB。
     * ⚠️ 不能加 `-m1`：grep 提前退出会让上游 dumpsys 收到 SIGPIPE 卡死（踩过）。
     *
     * 注意范围：这份数据只覆盖**最近 24 小时**，更早用过的应用查不到。
     */
    public String usageJson() {
        JSONObject o = new JSONObject();
        try {
            String out = shR("dumpsys usagestats | grep ACTIVITY_RESUMED");
            java.text.SimpleDateFormat f =
                    new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
            Map<String, Long> last = new HashMap<String, Long>();
            for (String line : out.split("\n")) {
                int ti = line.indexOf("time=\"");
                int pi = line.indexOf(" package=");
                if (ti < 0 || pi < 0) continue;
                int te = line.indexOf('"', ti + 6);
                if (te < 0) continue;
                String ts = line.substring(ti + 6, te);
                int start = pi + 9;
                int pe = line.indexOf(' ', start);
                String pkg = (pe < 0 ? line.substring(start) : line.substring(start, pe)).trim();
                if (pkg.isEmpty()) continue;
                try {
                    long ms = f.parse(ts).getTime();
                    Long old = last.get(pkg);
                    if (old == null || ms > old) last.put(pkg, ms);
                } catch (Exception ignored) { }
            }
            for (Map.Entry<String, Long> e : last.entrySet()) o.put(e.getKey(), e.getValue());
        } catch (Exception e) {
            Log.w(TAG, "取使用记录失败: " + e);
        }
        return o.toString();
    }

    // ---------- 性能调优 ----------

    /** 可写的调优项：{界面键, 命名空间, 设置键} */
    private static final String[][] TUNABLE = {
            {"save", "system", "POWER_SAVE_MODE_OPEN"},
            {"balanced", "system", "POWER_BALANCED_MODE_OPEN"},
            {"gpu", "global", "GPUTUNER_SWITCH"},
            {"game", "system", "cloud_periodic_game_enable"},
    };

    private static boolean truthy(String v) {
        v = v.trim().toLowerCase();
        return "1".equals(v) || "true".equals(v);
    }

    /** 本地免权读取 Settings.Global.cached_apps_freezer，断连时也能准确显示显式值。 */
    private String readLocalFreezerSetting() {
        try {
            if (appCtx == null) return "";
            String v = android.provider.Settings.Global.getString(
                    appCtx.getContentResolver(), "cached_apps_freezer");
            return v == null ? "" : v.trim().toLowerCase();
        } catch (Throwable ignored) {
            return "";
        }
    }

    /**
     * 读取「暂停执行已缓存的应用（墓碑机制）」状态：
     *  - 先看 global.cached_apps_freezer 显式值（enabled / disabled），确保切换后重启前界面不回弹；
     *  - 若为 default / device_default / null（原生 Android 14+ 出厂常默认开启），依次回查
     *    dumpsys activity cao（Android 16+）、dumpsys activity settings（Android 11–15）与 device_config。
     */
    private boolean readFreezerEnabled() throws Exception {
        String fz = readLocalFreezerSetting();
        if (fz.isEmpty()) {
            fz = shR("settings get global cached_apps_freezer").trim().toLowerCase();
        }
        if ("enabled".equals(fz) || "enabled_and_for_testing".equals(fz)) return true;
        if ("disabled".equals(fz)) return false;
        String out = shR("dumpsys activity cao 2>/dev/null | grep 'use_freezer='").trim().toLowerCase();
        if (out.contains("use_freezer=true")) return true;
        if (out.contains("use_freezer=false")) return false;
        out = shR("dumpsys activity settings 2>/dev/null | grep 'use_freezer='").trim().toLowerCase();
        if (out.contains("use_freezer=true")) return true;
        if (out.contains("use_freezer=false")) return false;
        String dc = shR("device_config get activity_manager_native_boot use_freezer").trim().toLowerCase();
        return "true".equals(dc);
    }

    /** 调优面板所需的全部状态：可写项 + Millet 白名单 + 只读（需 root）项。 */
    public String tuningJson() {
        JSONObject o = new JSONObject();
        try {
            if (AdbAutoRecover.isEnabled(appCtx) && AdbAutoRecover.hasPairKey(appCtx)
                    && !AdbAutoRecover.hasWriteSecureSettings(appCtx) && isLive()) {
                AdbAutoRecover.ensurePermission(appCtx, this);
            }
            o.put("boot_recover_supported", AdbAutoRecover.supported());
            o.put("boot_recover", AdbAutoRecover.isEnabled(appCtx));
            o.put("boot_recover_paired", AdbAutoRecover.hasPairKey(appCtx));
            o.put("boot_recover_perm", AdbAutoRecover.hasWriteSecureSettings(appCtx));
            o.put("boot_recover_ready", AdbAutoRecover.isReady(appCtx));
            o.put("boot_recover_status", AdbAutoRecover.lastStatus(appCtx));
            o.put("boot_recover_os_bug", AdbAutoRecover.hasAndroid1112TrustBug());
            o.put("boot_recover_connected", isLive());
            o.put("shortcut_screen_on_keep", ArchiveShortcut.isScreenOnKeepEnabled(appCtx));
            o.put("shortcut_keep_sec", ArchiveShortcut.getKeepAliveSec(appCtx));
            o.put("screen_off_clean", ScreenOffCleaner.isEnabled(appCtx));
            o.put("screen_off_clean_min", ScreenOffCleaner.getDelayMin(appCtx));
            o.put("screen_off_clean_last_at", ScreenOffCleaner.lastCleanAt(appCtx));
            o.put("screen_off_clean_last_mb", ScreenOffCleaner.lastFreedMb(appCtx));
            boolean freezerSupported = android.os.Build.VERSION.SDK_INT >= 30;
            o.put("freezer_supported", freezerSupported);
            String localFz = freezerSupported ? readLocalFreezerSetting() : "";
            o.put("freezer", "enabled".equals(localFz) || "enabled_and_for_testing".equals(localFz));
            o.put("perf", getPerfMode());
            for (String[] t : TUNABLE) {
                o.put(t[0], truthy(shR("settings get " + t[1] + " " + t[2])));
            }
            o.put("freezer", freezerSupported && readFreezerEnabled());
            String millet = shR("settings get system MILLET_NO_RESTRICT_APP").trim();
            o.put("millet_count", millet.isEmpty() || "null".equals(millet)
                    ? 0 : millet.split(",").length);
            // 这三项不是 getprop 能读到的，得从 SchedBoostService 的 dump 里取
            String sb = shR("dumpsys SchedBoostService | grep -E 'enable_rtmode|templimit'");
            String rtmode = "", tlo = "", thi = "";
            for (String line : sb.split("\n")) {
                int c = line.indexOf(':');
                if (c < 0) continue;
                String k = line.substring(0, c).trim();
                String v = line.substring(c + 1).trim();
                if (k.endsWith("enable_rtmode")) rtmode = v;
                else if (k.endsWith("rt_templimit_bottom")) tlo = v;
                else if (k.endsWith("rt_templimit_ceiling")) thi = v;
            }
            JSONObject r = new JSONObject();
            r.put("rtmode", rtmode);
            r.put("templimit", (tlo.isEmpty() || thi.isEmpty()) ? "" : (tlo + "~" + thi + "℃"));
            r.put("powermode", shR("getprop persist.sys.power.default.powermode").trim());
            r.put("governor",
                    shR("cat /sys/devices/system/cpu/cpu0/cpufreq/scaling_governor").trim());
            o.put("root", r);
        } catch (Exception e) {
            Log.w(TAG, "tuning 失败: " + e);
        }
        return o.toString();
    }

    public String setTuning(String key, String rawVal) {
        boolean on = "1".equals(rawVal);
        try {
            if ("shortcut_screen_on_keep".equals(key)) {
                ArchiveShortcut.setScreenOnKeepEnabled(appCtx, on);
            } else if ("screen_off_clean".equals(key)) {
                ScreenOffCleaner.setEnabled(appCtx, on);
            } else if ("screen_off_clean_min".equals(key)) {
                int mins = ScreenOffCleaner.DEFAULT_DELAY_MIN;
                if (rawVal != null && !rawVal.trim().isEmpty()) {
                    try { mins = Integer.parseInt(rawVal.trim()); } catch (Throwable ignored) { }
                }
                ScreenOffCleaner.setDelayMin(appCtx, mins);
            } else if ("perf".equals(key)) {
                setPerf(on);              // 走互斥逻辑
            } else if (on && ("save".equals(key) || "balanced".equals(key))) {
                // 🔴 与 setPerf 对称：省电 / 均衡 / 性能三者互斥。
                // 以前这里只写自己那一个键，会和性能模式同时为 1，
                // 表现是省电图标与性能标志叠加（实测）。打开任一模式时清掉另外两个。
                String keep = "save".equals(key)
                        ? "POWER_SAVE_MODE_OPEN" : "POWER_BALANCED_MODE_OPEN";
                StringBuilder sb = new StringBuilder();
                for (String k : new String[]{"POWER_SAVE_MODE_OPEN",
                        "POWER_BALANCED_MODE_OPEN", "POWER_PERFORMANCE_MODE_OPEN"}) {
                    if (!k.equals(keep)) sb.append("settings put system ").append(k).append(" 0;");
                }
                sb.append("settings put system ").append(keep).append(" 1");
                sh(sb.toString());
                // 用户主动切走性能模式 → 撤销「常驻守护」的意图，否则 KeepAlive 会写回来
                if (appCtx != null) {
                    appCtx.getSharedPreferences("app", 0).edit()
                            .putBoolean("perfWanted", false).apply();
                }
            } else if ("freezer".equals(key)) {
                // 显式写入 enabled / disabled，匹配开发者选项语义：
                // 否则在默认开启 use_freezer=true 的类原生 ROM 上，写 delete/default 关不掉且开关会回弹。
                sh("settings put global cached_apps_freezer " + (on ? "enabled" : "disabled"));
            } else if ("boot_recover".equals(key)) {
                AdbAutoRecover.setEnabled(appCtx, on);
                if (on && "ok".equals(state())) {
                    AdbAutoRecover.ensurePermission(appCtx, this);
                }
            } else {
                for (String[] t : TUNABLE) {
                    if (t[0].equals(key)) {
                        sh("settings put " + t[1] + " " + t[2] + " " + (on ? "1" : "0"));
                        break;
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "setTuning 失败: " + e);
        }
        return tuningJson();
    }

    /** Millet 白名单（豁免后台限制的应用），逗号分隔的包名。 */
    public String getMillet() {
        try {
            String v = shR("settings get system MILLET_NO_RESTRICT_APP").trim();
            return "null".equals(v) ? "" : v;
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * 确保本应用在系统的电源管理白名单里。
     *
     * 为什么要自动加：这个 App 的价值全靠常驻（常驻通知 + 定时刷新），
     * 一旦被系统按「很少使用」压进 RARE 桶，后台会被反复掐掉，
     * 表现就是通知断更、数据不刷新。用户自己不会想到去加白名单。
     *
     * 为什么不展示：白名单页只列第三方应用（listJson 已排除自己），
     * 所以这条记录不会出现在界面上，用户也就没有机会误删。
     */
    public void ensureSelfWhitelisted() {
        if (appCtx == null) return;
        if (AdbAutoRecover.isEnabled(appCtx)) {
            AdbAutoRecover.ensurePermission(appCtx, this);
        }
        String self = appCtx.getPackageName();
        try {
            String cur = shR("settings get system MILLET_NO_RESTRICT_APP").trim();
            if ("null".equals(cur)) cur = "";

            // 🔴 MIUI 按「逗号 + 空格」拆分这份列表。曾经用 "," 追加，写进去变成
            //    "...,com.microsoft.office.outlook,com.henry.appmanager" —— 两个包名被当成一个，
            //    本应用等于没进白名单，系统界面显示「智能限制」。
            //    而 split(",") 又能把它拆出来，于是「已在名单里」判定为真，永远不自我修复。
            // 所以这里整表规范化：拆开 → 去空 → 去重 → 用 ", " 重新拼。
            java.util.LinkedHashSet<String> set = new java.util.LinkedHashSet<>();
            for (String p : cur.split(",")) {
                String t = p.trim();
                if (!t.isEmpty()) set.add(t);
            }
            set.add(self);
            StringBuilder sb = new StringBuilder();
            for (String p : set) {
                if (sb.length() > 0) sb.append(", ");
                sb.append(p);
            }
            String csv = sb.toString();
            if (csv.equals(cur)) return;        // 已经是规范格式，不重复写
            sh("settings put system MILLET_NO_RESTRICT_APP '" + csv + "'");
            Log.i(TAG, "电源管理白名单已规范化并包含本应用");
        } catch (Throwable e) {
            Log.w(TAG, "加入白名单失败: " + e);
        }
    }

    /**
     * 通过当前可用 shell 通道重启手机；若用户开启了「重启自恢复」，
     * 动手前先补授 WRITE_SECURE_SETTINGS 并预置恢复状态，确保重启联网后自动拉回 tcpip:5555。
     */
    public boolean rebootDevice() {
        if (!"ok".equals(state())) return false;
        if (appCtx != null && AdbAutoRecover.isEnabled(appCtx)) {
            AdbAutoRecover.ensurePermission(appCtx, this);
        }
        try {
            // 留出 SettingsProvider 异步落盘窗口，避免刚改完设置秒点重启丢写入
            shellQuick("sleep 1; sync; svc power reboot || reboot", 8000);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "重启设备失败: " + t);
            return false;
        }
    }

    public String setMillet(String csv) {
        try {
            sh("settings put system MILLET_NO_RESTRICT_APP '" + csv + "'");
        } catch (Exception e) {
            Log.w(TAG, "setMillet 失败: " + e);
        }
        return getMillet();
    }

    // ---------- 性能模式 ----------

    /**
     * MIUI/HyperOS 的「性能模式」开关。
     * 实测 `settings put system POWER_PERFORMANCE_MODE_OPEN 1` 可写、且能保持。
     */
    private boolean getPerfMode() {
        // 优先读本地 Settings，避开 KeepAlive 每轮和列表刷新争用 AdbService 锁。
        try {
            if (appCtx != null) {
                String raw = android.provider.Settings.System.getString(
                        appCtx.getContentResolver(), "POWER_PERFORMANCE_MODE_OPEN");
                raw = raw == null ? "" : raw.trim();
                if ("1".equals(raw)) return true;
                if ("0".equals(raw)) return false;
            }
        } catch (Throwable ignored) { }
        return getPerfModeShell();
    }

    private boolean getPerfModeShell() {
        try {
            String v = shR("settings get system POWER_PERFORMANCE_MODE_OPEN").trim();
            return "1".equals(v);
        } catch (Exception e) {
            return false;
        }
    }

    /** 只读查询，给常驻服务做「被系统改回去了吗」的判断 */
    public boolean perfOn() { return getPerfMode(); }

    public String setPerf(boolean on) {
        JSONObject o = new JSONObject();
        // 记住用户意图，供 KeepAliveService 在后台守着自己重新施加。
        // 用户主动打开 = 重置「频繁被系统取消」的计数与暂停状态。
        try {
            if (appCtx != null) {
                android.content.SharedPreferences.Editor e =
                        appCtx.getSharedPreferences("app", 0).edit()
                                .putBoolean("perfWanted", on);
                if (on) e.putBoolean("perfPaused", false).putString("perfReverts", "");
                e.apply();
            }
        } catch (Throwable ignored) { }
        try {
            // 三个模式互斥：省电 / 均衡 / 性能，同时只能有一个为 1。
            // 只开性能而不关省电，会被省电模式压回去 —— 这是「总回退」的根因。
            if (on) {
                sh("settings put system POWER_SAVE_MODE_OPEN 0");
                sh("settings put system POWER_BALANCED_MODE_OPEN 0");
                sh("settings put system POWER_PERFORMANCE_MODE_OPEN 1");
            } else {
                sh("settings put system POWER_PERFORMANCE_MODE_OPEN 0");
                sh("settings put system POWER_BALANCED_MODE_OPEN 1");
            }
            // 写入后直接回读 shell，避免 ContentResolver 缓存短暂返回旧值。
            o.put("on", getPerfModeShell());
            o.put("adb_ok", true);
        } catch (Exception e) {
            try {
                o.put("on", false);
                o.put("adb_ok", false);
                o.put("adb_msg", String.valueOf(e.getMessage()));
            } catch (Exception ignored) { }
        }
        return o.toString();
    }

    // ---------- 主接口 ----------

    public String listJson(boolean withPss) {
        String st = state();
        if (!"ok".equals(st)) return errorPayload(st, withPss);
        // 🔴 每次拉全量列表前先补一次限制（手动刷新、切回前台都走这里）。
        //    用户看到「已限制」的那一刻，限制应该是真的在生效的 ——
        //    不能等后台那个 3 分钟的 full 周期。约 1.7 秒，只对有进程的包执行。
        try { reassertRestrictions(); } catch (Throwable ignored) { }
        try {
            return buildList(withPss);
        } catch (Exception e) {
            Log.w(TAG, "取数失败: " + e);
            return errorPayload("error", withPss);
        }
    }

    /**
     * 一次取出全部「包名 → 应用显示名」。
     *
     * 以前只查 AppNames.MAP（一张手写的 61 条表），表里没有的包一律回落到包名，
     * 于是「抖音极速版」这类应用看到的是 com.ss.android.ugc.aweme.lite。
     *
     * 改成问系统要真实 label：getInstalledApplications 一次 IPC 拿全表，
     * 比逐包 getApplicationInfo 快得多（600 个包是 1 次调用而不是 600 次）。
     * 依赖 manifest 里的 QUERY_ALL_PACKAGES —— 没有它，Android 11+ 只返回
     * 与自身有交互的少数包，大部分应用仍然拿不到名字。
     */
    /**
     * 包名 → 显示名。
     *
     * 分两轮，顺序很关键：
     *
     * 1. **先取所有启动 Activity 的 label**（一次 queryIntentActivities 拿全）。
     *    `ApplicationInfo.loadLabel()` 只认 `<application android:label>`，
     *    但有些应用把名字写在启动 `<activity>` 上（百度网盘就是），application 层没有
     *    label，loadLabel 就会回落到包名。而桌面显示用的正是 Activity 的 label ——
     *    所以这一轮拿到的才是「用户认得的名字」。
     *
     * 2. 再用 `getInstalledApplications(0)` 补齐没有启动入口的包（系统组件等）。
     *    已存在的条目**不覆盖**，避免把第 1 轮的好名字冲掉。
     */
    /**
     * 🔴 必须缓存：`loadLabel` 会为每个应用加载它的**资源表**，
     * 598 个应用一次性解析下来，进程内存会瞬间冲到 450MB 以上
     * （实测刷新时 139MB → 455MB，GC 之后才回落，中间卡 5~7 秒）。
     * 应用名基本不会变，缓存起来即可，代价是刚装的应用最多 5 分钟内显示包名。
     */
    private Map<String, String> labelCache;
    /** 包名 → versionCode。和 labelCache 一起填，用于判断 AOT 记录是否因应用更新而失效 */
    private final Map<String, Long> verCache = new HashMap<String, Long>();
    /** 第三方（含更新过的系统）应用版本快照，供 AotKeeper 建立基线时优先复用，避免后台重复调 getInstalledPackages */
    private static volatile Map<String, Long> userVerCache = null;
    private static volatile long userVerCacheAt = 0L;
    private long labelCacheAt = 0;
    private int labelCacheCount = -1;
    private static final long LABEL_TTL = 30 * 60 * 1000L;

    /** 若最近 30 分钟内已由 labelMap 采集过第三方应用版本号，直接返回副本供 AotKeeper 复用。 */
    static Map<String, Long> cachedUserAppVersions() {
        Map<String, Long> snap = userVerCache;
        if (snap == null || snap.isEmpty()) return null;
        if (System.currentTimeMillis() - userVerCacheAt >= LABEL_TTL) return null;
        return new java.util.LinkedHashMap<String, Long>(snap);
    }

    /** 桌面索引是否已建好（buildindex 完成时写 locIndexAt） */
    private boolean locIndexReady = false;
    /** 上次索引完成的时间戳，0 表示从没建过 */
    private long locIndexAt = 0;
    /** 上次遍历停在第几页（>1 = 没建完，下次点「开始」会续传） */
    private int locIndexPage = 1;
    /**
     * 索引里出现的应用名集合。
     *
     * 用来判断「这个应用在桌面上到底有没有图标」——装了很多应用但没往桌面拖的
     * （比如 阿里巴巴/1688），定位永远找不到，这种就不该显示定位按钮，
     * 让用户点一个必然失败的按钮比不显示更糟。
     */
    private java.util.Set<String> locIndexKeys = new java.util.HashSet<String>();

    /** 有启动入口（桌面能放图标）的包；labelMap 里本来就在查，这里留存下来给前端判断 */
    private static Set<String> launchableSet = null;
    /** 含已禁用/已对当前用户卸载的系统应用在内，凡是声明了桌面启动图标的包（用于「建标」过滤） */
    private static Set<String> shortcutableSet = null;
    /** 针对 pm uninstall --user 0 归档的系统应用：缓存其是否含 LAUNCHER 入口与系统分区的 APK 路径 */
    private static final Map<String, Boolean> uninstalledLauncherCache = new HashMap<String, Boolean>();
    private static final Map<String, String> uninstalledApkCache = new HashMap<String, String>();

    static boolean isUninstalledLaunchable(String pkg) {
        if (pkg == null) return false;
        synchronized (uninstalledLauncherCache) {
            Boolean v = uninstalledLauncherCache.get(pkg);
            return v != null && v.booleanValue();
        }
    }

    static String getUninstalledApkPath(String pkg) {
        if (pkg == null) return null;
        synchronized (uninstalledApkCache) {
            return uninstalledApkCache.get(pkg);
        }
    }

    /** 确保单个已卸载系统应用已探测过 LAUNCHER 入口与原始 APK 路径。 */
    void ensureUninstalledProbed(String pkg) {
        if (pkg == null || pkg.isEmpty()) return;
        synchronized (uninstalledLauncherCache) {
            if (uninstalledLauncherCache.containsKey(pkg)) return;
        }
        Set<String> one = new HashSet<String>();
        one.add(pkg);
        probeUninstalledPkgs(one);
    }

    /** 批量探测 pm uninstall --user 0 系统应用的桌面入口与可读 APK 路径（只查差集，开销极小）。 */
    private void probeUninstalledPkgs(Set<String> targets) {
        if (targets == null || targets.isEmpty()) return;
        List<String> todo = new ArrayList<String>();
        synchronized (uninstalledLauncherCache) {
            for (String p : targets) {
                if (p != null && p.matches("[a-zA-Z0-9._]+")
                        && !uninstalledLauncherCache.containsKey(p)) {
                    todo.add(p);
                }
            }
        }
        if (todo.isEmpty()) return;
        final int step = 20;
        for (int i = 0; i < todo.size(); i += step) {
            int end = Math.min(i + step, todo.size());
            StringBuilder cmd = new StringBuilder("for p in");
            for (int j = i; j < end; j++) cmd.append(' ').append(todo.get(j));
            cmd.append("; do d=$(dumpsys package \"$p\" 2>/dev/null); ");
            cmd.append("has=0; case \"$d\" in *android.intent.category.LAUNCHER*) has=1 ;; esac; ");
            cmd.append("cp=$(printf '%s\\n' \"$d\" | grep 'codePath=' | sed -n '1p'); ");
            cmd.append("echo \"${p}|${has}|${cp#*codePath=}\"; done");
            try {
                String out = shR(cmd.toString());
                if (out == null) continue;
                for (String raw : out.split("\n")) {
                    String line = raw.trim();
                    int a = line.indexOf('|');
                    if (a <= 0) continue;
                    int b = line.indexOf('|', a + 1);
                    if (b <= a) continue;
                    String pkg = line.substring(0, a).trim();
                    boolean has = "1".equals(line.substring(a + 1, b).trim());
                    String codePath = line.substring(b + 1).trim();
                    String apk = ArchiveShortcut.findApkFile(codePath);
                    synchronized (uninstalledLauncherCache) {
                        uninstalledLauncherCache.put(pkg, has);
                    }
                    if (apk != null) {
                        synchronized (uninstalledApkCache) {
                            uninstalledApkCache.put(pkg, apk);
                        }
                    }
                }
            } catch (Throwable t) {
                Log.w(TAG, "探测已卸载系统应用元数据失败: " + t);
            }
        }
    }

    private Map<String, String> labelMap(int pkgCount) {
        long now = System.currentTimeMillis();
        if (labelCache != null && labelCacheCount == pkgCount
                && (now - labelCacheAt) < LABEL_TTL) {
            return labelCache;
        }
        Map<String, String> m = new HashMap<String, String>();
        if (appCtx == null) return m;
        try {
            android.content.pm.PackageManager pm = appCtx.getPackageManager();

            // 第 1 轮：合并查询全部带桌面启动图标的应用（含已启用与已归档/禁用/对当前用户卸载），
            // 一次 queryIntentActivities 同时产出桌面名称与 shortcutableSet，
            // buildList 再按实时 active/disabled 区分当前桌面可见（launcher）与可建标（has_icon），
            // 直接少一次全机 PM 查询，且归档/还原后 launcher 标志实时同步。
            Set<String> shortcutable = new HashSet<String>();
            try {
                android.content.Intent launcherAll = new android.content.Intent(
                        android.content.Intent.ACTION_MAIN);
                launcherAll.addCategory(android.content.Intent.CATEGORY_LAUNCHER);
                java.util.List<android.content.pm.ResolveInfo> allRis =
                        pm.queryIntentActivities(launcherAll, ArchiveShortcut.queryAllLauncherFlags());
                for (android.content.pm.ResolveInfo ri : allRis) {
                    if (ri == null || ri.activityInfo == null) continue;
                    if (!ArchiveShortcut.isActivityLaunchable(pm, ri.activityInfo)) continue;
                    String pkg = ri.activityInfo.packageName;
                    shortcutable.add(pkg);
                    if (!m.containsKey(pkg)) {
                        CharSequence cs = ri.loadLabel(pm);
                        if (cs != null) {
                            String nm = cs.toString().trim();
                            if (!nm.isEmpty() && !nm.equals(pkg)) m.put(pkg, nm);
                        }
                    }
                }
            } catch (Throwable e) {
                Log.w(TAG, "取桌面启动入口失败: " + e);
            }
            shortcutableSet = shortcutable;
            launchableSet = shortcutable;

            // 第 2 轮：没有启动入口的包（系统组件、服务类应用）
            // 用 getInstalledPackages 而不是 getInstalledApplications：顺带拿到 versionCode，
            // 前端要用它判断「应用更新后 AOT 记录是否失效」，同时缓存第三方应用版本供 AotKeeper 复用。
            Map<String, Long> userVers = new java.util.LinkedHashMap<String, Long>();
            for (android.content.pm.PackageInfo pi : pm.getInstalledPackages(0)) {
                android.content.pm.ApplicationInfo ai = pi.applicationInfo;
                if (ai == null) continue;
                try {
                    long vc = pi.getLongVersionCode();
                    verCache.put(ai.packageName, vc);
                    boolean isSys = (ai.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0;
                    boolean isUpdSys = (ai.flags & android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;
                    if (!isSys || isUpdSys) {
                        userVers.put(ai.packageName, vc);
                    }
                } catch (Throwable ignored) { }
                try {
                    if (m.containsKey(ai.packageName)) continue;
                    CharSequence cs = ai.loadLabel(pm);
                    if (cs == null) continue;
                    String nm = cs.toString().trim();
                    // 少数应用把 label 写成包名或空串，这种交给兜底逻辑
                    if (nm.isEmpty() || nm.equals(ai.packageName)) continue;
                    m.put(ai.packageName, nm);
                } catch (Throwable ignored) { }
            }
            userVerCache = userVers;
            userVerCacheAt = now;
        } catch (Throwable e) {
            Log.w(TAG, "取应用名失败: " + e);
        }
        labelCache = m;
        labelCacheAt = now;
        labelCacheCount = pkgCount;
        return m;
    }

    private String buildList(boolean withPss) throws Exception {

        // 🔴 索引信息必须在组装 apps 之前读好：下面每个应用要按 in_index 决定
        //    显不显示定位按钮。放到函数末尾去读的话，这一轮用的永远是上一轮的旧值
        //    （表现就是「明明桌面上没这个应用，定位按钮还在」）。
        try {
            locIndexAt = appCtx == null ? 0
                    : appCtx.getSharedPreferences("app", 0).getLong("locIndexAt", 0);
            locIndexReady = locIndexAt > 0;
            // 索引是否**没建完**：locIndexPage > 1 说明上次遍历中途被打断，
            // 下次点「开始」会从这一页续传。前端据此提示用户去补齐索引。
            // 🔴 重建时索引会被清空，但 locIndexAt 还是旧的 → 光看 idx_ready 会误判成「有索引」，
            //    结果一堆应用没有定位按钮又没有任何解释（实测被问到）。
            locIndexPage = appCtx == null ? 1
                    : appCtx.getSharedPreferences("app", 0).getInt("locIndexPage", 1);
            java.util.Set<String> keys = new java.util.HashSet<String>();
            if (locIndexReady && appCtx != null) {
                org.json.JSONObject idx = new org.json.JSONObject(
                        appCtx.getSharedPreferences("app", 0).getString("locIndex", "{}"));
                java.util.Iterator<String> it = idx.keys();
                while (it.hasNext()) keys.add(it.next());
            }
            locIndexKeys = keys;
        } catch (Throwable ignored) { }

        // 夹心双采样首拍：在 pm/alarm/restricted/ps（自然耗时 ~1–1.8s）之前先拍 t0，
        // 列表刷新完毕后再拍 t1 做真实瞬时功率差分，零额外等待、零后台轮询。
        AppOpsPower.UidFreqSnap uidSnap0 = withPss ? AppOpsPower.readUidTimeInState(this) : null;
        PssInfo pssInfo = withPss ? getPss() : new PssInfo();
        Map<String, Long> pss = pssInfo.pss;

        Set<String> active = pkgsMin(PKG_SNAPSHOT_MIN_ROWS, "--user", "0");
        Set<String> all = pkgsMin(PKG_SNAPSHOT_MIN_ROWS, "-u", "--user", "0");
        if (all.isEmpty()) all = active;
        // 必须带 -u：L2/L3 对 user 0 卸载的系统应用不会出现在裸 `pm list packages -s` 中，
        // 不加 -u 会导致刷新后仍显示「已归档」但蓝色「系统」标签丢失。
        Set<String> system = pkgsMin(PKG_SNAPSHOT_MIN_ROWS, "-s", "-u", "--user", "0");
        Set<String> disabled = getDisabled();
        Set<String> suspended = getSuspended();
        if (DEBUG) Log.i(TAG, "active=" + active.size() + " all=" + all.size()
                + " system=" + system.size() + " suspended=" + suspended.size()
                + " restricted=" + getRestricted().size());
        // alarm 唤醒次数：只有需要完整数据时才查（一次 dumpsys alarm 约 0.3-0.6 秒）
        Map<String, Integer> wakeups = withPss
                ? getWakeups() : new HashMap<String, Integer>();
        if (DEBUG) Log.i(TAG, "pss 条目数=" + pss.size()
                + " cpu 条目数=" + pssInfo.cpuMs.size()
                + " wakeups 条目数=" + wakeups.size());
        Set<String> restricted = getRestricted();
        Map<String, String> labels = labelMap(all.size());

        // 对 pm uninstall --user 0 的系统应用补查 LAUNCHER 入口与系统 APK 路径（PackageManager 会跳过它们）
        Set<String> uninstalledSys = new HashSet<String>();
        for (String p : all) {
            if (!active.contains(p) && !disabled.contains(p)) uninstalledSys.add(p);
        }
        probeUninstalledPkgs(uninstalledSys);

        // 每个应用当前有几个进程。多进程通常意味着它在后台挂了常驻组件
        // （:pushservice / :channel / :widget / :longlink…），是「偷偷活动」的直接证据。
        // 一次 ps 就够，约 0.5 秒；比前面几条 pm 查询便宜。
        Map<String, Integer> procCnt = new HashMap<String, Integer>();
        try {
            for (String line : sh("ps -A -o NAME 2>/dev/null").split("\n")) {
                String n = line.trim();
                if (n.isEmpty() || "NAME".equals(n)) continue;      // 表头
                int c = n.indexOf(':');
                String p = c > 0 ? n.substring(0, c) : n;
                Integer old = procCnt.get(p);
                procCnt.put(p, old == null ? 1 : old + 1);
            }
        } catch (Exception ignored) { }

        List<JSONObject> apps = new ArrayList<JSONObject>();
        List<String> sortedPkgs = new ArrayList<String>(all);
        Collections.sort(sortedPkgs);
        // 把自己排除掉：在列表里对着自己点「归档」会直接把本应用冻结，界面立刻打不开，
        // 只能回电脑用 adb shell pm enable 救回来 —— 这种误操作不值得给机会。
        String selfPkg = appCtx == null ? null : appCtx.getPackageName();

        // Millet 白名单（豁免后台限制）：一条 settings get，顺手带上，前端好打「白名单」胶囊
        Set<String> white = new HashSet<String>();
        try {
            String ml = shR("settings get system MILLET_NO_RESTRICT_APP").trim();
            if (!ml.isEmpty() && !"null".equals(ml)) {
                for (String x : ml.split(",")) {
                    x = x.trim();
                    if (!x.isEmpty()) white.add(x);
                }
            }
        } catch (Exception ignored) { }

        // 夹心双采样尾拍：计算每个应用的当前估算功率（W）
        Map<String, Double> appPowerW = new HashMap<String, Double>();
        if (withPss) {
            try {
                long refT0 = uidSnap0 != null ? uidSnap0.tsMs : pssInfo.cpuSampleTsMs;
                if (refT0 > 0L) {
                    long elapsed = android.os.SystemClock.elapsedRealtime() - refT0;
                    if (elapsed >= 0L && elapsed < 500L) {
                        try { Thread.sleep(500L - elapsed); } catch (InterruptedException ignored) { }
                    }
                }
                AppOpsPower.UidFreqSnap uidSnap1 = uidSnap0 != null
                        ? AppOpsPower.readUidTimeInState(this) : null;
                Map<String, Long> deltaCpuMsByPkg = new HashMap<String, Long>();
                long statDtMs = 0L;
                if (!pssInfo.pkgByPid.isEmpty() && pssInfo.cpuSampleTsMs > 0L) {
                    Map<Integer, Long> perPid1 = readPidCpuMs(pssInfo.pkgByPid.keySet());
                    statDtMs = android.os.SystemClock.elapsedRealtime() - pssInfo.cpuSampleTsMs;
                    for (Map.Entry<Integer, Long> e : perPid1.entrySet()) {
                        Long c0 = pssInfo.pidCpuMs.get(e.getKey());
                        if (c0 == null) continue;
                        long d = e.getValue().longValue() - c0.longValue();
                        if (d <= 0L) continue;
                        String base = pssInfo.pkgByPid.get(e.getKey());
                        if (base == null) continue;
                        Long oldD = deltaCpuMsByPkg.get(base);
                        deltaCpuMsByPkg.put(base, Long.valueOf((oldD == null ? 0L : oldD.longValue()) + d));
                    }
                    // 同步刷新 cpuMs 到最新一拍
                    if (!perPid1.isEmpty()) {
                        pssInfo.cpuMs.clear();
                        for (Map.Entry<Integer, Long> e : perPid1.entrySet()) {
                            String base = pssInfo.pkgByPid.get(e.getKey());
                            if (base == null) continue;
                            Long oldC = pssInfo.cpuMs.get(base);
                            pssInfo.cpuMs.put(base, Long.valueOf((oldC == null ? 0L : oldC.longValue()) + e.getValue().longValue()));
                        }
                    }
                }
                Map<String, Integer> pkgToUid = new HashMap<String, Integer>();
                if (appCtx != null) {
                    try {
                        List<android.content.pm.ApplicationInfo> ais =
                                appCtx.getPackageManager().getInstalledApplications(0);
                        if (ais != null) {
                            for (android.content.pm.ApplicationInfo ai : ais) {
                                if (ai != null && ai.packageName != null) {
                                    pkgToUid.put(ai.packageName, Integer.valueOf(ai.uid));
                                }
                            }
                        }
                    } catch (Throwable ignored) { }
                }
                AppOpsPower.CpuPowerModel model = AppOpsPower.getCpuPowerModel(this);
                JSONObject livePower = AppOpsPower.readLivePower(appCtx);
                appPowerW = AppOpsPower.estimateAppPowerWatts(
                        uidSnap0, uidSnap1, deltaCpuMsByPkg, statDtMs, pkgToUid, model, livePower);
            } catch (Throwable ignored) { }
        }

        Set<String> tempAwake = ArchiveShortcut.tempAwakePackages(appCtx);
        PkgSafety.ensureLoaded(appCtx);

        for (String pkg : sortedPkgs) {
            if (pkg.equals(selfPkg)) continue;
            JSONObject a = new JSONObject();
            try {
                a.put("white", white.contains(pkg));
                Long vc = verCache.get(pkg);
                if (vc != null) a.put("ver", vc.longValue());
                String label = labels.get(pkg);
                if (label == null) {
                    String fromApk = ArchiveShortcut.loadLabelFromApk(appCtx, getUninstalledApkPath(pkg));
                    if (fromApk != null && !fromApk.isEmpty()) label = fromApk;
                }
                if (label == null) label = AppNames.MAP.containsKey(pkg) ? AppNames.MAP.get(pkg) : pkg;
                a.put("pkg", pkg);
                a.put("label", label);
                // 三种「归档」状态都要认：disable-user（数据保留）、
                // 系统包 uninstall --user 0 / Binder 卸载（可 install-existing 恢复）、
                // 以及 suspend --user 0 暂停归档（可 unsuspend 恢复，数据保留）；
                // 通过桌面快捷方式临时唤醒的应用仍保持归档标志。
                boolean isSuspended = suspended.contains(pkg);
                boolean isFrozen = disabled.contains(pkg) || !active.contains(pkg)
                        || isSuspended || tempAwake.contains(pkg);
                a.put("frozen", isFrozen);
                if (isSuspended) a.put("suspended", true);
                a.put("system", system.contains(pkg));
                Long v = pss.get(pkg);
                a.put("pss", v == null ? 0 : v);
                Long cpu = pssInfo.cpuMs.get(pkg);
                a.put("cpu_ms", cpu == null ? 0 : cpu.longValue());
                Double pw = appPowerW.get(pkg);
                if (pw != null && pw.doubleValue() > 0.0) a.put("power_w", pw.doubleValue());
                Integer wk = wakeups.get(pkg);
                a.put("wakeups", wk == null ? 0 : wk.intValue());
                a.put("active", pssInfo.active.contains(pkg));
                a.put("restricted", restricted.contains(pkg));
                // 有进程就带这个字段：1 个进程也显示，用户点开能看是哪条、占多少
                Integer pc = procCnt.get(pkg);
                if (pc != null && pc.intValue() > 0) a.put("procs", pc.intValue());
                // 只有当前未归档且桌面能放图标的才显示「定位」按钮；纯服务类应用没有启动入口
                boolean inShortcutable = shortcutableSet != null && shortcutableSet.contains(pkg);
                a.put("launcher", !isFrozen && inShortcutable);
                // 含已归档应用（含系统 uninstall --user 0）在内，凡桌面上原本有图标的软件才允许「建标」
                boolean hasIcon = inShortcutable || isUninstalledLaunchable(pkg);
                a.put("has_icon", hasIcon);
                // 桌面索引里没有这个名字 = 桌面上没有它的图标，定位必然失败 → 不显示按钮
                a.put("in_index", locIndexKeys != null && locIndexKeys.contains(label));
                a.put("idx_ready", locIndexReady);
                // 系统包安全等级码（u=红线 / e=谨慎 / a=进阶 / r=推荐），未命中不写字段省体积
                String safeLvl = PkgSafety.levelOf(appCtx, pkg);
                if (!safeLvl.isEmpty()) a.put("safe", safeLvl);
            } catch (Exception ignored) { }
            apps.add(a);
        }

        final Map<String, JSONObject> byPkg = new HashMap<String, JSONObject>();
        for (JSONObject a : apps) byPkg.put(a.optString("pkg"), a);
        Collections.sort(apps, new Comparator<JSONObject>() {
            @Override
            public int compare(JSONObject x, JSONObject y) {
                int rx = rank(x), ry = rank(y);
                if (rx != ry) return rx - ry;
                String lx = x.optString("label"), ly = y.optString("label");
                boolean namedX = !lx.equals(x.optString("pkg"));
                boolean namedY = !ly.equals(y.optString("pkg"));
                if (namedX != namedY) return namedX ? -1 : 1;
                boolean sysX = x.optBoolean("system"), sysY = y.optBoolean("system");
                if (sysX != sysY) return sysX ? 1 : -1;
                return lx.toLowerCase().compareTo(ly.toLowerCase());
            }
        });

        JSONArray arr = new JSONArray();
        int frozen = 0, restrictedCount = 0;
        for (JSONObject a : apps) {
            arr.put(a);
            if (a.optBoolean("frozen")) frozen++;
            if (a.optBoolean("restricted")) restrictedCount++;
        }

        JSONObject out = new JSONObject();
        try {
            out.put("apps", arr);
            out.put("active", active.size());
            out.put("total", all.size());
            out.put("frozen", frozen);
            out.put("restricted_count", restrictedCount);
            out.put("with_pss", withPss);
            out.put("battery", getBattery());
            out.put("adb_ok", true);
            out.put("adb_state", "ok");
            out.put("adb_msg", "");
            out.put("adb_port", port);
            out.put("adb_tls", tlsMode);
            out.put("adb_tcp_port", tcpPort());
            out.put("wireless_supported", android.os.Build.VERSION.SDK_INT >= 30);
            out.put("wifi_connected", isWifiConnected(appCtx));
            out.put("boot_recover_ready", AdbAutoRecover.isEnabled(appCtx) && AdbAutoRecover.isReady(appCtx));
            out.put("boot_recover_status", AdbAutoRecover.lastStatus(appCtx));
            out.put("boot_recover_os_bug", AdbAutoRecover.hasAndroid1112TrustBug());
            out.put("a11y_ready", A11yService.ready());
            out.put("a11y_enabled", A11yService.configured(appCtx));
            out.put("idx_at", locIndexAt);
            out.put("idx_partial", locIndexPage > 1);
            out.put("perf", getPerfMode());
            // 「系统频繁取消性能模式」的暂停状态：前端据此弹一次说明
            try {
                android.content.SharedPreferences sp = appCtx.getSharedPreferences("app", 0);
                boolean paused = sp.getBoolean("perfPaused", false);
                out.put("perf_paused", paused);
                if (paused) out.put("perf_reverts", sp.getString("perfReverts", ""));
            } catch (Throwable ignored) { }
            if (withPss) {
                long[] mem = getMemInfo();
                out.put("mem_total", mem[0]);
                out.put("mem_avail", mem[1]);
                out.put("mem_pct", mem[0] > 0
                        ? Math.round((mem[0] - mem[1]) * 1000.0 / mem[0]) / 10.0 : 0);
            }
        } catch (Exception ignored) { }
        return out.toString();
    }

    private static int rank(JSONObject a) {
        if (a.optBoolean("frozen")) return 0;
        if (a.optBoolean("restricted")) return 1;
        return 2;
    }

    private String errorPayload(String st, boolean withPss) {
        JSONObject out = new JSONObject();
        try {
            out.put("apps", new JSONArray());
            out.put("active", 0);
            out.put("total", 0);
            out.put("frozen", 0);
            out.put("restricted_count", 0);
            out.put("with_pss", withPss);
            out.put("battery", JSONObject.NULL);
            out.put("adb_ok", false);
            out.put("adb_state", st);
            out.put("adb_msg", "");
            out.put("adb_port", port);
            out.put("adb_tls", tlsMode);
            out.put("adb_tcp_port", tcpPort());
            out.put("wireless_supported", android.os.Build.VERSION.SDK_INT >= 30);
            out.put("wifi_connected", isWifiConnected(appCtx));
            out.put("boot_recover_ready", AdbAutoRecover.isEnabled(appCtx) && AdbAutoRecover.isReady(appCtx));
            out.put("boot_recover_status", AdbAutoRecover.lastStatus(appCtx));
            out.put("boot_recover_os_bug", AdbAutoRecover.hasAndroid1112TrustBug());
            out.put("a11y_ready", A11yService.ready());
            out.put("a11y_enabled", A11yService.configured(appCtx));
        } catch (Exception ignored) { }
        return out.toString();
    }

    private static void logArchiveCmd(String action, String pkg, String step, String cmd,
                                      ShellDiag d, boolean ok) {
        String line = "归档操作 action=" + action + " pkg=" + pkg + " step=" + step
                + " ok=" + ok + " v2=" + d.v2 + " rc=" + d.exitCode
                + " outLen=" + logLen(d.stdout) + " errLen=" + logLen(d.stderr)
                + " cmd=\"" + logClip(cmd, 120) + "\""
                + " out=\"" + logClip(d.stdout, 180) + "\""
                + " err=\"" + logClip(d.stderr, 180) + "\"";
        if (ok) Log.i(TAG, line); else Log.w(TAG, line);
    }

    private static void logArchiveResult(String action, String pkg, boolean ok, String path) {
        String line = "归档结果 action=" + action + " pkg=" + pkg
                + " ok=" + ok + " path=" + path;
        opDiag(line);
        if (ok) Log.i(TAG, line); else Log.w(TAG, line);
    }

    private void logArchivePostState(String action, List<String> items,
                                     Map<String, Boolean> verdicts) {
        try {
            Set<String> disabledNow = getDisabled();
            Set<String> activeNow = pkgsMin(PKG_SNAPSHOT_MIN_ROWS, "--user", "0");
            Set<String> suspendedNow = getSuspended();
            for (String p : items) {
                boolean isDisabled = disabledNow != null && disabledNow.contains(p);
                boolean isActive = activeNow != null && activeNow.contains(p);
                boolean isSuspended = suspendedNow != null && suspendedNow.contains(p);
                boolean archived = isDisabled || !isActive || isSuspended;
                boolean restored = isActive && !isDisabled && !isSuspended;
                boolean expected = "freeze".equals(action) ? archived : restored;
                Boolean verdict = verdicts.get(p);
                String verdictText = verdict == null ? "null" : String.valueOf(verdict.booleanValue());
                boolean match = verdict != null && verdict.booleanValue() == expected;
                String line = "归档复核 action=" + action + " pkg=" + p
                        + " verdict=" + verdictText + " disabled=" + isDisabled
                        + " active=" + isActive + " suspended=" + isSuspended
                        + " archived=" + archived + " restored=" + restored
                        + " match=" + match;
                if (match) Log.i(TAG, line); else Log.w(TAG, line);
            }
        } catch (Throwable t) {
            Log.w(TAG, "归档复核读取失败 action=" + action + ": " + t);
        }
    }

    /** action: freeze / unfreeze / restrict / unrestrict */
    public String batch(String pkgsJson, String action) {
        String st = state();
        JSONObject out = new JSONObject();
        JSONArray fail = new JSONArray();
        int ok = 0;
        List<String> items = new ArrayList<String>();
        try {
            JSONArray in = new JSONArray(pkgsJson);
            for (int i = 0; i < in.length(); i++) items.add(in.getString(i));
        } catch (Exception ignored) { }

        if (!"ok".equals(st)) {
            try {
                out.put("ok", 0);
                for (String p : items) fail.put(p);
                out.put("fail", fail);
                out.put("adb_ok", false);
                out.put("adb_state", st);
                out.put("adb_msg", "");
                out.put("adb_port", port);
                out.put("adb_tls", tlsMode);
            } catch (Exception ignored) { }
            return out.toString();
        }

        // 归档需区分系统/第三方（第三方绝不走卸载）；还原需区分禁用 / 卸载当前用户 / 暂停三种归档方式，
        // 统一在批前各取一次全集，避免逐包重复查询。
        Set<String> active = null, disabled = null, suspended = null, systemSet = null;
        if ("freeze".equals(action)) {
            try {
                systemSet = pkgsMin(PKG_SNAPSHOT_MIN_ROWS, "-s", "-u", "--user", "0");
            } catch (Exception e) {
                Log.w(TAG, "读取系统包清单失败，将逐包使用本地 PackageManager 判定: " + e);
            }
        } else if ("unfreeze".equals(action)) {
            try {
                active = pkgsMin(PKG_SNAPSHOT_MIN_ROWS, "--user", "0");
            } catch (Exception e) {
                Log.w(TAG, "读取已安装列表失败，将逐包复核: " + e);
            }
            try {
                disabled = getDisabled();
            } catch (Exception e) {
                Log.w(TAG, "读取已禁用列表失败，将逐包复核: " + e);
            }
            try {
                suspended = getSuspended();
            } catch (Exception e) {
                Log.w(TAG, "读取已暂停列表失败，将逐包复核: " + e);
            }
        }

        Map<String, Boolean> verdicts = new java.util.LinkedHashMap<String, Boolean>();
        if (("freeze".equals(action) || "unfreeze".equals(action)) && !items.isEmpty()) {
            Log.i(TAG, "归档批量 action=" + action + " n=" + items.size());
        }
        for (String p : items) {
            boolean done = doOne(p, action, active, disabled, suspended, systemSet);
            verdicts.put(p, Boolean.valueOf(done));
            if (done) {
                ok++;
                // 成功后记一条历史；上限为 0 时 OpHistory 内部会直接跳过
                OpHistory.record(appCtx, p, action);
            } else fail.put(p);
        }
        if ("freeze".equals(action) || "unfreeze".equals(action)) {
            logArchivePostState(action, items, verdicts);
        }
        try {
            out.put("ok", ok);
            out.put("fail", fail);
            out.put("adb_ok", true);
            out.put("adb_state", "ok");
            out.put("adb_msg", "");
            out.put("adb_port", port);
            out.put("adb_tls", tlsMode);
        } catch (Exception ignored) { }
        return out.toString();
    }

    /**
     * 跨系统、按生效结果自动升级的 4 级归档链路（不写死任何系统/品牌/版本）：
     *   L1: pm disable-user --user 0 <pkg>（全量首选，保留 APK 与数据）
     *   L2: pm uninstall --user 0 <pkg>（仅系统应用，实测未生效或仅清更新包则自动复查/升级）
     *   L3: app_process 直接调 IPackageManager.deletePackageVersioned（仅系统应用，绕过 shell CLI 拦截，自动兼容更新过的系统应用二段卸载）
     *   L4: am force-stop + cmd package suspend --user 0 <pkg>（全系统通用无损兜底，保留数据、随时可 unsuspend 还原）
     */
    private boolean freezeOne(String p, Set<String> systemSet, String preferredMode, boolean logSteps)
            throws Exception {
        if (p == null || p.isEmpty() || !p.matches("[a-zA-Z0-9._]+")) return false;
        if (appCtx != null && p.equals(appCtx.getPackageName())) {
            Log.w(TAG, "拒绝归档本应用: " + p);
            return false;
        }

        // 快捷方式退台重归档：原归档就是 L4 暂停，直接重新暂停，不误升级为卸载
        if (ArchiveShortcut.MODE_SUSPEND.equals(preferredMode)) {
            return trySuspendL4(p, logSteps);
        }

        // 快捷方式退台重归档：原归档是 L3 Binder 卸载，直接从 L3 开始，免去必败的 L2 探测
        if (ArchiveShortcut.MODE_BINDER.equals(preferredMode)) {
            if (isSystemPackage(p, systemSet)) {
                if (tryBinderDeleteL3(p, logSteps)) return true;
                if (tryUninstallUser0L2(p, logSteps)) return true;
                return trySuspendL4(p, logSteps);
            }
            // 安全护栏：非系统应用绝不走卸载，退回 L1 → L4
        }

        // 快捷方式退台重归档：原归档就是 L2 卸载，直接从 L2 开始，失败自动升 L3 → L4
        if (ArchiveShortcut.MODE_UNINSTALL.equals(preferredMode)) {
            if (isSystemPackage(p, systemSet)) {
                if (tryUninstallUser0L2(p, logSteps)) return true;
                if (tryBinderDeleteL3(p, logSteps)) return true;
                return trySuspendL4(p, logSteps);
            }
            // 安全护栏：非系统应用绝不走卸载，退回 L1 → L4
        }

        // L1: pm disable-user --user 0 <pkg>（保留 APK 与用户数据）
        String c1 = "pm disable-user --user 0 " + p;
        ShellDiag d1 = shDiag(c1, 30000, false);
        String r1 = d1.combined.toLowerCase(java.util.Locale.ROOT);
        boolean ok1 = (d1.exitCode <= 0) && !hasPmError(r1)
                && (r1.contains("disabled") || r1.contains("success"));
        if (!ok1 && !hasPmError(r1)) {
            ok1 = isPkgDisabledForUser0(p);
        }
        if (logSteps) logArchiveCmd("freeze", p, "disable-user", c1, d1, ok1);
        if (ok1) {
            recordArchiveTier(p, ArchiveShortcut.MODE_DISABLE);
            if (logSteps) logArchiveResult("freeze", p, true, "disable-user");
            return true;
        }

        // L2 & L3 仅允许对系统应用执行：第三方用户应用一旦卸载会永久丢失 APK 与数据，无法 install-existing 恢复。
        boolean isSys = isSystemPackage(p, systemSet);
        if (isSys) {
            if (tryUninstallUser0L2(p, logSteps)) return true;
            if (tryBinderDeleteL3(p, logSteps)) return true;
        } else {
            Log.i(TAG, "归档跳过卸载阶段（非系统应用，直接升级至暂停归档）: " + p);
        }

        // L4: 全系统通用兜底（停止进程 + 暂停应用）
        return trySuspendL4(p, logSteps);
    }

    private boolean tryUninstallUser0L2(String p, boolean logSteps) throws Exception {
        String c2 = "pm uninstall --user 0 " + p;
        ShellDiag d2 = shDiag(c2, 30000, false);
        String r2 = d2.combined.toLowerCase(java.util.Locale.ROOT);
        boolean cmdOk = (d2.exitCode <= 0) && !hasPmError(r2)
                && (r2.contains("success") || r2.contains("not installed for"));
        boolean ok2 = false;
        if (cmdOk) {
            ok2 = !isPkgInstalledForUser0(p);
            if (!ok2) {
                // 更新过的系统应用（FLAG_UPDATED_SYSTEM_APP）首次卸载可能只移除 /data 更新包，再执行一次卸载出厂系统包
                ShellDiag d2b = shDiag(c2, 30000, false);
                String r2b = d2b.combined.toLowerCase(java.util.Locale.ROOT);
                boolean cmdOk2 = (d2b.exitCode <= 0) && !hasPmError(r2b)
                        && (r2b.contains("success") || r2b.contains("not installed for"));
                ok2 = cmdOk2 && !isPkgInstalledForUser0(p);
                if (logSteps) logArchiveCmd("freeze", p, "uninstall-user0-pass2", c2, d2b, ok2);
            }
        }
        if (logSteps) logArchiveCmd("freeze", p, "uninstall-user0", c2, d2, ok2);
        if (ok2) {
            recordArchiveTier(p, ArchiveShortcut.MODE_UNINSTALL);
            if (logSteps) logArchiveResult("freeze", p, true, "uninstall-user0");
            return true;
        }
        return false;
    }

    private boolean tryBinderDeleteL3(String p, boolean logSteps) throws Exception {
        String apkPath = resolveSelfApkPath();
        if (apkPath == null) {
            Log.w(TAG, "L3 Binder 卸载跳过：未找到本应用 APK 路径 pkg=" + p);
            return false;
        }
        String c3 = "CLASSPATH='" + apkPath + "' app_process / "
                + BinderUninstaller.class.getName() + " " + p + " 4 0";
        ShellDiag d3 = shDiag(c3, 30000, false);
        boolean tokenOk = d3.combined.contains("BINDER_DELETE_OK");
        boolean ok3 = false;
        if (tokenOk) {
            ok3 = !isPkgInstalledForUser0(p);
            if (!ok3) {
                // 更新过的系统应用（FLAG_UPDATED_SYSTEM_APP）首次调用仅卸掉 /data 更新，需二次调用卸掉用户 0 的出厂包
                ShellDiag d3b = shDiag(c3, 30000, false);
                boolean tokenOk2 = d3b.combined.contains("BINDER_DELETE_OK");
                ok3 = tokenOk2 && !isPkgInstalledForUser0(p);
                if (logSteps) logArchiveCmd("freeze", p, "binder-delete-pass2", c3, d3b, ok3);
            }
        }
        if (logSteps) logArchiveCmd("freeze", p, "binder-delete", c3, d3, ok3);
        if (ok3) {
            recordArchiveTier(p, ArchiveShortcut.MODE_BINDER);
            if (logSteps) logArchiveResult("freeze", p, true, "binder-delete");
            return true;
        }
        return false;
    }

    private boolean trySuspendL4(String p, boolean logSteps) throws Exception {
        String c4 = "am force-stop " + p + " ; cmd package suspend --user 0 " + p;
        ShellDiag d4 = shDiag(c4, 30000, false);
        String r4 = d4.combined.toLowerCase(java.util.Locale.ROOT);
        boolean ok4 = (d4.exitCode <= 0) && !hasPmError(r4)
                && r4.contains("new suspended state: true");
        if (!ok4 && !hasPmError(r4)) {
            ok4 = isPkgSuspendedForUser0(p);
        }
        if (ok4) {
            recordArchiveTier(p, ArchiveShortcut.MODE_SUSPEND);
        }
        if (logSteps) {
            logArchiveCmd("freeze", p, "suspend-user0", c4, d4, ok4);
            logArchiveResult("freeze", p, ok4, ok4 ? "suspend-user0" : "failed");
        }
        return ok4;
    }

    private boolean doOne(String p, String action, Set<String> active, Set<String> disabled,
                          Set<String> suspended, Set<String> systemSet) {
        try {
            if ("freeze".equals(action)) {
                return freezeOne(p, systemSet, null, true);
            }
            if ("unfreeze".equals(action)) {
                // 用户显式点「还原」：无论是否处于临时唤醒窗口，都清掉临时唤醒记录与倒计时
                ArchiveShortcut.clearTempAwake(appCtx, p);
                // 注意：对「已卸载当前用户」的应用，pm enable 会返回
                // "new state: enabled" 却并不真正恢复 —— 必须按状态选命令；
                // 若批前快照偶发失败为 null，逐包走权威探针，绝不误判成 already-active；
                // 同时兼容复合状态（如既禁用又暂停），逐项还原。
                boolean wasDisabled = disabled != null ? disabled.contains(p) : isPkgDisabledForUser0(p);
                boolean wasUninstalled = active != null ? !active.contains(p) : !isPkgInstalledForUser0(p);
                boolean wasSuspended = suspended != null ? suspended.contains(p) : isPkgSuspendedForUser0(p);
                if (!wasDisabled && !wasUninstalled && !wasSuspended) {
                    // 兜底复核单包权威状态，防止批前缓存滞后或本机 PM 未暴露 FLAG_SUSPENDED
                    wasUninstalled = !isPkgInstalledForUser0(p);
                    if (!wasUninstalled) {
                        wasDisabled = isPkgDisabledForUser0(p);
                        wasSuspended = isPkgSuspendedForUser0(p);
                    }
                }
                if (!wasDisabled && !wasUninstalled && !wasSuspended) {
                    clearArchiveTier(p);
                    logArchiveResult("unfreeze", p, true, "already-active");
                    return true;
                }
                boolean allOk = true;
                StringBuilder path = new StringBuilder();
                if (wasUninstalled) {
                    String cmd = "cmd package install-existing " + p;
                    ShellDiag d = shDiag(cmd, 30000, false);
                    String r = d.combined.toLowerCase(java.util.Locale.ROOT);
                    boolean ok = (d.exitCode <= 0) && !hasPmError(r)
                            && (r.contains("installed for user") || r.contains("success"));
                    if (!ok && android.os.Build.VERSION.SDK_INT < 26) {
                        // Android 7.x 回退 pm install-existing
                        String cmdFb = "pm install-existing " + p;
                        ShellDiag dFb = shDiag(cmdFb, 30000, false);
                        String rFb = dFb.combined.toLowerCase(java.util.Locale.ROOT);
                        ok = (dFb.exitCode <= 0) && !hasPmError(rFb)
                                && (rFb.contains("installed for user") || rFb.contains("success"));
                        cmd = cmdFb;
                        d = dFb;
                    }
                    logArchiveCmd("unfreeze", p, "install-existing", cmd, d, ok);
                    allOk = allOk && ok;
                    path.append(ok ? "install-existing" : "install-existing-failed");
                    // install-existing 成功后复查是否仍残留禁用/暂停态
                    if (ok) {
                        if (!wasDisabled && isPkgDisabledForUser0(p)) wasDisabled = true;
                        if (!wasSuspended && isPkgSuspendedForUser0(p)) wasSuspended = true;
                    }
                }
                if (wasDisabled) {
                    String cmd = "pm enable " + p;
                    ShellDiag d = shDiag(cmd, 30000, false);
                    String r = d.combined.toLowerCase(java.util.Locale.ROOT);
                    boolean ok = (d.exitCode <= 0) && !hasPmError(r)
                            && (r.contains("enabled") || r.contains("success"));
                    logArchiveCmd("unfreeze", p, "enable", cmd, d, ok);
                    allOk = allOk && ok;
                    if (path.length() > 0) path.append('+');
                    path.append(ok ? "pm-enable" : "pm-enable-failed");
                }
                if (wasSuspended) {
                    String cmd = "cmd package unsuspend --user 0 " + p;
                    ShellDiag d = shDiag(cmd, 30000, false);
                    String r = d.combined.toLowerCase(java.util.Locale.ROOT);
                    boolean ok = (d.exitCode <= 0) && !hasPmError(r)
                            && r.contains("new suspended state: false");
                    if (!ok && !hasPmError(r)) ok = !isPkgSuspendedForUser0(p);
                    logArchiveCmd("unfreeze", p, "unsuspend-user0", cmd, d, ok);
                    allOk = allOk && ok;
                    if (path.length() > 0) path.append('+');
                    path.append(ok ? "unsuspend-user0" : "unsuspend-user0-failed");
                }
                if (allOk) clearArchiveTier(p);
                logArchiveResult("unfreeze", p, allOk, path.toString());
                return allOk;
            }
            if ("restrict".equals(action)) {
                // 🔴 绝不允许限制自己：本 App 的进程一旦被冻，
                //    用户就没有任何入口能回来解除限制了。
                if (appCtx != null && p.equals(appCtx.getPackageName())) {
                    Log.w(TAG, "拒绝限制本应用: " + p);
                    return false;
                }
                // 🔴 一次连接把五件事都做完（逐条连接每次多 ~300ms 往返）：
                //
                //  1) 踢出电池优化白名单 —— 不做这一步，后面全是空转：
                //     白名单应用的 standby 分组恒为 EXEMPTED(5)，此时
                //     set-standby-bucket / set-inactive 一律**静默失败**（命令无报错、
                //     状态纹丝不动）。实测 org.jellyfin.mobile：留在白名单里怎么设都不动，
                //     移出后 5→45 立刻生效。
                //
                //  2) set-standby-bucket restricted —— 系统最严档（bucket 45）：
                //     后台网络、JobScheduler、闹钟全部受限，进程也会被 cgroup freezer
                //     冻结。5.0.8 起直接跳这一档，不再先写 RARE(40)。
                //     🔴 旧写法 `am set-inactive true` 实际就是把分组写成 40，
                //        会和 45 互相覆盖，所以补做逻辑也一并改掉了。
                //
                //  3) RUN_ANY_IN_BACKGROUND=ignore —— 这一条是**兜底**：
                //     系统给 45 档自动配的就是它（实测 bucket=45 的应用这条全是 ignore），
                //     而 ROM 会拒绝把刚用过的应用降进 45 档（ACTIVE=10 / WORKING_SET=20 /
                //     FREQUENT=30 推不动，60 个第三方里卡了 16 个）。这种时候
                //     bucket 写不进去，但这条 op 写得进去且不被回滚 —— 后台起服务、
                //     拉闹钟的执法点就是它，所以该拦的还能拦住。
                //
                //  4) RUN_IN_BACKGROUND=ignore —— 这条在 HyperOS 上实测无效，只作索引：
                //     appops query-op 靠它列出整个限制名单。注意它和上面那条是**两个不同的 op**。
                //
                //  5) START_FOREGROUND=ignore —— 禁止它启动前台服务，堵掉
                //     「我是前台服务」这条躲过后台清理的路。
                //
                //  6) WAKE_LOCK=ignore —— 禁止持有唤醒锁，待机时不会把 CPU 拽醒。
                //
                // 3/4/5/6 是持久 AppOps 设置（存系统库，重启也在），不用每次补做；
                // 2 会被「用户打开应用」清掉，由 reassertRestrictions 周期补。
                //
                // 回读两项只为**判定与留痕**，不要求全部命中：
                //   BUCKET —— 分组是否落到 45
                //   INDEX  —— 索引标记是否写进去（appops query-op 靠它列名单）
                // 不同 ROM 对个别命令的支持程度不一样（比如有的拦 doze 白名单、
                // 有的拦 standby 分组），**任何一条成功就算限制成功** ——
                // 已经成功的那条会一直生效，没成功的下次刷新会重来一遍。
                // 🔴 限制命令统一走 shWrite（ADB 下直走 shell,v2,raw，不走交互式 PTY），
                //    彻底避免 mksh 80 列行编辑回显把字面 "ignore" 混进输出导致假成功或帧丢失超时。
                //    并逐项回读 BUCKET + 四条 AppOp（RBG/RANY/SFG/WL），绝不做模糊 contains("ignore")。
                String out = shWrite("cmd deviceidle whitelist -" + p + " 2>&1"
                        + "; am set-standby-bucket " + p + " restricted 2>&1"
                        + "; cmd appops set " + p + " RUN_ANY_IN_BACKGROUND ignore 2>&1"
                        + "; cmd appops set " + p + " RUN_IN_BACKGROUND ignore 2>&1"
                        + "; cmd appops set " + p + " START_FOREGROUND ignore 2>&1"
                        + "; cmd appops set " + p + " WAKE_LOCK ignore 2>&1"
                        + "; echo \"BUCKET=$(am get-standby-bucket " + p + " 2>/dev/null | head -1)\""
                        + "; echo \"RBG=$(cmd appops get --user 0 " + p + " RUN_IN_BACKGROUND 2>/dev/null | tr '\\n' '~')\""
                        + "; echo \"RANY=$(cmd appops get --user 0 " + p + " RUN_ANY_IN_BACKGROUND 2>/dev/null | tr '\\n' '~')\""
                        + "; echo \"SFG=$(cmd appops get --user 0 " + p + " START_FOREGROUND 2>/dev/null | tr '\\n' '~')\""
                        + "; echo \"WL=$(cmd appops get --user 0 " + p + " WAKE_LOCK 2>/dev/null | tr '\\n' '~')\"", 30000);
                if (out == null) return false;
                boolean removed = out.contains("Removed:");
                String bucketVal = extractKvLine(out, "BUCKET=");
                String rbgVal = extractKvLine(out, "RBG=");
                String ranyVal = extractKvLine(out, "RANY=");
                String sfgVal = extractKvLine(out, "SFG=");
                String wlVal = extractKvLine(out, "WL=");
                boolean bucketOk = isRestrictedBucket(bucketVal);
                boolean rbgOk = isAppOpMode(rbgVal, "ignore");
                boolean ranyOk = isAppOpMode(ranyVal, "ignore");
                boolean sfgOk = isAppOpMode(sfgVal, "ignore");
                boolean wlOk = isAppOpMode(wlVal, "ignore");

                // 自动升级兜底：若默认包维度写入后 RBG 与 RANY 均未落地（或 5 项均未生效），
                // 自动补写一次 --user 0 与 --uid（含数字 UID，兼容 Android 10–17 与多用户/分身 ROM），
                // 并回读全部 5 项核验（含 --uid 维度回读），绝不写死任何品牌。
                String escOut = "";
                if (!rbgOk && !ranyOk) {
                    int pkgUid = resolvePkgUid(p);
                    StringBuilder esc = new StringBuilder();
                    if (android.os.Build.VERSION.SDK_INT >= 28) {
                        esc.append("am set-standby-bucket --user 0 ").append(p).append(" restricted 2>&1; ");
                    }
                    esc.append("cmd appops set --user 0 ").append(p).append(" RUN_ANY_IN_BACKGROUND ignore 2>&1")
                       .append("; cmd appops set --user 0 ").append(p).append(" RUN_IN_BACKGROUND ignore 2>&1")
                       .append("; cmd appops set --user 0 ").append(p).append(" START_FOREGROUND ignore 2>&1")
                       .append("; cmd appops set --user 0 ").append(p).append(" WAKE_LOCK ignore 2>&1");
                    if (android.os.Build.VERSION.SDK_INT >= 29) {
                        String uidTarget = pkgUid > 0 ? String.valueOf(pkgUid) : p;
                        esc.append("; cmd appops set --uid ").append(p).append(" RUN_ANY_IN_BACKGROUND ignore 2>&1")
                           .append("; cmd appops set --uid ").append(p).append(" RUN_IN_BACKGROUND ignore 2>&1")
                           .append("; cmd appops set --uid ").append(p).append(" START_FOREGROUND ignore 2>&1")
                           .append("; cmd appops set --uid ").append(p).append(" WAKE_LOCK ignore 2>&1");
                        if (pkgUid > 0) {
                            esc.append("; cmd appops set --uid ").append(uidTarget).append(" RUN_ANY_IN_BACKGROUND ignore 2>&1")
                               .append("; cmd appops set --uid ").append(uidTarget).append(" START_FOREGROUND ignore 2>&1")
                               .append("; cmd appops set --uid ").append(uidTarget).append(" WAKE_LOCK ignore 2>&1");
                        }
                    }
                    esc.append("; echo \"BUCKET=$(am get-standby-bucket ").append(p).append(" 2>/dev/null | head -1)\"")
                       .append("; echo \"RBG=$(cmd appops get --user 0 ").append(p).append(" RUN_IN_BACKGROUND 2>/dev/null | tr '\\n' '~')\"")
                       .append("; echo \"RANY=$(cmd appops get --user 0 ").append(p).append(" RUN_ANY_IN_BACKGROUND 2>/dev/null | tr '\\n' '~')\"")
                       .append("; echo \"SFG=$(cmd appops get --user 0 ").append(p).append(" START_FOREGROUND 2>/dev/null | tr '\\n' '~')\"")
                       .append("; echo \"WL=$(cmd appops get --user 0 ").append(p).append(" WAKE_LOCK 2>/dev/null | tr '\\n' '~')\"");
                    if (android.os.Build.VERSION.SDK_INT >= 29) {
                        esc.append("; echo \"RANYU=$(cmd appops get --uid ").append(p)
                           .append(" RUN_ANY_IN_BACKGROUND 2>/dev/null | tr '\\n' '~')\"");
                    }
                    String out2 = shWrite(esc.toString(), 25000);
                    if (out2 != null) {
                        escOut = out2;
                        String b2 = extractKvLine(out2, "BUCKET=");
                        if (!b2.isEmpty()) bucketVal = b2;
                        rbgVal = extractKvLine(out2, "RBG=");
                        ranyVal = extractKvLine(out2, "RANY=");
                        String ranyuVal = extractKvLine(out2, "RANYU=");
                        if (!ranyuVal.isEmpty()) {
                            ranyVal = ranyVal.isEmpty() ? ranyuVal : (ranyVal + "~" + ranyuVal);
                        }
                        sfgVal = extractKvLine(out2, "SFG=");
                        wlVal = extractKvLine(out2, "WL=");
                        bucketOk = isRestrictedBucket(bucketVal);
                        rbgOk = isAppOpMode(rbgVal, "ignore");
                        ranyOk = isAppOpMode(ranyVal, "ignore");
                        sfgOk = isAppOpMode(sfgVal, "ignore");
                        wlOk = isAppOpMode(wlVal, "ignore");
                    }
                }
                // 🔴 严禁把「仅移出电池白名单（removed）」算作限制成功：
                //    若 5 项限制均未生效，紧接着 listJson -> getRestricted() 核验必判失效并清除记录，
                //    表现为「提示限制成功，刷新后依然不在已限制列表」。
                boolean ok = rbgOk || ranyOk || sfgOk || wlOk || bucketOk;
                if (removed) rememberWhitelistRemoved(p);
                String diagLine = "限制结果 pkg=" + p + " ok=" + ok + " chan=" + currentChannelName()
                        + " bucket=" + bucketVal
                        + " rbg=" + rbgOk + " rany=" + ranyOk + " sfg=" + sfgOk + " wl=" + wlOk
                        + " rmWl=" + removed + " rawRbg=" + logClip(rbgVal, 40)
                        + " rawRany=" + logClip(ranyVal, 40)
                        + " rawSfg=" + logClip(sfgVal, 32)
                        + " rawWl=" + logClip(wlVal, 32)
                        + (ok ? "" : " rawErr=" + logClip(escOut.isEmpty() ? out : escOut, 160));
                opDiag(diagLine);
                if (ok) Log.i(TAG, diagLine); else Log.w(TAG, diagLine);
                if (ok) {
                    rememberTrackedRestricted(p);
                    markRestricted(p, true);
                }
                return ok;
            }
            if ("unrestrict".equals(action)) {
                // 解限必须把限制时设的全撤回（含 Android 10+ 可能触发的 --user 0 / --uid 兜底），
                // 否则会出现「界面已解除，但应用还是启动不了前台服务 / 还是拿不到唤醒锁」的怪状态。
                // START_FOREGROUND 和 WAKE_LOCK 用 default（恢复系统默认）而不是 allow，
                // 避免把本来就被系统限制的应用改成完全放行。
                int pkgUid = resolvePkgUid(p);
                StringBuilder reset = new StringBuilder();
                reset.append("am set-standby-bucket ").append(p).append(" active 2>&1");
                if (android.os.Build.VERSION.SDK_INT >= 28) {
                    reset.append("; am set-standby-bucket --user 0 ").append(p).append(" active 2>&1");
                }
                reset.append("; cmd appops set --user 0 ").append(p).append(" RUN_ANY_IN_BACKGROUND allow 2>&1")
                     .append("; cmd appops set --user 0 ").append(p).append(" START_FOREGROUND default 2>&1")
                     .append("; cmd appops set --user 0 ").append(p).append(" WAKE_LOCK default 2>&1")
                     .append("; cmd appops set --user 0 ").append(p).append(" RUN_IN_BACKGROUND allow 2>&1");
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    reset.append("; cmd appops set --uid ").append(p).append(" RUN_ANY_IN_BACKGROUND default 2>&1")
                         .append("; cmd appops set --uid ").append(p).append(" RUN_IN_BACKGROUND default 2>&1")
                         .append("; cmd appops set --uid ").append(p).append(" START_FOREGROUND default 2>&1")
                         .append("; cmd appops set --uid ").append(p).append(" WAKE_LOCK default 2>&1");
                    if (pkgUid > 0) {
                        reset.append("; cmd appops set --uid ").append(pkgUid).append(" RUN_ANY_IN_BACKGROUND default 2>&1")
                             .append("; cmd appops set --uid ").append(pkgUid).append(" START_FOREGROUND default 2>&1")
                             .append("; cmd appops set --uid ").append(pkgUid).append(" WAKE_LOCK default 2>&1");
                    }
                }
                reset.append("; echo \"BUCKET=$(am get-standby-bucket ").append(p).append(" 2>/dev/null | head -1)\"")
                     .append("; echo \"RBG=$(cmd appops get --user 0 ").append(p).append(" RUN_IN_BACKGROUND 2>/dev/null | tr '\\n' '~')\"")
                     .append("; echo \"RANY=$(cmd appops get --user 0 ").append(p).append(" RUN_ANY_IN_BACKGROUND 2>/dev/null | tr '\\n' '~')\"")
                     .append("; echo \"SFG=$(cmd appops get --user 0 ").append(p).append(" START_FOREGROUND 2>/dev/null | tr '\\n' '~')\"")
                     .append("; echo \"WL=$(cmd appops get --user 0 ").append(p).append(" WAKE_LOCK 2>/dev/null | tr '\\n' '~')\"");
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    reset.append("; echo \"RANYU=$(cmd appops get --uid ").append(p)
                         .append(" RUN_ANY_IN_BACKGROUND 2>/dev/null | tr '\\n' '~')\"");
                }
                String out = shWrite(reset.toString(), 30000);
                // 白名单只在「当初是我们踢出去的」时候才加回去 —— 否则会把
                // 用户从没设过「无限制」的应用也塞进白名单，变成反向的过度放行。
                // 放最后做：加白名单会立刻把分组写成 EXEMPTED(5)，盖掉前面的 active。
                if (isWhitelistRemoved(p)) {
                    shWrite("cmd deviceidle whitelist +" + p, 15000);
                    forgetWhitelistRemoved(p);
                }
                if (out == null) return false;
                String bucketVal = extractKvLine(out, "BUCKET=");
                String rbgVal = extractKvLine(out, "RBG=");
                String ranyVal = extractKvLine(out, "RANY=");
                String ranyuVal = extractKvLine(out, "RANYU=");
                if (!ranyuVal.isEmpty()) {
                    ranyVal = ranyVal.isEmpty() ? ranyuVal : (ranyVal + "~" + ranyuVal);
                }
                String sfgVal = extractKvLine(out, "SFG=");
                String wlVal = extractKvLine(out, "WL=");
                boolean stillIgnored = isAppOpMode(rbgVal, "ignore")
                        || isAppOpMode(ranyVal, "ignore")
                        || isAppOpMode(sfgVal, "ignore")
                        || isAppOpMode(wlVal, "ignore")
                        || isRestrictedBucket(bucketVal);
                boolean ok = !stillIgnored;
                String diagLine = "解限结果 pkg=" + p + " ok=" + ok + " chan=" + currentChannelName()
                        + " bucket=" + bucketVal
                        + " rawRbg=" + logClip(rbgVal, 32) + " rawRany=" + logClip(ranyVal, 32);
                opDiag(diagLine);
                if (ok) Log.i(TAG, diagLine); else Log.w(TAG, diagLine);
                if (ok) {
                    forgetTrackedRestricted(p);
                    markRestricted(p, false);
                }
                return ok;
            }
        } catch (Exception e) {
            Log.w(TAG, "操作失败 " + p + ": " + e);
        }
        return false;
    }

    /**
     * 某个应用的进程明细：PID / 子进程名 / 累计 CPU 时间 / 内存 / 优先级。
     *
     * 两条命令就够，不用 dumpsys activity processes（那玩意几 MB，解析也慢）：
     *   ps -A -o PID,NAME,TIME,RSS      一次拿到全部进程（约 0.5 秒）
     *   echo $p $(cat /proc/$p/oom_score_adj)   一条 shell 批量读优先级（几十毫秒）
     *
     * oom_score_adj < 900 视为「还活着」，900+ 是缓存（随时可回收）——
     * 前端用它决定要不要点亮呼吸绿点。
     */
    public String procsJson(String pkg) {
        JSONObject o = new JSONObject();
        try {
            JSONArray arr = new JSONArray();
            java.util.List<Integer> pids = new ArrayList<Integer>();
            java.util.List<String[]> rows = new ArrayList<String[]>();

            for (String line : sh("ps -A -o PID,USER,NAME,TIME,RSS 2>/dev/null").split("\n")) {
                String s = line.trim();
                if (s.isEmpty() || s.startsWith("PID")) continue;
                String[] f = s.split("\\s+");
                if (f.length < 5) continue;
                String name = f[2];
                if (!name.equals(pkg) && !name.startsWith(pkg + ":")) continue;
                int pid;
                try { pid = Integer.parseInt(f[0]); } catch (Throwable e) { continue; }
                pids.add(Integer.valueOf(pid));
                // user 列形如 u0_a279 / u999_a279：数字段就是空间号（0 = 机主，999 = 分身）
                rows.add(new String[]{String.valueOf(pid), name, f[3], f[4], f[1]});
            }
            if (rows.isEmpty()) {
                o.put("ok", true);
                o.put("procs", arr);
                return o.toString();
            }

            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < pids.size(); i++) {
                int pid = pids.get(i).intValue();
                sb.append("echo ").append(pid).append(" $(cat /proc/")
                  .append(pid).append("/oom_score_adj 2>/dev/null);");
            }
            Map<Integer, Integer> oomMap = new HashMap<Integer, Integer>();
            for (String line : sh(sb.toString()).split("\n")) {
                String s = line.trim();
                int sp = s.indexOf(' ');
                if (sp <= 0) continue;
                try {
                    oomMap.put(Integer.valueOf(s.substring(0, sp).trim()),
                            Integer.valueOf(s.substring(sp + 1).trim()));
                } catch (Throwable ignored) { }
            }

            for (String[] r : rows) {
                int pid = Integer.parseInt(r[0]);
                JSONObject p = new JSONObject();
                p.put("pid", pid);
                // 主进程名字就是包名，子进程只取冒号后面那段（pushservice / channel）
                p.put("name", r[1].equals(pkg) ? "" : r[1].substring(pkg.length() + 1));
                p.put("cpu", r[2]);
                long kb = 0;
                try { kb = Long.parseLong(r[3]); } catch (Throwable ignored) { }
                p.put("mem", kb * 1024L);
                // 非 0 号空间的进程 = 应用双开 / 手机分身，前端标「·多开」
                try {
                    java.util.regex.Matcher um = java.util.regex.Pattern
                            .compile("^u(\\d+)_").matcher(r[4]);
                    if (um.find() && !"0".equals(um.group(1))) p.put("multi", true);
                } catch (Throwable ignored) { }
                Integer oom = oomMap.get(Integer.valueOf(pid));
                if (oom != null) {
                    p.put("oom", oom.intValue());
                    p.put("active", oom.intValue() < 900);
                } else {
                    p.put("active", false);
                }
                arr.put(p);
            }
            o.put("ok", true);
            o.put("procs", arr);
        } catch (Throwable e) {
            try {
                o.put("ok", false);
                o.put("msg", String.valueOf(e));
            } catch (Throwable ignored) { }
        }
        return o.toString();
    }

    /**
     * 对「已限制 且 当前有进程在跑」的包重新写一遍最严档分组。
     *
     * 🔴 为什么必须补：standby 分组会被「用户打开应用」重置成 ACTIVE(10) ——
     *    用户打开过一次，限制就失效了。不补的话界面还显示「已限制」，
     *    实际早就不生效。
     *
     * 🔴 5.0.8 起补的是 `set-standby-bucket restricted`（45），不再是
     *    `am set-inactive true`：后者写的是 RARE(40)，会把 45 降级回 40，
     *    等于每 3 分钟替用户降一次档。两者必须统一，否则自相矛盾。
     *
     * 只处理有进程的包：没进程的包执行是纯浪费 —— 实测 95 个
     * 全做要 5.2 秒，而当前有进程的通常只有 40 个左右，做 40 个约 2.2 秒。
     * 全部拼成一条 shell 批量执行，比逐条快 3 倍（实测 10 个：895ms vs 3251ms）。
     *
     * 🔴 5.0.9 起改为「名单内所有 bucket ≠ 45 的包」都补，不再只补有进程的：
     *    空闲包重启后会被系统降档到 RARE(40)，而界面仍显示「已限制」，
     *    显示与生效脱节（2026-12-01 实测 4 个包 bucket=40、appops 仍 ignore）。
     *    代价：先批量查一遍 bucket。串行 112 个要 6.6 秒，改用
     *    `xargs -P 4` 并行后 1.9 秒，整体从 ~2.2 秒升到 ~4 秒。
     *
     * 🔴 调用时机跟着**全量刷新**走，不在这里定义间隔 ——
     *    以后调整 full 频率时这里自动同步，不会出现两处周期不一致。
     */
    void reassertRestrictions() {
        // Android 9（API 28）起才引入 App Standby Bucket，Android 7/8 靠持久 appops 生效无需补写 bucket
        if (android.os.Build.VERSION.SDK_INT < 28) return;
        try {
            Set<String> restr = lastRestricted;
            if (restr == null || restr.isEmpty()) {
                // 前台拉列表时可能还没跑过 full，名单是空的 —— 现查一次（约 0.5 秒）
                restr = getRestricted();
                lastRestricted = restr;
            }
            if (restr == null || restr.isEmpty()) return;

            // 批量查一遍当前 bucket，只挑出「还不是 45」的包。
            // 串行 112 个实测 6.6 秒；xargs -P4 降到 1.9 秒（-P8 约 1.0 秒），
            // 老版 toybox 若不支持 -P 则回退串行。
            int ep = restrictEpoch;
            StringBuilder q = new StringBuilder("printf '%s\\n'");
            for (String p : restr) q.append(' ').append(p);
            q.append(" | xargs -P 4 -n 1 sh -c 'b=$(am get-standby-bucket $0 2>/dev/null | head -1); [ \"$b\" != \"45\" ] && [ \"$b\" != \"RESTRICTED\" ] && echo $0' 2>&1");
            // 走重查询专用连接：这条 6~15 秒，不能占普通连接、也不能占 PTY
            String out = shSlow(q.toString(), 30000);
            if (out.contains("xargs:") || out.contains("unknown option")) {
                StringBuilder q2 = new StringBuilder("for p in");
                for (String p : restr) q2.append(' ').append(p);
                q2.append("; do b=$(am get-standby-bucket $p 2>/dev/null | head -1); [ \"$b\" != \"45\" ] && [ \"$b\" != \"RESTRICTED\" ] && echo $p; done");
                out = shSlow(q2.toString(), 30000);
            }
            Set<String> need = new HashSet<String>();
            for (String line : out.split("\n")) {
                String n = line.trim();
                // 只接受包名形态，过滤掉命令报错等杂文本
                if (!n.isEmpty() && n.indexOf('.') > 0 && n.indexOf(' ') < 0) need.add(n);
            }
            // 查询期间用户可能刚点了解限：名单已变就放弃本次，等下一轮 full
            if (ep != restrictEpoch) return;
            if (need.isEmpty()) return;

            StringBuilder sb = new StringBuilder();
            for (String p : need) sb.append("am set-standby-bucket ").append(p).append(" restricted;");
            long t0 = System.currentTimeMillis();
            shWrite(sb.toString(), 30000);
            Log.i(TAG, "补做限制: " + need.size() + " 个, 耗时 " + (System.currentTimeMillis() - t0) + "ms");
        } catch (Throwable e) {
            Log.w(TAG, "补做限制失败: " + e);
        }
    }

    /**
     * 限制 / 解限之后立刻更新内存里的名单缓存。
     *
     * 🔴 不更新会出事：`reassertRestrictions` 读的是 `lastRestricted`，
     *    而它只在 full 刷新时才重新查询。解限之后前端马上 `load(true)`，
     *    紧接着的 `listJson` 会拿着**还没更新的旧名单**再补做一次，
     *    把刚解除的限制原样打回去 —— 实测「解限成功、4 秒内又被限制」。
     *
     * 用「复制 + 换引用」而不是原地增删：这个集合会被别的线程读到，
     * 原地改可能导致并发读写异常，换引用至少是原子的。
     */
    private void markRestricted(String p, boolean restricted) {
        try {
            Set<String> s = new HashSet<String>(lastRestricted);
            if (restricted) s.add(p); else s.remove(p);
            lastRestricted = s;
            restrictEpoch++;
        } catch (Throwable ignored) { }
    }

    /**
     * 5.0.8 一次性迁移：把已有「限制」统一升到最严档。
     *
     * 以前的限制是分三次叠上来的，每种都留了自己的布尔标记：
     *   restrictMigrated       —— appops 标记 → am set-inactive（实际写 RARE=40）
     *   deepRestrictMigrated   —— 补 START_FOREGROUND / WAKE_LOCK
     *
     * 🔴 5.0.8 起旧的那两次迁移**全部作废，也不再读它们的布尔值**：
     *    哪怕那两项还是 false（老用户从没跑过、或者半路失败），也不补做 ——
     *    这一轮的新方案把它们要的效果全覆盖了：
     *    踢白名单 + 最严档 45 + 三个 appops 一次打齐。
     *    反过来重跑旧方案只会写回 40，把 45 降回去、自己拆自己的台。
     *
     * 三个 appops 里 RUN_ANY_IN_BACKGROUND 是**兜底**：ROM 拒绝把刚用过的应用
     * 降进 45 档时，bucket 写不进去，但这条写得进去 —— 45 档的后台拦截本来就是靠它。
     *
     * 只跑一次（strictBucketMigrated）。全部命令拼成一条 shell：几十个包约 5~10 秒。
     */
    void migrateStrictBucketOnce() {
        if (appCtx == null) return;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    Thread.sleep(2500);
                    android.content.SharedPreferences sp = appCtx.getSharedPreferences(
                            "app", android.content.Context.MODE_PRIVATE);
                    if (sp.getBoolean("strictBucketMigrated", false)) return;
                    // 🔴 一直等到通道就绪再迁移 —— 首次安装时 Shizuku 的 binder
                    //    可能十几秒才到，等几秒就放弃会让用户「装了没生效」。
                    //    间隔逐步拉长（2s → 5s → 30s），避免长时间空转。
                    int waited = 0;
                    while (!"ok".equals(state())) {
                        if (waited >= 1800) return;         // 半小时还没通道 = 根本没配
                        int step = waited < 10 ? 2 : (waited < 60 ? 5 : 30);
                        try { Thread.sleep(step * 1000L); } catch (InterruptedException ignored) { }
                        waited += step;
                    }

                    Set<String> olds = getRestricted();
                    if (olds.isEmpty()) {
                        sp.edit().putBoolean("strictBucketMigrated", true).apply();
                        return;
                    }
                    StringBuilder sb = new StringBuilder();
                    boolean hasBucket = android.os.Build.VERSION.SDK_INT >= 28;
                    for (String p : olds) {
                        sb.append("cmd deviceidle whitelist -").append(p).append(";");
                        if (hasBucket) {
                            sb.append("am set-standby-bucket ").append(p).append(" restricted;");
                            sb.append("cmd appops set ").append(p).append(" RUN_ANY_IN_BACKGROUND ignore;");
                            sb.append("cmd appops set ").append(p).append(" START_FOREGROUND ignore;");
                        }
                        sb.append("cmd appops set ").append(p).append(" WAKE_LOCK ignore;");
                    }
                    String out = sh(sb.toString());
                    boolean allOk = out == null || !out.toLowerCase().contains("error");
                    // 记下这次被踢出白名单的包：解除限制时要按名单加回去，
                    // 否则用户原来设的「无限制」就永久丢了。
                    if (out != null) rememberWhitelistRemovedFromOutput(out);
                    Log.i(TAG, "最严档迁移: " + olds.size() + " 个, allOk=" + allOk);
                    if (allOk) sp.edit().putBoolean("strictBucketMigrated", true).apply();
                } catch (Throwable ignored) { }
            }
        }).start();
    }

    // ---------- 电池优化白名单的增删记录 ----------
    //
    // 限制时要把应用从白名单踢出去（不踢，分组写不进 45）；
    // 用户点「解除限制」时要能原样加回来。但绝不能对从没进过白名单的
    // 应用乱加（那等于反向过度放行），所以这里记一份「我们踢过谁」。
    private static final String PREF_WL_REMOVED = "wlRemovedPkgs";
    private static final String PREF_RESTRICT_TRACKED = "restrictedTrackedPkgs";

    private android.content.SharedPreferences prefs() {
        return appCtx.getSharedPreferences("app", android.content.Context.MODE_PRIVATE);
    }

    private Set<String> getTrackedRestricted() {
        if (appCtx == null) return Collections.emptySet();
        try {
            return new HashSet<String>(prefs().getStringSet(PREF_RESTRICT_TRACKED,
                    Collections.<String>emptySet()));
        } catch (Throwable ignored) {
            return Collections.emptySet();
        }
    }

    private void rememberTrackedRestricted(String p) {
        if (appCtx == null || p == null || p.isEmpty()) return;
        try {
            Set<String> s = new HashSet<String>(prefs().getStringSet(PREF_RESTRICT_TRACKED,
                    Collections.<String>emptySet()));
            if (s.add(p)) prefs().edit().putStringSet(PREF_RESTRICT_TRACKED, s).apply();
        } catch (Throwable ignored) { }
    }

    private void forgetTrackedRestricted(String p) {
        if (appCtx == null || p == null || p.isEmpty()) return;
        try {
            Set<String> s = new HashSet<String>(prefs().getStringSet(PREF_RESTRICT_TRACKED,
                    Collections.<String>emptySet()));
            if (s.remove(p)) prefs().edit().putStringSet(PREF_RESTRICT_TRACKED, s).apply();
        } catch (Throwable ignored) { }
    }

    private void forgetTrackedRestrictedAll(Set<String> stale) {
        if (appCtx == null || stale == null || stale.isEmpty()) return;
        try {
            Set<String> s = new HashSet<String>(prefs().getStringSet(PREF_RESTRICT_TRACKED,
                    Collections.<String>emptySet()));
            if (s.removeAll(stale)) prefs().edit().putStringSet(PREF_RESTRICT_TRACKED, s).apply();
        } catch (Throwable ignored) { }
    }

    private void rememberWhitelistRemoved(String p) {
        Set<String> s = new HashSet<String>(prefs().getStringSet(PREF_WL_REMOVED,
                Collections.<String>emptySet()));
        if (s.add(p)) prefs().edit().putStringSet(PREF_WL_REMOVED, s).apply();
    }

    /** 从批量命令输出里捡出 `Removed: <pkg>` 行并记下来。 */
    private void rememberWhitelistRemovedFromOutput(String out) {
        Set<String> rm = new HashSet<String>();
        for (String line : out.split("\n")) {
            String s = line.trim();
            if (s.startsWith("Removed:")) {
                String q = s.substring("Removed:".length()).trim();
                if (!q.isEmpty()) rm.add(q);
            }
        }
        if (rm.isEmpty()) return;
        Set<String> s = new HashSet<String>(prefs().getStringSet(PREF_WL_REMOVED,
                Collections.<String>emptySet()));
        if (s.addAll(rm)) prefs().edit().putStringSet(PREF_WL_REMOVED, s).apply();
    }

    private boolean isWhitelistRemoved(String p) {
        return prefs().getStringSet(PREF_WL_REMOVED,
                Collections.<String>emptySet()).contains(p);
    }

    private void forgetWhitelistRemoved(String p) {
        Set<String> s = new HashSet<String>(prefs().getStringSet(PREF_WL_REMOVED,
                Collections.<String>emptySet()));
        if (s.remove(p)) prefs().edit().putStringSet(PREF_WL_REMOVED, s).apply();
    }

    /**
     * 🔴 5.0.8 起这两个旧迁移已删除（migrateRestrictOnce / migrateDeepRestrictOnce）。
     *
     * 它们分别写 RARE(40) 和两个 appops，效果已被 migrateStrictBucketOnce
     * 的「白名单 + 45 + 两个 appops」完全覆盖。保留旧代码的唯一后果是：
     * 谁要是又调一次，就会把 45 降回 40。
     * 旧的布尔键 restrictMigrated / deepRestrictMigrated 不再读取，留在
     * SharedPreferences 里也无害。
     */

    public void close() {
        // 每条命令独立连接，无需在此释放
    }
}
