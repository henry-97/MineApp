package com.henry.appmanager;

import android.app.job.JobParameters;
import android.app.job.JobService;
import android.content.Context;
import android.util.Log;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * 由 JobScheduler 在连上任意 WLAN（不要求外网连通）时唤醒：
 * 临时打开 adb_wifi_enabled → mDNS 发现端口 → TLS 下发 tcpip:<port> → 关闭 adb_wifi_enabled。
 * 成功后本地 127.0.0.1:5555 持久生效，即便随后关掉 Wi-Fi 也能一直使用直到下次重启。
 */
public class AdbRecoverJobService extends JobService {

    private static final String TAG = "AdbAutoRecover";
    /** 单次启动周期内最多重试 3 次，避免异常情况下反复拉起 */
    private static final int MAX_RETRIES = 3;
    private static final AtomicInteger RETRIES = new AtomicInteger(0);

    private volatile boolean stopped;

    @Override
    public boolean onStartJob(final JobParameters params) {
        stopped = false;
        final Context app = getApplicationContext();
        if (!AdbAutoRecover.supported() || !WifiAdbGate.canSchedule(app) || !AdbAutoRecover.isReady(app)) {
            return false;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                boolean reschedule = false;
                try {
                    boolean ok = AdbAutoRecover.recoverBlocking(app, "job", false);
                    if (ok) {
                        RETRIES.set(0);
                        reschedule = false;
                    } else if (!stopped) {
                        String st = AdbAutoRecover.lastStatus(app);
                        // 不可自动自愈的状态直接结束，不再重试
                        boolean fatal = "no_pair".equals(st)
                                || "no_perm".equals(st)
                                || "untrusted_wifi".equals(st)
                                || "write_blocked".equals(st)
                                || "unsupported".equals(st);
                        if (!fatal && WifiAdbGate.canSchedule(app) && RETRIES.incrementAndGet() <= MAX_RETRIES) {
                            reschedule = true;
                            Log.i(TAG, "Job 暂未恢复 (status=" + st + ")，申请退避重试 #" + RETRIES.get());
                        }
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "Job 执行异常: " + t);
                } finally {
                    try {
                        jobFinished(params, reschedule);
                    } catch (Throwable ignored) { }
                }
            }
        }, "adb-recover-job").start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        stopped = true;
        Context app = getApplicationContext();
        return WifiAdbGate.canSchedule(app) && AdbAutoRecover.isReady(app);
    }
}
