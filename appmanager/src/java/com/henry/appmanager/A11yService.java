package com.henry.appmanager;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ResolveInfo;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.accessibilityservice.AccessibilityServiceInfo;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 无障碍服务：只做一件事 —— 把当前窗口的控件树序列化成 uiautomator dump 同款 XML。
 *
 * 为什么要它：现在读一次桌面是 `uiautomator dump` → 写 /sdcard → cat 回来，
 * 一次 1.5~3 秒；建一次索引要 25~30 次，所以慢到一分多钟。
 * 直接读 AccessibilityNodeInfo 只要几十毫秒。
 *
 * 🔴 序列化格式必须和 dump 完全一致（hierarchy / node / content-desc / class /
 *    bounds / clickable），这样 parsePager、findNode、findFolders、pageSignature
 *    一个都不用改，两条读取路径可以随时切换、互为兜底。
 *
 * 本服务不订阅任何事件内容，只被调用时读一次当前窗口，不做任何存储或上报。
 */
public class A11yService extends AccessibilityService {
    private static final String TAG = "MineAppA11y";
    private static volatile A11yService inst;
    private static final int MODE_UNSET = -1;
    private static final int MODE_IDLE = 0;
    private static final int MODE_ARCHIVE = 1;
    private static final int MODE_AUTOPAIR = 2;
    private static final int MODE_CONSENT = 3;
    private static final int MODE_INDEX = 4;
    private static volatile int appliedMode = MODE_UNSET;
    private static volatile boolean consentWindow = false;
    private static volatile boolean indexingWindow = false;
    private static final String[] AUTOPAIR_PACKAGES = new String[] {
            "com.android.settings",
            "com.google.android.permissioncontroller",
            "com.android.permissioncontroller",
            "com.miui.securitycenter",
            "com.lbe.security.miui"
    };

    /** 服务是否已连接（用户在系统设置里打开之后才是 true）。 */
    static boolean ready() {
        return inst != null;
    }

    static A11yService activeInstance() {
        return inst;
    }

    /** 仅在 AdbAutoRecover 触发系统无线调试授权框后的极短窗口（<=10s）临时开启交互窗口读取。 */
    static void setConsentWindow(boolean on) {
        if (consentWindow == on) return;
        consentWindow = on;
        refreshEventFilter();
    }

    /**
     * 仅在桌面索引构建 / 应用定位期间临时订阅窗口滚动与内容变化事件，
     * 解决空闲态 eventTypes=0 导致同窗口翻页后 AccessibilityInteractionClient 缓存不失效、
     * 重复返回上一页旧树的问题；结束后立即恢复 MODE_IDLE（零后台耗电、零后台审计记录）。
     */
    static void setIndexingWindow(boolean on) {
        if (indexingWindow == on) return;
        indexingWindow = on;
        if (!on) {
            refreshEventFilter();
            return;
        }
        final A11yService s = inst;
        if (s == null) return;
        if (Looper.myLooper() == Looper.getMainLooper()) {
            applyEventFilterOnMain();
            return;
        }
        final CountDownLatch latch = new CountDownLatch(1);
        MAIN.post(new Runnable() {
            @Override public void run() {
                try { applyEventFilterOnMain(); }
                finally { latch.countDown(); }
            }
        });
        try { latch.await(300, TimeUnit.MILLISECONDS); }
        catch (InterruptedException ignored) { }
    }

    /**
     * 枚举当前屏幕上属于系统包（FLAG_SYSTEM / FLAG_UPDATED_SYSTEM_APP）且非本应用的窗口根节点，
     * 供 AdbAutoRecover 在自触发的短窗口内校验已信任 BSSID 的无线调试弹窗，杜绝第三方应用伪造。
     */
    static java.util.List<AccessibilityNodeInfo> getSystemWindowRoots(Context ctx) {
        java.util.ArrayList<AccessibilityNodeInfo> out = new java.util.ArrayList<AccessibilityNodeInfo>(4);
        A11yService s = inst;
        if (s == null || ctx == null) return out;
        String selfPkg = ctx.getPackageName();
        java.util.HashSet<String> seen = new java.util.HashSet<String>();
        try {
            AccessibilityNodeInfo active = s.getRootInActiveWindow();
            addIfSystemRoot(ctx, selfPkg, active, seen, out);
        } catch (Throwable ignored) { }
        try {
            List<android.view.accessibility.AccessibilityWindowInfo> wins = s.getWindows();
            if (wins != null) {
                for (android.view.accessibility.AccessibilityWindowInfo w : wins) {
                    if (w == null) continue;
                    AccessibilityNodeInfo r = null;
                    try { r = w.getRoot(); } catch (Throwable ignored) { }
                    addIfSystemRoot(ctx, selfPkg, r, seen, out);
                }
            }
        } catch (Throwable ignored) { }
        return out;
    }

