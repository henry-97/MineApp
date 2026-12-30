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
    private static final String[] WIRELESS_ROW_LABELS = {
            "无线调试", "無線偵錯", "Wireless debugging", "Wireless Debugging"
    };
    private static final String[] WIRELESS_SWITCH_LABELS = {
            "启用无线调试", "使用无线调试", "啟用無線偵錯", "使用無線偵錯",
            "Use wireless debugging", "无线调试", "無線偵錯",
            "Wireless debugging", "Wireless Debugging"
    };
    private static final String[] PAIR_ENTRY_LABELS = {
            "使用配对码配对设备", "输入配对码配对设备",
            "使用配對碼配對裝置", "輸入配對碼配對裝置",
            "Pair device with pairing code"
    };
    private static final String[] WIRELESS_SUBPAGE_HINTS = {
            "启用无线调试", "使用无线调试", "Use wireless debugging",
            "扫描二维码配对设备", "使用二维码配对设备", "Pair device with QR code",
            "已配对的设备", "已配對的裝置", "Paired devices",
            "IP 地址和端口", "IP 位址和連接埠", "IP address & Port"
    };
    private static final String[] PAIR_DIALOG_HINTS = {
            "WLAN 配对码", "Wi-Fi 配对码", "Wi-Fi 配對碼",
            "Wi-Fi pairing code", "Wi\u2011Fi pairing code"
    };

    private enum State { IDLE, OPEN_DEV, DEV_SCAN, WIRELESS_CLICKED, PAIRING, MANUAL, DONE }

    private static volatile State state = State.IDLE;
    private static volatile boolean finishing;
    private static long lastActionAt, deadline;
    private static int scrollTries;
    private static String lastScrollSig;
    private static boolean forceGestureScroll;
    private static String code, host;
    private static int port;
    private static long startedAt;
    private static boolean manualNotified;
    private static final long MANUAL_AFTER_MS = 30000;
    private static Runnable pairingToastTick;
    private static boolean pairingToastsActive;
    private static String pairingToastText;
    private static int pairingToastCount;
    private static android.widget.Toast activeToast;
    private static long lastNullRootLogAt;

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
                    onEvent(s, null, "poll");
                } catch (Throwable t) {
                    Log.w(TAG, "poll 异常: " + t);
                }
                H.postDelayed(this, 700);
            }
        };
        H.postDelayed(tick, 500);
    }

    static boolean running() { return state != State.IDLE && state != State.DONE; }
    static boolean busy() { return running() || finishing; }

    /** 由 App 内按钮调用：跳到开发者选项并把状态机挂起来 */
    static void start(Context ctx) {
        if (busy()) return;
        launchCtx = ctx;
        AdbAutoRecover.pairPhase(ctx,"pairing");
        startedAt = System.currentTimeMillis();
        manualNotified = false;
        state = State.OPEN_DEV;
        lastActionAt = 0;
        deadline = System.currentTimeMillis() + 120000;
        scrollTries = 0;
        lastScrollSig = "";
        forceGestureScroll = false;
        code = null;
        host = null;
        port = 0;
        pairingAt = 0;
        pairRetries = 0;
        openDevTries = 0;
        lastOpenDevAt = startedAt;
        lastNullRootLogAt = 0;
        Log.i(TAG, "开始自动配对");
        A11yService.markUsed(ctx);
        A11yService.refreshEventFilter();
        startPairingToasts();
        // 延迟 600ms 再拉起设置页：MainActivity 自己的启动任务还没稳定时立刻
        // startActivity，会被任务栈顶回前台（2026-12-02 经典版冷启动实测）。
        // 先请求打开系统页面，再启动兜底轮询。提前轮询会在主线程遍历本应用的 WebView。
        final Context c = ctx;
        H.postDelayed(new Runnable() {
            @Override public void run() {
                if (state == State.OPEN_DEV) openDevSettings(c);
                if (running()) startPolling();
            }
        }, 600);
    }

    /** 配对期间低频显示 Toast（10s 间隔 + 每阶段最多 3 次，避开 HyperOS/AOSP Toast 配额限制）。 */
    private static void startPairingToasts() {
        stopPairingToasts();
        pairingToastsActive = true;
        pairingToastCount = 0;
        pairingToastText = "MineApp 正在配对，请保持当前页面，不要退出或打断";
        pairingToastTick = new Runnable() {
            @Override public void run() {
                if (!pairingToastsActive) {
                    pairingToastTick = null;
                    return;
                }
                if (pairingToastCount < 3) {
                    pairingToastCount++;
                    showToastSafe(pairingToastText, android.widget.Toast.LENGTH_LONG);
                }
                H.postDelayed(this, 10000);
            }
        };
        H.postDelayed(pairingToastTick, 500);
    }

    private static void showToastSafe(String text, int duration) {
        try {
            if (SvcHolder.svc == null) return;
            if (activeToast != null) {
                try { activeToast.cancel(); } catch (Throwable ignored) { }
            }
            activeToast = android.widget.Toast.makeText(SvcHolder.svc, text, duration);
            activeToast.show();
        } catch (Throwable ignored) { }
    }

    private static void stopPairingToasts() {
        pairingToastsActive = false;
        if (pairingToastTick != null) {
            H.removeCallbacks(pairingToastTick);
            pairingToastTick = null;
        }
        if (activeToast != null) {
            try { activeToast.cancel(); } catch (Throwable ignored) { }
            activeToast = null;
        }
    }

    /** 拉起开发者选项。失败只记日志，由 OPEN_DEV 状态按间隔重试。 */
    private static void openDevSettings(Context ctx) {
        try {
            lastOpenDevAt = System.currentTimeMillis();
            Intent i = new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS);
            // 独立 Settings 任务在 HyperOS 上更可靠：跨进程页面会被无障碍事件
            // 正常识别；配对完成后由 shell `am start` 把 App 拉回前台。
            // 不加 FLAG_ACTIVITY_CLEAR_TASK：HyperOS 3 上对已存在的 Settings 任务发 CLEAR_TASK
            // 会触发 AccessibilityManagerService "wait for adding window timeout" 导致新窗口 root 恒为 null。
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
            Log.i(TAG, "已请求打开开发者选项");
        } catch (Throwable t) {
            Log.w(TAG, "打开开发者选项失败: " + t);
        }
    }

    /**
     * 获取最适合配对状态机读取的窗口根节点：
     * 优先 active window（若是系统设置或权限弹窗则直接返回），
     * 若被 HyperOS 悬浮窗/过渡瞬间抢占或返回 null，则遍历交互窗口兜底定位 com.android.settings。
     */
    private static AccessibilityNodeInfo resolveRoot(AccessibilityService svc) {
        if (svc == null) return null;
        AccessibilityNodeInfo active = null;
        try {
            active = svc.getRootInActiveWindow();
        } catch (Throwable ignored) { }
        if (active != null) {
            CharSequence p = active.getPackageName();
            String ps = p == null ? "" : p.toString();
            if ("com.android.settings".equals(ps) || ps.contains("permissioncontroller")) {
                return active;
            }
        }
        try {
            java.util.List<android.view.accessibility.AccessibilityWindowInfo> wins = svc.getWindows();
            if (wins != null) {
                AccessibilityNodeInfo bestSettings = null;
                int bestLayer = Integer.MIN_VALUE;
                boolean bestFocused = false;
                for (android.view.accessibility.AccessibilityWindowInfo w : wins) {
                    if (w == null) continue;
                    AccessibilityNodeInfo r = null;
                    try { r = w.getRoot(); } catch (Throwable ignored) { }
                    if (r == null) continue;
                    CharSequence p = r.getPackageName();
                    if (p != null && "com.android.settings".equals(p.toString())) {
                        boolean foc = w.isFocused() || w.isActive();
                        int layer = w.getLayer();
                        if (bestSettings == null
                                || (foc && !bestFocused)
                                || (foc == bestFocused && layer > bestLayer)) {
                            bestSettings = r;
                            bestFocused = foc;
                            bestLayer = layer;
                        }
                    }
                }
                if (bestSettings != null) return bestSettings;
            }
        } catch (Throwable ignored) { }
        return active;
    }

    /** 无障碍事件入口；每个窗口变化调用一次 */
    static void onEvent(AccessibilityService svc, AccessibilityNodeInfo root, CharSequence pkg) {
        if (state == State.IDLE || state == State.DONE) return;
        long now = System.currentTimeMillis();
        if (now > deadline) { fail(svc, "超过 120 秒未完成"); return; }
        if (root == null) {
            root = resolveRoot(svc);
        } else {
            CharSequence rp = root.getPackageName();
            if (rp == null || !"com.android.settings".equals(rp.toString())) {
                AccessibilityNodeInfo alt = resolveRoot(svc);
                if (alt != null) root = alt;
            }
        }
        if (root == null) {
            if (now - lastNullRootLogAt > 5000) {
                lastNullRootLogAt = now;
                Log.w(TAG, "当前无障碍窗口为空 (state=" + state + ") " + diagA11y(svc));
            }
            if (state != State.PAIRING && now - startedAt > MANUAL_AFTER_MS
                    && !manualNotified) {
                enterManual(svc, "自动定位超时（无障碍暂未读取到设置窗口）");
            }
            return;
        }
        // Only inspect pairing codes in Settings, never in our WebView or an unrelated app.
        boolean settingsWindow = "com.android.settings".equals(String.valueOf(root.getPackageName()));
        if (!settingsWindow && state != State.OPEN_DEV) return;
        // 用户手动进入配对对话框时，也要能从任意状态读取码和地址。
        if (settingsWindow && code == null) {
            readPairInfo(root);
            if (state == State.DONE) return;
        }
        if (state == State.MANUAL) {
            return;
        }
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
                    if (settingsWindow && (findAny(root, PAIR_ENTRY_LABELS) != null
                            || hasAny(root, WIRELESS_SUBPAGE_HINTS))) { // 已经停在无线调试页
                        state = State.WIRELESS_CLICKED;
                        Log.i(TAG, "已在无线调试子页，切换 WIRELESS_CLICKED");
                        break;
                    }
                    if (settingsWindow && hasAny(root, "开发者选项", "开启开发者选项", "Developer options",
                            "Use developer options", "启用开发者选项")) {
                        state = State.DEV_SCAN;
                        lastScrollSig = "";
                        forceGestureScroll = false;
                        Log.i(TAG, "已进入开发者选项，开始找无线调试");
                        break;
                    }
                    // 被权限弹窗或任务栈顶回前台时，设置页可能根本没起来：按 3 秒间隔重试
                    if (now - lastOpenDevAt > 3000) {
                        if (openDevTries >= 1 || !AdbAutoRecover.devAvailable(svc)) {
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
                    if (findAny(root, PAIR_ENTRY_LABELS) != null
                            || hasAny(root, WIRELESS_SUBPAGE_HINTS)) {
                        state = State.WIRELESS_CLICKED;
                        Log.i(TAG, "已进入无线调试子页，切换 WIRELESS_CLICKED");
                        break;
                    }
                    AccessibilityNodeInfo w = findClickableRow(root, WIRELESS_ROW_LABELS);
                    if (w != null) {
                        lastActionAt = now;
                        Log.i(TAG, "找到无线调试，点击");
                        if (click(svc, w)) state = State.WIRELESS_CLICKED;
                        else fail(svc, "无线调试节点点不动");
                    } else if (scrollTries < 10) {
                        String sig = screenSignature(root);
                        if (scrollTries > 0 && !sig.isEmpty() && sig.equals(lastScrollSig)) {
                            // 上一次语义滚动返回 true 但界面没动（典型是 Android 17 嵌套 scrollable）：改用手势滑动
                            forceGestureScroll = true;
                            Log.i(TAG, "语义滚动未生效，切换手势滑动");
                        }
                        lastScrollSig = sig;
                        if (scroll(svc, root, forceGestureScroll)) {
                            scrollTries++;
                            lastActionAt = now;
                            Log.i(TAG, "没看到无线调试，向下滚动第 " + scrollTries + " 次");
                        } else {
                            enterManual(svc, "翻了 " + scrollTries + " 屏仍没找到无线调试");
                        }
                    } else {
                        enterManual(svc, "翻了 " + scrollTries + " 屏仍没找到无线调试");
                    }
                    break;
                }

                case WIRELESS_CLICKED: {
                    if (handleWifiDebuggingConsent(svc, root)) break;
                    // 配对对话框已弹出（可能是刚点开正在渲染 6 位码，也可能是旧弹窗）：
                    // 先切到 PAIRING 等 CODE_WAIT_MS 读码，不再立刻点「取消」误杀新弹窗。
                    if (hasAny(root, PAIR_DIALOG_HINTS)) {
                        lastActionAt = now;
                        state = State.PAIRING;
                        pairingAt = now;
                        Log.i(TAG, "检测到配对对话框，等待读取配对码");
                        break;
                    }
                    // 🔴 必须先查总开关：关闭时「使用/输入配对码配对设备」这一项照样显示，
                    // 点开只有一个空对话框（没有码），会白白耗掉三次重试。
                    AccessibilityNodeInfo sw = findSwitchNearLabel(root, WIRELESS_SWITCH_LABELS);
                    if (sw != null && !sw.isChecked()) {
                        lastActionAt = now;
                        Log.i(TAG, "无线调试总开关是关的，先打开");
                        if (!click(svc, sw)) enterManual(svc, "无线调试开关点不动");
                        break;
                    }
                    AccessibilityNodeInfo p = findAny(root, PAIR_ENTRY_LABELS);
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
                    // 已经在无线调试子页但还没看到配对入口（例如屏幕较小需要轻微下滑）：不误判为退回开发者选项
                    if (hasAny(root, WIRELESS_SUBPAGE_HINTS)) {
                        lastActionAt = now;
                        scroll(svc, root, true);
                        break;
                    }
                    // 既没配对入口也没子页特征，且看到可点击的「无线调试」设置行：说明退回了「开发者选项」→ 重新进入
                    AccessibilityNodeInfo w = findClickableRow(root, WIRELESS_ROW_LABELS);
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
        Log.i(TAG,"已收到本机配对信息");
        finishing = true;
        state = State.DONE;
        A11yService.refreshEventFilter();
        final AccessibilityService svc = (AccessibilityService) SvcHolder.svc;
        final String c = code;
        final String h = host;
        final int p = port;
        new Thread(new Runnable() {
            @Override public void run() {
                String err;
                try {
                    File dir = new File(svc.getFilesDir(), "pair");
                    dir.mkdirs();
                    KeyPair kp = AdbKey.ensureKey(dir);
                    err = PairClient.pair(dir, h, p, c, (RSAPublicKey) kp.getPublic());
                } catch (Throwable t) {
                    err = "异常: " + t;
                }
                if (err == null) {
                    AdbAutoRecover.pairPhase(launchCtx,"discovering");
                    discoverConnectPort(launchCtx != null ? launchCtx : SvcHolder.svc);
                } else {
                    AdbAutoRecover.pairPhase(launchCtx,"pair_failed");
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
        new Thread(new Runnable(){
            @Override public void run(){
                boolean done=false;
                try{
                    AdbService svc=AdbService.shared(ctx,null);
                    int port=svc.discoverFreshWirelessPort(8000);
                    if(port<=0)port=svc.discoverFreshWirelessPort(5000);
                    if(port<=0){
                        AdbAutoRecover.pairPhase(ctx,"mdns_timeout");
                        return;
                    }
                    AdbAutoRecover.pairPhase(ctx,"checking");
                    if(!AdbAutoRecover.verifyWithBackoff(ctx,port))return;
                    AdbService.enableWireless(ctx,port);
                    boolean connected=AdbService.promoteWirelessToTcpip(ctx);
                    if(!connected)connected=svc.isLive() || "ok".equals(svc.state());
                    boolean perm=AdbAutoRecover.hasWriteSecureSettings(ctx);
                    if(connected&&AdbAutoRecover.isEnabled(ctx)){
                        perm=AdbAutoRecover.ensurePermission(ctx,svc);
                        AdbAutoRecover.syncTrustedWifiAsync(ctx,svc,true);
                    }
                    AdbAutoRecover.pairPhase(ctx,!connected?"retry":perm?"complete":"permission");
                    done=connected;
                }catch(Exception e){AdbAutoRecover.pairPhase(ctx,"retry");}
                finally{backToApp(ctx,done?null:"请查看重启自恢复体检");}
            }
        },"pair-finish").start();
    }

    private static void backToApp(final Context ctx, final String err) {
        finishing = false;
        launchCtx = null;
        stopPairingToasts();
        // MIUI 会拒绝 AccessibilityService 的后台 startActivity（日志里是
        // DeviceGuard: Permission Denied Activity）。配对后无线 ADB 通道已建立，
        // 优先用同一 AdbService 实例执行 shell `am start`；若当前在主线程（如超时 fail），
        // 切到后台线程执行，避免触发 NetworkOnMainThreadException。
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            new Thread(new Runnable() {
                @Override public void run() {
                    if (AdbService.bringSelfToFront(ctx)) return;
                    fallbackBackToApp(ctx, err);
                }
            }, "pair-return").start();
            return;
        }
        if (AdbService.bringSelfToFront(ctx)) {
            return;
        }
        fallbackBackToApp(ctx, err);
    }

    private static void fallbackBackToApp(final Context ctx, final String err) {
        final AccessibilityService svc = SvcHolder.svc;
        if (svc != null) {
            H.post(new Runnable() {
                @Override public void run() {
                    popSettingsToApp(svc, ctx, err, 0);
                }
            });
            return;
        }
        H.post(new Runnable() {
            @Override public void run() {
                launchApp(ctx, err);
            }
        });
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
        pairingToastCount = 1;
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
                showToastSafe(msg, android.widget.Toast.LENGTH_LONG);
            }
        });
    }

    private static void fail(Context ctx, String why) {
        AdbAutoRecover.pairPhase(ctx,"pair_failed");
        Log.w(TAG,"配对未完成");
        state = State.DONE;
        A11yService.refreshEventFilter();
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
     *
     * 兼容 AOSP、HyperOS/MIUI、MyOS（中兴/努比亚/红魔无标题弹窗，仅展示 SSID/BSSID + 勾选框）
     * 等不同 ROM 文案；先探测同层或父级 CheckBox 状态，绝不误把默认已勾选的「始终允许」反点取消。
     */
    private static boolean handleWifiDebuggingConsent(
            AccessibilityService svc, AccessibilityNodeInfo root) {
        boolean looksLikeConsent = hasAny(root,
                "Allow wireless debugging on this network?",
                "允许在此网络上进行无线调试吗？",
                "是否允许在此网络上进行无线调试？",
                "要在此网络上允许无线调试吗？",
                "是否允许在此 WLAN 网络上进行无线调试？",
                "允许通过此网络进行无线调试吗？",
                "是否允许通过此网络进行无线调试？",
                "始终允许通过此网络进行调试",
                "始终允许通过此 WLAN 网络进行调试",
                "始终允许在此网络上",
                "始终允许连接此网络",
                "Always allow on this network");
        if (!looksLikeConsent) {
            boolean hasWifiField = hasAny(root, "BSSID", "WLAN 地址", "网络名称 (SSID)")
                    || (has(root, "无线调试") && has(root, "网络"));
            if (!hasWifiField || findButton(root, "Allow", "允许") == null) {
                return false;
            }
        }

        // The system's network trust decision belongs to the device owner.
        pairingToastText="请核对当前网络并在系统弹窗中自行确认";
        return true;
    }

    private static final Pattern DIALOG_MAC_RE =
            Pattern.compile("(?i)\\b([0-9a-f]{2}(?::[0-9a-f]{2}){5})\\b");

    /**
     * 供 AdbAutoRecover 在自触发的短窗口内自动放行「用户此前已授权过的同一 BSSID」系统无线调试弹窗
     * （用于兜底 Android 11/12 系统 Bug 236299256 及部分 OEM 重启清空/未持久化 wifiAP 信任记录的情况）。
     *
     * 多重硬安全门禁：
     *   1. 严格排除任何含 USB / RSA / 密钥指纹 / 计算机字样的弹窗（绝不误点电脑 USB 调试授权）；
     *   2. 必须包含无线调试网络授权特征词；
     *   3. 弹窗展示的 BSSID 必须精确命中本地已信任白名单 trustedBssids，陌生 Wi-Fi 一律不自动放行；
     *   4. 勾选「始终允许」仅在明确拿到 CheckBox 且未勾选时点击，绝不把默认已勾选项反点取消；
     *   5. 确认按钮严格精确匹配「允许 / Allow」且排除 CheckBox/Switch。
     *
     * @return 成功点击放行时返回命中的小写 BSSID，否则返回 null。
     */
    static String confirmTrustedWifiConsent(
            AccessibilityService svc, AccessibilityNodeInfo root, java.util.Set<String> trustedBssids) {
        if (svc == null || root == null || trustedBssids == null || trustedBssids.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder(512);
        collectWindowText(root, sb, 0, 4096);
        String raw = sb.toString();
        if (raw.isEmpty()) return null;
        String low = raw.toLowerCase(java.util.Locale.ROOT);

        // 1) 硬拒 USB 调试 / RSA 密钥授权框
        if (low.contains("usb") || low.contains("rsa")
                || low.contains("密钥指纹") || low.contains("fingerprint")
                || low.contains("这台计算机") || low.contains("this computer")) {
            return null;
        }

        // 2) 必须具备无线调试网络确认特征
        boolean looksWifiConsent = low.contains("bssid")
                || low.contains("wlan 地址")
                || low.contains("wi-fi address")
                || low.contains("始终允许通过此网络")
                || low.contains("始终允许通过此 wlan")
                || low.contains("always allow on this network")
                || low.contains("无线调试")
                || low.contains("wireless debugging");
        if (!looksWifiConsent) return null;

        // 3) 精确核对弹窗里显示的 BSSID 是否在用户已授权白名单内
        String matched = null;
        Matcher m = DIALOG_MAC_RE.matcher(low);
        while (m.find()) {
            String mac = m.group(1);
            if (trustedBssids.contains(mac)) {
                matched = mac;
                break;
            }
        }
        if (matched == null) return null;

        // 4) 必须找到精确的「允许 / Allow」按钮
        AccessibilityNodeInfo allow = findButton(root, "Allow", "允许");
        if (allow == null) return null;

        // 5) 仅在明确拿到 CheckBox 且当前未勾选时勾选「始终允许」，绝不误反点默认已勾选项
        AccessibilityNodeInfo always = findAny(root,
                "Always allow on this network",
                "始终允许通过此网络进行调试",
                "始终允许通过此 WLAN 网络进行调试",
                "始终允许在此网络上",
                "始终允许连接此网络",
                "一律允许通过此网络进行调试",
                "一律允许在此网络上");
        if (always != null) {
            AccessibilityNodeInfo cb = findCheckable(always);
            if (cb != null && !cb.isChecked()) {
                if (click(svc, cb)) {
                    try { Thread.sleep(150); } catch (InterruptedException ignored) { }
                }
            }
        }

        return click(svc, allow) ? matched : null;
    }

    private static void collectWindowText(AccessibilityNodeInfo node, StringBuilder out,
                                          int depth, int maxLen) {
        if (node == null || depth > 24 || out.length() >= maxLen) return;
        CharSequence t = node.getText();
        if (t != null && t.length() > 0) out.append(t).append('\n');
        CharSequence d = node.getContentDescription();
        if (d != null && d.length() > 0) out.append(d).append('\n');
        int cnt = node.getChildCount();
        for (int i = 0; i < cnt && out.length() < maxLen; i++) {
            collectWindowText(node.getChild(i), out, depth + 1, maxLen);
        }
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
        // 部分 OEM（MIUI / HyperOS / MyOS）把 CheckBox 和文案并排放在同一行容器里，
        // 仅向上找祖先会漏掉同级 CheckBox，导致误点行容器把默认已勾的选项反取消。
        AccessibilityNodeInfo parent = node == null ? null : node.getParent();
        for (int depth = 0; depth < 2 && parent != null; depth++) {
            AccessibilityNodeInfo sib = findCheckableChild(parent, 2);
            if (sib != null) return sib;
            parent = parent.getParent();
        }
        return null;
    }

    private static AccessibilityNodeInfo findCheckableChild(AccessibilityNodeInfo node, int depth) {
        if (node == null || depth < 0) return null;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo c = node.getChild(i);
            if (c == null) continue;
            if (c.isCheckable()) return c;
            if (depth > 0) {
                AccessibilityNodeInfo sub = findCheckableChild(c, depth - 1);
                if (sub != null) return sub;
            }
        }
        return null;
    }

    private static AccessibilityNodeInfo findButton(AccessibilityNodeInfo node, String... labels) {
        if (node == null) return null;
        CharSequence cls = node.getClassName();
        String clsStr = cls == null ? "" : cls.toString();
        // 严格排除 CheckBox / Switch / RadioButton：它们继承自 Button 且文案常含「允许 / allow」，
        // 若用子串匹配会误把「始终允许」复选框当成「允许」按钮再点一次导致反取消！
        boolean isToggle = node.isCheckable()
                || clsStr.contains("CheckBox")
                || clsStr.contains("Switch")
                || clsStr.contains("RadioButton");
        if (!isToggle
                && isOnScreen(node)
                && node.isEnabled()
                && (node.isClickable() || clsStr.contains("Button"))
                && matchesExactLabels(node, labels)) {
            return node;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo result = findButton(node.getChild(i), labels);
            if (result != null) return result;
        }
        return null;
    }

    private static boolean matchesExactLabels(AccessibilityNodeInfo node, String... labels) {
        if (node == null || labels == null) return false;
        CharSequence text = node.getText();
        CharSequence desc = node.getContentDescription();
        String ts = text == null ? null : text.toString().trim();
        String ds = desc == null ? null : desc.toString().trim();
        for (String label : labels) {
            if (label == null) continue;
            if (ts != null && ts.equalsIgnoreCase(label)) return true;
            if (ds != null && ds.equalsIgnoreCase(label)) return true;
        }
        return false;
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

    private static boolean hasClickableAncestor(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo n = node;
        for (int i = 0; i < 6 && n != null; i++) {
            if (isOnScreen(n) && n.isEnabled() && n.isClickable()) return true;
            n = n.getParent();
        }
        return false;
    }

    private static boolean hasListAncestor(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo n = node;
        for (int i = 0; i < 8 && n != null; i++) {
            CharSequence cls = n.getClassName();
            if (cls != null) {
                String s = cls.toString();
                if (s.contains("RecyclerView") || s.contains("ListView")) return true;
                if (s.contains("Toolbar") || s.contains("ActionBar")) return false;
            }
            n = n.getParent();
        }
        return false;
    }

    /** 只匹配位于可点击设置行（或列表项）内的标签，跳过 Android 17 Material 3 大标题等非点击标题节点。 */
    private static AccessibilityNodeInfo findClickableRow(AccessibilityNodeInfo root, String... labels) {
        if (root == null || labels == null) return null;
        for (String label : labels) {
            AccessibilityNodeInfo hit = findClickableNode(root, label, true);
            if (hit != null) return hit;
        }
        for (String label : labels) {
            AccessibilityNodeInfo hit = findClickableNode(root, label, false);
            if (hit != null) return hit;
        }
        return null;
    }

    private static AccessibilityNodeInfo findClickableNode(AccessibilityNodeInfo node, String text,
                                                           boolean requireClickable) {
        if (node == null) return null;
        if (isOnScreen(node) && node.isEnabled()
                && !isActionBarHeading(node)
                && matchesLabels(node, new String[]{text})
                && (requireClickable ? hasClickableAncestor(node) : hasListAncestor(node))) {
            return node;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo r = findClickableNode(node.getChild(i), text, requireClickable);
            if (r != null) return r;
        }
        return null;
    }

    private static String screenSignature(AccessibilityNodeInfo root) {
        StringBuilder sb = new StringBuilder();
        collectTexts(root, sb, 0, 12);
        return sb.toString();
    }

    private static int collectTexts(AccessibilityNodeInfo node, StringBuilder sb, int depth, int limit) {
        if (node == null || depth > 20 || limit <= 0) return limit;
        if (isOnScreen(node)) {
            CharSequence t = node.getText();
            if (t != null && t.length() > 0) {
                sb.append(t).append('|');
                limit--;
            }
        }
        for (int i = 0; i < node.getChildCount() && limit > 0; i++) {
            limit = collectTexts(node.getChild(i), sb, depth + 1, limit);
        }
        return limit;
    }

    private static boolean scroll(AccessibilityService svc, AccessibilityNodeInfo root,
                                  boolean preferGesture) {
        if (!preferGesture) {
            // 后序收集最内层可滚动列表（优先 RecyclerView / ListView），避开外层嵌套容器
            AccessibilityNodeInfo s = findBestScrollable(root);
            if (s != null && s.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) {
                return true;
            }
        }
        // AOSP Settings 的滚动容器有时不暴露可执行 ACTION_SCROLL_FORWARD，或嵌套外层吞掉动作：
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
                            path, 0, 450);
            android.accessibilityservice.GestureDescription gd =
                    new android.accessibilityservice.GestureDescription.Builder()
                            .addStroke(stroke).build();
            return svc.dispatchGesture(gd, null, null);
        } catch (Throwable t) {
            return false;
        }
    }

    private static AccessibilityNodeInfo findBestScrollable(AccessibilityNodeInfo root) {
        java.util.List<AccessibilityNodeInfo> all = new java.util.ArrayList<AccessibilityNodeInfo>();
        collectScrollablesPostOrder(root, all, 0);
        // 优先最内层 RecyclerView / ListView
        for (AccessibilityNodeInfo n : all) {
            CharSequence cls = n.getClassName();
            if (cls != null) {
                String name = cls.toString();
                if (name.contains("RecyclerView") || name.contains("ListView")) {
                    return n;
                }
            }
        }
        return all.isEmpty() ? null : all.get(0);
    }

    private static void collectScrollablesPostOrder(
            AccessibilityNodeInfo node, java.util.List<AccessibilityNodeInfo> out, int depth) {
        if (node == null || depth > 25) return;
        for (int i = 0; i < node.getChildCount(); i++) {
            collectScrollablesPostOrder(node.getChild(i), out, depth + 1);
        }
        if (node.isScrollable() && isOnScreen(node)) {
            out.add(node);
        }
    }

    private static void dump(AccessibilityNodeInfo node, StringBuilder sb, int depth) {
        if (node == null || depth > 25) return;
        CharSequence t = node.getText();
        if (t != null && t.length() > 0) sb.append(t).append('\n');
        for (int i = 0; i < node.getChildCount(); i++) dump(node.getChild(i), sb, depth + 1);
    }

    private static String diagA11y(AccessibilityService svc) {
        if (svc == null) return "svc=null";
        StringBuilder sb = new StringBuilder();
        try {
            android.accessibilityservice.AccessibilityServiceInfo si = svc.getServiceInfo();
            if (si != null) {
                sb.append("flags=0x").append(Integer.toHexString(si.flags))
                  .append(" ev=0x").append(Integer.toHexString(si.eventTypes))
                  .append(" cap=").append(si.getCapabilities())
                  .append(" pkgs=").append(si.packageNames == null ? "all" : si.packageNames.length);
            } else {
                sb.append("si=null");
            }
        } catch (Throwable t) {
            sb.append("siErr=").append(t);
        }
        try {
            java.util.List<android.view.accessibility.AccessibilityWindowInfo> ws = svc.getWindows();
            sb.append(" wins=").append(ws == null ? "null" : ws.size());
            if (ws != null) {
                for (android.view.accessibility.AccessibilityWindowInfo w : ws) {
                    if (w == null) continue;
                    AccessibilityNodeInfo wr = null;
                    try { wr = w.getRoot(); } catch (Throwable ignored) { }
                    sb.append(" [id=").append(w.getId())
                      .append(" t=").append(w.getType())
                      .append(" a=").append(w.isActive() ? 1 : 0)
                      .append(" f=").append(w.isFocused() ? 1 : 0)
                      .append(" r=").append(wr == null ? "null" : wr.getPackageName())
                      .append("]");
                }
            }
        } catch (Throwable t) {
            sb.append(" wErr=").append(t);
        }
        return sb.toString();
    }

    /** 让 AutoPair 拿到 Service 实例（配对线程里要用 Context） */
    static final class SvcHolder {
        static AccessibilityService svc;
    }
}
