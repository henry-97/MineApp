package com.henry.appmanager;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.BatteryManager;
import android.util.Log;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 「保持 AOT」状态机与夜间自动补编引擎。
 *
 * 规则（与用户确认口径严格一致）：
 *  1) 名单从每次打开开关那一刻算起：
 *     - 关闭开关：立即清空历史名单与待补队列；关闭期间更新过的应用，之后重开也不会补；
 *     - 打开开关：立刻快照当前处于 status=speed 的第三方应用及其当前 versionCode 作为新基线。
 *  2) 手动退回预编译不再补：
 *     - 在 App 内手动关闭某应用 AOT → 立即从保持名单与待补队列移除；
 *     - 若未发生软件更新（versionCode 未变）但预编译状态已不是 speed（外部手动退回）→
 *       同样移出名单，不补编。
 *  3) 仅在「夜间 02:00–05:00 + 充电且满电 + 息屏」时工作：
 *     - 仅当名单中的应用因软件更新（versionCode 变化）导致预编译失效时，依次补编
 *       （单次只编 1 个、两次编译间隔 ≥ 30 秒，失败 2 次放弃）。
 */
final class AotKeeper {

    private static final String TAG = "AotKeeper";
    private static final String SP = "app";
    private static final String KEY_KEEP = "aot_keep";
    private static final String KEY_CANCEL = "aot_cancel";
    private static final String KEY_VER_MAP = "aot_done_ver";
    private static final String KEY_PENDING = "aot_pending";
    private static final String KEY_DONE_CNT = "aot_done_count";
    private static final String KEY_PEND_CNT = "aot_pending_count";
    private static final String KEY_FAIL_CNT = "aot_fail_count";
    private static final String KEY_SNAP_OK = "aot_snapshot_ready";

    private static final long MIN_COMPILE_GAP_MS = 30_000L;
    private static final long DIFF_CHECK_GAP_MS = 10 * 60_000L;
    private static final long SNAP_FAIL_BACKOFF_MS = 5 * 60_000L;

    private static final Object LOCK = new Object();
    private static volatile long lastCompileAt = 0L;
    private static volatile long lastDiffCheckAt = 0L;
    private static volatile long lastSnapFailAt = 0L;

    private AotKeeper() { }

