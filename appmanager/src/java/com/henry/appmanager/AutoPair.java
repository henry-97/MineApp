package com.henry.appmanager;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.Intent;
import android.provider.Settings;
import android.util.Log;
import android.view.accessibility.AccessibilityNodeInfo;

import java.io.File;
import java.security.KeyPair;
import java.security.interfaces.RSAPublicKey;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 全程代点：开发者选项 → 无线调试 → 使用配对码配对设备 → 读码 → 配对 → 回 App。
 *
 * 状态机由一个静态标记驱动，由无障碍事件推进；每次动作之间有 800ms 防抖，
 * 避免同一次事件里连续点击导致误触。
 *
 * ⚠️ 这里会真实点击系统设置页。属于"代用户操作系统"，默认关闭，需显式启动。
 */
final class AutoPair {

    private static final String TAG = "MineAppPair";
    private static final Pattern CODE = Pattern.compile("(?<!\\d)(\\d{6})(?!\\d)");
    private static final Pattern ADDR = Pattern.compile("(\\d{1,3}(?:\\.\\d{1,3}){3}):(\\d+)");

    private enum State { IDLE, OPEN_DEV, DEV_SCAN, WIRELESS_CLICKED, PAIRING, MANUAL, DONE }

    private static State state = State.IDLE;
    private static long lastActionAt, deadline;
    private static int scrollTries;
    private static String code, host;
    private static int port;
    private static long startedAt;
    private static boolean manualNotified;
    private static final long MANUAL_AFTER_MS = 30000;
    private static Runnable pairingToastTick;
    private static boolean pairingToastsActive;
    private static String pairingToastText;

    /** 进入 PAIRING 的时刻；空码检测用它计时 */
    private static long pairingAt;
    /** 空码重开对话框的次数（最多 3 次） */
    private static int pairRetries;
    /** 对话框从弹出到出码通常 1~2 秒；给 4 秒余量再判空 */
    private static final long CODE_WAIT_MS = 4000;
    /** 打开开发者选项的重试：时间与次数 */
    private static long lastOpenDevAt;
    private static int openDevTries;
    /** 发起配对时的 Activity；重试打开 Settings 时优先复用它，避免退化成 Service 上下文。 */
    private static Context launchCtx;

    private static final android.os.Handler H =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private static Runnable tick;

    private AutoPair() { }

    /** 主动轮询当前窗口：不依赖无障碍事件（部分 ROM 会静默不投递） */
    private static void startPolling() {
        if (tick != null) return;
        tick = new Runnable() {
            @Override public void run() {
                if (!running()) { H.removeCallbacks(this); tick = null; return; }
                AccessibilityService s = SvcHolder.svc;
                if (s == null) {
                    H.postDelayed(this, 500);
                    return;
                }
                try {
                    onEvent(s, s.getRootInActiveWindow(), "poll");
                } catch (Throwable ignored) { }
                H.postDelayed(this, 700);
            }
        };
        H.postDelayed(tick, 500);
    }

    static boolean running() { return state != State.IDLE && state != State.DONE; }

    /** 由 App 内按钮调用：跳到开发者选项并把状态机挂起来 */
    static void start(Context ctx) {
        launchCtx = ctx;
        startedAt = System.currentTimeMillis();
        manualNotified = false;
        state = State.OPEN_DEV;
        lastActionAt = 0;
        deadline = System.currentTimeMillis() + 120000;
        scrollTries = 0;
        code = null;
        host = null;
        port = 0;
        pairingAt = 0;
        pairRetries = 0;
        openDevTries = 0;
        lastOpenDevAt = 0;
        Log.i(TAG, "开始自动配对");
        startPolling();
        startPairingToasts();
        // 延迟 600ms 再拉起设置页：MainActivity 自己的启动任务还没稳定时立刻
        // startActivity，会被任务栈顶回前台（2026-12-02 经典版冷启动实测）。
        final Context c = ctx;
        H.postDelayed(new Runnable() {
            @Override public void run() { openDevSettings(c); }
        }, 600);
    }

