package com.henry.appmanager;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPInputStream;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 系统包安全分级与防变砖红线引擎（纯 Java，零第三方依赖，零遥测）。
 *
 * 三层合并判定（优先级由高到低）：
 *   1. 本机运行时保护：当前默认桌面启动器 → 红线(u)；当前默认输入法 → 谨慎(e)。
 *   2. 内置设备感知红线：按本机 ROM 家族 / 品牌匹配（ROM > BRAND > ALL），离线生效；
 *      内置红线(u) 永远高于外部词典，杜绝外部列表误降级。
 *   3. 可选下载的轻量中文识别库（getFilesDir()/pkg_safety_v1.json.gz，约 460 KB）：
 *      仅在用户主动点击「下载/更新」时从 www.mineapp.download/rules/ 拉取并校验 SHA-256，
 *      不上传任何设备或包名信息。
 *
 * 等级编码（单字符，节省 listJson 体积）：
 *   u = 红线/高危（Critical / Unsafe，严禁归档）
 *   e = 谨慎/专家（Caution / Expert，建议先限制观察）
 *   a = 进阶可管（Advanced，不用相关功能可管）
 *   r = 推荐可管（Recommended，通常可安全限制或归档）
 */
public final class PkgSafety {

    private static final String TAG = "PkgSafety";
    private static final String BASE_URL = "https://www.mineapp.download/rules/";
    private static final String FEEDBACK_URL = "https://feedback.mineapp.download/v1/rule";
    private static final String META_NAME = "pkg-safety-meta.json";
    private static final String DATA_NAME = "pkg-safety-v1.json.gz";
    private static final String EX_DATA_NAME = "pkg-safety-ex-v1.bin";
    private static final String PREF_NAME = "pkg_safety";
    private static final int MAX_DOWNLOAD_BYTES = 4 * 1024 * 1024;

    private static final class BuiltinRule {
        final String pkg;
        final String level; // "u" or "e"
        final String scope; // "ALL", "BRAND:xxx", "ROM:xxx"
        final String zh;
        final String en;

        BuiltinRule(String pkg, String level, String scope, String zh, String en) {
            this.pkg = pkg;
            this.level = level;
            this.scope = scope;
            this.zh = zh;
            this.en = en;
        }
    }

