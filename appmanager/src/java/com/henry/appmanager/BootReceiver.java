package com.henry.appmanager;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * 开机广播接收器：重启解锁后若用户已开启「重启自恢复」且具备前置条件
 * （Android 11+、已有无线配对密钥、持有 WRITE_SECURE_SETTINGS）：
 *   1. 统一登记 JobScheduler「连上任意 WLAN（不要求外网）即恢复本地 ADB 5555」任务；
 *   2. 若开机瞬间已连上 WLAN，同时用 goAsync() 在后台线程立刻触发一次恢复，免去 Job 排队等待。
 *      （AdbAutoRecover 内部用 AtomicBoolean 去重，恢复成功后自动取消 Job。）
 */
public class BootReceiver extends BroadcastReceiver {

    private static final String TAG = "AdbAutoRecover";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        String action = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)) {
            return;
        }
        final Context app = context.getApplicationContext() != null
                ? context.getApplicationContext() : context;
        if (!AdbAutoRecover.supported() || !AdbAutoRecover.isEnabled(app)) return;
        if (!AdbAutoRecover.isReady(app)) {
            Log.i(TAG, "收到 BOOT_COMPLETED，但尚未完成无线配对或未授予 WRITE_SECURE_SETTINGS，跳过自动恢复");
            return;
        }
        Log.i(TAG, "收到 BOOT_COMPLETED，启动/登记 WLAN 自动恢复 ADB 5555");
        if (AdbService.isWifiConnected(app)) {
            final PendingResult pr = goAsync();
            new Thread(new Runnable() {
                @Override public void run() {
                    boolean ok = false;
                    try {
                        ok = AdbAutoRecover.recoverBlocking(app, "boot", false);
                    } catch (Throwable t) {
                        Log.w(TAG, "boot 即时恢复异常: " + t);
                    } finally {
                        if (!ok && AdbAutoRecover.isEnabled(app) && AdbAutoRecover.isReady(app)) {
                            AdbAutoRecover.scheduleWhenWifiConnected(app);
                        }
                        try { pr.finish(); } catch (Throwable ignored) { }
                    }
                }
            }, "adb-boot-recover").start();
        } else {
            AdbAutoRecover.scheduleWhenWifiConnected(app);
        }
    }
}
