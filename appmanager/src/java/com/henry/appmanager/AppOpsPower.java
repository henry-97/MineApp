package com.henry.appmanager;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.PowerManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 轻量按需诊断模块：
 *   1. 实时充/放电功率（纯 Android BatteryManager + sticky 广播，0 shell，打开电池弹窗才读）
 *   2. 系统原生应用耗电排行（按需读取一次 dumpsys batterystats --charged 的 Estimated power use 段）
 *   3. 单应用 AppOps 后台权限与敏感调用记录透视（按需读取 cmd appops get <pkg>，支持 5 项后台权限微调）
 *
 * 全程零常驻线程、零后台定时轮询、零悬浮窗权限。
 */
public final class AppOpsPower {

    private static final class OpDef {
        final String op;
        final String group; // "bg" background | "priv" individual privacy controls
        final boolean toggle;

        OpDef(String op, String group, boolean toggle) {
            this.op = op;
            this.group = group;
            this.toggle = toggle;
        }
    }

    private static final OpDef[] CURATED_OPS = new OpDef[] {
        new OpDef("RUN_IN_BACKGROUND", "bg", true),
        new OpDef("RUN_ANY_IN_BACKGROUND", "bg", true),
        new OpDef("WAKE_LOCK", "bg", true),
        new OpDef("START_FOREGROUND", "bg", true),
        new OpDef("SCHEDULE_EXACT_ALARM", "bg", true),
        new OpDef("COARSE_LOCATION", "priv", true),
        new OpDef("FINE_LOCATION", "priv", true),
        new OpDef("READ_CLIPBOARD", "priv", true),
        new OpDef("CAMERA", "priv", true),
        new OpDef("RECORD_AUDIO", "priv", true),
        new OpDef("SYSTEM_ALERT_WINDOW", "priv", true),
        new OpDef(RestrictionPolicy.SENSOR, "priv", true),
    };

    private static final Set<String> TOGGLEABLE_OPS = new HashSet<String>();
    private static final Map<String, OpDef> OP_MAP = new LinkedHashMap<String, OpDef>();
    static {
        for (OpDef d : CURATED_OPS) {
            OP_MAP.put(d.op, d);
            if (d.toggle) TOGGLEABLE_OPS.add(d.op);
        }
    }

    private static final Pattern SAFE_PKG = Pattern.compile("^[A-Za-z0-9._]{2,160}$");
    private static final Pattern UID_POWER_LINE = Pattern.compile(
            "(?i)^\\s*uid\\s+([A-Za-z0-9_]+):\\s*([0-9]+(?:\\.[0-9]+)?)(.*)$");
    private static final Pattern DETAIL_KV = Pattern.compile(
            "([a-zA-Z_]+)=([0-9]+(?:\\.[0-9]+)?)");
    private static final Pattern SCREEN_POWER = Pattern.compile(
            "(?i)^screen:\\s*([0-9]+(?:\\.[0-9]+)?)");
    private static final Pattern OP_HEADER = Pattern.compile(
            "^(?:Uid\\s+mode:\\s*)?([A-Z0-9_]+):\\s*(allow|ignore|deny|default|foreground)(.*)$");
    private static final Pattern TIME_AGO = Pattern.compile("time=([+-]?[0-9a-zA-Z.]+)\\s+ago");
    private static final Pattern REJECT_AGO = Pattern.compile("rejectTime=([+-]?[0-9a-zA-Z.]+)\\s+ago");
    private static final Pattern PAREN_AGO = Pattern.compile("\\((-?[0-9a-zA-Z.]+)\\)");
    private static final Pattern DUR_PAT = Pattern.compile("duration=([+-]?[0-9a-zA-Z.]+)");

    private static final String KEY_PWR_UNIT = "pwr_cur_unit";
    private static final String KEY_PWR_UNIT_FP = "pwr_cur_unit_fp";
    private static volatile String cachedUnit = "";
    private static volatile boolean unitLoaded = false;

    private AppOpsPower() { }

    /**
     * 归一化 BatteryManager 电流读数到非负 mA（绝对值），方向完全由 BatteryManager 的
     * status / plugged 决定，彻底杜绝各家内核正负号相反或单位混用导致 0.0W / 假 30W 的问题。
     */
    static double normalizeAbsCurrentMa(int raw, boolean microUnit) {
        if (raw == Integer.MIN_VALUE || raw == 0) return 0.0;
        double abs = Math.abs((double) raw);
        return microUnit ? (abs / 1000.0) : abs;
    }

    /**
     * 跨厂商电流单位自校准（不写死品牌、不盲信 SDK_INT 或 chargeCounter 单位）：
     *
     * 很多 OPPO / OnePlus / Realme（ColorOS/Oplus）与三星/部分联发科内核在 Android 12–15 上
     * 仍直接用 mA 上报 BATTERY_PROPERTY_CURRENT_NOW（同时 chargeCounter 却是 µAh），
     * 若盲目 ÷1000 会把 500–1499 mA 亮屏功耗压成 1 mA / 0.0W；
     * 而标准 µA 机型在充满涓流时可能读到 6800 µA (6.8 mA)，若简单按 <10000 判 mA 又会爆出假 30W。
     *
     * 返回值："ua!" / "ma!"（高置信度，写入按 Build.FINGERPRINT 隔离的持久化缓存）
     *       | "ua" / "ma"（沿用缓存或保守/临时判定，不覆写持久化缓存）。
     */
    static String resolveCurrentUnit(int rawNow, int rawAvg, boolean discharging, boolean charging,
                                     boolean full, boolean isPlugged, int level, boolean screenOn,
                                     String prevCachedUnit) {
        double aNow = rawNow == Integer.MIN_VALUE ? 0.0 : Math.abs((double) rawNow);
        double aAvg = rawAvg == Integer.MIN_VALUE ? 0.0 : Math.abs((double) rawAvg);
        double maxAbs = Math.max(aNow, aAvg);
        int chosen = (rawNow != 0 && rawNow != Integer.MIN_VALUE) ? rawNow
                : ((rawAvg != 0 && rawAvg != Integer.MIN_VALUE) ? rawAvg : 0);
        double absChosen = Math.abs((double) chosen);

        // 1. 铁证 µA：手机单路燃料计不可能 >= 25 A（25000 mA），涵盖 67W–240W 快充且零误伤
        if (maxAbs >= 25000.0) {
            return "ua!";
        }
        // 2. 沿用同 ROM 指纹已确认的单位缓存（免疫充满涓流 6800 µA、弱充过零与超级快充）
        if ("ua".equals(prevCachedUnit)) {
            // 自愈：若曾误缓 "ua"，但亮屏放电持续读出 [30, 15000)（物理上亮屏放电不可能仅 0.03–15 mA）
            if (screenOn && discharging && absChosen >= 30.0 && maxAbs < 15000.0) {
                return "ma!";
            }
            return "ua";
        }
        if ("ma".equals(prevCachedUnit)) {
            return "ma";
        }
        // 3. 尚未缓存时的物理判别：
        //    (a) 亮屏放电（未插电且未充满）：智能手机亮屏功耗物理下限远超 30 mA，
        //        [30, 15000) 不可能是 µA（0.03–15 mA），直接确认为 mA 并锁定缓存
        if (screenOn && discharging && absChosen >= 30.0 && maxAbs < 15000.0) {
            return "ma!";
        }
        //    (b) 非涓流活跃充电（未满且电量 <92%）：[80, 25000) 临时按 mA 展示，
        //        不急于落盘（防极罕见弱充过零误锁），待下次亮屏放电或 >=25000 自动锁定
        if (charging && !full && level >= 0 && level < 92 && absChosen >= 80.0 && maxAbs < 25000.0) {
            return "ma";
        }
        // 4. 充满涓流 / 高电量涓流 (>=92%) / 熄屏深睡 / 极小噪声 (<30)：保守按 µA，防假 30W
        return "ua";
    }

