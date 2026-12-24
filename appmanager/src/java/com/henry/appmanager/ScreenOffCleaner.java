package com.henry.appmanager;

import android.app.ActivityManager;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONObject;

/**
 * 息屏后自动清理内存（默认关闭，性能调优页可开关并自定义等待时间 1–180 分钟）。
 *
 * 设计要点：
 *  1. 零常驻轮询：仅在开关开启且收到 ACTION_SCREEN_OFF 后登记单次不精确唤醒闹钟
 *     （AlarmManager.setAndAllowWhileIdle + ELAPSED_REALTIME_WAKEUP，无需 SCHEDULE_EXACT_ALARM
 *     与 WAKE_LOCK 权限），并配 Handler.postDelayed 兜底；
 *  2. 亮屏即撤：等待期间用户点亮屏幕立即取消定时，整个息屏周期内最多触发 1 次；
 *  3. 安全清理：只执行 `am kill-all` 回收可安全清理的后台/缓存进程，不标记 stopped、
 *     不强停音乐/导航/VPN/闹钟/推送及本应用自身；且仅使用当前已静默就绪的调试通道，
 *     息屏期间绝不拉起无线调试授权弹窗，也不打断正在进行的 AOT 编译。
 */
final class ScreenOffCleaner {

    private static final String TAG = "ScreenOffCleaner";
    private static final String KEY_ENABLED = "screen_off_clean";
    private static final String KEY_DELAY_MIN = "screen_off_clean_min";
    private static final String KEY_LAST_AT = "screen_off_clean_last_at";
    private static final String KEY_LAST_MB = "screen_off_clean_last_mb";
    private static final String EXTRA_SEQ = "seq";
    private static final int REQ_CODE = 55601;

    static final int DEFAULT_DELAY_MIN = 5;
    static final int MIN_DELAY_MIN = 1;
    static final int MAX_DELAY_MIN = 180;

    private static final Object LOCK = new Object();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static volatile long sessionSeq = 0L;
    private static volatile long dueElapsed = 0L;
    private static volatile boolean cleanedForSession = false;
    private static Runnable pendingRunnable;
    private static BroadcastReceiver alarmReceiver;
    private static Context registeredCtx;
    private static AdbService boundService;

    private ScreenOffCleaner() { }

    static boolean isEnabled(Context ctx) {
        if (ctx == null) return false;
        try {
            return appCtx(ctx).getSharedPreferences("app", 0).getBoolean(KEY_ENABLED, false);
        } catch (Throwable ignored) {
            return false;
        }
    }

    static void setEnabled(Context ctx, boolean on) {
        if (ctx == null) return;
        Context app = appCtx(ctx);
        try {
            app.getSharedPreferences("app", 0).edit().putBoolean(KEY_ENABLED, on).commit();
        } catch (Throwable ignored) { }
        if (!on) {
            cancel(app);
        }
        Log.i(TAG, "息屏后清理内存开关=" + on + " delay=" + getDelayMin(app) + "m");
    }

    static int getDelayMin(Context ctx) {
        if (ctx == null) return DEFAULT_DELAY_MIN;
        try {
            int v = appCtx(ctx).getSharedPreferences("app", 0).getInt(KEY_DELAY_MIN, DEFAULT_DELAY_MIN);
            return clampDelayMin(v);
        } catch (Throwable ignored) {
            return DEFAULT_DELAY_MIN;
        }
    }

    static int setDelayMin(Context ctx, int mins) {
        int clamped = clampDelayMin(mins);
        if (ctx == null) return clamped;
        Context app = appCtx(ctx);
        try {
            app.getSharedPreferences("app", 0).edit().putInt(KEY_DELAY_MIN, clamped).commit();
        } catch (Throwable ignored) { }
        Log.i(TAG, "息屏清理等待时间=" + clamped + "m");
        return clamped;
    }

    static int clampDelayMin(int mins) {
        if (mins < MIN_DELAY_MIN) return MIN_DELAY_MIN;
        if (mins > MAX_DELAY_MIN) return MAX_DELAY_MIN;
        return mins;
    }

