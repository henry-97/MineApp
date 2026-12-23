package com.henry.appmanager;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;

/**
 * 桌面归档快捷方式的透明中转 Activity。
 *
 * 用户点击由「建标」创建的桌面图标后：
 *  1) 不展示任何界面、不进最近任务；
 *  2) 按目标应用的原归档方式（disable-user → pm enable；系统 uninstall --user 0 →
 *     cmd package install-existing）临时还原并登记到 ArchiveShortcut；
 *  3) 立刻拉起目标应用，随后销毁自身；退出前台后按设置的保活时长（默认 30 秒，最高 6 小时）自动按原方式重新归档。
 */
public class LaunchProxyActivity extends Activity {

    private static final String TAG = "LaunchProxy";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent it = getIntent();
        final String pkg = it == null ? null : it.getStringExtra(ArchiveShortcut.EXTRA_PKG);
        if (pkg == null || pkg.trim().isEmpty()) {
            finish();
            return;
        }
        final Context app = getApplicationContext();
        ensureKeepAliveRunning(app);

        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    handleLaunch(app, pkg.trim());
                } catch (Throwable t) {
                    Log.w(TAG, "临时启动异常 " + pkg + ": " + t);
                    ArchiveShortcut.showToast(app, "临时启动失败：" + t.getMessage());
                } finally {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (!isFinishing()) finish();
                        }
                    });
                }
            }
        }, "shortcut-launch").start();
    }

    private static void ensureKeepAliveRunning(Context app) {
        try {
            Intent svc = new Intent(app, KeepAliveService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                app.startForegroundService(svc);
            } else {
                app.startService(svc);
            }
        } catch (Throwable ignored) { }
    }

    private static void handleLaunch(Context app, String pkg) {
        ArchiveShortcut.syncChannelFromPrefs(app);
        AdbService svc = AdbService.shared(app, new AdbClient.Log() {
            @Override public void line(String msg) { }
        });

        boolean alreadyTempAwake = ArchiveShortcut.isTempAwake(app, pkg);
        String restoredMode = null;

        // 即便已在 temp_awake 名单里，若外部已将其重新禁用/卸载/暂停导致无法正常启动，
        // 仍重新走一遍 wakeTempArchived 确保点击快捷方式必然能拉起应用。
        boolean needWake = !alreadyTempAwake;
        if (alreadyTempAwake) {
            try {
                PackageManager pmCheck = app.getPackageManager();
                if (pmCheck.getLaunchIntentForPackage(pkg) == null) {
                    needWake = true;
                } else {
                    android.content.pm.ApplicationInfo ai = pmCheck.getApplicationInfo(pkg, 0);
                    if (ai != null && (ai.flags & android.content.pm.ApplicationInfo.FLAG_SUSPENDED) != 0) {
                        needWake = true;
                    }
                }
            } catch (Throwable ignored) {
                needWake = true;
            }
        }

        if (needWake) {
            restoredMode = svc.wakeTempArchived(pkg);
            if (restoredMode == null) {
                ArchiveShortcut.showToast(app, "调试通道未连接，请先打开 MineApp 连接");
                return;
            }
            if (ArchiveShortcut.MODE_DISABLE.equals(restoredMode)
                    || ArchiveShortcut.MODE_UNINSTALL.equals(restoredMode)
                    || ArchiveShortcut.MODE_SUSPEND.equals(restoredMode)) {
                ArchiveShortcut.onTempLaunched(app, pkg, restoredMode);
            } else if (alreadyTempAwake) {
                ArchiveShortcut.refreshTempLaunch(app, pkg);
            }
        } else {
            // 仍在临时唤醒/倒计时窗口内再次点击快捷方式：保留原归档模式并刷新计时、取消倒计时
            ArchiveShortcut.refreshTempLaunch(app, pkg);
        }

        // 等 PackageManager 刷新出启用后的启动入口（disable→enable 通常 50~150ms；
        // install-existing 在部分 ROM 上本进程 PM 缓存刷新较慢，最多等 500ms 即刻转 shell 启动，秒进不干等）
        PackageManager pm = app.getPackageManager();
        Intent launch = null;
        int maxWait = ArchiveShortcut.MODE_UNINSTALL.equals(restoredMode) ? 5 : 12;
        for (int i = 0; i < maxWait; i++) {
            try {
                launch = pm.getLaunchIntentForPackage(pkg);
                if (launch != null) break;
            } catch (Throwable ignored) { }
            try { Thread.sleep(100); } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                break;
            }
        }

        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            try {
                app.startActivity(launch);
                Log.i(TAG, "已通过快捷方式启动: " + pkg + " mode=" + restoredMode);
                return;
            } catch (Throwable t) {
                Log.w(TAG, "startActivity 失败，改走 shell 启动 " + pkg + ": " + t);
            }
        }

        // 兜底：部分系统应用刚 install-existing 后通过 monkey 直接拉起最稳
        String out = svc.shellQuick(
                "monkey -p " + pkg + " -c android.intent.category.LAUNCHER 1 2>&1", 6000);
        Log.i(TAG, "shell 兜底启动 " + pkg + " -> " + (out == null ? "" : out.trim()));
    }
}