    static boolean isEnabled(Context ctx) {
        if (ctx == null) return false;
        try {
            return sp(ctx).getBoolean(KEY_KEEP, false);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 切换「保持 AOT」开关。
     * 关闭：清空全部基线名单、待补队列与失败计数；
     * 打开：清空旧状态并立刻以当前时刻的已 AOT 第三方应用建立全新基线。
     */
    static boolean setEnabled(Context ctx, AdbService svc, boolean on) {
        if (ctx == null) return false;
        Context app = ctx.getApplicationContext();
        synchronized (LOCK) {
            clearAllStateLocked(app, on);
        }
        if (on && svc != null) {
            captureBaselineSnapshot(app, svc);
        }
        return true;
    }

    /** 在 App 内手动关闭某应用 AOT：立刻从保持名单与待补队列移除，绝不再自动补编。 */
    static void onManualAotOff(Context ctx, String pkg) {
        if (ctx == null || pkg == null || pkg.isEmpty()) return;
        Context app = ctx.getApplicationContext();
        synchronized (LOCK) {
            Map<String, Long> verMap = readVerMapLocked(app);
            Set<String> pending = readPendingLocked(app);
            boolean changed = (verMap.remove(pkg) != null) | pending.remove(pkg);
            if (changed) {
                sp(app).edit().remove("aot_fail_" + pkg).apply();
                saveStateLocked(app, verMap, pending);
                Log.i(TAG, "手动关闭预编译，已移出保持名单: " + pkg);
            }
        }
    }

    /** 在 App 内手动开启某应用 AOT：若「保持 AOT」当前已开启，同步纳入保持名单并记录当前版本号。 */
    static void onManualAotOn(Context ctx, String pkg) {
        if (ctx == null || pkg == null || pkg.isEmpty()) return;
        Context app = ctx.getApplicationContext();
        long ver = currentVersionCode(app, pkg);
        if (ver < 0) return;
        synchronized (LOCK) {
            if (!sp(app).getBoolean(KEY_KEEP, false)) return;
            Map<String, Long> verMap = readVerMapLocked(app);
            Set<String> pending = readPendingLocked(app);
            verMap.put(pkg, ver);
            pending.remove(pkg);
            sp(app).edit().remove("aot_fail_" + pkg).apply();
            saveStateLocked(app, verMap, pending);
            Log.i(TAG, "手动开启预编译，已加入保持名单: " + pkg + " ver=" + ver);
        }
    }

    /** 读取当前保持状态（供设置页显示）。 */
    static String stateJson(Context ctx) {
        JSONObject o = new JSONObject();
        try {
            SharedPreferences s = sp(ctx);
            o.put("ok", true);
            o.put("on", s.getBoolean(KEY_KEEP, false));
            o.put("done", s.getInt(KEY_DONE_CNT, 0));
            o.put("pending", s.getInt(KEY_PEND_CNT, 0));
            o.put("fail", s.getInt(KEY_FAIL_CNT, 0));
        } catch (Throwable t) {
            return "{\"ok\":false}";
        }
        return o.toString();
    }

    /**
     * 由 KeepAliveService 周期性触发（息屏时每 60 秒一轮）。
     * 严格检查：已开启 + 息屏 + 夜间 02:00–05:00 + 充电且满电 + 无并发编译。
     */
    static void onBackgroundTick(Context ctx, AdbService svc, boolean screenOn) {
        if (ctx == null || svc == null) return;
        Context app = ctx.getApplicationContext();
        SharedPreferences s = sp(app);
        if (!s.getBoolean(KEY_KEEP, false) || s.getBoolean(KEY_CANCEL, false)) return;

        // 若打开开关瞬间 ADB 尚未连通，等 ADB 就绪后第一时间补采基线快照（失败后 5 分钟退避冷却）
        if (!s.getBoolean(KEY_SNAP_OK, false)) {
            long nowSnap = System.currentTimeMillis();
            if (nowSnap - lastSnapFailAt < SNAP_FAIL_BACKOFF_MS) return;
            if ("ok".equals(svc.state())) {
                captureBaselineSnapshot(app, svc);
            }
            return;
        }

        if (screenOn) return;
        if (AdbService.isCompiling()) return;

        // 1) 时间窗口：仅夜间 02:00 – 05:00（[2, 5)）
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        if (hour < 2 || hour >= 5) return;

        // 2) 充电且满电状态（已接电源充电，且系统报告满电或电量 >= 99%）
        if (!isChargingAndFull(app)) return;

        // 3) 两次编译之间至少间隔 30 秒，严禁并发/连发
        long now = System.currentTimeMillis();
        if (now - lastCompileAt < MIN_COMPILE_GAP_MS) return;

        // 4) 定期检查名单中是否有应用因软件更新丢失了预编译（同版本失效 = 手动退回，直接移出不补）
        if (now - lastDiffCheckAt >= DIFF_CHECK_GAP_MS) {
            lastDiffCheckAt = now;
            diffUpdatedApps(app, svc);
        }

        // 5) 每次只取 1 个待补应用依次补编
        String pkg = pollOnePending(app);
        if (pkg == null) return;

        // 二次确认仍满足开启状态（防止刚被用户关闭）
        if (!s.getBoolean(KEY_KEEP, false) || s.getBoolean(KEY_CANCEL, false)) return;

        long curVer = currentVersionCode(app, pkg);
        if (curVer < 0) {
            onManualAotOff(app, pkg);
            return;
        }

        if (!AdbService.tryBeginAutoCompile(pkg)) return;
        boolean ok = false;
        try {
            String out = svc.shellLong("cmd package compile -m speed -f " + pkg);
            ok = out != null && out.indexOf("Success") >= 0;
            if (!ok) {
                try {
                    ok = "speed".equals(svc.aotStatus(pkg));
                } catch (Throwable ignored) { }
            }
        } finally {
            AdbService.endAutoCompile(pkg);
            lastCompileAt = System.currentTimeMillis();
        }

        synchronized (LOCK) {
            // 若编译期间用户关闭了开关，绝不把旧条目写回名单
            if (!sp(app).getBoolean(KEY_KEEP, false)) return;
            Map<String, Long> verMap = readVerMapLocked(app);
            Set<String> pending = readPendingLocked(app);
            pending.remove(pkg);
            if (ok) {
                verMap.put(pkg, curVer);
                sp(app).edit().remove("aot_fail_" + pkg).apply();
                Log.i(TAG, "夜间自动补编成功: " + pkg + " ver=" + curVer);
            } else {
                int fail = sp(app).getInt("aot_fail_" + pkg, 0) + 1;
                SharedPreferences.Editor ed = sp(app).edit().putInt("aot_fail_" + pkg, fail);
                if (fail < 2) {
                    pending.add(pkg);
                } else {
                    ed.putInt(KEY_FAIL_CNT, sp(app).getInt(KEY_FAIL_CNT, 0) + 1);
                }
                ed.apply();
                Log.w(TAG, "夜间自动补编失败(" + fail + "/2): " + pkg);
            }
            saveStateLocked(app, verMap, pending);
        }
    }

    /** 采集当前时刻的基线名单：所有当前处于 status=speed 的第三方应用及其当前 versionCode。 */
    static void captureBaselineSnapshot(Context app, AdbService svc) {
        Map<String, String> dexMap = queryAllDexoptStatus(svc);
        if (dexMap == null) {
            lastSnapFailAt = System.currentTimeMillis();
            Log.w(TAG, "基线采集失败：未读到 dexopt 状态，5 分钟后重试");
            return;
        }
        lastSnapFailAt = 0L;
        Map<String, Long> userVersions = AdbService.cachedUserAppVersions();
        if (userVersions == null || userVersions.isEmpty()) {
            userVersions = installedUserAppVersions(app);
        }
        Map<String, Long> baseline = new LinkedHashMap<String, Long>();
        for (Map.Entry<String, Long> e : userVersions.entrySet()) {
            String pkg = e.getKey();
            if ("speed".equals(dexMap.get(pkg))) {
                baseline.put(pkg, e.getValue());
            }
        }
        synchronized (LOCK) {
            if (!sp(app).getBoolean(KEY_KEEP, false)) return;
            sp(app).edit().putBoolean(KEY_SNAP_OK, true).commit();
            saveStateLocked(app, baseline, new LinkedHashSet<String>());
            lastDiffCheckAt = 0L;
        }
        Log.i(TAG, "保持 AOT 新基线建立完成，当前已 AOT 应用=" + baseline.size());
    }

    /** 比对基线名单与当前版本号/预编译状态：仅将「更新后失效」的应用加入待补队列。 */
    private static void diffUpdatedApps(Context app, AdbService svc) {
        Map<String, Long> snapshot;
        synchronized (LOCK) {
            if (!sp(app).getBoolean(KEY_KEEP, false)) return;
            snapshot = readVerMapLocked(app);
        }
        if (snapshot.isEmpty()) return;

        Map<String, String> dexMap = queryAllDexoptStatus(svc);
        if (dexMap == null) return;

        synchronized (LOCK) {
            if (!sp(app).getBoolean(KEY_KEEP, false)) return;
            Map<String, Long> verMap = readVerMapLocked(app);
            Set<String> pending = readPendingLocked(app);
            List<String> toRemove = new ArrayList<String>();
            boolean changed = false;

            for (Map.Entry<String, Long> e : verMap.entrySet()) {
                String pkg = e.getKey();
                long savedVer = e.getValue();
                long curVer = currentVersionCode(app, pkg);
                if (curVer < 0) {
                    // 应用已卸载
                    toRemove.add(pkg);
                    pending.remove(pkg);
                    changed = true;
                    continue;
                }
                String st = dexMap.get(pkg);
                if ("speed".equals(st)) {
                    if (curVer != savedVer) {
                        verMap.put(pkg, curVer);
                        changed = true;
                    }
                    if (pending.remove(pkg)) changed = true;
                } else {
                    if (curVer != savedVer) {
                        // 版本号变了且不再是 speed → 确认为「软件更新导致预编译掉了」，入队补编
                        int fail = sp(app).getInt("aot_fail_" + pkg, 0);
                        if (fail < 2 && pending.add(pkg)) {
                            changed = true;
                            Log.i(TAG, "检测到更新导致预编译失效，入队补编: " + pkg
                                    + " (" + savedVer + " -> " + curVer + ", status=" + st + ")");
                        }
                    } else {
                        // 版本号未变却不再是 speed → 属于手动退回预编译，移出名单不再补
                        toRemove.add(pkg);
                        pending.remove(pkg);
                        changed = true;
                        Log.i(TAG, "检测到同版本预编译已退回（非更新导致），移出保持名单: " + pkg);
                    }
                }
            }
            for (String p : toRemove) verMap.remove(p);
            if (changed) saveStateLocked(app, verMap, pending);
        }
    }

    /** 一次批量读取全机 dexopt 的主 ABI 编译状态（<1s）；失败返回 null。 */
    private static Map<String, String> queryAllDexoptStatus(AdbService svc) {
        try {
            String out = svc.shellSlow("dumpsys package dexopt | grep -E '^  \\[|\\[status='", 30000);
            if (out == null || out.startsWith("ERR:") || out.indexOf('[') < 0) return null;
            Map<String, String> map = new HashMap<String, String>();
            String cur = null;
            for (String line : out.split("\n")) {
                String t = line.trim();
                if (t.length() > 2 && t.charAt(0) == '[' && t.charAt(t.length() - 1) == ']'
                        && t.indexOf(' ') < 0 && t.indexOf('.') > 0) {
                    cur = t.substring(1, t.length() - 1);
                } else if (cur != null && t.contains("status=")) {
                    int a = t.indexOf("status=") + 7;
                    int b = t.indexOf(']', a);
                    String st = b > a ? t.substring(a, b).trim() : "";
                    if (!st.isEmpty() && (t.contains("[primary-abi]") || !map.containsKey(cur))) {
                        map.put(cur, st);
                    }
                }
            }
            return map;
        } catch (Throwable t) {
            Log.w(TAG, "读取全机 dexopt 状态失败: " + t);
            return null;
        }
    }

    private static Map<String, Long> installedUserAppVersions(Context app) {
        Map<String, Long> out = new LinkedHashMap<String, Long>();
        try {
            PackageManager pm = app.getPackageManager();
            for (PackageInfo pi : pm.getInstalledPackages(0)) {
                ApplicationInfo ai = pi.applicationInfo;
                if (ai == null) continue;
                boolean isSys = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                boolean isUpdSys = (ai.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;
                if (isSys && !isUpdSys) continue;
                out.put(pi.packageName, versionCodeOf(pi));
            }
        } catch (Throwable ignored) { }
        return out;
    }

    private static long currentVersionCode(Context app, String pkg) {
        try {
            PackageInfo pi = app.getPackageManager().getPackageInfo(pkg, 0);
            return pi == null ? -1L : versionCodeOf(pi);
        } catch (Throwable ignored) {
            return -1L;
        }
    }

    @SuppressWarnings("deprecation")
    private static long versionCodeOf(PackageInfo pi) {
        if (android.os.Build.VERSION.SDK_INT >= 28) return pi.getLongVersionCode();
        return pi.versionCode;
    }

    private static boolean isChargingAndFull(Context app) {
        try {
            Intent b = app.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (b == null) return false;
            int st = b.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            int plugged = b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
            int lv = b.getIntExtra(BatteryManager.EXTRA_LEVEL, 0);
            int scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            int pct = scale > 0 ? (lv * 100 / scale) : lv;
            boolean charging = plugged != 0 && (st == BatteryManager.BATTERY_STATUS_CHARGING
                    || st == BatteryManager.BATTERY_STATUS_FULL);
            boolean full = (st == BatteryManager.BATTERY_STATUS_FULL) || pct >= 99;
            return charging && full;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String pollOnePending(Context app) {
        synchronized (LOCK) {
            Set<String> pending = readPendingLocked(app);
            if (pending.isEmpty()) return null;
            return pending.iterator().next();
        }
    }

    private static void clearAllStateLocked(Context app, boolean nextOn) {
        SharedPreferences s = sp(app);
        SharedPreferences.Editor ed = s.edit();
        // 清掉历史失败计数键
        for (String k : s.getAll().keySet()) {
            if (k != null && k.startsWith("aot_fail_")) ed.remove(k);
        }
        ed.putBoolean(KEY_KEEP, nextOn)
                .putBoolean(KEY_CANCEL, !nextOn)
                .putBoolean(KEY_SNAP_OK, false)
                .putString(KEY_VER_MAP, "{}")
                .putString("aot_done", "")
                .putString(KEY_PENDING, "")
                .putInt("aot_scan_index", -1)
                .putInt(KEY_DONE_CNT, 0)
                .putInt(KEY_PEND_CNT, 0)
                .putInt(KEY_FAIL_CNT, 0)
                .commit();
        lastDiffCheckAt = 0L;
        lastSnapFailAt = 0L;
    }

    private static Map<String, Long> readVerMapLocked(Context app) {
        Map<String, Long> map = new LinkedHashMap<String, Long>();
        try {
            String raw = sp(app).getString(KEY_VER_MAP, "");
            if (raw == null || raw.isEmpty()) return map;
            JSONObject obj = new JSONObject(raw);
            Iterator<String> it = obj.keys();
            while (it.hasNext()) {
                String k = it.next();
                long v = obj.optLong(k, -1L);
                if (k != null && !k.isEmpty() && v >= 0) map.put(k, v);
            }
        } catch (Throwable ignored) { }
        return map;
    }

    private static Set<String> readPendingLocked(Context app) {
        Set<String> out = new LinkedHashSet<String>();
        String raw = sp(app).getString(KEY_PENDING, "");
        if (raw == null || raw.isEmpty()) return out;
        for (String x : raw.split(",")) {
            String p = x.trim();
            if (!p.isEmpty()) out.add(p);
        }
        return out;
    }

    private static void saveStateLocked(Context app, Map<String, Long> verMap, Set<String> pending) {
        JSONObject obj = new JSONObject();
        StringBuilder doneCsv = new StringBuilder();
        for (Map.Entry<String, Long> e : verMap.entrySet()) {
            try { obj.put(e.getKey(), e.getValue().longValue()); } catch (Throwable ignored) { }
            if (doneCsv.length() > 0) doneCsv.append(',');
            doneCsv.append(e.getKey());
        }
        StringBuilder pendCsv = new StringBuilder();
        for (String p : pending) {
            if (pendCsv.length() > 0) pendCsv.append(',');
            pendCsv.append(p);
        }
        sp(app).edit()
                .putString(KEY_VER_MAP, obj.toString())
                .putString("aot_done", doneCsv.toString())
                .putString(KEY_PENDING, pendCsv.toString())
                .putInt(KEY_DONE_CNT, verMap.size())
                .putInt(KEY_PEND_CNT, pending.size())
                .commit();
    }

    private static SharedPreferences sp(Context ctx) {
        Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        return app.getSharedPreferences(SP, 0);
    }
}
