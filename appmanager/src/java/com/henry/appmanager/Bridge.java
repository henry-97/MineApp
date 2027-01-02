package com.henry.appmanager;

import android.os.Handler;
import android.os.Looper;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Set;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * JS ↔ Java 桥。前端调用 Bridge.list(id, "") 等，结果通过
 * window.__bridgeResult(id, json) 回传。
 *
 * 所有 adb 操作都放到单线程池：AdbClient 的 socket 不是线程安全的，
 * 串行执行也顺带保证了操作的先后顺序。
 */
public class Bridge {

    /** 索引/定位排查轨迹：除落盘 loc.log 外，再在内存保留最近 300 条，供日志导出直接带走。 */
    private static final int DIAG_RING_MAX = 300;
    private static final java.util.ArrayDeque<String> DIAG_RING =
            new java.util.ArrayDeque<String>();

    private final AdbService service;
    private final WebView web;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    /**
     * 长任务专用线程池（目前只有 AOT 编译）。
     *
     * 原来所有请求共用 worker 单线程，AOT 一跑就是几分钟，期间「进性能调优页」
     * 「刷新列表」全部排在后面，表现就是界面被卡住。长任务拆出去之后，
     * 普通请求立刻就能执行（传输层另有一条连接，见 AdbService.shLong）。
     */
    private final ExecutorService heavy = Executors.newSingleThreadExecutor();
    /**
     * 定位专用线程池。
     *
     * 定位和「列表刷新」「索引构建」是彼此独立的功能，共用一个队列就会出现
     * 「正在刷新/正在建索引时点定位没反应」。AdbService 内部对命令有 synchronized，
     * 多线程调用只是排队执行，不会破坏协议，所以可以安全地分开。
     */
    private final ExecutorService locExec = Executors.newSingleThreadExecutor();

