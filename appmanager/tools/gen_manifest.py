# -*- coding: utf-8 -*-
"""生成 src/AndroidManifest.xml。

桌面入口 = 2 种名称 × 6 套图标 = 12 个 activity-alias，同一时间只启用一个。
Android 无法在运行时改 label / icon，只能靠切换 alias 实现「App 内换名、换图标」。
alias 名规律：Alias<Mine|Mgr><Sq|Cl><G|Y|K>，例如 AliasMineSqG、AliasMgrClK。

🔴 组件名必须写**全限定类名**（com.henry.appmanager.MainActivity），不能用 ".MainActivity"。
   多通道版靠 aapt2 的 --rename-manifest-package 改 applicationId，相对写法会
   解析成 <新包名>.MainActivity —— 那个类不存在，装上就是点不开。

改图标清单时同步改这里和 tools/gen_icon.py 的 SHAPES / COLORS。
"""
import os
import sys

BASE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(BASE, "src", "AndroidManifest.xml")

NAMES = [("Mine", "Mine App"), ("Mgr", "应用管理器")]
KEYS = ["sq_g", "sq_y", "sq_k", "cl_g", "cl_y", "cl_k"]
DEFAULT_ALIAS = "AliasMineSqG"

HEAD = '''<?xml version="1.0" encoding="utf-8"?>
<!-- 由 tools/gen_manifest.py 生成，不要手改；改完跑一次 gen_manifest.py。 -->
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="com.henry.appmanager"
    android:versionCode="277"
    android:versionName="5.7.7">

    <uses-sdk android:minSdkVersion="26" android:targetSdkVersion="35" />

    <uses-permission android:name="android.permission.INTERNET" />
    <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />
    <uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
    <uses-permission android:name="android.permission.FOREGROUND_SERVICE_SPECIAL_USE" />
    <uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
    <uses-permission android:name="android.permission.PACKAGE_USAGE_STATS" />
    <uses-permission android:name="android.permission.RECEIVE_BOOT_COMPLETED" />
    <uses-permission android:name="android.permission.WRITE_SECURE_SETTINGS" />
    <uses-permission android:name="com.android.launcher.permission.INSTALL_SHORTCUT" />
    <!-- 应用管理器必须能列出全部应用才能取到真实应用名（否则 Android 11+ 只返回
         与自身有交互的少数包，绝大多数应用只能显示包名） -->
    <uses-permission android:name="android.permission.QUERY_ALL_PACKAGES" />
    <!-- Shizuku：客户端侧只需要这两个声明，provider 组件由对方 App 提供 -->
    <uses-permission android:name="moe.shizuku.manager.permission.API_V23" />

    <application
        android:label="Mine App"
        android:icon="@mipmap/ic_launcher"
        android:roundIcon="@mipmap/ic_launcher"
        android:theme="@android:style/Theme.Material.Light.NoActionBar"
        android:allowBackup="false">
        <meta-data
            android:name="moe.shizuku.client.V3_SUPPORT"
            android:value="true" />

        <!-- 🔴 必须声明这个 provider：Shizuku 是通过它把 binder 交给客户端的。
             不声明的话 pingBinder() 恒为 false —— 表现为「Shizuku 里已授权，
             但 App 一直说 Shizuku 未运行」，PC 端授权了也会显示「调试未连接」。 -->
        <provider
            android:name="rikka.shizuku.ShizukuProvider"
            android:authorities="__SHIZUKU_AUTHORITY__"
            android:enabled="true"
            android:exported="true"
            android:multiprocess="false"
            android:permission="android.permission.INTERACT_ACROSS_USERS_FULL" />

        <activity
            android:name="com.henry.appmanager.MainActivity"
            android:exported="true"
            android:configChanges="orientation|screenSize|keyboardHidden" />

        <!-- 归档快捷方式（「建标」）的透明中转页：点击后按原归档方式临时还原并拉起应用，
             不进最近任务、不闪现主界面；全限定类名兼容多通道版 rename-manifest-package。 -->
        <activity
            android:name="com.henry.appmanager.LaunchProxyActivity"
            android:exported="true"
            android:excludeFromRecents="true"
            android:noHistory="true"
            android:taskAffinity=""
            android:theme="@android:style/Theme.Translucent.NoTitleBar" />

        <!-- 命令中继：给同签名的 Lighto 复用 shell 通道。
             🔴 authority 只能各版本写一个（__RELAY_AUTHORITY__ 由脚本按版本拼）：
                两个版本若声明同一个 authority，先装的会占住，后装的直接
                INSTALL_FAILED_CONFLICTING_PROVIDER —— 而这两个版本本来是要共存的。
             🔴 android:name 必须是全限定类名：多通道版走 aapt2 的 rename-manifest-package，
                相对名会被改写成 com.henry.appmanager.multi.RelayProvider，类不存在。 -->
        <provider
            android:name="com.henry.appmanager.RelayProvider"
            android:authorities="__RELAY_AUTHORITY__"
            android:exported="true"
            android:enabled="true" />

        <!-- 只服务一个文件：外部目录里的更新包。
             系统安装器在 Android 11+ 只接受 content:// 方案（file:// 会 unable to resolve），
             所以拉起安装器时由本 provider 提供 URI，用 URI 临时授权给安装器读。 -->
        <provider
            android:name="com.henry.appmanager.ApkProvider"
            android:authorities="__APK_AUTHORITY__"
            android:exported="false"
            android:enabled="true"
            android:grantUriPermissions="true" />



        <!-- 12 个桌面入口：名称 × 图标，同一时间只启用一个 -->
'''