    private static String loadCachedUnit(Context ctx) {
        if (unitLoaded) return cachedUnit;
        String u = "";
        if (ctx != null) {
            try {
                SharedPreferences sp = ctx.getApplicationContext()
                        .getSharedPreferences("app", Context.MODE_PRIVATE);
                String fp = sp.getString(KEY_PWR_UNIT_FP, "");
                String curFp = Build.FINGERPRINT == null ? "" : Build.FINGERPRINT;
                if (curFp.equals(fp)) {
                    String saved = sp.getString(KEY_PWR_UNIT, "");
                    if ("ua".equals(saved) || "ma".equals(saved)) u = saved;
                }
            } catch (Throwable ignored) { }
        }
        cachedUnit = u;
        unitLoaded = true;
        return u;
    }

    private static void saveCachedUnit(Context ctx, String unit) {
        if (!"ua".equals(unit) && !"ma".equals(unit)) return;
        cachedUnit = unit;
        unitLoaded = true;
        if (ctx == null) return;
        try {
            String curFp = Build.FINGERPRINT == null ? "" : Build.FINGERPRINT;
            ctx.getApplicationContext()
                    .getSharedPreferences("app", Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_PWR_UNIT, unit)
                    .putString(KEY_PWR_UNIT_FP, curFp)
                    .apply();
        } catch (Throwable ignored) { }
    }

    /** 读取实时充/放电功率（纯系统 API，不跑 shell，无后台耗电）。 */
    static volatile int rawLearned;
    static volatile int inferredDesign;
    private static volatile boolean seenEquivalentCounter;

