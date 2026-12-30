package com.henry.appmanager;

import android.app.AlarmManager;
import android.app.AppOpsManager;
import android.app.KeyguardManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 归档快捷方式（「建标」）与临时唤醒自动回档引擎。
 *
 * 完整闭环：
 *  1) 「建标」：只对「桌面上有启动图标」的已归档应用生效（支持普通 disable-user 与
 *     系统组件 uninstall --user 0 两种归档方式；无桌面图标的纯后台组件拒绝建标）。
 *     动态抓取原应用图标，在中心叠加纯矢量「镂空锁头」并以自适应图标（108dp/72dp）输出，
 *     避开系统右下角自动贴的 MineApp 角标。每次成功建标写入 OpHistory（action="shortcut"）。
 *  2) 临时还原进入：点击桌面快捷方式 → LaunchProxyActivity → 按原归档方式临时还原
 *     （pm enable 或 cmd package install-existing）→ 记入持久化 temp_awake_map
 *     （列表仍保持「已归档」标志不变）→ 启动目标应用。
 *  3) 退台自动归档（默认 30s，设置页可配 1–21600s / 6h）：目标应用离开前台
 *     （按 Home / 切到别的应用 / 锁屏）时启动倒计时（倒计时内切回原应用则取消）；
 *     同一应用在保活时长未变化的前提下，仅首次亮屏退台弹出 Toast
 *     「{N}s后该应用自动归档，后续不重复提示」，保活时长变更后再提示一次；
 *     倒计时结束仍不在前台 → 按原归档方式（disable-user 或 uninstall --user 0）重新归档，
 *     弹出 Toast「已执行{N}s自动归档」，桌面快捷方式继续保留。
 */
public final class ArchiveShortcut {

    private static final String TAG = "ArchiveShortcut";
    private static final String SP_APP = "app";
    private static final String KEY_TEMP_AWAKE = "temp_awake_map";
    private static final String KEY_KEEP_SEC = "shortcut_keep_sec";
    private static final String KEY_SCREEN_ON_KEEP = "shortcut_screen_on_keep";
    private static final String KEY_TOAST_PROMPTED = "shortcut_toast_prompted_sec";
    private static final int REARCHIVE_ALARM_REQ = 55602;
    static final int DEFAULT_KEEP_SEC = 30;
    static final int MIN_KEEP_SEC = 1;
    static final int MAX_KEEP_SEC = 21_600;
    private static final long WATCH_INTERVAL_MS = 1_000L;
    private static final long LAUNCH_GRACE_MS = 4_500L;

    static final String MODE_DISABLE = "disable";
    static final String MODE_UNINSTALL = "uninstall";
    static final String MODE_BINDER = "binder";
    static final String MODE_SUSPEND = "suspend";
    static final String EXTRA_PKG = "pkg";

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService WATCH_EXEC = Executors.newSingleThreadExecutor();
    private static final AtomicInteger PIN_SEQ = new AtomicInteger(1);

    private static final Object LOCK = new Object();
    private static final Map<String, WatchEntry> ACTIVE = new HashMap<String, WatchEntry>();
    private static volatile boolean hasActive = false;
    private static volatile boolean watchScheduled = false;
    private static volatile boolean checkRunning = false;
    private static volatile Context watcherCtx = null;
    private static BroadcastReceiver rearchiveAlarmReceiver = null;
    private static Context alarmRegisteredCtx = null;

    /** 批量建标进行中：供 MainActivity.onResume 通知系统弹窗已关闭并避免中途刷列表 */
    private static volatile boolean pinningBatch = false;
    private static volatile CountDownLatch hostResumeLatch = null;
    /** 建标调用后宿主 Activity 是否失焦/暂停：用于区分“弹出系统确认框”与“国产 ROM 静默拦截无权限” */
    private static volatile boolean hostLostFocusDuringPin = false;

    private static final int PIN_OK = 1;
    private static final int PIN_FAIL = 0;
    private static final int PIN_NEED_PERM = -1;

    private static Toast lastToast;

    private static final class WatchEntry {
        final String pkg;
        String mode;
        long launchedAt;
        boolean everForeground;
        boolean countingDown;
        int countdownSec;
        int retryCount;
        long deadlineElapsed;
        long deadlineWall;
        Runnable rearchiveRunnable;

        WatchEntry(String pkg, String mode, long launchedAt) {
            this.pkg = pkg;
            this.mode = mode;
            this.launchedAt = launchedAt;
        }
    }

    private ArchiveShortcut() { }

    /** 读取建标退台保活时长（秒）：默认 30s，范围 1–21600s（6h）。 */
    static int getKeepAliveSec(Context ctx) {
        if (ctx == null) return DEFAULT_KEEP_SEC;
        try {
            int v = ctx.getApplicationContext()
                    .getSharedPreferences(SP_APP, 0)
                    .getInt(KEY_KEEP_SEC, DEFAULT_KEEP_SEC);
            if (v < MIN_KEEP_SEC || v > MAX_KEEP_SEC) return DEFAULT_KEEP_SEC;
            return v;
        } catch (Throwable ignored) {
            return DEFAULT_KEEP_SEC;
        }
    }

    /** 保存建标退台保活时长（秒）：<=0 恢复默认 30s，合法范围 1–21600s（6h）。 */
    static int setKeepAliveSec(Context ctx, int sec) {
        int val = sec <= 0 ? DEFAULT_KEEP_SEC
                : Math.max(MIN_KEEP_SEC, Math.min(MAX_KEEP_SEC, sec));
        if (ctx != null) {
            try {
                ctx.getApplicationContext()
                        .getSharedPreferences(SP_APP, 0)
                        .edit()
                        .putInt(KEY_KEEP_SEC, val)
                        .commit();
            } catch (Throwable ignored) { }
        }
        return val;
    }

    static boolean hasActiveEntries() {
        return hasActive;
    }

    /** 「建标亮屏保活」开关（默认关闭）：开启后亮屏期间不开始退台倒计时，仅息屏后开始计时并归档。 */
    static boolean isScreenOnKeepEnabled(Context ctx) {
        if (ctx == null) return false;
        try {
            Context app = ctx.getApplicationContext();
            if (app == null) app = ctx;
            return app.getSharedPreferences(SP_APP, 0).getBoolean(KEY_SCREEN_ON_KEEP, false);
        } catch (Throwable ignored) {
            return false;
        }
    }

    static void setScreenOnKeepEnabled(Context ctx, boolean on) {
        if (ctx == null) return;
        Context app = ctx.getApplicationContext();
        if (app == null) app = ctx;
        try {
            app.getSharedPreferences(SP_APP, 0).edit()
                    .putBoolean(KEY_SCREEN_ON_KEEP, on)
                    .commit();
        } catch (Throwable ignored) { }

        if (on) {
            if (isInteractive(app)) {
                cancelActiveCountdowns(app, "toggle_on");
            }
        } else if (hasActive) {
            ensureWatcherLoopLocked(app);
            triggerCheckAsync(app);
        }
        A11yService.refreshEventFilter();
        Log.i(TAG, "建标亮屏保活开关=" + on);
    }

    /** 开启「建标亮屏保活」时无需无障碍监听前台切换（省去亮屏期间全部无障碍事件与轮询）。 */
    static boolean needsA11yEvents(Context ctx) {
        return hasActive && !isScreenOnKeepEnabled(ctx);
    }