    /**
     * 紧凑编码内置设备感知防变砖红线（每行：pkg[,pkg2]|level|scope[,scope2]|zh|en）。
     * 单字符串常量替代 70+ 次对象构造字节码，显著缩减 DEX 体积且冷启动单次解析 < 0.3ms。
     */
    private static final String BUILTIN_RAW =
        "android|u|ALL|Android 系统核心框架，严禁冻结或限制。|Core Android system framework. Never freeze or restrict.\n"
      + "com.android.systemui|u|ALL|系统界面（状态栏、通知栏、锁屏、导航栏）。冻结必导致黑屏或卡开机。|System UI (status bar, lock screen, navigation). Freezing causes black screen or bootloop.\n"
      + "com.android.settings|u|ALL|系统设置。冻结后将无法进入设置或恢复系统选项。|System Settings. Freezing locks you out of system configuration.\n"
      + "com.android.phone|u|ALL|电话与蜂窝网络核心服务。冻结后无法通话、收发短信或使用流量。|Core telephony service for calls, SMS, and cellular data.\n"
      + "com.android.providers.telephony|u|ALL|短信、APN 与通话记录底层存储，冻结会导致蜂窝通信异常。|Telephony and APN database provider. Freezing breaks cellular/SMS.\n"
      + "com.android.providers.settings|u|ALL|系统设置数据库，冻结会导致系统读写设置崩溃甚至卡开机。|System settings storage provider. Freezing causes crashes or bootloop.\n"
      + "com.android.providers.media|u|ALL|媒体存储服务，冻结会导致相册、铃声和文件读取异常。|Media storage provider required for gallery, ringtones, and file access.\n"
      + "com.android.providers.media.module|u|ALL|Android 主线媒体存储模块，冻结会导致相册和文件选择器失效。|Android Mainline media provider required for gallery and media pickers.\n"
      + "com.android.permissioncontroller,com.google.android.permissioncontroller|u|ALL|系统运行时权限控制器，冻结后所有应用权限弹窗将失效。|Runtime permission controller. Freezing breaks permission prompts.\n"
      + "com.android.packageinstaller,com.google.android.packageinstaller|u|ALL|系统应用安装器，冻结后无法安装、升级或卸载应用。|System package installer. Freezing blocks installing or updating apps.\n"
      + "com.android.shell|u|ALL|ADB 与 Shell 通道核心组件，冻结会导致本工具及电脑 ADB 调试失效。|ADB/Shell core component. Freezing breaks ADB debugging and recovery.\n"
      + "com.android.networkstack,com.google.android.networkstack|u|ALL|Android 主线网络栈（DHCP/Wi-Fi/流量连通性）。冻结会导致无法上网甚至卡开机。|Android Mainline network stack. Freezing breaks Wi-Fi/cellular networking.\n"
      + "com.android.networkstack.tethering|u|ALL|网络共享与热点底层模块，冻结可能导致网络连接异常。|Mainline tethering and networking module.\n"
      + "com.android.webview,com.google.android.webview|u|ALL|系统 WebView 渲染内核，冻结会导致大量应用（含 Mine App）白屏闪退。|System WebView engine. Freezing breaks WebView-based apps including Mine App.\n"
      + "com.android.keychain|u|ALL|系统证书与密钥库服务，冻结会导致 HTTPS/VPN/企业认证异常。|System KeyChain credential store used by certificates and VPNs.\n"
      + "com.android.inputdevices|u|ALL|输入设备布局服务，冻结可能导致物理按键或外设异常。|Input device layout provider.\n"
      + "com.android.externalstorage|u|ALL|外部存储文档访问服务，冻结会导致应用无法读写公共目录。|External storage document provider.\n"
      + "com.android.documentsui,com.google.android.documentsui|u|ALL|系统文件选择器，冻结会导致各应用无法导入或保存文件。|System file picker required by apps to open or save files.\n"
      + "com.android.se|u|ALL|安全元件（SIM/NFC 安全芯片）底层服务，冻结可能导致 SIM 卡或支付异常。|Secure Element service for SIM/NFC hardware security.\n"
      + "com.qualcomm.qti.qms.service.telemetry|u|ALL|高通基带底层关联服务，部分机型冻结会引发基带重启或无信号，请勿轻易冻结。|Qualcomm modem telemetry dependency on some devices; freezing may break baseband.\n"
      + "com.android.bluetooth|e|ALL|系统蓝牙服务。冻结后蓝牙耳机、手表和车载连接将全部不可用。|System Bluetooth stack. Freezing disables all Bluetooth accessories.\n"
      + "com.android.nfc|e|ALL|系统 NFC 服务。不用公交卡/门禁卡/碰一碰可考虑管理，否则请保留。|System NFC service for transit cards, access cards, and tap-to-pay.\n"
      + "com.android.contacts|e|ALL|系统通讯录。冻结后可能无法查看联系人或显示来电归属名。|System Contacts app.\n"
      + "com.android.mms|e|ALL|系统短信应用。冻结后将无法收发短信验证码。|System SMS/MMS messaging app.\n"
      + "com.android.deskclock|e|ALL|系统时钟与闹钟。冻结或严厉限制可能导致闹钟不响。|System Clock. Freezing or restricting may silence alarms.\n"
      + "com.android.vending|e|ALL|Google Play 商店。冻结后依赖 Play 授权或更新的海外应用将无法使用。|Google Play Store. Needed for Play-licensed apps and updates.\n"
      + "com.google.android.gms|e|ALL|Google 移动服务框架。冻结后依赖 GMS 的海外应用和推送会失效；建议按需限制而非直接归档。|Google Play Services. Freezing breaks GMS-dependent apps and push.\n"
      + "com.google.android.gsf|e|ALL|Google 服务基础框架，与 GMS 强关联，冻结会导致 Google 账号体系失效。|Google Services Framework paired with GMS.\n"
      + "com.qualcomm.location|e|ALL|高通定位辅助组件。部分国产 ROM（如荣耀）用于紧急呼叫定位，日常定位不受影响，请谨慎处理。|Qualcomm location helper; used for emergency call positioning on some ROMs.\n"
      + "com.miui.home|u|BRAND:xiaomi,redmi,poco|小米/澎湃系统桌面启动器。冻结后无桌面可用，会直接黑屏或卡开机。|MIUI/HyperOS system launcher. Freezing causes black screen or bootloop.\n"
      + "com.miui.securitycenter|u|ROM:hyperos,miui|小米/澎湃安全中心与权限管理核心。冻结会导致权限体系瘫痪甚至卡开机。|MIUI/HyperOS Security Center & permission core. Freezing may cause bootloop.\n"
      + "com.miui.securitycore|u|ROM:hyperos,miui|小米/澎湃安全框架核心组件，冻结会引发系统服务异常或卡开机。|MIUI/HyperOS security framework core.\n"
      + "com.miui.permcenter|u|ROM:hyperos,miui|小米/澎湃权限管理中心，冻结会导致权限授予界面失效。|MIUI/HyperOS permission center.\n"
      + "com.miui.systemui.overlay|u|ROM:hyperos|HyperOS 状态栏资源覆盖层，冻结会导致状态栏崩溃。|HyperOS SystemUI overlay; freezing breaks the status bar.\n"
      + "com.miui.home.overlay|u|ROM:hyperos|HyperOS 桌面资源覆盖层，冻结会导致桌面异常。|HyperOS launcher overlay.\n"
      + "com.miui.packageinstaller|u|ROM:hyperos,miui|小米/澎湃系统应用安装器，冻结后无法安装/更新任何 APK。|MIUI/HyperOS package installer.\n"
      + "com.xiaomi.finddevice|u|ROM:hyperos,miui|小米查找设备服务。在 MIUI/HyperOS 上冻结或停用极易导致卡开机，严禁操作！|Xiaomi Find Device. Freezing/removing triggers bootloop on MIUI/HyperOS.\n"
      + "com.miui.face|u|ROM:hyperos|人脸解锁系统组件，部分澎湃固件冻结会导致锁屏/设置异常。|System face unlock service; freezing can break lock screen/settings.\n"
      + "com.miui.core|u|ROM:hyperos|小米系统核心库，冻结会导致系统组件大面积崩溃。|MIUI/HyperOS core runtime library.\n"
      + "com.miui.rom|u|ROM:hyperos|小米系统 ROM 核心组件，严禁冻结。|MIUI/HyperOS ROM core component.\n"
      + "com.miui.system|u|ROM:hyperos|小米系统基础组件，严禁冻结。|MIUI/HyperOS system base component.\n"
      + "com.miui.powerkeeper|e|ROM:hyperos,miui|电量与性能（省电调度）。部分机型冻结后可能出现无法深度休眠或高刷异常，请谨慎。|PowerKeeper scheduler. Freezing may break deep sleep or refresh-rate logic.\n"
      + "com.miui.daemon|e|ROM:hyperos,miui|小米系统守护与统计服务，部分机型冻结会引发异常重启，请谨慎。|MIUI/HyperOS daemon service; freezing can cause reboots on some builds.\n"
      + "com.miui.gallery|e|ROM:hyperos|系统相册，冻结后相机拍照预览与壁纸选取会受影响。|System Gallery; required for camera preview and wallpaper picking.\n"
      + "com.miui.cloudservice|e|ROM:hyperos|小米云服务，冻结会中断云同步与查找设备相关功能。|Xiaomi Cloud sync service.\n"
      + "com.xiaomi.account|e|ROM:hyperos|小米账号服务，冻结会导致系统设置内账号项及 USB 安装校验异常。|Xiaomi Account service; linked to settings and USB install checks.\n"
      + "com.android.launcher|u|ROM:coloros|ColorOS/一加/真我系统桌面，冻结后无桌面可用或卡开机。|ColorOS/Oplus system launcher. Freezing causes black screen or bootloop.\n"
      + "com.oplus.safecenter|u|ROM:coloros|手机管家/权限中心核心，冻结会导致权限与安全框架异常。|Oplus Security & Permission Center.\n"
      + "com.coloros.safecenter|u|ROM:coloros|ColorOS 安全与权限中心核心，严禁冻结。|ColorOS Security & Permission Center.\n"
      + "com.oplus.appdetail|u|ROM:coloros|ColorOS 系统应用安装器，冻结后无法安装 APK。|Oplus system package installer.\n"
      + "com.oplus.battery|e|ROM:coloros|电池与功耗管理核心，冻结会导致电池设置页闪退或异常耗电。|Oplus battery management service.\n"
      + "com.oplus.athena|e|ROM:coloros|ColorOS 后台内存调度（雅典娜），冻结可能影响内存回收或省电行为。|ColorOS Athena memory/background manager.\n"
      + "com.bbk.launcher2|u|ROM:originos|vivo/iQOO 系统桌面，冻结会导致无桌面或卡开机。|vivo/OriginOS system launcher. Freezing causes black screen or bootloop.\n"
      + "com.iqoo.secure|u|ROM:originos|i管家安全与权限核心，冻结会导致权限管理失效或异常。|vivo/iQOO security & permission manager.\n"
      + "com.vivo.permissionmanager|u|ROM:originos|vivo 权限管理器，冻结后应用无法申请权限。|vivo permission manager.\n"
      + "com.vivo.abe|e|ROM:originos|vivo 后台智能调度引擎，冻结可能影响待机功耗与墓碑行为。|vivo background scheduling engine.\n"
      + "com.huawei.android.launcher|u|BRAND:huawei|华为系统桌面，冻结后无桌面可用。|Huawei system launcher.\n"
      + "com.hihonor.android.launcher|u|BRAND:honor|荣耀系统桌面，冻结后无桌面可用。|Honor system launcher.\n"
      + "com.huawei.systemmanager|u|BRAND:huawei|华为手机管家与权限核心，严禁冻结。|Huawei System Manager & permission core.\n"
      + "com.hihonor.systemmanager|u|BRAND:honor|荣耀手机管家与权限核心，严禁冻结。|Honor System Manager & permission core.\n"
      + "com.huawei.powergenie|e|BRAND:huawei|华为省电精灵调度服务，冻结可能导致待机耗电升高。|Huawei PowerGenie power manager.\n"
      + "com.sec.android.app.launcher|u|BRAND:samsung|三星 One UI 系统桌面，冻结后无桌面可用。|Samsung One UI Home launcher.\n"
      + "com.samsung.android.kgclient|u|BRAND:samsung|三星 Knox Guard 组件，停用可能触发系统锁定或重启风险，请勿轻易操作。|Samsung Knox Guard client; disabling may trigger lock/bootloop.\n"
      + "com.samsung.android.lool|e|BRAND:samsung|三星设备维护（Device Care），冻结后电池与存储管理入口失效。|Samsung Device Care.";