    public static JSONObject readLivePower(Context ctx) {
        JSONObject o = new JSONObject();
        try {
            o.put("ok", true);
            if (ctx == null) {
                o.put("supported", false);
                return o;
            }
            Intent bi = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            int voltageMv = 0;
            int status = BatteryManager.BATTERY_STATUS_UNKNOWN;
            int plugged = 0;
            int level = -1;
            double temp = 0.0;
            if (bi != null) {
                voltageMv = bi.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0);
                if (voltageMv > 0 && voltageMv < 100) voltageMv *= 1000;
                status = bi.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN);
                plugged = bi.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
                int lv = bi.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int sc = bi.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                if (lv >= 0 && sc > 0) level = (int) Math.round(lv * 100.0 / sc);
                int t10 = bi.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0);
                if (t10 > 0) temp = Math.round(t10) / 10.0;
            }
            boolean charging = status == BatteryManager.BATTERY_STATUS_CHARGING;
            boolean full = status == BatteryManager.BATTERY_STATUS_FULL;
            boolean isPlugged = plugged != 0 || charging;
            boolean discharging = !isPlugged && !full;

            boolean screenOn = true;
            try {
                PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
                if (pm != null) screenOn = pm.isInteractive();
            } catch (Throwable ignored) { }

            int typical = BatteryScale.device();
            int reference = typical > 0 ? typical : inferredDesign;
            int counter = 0;
            int rawNow = 0;
            int rawAvg = 0;
            try {
                BatteryManager bm = (BatteryManager) ctx.getSystemService(Context.BATTERY_SERVICE);
                if (bm != null) {
                    int n = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
                    int a = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE);
                    if (n != Integer.MIN_VALUE) rawNow = n;
                    if (a != Integer.MIN_VALUE) rawAvg = a;
                    if (reference > 0) {
                        int c = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER);
                        if (c > 0) counter = c;
                    }
                }
            } catch (Throwable ignored) { }

            String prevUnit = loadCachedUnit(ctx);
            String dec = resolveCurrentUnit(rawNow, rawAvg, discharging, charging,
                    full, isPlugged, level, screenOn, prevUnit);
            boolean microUnit = dec.startsWith("ua");
            if (dec.endsWith("!")) {
                String locked = microUnit ? "ua" : "ma";
                if (!locked.equals(prevUnit)) saveCachedUnit(ctx, locked);
            }

            int chosen = rawNow != 0 ? rawNow : rawAvg;
            double absMa = normalizeAbsCurrentMa(chosen, microUnit);
            int rawMv = voltageMv;
            int mode = ctx.getSharedPreferences("app", 0).getInt("battery_power_mode", 0);
            if (BatteryScale.equivalentCounter(reference, level, counter)) seenEquivalentCounter = true;
            int factor = BatteryScale.voltage(mode, reference, rawMv, seenEquivalentCounter, rawLearned);
            voltageMv *= factor;
            double absWatts = BatteryScale.watts(absMa, voltageMv);
            // 状态语义：插电且非放电视为充电/满电涓流；未插电为电池放电功耗，watts/current_ma 一律为非负绝对值
            boolean isChargingState = charging || (isPlugged && !full);
            if (full && absMa < 5.0) {
                absMa = 0.0;
                absWatts = 0.0;
            }

            o.put("supported", voltageMv > 0 && (chosen != 0 || full));
            o.put("raw_mv", rawMv).put("raw_watts", BatteryScale.watts(absMa, rawMv));
            o.put("power_factor", factor).put("power_mode", mode).put("typical_2s", typical);
            o.put("inferred_2s", typical == 0 && reference > 0);
            o.put("counter_equiv", seenEquivalentCounter);
            if (counter > 0) o.put("counter_uah", counter);
            o.put("voltage_mv", voltageMv);
            o.put("current_ma", Math.round(absMa));
            o.put("watts", absWatts);
            o.put("charging", isChargingState);
            o.put("full", full);
            o.put("discharging", discharging);
            o.put("plugged", plugged);
            o.put("raw_now", rawNow);
            o.put("raw_avg", rawAvg);
            o.put("unit", microUnit ? "ua" : "ma");
            if (level >= 0) o.put("level", level);
            if (temp > 0) o.put("temp", temp);
            o.put("ts", System.currentTimeMillis());
        } catch (Throwable t) {
            try { o.put("ok", false); } catch (Throwable ignored) { }
        }
        return o;
    }

    /** 把实时功率关键字段附加到既有 getBattery() 对象中（纯本地 API，零额外 shell）。 */
    public static void attachLivePower(Context ctx, JSONObject batteryObj) {
        if (ctx == null || batteryObj == null) return;
        try {
            JSONObject p = readLivePower(ctx);
            batteryObj.put("power_mode", p.optInt("power_mode"));
            if (p.optBoolean("supported")) {
                batteryObj.put("power_factor", p.optInt("power_factor", 1));
                batteryObj.put("raw_mv", p.optInt("raw_mv"));
                batteryObj.put("raw_watts", p.optDouble("raw_watts", 0));
                batteryObj.put("voltage_mv", p.optInt("voltage_mv"));
                batteryObj.put("current_ma", p.optInt("current_ma"));
                batteryObj.put("watts", p.optDouble("watts"));
                batteryObj.put("charging", p.optBoolean("charging"));
                batteryObj.put("full", p.optBoolean("full"));
                batteryObj.put("plugged", p.optInt("plugged"));
            }
        } catch (Throwable ignored) { }
    }

    /** 解析 Android batterystats UID 标记（u0a245 / u10a12 / 10245 / 1000）。 */
    static int parseUidToken(String tok) {
        if (tok == null) return -1;
        String s = tok.trim();
        try {
            if (s.matches("^\\d+$")) return Integer.parseInt(s);
            Matcher m = Pattern.compile("^u(\\d+)a(\\d+)$").matcher(s);
            if (m.matches()) {
                int user = Integer.parseInt(m.group(1));
                int appId = Integer.parseInt(m.group(2));
                return user * 100000 + 10000 + appId;
            }
            Matcher mi = Pattern.compile("^u(\\d+)i(\\d+)$").matcher(s);
            if (mi.matches()) {
                int user = Integer.parseInt(mi.group(1));
                int iso = Integer.parseInt(mi.group(2));
                return user * 100000 + 99000 + iso;
            }
        } catch (Throwable ignored) { }
        return -1;
    }

    static final class PowerRow {
        final int uid;
        final double mah;
        final String detail;

        PowerRow(int uid, double mah, String detail) {
            this.uid = uid;
            this.mah = mah;
            this.detail = detail;
        }
    }

    static final class ParsedPowerStats {
        double computedMah;
        double screenMah;
        final List<PowerRow> rows = new ArrayList<PowerRow>();
    }

    /** 解析 dumpsys batterystats --charged 的 Estimated power use 段（兼容 Android 8–17）。 */
    static ParsedPowerStats parseBatteryPowerStats(String raw) {
        ParsedPowerStats out = new ParsedPowerStats();
        if (raw == null || raw.isEmpty()) return out;
        boolean inSec = false;
        Map<Integer, PowerRow> byUid = new HashMap<Integer, PowerRow>();
        int curUid = -1;
        StringBuilder curDetailBuf = null;
        for (String line : raw.split("\n")) {
            String t = line.trim();
            if (!inSec) {
                if (t.startsWith("Estimated power use")) inSec = true;
                continue;
            }
            if (t.isEmpty()) {
                if (!byUid.isEmpty()) break;
                continue;
            }
            // 新顶层段落开始时终止（Estimated power use 段内条目均有缩进）
            if (!Character.isWhitespace(line.charAt(0)) && !t.startsWith("Estimated power use")) {
                if (!byUid.isEmpty() || out.computedMah > 0) break;
            }
            if (t.startsWith("Capacity:")) {
                Matcher cm = Pattern.compile("Computed drain:\\s*([0-9]+(?:\\.[0-9]+)?)").matcher(t);
                if (cm.find()) {
                    try { out.computedMah = Double.parseDouble(cm.group(1)); } catch (Throwable ignored) { }
                }
                continue;
            }
            Matcher sm = SCREEN_POWER.matcher(t);
            if (sm.find() && out.screenMah <= 0) {
                try { out.screenMah = Double.parseDouble(sm.group(1)); } catch (Throwable ignored) { }
                continue;
            }
            Matcher um = UID_POWER_LINE.matcher(line);
            if (um.find()) {
                // 先收尾上一条 UID 的多行分量（Android 15–17 把 screen=/cpu= 印在缩进子行）
                flushDetail(byUid, curUid, curDetailBuf);
                curUid = -1;
                curDetailBuf = null;
                int uid = parseUidToken(um.group(1));
                if (uid < 0) continue;
                double mah;
                try { mah = Double.parseDouble(um.group(2)); } catch (Throwable e) { continue; }
                if (mah < 0.05) continue;
                String rest = um.group(3);
                String detail = summarizePowerDetail(rest);
                PowerRow old = byUid.get(uid);
                if (old == null || mah > old.mah) {
                    byUid.put(uid, new PowerRow(uid, mah, detail));
                    curUid = uid;
                    curDetailBuf = new StringBuilder(rest == null ? "" : rest);
                }
            } else if (curUid >= 0 && curDetailBuf != null && line.startsWith("    ")) {
                // Android 15–17：UID 下方的缩进明细行（跳过括号分组统计重复行）
                if (!t.startsWith("(")) {
                    curDetailBuf.append(' ').append(t);
                }
            }
        }
        flushDetail(byUid, curUid, curDetailBuf);
        out.rows.addAll(byUid.values());
        Collections.sort(out.rows, new Comparator<PowerRow>() {
            @Override
            public int compare(PowerRow a, PowerRow b) {
                return Double.compare(b.mah, a.mah);
            }
        });
        return out;
    }

    private static void flushDetail(Map<Integer, PowerRow> byUid, int uid, StringBuilder buf) {
        if (uid < 0 || buf == null) return;
        PowerRow r = byUid.get(uid);
        if (r == null) return;
        String d = summarizePowerDetail(buf.toString());
        if (!d.isEmpty() && d.length() > r.detail.length()) {
            byUid.put(uid, new PowerRow(r.uid, r.mah, d));
        }
    }

    private static String summarizePowerDetail(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.isEmpty()) return "";
        // 兼容 Android 8–11 单层括号、Android 12–14 嵌套时长括号与 Android 15–17 缩进多行分量
        List<String> kept = new ArrayList<String>();
        Set<String> seen = new HashSet<String>();
        Matcher m = DETAIL_KV.matcher(s);
        while (m.find()) {
            String k = m.group(1).toLowerCase(Locale.US);
            String v = m.group(2);
            double dv;
            try { dv = Double.parseDouble(v); } catch (Throwable e) { continue; }
            if (dv < 0.05) continue;
            String tag = null;
            if ("cpu".equals(k)) tag = "cpu";
            else if ("wake".equals(k) || "wakelock".equals(k)) tag = "wake";
            else if ("screen".equals(k)) tag = "screen";
            else if ("wifi".equals(k)) tag = "wifi";
            else if ("radio".equals(k) || "mobile_radio".equals(k)) tag = "radio";
            else if ("gps".equals(k) || "gnss".equals(k)) tag = "gps";
            else if ("gpu".equals(k)) tag = "gpu";
            else if ("sensor".equals(k) || "sensors".equals(k)) tag = "sensor";
            else if ("audio".equals(k)) tag = "audio";
            else if ("video".equals(k)) tag = "video";
            else if ("camera".equals(k)) tag = "camera";
            if (tag != null && seen.add(tag)) {
                kept.add(tag + " " + v);
                if (kept.size() >= 3) break;
            }
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < kept.size(); i++) {
            if (i > 0) sb.append(" · ");
            sb.append(kept.get(i));
        }
        return sb.toString();
    }

    /** 按需拉取自上次充满至今的应用耗电 Top 15（单次轻命令，零后台采样）。 */
    public static String powerStatsJson(AdbService svc, Context ctx) {
        JSONObject o = new JSONObject();
        try {
            // 仅截取 Estimated power use 小节（兼容 Uid 与 Android 16/17 的大写 UID）。
            // ⚠️ 严禁在 awk 里用 exit 提前退出：会让上游 dumpsys 收到 SIGPIPE 并在 adbd PTY 中卡死！
            //    用 f=0;done=1 停打并自然排空 stdin 至 EOF，0.5s 内稳定返回。
            String cmd = "dumpsys batterystats --charged 2>/dev/null | "
                    + "awk '/Estimated power use/{if(!done){f=1;print} next} "
                    + "f{if(tolower($0) ~ /uid /) u++; if((NF==0 && u>0) || ++n>220){f=0;done=1} else print}'";
            String raw = svc.shDiag(cmd, 20000);
            if (raw == null || raw.trim().isEmpty()) {
                // 极少数精简设备没有 awk：用 grep（不加 -m1）自然排空兜底
                raw = svc.shDiag("dumpsys batterystats --charged 2>/dev/null | grep -A 160 'Estimated power use'", 20000);
            }
            ParsedPowerStats ps = parseBatteryPowerStats(raw);
            PackageManager pm = ctx == null ? null : ctx.getPackageManager();
            PkgSafety.ensureLoaded(ctx);

            double sumMah = ps.computedMah;
            if (sumMah <= 0) {
                sumMah = ps.screenMah;
                for (PowerRow r : ps.rows) sumMah += r.mah;
            }

            JSONArray arr = new JSONArray();
            int shown = 0;
            for (PowerRow r : ps.rows) {
                if (shown >= 15) break;
                String pkg = "";
                String label = "";
                boolean isSys = false;
                if (r.uid == 1000) {
                    pkg = "android";
                    label = "Android System";
                    isSys = true;
                } else if (r.uid == 0) {
                    continue;
                } else if (pm != null) {
                    String[] pkgs = pm.getPackagesForUid(r.uid);
                    if (pkgs == null || pkgs.length == 0) continue;
                    // 同 UID 多包时优先选非系统或有桌面名者
                    pkg = pkgs[0];
                    for (String cand : pkgs) {
                        if (AppNames.MAP.containsKey(cand)) { pkg = cand; break; }
                    }
                    try {
                        ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
                        isSys = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                        CharSequence cs = ai.loadLabel(pm);
                        if (cs != null) label = cs.toString().trim();
                    } catch (Throwable ignored) { }
                    if (label.isEmpty() || label.equals(pkg)) {
                        label = AppNames.MAP.containsKey(pkg) ? AppNames.MAP.get(pkg) : pkg;
                    }
                } else {
                    pkg = "uid:" + r.uid;
                    label = pkg;
                }

                JSONObject item = new JSONObject();
                item.put("uid", r.uid);
                item.put("pkg", pkg);
                item.put("label", label);
                item.put("mah", Math.round(r.mah * 10.0) / 10.0);
                item.put("pct", sumMah > 0 ? Math.round(r.mah * 1000.0 / sumMah) / 10.0 : 0.0);
                item.put("detail", r.detail);
                item.put("system", isSys);
                String safe = PkgSafety.levelOf(ctx, pkg);
                if (!safe.isEmpty()) item.put("safe", safe);
                arr.put(item);
                shown++;
            }
            o.put("ok", true);
            o.put("computed_mah", Math.round(ps.computedMah * 10.0) / 10.0);
            o.put("screen_mah", Math.round(ps.screenMah * 10.0) / 10.0);
            o.put("items", arr);
        } catch (Throwable t) {
            try {
                o.put("ok", false);
                o.put("msg", String.valueOf(t.getMessage() == null ? t : t.getMessage()));
            } catch (Throwable ignored) { }
        }
        return o.toString();
    }

    static final class OpState {
        final String op;
        String uidMode = "";
        String pkgMode = "";
        String mode = "default";
        String accessAgo = "";
        String rejectAgo = "";
        String duration = "";

        OpState(String op) { this.op = op; }

        void recomputeMode() {
            if ("ignore".equals(pkgMode) || "deny".equals(pkgMode)) {
                mode = pkgMode;
            } else if ("ignore".equals(uidMode) || "deny".equals(uidMode) || "foreground".equals(uidMode)) {
                mode = uidMode;
            } else if (!pkgMode.isEmpty() && !"default".equals(pkgMode)) {
                mode = pkgMode;
            } else if (!uidMode.isEmpty() && !"default".equals(uidMode)) {
                mode = uidMode;
            } else {
                mode = "default";
            }
        }
    }

    /** 解析 cmd appops get <pkg> 输出（兼容 Android 8–17 的 Uid mode、单行与多行 Access/Reject 格式）。 */
    static Map<String, OpState> parseAppOpsOutput(String raw) {
        Map<String, OpState> map = new LinkedHashMap<String, OpState>();
        if (raw == null || raw.isEmpty()) return map;
        OpState cur = null;
        for (String line : raw.split("\n")) {
            if (line.isEmpty()) continue;
            if (!Character.isWhitespace(line.charAt(0))) {
                cur = null;
                boolean isUidLine = line.startsWith("Uid mode:");
                Matcher hm = OP_HEADER.matcher(line);
                if (hm.find()) {
                    String opName = hm.group(1);
                    if (!OP_MAP.containsKey(opName)) continue;
                    OpState st = map.get(opName);
                    if (st == null) {
                        st = new OpState(opName);
                        map.put(opName, st);
                    }
                    String m = hm.group(2);
                    String rest = hm.group(3);
                    boolean noTime = rest.indexOf("time=") < 0 && rest.indexOf("rejectTime=") < 0;
                    if (isUidLine || (st.uidMode.isEmpty() && noTime && "foreground".equals(m))) {
                        st.uidMode = m;
                    } else {
                        st.pkgMode = m;
                    }
                    st.recomputeMode();
                    Matcher tm = TIME_AGO.matcher(rest);
                    if (tm.find() && st.accessAgo.isEmpty()) st.accessAgo = cleanCompactTime(tm.group(1));
                    Matcher rm = REJECT_AGO.matcher(rest);
                    if (rm.find() && st.rejectAgo.isEmpty()) st.rejectAgo = cleanCompactTime(rm.group(1));
                    Matcher dm = DUR_PAT.matcher(rest);
                    if (dm.find() && st.duration.isEmpty()) st.duration = cleanCompactTime(dm.group(1));
                    cur = isUidLine ? null : st;
                }
            } else if (cur != null) {
                String t = line.trim();
                if (t.startsWith("Access:") && cur.accessAgo.isEmpty()) {
                    Matcher pm = PAREN_AGO.matcher(t);
                    if (pm.find()) cur.accessAgo = cleanCompactTime(pm.group(1));
                    Matcher dm = DUR_PAT.matcher(t);
                    if (dm.find() && cur.duration.isEmpty()) cur.duration = cleanCompactTime(dm.group(1));
                } else if (t.startsWith("Reject:") && cur.rejectAgo.isEmpty()) {
                    Matcher pm = PAREN_AGO.matcher(t);
                    if (pm.find()) cur.rejectAgo = cleanCompactTime(pm.group(1));
                }
            }
        }
        return map;
    }

    /** 精简 Android 时间串（如 +2h15m3s123ms → 2h15m / -45s200ms → 45s）。 */
    static String cleanCompactTime(String token) {
        if (token == null) return "";
        String s = token.trim();
        if (s.startsWith("+") || s.startsWith("-")) s = s.substring(1);
        // 去掉尾部毫秒小数，保留最高两个可读单位
        Matcher m = Pattern.compile("(\\d+)(d|h|m|s)(?!s)").matcher(s);
        StringBuilder sb = new StringBuilder();
        int parts = 0;
        while (m.find() && parts < 2) {
            sb.append(m.group(1)).append(m.group(2));
            parts++;
        }
        if (sb.length() == 0) {
            if (s.endsWith("ms")) return "<1s";
            return s;
        }
        return sb.toString();
    }

    /** 读取单应用的后台权限与最近敏感调用记录（按需单次查询，零常驻）。 */
    public static String appOpsJson(AdbService svc, Context ctx, String pkg) {
        JSONObject o = new JSONObject();
        try {
            if (pkg == null || !SAFE_PKG.matcher(pkg).matches()) {
                o.put("ok", false);
                o.put("msg", "invalid_pkg");
                return o.toString();
            }
            String raw = svc.policyRead("cmd appops get --user 0 "+pkg);
            JSONObject audit=svc.policy().inspect(pkg);
            JSONObject privacy=svc.policy().privacy(pkg);
            o.put("policy",audit);
            Map<String, OpState> parsed = parseAppOpsOutput(raw);
            java.util.List<String> declared=null;
            try{
                String[] names=ctx.getPackageManager().getPackageInfo(pkg,PackageManager.GET_PERMISSIONS).requestedPermissions;
                declared=names==null?Collections.<String>emptyList():java.util.Arrays.asList(names);
            }catch(Exception unavailable){ /* Preserve audit rows if the manifest is unavailable. */ }
            PkgSafety.ensureLoaded(ctx);
            JSONArray arr = new JSONArray();
            for (OpDef def : CURATED_OPS) {
                OpState st = parsed.get(def.op);
                // Some ROMs report an ignored UID mode for every unrequested permission.
                // Keep actual history and controls, omit inapplicable runtime permissions.
                if(declared!=null&&("CAMERA".equals(def.op)||"RECORD_AUDIO".equals(def.op)||def.op.endsWith("_LOCATION"))
                        &&(st==null||st.accessAgo.isEmpty()&&st.rejectAgo.isEmpty())){
                    String perm=def.op.endsWith("_LOCATION")?"ACCESS_"+def.op:def.op;
                    if(!declared.contains("android.permission."+perm))continue;
                }
                JSONObject item = new JSONObject();
                item.put("op", def.op);
                item.put("group", def.group);
                boolean bg="bg".equals(def.group);
                JSONObject access=privacy.optJSONObject(def.op);
                if(RestrictionPolicy.SENSOR.equals(def.op)&&access==null)continue;
                item.put("toggle",bg?def.toggle:access!=null&&access.optBoolean("toggle"));
                if(access!=null&&access.optBoolean("tri"))
                    item.put("tri",true).put("canAllow",access.optBoolean("canAllow"));
                item.put("mode",bg?audit.optString(def.op,"?"):access!=null?access.optString("mode","?"):st==null?"?":st.mode);
                item.put("access", st == null ? "" : st.accessAgo);
                item.put("reject", st == null ? "" : st.rejectAgo);
                item.put("dur", st == null ? "" : st.duration);
                arr.put(item);
            }
            o.put("ok", true);
            o.put("pkg", pkg);
            o.put("safe", PkgSafety.levelOf(ctx, pkg));
            o.put("ops", arr);
        } catch (Throwable t) {
            try {
                o.put("ok", false);
                o.put("msg", String.valueOf(t.getMessage() == null ? t : t.getMessage()));
            } catch (Throwable ignored) { }
        }
        return o.toString();
    }

    /** Change one supported operation and verify its effective mode. */
    public static String setAppOp(AdbService svc, String pkg, String op, String choice) {
        JSONObject o = new JSONObject();
        try {
            if (pkg == null || !SAFE_PKG.matcher(pkg).matches()
                    || op == null || !TOGGLEABLE_OPS.contains(op)) {
                o.put("ok", false);
                o.put("msg", "invalid_op");
                return o.toString();
            }
            o=svc.policy().individual(pkg,op,choice);
            o.put("pkg",pkg).put("op",op);
        } catch (Throwable t) {
            try {
                o.put("ok", false);
                o.put("msg", String.valueOf(t.getMessage() == null ? t : t.getMessage()));
            } catch (Throwable ignored) { }
        }
        return o.toString();
    }

    private static final Pattern APPOPS_EV_PAT = Pattern.compile(
            "^(Access|Reject):\\s*(?:\\[([^\\]]+)\\])?\\s*(\\d{4}-\\d{2}-\\d{2}\\s+\\d{2}:\\d{2}:\\d{2})(?:\\.\\d+)?\\s*\\(([^)]+)\\)(.*)$");

    /** 把 AppOps 相对时间串（如 -1d21h5m9s857ms / -45s200ms）换算为秒，用于精准倒序排序。 */
    static long parseAgoSeconds(String token) {
        if (token == null || token.isEmpty()) return Long.MAX_VALUE;
        String s = token.trim();
        if (s.startsWith("+") || s.startsWith("-")) s = s.substring(1);
        long total = 0L;
        boolean found = false;
        Matcher m = Pattern.compile("(\\d+)(d|h|m|s)(?!s)").matcher(s);
        while (m.find()) {
            found = true;
            long v = 0L;
            try { v = Long.parseLong(m.group(1)); } catch (Throwable ignored) { }
            String u = m.group(2);
            if ("d".equals(u)) total += v * 86400L;
            else if ("h".equals(u)) total += v * 3600L;
            else if ("m".equals(u)) total += v * 60L;
            else if ("s".equals(u)) total += v;
        }
        if (!found && s.endsWith("ms")) return 0L;
        return found ? total : Long.MAX_VALUE;
    }

    /** 归一化 AppOps 进程状态标签（top/fg/fgsvc/bg/cch/pers）。 */
    static String normalizeProcState(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String s = raw.trim().toLowerCase(Locale.US);
        int dash = s.indexOf('-');
        if (dash > 0) s = s.substring(0, dash);
        if ("top".equals(s) || "fg".equals(s)) return "fg";
        if ("fgsvc".equals(s) || "fgs".equals(s)) return "fgsvc";
        if ("bg".equals(s)) return "bg";
        if ("cch".equals(s) || "cached".equals(s)) return "cch";
        if ("pers".equals(s)) return "pers";
        return s;
    }

    private static final class UsageEvent {
        final String pkg;
        final String op;
        final String mode;
        final boolean rejected;
        final String state;   // fg / fgsvc / bg / cch / pers
        final String at;      // MM-dd HH:mm:ss
        final String ago;     // 紧凑相对时间，如 1m18s / 2h34m
        final long agoSec;
        final String dur;

        UsageEvent(String pkg, String op, String mode, boolean rejected,
                   String state, String at, String ago, long agoSec, String dur) {
            this.pkg = pkg;
            this.op = op;
            this.mode = mode;
            this.rejected = rejected;
            this.state = state;
            this.at = at;
            this.ago = ago;
            this.agoSec = agoSec;
            this.dur = dur;
        }
    }

    /**
     * 按需全机「权限调用/拦截使用记录」时间轴（「规则与权限 → 权限」页签使用）：
     * 直接按需读取 Android 系统原生 `dumpsys appops`（耗时约 0.6s，零后台常驻、零额外功耗），
     * 按最近调用/拦截时间倒序排列（最新在最前），自动去重同一应用×权限×状态×事件类型。
     * ⚠️ awk 严禁使用 exit，自然排空 stdin 至 EOF，杜绝上游 dumpsys SIGPIPE 卡死。
     */
    public static String appOpsSummaryJson(AdbService svc, Context ctx) {
        JSONObject o = new JSONObject();
        try {
            String cmd = "dumpsys appops 2>/dev/null | awk '"
                    + "/^ +Package /{p=$2; sub(/:$/,\"\",p); op=\"\"; next} "
                    + "/^ +[A-Z0-9_]+ \\(/{o=$1; m=$2; gsub(/[():]/,\"\",m); "
                    + "if(o==\"WAKE_LOCK\"||o==\"RUN_IN_BACKGROUND\"||o==\"RUN_ANY_IN_BACKGROUND\""
                    + "||o==\"START_FOREGROUND\"||o==\"SCHEDULE_EXACT_ALARM\""
                    + "||o==\"COARSE_LOCATION\"||o==\"FINE_LOCATION\""
                    + "||o==\"READ_CLIPBOARD\"||o==\"CAMERA\""
                    + "||o==\"RECORD_AUDIO\"||o==\"SYSTEM_ALERT_WINDOW\"){op=o; mode=m} else {op=\"\"} next} "
                    + "op!=\"\" && /Access:|Reject:/{t=$0; sub(/^[[:space:]]+/,\"\",t); "
                    + "print p \"|\" op \"|\" mode \"|\" t}'";
            String raw = svc.shDiag(cmd, 20000);
            Map<String, UsageEvent> dedup = new HashMap<String, UsageEvent>();
            if (raw != null) {
                for (String line : raw.split("\n")) {
                    String s = line.trim();
                    if (s.isEmpty()) continue;
                    String[] parts = s.split("\\|", 4);
                    if (parts.length < 4) continue;
                    String pkg = parts[0].trim();
                    String op = parts[1].trim();
                    String mode = parts[2].trim();
                    String ev = parts[3].trim();
                    if (!SAFE_PKG.matcher(pkg).matches() || !OP_MAP.containsKey(op)) continue;
                    Matcher m = APPOPS_EV_PAT.matcher(ev);
                    if (!m.find()) continue;
                    boolean rejected = "Reject".equals(m.group(1));
                    String state = normalizeProcState(m.group(2));
                    String fullAt = m.group(3); // yyyy-MM-dd HH:mm:ss
                    String shortAt = fullAt.length() >= 19 ? fullAt.substring(5, 19) : fullAt;
                    String rawAgo = m.group(4);
                    long agoSec = parseAgoSeconds(rawAgo);
                    String ago = cleanCompactTime(rawAgo);
                    String rest = m.group(5);
                    String dur = "";
                    Matcher dm = DUR_PAT.matcher(rest);
                    if (dm.find()) dur = cleanCompactTime(dm.group(1));

                    String key = pkg + "|" + op + "|" + (rejected ? "R" : "A") + "|" + state;
                    UsageEvent old = dedup.get(key);
                    if (old == null || agoSec < old.agoSec) {
                        dedup.put(key, new UsageEvent(pkg, op, mode, rejected, state, shortAt, ago, agoSec, dur));
                    }
                }
            }

            List<UsageEvent> list = new ArrayList<UsageEvent>(dedup.values());
            Collections.sort(list, new Comparator<UsageEvent>() {
                @Override
                public int compare(UsageEvent a, UsageEvent b) {
                    int c = Long.compare(a.agoSec, b.agoSec);
                    if (c != 0) return c;
                    return a.pkg.compareToIgnoreCase(b.pkg);
                }
            });

            PackageManager pm = ctx == null ? null : ctx.getPackageManager();
            PkgSafety.ensureLoaded(ctx);
            Map<String, String> labelCache = new HashMap<String, String>();
            Map<String, Boolean> sysCache = new HashMap<String, Boolean>();
            Map<String, Boolean> installedCache = new HashMap<String, Boolean>();

            JSONArray arr = new JSONArray();
            int shown = 0;
            for (UsageEvent ev : list) {
                if (shown >= 200) break;
                if (!installedCache.containsKey(ev.pkg)) {
                    boolean inst = true;
                    boolean isSys = false;
                    String label = "";
                    if ("android".equals(ev.pkg)) {
                        label = "Android System";
                        isSys = true;
                    } else if (pm != null) {
                        try {
                            ApplicationInfo ai = pm.getApplicationInfo(ev.pkg, 0);
                            isSys = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                            CharSequence cs = ai.loadLabel(pm);
                            if (cs != null) label = cs.toString().trim();
                        } catch (Throwable ignored) {
                            inst = false;
                        }
                    }
                    if (label.isEmpty() || label.equals(ev.pkg)) {
                        label = AppNames.MAP.containsKey(ev.pkg) ? AppNames.MAP.get(ev.pkg) : ev.pkg;
                    }
                    installedCache.put(ev.pkg, Boolean.valueOf(inst));
                    labelCache.put(ev.pkg, label);
                    sysCache.put(ev.pkg, Boolean.valueOf(isSys));
                }
                if (!Boolean.TRUE.equals(installedCache.get(ev.pkg))) continue;

                JSONObject it = new JSONObject();
                it.put("pkg", ev.pkg);
                it.put("label", labelCache.get(ev.pkg));
                it.put("system", Boolean.TRUE.equals(sysCache.get(ev.pkg)));
                String safe = PkgSafety.levelOf(ctx, ev.pkg);
                if (!safe.isEmpty()) it.put("safe", safe);
                it.put("op", ev.op);
                it.put("mode", ev.mode);
                it.put("rejected", ev.rejected);
                it.put("state", ev.state);
                it.put("at", ev.at);
                it.put("ago", ev.ago);
                it.put("ago_sec", ev.agoSec);
                if (!ev.dur.isEmpty()) it.put("dur", ev.dur);
                arr.put(it);
                shown++;
            }
            o.put("ok", true);
            o.put("items", arr);
        } catch (Throwable t) {
            try {
                o.put("ok", false);
                o.put("msg", String.valueOf(t.getMessage() == null ? t : t.getMessage()));
            } catch (Throwable ignored) { }
        }
        return o.toString();
    }

    // =========================================================================
    // 单应用当前实时功率估算（零 Root、零后台轮询、夹心短窗差分）
    //   1. 优先：/proc/uid_time_in_state（按集群频点分桶）× 本机 power_profile 电流表
    //   2. 兜底：部分 GKI 6.1+ 缺失该节点时自动退回 /proc/<pid>/stat 差分 × 单核估算电流
    //   3. 纠偏：双电芯电压折半、共享 UID 按 PID CPU 增量拆摊（防 system_server 污染）、
    //           放电态用 BatteryManager 真实整机功耗扣基底做有界闭环校准
    // =========================================================================

    static final class CpuPowerModel {
        final List<double[]> clusters;
        final double[] flatMa;
        final double avgCoreMa;
        final double screenOnMa;
        final double screenFullMa;
        final double cpuAwakeMa;

        CpuPowerModel(List<double[]> clusters, double[] flatMa, double avgCoreMa,
                      double screenOnMa, double screenFullMa, double cpuAwakeMa) {
            this.clusters = clusters;
            this.flatMa = flatMa;
            this.avgCoreMa = avgCoreMa;
            this.screenOnMa = screenOnMa;
            this.screenFullMa = screenFullMa;
            this.cpuAwakeMa = cpuAwakeMa;
        }
    }

    static final class UidFreqSnap {
        final long tsMs;
        final long[] freqsKhz;
        final Map<Integer, long[]> ticksByUid;

        UidFreqSnap(long tsMs, long[] freqsKhz, Map<Integer, long[]> ticksByUid) {
            this.tsMs = tsMs;
            this.freqsKhz = freqsKhz;
            this.ticksByUid = ticksByUid;
        }
    }

    private static final Pattern PP_CLUSTER = Pattern.compile(
            "^cpu\\.core_power\\.cluster(\\d+)\\s*=\\s*\\[([^\\]]+)\\]");
    private static final Pattern PP_ACTIVE = Pattern.compile(
            "^cpu\\.active\\s*=\\s*\\[([^\\]]+)\\]");
    private static volatile CpuPowerModel cachedCpuModel = null;
    private static volatile boolean cpuModelLoaded = false;

    private static double[] parseDoubleArray(String csv) {
        if (csv == null) return new double[0];
        String[] parts = csv.split(",");
        List<Double> vals = new ArrayList<Double>(parts.length);
        for (String p : parts) {
            String t = p.trim();
            if (t.isEmpty()) continue;
            try {
                double v = Double.parseDouble(t);
                if (v >= 0.0 && !Double.isNaN(v) && !Double.isInfinite(v)) {
                    vals.add(Double.valueOf(v));
                }
            } catch (Throwable ignored) { }
        }
        double[] out = new double[vals.size()];
        for (int i = 0; i < vals.size(); i++) out[i] = vals.get(i).doubleValue();
        return out;
    }

    private static double parseKvDouble(String line, double fallback) {
        int eq = line.indexOf('=');
        if (eq < 0) return fallback;
        try {
            double v = Double.parseDouble(line.substring(eq + 1).trim());
            if (v > 0.0 && !Double.isNaN(v) && !Double.isInfinite(v)) return v;
        } catch (Throwable ignored) { }
        return fallback;
    }

    /** 解析 `dumpsys batterystats --power-profile` 输出。 */
    static CpuPowerModel parsePowerProfile(String raw) {
        java.util.TreeMap<Integer, double[]> byCluster = new java.util.TreeMap<Integer, double[]>();
        double[] legacyActive = new double[0];
        double screenOn = 0.0;
        double screenFull = 0.0;
        double cpuAwake = 0.0;
        if (raw != null && !raw.isEmpty()) {
            for (String line : raw.split("\n")) {
                String t = line.trim();
                if (t.isEmpty()) continue;
                Matcher mc = PP_CLUSTER.matcher(t);
                if (mc.find()) {
                    try {
                        int idx = Integer.parseInt(mc.group(1));
                        double[] arr = parseDoubleArray(mc.group(2));
                        if (arr.length > 0) byCluster.put(Integer.valueOf(idx), arr);
                    } catch (Throwable ignored) { }
                    continue;
                }
                Matcher ma = PP_ACTIVE.matcher(t);
                if (ma.find()) {
                    double[] arr = parseDoubleArray(ma.group(1));
                    if (arr.length > 0) legacyActive = arr;
                    continue;
                }
                if (t.startsWith("screen.on.display0=") || (t.startsWith("screen.on=") && screenOn <= 0)) {
                    screenOn = parseKvDouble(t, screenOn);
                } else if (t.startsWith("screen.full.display0=") || (t.startsWith("screen.full=") && screenFull <= 0)) {
                    screenFull = parseKvDouble(t, screenFull);
                } else if (t.startsWith("cpu.awake=")) {
                    cpuAwake = parseKvDouble(t, cpuAwake);
                }
            }
        }
        List<double[]> clusters = new ArrayList<double[]>();
        if (!byCluster.isEmpty()) {
            clusters.addAll(byCluster.values());
        } else if (legacyActive.length > 0) {
            clusters.add(legacyActive);
        }
        int totalLen = 0;
        for (double[] c : clusters) totalLen += c.length;
        double[] flat = new double[totalLen];
        int pos = 0;
        for (double[] c : clusters) {
            System.arraycopy(c, 0, flat, pos, c.length);
            pos += c.length;
        }
        double avgCore = 180.0;
        if (flat.length > 0) {
            double[] sorted = flat.clone();
            java.util.Arrays.sort(sorted);
            // 取 65% 分位作为兜底单核典型活跃电流（避免被最低频拉太低或被超大核峰值拉爆）
            int idx = Math.min(sorted.length - 1, (int) Math.round((sorted.length - 1) * 0.65));
            if (sorted[idx] > 10.0) avgCore = sorted[idx];
        }
        return new CpuPowerModel(clusters, flat, avgCore, screenOn, screenFull, cpuAwake);
    }

    /** 懒加载并缓存本机 power_profile（每进程只读一次，零常驻开销）。 */
    static CpuPowerModel getCpuPowerModel(AdbService svc) {
        if (cpuModelLoaded) return cachedCpuModel;
        CpuPowerModel m = null;
        try {
            if (svc != null) {
                String raw = svc.shDiag("dumpsys batterystats --power-profile 2>/dev/null", 8000);
                m = parsePowerProfile(raw);
            }
        } catch (Throwable ignored) { }
        if (m == null) m = parsePowerProfile("");
        cachedCpuModel = m;
        cpuModelLoaded = true;
        return m;
    }

    /** 解析 `/proc/uid_time_in_state` 快照。 */
    static UidFreqSnap parseUidTimeInState(String raw, long tsMs) {
        if (raw == null || raw.isEmpty()) return null;
        long[] freqs = null;
        Map<Integer, long[]> map = new HashMap<Integer, long[]>();
        for (String line : raw.split("\n")) {
            String t = line.trim();
            if (t.isEmpty()) continue;
            if (freqs == null) {
                if (t.startsWith("uid:")) {
                    String[] parts = t.substring(4).trim().split("\\s+");
                    long[] f = new long[parts.length];
                    int n = 0;
                    for (String p : parts) {
                        if (p.isEmpty()) continue;
                        try { f[n++] = Long.parseLong(p); } catch (Throwable ignored) { }
                    }
                    if (n == 0) return null;
                    freqs = (n == f.length) ? f : java.util.Arrays.copyOf(f, n);
                }
                continue;
            }
            int colon = t.indexOf(':');
            if (colon <= 0) continue;
            int uid;
            try {
                uid = Integer.parseInt(t.substring(0, colon).trim());
            } catch (Throwable e) {
                continue;
            }
            String rest = t.substring(colon + 1).trim();
            if (rest.isEmpty()) continue;
            String[] parts = rest.split("\\s+");
            if (parts.length < freqs.length) continue;
            long[] ticks = new long[freqs.length];
            boolean ok = true;
            for (int i = 0; i < freqs.length; i++) {
                try {
                    ticks[i] = Long.parseLong(parts[i]);
                } catch (Throwable e) {
                    ok = false;
                    break;
                }
            }
            if (ok) map.put(Integer.valueOf(uid), ticks);
        }
        if (freqs == null || map.isEmpty()) return null;
        return new UidFreqSnap(tsMs, freqs, map);
    }

    /** 读取一次 `/proc/uid_time_in_state`；若内核已移除该节点（如部分 GKI 6.1+）返回 null。 */
    static UidFreqSnap readUidTimeInState(AdbService svc) {
        if (svc == null) return null;
        try {
            String raw = svc.shDiag("cat /proc/uid_time_in_state 2>/dev/null", 6000);
            if (raw == null || raw.isEmpty() || !raw.contains("uid:")) return null;
            return parseUidTimeInState(raw, android.os.SystemClock.elapsedRealtime());
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 为 `/proc/uid_time_in_state` 的每个频点列解析对应核心电流（mA）。 */
    static double[] resolveColumnCurrentMa(long[] freqsKhz, CpuPowerModel model) {
        int m = freqsKhz == null ? 0 : freqsKhz.length;
        if (m == 0) return new double[0];
        if (model != null && model.flatMa.length == m) {
            return model.flatMa;
        }
        // 从 uid: 表头频率折返点切分小/中/大核集群（f[i] <= f[i-1] 即新集群起点）
        List<int[]> segs = new ArrayList<int[]>();
        int start = 0;
        for (int i = 1; i < m; i++) {
            if (freqsKhz[i] <= freqsKhz[i - 1]) {
                segs.add(new int[]{start, i});
                start = i;
            }
        }
        segs.add(new int[]{start, m});

        double[] out = new double[m];
        if (model != null && model.clusters.size() == segs.size()) {
            for (int c = 0; c < segs.size(); c++) {
                int s = segs.get(c)[0], e = segs.get(c)[1];
                int len = e - s;
                double[] src = model.clusters.get(c);
                for (int i = 0; i < len; i++) {
                    if (src.length == 1 || len == 1) {
                        out[s + i] = src[0];
                    } else {
                        double pos = i * (double) (src.length - 1) / (double) (len - 1);
                        int lo = (int) Math.floor(pos);
                        int hi = Math.min(src.length - 1, lo + 1);
                        double frac = pos - lo;
                        out[s + i] = src[lo] * (1.0 - frac) + src[hi] * frac;
                    }
                }
            }
            return out;
        }
        // 无 power_profile 时的通用 ARM 频率曲线兜底
        for (int c = 0; c < segs.size(); c++) {
            int s = segs.get(c)[0], e = segs.get(c)[1];
            long fMax = 1;
            for (int i = s; i < e; i++) if (freqsKhz[i] > fMax) fMax = freqsKhz[i];
            double baseMa = 28.0 + c * 75.0;
            double spanMa = 80.0 + c * 220.0;
            for (int i = s; i < e; i++) {
                double r = Math.max(0.15, Math.min(1.0, (double) freqsKhz[i] / (double) fMax));
                out[i] = baseMa + spanMa * Math.pow(r, 1.8);
            }
        }
        return out;
    }

    /**
     * 计算各包当前实时功率（单位 W，保留 3 位小数）。
     * 优先使用 /proc/uid_time_in_state 频点加权差分，缺失时无缝退回 /proc/<pid>/stat 差分；
     * 放电态叠加 BatteryManager 整机实测功耗有界校准。
     */
    static Map<String, Double> estimateAppPowerWatts(
            UidFreqSnap snap0, UidFreqSnap snap1,
            Map<String, Long> deltaCpuMsByPkg, long statDtMs,
            Map<String, Integer> pkgToUid, CpuPowerModel model, JSONObject livePower) {
        int voltageMv = livePower != null ? livePower.optInt("voltage_mv", 0) : 0;
        boolean supported = livePower != null && livePower.optBoolean("supported");
        boolean discharging = livePower != null && livePower.optBoolean("discharging");
        double liveWatts = livePower != null ? livePower.optDouble("watts", 0.0) : 0.0;
        return estimateAppPowerWatts(snap0, snap1, deltaCpuMsByPkg, statDtMs, pkgToUid, model,
                voltageMv, supported, discharging, liveWatts);
    }

    static Map<String, Double> estimateAppPowerWatts(
            UidFreqSnap snap0, UidFreqSnap snap1,
            Map<String, Long> deltaCpuMsByPkg, long statDtMs,
            Map<String, Integer> pkgToUid, CpuPowerModel model,
            int voltageMv, boolean liveSupported, boolean discharging, double liveWatts) {
        Map<String, Double> out = new HashMap<String, Double>();
        double vEff;
        if (voltageMv > 5200) {
            // 双电芯串联电池上报 ~7.7-8.8V，折半回单芯等效电压以对齐 power_profile 单芯电流
            vEff = voltageMv / 2000.0;
        } else if (voltageMv >= 2800) {
            vEff = voltageMv / 1000.0;
        } else {
            vEff = 3.85;
        }

        Map<Integer, List<String>> uidToPkgs = new HashMap<Integer, List<String>>();
        if (pkgToUid != null) {
            for (Map.Entry<String, Integer> e : pkgToUid.entrySet()) {
                Integer u = e.getValue();
                if (u == null) continue;
                List<String> list = uidToPkgs.get(u);
                if (list == null) {
                    list = new ArrayList<String>(2);
                    uidToPkgs.put(u, list);
                }
                list.add(e.getKey());
            }
        }

        Map<String, Double> rawByPkg = new HashMap<String, Double>();
        double totalRawWatts = 0.0;
        boolean usedUidFreq = snap0 != null && snap1 != null
                && snap1.tsMs > snap0.tsMs
                && snap0.freqsKhz.length > 0
                && snap0.freqsKhz.length == snap1.freqsKhz.length;

        if (usedUidFreq) {
            double dtSec = Math.max(0.2, (snap1.tsMs - snap0.tsMs) / 1000.0);
            double[] colMa = resolveColumnCurrentMa(snap1.freqsKhz, model);
            for (Map.Entry<Integer, long[]> e : snap1.ticksByUid.entrySet()) {
                Integer uidObj = e.getKey();
                long[] t1 = e.getValue();
                long[] t0 = snap0.ticksByUid.get(uidObj);
                // 仅对 t0 已存在的 UID 做差分，防止新出现 UID 把开机累计 ticks 误当成 1 秒增量
                if (t0 == null || t0.length != t1.length) continue;
                double maSec = 0.0;
                double uidDeltaSec = 0.0;
                for (int k = 0; k < t1.length; k++) {
                    long dt = t1[k] - t0[k];
                    if (dt > 0) {
                        double sec = dt * 0.01;
                        uidDeltaSec += sec;
                        maSec += sec * colMa[k];
                    }
                }
                if (maSec <= 0.0) continue;
                double uidW = (maSec / dtSec) * (vEff / 1000.0);
                totalRawWatts += uidW;

                List<String> pkgs = uidToPkgs.get(uidObj);
                if (pkgs == null || pkgs.isEmpty()) continue;
                int uid = uidObj.intValue();
                if (pkgs.size() == 1 && uid >= 10000) {
                    rawByPkg.put(pkgs.get(0), Double.valueOf(uidW));
                } else if (deltaCpuMsByPkg != null && !deltaCpuMsByPkg.isEmpty()) {
                    // 共享 UID 或系统 UID(<10000，如 uid 1000 与 system_server 共享)：
                    // 按本窗口各包实测 /proc/<pid>/stat CPU 增量比例切分，并以 uidDeltaSec 为分母下限，
                    // 彻底防止 system_server 的功耗全摊到同 UID 的某一个系统 App 头上。
                    double sumPkgSec = 0.0;
                    for (String p : pkgs) {
                        Long dm = deltaCpuMsByPkg.get(p);
                        if (dm != null && dm.longValue() > 0) sumPkgSec += dm.longValue() / 1000.0;
                    }
                    double denom = Math.max(uidDeltaSec, sumPkgSec);
                    if (denom > 0.0 && sumPkgSec > 0.0) {
                        for (String p : pkgs) {
                            Long dm = deltaCpuMsByPkg.get(p);
                            if (dm != null && dm.longValue() > 0) {
                                double share = (dm.longValue() / 1000.0) / denom;
                                rawByPkg.put(p, Double.valueOf(uidW * share));
                            }
                        }
                    }
                }
            }
        } else if (deltaCpuMsByPkg != null && !deltaCpuMsByPkg.isEmpty() && statDtMs > 0) {
            // GKI 6.1+ 无 /proc/uid_time_in_state 时的兜底：/proc/<pid>/stat 差分 × 典型单核活跃功耗
            double dtSec = Math.max(0.2, statDtMs / 1000.0);
            double coreMa = (model != null && model.avgCoreMa > 10.0) ? model.avgCoreMa : 180.0;
            double coreW = (coreMa / 1000.0) * vEff;
            for (Map.Entry<String, Long> e : deltaCpuMsByPkg.entrySet()) {
                long dm = e.getValue() == null ? 0L : e.getValue().longValue();
                if (dm <= 0L) continue;
                double w = ((dm / 1000.0) / dtSec) * coreW;
                rawByPkg.put(e.getKey(), Double.valueOf(w));
                totalRawWatts += w;
            }
        }

        // 放电态整机燃料计有界闭环校准（充电态不乘，保留物理模型值）
        double scale = 1.0;
        double devCapW = 0.0;
        if (liveSupported && discharging) {
            double devW = Math.abs(liveWatts);
            if (devW >= 0.15) {
                devCapW = devW;
                double sOn = (model != null && model.screenOnMa > 0) ? model.screenOnMa : 75.0;
                double sFull = (model != null && model.screenFullMa > sOn) ? model.screenFullMa : 280.0;
                double awake = (model != null && model.cpuAwakeMa > 0) ? model.cpuAwakeMa : 12.0;
                double baseW = Math.min(devW * 0.65,
                        ((sOn + (sFull - sOn) * 0.35 + awake) / 1000.0) * vEff);
                double dynW = Math.max(0.05, devW - baseW);
                if (totalRawWatts >= 0.10) {
                    scale = Math.max(0.70, Math.min(1.50, dynW / totalRawWatts));
                }
            }
        }

        for (Map.Entry<String, Double> e : rawByPkg.entrySet()) {
            double w = e.getValue().doubleValue() * scale;
            if (devCapW > 0.0 && w > devCapW) w = devCapW;
            double rounded = Math.round(w * 1000.0) / 1000.0;
            if (rounded > 0.0) out.put(e.getKey(), Double.valueOf(rounded));
        }
        return out;
    }
}