    /** 配对期间反复显示 Toast；Settings 全屏时用户仍能看到流程没有停。 */
    private static void startPairingToasts() {
        stopPairingToasts();
        pairingToastsActive = true;
        pairingToastText = "MineApp 正在配对，请保持当前页面，不要退出或打断";
        pairingToastTick = new Runnable() {
            @Override public void run() {
                if (!pairingToastsActive) {
                    pairingToastTick = null;
                    return;
                }
                try {
                    android.widget.Toast.makeText(
                            SvcHolder.svc, pairingToastText,
                            android.widget.Toast.LENGTH_SHORT).show();
                } catch (Throwable ignored) { }
                H.postDelayed(this, 2600);
            }
        };
        H.postDelayed(pairingToastTick, 500);
    }

    private static void stopPairingToasts() {
        pairingToastsActive = false;
        if (pairingToastTick != null) {
            H.removeCallbacks(pairingToastTick);
            pairingToastTick = null;
        }
    }

    /** 拉起开发者选项。失败只记日志，由 OPEN_DEV 状态按间隔重试。 */
    private static void openDevSettings(Context ctx) {
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS);
            // 独立 Settings 任务在 HyperOS 上更可靠：跨进程页面会被无障碍事件
            // 正常识别；配对完成后由 shell `am start` 把 App 拉回前台。
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            ctx.startActivity(i);
            Log.i(TAG, "已请求打开开发者选项");
        } catch (Throwable t) {
            Log.w(TAG, "打开开发者选项失败: " + t);
        }
    }

    /** 无障碍事件入口；每个窗口变化调用一次 */
    static void onEvent(AccessibilityService svc, AccessibilityNodeInfo root, CharSequence pkg) {
        if (root == null || pkg == null) return;
        if (state == State.IDLE || state == State.DONE) return;
        long now = System.currentTimeMillis();
        // 用户手动进入配对对话框时，也要能从任意状态读取码和地址。
        if (code == null) {
            readPairInfo(root);
            if (state == State.DONE) return;
        }
        if (state == State.MANUAL) {
            if (now > deadline) fail(svc, "超过 120 秒未完成");
            return;
        }
        if (now > deadline) { fail(svc, "超过 120 秒未完成"); return; }
        // 自动导航在部分 OEM 上可能永远等不到预期节点；到时间后停止代点，
        // 让用户自己翻到配对页，状态机继续只读取配对码。
        if (state != State.PAIRING && now - startedAt > MANUAL_AFTER_MS
                && !manualNotified) {
            enterManual(svc, "自动定位超时");
            return;
        }
        if (now - lastActionAt < 800) return;

        try {
            switch (state) {
                case OPEN_DEV:
                    if (findAny(root, "使用配对码配对设备",
                            "Pair device with pairing code") != null) { // 已经停在无线调试页
                        state = State.WIRELESS_CLICKED;
                        break;
                    }
                    if (hasAny(root, "开发者选项", "Developer options",
                            "Use developer options")) {
                        state = State.DEV_SCAN;
                        Log.i(TAG, "已进入开发者选项，开始找无线调试");
                        break;
                    }
                    // 被权限弹窗或任务栈顶回前台时，设置页可能根本没起来：按 3 秒间隔重试
                    if (now - lastOpenDevAt > 3000) {
                        if (openDevTries >= 3) {
                            enterManual(svc, "打不开开发者选项（可能被权限弹窗拦住）");
                            break;
                        }
                        openDevTries++;
                        lastOpenDevAt = now;
                        Log.i(TAG, "还没进开发者选项，第 " + openDevTries + " 次重试打开");
                        openDevSettings(launchCtx != null ? launchCtx : svc);
                    }
                    break;

                case DEV_SCAN: {
                    AccessibilityNodeInfo w = findAny(root, "无线调试", "Wireless debugging",
                            "Wireless Debugging");
                    if (w != null) {
                        lastActionAt = now;
                        Log.i(TAG, "找到无线调试，点击");
                        if (click(svc, w)) state = State.WIRELESS_CLICKED;
                        else fail(svc, "无线调试节点点不动");
                    } else if (scrollTries < 8 && scroll(svc, root)) {
                        scrollTries++;
                        lastActionAt = now;
                        Log.i(TAG, "没看到无线调试，向下滚动第 " + scrollTries + " 次");
                    } else {
                        enterManual(svc, "翻了 " + scrollTries + " 屏仍没找到无线调试");
                    }
                    break;
                }

                case WIRELESS_CLICKED: {
                    if (handleWifiDebuggingConsent(svc, root)) break;
                    // 上一轮关闭失败时对话框可能还开着，挡着后面的配对入口，先清掉
                    if (hasAny(root, "WLAN 配对码", "Wi-Fi pairing code",
                            "Wi‑Fi pairing code")) {
                        lastActionAt = now;
                        Log.i(TAG, "配对对话框仍开着，先关掉");
                        dismissPairDialog(svc, root);
                        break;
                    }
                    // 🔴 必须先查总开关：关闭时「使用配对码配对设备」这一项**照样显示**，
                    // 点开只有一个空对话框（没有码），会白白耗掉三次重试。
                    // 2026-12-02 实测：开关=0 时连续 4 次点开都是空码。
                    AccessibilityNodeInfo sw = findSwitchNearLabel(root,
                            "无线调试", "Wireless debugging", "Wireless Debugging");
                    if (sw != null && !sw.isChecked()) {
                        lastActionAt = now;
                        Log.i(TAG, "无线调试总开关是关的，先打开");
                        if (!click(svc, sw)) enterManual(svc, "无线调试开关点不动");
                        break;
                    }
                    AccessibilityNodeInfo p = findAny(root, "使用配对码配对设备",
                            "Pair device with pairing code");
                    if (p != null) {
                        lastActionAt = now;
                        Log.i(TAG, "找到配对码入口，点击（第 " + (pairRetries + 1) + " 次）");
                        if (click(svc, p)) {
                            state = State.PAIRING;
                            pairingAt = now;
                        } else {
                            enterManual(svc, "配对码入口点不动");
                        }
                        break;
                    }
                    // 既没配对入口也没开关：说明不在无线调试子页（典型是关闭对话框时
                    // 返回键退过头，退回了「开发者选项」主页面）→ 重新进入
                    AccessibilityNodeInfo w = findAny(root, "无线调试", "Wireless debugging",
                            "Wireless Debugging");
                    if (w != null) {
                        lastActionAt = now;
                        Log.i(TAG, "不在无线调试子页，重新进入");
                        state = State.DEV_SCAN;
                    }
                    break;
                }

                case PAIRING: {
                    if (code == null) readPairInfo(root);
                    // 🔴 空码检测：对话框已弹出，但过了 CODE_WAIT_MS 仍读不到码。
                    // 这是 ROM 的偶发行为（同一次会话里第一次空、重开就有，2026-12-02 实测），
                    // 不重开就会一直空转到截止时间。
                    if (code == null && pairingAt > 0 && now - pairingAt > CODE_WAIT_MS) {
                        if (pairRetries >= 3) {
                            enterManual(svc, "配对码连续 3 次为空");
                            break;
                        }
                        pairRetries++;
                        Log.w(TAG, "配对码为空，第 " + pairRetries + " 次重开对话框");
                        pairingAt = 0;
                        lastActionAt = now;
                        dismissPairDialog(svc, root);
                        // 关闭动作可能停在任意一层（对话框 / 无线调试页 / 开发者选项），
                        // 从 OPEN_DEV 重新探路最稳，它会按当前页面自动选下一步
                        state = State.OPEN_DEV;
                    }
                    break;
                }

                default:
                    break;
            }
        } catch (Throwable t) {
            fail(svc, "异常: " + t);
        }
    }

    private static boolean readPairInfo(AccessibilityNodeInfo root) {
        StringBuilder all = new StringBuilder();
        dump(root, all, 0);
        String s = all.toString();

        // 两个字段都拿到才认，避免「有码无端口」的半状态让下一轮不再重读
        String gotCode = null, gotHost = null;
        int gotPort = 0;
        Matcher m = CODE.matcher(s);
        if (m.find()) gotCode = m.group(1);
        Matcher a = ADDR.matcher(s);
        if (a.find()) { gotHost = a.group(1); gotPort = Integer.parseInt(a.group(2)); }
        if (gotCode == null || gotPort == 0) return false;

        code = gotCode;
        host = gotHost;
        port = gotPort;
        Log.i(TAG, "读到 码=" + code + " 地址=" + host + ":" + port);
        state = State.DONE;
        final AccessibilityService svc = (AccessibilityService) SvcHolder.svc;
        final String c = code;
        final String h = host;
        final int p = port;
        new Thread(new Runnable() {
            @Override public void run() {
                File dir = new File(SvcHolder.svc.getFilesDir(), "pair");
                dir.mkdirs();
                String err;
                try {
                    KeyPair kp = AdbKey.ensureKey(dir);
                    err = PairClient.pair(dir, h, p, c, (RSAPublicKey) kp.getPublic());
                } catch (Throwable t) {
                    err = "异常: " + t;
                }
                if (err == null) {
                    Log.i(TAG, "配对成功，开始发现连接端口");
                    discoverConnectPort(launchCtx != null ? launchCtx : SvcHolder.svc);
                } else {
                    Log.e(TAG, "配对失败: " + err);
                    backToApp(launchCtx != null ? launchCtx : SvcHolder.svc, err);
                }
            }
        }).start();
        return true;
    }

    /**
     * 配对成功后还要拿到 _adb-tls-connect 的动态端口 —— 它和配对端口不是同一个，
     * 且每次开关无线调试都会变，只能现查（mDNS）。
     */
    private static void discoverConnectPort(final Context ctx) {
        final Mdns mdns = new Mdns(ctx, PairClient.TYPE_CONNECT, new Mdns.OnPort() {
            @Override public void onPort(int port, String host) {
                AdbService.enableWireless(ctx, port);
                Log.i(TAG, "连接端口 " + port + "，已切到无线调试模式");
                backToApp(ctx, null);
            }

            @Override public void onFail(String why) {
                Log.w(TAG, "配对成功但没找到连接端口: " + why);
                backToApp(ctx, "配对成功，但没发现连接端口（" + why + "）");
            }
        });
        mdns.start(8000);
    }

    private static void backToApp(Context ctx, String err) {
        stopPairingToasts();
        // MIUI 会拒绝 AccessibilityService 的后台 startActivity（日志里是
        // DeviceGuard: Permission Denied Activity）。配对后无线 ADB 通道已建立，
        // 优先用同一 AdbService 实例执行 shell `am start`，它不受该限制。
        if (AdbService.bringSelfToFront(ctx)) {
            return;
        }
        final AccessibilityService svc = SvcHolder.svc;
        if (svc != null) {
            H.post(new Runnable() {
                @Override public void run() {
                    popSettingsToApp(svc, ctx, err, 0);
                }
            });
            return;
        }
        launchApp(ctx, err);
    }

    private static void popSettingsToApp(final AccessibilityService svc, final Context ctx,
                                         final String err, final int attempt) {
        if (attempt >= 4 || svc == null) {
            launchApp(ctx, err);
            return;
        }
        AccessibilityNodeInfo root = null;
        try {
            root = svc.getRootInActiveWindow();
        } catch (Throwable ignored) { }
        String pkg = root == null || root.getPackageName() == null
                ? "" : root.getPackageName().toString();
        if (ctx != null && ctx.getPackageName().equals(pkg)) {
            return;
        }
        if ("com.android.settings".equals(pkg)
                || pkg.contains("permissioncontroller")) {
            try {
                svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
            } catch (Throwable ignored) {
                launchApp(ctx, err);
                return;
            }
            H.postDelayed(new Runnable() {
                @Override public void run() {
                    popSettingsToApp(svc, ctx, err, attempt + 1);
                }
            }, 700);
            return;
        }
        // 不在 Settings 中（例如已经回到桌面）时，最后才尝试启动 Activity。
        launchApp(ctx, err);
    }

    private static void launchApp(Context ctx, String err) {
        try {
            Intent i = new Intent(ctx, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            if (!(ctx instanceof android.app.Activity)) {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            }
            i.putExtra("pairResult", err == null ? "OK" : err);
            ctx.startActivity(i);
            Log.i(TAG, "已请求回到 MineApp");
        } catch (Throwable t) {
            Log.e(TAG, "回切失败: " + t);
        }
    }

    /**
     * 自动导航失败时停止代点，但保留无障碍读取能力。用户只需自己找到
     * “无线调试 → 使用配对码配对设备”，状态机会继续从当前窗口读取配对码。
     */
    private static void enterManual(AccessibilityService svc, String why) {
        if (state == State.MANUAL || state == State.DONE) return;
        state = State.MANUAL;
        manualNotified = true;
        pairingToastText = "请手动进入「无线调试 → 使用配对码配对设备」，MineApp 正在等待并继续配对，不要退出";
        Log.w(TAG, "切换手动接力: " + why);
        if (svc == null) return;
        final String msg;
        String lang = java.util.Locale.getDefault().getLanguage();
        if ("en".equals(lang)) {
            msg = "Auto-detection stopped. Open Wireless debugging > Pair device with pairing code; this app will read the code and continue.";
        } else {
            msg = "自动定位已停止。请手动打开「无线调试 → 使用配对码配对设备」，本应用会读取配对码并继续完成配对。";
        }
        H.post(new Runnable() {
            @Override public void run() {
                try {
                    android.widget.Toast.makeText(
                            SvcHolder.svc, msg, android.widget.Toast.LENGTH_LONG).show();
                } catch (Throwable ignored) { }
            }
        });
    }

    private static void fail(Context ctx, String why) {
        Log.e(TAG, "失败: " + why);
        state = State.DONE;
        stopPairingToasts();
        backToApp(ctx, why);
    }

    /**
     * 关掉配对对话框：优先点「取消」，找不到再按返回键。
     * 不在这里验证结果——下一轮 tick 会用「WLAN 配对码」是否还在来判断。
     */
    private static void dismissPairDialog(AccessibilityService svc, AccessibilityNodeInfo root) {
        AccessibilityNodeInfo cancel = findAny(root, "取消", "Cancel");
        if (cancel != null && click(svc, cancel)) {
            Log.i(TAG, "已点「取消」关闭对话框");
            return;
        }
        try {
            svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
            Log.i(TAG, "已按返回键关闭对话框");
        } catch (Throwable t) {
            Log.w(TAG, "返回键失败: " + t);
        }
    }

    /**
     * Android 11+ 第一次在某个 WLAN 打开无线调试时会弹网络授权框：
     * "Allow wireless debugging on this network?" + "Always allow on this network".
     * 不处理这个框，总开关永远保持关闭。
     */
    private static boolean handleWifiDebuggingConsent(
            AccessibilityService svc, AccessibilityNodeInfo root) {
        boolean looksLikeConsent = hasAny(root,
                "Allow wireless debugging on this network?",
                "允许在此网络上进行无线调试吗？",
                "是否允许在此网络上进行无线调试？",
                "要在此网络上允许无线调试吗？",
                "是否允许在此 WLAN 网络上进行无线调试？");
        if (!looksLikeConsent
                && !(has(root, "无线调试") && has(root, "网络")
                        && findButton(root, "允许") != null)) {
            return false;
        }

        AccessibilityNodeInfo always = findAny(root,
                "Always allow on this network",
                "始终允许在此网络上",
                "始终允许连接此网络");
        if (always != null) {
            AccessibilityNodeInfo target = findCheckable(always);
            if (target != null && !target.isChecked()) click(svc, target);
            else if (target == null) click(svc, always);
        }

        AccessibilityNodeInfo allow = findButton(root, "Allow", "允许");
        if (allow == null) return false;
        return click(svc, allow);
    }

    // ---- 节点工具 ----

    private static boolean has(AccessibilityNodeInfo root, String text) {
        return find(root, text) != null;
    }

    private static boolean hasAny(AccessibilityNodeInfo root, String... texts) {
        return findAny(root, texts) != null;
    }

    private static AccessibilityNodeInfo findAny(AccessibilityNodeInfo root, String... texts) {
        for (String text : texts) {
            AccessibilityNodeInfo n = find(root, text);
            if (n != null) return n;
        }
        return null;
    }

    private static AccessibilityNodeInfo findCheckable(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo n = node;
        for (int i = 0; i < 5 && n != null; i++) {
            if (n.isCheckable()) return n;
            n = n.getParent();
        }
        return null;
    }

    private static AccessibilityNodeInfo findButton(AccessibilityNodeInfo node, String... labels) {
        if (node == null) return null;
        CharSequence cls = node.getClassName();
        if (isOnScreen(node)
                && node.isEnabled()
                && (node.isClickable()
                    || (cls != null && cls.toString().contains("Button")))
                && matchesLabels(node, labels)) {
            return node;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo result = findButton(node.getChild(i), labels);
            if (result != null) return result;
        }
        return null;
    }

    /** 找无线调试的总开关：系统设置里是一个 android.widget.Switch（checkable=true）。 */
    private static AccessibilityNodeInfo findSwitch(AccessibilityNodeInfo node) {
        if (node == null) return null;
        CharSequence cls = node.getClassName();
        if (cls != null && cls.toString().contains("Switch")
                && node.isCheckable() && isOnScreen(node)) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo r = findSwitch(node.getChild(i));
            if (r != null) return r;
        }
        return null;
    }

    /**
     * 不直接取页面里的第一个 Switch，而是在“无线调试”文字所在行附近找开关。
     * 这样开发者选项页面同时存在多个开关时，不会误点其他开关。
     */
    private static AccessibilityNodeInfo findSwitchNearLabel(
            AccessibilityNodeInfo root, String... labels) {
        AccessibilityNodeInfo label = findAny(root, labels);
        if (label == null) return null;
        android.graphics.Rect lr = new android.graphics.Rect();
        label.getBoundsInScreen(lr);
        AccessibilityNodeInfo n = label;
        for (int i = 0; i < 7 && n != null; i++) {
            AccessibilityNodeInfo sw = findSwitch(n);
            if (sw != null) {
                android.graphics.Rect sr = new android.graphics.Rect();
                sw.getBoundsInScreen(sr);
                int top = Math.max(lr.top, sr.top);
                int bottom = Math.min(lr.bottom, sr.bottom);
                if (bottom > top) return sw;
            }
            n = n.getParent();
        }
        return null;
    }

    private static AccessibilityNodeInfo find(AccessibilityNodeInfo node, String text) {
        AccessibilityNodeInfo[] heading = new AccessibilityNodeInfo[1];
        AccessibilityNodeInfo found = findNode(node, text, heading);
        return found != null ? found : heading[0];
    }

    private static AccessibilityNodeInfo findNode(AccessibilityNodeInfo node, String text,
                                                  AccessibilityNodeInfo[] heading) {
        if (node == null) return null;
        if (isOnScreen(node) && node.isEnabled()
                && matchesLabels(node, new String[]{text})) {
            if (isActionBarHeading(node)) {
                if (heading[0] == null) heading[0] = node;
            } else {
                return node;
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo r = findNode(node.getChild(i), text, heading);
            if (r != null) return r;
        }
        return null;
    }

    private static boolean isActionBarHeading(AccessibilityNodeInfo node) {
        try {
            String id = node.getViewIdResourceName();
            return id != null && id.contains("action_bar_title");
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean matchesLabels(AccessibilityNodeInfo node, String... labels) {
        if (node == null || labels == null) return false;
        CharSequence text = node.getText();
        CharSequence desc = node.getContentDescription();
        for (String label : labels) {
            if (label == null) continue;
            String needle = label.toLowerCase(java.util.Locale.ROOT);
            if (text != null
                    && text.toString().toLowerCase(java.util.Locale.ROOT).contains(needle)) {
                return true;
            }
            if (desc != null
                    && desc.toString().toLowerCase(java.util.Locale.ROOT).contains(needle)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isOnScreen(AccessibilityNodeInfo node) {
        if (node == null) return false;
        try {
            if (!node.isVisibleToUser()) return false;
            android.graphics.Rect r = new android.graphics.Rect();
            node.getBoundsInScreen(r);
            return r.width() > 0 && r.height() > 0 && r.right > 0 && r.bottom > 0;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 点击一个文字节点：先试自身/祖先的 ACTION_CLICK，
     * 都不行就在节点中心发一次手势点击（系统设置里大量行是自定义控件，
     * performAction 会返回 true 但不生效，必须真手势）。
     */
    private static boolean click(AccessibilityService svc, AccessibilityNodeInfo node) {
        AccessibilityNodeInfo n = node;
        for (int i = 0; i < 6 && n != null; i++) {
            if (isOnScreen(n) && n.isEnabled() && n.isClickable()
                    && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return true;
            }
            n = n.getParent();
        }
        if (!isOnScreen(node) || !node.isEnabled()) return false;
        return tap(svc, node);
    }

    private static boolean tap(AccessibilityService svc, AccessibilityNodeInfo node) {
        try {
            android.graphics.Rect r = new android.graphics.Rect();
            node.getBoundsInScreen(r);
            if (r.width() <= 0 || r.height() <= 0) return false;
            android.graphics.Path path = new android.graphics.Path();
            path.moveTo(r.exactCenterX(), r.exactCenterY());
            android.accessibilityservice.GestureDescription.StrokeDescription st =
                    new android.accessibilityservice.GestureDescription.StrokeDescription(path, 0, 60);
            android.accessibilityservice.GestureDescription gd =
                    new android.accessibilityservice.GestureDescription.Builder().addStroke(st).build();
            boolean ok = svc.dispatchGesture(gd, null, null);
            Log.i(TAG, "手势点击 (" + r.exactCenterX() + "," + r.exactCenterY() + ") → " + ok);
            return ok;
        } catch (Throwable t) {
            Log.w(TAG, "手势点击失败: " + t);
            return false;
        }
    }

    private static boolean scroll(AccessibilityService svc, AccessibilityNodeInfo root) {
        AccessibilityNodeInfo s = findScrollable(root);
        if (s != null && s.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) {
            return true;
        }
        // AOSP Settings 的滚动容器有时不暴露可执行 ACTION_SCROLL_FORWARD，
        // 用一次屏幕滑动手势兜底；MIUI 仍优先走上面的语义滚动。
        if (svc == null) return false;
        try {
            android.util.DisplayMetrics dm = svc.getResources().getDisplayMetrics();
            float x = dm.widthPixels * 0.5f;
            float y1 = dm.heightPixels * 0.78f;
            float y2 = dm.heightPixels * 0.28f;
            android.graphics.Path path = new android.graphics.Path();
            path.moveTo(x, y1);
            path.lineTo(x, y2);
            android.accessibilityservice.GestureDescription.StrokeDescription stroke =
                    new android.accessibilityservice.GestureDescription.StrokeDescription(
                            path, 0, 550);
            android.accessibilityservice.GestureDescription gd =
                    new android.accessibilityservice.GestureDescription.Builder()
                            .addStroke(stroke).build();
            return svc.dispatchGesture(gd, null, null);
        } catch (Throwable t) {
            return false;
        }
    }

    private static AccessibilityNodeInfo findScrollable(AccessibilityNodeInfo node) {
        if (node == null) return null;
        if (node.isScrollable()) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo r = findScrollable(node.getChild(i));
            if (r != null) return r;
        }
        return null;
    }

    private static void dump(AccessibilityNodeInfo node, StringBuilder sb, int depth) {
        if (node == null || depth > 25) return;
        CharSequence t = node.getText();
        if (t != null && t.length() > 0) sb.append(t).append('\n');
        for (int i = 0; i < node.getChildCount(); i++) dump(node.getChild(i), sb, depth + 1);
    }

    /** 让 AutoPair 拿到 Service 实例（配对线程里要用 Context） */
    static final class SvcHolder {
        static AccessibilityService svc;
    }
}