    private static final Object LOCK = new Object();
    private static volatile String cachedRom;
    private static volatile String cachedBrand;
    private static volatile Map<String, BuiltinRule> builtinForDevice;
    private static volatile Map<String, String[]> downloadedMap;
    private static volatile Map<String, byte[]> exclusiveCipherMap;
    private static volatile boolean downloadedChecked;
    private static volatile String activeHomePkg = "";
    private static volatile String activeImePkg = "";
    private static volatile long runtimeCheckedAt = 0L;

    private PkgSafety() { }

    /** 本地系统属性只读探测（绝不上传）。 */
    private static String getProp(String key) {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Method m = sp.getMethod("get", String.class, String.class);
            Object v = m.invoke(null, key, "");
            return v == null ? "" : v.toString().trim();
        } catch (Throwable ignored) {
            return "";
        }
    }

    public static String detectBrand() {
        if (cachedBrand != null) return cachedBrand;
        String b = Build.BRAND == null ? "" : Build.BRAND.trim().toLowerCase(Locale.US);
        if (b.isEmpty() && Build.MANUFACTURER != null) {
            b = Build.MANUFACTURER.trim().toLowerCase(Locale.US);
        }
        cachedBrand = b;
        return b;
    }

    public static String detectRom() {
        if (cachedRom != null) return cachedRom;
        String rom = "aosp";
        String miOs = getProp("ro.mi.os.version.name");
        String miui = getProp("ro.miui.ui.version.name");
        String oplus = getProp("ro.build.version.oplusrom");
        String vivo = getProp("ro.vivo.os.version");
        String magic = getProp("ro.build.version.magic");
        String emui = getProp("ro.build.version.emui");
        String oneui = getProp("ro.build.version.oneui");
        String b = detectBrand();

        if (!miOs.isEmpty() || miui.toUpperCase(Locale.US).startsWith("OS")) {
            rom = "hyperos";
        } else if (!miui.isEmpty()) {
            rom = "miui";
        } else if (!oplus.isEmpty() || "oppo".equals(b) || "oneplus".equals(b) || "realme".equals(b)) {
            rom = "coloros";
        } else if (!vivo.isEmpty() || "vivo".equals(b) || "iqoo".equals(b)) {
            rom = "originos";
        } else if (!magic.isEmpty() || "honor".equals(b)) {
            rom = "magicos";
        } else if (!emui.isEmpty() || "huawei".equals(b)) {
            rom = "harmonyos";
        } else if (!oneui.isEmpty() || "samsung".equals(b)) {
            rom = "oneui";
        }
        cachedRom = rom;
        return rom;
    }

    private static int scopeSpecificity(String scope, String brand, String rom) {
        if ("ALL".equals(scope)) return 1;
        if (scope.startsWith("BRAND:")) {
            for (String b : scope.substring(6).split(",")) {
                if (b.equalsIgnoreCase(brand)) return 2;
            }
            return 0;
        }
        if (scope.startsWith("ROM:")) {
            for (String r : scope.substring(4).split(",")) {
                if (r.equalsIgnoreCase(rom)) return 3;
            }
            return 0;
        }
        return 0;
    }

    private static Map<String, BuiltinRule> getBuiltinMap() {
        Map<String, BuiltinRule> m = builtinForDevice;
        if (m != null) return m;
        synchronized (LOCK) {
            if (builtinForDevice != null) return builtinForDevice;
            String brand = detectBrand();
            String rom = detectRom();
            Map<String, BuiltinRule> map = new HashMap<String, BuiltinRule>();
            Map<String, Integer> specs = new HashMap<String, Integer>();
            for (String line : BUILTIN_RAW.split("\n")) {
                String[] f = line.split("\\|", 5);
                if (f.length < 5) continue;
                int sp = scopeSpecificity(f[2], brand, rom);
                if (sp <= 0) continue;
                for (String pk : f[0].split(",")) {
                    Integer old = specs.get(pk);
                    if (old == null || sp >= old.intValue()) {
                        map.put(pk, new BuiltinRule(pk, f[1], f[2], f[3], f[4]));
                        specs.put(pk, sp);
                    }
                }
            }
            builtinForDevice = map;
            return map;
        }
    }

    /** 刷新本机当前默认桌面与默认输入法（每 30 秒最多查一次）。 */
    private static void refreshRuntime(Context ctx) {
        if (ctx == null) return;
        long now = System.currentTimeMillis();
        if (now - runtimeCheckedAt < 30000L) return;
        runtimeCheckedAt = now;
        try {
            PackageManager pm = ctx.getPackageManager();
            Intent home = new Intent(Intent.ACTION_MAIN);
            home.addCategory(Intent.CATEGORY_HOME);
            ResolveInfo ri = pm.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
            if (ri != null && ri.activityInfo != null && ri.activityInfo.packageName != null) {
                String hp = ri.activityInfo.packageName;
                if (!"android".equals(hp)) activeHomePkg = hp;
            }
        } catch (Throwable ignored) { }
        try {
            String ime = Settings.Secure.getString(
                    ctx.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
            if (ime != null) {
                int slash = ime.indexOf('/');
                String ip = slash > 0 ? ime.substring(0, slash).trim() : ime.trim();
                if (!ip.isEmpty()) activeImePkg = ip;
            }
        } catch (Throwable ignored) { }
    }

    private static File cacheFile(Context ctx) {
        return new File(ctx.getFilesDir(), DATA_NAME);
    }

    private static File exCacheFile(Context ctx) {
        return new File(ctx.getFilesDir(), EX_DATA_NAME);
    }

    /** 若用户已下载识别库，按需加载到内存；独家库仅载入密文索引（绝不批量解密），未下载时零开销。 */
    public static void ensureLoaded(Context ctx) {
        if (ctx == null) return;
        refreshRuntime(ctx);
        getBuiltinMap();
        if (downloadedChecked) return;
        synchronized (LOCK) {
            if (downloadedChecked) return;
            downloadedChecked = true;
            File f = cacheFile(ctx);
            if (f.isFile() && f.length() > 0) {
                try {
                    Map<String, String[]> parsed = parseGzipFile(f);
                    downloadedMap = parsed;
                    Log.i(TAG, "已加载离线安全词典: " + parsed.size() + " 条");
                } catch (Throwable t) {
                    Log.w(TAG, "加载离线安全词典失败: " + t);
                    downloadedMap = null;
                }
            }
            if (ExKey.enabled()) {
                File ef = exCacheFile(ctx);
                if (ef.isFile() && ef.length() >= 16) {
                    try {
                        Map<String, byte[]> exParsed = parseExclusiveFile(ef);
                        exclusiveCipherMap = exParsed;
                        Log.i(TAG, "已加载独家密文索引: " + exParsed.size() + " 条");
                    } catch (Throwable t) {
                        Log.w(TAG, "加载独家密文索引失败: " + t);
                        exclusiveCipherMap = null;
                    }
                }
            }
        }
    }

    /**
     * 解析 MineApp 独家密文文件（MEX1）：文件与内存均只保存「12B 盲化索引标签 -> AES-GCM 密文块」，
     * 不含明文包名、不批量解密，仅在点击单个包规则按钮时按包名即时解密单条。
     */
    private static Map<String, byte[]> parseExclusiveFile(File f) throws Exception {
        long len = f.length();
        if (len < 16 || len > MAX_DOWNLOAD_BYTES) {
            throw new IllegalArgumentException("bad_ex_size");
        }
        byte[] raw = new byte[(int) len];
        FileInputStream fis = new FileInputStream(f);
        try {
            int off = 0;
            while (off < raw.length) {
                int r = fis.read(raw, off, raw.length - off);
                if (r <= 0) break;
                off += r;
            }
            if (off != raw.length) throw new IllegalArgumentException("truncated_ex");
        } finally {
            try { fis.close(); } catch (Throwable ignored) { }
        }
        if (raw[0] != 'M' || raw[1] != 'E' || raw[2] != 'X' || raw[3] != '1') {
            throw new IllegalArgumentException("bad_ex_magic");
        }
        int ver = ((raw[4] & 0xff) << 8) | (raw[5] & 0xff);
        if (ver != 1) throw new IllegalArgumentException("bad_ex_ver");
        int count = ((raw[8] & 0xff) << 24) | ((raw[9] & 0xff) << 16)
                | ((raw[10] & 0xff) << 8) | (raw[11] & 0xff);
        if (count < 0 || count > 50000) throw new IllegalArgumentException("bad_ex_count");
        Map<String, byte[]> out = new HashMap<String, byte[]>(Math.max(16, count * 2));
        int pos = 16;
        for (int i = 0; i < count; i++) {
            if (pos + 14 > raw.length) throw new IllegalArgumentException("bad_ex_rec");
            String tagHex = toHex(raw, pos, 12);
            pos += 12;
            int clen = ((raw[pos] & 0xff) << 8) | (raw[pos + 1] & 0xff);
            pos += 2;
            if (clen < 28 || clen > 4096 || pos + clen > raw.length) {
                throw new IllegalArgumentException("bad_ex_blob");
            }
            byte[] blob = new byte[clen];
            System.arraycopy(raw, pos, blob, 0, clen);
            pos += clen;
            out.put(tagHex, blob);
        }
        if (pos != raw.length) throw new IllegalArgumentException("trailing_ex");
        return out;
    }

    /** 按包名即时查询并解密单条 MineApp 独家反馈（返回 [level, desc, rom]，未命中返回 null）。 */
    private static String[] lookupExclusive(String pkg, boolean zh) {
        if (pkg == null || pkg.isEmpty() || !ExKey.enabled()) return null;
        Map<String, byte[]> m = exclusiveCipherMap;
        if (m == null || m.isEmpty()) return null;
        byte[] mk = ExKey.get();
        if (mk == null || mk.length != 32) return null;
        byte[] entryKey = null;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(mk, "HmacSHA256"));
            byte[] fullTag = mac.doFinal(("mineapp-ex-idx-v1|" + pkg).getBytes("UTF-8"));
            byte[] tag = Arrays.copyOf(fullTag, 12);
            byte[] blob = m.get(toHex(tag, 0, 12));
            if (blob == null || blob.length < 29) return null;

            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(mk);
            md.update(("|mineapp-ex-enc-v1|" + pkg).getBytes("UTF-8"));
            entryKey = md.digest();

            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(
                    Cipher.DECRYPT_MODE,
                    new SecretKeySpec(entryKey, "AES"),
                    new GCMParameterSpec(128, blob, 0, 12));
            cipher.updateAAD(tag);
            byte[] plain = cipher.doFinal(blob, 12, blob.length - 12);
            JSONArray arr = new JSONArray(new String(plain, "UTF-8"));
            if (arr.length() < 2) return null;
            String lv = arr.optString(0, "").trim().toLowerCase(Locale.US);
            if (!"u".equals(lv) && !"e".equals(lv) && !"a".equals(lv) && !"r".equals(lv)) lv = "";
            String zhTxt = arr.optString(1, "").trim();
            String enTxt = arr.length() > 2 ? arr.optString(2, "").trim() : "";
            String rom = arr.length() > 3 ? arr.optString(3, "").trim() : "";
            String desc = zh ? (zhTxt.isEmpty() ? enTxt : zhTxt) : (enTxt.isEmpty() ? zhTxt : enTxt);
            if (desc.isEmpty()) return null;
            return new String[] { lv, desc, rom };
        } catch (Throwable ignored) {
            return null;
        } finally {
            Arrays.fill(mk, (byte) 0);
            if (entryKey != null) Arrays.fill(entryKey, (byte) 0);
        }
    }

    private static String toHex(byte[] data, int off, int len) {
        StringBuilder sb = new StringBuilder(len * 2);
        for (int i = off; i < off + len; i++) {
            int v = data[i] & 0xff;
            if (v < 16) sb.append('0');
            sb.append(Integer.toHexString(v));
        }
        return sb.toString();
    }

    private static Map<String, String[]> parseGzipFile(File f) throws Exception {
        InputStream in = new GZIPInputStream(new FileInputStream(f));
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(65536);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            JSONObject root = new JSONObject(new String(bos.toByteArray(), "UTF-8"));
            JSONObject p = root.optJSONObject("p");
            Map<String, String[]> out = new HashMap<String, String[]>(p == null ? 16 : p.length() * 2);
            if (p != null) {
                Iterator<String> it = p.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    JSONArray arr = p.optJSONArray(k);
                    if (arr == null || arr.length() < 1) continue;
                    String lvl = arr.optString(0, "");
                    if (!"r".equals(lvl) && !"a".equals(lvl) && !"e".equals(lvl) && !"u".equals(lvl)) continue;
                    String zh = arr.length() > 1 ? arr.optString(1, "") : "";
                    String en = arr.length() > 2 ? arr.optString(2, "") : "";
                    out.put(k, new String[] { lvl, zh, en });
                }
            }
            return out;
        } finally {
            try { in.close(); } catch (Throwable ignored) { }
        }
    }

    /** 快速返回包的安全等级码：u / e / a / r，无记录返回空串。 */
    public static String levelOf(Context ctx, String pkg) {
        if (pkg == null || pkg.isEmpty()) return "";
        if (pkg.equals(activeHomePkg)) return "u";
        BuiltinRule b = getBuiltinMap().get(pkg);
        if (b != null && "u".equals(b.level)) return "u";
        String[] ex = lookupExclusive(pkg, true);
        if (ex != null && "u".equals(ex[0])) return "u";
        if (pkg.equals(activeImePkg)) return "e";
        if (b != null) return b.level;
        Map<String, String[]> d = downloadedMap;
        if (d != null) {
            String[] entry = d.get(pkg);
            if (entry != null && entry.length > 0) return entry[0];
        }
        if (ex != null && !ex[0].isEmpty()) return ex[0];
        return "";
    }

    /** 单个包的完整安全说明 JSON（规则浏览页调用默认不附带独家信息）。 */
    public static String infoJson(Context ctx, String pkg, boolean zh) {
        return infoJson(ctx, pkg, zh, false);
    }

    /**
     * 单个包的完整安全说明 JSON。
     * allowExclusive=false：规则浏览页专用，仅返回公开信源/内置红线；
     * allowExclusive=true ：主列表点开对应包规则按钮时按包名即时解密并附带 MineApp 独家反馈。
     */
    public static String infoJson(Context ctx, String pkg, boolean zh, boolean allowExclusive) {
        ensureLoaded(ctx);
        JSONObject o = new JSONObject();
        try {
            o.put("ok", true);
            o.put("pkg", pkg == null ? "" : pkg);
            if (pkg == null || pkg.isEmpty()) {
                o.put("level", "");
                return o.toString();
            }
            BuiltinRule b = getBuiltinMap().get(pkg);
            if (pkg.equals(activeHomePkg)) {
                o.put("level", "u");
                o.put("source", "runtime_home");
                o.put("desc", zh
                        ? "本机当前正在使用的默认桌面启动器。冻结后将失去桌面界面，可能导致黑屏或无法操作。"
                        : "Your active default Home launcher. Freezing it leaves no launcher and may cause a black screen.");
            } else if (b != null && "u".equals(b.level)) {
                o.put("level", "u");
                o.put("source", "builtin");
                o.put("scope", b.scope);
                o.put("desc", zh ? b.zh : b.en);
            } else if (pkg.equals(activeImePkg)) {
                o.put("level", "e");
                o.put("source", "runtime_ime");
                o.put("desc", zh
                        ? "本机当前启用的默认输入法。冻结后将无法弹出键盘输入文字，建议保留或先切换其他输入法。"
                        : "Your active default keyboard (IME). Freezing disables text input until another IME is enabled.");
            } else if (b != null) {
                o.put("level", b.level);
                o.put("source", "builtin");
                o.put("scope", b.scope);
                o.put("desc", zh ? b.zh : b.en);
            } else {
                Map<String, String[]> d = downloadedMap;
                String[] e = d == null ? null : d.get(pkg);
                if (e != null) {
                    o.put("level", e[0]);
                    o.put("source", "dict");
                    String text = zh
                            ? (e[1].isEmpty() ? e[2] : e[1])
                            : (e[2].isEmpty() ? e[1] : e[2]);
                    o.put("desc", text);
                } else {
                    o.put("level", "");
                    o.put("source", "");
                    o.put("desc", "");
                }
            }
            if (allowExclusive) {
                String[] ex = lookupExclusive(pkg, zh);
                if (ex != null) {
                    JSONObject exo = new JSONObject();
                    exo.put("level", ex[0]);
                    exo.put("desc", ex[1]);
                    exo.put("rom", ex[2]);
                    o.put("exclusive", exo);
                }
            }
        } catch (Throwable t) {
            return "{\"ok\":false}";
        }
        return o.toString();
    }

    /** 批量操作前检查：把选中包拆分为红线(u)、谨慎(e)与其余安全项，供防变砖确认框使用。 */
    public static String checkBatchJson(Context ctx, List<String> pkgs, boolean zh) {
        ensureLoaded(ctx);
        JSONObject o = new JSONObject();
        try {
            JSONArray crit = new JSONArray();
            JSONArray risky = new JSONArray();
            JSONArray rest = new JSONArray();
            for (String pkg : pkgs) {
                String lvl = levelOf(ctx, pkg);
                if ("u".equals(lvl) || "e".equals(lvl)) {
                    JSONObject item = new JSONObject(infoJson(ctx, pkg, zh, true));
                    JSONObject ex = item.optJSONObject("exclusive");
                    if (ex != null) {
                        String exDesc = ex.optString("desc", "");
                        if (item.optString("level", "").isEmpty()
                                || ("u".equals(lvl) && !"u".equals(item.optString("level", "")))) {
                            item.put("level", lvl);
                            if (!exDesc.isEmpty()) {
                                item.put("desc", (zh ? "[MineApp独家] " : "[MineApp Exclusive] ") + exDesc);
                            }
                        }
                    }
                    if ("u".equals(lvl)) crit.put(item);
                    else risky.put(item);
                } else {
                    rest.put(pkg);
                }
            }
            o.put("ok", true);
            o.put("critical", crit);
            o.put("risky", risky);
            o.put("safe_pkgs", rest);
        } catch (Throwable t) {
            return "{\"ok\":false}";
        }
        return o.toString();
    }

    /** 返回当前识别库与内置红线状态，供规则浏览页信息卡展示。 */
    public static String statusJson(Context ctx) {
        ensureLoaded(ctx);
        JSONObject o = new JSONObject();
        try {
            File f = ctx == null ? null : cacheFile(ctx);
            File ef = ctx == null ? null : exCacheFile(ctx);
            SharedPreferences sp = ctx == null ? null : ctx.getSharedPreferences(PREF_NAME, 0);
            Map<String, String[]> d = downloadedMap;
            Map<String, byte[]> ex = exclusiveCipherMap;
            boolean hasDict = f != null && f.isFile() && d != null && !d.isEmpty();
            long totalBytes = (hasDict && f != null ? f.length() : 0L)
                    + (ef != null && ef.isFile() ? ef.length() : 0L);
            o.put("ok", true);
            o.put("builtin_count", getBuiltinMap().size());
            o.put("downloaded", hasDict);
            o.put("count", hasDict ? d.size() : 0);
            o.put("ex_count", (hasDict && ex != null) ? ex.size() : 0);
            o.put("updated", (hasDict && sp != null) ? sp.getString("updated", "") : "");
            o.put("size_kb", hasDict ? Math.max(1L, (totalBytes + 512L) / 1024L) : 0L);
            o.put("rom", detectRom());
            o.put("brand", detectBrand());
            o.put("home_pkg", activeHomePkg);
        } catch (Throwable t) {
            return "{\"ok\":false}";
        }
        return o.toString();
    }

    /** 用户手动触发：从 www.mineapp.download/rules/ 拉取公开识别库与加密独家库并校验 SHA-256 后落盘。 */
    public static String download(Context ctx) {
        return downloadFromBase(ctx, BASE_URL);
    }

    /** 可测试入口：支持本地 HTTP 测试验证公开词典与加密独家库的元数据、解析与 SHA-256 校验链路。 */
    static String downloadFromBase(Context ctx, String baseUrl) {
        JSONObject o = new JSONObject();
        try {
            if (ctx == null) {
                o.put("ok", false);
                o.put("msg", "no_context");
                return o.toString();
            }
            String base = baseUrl.endsWith("/") ? baseUrl : (baseUrl + "/");
            byte[] metaBytes = httpGet(base + META_NAME, 128 * 1024);
            JSONObject meta = new JSONObject(new String(metaBytes, "UTF-8"));
            int ver = meta.optInt("v", 0);
            String expectedSha = meta.optString("sha256", "").trim().toLowerCase(Locale.US);
            String fileName = meta.optString("file", DATA_NAME).trim();
            String updated = meta.optString("updated", "").trim();
            if (ver != 1 || expectedSha.length() != 64
                    || fileName.contains("/") || fileName.contains("\\") || fileName.contains("..")) {
                o.put("ok", false);
                o.put("msg", "invalid_meta");
                return o.toString();
            }

            SharedPreferences sp = ctx.getSharedPreferences(PREF_NAME, 0);
            SharedPreferences.Editor ed = sp.edit();
            File target = cacheFile(ctx);
            boolean pubChanged = false;
            ensureLoaded(ctx);

            if (!target.isFile() || !expectedSha.equals(sp.getString("sha256", ""))
                    || downloadedMap == null || downloadedMap.isEmpty()) {
                byte[] gzBytes = httpGet(base + fileName, MAX_DOWNLOAD_BYTES);
                String actualSha = sha256Hex(gzBytes);
                if (!expectedSha.equals(actualSha)) {
                    o.put("ok", false);
                    o.put("msg", "sha256_mismatch");
                    return o.toString();
                }
                File tmp = new File(ctx.getFilesDir(), DATA_NAME + ".tmp");
                writeBytesAtomic(tmp, target, gzBytes);
                Map<String, String[]> parsed = parseGzipFile(target);
                if (parsed.isEmpty()) {
                    target.delete();
                    o.put("ok", false);
                    o.put("msg", "empty_dict");
                    return o.toString();
                }
                synchronized (LOCK) {
                    downloadedMap = parsed;
                    downloadedChecked = true;
                }
                ed.putString("sha256", actualSha)
                  .putString("updated", updated)
                  .putInt("count", parsed.size());
                pubChanged = true;
            }

            boolean exChanged = false;
            String exFile = meta.optString("ex_file", "").trim();
            String exExpectedSha = meta.optString("ex_sha256", "").trim().toLowerCase(Locale.US);
            File exTarget = exCacheFile(ctx);
            if (ExKey.enabled() && !exFile.isEmpty() && exExpectedSha.length() == 64
                    && !exFile.contains("/") && !exFile.contains("\\") && !exFile.contains("..")) {
                if (!exTarget.isFile() || !exExpectedSha.equals(sp.getString("ex_sha256", ""))
                        || exclusiveCipherMap == null) {
                    try {
                        byte[] exBytes = httpGet(base + exFile, MAX_DOWNLOAD_BYTES);
                        String exActualSha = sha256Hex(exBytes);
                        if (exExpectedSha.equals(exActualSha)) {
                            File exTmp = new File(ctx.getFilesDir(), EX_DATA_NAME + ".tmp");
                            FileOutputStream fos = new FileOutputStream(exTmp);
                            try { fos.write(exBytes); } finally { fos.close(); }
                            Map<String, byte[]> exParsed = parseExclusiveFile(exTmp);
                            if (exTarget.exists()) exTarget.delete();
                            if (!exTmp.renameTo(exTarget)) {
                                FileOutputStream out = new FileOutputStream(exTarget);
                                try { out.write(exBytes); } finally { out.close(); }
                                exTmp.delete();
                            }
                            synchronized (LOCK) {
                                exclusiveCipherMap = exParsed;
                            }
                            ed.putString("ex_sha256", exActualSha)
                              .putInt("ex_count", exParsed.size());
                            exChanged = true;
                        }
                    } catch (Throwable exErr) {
                        Log.w(TAG, "同步独家密文库失败（保留公开库）: " + exErr);
                    }
                }
            }
            if (pubChanged || exChanged) ed.apply();

            int pubCount = downloadedMap == null ? 0 : downloadedMap.size();
            int exCount = exclusiveCipherMap == null ? 0 : exclusiveCipherMap.size();
            long totalBytes = (target.isFile() ? target.length() : 0L)
                    + (exTarget.isFile() ? exTarget.length() : 0L);

            o.put("ok", true);
            o.put("up_to_date", !pubChanged && !exChanged);
            o.put("count", pubCount);
            o.put("ex_count", exCount);
            o.put("updated", updated);
            o.put("size_kb", Math.max(1L, (totalBytes + 512L) / 1024L));
            return o.toString();
        } catch (Throwable t) {
            Log.w(TAG, "下载安全识别库失败: " + t);
            try {
                o.put("ok", false);
                o.put("msg", t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage());
                return o.toString();
            } catch (Throwable ignored) {
                return "{\"ok\":false}";
            }
        }
    }

    private static void writeBytesAtomic(File tmp, File target, byte[] data) throws Exception {
        FileOutputStream fos = new FileOutputStream(tmp);
        try {
            fos.write(data);
        } finally {
            fos.close();
        }
        if (target.exists()) target.delete();
        if (!tmp.renameTo(target)) {
            FileOutputStream out = new FileOutputStream(target);
            try { out.write(data); } finally { out.close(); }
            tmp.delete();
        }
    }

    /** 规则浏览页：合并本机运行时保护 + 内置红线 + 可选词典，支持按等级筛选、关键词检索与分页。 */
    public static String browseJson(Context ctx, String query, String levelFilter, int offset, int limit, boolean zh) {
        ensureLoaded(ctx);
        JSONObject o = new JSONObject();
        try {
            if (offset < 0) offset = 0;
            if (limit <= 0 || limit > 120) limit = 60;
            String q = query == null ? "" : query.trim().toLowerCase(Locale.US);
            String lf = levelFilter == null ? "" : levelFilter.trim().toLowerCase(Locale.US);

            // 按优先级合并去重：runtime_home > builtin(u) > runtime_ime > builtin(other) > dict
            LinkedHashMap<String, String[]> merged = new LinkedHashMap<String, String[]>();
            if (activeHomePkg != null && !activeHomePkg.isEmpty()) {
                merged.put(activeHomePkg, new String[] {
                    "u", "runtime_home",
                    zh ? "本机当前默认桌面启动器，冻结后可能无法返回桌面。"
                       : "Active default Home launcher on this device."
                });
            }
            Map<String, BuiltinRule> builtin = getBuiltinMap();
            for (Map.Entry<String, BuiltinRule> e : builtin.entrySet()) {
                BuiltinRule b = e.getValue();
                if ("u".equals(b.level) && !merged.containsKey(e.getKey())) {
                    merged.put(e.getKey(), new String[] { "u", "builtin", zh ? b.zh : b.en });
                }
            }
            if (activeImePkg != null && !activeImePkg.isEmpty() && !merged.containsKey(activeImePkg)) {
                merged.put(activeImePkg, new String[] {
                    "e", "runtime_ime",
                    zh ? "本机当前默认输入法，冻结后将无法弹出键盘。"
                       : "Active default keyboard (IME) on this device."
                });
            }
            for (Map.Entry<String, BuiltinRule> e : builtin.entrySet()) {
                if (!merged.containsKey(e.getKey())) {
                    BuiltinRule b = e.getValue();
                    merged.put(e.getKey(), new String[] { b.level, "builtin", zh ? b.zh : b.en });
                }
            }
            Map<String, String[]> dict = downloadedMap;
            if (dict != null) {
                for (Map.Entry<String, String[]> e : dict.entrySet()) {
                    if (merged.containsKey(e.getKey())) continue;
                    String[] v = e.getValue();
                    if (v == null || v.length == 0) continue;
                    String text = zh
                            ? ((v.length > 1 && !v[1].isEmpty()) ? v[1] : (v.length > 2 ? v[2] : ""))
                            : ((v.length > 2 && !v[2].isEmpty()) ? v[2] : (v.length > 1 ? v[1] : ""));
                    merged.put(e.getKey(), new String[] { v[0], "dict", text });
                }
            }

            int cAll = 0, cU = 0, cE = 0, cA = 0, cR = 0;
            List<Map.Entry<String, String[]>> matched = new ArrayList<Map.Entry<String, String[]>>();
            for (Map.Entry<String, String[]> e : merged.entrySet()) {
                String pkg = e.getKey();
                String[] v = e.getValue();
                String lv = v[0];
                String desc = v[2] == null ? "" : v[2];
                if (!q.isEmpty()) {
                    if (!pkg.toLowerCase(Locale.US).contains(q)
                            && !desc.toLowerCase(Locale.US).contains(q)) {
                        continue;
                    }
                }
                cAll++;
                if ("u".equals(lv)) cU++;
                else if ("e".equals(lv)) cE++;
                else if ("a".equals(lv)) cA++;
                else if ("r".equals(lv)) cR++;
                if (!lf.isEmpty() && !lf.equals(lv)) continue;
                matched.add(e);
            }

            Collections.sort(matched, new Comparator<Map.Entry<String, String[]>>() {
                private int rank(String lv, String src) {
                    int base = "u".equals(lv) ? 0 : "e".equals(lv) ? 1 : "a".equals(lv) ? 2 : 3;
                    int s = ("runtime_home".equals(src) || "runtime_ime".equals(src)) ? 0
                            : "builtin".equals(src) ? 1 : 2;
                    return base * 10 + s;
                }
                @Override
                public int compare(Map.Entry<String, String[]> a, Map.Entry<String, String[]> b) {
                    int ra = rank(a.getValue()[0], a.getValue()[1]);
                    int rb = rank(b.getValue()[0], b.getValue()[1]);
                    if (ra != rb) return ra - rb;
                    return a.getKey().compareToIgnoreCase(b.getKey());
                }
            });

            int total = matched.size();
            int end = Math.min(total, offset + limit);
            JSONArray arr = new JSONArray();
            for (int i = offset; i < end; i++) {
                Map.Entry<String, String[]> e = matched.get(i);
                String[] v = e.getValue();
                JSONObject it = new JSONObject();
                it.put("pkg", e.getKey());
                it.put("level", v[0]);
                it.put("source", v[1]);
                it.put("desc", v[2] == null ? "" : v[2]);
                arr.put(it);
            }

            JSONObject counts = new JSONObject();
            counts.put("all", cAll);
            counts.put("u", cU);
            counts.put("e", cE);
            counts.put("a", cA);
            counts.put("r", cR);

            o.put("ok", true);
            o.put("total", total);
            o.put("offset", offset);
            o.put("has_more", end < total);
            o.put("counts", counts);
            o.put("items", arr);
            return o.toString();
        } catch (Throwable t) {
            return "{\"ok\":false}";
        }
    }

    /** 用户主动提交某包的卸载/归档影响反馈至官网 feedback.mineapp.download（纯按需单次 POST，零后台开销）。 */
    public static String submitFeedback(Context ctx, String pkg, String label,
                                        String level, String note, String lang) {
        JSONObject o = new JSONObject();
        HttpURLConnection c = null;
        try {
            String p = pkg == null ? "" : pkg.trim();
            String n = note == null ? "" : note.trim();
            String lv = level == null ? "" : level.trim().toLowerCase(Locale.US);
            if (p.length() < 2 || n.length() < 2) {
                o.put("ok", false);
                o.put("msg", "note_too_short");
                return o.toString();
            }
            if (!"u".equals(lv) && !"e".equals(lv) && !"a".equals(lv) && !"r".equals(lv)) lv = "";
            String appVer = "";
            if (ctx != null) {
                try {
                    appVer = ctx.getPackageManager()
                            .getPackageInfo(ctx.getPackageName(), 0).versionName;
                } catch (Throwable ignored) { }
            }
            JSONObject body = new JSONObject();
            body.put("pkg", p);
            body.put("label", label == null ? "" : label.trim());
            body.put("level", lv);
            body.put("note", n.length() > 450 ? n.substring(0, 450) : n);
            body.put("rom", detectRom());
            body.put("brand", detectBrand());
            body.put("model", Build.MODEL == null ? "" : Build.MODEL.trim());
            body.put("sdk", Build.VERSION.SDK_INT);
            body.put("app_ver", appVer == null ? "" : appVer);
            body.put("lang", "en".equals(lang) ? "en" : "zh");

            byte[] payload = body.toString().getBytes("UTF-8");
            c = (HttpURLConnection) new URL(FEEDBACK_URL).openConnection();
            c.setRequestMethod("POST");
            c.setConnectTimeout(12000);
            c.setReadTimeout(12000);
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            c.setRequestProperty("User-Agent", "MineApp");
            c.getOutputStream().write(payload);
            c.getOutputStream().flush();

            int code = c.getResponseCode();
            InputStream in = (code >= 200 && code < 400) ? c.getInputStream() : c.getErrorStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            if (in != null) {
                byte[] buf = new byte[4096];
                int r;
                while ((r = in.read(buf)) > 0 && bos.size() < 16384) bos.write(buf, 0, r);
                in.close();
            }
            String respText = new String(bos.toByteArray(), "UTF-8");
            if (code == 200) {
                try {
                    JSONObject res = new JSONObject(respText);
                    if (res.optBoolean("ok")) return res.toString();
                } catch (Throwable ignored) { }
                o.put("ok", true);
                return o.toString();
            }
            o.put("ok", false);
            o.put("code", code);
            o.put("msg", code == 429 ? "rate_limited" : ("HTTP " + code));
            return o.toString();
        } catch (Throwable t) {
            try {
                o.put("ok", false);
                o.put("msg", t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage());
            } catch (Throwable ignored) { }
            return o.toString();
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** 清除已下载的公开离线识别库与独家密文库（保留内置防变砖红线）。 */
    public static String clear(Context ctx) {
        JSONObject o = new JSONObject();
        try {
            if (ctx != null) {
                File f = cacheFile(ctx);
                if (f.exists()) f.delete();
                File tmp = new File(ctx.getFilesDir(), DATA_NAME + ".tmp");
                if (tmp.exists()) tmp.delete();
                File ef = exCacheFile(ctx);
                if (ef.exists()) ef.delete();
                File etmp = new File(ctx.getFilesDir(), EX_DATA_NAME + ".tmp");
                if (etmp.exists()) etmp.delete();
                ctx.getSharedPreferences(PREF_NAME, 0).edit().clear().apply();
            }
            synchronized (LOCK) {
                downloadedMap = null;
                exclusiveCipherMap = null;
                downloadedChecked = true;
            }
            o.put("ok", true);
            o.put("builtin_count", getBuiltinMap().size());
            return o.toString();
        } catch (Throwable t) {
            return "{\"ok\":false}";
        }
    }

    private static byte[] httpGet(String urlStr, int maxBytes) throws Exception {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(urlStr).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(25000);
            c.setRequestProperty("User-Agent", "MineApp");
            c.setRequestProperty("Accept-Encoding", "identity");
            int code = c.getResponseCode();
            if (code != 200) throw new RuntimeException("HTTP " + code);
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream(32768);
            byte[] buf = new byte[8192];
            int total = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > maxBytes) throw new RuntimeException("response_too_large");
                bos.write(buf, 0, n);
            }
            in.close();
            return bos.toByteArray();
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private static String sha256Hex(byte[] data) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] d = md.digest(data);
        StringBuilder sb = new StringBuilder(64);
        for (int i = 0; i < d.length; i++) {
            int v = d[i] & 0xff;
            if (v < 16) sb.append('0');
            sb.append(Integer.toHexString(v));
        }
        return sb.toString();
    }
}