    static long lastCleanAt(Context ctx) {
        if (ctx == null) return 0L;
        try {
            return appCtx(ctx).getSharedPreferences("app", 0).getLong(KEY_LAST_AT, 0L);
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    static int lastFreedMb(Context ctx) {
        if (ctx == null) return 0;
        try {
            return appCtx(ctx).getSharedPreferences("app", 0).getInt(KEY_LAST_MB, 0);
        } catch (Throwable ignored) {
            return 0;
        }
    }

    static String diagnosticSummary(Context ctx) {
        JSONObject o = new JSONObject();
        try {
            o.put("enabled", isEnabled(ctx));
            o.put("delay_min", getDelayMin(ctx));
            o.put("last_at", lastCleanAt(ctx));
            o.put("last_freed_mb", lastFreedMb(ctx));
            o.put("armed", dueElapsed > 0L && !cleanedForSession);
        } catch (Throwable ignored) { }
        return o.toString();
    }

    /** 在 KeepAliveService.onCreate() 中注册非导出内部闹钟接收器。 */
    static void register(Context ctx, AdbService svc) {
        if (ctx == null) return;
        final Context app = appCtx(ctx);
        synchronized (LOCK) {
            boundService = svc;
            if (alarmReceiver != null) return;
            alarmReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent intent) {
                    long seq = intent == null ? -1L : intent.getLongExtra(EXTRA_SEQ, -1L);
                    AdbService s = boundService != null ? boundService : AdbService.shared(app, null);
                    if (!claimExecution(app, seq, true)) return;
                    final PendingResult pr = goAsync();
                    try {
                        startCleanThread(app, s, pr);
                    } catch (Throwable t) {
                        Log.w(TAG, "启动清理线程失败: " + t);
                        try { pr.finish(); } catch (Throwable ignored) { }
                    }
                }
            };
            registeredCtx = app;
            IntentFilter f = new IntentFilter(alarmAction(app));
            try {
                if (Build.VERSION.SDK_INT >= 33) {
                    app.registerReceiver(alarmReceiver, f, Context.RECEIVER_NOT_EXPORTED);
                } else {
                    app.registerReceiver(alarmReceiver, f);
                }
            } catch (Throwable t) {
                Log.w(TAG, "注册息屏清理广播接收器失败: " + t);
                alarmReceiver = null;
                registeredCtx = null;
            }
        }
    }

    /** 在 KeepAliveService.onDestroy() 中清理定时并反注册接收器。 */
    static void unregister(Context ctx) {
        cancel(ctx);
        synchronized (LOCK) {
            if (alarmReceiver != null && registeredCtx != null) {
                try { registeredCtx.unregisterReceiver(alarmReceiver); } catch (Throwable ignored) { }
            }
            alarmReceiver = null;
            registeredCtx = null;
            boundService = null;
        }
    }

    /** 收到 ACTION_SCREEN_OFF 时按配置登记单次清理计划；默认关闭时零开销直接返回。 */
    static void onScreenOff(Context ctx, AdbService svc) {
        if (ctx == null || !isEnabled(ctx)) return;
        final Context app = appCtx(ctx);
        final int delayMin = getDelayMin(app);
        final long delayMs = delayMin * 60_000L;
        final long seq;
        final long triggerAt;

        synchronized (LOCK) {
            if (svc != null) boundService = svc;
            cancelLocked(app);
            seq = ++sessionSeq;
            cleanedForSession = false;
            triggerAt = SystemClock.elapsedRealtime() + delayMs;
            dueElapsed = triggerAt;

            final AdbService targetSvc = boundService != null ? boundService : AdbService.shared(app, null);
            pendingRunnable = new Runnable() {
                @Override
                public void run() {
                    if (!claimExecution(app, seq, false)) return;
                    startCleanThread(app, targetSvc, null);
                }
            };
            MAIN.postDelayed(pendingRunnable, delayMs);
            scheduleAlarmLocked(app, seq, triggerAt);
        }
        Log.i(TAG, "息屏已登记清理内存计划: delay=" + delayMin + "m seq=" + seq);
    }

    /** 收到 ACTION_SCREEN_ON 时立刻撤销待执行计划，亮屏绝不误清。 */
    static void onScreenOn(Context ctx) {
        if (dueElapsed == 0L && pendingRunnable == null) return;
        cancel(ctx);
        Log.i(TAG, "亮屏取消待执行的息屏清理计划");
    }

    /** 供 KeepAliveService 息屏 tick 兜底检查（防止个别 ROM 延迟闹钟）。 */
    static void checkDue(Context ctx, AdbService svc) {
        long due = dueElapsed;
        if (due == 0L || cleanedForSession || ctx == null) return;
        if (SystemClock.elapsedRealtime() < due) return;
        Context app = appCtx(ctx);
        long seq = sessionSeq;
        if (!claimExecution(app, seq, false)) return;
        startCleanThread(app, svc != null ? svc : AdbService.shared(app, null), null);
    }

    static void cancel(Context ctx) {
        Context app = ctx == null ? registeredCtx : appCtx(ctx);
        synchronized (LOCK) {
            sessionSeq++;
            cleanedForSession = false;
            cancelLocked(app);
        }
    }

