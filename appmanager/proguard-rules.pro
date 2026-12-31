# R8 全程序裁剪与优化规则（经典版 + 多通道版共用）
# 无 Gradle 流水线通过 build-tools/35.0.0/lib/d8.jar 内置的 com.android.tools.r8.R8 调用。

-allowaccessmodification
-repackageclasses ''
-overloadaggressively
-keepattributes RuntimeVisibleAnnotations

# 避免 Shizuku JAR 中的可选编译期注解引发告警
-dontwarn androidx.**
-dontwarn android.annotation.**
-dontwarn moe.shizuku.**
-dontwarn rikka.shizuku.**
-dontwarn rikka.sui.**

# 1. AndroidManifest 声明的全部四大组件（仅保留类名与无参构造，框架覆写方法由 R8 按 android.jar 自动保留，
#    其余私有方法与字段允许 R8 自由内联、混淆与裁剪，大幅压减 DEX 体积）
-keep public class com.henry.appmanager.MainActivity { public <init>(); }
-keep public class com.henry.appmanager.TerminalActivity { public <init>(); }
-keep public class com.henry.appmanager.LaunchProxyActivity { public <init>(); }
-keep public class com.henry.appmanager.KeepAliveService { public <init>(); }
-keep public class com.henry.appmanager.BootReceiver { public <init>(); }
-keep public class com.henry.appmanager.BootPeer { public <init>(); }
-keep public class com.henry.appmanager.AdbRecoverJobService { public <init>(); }
-keep public class com.henry.appmanager.SystemOptimizeJob { public <init>(); }
-keep public class com.henry.appmanager.MineAppAccessibilityService { public <init>(); }
-keep public class com.henry.appmanager.RelayProvider { public <init>(); }
-keep public class com.henry.appmanager.LogShareProvider { public <init>(); }

# 2. WebView @JavascriptInterface 入口（必须保留方法名与 RuntimeVisibleAnnotations）
-keepclassmembers class com.henry.appmanager.Bridge {
    @android.webkit.JavascriptInterface <methods>;
}

# 3. 多通道版 Shizuku 通道（经典版不输入 Shizuku JAR，以下规则自动跳过）
#    仅保留 Manifest Provider 构造、Parcelable BinderContainer、反射调用的 Shizuku.newProcess
#    以及应用侧回调 Stub；客户端未用到的 IShizukuService / IRemoteProcess 服务端 Stub 与其余 AIDL 方法交由 R8 树摇裁剪。
-keep public class rikka.shizuku.ShizukuProvider { public <init>(); }
-keep class moe.shizuku.api.BinderContainer { *; }
-keepclassmembers class rikka.shizuku.Shizuku {
    *** newProcess(java.lang.String[], java.lang.String[], java.lang.String);
}
-keep class moe.shizuku.server.IShizukuApplication$Stub { *; }

# 4. Parcelable CREATOR（系统反序列化跨进程对象必需）
-keepclassmembers class * implements android.os.Parcelable {
    public static final android.os.Parcelable$Creator CREATOR;
}

# 5. L3 Binder 卸载入口（由 shell/Shizuku 通过 app_process 直接调用，不可混淆或裁剪）
-keep public class com.henry.appmanager.BinderUninstaller {
    public static void main(java.lang.String[]);
}
-keep public class com.henry.appmanager.BinderRestore {
    public static void main(java.lang.String[]);
}
-keep public class com.henry.appmanager.BoostWorker {
    public static void main(java.lang.String[]);
}
-keep public class com.henry.appmanager.StateReader {
    public static void main(java.lang.String[]);
}
