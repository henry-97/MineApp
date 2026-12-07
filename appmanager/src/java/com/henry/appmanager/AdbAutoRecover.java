package com.henry.appmanager;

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
import android.provider.Settings;
import android.util.Log;

import org.json.JSONObject;

import java.io.File;
import java.util.concurrent.atomic.AtomicBoolean;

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
    private static final int JOB_ID = 55551;
    private static final long AUTO_COOLDOWN_MS = 8000L;

    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);
    private static volatile long lastAutoAttemptAt = 0L;
    private static volatile long lastPermGrantTryAt = 0L;

    private AdbAutoRecover() { }

    /** 仅 Android 11 (API 30) 及以上具备系统无线调试（_adb-tls-connect）。 */
    static boolean supported() {
        return Build.VERSION.SDK_INT >= 30;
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

    static boolean hasPairKey(Context ctx) {
        if (ctx == null) return false;
        try {
            File key = new File(ctx.getFilesDir(), "pair/adb_key.der");
            if (!key.exists()) return false;
            return ctx.getSharedPreferences("app", 0).getBoolean("adb_pair_ok", true);
        } catch (Throwable ignored) {
            return false;
        }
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
    static boolean ensurePermission(Context ctx, AdbService svc) {
        if (!supported() || ctx == null) return false;
        Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        if (hasWriteSecureSettings(app)) return true;
        if (svc == null) return false;
        try {
            String cmd = "pm grant " + app.getPackageName() + " " + PERM_WSS;
            svc.shellQuick(cmd, 5000);
            boolean ok = hasWriteSecureSettings(app);
            Log.i(TAG, "自动授予 WRITE_SECURE_SETTINGS: " + (ok ? "成功" : "未生效"));
            return ok;
        } catch (Throwable t) {
            Log.w(TAG, "自动授予 WRITE_SECURE_SETTINGS 异常: " + t);
            return false;
        }
    }

    /** 异步尝试补授 WRITE_SECURE_SETTINGS（带 15 秒退避，避免频繁跑 pm grant）。 */
    static void ensurePermissionAsync(final Context ctx) {
        if (!supported() || ctx == null) return;
        final Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        if (hasWriteSecureSettings(app)) return;
        long now = System.currentTimeMillis();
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
                    }
                } catch (Throwable ignored) { }
            }
        }, "adb-wss-grant").start();
    }

    /**
     * 向 JobScheduler 登记「连上任意 WLAN（不要求外网连通）」即触发的恢复任务。
     * 户外无 Wi-Fi 时零耗电挂起；连上路由器或另一台设备的无网热点时由系统立刻拉起。
     */
    static void scheduleWhenWifiConnected(Context ctx) {
        if (!supported() || ctx == null) return;
        Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        try {
            JobScheduler js = (JobScheduler) app.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js == null) return;
            ComponentName comp = new ComponentName(app, AdbRecoverJobService.class);
            JobInfo.Builder b = new JobInfo.Builder(JOB_ID, comp)
                    .setBackoffCriteria(15000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL);
            if (Build.VERSION.SDK_INT >= 28) {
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
            Log.i(TAG, "登记 WLAN 自动恢复 Job 结果=" + res);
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

    static void tryRecoverAsync(final Context ctx, final String reason, final boolean force) {
        if (ctx == null) return;
        final Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        new Thread(new Runnable() {
            @Override public void run() {
                recoverBlocking(app, reason, force);
            }
        }, "adb-auto-recover").start();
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

        long now = System.currentTimeMillis();
        if (!force && now - lastAutoAttemptAt < AUTO_COOLDOWN_MS) {
            return false;
        }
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

            // 1) 本地持久端口已经通了且静默认证通过：直接复用，无需触碰无线调试开关
            AdbClient live = svc.probeTcpSilent(targetPort);
            if (live != null) {
                svc.attachLiveTcp(app, targetPort, live, keepChannel);
                cancelScheduled(app);
                recordState(app, "ok", "");
                Log.i(TAG, "[" + reason + "] 本地 tcpip:" + targetPort + " 已就绪，无需拉起无线调试");
                Bridge.notifyRecovered();
                return true;
            }

            // 2) 检查前置条件：配对密钥 + WRITE_SECURE_SETTINGS + WLAN 关联
            if (!hasPairKey(app)) {
                recordState(app, "no_pair", "缺少无线配对密钥");
                Log.i(TAG, "[" + reason + "] 未完成无线配对，跳过自动恢复");
                return false;
            }
            if (!hasWriteSecureSettings(app)) {
                recordState(app, "no_perm", "缺少 WRITE_SECURE_SETTINGS");
                Log.i(TAG, "[" + reason + "] 尚未授予 WRITE_SECURE_SETTINGS，跳过自动恢复");
                return false;
            }
            if (!AdbService.isWifiConnected(app)) {
                recordState(app, "waiting_wifi", "等待连接 WLAN");
                if (isEnabled(app)) scheduleWhenWifiConnected(app);
                Log.i(TAG, "[" + reason + "] 当前未连接 WLAN，已等待联网后自动恢复");
                return false;
            }

            ContentResolver cr = app.getContentResolver();
            int prevAdb = 0;
            int prevWifiAdb = 0;
            try {
                prevAdb = Settings.Global.getInt(cr, Settings.Global.ADB_ENABLED, 0);
                prevWifiAdb = Settings.Global.getInt(cr, "adb_wifi_enabled", 0);
            } catch (Throwable ignored) { }

            boolean turnedWifiAdbOn = false;
            boolean ok = false;
            try {
                // 🔴 必须先确保 adb_enabled=1：
                //    AOSP AdbService.stopAdbd() 在 !mIsAdbUsbEnabled && !mIsAdbWifiEnabled 时会直接
                //    ctl.stop adbd。若不先把 adb_enabled 置 1，最后把 adb_wifi_enabled 还原为 0 时
                //    会把刚拉起的 5555 一起掐死！
                if (prevAdb != 1) {
                    Settings.Global.putInt(cr, Settings.Global.ADB_ENABLED, 1);
                }
                if (prevWifiAdb != 1) {
                    Log.i(TAG, "[" + reason + "] 临时打开 adb_wifi_enabled=1");
                    Settings.Global.putInt(cr, "adb_wifi_enabled", 1);
                    turnedWifiAdbOn = true;

                    // 等待系统处理 MSG_ADBDWIFI_ENABLE；若立即弹回 0，通常是当前 WLAN 尚未加入信任列表
                    boolean stayedOn = waitWifiAdbStaysOn(cr, 1100);
                    if (!stayedOn && AdbService.isWifiConnected(app)) {
                        // 开机瞬间 Wi-Fi 可能刚连上、SSID/BSSID 尚未就绪，温和重试一次
                        sleepQuiet(600);
                        Settings.Global.putInt(cr, "adb_wifi_enabled", 1);
                        stayedOn = waitWifiAdbStaysOn(cr, 1100);
                    }
                    if (!stayedOn) {
                        turnedWifiAdbOn = false;
                        recordState(app, "untrusted_wifi",
                                "当前 WLAN 尚未勾选「始终允许无线调试」或系统拦截了开启");
                        Log.w(TAG, "[" + reason + "] adb_wifi_enabled 被系统弹回 0（需信任当前 WLAN 或解锁屏幕）");
                        return false;
                    }
                }

                // 3) 现查最新的 _adb-tls-connect 端口（绝不复用重启前缓存的旧端口）
                int freshPort = svc.discoverFreshWirelessPort(9000);
                if (freshPort < AdbService.PORT_MIN) {
                    int cur = Settings.Global.getInt(cr, "adb_wifi_enabled", 0);
                    if (cur == 1) {
                        Log.i(TAG, "[" + reason + "] 首轮 mDNS 未命中，复查一次");
                        freshPort = svc.discoverFreshWirelessPort(6000);
                    }
                }
                if (freshPort < AdbService.PORT_MIN) {
                    recordState(app, "mdns_timeout", "未发现无线调试端口");
                    Log.w(TAG, "[" + reason + "] 已开无线调试但未发现 _adb-tls-connect 端口");
                    return false;
                }

                Log.i(TAG, "[" + reason + "] 发现无线端口 " + freshPort + "，正在下发 tcpip:" + targetPort);
                ok = AdbService.promoteWirelessToTcpip(app, keepChannel, freshPort);
                if (ok) {
                    cancelScheduled(app);
                    recordState(app, "ok", "");
                    Log.i(TAG, "[" + reason + "] 重启自动恢复 tcpip:" + targetPort + " 成功！");
                } else {
                    recordState(app, "promote_failed", "TLS 握手或 tcpip:" + targetPort + " 未就绪");
                    Log.w(TAG, "[" + reason + "] promoteWirelessToTcpip 返回 false");
                }
                return ok;
            } catch (SecurityException se) {
                recordState(app, "write_blocked", "系统拒绝写入 adb_wifi_enabled: " + se.getMessage());
                Log.w(TAG, "[" + reason + "] 写入 adb_wifi_enabled 被拒: " + se);
                return false;
            } catch (Throwable t) {
                recordState(app, "failed", String.valueOf(t.getMessage()));
                Log.w(TAG, "[" + reason + "] 自动恢复异常: " + t);
                return false;
            } finally {
                if (turnedWifiAdbOn) {
                    try {
                        // 再次确认 adb_enabled=1，防止关掉无线调试时触发 stopAdbd() 误杀 5555
                        if (Settings.Global.getInt(cr, Settings.Global.ADB_ENABLED, 0) != 1) {
                            Settings.Global.putInt(cr, Settings.Global.ADB_ENABLED, 1);
                        }
                        Settings.Global.putInt(cr, "adb_wifi_enabled", 0);
                        Log.i(TAG, "[" + reason + "] 已自动关闭临时无线调试（adb_wifi_enabled=0）");
                    } catch (Throwable ignored) { }
                }
                if (ok) {
                    Bridge.notifyRecovered();
                }
            }
        } finally {
            RUNNING.set(false);
        }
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
            o.put("ready", sup && paired && perm);
            o.put("wifiConnected", wifi);
            o.put("connected", conn);
            o.put("tcpPort", tp);
            o.put("status", lastStatus(ctx));
            o.put("msg", lastMsg(ctx));
        } catch (Exception ignored) { }
        return o;
    }
}