    public Bridge(AdbService service, WebView web) {
        this.service = service;
        this.web = web;
        // risk_ok already exists on normal upgrades. Only a clean install starts a new baseline.
        android.content.SharedPreferences sp=web.getContext().getSharedPreferences("app",0);
        if(!sp.contains("initialScan450"))
            sp.edit().putBoolean("initialScan450",!sp.getBoolean("risk_ok",false)).apply();
        // 登记给 KeepAliveService 做内存推送用（Activity 重建时会被新实例覆盖）
        LIVE_WEB = new java.lang.ref.WeakReference<WebView>(web);
        initChannelOnce();      // 仅首次安装时自动判定，之后尊重用户选择
        syncChannel();
        // 仅当用户曾使用过无障碍功能（建过桌面索引 / 启用过无障碍）或当前有建标临时唤醒应用时，
        // 才在启动时静默自愈无障碍绑定；从未用过无障碍的用户绝不擅自拉起无障碍服务。
        // Let Android rebind first. Do not race initial list reads or explicit pairing.
        main.postDelayed(new Runnable(){public void run(){
            if (worker.isShutdown() || A11yService.ready() || AutoPair.busy()) return;
            worker.execute(new Runnable(){public void run(){
                android.content.Context ctx=web.getContext();
                if(!Thread.currentThread().isInterrupted() && !AutoPair.busy() && !A11yService.ready()
                        && A11yService.isKeepEnabled(ctx)
                        && (A11yService.hasBeenUsed(ctx) || ArchiveShortcut.hasActiveEntries()))
                    fixA11y(2500);
            }});
        }},2500);
        // 通知栏那个「停止」按钮按下来时，走广播把两个停止标志立起来。
        // 光靠「前台不是桌面就停」不够：用户只是想滑动桌面看看、或者把图标拖一下，
        // 前台一直是桌面，检测不到，所以必须给一个能按的开关。
        try {
            android.content.IntentFilter f =
                    new android.content.IntentFilter(ACTION_STOP);
            android.content.BroadcastReceiver r = new android.content.BroadcastReceiver() {
                @Override public void onReceive(android.content.Context c, android.content.Intent i) {
                    locStop = true;
                    idxStop = true;
                }
            };
            // 用 ApplicationContext 注册：Activity 被回收重建后，这个接收器依然有效，
            // 「停止」按钮才不会因为 Activity 重建而失灵。
            android.content.Context ac = web.getContext().getApplicationContext();
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                ac.registerReceiver(r, f, android.content.Context.RECEIVER_NOT_EXPORTED);
            } else {
                ac.registerReceiver(r, f);
            }
        } catch (Throwable ignored) { }
    }

    private static final String ACTION_STOP = "com.henry.appmanager.STOP_LOCATE";
    /**
     * 定位的停止标志（通知栏「停止」按钮 / 用户切走都会置起）。
     *
     * 🔴 必须是 **static**：定位/建索引跑在后台线程上，线程属于**旧的** Bridge 实例。
     *    索引一跑 1 分钟，这期间 Activity 常被系统回收重建，新建的 Bridge 注册的
     *    广播接收器只会去改**新实例**的标志，旧线程永远看不到 → 点了「停止」也没用。
     *    实测被投诉「无论点哪里都无法打断查找」。
     */
    private static volatile boolean locStop;
    private static volatile boolean idxStop;
    /** 本轮定位的起始时间，用来兜底超时（防止无限扫）。 */
    private volatile long locDeadline;
    /** 「碰屏幕就停」：后台线程轮询真触摸屏，命中置 true。 */
    private volatile boolean touchHit;
    private volatile boolean touchWatching;
    private volatile long watchToken;
    /** 当前跑的是建索引（提示文案用「已暂停」，定位用「已停止」）。 */
    private volatile boolean idxRunning;
    private final LauncherRead.Direction pageDirection=new LauncherRead.Direction();
    private java.util.Set<String> indexLabels;

    private void dispatch(final int id, final Task task) {
        worker.execute(new Runnable() {
            @Override
            public void run() {
                String json;
                try {
                    json = task.run();
                } catch (Throwable e) {
                    // 捕获 Throwable：若这里漏出异常，worker 线程会静默死掉，
                    // 前端 promise 永远等不到回调，界面就卡在「加载中」
                    android.util.Log.w("Bridge", "任务失败: " + e, e);
                    json = "{\"adb_ok\":false,\"adb_state\":\"error\",\"apps\":[],\"total\":0}";
                }
                final String payload = JSONObject.quote(json);
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        web.evaluateJavascript(
                                "window.__bridgeResult(" + id + "," + payload + ")", null);
                    }
                });
            }
        });
    }

    // The web layer can open a screen, never submit shell input or read output.
    @JavascriptInterface
    public void terminal(final boolean english,final boolean dark){
        web.post(new Runnable(){public void run(){
            android.content.Context c=web.getContext();
            if(!FOREGROUND||!web.hasWindowFocus()||!c.getSharedPreferences("app",0).getBoolean("risk_ok",false))return;
            c.startActivity(new android.content.Intent(c,TerminalActivity.class)
                .putExtra("en",english).putExtra("dark",dark)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP));
        }});
    }

    private interface Task { String run() throws Exception; }

    /**
     * 纯网络任务（目前只有「检查更新」）专用线程池。
     *
     * 🔴 检查更新只发 HTTP 请求、完全不碰 ADB，如果跟列表刷新一起排 worker 单线程，
     *    前台正好在刷列表（采 PSS 要好几秒甚至几十秒）时，点「检查」会一直没反应 ——
     *    用户看到的就是「检查更新卡住了」。给它一条独立通道即可。
     */
    private final ExecutorService netExec = Executors.newSingleThreadExecutor();

    private void dispatchNet(final int id, final Task task) {
        netExec.execute(new Runnable() {
            @Override
            public void run() {
                String json;
                try {
                    json = task.run();
                } catch (Throwable e) {
                    android.util.Log.w("Bridge", "网络任务失败: " + e, e);
                    json = "{\"ok\":false,\"msg\":\"" + e + "\"}";
                }
                final String payload = JSONObject.quote(json);
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        web.evaluateJavascript(
                                "window.__bridgeResult(" + id + "," + payload + ")", null);
                    }
                });
            }
        });
    }

    /** 与 dispatch 相同，只是跑在 heavy 线程池上，不阻塞普通请求 */
    private void dispatchLoc(final int id, final Task task) {
        locExec.execute(new Runnable() {
            @Override
            public void run() {
                String json;
                try {
                    json = task.run();
                } catch (Throwable e) {
                    android.util.Log.w("Bridge", "定位任务失败: " + e, e);
                    json = "{\"ok\":false,\"msg\":\"" + e.getMessage() + "\"}";
                }
                final String payload = JSONObject.quote(json);
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        web.evaluateJavascript(
                                "window.__bridgeResult(" + id + "," + payload + ")", null);
                    }
                });
            }
        });
    }

    private void dispatchHeavy(final int id, final Task task) {
        heavy.execute(new Runnable() {
            @Override
            public void run() {
                String json;
                try {
                    json = task.run();
                } catch (Throwable e) {
                    android.util.Log.w("Bridge", "长任务失败: " + e, e);
                    json = "{\"ok\":false,\"msg\":\"" + e.getMessage() + "\"}";
                }
                final String payload = JSONObject.quote(json);
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        web.evaluateJavascript(
                                "window.__bridgeResult(" + id + "," + payload + ")", null);
                    }
                });
            }
        });
    }

    private final ExecutorService meterResult=Executors.newSingleThreadExecutor();
    @JavascriptInterface
    public void listicon(final int id,final String pkg){
        diagExec.execute(new Runnable(){public void run(){
            String data="";
            try{
                if(FOREGROUND)data=ArchiveShortcut.listIcon(web.getContext().getApplicationContext(),pkg);
            }catch(Throwable ignored){}
            if(!diagExec.isShutdown())replyNow(id,JSONObject.quote(data));
        }});
    }
    // Same serial worker as list(): a late read cannot overwrite a newer list.
    void refreshRows(final String[] names){
        worker.execute(new Runnable(){public void run(){
            final String rows=service.changedArchiveRows(names);
            main.post(new Runnable(){public void run(){
                if(!worker.isShutdown())web.evaluateJavascript(
                    "window.__packagesChanged && window.__packagesChanged("+rows+")",null);
            }});
        }});
    }
    @JavascriptInterface
    public void list(int id,String arg){
        dispatch(id, new Task(){public String run(){return service.listJson(false);}});
    }
    @JavascriptInterface
    public void listnames(final int id,final String token){
        service.listNames(token,new AdbService.NameReply(){
            public void accept(final String json,boolean more){
                if(!more){replyNow(id,json);return;}
                main.post(new Runnable(){public void run(){
                    if(!worker.isShutdown())web.evaluateJavascript("window.__nameProgress&&window.__nameProgress("
                        +id+","+JSONObject.quote(json)+")",null);
                }});
            }
        });
    }
    @JavascriptInterface
    public void liststats(final int id,final String token){
        meterResult.execute(new Runnable(){public void run(){replyNow(id,service.stats(token));}});
    }
    private final java.util.concurrent.atomic.AtomicBoolean setupBusy =
            new java.util.concurrent.atomic.AtomicBoolean();

    private void finishSetup(int id,String result) {
        setupBusy.set(false);
        replyNow(id,"{\"result\":"+JSONObject.quote(result)+"}");
    }

    private void grantRecoveryPermission(final int id, final MainActivity host, boolean en) {
        if(AdbAutoRecover.hasWriteSecureSettings(host)){finishSetup(id,"granted");return;}
        if(!service.isLive()&&!ShizukuShell.active()&&!RootShell.active()){
            finishSetup(id,"offline");return;
        }
        final String edition=BuildCfg.IS_MULTI?(en?"Multi-Channel":"多通道版"):(en?"Classic":"经典版");
        new android.app.AlertDialog.Builder(host)
            .setTitle(en?"Allow secure settings access?":"允许写入安全设置？")
            .setMessage(en?"Mine App ("+edition+") needs WRITE_SECURE_SETTINGS to restore ADB after reboot. This system permission allows changes to secure settings. Use the connected debugging channel to request it for this edition?":
                "Mine App "+edition+"需要 WRITE_SECURE_SETTINGS 来恢复重启后的 ADB。此权限允许修改系统安全设置。是否通过当前调试通道，仅为本版本申请此权限？")
            .setNegativeButton(android.R.string.cancel,new android.content.DialogInterface.OnClickListener(){
                public void onClick(android.content.DialogInterface dialog,int which){finishSetup(id,"cancel");}
            })
            .setOnCancelListener(new android.content.DialogInterface.OnCancelListener(){
                public void onCancel(android.content.DialogInterface dialog){finishSetup(id,"cancel");}
            })
            .setPositiveButton(en?"Request":"申请权限",new android.content.DialogInterface.OnClickListener(){
                public void onClick(android.content.DialogInterface dialog,int which){
                    new Thread(new Runnable(){
                        public void run(){
                            String outcome="denied";
                            try{
                                if(!FOREGROUND||host.isFinishing()||host.isDestroyed()){finishSetup(id,"cancel");return;}
                                if(!service.isLive()&&!ShizukuShell.active()&&!RootShell.active()){
                                    finishSetup(id,"offline");return;
                                }
                                outcome=AdbAutoRecover.requestPermission(host,service,true);
                            }catch(Exception ignored){}
                            finishSetup(id,outcome);
                        }
                    },"recovery-permission").start();
                }
            }).show();
    }

    // Only explicit, foreground actions with fixed destinations; no arbitrary intents or grant targets.
    @JavascriptInterface
    public void bootsetup(final int id,final String arg){
        final String[] parts=(arg==null?"":arg).split("\\|",-1);
        if(!FOREGROUND||!setupBusy.compareAndSet(false,true)){
            replyNow(id,"{\"result\":\"busy\"}");return;
        }
        main.post(new Runnable(){
            public void run(){
                MainActivity host=hostActivity();
                if(!FOREGROUND||host==null||host.isFinishing()||host.isDestroyed()){
                    finishSetup(id,"cancel");return;
                }
                try{
                    String k=parts[0];
                    boolean en=parts.length>1 && "en".equals(parts[1]);
                    if("grant".equals(k)){
                        grantRecoveryPermission(id,host,en);
                        return;
                    }
                    String dev=android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS;
                    String info=android.provider.Settings.ACTION_DEVICE_INFO_SETTINGS;
                    String wifi=android.provider.Settings.ACTION_WIFI_SETTINGS;
                    String system=android.provider.Settings.ACTION_SETTINGS;
                    String wireless="android.settings.WIRELESS_DEBUGGING_SETTINGS";
                    String[] actions;
                    if("dev".equals(k))actions=new String[]{dev,info,system};
                    else if("about".equals(k))actions=new String[]{info,system};
                    else if("wireless".equals(k))actions=new String[]{wireless,dev,system};
                    else if("wifi".equals(k))actions=new String[]{wifi,system};
                    else {finishSetup(id,"unavailable");return;}
                    for(String action:actions){
                        try{
                            android.content.Intent it=new android.content.Intent(action);
                            if(wireless.equals(action))it.setPackage("com.android.settings");
                            host.startActivity(it);
                            host.bootSettingsOpened=true;
                            finishSetup(id,dev.equals(action)?"developer":system.equals(action)?"settings":"opened");
                            return;
                        }catch(android.content.ActivityNotFoundException|SecurityException ignored){}
                    }
                }catch(Exception ignored){}
                finishSetup(id,"unavailable");
            }
        });
    }

    @JavascriptInterface
    public void bootcheck(final int id,final String action){
        dispatchDiag(id,new Task(){
            public String run() throws Exception{
                android.content.Context ctx=web.getContext().getApplicationContext();
                if("on".equals(action)||"off".equals(action)){
                    AdbAutoRecover.configure(ctx,service,"on".equals(action));
                }
                return AdbAutoRecover.health(ctx,service,"check".equals(action)).toString();
            }
        });
    }
    @JavascriptInterface
    public void bootcopy(final int id,String arg){
        main.post(new Runnable(){public void run(){
            try{
                if(!FOREGROUND)throw new IllegalStateException();
                android.content.Context c=web.getContext();
                JSONObject o=AdbAutoRecover.health(c,service,false);
                JSONObject safe=new JSONObject();
                for(String key:new String[]{"edition","version","sdk","dev","enabled","paired","hasPerm","connected","wifiConnected","wireless","ready","phase","status","grantResult","grantExit","usbDebug"}){
                    Object val=o.opt(key);
                    if(val instanceof Boolean||val instanceof Number||
                            val instanceof String&&val.toString().matches("[a-zA-Z0-9_.-]{0,40}"))safe.put(key,val);
                }
                android.content.ClipboardManager clip=(android.content.ClipboardManager)c.getSystemService("clipboard");
                clip.setPrimaryClip(android.content.ClipData.newPlainText("MineApp",safe.toString()));
                replyNow(id,"{\"ok\":true}");
            }catch(Exception e){replyNow(id,"{\"ok\":false}");}
        }});
    }

    /**
     * 无障碍自愈：有 shell 通道时直接改系统设置，把本应用的无障碍服务绑上。
     *
     * 🔴 为什么可以这么做：无障碍的启用状态就是 Secure 设置里的两行
     *    （`enabled_accessibility_services` 与 `accessibility_enabled`），
     *    而 ADB / Root / Shizuku 三条通道执行命令的身份都是 shell uid，
     *    本来就持有 WRITE_SECURE_SETTINGS。既然能写，就不该再让用户手动点一趟。
     *
     * 🔴 必须在工作线程调用（内部会等系统把服务绑上）。没有可用通道时它会很快失败，
     *    调用方再回退到「让用户手动开启」的旧提示。
     *
     * @param waitMs 写完之后等 service 连接的最长时间
     */
    private boolean fixA11y(long waitMs) {
        return fixA11y(waitMs, false);
    }

    /**
     * @param waitMs 写完之后等 service 连接的最长时间
     * @param force  true 表示用户显式点击了「用 ADB 授权无障碍」，跳过 keepA11y 与防抖限制单次执行
     */
    private boolean fixA11y(long waitMs, boolean force) {
        if (A11yService.ready()) return true;
        // 用户关闭了「保持无障碍」时，后台绝不自动开启无障碍，除非用户显式点击单次 ADB 授权
        android.content.Context checkCtx = web == null ? null : web.getContext();
        if (!force && !A11yService.isKeepEnabled(checkCtx)) return false;
        long now = System.currentTimeMillis();
        if (!force && now - lastA11yFixAt < 3000) return A11yService.ready();   // 防抖，别每条命令都试
        lastA11yFixAt = now;
        try {
            android.content.Context ctx = web.getContext();
            String pkg = ctx.getPackageName();
            String oldComp = pkg + "/" + A11yService.class.getName();
            String comp = pkg + "/"
                    + MineAppAccessibilityService.class.getName();
            // Android 13+ 侧载受限设置放行（Android 15+ 严控机型可能拒绝，静默容错不影响后续写入）
            try {
                service.shellQuick("cmd appops set " + pkg
                        + " ACCESS_RESTRICTED_SETTINGS allow", 3000);
            } catch (Throwable ignored) { }
            String cur = service.shellQuick(
                    "settings get secure enabled_accessibility_services", 5000).trim();
            if ("null".equals(cur)) cur = "";
            boolean wasEnabled = cur.contains(comp) || cur.contains(oldComp);
            if (wasEnabled && !cur.contains(comp)) {
                java.util.ArrayList<String> kept = new java.util.ArrayList<String>();
                for (String item : cur.split(":")) {
                    String v = item.trim();
                    if (!v.isEmpty() && !v.equals(oldComp)) kept.add(v);
                }
                kept.add(comp);
                cur = android.text.TextUtils.join(":", kept);
                service.shellQuick("settings put secure enabled_accessibility_services '"
                        + cur + "'", 5000);
            } else if (!cur.contains(comp)) {
                // 追加而不是覆盖：用户可能还开着别的无障碍服务（输入法、手势等）
                String merged = cur.isEmpty() ? comp : cur + ":" + comp;
                service.shellQuick("settings put secure enabled_accessibility_services '"
                        + merged + "'", 5000);
                // 🔴 必须回读确认：没有可用通道时 shellQuick 会静默返回空串，
                //    照着「执行完就打日志」会得出「已写入」的假结论（实际系统里没变）。
                String after = service.shellQuick(
                        "settings get secure enabled_accessibility_services", 5000).trim();
                if (after.contains(comp)) {
                    android.util.Log.i("Bridge", "无障碍已写入启用列表: " + comp);
                } else {
                    android.util.Log.w("Bridge", "无障碍写入未生效（可能没有可用通道）");
                }
            }
            service.shellQuick("settings put secure accessibility_enabled 1", 5000);
            long end = System.currentTimeMillis() + Math.max(300, waitMs);
            while (System.currentTimeMillis() < end) {
                if (A11yService.ready()) {
                    android.util.Log.i("Bridge", "无障碍已自动修复");
                    return true;
                }
                try { Thread.sleep(80); } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        } catch (Throwable t) {
            android.util.Log.w("Bridge", "无障碍自愈失败: " + t);
        }
        return A11yService.ready();
    }

    private volatile long lastA11yFixAt;

    /**
     * 启动「无线调试」自动配对：代点系统设置 → 读配对码 → SPAKE2 配对 → 切到 TLS 连接。
     *
     * 无障碍不再是「前提」而是「可自愈项」：有 ADB/Root/Shizuku 任一条通道时
     * 直接写系统设置把服务绑上；只有三条通道全不可用（比如刚重装、还没连过）
     * 才需要用户去系统设置里手动开一次。
     */
    @JavascriptInterface
    public void wirelessPair(final int id, String arg) {
        // The accessibility readiness wait and shell checks must not block WebView.
        dispatchDiag(id, new Task() {
            public String run() { return beginWirelessPair(); }
        });
    }

    private String beginWirelessPair() {
        if (!FOREGROUND || AutoPair.busy()) return "{\"ok\":false,\"error\":\"pair_busy\"}";
        android.content.Context ctx = web.getContext();
        if (android.os.Build.VERSION.SDK_INT < 30) {
            return "{\"ok\":false,\"error\":\"wireless_unsupported\"}";
        }
        if (!AdbService.isWifiConnected(ctx)) {
            return "{\"ok\":false,\"error\":\"wifi_off\"}";
        }

        boolean ready = fixA11y(2500);
        boolean enabled = A11yService.configured(ctx);
        android.util.Log.i("Bridge", "wirelessPair a11y ready=" + ready
                + " enabled=" + enabled);
        if (!ready && !enabled) {
            return "{\"ok\":false,\"error\":\"a11y_off\"}";
        }
        try {
            if (!FOREGROUND || AutoPair.busy() || Thread.currentThread().isInterrupted())
                return "{\"ok\":false,\"error\":\"pair_busy\"}";
            AutoPair.start(ctx);
            return "{\"ok\":true}";
        } catch (Throwable t) {
            return "{\"ok\":false,\"error\":\"" + t.getMessage() + "\"}";
        }
    }

    /**
     * 检查 GitHub 上的最新 Release。
     *
     * 只在两种情况下发请求：用户主动点「检查更新」，或开了自动检查且距上次超过 24 小时。
     * 只做一次 GET，不上传任何东西，也没有任何埋点。
     */
    /**
     * 保存用户填的电池设计容量（mAh）。传 0 表示清空、回到自动探测。
     * 存在 SharedPreferences 里，重启后仍然有效。
     */
    /**
     * 打开「关于手机 / 我的设备」页 —— 电池设计容量在那里。
     *
     * 为什么不是电池设置页：实测 Redmi Note 12 Turbo / HyperOS，
     * 「我的设备」页直接写着「5000mAh(typ) 电池容量」，而「省电与电池 → 电池保护」
     * 只有「电池健康度：正常」这种状态词，没有容量也没有百分比。
     * 用户要填设计容量，就该看得到这个数字的页面。
     *
     * DEVICE_INFO_SETTINGS 是标准 action，各家 ROM 都解析，落点会因厂商略有差异。
     */
    /**
     * 保活初始化：把自己加进电源管理白名单，并按保存的设置隐藏最近任务卡片。
     * 前端启动时调一次。
     */
    @JavascriptInterface
    public void keepalive(int id, String arg) {
        dispatch(id, new Task() {
            @Override
            public String run() {
                service.ensureSelfWhitelisted();
                boolean hide = false;
                try {
                    // 默认隐藏：卡片不在最近任务里，就没有被误划的可能
                    hide = web.getContext().getSharedPreferences("app", 0)
                            .getBoolean("hide_recents", true);
                } catch (Throwable ignored) { }
                boolean applied = applyHideFromRecents(hide);
                // 刚更新完？把「自动打开设置页」的标记取出来并清掉，前端据此跳转
                boolean openSettings = false;
                try {
                    android.content.SharedPreferences sp =
                            web.getContext().getSharedPreferences("app", 0);
                    openSettings = sp.getBoolean("open_settings_after_update", false);
                    if (openSettings) {
                        sp.edit().putBoolean("open_settings_after_update", false).apply();
                    }
                } catch (Throwable ignored) { }
                return "{\"ok\":true,\"hide_recents\":" + hide
                        + ",\"applied\":" + applied
                        + ",\"open_settings\":" + openSettings + "}";
            }
        });
    }

    /**
     * 开关「隐藏后台卡片」。
     *
     * 用 ActivityManager.AppTask.setExcludeFromRecents —— 这是唯一能让自己的任务
     * 不出现在最近任务里的公开 API。MIUI 那种「上锁」没有公开接口，做不到，
     * 只能在界面上提示用户手动上锁。
     *
     * 返回 applied=false 表示系统没接受（个别 ROM 会拒绝），前端据此提示用户改用手动方式。
     */
    @JavascriptInterface
    public void hiderecents(int id, String arg) {
        final boolean hide = "1".equals(arg);
        dispatch(id, new Task() {
            @Override
            public String run() {
                boolean applied = applyHideFromRecents(hide);
                try {
                    web.getContext().getSharedPreferences("app", 0).edit()
                            .putBoolean("hide_recents", hide).apply();
                } catch (Throwable ignored) { }
                return "{\"ok\":" + applied + ",\"hide_recents\":" + hide + "}";
            }
        });
    }

    /**
     * AOT 编译保持开关。
     *
     * 名单从每次打开开关那一刻重新算起：
     *  - 打开：清空旧状态并立刻快照当前已 AOT 的第三方应用及其版本号；
     *  - 关闭：清空名单与待补队列（关闭期间更新过的应用，重开也不会补）；
     *  - 后台仅在夜间 02:00–05:00、充电且满电、息屏时，为因更新失效的应用依次补编。
     */
    @JavascriptInterface
    public void aotkeep(int id, String arg) {
        final boolean on = "1".equals(arg);
        dispatch(id, new Task() {
            @Override
            public String run() {
                try {
                    boolean ok = AotKeeper.setEnabled(web.getContext(), service, on);
                    return "{\"ok\":" + ok + ",\"on\":" + on + "}";
                } catch (Throwable t) {
                    return "{\"ok\":false}";
                }
            }
        });
    }

    /** 读 AOT 保持状态：开关、已记录数、待补数、失败数。 */
    @JavascriptInterface
    public void aotstate(int id, String arg) {
        dispatch(id, new Task() {
            @Override
            public String run() {
                return AotKeeper.stateJson(web.getContext());
            }
        });
    }

    /** 真正去改任务属性。实现放在 MainActivity，那边 onCreate 也要用。 */
    private boolean applyHideFromRecents(boolean hide) {
        return MainActivity.applyHideFromRecents(web.getContext(), hide);
    }

    /** 自更新的进度：idle / download / install / done / fail */
    private static volatile String instPhase = "idle";
    private static volatile int instPct = 0;
    private static volatile long instBytes = 0, instTotal = 0;

    /**
     * 前端每 300ms 拉一次，用来画进度条。
     *
     * 🔴 这里**不能走 dispatch**：worker 是单线程池，installupdate 会独占它跑完整个
     * 下载 + 安装，排在后面的进度查询永远轮不到 —— 界面就一直是 0%，直到进程被重启。
     * 所以只读几个 volatile 字段，直接在 main 线程回调，不占队列。
     */
    @JavascriptInterface
    public void installprogress(int id, String arg) {
        try {
            JSONObject o = new JSONObject();
            o.put("phase", instPhase);
            o.put("pct", instPct);
            o.put("bytes", instBytes);
            o.put("total", instTotal);
            final String payload = JSONObject.quote(o.toString());
            main.post(new Runnable() {
                @Override
                public void run() {
                    web.evaluateJavascript(
                            "window.__bridgeResult(" + id + "," + payload + ")", null);
                }
            });
        } catch (Throwable ignored) { }
    }

    /**
     * 下载一个更新 APK。首个字节超过 10 秒未到达、HTTP/连接失败或 SHA-256
     * 不匹配都会抛出异常，让调用方切换官网备用地址。
     */
    private static void downloadUpdateApk(String urlStr, String expectSha, java.io.File apk)
            throws Exception {
        if (urlStr == null || urlStr.trim().isEmpty()) {
            throw new RuntimeException("empty_download_url");
        }
        if (apk.exists()) apk.delete();
        java.net.HttpURLConnection c = null;
        java.io.InputStream in = null;
        java.io.FileOutputStream fos = null;
        try {
            c = (java.net.HttpURLConnection) new java.net.URL(urlStr.trim()).openConnection();
            c.setInstanceFollowRedirects(true);
            c.setConnectTimeout(10000);
            c.setReadTimeout(10000);
            c.setUseCaches(false);
            c.setRequestProperty("User-Agent", "MineApp");
            c.setRequestProperty("Accept", "application/vnd.android.package-archive,*/*");
            int code = c.getResponseCode();
            if (code != 200) throw new RuntimeException("HTTP " + code);

            instTotal = c.getContentLength();
            in = c.getInputStream();
            fos = new java.io.FileOutputStream(apk);
            java.security.MessageDigest md = expectSha != null && expectSha.length() == 64
                    ? java.security.MessageDigest.getInstance("SHA-256") : null;
            byte[] buf = new byte[16384];
            int n;
            long total = 0;
            boolean started = false;
            while ((n = in.read(buf)) > 0) {
                if (!started) {
                    started = true;
                    instPhase = "download";
                }
                fos.write(buf, 0, n);
                if (md != null) md.update(buf, 0, n);
                total += n;
                instBytes = total;
                if (instTotal > 0) instPct = (int) (total * 100 / instTotal);
            }
            if (!started) throw new RuntimeException("download_not_started");
            if (md != null) {
                byte[] dig = md.digest();
                StringBuilder sb = new StringBuilder(64);
                for (byte b : dig) {
                    int v = b & 0xff;
                    if (v < 16) sb.append('0');
                    sb.append(Integer.toHexString(v));
                }
                if (!expectSha.equals(sb.toString())) {
                    throw new RuntimeException("sha256_mismatch");
                }
            }
        } catch (Throwable t) {
            if (apk.exists()) apk.delete();
            if (t instanceof Exception) throw (Exception) t;
            if (t instanceof Error) throw (Error) t;
            throw new Exception(t);
        } finally {
            if (fos != null) try { fos.close(); } catch (Throwable ignored) { }
            if (in != null) try { in.close(); } catch (Throwable ignored) { }
            if (c != null) c.disconnect();
        }
    }

    /**
     * 应用内静默安装更新。两条路径，按下载下来的 APK **包名**自动选：
     *
     *   ① 包名相同（日常的小版本更新）
     *      下载 → cp 到 /data/local/tmp → `pm install -r` → setsid 拉起自己。
     *      装完本进程会被系统杀掉，属正常现象（新版本随即启动）。
     *
     *   ② 包名不同（5.3.1 桥接版装成 com.henry.appmanager.next）
     *      走 {@link #crossInstall}：导出偏好 + ADB 密钥 → 搬进新包目录 →
     *      `pm install`（不带 -r）→ 拉起新包 → 迁移成功后由新包卸载旧包。
     *      这条路上本进程**不会**被杀（装的是另一个包），所以不需要 detached 循环。
     *
     * 两条路的公共前提：cp 必须落到 /data/local/tmp。实测 /sdcard 下的文件
     * system_server 打不开（FUSE 挂载，报 "Failed to load asset path ... from fd"），
     * pm install 直接失败；/data/local/tmp 是 shell 可写、system_server 可读的位置。
     */
    @JavascriptInterface
    public void installupdate(int id, String arg) {
        dispatch(id, new Task() {
            @Override
            public String run() {
                java.io.File apk = null;
                String tmp = "/data/local/tmp/mineapp_update.apk";
                instPhase = "download";
                instPct = 0;
                instBytes = 0;
                instTotal = 0;
                try {
                    String rawArg = arg == null ? "" : arg.trim();
                    String[] parts = rawArg.split("\\|", -1);
                    String urlStr = parts.length > 0 ? parts[0].trim() : "";
                    String expectSha = parts.length > 1 ? parts[1].trim().toLowerCase(Locale.US) : "";
                    String fallbackUrl = parts.length > 2 ? parts[2].trim() : "";
                    String fallbackSha = parts.length > 3 ? parts[3].trim().toLowerCase(Locale.US) : "";
                    // 下载新版前顺带清理旧缓存（含历史分享的大包 .apks），腾出安装空间
                    LogShareProvider.clearAppCaches(web.getContext());
                    apk = new java.io.File(web.getContext().getExternalFilesDir(null), "update.apk");
                    boolean fallbackUsed = false;
                    try {
                        downloadUpdateApk(urlStr, expectSha, apk);
                    } catch (Throwable firstFailure) {
                        if (fallbackUrl.isEmpty()) throw firstFailure;
                        instPhase = "download";
                        instPct = 0;
                        instBytes = 0;
                        instTotal = 0;
                        downloadUpdateApk(fallbackUrl, fallbackSha, apk);
                        fallbackUsed = true;
                    }

                    instPct = 100;
                    // 先让进度条填满停留 1 秒再开始装 —— 否则界面还空着就被重启了，观感很差
                    instPhase = "finishing";
                    try { Thread.sleep(1000); } catch (InterruptedException ignored) { }
                    instPhase = "install";
                    String pkg = web.getContext().getPackageName();
                    String log = "/data/local/tmp/mineapp_update.log";

                    // 装完要自动回到设置页：先落一个标记（同一份 app 数据，覆盖安装后还在）
                    web.getContext().getSharedPreferences("app", 0).edit()
                            .putBoolean("open_settings_after_update", true).apply();
                    // 🔴 拉起必须「先脱离、再安装」。
                    // 直接把 am start 串在 pm install 后面是错的：安装过程中本进程被杀，
                    // 同一条 shell 里后面的 sleep/am start 也一起没了（实测：更新成功但停在桌面）。
                    // setsid 把拉起任务脱离当前会话，它就不再受安装影响；
                    // --activity-single-top 让重复调用只触发 onNewIntent，不会叠出多个实例。
                    // 不再固定 sleep 等：每轮先试着拉起，再用 dumpsys 确认是否真的到前台，
                    // 成功就立刻退出。安装完成的那一刻就能拉起，比死等 2 秒快得多；
                    // 装得慢也不会漏（最多重试 15 轮 ≈ 8 秒）。
                    // 🔴 分两段：先等安装把旧进程杀掉，再拉。
                    // 原来只有一段「拉起来就确认前台」—— 而拉起的瞬间安装还没开始，
                    // 应用本来就还在前台，第一轮就判定成功退出；紧接着 pm install 杀进程，
                    // 结果更新完停在桌面（实测 2026-10-28 00:39 那次就是这样）。
                    String relaunch = "(setsid sh -c '"
                            // 第 1 段：等进程消失（= 安装真的开始替换了），最多等 15 秒
                            + "for i in $(seq 1 150); do "
                            + "pidof " + pkg + " >/dev/null 2>&1 || break; "
                            + "sleep 0.1; "
                            + "done; "
                            // 第 2 段：进程没了再拉，拉到前台才退出
                            + "for i in $(seq 1 20); do "
                            + "am start --activity-single-top -n " + pkg + "/" + MAIN_ACT_CLASS + " >> "
                            + log + " 2>&1; "
                            + "sleep 0.3; "
                            + "dumpsys activity activities 2>/dev/null "
                            + "| grep -q \"topResumedActivity.*" + pkg + "\" && exit 0; "
                            + "sleep 0.2; "
                            + "done' >/dev/null 2>&1 &)";

                    // 🔴 日志必须截断重写（> 而不是 >>）：追加会让上一次更新留下的
                    //    "Success" 混进这次的输出里，把失败误判成成功（已出过一次事故）。
                    String res = service.shellQuick("cp '" + apk.getAbsolutePath() + "' " + tmp
                            + " ; echo '--- update '$(date) > " + log
                            + " ; " + relaunch
                            + " ; echo 'relaunch detached' >> " + log
                            + " ; pm install -r " + tmp + " >> " + log + " 2>&1"
                            + " ; echo 'install returned' >> " + log
                            + " ; tail -c 4000 " + log, INSTALL_TIMEOUT);
                    service.shellQuick("rm -f " + tmp, 10000);

                    boolean ok = res != null && res.contains("Success")
                            && !res.contains("Failure");
                    instPhase = ok ? "done" : "fail";
                    JSONObject o = new JSONObject();
                    o.put("ok", ok);
                    o.put("bytes", instBytes);
                    o.put("fallback", fallbackUsed);
                    if (!ok) o.put("msg", res == null ? "" : res.trim());
                    return o.toString();
                } catch (Throwable e) {
                    instPhase = "fail";
                    return err(String.valueOf(e.getMessage()));
                } finally {
                    if (apk != null) apk.delete();
                }
            }
        });
    }

    private String err(String msg) {
        try {
            JSONObject o = new JSONObject();
            o.put("ok", false);
            o.put("msg", msg);
            return o.toString();
        } catch (Exception e) {
            return "{\"ok\":false}";
        }
    }

    /**
     * 在桌面上定位某个应用：回桌面 → dump → 按应用名找坐标 → 长按（图标放大 + 弹菜单）。
     *
     * 为什么这么绕：桌面布局在 com.miui.home 的私有库里，非 root 读不到；
     * launcher 也没有「按包名定位」的公开接口。唯一通用通道是无障碍树 ——
     * uiautomator dump 能拿到每个图标的 content-desc（就是应用名）和精确 bounds。
     *
     * 代价：dump 一次约 2.3 秒（JVM 启动 1.5~2s + 等 UI idle 0.5s），与扫描量无关。
     */
    private static final java.util.regex.Pattern BOUNDS_PAT =
            java.util.regex.Pattern.compile("\\[(-?\\d+),(-?\\d+)\\]\\[(-?\\d+),(-?\\d+)\\]");

    /** 解析 bounds="[x1,y1][x2,y2]"（支持负坐标）；失败返回 null。 */
    static int[] parseBounds(String bounds) {
        if (bounds == null || bounds.isEmpty()) return null;
        java.util.regex.Matcher b = BOUNDS_PAT.matcher(bounds);
        if (!b.find()) return null;
        try {
            return new int[]{
                    Integer.parseInt(b.group(1)),
                    Integer.parseInt(b.group(2)),
                    Integer.parseInt(b.group(3)),
                    Integer.parseInt(b.group(4))
            };
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 提取节点展示名：优先 content-desc，缺失时回落到 text。 */
    private static String nodeLabel(String tag) {
        String d = nodeAttr(tag, "content-desc");
        if (d != null && !d.isEmpty()) return d;
        String t = nodeAttr(tag, "text");
        return (t != null && !t.isEmpty()) ? t : null;
    }

    /** 去掉图标角标后缀：「微信，3 条通知」→「微信」。 */
    static String stripBadge(String name) {
        if (name == null) return "";
        String s = name.trim();
        int cut = -1;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '，' || c == ',' || c == '：' || c == ':') { cut = i; break; }
        }
        return cut > 0 ? s.substring(0, cut).trim() : s;
    }

    /** 从 dump 出来的 XML 里取某个属性值 */
    private static String nodeAttr(String tag, String name) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile(name + "=\"([^\"]*)\"")
                .matcher(tag);
        return m.find() ? m.group(1) : null;
    }

    /**
     * 在当前 dump 里找节点，返回中心坐标 {x, y}；找不到返回 null。
     *
     * @param wantFolder true=只找文件夹（RelativeLayout），false=只找应用图标（TextView）
     */
    private static int[] findNode(String xml, String label, boolean wantFolder) {
        java.util.regex.Matcher m = HOME_NODE.matcher(xml);
        while (m.find()) {
            String tag = m.group();
            String desc = wantFolder ? nodeAttr(tag, "content-desc") : nodeLabel(tag);
            if (desc == null || desc.isEmpty()) continue;
            // 🔴 先精确匹配，再退到前缀匹配。
            // 只做前缀会把「QQ」错认成「QQ邮箱」（实测点定位跳到了 QQ邮箱）。
            // 前缀是为了覆盖「微信, 3 条通知」这种带角标后缀的描述。
            if (!desc.equals(label) && (wantFolder || !label.equals(nodeAttr(tag,"text")))) continue;
            if("false".equals(nodeAttr(tag,"visible-to-user")))continue;
            String cls = nodeAttr(tag, "class");
            boolean isFolder = isFolderNode(tag,nodeAttr(tag,"content-desc"));
            if (wantFolder && !isFolder) continue;
            if (!wantFolder && isFolder && !label.equals(stripBadge(desc))) continue;
            int[] bd = parseBounds(nodeAttr(tag, "bounds"));
            if (bd == null) continue;
            if (!onScreen(bd[0], bd[1], bd[2], bd[3])) continue;   // 相邻页的节点，不在本屏
            return new int[]{(bd[0] + bd[2]) / 2, (bd[1] + bd[3]) / 2};
        }
        return null;
    }

    /** 精确匹配失败时的兜底：图标描述可能带角标后缀（「微信, 3 条通知」） */
    private static int[] findNodeLoose(String xml, String label) {
        java.util.regex.Matcher m = HOME_NODE.matcher(xml);
        while (m.find()) {
            String tag = m.group();
            String desc = nodeLabel(tag);
            if (desc == null || desc.isEmpty()) continue;
            if (!desc.startsWith(label)) continue;
            // 🔴 后缀必须以标点或空格开头。只做前缀会把「QQ」错认成「QQ邮箱」
            String suffix = desc.substring(label.length());
            if (suffix.isEmpty()) continue;
            if ("，,：: ".indexOf(suffix.charAt(0)) < 0) continue;
            String cls = nodeAttr(tag, "class");
            if (cls == null || isFolderNode(tag,nodeAttr(tag,"content-desc"))) continue;
            int[] bd = parseBounds(nodeAttr(tag, "bounds"));
            if (bd == null) continue;
            if (!onScreen(bd[0], bd[1], bd[2], bd[3])) continue;   // 相邻页的节点，不在本屏
            return new int[]{(bd[0] + bd[2]) / 2, (bd[1] + bd[3]) / 2};
        }
        return null;
    }

    /**
     * 这个节点是不是桌面文件夹。
     *
     * 🔴 不能只看 class：MIUI 的文件夹是 `RelativeLayout`，而 Pixel / AOSP 是
     *    `FrameLayout` —— 以前只认 RelativeLayout，导致非 MIUI 桌面上
     *    **文件夹从来没被识别过**，里面的应用永远索引不到（实测 Pixel 两个文件夹被完全跳过）。
     *
     * 现在按「可点击 + 长得像文件夹」判断：
     *   - class 是 RelativeLayout（MIUI）
     *   - 或者无障碍名是 "Folder: ..." / 含「文件夹」「个应用」（各家通用文案）
     */
    private static boolean isFolderNode(String tag, String desc) {
        if (desc == null || desc.isEmpty()) return false;
        if ("false".equals(nodeAttr(tag,"visible-to-user")))return false;
        if (!"true".equals(nodeAttr(tag, "clickable"))) return false;
        // 🔴 MIUI 的应用图标在无障碍树里也可能是 clickable 的 RelativeLayout，
        //    但它们的 text 和 content-desc 是同一个应用名；真文件夹 text 为空。
        //    不加这一条，一页会被识别成十几个「文件夹」，点下去全是启动应用。
        String txt = nodeAttr(tag, "text");
        if (txt != null && !txt.isEmpty() && txt.equals(desc)) return false;
        String cls = nodeAttr(tag, "class");
        if (cls != null && cls.endsWith("RelativeLayout")) return true;
        String low = desc.toLowerCase();
        if (low.startsWith("folder:")) return true;
        if (desc.contains("文件夹") || desc.contains("个应用")) return true;
        return false;
    }

    /**
     * 带名字与 bounds 的文件夹列表：{x, y, 显示名, class, text, bounds, 原始描述}。
     *
     * 定位时要靠它「直接打开目标文件夹」，而不是逐个点开试 ——
     * 每个文件夹一次 dump 约 2.3 秒，桌面有 6 个文件夹就是十几秒，
     * 用户看到的就是「明明建过索引还要从头翻」。
     */
    /**
     * 等文件夹真的打开。
     *
     * 判据：桌面上的文件夹节点**消失**了。
     * 桌面 XML 里每个文件夹都有一个 isFolderNode 节点，打开文件夹后这些节点不再出现，
     * 而文件夹内容里不会有「文件夹」节点 —— 这个特征比「比长度」稳。
     *
     * @param pageFolders 打开前该页的文件夹数量
     * @return 文件夹内容树；超时没打开返回 null
     */
    private String waitFolderView(String beforeXml, Object[] targetFolder, int pageFolders) {
        if (!A11yService.ready()) {
            // 经典路径：一次 dump 就要 2~3 秒，轮询没有意义，保持原来的固定等待
            try { Thread.sleep(450); } catch (InterruptedException ignored) { }
            return dumpHome(false);
        }
        int[] beforePager = beforeXml == null || beforeXml.isEmpty()
                ? new int[]{-1, -1} : parsePager(beforeXml);
        java.util.Set<String> knownLabels = indexLabels;
        if (knownLabels == null || knownLabels.isEmpty()) knownLabels = installedLauncherLabels();
        java.util.List<Object[]> beforeApps = visibleAppNodes(beforeXml, knownLabels);
        int lastFolders = -1, lastNewApps = 0;
        boolean lastSameTile = true, lastPagerMoved = false, lastPagerGone = false;
        for (int i = 0; i < 7; i++) {
            try { Thread.sleep(i == 0 ? 220 : 150); } catch (InterruptedException ignored) { }
            String ax = A11yService.dumpXml();
            if (ax == null || ax.length() < 800 || !ax.contains("<hierarchy")) continue;
            // 如果点开后前台不是桌面，说明点中的是应用图标（启动器把图标
            // 也暴露成 clickable RelativeLayout），这种不能当文件夹索引，先退回桌面。
            String pkg = firstPackage(ax), lp = launcherPkg();
            if (pkg != null && lp != null && !pkg.equals(lp)) {
                dbg("点开的是应用 " + pkg + "，不是文件夹，跳过");
                doBack();
                waitBackToLauncher(beforeXml, targetFolder, pageFolders);
                return null;
            }
            java.util.List<Object[]> afterFolders = findFoldersNamed(ax);
            if (afterFolders.size() < pageFolders) {
                return ax;
            }
            java.util.List<Object[]> afterApps = visibleAppNodes(ax, knownLabels);
            int newApps = countNewVisibleApps(beforeApps, afterApps);
            boolean sameTile = sameFolderTile(afterFolders, targetFolder);
            int[] afterPager = parsePager(ax);
            boolean pagerMoved = beforePager[1] > 0 && afterPager[1] > 0
                    && (beforePager[0] != afterPager[0] || beforePager[1] != afterPager[1]);
            boolean pagerGone = beforePager[1] > 0 && afterPager[1] <= 0;
            lastFolders = afterFolders.size();
            lastNewApps = newApps;
            lastSameTile = sameTile;
            lastPagerMoved = pagerMoved;
            lastPagerGone = pagerGone;
            if (LauncherRead.folderViewOpened(pageFolders, afterFolders.size(), sameTile,
                    newApps, pagerMoved, pagerGone)) {
                dbg("文件夹视图已确认: folders=" + pageFolders + "->" + afterFolders.size()
                        + " newApps=" + newApps + " tile=" + (sameTile ? "same" : "gone")
                        + " pager=" + (pagerMoved ? "moved" : (pagerGone ? "gone" : "same")));
                return ax;
            }
        }
        if (lastFolders >= 0) {
            dbg("文件夹视图未确认: folders=" + pageFolders + "->" + lastFolders
                    + " newApps=" + lastNewApps + " tile=" + (lastSameTile ? "same" : "gone")
                    + " pager=" + (lastPagerMoved ? "moved" : (lastPagerGone ? "gone" : "same")));
        }
        return null;
    }

    /** 当前树里可被 indexPage 识别的可见应用节点：{名称, 中心x, 中心y}。 */
    private static java.util.List<Object[]> visibleAppNodes(String xml, java.util.Set<String> known) {
        java.util.List<Object[]> out = new java.util.ArrayList<Object[]>();
        if (xml == null || xml.isEmpty()) return out;
        java.util.regex.Matcher m = HOME_NODE.matcher(xml);
        while (m.find()) {
            String tag = m.group();
            String desc = nodeAttr(tag, "content-desc");
            if (isFolderNode(tag, desc)) continue;
            int[] bd = visibleBounds(tag);
            if (bd == null || !iconSize(bd)) continue;
            String cls = nodeAttr(tag, "class");
            boolean text = cls != null && cls.endsWith("TextView");
            boolean isKnown = knownIcon(tag, known);
            if (!text && !isKnown) continue;
            String name = iconLabel(tag, known);
            if (name.isEmpty()) continue;
            if (!isKnown && !"true".equals(nodeAttr(tag, "clickable"))
                    && stripBadge(desc).isEmpty()) continue;
            out.add(new Object[]{name, (bd[0] + bd[2]) / 2, (bd[1] + bd[3]) / 2});
        }
        return out;
    }

    private static int countNewVisibleApps(java.util.List<Object[]> before,
                                           java.util.List<Object[]> after) {
        if (before == null || after == null || after.isEmpty()) return 0;
        int added = 0;
        for (Object[] a : after) {
            boolean found = false;
            for (Object[] b : before) {
                if (!String.valueOf(a[0]).equals(String.valueOf(b[0]))) continue;
                int dx = ((Number) a[1]).intValue() - ((Number) b[1]).intValue();
                int dy = ((Number) a[2]).intValue() - ((Number) b[2]).intValue();
                if (Math.abs(dx) <= 24 && Math.abs(dy) <= 24) { found = true; break; }
            }
            if (!found) added++;
        }
        return added;
    }

    private static boolean sameFolderTile(java.util.List<Object[]> afterFolders,
                                          Object[] targetFolder) {
        if (targetFolder == null || targetFolder.length < 7) return true;
        int[] tb = (int[]) targetFolder[5];
        String td = (String) targetFolder[6];
        String tn = (String) targetFolder[2];
        if (tb == null) return true;
        for (Object[] af : afterFolders) {
            int[] ab = (int[]) af[5];
            if (ab == null || ab.length < 4) continue;
            if (Math.abs(ab[0] - tb[0]) > 20 || Math.abs(ab[1] - tb[1]) > 20
                    || Math.abs(ab[2] - tb[2]) > 20 || Math.abs(ab[3] - tb[3]) > 20) continue;
            String ad = (String) af[6];
            if (td == null ? ad == null : td.equals(ad)) return true;
            if (tn != null && !tn.isEmpty() && tn.equals(LauncherRead.folderName(ad))) return true;
        }
        return false;
    }

    /** 取 XML 里第一个带 package 属性的节点值 */
    private static String firstPackage(String xml) {
        if (xml == null) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("<node\\b[^>]*package=\"([^\"]+)\"").matcher(xml);
        return m.find() ? m.group(1) : null;
    }

    /** 等 BACK 把文件夹关掉、桌面重新回到前台，避免下一次点击落空。 */
    private void waitBackToLauncher(String homeXml, Object[] targetFolder, int pageFolders) {
        if (!A11yService.ready()) {
            try { Thread.sleep(300); } catch (InterruptedException ignored) { }
            return;
        }
        int[] homePager = homeXml == null || homeXml.isEmpty()
                ? new int[]{-1, -1} : parsePager(homeXml);
        for (int i = 0; i < 8; i++) {
            try { Thread.sleep(120); } catch (InterruptedException ignored) { }
            String ax = A11yService.dumpXml();
            if (ax == null) continue;
            String pkg = firstPackage(ax), lp = launcherPkg();
            if (pkg != null && lp != null && !pkg.equals(lp)) continue;
            java.util.List<Object[]> afterFolders = findFoldersNamed(ax);
            if (afterFolders.size() < pageFolders) continue;
            int[] afterPager = parsePager(ax);
            if (homePager[1] > 0) {
                if (afterPager[1] > 0 && afterPager[0] == homePager[0]
                        && afterPager[1] == homePager[1]) return;
            } else if (sameFolderTile(afterFolders, targetFolder)) {
                return;
            }
        }
    }

    /** 当前屏幕尺寸，用来过滤掉「相邻页面」的节点（见 findFoldersNamed 的注释） */
    static int SW = 0, SH = 0;

    static void setScreenSizeForTest(int w, int h) {
        SW = w;
        SH = h;
    }

    /**
     * 节点是否真的落在**当前屏幕**上。
     *
     * 🔴 无障碍树是整棵视图树：桌面用 ViewPager 预加载相邻页，那些页面的
     *    图标节点也在树里，只是 x 坐标超出屏宽（实测下一页图标在 x=1096，
     *    屏幕只有 1080 宽）。uiautomator 会裁掉它们，getRootInActiveWindow 不会。
     *
     *    不过滤的后果（实测）：第 1 页的树里带着第 3 页的「博看书苑」，
     *    索引把它记成第 1 页；定位跳第 1 页再在屏幕外的坐标长按，
     *    表现就是「一搜索就回到第一页，然后什么都不发生」。
     */
    static boolean onScreen(int x1, int y1, int x2, int y2) {
        if (SW <= 0 || SH <= 0) return true;      // 尺寸未知时不过滤：宁可多收，别漏
        int cx = (x1 + x2) / 2, cy = (y1 + y2) / 2;
        return cx >= 0 && cx < SW && cy >= 0 && cy < SH;
    }

    private java.util.List<Object[]> findFoldersNamed(String xml) {
        java.util.List<Object[]> out = new java.util.ArrayList<Object[]>();
        java.util.regex.Matcher m = HOME_NODE.matcher(xml);
        while (m.find()) {
            String tag = m.group();
            String desc = nodeAttr(tag, "content-desc");
            if (desc == null || desc.isEmpty()) continue;
            if (!isFolderNode(tag, desc)) continue;
            if(knownIcon(tag,indexLabels))continue;
            int[] bd = parseBounds(nodeAttr(tag, "bounds"));
            if (bd == null) continue;
            if (!onScreen(bd[0], bd[1], bd[2], bd[3])) continue;
            int cx = (bd[0] + bd[2]) / 2, cy = (bd[1] + bd[3]) / 2;
            // [0]cx [1]cy [2]显示名 [3]class [4]text [5]bounds [6]原始 content-desc
            out.add(new Object[]{cx, cy, LauncherRead.folderName(desc),
                    nodeAttr(tag, "class"), nodeAttr(tag, "text"), bd, desc});
        }
        return out;
    }

    /**
     * 大文件夹会把应用图标直接暴露为可点击子节点；此时点几何中心会点中里面的应用。
     * 如果文件夹包围盒内存在占比像应用图标的直接子节点，就视为大文件夹/内嵌文件夹。
     */
    private boolean folderHasInlineApps(String xml, Object[] folder) {
        if (xml == null || folder == null || folder.length < 7) return false;
        int[] fb = (int[]) folder[5];
        if (fb == null) return false;
        String fname = (String) folder[2];
        java.util.regex.Matcher m = HOME_NODE.matcher(xml);
        while (m.find()) {
            String tag = m.group();
            if (!"true".equals(nodeAttr(tag, "clickable"))) continue;
            int[] bd = visibleBounds(tag);
            if (bd == null) continue;
            String desc = nodeAttr(tag, "content-desc");
            if (desc != null && !desc.isEmpty() && isFolderNode(tag, desc)) continue;
            String label = LauncherRead.folderName(nodeLabel(tag));
            if (LauncherRead.inlineChild(fb, bd, label, fname, indexLabels)) return true;
        }
        return false;
    }

    /**
     * 打开当前页上的一个文件夹。无障碍路径优先对文件夹节点本身执行 ACTION_CLICK，
     * 不依赖几何中心；如果 ACTION_CLICK 不生效，普通文件夹仍可回退中心点击，
     * 但大文件夹绝不回退中心点击，避免误启动里面的应用。
     */
    private String openFolder(String beforeXml, Object[] folder, int folderCount, boolean inline) {
        if (folder == null || folder.length < 7) return null;
        int cx = ((Number) folder[0]).intValue();
        int cy = ((Number) folder[1]).intValue();
        String rawDesc = (String) folder[6];
        String cls = (String) folder[3];
        int[] bounds = (int[]) folder[5];
        if (inline) dbg("大文件夹（内嵌图标直接可点）: " + folder[2]);
        if (A11yService.ready()) {
            boolean clicked = A11yService.clickFolderNode(rawDesc, cls, bounds);
            if (clicked) {
                String fx = waitFolderView(beforeXml, folder, folderCount);
                if (fx != null) return fx;
                if (inline) return null;
            } else if (inline) {
                return null;
            }
        } else if (inline) {
            return null;
        }
        doTap(cx, cy);
        return waitFolderView(beforeXml, folder, folderCount);
    }

    /**
     * 这一页的文件夹名能不能用来定位。
     *
     * 判据：有重名，或者名字是占位符（"Folder: null, 2 items" 这种）。
     * 只要有一个不满足，**整页**改用序号标识 —— 一半按名字一半按序号会乱。
     *
     * MIUI 的文件夹名是「常用App」这类真实名字，不受影响，仍走名字匹配。
     */
    private static boolean folderNamesAreUseless(java.util.List<Object[]> folders) {
        if (folders.size() <= 1) return false;      // 只有一个时，名字再烂也只有它能选
        java.util.Set<String> seen = new java.util.HashSet<String>();
        for (Object[] f : folders) {
            String n = (String) f[2];
            if (n == null || n.trim().isEmpty()) return true;
            String low = n.trim().toLowerCase();
            if (low.startsWith("folder:") || low.equals("null")) return true;
            if (!seen.add(n)) return true;          // 重名
        }
        return false;
    }

    /** 长按坐标：必须带 2~4px 位移，零距离会被当成点击直接打开应用 */
    private void longPress(int x, int y) {
        doLongPress(x, y);
    }

    /**
     * 解析桌面底部的页码指示器。
     *
     * dump 里有：
     *   content-desc="第 1 页共 3 页"  class=SeekBar   ← 当前页 / 总页数
     *   content-desc="第1屏"  class=ImageView  bounds=... ← 每个圆点，可直接点
     *
     * 返回：{current, total, x1,y1, x2,y2, ...}（每个点一组坐标）
     */
    private static int[] parsePager(String xml) {
        java.util.regex.Matcher m = HOME_NODE.matcher(xml);
        int cur = -1, total = -1;
        java.util.List<int[]> dots = new java.util.ArrayList<int[]>();
        int selectedDot=-1;
        while (m.find()) {
            String tag = m.group();
            String desc = nodeAttr(tag, "content-desc");
            if (desc == null || desc.isEmpty()) continue;

            if("false".equals(nodeAttr(tag,"visible-to-user")))continue;
            int[] box=parseBounds(nodeAttr(tag,"bounds"));
            if(box!=null&&!onScreen(box[0],box[1],box[2],box[3]))continue;
            // ① MIUI：「第 1 页共 3 页」
            if (desc.contains("页")&&desc.contains("共")) {
                java.util.regex.Matcher n = java.util.regex.Pattern
                        .compile("第\\s*(\\d+)\\s*页\\s*共\\s*(\\d+)\\s*页").matcher(desc);
                if (n.find()) {
                    cur = Integer.parseInt(n.group(1));
                    total = Integer.parseInt(n.group(2));
                }
                continue;
            }

            // ② 其他 ROM 的常见写法：「第 1/3 屏」「1/3」「Page 1 of 3」「1 of 3」
            //    🔴 不绑定 MIUI 文案 —— 很多国产 ROM 有页码，只是格式不同。
            if (cur < 0) {
                int[] pt = parsePagerText(desc);
                if (pt != null) {
                    // 「N/M」这种纯数字格式容易误匹配（时间、日期、版本号），
                    // 要求节点落在屏幕下方 1/4 区域（页码指示器就在那儿）
                    boolean numericOnly = desc.trim().matches("^\\d+\\s*[/／]\\s*\\d+$");
                    if (!numericOnly || inBottomArea(tag)) {
                        cur = pt[0];
                        total = pt[1];
                        continue;
                    }
                }
            }

            // ③ 圆点：MIUI「第 N 屏」或通用「Page N」
            if (desc.matches("第\\s*\\d+\\s*屏") || desc.matches("(?i)page\\s*\\d+")) {
                String bounds = nodeAttr(tag, "bounds");
                if (bounds == null) continue;
                java.util.regex.Matcher b = java.util.regex.Pattern
                        .compile("\\[(\\d+),(\\d+)\\]\\[(\\d+),(\\d+)\\]").matcher(bounds);
                if (!b.find()) continue;
                int x1 = Integer.parseInt(b.group(1)), y1 = Integer.parseInt(b.group(2));
                int x2 = Integer.parseInt(b.group(3)), y2 = Integer.parseInt(b.group(4));
                dots.add(new int[]{(x1 + x2) / 2, (y1 + y2) / 2});
                if("true".equals(nodeAttr(tag,"selected")))selectedDot=dots.size();
            }
        }

        // The first dot is not necessarily selected. Unnumbered launchers use the sweep fallback.
        if(total<0&&dots.size()>1&&selectedDot>0){cur=selectedDot;total=dots.size();}
        if(total<1||total>20||cur<1||cur>total)return new int[]{-1,-1};
        if(dots.size()!=total)dots.clear();
        int[] out = new int[2 + dots.size() * 2];
        out[0] = cur;
        out[1] = total;
        for (int i = 0; i < dots.size(); i++) {
            out[2 + i * 2] = dots.get(i)[0];
            out[3 + i * 2] = dots.get(i)[1];
        }
        return out;
    }

    /** 从一段无障碍文本里解析「当前页 / 总页数」，认不出返回 null。 */
    private static int[] parsePagerText(String desc) {
        String s = desc.trim();
        java.util.regex.Matcher n;
        // 第 1/3 屏、第 1／3 页
        n = java.util.regex.Pattern.compile("第\\s*(\\d+)\\s*[/／]\\s*(\\d+)\\s*[页屏]").matcher(s);
        if (n.find()) return new int[]{Integer.parseInt(n.group(1)), Integer.parseInt(n.group(2))};
        // Page 1 of 3 / Page 1/3
        n = java.util.regex.Pattern.compile("(?i)page\\s*(\\d+)\\s*(?:of|[/／])\\s*(\\d+)").matcher(s);
        if (n.find()) return new int[]{Integer.parseInt(n.group(1)), Integer.parseInt(n.group(2))};
        // 1 of 3
        n = java.util.regex.Pattern.compile("^(\\d+)\\s+of\\s+(\\d+)$").matcher(s);
        if (n.find()) return new int[]{Integer.parseInt(n.group(1)), Integer.parseInt(n.group(2))};
        // 纯 1/3
        n = java.util.regex.Pattern.compile("^(\\d+)\\s*[/／]\\s*(\\d+)$").matcher(s);
        if (n.find()) {
            int a = Integer.parseInt(n.group(1)), b = Integer.parseInt(n.group(2));
            if (a >= 1 && a <= b && b <= 20) return new int[]{a, b};
        }
        return null;
    }

    /** 节点是否落在屏幕下方 1/4（页码指示器通常在这个区域）。 */
    private static boolean inBottomArea(String tag) {
        int[] bd = parseBounds(nodeAttr(tag, "bounds"));
        if (bd == null) return false;
        int centerY = (bd[1] + bd[3]) / 2;
        int threshold = SH > 0 ? (int) (SH * 0.72f) : 1800;
        return centerY > threshold;
    }

    /**
     * 跳到第 page 页（1 基）。
     *
     * 优先点页码圆点（稳、快）；但**有的桌面/主题没有小圆点**，
     * 那就退回滑动：先把页滑到最左，再向右滑 page-1 次。
     */
    /**
     * 用户是否已经要求中断（定位/索引通用）。
     *
     * 🔴 以前 jumpToPage 里的检查写成 `locDeadline > 0 && (...)`，
     *    而 locDeadline 只有**定位**会设；建索引时它是 0 → 检查形同虚设，
     *    用户碰了屏幕（已提示「已暂停」）后它还会继续滑两下
     *    （实测被问到「显示已暂停但滚动了两次屏幕」）。
     */
    private boolean interrupted() {
        return touchHit || locStop || idxStop;
    }

    private boolean jumpToPage(int[] pager, int page) {
        if(interrupted()||page<1||page>20)return false;
        int[] current=parsePager(dumpHome(true));
        if(current[1]<1)return false;
        String xml=numberedPage(current,page);
        if(xml==null)return false;
        pager[0]=page;
        return true;
    }

    private String numberedPage(int[] pager,int page){
        if(interrupted()||!isLauncherFront()||page<1||page>pager[1])return null;
        String xml=dumpHome(false);
        int[] now=parsePager(xml);
        int total=pager[1];
        if(now[1]!=total||now[0]<1)return null;
        if(now[0]==page)return xml;
        int at=2+(page-1)*2;
        if(at+1<now.length&&now.length==total*2+2){
            if(interrupted()||!isLauncherFront())return null;
            doTap(now[at],now[at+1]);
            try{Thread.sleep(420);}catch(InterruptedException e){Thread.currentThread().interrupt();return null;}
            if(interrupted()||!isLauncherFront())return null;
            xml=dumpHome(true);
            now=parsePager(xml);
            if(now[1]!=total||now[0]<1)return null;
            if(now[0]==page)return xml;
        }
        boolean miui="com.miui.home".equals(launcherPkg());
        int stalled=0;
        // Re-read after every gesture. Never use the initial pager for a second jump.
        for(int i=0;i<total+3;i++){
            if(interrupted()||!isLauncherFront())return null;
            int current=now[0];
            boolean left=pageDirection.left(current,page,miui);
            if(stalled>=2)left=!left;
            swipePageRaw(left,stalled==1);
            if(interrupted()||!isLauncherFront())return null;
            String moved=dumpHome(false);
            int[] next=parsePager(moved);
            if(next[0]==current||next[1]!=total||Math.abs(next[0]-current)>1){
                try{Thread.sleep(280);}catch(InterruptedException e){Thread.currentThread().interrupt();return null;}
                if(interrupted()||!isLauncherFront())return null;
                moved=dumpHome(false);
                next=parsePager(moved);
            }
            if(next[1]!=total||next[0]<1){
                dbg("index pager lost, stop before recording a panel");
                return null;
            }
            if(next[0]==current){
                String previous=pageSignature(xml),after=pageSignature(moved);
                if(!previous.isEmpty()&&!after.isEmpty()&&!previous.equals(after)){
                    dbg("index stale pager, content changed");
                    return null;
                }
                if(++stalled>=(miui&&pageDirection.sign==0?3:2))return null;
                continue;
            }
            if(!pageDirection.observe(current,next[0],total,left))return null;
            dbg("index step "+current+"->"+next[0]+" dir="+pageDirection.sign);
            if(next[0]==page)return moved;
            xml=moved;now=next;stalled=0;
        }
        return null;
    }

    /** 探测并缓存本机所有带桌面启动入口的应用显示名（0 shell，供识别嵌入式负一屏用）。 */
    private java.util.Set<String> installedLauncherLabels() {
        java.util.Set<String> out = new java.util.HashSet<String>();
        try {
            if (web == null) return null;
            android.content.pm.PackageManager pm = web.getContext().getPackageManager();
            android.content.Intent intent = new android.content.Intent(android.content.Intent.ACTION_MAIN);
            intent.addCategory(android.content.Intent.CATEGORY_LAUNCHER);
            java.util.List<android.content.pm.ResolveInfo> list = pm.queryIntentActivities(intent, 0);
            if (list != null) {
                for (android.content.pm.ResolveInfo ri : list) {
                    CharSequence cs = ri.loadLabel(pm);
                    if (cs != null) {
                        String s = stripBadge(cs.toString());
                        if (!s.isEmpty()) out.add(s);
                    }
                }
            }
            return out.isEmpty() ? null : out;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static final java.util.regex.Pattern HOME_NODE=java.util.regex.Pattern.compile("<node\\b[^>]*>");
    private static int[] visibleBounds(String tag){
        if("false".equals(nodeAttr(tag,"visible-to-user")))return null;
        int[] box=parseBounds(nodeAttr(tag,"bounds"));
        if(box==null||box[2]<=box[0]||box[3]<=box[1])return null;
        return onScreen(box[0],box[1],box[2],box[3])?box:null;
    }
    private static boolean iconSize(int[] box){
        int width=SW>0?Math.max(400,(int)(SW*.45f)):450;
        int height=SH>0?Math.max(400,(int)(SH*.25f)):450;
        return box[2]-box[0]<=width&&box[3]-box[1]<=height;
    }
    private static String iconLabel(String tag,java.util.Set<String> known){
        String name=stripBadge(nodeLabel(tag));
        if(known!=null&&!known.contains(name)&&knownIcon(tag,known))return stripBadge(nodeAttr(tag,"text"));
        return name;
    }
    // One tree walk for Dock overlap and the number of known apps above it.
    private static java.util.Set<String> desktopLabels(String xml,java.util.Set<String> installed,
                                                     java.util.Set<String> dock){
        java.util.Set<String> icons=new java.util.HashSet<>();
        int dockTop=SH>0?(int)(SH*.80f):1920;
        java.util.regex.Matcher m=HOME_NODE.matcher(xml==null?"":xml);
        while(m.find()){
            String tag=m.group();
            int[] box=visibleBounds(tag);
            if(box==null||!iconSize(box))continue;
            String cls=nodeAttr(tag,"class");
            boolean text=cls!=null&&cls.endsWith("TextView");
            boolean bottom=(box[1]+box[3])/2>=dockTop;
            if(bottom){
                if(!text&&!"true".equals(nodeAttr(tag,"clickable")))continue;
                String name=iconLabel(tag,null);
                if(!name.isEmpty())dock.add(name);
            }else if(text||knownIcon(tag,installed)){
                String name=iconLabel(tag,installed);
                if(!name.isEmpty()&&(installed==null||installed.contains(name)))icons.add(name);
            }
        }
        return icons;
    }
    static java.util.Set<String> extractDockLabels(String xml){
        java.util.Set<String> dock=new java.util.HashSet<>();
        desktopLabels(xml,null,dock);
        return dock;
    }

    /**
     * 判断滑入的新界面是否为同包名内的「嵌入式负一屏 / 搜索面板」（如 OriginOS com.bbk.launcher2
     * 负一屏），而非真正的桌面应用页：
     *   - 若主页有 >=2 个 Dock 图标，但新页面 Dock 重合数为 0，且「应用图标 <3 或 控件树骤缩 >45%」→ 非桌面页；
     *   - 若主页无 Dock，仅在控件树骤缩 >50% 且 0 个已安装应用图标时保守拒掉。
     */
    static boolean isNonDesktopPanel(String homeXml, java.util.Set<String> homeDock,
                                     String curXml, java.util.Set<String> installedLabels) {
        if (curXml == null || curXml.isEmpty()) return true;
        int homeLen = homeXml == null ? 0 : homeXml.length();
        int curLen = curXml.length();
        boolean shrunk = homeLen > 8000 && curLen < (int) (homeLen * 0.55f);
        java.util.Set<String> curDock=new java.util.HashSet<>();
        int visibleApps=desktopLabels(curXml,installedLabels,curDock).size();
        if (homeDock != null && homeDock.size() >= 2) {
            int overlap = 0;
            for (String d : homeDock) {
                if (curDock.contains(d)) overlap++;
            }
            if (overlap == 0 && (visibleApps < 3 || shrunk)) {
                return true;
            }
            return false;
        }
        return homeLen > 8000 && curLen < (int) (homeLen * 0.50f) && visibleApps == 0;
    }

    /** 最近一次 probeSweep 返回后停在第 1 页时的页面指纹，供 buildindex 校验翻页生效。 */
    private volatile String lastSweepFirstSig = "";

    /**
     * 翻一页并验证页面指纹确实变化：
     *   1) 先在安全下图标区（0.70*SH，避开顶部原子组件/搜索栏与底部 Dock）按屏宽比例滑动；
     *   2) 若指纹未变，先补等 260ms 重读一次（防退场/回弹动画尚未落地）；
     *   3) 仍未变则在屏幕中段（0.48*SH）加大滑动距离重试一次，避免单次手势被组件吞掉导致提前终止。
     * 返回 {xml, sig}。
     */
    private String[] swipePageAndWait(boolean toNext, String beforeSig) {
        swipePageRaw(toNext, false);
        if (interrupted()) return new String[]{"", ""};
        String xml = dumpHome(false);
        String sig = pageSignature(xml);
        if (!sig.isEmpty() && (beforeSig == null || beforeSig.isEmpty() || !sig.equals(beforeSig))) {
            return new String[]{xml, sig};
        }
        if (beforeSig != null && !beforeSig.isEmpty()) {
            try { Thread.sleep(260); } catch (InterruptedException ignored) { }
            if (interrupted()) return new String[]{"", ""};
            xml = dumpHome(false);
            sig = pageSignature(xml);
            if (!sig.isEmpty() && !sig.equals(beforeSig)) {
                return new String[]{xml, sig};
            }
            swipePageRaw(toNext, true);
            if (interrupted()) return new String[]{"", ""};
            xml = dumpHome(false);
            sig = pageSignature(xml);
        }
        return new String[]{xml, sig};
    }

    /**
     * 桌面读不到任何页码信息时的兜底：**靠滑动数页数**（L2）。
     *
     * 思路：先把页面滑到最左真实桌面页（识别并退回外部/嵌入式负一屏），再一路左滑计数，
     * 每次滑动通过 `swipePageAndWait` 确认真正切页（单次被组件/动画吞掉会自动换位置重试一次），
     * 指纹重复或离开桌面即到头，最后校验滑回最左第 1 页并记录默认 HOME 页偏移 `locHomePage`。
     */
    private int probeSweep() {
        final int MAX = 20;
        doHome();
        try { Thread.sleep(700); } catch (InterruptedException ignored) { }
        ensureScreenMetrics();
        String homeXml = dumpHome(false);
        String prev = pageSignature(homeXml);
        if (prev.isEmpty()) {
            dbg("滑动探测：桌面 dump 为空，放弃");
            return 0;
        }
        java.util.Set<String> homeDock = extractDockLabels(homeXml);
        java.util.Set<String> installed = installedLauncherLabels();

        // ① 一路右滑找最左真实桌面页（自动拦截并退出外部/嵌入式负一屏）
        int stepsLeft = 0;
        for (int i = 0; i < MAX; i++) {
            if (interrupted()) return 0;
            String[] step = swipePageAndWait(false, prev);
            String curXml = step[0], cur = step[1];
            if (cur.isEmpty()) return 0;
            if (cur.equals(prev)) break;              // 确实到最左边界
            boolean nonDesk = !isLauncherFront()
                    || isNonDesktopPanel(homeXml, homeDock, curXml, installed);
            if (nonDesk) {
                dbg("滑动探测：右侧进入非桌面/负一屏（len=" + curXml.length() + "），退回真实首屏");
                swipePageRaw(true, false);
                // 负一屏退场动画较慢（OriginOS 实测约 500–650ms），多留 250ms 缓冲避免下一划被吞
                try { Thread.sleep(250); } catch (InterruptedException ignored) { }
                String backXml = dumpHome(false);
                if (isNonDesktopPanel(homeXml, homeDock, backXml, installed)) {
                    swipePageRaw(true, true);
                    try { Thread.sleep(250); } catch (InterruptedException ignored) { }
                    backXml = dumpHome(false);
                }
                String backSig = pageSignature(backXml);
                if (!backSig.isEmpty()) prev = backSig;
                break;
            }
            stepsLeft++;
            prev = cur;
        }

        int homePageNum = stepsLeft + 1;
        try {
            if (web != null) {
                web.getContext().getSharedPreferences("app", 0).edit()
                        .putInt("locHomePage", homePageNum).apply();
            }
        } catch (Throwable ignored) { }

        // ② 从最左真实桌面页开始往左数，指纹重复或进入非桌面面板即到头
        String firstSig = prev;
        java.util.Set<String> seen = new java.util.HashSet<String>();
        seen.add(firstSig);
        int total = 1;
        for (int i = 0; i < MAX; i++) {
            if (interrupted()) return 0;
            String[] step = swipePageAndWait(true, prev);
            String curXml = step[0], cur = step[1];
            if (cur.isEmpty()) break;
            if (cur.equals(prev)) break;              // 重试后仍不动 = 真正到最右边界
            boolean nonDesk = !isLauncherFront()
                    || isNonDesktopPanel(homeXml, homeDock, curXml, installed);
            if (nonDesk) {
                dbg("滑动探测：左侧进入非桌面面板（len=" + curXml.length() + "），退回");
                swipePageRaw(false, false);
                try { Thread.sleep(250); } catch (InterruptedException ignored) { }
                break;
            }
            if (!seen.add(cur)) break;                // 循环桌面绕回已见过的页 = 到头
            total++;
            prev = cur;
        }

        // ③ 滑回最左第 1 页并校验指纹命中 firstSig（兼容非循环与循环桌面）
        if (total > 1) {
            for (int i = 0; i < total && !prev.equals(firstSig); i++) {
                if (interrupted()) return 0;
                String[] step = swipePageAndWait(false, prev);
                if (!step[1].isEmpty()) prev = step[1];
            }
            if (!prev.equals(firstSig) && !interrupted()) {
                doHome();
                try { Thread.sleep(600); } catch (InterruptedException ignored) { }
                String hSig = pageSignature(dumpHome(false));
                if (!hSig.isEmpty()) prev = hSig;
                for (int k = 0; k < stepsLeft && !prev.equals(firstSig); k++) {
                    if (interrupted()) return 0;
                    String[] step = swipePageAndWait(false, prev);
                    if (!step[1].isEmpty()) prev = step[1];
                }
            }
        }
        lastSweepFirstSig = prev.isEmpty() ? firstSig : prev;
        dbg("滑动探测：共 " + total + " 页（默认页=第 " + homePageNum + " 页, dock=" + homeDock.size() + "）");
        return total;
    }

    /**
     * 一页的「指纹」：仅收集**当前屏幕可见（onScreen）**的图标/桌面节点标签排序拼接。
     *
     * 🔴 必须按 onScreen() + 负坐标 regex 过滤：
     *    OriginOS（com.bbk.launcher2）等桌面将全部 7 页图标保留在同一棵无障碍树中，
     *    仅通过 bounds 的 x 坐标平移区分页码；不过滤屏幕外节点会导致各页指纹完全碰撞，
     *    滑动探测在 2 页处提前终止。
     * 🔴 尺寸阈值按屏宽/屏高比例放宽，兼容 2K 屏大图标并支持 content-desc 缺失时回落 text；
     *    若某页全是桌面大组件（少于 6 个小图标），补充屏内非通屏组件标签避免相邻组件页碰撞。
     */
    static String pageSignature(String xml) {
        if (xml == null || xml.isEmpty()) return "";
        int fullW = SW > 0 ? (int) (SW * 0.96f) : 1040;
        int fullH = SH > 0 ? (int) (SH * 0.85f) : 2040;
        java.util.TreeSet<String> icons = new java.util.TreeSet<String>();
        java.util.TreeSet<String> widgets = new java.util.TreeSet<String>();
        java.util.regex.Matcher m = HOME_NODE.matcher(xml);
        while (m.find()) {
            String tag = m.group();
            boolean clickable = "true".equals(nodeAttr(tag, "clickable"));
            String cls = nodeAttr(tag, "class");
            boolean isTv = cls != null && cls.endsWith("TextView");
            if (!clickable && !isTv) continue;
            String lbl = nodeLabel(tag);
            if (lbl == null || lbl.isEmpty()) continue;
            int[] bd=visibleBounds(tag);
            if(bd==null)continue;
            int w=bd[2]-bd[0],h=bd[3]-bd[1];
            if(iconSize(bd)){
                String clean = stripBadge(lbl);
                if (!clean.isEmpty()) icons.add(clean);
            } else if (w < fullW || h < fullH) {
                String t = lbl.trim();
                // 跳过纯时间字符串（如 09:07），避免跨分钟时钟跳变破坏同页一致性
                if (!t.isEmpty() && !t.matches("^\\d{1,2}:\\d{2}(:\\d{2})?$")) {
                    widgets.add("W:" + (t.length() > 24 ? t.substring(0, 24) : t));
                }
            }
        }
        java.util.TreeSet<String> out = icons;
        if (icons.size() < 6 && !widgets.isEmpty()) {
            out = new java.util.TreeSet<String>(icons);
            out.addAll(widgets);
        }
        StringBuilder sb = new StringBuilder();
        for (String s : out) {
            if (sb.length() > 0) sb.append('|');
            sb.append(s);
        }
        return sb.toString();
    }

    /**
     * 无页码桌面的**全量扫描**（索引没命中时的兜底）。
     *
     * 从最左页开始逐页 dump，页内找不到就逐个点开文件夹找，然后验证左滑去下一页，
     * 直到「页面指纹重复」（到头或绕回）。页号用滑动次数自洽，不依赖任何页码文本。
     *
     * 找到返回节点坐标（并通过 pageOut[0] 带回页号），找不到返回 null。
     */
    private int[] sweepScan(String label, int[] pageOut) {
        final int MAX = 20;
        doHome();
        try { Thread.sleep(600); } catch (InterruptedException ignored) { }
        ensureScreenMetrics();
        java.util.Set<String> seen = new java.util.HashSet<String>();
        String px = dumpHome(false);
        for (int pg = 1; pg <= MAX; pg++) {
            if (userLeft()) return null;
            if (px == null || px.isEmpty()) return null;
            String sig = pageSignature(px);
            if (sig.isEmpty() || !seen.add(sig)) break;      // 到头 / 绕回
            int[] hit = findNode(px, label, false);
            if (hit == null) hit = findNodeLoose(px, label);
            if (hit != null) {
                if (pageOut != null) pageOut[0] = pg;
                dbg("滑动扫描命中: " + label + " → 第 " + pg + " 页");
                return hit;
            }
            // 该页的文件夹：普通文件夹需要打开；大文件夹的图标已直接出现在当前树中。
            java.util.List<Object[]> folders = findFoldersNamed(px);
            for (int i = 0; i < folders.size() && i < 12; i++) {
                if (userLeft()) return null;
                Object[] f = folders.get(i);
                boolean inline = folderHasInlineApps(px, f);
                String fx = openFolder(px, f, folders.size(), inline);
                if (fx == null) continue;
                hit = findNode(fx, label, false);
                if (hit == null) hit = findNodeLoose(fx, label);
                if (hit != null) {
                    if (pageOut != null) pageOut[0] = pg;
                    dbg("滑动扫描命中: " + label + " → 第 " + pg + " 页（文件夹内）");
                    return hit;
                }
                if (userLeft()) return null;
                doBack();
                try { Thread.sleep(280); } catch (InterruptedException ignored) { }
            }
            if (pg < MAX) {
                String[] next = swipePageAndWait(true, sig);
                px = next[0];
            }
        }
        return null;
    }

    /** 确认屏幕宽高就位，供所有比例坐标滑动与屏幕内节点过滤使用。 */
    private void ensureScreenMetrics() {
        if (SW > 0 && SH > 0) return;
        try {
            android.util.DisplayMetrics dm =
                    web.getContext().getResources().getDisplayMetrics();
            if (dm.widthPixels > 0) SW = dm.widthPixels;
            if (dm.heightPixels > 0) SH = dm.heightPixels;
        } catch (Throwable ignored) { }
    }

    /** 翻页（按屏宽/屏高比例，避开顶部原子组件与底部 Dock）：toNext=true 左滑下一页。 */
    private void swipePageRaw(boolean toNext, boolean altRow) {
        ensureScreenMetrics();
        int w = SW > 0 ? SW : 1080;
        int h = SH > 0 ? SH : 2400;
        int xHi = (int) (w * (altRow ? 0.88f : 0.84f));
        int xLo = (int) (w * (altRow ? 0.12f : 0.16f));
        int y = (int) (h * (altRow ? 0.48f : 0.70f));
        int dur = altRow ? 320 : 280;
        int settle = altRow ? 500 : 450;
        doSwipe(toNext ? xHi : xLo, y, toNext ? xLo : xHi, y, dur);
        try { Thread.sleep(settle); } catch (InterruptedException ignored) { }
    }

    /** 翻页：toNext=true 左滑去下一页，false 右滑回上一页。 */
    private void swipePage(boolean toNext) {
        swipePageRaw(toNext, false);
    }

    // ==================== 输入通道：无障碍优先，退回 shell 注入 ====================
    //
    // 无障碍可用时，HOME / 返回 / 点击 / 长按 / 滑动全部走 AccessibilityService：
    //   · 不需要 adb 授权，重启后也不用补
    //   · 不会被小米的「USB 调试（安全设置）」拦住（issue #3 的根因）
    // 拿不到服务（用户没开、或被系统关掉）就原样退回 `input`，行为不变。

    /** 输入退回 shell 注入时只记一次 —— 用来区分「真走了无障碍」还是「悄悄退回了」。 */
    private static boolean inputFallbackLogged;

    private void noteInputFallback(String what) {
        if (inputFallbackLogged) return;
        inputFallbackLogged = true;
        dbg("输入退回 shell 注入（首个）: " + what);
    }

    private void doHome() {
        if (A11yService.home()) return;
        noteInputFallback("home");
        lookupShell("input keyevent 3");
    }

    private void doBack() {
        if (A11yService.back()) return;
        noteInputFallback("back");
        lookupShell("input keyevent 4");
    }

    /** 起止同点 + 短时长 = 点击；长时长 = 长按。 */
    private void doTap(Object ox, Object oy) {
        int x = parseIntSafe(String.valueOf(ox), -1);
        int y = parseIntSafe(String.valueOf(oy), -1);
        if (x < 0 || y < 0) return;
        if (A11yService.gesture(x, y, x, y, 60)) return;
        noteInputFallback("tap");
        lookupShell("input tap " + x + " " + y);
    }

    private void doLongPress(int x, int y) {
        // 长按时长沿用原来的 1500ms：部分 ROM 对 500ms 的长按判定不稳
        if (A11yService.gesture(x, y, x, y, 1500)) return;
        noteInputFallback("longpress");
        lookupShell("input swipe " + x + " " + y + " " + (x + 4) + " " + y + " 1500");
    }

    private void doSwipe(int x1, int y1, int x2, int y2, int ms) {
        if (A11yService.gesture(x1, y1, x2, y2, ms)) return;
        noteInputFallback("swipe");
        lookupShell("input swipe " + x1 + " " + y1 + " " + x2 + " " + y2 + " " + ms);
    }

    private boolean lookupConnected(){
        try{return service!=null && "ok".equals(service.state());}
        catch(RuntimeException e){return false;}
    }
    private String lookupShell(String command){
        String result=service.shellLong(command);
        if(idxRunning&&LauncherRead.disconnected(result))throw new LauncherRead.Failure("channel");
        return result;
    }
    private String readHomeXml(){
        String result=lookupShell("uiautomator dump --compressed /sdcard/mineapp_loc.xml"
                +" && cat /sdcard/mineapp_loc.xml");
        if(!LauncherRead.valid(result)||result.trim().startsWith("ERROR:"))return "";
        return result.substring(result.indexOf("<hierarchy"));
    }
    private String dumpHome(boolean needPager) {
        // 🔴 屏幕尺寸必须先就位：indexPage / findNode 靠它筛掉相邻页的节点。
        //    以前只在建索引时赋值，用户直接点定位（没建过索引）时是 0，
        //    过滤条件失效，第 1 页又会「找到」第 3 页的应用。
        if (SW <= 0 || SH <= 0) {
            try {
                android.util.DisplayMetrics dm =
                        web.getContext().getResources().getDisplayMetrics();
                if (dm.widthPixels > 0) SW = dm.widthPixels;
                if (dm.heightPixels > 0) SH = dm.heightPixels;
            } catch (Throwable ignored) { }
        }
        // 🔴 必须用 --compressed。
        //
        // 桌面只要有一个动态组件（快递卡片、天气动画、音乐播放条），
        // uiautomator 就永远等不到 idle 状态，普通 dump 直接报：
        //     ERROR: could not get idle state
        // 于是页号解析全废（parsePager 返回 -1）→ 圆点坐标存不下来 →
        // 跳页只能盲滑 → 滑过头再修正 → 用户看到的就是「反复右滑」。
        //
        // --compressed 会跳过 idle 等待（实测同一时刻普通 dump 失败、compressed 成功），
        // 代价是 XML 里少了页码小圆点节点（所以 jumpToPageSaved 用不上，只能滑动跳页）。
        // 🔴 无障碍可用时优先走它：读一次是几十毫秒，uiautomator dump 要 1.5~3 秒。
        //    拿不到页号、或树太短，就当没读到，继续走下面的 dump 兜底 ——
        //    两条路径的 XML 格式完全一致，下游解析一行都不用改。
        if (A11yService.ready()) {
            String last = null;
            for (int i = 0; i < 3; i++) {
                String ax = A11yService.dumpXml();
                if (ax != null && ax.length() > 1000 && ax.contains("<hierarchy")) {
                    last = ax;
                    // 用 parsePager 判断，而不是死盯「页共」两个字：
                    // 别的桌面可能是「第 1/3 屏」「Page 1 of 3」「1/3」甚至只有圆点，
                    // 只认「页共」会让它们每次都白重试 3 轮（3×400ms，白等 1 秒多）。
                    int[] pg = parsePager(ax);
                    boolean hasP = pg != null && pg.length > 1 && pg[1] > 0;
                    if (!needPager || hasP) {
                        dbg("dumpHome 无障碍: 长度=" + ax.length() + " 有页码=" + hasP);
                        return ax;
                    }
                }
                try { Thread.sleep(400); } catch (InterruptedException ignored) { }
            }
            if (last != null) {
                // 连读三次都没有「页共」= 这个桌面本身就不暴露页码（Pixel / AOSP）。
                // 直接把最后一份有效树交回去，让上层走滑动探测。
                // 🔴 别退回 uiautomator 再试三遍：它读的是同一个无障碍树，结果一样，
                //    只是每次要多花 2.8 秒 —— 实测定位白白多等 9 秒。
                dbg("dumpHome 无障碍：桌面无页码，交给滑动探测 长度=" + last.length());
                return last;
            }
            dbg("dumpHome 无障碍读不到窗口，退回 uiautomator");
        }

        for (int i = 0; i < 3; i++) {
            // 重试期间用户可能已经切走了 —— 立刻停，别对着「设置」界面白 dump 三次
            if (i > 0 && needPager && userLeft()) return "";
            // 用户碰了屏幕就别再等了：一次 dump 2~4 秒，等它跑完用户早就以为没反应
            if (i > 0 && touchHit) return "";
            String xml = readHomeXml();
            int len = xml == null ? -1 : xml.length();
            boolean hasPage = parsePager(xml)[1]>0;
            dbg("dumpHome 第" + (i + 1) + "次: 长度=" + len + " 有页共=" + hasPage + " needPager=" + needPager);
            // 🔴 光有 <hierarchy> 不算成功：桌面刚 HOME 回来时常常只 dump 到
            //    3KB 左右的半成品（没有页号、没有图标），parsePager 直接返回 -1，
            //    后面就退化成盲滑。真实桌面 dump 都在 15KB 以上。
            // 🔴 长度门槛不可靠：实测 3070 / 6026 字节都可能「有 hierarchy 但没页号」，
            //    那是桌面还没渲染完的半成品。需要页号时必须确认「页共」节点真的在。
            //    不需要页号时（文件夹内 dump）门槛要低：小文件夹只有 2KB 出头，
            //    门槛设 3000 会逼它重试 3 次，整个索引被拖慢一倍。
            boolean ok = !xml.isEmpty() && (!needPager || hasPage);
            if (ok) return xml;
            // 🔴 需要页号却连续拿不到 = 人还在文件夹里（或文件夹编辑态）。
            //    这时前台仍然是桌面，userLeft() 判断不出来，就会白 dump 三次然后
            //    静默失败（实测：上一次定位停在文件夹里，下一次点定位直接没反应）。
            //    按一次 HOME 退回桌面根，再给一次机会。
            if (i == 2 && needPager && isLauncherFront()) {
                dbg("需要页号但拿不到，可能还在文件夹里 → 按 HOME 退回桌面再试");
                doHome();
                try { Thread.sleep(600); } catch (InterruptedException ignored) { }
                String x2 = readHomeXml();
                if (parsePager(x2)[1]>0) {
                    dbg("HOME 后 dump 成功: 长度=" + x2.length());
                    return x2;
                }
            }
            try { Thread.sleep(700); } catch (InterruptedException ignored) { }
        }
        android.util.Log.w("Bridge", "dumpHome 失败: 3 次均无有效 XML needPager=" + needPager);
        return "";
    }

    /**
     * 在桌面上定位某个应用：回桌面 → dump → 按应用名找坐标 → 长按。
     *
     * 桌面布局在 com.miui.home 私有库里（非 root 读不到），launcher 也没有
     * 「按包名定位」的公开接口。唯一通用通道是无障碍树：uiautomator dump
     * 能拿到每个图标的 content-desc（就是应用名）和精确 bounds。
     *
     * 找不到就逐个点开文件夹再找 —— 文件夹不展开时里面的图标进不了无障碍树。
     * 一次 dump 约 2.3 秒，所以只在必要时才翻文件夹。
     */
    @JavascriptInterface
    public void locate(final int id, final String arg) {
        dispatchLoc(id, new Task() {
            @Override
            public String run() {
                JSONObject o = new JSONObject();
                // 注入被系统拒绝时，后面每一步（HOME / 滑动 / 点击）都做不了。
                // 以前这种情况会在 1 秒后报「已停止（你切换了应用）」，把系统限制
                // 说成了用户操作（issue #3）。入口处先拦一道，让前端弹可操作的提示。
                // 无障碍是首选通道；没开时先尝试自愈（有 shell 通道就静默绑上），
                // 自愈不成才走注入 + uiautomator，两条都不通再提示用户手动开。
                boolean keepA11y = A11yService.isKeepEnabled(web == null ? null : web.getContext());
                boolean a11y = A11yService.ready() || (keepA11y && fixA11y(2500));
                boolean adbReady = !a11y && lookupConnected();
                if (!a11y && (!keepA11y || !adbReady)) {
                    dbg("用户已关闭「保持无障碍」且当前未开启：提醒授权（needA11y, adbOk=" + adbReady + "）");
                    return "{\"ok\":false,\"needA11y\":true,\"adbOk\":" + adbReady + "}";
                }
                Boolean canInject = a11y ? Boolean.TRUE : injectAllowed();
                if (!a11y && !LauncherRead.classic(adbReady,canInject)) {
                    dbg("无障碍与注入都不可用：中止（needA11y, adbOk=" + adbReady + "）");
                    return "{\"ok\":false,\"needA11y\":true,\"adbOk\":" + adbReady + "}";
                }
                String raw = arg == null ? "" : arg;
                // 参数 "应用名|提示文案|缓存页号"：页号 -1 或省略表示不确定，需要逐页找
                String[] parts = raw.split("\\|", -1);
                String label = parts.length > 0 ? parts[0].trim() : "";
                // 第 6 段是包名：桌面的 title 是「拖图标那一刻」的语言快照，切过语言就和
                // 应用列表对不上（索引里是 微信、列表里是 WeChat），查不到时用它兜底。
                String pkgArg = parts.length > 5 ? parts[5].trim() : "";
                String hint = parts.length > 1 ? parts[1].trim() : "";
                int wantPage = parts.length > 2 ? parseIntSafe(parts[2], -1) : -1;
                // 结束时的文案模板，{n} 会被替换成应用名（前端按当前语言给）
                String foundTpl = parts.length > 3 && !parts[3].trim().isEmpty()
                        ? parts[3].trim() : "✓ {n}";
                String nfTpl = parts.length > 4 && !parts[4].trim().isEmpty()
                        ? parts[4].trim() : "✗ {n}";
                try {
                    o.put("found", false);
                    locStop = false;
                    idxStop=false;
                    pageDirection.sign=0;
                    // 硬性超时：索引没命中时要全量扫，桌面页多 + 文件夹多能扫两分钟。
                    // 用户会觉得「停不下来」，所以给一个上限，到点就收尾并提示。
                    locDeadline = System.currentTimeMillis() + 40000L;
                    if (label.isEmpty()) return o.toString();
                    A11yService.setIndexingWindow(true);
                    ensureScreenMetrics();
                    // 有缓存页号 = 已知位置，很快就完；没有 = 首次查找，要遍历桌面各页
                    boolean firstScan = wantPage < 1;
                    String baseHint = hint.isEmpty() ? "Looking for app" : hint;
                    startLocateNotice(firstScan ? baseHint + "（首次较慢）" : baseHint);
                    startTickToast(baseHint);

                    // 开始监听真人触摸（碰屏幕就停）。延后 700ms 再开：
                    // 点「定位」那一下手指抬起会在触摸屏上留事件，立刻监听会误判成
                    // 用户要打断，一启动就停。
                    scheduleTouchWatch(700);

                    // 已经在桌面就不用按 HOME：HOME 会把页面拉回默认页（第 1 页），
                    // 紧接着再跳到索引页，视觉上就是「建了索引还从头翻」。
                    if (!isLauncherFront()){
                        doHome();
                        // 🔴 等桌面真正渲染完再 dump：0.4 秒时 dump 常常拿不到
                        //    「第 N 页共 M 页」节点，parsePager 返回 -1，
                        //    跳页就会退化成盲滑（实测跳到第 3 页而不是第 2 页）。
                        try { Thread.sleep(900); } catch (InterruptedException ignored) { }
                    }

                    int[] hit = null;
                    int hitPage = -1;

                    // ⓪ 索引命中：索引**只当页号提示**用，坐标一律 dump 现取。
                    //
                    // 🔴 不能用索引里存的坐标，两个原因：
                    //  1. 那是建索引那一刻的快照，之后拖动图标、装新应用就全偏了；
                    //  2. 文件夹内的图标，当时记的是「文件夹里的坐标」，页号却是外层页号 ——
                    //     跳到外层页再用文件夹内坐标长按，必然落在空白处，
                    //     表现就是「定位偏了，长按变成了长按桌面」。
                    // 🔴 始终先查索引，不能因为「前端有缓存页号」就跳过。
                    //
                    //    前端 locCache 里存的 page 是**上一次定位成功的页号**，桌面一挪就过期。
                    //    以前的条件是 if (wantPage < 1) 才查索引 —— 只要缓存里有值就永远
                    //    不查索引，直接去那个过期的页号找，表现就是「明明有索引还是找不到」。
                    //    索引（建索引那一刻的全量快照）比单条缓存可靠得多。
                    if (true) {
                        int ipg = -1;
                        String idxFolder = "";
                        boolean indexHasData = false;
                        try {
                            android.content.SharedPreferences sp =
                                    web.getContext().getSharedPreferences("app", 0);
                            org.json.JSONObject idxObj = new org.json.JSONObject(
                                    sp.getString("locIndex", "{}"));
                            indexHasData = idxObj.length() > 0;
                            org.json.JSONArray v = idxObj.optJSONArray(label);
                            if (v == null && pkgArg.length() > 0) v = idxObj.optJSONArray(pkgArg);
                            if (v != null && v.length() >= 1) {
                                ipg = v.getInt(0);
                                if (v.length() >= 2) idxFolder = v.optString(1, "");
                            }
                        } catch (Throwable ignored) { }

                        // 🔴 索引有内容、但里面没有这个应用 → 桌面上根本没有它的图标
                        //    （应用只装在系统里、从没拖到桌面，或者被拖进了抽屉）。
                        //    这种情况再怎么翻也找不到，直接说清楚，别让用户等 30 秒。
                        if (ipg < 1 && indexHasData) {
                            dbg("索引里没有: " + label + " → 桌面无图标");
                            service.shellLong("rm -f /sdcard/mineapp_loc.xml");
                            stopLocateNotice("桌面上没有「" + label + "」的图标");
                            endTickToast("桌面上没有「" + label + "」的图标");
                            o.put("noicon", true);
                            return o.toString();
                        }

                        if (ipg >= 1) {
                            dbg("索引命中: " + label + " → 第 " + ipg + " 页, 文件夹=[" + idxFolder + "]");
                            if (userLeft()) {
                        dbg("建索引：用户已切走，放弃");
                        return "{\"ok\":false,\"left\":true}";
                    }
                            boolean jumped = jumpToPageSaved(ipg);
                            if (!jumped) {
                                // 跳页失败要么是没存圆点、要么是刚被用户打断 —— 先确认一次
                                if (userLeft()) return o.toString();
                                // dumpHome(true) 在无障碍路径下即使没有页码也会返回非空 XML，
                                // 必须看 parsePager(px0)[1] <= 0 才判定为无页码桌面，否则会误入
                                // jumpToPage([-1,-1], ipg) 被默认 3 页上限直接拒掉（第 4 页起全失效）。
                                String px0 = dumpHome(true);
                                int[] p0 = px0.isEmpty() ? new int[]{-1, -1} : parsePager(px0);
                                if (p0[1] <= 0) {
                                    dbg("无页码，改用滑动跳页 → 第 " + ipg + " 页");
                                    jumped = jumpToPageBySwipe(ipg);
                                } else {
                                    jumped = jumpToPage(p0, ipg);
                                }
                            }
                            if (jumped) {
                                if (userLeft()) return o.toString();
                                String px = dumpHome(false);
                                int[] real = findNode(px, label, false);
                                if (real == null) real = findNodeLoose(px, label);
                                // 🔴 索引记了文件夹名就直接开它 —— 以前是逐个点开试，
                                //    桌面 6 个文件夹就是十几秒，用户以为「建了索引还从头翻」。
                                if (real == null && idxFolder != null && !idxFolder.isEmpty()) {
                                    // 🔴 同名文件夹可能有多个（用户那页就有两个「旅行交通」）。
                                    //    以前找到第一个同名文件夹就 break，应用在第二个里就必然失败，
                                    //    失败后还会把索引删掉 —— 实测「迪士尼乐园」就是这么丢的。
                                    //    现在：所有同名文件夹都试一遍。
                                    java.util.List<Object[]> fs = findFoldersNamed(px);
                                    // 索引里存成 "#2" 的（占位文件夹名的桌面，如 Pixel）：
                                    // 直接点该页第 3 个文件夹，不用挨个试
                                    int wantIdx = idxFolder.startsWith("#")
                                            ? parseIntSafe(idxFolder.substring(1), -1) : -1;
                                    for (int fi = 0; fi < fs.size(); fi++) {
                                        Object[] f = fs.get(fi);
                                        if (userLeft()) return o.toString();
                                        if (wantIdx >= 0) {
                                            if (fi != wantIdx) continue;
                                        } else if (!idxFolder.equals(f[2]) && !idxFolder.equals(f[6])) {
                                            continue;
                                        }
                                        boolean inline = folderHasInlineApps(px, f);
                String fx = openFolder(px, f, fs.size(), inline);
                                        if (fx == null) continue;
                                        real = findNode(fx, label, false);
                                        if (real == null) real = findNodeLoose(fx, label);
                                        if (real != null) break;
                                        // 用 BACK 关文件夹：保留当前页，下一页同名文件夹的坐标才还有效。
                                        // （HOME 会跳回默认页，后面再点就点到别的图标上了）
                                        // 关之前先看用户有没有自己点了东西，别把他的应用一起关掉
                                        if (userLeft()) return o.toString();
                                        doBack();
                                        waitBackToLauncher(px, f, fs.size());
                                        String bx = dumpHome(false);
                                        if (bx.isEmpty()) return o.toString();   // 用户切走了
                                        if (parsePager(bx)[0] <= 0) {           // 还在文件夹里（编辑态）
                                            doBack();
                                            try { Thread.sleep(250); } catch (InterruptedException ignored) { }
                                        }
                                    }
                                }
                                if (real == null) {
                                    // 兜底（旧索引没有文件夹字段，或同名文件夹都没命中）：
                                    // 这一页的文件夹逐个点开找。每步都能被打断。
                                    java.util.List<Object[]> fs = findFoldersNamed(px);
                                    for (int i = 0; i < fs.size() && i < 12; i++) {
                                        if (userLeft()) return o.toString();
                                        Object[] f = fs.get(i);
                                        boolean inline = folderHasInlineApps(px, f);
                String fx = openFolder(px, f, fs.size(), inline);
                                        if (fx == null) continue;
                                        real = findNode(fx, label, false);
                                        if (real == null) real = findNodeLoose(fx, label);
                                        if (real != null) break;
                                        // 🔴 先看用户有没有自己点了东西：他打开的应用不要被我们按 HOME 顶掉，
                                        //    否则「点哪里都打断不了」（实测投诉）。
                                        if (userLeft()) return o.toString();
                                        doBack();
                                        waitBackToLauncher(px, f, fs.size());
                                    }
                                }
                                if (real != null) {
                                    // 找到的那一瞬间也要确认用户没打断：否则会出现
                                    // 「提示已停止，但屏幕还在跳页、还长按了图标」
                                    if (userLeft()) return o.toString();
                                    clearIndexMiss(label);
                                    o.put("found", true);
                                    o.put("x", real[0]);
                                    o.put("y", real[1]);
                                    o.put("page", ipg);
                                    longPress(real[0], real[1]);
                                    service.shellLong("rm -f /sdcard/mineapp_loc.xml");
                                    stopLocateNotice(foundTpl.replace("{n}", label));
                                    endTickToast(foundTpl.replace("{n}", label));
                                    return o.toString();
                                }
                                // 🔴 不能一次没找到就删索引：同名文件夹、桌面刚好在动画、
                                //    dump 拿到半成品，都会让「明明在桌面上」的应用这次找不到。
                                //    以前直接 dropIndex → 索引条目永久消失，按钮也跟着消失
                                //    （实测「迪士尼乐园」就是这么被误删的）。改成计次，连续 3 次才删。
                                bumpIndexMiss(label);
                            }
                        }
                    }

                    // 🔴 索引命中了却没找到（跳页失败 / 同名文件夹都没有）→ 落到全量扫描。
                    //    这条路以前**没有任何打断检查**：用户碰了屏幕、提示也弹了，
                    //    它照样再扫 20 秒最后还长按图标（实测被投诉「滑动三次都没停」）。
                    if (userLeft()) return o.toString();

                    // 🔴 索引没命中才 dump 拿页号。
                    //    以前是开头无条件 dump 一次（2.3 秒），索引命中时这次 dump 纯属浪费，
                    //    叠加 HOME 回默认页，观感就是「建了索引还从头翻」。
                    String xml = dumpHome(true);
                    int[] pager = xml.isEmpty() ? new int[]{-1, -1} : parsePager(xml);
                    if (pager[1] <= 0) {
                        // 读不到页码 ≠ 用户切走了：可能是无页码桌面（OriginOS / Pixel / AOSP）。
                        // 真切走才收尾，否则改用滑动扫描（每页 dump + 翻文件夹，滑到内容重复为止）。
                        if (userLeft()) return o.toString();
                        dbg("无页码，改用滑动扫描全量查找");
                        int[] pgOut = new int[]{-1};
                        hit = sweepScan(label, pgOut);
                        if (hit != null) hitPage = pgOut[0];
                    } else {
                    int total = pager[1];

                    // ① 有缓存页号：直接点页码跳过去，一次 dump 就够
                    if (wantPage >= 1 && wantPage <= total) {
                        if (userLeft()) return o.toString();
                        if (jumpToPage(pager, wantPage)) {
                            String px1 = dumpHome(false);
                            if (px1.isEmpty()) return o.toString();     // 用户切走了
                            hit = findNode(px1, label, false);
                            if (hit != null) hitPage = wantPage;
                        }
                    }

                    // ② 没有缓存 / 缓存失效：逐页点页码找（不滑动，点圆点更快更稳）
                    if (hit == null) {
                        for (int pg = 1; pg <= total && pg <= 8; pg++) {
                            // 用户随时可以打断：切到别的应用、按了通知栏「停止」、或者超时
                            if (userLeft()) return o.toString();
                            String px=numberedPage(pager,pg);
                            if(px==null)break;
                            if (px.isEmpty()) return o.toString();     // 用户切走了
                            hit = findNode(px, label, false);
                            if (hit != null) { hitPage = pg; break; }
                            hit = findNodeLoose(px, label);        // 带角标后缀的再试一次
                            if (hit != null) { hitPage = pg; break; }
                            // 该页的文件夹：逐个打开找；大文件夹走安全节点点击，绝不点中心。
                            java.util.List<Object[]> folders = findFoldersNamed(px);
                            for (int i = 0; i < folders.size() && i < 12; i++) {
                                if (userLeft()) return o.toString();
                                Object[] f = folders.get(i);
                                boolean inline = folderHasInlineApps(px, f);
                String fx = openFolder(px, f, folders.size(), inline);
                                if (fx == null) continue;
                                hit = findNode(fx, label, false);
                                if (hit == null) hit = findNodeLoose(fx, label);
                                if (hit != null) { hitPage = pg; break; }
                                // 用 BACK 关文件夹：保留当前页，否则后面的页号判断全错
                                if (userLeft()) return o.toString();
                                doBack();
                                waitBackToLauncher(px, f, folders.size());
                                String bx = dumpHome(false);
                                if (bx.isEmpty()) return o.toString();
                                if (parsePager(bx)[0] <= 0) {          // 还在文件夹里（编辑态）
                                    doBack();
                                    try { Thread.sleep(250); } catch (InterruptedException ignored) { }
                                }
                            }
                            if (hit != null) break;
                        }
                    }
                    }   // ← else：有页码的分支到此结束

                    if (hit == null) {
                        service.shellLong("rm -f /sdcard/mineapp_loc.xml");
                        stopLocateNotice(nfTpl.replace("{n}", label));
                        endTickToast(nfTpl.replace("{n}", label));
                        return o.toString();
                    }
                    // 长按之前最后确认一次：用户已经打断就别再动手了
                    if (userLeft()) return o.toString();
                    o.put("found", true);
                    o.put("x", hit[0]);
                    o.put("y", hit[1]);
                    o.put("page", hitPage);
                    longPress(hit[0], hit[1]);
                    service.shellLong("rm -f /sdcard/mineapp_loc.xml");
                    stopLocateNotice(foundTpl.replace("{n}", label));
                    endTickToast(foundTpl.replace("{n}", label));
                } catch (Throwable e) {
                    android.util.Log.w("Bridge", "locate 失败: " + e);
                } finally {
                    A11yService.setIndexingWindow(false);
                    locDeadline = 0;      // 超时判据只对定位有效，别影响后面的建索引
                    stopTouchWatch();     // 撤掉触摸监听
                    dbg("finally: locResultShowing=" + locResultShowing
                            + " tickToast=" + (tickToast != null));
                    if (!locResultShowing) stopTickToast();
                    // 出错时也要撤掉通知，避免一直挂着
                    try {
                        android.app.NotificationManager nm =
                                (android.app.NotificationManager) web.getContext().getSystemService(
                                        android.content.Context.NOTIFICATION_SERVICE);
                        nm.cancel(LOC_ID);
                    } catch (Throwable ignored) { }
                }
                return o.toString();
            }
        });
    }

    private static int parseIntSafe(String v, int def) {
        try { return Integer.parseInt(v.trim()); } catch (Exception e) { return def; }
    }

    // ==================== 桌面索引 ====================
    /**
     * 一次性遍历桌面所有页 + 所有文件夹，把「应用名 → 第几页/坐标」存成索引。
     *
     * 之后每次定位先查索引：命中就直接点页码跳过去 + 长按，**一次 dump 都不用**。
     * 代价是首次几分钟（每页/每文件夹一次 dump，约 2.3 秒），所以做成手动触发 + 可续传。
     *
     * 中断判定：每步之前看一眼前台是不是桌面 —— 用户切去别的应用就立刻停。
     */
    @JavascriptInterface
    /**
     * root 直读桌面数据库：一次全表扫描，换掉「翻页 + dump + 点开每个文件夹」。
     *
     * 拿不到 root、桌面不是 Launcher3 系、解析失败都返回 null —— 调用方退回无障碍遍历。
     * 所以这是一条纯加速路径，失败不影响功能。
     */
    private JSONObject rootIndex() {
        // root 直读是多通道版的专有能力：普通版只走「无障碍 + 逐页遍历」。
        // 两个版本编译的是同一份源码，只能靠包名区分。
        if (!isMulti()) return null;
        // 只有明确选「Root」通道才碰 su。默认通道是 ADB，按承诺不申请 root
        if (!"root".equals(execChannel())) return null;
        String dst = null;
        try {
            android.content.Context ctx = web.getContext();
            String pre = "";
            if (!"0".equals(service.shellQuick("id -u", 4000).trim())) {
                if (!"0".equals(service.shellQuick("su -c id", 4000).trim())) return null;
                pre = "su -c \"";               // Magisk 机型：adb shell 是 2000，得走 su
            }
            String home = service.shellQuick("cmd package resolve-activity --brief "
                    + "-a android.intent.action.MAIN -c android.intent.category.HOME | tail -1", 8000).trim();
            int slash = home.indexOf('/');
            if (slash <= 0) return null;
            String db = "/data/data/" + home.substring(0, slash) + "/databases/launcher.db";
            java.io.File dir = ctx.getExternalFilesDir(null);
            if (dir == null) return null;
            dir.mkdirs();
            dst = dir.getAbsolutePath() + "/ldb.sqlite";
            // 拷到应用自己的外部目录：不用跟 SELinux context 较劲，应用直接读得到
            service.shellQuick(pre + "cp " + db + " " + dst + " && chmod 666 " + dst
                    + (pre.isEmpty() ? "" : "\""), 20000);

            MiniSqlite sql = new MiniSqlite(new java.io.File(dst));
            String[] cols = sql.columns("favorites");
            if (cols == null) return null;
            int iIntent = colIdx(cols, "intent"), iTitle = colIdx(cols, "title");
            int iCont = colIdx(cols, "container"), iScreen = colIdx(cols, "screen");
            int iCx = colIdx(cols, "cellX"), iCy = colIdx(cols, "cellY");
            if (iIntent < 0 || iCont < 0 || iScreen < 0) return null;
            java.util.List<String[]> rows = sql.rows("favorites");
            if (rows == null || rows.isEmpty()) return null;

            // 先把每行登记成「潜在文件夹」：别的行的 container 指向它的 _id
            java.util.HashMap<String, String[]> byId = new java.util.HashMap<String, String[]>();
            java.util.HashSet<String> used = new java.util.HashSet<String>();
            for (int i = 0; i < rows.size(); i++) {
                String[] r = rows.get(i);
                if (r[0] != null) byId.put(r[0], r);
                used.add(cell(r, iCont));
            }

            // 没名字的文件夹（Pixel 的 Dock 文件夹就是）只能按「本页第几个」标识，
            // 与无障碍路径的 "#0/#1" 约定一致 —— 定位侧本来就支持这种写法。
            java.util.HashMap<String, String> anon = new java.util.HashMap<String, String>();
            java.util.HashMap<String, java.util.List<String[]>> grp =
                    new java.util.HashMap<String, java.util.List<String[]>>();
            for (int i = 0; i < rows.size(); i++) {
                String[] r = rows.get(i);
                if (!cell(r, iTitle).isEmpty() || !used.contains(r[0])) continue;
                String pg = cell(r, iScreen);
                java.util.List<String[]> l = grp.get(pg);
                if (l == null) grp.put(pg, l = new java.util.ArrayList<String[]>());
                l.add(r);
            }
            for (java.util.List<String[]> l : grp.values()) {
                java.util.Collections.sort(l, new java.util.Comparator<String[]>() {
                    @Override public int compare(String[] a, String[] b) {
                        int d = num(cell(a, iCy)) - num(cell(b, iCy));
                        return d != 0 ? d : num(cell(a, iCx)) - num(cell(b, iCx));
                    }
                });
                for (int i = 0; i < l.size(); i++) anon.put(l.get(i)[0], "#" + i);
            }

            JSONObject index = new JSONObject();
            for (int i = 0; i < rows.size(); i++) {
                String[] r = rows.get(i);
                String intent = cell(r, iIntent);
                int cp = intent.indexOf("component=");
                if (cp < 0) continue;
                String comp = intent.substring(cp + 10);
                int semi = comp.indexOf(';');
                if (semi > 0) comp = comp.substring(0, semi);
                if (comp.indexOf('/') <= 0) continue;
                String name = cell(r, iTitle);
                if (name.isEmpty()) name = comp.substring(0, comp.indexOf('/'));
                if (index.has(name)) continue;
                int cont, screen;
                try {
                    cont = Integer.parseInt(cell(r, iCont).trim());
                    screen = Integer.parseInt(cell(r, iScreen).trim());
                } catch (NumberFormatException e) { continue; }
                int page;
                String folder = "";
                if (cont == -101) {
                    page = screen + 1;                                  // 桌面
                } else if (cont == -100) {
                    page = 1;                                           // Dock 每页都在，记到第 1 页
                } else if (cont > 0) {
                    String[] f = byId.get(Integer.toString(cont));       // 文件夹内
                    if (f == null) continue;
                    page = num(cell(f, iScreen)) + 1;
                    folder = cell(f, iTitle);
                    if (folder.isEmpty()) folder = anon.containsKey(f[0]) ? anon.get(f[0]) : "";
                } else {
                    continue;                                           // 小部件 / 搜索框之类
                }
                org.json.JSONArray v = new org.json.JSONArray();
                v.put(page);
                v.put(folder);
                index.put(name, v);
                // 桌面的 title 是「拖图标那一刻」的语言快照，系统切过语言就和应用列表对不上
                // （索引里是 微信、列表里是 WeChat）。包名与语言无关，同时写一份做兜底键。
                String pkg = comp.substring(0, comp.indexOf('/'));
                if (!index.has(pkg)) index.put(pkg, v);
            }
            if (index.length() == 0) return null;

            long completed=System.currentTimeMillis();
            if(!ctx.getSharedPreferences("app", 0).edit()
                    .putString("locIndex", index.toString())
                    .putInt("locIndexPage", 1)
                    .putLong("locIndexAt", completed).commit())
                return new JSONObject().put("ok",false).put("reason","storage");
            JSONObject o = new JSONObject().put("idx_at",completed);
            o.put("ok", true);
            o.put("done", true);
            o.put("root", true);
            o.put("count", index.length());
            o.put("added", index.length());
            return o;
        } catch (Throwable e) {
            android.util.Log.w("Bridge", "rootIndex 失败: " + e, e);
            return null;
        } finally {
            if (dst != null) new java.io.File(dst).delete();   // 桌面布局是隐私，用完即删
        }
    }

    private static int colIdx(String[] cols, String name) {
        for (int i = 0; i < cols.length; i++) if (name.equalsIgnoreCase(cols[i])) return i;
        return -1;
    }

    private static String cell(String[] r, int i) {
        return i >= 0 && i < r.length && r[i] != null ? r[i] : "";
    }

    private static int num(String s) {
        try { return Integer.parseInt(s.trim()); } catch (NumberFormatException e) { return 0; }
    }

    /**
     * 构建应用位置索引：全量遍历桌面（无障碍 / 注入）。
     * 🔴 这个 @JavascriptInterface 曾经在 3.9.0 的重构里丢失，导致 JS 调不到、
     *    shim 静默返回空对象、界面一律显示「索引构建失败」，而日志一条都没有。
     */
    @JavascriptInterface
    public void buildindex(int id, String arg) {
        dbg("buildindex 调用");          // 探针 A：请求是否到达后端
        dispatchHeavy(id, new Task() {
            @Override
            public String run() {
                // root 直读桌面库：不发一个手势、不翻一页，几百毫秒出结果。
                // 放在注入检查之前 —— 这条路径压根不需要注入权限。
                dbg("buildindex 开始执行");   // 探针 B：任务是否真的跑起来
                long tRoot = System.currentTimeMillis();
                JSONObject fast = rootIndex();
                if (fast != null) {
                    if(!fast.optBoolean("ok"))return fast.toString();
                    // 带上耗时：root 路径正常几百毫秒，若这里出现 3~4 秒，
                    // 基本就是首次 su 授权框在等人点「允许」，或者 heavy 队列在排队
                    dbg("root 直读索引完成：" + fast.optInt("count") + " 个应用，耗时 "
                            + (System.currentTimeMillis() - tRoot) + "ms");
                    android.util.Log.i("Bridge", "rootIndex 完成: count=" + fast.optInt("count")
                            + " cost_ms=" + (System.currentTimeMillis() - tRoot));
                    stopLocateNotice("索引完成（root 直读桌面库）："
                            + fast.optInt("count") + " 个应用");
                    return fast.toString();
                }
                JSONObject o = new JSONObject();
                // 无障碍是首选路径。没开时不再直接失败，也不擅自跳设置页，
                // 而是交回前端让用户二选一：经典查找 / 去开启无障碍。
                // 多通道版若已拿到 root，上面 rootIndex() 已经返回，走不到这里。
                boolean forceClassic = "classic".equals(arg == null ? "" : arg.trim());
                boolean a11y = A11yService.ready();
                if(!a11y){
                    boolean connected=lookupConnected();
                    if(connected&&!forceClassic)a11y=fixA11y(2500);
                    if(!a11y){
                        Boolean permission=connected?injectAllowed():null;
                        boolean canClassic=LauncherRead.classic(connected,permission);
                        if(!forceClassic||!canClassic){
                            dbg("index choice connected="+connected+" classic="+canClassic);
                            return "{\"ok\":false,\"needA11y\":true,\"canClassic\":"+canClassic
                                    +",\"adbOk\":"+connected+",\"probeUnknown\":"+(connected&&permission==null)+"}";
                        }
                    }
                }
                dbg(a11y ? "路径：无障碍读取" : "路径：经典（模拟操作 + dump）");
                idxStop = false;
                locStop = false;          // 静态标志：上次定位按过「停止」不能把索引一起带停
                locDeadline = 0;          // 建索引不看定位的超时判据
                idxRunning = true;
                String stage = "init";
                int logPage = 0, logTotal = 0, skippedPages = 0, failedFolders = 0;
                try {
                    A11yService.setIndexingWindow(true);
                    android.content.SharedPreferences sp =
                            web.getContext().getSharedPreferences("app", 0);
                    JSONObject index = new JSONObject(sp.getString("locIndex", "{}"));
                    stage = "load_index";
                    int resumePage = sp.getInt("locIndexPage", 1);
                    if (resumePage < 1) resumePage = 1;
                    // 🔴 上次完成已超过 24 小时 = 索引过期，桌面多半变了。
                    //    这时候不能接着半成品续传（会得到一份新旧混杂的索引），
                    //    直接从第 1 页重来。
                    long lastDoneAt = sp.getLong("locIndexAt", 0L);
                    boolean staleIdx = lastDoneAt > 0L
                            && System.currentTimeMillis() - lastDoneAt > 24L * 3600L * 1000L;
                    // Rebuild in memory. Keep a previous complete index until a replacement succeeds.
                    boolean rebuild=lastDoneAt>0L && (resumePage<=1||staleIdx);
                    if(index.length()==0){resumePage=1;lastDoneAt=0L;}
                    if(rebuild){
                        resumePage=1;
                        index=new JSONObject();
                    }

                    stage = "home";
                    doHome();
                    try { Thread.sleep(900); } catch (InterruptedException ignored) { }
                    android.util.DisplayMetrics dm = web.getContext().getResources().getDisplayMetrics();
                    SW = dm.widthPixels;
                    SH = dm.heightPixels;
                    // 用户已经切走了就别再 dump 三次（每次 2.3 秒，白等 7 秒）
                    if (userLeft()) {
                        dbg("buildindex 暂停: user_left");
                        android.util.Log.i("Bridge", "buildindex 暂停: user_left");
                        o.put("ok", true);
                        o.put("done", false);
                        o.put("paused", true);
                        o.put("reason", "user_left");
                        return o.toString();
                    }
                    // 开触摸监听：建索引全程「碰屏幕就停」（以前只有定位有，索引只能靠切应用，
                    // 实测被投诉「滑动屏幕无法打断，也没有提示」）。延后 800ms，
                    // 免得把点「开始」那一下的手指抬起当成用户操作。
                    scheduleTouchWatch(800);
                    stage = "pager";
                    indexLabels=installedLauncherLabels();
                    pageDirection.sign=0;
                    int[] pager = parsePager(dumpHome(true));
                    if(pager[1]<=0 && !interrupted() && isLauncherFront() && A11yService.ready()){
                        try{Thread.sleep(300);}catch(InterruptedException e){Thread.currentThread().interrupt();}
                        pager=parsePager(dumpHome(false));
                    }
                    // 🔴 读不到页数时**不能默认 8 页**：桌面只有 3 页的话，
                    //    后面 5 页全是空的，表现就是「在最后一页疯狂右滑」。
                    int total = pager[1] > 0 ? pager[1] : 0;
                    logTotal = total;
                    boolean sweepMode = false;
                    if (total <= 0) {
                        // 完全读不到页码（Pixel / AOSP 桌面）：改用滑动探测数页数。
                        // 未读到图标也可能是通道或窗口暂时不可用。
                        dbg("读不到页码，改用滑动探测");
                        stage = "sweep";
                        total = probeSweep();
                        logTotal = total;
                        if (total <= 0) {
                            if(interrupted())return o.put("ok",true).put("paused",true).toString();
                            dbg("索引未完成，未读到可用桌面内容");
                            o.put("ok",false).put("reason","unreadable");
                            backToApp(0L,0);
                            return o.toString();
                        }
                        sweepMode = true;
                        pager = new int[]{-1, total};     // 无圆点、无当前页
                    }
                    // 把圆点坐标存下来，之后跳页连 dump 都不用
                    StringBuilder dots = new StringBuilder();
                    for (int i = 2; i + 1 < pager.length; i += 2) {
                        if (dots.length() > 0) dots.append(';');
                        dots.append(pager[i]).append(',').append(pager[i + 1]);
                    }
                    if(!rebuild)sp.edit().putString("locDots",dots.toString()).putInt("locTotal",total).apply();
                    // 上次的续传点可能超出当前总页数（桌面变少了 / 上次跑完了）→ 从头来
                    if (resumePage > total) resumePage = 1;

                    int added = 0, page = resumePage;
                    stage = "loop";
                    // 滑动探测结束时停在最左页，从它开始按差值校验左滑，不用再按 HOME
                    int sweepCur = 1;
                    String lastSweepSig = lastSweepFirstSig;
                    notifyLocate(resumePage > 1
                            ? "从第 " + resumePage + "/" + total + " 页继续索引"
                            : "开始遍历桌面 · 共 " + total + " 页 · 可随时打断", false);
                    dbg("索引开始：total=" + total + " resume=" + resumePage
                            + " sweep=" + sweepMode + " 圆点数=" + ((pager.length - 2) / 2));
                    // 上限 20 页：只为防「页数算错导致死循环」，正常桌面远小于此。
                    // 以前写死 8 页，桌面超过 8 页时后面几页永远索引不到。
                    for (; page <= total && page <= 20; page++) {
                        logPage = page;
                        stage = "page_" + page;
                        if (idxStop || touchHit || !isLauncherFront()) {
                            android.util.Log.i("Bridge", "buildindex 中断: page=" + page + "/" + total
                                    + " idxStop=" + idxStop + " touchHit=" + touchHit);
                            break;
                        }
                        String sweepXml = null;
                        if (sweepMode) {
                            // 🔴 这里不能用 jumpToPage：它读不到当前页时会按 HOME，
                            //    而 HOME 回的是「默认页」，不一定是最左页 —— 差值就错了。
                            //    且每步必须通过 swipePageAndWait 校验页面指纹真的切换，
                            //    防止单次手势被组件/动画吞掉导致重复索引同一页或漏页。
                            while (sweepCur < page) {
                                if (interrupted()) break;
                                String[] step = swipePageAndWait(true, lastSweepSig);
                                sweepXml = step[0];
                                if(step[1].isEmpty()||step[1].equals(lastSweepSig)){
                                    if(interrupted())break;
                                    throw new LauncherRead.Failure("navigation");
                                }
                                lastSweepSig = step[1];
                                sweepCur++;
                            }
                            if (interrupted()) break;
                        } else {
                            sweepXml=numberedPage(pager,page);
                            if(sweepXml==null){
                                if(interrupted()||!isLauncherFront())break;
                                dbg("index unverified page="+page+" total="+total);
                                throw new LauncherRead.Failure("navigation");
                            }
                        }
                        String xml = (sweepXml != null && !sweepXml.isEmpty())
                                ? sweepXml : dumpHome(false);
                        if(!LauncherRead.valid(xml))throw new LauncherRead.Failure("unreadable");
                        if (sweepMode) {
                            String curSig = pageSignature(xml);
                            if (!curSig.isEmpty()) lastSweepSig = curSig;
                        }
                        // 🔴 必须以「实际停在第几页」为准，不能相信循环变量。
                        //    跳页可能没生效（圆点没点中、滑动被吞、页面还在动画），
                        //    那样 dump 到的还是上一页的内容，按 page 落库就会把
                        //    别的页的应用全部记到同一页 —— 表现就是「定位跳到首页说已找到」。
                        //
                        //    🔴 页码和内容必须取自**同一份 XML**：无障碍路径返回的
                        //    完整树本身就是带页码的，直接解析它即可，不用再 dump 一次
                        //    （再 dump 一次既慢，两次之间页面还可能变，导致页码与内容错位）。
                        int[] real = parsePager(xml);
                        if(!sweepMode){
                            if(real[0]!=page||real[1]!=total)throw new LauncherRead.Failure("navigation");
                            pager=real;
                        }
                        int recPage = sweepMode?page:real[0];
                        dbg("第 " + page + " 页：real=" + real[0] + " total=" + (real.length > 1 ? real[1] : -9)
                                + " rec=" + recPage + " 长度=" + xml.length());
                        if (recPage != page) {
                            dbg("第 " + page + " 页实际停在第 " + recPage + " 页，按实际记录");
                        }
                        int pageAdded=indexPage(index,xml,recPage,"");
                        if(pageAdded==0&&index.length()==0&&!sweepMode&&a11y&&!interrupted()&&isLauncherFront()){
                            // Some launchers only expose labels after the workspace animation finishes.
                            try{Thread.sleep(320);}catch(InterruptedException e){Thread.currentThread().interrupt();}
                            String again=dumpHome(false);
                            int[] check=parsePager(again);
                            if(check[0]==page&&check[1]==total&&isLauncherFront()&&!interrupted()){
                                xml=again;
                                pageAdded=indexPage(index,xml,recPage,"");
                            }
                        }
                        added+=pageAdded;
                        dbg("index desktop page="+recPage+" icons="+pageAdded+" count="+index.length());
                        // 该页的文件夹（带名字：定位时能直接打开目标文件夹，不用逐个试）
                        java.util.List<Object[]> folders = findFoldersNamed(xml);
                        // 🔴 有的桌面（Pixel / AOSP）所有文件夹的无障碍名**完全一样**
                        //    （"Folder: null, 2 items"），靠名字定位必然点错、只能一个个试。
                        //    这种情况下改用「该页第几个文件夹」来标识（"#0"、"#1"…）——
                        //    同一页的 dump 顺序稳定，索引和定位时拿到的序号一致。
                        boolean useFolderIndex = folderNamesAreUseless(folders);
                        if (useFolderIndex && !folders.isEmpty()) {
                            dbg("文件夹名不可用（重复或占位），改用序号标识，本页 " + folders.size() + " 个");
                        }
                        for (int i = 0; i < folders.size(); i++) {
                            if (idxStop || touchHit || !isLauncherFront()) {idxStop=true;break;}
                            Object[] f = folders.get(i);
                            String fname = useFolderIndex ? ("#" + i) : (String) f[2];
                            boolean inline = folderHasInlineApps(xml, f);
                            stage = "folder_" + page + "_" + i;
                            // 🔴 不能「点完就 dump」：MIUI 会丢掉部分快速手势，
                            //    实测 31 个文件夹里有 14 个没打开，每次白等约 1 秒。
                            //    改成「确认读到文件夹内容才算数」，读不到重试一次，仍不行跳过。
                            String fx = null;
                            int attempts = inline ? 1 : 2;
                            for (int attempt = 0; attempt < attempts && fx == null; attempt++) {
                                if(interrupted()||!isLauncherFront()){idxStop=true;break;}
                fx = openFolder(xml, f, folders.size(), inline);
                                if (fx == null) {
                                    dbg("文件夹没打开（第 " + (attempt + 1) + " 次）: " + fname);
                                }
                            }
                            if(interrupted()||!isLauncherFront()){idxStop=true;break;}
                            if (fx != null) {
                                added += indexPage(index, fx, recPage, fname);
                            } else if (inline) {
                                // 大文件夹的可见图标已由 indexPage 直接索引；
                                // 不能回退点中心，否则中心坐标可能是内部应用图标。
                                dbg("大文件夹跳过展开（可见图标已直接索引）: " + fname);
                                continue;
                            } else {
                                dbg("文件夹跳过（点不开）: " + fname);
                                failedFolders++;
                                android.util.Log.w("Bridge", "buildindex 文件夹失败: page=" + page
                                        + "/" + total + " folder=" + fname);
                                break;
                            }
                            // 🔴 用 BACK 关文件夹，不要用 HOME。
                            //    HOME 一定会跳回桌面**第 1 页**（实测「第 1 页共 3 页」），
                            //    之后为了接着索引当前页的文件夹，又得从第 1 页滑回来 ——
                            //    用户看到的就是「打开文件夹 → 滑回去 → 左滑两下 → 再打开」
                            //    每处理一个文件夹折腾一遍（实测被投诉）。
                            //    BACK 只是关掉文件夹，页面停在原处，一下都不用滑。
                            doBack();
                            // 等桌面真的回来再点下一个，否则下一次点击会落在还没关掉的文件夹上
                            waitBackToLauncher(xml, f, folders.size());
                        }
                        // 每页文件夹处理完，确认还停在本页（BACK 万一没关掉文件夹、或用户手动滑过）。
                        // 顺便把 pager 换成实测值：下一轮 jumpToPage 靠 pager[0] 算差值，
                        // 用开局那份旧的会导致「多滑一页再修正」。
                        // 滑动模式下没有页码可测，这一步纯属白等 3 秒（实测每页多花 9 秒），跳过
                        // 没开过文件夹就没必要再读一遍：那一 dump 纯粹是白等
                        if(interrupted())break;
                        if(failedFolders>0)throw new LauncherRead.Failure("folders");
                        if (!sweepMode && !folders.isEmpty()) {
                            int[] nowP = parsePager(dumpHome(true));
                            if (nowP[0] > 0) {
                                pager = nowP;
                                if (nowP[0] != page) {
                                    dbg("索引：页号偏了(" + nowP[0] + "→" + page + ")，纠正");
                                    if(!jumpToPage(pager,page)&&!interrupted())throw new LauncherRead.Failure("navigation");
                                }
                            }
                        }
                        if(interrupted())break;
                        if(!rebuild && index.length()>0 && page<total)
                            sp.edit().putString("locIndex",index.toString()).putInt("locIndexPage",page+1).apply();
                        notifyLocate("正在遍历第 " + page + "/" + total + " 页 · 已索引 "
                                + index.length() + " 个应用 · 可随时操作手机打断", false);
                        stage = "page_" + page;
                    }
                    stage = "finish";
                    boolean done=page>total && !interrupted();
                    if(done && index.length()==0)throw new LauncherRead.Failure("empty");
                    long completed=0L;
                    if(done){
                        completed=System.currentTimeMillis();
                        if(!sp.edit().putString("locIndex",index.toString()).putString("locDots",dots.toString())
                                .putInt("locTotal",total).putInt("locIndexPage",1)
                                .putLong("locIndexAt",completed).commit())
                            throw new LauncherRead.Failure("storage");
                        o.put("idx_at",completed);
                    }
                    o.put("ok", true);
                    o.put("done", done);
                    o.put("count", index.length());
                    o.put("added", added);
                    if (done) {
                        stopLocateNotice("索引完成，共 " + index.length() + " 个应用");
                        dbg("索引完成，回 App");
                        backToApp(completed,index.length());
                    } else {
                        // 被用户打断的，别硬拉回来
                        dbg("索引被中断（停在第 " + page + " 页），已暂停");
                        stopLocateNotice("已暂停，下次点「开始」会接着来");
                    }
                    String summary = "buildindex 完成: path=" + (a11y ? "a11y" : "classic")
                            + " done=" + done + " count=" + index.length() + " added=" + added
                            + " total_pages=" + total + " last_page=" + logPage
                            + " skipped_pages=" + skippedPages
                            + " failed_folders=" + failedFolders;
                    if (skippedPages > 0 || failedFolders > 0) {
                        android.util.Log.w("Bridge", summary + " reason=partial_coverage");
                    } else {
                        android.util.Log.i("Bridge", summary);
                    }
                    idxRunning = false;
                    stopTouchWatch();
                } catch (LauncherRead.Failure e) {
                    dbg("buildindex stopped stage="+stage+" reason="+e.getMessage());
                    try{stopLocateNotice("索引未完成");}catch(Throwable ignored){}
                    if(!interrupted())try{if(isLauncherFront())backToApp(0L,0);}catch(LauncherRead.Failure ignored){}
                    return "{\"ok\":false,\"reason\":\""+e.getMessage()+"\"}";
                } catch (Throwable e) {
                    dbg("buildindex 失败: stage=" + stage + " page=" + logPage
                            + "/" + logTotal + " " + e);
                    try {
                        o.put("ok", false);
                        o.put("reason", "exception");
                        o.put("stage", stage);
                        o.put("page", logPage);
                        o.put("total_pages", logTotal);
                    } catch (Throwable ignored) { }
                    android.util.Log.w("Bridge", "buildindex 失败: stage=" + stage
                            + " page=" + logPage + "/" + logTotal + " " + e, e);
                    try { stopLocateNotice("索引失败: " + stage); } catch (Throwable ignored) { }
                } finally {
                    indexLabels=null;
                    // 提前 return 的分支（比如刚开始就发现用户切走了）也要清干净，
                    // 否则监听线程、idxRunning 与无障碍索引态会一直挂着
                    A11yService.setIndexingWindow(false);
                    idxRunning = false;
                    stopTouchWatch();
                }
                return o.toString();
            }
        });
    }

    /**
     * 把一屏里的应用图标记进索引：应用名 → [页号]。
     *
     * 🔴 只存页号，**不存坐标**。原因：
     *  - 坐标是建索引那一刻的快照，桌面一改（拖图标、装新应用）就全偏了；
     *  - 文件夹内的图标，此时 dump 出来的是「文件夹里的坐标」，
     *    但页号是外层页号 —— 两者根本不在一个坐标系，拿去长按必然落到空白处。
     * 定位时靠页号跳过去，坐标一律现场 dump 取，准确率 100%。
     *
     * 已存在的条目**不覆盖**：桌面层级的记录先写入，比文件夹内的更可信。
     */
    private static boolean knownIcon(String tag,java.util.Set<String> installed){
        if(installed==null||installed.isEmpty()||"false".equals(nodeAttr(tag,"visible-to-user")))return false;
        String desc=nodeAttr(tag,"content-desc"),txt=nodeAttr(tag,"text");
        if(desc!=null&&(desc.contains("文件夹")||desc.contains("个应用")||desc.toLowerCase(java.util.Locale.ROOT).startsWith("folder:")))return false;
        return installed.contains(stripBadge(desc))||installed.contains(stripBadge(txt));
    }

    private int indexPage(JSONObject index, String xml, int page, String folder) {
        int n = 0;
        java.util.regex.Matcher m = HOME_NODE.matcher(xml);
        while (m.find()) {
            String tag = m.group();
            String cls = nodeAttr(tag, "class");
            boolean known=knownIcon(tag,indexLabels);
            if(!known&&(cls==null||!cls.endsWith("TextView")))continue;
            int[] bd=visibleBounds(tag);
            if(bd==null||!iconSize(bd))continue;
            String name=iconLabel(tag,indexLabels);
            if(!known&&!"true".equals(nodeAttr(tag,"clickable"))&&
                    stripBadge(nodeAttr(tag,"content-desc")).isEmpty())continue;
            if (name.isEmpty() || index.has(name)) continue;
            try {
                org.json.JSONArray v = new org.json.JSONArray();
                v.put(page);
                v.put(folder == null ? "" : folder);   // 第二项：所在文件夹名，空 = 直接在桌面
                index.put(name, v);
                n++;
            } catch (Throwable ignored) { }
        }
        return n;
    }

    /**
     * 无页码桌面专用：HOME 回默认页（已知偏移 locHomePage），再按差值校验滑动到第 page 页。
     */
    private boolean jumpToPageBySwipe(int page) {
        if (page < 1) return false;
        doHome();
        try { Thread.sleep(600); } catch (InterruptedException ignored) { }
        ensureScreenMetrics();
        int homePg = 1;
        try {
            if (web != null) {
                homePg = Math.max(1, web.getContext()
                        .getSharedPreferences("app", 0).getInt("locHomePage", 1));
            }
        } catch (Throwable ignored) { }
        int diff = page - homePg;
        if (diff == 0) return true;
        String sig = pageSignature(dumpHome(false));
        int steps = Math.min(Math.abs(diff), 20);
        for (int i = 0; i < steps; i++) {
            if (interrupted()) {
                dbg("滑动跳页被打断");
                return false;
            }
            String[] step = swipePageAndWait(diff > 0, sig);
            if (!step[1].isEmpty()) sig = step[1];
        }
        return true;
    }

    private boolean jumpToPageSaved(int page) {
        try {
            android.content.SharedPreferences sp =
                    web.getContext().getSharedPreferences("app", 0);
            String dots = sp.getString("locDots", "");
            if (dots.isEmpty()) return false;
            String[] arr = dots.split(";");
            if (page < 1 || page > arr.length) return false;
            String[] xy = arr[page - 1].split(",");
            doTap(xy[0], xy[1]);
            try { Thread.sleep(350); } catch (InterruptedException ignored) { }
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    /** 从索引里删掉一条（索引过期时用，避免下次还踩同一个坑） */
    /**
     * 索引命中但这次没找到 → 记一次失败。
     *
     * 🔴 连续 3 次才认定索引真的过期（应用被卸载/挪走）并删除条目。
     *    一次失败就删太激进：同名文件夹只试了第一个、桌面在动画导致 dump 半成品、
     *    用户刚好滑动了一下，都会失败，但应用其实好好地在桌面上。
     */
    private void bumpIndexMiss(String label) {
        try {
            android.content.SharedPreferences sp =
                    web.getContext().getSharedPreferences("app", 0);
            String k = "locMiss_" + label;
            int n = sp.getInt(k, 0) + 1;
            if (n >= 3) {
                sp.edit().remove(k).apply();
                dropIndex(label);
                dbg("索引连续 3 次未命中，删除条目: " + label);
            } else {
                sp.edit().putInt(k, n).apply();
                dbg("索引未命中第 " + n + " 次（不删）: " + label);
            }
        } catch (Throwable ignored) { }
    }

    private void clearIndexMiss(String label) {
        try {
            web.getContext().getSharedPreferences("app", 0)
                    .edit().remove("locMiss_" + label).apply();
        } catch (Throwable ignored) { }
    }

    private void dropIndex(String label) {
        try {
            android.content.SharedPreferences sp =
                    web.getContext().getSharedPreferences("app", 0);
            org.json.JSONObject idx = new org.json.JSONObject(sp.getString("locIndex", "{}"));
            if (idx.has(label)) {
                idx.remove(label);
                sp.edit().putString("locIndex", idx.toString()).apply();
            }
        } catch (Throwable ignored) { }
    }

    /**
     * 回到 App 自己。
     *
     * 建索引是后台跑的，跑完时用户还停在桌面、什么都不知道。
     * 自动回来 + 触发前端刷新，「上次完成：刚刚」就能立刻看到。
     */
    private void backToApp(final long completed, final int count) {
        try {
            android.content.Context ctx = web.getContext();
            // 🔴 普通 startActivity 会被 Android 10+ 的后台启动限制拦住（实测调了没反应）。
            //    App 自己有 ADB 通道，用 shell 身份 am start 就不受这个限制。
            boolean launched = false;
            try {
                String result=service.shellLong("am start -n " + ctx.getPackageName() + "/" + MAIN_ACT_CLASS);
                launched=!LauncherRead.disconnected(result)&&!result.contains("Error:")&&!result.contains("Exception");
            } catch (Throwable ignored) { }
            if (!launched) {
                android.content.Intent i = ctx.getPackageManager()
                        .getLaunchIntentForPackage(ctx.getPackageName());
                if (i == null) return;
                i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                        | android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
                ctx.startActivity(i);
            }
            if(completed<=0||count<=0)return;
            final java.util.concurrent.atomic.AtomicBoolean acknowledged=new java.util.concurrent.atomic.AtomicBoolean();
            final int[] delays = {800, 2000, 3500, 5000};
            for (int k = 0; k < delays.length; k++) {
                final long dl = delays[k];
                main.postDelayed(new Runnable() {
                    @Override public void run() {
                        if(acknowledged.get())return;
                        try {
                            if(web.getContext().getSharedPreferences("app",0).getLong("locIndexAt",0L)!=completed)return;
                            web.evaluateJavascript(
                                    "window.__idxDone && window.__idxDone("+completed+","+count+")",
                                    new android.webkit.ValueCallback<String>() {
                                        @Override public void onReceiveValue(String v) {
                                            if("true".equals(v))acknowledged.set(true);
                                        }
                                    });
                        } catch (Throwable e) {
                            dbg("__idxDone 调用失败: " + e);
                        }
                    }
                }, dl);
            }
        } catch (Throwable e) {
            dbg("backToApp 失败: " + e);
        }
    }

    /** 前台是不是桌面 —— 用来判断用户有没有主动切走 */
    /**
     * 当前 ROM 的桌面（launcher）包名，惰性解析一次后缓存。
     *
     * 🔴 以前这里写死 `com.miui.home`，只在 MIUI / HyperOS 上成立。
     *    在模拟器（nexuslauncher）或任何其他厂商的桌面上，前台判断永远为 false，
     *    表现就是「点开始建索引，1 秒后提示用户切走了、直接中止」——
     *    实测在 Android 14 模拟器上必现。
     */
    private String launcherPkg;

    private String launcherPkg() {
        if (launcherPkg != null) return launcherPkg;
        try {
            android.content.Intent intent=new android.content.Intent(android.content.Intent.ACTION_MAIN)
                    .addCategory(android.content.Intent.CATEGORY_HOME);
            android.content.pm.ResolveInfo info=web.getContext().getPackageManager().resolveActivity(
                    intent,android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
            if(info!=null && info.activityInfo!=null && !"android".equals(info.activityInfo.packageName))
                return launcherPkg=info.activityInfo.packageName;
        }catch(RuntimeException ignored){}
        try {
            String out=service.shellLong("cmd package resolve-activity --brief "
                    +"-a android.intent.action.MAIN -c android.intent.category.HOME | tail -1");
            launcherPkg=LauncherRead.packageName(out);
            if(launcherPkg!=null)return launcherPkg;
        } catch (Throwable ignored) { }
        return null;      // 解析失败 → 调用方按「不误停」处理
    }

    private boolean isLauncherFront() {
        try {
            String lp=launcherPkg();
            A11yService live=A11yService.activeInstance();
            if(live!=null && lp!=null){
                android.view.accessibility.AccessibilityNodeInfo node=live.getRootInActiveWindow();
                if(node!=null)try{
                    CharSequence pkg=node.getPackageName();
                    if(pkg!=null)return lp.contentEquals(pkg);
                }finally{node.recycle();}
            }
            String out=lookupShell("dumpsys activity activities | grep -m1 topResumedActivity");
            if(LauncherRead.disconnected(out))return false;
            return out.contains((lp!=null?lp:"com.miui.home")+"/");
        } catch(LauncherRead.Failure e){throw e;}
        catch(Throwable e){return false;}
    }

    /**
     * 用户切到别的应用了就停手，返回 true 表示调用方应当直接收尾返回。
     *
     * 🔴 定位的「索引命中」分支以前完全没做这个检查 —— 用户点完定位去用别的
     *    App，它还在后台翻桌面、长按图标。实测被投诉「查找应用时无法打断」。
     */
    /**
     * 开始监听「真人触摸」。
     *
     * 🔴 为什么要走 evdev：定位时前台一直是桌面，用户点哪里都检测不到
     *    （「切应用就停」只覆盖他打开别的 App 的情况）。而 `input tap` 是
     *    InputManager 注入的，**不会出现在触摸屏设备节点**（实测 event7 = goodix_ts
     *    在注入 tap 后 0 字节），所以 evdev 里出现的事件必然是真人手指。
     *    实测被反复投诉「无论点哪里都无法打断查找」。
     *
     * 用 setsid 丢到后台（实测进程能存活），定位循环只查文件大小，不阻塞命令通道。
     */
    private synchronized void scheduleTouchWatch(int delay) {
        final long token=++watchToken;
        touchWatching=false;
        touchHit=false;
        main.postDelayed(new Runnable(){
            @Override public void run(){startTouchWatch(token);}
        },delay);
    }

    private synchronized void startTouchWatch(final long token) {
        if (touchWatching||token!=watchToken) return;
        touchWatching = true;
        touchHit = false;
        dbg("触摸监听已启动 idxMode=" + idxRunning);
        new Thread(new Runnable() {
            @Override public void run() {
                while (touchWatching && token==watchToken) {
                    long dl = locDeadline;
                    // locDeadline = 0 表示不限时（建索引要跑几分钟，不能用定位的 40 秒）
                    if (dl > 0 && System.currentTimeMillis() > dl) break;
                    try {
                        // 走普通连接，不占长连接；timeout 保证最多阻塞 5 秒
                        long started=android.os.SystemClock.elapsedRealtime();
                        String out = service.shellQuick(
                                "timeout 5 getevent -c 1 /dev/input/event7", 7000);
                        if (token!=watchToken||!touchWatching||LauncherRead.disconnected(out))return;
                        for (String ln : out.split("\n")) {
                            String t = ln.trim();
                            if (t.isEmpty() || t.startsWith("add device")
                                    || t.startsWith("name:")) continue;
                            // 真实事件行形如：0003 0039 00000c1a
                            if (t.matches("^[0-9a-fA-F]{4}\\s+[0-9a-fA-F]{4}\\s+[0-9a-fA-F]+$")) {
                                synchronized(Bridge.this){
                                    if (!touchWatching||token!=watchToken)return;
                                    touchHit=true;
                                }
                                final boolean idxMode = idxRunning;
                                // 🔴 立刻给反馈：定位/索引线程可能正卡在一次 2~5 秒的
                                //    dumpHome 里，等它跑到下一个检查点再提示，
                                //    用户早就以为「没反应」了（实测被这么反馈）。
                                main.post(new Runnable() {
                                    @Override public void run() {
                                        dbg("检测到真人触摸 → 立即提示并收尾 idxMode=" + idxMode);
                                        if (idxMode) {
                                            stopLocateNotice("已暂停（你碰了屏幕）");
                                            endTickToast("已暂停");
                                        } else {
                                            stopLocateNotice("已停止（你碰了屏幕）");
                                            endTickToast("已停止");
                                        }
                                    }
                                });
                                return;
                            }
                        }
                        // A normal quiet read blocks for five seconds. A fast empty/error
                        // result means the input device or connection is unavailable.
                        if(android.os.SystemClock.elapsedRealtime()-started<1000)return;
                    } catch (Throwable ignored) { return; }
                }
            }
        }).start();
    }

    private synchronized void stopTouchWatch() {
        watchToken++;
        touchWatching = false;
        touchHit = false;
    }

    /** 用户碰过屏幕没有（只看真触摸屏，注入事件不会进来）。 */
    private boolean touchDetected() {
        return touchHit;
    }

    private boolean userLeft() {
        if (locStop) {
            dbg("用户按了「停止」");
            try {
                service.shellLong("rm -f /sdcard/mineapp_loc.xml");
                stopLocateNotice("已停止");
                endTickToast("已停止");
            } catch (Throwable ignored) { }
            return true;
        }
        // 兜底超时：全量扫描最多 40 秒，到点收尾，别让用户觉得「停不下来」
        if (locDeadline > 0 && System.currentTimeMillis() > locDeadline) {
            dbg("定位超时，收尾");
            try {
                service.shellLong("rm -f /sdcard/mineapp_loc.xml");
                stopLocateNotice("已停止（超时，建议重建索引）");
                endTickToast("已停止（超时）");
            } catch (Throwable ignored) { }
            return true;
        }
        // 用户碰了屏幕（真触摸屏事件）→ 立刻让位。这是「点哪里都能打断」的关键：
        // 定位/索引时前台一直是桌面，光靠「切应用」判断不出来。
        // 提示已经由监听线程立即发过（见 startTouchWatch），这里只负责收尾。
        if (touchWatching && touchDetected()) {
            dbg("检测到真人触摸，停止定位/索引");
            try { service.shellLong("rm -f /sdcard/mineapp_loc.xml"); } catch (Throwable ignored) { }
            return true;
        }
        if (isLauncherFront()) return false;
        dbg("用户切走了，停止定位/索引");
        try {
            service.shellLong("rm -f /sdcard/mineapp_loc.xml");
            stopLocateNotice("已停止（你切换了应用）");
            endTickToast("已停止");
        } catch (Throwable ignored) { }
        return true;
    }

    /** 排查用日志：MIUI 下 logcat 看不到应用日志，写文件 */
    private void dbg(String m) {
        String line;
        try {
            line = new java.text.SimpleDateFormat("HH:mm:ss.SSS").format(new java.util.Date())
                    + "  " + (m == null ? "" : m);
        } catch (Throwable t) {
            line = String.valueOf(m);
        }
        synchronized (DIAG_RING) {
            DIAG_RING.addLast(line);
            while (DIAG_RING.size() > DIAG_RING_MAX) DIAG_RING.removeFirst();
        }
        try {
            // 🔴 不能写 /sdcard 根目录：App 没有 WRITE_EXTERNAL_STORAGE，会静默失败
            java.io.File d = web.getContext().getExternalFilesDir(null);
            if (d == null) return;
            java.io.FileWriter w = new java.io.FileWriter(
                    new java.io.File(d, "loc.log"), true);
            try {
                w.write(line + "\n");
            } finally {
                w.close();
            }
        } catch (Throwable ignored) { }
    }

    /** 供 LogShareProvider 导出当前会话的索引/定位轨迹（不依赖外部存储可写）。 */
    static String diagnosticTail() {
        synchronized (DIAG_RING) {
            if (DIAG_RING.isEmpty()) return "";
            StringBuilder sb = new StringBuilder();
            for (String line : DIAG_RING) sb.append(line).append('\n');
            return sb.toString();
        }
    }

    /** 前端错误回传：只接收短文本，进 logcat 后随标准诊断日志一起导出。 */
    @JavascriptInterface
    public void jslog(int id, String arg) {
        try {
            String s = arg == null ? "" : arg.trim();
            if (s.length() > 400) s = s.substring(0, 400);
            s = s.replace('\n', ' ').replace('\r', ' ');
            if (!s.isEmpty()) android.util.Log.w("BridgeJS", s);
        } catch (Throwable ignored) { }
        replyNow(id, "{\"ok\":true}");
    }

    /** 长版 Toast（3.5 秒）—— 定位结果用这个，短版一闪就过、用户根本看不清 */
    private void toastLong(final String msg) {
        main.post(new Runnable() {
            @Override public void run() {
                try {
                    makeUiToast(msg, android.widget.Toast.LENGTH_LONG).show();
                } catch (Throwable ignored) { }
            }
        });
    }

    /**
     * 会走秒的 Toast —— 定位过程中一直挂在屏幕上，让用户知道没卡死。
     *
     * 复用**同一个** Toast 对象反复 setText + show：Android 会把内容换掉并重置计时，
     * 而不是排一串新的，所以能做出「一直显示 + 秒数在跳」的效果。
     * 通知栏那条继续留着当兜底（万一 MIUI 把后台 Toast 拦了）。
     */
    private UiToast tickToast;
    private Runnable tickTask;

    /**
     * 原生 Toast 统一走这里：**跟随应用主题**（浅色=白底深字，深色=深底浅字）。
     *
     * 为什么不用系统默认样式：系统 Toast 只跟随**系统**的深浅色，App 里切了主题就两边不一致
     * （应用内黑、应用外白，实测被投诉）。
     *
     * 限制：Android 11+ 对后台应用的自定义 Toast 视图有限制。所以先 makeText 把文本建好
     * （保证一定能显示），再尝试 setView 换成我们的样式；失败就退回系统样式，不会空白。
     */
    private static class UiToast {
        final android.widget.Toast toast;
        final android.widget.TextView tv;      // null = 用的是系统样式
        UiToast(android.widget.Toast t, android.widget.TextView v) { toast = t; tv = v; }
        void setText(String s) {
            try {
                if (tv != null) tv.setText(s); else toast.setText(s);
            } catch (Throwable ignored) { }
        }
        void show() { try { toast.show(); } catch (Throwable ignored) { } }
        void cancel() { try { toast.cancel(); } catch (Throwable ignored) { } }
    }

    private UiToast makeUiToast(String text, int duration) {
        android.content.Context c = web.getContext().getApplicationContext();
        android.widget.Toast t = android.widget.Toast.makeText(c, text, duration);
        // 🔴 不要 setView 自定义视图：Android 11+ 会**丢掉后台应用的自定义 Toast**，
        //    实测改成自定义视图后，「正在寻找应用」整条提示直接不显示了（比样式不一致严重得多）。
        //    应用外的 Toast 只能跟**系统**深浅色；应用内那条 HTML Toast 才是跟 App 主题走的。
        return new UiToast(t, null);
    }

    private void startTickToast(final String base) {
        stopTickToast();
        final long t0 = System.currentTimeMillis();
        tickTask = new Runnable() {
            @Override public void run() {
                try {
                    if (tickToast == null) {
                        tickToast = makeUiToast(base, android.widget.Toast.LENGTH_LONG);
                    }
                    long sec = (System.currentTimeMillis() - t0) / 1000;
                    tickToast.setText(sec >= 1 ? base + "  " + sec + "s" : base);
                    tickToast.show();
                } catch (Throwable ignored) { }
                main.postDelayed(this, 900);
            }
        };
        main.post(tickTask);
    }

    /**
     * 结果提示：**不新建 Toast**，直接把正在显示的那条文字换成结果，继续刷新 3.6 秒。
     *
     * 🔴 试过两条路都不行：
     *  1. cancel 掉过程 Toast 再新建一个 —— 新建的被系统丢弃，用户看不到「已找到」；
     *  2. 用独立对象并行 show —— 同样被丢弃（MIUI 对后台应用的 Toast 有节流）。
     * 唯一稳定的是「同一个对象、同一条刷新链，只换文字」——
     * 因为「正在寻找应用」就是这么显示出来的，路径已验证可行。
     *
     * locResultShowing 用来让 finally 别把这条结果提示一并清掉。
     */
    private volatile boolean locResultShowing;

    /**
     * 主 Activity 的**完整类名**。
     *
     * 🔴 多通道版靠 aapt2 --rename-manifest-package 改 applicationId，
     *    但 Java 类包名不变。所以拼 am start 时不能写 pkg + "/.MainActivity"，
     *    否则会解析成 <新包名>.MainActivity —— 那个类不存在，拉不回前台。
     */
    private static final String MAIN_ACT_CLASS = "com.henry.appmanager.MainActivity";

    /**
     * 安装类命令的超时。
     *
     * 🔴 shellLong 的读超时是 0（永不超时）—— 碰上 pm install 在系统弹窗后挂住，
     *    整条调用就永远不返回，界面卡在「完成」且永远等不到回调。安装这类命令
     *    必须有上限，超时就当失败，走兜底路径。
     */
    private static final int INSTALL_TIMEOUT = 180000;
    /**
     * activity-alias 所在的命名空间。
     *
     * 🔴 声明写的是相对名 ".AliasMineSqG"，aapt2 会**按原始 package** 展开成
     *    com.henry.appmanager.AliasMineSqG；--rename-manifest-package 只改 manifest
     *    的 package 字段，不会重写已展开的组件名。
     *    所以多通道版的 alias 仍在这个命名空间下，切换时必须用它，而不是 getPackageName()。
     */
    static final String COMP_NS = "com.henry.appmanager.";

    private static final String LOC_RES_CH = "app_manager_locate_result";
    private static final int LOC_RES_ID = 1003;

    // ==================== 注入能力探测 ====================
    private static final String INJECT_CH = "app_manager_inject_hint";
    private static final int INJECT_ID = 1004;
    /** 探测成功过就记住，省掉后续每次的往返（关掉开关必须重启，本进程内不会变）。 */
    private static volatile boolean injectOk;

    /**
     * 探测 shell(uid 2000) 能否注入输入事件。
     *
     * 🔴 为什么不能只读 persist.security.adbinput：那是小米专有属性，
     *    非小米 ROM 上恒为空串，照「!=1 就拦」会把 Pixel / 三星用户全拦死。
     *    这里直接拿一次无害注入去试，任何 ROM 都适用。
     *
     * 用 keyevent 0（KEYCODE_UNKNOWN）：注入权限是在 InputManagerService 里
     * 按调用方 uid 检查的，早于任何按键语义处理，所以它同样会被拦；
     * 而它对系统没有任何实际影响。
     */
    private Boolean injectAllowed() {
        if (injectOk) return Boolean.TRUE;
        try {
            String r = service.shellLong("sh -c 'input keyevent 0 2>&1; echo RC=$?'");
            if (r == null || r.trim().isEmpty()) return null;
            // 只看退出码不可靠（input 遇到非法参数也返 0），有明确拒绝证据才下结论
            if (r.contains("SecurityException") || r.contains("INJECT_EVENTS")
                    || r.contains("Permission Denial")) return Boolean.FALSE;
            if (r.contains("RC=0")) {
                injectOk = true;
                return Boolean.TRUE;
            }
            return null;          // 认不出来 → 放行，宁可不禁
        } catch (Throwable e) {
            android.util.Log.w("Bridge", "injectAllowed 探测异常: " + e);
            return null;
        }
    }

    /**
     * 注入被拒时的提示：系统 Toast + 一条能点开开发者选项的通知。
     *
     * 文案由前端传进来（应用内支持中英切换，Java 侧不该写死一种语言）。
     *
     * 只负责**发通知**：正文交给通知栏（可展开看全），应用内的提示条由前端显示 ——
     * 系统 Toast 只有两行，「允许通过 USB 调试修改权限或模拟点击」会被截断，
     * 用户看不出该开哪个开关（实测确认）。
     * 通知留在通知栏，点一下直接跳到开发者选项，重启回来还在。
     */
    @JavascriptInterface
    public void hintinject(int id, String arg) {
        String title = "开启「USB 调试（安全设置）」";
        // 🔴 收起状态只会显示 title + contentText 的一小段，所以**动作要放进这两行**；
        //    完整说明放 bigText，展开才看。之前把长句塞进 contentText，收起时只剩
        //    「系统…」，实测完全读不出要干什么。
        String shortText = "允许通过 USB 调试修改权限或模拟点击";
        String body = "应用查找要靠模拟点击桌面才能遍历。请到「开发者选项」打开"
                + "「USB 调试（安全设置）」—— 它下面写着「允许通过 USB 调试修改权限或模拟点击」，"
                + "不要开成上面那个「USB 调试」。打开后重启手机（这个开关必须重启才生效），"
                + "再回来点「开始」。";
        try {
            JSONObject j = new JSONObject(arg == null ? "{}" : arg);
            String v;
            v = j.optString("title", "");
            if (v.length() > 0) title = v;
            v = j.optString("text", "");
            if (v.length() > 0) shortText = v;
            v = j.optString("body", "");
            if (v.length() > 0) body = v;
        } catch (Throwable ignored) { }

        notifyInjectHint(title, shortText, body);
    }

    private void notifyInjectHint(String title, String shortText, String body) {
        try {
            android.content.Context ctx = web.getContext();
            android.app.NotificationManager nm =
                    (android.app.NotificationManager) ctx.getSystemService(
                            android.content.Context.NOTIFICATION_SERVICE);
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                android.app.NotificationChannel ch = new android.app.NotificationChannel(
                        INJECT_CH, "调试通道提示", android.app.NotificationManager.IMPORTANCE_HIGH);
                ch.enableVibration(false);
                ch.setShowBadge(true);
                nm.createNotificationChannel(ch);
            }
            android.content.Intent it = new android.content.Intent(
                    android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS);
            it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            int pf = android.os.Build.VERSION.SDK_INT >= 23
                    ? android.app.PendingIntent.FLAG_UPDATE_CURRENT
                      | android.app.PendingIntent.FLAG_IMMUTABLE
                    : android.app.PendingIntent.FLAG_UPDATE_CURRENT;
            android.app.PendingIntent pi =
                    android.app.PendingIntent.getActivity(ctx, 0, it, pf);
            android.app.Notification.Builder b = (android.os.Build.VERSION.SDK_INT >= 26)
                    ? new android.app.Notification.Builder(ctx, INJECT_CH)
                    : new android.app.Notification.Builder(ctx);
            b.setSmallIcon(android.R.drawable.stat_notify_error)
                    .setContentTitle(title)
                    .setContentText(shortText)
                    .setStyle(new android.app.Notification.BigTextStyle().bigText(body))
                    // 单独分组：HyperOS 会把同一 App 的未分组通知自动打包，
                    // 收起时用最早那条（常驻状态）的正文当组摘要 —— 实测把我们这段
                    // 说明整段顶掉，只剩「系统…」两个字。
                    .setGroup(INJECT_CH)
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .setOnlyAlertOnce(true)
                    .setShowWhen(false);
            nm.notify(INJECT_ID, b.build());
        } catch (Throwable e) {
            dbg("notifyInjectHint 失败: " + e);
        }
    }

    /**
     * 结果提示走 **heads-up 通知**（屏幕顶部横幅）。
     *
     * 🔴 后台 Toast 靠不住：日志证明 show() 调了 5 次，但 App 在后台超过十几秒后
     * MIUI 就把 Toast 拦掉了，屏幕上一个字都没有。
     * 高优先级渠道的通知会以横幅弹出，不受后台 Toast 限制。
     */
    private void notifyResult(String text) {
        try {
            android.content.Context ctx = web.getContext();
            android.app.NotificationManager nm =
                    (android.app.NotificationManager) ctx.getSystemService(
                            android.content.Context.NOTIFICATION_SERVICE);
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                android.app.NotificationChannel ch = new android.app.NotificationChannel(
                        LOC_RES_CH, "定位结果", android.app.NotificationManager.IMPORTANCE_HIGH);
                ch.setSound(null, null);          // 横幅但不吵
                ch.enableVibration(false);
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
            android.app.Notification.Builder b = (android.os.Build.VERSION.SDK_INT >= 26)
                    ? new android.app.Notification.Builder(ctx, LOC_RES_CH)
                    : new android.app.Notification.Builder(ctx);
            b.setSmallIcon(android.R.drawable.stat_notify_sync)
                    .setContentTitle(text)
                    .setAutoCancel(true)
                    .setOnlyAlertOnce(true)
                    .setShowWhen(false);
            if (android.os.Build.VERSION.SDK_INT >= 26) b.setTimeoutAfter(4500);
            nm.notify(LOC_RES_ID, b.build());
        } catch (Throwable e) {
            dbg("notifyResult 失败: " + e);
        }
    }

    private void endTickToast(final String result) {
        dbg("endTickToast 进入: " + result + " tickToast=" + (tickToast != null));
        notifyResult(result);
        try {
            if (tickTask != null) main.removeCallbacks(tickTask);
            tickTask = null;
            locResultShowing = true;
            final long t0 = System.currentTimeMillis();
            tickTask = new Runnable() {
                @Override public void run() {
                    try {
                        if (tickToast == null) {
                            tickToast = makeUiToast(result, android.widget.Toast.LENGTH_LONG);
                        }
                        tickToast.setText(result);
                        tickToast.show();
                    } catch (Throwable ignored) { }
                    dbg("  tick show ok, tickToast=" + (tickToast != null));
                    if (System.currentTimeMillis() - t0 < 3600) {
                        main.postDelayed(this, 900);
                    } else {
                        main.postDelayed(new Runnable() {
                            @Override public void run() { stopTickToast(); }
                        }, 1200);
                    }
                }
            };
            main.post(tickTask);
        } catch (Throwable e) {
            dbg("endTickToast 异常: " + e);
            toastLong(result);
        }
    }

    private void stopTickToast() {
        try {
            if (tickTask != null) main.removeCallbacks(tickTask);
            if (tickToast != null) tickToast.cancel();
        } catch (Throwable ignored) { }
        tickTask = null;
        tickToast = null;
        locResultShowing = false;
    }

    /**
     * 定位过程提示：用**通知**而不是 Toast。
     *
     * 🔴 Android 11+ 禁止后台应用弹 Toast —— 点定位后马上回桌面，App 进入后台，
     * 后台 Toast 就再也不显示了（实测确认）。改用通知，并用 setUsesChronometer(true)
     * 让系统自己走秒，比手动刷文字更稳、更省电。
     */
    // 🔴 渠道 id 带 v2：通知渠道的重要性创建后**不能修改**，
    //    旧渠道是 IMPORTANCE_DEFAULT，被 HyperOS 的 ranker_group 折叠进「更多通知」，
    //    用户完全看不到进度。要提权只能换新 id。
    private static final String LOC_CH = "app_manager_locate_v2";
    private static final int LOC_ID = 1002;
    private long locStartAt;
    private UiToast locToast;

    /** 屏幕底部的 Toast：比通知栏可靠得多（HyperOS 会把通知折叠进「更多通知」）。 */
    private void toastLoc(final String text) {
        try {
            final android.content.Context ctx = web.getContext();
            main.post(new Runnable() {
                @Override public void run() {
                    try {
                        // 先取消上一条，否则连续调用会排队，进度提示永远慢好几拍
                        if (locToast != null) locToast.cancel();
                        locToast = makeUiToast(text, android.widget.Toast.LENGTH_SHORT);
                        locToast.show();
                    } catch (Throwable ignored) { }
                }
            });
        } catch (Throwable ignored) { }
    }

    private void notifyLocate(String text, boolean chronometer) {
        toastLoc(text);
        try {
            android.content.Context ctx = web.getContext();
            android.app.NotificationManager nm =
                    (android.app.NotificationManager) ctx.getSystemService(
                            android.content.Context.NOTIFICATION_SERVICE);
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                android.app.NotificationChannel ch = new android.app.NotificationChannel(
                        LOC_CH, "定位提示", android.app.NotificationManager.IMPORTANCE_HIGH);
                ch.setShowBadge(false);
                // 提权到 HIGH 是为了不被折叠，但遍历时每页都会更新，不能真的响
                ch.setSound(null, null);
                ch.enableVibration(false);
                nm.createNotificationChannel(ch);
            }
            android.app.Notification.Builder b = (android.os.Build.VERSION.SDK_INT >= 26)
                    ? new android.app.Notification.Builder(ctx, LOC_CH)
                    : new android.app.Notification.Builder(ctx);
            b.setSmallIcon(android.R.drawable.stat_notify_sync)
                    .setContentTitle(text)
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                    .setGroup(null)          // 明确不参与系统自动分组（否则会被折叠成「更多通知」）
                    .setShowWhen(chronometer)
                    .setWhen(locStartAt)
                    .setUsesChronometer(chronometer);
            // 通知栏直接给一个「停止」按钮：滑动桌面这种操作前台还是桌面，检测不到，
            // 用户必须有个能按的开关
            try {
                android.content.Intent stop = new android.content.Intent(ACTION_STOP);
                stop.setPackage(ctx.getPackageName());
                int piFlags = android.app.PendingIntent.FLAG_UPDATE_CURRENT;
                if (android.os.Build.VERSION.SDK_INT >= 23) {
                    piFlags |= android.app.PendingIntent.FLAG_IMMUTABLE;
                }
                b.addAction(android.R.drawable.ic_menu_close_clear_cancel, "停止",
                        android.app.PendingIntent.getBroadcast(ctx, 1, stop, piFlags));
            } catch (Throwable ignored) { }
            nm.notify(LOC_ID, b.build());
        } catch (Throwable e) {
            try {
                java.io.FileWriter w = new java.io.FileWriter("/sdcard/mineapp_notif.log", true);
                w.write("notifyLocate 失败: " + e + "\n");
                w.close();
            } catch (Throwable ignored) { }
        }
    }

    private void startLocateNotice(String text) {
        locStartAt = System.currentTimeMillis();
        notifyLocate(text, true);
    }

    /** 结束：先把结果写进通知，2 秒后撤掉 */
    private void stopLocateNotice(String result) {
        try {
            android.content.Context ctx = web.getContext();
            final android.app.NotificationManager nm =
                    (android.app.NotificationManager) ctx.getSystemService(
                            android.content.Context.NOTIFICATION_SERVICE);
            if (result != null) {
                notifyLocate(result, false);
                main.postDelayed(new Runnable() {
                    @Override public void run() {
                        try { nm.cancel(LOC_ID); } catch (Throwable ignored) { }
                    }
                }, 2000);
            } else {
                nm.cancel(LOC_ID);
            }
        } catch (Throwable ignored) { }
    }

    /**
     * 批量同步 AOT 状态。
     *
     * 前端把「哪些包已 AOT」记在 localStorage（pkg@ver），pm clear / 重装后这份记录就没了，
     * 但设备上的编译结果还在 —— 于是界面全显示「未开启」，与实际不符。
     * 复用 AotKeeper 批量读取实际编译状态，
     * 前端据此把 status=speed 的包标成已开启。
     */
    @JavascriptInterface
    public void aotsync(int id, String arg) {
        dispatchHeavy(id, new Task() {
            @Override
            public String run() {
                try {
                    java.util.Map<String,String> states=AotKeeper.queryAllDexoptStatus(service);
                    return states==null?"{\"__err\":true}":new JSONObject(states).toString();
                } catch (Throwable e) {
                    android.util.Log.w("Bridge", "aotsync 失败: " + e);
                    return "{\"__err\":true}";
                }
            }
        });
    }

    /**
     * 跳到某个系统设置页。这两项 App 无法自动授予：
     *   通知 —— Android 13+ 要用户点「允许」，这里直接打开本应用的通知设置；
     *   自启动 —— MIUI 存在 com.miui.powerkeeper 私有库里，只能跳过去让用户手动开，
     *             顺带失败时退回应用详情页（那里也有自启动入口）。
     */
    @JavascriptInterface
    public void opensetting(int id, String arg) {
        dispatch(id, new Task() {
            @Override
            public String run() {
                try {
                    String pkg = web.getContext().getPackageName();
                    String cmd;
                    if ("deviceBattery".equals(arg)) {
                        return OriginPower.open(web.getContext())?"{\"ok\":true}":"{\"ok\":false}";
                    }
                    if ("shortcut".equals(arg)) {
                        boolean ok = ArchiveShortcut.openShortcutPermSettings(web.getContext());
                        return ok ? "{\"ok\":true}" : "{\"ok\":false}";
                    }
                    if ("power".equals(arg)) {
                        // 直达「电量详情」页（就是带省电策略四个单选项的那页）。
                        // 实测：PowerDetailActivity 必须带 --es package_name，否则自己 finish 掉退回桌面。
                        // 策略本身存在 com.miui.powerkeeper 私有库，shell 写不了，只能跳过去让用户点。
                        String out = service.shellLong("am start -n com.miui.securitycenter"
                                + "/com.miui.powercenter.legacypowerrank.PowerDetailActivity"
                                + " --es package_name " + pkg);
                        if (out == null || out.contains("Error")) {
                            service.shellLong("am start -a android.settings.APPLICATION_DETAILS_SETTINGS"
                                    + " -d package:" + pkg);
                        }
                        return "{\"ok\":true}";
                    }
                    if ("notif".equals(arg)) {
                        cmd = "am start -a android.settings.APP_NOTIFICATION_SETTINGS"
                            + " --es android.provider.extra.APP_PACKAGE " + pkg;
                    } else {
                        // 先试 MIUI 的自启动页；失败（有的 ROM 没这个 Activity）再退应用详情页。
                        // 不用 shell 的 || —— 交给 Java 判返回值更可靠，也便于打日志。
                        String out = service.shellLong("am start -n com.miui.securitycenter"
                                + "/com.miui.permcenter.autostart.AutoStartManagementActivity");
                        android.util.Log.i("Bridge", "autostart -> " + out);
                        if (out == null || out.contains("Error")) {
                            service.shellLong("am start -a android.settings.APPLICATION_DETAILS_SETTINGS"
                                    + " -d package:" + pkg);
                        }
                        return "{\"ok\":true}";
                    }
                    service.shellLong(cmd);
                    return "{\"ok\":true}";
                } catch (Throwable e) {
                    return "{\"ok\":false}";
                }
            }
        });
    }

    @JavascriptInterface
    public void battSettings(int id, String arg) {
        dispatch(id, new Task() {
            @Override
            public String run() {
                try {
                    android.content.Intent i =
                            new android.content.Intent("android.settings.DEVICE_INFO_SETTINGS");
                    i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                    web.getContext().startActivity(i);
                    return "{\"ok\":true}";
                } catch (Throwable e) {
                    return "{\"ok\":false}";
                }
            }
        });
    }

    @JavascriptInterface
    public void batterycal(int id, final String arg) {
        dispatch(id, new Task() {
            @Override public String run() {
                try { return service.calibrateBattery(arg).toString(); }
                catch (Throwable ignored) { return "{\"ok\":false}"; }
            }
        });
    }

    @JavascriptInterface
    public void design(int id, String arg) {
        int v = 0;
        try { v = Integer.parseInt(arg.trim()); } catch (Throwable ignored) { }
        final int mah = v;
        dispatch(id, new Task() {
            @Override
            public String run() {
                service.setDesignMah(mah);
                return "{\"ok\":true,\"design_mah\":" + mah + "}";
            }
        });
    }

    /**
     * 是否「全通道」版本：多通道版（.multi）和 6.0 起的统一版（.next）。
     *
     * 普通版只有 ADB 一条路；这两个版本还额外提供 Shizuku / Root 通道，
     * 界面上才会出现通道选择器与授权入口。
     *
     * 🔴 判断依据仍是**包名后缀**，不是编译期开关：build.sh 只改 applicationId，
     *    这里自动跟上。新增发行版本时记得同步这里（漏了不会崩，只是通道选择器消失）。
     */
    private boolean isMulti() {
        return BuildCfg.IS_MULTI;
    }

    /**
     * 读「执行通道」偏好，并归一化成 adb / root / shizuku 三选一。
     *
     * 4.0.1 起去掉了「自动」：它语义含糊（到底走哪条说不清），而且作为默认值
     * 容易让人以为「已经能用了」，实际什么都没发生。现在默认 ADB，
     * 想用 Shizuku / Root 自己选，界面上一眼就能看出当前走的是哪条。
     *
     * 老版本存下的 "auto"（以及任何未知值）一律按 ADB 处理。
     */
    private String execChannel() {
        String c = "adb";
        try {
            c = web.getContext().getSharedPreferences("app", 0)
                    .getString("execChannel", "adb");
        } catch (Throwable ignored) { }
        return ("root".equals(c) || "shizuku".equals(c) || "wifi".equals(c)) ? c : "adb";
    }

    /** 把「执行通道」偏好同步给各 Shell：Shizuku 与 Root 互斥，二者都不依赖 ADB */
    private void syncChannel() {
        try {
            String c = execChannel();
            ShizukuShell.enabled = isMulti() && "shizuku".equals(c);
            RootShell.enabled = isMulti() && "root".equals(c);
            // 本地 ADB 与无线 ADB 用的是同一套 AdbClient，区别只在 tlsMode
            android.content.Context ctx = web.getContext();
            if ("wifi".equals(c) && !service.isTlsMode()) {
                AdbService.enableWirelessMode(ctx);
            } else if ("adb".equals(c) && service.isTlsMode()) {
                AdbService.disableWireless(ctx);
            } else if ("shizuku".equals(c) && ShizukuShell.enabled) {
                AdbService.promoteFromShizukuAsync(ctx, false);
            }
        } catch (Throwable e) {
            ShizukuShell.enabled = false;
            RootShell.enabled = false;
        }
    }

    /** 常见 su 路径，存在即认为设备已 root（不实际执行 su，避免弹授权框） */
    private static boolean hasRootBinary() {
        return RootShell.available();
    }

    /**
     * 只在「首次安装并首次打开」时自动判定一次执行通道：
     * 有 Shizuku → Shizuku，有 root → Root，都没有 → ADB。
     *
     * 🔴 判据是偏好里「有没有这个键」，而不是值：
     *    - 用户手动选过 → 键存在，这里直接返回，绝不覆盖
     *    - 覆盖更新   → 键仍在，保持用户原来的选择
     *    - 卸载重装   → 数据清空，重新判定一次
     * 
     * 以前把默认值写死成 ADB，导致 Shizuku/root 用户装完还要自己去设置里找，
     * 属于「默认值没帮上忙」。
     */
    private void initChannelOnce() {
        try {
            android.content.SharedPreferences sp =
                    web.getContext().getSharedPreferences("app", 0);
            if (sp.contains("execChannel")) return;      // 判定过 / 用户选过，不再插手
            String c = "adb";
            // 冷启动瞬间 binder 可能还没送到，给它 600ms；毕竟只判这一次
            if (ShizukuShell.alive() || ShizukuShell.waitAlive(600)) c = "shizuku";
            else if (hasRootBinary()) c = "root";
            sp.edit().putString("execChannel", c).apply();
            android.util.Log.i("Bridge", "首次安装自动选择通道: " + c);
        } catch (Throwable ignored) { }
    }

    /** 申请 Shizuku 授权：Shizuku App 会弹「是否允许本应用使用 Shizuku」 */
    @JavascriptInterface
    public void shizukuask(int id, String arg) {
        dispatch(id, new Task() {
            @Override public String run() {
                JSONObject o = new JSONObject();
                try {
                    if (!isMulti()) {
                        o.put("ok", false); o.put("msg", "only-multi");
                        return o.toString();
                    }
                    if (!ShizukuShell.alive()) {
                        o.put("ok", false); o.put("msg", "not-running");
                        return o.toString();
                    }
                    // 用 usable 而不是 granted：撤销后 checkSelfPermission 仍可能回 GRANTED，
                    // 那样点「授权」会直接返回「已授权」，用户永远修不好。
                    if (ShizukuShell.usable()) {
                        AdbService.promoteFromShizukuAsync(web.getContext(), true);
                        o.put("ok", true); o.put("granted", true);
                        return o.toString();
                    }
                    requestShizukuPermission();
                    o.put("ok", true);
                    o.put("asked", true);
                } catch (Throwable e) {
                    try { o.put("ok", false); o.put("msg", String.valueOf(e)); } catch (Exception ignored) { }
                }
                return o.toString();
            }
        });
    }

    /** 真正去弹 Shizuku 授权框（调用前请自行确认 alive 且未授权） */
    private void requestShizukuPermission() {
        ShizukuShell.requestPermission(main, new Runnable() {
            @Override public void run() {
                if (web != null && web.getContext() != null) {
                    AdbService.promoteFromShizukuAsync(web.getContext(), true);
                }
            }
        });
    }

    /** 直接回结果，不排队（给毫秒级的偏好类接口用） */
    private void replyNow(final int id, final String json) {
        main.post(new Runnable() {
            @Override public void run() {
                try {
                    web.evaluateJavascript("window.__bridgeResult(" + id + ","
                            + JSONObject.quote(json) + ")", null);
                } catch (Throwable ignored) { }
            }
        });
    }

    /** 执行通道现状：root / shizuku / adb */
    @JavascriptInterface
    public void chanstate(int id, String arg) {
        // 🔴 这里不能走 dispatch：dispatch 是单线程池，list（要采 PSS，好几秒）
        //    排前面时，设置页的通道行会先空白一阵才冒出来（真实踩到过）。
        //    本接口只读 SharedPreferences，微秒级，直接同步做完再回调。
        JSONObject o = new JSONObject();
        try {
            o.put("ok", true);
            o.put("multi", isMulti());
            o.put("chan", execChannel());
            // 「已配对」= 本地有密钥 **且** 设备侧认它。只看密钥文件会在用户
            // 「清除配对的设备」后误报已配对（连接一直被拒），所以以 adb_pair_ok 为准。
            android.content.Context ctx = web.getContext();
            String live = service == null ? "" : service.liveTransport();
            o.put("transport", live);
            o.put("paired",AdbAutoRecover.hasPairKey(ctx));
            o.put("pairActive",AutoPair.busy());
            o.put("connected", "wifi".equals(live) || "adb".equals(live));
            o.put("wifiPort", ctx.getSharedPreferences("app", 0).getInt("wifi_port", 0));
        } catch (Exception ignored) { }
        replyNow(id, o.toString());
    }

    /** 选择执行通道。只影响走哪条 shell 路径，不影响 ADB/无障碍读取 */
    @JavascriptInterface
    public void setchan(final int id, String arg) {
        final String v = arg == null ? "" : arg.trim();
        dispatch(id, new Task() {
            public String run() { return selectChannel(v); }
        });
    }

    private String selectChannel(String v) {
        JSONObject o = new JSONObject();
        try {
            if (AutoPair.busy() || Thread.currentThread().isInterrupted()) return "{\"ok\":false}";
            String c = ("root".equals(v) || "shizuku".equals(v) || "wifi".equals(v)) ? v : "adb";
            // 经典版只有「ADB / 无线 ADB」两条通道，不允许落到 root/shizuku
            if (!isMulti() && ("root".equals(c) || "shizuku".equals(c))) c = "adb";
            if (!c.equals(execChannel())) SmartBoost.cancel();
            web.getContext().getSharedPreferences("app", 0)
                    .edit().putString("execChannel", c).commit();
            service.invalidatePackage(null);
            syncChannel();          // 立即生效，不用重启 App
            o.put("ok", true);
            o.put("chan", c);
            o.put("shizuku", ShizukuShell.granted());
        } catch (Exception ignored) { }
        return o.toString();
    }

    /** 立即尝试通过 WRITE_SECURE_SETTINGS + 无线配对密钥恢复本地 ADB 5555。
     *  走独立线程执行，避免等待用户点击系统「允许无线调试」弹窗期间阻塞 Bridge 单线程队列。 */
    @JavascriptInterface
    public void recoveradb(final int id, String arg) {
        final android.content.Context ctx = web.getContext().getApplicationContext();
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    boolean ok = AdbAutoRecover.recoverBlocking(ctx, "manual", true);
                    org.json.JSONObject o = AdbAutoRecover.stateJson(ctx, service);
                    try {
                        o.put("recovered", ok);
                    } catch (Exception ignored) { }
                    replyNow(id, o.toString());
                } catch (Throwable t) {
                    JSONObject err = new JSONObject();
                    try {
                        err.put("ok", false);
                        err.put("recovered", false);
                        err.put("msg", String.valueOf(t.getMessage()));
                    } catch (Exception ignored) { }
                    replyNow(id, err.toString());
                }
            }
        }, "bridge-recover-adb").start();
    }

    /** 在应用内重启手机（重启前会自动补授 WRITE_SECURE_SETTINGS）。 */
    @JavascriptInterface
    public void rebootdev(int id, String arg) {
        dispatch(id, new Task() {
            @Override public String run() {
                boolean ok = service != null && service.rebootDevice();
                return "{\"ok\":" + ok + "}";
            }
        });
    }

    /** Shizuku 状态：服务是否在跑、本应用是否已获授权。仅多通道版使用 */
    @JavascriptInterface
    public void shizukustate(int id, String arg) {
        // 同 chanstate：只查 binder 和权限，毫秒级，不跟列表抢单线程
        JSONObject o = new JSONObject();
        try {
            boolean alive = false, granted = false, usable = false;
            try {
                alive = ShizukuShell.alive();
                granted = ShizukuShell.granted();
                // 🔴 只看 granted 会误报：撤销后它仍可能返回 GRANTED。
                //    usable 才代表「真能起进程执行命令」，界面按它显示。
                usable = alive && ShizukuShell.usable();
            } catch (Throwable ignored) { }
            o.put("ok", true);
            o.put("alive", alive);
            o.put("granted", granted);
            o.put("usable", usable);
            o.put("multi", isMulti());
            o.put("chan", execChannel());
        } catch (Exception ignored) { }
        replyNow(id, o.toString());
    }


    /**
     * 主界面底部的实时内存 —— 由 KeepAliveService 主动推送，前端不轮询。
     *
     * KeepAliveService 每 3 秒查一次内存（通知栏本来就要查），刷新完顺手调
     * {@link #pushMem} 把同一份数据推给页面。
     * 这样「一条命令的结果」只算一次，通知和主界面同时更新，前端连定时器都不用挂。
     *
     * 用弱引用：Activity 被回收重建时不会拖住旧 WebView，新 Bridge 构造时会重新登记。
     */
    private static volatile java.lang.ref.WeakReference<WebView> LIVE_WEB = null;

    /**
     * App 是否在前台。后台时不再往 WebView 推内存 —— 界面根本看不见，
     * 推了只是白白唤醒 JS 引擎。通知栏不受影响，那是 Service 自己直接 notify 的。
     */
    static volatile boolean FOREGROUND = false;

    static void notifyRecovered() {
        notifyAdbState("window.__onAdbRecovered&&window.__onAdbRecovered()");
    }

    static void notifyTransportReady() {
        notifyAdbState("window.__onTransportReady&&window.__onTransportReady()");
    }

    private static void notifyAdbState(final String callback) {
        if (!FOREGROUND) return;
        final WebView w = (LIVE_WEB == null) ? null : LIVE_WEB.get();
        if (w == null) return;
        w.post(new Runnable() {
            @Override public void run() {
                try {
                    if (FOREGROUND && LIVE_WEB != null && LIVE_WEB.get()==w)
                        w.evaluateJavascript(callback, null);
                } catch (Throwable ignored) { }
            }
        });
    }

    static void pushMem(final long total, final long avail, final double pct) {
        if (!FOREGROUND) return;          // 后台：只更新通知栏，不推页面
        final WebView w = (LIVE_WEB == null) ? null : LIVE_WEB.get();
        if (w == null) return;
        w.post(new Runnable() {
            @Override public void run() {
                try {
                    w.evaluateJavascript("window.__onMem&&window.__onMem("
                            + total + "," + avail + "," + pct + ")", null);
                } catch (Throwable ignored) { }
            }
        });
    }

    static void pushPower(final double watts, final int currentMa, final int voltageMv,
                          final boolean charging, final boolean full, final int plugged, final double temp, final int factor) {
        if (!FOREGROUND) return;
        final WebView w = (LIVE_WEB == null) ? null : LIVE_WEB.get();
        if (w == null) return;
        w.post(new Runnable() {
            @Override public void run() {
                try {
                    w.evaluateJavascript("window.__onPower&&window.__onPower("
                            + watts + "," + currentMa + "," + voltageMv + ","
                            + (charging ? "true" : "false") + ","
                            + (full ? "true" : "false") + ","
                            + plugged + ","
                            + temp + "," + factor + ")", null);
                } catch (Throwable ignored) { }
            }
        });
    }

    /** 比较 "4.10" 与 "4.9"：按点分段转数字比，非数字尾巴直接忽略 */
    private static int cmpVer(String a, String b) {
        if (a == null) a = "";
        if (b == null) b = "";
        String[] pa = a.split("\\.");
        String[] pb = b.split("\\.");
        int n = Math.max(pa.length, pb.length);
        for (int i = 0; i < n; i++) {
            int x = numHead(i < pa.length ? pa[i] : "");
            int y = numHead(i < pb.length ? pb[i] : "");
            if (x != y) return x > y ? 1 : -1;
        }
        return 0;
    }

    /** 取字符串开头的数字："4beta" → 4，"9" → 9，无数字 → 0 */
    private static int numHead(String s) {
        int v = 0, i = 0;
        while (i < s.length() && Character.isDigit(s.charAt(i))) {
            v = v * 10 + (s.charAt(i) - '0');
            i++;
        }
        return v;
    }

    /**
     * 操作历史：返回 {ok, limit, items:[{t,p,a}]}。
     * 应用名不在这里返回 —— 前端已经有完整的应用列表，用它补比后端逐条查 shell 快得多。
     */
    @JavascriptInterface
    public void history(int id, String arg) {
        JSONObject o = new JSONObject();
        try {
            android.content.Context c = web.getContext();
            o.put("ok", true);
            o.put("limit", OpHistory.limit(c));
            o.put("items", new org.json.JSONArray(OpHistory.list(c)));
        } catch (Throwable e) {
            try { o.put("ok", false); } catch (Exception ignored) { }
        }
        replyNow(id, o.toString());
    }

    /** 设置保存条数（0 = 关闭，最大 10000） */
    @JavascriptInterface
    public void historylimit(int id, String arg) {
        int lim = OpHistory.limit(web.getContext());
        try {
            lim = OpHistory.setLimit(web.getContext(), Integer.parseInt(arg == null ? "" : arg.trim()));
        } catch (Throwable ignored) { }
        replyNow(id, "{\"ok\":true,\"limit\":" + lim + "}");
    }

    @JavascriptInterface
    public void historyclear(int id, String arg) {
        try { OpHistory.clear(web.getContext()); } catch (Throwable ignored) { }
        replyNow(id, "{\"ok\":true}");
    }

    /**
     * 已授权的第三方应用列表：{ok, items:[{pkg, valid}]}。
     * valid = 当前签名是否仍与授权时记录的一致（装了重打包的假货就会变 false）。
     */
    @JavascriptInterface
    public void relaylist(int id, String arg) {
        JSONObject o = new JSONObject();
        try {
            android.content.Context c = web.getContext();
            org.json.JSONObject req = RelayGrant.reqAll(c);
            org.json.JSONObject granted = RelayGrant.all(c);
            org.json.JSONArray arr = new org.json.JSONArray();
            java.util.HashSet<String> seen = new java.util.HashSet<String>();
            // 先列已授权的，再列只申请过还没批的
            java.util.Iterator<String> ig = granted.keys();
            while (ig.hasNext()) seen.add(ig.next());
            java.util.Iterator<String> ir = req.keys();
            while (ir.hasNext()) seen.add(ir.next());

            java.util.ArrayList<String> list = new java.util.ArrayList<String>(seen);
            java.util.Collections.sort(list);
            for (String p : list) {
                // 早期版本让 shell 也能申请，已经在名单里的顺手清掉
                if ("com.android.shell".equals(p) || p.equals(c.getPackageName())) {
                    RelayGrant.forgetRequest(c, p);
                    continue;
                }
                org.json.JSONObject e = new org.json.JSONObject();
                e.put("pkg", p);
                e.put("granted", RelayGrant.allowed(c, p));
                e.put("label", labelOf(c, p));
                arr.put(e);
            }
            o.put("ok", true);
            o.put("items", arr);
        } catch (Throwable e) {
            try { o.put("ok", false); } catch (Exception ignored) { }
        }
        replyNow(id, o.toString());
    }

    /** 应用名；已卸载就退回包名 */
    private static String labelOf(android.content.Context c, String pkg) {
        try {
            android.content.pm.ApplicationInfo ai =
                    c.getPackageManager().getApplicationInfo(pkg, 0);
            CharSequence lb = c.getPackageManager().getApplicationLabel(ai);
            return lb == null ? pkg : lb.toString();
        } catch (Throwable e) {
            return pkg;
        }
    }

    private static final String LOCAL_APK_TMP = "/data/local/tmp/mineapp_local_install.apk";
    private static final java.util.concurrent.atomic.AtomicBoolean LOCAL_APK_BUSY =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private final ExecutorService localInstallExec = Executors.newSingleThreadExecutor();

    static boolean isLocalApkInstalling() {
        return LOCAL_APK_BUSY.get();
    }

    private MainActivity hostActivity() {
        android.content.Context ctx = web == null ? null : web.getContext();
        while (ctx instanceof android.content.ContextWrapper) {
            if (ctx instanceof MainActivity) return (MainActivity) ctx;
            ctx = ((android.content.ContextWrapper) ctx).getBaseContext();
        }
        return (ctx instanceof MainActivity) ? (MainActivity) ctx : null;
    }

    private void pushApkInstall(final JSONObject payload) {
        if (payload == null) return;
        final WebView w = (LIVE_WEB != null && LIVE_WEB.get() != null) ? LIVE_WEB.get() : web;
        if (w == null) return;
        final String quoted = JSONObject.quote(payload.toString());
        main.post(new Runnable() {
            @Override public void run() {
                try {
                    w.evaluateJavascript(
                            "window.__onApkInstall&&window.__onApkInstall(JSON.parse(" + quoted + "))",
                            null);
                } catch (Throwable ignored) { }
            }
        });
    }

    /** 打开系统文件选择器，选取本机 .apk / .apk.1 后通过 ADB / Shell 命令直接安装。 */
    @JavascriptInterface
    public void pickapk(final int id, final String arg) {
        if (LOCAL_APK_BUSY.get()) {
            replyNow(id, "{\"ok\":false,\"err\":\"busy\"}");
            return;
        }
        localInstallExec.execute(new Runnable() {
            @Override public void run() {
                JSONObject o = new JSONObject();
                try {
                    String st = service.state();
                    if (!"ok".equals(st)) {
                        o.put("ok", false);
                        o.put("err", "unauthorized".equals(st) ? "unauthorized" : "offline");
                        o.put("state", st);
                        replyNow(id, o.toString());
                        return;
                    }
                    final MainActivity act = hostActivity();
                    if (act == null || act.isFinishing()) {
                        o.put("ok", false);
                        o.put("err", "no_activity");
                        replyNow(id, o.toString());
                        return;
                    }
                    main.post(new Runnable() {
                        @Override public void run() {
                            JSONObject r = new JSONObject();
                            try {
                                boolean opened = act.openApkPicker();
                                r.put("ok", opened);
                                if (opened) r.put("picking", true);
                                else r.put("err", "no_picker");
                            } catch (Throwable e) {
                                try {
                                    r.put("ok", false);
                                    r.put("err", "no_picker");
                                } catch (Exception ignored) { }
                            }
                            replyNow(id, r.toString());
                        }
                    });
                } catch (Throwable e) {
                    try {
                        o.put("ok", false);
                        o.put("err", "error");
                        o.put("msg", String.valueOf(e.getMessage()));
                    } catch (Exception ignored) { }
                    replyNow(id, o.toString());
                }
            }
        });
    }

    /** 接收 MainActivity.onActivityResult 选中的文件 Uri，在独立线程完成校验与 ADB 安装。 */
    void onApkPicked(final android.net.Uri uri) {
        if (uri == null) {
            JSONObject c = new JSONObject();
            try { c.put("phase", "cancelled"); } catch (Exception ignored) { }
            pushApkInstall(c);
            return;
        }
        if (!LOCAL_APK_BUSY.compareAndSet(false, true)) {
            JSONObject b = new JSONObject();
            try { b.put("phase", "fail"); b.put("err", "busy"); } catch (Exception ignored) { }
            pushApkInstall(b);
            return;
        }
        localInstallExec.execute(new Runnable() {
            @Override public void run() {
                runLocalApkInstall(uri);
            }
        });
    }

    private static long queryFileSize(android.content.Context ctx, android.net.Uri uri) {
        android.database.Cursor c = null;
        try {
            c = ctx.getContentResolver().query(uri,
                    new String[]{android.provider.OpenableColumns.SIZE},
                    null, null, null);
            if (c != null && c.moveToFirst() && !c.isNull(0)) {
                return c.getLong(0);
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) try { c.close(); } catch (Throwable ignored) { }
        }
        return -1L;
    }

    private static boolean isSupportedApkName(String name) {
        if (name == null || name.isEmpty()) return true;
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".apk") || lower.endsWith(".apk.1");
    }

    private static String classifyPmInstallError(String raw) {
        if (raw == null || raw.trim().isEmpty()) return "timeout";
        if (raw.contains("INSTALL_FAILED_USER_RESTRICTED")) return "restricted";
        if (raw.contains("INSTALL_FAILED_VERSION_DOWNGRADE")) return "downgrade";
        if (raw.contains("INSTALL_FAILED_UPDATE_INCOMPATIBLE")
                || raw.contains("INSTALL_PARSE_FAILED_INCONSISTENT_CERTIFICATES")) return "incompatible";
        if (raw.contains("INSTALL_FAILED_NO_MATCHING_ABIS")) return "abi";
        if (raw.contains("INSTALL_FAILED_INSUFFICIENT_STORAGE")) return "storage";
        if (raw.contains("INSTALL_FAILED_OLDER_SDK")
                || raw.contains("INSTALL_FAILED_NEWER_SDK")
                || raw.contains("INSTALL_FAILED_DEPRECATED_SDK_VERSION")) return "sdk";
        if (raw.contains("INSTALL_FAILED_TEST_ONLY")) return "test_only";
        if (raw.contains("INSTALL_PARSE_FAILED_")
                || raw.contains("INSTALL_FAILED_INVALID_APK")) return "invalid_apk";
        if (raw.contains("SecurityException") || raw.contains("Permission Denial")) return "denied";
        return "pm_fail";
    }

    private static String extractPmFailureToken(String raw) {
        if (raw == null) return "";
        String t = raw.trim();
        int idx = t.indexOf("Failure [");
        if (idx >= 0) {
            int end = t.indexOf(']', idx);
            if (end > idx) return t.substring(idx, Math.min(t.length(), end + 1));
        }
        if (t.length() > 180) t = t.substring(0, 180) + "…";
        return t;
    }

    private void runLocalApkInstall(android.net.Uri uri) {
        java.io.File staged = null;
        boolean copiedToTmp = false;
        boolean selfUpgrade = false;
        String displayName = "";
        String pkgName = "";
        String appLabel = "";
        String verName = "";
        long totalBytes = 0L;
        try {
            android.content.Context ctx = web == null ? null : web.getContext();
            if (ctx == null) {
                emitApkFail("no_context", "", "", "", "", "", 0L);
                return;
            }
            displayName = BackupStore.queryDisplayName(ctx, uri);
            long expectedSize = queryFileSize(ctx, uri);
            if (!isSupportedApkName(displayName)) {
                emitApkFail("bad_ext", displayName, "", "", "", "", Math.max(0L, expectedSize));
                return;
            }

            // 1) 阶段一：流式拷贝到应用外部目录并校验 ZIP 头与 AndroidManifest.xml
            emitApkPhase("reading", displayName, "", "", "", Math.max(0L, expectedSize));
            java.io.File dir = ctx.getExternalFilesDir(null);
            if (dir == null) dir = ctx.getExternalCacheDir();
            if (dir == null) {
                emitApkFail("storage_unavail", displayName, "", "", "", "", 0L);
                return;
            }
            if (!dir.exists()) dir.mkdirs();
            staged = new java.io.File(dir, "local_install.apk");
            if (staged.exists()) staged.delete();

            java.io.InputStream in = null;
            java.io.FileOutputStream out = null;
            try {
                in = ctx.getContentResolver().openInputStream(uri);
                if (in == null) {
                    emitApkFail("read_fail", displayName, "", "", "", "", 0L);
                    return;
                }
                out = new java.io.FileOutputStream(staged);
                byte[] buf = new byte[65536];
                byte[] hdr = new byte[4];
                int hdrLen = 0;
                int r;
                while ((r = in.read(buf)) > 0) {
                    if (hdrLen < 4) {
                        int take = Math.min(4 - hdrLen, r);
                        System.arraycopy(buf, 0, hdr, hdrLen, take);
                        hdrLen += take;
                        if (hdrLen == 4
                                && !(hdr[0] == 0x50 && hdr[1] == 0x4B
                                     && hdr[2] == 0x03 && hdr[3] == 0x04)) {
                            emitApkFail("not_apk", displayName, "", "", "", "", 0L);
                            return;
                        }
                    }
                    out.write(buf, 0, r);
                    totalBytes += r;
                }
                out.flush();
            } finally {
                if (out != null) try { out.close(); } catch (Throwable ignored) { }
                if (in != null) try { in.close(); } catch (Throwable ignored) { }
            }

            if (totalBytes < 64) {
                emitApkFail("not_apk", displayName, "", "", "", "", totalBytes);
                return;
            }

            // 验证安装包内存在 AndroidManifest.xml，提前拦截普通 zip / 损坏文件
            java.util.zip.ZipFile zf = null;
            try {
                zf = new java.util.zip.ZipFile(staged);
                if (zf.getEntry("AndroidManifest.xml") == null) {
                    emitApkFail("not_apk", displayName, "", "", "", "", totalBytes);
                    return;
                }
            } catch (Throwable ze) {
                emitApkFail("not_apk", displayName, "", "", "", "", totalBytes);
                return;
            } finally {
                if (zf != null) try { zf.close(); } catch (Throwable ignored) { }
            }

            // 尽力解析包名 / 应用名 / 版本号用于展示（解析失败不阻断 pm install）
            try {
                android.content.pm.PackageManager pm = ctx.getPackageManager();
                android.content.pm.PackageInfo pi =
                        pm.getPackageArchiveInfo(staged.getAbsolutePath(), 0);
                if (pi != null) {
                    pkgName = pi.packageName == null ? "" : pi.packageName;
                    verName = pi.versionName == null ? "" : pi.versionName;
                    if (pi.applicationInfo != null) {
                        pi.applicationInfo.sourceDir = staged.getAbsolutePath();
                        pi.applicationInfo.publicSourceDir = staged.getAbsolutePath();
                        CharSequence lb = pm.getApplicationLabel(pi.applicationInfo);
                        if (lb != null) appLabel = lb.toString();
                    }
                }
            } catch (Throwable ignored) { }

            selfUpgrade = !pkgName.isEmpty() && pkgName.equals(ctx.getPackageName());

            // 2) 阶段二：拷贝至 /data/local/tmp/mineapp_local_install.apk（强制 .apk 后缀兼容 .apk.1）
            emitApkPhase("installing", displayName, appLabel, pkgName, verName, totalBytes);
            String st = service.state();
            if (!"ok".equals(st)) {
                emitApkFail("unauthorized".equals(st) ? "unauthorized" : "offline",
                        displayName, appLabel, pkgName, verName, "", totalBytes);
                return;
            }

            String stagedPath = staged.getAbsolutePath();
            String cpCmd = "cp '" + stagedPath.replace("'", "'\\''") + "' " + LOCAL_APK_TMP
                    + " 2>&1 && echo __CP_OK__";
            String cpRes = service.shellOrThrow(cpCmd, 60000);
            if (cpRes == null || !cpRes.contains("__CP_OK__")) {
                emitApkFail("stage_fail", displayName, appLabel, pkgName, verName,
                        extractPmFailureToken(cpRes), totalBytes);
                return;
            }
            copiedToTmp = true;
            // 拷贝进 /data/local/tmp 后立即释放外部副本，避免大 APK 安装期双倍占空间
            try { staged.delete(); } catch (Throwable ignored) { }

            // 3) 阶段三：执行 pm install -r（不带 -g，避免 HyperOS 4 shell UID 2000 报权限异常）
            String res;
            if (selfUpgrade) {
                String myPkg = ctx.getPackageName();
                String relaunch = "(setsid sh -c '"
                        + "for i in $(seq 1 150); do "
                        + "pidof " + myPkg + " >/dev/null 2>&1 || break; "
                        + "sleep 0.1; done; "
                        + "for i in $(seq 1 20); do "
                        + "am start --activity-single-top -n " + myPkg + "/" + MAIN_ACT_CLASS + " >/dev/null 2>&1; "
                        + "sleep 0.3; "
                        + "dumpsys activity activities 2>/dev/null | grep -q \"topResumedActivity.*" + myPkg + "\" && exit 0; "
                        + "sleep 0.2; done' >/dev/null 2>&1 &)";
                res = service.shellOrThrow(relaunch
                        + " ; pm install -r " + LOCAL_APK_TMP + " 2>&1"
                        + " ; rm -f " + LOCAL_APK_TMP, INSTALL_TIMEOUT);
                copiedToTmp = false;
            } else {
                res = service.shellOrThrow("pm install -r " + LOCAL_APK_TMP + " 2>&1", INSTALL_TIMEOUT);
                // Android 14+ 遇到老旧 targetSdk (<23) 安装包被系统拦截时自动带绕过参数重试一次
                if (android.os.Build.VERSION.SDK_INT >= 34
                        && res != null
                        && res.contains("INSTALL_FAILED_DEPRECATED_SDK_VERSION")) {
                    res = service.shellOrThrow(
                            "pm install -r --bypass-low-target-sdk-block " + LOCAL_APK_TMP + " 2>&1",
                            INSTALL_TIMEOUT);
                }
            }

            boolean ok = res != null && res.contains("Success") && !res.contains("Failure");
            if (ok) {
                JSONObject done = new JSONObject();
                done.put("phase", "done");
                done.put("ok", true);
                done.put("file", displayName);
                done.put("label", appLabel);
                done.put("pkg", pkgName);
                done.put("ver", verName);
                done.put("bytes", totalBytes);
                done.put("self", selfUpgrade);
                pushApkInstall(done);
            } else {
                String errCode = classifyPmInstallError(res);
                emitApkFail(errCode, displayName, appLabel, pkgName, verName,
                        extractPmFailureToken(res), totalBytes);
            }
        } catch (AdbClient.AuthPendingException e) {
            emitApkFail("unauthorized", displayName, appLabel, pkgName, verName, "", totalBytes);
        } catch (java.net.SocketTimeoutException e) {
            emitApkFail("timeout", displayName, appLabel, pkgName, verName, "", totalBytes);
        } catch (Throwable e) {
            android.util.Log.w("Bridge", "本机 APK 安装异常: " + e, e);
            emitApkFail("error", displayName, appLabel, pkgName, verName,
                    String.valueOf(e.getMessage()), totalBytes);
        } finally {
            if (staged != null && staged.exists()) {
                try { staged.delete(); } catch (Throwable ignored) { }
            }
            if (copiedToTmp) {
                try { service.shellQuick("rm -f " + LOCAL_APK_TMP, 10000); } catch (Throwable ignored) { }
            }
            LOCAL_APK_BUSY.set(false);
        }
    }

    private void emitApkPhase(String phase, String file, String label, String pkg, String ver, long bytes) {
        try {
            JSONObject o = new JSONObject();
            o.put("phase", phase);
            o.put("file", file == null ? "" : file);
            o.put("label", label == null ? "" : label);
            o.put("pkg", pkg == null ? "" : pkg);
            o.put("ver", ver == null ? "" : ver);
            o.put("bytes", bytes);
            pushApkInstall(o);
        } catch (Exception ignored) { }
    }

    private void emitApkFail(String err, String file, String label, String pkg, String ver,
                             String detail, long bytes) {
        try {
            JSONObject o = new JSONObject();
            o.put("phase", "fail");
            o.put("ok", false);
            o.put("err", err == null ? "error" : err);
            o.put("file", file == null ? "" : file);
            o.put("label", label == null ? "" : label);
            o.put("pkg", pkg == null ? "" : pkg);
            o.put("ver", ver == null ? "" : ver);
            o.put("detail", detail == null ? "" : detail);
            o.put("bytes", bytes);
            pushApkInstall(o);
        } catch (Exception ignored) { }
    }

    /** 授权 / 取消授权，arg = "包名|1" 或 "包名|0" */
    @JavascriptInterface
    public void relayset(int id, String arg) {
        JSONObject o = new JSONObject();
        try {
            String a = arg == null ? "" : arg;
            int bar = a.lastIndexOf('|');
            String pkg = bar < 0 ? a.trim() : a.substring(0, bar).trim();
            boolean on = bar >= 0 && "1".equals(a.substring(bar + 1).trim());
            android.content.Context c = web.getContext();
            boolean ok;
            if (on) {
                ok = RelayGrant.grant(c, pkg);
            } else {
                RelayGrant.revoke(c, pkg);
                // 一并移出申请名单：取消后它就从列表里消失，想再来一次得重新申请，
                // 免得列表里一直挂着一条「撤销过的」让人以为还有效
                RelayGrant.forgetRequest(c, pkg);
                ok = true;
            }
            o.put("ok", ok);
            o.put("pkg", pkg);
            o.put("granted", on && ok);
            // 授权失败最常见的原因是「读不到签名」：应用已卸载但残留、
            // 或者是模块/APEX 包。给前端一个可区分的标记，别只报一句「失败」。
            if (!ok) o.put("err", "nosig");
        } catch (Throwable e) {
            try { o.put("ok", false); } catch (Exception ignored) { }
        }
        replyNow(id, o.toString());
    }

    /**
     * 免责声明的「已同意」标记。
     *
     * 前端原来只存 localStorage —— 而 WebView 的存储会被系统在存储紧张时清掉，
     * 用户过段时间打开就被再弹一次（实测被反馈）。这里额外存一份 SharedPreferences，
     * 那是 App 私有数据，不受 WebView 清理影响。
     */
    /** 某个应用的进程明细（PID / 子进程名 / CPU 时间 / 内存 / oom），供列表展开用。 */
    @JavascriptInterface
    public void procs(int id, String arg) {
        String r;
        try {
            r = service.procsJson(arg == null ? "" : arg.trim());
        } catch (Throwable e) {
            r = "{\"ok\":false,\"msg\":\"" + e + "\"}";
        }
        replyNow(id, r);
    }

    @JavascriptInterface
    public void riskok(int id, String arg) {
        boolean ok = false;
        try {
            ok = web.getContext().getSharedPreferences("app", 0)
                    .getBoolean("risk_ok", false);
        } catch (Throwable ignored) { }
        replyNow(id, "{\"ok\":" + ok + "}");
    }

    @JavascriptInterface
    public void riskagree(int id, String arg) {
        try {
            web.getContext().getSharedPreferences("app", 0).edit()
                    .putBoolean("risk_ok", true).apply();
        } catch (Throwable ignored) { }
        replyNow(id, "{\"ok\":true}");
    }

    /**
     * 用户手动点了刷新 → 让常驻服务立刻补一次全量（电池健康 / 归档 / 限制），
     * 不用等 3 分钟的定时周期。
     */
    @JavascriptInterface
    public void refreshstat(int id, String arg) {
        boolean ok = true;
        try {
            KeepAliveService.requestRefreshNow();
        } catch (Throwable e) {
            ok = false;
        }
        replyNow(id, "{\"ok\":" + ok + "}");
    }

    /**
     * 主题明暗同步：前端 applyTheme() 决定 html.dark 之后，把结果告诉系统，
     * 让状态栏/手势条的图标跟着翻色。
     *
     * 🔴 不做这一步，深色界面顶上会一直顶一条浅色状态栏（两个版本都有）。
     * 必须在主线程改 WindowInsetsController，所以走 main.post。
     */
    /** 同步返回当前系统是否处于深色模式（直读 Configuration.uiMode，绕开澎湃 OS 等 ROM 的 WebView prefers-color-scheme 失效问题）。 */
    @JavascriptInterface
    public int sysnight() {
        return MainActivity.isSystemNight(web == null ? null : web.getContext()) ? 1 : 0;
    }

    @JavascriptInterface
    public void setnight(final int id, String arg) {
        final boolean dark = "1".equals(arg) || "dark".equals(arg);
        main.post(new Runnable() {
            @Override public void run() {
                boolean ok = true;
                try {
                    android.content.Context c = web.getContext();
                    // WebView 自己的底色也要跟着换：深色下过度滚动露出的那一条不能是白的
                    try {
                        web.setBackgroundColor(dark ? 0xFF141413 : 0xFFFAF9F6);
                    } catch (Throwable ignored) { }
                    if (c instanceof android.app.Activity) {
                        MainActivity.applyBarAppearance(
                                ((android.app.Activity) c).getWindow(), dark);
                    } else {
                        ok = false;
                    }
                } catch (Throwable e) {
                    ok = false;
                }
                try {
                    web.evaluateJavascript("window.__bridgeResult(" + id + ","
                            + JSONObject.quote("{\"ok\":" + ok + "}") + ")", null);
                } catch (Throwable ignored) { }
            }
        });
    }

    /** 轻量查询无障碍状态：系统已配置 / 服务已连接。 */
    @JavascriptInterface
    public void a11ystate(int id, String arg) {
        JSONObject o = new JSONObject();
        try {
            android.content.Context ctx = web.getContext();
            boolean enabled = A11yService.configured(ctx);
            boolean ready = A11yService.ready();
            boolean keep = A11yService.isKeepEnabled(ctx);
            o.put("ok", true);
            o.put("enabled", enabled);
            o.put("ready", ready);
            o.put("keep", keep);
            android.util.Log.i("Bridge", "a11ystate enabled=" + enabled + " ready=" + ready + " keep=" + keep);
        } catch (Throwable t) {
            try {
                o.put("ok", false);
                o.put("enabled", false);
                o.put("ready", false);
            } catch (Exception ignored) { }
        }
        replyNow(id, o.toString());
    }

    /** 切换「保持无障碍」开关（默认开）：关闭后永不自动写入无障碍设置，需要时每次提醒手动授权。 */
    @JavascriptInterface
    public void a11ykeep(final int id, final String arg) {
        final boolean on = "1".equals(arg);
        android.content.Context ctx = web == null ? null : web.getContext();
        A11yService.setKeepEnabled(ctx, on);
        if (on && !A11yService.ready()) {
            A11yService.markUsed(ctx);
            new Thread(new Runnable() {
                @Override public void run() { fixA11y(2500); }
            }, "a11y-keep-on").start();
        }
        JSONObject o = new JSONObject();
        try {
            o.put("ok", true);
            o.put("on", on);
        } catch (Throwable ignored) { }
        replyNow(id, o.toString());
    }

    /** 用户显式点击「用 ADB 授权无障碍」后，通过当前调试通道单次授予并绑定无障碍服务。 */
    @JavascriptInterface
    public void a11ygrant(final int id, String arg) {
        new Thread(new Runnable() {
            @Override public void run() {
                JSONObject o = new JSONObject();
                boolean adbReady = service != null && "ok".equals(service.state());
                boolean ready = false;
                try {
                    if (adbReady) {
                        android.content.Context ctx = web == null ? null : web.getContext();
                        if (ctx != null) A11yService.markUsed(ctx);
                        ready = fixA11y(2500, true);
                    }
                    o.put("ok", ready);
                    o.put("ready", ready);
                    o.put("adbOk", adbReady);
                } catch (Throwable t) {
                    try {
                        o.put("ok", false);
                        o.put("ready", false);
                        o.put("adbOk", adbReady);
                    } catch (Exception ignored) { }
                }
                replyNow(id, o.toString());
            }
        }, "a11y-grant").start();
    }

    @JavascriptInterface
    public void policysettings(final int id,final String pkg){
        main.post(new Runnable(){
            @Override public void run(){
                boolean opened=false;
                try{
                    android.content.Context c=web.getContext();
                    if(RestrictionPolicy.valid(pkg)&&!pkg.equals(c.getPackageName())){
                        // Android Settings can resolve disabled apps hidden from our package query.
                        android.content.Intent it=new android.content.Intent(
                            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            android.net.Uri.fromParts("package",pkg,null));
                        if(!(c instanceof android.app.Activity))it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                        c.startActivity(it);
                        opened=true;
                    }
                }catch(Exception ignored){}
                replyNow(id,opened?"{\"ok\":true}":"{\"ok\":false}");
            }
        });
    }

    /** 直达本应用系统「应用信息」页，供 Android 13–15+ 用户解锁「允许受限设置」（无需 ADB）。 */
    @JavascriptInterface
    public void appinfo(int id, String arg) {
        main.post(new Runnable() {
            @Override public void run() {
                android.content.Context ctx = web.getContext();
                try {
                    android.content.Intent it = new android.content.Intent(
                            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            android.net.Uri.parse("package:" + ctx.getPackageName()));
                    if (!(ctx instanceof android.app.Activity)) {
                        it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                    }
                    ctx.startActivity(it);
                } catch (Throwable e) {
                    dbg("打开应用信息失败: " + e);
                }
            }
        });
        replyNow(id, "{\"ok\":true}");
    }

    /** 跳到系统的无障碍设置页，让用户手动开启本服务。 */
    @JavascriptInterface
    public void a11ysettings(int id, String arg) {
        main.post(new Runnable() {
            @Override public void run() {
                android.content.Context ctx = web.getContext();
                // 类名固定写全限定：多通道版包名被 rename 过，组件名仍是 com.henry.appmanager.*
                android.content.ComponentName cn = new android.content.ComponentName(
                        ctx.getPackageName(), "com.henry.appmanager.MineAppAccessibilityService");
                // 优先直达「已下载的应用 → MineApp无障碍」这一页，失败再退回总列表
                try {
                    android.content.Intent it = new android.content.Intent(
                            "android.settings.ACCESSIBILITY_DETAILS_SETTINGS");
                    it.putExtra(android.content.Intent.EXTRA_COMPONENT_NAME, cn);
                    if (!(ctx instanceof android.app.Activity)) {
                        it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                    }
                    ctx.startActivity(it);
                    dbg("无障碍设置：已跳到本服务详情页");
                    return;
                } catch (Throwable ignored) {
                    dbg("本服务详情页不可用，退回无障碍总列表");
                }
                try {
                    android.content.Intent it = new android.content.Intent(
                            android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS);
                    if (!(ctx instanceof android.app.Activity)) {
                        it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                    }
                    ctx.startActivity(it);
                } catch (Throwable e) {
                    dbg("打开无障碍设置失败: " + e);
                }
            }
        });
    }

    /** 跳到系统 WLAN 设置页，引导连接任意外部 WLAN 或无外网热点。 */
    @JavascriptInterface
    public void wifisettings(int id, String arg) {
        main.post(new Runnable() {
            @Override public void run() {
                android.content.Context ctx = web.getContext();
                try {
                    android.content.Intent it = new android.content.Intent(
                            android.provider.Settings.ACTION_WIFI_SETTINGS);
                    if (!(ctx instanceof android.app.Activity)) {
                        it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                    }
                    ctx.startActivity(it);
                } catch (Throwable e) {
                    dbg("打开 WLAN 设置失败: " + e);
                }
            }
        });
        replyNow(id, "{\"ok\":true}");
    }

    /**
     * 设置页公告区：读仓库里的 docs/NOTICE.md。
     *
     * 规则：
     *  - 24 小时内只请求一次（SharedPreferences 缓存 text + ts）；
     *  - 文档通常只有一句紧急通知，取第一行非空文本，最多 200 字；
     *  - 失败或为空时前端回退到默认文案（反馈 QQ 群）；
     *  - 只做 GET，不上传任何东西。
     */
    @JavascriptInterface
    public void notice(int id, String arg) {
        dispatchNet(id, new Task() {
            @Override
            public String run() {
                JSONObject o = new JSONObject();
                try {
                    android.content.SharedPreferences sp = web.getContext()
                            .getSharedPreferences("app", 0);
                    long ts = sp.getLong("notice_ts", 0);
                    String cached = sp.getString("notice_text", "");
                    long now = System.currentTimeMillis();
                    if (now - ts < 24L * 3600L * 1000L) {
                        o.put("ok", true);
                        o.put("text", cached);
                        o.put("cached", true);
                        return o.toString();
                    }
                    java.net.HttpURLConnection c = null;
                    try {
                        // 中英文各一份公告：中文版读 NOTICE.md，其余读 NOTICE.en.md
                        boolean zhNotice = java.util.Locale.getDefault()
                                .getLanguage().startsWith("zh");
                        java.net.URL u = new java.net.URL(
                                "https://raw.githubusercontent.com/henry-97/MineApp/main/docs/"
                                + (zhNotice ? "NOTICE.md" : "NOTICE.en.md"));
                        c = (java.net.HttpURLConnection) u.openConnection();
                        c.setConnectTimeout(10000);
                        c.setReadTimeout(10000);
                        c.setRequestProperty("User-Agent", "MineApp");
                        int code = c.getResponseCode();
                        if (code == 200) {
                            java.io.InputStream in = c.getInputStream();
                            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                            byte[] buf = new byte[4096];
                            int n;
                            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                            in.close();
                            String text = new String(bos.toByteArray(), "UTF-8").trim();
                            int nl = text.indexOf('\n');
                            if (nl > 0) text = text.substring(0, nl).trim();
                            if (text.length() > 200) text = text.substring(0, 200);
                            sp.edit().putString("notice_text", text)
                                    .putLong("notice_ts", now).apply();
                            o.put("ok", true);
                            o.put("text", text);
                            o.put("cached", false);
                            return o.toString();
                        }
                    } finally {
                        if (c != null) c.disconnect();
                    }
                    o.put("ok", false);
                    o.put("text", cached);
                    return o.toString();
                } catch (Throwable t) {
                    // JSONObject.put 会抛受检的 JSONException，catch 块里必须再兜一层
                    try {
                        o.put("ok", false);
                        o.put("error", String.valueOf(t));
                        return o.toString();
                    } catch (Throwable ignored) {
                        return "{\"ok\":false}";
                    }
                }
            }
        });
    }

    private static final String SITE_BASE = "https://www.mineapp.download/";
    private static final String SITE_LATEST_URL = "https://www.mineapp.download/latest.json";
    private static final String GITHUB_RELEASES_URL =
            "https://api.github.com/repos/henry-97/MineApp/releases?per_page=30";

    /**
     * GitHub 优先检查更新；GitHub API/资产不可用时才回退官网 latest.json。
     * 返回的 site_apk 只用于下载失败后的第二通道，不会改变 GitHub 首选顺序。
     */
    private static JSONObject queryGithubUpdate(boolean multi) throws Exception {
        String text = readHttpText(GITHUB_RELEASES_URL, "application/vnd.github+json", 2 * 1024 * 1024);
        JSONArray arr = new JSONArray(text);
        JSONObject latest=null,asset=null;
        String latestVer="";
        for(int i=0;i<arr.length();i++){
            JSONObject row=arr.optJSONObject(i);
            if(row==null||row.optBoolean("draft")||(!multi&&row.optBoolean("prerelease")))continue;
            String ver=verOfTag(row.optString("tag_name",""));
            if(ver.isEmpty()||cmpVer(ver,latestVer)<=0)continue;
            JSONObject candidate=editionAsset(row.optJSONArray("assets"),multi);
            if(candidate!=null){latest=row;latestVer=ver;asset=candidate;}
        }
        if(asset==null)return null;
        String apk=asset.optString("browser_download_url","");
        long size=asset.optLong("size",0L);
        JSONObject out = new JSONObject();
        out.put("found", true);
        out.put("ver", latestVer);
        out.put("tag", latest.optString("tag_name", ""));
        out.put("apk", apk);
        out.put("size", size);
        out.put("url", latest.optString("html_url", SITE_BASE));
        out.put("name", latest.optString("name", "MineApp " + latestVer));
        return out;
    }

    private static JSONObject querySiteUpdate(boolean multi) throws Exception {
        String text = readHttpText(SITE_LATEST_URL, "application/json", 128 * 1024);
        JSONObject root = new JSONObject(text);
        JSONObject ed = root.optJSONObject(multi ? "multi" : "main");
        String ver = ed != null
                ? ed.optString("version", root.optString("version", "")).trim()
                : root.optString("version", "").trim();
        String apk = ed != null ? ed.optString("apk", "").trim() : "";
        if (ver.isEmpty() || !apk.startsWith(SITE_BASE) || !editionMatches(apk,multi)) {
            return null;
        }
        JSONObject out = new JSONObject();
        out.put("found", true);
        out.put("ver", ver);
        out.put("tag", "v" + ver);
        out.put("apk", apk);
        out.put("size", ed != null ? ed.optLong("size", 0L) : 0L);
        out.put("sha256", ed != null ? ed.optString("sha256", "").trim().toLowerCase(Locale.US) : "");
        out.put("url", root.optString("page", SITE_BASE));
        out.put("name", "MineApp " + ver);
        return out;
    }

    private static String readHttpText(String urlStr, String accept, int maxBytes) throws Exception {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(urlStr).openConnection();
            c.setConnectTimeout(10000);
            c.setReadTimeout(10000);
            c.setUseCaches(false);
            c.setRequestProperty("Accept", accept);
            c.setRequestProperty("Cache-Control", "no-cache");
            c.setRequestProperty("User-Agent", "MineApp");
            int code = c.getResponseCode();
            if (code != 200) throw new RuntimeException("HTTP " + code);
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream(16384);
            byte[] buf = new byte[8192];
            int n;
            int total = 0;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > maxBytes) throw new RuntimeException("response_too_large");
                bos.write(buf, 0, n);
            }
            in.close();
            return new String(bos.toByteArray(), "UTF-8");
        } finally {
            if (c != null) c.disconnect();
        }
    }

    @JavascriptInterface
    public void update(int id, String arg) {
        // GitHub Release 优先；GitHub 检查失败时才回退官网 latest.json。
        dispatchNet(id, new Task() {
            @Override
            public String run() {
                try {
                    boolean multi = isMulti();
                    String curVer=BuildCfg.APP_VERSION;
                    JSONObject github = null;
                    JSONObject site = null;
                    try { github = queryGithubUpdate(multi); } catch (Throwable ignored) { }
                    try { site = querySiteUpdate(multi); } catch (Throwable ignored) { }

                    String githubVer = github == null ? "" : github.optString("ver", "");
                    String siteVer = site == null ? "" : site.optString("ver", "");
                    if(github==null&&site==null)return "{\"ok\":false}";
                    boolean githubNewer = github != null && cmpVer(githubVer, curVer) > 0;
                    boolean siteNewer = site != null && cmpVer(siteVer, curVer) > 0;
                    JSONObject chosen = null;
                    boolean githubChosen = false;
                    if (githubNewer && (!siteNewer || cmpVer(githubVer, siteVer) >= 0)) {
                        chosen = github;
                        githubChosen = true;
                    } else if (siteNewer) {
                        chosen = site;
                    }

                    JSONObject o = new JSONObject();
                    o.put("ok", true).put("newer",chosen!=null);
                    if (chosen == null) {
                        o.put("tag", "");
                        o.put("ver", "");
                        o.put("url", "");
                        o.put("fallback_page", SITE_BASE);
                        o.put("site_apk", "");
                        o.put("site_sha256", "");
                        o.put("name", "");
                        return o.toString();
                    }

                    String chosenVer = chosen.optString("ver", "");
                    String siteApk = site != null && siteVer.equals(chosenVer)
                            ? site.optString("apk", "")
                            : SITE_BASE + "downloads/MineApp-" + chosenVer + (multi ? "-multi" : "") + ".apk";
                    String siteSha = site != null && siteVer.equals(chosenVer)
                            ? site.optString("sha256", "")
                            : "";
                    o.put("tag", "v" + chosenVer);
                    o.put("ver", chosenVer);
                    o.put("url", chosen.optString("url", SITE_BASE));
                    o.put("fallback_page", SITE_BASE);
                    o.put("name", chosen.optString("name", "MineApp " + chosenVer));
                    o.put("apk", chosen.optString("apk", ""));
                    o.put("site_apk", siteApk);
                    o.put("size", chosen.optLong("size", 0L));
                    if (!githubChosen && siteSha.length() == 64) o.put("sha256", siteSha);
                    o.put("site_sha256", siteSha);
                    return o.toString();
                } catch (Throwable e) {
                    try {
                        JSONObject o = new JSONObject();
                        o.put("ok", false);
                        o.put("msg", String.valueOf(e.getMessage()));
                        return o.toString();
                    } catch (Exception ignored) {
                        return "{\"ok\":false}";
                    }
                }
            }
        });
    }

    /** 从发行 tag 里取版本号：v5.5 → 5.5；迁移 tag 返回空串。 */
    private static String verOfTag(String tag) {
        if (tag == null) return "";
        if (tag.startsWith("v") || tag.startsWith("V")) return tag.substring(1);
        return "";
    }

    static boolean editionMatches(String path,boolean multi){
        String file=path.substring(path.lastIndexOf('/')+1).toLowerCase(Locale.US);
        return file.endsWith(".apk")&&file.contains("multi")==multi;
    }

    private static JSONObject editionAsset(JSONArray assets,boolean multi){
        if(assets!=null)for(int i=0;i<assets.length();i++){
            JSONObject asset=assets.optJSONObject(i);
            if(asset==null||!editionMatches(asset.optString("name",""),multi))continue;
            String url=asset.optString("browser_download_url","");
            if(url.startsWith("https://")&&editionMatches(url,multi))return asset;
        }
        return null;
    }

    /**
     * 自定义 adbd 的 TCP 端口（默认 5555，只有用户主动点了「自定义端口」才会调用）。
     *
     * 参数是端口号字符串。越界（<1024 或 >65535）直接拒绝 —— 1024 以下要 root，
     * adb tcpip 本身也会失败，放过去只会让用户以为设置成功了却连不上。
     */
    @JavascriptInterface
    public void setport(int id, String arg) {
        final int p = parseIntSafe(arg == null ? "" : arg.trim(), -1);
        dispatch(id, new Task() {
            @Override
            public String run() {
                JSONObject o = new JSONObject();
                try {
                    if (p < AdbService.PORT_MIN || p > AdbService.PORT_MAX) {
                        o.put("ok", false);
                        o.put("msg", "range");
                        return o.toString();
                    }
                    boolean applied = service.setPort(p);
                    o.put("ok", applied);
                    o.put("port", service.getPort());
                    if (!applied) o.put("msg", "range");
                } catch (Throwable e) {
                    try {
                        o.put("ok", false);
                        o.put("msg", String.valueOf(e.getMessage()));
                    } catch (Exception ignored) { }
                }
                return o.toString();
            }
        });
    }

    @JavascriptInterface
    public void freeze(int id, String pkgs) {
        batch(id, pkgs, "freeze");
    }

    @JavascriptInterface
    public void unfreeze(int id, String pkgs) {
        batch(id, pkgs, "unfreeze");
    }

    /** 批量为已归档且具备桌面图标的应用创建「镂空锁头」桌面快捷方式（「建标」） */
    @JavascriptInterface
    public void shortcut(final int id, final String pkgs) {
        dispatch(id, new Task() {
            @Override
            public String run() {
                return ArchiveShortcut.createShortcutsBatch(web.getContext(), service, pkgs);
            }
        });
    }

    /** 读取或设置「建标保活时间」（秒）：空参数为读取，0 恢复默认 30s，范围 1–21600s（6h）。 */
    @JavascriptInterface
    public void shortcutkeep(final int id, final String arg) {
        dispatch(id, new Task() {
            @Override
            public String run() {
                android.content.Context ctx = web.getContext();
                String s = arg == null ? "" : arg.trim();
                if (s.isEmpty()) {
                    return "{\"ok\":true,\"sec\":" + ArchiveShortcut.getKeepAliveSec(ctx) + "}";
                }
                int v;
                try {
                    v = Integer.parseInt(s);
                } catch (Throwable t) {
                    return "{\"ok\":false,\"sec\":" + ArchiveShortcut.getKeepAliveSec(ctx) + "}";
                }
                if (v < 0 || v > ArchiveShortcut.MAX_KEEP_SEC) {
                    return "{\"ok\":false,\"sec\":" + ArchiveShortcut.getKeepAliveSec(ctx) + "}";
                }
                int saved = ArchiveShortcut.setKeepAliveSec(ctx, v);
                return "{\"ok\":true,\"sec\":" + saved + "}";
            }
        });
    }

    @JavascriptInterface
    public void restrict(int id, String pkgs) {
        batch(id, pkgs, "restrict");
    }

    @JavascriptInterface
    public void unrestrict(int id, String pkgs) {
        batch(id, pkgs, "unrestrict");
    }

    @JavascriptInterface
    public void perf(final int id, final String on) {
        final boolean want = "1".equals(on);
        dispatch(id, new Task() {
            @Override
            public String run() { return service.setPerf(want); }
        });
    }

    /** arg: "read" 读取；"key=val" 写入 */
    @JavascriptInterface
    public void tune(final int id, final String arg) {
        dispatch(id, new Task() {
            @Override
            public String run() {
                if("powerState".equals(arg))return service.powerState();
                int i = arg.indexOf('=');
                if (i < 0) return service.tuningJson();
                return service.setTuning(arg.substring(0, i), arg.substring(i + 1));
            }
        });
    }

    /** 空字符串读取。保存请求带旧值和目标值，防止覆盖并发更改。 */
    @JavascriptInterface
    public void millet(final int id, final String arg) {
        dispatch(id, new Task() {
            @Override
            public String run() {
                return service.milletJson(arg);
            }
        });
    }

    /** 各应用最后一次被前台使用的时间（毫秒），供「闲置」排序使用。 */
    @JavascriptInterface
    public void usage(final int id, String arg) {
        dispatch(id, new Task() {
            @Override
            public String run() { return lastUsedJson(); }
        });
    }

    /**
     * 改走 adb 读 dumpsys usagestats。
     * UsageStatsManager 需要「使用情况访问权限」，没授予就返回空 —— 见 AdbService.usageJson。
     */
    private String lastUsedJson() {
        return service.usageJson();
    }

    /** arg 形如 "com.foo|1"：1 = 预编译，0 = 取消预编译 */
    @JavascriptInterface
    public void aot(final int id, final String arg) {
        dispatchHeavy(id, new Task() {
            @Override
            public String run() {
                int i = arg.lastIndexOf('|');
                if (i < 0) return "{\"ok\":false}";
                return service.setAot(arg.substring(0, i), "1".equals(arg.substring(i + 1)));
            }
        });
    }

    /**
     * 启动风险提示里点「退出」时调用 —— 直接结束 Activity。
     *
     * 用 web.post 而不是 runOnUiThread：Bridge 没有 Activity 引用，
     * 从 WebView 的 context 取最省事；web.post 保证在 UI 线程执行。
     */
    @JavascriptInterface
    public void exitApp() {
        web.post(new Runnable() {
            @Override
            public void run() {
                android.content.Context c = web.getContext();
                if (!(c instanceof android.app.Activity)) return;
                // 只 finish 的话常驻通知还挂着，看起来像没退干净 —— 一并停掉
                try {
                    c.stopService(new android.content.Intent(c, KeepAliveService.class));
                } catch (Exception ignored) { }
                ((android.app.Activity) c).finish();
            }
        });
    }

    /** 单应用清理后台（am kill），不改变自启动 */
    @JavascriptInterface
    public void kill(final int id, final String arg) {
        // arg = "包名|清理前PSS(KB)"，PSS 由前端带上（就是列表里显示的那个数）
        final String[] parts = (arg == null ? "" : arg).split("\\|");
        final String pkg = parts.length > 0 ? parts[0] : "";
        long pss = 0;
        if (parts.length > 1) {
            try { pss = Long.parseLong(parts[1].trim()); } catch (Exception ignored) { }
        }
        final long before = pss;
        dispatch(id, new Task() {
            @Override
            public String run() { return service.killApp(pkg, before); }
        });
    }

    /** arg = "manager" | "mine"：切换桌面名称，图标保持不变 */
    @JavascriptInterface
    public void name(final int id, final String arg) {
        dispatch(id, new Task() {
            @Override
            public String run() { return setAlias(arg, null); }
        });
    }

    /** arg = "sq_g" | "cl_y" …：切换桌面图标，名称保持不变 */
    @JavascriptInterface
    public void icon(final int id, final String arg) {
        dispatch(id, new Task() {
            @Override
            public String run() { return setAlias(null, arg); }
        });
    }

    /** 查询安全识别库与内置防变砖红线状态（纯本地只读，不阻塞 ADB worker） */
    @JavascriptInterface
    public void safetystatus(final int id, final String arg) {
        dispatchNet(id, new Task() {
            @Override
            public String run() {
                android.content.Context ctx = web == null ? null : web.getContext();
                return PkgSafety.statusJson(ctx);
            }
        });
    }

    /** arg = "<pkg>|<zh|en>[|<0|1>]"：按需读取单个包的安全分级与详细说明；allowExclusive 仅作为前端异步查询独家反馈的提示 */
    @JavascriptInterface
    public void safetyinfo(final int id, final String arg) {
        dispatchNet(id, new Task() {
            @Override
            public String run() {
                String s = arg == null ? "" : arg;
                String[] parts = s.split("\\|", 3);
                String pkg = parts.length > 0 ? parts[0] : "";
                boolean zh = parts.length < 2 || !"en".equals(parts[1]);
                boolean allowEx = parts.length >= 3 && "1".equals(parts[2]);
                android.content.Context ctx = web == null ? null : web.getContext();
                return PkgSafety.infoJson(ctx, pkg, zh, allowEx);
            }
        });
    }

    /** arg = "<pkg>|<zh|en>"：在线查询单条 MineApp 独家反馈（仅发送包名，离线返回 found=false） */
    @JavascriptInterface
    public void safetyexinfo(final int id, final String arg) {
        dispatchNet(id, new Task() {
            @Override
            public String run() {
                String s = arg == null ? "" : arg;
                int sep = s.indexOf('|');
                String pkg = sep >= 0 ? s.substring(0, sep) : s;
                boolean zh = sep < 0 || !"en".equals(s.substring(sep + 1));
                android.content.Context ctx = web == null ? null : web.getContext();
                return PkgSafety.exclusiveJson(ctx, pkg, zh);
            }
        });
    }

    /** 在线获取 MineApp 独家反馈条数（离线返回 ok:false，不影响规则页其余信息） */
    @JavascriptInterface
    public void exstatus(final int id, final String arg) {
        dispatchNet(id, new Task() {
            @Override
            public String run() {
                return PkgSafety.exclusiveStatusJson();
            }
        });
    }

    /** Read current local grades only. No descriptions, feedback or network lookup. */
    @JavascriptInterface
    public void safetycheck(final int id, final String arg) {
        dispatch(id, new Task() {
            @Override
            public String run() throws Exception {
                android.content.Context ctx=web.getContext();
                PkgSafety.ensureLoaded(ctx);
                JSONArray list=new JSONArray(arg);
                JSONObject levels=new JSONObject();
                for(int i=0;i<list.length();i++){
                    String p=list.getString(i);
                    String grade=PkgSafety.levelOf(ctx,p);
                    if("u".equals(grade)||"e".equals(grade))levels.put(p,grade);
                }
                return new JSONObject().put("levels",levels).toString();
            }
        });
    }

    /** arg = "" 下载/更新；"clear" 清除已下载的离线词典（保留内置红线） */
    @JavascriptInterface
    public void safetysync(final int id, final String arg) {
        dispatchNet(id, new Task() {
            @Override
            public String run() {
                android.content.Context ctx = web == null ? null : web.getContext();
                if ("clear".equals(arg)) {
                    return PkgSafety.clear(ctx);
                }
                Set<String> installed = null;
                try {
                    if (service != null && "ok".equals(service.state())) {
                        installed = service.packageNamesSnapshot();
                    }
                } catch (Throwable e) {
                    android.util.Log.w("Bridge", "安全词典包快照读取失败: " + e);
                    JSONObject err = new JSONObject();
                    try {
                        err.put("ok", false);
                        err.put("msg", "installed_snapshot_incomplete");
                    } catch (Throwable ignored) { }
                    return err.toString();
                }
                return PkgSafety.download(ctx, installed);
            }
        });
    }

    /** arg = "<lang>|<level>|<offset>|<limit>|<query>"：规则浏览页分页检索 */
    @JavascriptInterface
    public void safetybrowse(final int id, final String arg) {
        dispatchNet(id, new Task() {
            @Override
            public String run() {
                android.content.Context ctx = web == null ? null : web.getContext();
                String s = arg == null ? "" : arg;
                String[] parts = s.split("\\|", 5);
                boolean zh = parts.length == 0 || !"en".equals(parts[0]);
                String level = parts.length > 1 ? parts[1] : "";
                int offset = parts.length > 2 ? parseIntSafe(parts[2], 0) : 0;
                int limit = parts.length > 3 ? parseIntSafe(parts[3], 60) : 60;
                String query = parts.length > 4 ? parts[4] : "";
                return PkgSafety.browseJson(ctx, query, level, offset, limit, zh);
            }
        });
    }

    /** 读取实时充/放电功率（纯系统 API，不跑 shell，无后台常驻） */
    @JavascriptInterface
    public void powernow(final int id, final String arg) {
        dispatchNet(id, new Task() {
            @Override
            public String run() {
                android.content.Context ctx = web == null ? null : web.getContext();
                return AppOpsPower.readLivePower(ctx).toString();
            }
        });
    }

    private final ExecutorService optimizeExec=Executors.newSingleThreadExecutor();

    @JavascriptInterface
    public void optimize(final int id,final String arg){
        final android.content.Context c=web.getContext().getApplicationContext();
        optimizeExec.execute(new Runnable(){
            @Override public void run(){
                String json;
                try{
                    if(!FOREGROUND && (arg==null||!"summary".equals(new JSONObject(arg).optString("op"))))
                        json=SystemOptimizer.error("inactive").toString();
                    else json=SystemOptimizer.call(c,service,arg).toString();
                }catch(Throwable t){json="{\"ok\":false,\"error\":\"failed\"}";}
                replyNow(id,json);
            }
        });
    }
    private final ExecutorService diagExec = Executors.newSingleThreadExecutor();

    private void dispatchDiag(final int id, final Task task) {
        diagExec.execute(new Runnable() {
            @Override
            public void run() {
                String json;
                try {
                    json = task.run();
                } catch (Throwable e) {
                    android.util.Log.w("Bridge", "诊断查询失败: " + e, e);
                    json = "{\"ok\":false,\"msg\":\"" + e.getMessage() + "\"}";
                }
                final String payload = JSONObject.quote(json);
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        web.evaluateJavascript(
                                "window.__bridgeResult(" + id + "," + payload + ")", null);
                    }
                });
            }
        });
    }

    /** 按需读取系统原生耗电大户排行（dumpsys batterystats --charged） */
    @JavascriptInterface
    public void powerstats(final int id, final String arg) {
        dispatchDiag(id, new Task() {
            @Override
            public String run() {
                android.content.Context ctx = web == null ? null : web.getContext();
                return AppOpsPower.powerStatsJson(service, ctx);
            }
        });
    }

    /** arg = "<pkg>"：按需读取单应用后台权限与敏感行为最近调用记录 */
    private final java.util.concurrent.atomic.AtomicBoolean approvalBusy=new java.util.concurrent.atomic.AtomicBoolean();

    @JavascriptInterface
    public void requestapproval(final int id,String arg) {
        final long tap=android.os.SystemClock.elapsedRealtime();
        if(!FOREGROUND||!approvalBusy.compareAndSet(false,true)){
            replyNow(id,"{\"state\":\"busy\"}");
            return;
        }
        dispatchDiag(id,new Task(){
            @Override public String run(){
                try{return "{\"state\":\""+service.requestApproval(tap)+"\"}";}
                finally{approvalBusy.set(false);}
            }
        });
    }

    @JavascriptInterface
    public void policycheck(final int id,final String arg) {
        dispatchDiag(id,new Task(){
            @Override public String run() throws Exception {
                return service.policy().inspect(arg).put("ok",true).toString();
            }
        });
    }
    @JavascriptInterface
    public void policyclear(final int id,final String arg) {
        dispatchDiag(id,new Task(){
            @Override public String run() throws Exception {
                String p=arg==null?"":arg.trim();
                return service.policy().clearConflict(p).put("pkg",p).toString();
            }
        });
    }
    @JavascriptInterface
    public void appops(final int id, final String arg) {
        dispatchDiag(id, new Task() {
            @Override
            public String run() {
                android.content.Context ctx = web == null ? null : web.getContext();
                return AppOpsPower.appOpsJson(service, ctx, arg == null ? "" : arg.trim());
            }
        });
    }

    /** arg = "<pkg>|<OP>|<0|1|2>" (block, restore, foreground). */
    @JavascriptInterface
    public void setop(final int id, final String arg) {
        dispatchDiag(id, new Task() {
            @Override
            public String run() {
                String s = arg == null ? "" : arg;
                String[] parts = s.split("\\|");
                if (parts.length != 3) return "{\"ok\":false,\"msg\":\"bad_arg\"}";
                return AppOpsPower.setAppOp(service, parts[0].trim(), parts[1].trim(), parts[2]);
            }
        });
    }

    /** 全局权限审计汇总（按需单次批量 query-op，供「规则与权限 → 权限」页签使用） */
    @JavascriptInterface
    public void appopssummary(final int id, final String arg) {
        dispatchDiag(id, new Task() {
            @Override
            public String run() {
                android.content.Context ctx = web == null ? null : web.getContext();
                return AppOpsPower.appOpsSummaryJson(service, ctx);
            }
        });
    }

    /** arg = JSON {pkg,label,level,note,lang}：提交应用规则反馈至官网 feedback.mineapp.download */
    @JavascriptInterface
    public void safetyfeedback(final int id, final String arg) {
        dispatchNet(id, new Task() {
            @Override
            public String run() {
                try {
                    android.content.Context ctx = web == null ? null : web.getContext();
                    JSONObject j = new JSONObject(arg == null ? "{}" : arg);
                    return PkgSafety.submitFeedback(
                            ctx,
                            j.optString("pkg", ""),
                            j.optString("label", ""),
                            j.optString("level", ""),
                            j.optString("note", ""),
                            j.optString("lang", "zh"));
                } catch (Throwable t) {
                    return "{\"ok\":false,\"msg\":\"bad_arg\"}";
                }
            }
        });
    }

    private static final java.util.concurrent.atomic.AtomicBoolean BACKUP_RESTORE_BUSY =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    static boolean isBackupRestoring() {
        return BACKUP_RESTORE_BUSY.get();
    }

    private void pushJsEvent(final String fnName, final JSONObject payload) {
        if (payload == null) return;
        final WebView w = (LIVE_WEB != null && LIVE_WEB.get() != null) ? LIVE_WEB.get() : web;
        if (w == null) return;
        final String quoted = JSONObject.quote(payload.toString());
        main.post(new Runnable() {
            @Override public void run() {
                try {
                    w.evaluateJavascript(
                            "window." + fnName + "&&window." + fnName + "(JSON.parse(" + quoted + "))",
                            null);
                } catch (Throwable ignored) { }
            }
        });
    }

    /** 提取任意已安装应用 APK（含 Split APK 自动打 .apks）并拉起系统分享面板（无需 ADB）。 */
    @JavascriptInterface
    public void shareapk(final int id, final String arg) {
        String s = arg == null ? "" : arg;
        int bar = s.lastIndexOf('|');
        final String pkg = bar < 0 ? s.trim() : s.substring(0, bar).trim();
        final boolean zh = bar < 0 || !"en".equals(s.substring(bar + 1).trim());
        dispatchNet(id, new Task() {
            @Override
            public String run() {
                android.content.Context ctx = web == null ? null : web.getContext();
                return LogShareProvider.shareAppApk(ctx, pkg, zh);
            }
        });
    }

    /** 查询归档/限制列表备份的当前保存目录与上次备份文件名。 */
    @JavascriptInterface
    public void backupstate(final int id, final String arg) {
        android.content.Context ctx = web == null ? null : web.getContext();
        replyNow(id, ctx == null ? "{\"ok\":false}" : BackupStore.stateJson(ctx).toString());
    }

    /** arg="reset" 恢复默认下载目录，否则拉起 SAF 目录选择器修改保存位置。 */
    @JavascriptInterface
    public void backupdir(final int id, final String arg) {
        android.content.Context ctx = web == null ? null : web.getContext();
        if (ctx == null) {
            replyNow(id, "{\"ok\":false,\"err\":\"no_context\"}");
            return;
        }
        if ("reset".equals(arg == null ? "" : arg.trim())) {
            replyNow(id, BackupStore.resetDir(ctx).toString());
            return;
        }
        final MainActivity act = hostActivity();
        if (act == null || act.isFinishing()) {
            replyNow(id, "{\"ok\":false,\"err\":\"no_activity\"}");
            return;
        }
        main.post(new Runnable() {
            @Override public void run() {
                boolean opened = act.openBackupDirPicker();
                replyNow(id, opened ? "{\"ok\":true,\"picking\":true}" : "{\"ok\":false,\"err\":\"no_picker\"}");
            }
        });
    }

    void onBackupDirPicked(final android.net.Uri treeUri) {
        localInstallExec.execute(new Runnable() {
            @Override public void run() {
                android.content.Context ctx = web == null ? null : web.getContext();
                JSONObject r = (ctx == null || treeUri == null)
                        ? new JSONObject()
                        : BackupStore.saveCustomDir(ctx, treeUri);
                if (treeUri == null) {
                    try { r.put("cancelled", true); } catch (Exception ignored) { }
                }
                pushJsEvent("__onBackupDir", r);
            }
        });
    }

    @JavascriptInterface
    public void backupsave(final int id,final String arg){exportBackup(id,arg,false);}
    @JavascriptInterface
    public void backupshare(final int id,final String arg){exportBackup(id,arg,true);}

    private void exportBackup(int id,final String arg,final boolean share){
        dispatchNet(id,new Task(){
            @Override public String run(){
                try{
                    android.content.Context ctx=web==null?null:web.getContext();
                    if(ctx==null)return "{\"ok\":false,\"err\":\"no_context\"}";
                    JSONObject input=new JSONObject(arg==null?"{}":arg);
                    if(share){
                        byte[] bytes=(BackupStore.buildBackupPayload(input).toString(2)+"\n").getBytes("UTF-8");
                        return LogShareProvider.shareBackupJson(ctx,bytes,BackupStore.defaultFileName(),
                                !"en".equals(input.optString("lang","zh")));
                    }
                    JSONObject saved=BackupStore.saveBackup(ctx,input);
                    if(saved.optBoolean("ok"))AdbService.opDiag("backup archived="+saved.optInt("archived_count")
                            +" restricted="+saved.optInt("restricted_count"));
                    return saved.toString();
                }catch(Throwable t){
                    return "{\"ok\":false,\"err\":\""+(share?"error":"save_fail")+"\",\"msg\":"
                            +JSONObject.quote(String.valueOf(t.getMessage()))+"}";
                }
            }
        });
    }

    /** 拉起系统文件选择器读取任意位置的列表备份 JSON，结果推给 window.__onBackupPicked。 */
    @JavascriptInterface
    public void backuppick(final int id, final String arg) {
        if (BACKUP_RESTORE_BUSY.get()) {
            replyNow(id, "{\"ok\":false,\"err\":\"busy\"}");
            return;
        }
        final MainActivity act = hostActivity();
        if (act == null || act.isFinishing()) {
            replyNow(id, "{\"ok\":false,\"err\":\"no_activity\"}");
            return;
        }
        main.post(new Runnable() {
            @Override public void run() {
                boolean opened = act.openBackupFilePicker();
                replyNow(id, opened ? "{\"ok\":true,\"picking\":true}" : "{\"ok\":false,\"err\":\"no_picker\"}");
            }
        });
    }

    void onBackupFilePicked(final android.net.Uri uri) {
        localInstallExec.execute(new Runnable() {
            @Override public void run() {
                android.content.Context ctx = web == null ? null : web.getContext();
                JSONObject r = (ctx == null || uri == null)
                        ? new JSONObject()
                        : BackupStore.readBackupUri(ctx, uri);
                if (uri == null) {
                    try { r.put("cancelled", true); } catch (Exception ignored) { }
                }
                pushJsEvent("__onBackupPicked", r);
            }
        });
    }

    /**
     * arg = JSON {archived:[...], restricted:[...]}：
     * 按安全顺序先执行限制（restrict），再执行归档（freeze），避免先归档导致限制命令失败。
     */
    @JavascriptInterface
    public void backuprestore(final int id, final String arg) {
        if (!BACKUP_RESTORE_BUSY.compareAndSet(false, true)) {
            replyNow(id, "{\"ok\":false,\"err\":\"busy\"}");
            return;
        }
        localInstallExec.execute(new Runnable() {
            @Override public void run() {
                JSONObject out = new JSONObject();
                try {
                    String st = service.state();
                    if (!"ok".equals(st)) {
                        out.put("ok", false);
                        out.put("err", "unauthorized".equals(st) ? "unauthorized" : "offline");
                        out.put("state", st);
                        replyNow(id, out.toString());
                        return;
                    }
                    JSONObject j = new JSONObject(arg == null ? "{}" : arg);
                    restoreGroup(j,out,"restricted","restrict");
                    restoreGroup(j,out,"archived","freeze");
                    out.put("ok", true);
                    replyNow(id, out.toString());
                } catch (Throwable t) {
                    try {
                        out.put("ok", false);
                        out.put("err", "error");
                        out.put("msg", String.valueOf(t.getMessage()));
                    } catch (Exception ignored) { }
                    replyNow(id, out.toString());
                } finally {
                    BACKUP_RESTORE_BUSY.set(false);
                }
            }
        });
    }

    private void restoreGroup(JSONObject input,JSONObject out,String group,String action)throws Exception{
        JSONArray items=new JSONArray(BackupStore.sanitizePkgSet(input.optJSONArray(group)));
        JSONObject result=items.length()==0?null:new JSONObject(service.batch(items.toString(),action));
        int done=result==null?0:result.optInt("ok",0);
        out.put(action+"_ok",done).put(action+"_fail",items.length()-done);
    }

    /** 设置页版本号连击三下：导出本应用日志并拉起系统原生文件分享面板（无需 ADB） */
    @JavascriptInterface
    public void sharelog(final int id, final String arg) {
        final boolean zh = !"en".equals(arg);
        dispatchNet(id, new Task() {
            @Override
            public String run() {
                android.content.Context ctx = web == null ? null : web.getContext();
                return LogShareProvider.exportAndShare(ctx, zh);
            }
        });
    }

    /** 6 套图标，顺序与 tools/gen_icon.py 的 SHAPES × COLORS 一致 */
    static final String[] ICON_KEYS = {
            "sq_g", "sq_y", "sq_k",
            "cl_g", "cl_y", "cl_k"};

    /** 该图标键当前是否还存在于清单里（删减造型后旧键会失效） */
    static boolean isKnownIcon(String key) {
        if (key == null) return false;
        for (int i = 0; i < ICON_KEYS.length; i++) if (ICON_KEYS[i].equals(key)) return true;
        return false;
    }

    /** "mine"|"manager" + "sq_g" → "AliasMineSqG" */
    static String aliasName(String mode, String key) {
        String m = "manager".equals(mode) ? "Mgr" : "Mine";
        int i = key.indexOf('_');
        String shape = i < 0 ? "sq" : key.substring(0, i);
        String color = i < 0 ? "g" : key.substring(i + 1);
        return "Alias" + m
                + Character.toUpperCase(shape.charAt(0)) + shape.substring(1)
                + color.toUpperCase();
    }

    static String[] allAliases() {
        String[] out = new String[2 * ICON_KEYS.length];
        int n = 0;
        for (int i = 0; i < ICON_KEYS.length; i++) out[n++] = aliasName("mine", ICON_KEYS[i]);
        for (int i = 0; i < ICON_KEYS.length; i++) out[n++] = aliasName("manager", ICON_KEYS[i]);
        return out;
    }

    /**
     * 桌面入口 = 名称 × 图标，共 18 个 activity-alias。
     * 传 null 表示该项沿用已保存的偏好。先启用目标再停用其余，避免桌面出现「图标消失」的空档。
     */
    /** 「自动」档是否用中文名 —— 由发布时定的 BuildCfg.AUTO_LANG 决定，不看系统语言 */
    private static boolean autoIsChinese() {
        return "zh".equals(BuildCfg.AUTO_LANG);
    }

    private String setAlias(String which, String iconKey) {
        try {
            android.content.Context ctx = web.getContext();
            android.content.pm.PackageManager pm = ctx.getPackageManager();
            String pkg = ctx.getPackageName();
            android.content.SharedPreferences sp = ctx.getSharedPreferences("app", 0);
            String mode = sp.getString("name_mode", "mine");
            String key = sp.getString("icon_key", "sq_g");

            // 图标清单可能被删减（比如去掉了某一套造型），存着的键就失效了。
            // 这里先兜回默认值，否则 aliasName 会拼出一个不存在的组件，
            // setComponentEnabledSetting 抛异常，最后桌面上一个入口都不剩。
            if (!isKnownIcon(key)) key = ICON_KEYS[0];

            // 名称档位：auto / zh / en（auto 跟随系统语言；旧的 mine/manager 仍然认）
            String pref = sp.getString("name_pref", "");
            if (which != null) {
                boolean zh = "zh".equals(which);
                if ("auto".equals(which)) {
                    zh = autoIsChinese();
                    pref = "auto";
                } else if ("zh".equals(which) || "en".equals(which)) {
                    pref = which;
                } else {
                    // 兼容老值：manager = 中文名，mine = 英文名
                    pref = "manager".equals(which) ? "zh" : "en";
                    zh = "zh".equals(pref);
                }
                mode = zh ? "manager" : "mine";
                sp.edit().putString("name_pref", pref).apply();
            } else if ("auto".equals(pref)) {
                // 只切图标时，auto 也要重新按当前系统语言算一次
                mode = autoIsChinese() ? "manager" : "mine";
            }
            if (iconKey != null) {
                if (!isKnownIcon(iconKey)) return "{\"ok\":false}";
                key = iconKey;
            }

            String target = aliasName(mode, key);
            int en = android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED;
            int dis = android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
            int flags = android.content.pm.PackageManager.DONT_KILL_APP;

            // 🔴 只在状态真的不一致时才改。
            // 无条件重设会广播 PACKAGE_CHANGED，桌面重新查组件时可能把图标当新组件重排，
            // 表现就是「更新后图标跑到应用列表末尾」。默认名称/图标的情况下，
            // 覆盖安装后 manifest 里的状态本来就对，这里一次都不用调。
            android.content.ComponentName on = new android.content.ComponentName(pkg, COMP_NS + target);
            if (pm.getComponentEnabledSetting(on) != en) {
                pm.setComponentEnabledSetting(on, en, flags);
            }
            String[] all = allAliases();
            for (int i = 0; i < all.length; i++) {
                if (all[i].equals(target)) continue;
                android.content.ComponentName off =
                        new android.content.ComponentName(pkg, COMP_NS + all[i]);
                if (pm.getComponentEnabledSetting(off) != dis) {
                    pm.setComponentEnabledSetting(off, dis, flags);
                }
            }

            // 记下当前选择：常驻通知的标题要跟着变，升级/重启后也要能还原
            sp.edit().putString("name_mode", mode).putString("icon_key", key).apply();
            return "{\"ok\":true,\"alias\":\"" + target + "\"}";
        } catch (Exception e) {
            android.util.Log.w("Bridge", "alias 切换失败: " + e);
            return "{\"ok\":false}";
        }
    }

    /** 启动时把偏好里的名称/图标重新落到 alias 上（覆盖安装后 manifest 会重置为默认） */
    public void restoreAlias() {
        worker.execute(new Runnable() {
            @Override
            public void run() { setAlias(null, null); }
        });
    }

    private void batch(final int id, final String pkgs, final String action) {
        Task op=new Task() {
            @Override public String run() { return service.batch(pkgs,action,true); }
        };
        if("restrict".equals(action)||"unrestrict".equals(action)) dispatchDiag(id,op);
        else dispatch(id,op);
    }

    public void shutdown() {
        optimizeExec.shutdown();
        meterResult.shutdownNow();
        worker.shutdownNow();
        heavy.shutdownNow();
        diagExec.shutdownNow();
        localInstallExec.shutdown();
    }
}