    private static void cancelLocked(Context app) {
        dueElapsed = 0L;
        if (pendingRunnable != null) {
            MAIN.removeCallbacks(pendingRunnable);
            pendingRunnable = null;
        }
        if (app != null) {
            try {
                AlarmManager am = (AlarmManager) app.getSystemService(Context.ALARM_SERVICE);
                PendingIntent pi = buildPendingIntent(app, 0L, PendingIntent.FLAG_NO_CREATE);
                if (am != null && pi != null) {
                    am.cancel(pi);
                    pi.cancel();
                }
            } catch (Throwable ignored) { }
        }
    }

    private static void scheduleAlarmLocked(Context app, long seq, long triggerAtElapsed) {
        try {
            AlarmManager am = (AlarmManager) app.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            PendingIntent pi = buildPendingIntent(app, seq, PendingIntent.FLAG_UPDATE_CURRENT);
            if (pi == null) return;
            if (Build.VERSION.SDK_INT >= 23) {
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAtElapsed, pi);
            } else {
                am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAtElapsed, pi);
            }
        } catch (Throwable t) {
            Log.w(TAG, "登记息屏清理闹钟失败（保留 Handler 兜底）: " + t);
        }
    }

    private static PendingIntent buildPendingIntent(Context app, long seq, int extraFlags) {
        Intent it = new Intent(alarmAction(app));
        it.setPackage(app.getPackageName());
        it.putExtra(EXTRA_SEQ, seq);
        int flags = extraFlags;
        if (Build.VERSION.SDK_INT >= 23) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        return PendingIntent.getBroadcast(app, REQ_CODE, it, flags);
    }

    private static String alarmAction(Context app) {
        return app.getPackageName() + ".ACTION_SCREEN_OFF_CLEAN";
    }

    /**
     * 原子认领本次息屏清理资格：保证每个息屏周期严格最多执行 1 次，
     * 并在亮屏、关闭开关或正在 AOT 编译时直接放弃。
     */
    private static boolean claimExecution(Context app, long expectedSeq, boolean fromAlarm) {
        synchronized (LOCK) {
            if (expectedSeq != sessionSeq || cleanedForSession || dueElapsed == 0L) {
                return false;
            }
            if (!isEnabled(app)) {
                cancelLocked(app);
                return false;
            }
            if (isInteractive(app)) {
                cancelLocked(app);
                return false;
            }
            if (!fromAlarm && SystemClock.elapsedRealtime() + 2000L < dueElapsed) {
                return false;
            }
            if (AdbService.isCompiling()) {
                Log.i(TAG, "正在进行 AOT 编译，跳过本次息屏清理");
                cleanedForSession = true;
                cancelLocked(app);
                return false;
            }
            cleanedForSession = true;
            cancelLocked(app);
            return true;
        }
    }

    private static void startCleanThread(final Context app, final AdbService svc,
                                         final BroadcastReceiver.PendingResult pr) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    executeClean(app, svc);
                } catch (Throwable t) {
                    Log.w(TAG, "息屏清理执行异常: " + t);
                } finally {
                    if (pr != null) {
                        try { pr.finish(); } catch (Throwable ignored) { }
                    }
                }
            }
        }, "screen-off-clean").start();
    }

    private static void executeClean(Context app, AdbService svc) {
        if (svc == null || !isEnabled(app) || isInteractive(app) || AdbService.isCompiling()) {
            return;
        }
        long beforeAvail = readAvailMemBytes(app);
        long t0 = SystemClock.elapsedRealtime();
        boolean ok = svc.runQuietShell("am kill-all", 8000);
        if (!ok) {
            Log.i(TAG, "息屏清理跳过：当前无静默可用调试通道");
            return;
        }
        try { Thread.sleep(300L); } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
        long afterAvail = readAvailMemBytes(app);
        int freedMb = (beforeAvail > 0L && afterAvail > beforeAvail)
                ? (int) ((afterAvail - beforeAvail) / (1024L * 1024L)) : 0;
        long nowWall = System.currentTimeMillis();
        try {
            app.getSharedPreferences("app", 0).edit()
                    .putLong(KEY_LAST_AT, nowWall)
                    .putInt(KEY_LAST_MB, freedMb)
                    .apply();
        } catch (Throwable ignored) { }
        Log.i(TAG, "息屏清理内存完成: delay=" + getDelayMin(app) + "m cost="
                + (SystemClock.elapsedRealtime() - t0) + "ms freed=" + freedMb
                + "MB avail=" + (afterAvail / (1024L * 1024L)) + "MB");
    }

    private static long readAvailMemBytes(Context app) {
        try {
            ActivityManager am = (ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return 0L;
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            return mi.availMem;
        } catch (Throwable ignored) {
            return 0L;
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

    private static Context appCtx(Context ctx) {
        Context app = ctx.getApplicationContext();
        return app != null ? app : ctx;
    }
}
