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

    private volatile AdbClient conn;
    private volatile boolean switchingToTcp;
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

    static void opDiag(String msg) {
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

    RestrictionPolicy policy() { return new RestrictionPolicy(appCtx,this); }
    // Thread-local transport for offline optimization. Never discover a LAN port or request pairing.
    private final ThreadLocal<String> optimizerChannel=new ThreadLocal<>();
    void beginOptimization(android.content.Context c){
        optimizerChannel.set(c.getSharedPreferences("app",0).getString("execChannel","adb"));
    }
    void endOptimization(){optimizerChannel.remove();}
    void optimizerChanged(){inventory.clear();countsAt=0;}
    private String localCommand(String cmd,int timeout)throws Exception{
        String channel=optimizerChannel.get();
        if(channel==null||!channel.equals(appCtx.getSharedPreferences("app",0).getString("execChannel","adb")))
            throw new java.io.IOException("Channel changed");
        if("shizuku".equals(channel)){
            if(!BuildCfg.IS_MULTI||!ShizukuShell.usable())throw new java.io.IOException("Shizuku unavailable");
            return ShizukuShell.run(cmd,timeout);
        }
        if("root".equals(channel)){
            if(!BuildCfg.IS_MULTI)throw new java.io.IOException("Root unavailable");
            return RootShell.run(cmd,timeout);
        }
        synchronized(lock){
            if(!"adb".equals(channel)&&!"wifi".equals(channel))throw new java.io.IOException("Unsupported channel");
            if(tlsMode!="wifi".equals(channel)||port<PORT_MIN||port>PORT_MAX)
                throw new java.io.IOException("No known local port");
            if(conn==null||!conn.isConnected()){
                AdbClient c=new AdbClient(log);
                try{
                    if(tlsMode)c.connectTls(tlsDir!=null?tlsDir:new java.io.File(appCtx.getFilesDir(),"pair"),HOST,port);
                    else{applyTcpKeys(c);connectQuiet(c);}
                    conn=c;
                }catch(Exception ex){try{c.close();}catch(Exception ignored){}throw ex;}
            }
            try{return useShellV2()?conn.shellV2Raw(cmd,timeout).combined:conn.shell(cmd,timeout,true);}
            catch(Exception ex){drop();throw ex;}
        }
    }
    String policyRead(String cmd) throws Exception {
        if(optimizerChannel.get()!=null)return localCommand(cmd,12000);
        return sh4(cmd,30000,true,true,true);
    }
    // During a device check all tier commands and reads stay on the selected
    // local transport. A lost response must not be treated as a refusal.
    String optimizerArchive(String pkg, String identity) throws Exception {
        if(optimizerChannel.get()==null || !OptimizationRules.eligible(pkg,"archive"))return "failed";
        if(!identity.equals(policy().identity(pkg))||!allowCheckArchive(pkg))return "changed";
        if(!freezeOne(pkg,null,true))return "failed";
        String tier=getArchiveTier(pkg);
        return tier==null?ArchiveShortcut.MODE_DISABLE:tier;
    }
    private boolean allowCheckArchive(String p){
        return OptimizationRules.eligible(p,"archive") &&
            OptimizationRules.archiveLevel(PkgSafety.optimizerLevel(appCtx,p));
    }
    private String archiveOwner(String p) throws Exception {
        String id=policy().identity(p);
        // install-existing can update firstInstallTime. Match UID, signer and factory version.
        String[] words=id.split("/",3);
        return words[0]+"/"+words[2]+"/"+appCtx.getPackageManager().getPackageInfo(p,0).versionCode;
    }
    private android.content.SharedPreferences archiveBaseline(){
        return appCtx.getSharedPreferences("optimizer_archive_restore",0);
    }
    private boolean rememberArchiveState(String p)throws Exception{
        String owner=archiveOwner(p);
        String idle=archiveRead("cmd deviceidle whitelist");
        String user=archiveRead("dumpsys package "+p+" | grep 'User 0:'");
        if(!idle.contains("system,")||!user.contains("installed=true")||!user.contains("stopped="))return false;
        boolean white=false;
        for(String l:idle.split("\n"))if(l.startsWith("user,"+p+","))white=true;
        JSONObject data=new JSONObject().put("owner",owner).put("white",white)
            .put("started",user.contains("stopped=false"));
        return archiveBaseline().edit().putString(p,data.toString()).commit();
    }
    private boolean finishArchiveRestore(String p)throws Exception{
        String saved=archiveBaseline().getString(p,null);
        if(saved==null)return true;
        JSONObject data=new JSONObject(saved);
        if(!factorySystemPackage(p)||!archiveOwner(p).equals(data.getString("owner")))return false;
        if(data.getBoolean("white")){
            String prefix="user,"+p+",";
            String idle=shR("cmd deviceidle whitelist");
            if(idle==null||!idle.contains("system,"))return false;
            if(!("\n"+idle).contains("\n"+prefix)){
                shDiag("cmd deviceidle whitelist +"+p,15000,false);
                if(!("\n"+shR("cmd deviceidle whitelist")).contains("\n"+prefix))return false;
            }
        }
        if(data.getBoolean("started")&&android.os.Build.VERSION.SDK_INT>=35){
            String q="dumpsys package "+p+" | grep 'User 0:'";
            if(shR(q).contains("stopped=true")){
                shDiag("cmd package unstop --user 0 "+p,15000,false);
                if(!shR(q).contains("stopped=false"))return false;
            }
        }
        return archiveBaseline().edit().remove(p).commit();
    }
    private boolean factorySystemPackage(String p) {
        try {
            android.content.pm.ApplicationInfo ai=appCtx.getPackageManager().getApplicationInfo(p,0);
            String path=ai.sourceDir;
            String[] peers=appCtx.getPackageManager().getPackagesForUid(ai.uid);
            return p.equals(ai.packageName)&&ai.uid>=10000&&ai.uid<100000&&peers!=null&&peers.length==1&&p.equals(peers[0])
                &&(ai.flags&android.content.pm.ApplicationInfo.FLAG_SYSTEM)!=0
                &&(ai.flags&(android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP|android.content.pm.ApplicationInfo.FLAG_PERSISTENT))==0
                &&path!=null&&path.matches("/(system|product|vendor|system_ext|odm)/.+[.]apk");
        }catch(Exception unavailable){return false;}
    }
    private String archiveRead(String cmd) throws Exception {
        StringBuilder line=new StringBuilder();
        RestrictionPolicy.append(line,"query",cmd);
        String raw=policyRead(line.append("echo @END").toString());
        String value=RestrictionPolicy.field(raw.replace("\r","")+"\n","query");
        if(value==null||!raw.contains("@END"))throw new IOException("Archive status unavailable");
        return value;
    }
    private boolean archiveListed(String p,String options) throws Exception {
        String value=archiveRead("pm list packages "+options+" --user 0 "+p);
        return java.util.Arrays.asList(value.split("\n")).contains("package:"+p);
    }
    private boolean removedForUser(String p) throws Exception {
        if(archiveListed(p,""))return false;
        if(!archiveListed(p,"-u -s"))throw new IOException("Cannot verify retained system image");
        return true;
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

    // Normal, heavy and long transports must never request approval on their own.
    private volatile long quietUntil;
    private long manualAfter;
    private void connectQuiet(AdbClient c) throws Exception {
        if(android.os.SystemClock.elapsedRealtime()<quietUntil)
            throw new AdbClient.AuthPendingException("manual approval required");
        try {
            c.connect(HOST,port,false);
        } catch(AdbClient.AuthPendingException e){
            quietUntil=android.os.SystemClock.elapsedRealtime()+15000;
            throw e;
        }
    }

    String requestApproval(long tap) {
        synchronized(lock) {
            long now=android.os.SystemClock.elapsedRealtime();
            if(!Bridge.FOREGROUND || tlsMode || now-tap>4000 || now<manualAfter)return "busy";
            if(conn!=null&&conn.isConnected())return "ok";
            manualAfter=now+30000;
            AdbClient c=new AdbClient(log);
            try {
                applyTcpKeys(c);
                c.connect(HOST,port,true);
                if(conn!=null)conn.close();
                conn=c;
                quietUntil=0;
                return "ok";
            } catch(Exception e){
                c.close();
                quietUntil=android.os.SystemClock.elapsedRealtime()+15000;
                return "pending";
            }
        }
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
                AdbAutoRecover.pairPhase(appCtx,"retry");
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
                connectQuiet(c);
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
                    // While the OS prompt is pending, leave the service lock free for its callback.
                    if(!wifiAdbOn && appCtx!=null && WifiAdbGate.held(appCtx)
                            && !WifiAdbGate.canSchedule(appCtx))throw ce;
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
        if (c.isWirelessTransport()) Bridge.notifyTransportReady();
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
        if (ctx == null) return false;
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
            return false;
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
            if (!keepChannel && knownWifiPort == 0) Bridge.notifyRecovered();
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
                if(knownWifiPort==0){
                    AdbAutoRecover.onWirelessPromoted(c, s);
                    Bridge.notifyRecovered();
                }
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
        if (idlePromoteTried || compilingPkg != null || AutoPair.busy()) return;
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
                    if(!"0".equals(cur)||WifiAdbGate.held(app))return false;
                    long match=RecoveryCheck.stable(app);
                    if(match==0||match!=RecoveryCheck.network(app)||
                            !"0".equals(ShizukuShell.run("settings get global adb_wifi_enabled",3000).trim())
                            ||!WifiAdbGate.claim(app,false))return false;
                    ShizukuShell.run("settings put global adb_wifi_enabled 1", 3000);
                    turnedWifiAdbOn = true;
                    try { Thread.sleep(1500); } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                    }
                    if ("0".equals(ShizukuShell.run("settings get global adb_wifi_enabled",3000).trim())) {
                        turnedWifiAdbOn=false;
                        WifiAdbGate.result(app,true);
                        return false;
                    }
                }
                boolean ok = promoteWirelessToTcpip(app, true);
                if (ok) {
                    if(turnedWifiAdbOn)WifiAdbGate.result(app,false);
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

    // Never launch a permission flow to probe a secondary channel.
    boolean checkSelectedManager(String name){
        try{
            if("shizuku".equals(name)&&ShizukuShell.usable())
                return RecoveryCheck.verified(ShizukuShell.run(RecoveryCheck.COMMAND,3500));
            if("root".equals(name)&&RootShell.active()&&rootVerified)
                return RecoveryCheck.verified(RootShell.run(RecoveryCheck.COMMAND,3500));
        }catch(Exception ignored){}
        return false;
    }
    private volatile boolean rootVerified;
    boolean checkLiveManager(){
        synchronized(lock){
            if(conn==null||!conn.isConnected())return false;
            try{
                if(RecoveryCheck.verified(conn.shell(RecoveryCheck.COMMAND,3500,true)))return true;
            }catch(Exception ignored){}
            drop();
            return false;
        }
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
            if(!RecoveryCheck.verified(c.shell(RecoveryCheck.COMMAND,3500,true))){
                c.close();
                return null;
            }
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
            // A new TCP connection has already authenticated. Closing the old
            // auxiliary sessions can wait for in-flight commands to finish.
            s.switchingToTcp = true;
            try {
                s.drop();
                s.tlsMode = false;
                s.port = tcpPort;
                s.conn = liveConn;
            } finally {
                s.switchingToTcp = false;
            }
        }
        try {
            android.content.SharedPreferences.Editor ed = c.getSharedPreferences("app", 0).edit()
                    .putBoolean("adb_tls", false)
                    .putInt("tcp_port", tcpPort)
                    .putInt("adb_port", tcpPort);
            if (!keepChannel) ed.putString("execChannel", "adb");
            ed.commit();
        } catch (Throwable ignored) { }
        if (keepChannel) Bridge.notifyTransportReady();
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
                if(!finishArchiveRestore(pkg))return null;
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
                if(!finishArchiveRestore(pkg))return null;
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
            return freezeOne(pkg,mode,true);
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
        inventory.clear();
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
    String shWrite(String cmd, int timeoutMs) throws Exception {
        if(optimizerChannel.get()!=null)return localCommand(cmd,Math.min(15000,timeoutMs));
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
    static final class ShellDiag {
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
        AdbClient current = conn;
        return current != null && current.isConnected();
    }

    // Snapshot the actual authenticated transport, not the requested mode or port.
    String liveTransport() {
        if (switchingToTcp) return "switching";
        AdbClient current = conn;
        if (current == null || !current.isConnected()) return switchingToTcp ? "switching" : "";
        return current.isWirelessTransport() ? "wifi" : "adb";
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
            if(ok)AdbAutoRecover.pairPhase(appCtx,"verified");
            if (sp.contains("adb_pair_ok") && sp.getBoolean("adb_pair_ok", false)==ok)return;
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
    ShellDiag shDiag(String cmd, int timeoutMs, boolean retry) throws Exception {
        if(optimizerChannel.get()!=null){
            String result=localCommand(cmd,Math.min(30000,timeoutMs));
            if(result==null || result.trim().isEmpty())throw new IOException("Archive command incomplete");
            return new ShellDiag(result,"",result,-1,false);
        }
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
                    connectQuiet(c);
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
                    connectQuiet(c);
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
        if (RootShell.active()){
            if(rootVerified)return "ok";
            try{
                rootVerified=RecoveryCheck.verified(RootShell.run(RecoveryCheck.COMMAND,5000));
                if(rootVerified)return "ok";
            }catch(Exception ignored){}
            return "disconnected";
        }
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
        String best = "";
        if(android.os.Build.VERSION.SDK_INT>=31) {
            try { best=shSlow("dumpsys meminfo -c --oom",30000); }
            catch(Exception ignored){best="";}
        }
        if(best==null || !best.contains("proc,") || best.contains("DUMP TIMEOUT")
                || !best.contains("oom,")) best=shSlow("dumpsys meminfo -c",30000);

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


    /**
     * 读取系统学习到的满电容量，返回 {last, min, max}（mAh）。缓存未换算的原始值。
     *
     * 注意：grep 不能加 -m1 —— 提前退出会让上游 dumpsys 收到 SIGPIPE，
     * 实测会导致 shell 挂住。让它读完整个输出更稳。
     */
    private int[] lastCapacity=new int[3];
    private long capacityNext;
    private int gaugeFull,gaugeSoh;
    // Called only while batteryGate is held. Missing optional inputs must not abort the sample.
    private int[] getLearnedCapacity(){
        if(clock()<capacityNext)return lastCapacity.clone();
        int[] sample=new int[3];
        try{
            sample=BatteryHealth.learned(shR("dumpsys -t 3 batterystats --charged | grep -i 'learned battery capacity'"));
            if(sample[0]==0)sample=BatteryHealth.learned(shR("dumpsys -t 3 batterystats | grep -i 'learned battery capacity'"));
        }catch(Exception ignored){}
        lastCapacity=sample;
        try{
            String nodes=sh(BatteryHealth.NODES,2500,false);
            gaugeFull=BatteryHealth.full(nodes);
            gaugeSoh=BatteryHealth.soh(nodes);
        }catch(Exception ignored){gaugeFull=0;gaugeSoh=0;}
        capacityNext=clock()+(sample[0]>0?21600000L:120000L);
        return sample.clone();
    }

    private int deltaCapacity(int level,int charge,int design,boolean draining,String origin,JSONObject o)throws Exception{
        android.content.SharedPreferences sp=appCtx.getSharedPreferences("app",0);
        int boot=-1;
        try{boot=android.provider.Settings.Global.getInt(appCtx.getContentResolver(),"boot_count",-1);}
        catch(RuntimeException ignored){}
        String old=sp.getString("battWindow419","");
        ChargeWindow w=ChargeWindow.sample(old,boot,design,level,charge,clock(),draining,origin);
        String next=w.save();
        // A transient unavailable reading during startup is not a new discharge cycle.
        if("unavailable".equals(w.state)&&draining)next=old;
        long now=System.currentTimeMillis();
        int value=w.result;
        if(!next.equals(old)||value>0){
            android.content.SharedPreferences.Editor ed=sp.edit().putString("battWindow419",next);
            if(value>0)ed.putInt("battDelta419",value).putInt("battDesign419",design).putLong("battAt419",now);
            ed.apply();
        }
        long since=now-sp.getLong("battAt419",0L);
        if(value==0&&since>=0&&since<BatteryHealth.AGE&&sp.getInt("battDesign419",0)==design){
            int cached=sp.getInt("battDelta419",0);
            if(cached>=design*.55&&cached<=design*1.05)value=cached;
        }
        o.put("counter_status",value>0?"verified":"delta_"+w.state).put("counter_points",w.points)
          .put("counter_gap",w.gap).put("counter_origin",origin).put("counter_cached",value>0&&w.result==0);
        return value;
    }

    private int counterCapacity(int level,int charge,int design,JSONObject o)throws Exception{
        if(design<=0||appCtx==null)return 0;
        android.content.SharedPreferences prefs=appCtx.getSharedPreferences("app",0);
        long now=System.currentTimeMillis();
        int point=BatteryHealth.point(level,charge,design);
        boolean valid=prefs.getInt("qDesign",0)==design;
        long age=now-prefs.getLong("qStamp",0L);
        int anchor=prefs.getInt("qLevel",0);
        int estimate=0;
        if(point>0){
            if(valid&&age>=0&&age<=BatteryHealth.AGE)
                estimate=BatteryHealth.estimate(anchor,prefs.getInt("qCharge",0),level,charge,design);
            if(!valid||age<0||age>BatteryHealth.AGE||Math.abs(level-anchor)>=BatteryHealth.GAP){
                android.content.SharedPreferences.Editor ed=prefs.edit().putInt("qDesign",design)
                    .putLong("qStamp",now).putInt("qLevel",level).putInt("qCharge",charge);
                if(estimate>0)ed.putInt("qEstimate",estimate).putLong("qAt",now);
                else if(!valid)ed.remove("qEstimate").remove("qAt");
                ed.apply();
                anchor=level;
            }
            if(estimate==0&&valid){
                long since=now-prefs.getLong("qAt",0L);
                int old=prefs.getInt("qEstimate",0);
                if(since>=0&&since<=BatteryHealth.AGE&&Math.abs(old-point)<=design*.05)estimate=old;
            }
            if(estimate==0)o.put("counter_gap",Math.max(1,BatteryHealth.GAP-Math.abs(level-anchor)));
        }
        o.put("counter_status",estimate>0?"verified":point>0?"learning":
            charge<=0?"unavailable":level<20?"low":"inconsistent");
        return estimate;
    }

    // 手动整机容量 > 已核对的串联机型等效容量 > 系统节点 > 普通机型表 > 估算。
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
        int typical = BatteryScale.device();
        if (typical > 0) {
            designSrc = "device";
            return designMahCache = typical;
        }
        int model=BatteryHealth.modelDesign(android.os.Build.MANUFACTURER,android.os.Build.MODEL);
        if(model>0){designSrc="device";return designMahCache=model;}
        // ② 系统节点 charge_full_design（µAh）
        try {
            String out = shR("cat /sys/class/power_supply/battery/charge_full_design 2>/dev/null;"
                           + " cat /sys/class/power_supply/bms/charge_full_design 2>/dev/null");
            for (String line : out.split("\n")) {
                String t = line.trim();
                if (!t.matches("\\d+")) continue;
                long v = Long.parseLong(t);
                if (v >= 1000000L && v <= 30000000L) {                 // µAh；小于 1Ah 的肯定是坏数据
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
        synchronized (batteryGate) {
            sharedBattery = null;
            capacityNext = 0;
            changeDesignMah(mah);
        }
    }

    private void changeDesignMah(int mah) {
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

    static volatile String batteryDiagnostic = "";

    JSONObject calibrateBattery(String modes) throws Exception {
        JSONObject result = new JSONObject();
        if("sample".equals(modes)&&appCtx!=null&&BatteryHealth.offsetCounter(android.os.Build.MANUFACTURER,android.os.Build.MODEL)){
            synchronized(batteryGate){
                return result.put("ok",true).put("battery",batterySample());
            }
        }
        if (appCtx == null || modes == null || !modes.matches("[012][012]"))
            return result.put("ok", false);
        synchronized (batteryGate) {
            boolean saved = appCtx.getSharedPreferences("app", 0).edit()
                    .putInt("battery_cap_mode", modes.charAt(0) - '0')
                    .putInt("battery_power_mode", modes.charAt(1) - '0').commit();
            if (!saved) return result.put("ok", false);
            sharedBattery = null;
            return result.put("ok", true).put("battery", batterySample());
        }
    }

    private JSONObject getBattery() throws Exception {
        JSONObject o = new JSONObject();
        Map<String, String> info = new HashMap<String, String>();
        String dump=shR("dumpsys battery");
        for(String line:dump.split("\n")){
            int i = line.indexOf(':');
            if (i > 0) info.put(line.substring(0, i).trim(), line.substring(i + 1).trim());
        }
        int level = (int) num(info, "level", 1.0);
        int health = (int) num(info, "health", 1.0);
        double temp = Math.round(num(info, "temperature", 10.0) * 10.0) / 10.0;
        int charge = (int) num(info, "Charge counter", 1.0);
        boolean offset=BatteryHealth.offsetCounter(android.os.Build.MANUFACTURER,android.os.Build.MODEL);
        String origin="dump";
        if((charge<=0&&(!offset||charge==0||charge==-1||charge==Integer.MIN_VALUE))&&appCtx!=null)try{
            android.os.BatteryManager bm=(android.os.BatteryManager)appCtx.getSystemService(android.content.Context.BATTERY_SERVICE);
            if(bm!=null){
                int n=bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER);
                charge=offset&&n!=Integer.MIN_VALUE?n:Math.max(0,n);
                origin="api";
            }
        }catch(RuntimeException ignored){}
        int[] cap = getLearnedCapacity();
        int designMah = designMah();
        int typical = BatteryScale.device();
        int mode = appCtx == null ? 0 : appCtx.getSharedPreferences("app", 0).getInt("battery_cap_mode", 0);
        boolean estimated = "default".equals(designSrc);
        int reference = BatteryScale.autoReference(typical, designMah, cap[0], cap[2], estimated);
        int basis = estimated && mode == 0 ? 0 : designMah;
        int scale = BatteryScale.capacity(mode, typical, basis, cap[0], cap[2]);
        int learnedLast = cap[0] * scale, learnedMin = cap[1] * scale;
        // Mixed firmware histories may include a pre-converted high.
        int learnedMax = cap[2] * (scale == 2 && mode == 2
                ? BatteryScale.capacity(mode, typical, designMah, cap[2], cap[2]) : scale);
        String key = typical + "/" + designMah + "/" + scale;
        AppOpsPower.rawLearned = cap[0];
        AppOpsPower.inferredDesign = typical == 0 ? reference : 0;
        android.content.SharedPreferences history=appCtx==null?null:appCtx.getSharedPreferences("app",0);
        long now=System.currentTimeMillis();
        // 健康度：Last + EMA 平滑（α=0.3）。
        // 规则：默认只降不升（老化）；唯一例外是「平滑值比基线高 ≥5%」→ 视为换电池/重校准，
        // 重设基线并进入 24h 校准期，允许继续上升直到稳定，之后恢复只降。
        //   · 不用 Min：它是历史最低，换电池后不会上升（实测 4310 一直不变）
        //   · 不用 Max 直接当显示值：单次过读会永久抬高（实测 Max=4786）
        int capBase = 0;
        int capSmooth = 0;
        if (learnedLast > 0 && designMah > 0 && appCtx != null) {
            boolean plausible = learnedLast <= designMah * 1.10;   // 过滤异常过读
            if (plausible) {
                try {
                    android.content.SharedPreferences sp=history;
                    String prior=sp.getString("cap_units","");
                    boolean reuse = BatteryScale.reuse(prior,key,typical,scale)
                            || BatteryHistory.compatibleScale(prior,designMah,mode)==scale;
                    int smooth = reuse ? sp.getInt("cap_smooth", 0) : 0;
                    int base = reuse ? sp.getInt("cap_base", 0) : 0;
                    long baseMs = reuse ? sp.getLong("cap_base_ms", 0L) : 0L;
                    if (reuse && smooth <= 0 && !sp.contains("cap_units"))
                        smooth = sp.getInt("cap_min", learnedLast);
                    if(!BatteryHistory.plausible(base,designMah))base=0;
                    if(!BatteryHistory.plausible(smooth,designMah))smooth=0;
                    int last=reuse?sp.getInt("cap_last",0):0;
                    BatteryHistory.Estimate h=new BatteryHistory.Estimate(learnedLast,last,base,smooth,baseMs,now);
                    if(last!=learnedLast||!key.equals(prior)||h.base!=base||h.smooth!=smooth)
                        sp.edit().putString("cap_units",key).putInt("cap_last",learnedLast)
                          .putInt("cap_smooth",h.smooth).putInt("cap_base",h.base)
                          .putLong("cap_base_ms",h.since).apply();
                    capSmooth=h.smooth;
                    capBase=h.base;
                } catch (Throwable ignored) { }
            }
        }
        // 没有上下文（极少数调用路径）时退回 Last，保证仍能出数
        if (capBase <= 0 && learnedLast > 0) capBase = learnedLast;
        int rawPct=BatteryScale.percent(capBase,designMah);
        int healthPct=0;
        String source="missing";
        int soh=BatteryHealth.soh(dump);
        if(soh<=0)soh=gaugeSoh;
        int full=BatteryHealth.full(dump);
        if(full<=0)full=gaugeFull;
        int equivalent=full*BatteryScale.capacity(mode,typical,basis,full,0);
        boolean designLow=rawPct>103;
        if(soh>0){
            designLow=false;
            healthPct=soh;source="soh";
        }else if(rawPct>0&&rawPct<=110){
            healthPct=Math.min(100,rawPct);source="learned";
        }else if(!estimated&&equivalent>=designMah*.25&&equivalent<=designMah*1.1){
            designLow=false;
            healthPct=Math.min(100,BatteryScale.percent(equivalent,designMah));
            source="full";
        }else if(!estimated&&typical==0&&mode!=2&&learnedLast==0&&full==0){
            boolean draining="3".equals(info.get("status"))&&!"true".equalsIgnoreCase(info.get("AC powered"))
                    &&!"true".equalsIgnoreCase(info.get("USB powered"))&&!"true".equalsIgnoreCase(info.get("Wireless powered"))
                    &&!"true".equalsIgnoreCase(info.get("Dock powered"));
            int q=offset&&appCtx!=null?deltaCapacity(level,charge,designMah,draining,origin,o)
                    :counterCapacity(level,charge,designMah,o);
            if(q>0){
                healthPct=Math.min(100,BatteryScale.percent(q,designMah));
                source=offset?"delta":"counter";
                o.put("counter_mah",q);
            }
        }
        if(history!=null){
            String saved=history.getString("health_snapshot_v1","");
            if(healthPct>0 && ("learned".equals(source)||"soh".equals(source)||"full".equals(source))){
                if(BatteryHistory.needsSave(saved,designMah,mode,healthPct,now))
                    history.edit().putString("health_snapshot_v1",BatteryHistory.snapshot(designMah,mode,healthPct,now)).apply();
            }else if(healthPct==0 && learnedLast==0 && full==0){
                int old=BatteryHistory.previous(saved,designMah,mode,now);
                if(old==0 && mode!=2 && !estimated && typical==0){
                    int d=history.getInt(offset?"battDesign419":"qDesign",0);
                    int n=history.getInt(offset?"battDelta419":"qEstimate",0);
                    long at=history.getLong(offset?"battAt419":"qAt",0L);
                    if(d==designMah && BatteryHistory.fresh(now,at) && n>=d*.55 && n<=d*1.05)
                        old=Math.min(100,BatteryScale.percent(n,d));
                }
                // A 7.2.3 baseline has no last-sample timestamp. Import once, never extend on a cache hit.
                if(saved.isEmpty() && BatteryHistory.compatibleScale(history.getString("cap_units",""),designMah,mode)>0){
                    int prior=history.getInt("cap_base",0);
                    if(BatteryHistory.plausible(prior,designMah)){
                        old=Math.min(100,BatteryScale.percent(prior,designMah));
                        history.edit().putString("health_snapshot_v1",BatteryHistory.snapshot(designMah,mode,old,now)).apply();
                    }
                }
                if(old>0){healthPct=old;source="previous";}
            }
        }
        o.put("health_source",source).put("gauge_soh",soh).put("raw_full_mah",full);
        if("full".equals(source))o.put("full_mah",equivalent);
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
            o.put("raw_last", cap[0]).put("raw_min", cap[1]).put("raw_max", cap[2]);
            o.put("inferred_2s", typical == 0 && reference > 0);
            o.put("cap_factor", scale).put("cap_mode", mode).put("typical_2s", typical);
            AppOpsPower.attachLivePower(appCtx, o);
            batteryDiagnostic = o.toString();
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
            o.put("battery", batterySample());
            synchronized(listGate){
            if(countsAt>0 && clock()-countsAt<90000L){
                o.put("archived",archivedCount).put("restricted",limitedCount);
            }else{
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
            o.put("restricted",policy().index().found.size());
            }}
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
            o.put("boot_recover_supported", AdbAutoRecover.supported());
            o.put("boot_recover", AdbAutoRecover.isEnabled(appCtx));
            o.put("boot_recover_paired", AdbAutoRecover.hasPairKey(appCtx));
            o.put("boot_recover_perm", AdbAutoRecover.hasWriteSecureSettings(appCtx));
            o.put("boot_recover_ready", AdbAutoRecover.isReady(appCtx));
            o.put("boot_recover_status", AdbAutoRecover.lastStatus(appCtx));
            o.put("boot_recover_quiet", WifiAdbGate.quiet(appCtx));
            o.put("boot_recover_os_bug", AdbAutoRecover.hasAndroid1112TrustBug());
            o.put("boot_recover_connected", isLive());
            o.put("recovery", AdbAutoRecover.health(appCtx,this,false));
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
            modeFields(o,powerRead(false));
            compatibilityFields(o);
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
            } else if (PowerModes.mode(key)) {
                JSONObject result=changeMode(key,on,false);
                return result.toString();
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

    // ---------- Power modes ----------
    private static final String[] MODE_KEYS={"POWER_PERFORMANCE_MODE_OPEN","POWER_SAVE_MODE_OPEN","POWER_BALANCED_MODE_OPEN"};
    static boolean supportsModes(){return PowerModes.direct(PkgSafety.detectRom());}
    private static int localMode(android.content.Context ctx,String k){
        try{return PowerModes.bit(android.provider.Settings.System.getString(ctx.getContentResolver(),k));}
        catch(RuntimeException ignored){return -1;}
    }
    static JSONObject modeDiagnostic(android.content.Context ctx)throws Exception{
        JSONObject o=new JSONObject().put("rom",PkgSafety.detectRom()).put("romEligible",supportsModes());
        android.content.SharedPreferences s=ctx.getSharedPreferences("app",0);
        o.put("wanted",supportsModes()&&s.getBoolean("perfWanted",false));
        o.put("paused",supportsModes()&&s.getBoolean("perfPaused",false));
        if(supportsModes()){
            for(int i=0;i<3;i++)o.put(new String[]{"perfKey","saveKey","balancedKey"}[i],localMode(ctx,MODE_KEYS[i]));
        }
        android.os.PowerManager pm=(android.os.PowerManager)ctx.getSystemService(android.content.Context.POWER_SERVICE);
        if(pm!=null)o.put("androidSaver",pm.isPowerSaveMode());
        OriginPower.snapshot(ctx,o);
        return o;
    }
    private int[] powerRead(boolean forceShell){
        int[] v={-1,-1,-1};
        if(!supportsModes())return v;
        if(!forceShell){
            for(int i=0;i<3;i++)v[i]=localMode(appCtx,MODE_KEYS[i]);
            if(v[0]>=0&&v[1]>=0&&v[2]>=0)return v;
            if(!isLive()&&!ShizukuShell.active()&&!RootShell.active())return v;
        }
        try{
            StringBuilder query=new StringBuilder();
            for(int i=0;i<3;i++)RestrictionPolicy.append(query,"m"+i,"settings get system "+MODE_KEYS[i]);
            String raw=sh(query.append("echo @END").toString(),forceShell?5000:2500,false).replace("\r","")+"\n";
            if(raw.contains("@END"))for(int i=0;i<3;i++)v[i]=PowerModes.bit(RestrictionPolicy.field(raw,"m"+i));
        }catch(Exception ignored){}
        return v;
    }
    private static void modeFields(JSONObject o,int[] v)throws Exception{
        boolean known=supportsModes()&&v[0]>=0&&v[1]>=0&&v[2]>=0;
        o.put("modeRom",PkgSafety.detectRom()).put("modeDirect",known);
        if(known)o.put("perf",v[0]==1&&v[1]==0&&v[2]==0).put("save",v[1]==1).put("balanced",v[2]==1);
        else{o.remove("perf");o.remove("save");o.remove("balanced");}
    }
    private int saverActive(){
        try{
            android.os.PowerManager pm=(android.os.PowerManager)appCtx.getSystemService(android.content.Context.POWER_SERVICE);
            return pm==null?-1:pm.isPowerSaveMode()?1:0;
        }catch(RuntimeException ignored){return -1;}
    }
    private boolean controlConnected(){return isLive()||RootShell.active()||ShizukuShell.active();}
    // Save only the current session's opt-in. Normal battery operation alone
    // must never turn on the MineApp switch before the user's first request.
    private volatile boolean saverOptIn;
    private void compatibilityFields(JSONObject o)throws Exception{
        SmartBoost.fields(o);
        boolean active=o.optBoolean("boostOn");
        int saver=saverActive();
        if(saver!=0)saverOptIn=false;
        boolean compat=active||saverOptIn||!o.optBoolean("modeDirect");
        o.put("saverState",saver).put("compat",compat);
        if(compat)o.put("perf",active||saverOptIn);
    }
    private String disableSaver(){
        String status=BatterySaverControl.disable(new BatterySaverControl.Device(){
            public int active(){return saverActive();}
            public int key(){
                try{return android.provider.Settings.Global.getInt(appCtx.getContentResolver(),"low_power",-1);}
                catch(RuntimeException ignored){return -1;}
            }
            public boolean connected(){return controlConnected();}
            public boolean safe(){
                android.os.PowerManager pm=(android.os.PowerManager)appCtx.getSystemService(android.content.Context.POWER_SERVICE);
                android.os.BatteryManager bm=(android.os.BatteryManager)appCtx.getSystemService(android.content.Context.BATTERY_SERVICE);
                int pct=bm==null?-1:bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY);
                return pct>20 && pct<=100 && pm!=null && (android.os.Build.VERSION.SDK_INT<29 || pm.getCurrentThermalStatus()==0);
            }
            public String command(String cmd)throws Exception{return shDiag(cmd,4500,false).combined;}
            public void waitForState(int ms)throws Exception{Thread.sleep(ms);}
        });
        if(("verified".equals(status)||"already".equals(status))&&saverActive()!=0)return "unverified";
        return status;
    }
    private JSONObject compatibleMode(boolean on)throws Exception{
        JSONObject out=new JSONObject().put("modeDirect",false).put("modeRom",PkgSafety.detectRom());
        String result="verified";
        if(!on){
            saverOptIn=false;
            SmartBoost.change(appCtx,this,false);
        }else{
            // Only probe the selected channel on user action. No silent privilege prompt.
            boolean root=!ShizukuShell.active()&&(RootShell.active()||isLive())
                && "0".equals(shellQuick("id -u",2500).trim());
            String status=disableSaver();
            if(!"verified".equals(status)&&!"already".equals(status)){
                result=status;
            }else if(root && android.os.Build.VERSION.SDK_INT>=29){
                JSONObject boost=SmartBoost.change(appCtx,this,true);
                int reason=boost.optInt("boostReason",-1);
                if(!boost.optBoolean("boostOn")){
                    if(reason==BoostPolicy.UNSUPPORTED || reason==BoostPolicy.NOT_ROOT)saverOptIn=true;
                    else if(reason==BoostPolicy.HOT || reason==BoostPolicy.BATTERY)result="protected";
                    else if(reason==BoostPolicy.BUSY)result="busy";
                    else result="unverified";
                }
            }else saverOptIn=true;
        }
        compatibilityFields(out);
        boolean ok="verified".equals(result)&&out.optBoolean("perf")==on;
        if(!ok&&"verified".equals(result))result="unverified";
        opDiag("mode compatible="+result+" requested="+on+" boost="+out.optBoolean("boostOn"));
        return out.put("modeResult",result).put("on",out.optBoolean("perf")).put("adb_ok",ok);
    }
    String powerState(){
        JSONObject o=new JSONObject();
        try{modeFields(o,powerRead(false));compatibilityFields(o);OriginPower.snapshot(appCtx,o);}catch(Exception ignored){}
        return o.toString();
    }
    public String setPerf(boolean on){return changeMode("perf",on,false).toString();}
    private synchronized JSONObject changeMode(String key,boolean on,boolean background){
        JSONObject o=new JSONObject();
        try{
            android.content.SharedPreferences sp=appCtx.getSharedPreferences("app",0);
            boolean manualPerf=!background&&"perf".equals(key);
            if(manualPerf&&(!supportsModes()||saverOptIn||SmartBoost.fields(o).optBoolean("boostOn")))
                return compatibleMode(on);
            if(!supportsModes()||!PowerModes.mode(key)){
                modeFields(o,new int[]{-1,-1,-1});
                return o.put("modeResult","system");
            }
            if(background&&(!sp.getBoolean("perfWanted",false)||sp.getBoolean("perfPaused",false)))
                return o.put("modeResult","skipped");
            if(!background)sp.edit().putBoolean("perfWanted",false).remove("perf_keep")
                    .putBoolean("perfPaused",false).remove("perfReverts").apply();
            int[] before=powerRead(true);
            modeFields(o,before);
            if(!o.optBoolean("modeDirect")){
                if(manualPerf)return compatibleMode(on);
                opDiag("mode request="+key+" auto="+background+" channel="+currentChannelName()+" read=unavailable");
                return o.put("modeResult","unavailable");
            }
            if(background&&(before[0]!=0||before[1]!=0))return o.put("modeResult","skipped");
            int[] want=PowerModes.requested(key,on,before);
            if(want==null)return o.put("modeResult","unavailable");
            StringBuilder cmd=new StringBuilder();
            for(int next=0;next<=1;next++)for(int i=0;i<3;i++)
                if(want[i]==next&&before[i]!=next)
                    cmd.append("settings put system ").append(MODE_KEYS[i]).append(' ').append(next).append(" && ");
            boolean wrote=true;
            if(cmd.length()>0){
                ShellDiag res=shDiag(cmd.append("echo MINE_MODE_OK").toString(),12000,false);
                wrote=res.exitCode<=0&&"MINE_MODE_OK".equals(res.combined.trim());
            }
            int[] after=powerRead(true);
            boolean accepted=wrote&&PowerModes.matches(want,after);
            modeFields(o,after);
            if(!background&&accepted&&"perf".equals(key)&&on)
                sp.edit().putBoolean("perfWanted",true).apply();
            opDiag("mode request="+key+" on="+on+" auto="+background+" channel="+currentChannelName()
                    +" write="+wrote+" before="+java.util.Arrays.toString(before)+" after="+java.util.Arrays.toString(after));
            return o.put("modeResult",accepted?"verified":"mismatch").put("on",o.optBoolean("perf")).put("adb_ok",accepted);
        }catch(Exception e){
            opDiag("mode request="+key+" auto="+background+" error="+e.getClass().getSimpleName());
            try{o.put("modeResult","error").put("adb_ok",false);}catch(Exception ignored){}
            return o;
        }
    }
    boolean needsPerfRestore(){
        if(!supportsModes())return false;
        android.os.PowerManager pm=(android.os.PowerManager)appCtx.getSystemService(android.content.Context.POWER_SERVICE);
        if(pm!=null&&pm.isPowerSaveMode())return false;
        return localMode(appCtx,MODE_KEYS[0])==0&&localMode(appCtx,MODE_KEYS[1])==0;
    }
    void restorePerf(){changeMode("perf",true,true);}

    // ---------- 主接口 ----------

    public String listJson(boolean withPss) {
        long requested=clock();
        String st = state();
        if (!"ok".equals(st)) return errorPayload(st, withPss);
        try {
            synchronized(listGate){return buildList(clock()-requested);}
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
        probeUninstalledPkgs(targets,null);
    }

    private void probeUninstalledPkgs(Set<String> targets,NameJob job) {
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
        final int step = job==null?20:5;
        for (int i = 0; i < todo.size(); i += step) {
            if(job!=null && !job.current())return;
            int end = Math.min(i + step, todo.size());
            StringBuilder cmd = new StringBuilder("for p in");
            for (int j = i; j < end; j++) cmd.append(' ').append(todo.get(j));
            cmd.append("; do d=$(dumpsys package \"$p\" 2>/dev/null); ");
            cmd.append("has=0; case \"$d\" in *android.intent.category.LAUNCHER*) has=1 ;; esac; ");
            cmd.append("cp=$(echo \"$d\" | sed -n '/codePath=/{p;q;}'); ");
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
                    if(!targets.contains(pkg) || (job!=null&&!job.current())) continue;
                    boolean has = "1".equals(line.substring(a + 1, b).trim());
                    String codePath = line.substring(b + 1).trim();
                    if(codePath.isEmpty())continue;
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

    // Reuse only the launcher hint and visible name. Recheck APK location and file stamp
    // on every process start. No restriction, archive state or permission is persisted here.
    private static String apkStamp(String path,String locale){
        if(path==null || !path.startsWith("/") || !path.endsWith(".apk"))return null;
        java.io.File f=new java.io.File(path);
        long t=f.lastModified(),n=f.length();
        return t>0 && n>0?locale+"|"+path+"|"+t+"|"+n+"\n":null;
    }
    private void archivedHints(Set<String> removed, Map<String,String> labels, String locale){
        if(removed.isEmpty())return;
        android.content.SharedPreferences cache=appCtx.getSharedPreferences("archived-names-v1",0);
        if(!android.os.Build.FINGERPRINT.equals(cache.getString("@build","")))return;
        try{
            String raw=shR("pm list packages -f -u --user 0 && echo @END");
            if(!raw.trim().endsWith("@END"))return;
            for(String line:raw.split("\n")){
                line=line.trim();
                int eq=line.lastIndexOf('=');
                if(!line.startsWith("package:/")||eq<10)continue;
                String p=line.substring(eq+1);
                if(!removed.contains(p))continue;
                String path=line.substring(8,eq),stamp=apkStamp(path,locale);
                String saved=cache.getString(p,"");
                if(stamp==null || !saved.startsWith(stamp) || saved.length()<=stamp.length())continue;
                char flag=saved.charAt(stamp.length());
                if(flag!='0'&&flag!='1')continue;
                synchronized(uninstalledApkCache){uninstalledApkCache.put(p,path);}
                synchronized(uninstalledLauncherCache){uninstalledLauncherCache.put(p,flag=='1');}
                String name=saved.substring(stamp.length()+1);
                if(!name.isEmpty()&&!labels.containsKey(p))labels.put(p,name);
                removed.remove(p);
            }
        }catch(Exception ignored){}
    }

    // Resource loading must never hold the list or shell lock. Only publish a current result.
    private DisplayNames namePlan;
    private volatile NameJob nameJob;
    private final java.util.concurrent.ExecutorService nameWorker=java.util.concurrent.Executors.newSingleThreadExecutor();
    private final class NameJob {
        final long id=snapshotNumber,epoch=mappedEpoch;
        final String locale=lastLocale;
        final DisplayNames plan=namePlan;
        final Map<String,String> labels=labelCache;
        final Set<String> archived;
        final Set<String> keys=locIndexKeys;
        final List<String> packages;
        NameJob(List<String> pkgs,Set<String> removed){packages=pkgs;archived=removed;}
        boolean current(){
            boolean ok=id==snapshotNumber && epoch==labelEpoch && locale.equals(DisplayNames.locale(appCtx));
            if(!ok)Log.i(TAG,"names superseded id="+id+" snapshot="+snapshotNumber+" epoch="+epoch+"/"+labelEpoch);
            return ok;
        }
        String read(boolean extras) throws Exception {
            if(!current())return "{}";
            long start=clock();
            Map<String,String> found=new HashMap<>();
            android.content.pm.PackageManager pm=appCtx.getPackageManager();
            if(!extras)for(String pkg:packages){
                if(snapshotNumber!=id||epoch!=labelEpoch)return "{}";
                String label=plan.resolve(pkg,pm);
                if(label!=null)found.put(pkg,label);
            }
            long resolveMs=clock()-start;
            if(!current())return "{}";
            if(extras)probeUninstalledPkgs(archived,this);
            android.content.SharedPreferences.Editor editor=extras?
                appCtx.getSharedPreferences("archived-names-v1",0).edit().putString("@build",android.os.Build.FINGERPRINT):null;
            JSONObject updates=new JSONObject();
            for(String pkg:packages){
                String name=found.get(pkg);
                boolean removed=extras&&archived.contains(pkg);
                if(removed && name==null && !labels.containsKey(pkg)){
                    name=ArchiveShortcut.loadLabelFromApk(appCtx,getUninstalledApkPath(pkg));
                    if(name!=null)found.put(pkg,name);
                }
                if(name==null && !removed)continue;
                JSONObject item=new JSONObject();
                if(name!=null)item.put("label",name).put("in_index",keys.contains(name)||keys.contains(pkg));
                if(removed&&isUninstalledLaunchable(pkg))item.put("has_icon",true);
                if(removed){
                    String stamp=apkStamp(getUninstalledApkPath(pkg),locale);
                    if(stamp!=null)editor.putString(pkg,stamp+(isUninstalledLaunchable(pkg)?"1":"0")+
                        (name==null?"":name));
                }
                updates.put(pkg,item);
            }
            synchronized(listGate){
                if(!current() || nameJob!=this)return "{}";
                labels.putAll(found);
                if(extras)editor.apply();else plan.finish();
                if(extras||archived.isEmpty())nameJob=null;
            }
            Log.i(TAG,(extras?"archives":"names")+" id="+id+" resolved="+found.size()+" resources="+resolveMs+" total="+(clock()-start));
            return new JSONObject().put("snapshot",id).put("names",updates).toString();
        }
    }
    interface NameReply {void accept(String value,boolean more);}
    void listNames(String token,final NameReply reply){
        final NameJob job=nameJob;
        if(job==null || !String.valueOf(job.id).equals(token)){reply.accept("{}",false);return;}
        nameWorker.execute(new Runnable(){public void run(){
            String result="{}";
            try{
                if(nameJob==job)result=job.read(false);
                if(nameJob==job && job.current() && !job.archived.isEmpty()){
                    reply.accept(result,true);
                    result=job.read(true);
                }
            }
            catch(Exception ex){Log.w(TAG,"name lookup "+ex.getClass().getSimpleName());}
            reply.accept(result,false);
        }});
    }

    private Map<String, String> labelMap(int pkgCount) {
        long now=System.currentTimeMillis(),epoch=labelEpoch;
        String locale=DisplayNames.locale(appCtx);
        if(labelCache!=null && labelCacheCount==pkgCount && epoch==mappedEpoch && locale.equals(lastLocale)
                && now>=labelCacheAt && now-labelCacheAt<LABEL_TTL){
            return labelCache;
        }
        Map<String, String> m = new HashMap<String, String>();
        if (appCtx == null) return m;
        namePlan=new DisplayNames(appCtx);
        uidLookup=Collections.emptyMap();
        persistentLookup=Collections.emptySet();
        verCache.clear();
        mappedEpoch=epoch;lastLocale=locale;
        boolean complete=false;
        try {
            android.content.pm.PackageManager pm = appCtx.getPackageManager();
            Map<String,android.content.pm.ResolveInfo> launchers=new HashMap<>();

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
                    if (!launchers.containsKey(pkg))launchers.put(pkg,ri);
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
            Map<String,Integer> ids=new HashMap<>();
            Set<String> persistent=new HashSet<>();
            for (android.content.pm.PackageInfo pi : pm.getInstalledPackages(0)) {
                android.content.pm.ApplicationInfo ai = pi.applicationInfo;
                if (ai == null) continue;
                try {
                    ids.put(ai.packageName,ai.uid);
                    if((ai.flags&android.content.pm.ApplicationInfo.FLAG_PERSISTENT)!=0)persistent.add(ai.packageName);
                    long vc=android.os.Build.VERSION.SDK_INT>=28?pi.getLongVersionCode():pi.versionCode;
                    verCache.put(ai.packageName, vc);
                    boolean isSys = (ai.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0;
                    boolean isUpdSys = (ai.flags & android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;
                    if (!isSys || isUpdSys) {
                        userVers.put(ai.packageName, vc);
                    }
                } catch (Throwable ignored) { }
                Long version=verCache.get(ai.packageName);
                namePlan.queue(ai.packageName,pi,launchers.remove(ai.packageName),version==null?0L:version,m);
            }
            for(String p:launchers.keySet())namePlan.queue(p,null,launchers.get(p),0,m);
            uidLookup=ids;
            persistentLookup=persistent;
            complete=true;
            userVerCache = userVers;
            userVerCacheAt = now;
        } catch (Throwable e) {
            Log.w(TAG, "取应用名失败: " + e);
        }
        labelCache = m;
        labelCacheAt = now;
        labelCacheCount = complete?pkgCount:-1;
        return m;
    }

    private final PackageInventory inventory=new PackageInventory();
    private String inventoryRoute(){
        return appCtx.getSharedPreferences("app",0).getString("execChannel","adb")+"/"+tlsMode+"/"+port;
    }
    private static String groupCommand(String opt){
            return new StringBuilder().append("echo @GROUP; x=$(pm list packages ").append(opt)
              .append(" --user 0 2>/dev/null); rc=$?; n=0; b=0; ")
              .append("if [ -n \"$x\" ]; then printf '%s\\n' \"$x\"; n=$(printf '%s\\n' \"$x\" | grep -c '^package:'); b=$((${#x}+1)); fi; ")
              .append("echo ").append(PKG_SNAPSHOT_SENTINEL).append("$rc,$n,$b; ").toString();
    }
    private static Set<String> checkedGroup(String text,boolean allowEmpty)throws IOException{
        PkgSnapshotParse p=parsePkgSnapshot(text);
        if(!p.ended||p.exitCode!=0||p.packages.size()!=p.expectedRows||
                p.bodyBytes!=p.expectedBytes||(!allowEmpty&&p.expectedRows<PKG_SNAPSHOT_MIN_ROWS))
            throw new IOException("Incomplete package list");
        return p.packages;
    }
    // Optimizer reads only installed packages, never the -u restore catalog.
    Set<String> installedForCheck(boolean force)throws Exception{
        if(optimizerChannel.get()==null)throw new IOException("No local channel");
        String key=inventoryRoute();
        Set<String> cached=force?null:inventory.recent(key,clock());
        if(cached!=null)return cached;
        String raw=policyRead(groupCommand("")+"echo @COMPLETE").replace("\r","").trim();
        if(!raw.startsWith("@GROUP\n")||!raw.endsWith("@COMPLETE")||!key.equals(inventoryRoute()))
            throw new IOException("Package query interrupted");
        Set<String> active=checkedGroup(raw,false);
        if(!PackageInventory.usable(active,appCtx.getPackageName()))throw new IOException("Incomplete user list");
        // Distinguish a fresh read from the immutable home copy for aggregate diagnostics.
        return active;
    }
    boolean fromHome(Set<String> names){return names!=null&&inventory.recent(inventoryRoute(),clock())==names;}

    /** One transport, four independent count/size/exit validations. Old path remains the fallback. */
    private List<Set<String>> packageGroups() throws Exception {
        long start=inventory.generation();
        String route=inventoryRoute();
        StringBuilder batch=new StringBuilder();
        for(String opt:new String[]{"","-u","-s -u","-d"})batch.append(groupCommand(opt));
        List<Set<String>> list=new ArrayList<>();
        try {
            String raw=policyRead(batch.append("echo @COMPLETE").toString()).replace("\r","").trim();
            String[] parts=raw.split("@GROUP\\n",-1);
            if(parts.length!=5||!raw.endsWith("@COMPLETE"))throw new IOException("incomplete group");
            for(int i=1;i<=4;i++)list.add(checkedGroup(parts[i],i==4));
            if(!list.get(1).containsAll(list.get(0))||!list.get(1).containsAll(list.get(2))
                    ||!list.get(0).containsAll(list.get(3)))throw new IOException("sets changed");
            if(route.equals(inventoryRoute())&&PackageInventory.usable(list.get(0),appCtx.getPackageName()))
                inventory.publish(start,route,list.get(0),clock());
            return list;
        }catch(AdbClient.AuthPendingException e){throw e;}
        catch(Exception e){opDiag("group fallback "+e.getClass().getSimpleName());}
        inventory.clear();
        list.clear();
        list.add(pkgsMin(PKG_SNAPSHOT_MIN_ROWS,"--user","0"));
        list.add(pkgsMin(PKG_SNAPSHOT_MIN_ROWS,"-u","--user","0"));
        list.add(pkgsMin(PKG_SNAPSHOT_MIN_ROWS,"-s","-u","--user","0"));
        list.add(getDisabled());
        return list;
    }

    private static long clock(){return android.os.SystemClock.elapsedRealtime();}
    private final Object listGate=new Object();
    private volatile long labelEpoch, mappedEpoch=-1, countsAt;
    private volatile int archivedCount,limitedCount;
    private volatile String lastLocale="";
    private volatile java.util.concurrent.FutureTask<String> statsTask;
    private volatile long snapshotNumber;
    private final java.util.concurrent.ExecutorService meter=java.util.concurrent.Executors.newSingleThreadExecutor();
    private volatile Map<String,Integer> uidLookup=Collections.emptyMap();
    private volatile Set<String> persistentLookup=Collections.emptySet();
    private volatile long batteryAt;
    private volatile JSONObject sharedBattery;
    private final Object batteryGate=new Object();

    void invalidatePackage(String p) {
        inventory.clear();
        labelEpoch++;
        countsAt=0;
        if(p==null)return;
        synchronized(uninstalledLauncherCache){uninstalledLauncherCache.remove(p);}
        synchronized(uninstalledApkCache){uninstalledApkCache.remove(p);}
    }
    private JSONObject batterySample() throws Exception{
        synchronized(batteryGate){
            if(sharedBattery==null||clock()-batteryAt>8000){
                sharedBattery=getBattery();batteryAt=clock();
            }
            return sharedBattery;
        }
    }
    private static final class Meter {
        long ms;
        AppOpsPower.UidFreqSnap snap;
        PssInfo data;
    }
    private final Object meterGate=new Object();
    private java.util.concurrent.FutureTask<Meter> running;
    private java.util.concurrent.FutureTask<Meter> beginMeter(){
        synchronized(meterGate){
            if(running==null||running.isDone()){
                running=new java.util.concurrent.FutureTask<Meter>(new java.util.concurrent.Callable<Meter>(){public Meter call() throws Exception{
                    long t=clock();
                    Meter m=new Meter();
                    m.snap=AppOpsPower.readUidTimeInState(AdbService.this);
                    m.data=getPss();
                    m.ms=clock()-t;
                    return m;
                }});
                meter.execute(running);
            }
            return running;
        }
    }
    String stats(String token){
        try{
            java.util.concurrent.FutureTask<String> task=statsTask;
            if(task!=null && String.valueOf(snapshotNumber).equals(token))
                return task.get(70,java.util.concurrent.TimeUnit.SECONDS);
        }catch(Exception e){opDiag("metrics failed "+e.getClass().getSimpleName());}
        return "{\"ok\":false}";
    }
    private String metrics(long id,long started,long first,long pkgTime,long checkTime,
                           List<String> packages,java.util.concurrent.FutureTask<Meter> pending) throws Exception{
        if(id!=snapshotNumber)return "{}";
        Meter measured;
        try{measured=pending.get();}catch(Exception failure){measured=new Meter();}
        if(measured.data==null)measured.data=new PssInfo();
        PssInfo pssInfo=measured.data;
        boolean memoryOk=!pssInfo.pss.isEmpty();
        AppOpsPower.UidFreqSnap uidSnap0=measured.snap;
        Map<String, Long> pss=pssInfo.pss;
        Map<String,Integer> wakeups=getWakeups();
        boolean withPss=memoryOk;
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
                Map<String, Integer> pkgToUid=uidLookup;
                AppOpsPower.CpuPowerModel model = AppOpsPower.getCpuPowerModel(this);
                JSONObject livePower = AppOpsPower.readLivePower(appCtx);
                appPowerW = AppOpsPower.estimateAppPowerWatts(
                        uidSnap0, uidSnap1, deltaCpuMsByPkg, statDtMs, pkgToUid, model, livePower);
            } catch (Throwable ignored) { }
        }
        JSONObject out=new JSONObject(),patches=new JSONObject();
        for(String pkg:packages){
            if(!pss.containsKey(pkg)&&!procCnt.containsKey(pkg)&&!wakeups.containsKey(pkg)&&!appPowerW.containsKey(pkg)&&!white.contains(pkg))continue;
            JSONObject a=new JSONObject();
            a.put("white",white.contains(pkg));
                Long v = pss.get(pkg);
                a.put("pss", v == null ? 0 : v);
                Long cpu = pssInfo.cpuMs.get(pkg);
                a.put("cpu_ms", cpu == null ? 0 : cpu.longValue());
                Double pw = appPowerW.get(pkg);
                if (pw != null && pw.doubleValue() > 0.0) a.put("power_w", pw.doubleValue());
                Integer wk = wakeups.get(pkg);
                a.put("wakeups", wk == null ? 0 : wk.intValue());
                a.put("active", pssInfo.active.contains(pkg));
                Integer pc = procCnt.get(pkg);
                if (pc != null && pc.intValue() > 0) a.put("procs", pc.intValue());
            patches.put(pkg,a);
        }
        long b0=clock();
        try{out.put("battery",batterySample());}catch(Exception ignored){}
        try{putMem(out);}catch(Exception ignored){}
        try{modeFields(out,powerRead(false));compatibilityFields(out);}catch(Exception ignored){}
        long end=clock();
        String timing="list chan="+currentChannelName()+" apps="+packages.size()+" pss="+measured.ms+
            " packages="+pkgTime+" restrict="+checkTime+" battery="+(end-b0)+" base="+first+" subtotal="+(end-started)+"ms";
        Log.i(TAG,timing);opDiag(timing);
        return out.put("ok",true).put("snapshot",id).put("with_pss",memoryOk)
           .put("stats",patches).put("sampleAt",System.currentTimeMillis()).put("cost",end-started).toString();
    }
    private String buildList(long waitMs) throws Exception {
        final long startMs = android.os.SystemClock.elapsedRealtime();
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
            if(keys.isEmpty()){locIndexReady=false;locIndexAt=0L;}
        } catch (Throwable ignored) {locIndexReady=false;locIndexAt=0L;}

        final long id=++snapshotNumber;
        final java.util.concurrent.FutureTask<Meter> pending=beginMeter();

        List<Set<String>> group=packageGroups();
        Set<String> active=group.get(0),all=group.get(1),system=group.get(2),disabled=group.get(3);
        Set<String> suspended = getSuspended();
        long pkgMs = android.os.SystemClock.elapsedRealtime();
        long r0 = android.os.SystemClock.elapsedRealtime();
        RestrictionPolicy.Index policies=policy().index();
        Set<String> restricted=policies.found;
        long r1 = android.os.SystemClock.elapsedRealtime();
        Map<String, String> labels = labelMap(all.size());
        long mappedAt=clock();
        Map<String,String> restrictionHints=RestrictionPolicy.restrictionHints(uidLookup);

        // 对 pm uninstall --user 0 的系统应用补查 LAUNCHER 入口与系统 APK 路径（PackageManager 会跳过它们）
        Set<String> uninstalledSys = new HashSet<String>();
        for (String p : all) {
            if (!active.contains(p) && !disabled.contains(p)) uninstalledSys.add(p);
        }
        synchronized(uninstalledLauncherCache){
            for(String p:uninstalledLauncherCache.keySet())
                if(labels.containsKey(p)||getUninstalledApkPath(p)==null)uninstalledSys.remove(p);
        }
        archivedHints(uninstalledSys,labels,lastLocale);


        List<JSONObject> apps = new ArrayList<JSONObject>();
        List<String> sortedPkgs = new ArrayList<String>(all);
        Collections.sort(sortedPkgs);
        // 把自己排除掉：在列表里对着自己点「归档」会直接把本应用冻结，界面立刻打不开，
        // 只能回电脑用 adb shell pm enable 救回来 —— 这种误操作不值得给机会。
        String selfPkg = appCtx == null ? null : appCtx.getPackageName();

        Set<String> tempAwake = ArchiveShortcut.tempAwakePackages(appCtx);
        PkgSafety.ensureLoaded(appCtx);
        long rulesAt=clock();

        for (String pkg : sortedPkgs) {
            if (pkg.equals(selfPkg)) continue;
            JSONObject a = new JSONObject();
            try {
                Long vc = verCache.get(pkg);
                if (vc != null) a.put("ver", vc.longValue());
                String label = labels.get(pkg);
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
                if(restrictionHints.containsKey(pkg))a.put("restrictionGuard",restrictionHints.get(pkg));
                if(restrictionHints.containsKey(pkg)&&RestrictionPolicy.packageCandidate(pkg))
                    a.put("canLimitPackage",true);
                a.put("restricted", restricted.contains(pkg));
                String tag=policies.tags.get(pkg);
                if(tag!=null)a.put("policy",tag);
                else if(!policies.complete)a.put("policy","unknown");
                if(policies.managed.contains(pkg))a.put("managed",true);
                // 只有当前未归档且桌面能放图标的才显示「定位」按钮；纯服务类应用没有启动入口
                boolean inShortcutable = shortcutableSet != null && shortcutableSet.contains(pkg);
                a.put("launcher", !isFrozen && inShortcutable);
                // 含已归档应用（含系统 uninstall --user 0）在内，凡桌面上原本有图标的软件才允许「建标」
                boolean hasIcon = inShortcutable || isUninstalledLaunchable(pkg);
                a.put("has_icon", hasIcon);
                // 桌面索引里没有这个名字 = 桌面上没有它的图标，定位必然失败 → 不显示按钮
                a.put("in_index",locIndexKeys!=null&&(locIndexKeys.contains(label)||locIndexKeys.contains(pkg)));
                a.put("idx_ready", locIndexReady);
                // 系统包安全等级码（u=红线 / e=谨慎 / a=进阶 / r=推荐），未命中不写字段省体积
                String safeLvl = PkgSafety.levelOf(appCtx, pkg);
                if (!safeLvl.isEmpty()) a.put("safe", safeLvl);
                Integer uid=uidLookup.get(pkg);
                if(OptimizationRules.archiveProtected(pkg,safeLvl,uid==null?10000:uid,persistentLookup.contains(pkg)))
                    a.put("archiveProtected",true);
            } catch (Exception ignored) { }
            apps.add(a);
        }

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
            out.put("with_pss",false).put("snapshot",id);
            archivedCount=frozen;limitedCount=restrictedCount;countsAt=clock();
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
            out.put("boot_recover_quiet", WifiAdbGate.quiet(appCtx));
            out.put("boot_recover_os_bug", AdbAutoRecover.hasAndroid1112TrustBug());
            out.put("a11y_ready", A11yService.ready());
            out.put("a11y_enabled", A11yService.configured(appCtx));
            out.put("idx_at", locIndexAt);
            out.put("idx_partial", locIndexPage > 1);
            // 「系统频繁取消性能模式」的暂停状态：前端据此弹一次说明
            try {
                android.content.SharedPreferences sp = appCtx.getSharedPreferences("app", 0);
                boolean paused = supportsModes() && sp.getBoolean("perfPaused", false);
                out.put("perf_paused", paused);
                if (paused) out.put("perf_reverts", sp.getString("perfReverts", ""));
            } catch (Throwable ignored) { }
        }catch(Exception e){throw e;}
        final long first=clock()-startMs;
        out.put("baseMs",first);
        sortedPkgs.remove(selfPkg);
        nameJob=namePlan.pending()>0||!uninstalledSys.isEmpty()?new NameJob(sortedPkgs,uninstalledSys):null;
        out.put("pendingNames",nameJob!=null);
        java.util.concurrent.FutureTask<String> task=new java.util.concurrent.FutureTask<>(
            new java.util.concurrent.Callable<String>(){public String call() throws Exception{return metrics(id,startMs,first,pkgMs-startMs,r1-r0,sortedPkgs,pending);}});
        statsTask=task;
        meter.execute(task);
        String timing="base ready id="+id+" apps="+apps.size()+" ms="+first+" wait="+waitMs+
            " packages="+(pkgMs-startMs)+" policy="+(r1-r0)+" metadata="+(mappedAt-r1)+
            " rules="+(rulesAt-mappedAt)+" rows="+(first+startMs-rulesAt)+
            " hits="+namePlan.hits+" missing="+namePlan.pending()+" archived="+uninstalledSys.size()+
            " pmRows="+verCache.size()+" launcherRows="+(shortcutableSet==null?0:shortcutableSet.size());
        opDiag(timing);Log.i(TAG,timing);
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
            out.put("boot_recover_quiet", WifiAdbGate.quiet(appCtx));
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
        inventory.clear();
        countsAt=0;
        String st = state();
        JSONObject out = new JSONObject();
        JSONArray fail = new JSONArray();
        int ok = 0;
        List<String> items = new ArrayList<String>();
        Set<String> resetAllowed = new HashSet<String>();
        Set<String> packageOnly=new HashSet<String>();
        try {
            JSONArray in;
            if ("restrict".equals(action)&&pkgsJson.trim().startsWith("{")){
                JSONObject request=new JSONObject(pkgsJson);
                in=request.getJSONArray("pkgs");
                JSONArray scoped=request.getJSONArray("packageOnly");
                for(int i=0;i<scoped.length();i++){
                    String pkg=scoped.getString(i);
                    if(!RestrictionPolicy.packageCandidate(pkg))throw new IllegalArgumentException();
                    packageOnly.add(pkg);
                }
            }else if ("unrestrict".equals(action) && pkgsJson.trim().startsWith("{")) {
                JSONObject actionData=new JSONObject(pkgsJson);
                in=actionData.getJSONArray("pkgs");
                JSONArray defaults=actionData.getJSONArray("defaults");
                for(int i=0;i<defaults.length();i++)resetAllowed.add(defaults.getString(i));
            } else in=new JSONArray(pkgsJson);
            for (int i=0;i<in.length();i++)items.add(in.getString(i));
            if(!items.containsAll(resetAllowed)||!items.containsAll(packageOnly))items.clear();
        } catch (Exception invalidBatch) {items.clear();}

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

        // Restore uses bulk snapshots. Archive always verifies the live package before each tier.
        Set<String> active = null, disabled = null, suspended = null;
        if ("unfreeze".equals(action)) {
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
        JSONObject results=new JSONObject();
        for (String p : new java.util.LinkedHashSet<String>(items)) {
            boolean done;
            if ("restrict".equals(action)||"unrestrict".equals(action)) {
                JSONObject r=packageOnly.contains(p)?policy().manualPackage(p):policy().change(p,"unrestrict".equals(action),resetAllowed.contains(p));
                done=r.optBoolean("ok");
                try{results.put(p,r);}catch(Exception ignored){}
            } else done = doOne(p, action, active, disabled, suspended);
            verdicts.put(p, Boolean.valueOf(done));
            if (done) {
                ok++;
                // 成功后记一条历史；上限为 0 时 OpHistory 内部会直接跳过
                OpHistory.record(appCtx, p, action);
            } else fail.put(p);
        }
        inventory.clear();
        countsAt=0;
        if ("freeze".equals(action) || "unfreeze".equals(action)) {
            logArchivePostState(action, items, verdicts);
        }
        try {
            out.put("results",results);
            out.put("ok",ok);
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
     *   L2/L3: eligible factory apps only, retain data for user 0 and verify the system image.
     *   L4: stop and suspend. A lost reply must not trigger another write.
     */
    private synchronized boolean freezeOne(String p, String preferredMode, boolean logSteps)
            throws Exception {
        final boolean check=optimizerChannel.get()!=null;
        if(check&&preferredMode!=null)return false;
        if (p == null || p.isEmpty() || !p.matches("[a-zA-Z0-9._]+")) return false;
        if (appCtx != null && p.equals(appCtx.getPackageName())) {
            Log.w(TAG, "拒绝归档本应用: " + p);
            return false;
        }

        // Recheck at the shared entry point, including restores and shortcut re-archive.
        if(appCtx==null)return false;
        try{
            android.content.pm.ApplicationInfo ai=appCtx.getPackageManager().getApplicationInfo(p,0);
            PkgSafety.ensureLoaded(appCtx);
            if(OptimizationRules.archiveProtected(p,PkgSafety.levelOf(appCtx,p),ai.uid,
                    (ai.flags&android.content.pm.ApplicationInfo.FLAG_PERSISTENT)!=0))return false;
        }catch(Exception unknown){return false;}

        // 快捷方式退台重归档：原归档就是 L4 暂停，直接重新暂停，不误升级为卸载
        if (ArchiveShortcut.MODE_SUSPEND.equals(preferredMode)) {
            return trySuspendL4(p, logSteps);
        }

        // L1: pm disable-user --user 0 <pkg>（保留 APK 与用户数据）
        if(check&&!allowCheckArchive(p))return false;
        String c1 = "pm disable-user --user 0 " + p;
        ShellDiag d1 = shDiag(c1, 30000, false);
        boolean ok1=archiveListed(p,"-d");
        if(!ok1&&!archiveListed(p,"-e"))throw new IOException("Indeterminate disable result");
        if (logSteps) logArchiveCmd("freeze", p, "disable-user", c1, d1, ok1);
        if (ok1) {
            recordArchiveTier(p, ArchiveShortcut.MODE_DISABLE);
            if (logSteps) logArchiveResult("freeze", p, true, "disable-user");
            return true;
        }

        if(factorySystemPackage(p)){
            if(!rememberArchiveState(p))return false;
            if (tryUninstallUser0L2(p, logSteps)) return true;
            if (tryBinderDeleteL3(p, logSteps)) return true;
            archiveBaseline().edit().remove(p).commit();
        }

        // L4: 全系统通用兜底（停止进程 + 暂停应用）
        return trySuspendL4(p, logSteps);
    }

    private boolean tryUninstallUser0L2(String p, boolean logSteps) throws Exception {
        if(!factorySystemPackage(p)||optimizerChannel.get()!=null&&!allowCheckArchive(p))return false;
        String c2 = "pm uninstall -k --user 0 " + p;
        ShellDiag d2 = shDiag(c2, 30000, false);
        boolean ok2=removedForUser(p);
        if (logSteps) logArchiveCmd("freeze", p, "uninstall-user0", c2, d2, ok2);
        if (ok2) {
            recordArchiveTier(p, ArchiveShortcut.MODE_UNINSTALL);
            if (logSteps) logArchiveResult("freeze", p, true, "uninstall-user0");
            return true;
        }
        return false;
    }

    private boolean tryBinderDeleteL3(String p, boolean logSteps) throws Exception {
        boolean check=optimizerChannel.get()!=null;
        if(!factorySystemPackage(p))return false;
        String apkPath = resolveSelfApkPath();
        if (apkPath == null) {
            Log.w(TAG, "L3 Binder 卸载跳过：未找到本应用 APK 路径 pkg=" + p);
            return false;
        }
        String c3 = "CLASSPATH='" + apkPath + "' app_process / "
                + BinderUninstaller.class.getName() + " " + p + " 5 0"; // retain user data

        if(check&&!allowCheckArchive(p))return false;
        ShellDiag d3 = shDiag(c3, 30000, false);
        boolean ok3=removedForUser(p);
        if(!ok3&&!d3.combined.contains("BINDER_DELETE_FAIL"))throw new IOException("Unconfirmed Binder result");
        if (logSteps) logArchiveCmd("freeze", p, "binder-delete", c3, d3, ok3);
        if (ok3) {
            recordArchiveTier(p, ArchiveShortcut.MODE_BINDER);
            if (logSteps) logArchiveResult("freeze", p, true, "binder-delete");
            return true;
        }
        return false;
    }

    private boolean trySuspendL4(String p, boolean logSteps) throws Exception {
        if(optimizerChannel.get()!=null&&!allowCheckArchive(p))return false;
        String c4 = "am force-stop " + p + " ; cmd package suspend --user 0 " + p;
        ShellDiag d4 = shDiag(c4, 30000, false);
        String snapshot=archiveRead("dumpsys package "+p+" | grep 'User 0:'");
        boolean ok4=false;
        for(String record:snapshot.split("\n"))if(record.contains("installed=true")&&record.contains("suspended=true"))ok4=true;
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
                          Set<String> suspended) {
        try {
            if ("freeze".equals(action)) {
                return freezeOne(p,null,true);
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
                    if(!finishArchiveRestore(p))return false;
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
                if(allOk && wasUninstalled && !isPkgInstalledForUser0(p))allOk=false;
                if(allOk)allOk=finishArchiveRestore(p);
                if (allOk) clearArchiveTier(p);
                logArchiveResult("unfreeze", p, allOk, path.toString());
                return allOk;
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

    public void close() {
        // 每条命令独立连接，无需在此释放
    }
}