    private static void addIfSystemRoot(Context ctx, String selfPkg, AccessibilityNodeInfo root,
                                        java.util.Set<String> seen,
                                        java.util.List<AccessibilityNodeInfo> out) {
        if (root == null) return;
        CharSequence p = root.getPackageName();
        String pkg = p == null ? "" : p.toString();
        if (pkg.isEmpty() || pkg.equals(selfPkg)) return;
        if (!isSystemPackage(ctx, pkg)) return;
        String key = pkg + "#" + root.getWindowId();
        if (seen.add(key)) out.add(root);
    }

    private static boolean isSystemPackage(Context ctx, String pkg) {
        if ("android".equals(pkg) || "com.android.systemui".equals(pkg)
                || "com.android.settings".equals(pkg)) return true;
        try {
            android.content.pm.ApplicationInfo ai =
                    ctx.getPackageManager().getApplicationInfo(pkg, 0);
            int mask = android.content.pm.ApplicationInfo.FLAG_SYSTEM
                    | android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP;
            return ai != null && (ai.flags & mask) != 0;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 记录用户确实使用过无障碍相关功能，供启动自愈区分“老用户升级掉绑”与“从未用过无障碍”。 */
    static void markUsed(Context ctx) {
        if (ctx == null) return;
        try {
            Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
            app.getSharedPreferences("app", 0).edit().putBoolean("a11y_used", true).apply();
        } catch (Throwable ignored) { }
    }

    static boolean hasBeenUsed(Context ctx) {
        if (ctx == null) return false;
        try {
            Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
            android.content.SharedPreferences sp = app.getSharedPreferences("app", 0);
            return sp.getBoolean("a11y_used", false) || sp.getLong("locIndexAt", 0L) > 0L;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 「保持无障碍」开关（默认打开）：
     *  - 打开：在需要无障碍且具备 ADB/shell 通道时自动维持自身无障碍绑定；
     *  - 关闭：绝不自动写入系统无障碍设置，每次需要无障碍时提醒用户手动授权。
     */
    static boolean isKeepEnabled(Context ctx) {
        if (ctx == null) return true;
        try {
            Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
            return app.getSharedPreferences("app", 0).getBoolean("a11y_keep", true);
        } catch (Throwable ignored) {
            return true;
        }
    }

    static void setKeepEnabled(Context ctx, boolean on) {
        if (ctx == null) return;
        try {
            Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
            app.getSharedPreferences("app", 0).edit().putBoolean("a11y_keep", on).commit();
        } catch (Throwable ignored) { }
    }

    /**
     * 系统设置里是否已经启用本服务。
     *
     * 注意：它与 ready() 刻意区分 —— enabled 只代表系统配置已勾选，
     * 服务进程可能还没完成绑定。
     */
    static boolean configured(Context ctx) {
        String packageName = ctx.getPackageName();
        String className = MineAppAccessibilityService.class.getName();
        ComponentName expected = new ComponentName(packageName, className);
        try {
            AccessibilityManager am = (AccessibilityManager)
                    ctx.getSystemService(Context.ACCESSIBILITY_SERVICE);
            boolean amEnabled = am != null && am.isEnabled();
            android.util.Log.i(TAG, "configured managerEnabled=" + amEnabled
                    + " expected=" + expected);
            if (amEnabled) {
                List<AccessibilityServiceInfo> list = am.getEnabledAccessibilityServiceList(
                        AccessibilityServiceInfo.FEEDBACK_ALL_MASK);
                android.util.Log.i(TAG, "configured enabledList=" + list.size());
                for (AccessibilityServiceInfo info : list) {
                    ResolveInfo ri = info.getResolveInfo();
                    if (ri != null && ri.serviceInfo != null) {
                        ComponentName actual = new ComponentName(
                                ri.serviceInfo.packageName, ri.serviceInfo.name);
                        android.util.Log.i(TAG, "configured item id=" + info.getId()
                                + " actual=" + actual);
                        if (expected.equals(actual)) return true;
                    }
                }
            }
        } catch (Throwable ignored) { }

        // MIUI 某些版本里 AccessibilityManager 列表拿不到完整 resolveInfo，
        // 但 Secure Settings 保存的组件名是准确的。再做一次字符串级兜底。
        try {
            String enabled = Settings.Secure.getString(ctx.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (!TextUtils.isEmpty(enabled)) {
                TextUtils.SimpleStringSplitter splitter = new TextUtils.SimpleStringSplitter(':');
                splitter.setString(enabled);
                while (splitter.hasNext()) {
                    ComponentName item = ComponentName.unflattenFromString(splitter.next());
                    if (expected.equals(item)) return true;
                }
            }
        } catch (Throwable ignored) { }
        return false;
    }

    @Override public void onServiceConnected() {
        super.onServiceConnected();
        inst = this;
        appliedMode = MODE_UNSET;
        markUsed(this);
        // 自动配对（AutoPair）需要一个 Service 实例做手势点击与回切
        AutoPair.SvcHolder.svc = this;
        refreshEventFilter();
        BootReceiver.onBound(getApplicationContext());
    }

    /**
     * 按当前实际需求动态调整无障碍事件订阅，避免空闲时被系统持续投递
     * TYPE_WINDOW_CONTENT_CHANGED 导致 ROM 隐私审计记录数万次「后台读取屏幕」：
     *  - IDLE（默认 99.9% 时间）：eventTypes=0、flags=0，零事件投递，但仍保留 dumpXml/手势能力；
     *  - ARCHIVE（有建标临时唤醒应用时）：仅订阅 TYPE_WINDOW_STATE_CHANGED（切应用才触发）；
     *  - AUTOPAIR（无线调试自动配对期间，最多 120s）：限定仅监听系统设置/授权包。
     */
    private static int desiredMode(A11yService cur) {
        if (AutoPair.running()) return MODE_AUTOPAIR;
        if (consentWindow) return MODE_CONSENT;
        if (indexingWindow) return MODE_INDEX;
        if (ArchiveShortcut.needsA11yEvents(cur)) return MODE_ARCHIVE;
        return MODE_IDLE;
    }

    private static void applyEventFilterOnMain() {
        A11yService cur = inst;
        if (cur == null) return;
        int want = desiredMode(cur);
        if (want == appliedMode) return;
        try {
            AccessibilityServiceInfo info = cur.getServiceInfo();
            if (info == null) info = new AccessibilityServiceInfo();
            info.feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC;
            if (want == MODE_AUTOPAIR) {
                info.eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                        | AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED;
                info.flags = AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
                        | AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
                info.packageNames = AUTOPAIR_PACKAGES;
                info.notificationTimeout = 200;
            } else if (want == MODE_CONSENT) {
                // 仍保持零事件订阅（eventTypes=0），仅临时允许 getWindows() 读取系统授权弹窗
                info.eventTypes = 0;
                info.flags = AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
                info.packageNames = null;
                info.notificationTimeout = 500;
            } else if (want == MODE_INDEX) {
                info.eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                        | AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
                        | AccessibilityEvent.TYPE_VIEW_SCROLLED;
                info.flags = AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS;
                info.packageNames = null;
                info.notificationTimeout = 80;
            } else if (want == MODE_ARCHIVE) {
                info.eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED;
                info.flags = 0;
                info.packageNames = null;
                info.notificationTimeout = 300;
            } else {
                info.eventTypes = 0;
                info.flags = 0;
                info.packageNames = null;
                info.notificationTimeout = 1000;
            }
            cur.setServiceInfo(info);
            appliedMode = want;
            android.util.Log.i(TAG, "动态调整无障碍事件订阅 mode=" + want
                    + " eventTypes=" + info.eventTypes);
        } catch (Throwable t) {
            android.util.Log.w(TAG, "调整无障碍事件订阅失败: " + t);
        }
    }

    static void refreshEventFilter() {
        final A11yService s = inst;
        if (s == null) return;
        if (desiredMode(s) == appliedMode) return;
        MAIN.post(new Runnable() {
            @Override public void run() {
                applyEventFilterOnMain();
            }
        });
    }

    /**
     * 不订阅事件内容：只在被调用时读一次当前窗口。
     * 唯一的例外是自动配对 —— 它需要窗口变化来推进状态机；
     * 未运行时直接跳过，避免每条事件都白跑一遍树遍历。
     */
    @Override public void onAccessibilityEvent(AccessibilityEvent e) {
        if (AutoPair.running()) {
            AutoPair.onEvent(this, getRootInActiveWindow(),
                    e == null ? null : e.getPackageName());
        }
        if (ArchiveShortcut.needsA11yEvents(this) && e != null
                && e.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            CharSequence p = e.getPackageName();
            if (p != null && p.length() > 0) {
                ArchiveShortcut.onA11yWindowEvent(this, p.toString());
            }
        }
    }

    @Override public void onInterrupt() { }

    @Override public boolean onUnbind(android.content.Intent intent) {
        inst = null;
        appliedMode = MODE_UNSET;
        AutoPair.SvcHolder.svc = null;
        return super.onUnbind(intent);
    }

    @Override public void onDestroy() {
        inst = null;
        appliedMode = MODE_UNSET;
        AutoPair.SvcHolder.svc = null;
        super.onDestroy();
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /** 回桌面。不需要 adb 授权，也不会被「USB 调试（安全设置）」拦住。 */
    static boolean home() {
        A11yService s = inst;
        if (s == null) return false;
        try { return s.performGlobalAction(GLOBAL_ACTION_HOME); } catch (Throwable e) { return false; }
    }

    /** 返回键。 */
    static boolean back() {
        A11yService s = inst;
        if (s == null) return false;
        try { return s.performGlobalAction(GLOBAL_ACTION_BACK); } catch (Throwable e) { return false; }
    }

    /**
     * 发一次手势：点击（起止同点）、长按（起止同点 + 长时长）、滑动（起止不同点）。
     *
     * 🔴 dispatchGesture 是异步的，而且回调走主线程 —— 这里投到主线程发，
     *    再用 latch 等到 onCompleted，否则调用方紧接着就去 dump，会读到手势之前的界面。
     */
    static boolean gesture(final int x1, final int y1, final int x2, final int y2,
                           final int durationMs) {
        final A11yService s = inst;
        if (s == null) return false;
        final CountDownLatch latch = new CountDownLatch(1);
        final boolean[] ok = new boolean[1];
        MAIN.post(new Runnable() {
            @Override public void run() {
                try {
                    Path path = new Path();
                    path.moveTo(Math.max(0, x1), Math.max(0, y1));
                    if (x1 != x2 || y1 != y2) path.lineTo(Math.max(0, x2), Math.max(0, y2));
                    GestureDescription.Builder b = new GestureDescription.Builder();
                    b.addStroke(new GestureDescription.StrokeDescription(path, 0,
                            Math.max(1, durationMs)));
                    ok[0] = s.dispatchGesture(b.build(),
                            new AccessibilityService.GestureResultCallback() {
                                @Override public void onCompleted(GestureDescription g) {
                                    latch.countDown();
                                }
                                @Override public void onCancelled(GestureDescription g) {
                                    latch.countDown();
                                }
                            }, null);
                } catch (Throwable ignored) {
                } finally {
                    if (!ok[0]) latch.countDown();      // 没发出去就别让调用方干等
                }
            }
        });
        try { latch.await(Math.max(1, durationMs) + 1500L, TimeUnit.MILLISECONDS); }
        catch (InterruptedException ignored) { }
        return ok[0];
    }

    /** 当前窗口的控件树 → XML；读不到返回 null（调用方退回 uiautomator dump）。 */
    static String dumpXml() {
        A11yService s = inst;
        if (s == null) return null;
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            try { s.clearCache(); } catch (Throwable ignored) { }
        }
        AccessibilityNodeInfo root;
        try {
            root = s.getRootInActiveWindow();
        } catch (Throwable e) {
            return null;
        }
        if (root == null) return null;
        try {
            if (!root.refresh()) {
                AccessibilityNodeInfo fresh = s.getRootInActiveWindow();
                if (fresh != null) root = fresh;
            }
        } catch (Throwable ignored) { }
        StringBuilder sb = new StringBuilder(32 * 1024);
        sb.append("<?xml version='1.0' encoding='UTF-8' standalone='yes' ?><hierarchy rotation=\"0\">");
        try {
            walk(root, sb);
        } catch (Throwable e) {
            return null;                 // 树读到一半断了就整体放弃，别返回半截
        }
        sb.append("</hierarchy>");
        return sb.toString();
    }

    /**
     * Click a folder node itself instead of tapping its geometric center.
     * MIUI/HyperOS large folders expose app icons as clickable children, so a
     * center tap can launch an app instead of opening the folder.
     */
    static boolean clickFolderNode(String rawDesc, String cls, int[] bounds) {
        A11yService s = inst;
        if (s == null || rawDesc == null || rawDesc.isEmpty() || bounds == null
                || bounds.length < 4) return false;
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            try { s.clearCache(); } catch (Throwable ignored) { }
        }
        AccessibilityNodeInfo root;
        try { root = s.getRootInActiveWindow(); }
        catch (Throwable e) { return false; }
        if (root == null) return false;
        return clickFolderNode(root, rawDesc, cls, bounds, 0);
    }

    private static boolean clickFolderNode(AccessibilityNodeInfo n, String rawDesc,
                                           String cls, int[] bounds, int depth) {
        if (n == null || depth > 24) return false;
        try {
            Rect r = new Rect();
            n.getBoundsInScreen(r);
            CharSequence cd = n.getContentDescription();
            CharSequence cn = n.getClassName();
            String desc = cd == null ? "" : cd.toString();
            String name = cn == null ? "" : cn.toString();
            boolean sameBounds = Math.abs(r.left - bounds[0]) <= 2
                    && Math.abs(r.top - bounds[1]) <= 2
                    && Math.abs(r.right - bounds[2]) <= 2
                    && Math.abs(r.bottom - bounds[3]) <= 2;
            boolean sameDesc = rawDesc.equals(desc) || rawDesc.equals(esc(desc));
            if (n.isVisibleToUser() && n.isClickable() && sameBounds
                    && sameDesc
                    && (cls == null || cls.isEmpty() || cls.equals(name))
                    && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return true;
            }
        } catch (Throwable ignored) { }
        try {
            int count = n.getChildCount();
            for (int i = 0; i < count; i++) {
                AccessibilityNodeInfo child = n.getChild(i);
                if (child != null && clickFolderNode(child, rawDesc, cls, bounds, depth + 1)) {
                    return true;
                }
            }
        } catch (Throwable ignored) { }
        return false;
    }

    private static void walk(AccessibilityNodeInfo n, StringBuilder sb) {
        Rect r = new Rect();
        n.getBoundsInScreen(r);
        sb.append("<node index=\"").append(n.getChildCount())
          .append("\" text=\"").append(esc(n.getText()))
          .append("\" class=\"").append(esc(n.getClassName()))
          .append("\" package=\"").append(esc(n.getPackageName()))
          .append("\" content-desc=\"").append(esc(n.getContentDescription()))
          .append("\" clickable=\"").append(n.isClickable() ? "true" : "false")
          .append("\" selected=\"").append(n.isSelected() ? "true" : "false")
          .append("\" visible-to-user=\"").append(n.isVisibleToUser() ? "true" : "false")
          .append("\" enabled=\"").append(n.isEnabled() ? "true" : "false")
          .append("\" bounds=\"[").append(r.left).append(',').append(r.top)
          .append("][").append(r.right).append(',').append(r.bottom).append("]\">");
        int cnt = n.getChildCount();
        for (int i = 0; i < cnt; i++) {
            AccessibilityNodeInfo c = n.getChild(i);
            if (c == null) continue;
            walk(c, sb);
        }
        sb.append("</node>");
    }

    /** XML 属性转义：& 必须最先替换，否则会把后面生成的实体再转一次。 */
    private static String esc(CharSequence cs) {
        if (cs == null || cs.length() == 0) return "";
        String s = cs.toString();
        StringBuilder b = null;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            String rep = null;
            if (c == '&') rep = "&amp;";
            else if (c == '<') rep = "&lt;";
            else if (c == '>') rep = "&gt;";
            else if (c == '"') rep = "&quot;";
            else if (c == '\n') rep = " ";
            if (rep == null) {
                if (b != null) b.append(c);
            } else {
                if (b == null) b = new StringBuilder(s.length() + 16).append(s, 0, i);
                b.append(rep);
            }
        }
        return b == null ? s : b.toString();
    }
}