ALIAS = '''        <activity-alias
            android:name=".%s"
            android:targetActivity="com.henry.appmanager.MainActivity"
            android:exported="true"
            android:enabled="%s"
            android:label="%s"
            android:icon="@mipmap/ic_launcher_%s"
            android:roundIcon="@mipmap/ic_launcher_%s">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity-alias>
'''

TAIL = '''
        <service
            android:name="com.henry.appmanager.KeepAliveService"
            android:exported="false"
            android:foregroundServiceType="specialUse">
            <property
                android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE"
                android:value="显示电池与应用状态并保持用户选择的性能模式" />
        </service>

        <!-- 重启后自动恢复本地 ADB 5555：开机登记 WLAN Job，连上任意已信任 WLAN（无需外网）即自动恢复。
             全限定类名兼容多通道版 rename-manifest-package。 -->
        <receiver
            android:name="com.henry.appmanager.BootReceiver"
            android:exported="true"
            android:enabled="true">
            <intent-filter>
                <action android:name="android.intent.action.BOOT_COMPLETED" />
            </intent-filter>
        </receiver>

        <service
            android:name="com.henry.appmanager.AdbRecoverJobService"
            android:exported="false"
            android:permission="android.permission.BIND_JOB_SERVICE" />

        <!-- 无障碍服务：只为「读取桌面控件树」而存在，不订阅事件内容。
             作用是把 uiautomator dump（1.5~3 秒/次）换成直接读节点树（几十毫秒/次）。 -->
        <service
            android:name="com.henry.appmanager.MineAppAccessibilityService"
            android:exported="true"
            android:label="@string/a11y_label"
            android:permission="android.permission.BIND_ACCESSIBILITY_SERVICE">
            <intent-filter>
                <action android:name="android.accessibilityservice.AccessibilityService" />
            </intent-filter>
            <meta-data
                android:name="android.accessibilityservice"
                android:resource="@xml/a11y_service" />
        </service>
    </application>
</manifest>
'''


EDITION = (sys.argv[1] if len(sys.argv) > 1 else "main").lower()
if EDITION not in ("main", "multi", "next", "mig1", "mig2"):
    EDITION = "main"

# 各版本最终包名（aapt2 rename 后）。mig1/mig2 是**迁移包**：
# 包名和现役版完全一样（靠 pm install -r 覆盖安装溜进用户手机），
# 只是多编译进一个「自动迁移到 .next」的开关（见 BuildCfg.MIGRATE）。
PKG_OF = {
    "main": "com.henry.appmanager",
    "mig1": "com.henry.appmanager",
    "multi": "com.henry.appmanager.multi",
    "mig2": "com.henry.appmanager.multi",
    "next": "com.henry.appmanager.next",
}


def main():
    out = [HEAD]
    for tag, label in NAMES:
        for key in KEYS:
            parts = key.split("_")
            name = "Alias%s%s%s" % (tag, parts[0].capitalize(), parts[1].upper())
            out.append(ALIAS % (name, "true" if name == DEFAULT_ALIAS else "false",
                                label, key, key))
    out.append(TAIL)
    # provider 的 authority 是字面量、不会被 rename 重写，所以在这里就按版本拼好。
    # 🔴 authority 必须跟着包名走：两个包同时装着时，同名 authority 会直接
    #    INSTALL_FAILED_CONFLICTING_PROVIDER。
    pkg = PKG_OF[EDITION]
    body = "".join(out).replace("__SHIZUKU_AUTHORITY__", pkg + ".shizuku")
    body = body.replace("__RELAY_AUTHORITY__", pkg + ".relay")
    body = body.replace("__APK_AUTHORITY__", pkg + ".apk")
    with open(OUT, "w", encoding="utf-8", newline="\n") as f:
        f.write(body)
    print("manifest ok  aliases=%d  default=%s" % (len(NAMES) * len(KEYS), DEFAULT_ALIAS))


if __name__ == "__main__":
    main()