    /** 在 KeepAliveService.onCreate() 中注册内部非导出闹钟接收器，确保息屏深睡期倒计时准时归档。 */
    static void registerAlarmReceiver(Context ctx) {
        if (ctx == null) return;
        final Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        synchronized (LOCK) {
            if (rearchiveAlarmReceiver != null) return;
            rearchiveAlarmReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent intent) {
                    if (!hasActive) return;
                    final PendingResult pr = goAsync();
                    try {
                        WATCH_EXEC.execute(new Runnable() {
                            @Override public void run() {
                                try {
                                    runDueDeadlinesSync(app, true);
                                } catch (Throwable t) {
                                    Log.w(TAG, "闹钟触发自动归档异常: " + t);
                                } finally {
                                    try { pr.finish(); } catch (Throwable ignored) { }
                                }
                            }
                        });
                    } catch (Throwable t) {
                        try { pr.finish(); } catch (Throwable ignored) { }
                    }
                }
            };
            alarmRegisteredCtx = app;
            IntentFilter f = new IntentFilter(rearchiveAlarmAction(app));
            try {
                if (Build.VERSION.SDK_INT >= 33) {
                    app.registerReceiver(rearchiveAlarmReceiver, f, Context.RECEIVER_NOT_EXPORTED);
                } else {
                    app.registerReceiver(rearchiveAlarmReceiver, f);
                }
            } catch (Throwable t) {
                Log.w(TAG, "注册建标归档闹钟接收器失败: " + t);
                rearchiveAlarmReceiver = null;
                alarmRegisteredCtx = null;
            }
        }
    }

    /** 在 KeepAliveService.onDestroy() 中取消闹钟并反注册接收器。 */
    static void unregisterAlarmReceiver(Context ctx) {
        Context app = ctx == null ? alarmRegisteredCtx
                : (ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx);
        synchronized (LOCK) {
            cancelAlarmLocked(app);
            if (rearchiveAlarmReceiver != null && alarmRegisteredCtx != null) {
                try { alarmRegisteredCtx.unregisterReceiver(rearchiveAlarmReceiver); } catch (Throwable ignored) { }
            }
            rearchiveAlarmReceiver = null;
            alarmRegisteredCtx = null;
        }
    }

    private static String rearchiveAlarmAction(Context app) {
        return app.getPackageName() + ".ACTION_SHORTCUT_REARCHIVE";
    }

    private static PendingIntent buildAlarmPendingIntent(Context app, int extraFlags) {
        Intent it = new Intent(rearchiveAlarmAction(app));
        it.setPackage(app.getPackageName());
        int flags = extraFlags;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(app, REARCHIVE_ALARM_REQ, it, flags);
    }

    private static void cancelAlarmLocked(Context app) {
        if (app == null) return;
        try {
            AlarmManager am = (AlarmManager) app.getSystemService(Context.ALARM_SERVICE);
            PendingIntent pi = buildAlarmPendingIntent(app, PendingIntent.FLAG_NO_CREATE);
            if (am != null && pi != null) {
                am.cancel(pi);
                pi.cancel();
            }
        } catch (Throwable ignored) { }
    }

    private static void scheduleNearestAlarmLocked(Context app) {
        if (app == null) return;
        long nearest = Long.MAX_VALUE;
        for (WatchEntry e : ACTIVE.values()) {
            if (e.countingDown && e.deadlineElapsed > 0L && e.deadlineElapsed < nearest) {
                nearest = e.deadlineElapsed;
            }
        }
        if (nearest == Long.MAX_VALUE) {
            cancelAlarmLocked(app);
            return;
        }
        try {
            AlarmManager am = (AlarmManager) app.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            PendingIntent pi = buildAlarmPendingIntent(app, PendingIntent.FLAG_UPDATE_CURRENT);
            if (pi == null) return;
            if (Build.VERSION.SDK_INT >= 23) {
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, nearest, pi);
            } else {
                am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, nearest, pi);
            }
        } catch (Throwable t) {
            Log.w(TAG, "登记建标归档闹钟失败（保留 Handler/tick 兜底）: " + t);
        }
    }

    private static boolean isInteractive(Context app) {
        try {
            PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
            return pm == null || pm.isInteractive();
        } catch (Throwable ignored) {
            return true;
        }
    }

    private static void cancelActiveCountdowns(Context app, String reason) {
        int cancelled = 0;
        synchronized (LOCK) {
            for (WatchEntry e : ACTIVE.values()) {
                if (e.countingDown) {
                    if (e.rearchiveRunnable != null) {
                        MAIN.removeCallbacks(e.rearchiveRunnable);
                        e.rearchiveRunnable = null;
                    }
                    e.countingDown = false;
                    e.countdownSec = 0;
                    e.retryCount = 0;
                    e.deadlineElapsed = 0L;
                    e.deadlineWall = 0L;
                    cancelled++;
                }
            }
            scheduleNearestAlarmLocked(app);
        }
        if (cancelled > 0) {
            Log.i(TAG, "取消建标倒计时(" + reason + ")，继续保活 count=" + cancelled);
        }
    }

    static boolean isPinningBatch() {
        return pinningBatch;
    }

    static void onHostActivityResumed() {
        CountDownLatch l = hostResumeLatch;
        if (l != null) l.countDown();
    }

    static void onHostActivityPaused() {
        hostLostFocusDuringPin = true;
    }

    static void onHostWindowLostFocus() {
        hostLostFocusDuringPin = true;
    }

    private static boolean isMiuiDevice() {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            java.lang.reflect.Method get = sp.getMethod("get", String.class, String.class);
            String ver = (String) get.invoke(null, "ro.miui.ui.version.name", "");
            if (ver != null && !ver.trim().isEmpty()) return true;
        } catch (Throwable ignored) { }
        return false;
    }

    /**
     * 小米 HyperOS / MIUI 私有 AppOp 10017（创建桌面快捷方式）本地只读探测。
     * 返回值：0=允许，1=拒绝/忽略，2=报错，5=询问，-1=非小米机型或系统不支持该检测。
     */
    private static int checkMiuiShortcutOp(Context ctx) {
        if (ctx == null || !isMiuiDevice()) return -1;
        try {
            AppOpsManager aom = (AppOpsManager) ctx.getSystemService(Context.APP_OPS_SERVICE);
            if (aom == null) return -1;
            java.lang.reflect.Method m = AppOpsManager.class.getMethod(
                    "checkOpNoThrow", int.class, int.class, String.class);
            Object r = m.invoke(aom, 10017, Process.myUid(), ctx.getPackageName());
            if (r instanceof Integer) return ((Integer) r).intValue();
        } catch (Throwable ignored) { }
        return -1;
    }

    /** 一键跳转到本应用权限设置页（优先直达小米/vivo 权限页，其余品牌与兜底跳标准应用详情页）。 */
    static boolean openShortcutPermSettings(Context ctx) {
        if (ctx == null) return false;
        Context app = ctx.getApplicationContext();
        String pkg = app.getPackageName();
        String brand = ((Build.MANUFACTURER == null ? "" : Build.MANUFACTURER) + " "
                + (Build.BRAND == null ? "" : Build.BRAND)).toLowerCase(java.util.Locale.US);

        List<Intent> candidates = new ArrayList<Intent>();
        if (isMiuiDevice()) {
            Intent mi = new Intent("miui.intent.action.APP_PERM_EDITOR");
            mi.setClassName("com.miui.securitycenter",
                    "com.miui.permcenter.permissions.PermissionsEditorActivity");
            mi.putExtra("extra_pkgname", pkg);
            candidates.add(mi);

            Intent mi2 = new Intent("miui.intent.action.APP_PERM_EDITOR");
            mi2.putExtra("extra_pkgname", pkg);
            candidates.add(mi2);
        } else if (brand.contains("vivo") || brand.contains("iqoo")) {
            Intent vi = new Intent();
            vi.setClassName("com.vivo.permissionmanager",
                    "com.vivo.permissionmanager.activity.SoftPermissionDetailActivity");
            vi.putExtra("packagename", pkg);
            candidates.add(vi);
        }

        Intent detail = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + pkg));
        candidates.add(detail);

        for (Intent it : candidates) {
            try {
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                app.startActivity(it);
                return true;
            } catch (Throwable ignored) { }
        }
        return false;
    }

    static String launchAction(Context ctx) {
        return ctx.getPackageName() + ".ACTION_LAUNCH_ARCHIVED";
    }

    static String shortcutId(String pkg) {
        return "arch_" + pkg;
    }

    /** 检查单个 Activity 在包本身未被整包禁用时是否属于有效桌面启动入口。 */
    static boolean isActivityLaunchable(PackageManager pm, ActivityInfo ai) {
        if (ai == null) return false;
        try {
            int st = pm.getComponentEnabledSetting(new ComponentName(ai.packageName, ai.name));
            if (st == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) return true;
            if (st == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                    || st == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER) {
                return false;
            }
        } catch (Throwable ignored) { }
        return ai.enabled;
    }

    /** 供列表组装一次批量查询所有具备桌面图标的包（含已禁用及已对当前用户卸载的系统应用）。 */
    static int queryAllLauncherFlags() {
        return PackageManager.MATCH_DISABLED_COMPONENTS
                | PackageManager.MATCH_DISABLED_UNTIL_USED_COMPONENTS
                | PackageManager.MATCH_UNINSTALLED_PACKAGES;
    }

    /** 查找目标包的桌面启动入口（即使已归档也能找到）；返回 null 表示桌面上无图标。 */
    static ResolveInfo findLauncherEntry(Context ctx, String pkg) {
        if (ctx == null || pkg == null || pkg.isEmpty()) return null;
        try {
            PackageManager pm = ctx.getPackageManager();
            Intent it = new Intent(Intent.ACTION_MAIN);
            it.addCategory(Intent.CATEGORY_LAUNCHER);
            it.setPackage(pkg);
            List<ResolveInfo> list = pm.queryIntentActivities(it, queryAllLauncherFlags());
            if (list == null || list.isEmpty()) return null;
            for (ResolveInfo ri : list) {
                if (ri != null && isActivityLaunchable(pm, ri.activityInfo)) {
                    return ri;
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "查桌面入口失败 " + pkg + ": " + t);
        }
        return null;
    }

    /** 从 codePath（可能是目录或单个 .apk 路径）解析可读的系统 APK 文件路径。 */
    static String findApkFile(String codePath) {
        if (codePath == null) return null;
        String cp = codePath.trim();
        if (cp.isEmpty()) return null;
        java.io.File f = new java.io.File(cp);
        if (f.isFile() && cp.endsWith(".apk")) return f.getAbsolutePath();
        if (f.isDirectory()) {
            java.io.File base = new java.io.File(f, "base.apk");
            if (base.isFile()) return base.getAbsolutePath();
            java.io.File same = new java.io.File(f, f.getName() + ".apk");
            if (same.isFile()) return same.getAbsolutePath();
            java.io.File[] list = f.listFiles();
            if (list != null) {
                for (java.io.File child : list) {
                    if (child != null && child.isFile() && child.getName().endsWith(".apk")) {
                        return child.getAbsolutePath();
                    }
                }
            }
        }
        return null;
    }

    /** 从已对当前用户卸载的系统应用原始 APK 中读取本地化名称。 */
    static String loadLabelFromApk(Context ctx, String apkPath) {
        if (ctx == null || apkPath == null || apkPath.isEmpty()) return null;
        try {
            PackageManager pm = ctx.getPackageManager();
            android.content.pm.PackageInfo pi = pm.getPackageArchiveInfo(apkPath, 0);
            if (pi == null || pi.applicationInfo == null) return null;
            pi.applicationInfo.sourceDir = apkPath;
            pi.applicationInfo.publicSourceDir = apkPath;
            CharSequence cs = pi.applicationInfo.loadLabel(pm);
            if (cs != null) {
                String s = cs.toString().trim();
                if (!s.isEmpty() && !s.equals(pi.packageName)) return s;
            }
        } catch (Throwable ignored) { }
        return null;
    }

    /** 从已对当前用户卸载的系统应用原始 APK 中读取高清原图标（支持 AdaptiveIconDrawable）。 */
    static Drawable loadIconFromApk(Context ctx, String apkPath) {
        if (ctx == null || apkPath == null || apkPath.isEmpty()) return null;
        try {
            PackageManager pm = ctx.getPackageManager();
            android.content.pm.PackageInfo pi = pm.getPackageArchiveInfo(apkPath, 0);
            if (pi == null || pi.applicationInfo == null) return null;
            pi.applicationInfo.sourceDir = apkPath;
            pi.applicationInfo.publicSourceDir = apkPath;
            return pi.applicationInfo.loadIcon(pm);
        } catch (Throwable ignored) { }
        return null;
    }

    // ---------- 持久化「临时唤醒名单」----------

    private static String normalizeMode(String v) {
        if (MODE_BINDER.equals(v)) return MODE_BINDER;
        if (MODE_UNINSTALL.equals(v)) return MODE_UNINSTALL;
        if (MODE_SUSPEND.equals(v)) return MODE_SUSPEND;
        return MODE_DISABLE;
    }

    static boolean isArchiveMode(String v) {
        return MODE_DISABLE.equals(v)
                || MODE_UNINSTALL.equals(v)
                || MODE_BINDER.equals(v)
                || MODE_SUSPEND.equals(v);
    }

    private static Map<String, String> readTempMap(Context ctx) {
        Map<String, String> map = new HashMap<String, String>();
        if (ctx == null) return map;
        try {
            SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(SP_APP, 0);
            String raw = sp.getString(KEY_TEMP_AWAKE, "");
            if (raw == null || raw.isEmpty()) return map;
            JSONObject obj = new JSONObject(raw);
            Iterator<String> it = obj.keys();
            while (it.hasNext()) {
                String k = it.next();
                String v = obj.optString(k, MODE_DISABLE);
                if (k != null && !k.isEmpty()) {
                    map.put(k, normalizeMode(v));
                }
            }
        } catch (Throwable ignored) { }
        return map;
    }

    private static void saveTempMapLocked(Context ctx) {
        if (ctx == null) return;
        try {
            JSONObject obj = new JSONObject();
            for (Map.Entry<String, WatchEntry> e : ACTIVE.entrySet()) {
                obj.put(e.getKey(), e.getValue().mode);
            }
            ctx.getApplicationContext().getSharedPreferences(SP_APP, 0).edit()
                    .putString(KEY_TEMP_AWAKE, obj.toString()).commit();
        } catch (Throwable ignored) { }
    }

    static boolean isTempAwake(Context ctx, String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        synchronized (LOCK) {
            if (ACTIVE.containsKey(pkg)) return true;
        }
        return readTempMap(ctx).containsKey(pkg);
    }

    static Set<String> tempAwakePackages(Context ctx) {
        Set<String> out = new HashSet<String>();
        synchronized (LOCK) {
            out.addAll(ACTIVE.keySet());
        }
        out.addAll(readTempMap(ctx).keySet());
        return out;
    }

    /** 用户在 MineApp 里手动点「还原」时清掉临时唤醒记录与倒计时，避免倒计时结束后又被重新归档。 */
    static void clearTempAwake(Context ctx, String pkg) {
        if (pkg == null || pkg.isEmpty()) return;
        synchronized (LOCK) {
            WatchEntry e = ACTIVE.remove(pkg);
            if (e != null && e.rearchiveRunnable != null) {
                MAIN.removeCallbacks(e.rearchiveRunnable);
                e.rearchiveRunnable = null;
            }
            hasActive = !ACTIVE.isEmpty();
            saveTempMapLocked(ctx);
        }
        A11yService.refreshEventFilter();
    }

    // ---------- 镂空锁头图标合成 ----------

    /**
     * 基于原应用图标实时合成「镂空锁头」自适应快捷方式图标。
     *
     * 采用 216x216（108dp @ 2x）标准自适应画布：外圈 36px 为桌面裁切出血区，
     * 中心 144x144（72dp）安全区内叠加轻暗纱 + 纯矢量空心锁头（外深描边 + 内白线框），
     * 在纯白底图标与纯黑底图标上都清晰可辨，且位于正中，完全避开系统右下角的 MineApp 角标。
     */
    static Icon buildLockedIcon(Context ctx, String pkg, ResolveInfo ri) {
        final int size = 216;
        final int safeInset = 34;
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);

        Drawable orig = loadOriginalDrawable(ctx, pkg, ri);
        if (orig != null) {
            if (Build.VERSION.SDK_INT >= 26 && orig instanceof AdaptiveIconDrawable) {
                AdaptiveIconDrawable aid = (AdaptiveIconDrawable) orig;
                Drawable bg = aid.getBackground();
                Drawable fg = aid.getForeground();
                if (bg != null) {
                    bg.setBounds(0, 0, size, size);
                    bg.draw(canvas);
                } else {
                    canvas.drawColor(0xFFF2F2F2);
                }
                if (fg != null) {
                    fg.setBounds(0, 0, size, size);
                    fg.draw(canvas);
                }
            } else {
                canvas.drawColor(0xFFF4F4F4);
                orig.setBounds(safeInset, safeInset, size - safeInset, size - safeInset);
                orig.draw(canvas);
            }
        } else {
            canvas.drawColor(0xFF3E4A59);
        }

        // 保留原图标明亮色彩，只在右上角安全区内叠加一枚精致小号镂空锁头
        // （完全不遮挡原图标中心主体，也避开系统强制贴在右下角的 MineApp 角标）
        drawHollowLock(canvas, 134f, 80f);

        if (Build.VERSION.SDK_INT >= 26) {
            return Icon.createWithAdaptiveBitmap(bmp);
        }
        return Icon.createWithBitmap(bmp);
    }

    /** Display only. Never probe packages through an ADB command for a thumbnail. */
    static String listIcon(Context ctx, String pkg) {
        if (!RestrictionPolicy.valid(pkg)) return "";
        Bitmap bmp = null;
        try {
            Drawable d = loadOriginalDrawable(ctx, pkg, findLauncherEntry(ctx, pkg));
            if (d == null) return "";
            final int size=72;
            bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            d.setBounds(0, 0, size, size);
            d.draw(new Canvas(bmp));
            // Trim transparent launcher padding without stretching the artwork.
            int[] pixels=new int[size*size];
            bmp.getPixels(pixels,0,size,0,0,size,size);
            int l=size,t=size,r=-1,b=-1;
            for(int p=0;p<pixels.length;p++){
                if((pixels[p]>>>24)<12)continue;
                int x=p%size,y=p/size;
                l=Math.min(l,x);r=Math.max(r,x);
                t=Math.min(t,y);b=Math.max(b,y);
            }
            if(r<0)return "";
            Bitmap trimmed=Bitmap.createBitmap(bmp,l,t,r-l+1,b-t+1);
            if(trimmed!=bmp){bmp.recycle();bmp=trimmed;}
            java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
            if (bmp.compress(Bitmap.CompressFormat.PNG, 100, bytes))
                return android.util.Base64.encodeToString(bytes.toByteArray(), android.util.Base64.NO_WRAP);
        } catch (RuntimeException ignored) {
        } finally {
            if (bmp != null) bmp.recycle();
        }
        return "";
    }

    private static Drawable loadOriginalDrawable(Context ctx, String pkg, ResolveInfo ri) {
        PackageManager pm = ctx.getPackageManager();
        if (ri != null) {
            try {
                Drawable d = ri.loadIcon(pm);
                if (d != null) return d;
            } catch (Throwable ignored) { }
        }
        try {
            ApplicationInfo ai = pm.getApplicationInfo(pkg, queryAllLauncherFlags());
            if (ai != null) return pm.getApplicationIcon(ai);
        } catch (Throwable ignored) { }
        Drawable fromApk = loadIconFromApk(ctx, AdbService.getUninstalledApkPath(pkg));
        if (fromApk != null) return fromApk;
        return null;
    }

    /** 纯矢量绘制精致小号「镂空锁头」（锁梁 + 空心锁身 + 锁孔），双层细描边确保明暗底都锐利。 */
    private static void drawHollowLock(Canvas canvas, float cx, float cy) {
        // 小巧精致比例（锁身 28x21px，整体高约 33px），落在自适应 72dp 安全圆右上象限内
        float bodyW = 28f;
        float bodyH = 21f;
        float bodyLeft = cx - bodyW / 2f;
        float bodyTop = cy - 2f;
        float bodyRight = cx + bodyW / 2f;
        float bodyBottom = bodyTop + bodyH;
        float corner = 5.5f;

        // 锁梁（U 形拱）
        float shackleR = 7.6f;
        float shackleCy = bodyTop - 6.2f;
        Path shackle = new Path();
        shackle.moveTo(cx - shackleR, bodyTop);
        shackle.lineTo(cx - shackleR, shackleCy);
        RectF arch = new RectF(cx - shackleR, shackleCy - shackleR,
                cx + shackleR, shackleCy + shackleR);
        shackle.arcTo(arch, 180f, 180f, false);
        shackle.lineTo(cx + shackleR, bodyTop);

        // 空心锁身
        RectF bodyRect = new RectF(bodyLeft, bodyTop, bodyRight, bodyBottom);

        // 锁孔（精致小圆 + 短竖槽）
        float holeCy = bodyTop + bodyH * 0.43f;
        float holeR = 2.3f;
        float slotTop = holeCy + holeR;
        float slotBottom = bodyTop + bodyH * 0.77f;

        Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
        halo.setStyle(Paint.Style.STROKE);
        halo.setStrokeCap(Paint.Cap.ROUND);
        halo.setStrokeJoin(Paint.Join.ROUND);
        halo.setColor(0x96000000);
        halo.setStrokeWidth(6.2f);

        Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        line.setColor(0xFAFFFFFF);
        line.setStrokeWidth(3.3f);

        canvas.drawPath(shackle, halo);
        canvas.drawRoundRect(bodyRect, corner, corner, halo);
        canvas.drawCircle(cx, holeCy, holeR, halo);
        canvas.drawLine(cx, slotTop, cx, slotBottom, halo);

        canvas.drawPath(shackle, line);
        canvas.drawRoundRect(bodyRect, corner, corner, line);
        canvas.drawCircle(cx, holeCy, holeR, line);
        canvas.drawLine(cx, slotTop, cx, slotBottom, line);
    }

    // ---------- 批量建标（串行队列，兼容 HyperOS 静默与 AOSP 逐个确认）----------

    static String createShortcutsBatch(Context ctx, AdbService service, String pkgsJson) {
        JSONObject out = new JSONObject();
        JSONArray fail = new JSONArray();
        JSONArray skippedNoIcon = new JSONArray();
        int ok = 0;

        List<String> items = new ArrayList<String>();
        try {
            JSONArray in = new JSONArray(pkgsJson);
            for (int i = 0; i < in.length(); i++) {
                String p = in.optString(i, "").trim();
                if (!p.isEmpty()) items.add(p);
            }
        } catch (Throwable ignored) { }

        if (ctx == null || Build.VERSION.SDK_INT < 26) {
            return buildBatchResult(0, items, skippedNoIcon, false);
        }

        ShortcutManager sm = (ShortcutManager) ctx.getSystemService(Context.SHORTCUT_SERVICE);
        if (sm == null || !sm.isRequestPinShortcutSupported()) {
            return buildBatchResult(0, items, skippedNoIcon, false);
        }

        // 过滤无桌面图标的应用：桌面上没图标的软件不能建标
        // （含已对当前用户卸载的系统应用：若 PackageManager 查不到，走 dumpsys package 兜底）
        List<String> validPkgs = new ArrayList<String>();
        Map<String, ResolveInfo> entryMap = new HashMap<String, ResolveInfo>();
        for (String pkg : items) {
            ResolveInfo ri = findLauncherEntry(ctx, pkg);
            if (ri != null) {
                validPkgs.add(pkg);
                entryMap.put(pkg, ri);
            } else {
                if (service != null) service.ensureUninstalledProbed(pkg);
                if (AdbService.isUninstalledLaunchable(pkg)) {
                    validPkgs.add(pkg);
                    entryMap.put(pkg, null);
                } else {
                    skippedNoIcon.put(pkg);
                }
            }
        }

        if (validPkgs.isEmpty()) {
            try {
                out.put("ok", 0);
                out.put("fail", fail);
                out.put("skipped_no_icon", skippedNoIcon.length());
                out.put("supported", true);
                out.put("adb_ok", true);
            } catch (Throwable ignored) { }
            return out.toString();
        }

        // 小米 HyperOS / MIUI 额外管控「桌面快捷方式」（AppOps 10017）：
        // 仅在小米机型且有活跃 shell 通道时尝试静默放行一次。
        if (service != null && isMiuiDevice()) {
            try {
                service.shellQuick("cmd appops set " + ctx.getPackageName()
                        + " 10017 allow 2>/dev/null; true", 2000);
            } catch (Throwable ignored) { }
        }

        boolean needPerm = false;
        pinningBatch = validPkgs.size() > 1;
        try {
            for (int idx = 0; idx < validPkgs.size(); idx++) {
                String pkg = validPkgs.get(idx);
                ResolveInfo ri = entryMap.get(pkg);
                int res = pinOne(ctx, sm, pkg, ri, idx < validPkgs.size() - 1);
                if (res == PIN_OK) {
                    ok++;
                    OpHistory.record(ctx, pkg, "shortcut");
                } else if (res == PIN_NEED_PERM) {
                    needPerm = true;
                    for (int rest = idx; rest < validPkgs.size(); rest++) {
                        fail.put(validPkgs.get(rest));
                    }
                    break;
                } else {
                    fail.put(pkg);
                }
            }
        } finally {
            pinningBatch = false;
            hostResumeLatch = null;
        }

        try {
            out.put("ok", ok);
            out.put("fail", fail);
            out.put("skipped_no_icon", skippedNoIcon.length());
            out.put("supported", true);
            out.put("need_perm", needPerm && ok == 0);
            out.put("adb_ok", true);
        } catch (Throwable ignored) { }
        return out.toString();
    }

    private static String buildBatchResult(int ok, List<String> failedPkgs,
                                           JSONArray skippedNoIcon, boolean supported) {
        JSONObject out = new JSONObject();
        JSONArray fail = new JSONArray();
        for (String p : failedPkgs) fail.put(p);
        try {
            out.put("ok", ok);
            out.put("fail", fail);
            out.put("skipped_no_icon", skippedNoIcon.length());
            out.put("supported", supported);
            out.put("need_perm", !supported);
            out.put("adb_ok", true);
        } catch (Throwable ignored) { }
        return out.toString();
    }

    private static int pinOne(Context ctx, ShortcutManager sm, String pkg,
                              ResolveInfo ri, boolean hasMore) {
        Context app = ctx.getApplicationContext();
        String label = resolveLabel(app, pkg, ri);
        Icon icon = buildLockedIcon(app, pkg, ri);

        Intent launch = new Intent(app, LaunchProxyActivity.class);
        launch.setAction(launchAction(app));
        launch.putExtra(EXTRA_PKG, pkg);
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);

        String id = shortcutId(pkg);
        ShortcutInfo info = new ShortcutInfo.Builder(app, id)
                .setShortLabel(label)
                .setLongLabel(label)
                .setIcon(icon)
                .setIntent(launch)
                .build();

        // 若该快捷方式已经钉在桌面上，直接刷新图标/名称即可，避免重复堆叠或被系统拒绝
        if (isAlreadyPinned(sm, id)) {
            try {
                sm.enableShortcuts(Collections.singletonList(id));
                sm.updateShortcuts(Collections.singletonList(info));
                Log.i(TAG, "快捷方式已存在，已刷新图标与入口: " + pkg);
                return PIN_OK;
            } catch (Throwable t) {
                Log.w(TAG, "刷新已有快捷方式失败 " + pkg + ": " + t);
            }
        }

        // 小米 HyperOS / MIUI 本地精确校验私有权限 10017：若明确被拒绝，立刻提示跳转开启
        int miOp = checkMiuiShortcutOp(app);
        if (miOp == 1 || miOp == 2) {
            Log.w(TAG, "检测到 MIUI 桌面快捷方式权限被拒 (op10017=" + miOp + "): " + pkg);
            return PIN_NEED_PERM;
        }

        final String cbAction = app.getPackageName() + ".PIN_CB." + PIN_SEQ.getAndIncrement();
        final CountDownLatch cbLatch = new CountDownLatch(1);
        final CountDownLatch resumeLatch = new CountDownLatch(1);
        hostResumeLatch = resumeLatch;
        hostLostFocusDuringPin = false;

        BroadcastReceiver rx = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                cbLatch.countDown();
            }
        };
        try {
            IntentFilter f = new IntentFilter(cbAction);
            if (Build.VERSION.SDK_INT >= 33) {
                app.registerReceiver(rx, f, Context.RECEIVER_NOT_EXPORTED);
            } else {
                app.registerReceiver(rx, f);
            }
        } catch (Throwable ignored) { }

        boolean requested = false;
        try {
            Intent cbIntent = new Intent(cbAction);
            cbIntent.setPackage(app.getPackageName());
            int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 23) piFlags |= PendingIntent.FLAG_IMMUTABLE;
            PendingIntent pi = PendingIntent.getBroadcast(app, PIN_SEQ.getAndIncrement(),
                    cbIntent, piFlags);
            requested = sm.requestPinShortcut(info, pi.getIntentSender());
            if (!requested) {
                Log.w(TAG, "requestPinShortcut 返回 false: " + pkg);
                return PIN_NEED_PERM;
            }

            // 等待本次建标落定，并区分三种结果：
            //  1) 静默成功（HyperOS 已授权等）：cbLatch 或 isAlreadyPinned 很快命中 -> PIN_OK；
            //  2) 弹出系统确认框（AOSP / 询问态 ROM）：hostLostFocusDuringPin 变 true -> 等用户确认或关闭弹窗；
            //  3) 既无成功回调、未入 pinned、也未弹任何系统确认框（1.8s 内未失焦）：国产 ROM 静默拦权 -> PIN_NEED_PERM。
            long start = SystemClock.elapsedRealtime();
            long silentCheckAt = start + 1_800L;
            long deadline = start + (hasMore ? 12_000L : 2_500L);
            boolean confirmed = false;
            while (SystemClock.elapsedRealtime() < deadline) {
                if (cbLatch.getCount() == 0 || isAlreadyPinned(sm, id)) {
                    confirmed = true;
                    break;
                }
                if (hostLostFocusDuringPin && resumeLatch.getCount() == 0) {
                    // 用户关闭了系统弹窗：给回调最多 350ms 落地再判断成败
                    try { cbLatch.await(350, TimeUnit.MILLISECONDS); } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                    confirmed = (cbLatch.getCount() == 0 || isAlreadyPinned(sm, id));
                    break;
                }
                if (!hostLostFocusDuringPin && SystemClock.elapsedRealtime() >= silentCheckAt) {
                    Log.w(TAG, "requestPinShortcut 静默未落盘且未弹窗，判定缺少桌面快捷方式权限: " + pkg);
                    return PIN_NEED_PERM;
                }
                try {
                    if (cbLatch.await(180, TimeUnit.MILLISECONDS)) {
                        confirmed = true;
                        break;
                    }
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            if (confirmed) return PIN_OK;
            if (hostLostFocusDuringPin) {
                // 单选在 AOSP 上弹窗可能还在屏幕上等用户点「添加」；已回到前台则说明用户点了取消
                if (!hasMore && resumeLatch.getCount() > 0) return PIN_OK;
                return isAlreadyPinned(sm, id) ? PIN_OK : PIN_FAIL;
            }
            return PIN_NEED_PERM;
        } catch (Throwable t) {
            Log.w(TAG, "创建快捷方式异常 " + pkg + ": " + t);
            return PIN_FAIL;
        } finally {
            hostResumeLatch = null;
            try { app.unregisterReceiver(rx); } catch (Throwable ignored) { }
        }
    }

    private static boolean isAlreadyPinned(ShortcutManager sm, String id) {
        try {
            List<ShortcutInfo> pinned = sm.getPinnedShortcuts();
            if (pinned == null) return false;
            for (ShortcutInfo si : pinned) {
                if (si != null && id.equals(si.getId())) return true;
            }
        } catch (Throwable ignored) { }
        return false;
    }

    private static String resolveLabel(Context ctx, String pkg, ResolveInfo ri) {
        PackageManager pm = ctx.getPackageManager();
        if (ri != null) {
            try {
                CharSequence cs = ri.loadLabel(pm);
                if (cs != null) {
                    String s = cs.toString().trim();
                    if (!s.isEmpty() && !s.equals(pkg)) return s;
                }
            } catch (Throwable ignored) { }
        }
        try {
            ApplicationInfo ai = pm.getApplicationInfo(pkg, queryAllLauncherFlags());
            if (ai != null) {
                CharSequence cs = ai.loadLabel(pm);
                if (cs != null) {
                    String s = cs.toString().trim();
                    if (!s.isEmpty() && !s.equals(pkg)) return s;
                }
            }
        } catch (Throwable ignored) { }
        String fromApk = loadLabelFromApk(ctx, AdbService.getUninstalledApkPath(pkg));
        if (fromApk != null && !fromApk.isEmpty()) return fromApk;
        String mapped = AppNames.MAP.get(pkg);
        return (mapped != null && !mapped.isEmpty()) ? mapped : pkg;
    }

    // ---------- 通道同步（供冷启动的 LaunchProxyActivity / KeepAliveService 复用）----------

    static void syncChannelFromPrefs(Context ctx) {
        if (ctx == null) return;
        Context app = ctx.getApplicationContext();
        try {
            SharedPreferences sp = app.getSharedPreferences(SP_APP, 0);
            String c = sp.getString("execChannel", "adb");
            if (!"root".equals(c) && !"shizuku".equals(c) && !"wifi".equals(c)) c = "adb";
            boolean multi = BuildCfg.IS_MULTI;
            ShizukuShell.enabled = multi && "shizuku".equals(c);
            RootShell.enabled = multi && "root".equals(c);
            AdbService s = AdbService.shared(app, new AdbClient.Log() {
                @Override public void line(String msg) { }
            });
            boolean wantTls = "wifi".equals(c);
            if ("wifi".equals(c) && !s.isTlsMode()) {
                AdbService.enableWirelessMode(app);
            } else if ("adb".equals(c) && s.isTlsMode()) {
                AdbService.disableWireless(app);
            }
        } catch (Throwable t) {
            Log.w(TAG, "同步执行通道失败: " + t);
        }
    }

    // ---------- 临时唤醒与退台自动归档（默认 30s，可设 1–21600s / 6h）----------

    /** 仍在临时唤醒/倒计时窗口内再次点击快捷方式：保留原归档模式并刷新监控计时、取消倒计时。 */
    static void refreshTempLaunch(Context ctx, String pkg) {
        if (ctx == null || pkg == null || pkg.isEmpty()) return;
        String mode = MODE_DISABLE;
        synchronized (LOCK) {
            WatchEntry old = ACTIVE.get(pkg);
            if (old != null) mode = old.mode;
            else {
                String saved = readTempMap(ctx).get(pkg);
                if (saved != null) mode = saved;
            }
        }
        onTempLaunched(ctx, pkg, mode);
    }

    /** 由 LaunchProxyActivity 在完成临时还原并拉起目标应用后登记监控。 */
    static void onTempLaunched(Context ctx, String pkg, String mode) {
        if (ctx == null || pkg == null || pkg.isEmpty()) return;
        Context app = ctx.getApplicationContext();
        String normMode = normalizeMode(mode);
        long now = SystemClock.elapsedRealtime();

        synchronized (LOCK) {
            watcherCtx = app;
            WatchEntry old = ACTIVE.get(pkg);
            if (old != null) {
                if (old.rearchiveRunnable != null) {
                    MAIN.removeCallbacks(old.rearchiveRunnable);
                    old.rearchiveRunnable = null;
                }
                old.mode = normMode;
                old.launchedAt = now;
                old.everForeground = false;
                old.countingDown = false;
                old.countdownSec = 0;
                old.retryCount = 0;
                old.deadlineElapsed = 0L;
                old.deadlineWall = 0L;
            } else {
                ACTIVE.put(pkg, new WatchEntry(pkg, normMode, now));
            }
            hasActive = true;
            saveTempMapLocked(app);
            scheduleNearestAlarmLocked(app);
        }
        A11yService.refreshEventFilter();
        if (!isScreenOnKeepEnabled(app)) {
            ensureWatcherLoopLocked(app);
        } else if (!isInteractive(app)) {
            onScreenOff(app);
        }
        Log.i(TAG, "登记临时唤醒监控: " + pkg + " mode=" + normMode
                + (isScreenOnKeepEnabled(app) ? " (亮屏保活)" : ""));
    }

    /** 进程重启或 KeepAliveService 启动时恢复未完成的临时唤醒监控，防止进程被杀漏回档。 */
    static void restorePersistedWatchers(Context ctx) {
        if (ctx == null) return;
        Context app = ctx.getApplicationContext();
        Map<String, String> saved = readTempMap(app);
        if (saved.isEmpty()) return;
        long now = SystemClock.elapsedRealtime();
        synchronized (LOCK) {
            watcherCtx = app;
            for (Map.Entry<String, String> e : saved.entrySet()) {
                if (!ACTIVE.containsKey(e.getKey())) {
                    WatchEntry we = new WatchEntry(e.getKey(), e.getValue(), now - LAUNCH_GRACE_MS);
                    we.everForeground = true;
                    ACTIVE.put(e.getKey(), we);
                }
            }
            hasActive = !ACTIVE.isEmpty();
        }
        if (hasActive) {
            A11yService.refreshEventFilter();
            if (!isScreenOnKeepEnabled(app)) {
                ensureWatcherLoopLocked(app);
            } else if (!isInteractive(app)) {
                onScreenOff(app);
            }
            Log.i(TAG, "恢复持久化临时唤醒监控数=" + saved.size());
        }
    }

    /** 无障碍窗口变化回调：毫秒级捕获切回原应用或离开前台，加速状态检查。 */
    static void onA11yWindowEvent(Context ctx, String eventPkg) {
        if (!hasActive || ctx == null || eventPkg == null) return;
        Context app = ctx.getApplicationContext();
        if (isScreenOnKeepEnabled(app)) return;
        boolean touched = false;
        synchronized (LOCK) {
            WatchEntry hit = ACTIVE.get(eventPkg);
            if (hit != null) {
                hit.everForeground = true;
                if (hit.countingDown) {
                    if (hit.rearchiveRunnable != null) {
                        MAIN.removeCallbacks(hit.rearchiveRunnable);
                        hit.rearchiveRunnable = null;
                    }
                    hit.countingDown = false;
                    hit.countdownSec = 0;
                    hit.deadlineElapsed = 0L;
                    hit.deadlineWall = 0L;
                    scheduleNearestAlarmLocked(app);
                    Log.i(TAG, "用户切回前台，取消自动归档倒计时: " + eventPkg);
                }
                return;
            }
            if (!eventPkg.equals(app.getPackageName())) {
                touched = !ACTIVE.isEmpty();
            }
        }
        if (touched) triggerCheckAsync(app);
    }

    /** 亮屏广播回调：开启「建标亮屏保活」时，未到期的息屏倒计时立刻取消、继续保活；已满期则补归档。 */
    static void onScreenOn(Context ctx) {
        if (!hasActive || ctx == null) return;
        final Context app = ctx.getApplicationContext();
        if (!isScreenOnKeepEnabled(app)) return;
        long nowEl = SystemClock.elapsedRealtime();
        long nowWall = System.currentTimeMillis();
        List<WatchEntry> expiredDue = new ArrayList<WatchEntry>();
        int cancelled = 0;
        synchronized (LOCK) {
            for (WatchEntry e : ACTIVE.values()) {
                if (!e.countingDown) continue;
                boolean expired = (e.deadlineElapsed > 0L && nowEl >= e.deadlineElapsed)
                        || (e.deadlineWall > 0L && nowWall >= e.deadlineWall);
                if (expired) {
                    expiredDue.add(e);
                } else {
                    if (e.rearchiveRunnable != null) {
                        MAIN.removeCallbacks(e.rearchiveRunnable);
                        e.rearchiveRunnable = null;
                    }
                    e.countingDown = false;
                    e.countdownSec = 0;
                    e.retryCount = 0;
                    e.deadlineElapsed = 0L;
                    e.deadlineWall = 0L;
                    cancelled++;
                }
            }
            scheduleNearestAlarmLocked(app);
        }
        if (cancelled > 0) {
            Log.i(TAG, "亮屏取消建标息屏倒计时，继续保活 count=" + cancelled);
        }
        for (final WatchEntry e : expiredDue) {
            WATCH_EXEC.execute(new Runnable() {
                @Override public void run() {
                    executeRearchive(app, e, true);
                }
            });
        }
    }

    /** 锁屏广播回调：锁屏即视为离开前台，立刻触发退台自动归档倒计时。 */
    static void onScreenOff(Context ctx) {
        if (!hasActive || ctx == null) return;
        Context app = ctx.getApplicationContext();
        List<WatchEntry> toStart = new ArrayList<WatchEntry>();
        synchronized (LOCK) {
            watcherCtx = app;
            for (WatchEntry e : ACTIVE.values()) {
                if (!e.countingDown) {
                    e.everForeground = true;
                    e.countingDown = true;
                    toStart.add(e);
                }
            }
        }
        for (WatchEntry e : toStart) {
            startCountdown(app, e, "screen_off");
        }
    }

    private static void ensureWatcherLoopLocked(final Context app) {
        synchronized (LOCK) {
            watcherCtx = app;
            if (watchScheduled) return;
            watchScheduled = true;
        }
        MAIN.postDelayed(WATCH_TICK, WATCH_INTERVAL_MS);
    }

    private static final Runnable WATCH_TICK = new Runnable() {
        @Override public void run() {
            Context app;
            boolean active;
            synchronized (LOCK) {
                active = !ACTIVE.isEmpty();
                app = watcherCtx;
                if (!active || (app != null && isScreenOnKeepEnabled(app))) {
                    watchScheduled = false;
                    if (!active) hasActive = false;
                    A11yService.refreshEventFilter();
                    return;
                }
            }
            if (app != null) triggerCheckAsync(app);
            MAIN.postDelayed(this, WATCH_INTERVAL_MS);
        }
    };

    private static void triggerCheckAsync(final Context app) {
        if (checkRunning) return;
        checkRunning = true;
        WATCH_EXEC.execute(new Runnable() {
            @Override public void run() {
                try {
                    checkForegroundState(app);
                } catch (Throwable t) {
                    Log.w(TAG, "检查前台状态异常: " + t);
                } finally {
                    checkRunning = false;
                }
            }
        });
    }

    /**
     * 供 KeepAliveService 周期性检查到期的长倒计时（如 300s / 3000s / 21600s）：
     * Handler.postDelayed 基于 uptimeMillis，息屏深睡期间会暂停计时；
     * 这里按 elapsedRealtime / wallClock 兜底触发，确保最长 6 小时的保活时间也不会漂移漏归档。
     */
    static void checkDueDeadlines(Context ctx) {
        if (!hasActive || ctx == null) return;
        final Context app = ctx.getApplicationContext();
        WATCH_EXEC.execute(new Runnable() {
            @Override public void run() {
                runDueDeadlinesSync(app, false);
            }
        });
    }

    private static void runDueDeadlinesSync(Context app, boolean fromAlarm) {
        if (!hasActive || app == null) return;
        long nowEl = SystemClock.elapsedRealtime();
        long nowWall = System.currentTimeMillis();
        long slack = fromAlarm ? 2000L : 0L;
        List<WatchEntry> due = new ArrayList<WatchEntry>();
        synchronized (LOCK) {
            for (WatchEntry e : ACTIVE.values()) {
                if (e.countingDown && ((e.deadlineElapsed > 0L && nowEl + slack >= e.deadlineElapsed)
                        || (e.deadlineWall > 0L && nowWall + slack >= e.deadlineWall))) {
                    due.add(e);
                }
            }
        }
        for (WatchEntry e : due) {
            executeRearchive(app, e, false);
        }
    }

    private static void checkForegroundState(Context app) {
        if (isScreenOnKeepEnabled(app)) {
            if (!isInteractive(app)) {
                onScreenOff(app);
                runDueDeadlinesSync(app, false);
            }
            return;
        }
        List<WatchEntry> snapshot;
        synchronized (LOCK) {
            if (ACTIVE.isEmpty()) return;
            snapshot = new ArrayList<WatchEntry>(ACTIVE.values());
        }

        String fg = detectForegroundPkg(app);
        if (fg == null || fg.isEmpty()) return;

        long now = SystemClock.elapsedRealtime();
        long nowWall = System.currentTimeMillis();
        boolean locked = "__LOCKED__".equals(fg);
        String selfPkg = app.getPackageName();

        List<WatchEntry> toStart = new ArrayList<WatchEntry>();
        List<WatchEntry> dueNow = new ArrayList<WatchEntry>();
        synchronized (LOCK) {
            for (WatchEntry e : snapshot) {
                if (!ACTIVE.containsKey(e.pkg)) continue;
                if (e.pkg.equals(fg)) {
                    e.everForeground = true;
                    if (e.countingDown) {
                        if (e.rearchiveRunnable != null) {
                            MAIN.removeCallbacks(e.rearchiveRunnable);
                            e.rearchiveRunnable = null;
                        }
                        e.countingDown = false;
                        e.countdownSec = 0;
                        e.deadlineElapsed = 0L;
                        e.deadlineWall = 0L;
                        scheduleNearestAlarmLocked(app);
                        Log.i(TAG, "检测到回到前台，取消倒计时: " + e.pkg);
                    }
                    continue;
                }
                // 刚拉起目标应用的几秒内，容忍 LaunchProxyActivity 过渡或冷启动尚未进入顶层
                if (!locked && !e.everForeground && (now - e.launchedAt) < LAUNCH_GRACE_MS) {
                    continue;
                }
                if (!locked && !e.everForeground && selfPkg.equals(fg)
                        && (now - e.launchedAt) < (LAUNCH_GRACE_MS + 1500L)) {
                    continue;
                }
                if (!e.countingDown) {
                    e.everForeground = true;
                    e.countingDown = true;
                    toStart.add(e);
                } else if ((e.deadlineElapsed > 0L && now >= e.deadlineElapsed)
                        || (e.deadlineWall > 0L && nowWall >= e.deadlineWall)) {
                    dueNow.add(e);
                }
            }
        }

        for (WatchEntry e : toStart) {
            startCountdown(app, e, "fg=" + fg);
        }
        for (WatchEntry e : dueNow) {
            executeRearchive(app, e, false);
        }
    }

    /**
     * 按「包名 + 当前保活时长」判定是否需要弹出退台倒计时提示：
     *  - 同一应用在保活时长未变化的前提下只提示一次（持久化到 SharedPreferences）；
     *  - 保活时长变更后（与该应用上次已提示时长不同）再次提示一次并刷新记录；
     *  - 息屏 / 锁屏触发时不弹窗也不消耗本次提示机会，避免用户未看到就被吞掉。
     */
    private static boolean consumeCountdownToastPrompt(Context app, String pkg, int sec, String reason) {
        if (app == null || pkg == null || pkg.isEmpty() || sec <= 0) return false;
        if ("screen_off".equals(reason) || "fg=__LOCKED__".equals(reason)) return false;
        try {
            PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
            if (pm != null && !pm.isInteractive()) return false;
        } catch (Throwable ignored) { }
        synchronized (LOCK) {
            try {
                SharedPreferences sp = app.getApplicationContext().getSharedPreferences(SP_APP, 0);
                String raw = sp.getString(KEY_TOAST_PROMPTED, "");
                JSONObject obj;
                try {
                    obj = (raw != null && !raw.isEmpty()) ? new JSONObject(raw) : new JSONObject();
                } catch (Throwable ignored) {
                    obj = new JSONObject();
                }
                int prev = obj.optInt(pkg, -1);
                if (prev == sec) {
                    return false;
                }
                obj.put(pkg, sec);
                sp.edit().putString(KEY_TOAST_PROMPTED, obj.toString()).commit();
                return true;
            } catch (Throwable t) {
                Log.w(TAG, "读写退台提示去重状态失败: " + t);
                return true;
            }
        }
    }

    private static void startCountdown(final Context app, final WatchEntry e, String reason) {
        final int sec = getKeepAliveSec(app);
        final long delayMs = sec * 1000L;
        long nowEl = SystemClock.elapsedRealtime();
        long nowWall = System.currentTimeMillis();
        boolean showPrompt = consumeCountdownToastPrompt(app, e.pkg, sec, reason);
        if (showPrompt) {
            Log.i(TAG, "离开前台(" + reason + ")，开始 " + sec + "s 自动归档倒计时(首次提示): " + e.pkg);
            showToast(app, sec + "s后该应用自动归档，后续不重复提示");
        } else {
            Log.i(TAG, "离开前台(" + reason + ")，开始 " + sec + "s 自动归档倒计时(静默): " + e.pkg);
        }

        final Runnable task = new Runnable() {
            @Override public void run() {
                WATCH_EXEC.execute(new Runnable() {
                    @Override public void run() {
                        executeRearchive(app, e, false);
                    }
                });
            }
        };
        synchronized (LOCK) {
            if (!ACTIVE.containsKey(e.pkg) || !e.countingDown) return;
            if (e.rearchiveRunnable != null) MAIN.removeCallbacks(e.rearchiveRunnable);
            e.countdownSec = sec;
            e.deadlineElapsed = nowEl + delayMs;
            e.deadlineWall = nowWall + delayMs;
            e.rearchiveRunnable = task;
            scheduleNearestAlarmLocked(app);
        }
        MAIN.postDelayed(task, delayMs);
    }

    private static void executeRearchive(Context app, WatchEntry e, boolean fromExpiredScreenOff) {
        final int sec;
        synchronized (LOCK) {
            WatchEntry cur = ACTIVE.get(e.pkg);
            if (cur == null || !cur.countingDown) return;
            if (cur.rearchiveRunnable != null) {
                MAIN.removeCallbacks(cur.rearchiveRunnable);
                cur.rearchiveRunnable = null;
            }
            sec = cur.countdownSec > 0 ? cur.countdownSec : getKeepAliveSec(app);
        }

        if (isScreenOnKeepEnabled(app)) {
            // 建标亮屏保活开启时：亮屏即继续保活；仅在息屏倒计时真正跑满后才归档
            if (!fromExpiredScreenOff && isInteractive(app)) {
                synchronized (LOCK) {
                    e.countingDown = false;
                    e.countdownSec = 0;
                    e.deadlineElapsed = 0L;
                    e.deadlineWall = 0L;
                    e.rearchiveRunnable = null;
                    scheduleNearestAlarmLocked(app);
                }
                Log.i(TAG, "倒计时终点检测到已亮屏，中止归档并继续保活: " + e.pkg);
                return;
            }
        } else {
            // 最终复核：若用户在倒计时终点刚好切回目标应用且屏幕亮着，取消归档
            String fg = detectForegroundPkg(app);
            if (e.pkg.equals(fg)) {
                synchronized (LOCK) {
                    e.countingDown = false;
                    e.countdownSec = 0;
                    e.deadlineElapsed = 0L;
                    e.deadlineWall = 0L;
                    e.rearchiveRunnable = null;
                    scheduleNearestAlarmLocked(app);
                }
                Log.i(TAG, "倒计时终点检测到已回前台，中止归档: " + e.pkg);
                return;
            }
        }

        syncChannelFromPrefs(app);
        AdbService svc = AdbService.shared(app, new AdbClient.Log() {
            @Override public void line(String msg) { }
        });
        boolean ok = svc.archiveOneWithMode(e.pkg, e.mode);
        if (ok) {
            synchronized (LOCK) {
                ACTIVE.remove(e.pkg);
                hasActive = !ACTIVE.isEmpty();
                saveTempMapLocked(app);
                scheduleNearestAlarmLocked(app);
            }
            A11yService.refreshEventFilter();
            Log.i(TAG, "已执行 " + sec + "s 自动归档: " + e.pkg + " mode=" + e.mode);
            showToast(app, "已执行" + sec + "s自动归档");
        } else {
            // 通道短暂波动：最多限次重试 3 次，避免 ADB 断开时在息屏期间反复唤醒耗电
            synchronized (LOCK) {
                WatchEntry cur = ACTIVE.get(e.pkg);
                if (cur != null) {
                    cur.rearchiveRunnable = null;
                    if (isScreenOnKeepEnabled(app) && !isInteractive(app) && cur.retryCount < 3) {
                        cur.retryCount++;
                        cur.countingDown = true;
                        cur.deadlineElapsed = SystemClock.elapsedRealtime() + 30_000L;
                        cur.deadlineWall = System.currentTimeMillis() + 30_000L;
                    } else {
                        cur.countingDown = false;
                        cur.countdownSec = 0;
                        cur.deadlineElapsed = 0L;
                        cur.deadlineWall = 0L;
                    }
                }
                scheduleNearestAlarmLocked(app);
            }
            Log.w(TAG, sec + "s 自动归档失败，将稍后重试: " + e.pkg);
        }
    }

    /** 检测当前顶层前台包名；锁屏/息屏返回 "__LOCKED__"。 */
    private static String detectForegroundPkg(Context app) {
        try {
            PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
            if (pm != null && !pm.isInteractive()) return "__LOCKED__";
        } catch (Throwable ignored) { }
        try {
            KeyguardManager km = (KeyguardManager) app.getSystemService(Context.KEYGUARD_SERVICE);
            if (km != null && km.isKeyguardLocked()) return "__LOCKED__";
        } catch (Throwable ignored) { }

        syncChannelFromPrefs(app);
        AdbService svc = AdbService.shared(app, new AdbClient.Log() {
            @Override public void line(String msg) { }
        });
        return svc.detectTopFocusedPkg();
    }

    static void showToast(final Context ctx, final String msg) {
        if (ctx == null || msg == null) return;
        final Context app = ctx.getApplicationContext();
        MAIN.post(new Runnable() {
            @Override public void run() {
                try {
                    if (lastToast != null) lastToast.cancel();
                    lastToast = Toast.makeText(app, msg, Toast.LENGTH_SHORT);
                    lastToast.show();
                } catch (Throwable t) {
                    Log.w(TAG, "Toast 弹出失败: " + t);
                }
            }
        });
    }
}
