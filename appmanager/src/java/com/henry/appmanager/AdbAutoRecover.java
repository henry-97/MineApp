package com.henry.appmanager;

import android.app.KeyguardManager;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Build;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.Log;
import android.view.accessibility.AccessibilityNodeInfo;

import org.json.JSONObject;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 手机重启后自动恢复本地 ADB 持久端口（默认 5555）：
 *
 * 完整链路（经 HyperOS Android 15 与原生 Android 17 实测验证）：
 *   1. 在已有任意 shell 通道时，MineApp 自动为自身执行一次：
 *        pm grant <pkg> android.permission.WRITE_SECURE_SETTINGS
 *      该授权写入系统持久化记录，重启与覆盖升级均不丢失；
 *   2. 需曾完成一次本机无线 ADB 配对（files/pair/adb_key.der 公钥已在系统 adb_keys 中）；
 *   3. 手机重启后，BootReceiver 通过 JobScheduler 登记「连接任意 WLAN（不要求外网连通）」任务；
 *   4. 连上任意已信任 WLAN 时（或用户打开 App 触发 conn() 兜底时）：
 *        确保 adb_enabled=1 → 临时写 adb_wifi_enabled=1 → mDNS 发现 TLS 端口
 *        → 用本机配对证书发送协议级 tcpip:<port> → 验证 127.0.0.1:<port> 静默认证通过
 *        → 立即把 adb_wifi_enabled 还原为 0（adb_enabled=1 保证 stopAdbd 不会停掉 5555）。
 *
 * 此后即便立刻关闭 Wi-Fi，127.0.0.1:<port> 也会持续有效直到下次手机重启。
 */
final class AdbAutoRecover {

    private static final String TAG = "AdbAutoRecover";
    private static final String PERM_WSS = "android.permission.WRITE_SECURE_SETTINGS";
    private static final String KEY_ENABLED = "adb_boot_recover";
    private static final String KEY_STATUS = "adb_recover_status";
    private static final String KEY_MSG = "adb_recover_msg";
    private static final String KEY_AT = "adb_recover_at";
    private static final String KEY_TRUSTED_BSSIDS = "adb_trusted_bssids";
    private static final String KEY_HIST = "adb_recover_hist";
    private static final int MAX_TRUSTED_BSSIDS = 16;
    private static final int MAX_HIST_LINES = 24;
    private static final int JOB_ID = 55551;
    private static final long AUTO_COOLDOWN_MS = 8000L;
    /** 手动点「立即恢复」触发系统授权框时，等待用户点击「允许」的最长时间 */
    private static final long MANUAL_ALLOW_WAIT_MS = 25000L;
    /** 自动触发系统授权框后，后台轻量监听用户点「允许」的最长时间（覆盖重启后延迟解锁再点允许） */
    private static final long WATCH_ALLOW_MS = 90000L;
    /** 触发过系统弹窗后 10 分钟内若无线通道成功升级 5555，自动回收残留的 adb_wifi_enabled=1 */
    private static final long PROMPT_CLEANUP_WINDOW_MS = 10 * 60_000L;

    private static final Pattern MAC_RE =
            Pattern.compile("(?i)\\b([0-9a-f]{2}(?::[0-9a-f]{2}){5})\\b");
    private static final Pattern WIFI_INFO_BSSID_RE =
            Pattern.compile("(?i)(?:WifiInfo:|mWifiInfo)[^\\n]*?BSSID:\\s*([0-9a-f]{2}(?::[0-9a-f]{2}){5})");

    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);
    private static final AtomicLong WATCH_GEN = new AtomicLong(0L);
    private static final AtomicInteger HOST_PAUSE_SEQ = new AtomicInteger(0);
    private static final AtomicInteger HOST_RESUME_SEQ = new AtomicInteger(0);
    private static final Object HIST_LOCK = new Object();
    private static volatile boolean hostResumed = false;
    private static volatile long lastHostResumeAt = 0L;
    private static volatile long lastAutoAttemptAt = 0L;
    private static volatile long lastPromptedAt = 0L;
    private static volatile long lastPermGrantTryAt = 0L;
    private static volatile long lastTrustSyncAt = 0L;

    private AdbAutoRecover() { }

    /** 仅 Android 11 (API 30) 及以上具备系统无线调试（_adb-tls-connect）。 */
    static boolean supported() {
        return Build.VERSION.SDK_INT >= 30;
    }

    /**
     * Android 11 / 12 / 12L (API 30-32) 原生 AOSP AdbDebuggingManager.getTrustedNetworks()
     * 存在 XML 解析 Bug（Bug 236299256，提交 efb8194 在 Android 13 才修复）：
     * 每次重启后都会丢弃 adb_temp_keys.xml 里的 <wifiAP> 信任记录，导致同 Wi-Fi 每次重启必弹窗一次。
     */
    static boolean hasAndroid1112TrustBug() {
        return Build.VERSION.SDK_INT >= 30 && Build.VERSION.SDK_INT <= 32;
    }

    static void onHostPaused() {
        hostResumed = false;
        HOST_PAUSE_SEQ.incrementAndGet();
    }

    static void onHostResumed() {
        hostResumed = true;
        lastHostResumeAt = System.currentTimeMillis();
        HOST_RESUME_SEQ.incrementAndGet();
    }

    private static String untrustedMsg() {
        if (hasAndroid1112TrustBug()) {
            return "系统可能未保留 WLAN 信任。请仅在可信网络上确认。";
        }
        return "系统未保持无线调试开启。请核对网络并在系统弹窗中确认，弹窗已关闭时可手动重试。";
    }

    static boolean isEnabled(Context ctx) {
        if (!supported() || ctx == null) return false;
        try {
            return ctx.getSharedPreferences("app", 0).getBoolean(KEY_ENABLED, true);
        } catch (Throwable ignored) {
            return true;
        }
    }

    static void setEnabled(Context ctx, boolean on) {
        if (ctx == null) return;
        Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        try {
            app.getSharedPreferences("app", 0).edit().putBoolean(KEY_ENABLED, on).commit();
        } catch (Throwable ignored) { }
        if (!on) {
            WATCH_GEN.incrementAndGet();
            cancelScheduled(app);
        }
    }

    static boolean hasWriteSecureSettings(Context ctx) {
        if (ctx == null) return false;
        try {
            return ctx.checkSelfPermission(PERM_WSS) == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static final String PHASE="pairPhase709", VERIFIED="tlsVerified709", EXCHANGE="paired709";
    private static volatile long pairStarted;
    static boolean devAvailable(Context ctx){
        try{return Settings.Global.getInt(ctx.getContentResolver(),Settings.Global.DEVELOPMENT_SETTINGS_ENABLED,1)==1;}
        catch(Exception unavailable){return true;}
    }
    private static final java.util.concurrent.atomic.AtomicBoolean CHECK=new java.util.concurrent.atomic.AtomicBoolean();

    static void pairPhase(Context c,String phase) {
        if(c==null)return;
        if("pairing".equals(phase))pairStarted=android.os.SystemClock.elapsedRealtime();

        android.content.SharedPreferences.Editor ed=c.getSharedPreferences("app",0).edit()
                .putString(PHASE,phase).putLong("pairEvent709",System.currentTimeMillis());
        if("discovering".equals(phase)){
            ed.putBoolean(EXCHANGE,true).putBoolean("adb_pair_ok",true).putLong(VERIFIED,0L);
        }
        if("verified".equals(phase))ed.putBoolean(EXCHANGE,true).putBoolean("adb_pair_ok",true)
              .putLong(VERIFIED,System.currentTimeMillis());
        ed.apply();
        Log.i(TAG,"pair stage="+phase);
    }
    static boolean hasFile(Context c){
        return c!=null && new File(c.getFilesDir(),"pair/adb_key.der").isFile();
    }
    static boolean hasPairKey(Context ctx){
        if(ctx==null||!hasFile(ctx))return false;
        android.content.SharedPreferences sp=ctx.getSharedPreferences("app",0);
        if(sp.contains(EXCHANGE))return sp.getBoolean(EXCHANGE,false);
        // A legacy key alone may come from an aborted exchange. Require a recorded success.
        return sp.getBoolean("adb_pair_ok",false);
    }

    static boolean verifyWithBackoff(Context ctx,int port){
        if(verifyTls(ctx,port))return true;
        // The new pairing can finish before adbd has reloaded its trust database.
        for(int delay:new int[]{950,1800}){
            if("revoked".equals(ctx.getSharedPreferences("app",0).getString(PHASE,"")))break;
            if(!AdbService.isWifiConnected(ctx))break;
            pairPhase(ctx,"checking");
            sleepQuiet(delay);
            if(Thread.currentThread().isInterrupted())break;
            if(verifyTls(ctx,port))return true;
        }
        return false;
    }
    static boolean verifyTls(Context ctx,int port){
        if(port<AdbService.PORT_MIN||port>AdbService.PORT_MAX||!hasFile(ctx))return false;
        AdbClient client=new AdbClient(new AdbClient.Log(){
            @Override public void line(String msg){}
        });
        try{
            client.connectTls(new File(ctx.getFilesDir(),"pair"),"127.0.0.1",port);
            pairPhase(ctx,"verified");
            return true;
        }catch(Exception e){
            String reason="retry"; Log.i(TAG,"TLS check "+e.getClass().getSimpleName());
            for(Throwable t=e;t!=null;t=t.getCause()){
                String msg=String.valueOf(t.getMessage()).toLowerCase(java.util.Locale.ROOT);
                if(t instanceof javax.net.ssl.SSLHandshakeException &&
                  (msg.contains("certificate revoked")||msg.contains("certificate_revoked")))reason="revoked";
            }
            if("revoked".equals(reason))ctx.getSharedPreferences("app",0).edit()
                .putBoolean(EXCHANGE,false).putBoolean("adb_pair_ok",false).apply();
            pairPhase(ctx,reason);
            return false;
        }finally{client.close();}
    }
    static JSONObject health(Context ctx,AdbService svc,boolean test) throws Exception{
        boolean wireless=false;
        try{wireless=Settings.Global.getInt(ctx.getContentResolver(),"adb_wifi_enabled",0)==1;}catch(Exception ignored){}
        String probe="idle";
        if(test && CHECK.compareAndSet(false,true)){
            try{
                if(!hasFile(ctx))probe="no_pair";
                else if(!AdbService.isWifiConnected(ctx))probe="waiting_wifi";
                else if(!wireless)probe="wireless_off";
                else{
                    int port=svc.discoverFreshWirelessPort(6000);
                    if(port<=0)probe="mdns_timeout";
                    else probe=verifyWithBackoff(ctx,port)?"verified":"retry";
                }
            }finally{CHECK.set(false);}
        }
        JSONObject o=stateJson(ctx,svc);
        android.content.SharedPreferences sp=ctx.getSharedPreferences("app",0);
        String phase=sp.getString(PHASE,"");
        if(("pairing".equals(phase)||"discovering".equals(phase)||"checking".equals(phase))&&
              (pairStarted==0||android.os.SystemClock.elapsedRealtime()-pairStarted>160000L))phase="retry";
        o.remove("msg");o.remove("tcpPort");
        boolean dev=devAvailable(ctx);
        if(!dev && svc!=null && svc.isLive() && Looper.myLooper()!=Looper.getMainLooper()){
            try{dev="1".equals(svc.shellQuick("settings get global development_settings_enabled",2000).trim());}catch(Exception ignored){}
        }
        o.put("dev",dev);
        o.put("phase",phase).put("probe",probe).put("wireless",wireless).put("pairActive",AutoPair.busy())
         .put("verifiedAt",sp.getLong(VERIFIED,0L)).put("lastAt",sp.getLong(KEY_AT,0L))
         .put("hasFile",hasFile(ctx)).put("edition",BuildCfg.IS_MULTI?"multi":"main")
         .put("sdk",Build.VERSION.SDK_INT).put("version",BuildCfg.APP_VERSION)
         .put("recovering",RUNNING.get()).put("checking",CHECK.get());
        return o;
    }

    /** 已配对无线调试密钥且持有 WRITE_SECURE_SETTINGS，具备重启后自动恢复条件。 */
    static boolean isReady(Context ctx) {
        return supported() && hasPairKey(ctx) && hasWriteSecureSettings(ctx);
    }

    static String lastStatus(Context ctx) {
        if (ctx == null) return "";
        try {
            return ctx.getSharedPreferences("app", 0).getString(KEY_STATUS, "");
        } catch (Throwable ignored) {
            return "";
        }
    }

    static String lastMsg(Context ctx) {
        if (ctx == null) return "";
        try {
            return ctx.getSharedPreferences("app", 0).getString(KEY_MSG, "");
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static void recordState(Context ctx, String status, String msg) {
        if (ctx == null) return;
        try {
            ctx.getSharedPreferences("app", 0).edit()
                    .putString(KEY_STATUS, status == null ? "" : status)
                    .putString(KEY_MSG, msg == null ? "" : msg)
                    .putLong(KEY_AT, System.currentTimeMillis())
                    .apply();
        } catch (Throwable ignored) { }
    }

    /**
     * 当已有可用 shell 通道时，静默为自身授予 WRITE_SECURE_SETTINGS（幂等，已授权则零开销返回）。
     * 必须在后台线程调用。
     */
    private static final AtomicBoolean granting=new AtomicBoolean();
    private static volatile long grantRetryAt;
    private static volatile String grantResult="none";
    private static volatile int grantExit=-1;
    static boolean ensurePermission(Context ctx,AdbService svc){
        return "granted".equals(requestPermission(ctx,svc,false));
    }
    static String requestPermission(Context ctx,AdbService svc,boolean manual){
        if(ctx==null||!supported())return "unsupported";
        Context app=ctx.getApplicationContext()!=null?ctx.getApplicationContext():ctx;
        if(hasWriteSecureSettings(app))return "granted";
        if(svc==null)return "offline";
        if(!manual&&(!isEnabled(app)||android.os.SystemClock.elapsedRealtime()<grantRetryAt))return "deferred";
        if(!granting.compareAndSet(false,true))return "busy";
        try{
            if(hasWriteSecureSettings(app))return "granted";
            if(!manual&&android.os.SystemClock.elapsedRealtime()<grantRetryAt)return "deferred";
            String why="unconfirmed";
            grantExit=-1;
            try{
                AdbService.ShellDiag result=svc.shDiag("pm grant "+app.getPackageName()+" "+PERM_WSS,5000,false);
                grantExit=result.exitCode;
                String raw=result.combined.toLowerCase(Locale.ROOT);
                if(raw.contains("unknown package")||raw.contains("not requested"))why="package";
                else if(raw.contains("securityexception")||raw.contains("permission denial")||
                    raw.contains("denied")||raw.contains("not allowed")||raw.contains("not a changeable"))why="denied";
                else if(grantExit>0||raw.contains("error:")||raw.contains("exception"))why="failed";
            }catch(AdbClient.AuthPendingException e){why="untrusted";}
            catch(java.net.SocketTimeoutException e){why="timeout";}
            catch(Exception e){why="transport";}
            for(int i=0;i<3&&!hasWriteSecureSettings(app);i++)sleepQuiet(200);
            if(hasWriteSecureSettings(app))why="granted";
            grantResult=why;
            grantRetryAt="granted".equals(why)?0L:android.os.SystemClock.elapsedRealtime()+60000L;
            Log.i(TAG,"WRITE_SECURE_SETTINGS manual="+manual+" rc="+grantExit+" result="+why);
            return why;
        }finally{granting.set(false);}
    }

    /** 异步尝试补授 WRITE_SECURE_SETTINGS（带 15 秒退避，避免频繁跑 pm grant）。 */
    static void ensurePermissionAsync(final Context ctx) {
        if (!supported() || ctx == null) return;
        final Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        final boolean alreadyGranted = hasWriteSecureSettings(app);
        long now = System.currentTimeMillis();
        if (alreadyGranted) {
            if (now - lastTrustSyncAt >= 60000L && AdbService.isWifiConnected(app)) {
                syncTrustedWifiAsync(app, null, false);
            }
            return;
        }
        if (now - lastPermGrantTryAt < 15000L) return;
        lastPermGrantTryAt = now;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    AdbService svc = AdbService.shared(app, new AdbClient.Log() {
                        @Override public void line(String msg) { }
                    });
                    if ("ok".equals(svc.state())) {
                        ensurePermission(app, svc);
                        syncTrustedWifiAsync(app, svc, false);
                    }
                } catch (Throwable ignored) { }
            }
        }, "adb-wss-grant").start();
    }

    static boolean wasRecentlyPrompted() {
        long at = lastPromptedAt;
        return at > 0L && (System.currentTimeMillis() - at) < PROMPT_CLEANUP_WINDOW_MS;
    }

    /** 无线调试成功升级为持久 tcpip:5555 后的收尾：记录当前已授权 BSSID，并回收由本应用触发残留的 adb_wifi_enabled=1。 */
    static void onWirelessPromoted(Context ctx, AdbService svc) {
        if (!supported() || ctx == null) return;
        Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        syncTrustedWifiAsync(app, svc, true);
        if (!RUNNING.get() && wasRecentlyPrompted() && hasWriteSecureSettings(app)) {
            try {
                ContentResolver cr = app.getContentResolver();
                if (Settings.Global.getInt(cr, "adb_wifi_enabled", 0) == 1) {
                    if (Settings.Global.getInt(cr, Settings.Global.ADB_ENABLED, 0) != 1) {
                        Settings.Global.putInt(cr, Settings.Global.ADB_ENABLED, 1);
                    }
                    Settings.Global.putInt(cr, "adb_wifi_enabled", 0);
                    lastPromptedAt = 0L;
                    appendHistory(app, "promote", "wifi_closed", "recycled dangling adb_wifi_enabled=1");
                    Log.i(TAG, "无线升级 tcpip 完成后已自动回收残留的 adb_wifi_enabled=0");
                }
            } catch (Throwable ignored) { }
        }
    }

    static boolean isValidMac(String mac) {
        if (mac == null) return false;
        String m = mac.trim().toLowerCase(Locale.ROOT);
        if (m.length() != 17) return false;
        if ("00:00:00:00:00:00".equals(m) || "02:00:00:00:00:00".equals(m)
                || "ff:ff:ff:ff:ff:ff".equals(m)) return false;
        for (int i = 0; i < 17; i++) {
            char c = m.charAt(i);
            if (i % 3 == 2) {
                if (c != ':') return false;
            } else {
                boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f');
                if (!hex) return false;
            }
        }
        return true;
    }

    static String maskMac(String mac) {
        if (!isValidMac(mac)) return "";
        String m = mac.trim().toLowerCase(Locale.ROOT);
        return m.substring(0, 8) + ":**:**:**";
    }

    static Set<String> getTrustedBssids(Context ctx) {
        LinkedHashSet<String> set = new LinkedHashSet<String>();
        if (ctx == null) return set;
        try {
            String raw = ctx.getSharedPreferences("app", 0).getString(KEY_TRUSTED_BSSIDS, "");
            if (raw != null && !raw.isEmpty()) {
                String[] parts = raw.split(",");
                for (String p : parts) {
                    String m = p.trim().toLowerCase(Locale.ROOT);
                    if (isValidMac(m)) set.add(m);
                }
            }
        } catch (Throwable ignored) { }
        return set;
    }

    static void rememberTrustedBssid(Context ctx, String bssid) {
        if (ctx == null || !isValidMac(bssid)) return;
        String m = bssid.trim().toLowerCase(Locale.ROOT);
        Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        synchronized (HIST_LOCK) {
            LinkedHashSet<String> set = new LinkedHashSet<String>(getTrustedBssids(app));
            set.remove(m);
            set.add(m);
            while (set.size() > MAX_TRUSTED_BSSIDS) {
                String first = set.iterator().next();
                set.remove(first);
            }
            StringBuilder sb = new StringBuilder();
            for (String item : set) {
                if (sb.length() > 0) sb.append(',');
                sb.append(item);
            }
            try {
                app.getSharedPreferences("app", 0).edit()
                        .putString(KEY_TRUSTED_BSSIDS, sb.toString()).apply();
            } catch (Throwable ignored) { }
        }
    }

    /** 通过已连接的 ADB shell 读取当前主 Wi-Fi 的真实 BSSID（无需定位权限）。 */
    static String queryCurrentWifiBssid(AdbService svc) {
        if (svc == null || !svc.isLive()) return "";
        String out = null;
        try {
            out = svc.shellQuick("cmd wifi status", 2500);
        } catch (Throwable ignored) { }
        String bssid = parseWifiBssidFromText(out);
        if (!bssid.isEmpty()) return bssid;
        try {
            out = svc.shellQuick("dumpsys wifi | grep -m 3 mWifiInfo", 3000);
        } catch (Throwable ignored) { }
        return parseWifiBssidFromText(out);
    }

    private static String parseWifiBssidFromText(String text) {
        if (text == null || text.isEmpty()) return "";
        Matcher m = WIFI_INFO_BSSID_RE.matcher(text);
        while (m.find()) {
            String mac = m.group(1).toLowerCase(Locale.ROOT);
            if (isValidMac(mac)) return mac;
        }
        return "";
    }

    /**
     * 解析 `dumpsys adb` 输出的 keystore（兼容 Android 11 明文 XML 与 Android 12-17 二进制 ABX XML，
     * 含 ABX 字符串池复用导致的第 2+ 条 wifiAP 标签省略标签名的情况）。
     */
    static List<String> parseKeystoreWifiApBssids(String dumpsysAdb) {
        ArrayList<String> out = new ArrayList<String>();
        if (dumpsysAdb == null || dumpsysAdb.isEmpty()) return out;
        int ksIdx = dumpsysAdb.indexOf("keystore=");
        if (ksIdx < 0) return out;
        int endIdx = dumpsysAdb.indexOf("adb_wifi=", ksIdx);
        String ks = endIdx > ksIdx ? dumpsysAdb.substring(ksIdx, endIdx) : dumpsysAdb.substring(ksIdx);
        int apIdx = ks.indexOf("wifiAP");
        if (apIdx < 0) return out;
        String tail = ks.substring(apIdx);
        LinkedHashSet<String> uniq = new LinkedHashSet<String>();
        Matcher m = MAC_RE.matcher(tail);
        while (m.find()) {
            String mac = m.group(1).toLowerCase(Locale.ROOT);
            if (isValidMac(mac)) uniq.add(mac);
        }
        out.addAll(uniq);
        return out;
    }

    /**
     * 异步同步已信任 WLAN BSSID：
     *  - 总是同步系统 adb_temp_keys.xml 里已存在的 <wifiAP> 条目；
     *  - 仅在 trustCurrentWifi=true（刚经由无线调试授权成功）或当前 adb_wifi_enabled==1 时，
     *    才把当前连着的 Wi-Fi BSSID 记入本地白名单（绝不在仅 USB 调试状态下误收陌生 Wi-Fi）。
     */
    static void syncTrustedWifiAsync(final Context ctx, final AdbService maybeSvc,
                                     final boolean trustCurrentWifi) {
        if (!supported() || ctx == null) return;
        final Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        long now = System.currentTimeMillis();
        if (!trustCurrentWifi && now - lastTrustSyncAt < 10000L) return;
        lastTrustSyncAt = now;
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    AdbService svc = maybeSvc != null ? maybeSvc : AdbService.shared(app, null);
                    if (svc == null || !svc.isLive()) return;
                    String dump = svc.shellQuick("dumpsys adb", 3000);
                    List<String> osBssids = parseKeystoreWifiApBssids(dump);
                    Set<String> before = getTrustedBssids(app);
                    for (String b : osBssids) {
                        rememberTrustedBssid(app, b);
                    }
                    boolean wifiAdbNow = false;
                    try {
                        wifiAdbNow = Settings.Global.getInt(
                                app.getContentResolver(), "adb_wifi_enabled", 0) == 1;
                    } catch (Throwable ignored) { }
                    if (trustCurrentWifi || wifiAdbNow) {
                        String cur = queryCurrentWifiBssid(svc);
                        if (isValidMac(cur)) {
                            boolean known = before.contains(cur);
                            rememberTrustedBssid(app, cur);
                            boolean inOs = osBssids.contains(cur);
                            // Preserve only coarse evidence for the next disconnected boot.
                            if (trustCurrentWifi) {
                                String observed = inOs ? "listed" :
                                        (osBssids.isEmpty() ? "unknown" : "not_seen");
                                app.getSharedPreferences("app",0).edit()
                                        .putString("lastWirelessEvidence", (known?"known_":"new_")+observed)
                                        .apply();
                            }
                            Log.i(TAG, "WLAN known=" + known + " os_wifiAP=" + inOs + " os_count=" + osBssids.size());
                        }
                    }
                } catch (Throwable ignored) { }
            }
        }, "adb-trust-sync");
        t.setDaemon(true);
        t.start();
    }

    private static void appendHistory(Context ctx, String reason, String status, String detail) {
        if (ctx == null) return;
        Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        String ts = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(new Date());
        String line = ts + " [" + (reason == null ? "?" : reason) + "] "
                + (status == null ? "" : status)
                + (detail == null || detail.isEmpty() ? "" : (" | " + detail));
        synchronized (HIST_LOCK) {
            try {
                SharedPreferences sp = app.getSharedPreferences("app", 0);
                String old = sp.getString(KEY_HIST, "");
                ArrayList<String> lines = new ArrayList<String>(MAX_HIST_LINES + 2);
                if (old != null && !old.isEmpty()) {
                    for (String s : old.split("\n")) {
                        if (!s.isEmpty()) lines.add(s);
                    }
                }
                lines.add(line);
                while (lines.size() > MAX_HIST_LINES) lines.remove(0);
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < lines.size(); i++) {
                    if (i > 0) sb.append('\n');
                    sb.append(lines.get(i));
                }
                sp.edit().putString(KEY_HIST, sb.toString()).apply();
            } catch (Throwable ignored) { }
        }
    }

    static void startEvent(Context app,String source,String outcome){
        String detail="edition="+app.getPackageName()+" elapsed="+android.os.SystemClock.elapsedRealtime();
        Log.i("MineBoot",source+" "+outcome+" "+detail);
        appendHistory(app,source,outcome,detail);
    }
    static boolean busyForBoot(){
        return RUNNING.get()||AutoPair.busy();
    }

    static String historyTail(Context ctx) {
        if (ctx == null) return "";
        try {
            String s = ctx.getSharedPreferences("app", 0).getString(KEY_HIST, "");
            return s == null ? "" : s;
        } catch (Throwable ignored) {
            return "";
        }
    }

    /** 供导出诊断日志写入：采集重启恢复状态、系统无线调试开关及脱敏后的 OS wifiAP 信任核验结果。 */
    static String diagnosticSummary(Context ctx, AdbService svc) {
        JSONObject o = stateJson(ctx, svc);
        try {
            ContentResolver cr = ctx.getContentResolver();
            o.put("adb_enabled", Settings.Global.getInt(cr, Settings.Global.ADB_ENABLED, -1));
            o.put("adb_wifi_enabled", Settings.Global.getInt(cr, "adb_wifi_enabled", -1));
            o.put("auto_wifi_held",WifiAdbGate.held(ctx));
            o.put("recovery_build",BuildCfg.APP_VERSION_CODE);
            o.put("adb_auth_timeout_ms",
                    Settings.Global.getLong(cr, "adb_allowed_connection_time", -1L));
            Set<String> localTrusted = getTrustedBssids(ctx);
            o.put("app_trusted_bssid_count", localTrusted.size());
            o.put("last_wireless_evidence",ctx.getSharedPreferences("app",0)
                    .getString("lastWirelessEvidence","unknown"));
            if (svc != null && svc.isLive() && Looper.myLooper() != Looper.getMainLooper()) {
                String tlsProp = svc.shellQuick("getprop persist.adb.tls_server.enable", 1500);
                if (tlsProp != null) o.put("persist_tls_enable", tlsProp.trim());
                String curBssid = queryCurrentWifiBssid(svc);
                if (!curBssid.isEmpty()) {
                    o.put("in_app_trusted", localTrusted.contains(curBssid));
                }
                String dump = svc.shellQuick("dumpsys adb", 2500);
                if (dump != null && !dump.isEmpty()) {
                    List<String> osBssids = parseKeystoreWifiApBssids(dump);
                    o.put("os_wifiap_count", osBssids.size());
                    if (!curBssid.isEmpty()) {
                        o.put("in_os_keystore", osBssids.contains(curBssid));
                    }
                }
            }
        } catch (Throwable ignored) { }
        return o.toString();
    }

    // Expedited work cannot carry timing constraints. Use it only on boot,
    // and explicitly fall back when Android refuses the request.
    static void scheduleBoot(Context ctx){
        if(!isEnabled(ctx))return;
        if(Build.VERSION.SDK_INT>=31){
            try{
                JobScheduler js=ctx.getSystemService(JobScheduler.class);
                JobInfo first=new JobInfo.Builder(JOB_ID,new ComponentName(ctx,AdbRecoverJobService.class))
                        .setExpedited(true).build();
                if(js.schedule(first)==JobScheduler.RESULT_SUCCESS){
                    Log.i(TAG,"expedited boot scheduled elapsed="+android.os.SystemClock.elapsedRealtime());
                    return;
                }
            }catch(RuntimeException ex){Log.w(TAG,"expedited scheduling unavailable");}
        }
        scheduleRetry(ctx,0,false);
    }

    static void scheduleProbe(Context ctx){
        if(!isEnabled(ctx))return;
        try{
            JobScheduler js=ctx.getSystemService(JobScheduler.class);
            if(js.getPendingJob(JOB_ID)==null)scheduleRetry(ctx,0,false);
        }catch(RuntimeException ex){Log.w(TAG,"Unable to schedule local probe");}
    }
    static void scheduleRetry(Context ctx,int attempt,boolean needWifi) {
        if (!supported() || ctx == null) return;
        Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        // A late WLAN may already have an authorized listener when this job fires.
        if(!isEnabled(app))return;
        try {
            JobScheduler js = (JobScheduler) app.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js == null) return;
            ComponentName comp = new ComponentName(app, AdbRecoverJobService.class);
            android.os.PersistableBundle extras=new android.os.PersistableBundle();
            extras.putInt("attempt",attempt);
            long delay=attempt==0||needWifi?0L:5000L*attempt;
            JobInfo.Builder b = new JobInfo.Builder(JOB_ID, comp).setExtras(extras);
            if(delay>0)b.setMinimumLatency(delay);
            if(!needWifi)b.setOverrideDeadline(delay+5000L);
            else if (Build.VERSION.SDK_INT >= 28) {
                // 显式移除 NET_CAPABILITY_INTERNET：哪怕所连路由/热点完全没有外网也能触发！
                NetworkRequest req = new NetworkRequest.Builder()
                        .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                        .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        .build();
                b.setRequiredNetwork(req);
            } else {
                b.setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED);
            }
            int res = js.schedule(b.build());
            Log.i(TAG, "probe scheduled attempt="+attempt+" wifi="+needWifi+" result="+res);
        } catch (Throwable t) {
            Log.w(TAG, "登记自动恢复 Job 失败: " + t);
        }
    }

    static void cancelScheduled(Context ctx) {
        if (ctx == null) return;
        Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        try {
            JobScheduler js = (JobScheduler) app.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js != null) js.cancel(JOB_ID);
        } catch (Throwable ignored) { }
    }

    /**
     * 阻塞执行一次「无线调试拉起 → tcpip:<port> → 关闭无线调试」全流程。
     * 严禁在主线程调用（内部需等待 mDNS 回调投递到主线程）。
     */
    static boolean recoverBlocking(Context ctx, String reason, boolean force) {
        if (ctx == null) return false;
        if (Looper.myLooper() == Looper.getMainLooper()) {
            Log.w(TAG, "主线程禁止调用 recoverBlocking");
            return false;
        }
        Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        if (!supported()) {
            recordState(app, "unsupported", "Android 11+");
            return false;
        }
        if (!force && !isEnabled(app)) return false;

        long now=android.os.SystemClock.elapsedRealtime();
        boolean job="job".equals(reason)||"boot".equals(reason);
        boolean fast="fast".equals(reason);
        if(!force && !job && !fast && lastAutoAttemptAt>0 && now-lastAutoAttemptAt<AUTO_COOLDOWN_MS)return false;
        if (!RUNNING.compareAndSet(false, true)) {
            Log.i(TAG, "已有自动恢复流程正在进行，跳过重复触发 (" + reason + ")");
            return false;
        }
        lastAutoAttemptAt = now;
        try {
            AdbService svc = AdbService.shared(app, new AdbClient.Log() {
                @Override public void line(String msg) { }
            });
            int targetPort = svc.tcpPort();
            if (targetPort < AdbService.PORT_MIN || targetPort > AdbService.PORT_MAX) {
                targetPort = 5555;
            }
            SharedPreferences sp = app.getSharedPreferences("app", 0);
            String chan = sp.getString("execChannel", "adb");
            boolean keepChannel = "shizuku".equals(chan) || "root".equals(chan);
            if(!fast && !force && BuildCfg.IS_MULTI && keepChannel){
                if(svc.checkSelectedManager(chan)){
                    recordState(app,"manager_ok","");
                    appendHistory(app,reason,"manager_ok",chan+" query=ok");
                    Log.i(TAG,"manager verified "+chan+" edition="+app.getPackageName());
                    return true;
                }
            }

            // 1) 本地持久端口已经通了且静默认证通过：直接复用，无需触碰无线调试开关
            if(reuseTcp(app,svc,targetPort,keepChannel,reason,now))return true;
            if(fast)return false;

            // 2) 检查前置条件：配对密钥 + WRITE_SECURE_SETTINGS + WLAN 关联
            if (!hasPairKey(app)) {
                recordState(app, "no_pair", "缺少无线配对密钥");
                Log.i(TAG, "[" + reason + "] 未完成无线配对，跳过自动恢复");
                return false;
            }
            if (!AdbService.isWifiConnected(app)) {
                recordState(app, "waiting_wifi", "等待连接 WLAN");
                if (!job && isEnabled(app)) scheduleProbe(app);
                Log.i(TAG, "[" + reason + "] 当前未连接 WLAN，已等待联网后自动恢复");
                return false;
            }

            ContentResolver cr = app.getContentResolver();
            int prevAdb;
            int prevWifiAdb;
            try{
                prevAdb=Settings.Global.getInt(cr,Settings.Global.ADB_ENABLED,0);
                prevWifiAdb=Settings.Global.getInt(cr,"adb_wifi_enabled",-1);
            }catch(RuntimeException ex){
                recordState(app,"write_blocked","无法读取调试开关，请检查系统设置");
                return false;
            }
            boolean fromDialogAllow="dialog-allow".equals(reason);
            boolean manual=force && "manual".equals(reason);
            // Reuse a listener that Android already enabled. Never reopen it from the watcher.
            if(fromDialogAllow && (prevWifiAdb!=1||!isEnabled(app)))return false;
            if(prevWifiAdb!=1 && !manual && WifiAdbGate.held(app))return false;
            long network=0;
            if(!force){
                if(!job){scheduleProbe(app);return false;}
                network=RecoveryCheck.stable(app);
                if(!isEnabled(app)||Thread.currentThread().isInterrupted())return false;
                if(reuseTcp(app,svc,targetPort,keepChannel,reason,now))return true;
                if(network==0){
                    recordState(app,"waiting_wifi","等待 WLAN 稳定");
                    Log.i(TAG,"waiting for a stable WLAN; no request");
                    return false;
                }
                try{prevWifiAdb=Settings.Global.getInt(cr,"adb_wifi_enabled",-1);}
                catch(RuntimeException ex){prevWifiAdb=-1;}
            }
            if(prevWifiAdb==0&&!hasWriteSecureSettings(app)){
                recordState(app,"no_perm","缺少 WRITE_SECURE_SETTINGS");
                return false;
            }
            if(prevWifiAdb!=1&&prevWifiAdb!=0){
                recordState(app,"write_blocked","无法读取无线调试开关");
                return false;
            }
            if(!manual&&!isEnabled(app))return false;
            boolean closeWifiAfter = fromDialogAllow || (prevWifiAdb == 1 && wasRecentlyPrompted());
            boolean turnedWifiAdbOn = false;
            boolean usedWireless = false;
            boolean ok = false;
            try {
                // 🔴 必须先确保 adb_enabled=1：
                //    AOSP AdbService.stopAdbd() 在 !mIsAdbUsbEnabled && !mIsAdbWifiEnabled 时会直接
                //    ctl.stop adbd。若不先把 adb_enabled 置 1，最后把 adb_wifi_enabled 还原为 0 时
                //    会把刚拉起的 5555 一起掐死！
                if(prevWifiAdb==0){
                    if(!manual&&(network==0||network!=RecoveryCheck.network(app)
                            ||Thread.currentThread().isInterrupted())){
                        recordState(app,"waiting_wifi","WLAN 切换中");
                        return false;
                    }
                    if(!WifiAdbGate.claim(app,manual)){
                        appendHistory(app,reason,"deferred","automatic wireless request already used or unavailable");
                        return false;
                    }
                    WATCH_GEN.incrementAndGet();
                }
                if (prevWifiAdb==0 && prevAdb != 1 && !Settings.Global.putInt(cr, Settings.Global.ADB_ENABLED, 1)) {
                    recordState(app,"write_blocked","系统拒绝开启调试");
                    return false;
                }
                if (prevWifiAdb != 1) {
                    int pauseBefore = HOST_PAUSE_SEQ.get();
                    int resumeBefore = HOST_RESUME_SEQ.get();
                    long writeAt = System.currentTimeMillis();
                    Log.i(TAG, "[" + reason + "] 临时打开 adb_wifi_enabled=1");
                    if(!Settings.Global.putInt(cr,"adb_wifi_enabled",1)){
                        recordState(app,"write_blocked","系统拒绝开启无线调试");
                        appendHistory(app,reason,"write_blocked","build="+BuildCfg.APP_VERSION_CODE);
                        return false;
                    }
                    turnedWifiAdbOn = true;

                    // 等待系统处理 MSG_ADBDWIFI_ENABLE；若立即弹回 0，通常是系统弹出了「允许通过此网络进行调试」
                    boolean stayedOn = waitWifiAdbStaysOn(cr, 1100);
                    if (!stayedOn) {
                        lastPromptedAt = System.currentTimeMillis();
                    }
                    if (!stayedOn) {
                        if (manual) {
                            // Only the user can approve the OS network prompt.
                            Log.i(TAG, "[" + reason + "] adb_wifi_enabled 被系统弹回 0，等待用户确认系统无线调试弹窗");
                            stayedOn = waitForUserAllow(app, cr, MANUAL_ALLOW_WAIT_MS,
                                    pauseBefore, resumeBefore, writeAt, reason);
                        } else {
                            // 后台自动触发（boot/job/conn）：不阻塞主锁，启动后台轻量监听，用户点「允许」后自动续接
                            turnedWifiAdbOn = false;
                            recordState(app, "untrusted_wifi", untrustedMsg());
                            appendHistory(app, reason, "untrusted_wifi",
                                    "build="+BuildCfg.APP_VERSION_CODE+" requested=1 held=1");
                            Log.w(TAG, "[" + reason + "] adb_wifi_enabled 被系统弹回 0（需信任当前 WLAN 或确认弹窗），启动后台监听");
                            watchDialogApprovalAsync(app, writeAt);
                            return false;
                        }
                    }
                    if (!stayedOn) {
                        turnedWifiAdbOn = false;
                        recordState(app, "untrusted_wifi", untrustedMsg());
                        appendHistory(app, reason, "untrusted_wifi", "manual_wait_expired");
                        if(isEnabled(app))watchDialogApprovalAsync(app,writeAt);
                        Log.w(TAG, "[" + reason + "] 未等到系统无线调试授权通过（用户取消或系统拦截）");
                        return false;
                    }
                }

                // 3) 现查最新的 _adb-tls-connect 端口（绝不复用重启前缓存的旧端口）
                usedWireless = true;
                int freshPort = svc.discoverFreshWirelessPort(
                        Build.VERSION.SDK_INT >= 37 && turnedWifiAdbOn ? 4000 : 9000);
                if (freshPort < AdbService.PORT_MIN) {
                    int cur = Settings.Global.getInt(cr, "adb_wifi_enabled", 0);
                    if (cur == 1) {
                        // Android 17+ 未信任 WLAN 不会把 adb_wifi_enabled 弹回 0，而是保持 1 并等待弹窗确认
                        if (Build.VERSION.SDK_INT >= 37 && turnedWifiAdbOn) {
                            lastPromptedAt = System.currentTimeMillis();
                        }
                        Log.i(TAG, "[" + reason + "] 首轮 mDNS 未命中，复查一次");
                        freshPort = svc.discoverFreshWirelessPort(7000);
                    }
                }
                if (freshPort < AdbService.PORT_MIN) {
                    String msg = Build.VERSION.SDK_INT >= 37
                            ? "未发现无线调试端口（可能仍在等待系统网络授权弹窗）"
                            : "未发现无线调试端口";
                    // Some ROMs keep the toggle up while prompting. Do not close
                    // the listener prematurely, or reopen it to trigger another prompt.
                    if(turnedWifiAdbOn&&isEnabled(app)&&Settings.Global.getInt(cr,"adb_wifi_enabled",0)==1){
                        for(int retry=0;retry<3&&freshPort<AdbService.PORT_MIN&&isEnabled(app)
                                &&AdbService.isWifiConnected(app)&&!Thread.currentThread().isInterrupted()
                                &&Settings.Global.getInt(cr,"adb_wifi_enabled",0)==1;retry++){
                            sleepQuiet(500);
                            freshPort=svc.discoverFreshWirelessPort(3000);
                        }
                    }
                    if(freshPort<AdbService.PORT_MIN){
                        recordState(app, "mdns_timeout", msg);
                        appendHistory(app, reason, "mdns_timeout", "prevW=" + prevWifiAdb);
                        Log.w(TAG, "[" + reason + "] 已开无线调试但未发现 _adb-tls-connect 端口");
                        return false;
                    }
                }

                Log.i(TAG, "[" + reason + "] 发现无线端口 " + freshPort + "，正在下发 tcpip:" + targetPort);
                ok = AdbService.promoteWirelessToTcpip(app, keepChannel, freshPort);
                if (!ok) {
                    recordState(app, "promote_failed", "TLS 握手或 tcpip:" + targetPort + " 未就绪");
                    appendHistory(app, reason, "promote_failed", "tls=" + freshPort);
                    Log.w(TAG, "[" + reason + "] promoteWirelessToTcpip 返回 false");
                    return false;
                }
            } catch (SecurityException se) {
                recordState(app, "write_blocked", "系统拒绝写入 adb_wifi_enabled: " + se.getMessage());
                appendHistory(app, reason, "write_blocked", String.valueOf(se.getMessage()));
                Log.w(TAG, "[" + reason + "] 写入 adb_wifi_enabled 被拒: " + se);
                return false;
            } catch (Throwable t) {
                recordState(app, "failed", String.valueOf(t.getMessage()));
                appendHistory(app, reason, "failed", String.valueOf(t.getMessage()));
                Log.w(TAG, "[" + reason + "] 自动恢复异常: " + t);
                return false;
            } finally {
                if (turnedWifiAdbOn || fromDialogAllow || (closeWifiAfter && ok)) {
                    try {
                        // 再次确认 adb_enabled=1，防止关掉无线调试时触发 stopAdbd() 误杀 5555
                        if (Settings.Global.getInt(cr, Settings.Global.ADB_ENABLED, 0) != 1) {
                            Settings.Global.putInt(cr, Settings.Global.ADB_ENABLED, 1);
                        }
                        Settings.Global.putInt(cr, "adb_wifi_enabled", 0);
                        Log.i(TAG, "[" + reason + "] 已自动关闭临时无线调试（adb_wifi_enabled=0）");
                    } catch (Throwable ignored) { }
                }
            }
            // Closing temporary wireless debugging can stop adbd on some ROMs.
            // Verify the actual connection again after cleanup, without any reconnect.
            sleepQuiet(650);
            if(!svc.checkLiveManager()){
                recordState(app,"promote_failed","切换后未通过应用查询");
                appendHistory(app,reason,"promote_failed","post_query_failed");
                return false;
            }
            if(!job)cancelScheduled(app);
            WATCH_GEN.incrementAndGet();
            lastPromptedAt=0L;
            recordState(app,"ok","");
            verified(app,reason,"tls_tcp",now);
            if(usedWireless)syncTrustedWifiAsync(app,svc,true);
            Bridge.notifyRecovered();
            return true;
        } finally {
            RUNNING.set(false);
        }
    }


    private static boolean reuseTcp(Context app,AdbService svc,int port,boolean keep,String reason,long started){
        boolean existing=svc.checkLiveManager();
        if(!existing){
            AdbClient live=svc.probeTcpSilent(port);
            if(live==null)return false;
            svc.attachLiveTcp(app,port,live,keep);
        }
        if(!"job".equals(reason))cancelScheduled(app);
        WATCH_GEN.incrementAndGet();
        recordState(app,"ok","");
        verified(app,reason,existing?"live":"tcp",started);
        Bridge.notifyRecovered();
        return true;
    }

    private static void verified(Context app,String reason,String route,long started){
        KeepAliveService.channelReady();
        long now=android.os.SystemClock.elapsedRealtime();
        String detail="route="+route+" package_query=ok elapsed="+now+" cost="+(now-started);
        Log.i(TAG,"verified "+app.getPackageName()+" "+reason+" "+detail);
        if("boot".equals(reason)||"fast".equals(reason)||"job".equals(reason)||"manual".equals(reason)||"dialog-allow".equals(reason))
            appendHistory(app,reason,"ok",detail);
    }

    private static boolean isScreenUnlockedInteractive(Context app) {
        try {
            PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
            if (pm != null && !pm.isInteractive()) return false;
            KeyguardManager km = (KeyguardManager) app.getSystemService(Context.KEYGUARD_SERVICE);
            if (km != null && km.isKeyguardLocked()) return false;
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean waitWifiAdbTurnsOn(ContentResolver cr, long maxMs) {
        long end = System.currentTimeMillis() + maxMs;
        while (System.currentTimeMillis() < end) {
            sleepQuiet(250);
            try {
                if (Settings.Global.getInt(cr, "adb_wifi_enabled", 0) == 1) return true;
            } catch (Throwable ignored) { }
        }
        try {
            return Settings.Global.getInt(cr, "adb_wifi_enabled", 0) == 1;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 手动点「立即恢复」后系统弹出网络授权框时，轮询等待用户点「允许」（adb_wifi_enabled 变 1）。
     * 若系统弹窗把 MainActivity 暂停后又关闭恢复前台且超过 1.5 秒仍为 0，说明用户点了「取消」，提前退出。
     */
    private static boolean waitForUserAllow(Context app, ContentResolver cr,
                                            long maxWaitMs, int pauseBefore, int resumeBefore,
                                            long writeAt, String reason) {
        long end = System.currentTimeMillis() + maxWaitMs;
        while (System.currentTimeMillis() < end) {
            sleepQuiet(300);
            try {
                if (Settings.Global.getInt(cr, "adb_wifi_enabled", 0) == 1) {
                    return true;
                }
            } catch (Throwable ignored) { }
            if (!AdbService.isWifiConnected(app)) {
                return false;
            }
            if (HOST_PAUSE_SEQ.get() > pauseBefore
                    && HOST_RESUME_SEQ.get() > resumeBefore
                    && hostResumed
                    && System.currentTimeMillis() - lastHostResumeAt >= 1500L) {
                try {
                    return Settings.Global.getInt(cr, "adb_wifi_enabled", 0) == 1;
                } catch (Throwable ignored) {
                    return false;
                }
            }
        }
        try {
            return Settings.Global.getInt(cr, "adb_wifi_enabled", 0) == 1;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 自动探测（boot/job/conn）触发了系统无线调试确认框后，后台轻量监听最多 90 秒：
     *  - 仅读取系统开关，用户自行决定是否授权；
     *  - 一旦用户在系统弹窗点了「允许」（adb_wifi_enabled 变 1），立刻接续完成 tcpip:5555 升级并关闭无线调试。
     */
    private static void watchDialogApprovalAsync(final Context app, final long writeAt) {
        if (app == null || !AdbService.isWifiConnected(app)) return;
        final long gen = WATCH_GEN.incrementAndGet();
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                ContentResolver cr = app.getContentResolver();
                long started = System.currentTimeMillis();
                long end = started + WATCH_ALLOW_MS;
                while (System.currentTimeMillis() < end) {
                    long elapsed = System.currentTimeMillis() - started;
                    sleepQuiet(elapsed < 15000L ? 350 : 1000);
                    if(!isEnabled(app)||WATCH_GEN.get()!=gen)return;
                    if(RUNNING.get())continue;
                    if (!AdbService.isWifiConnected(app)) return;
                    int v = 0;
                    try {
                        v = Settings.Global.getInt(cr, "adb_wifi_enabled", 0);
                    } catch (Throwable ignored) { }
                    if (v == 1) {
                        Log.i(TAG, "[watch] 检测到用户已在系统弹窗允许无线调试，自动续接恢复 tcpip");
                        if(recoverBlocking(app,"dialog-allow",true))return;
                        // A new listener may not be advertised yet. Retry the existing
                        // transport only. Never open wireless debugging from this watcher.
                        if(WATCH_GEN.get()==gen && isEnabled(app))scheduleProbe(app);
                        return;
                    }
                }
            }
        }, "adb-allow-watch");
        t.setDaemon(true);
        t.start();
    }

    private static boolean waitWifiAdbStaysOn(ContentResolver cr, long totalMs) {
        long end = System.currentTimeMillis() + totalMs;
        while (System.currentTimeMillis() < end) {
            sleepQuiet(250);
            try {
                if (Settings.Global.getInt(cr, "adb_wifi_enabled", 0) != 1) {
                    return false;
                }
            } catch (Throwable ignored) { }
        }
        try {
            return Settings.Global.getInt(cr, "adb_wifi_enabled", 0) == 1;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void sleepQuiet(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }

    /** 给前端设置页读取完整状态。只读本地权限与偏好，微秒级，可同步调用。 */
    static JSONObject stateJson(Context ctx, AdbService svc) {
        JSONObject o = new JSONObject();
        try {
            boolean sup = supported();
            boolean en = isEnabled(ctx);
            boolean paired = hasPairKey(ctx);
            boolean perm = hasWriteSecureSettings(ctx);
            boolean wifi = AdbService.isWifiConnected(ctx);
            boolean conn = svc != null && svc.isLive();
            int tp = svc != null ? svc.tcpPort() : 5555;
            o.put("ok", true);
            o.put("supported", sup);
            o.put("enabled", en);
            o.put("paired", paired);
            o.put("hasPerm", perm);
            o.put("grantResult",perm?"granted":grantResult);
            o.put("grantExit",grantExit);
            o.put("usbDebug",Settings.Global.getInt(ctx.getContentResolver(),Settings.Global.ADB_ENABLED,-1));
            o.put("ready", sup && paired && perm);
            o.put("wifiConnected", wifi);
            o.put("connected", conn);
            o.put("tcpPort", tp);
            o.put("status", lastStatus(ctx));
            o.put("msg", lastMsg(ctx));
            o.put("os_trust_bug", hasAndroid1112TrustBug());
        } catch (Exception ignored) { }
        return o;
    }
}
