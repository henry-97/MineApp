package com.henry.appmanager;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.util.Log;

import java.net.NetworkInterface;
import java.util.Enumeration;

/**
 * 用系统自带的 NsdManager 找 adb 无线调试的服务端口。
 * 只做一件事：听 _adb-tls-pairing._tcp / _adb-tls-connect._tcp，拿到端口回调。
 */
final class Mdns {

    private static final String TAG = "MineApp";

    interface OnPort {
        void onPort(int port, String host);
        void onFail(String why);
    }

    private final NsdManager nsd;
    private final String type;
    private final OnPort cb;
    private NsdManager.DiscoveryListener listener;
    private volatile boolean done;

    Mdns(Context ctx, String type, OnPort cb) {
        this.nsd = (NsdManager) ctx.getSystemService(Context.NSD_SERVICE);
        this.type = type;
        this.cb = cb;
    }

    void start(long timeoutMs) {
        listener = new NsdManager.DiscoveryListener() {
            @Override public void onDiscoveryStarted(String s) { Log.i(TAG, "发现开始 " + type); }
            @Override public void onStartDiscoveryFailed(String s, int code) { fail("start failed " + code); }
            @Override public void onStopDiscoveryFailed(String s, int code) { }
            @Override public void onDiscoveryStopped(String s) { }

            @Override public void onServiceFound(NsdServiceInfo info) {
                Log.i(TAG, "发现服务 " + info.getServiceName() + " / " + info.getServiceType());
                nsd.resolveService(info, new NsdManager.ResolveListener() {
                    @Override public void onResolveFailed(NsdServiceInfo i, int code) {
                        Log.w(TAG, "解析失败 " + code);
                    }
                    @Override public void onServiceResolved(NsdServiceInfo i) {
                        if (done) return;
                        String host = i.getHost() == null ? null : i.getHost().getHostAddress();
                        boolean local = isLocal(host);
                        Log.i(TAG, "解析成功 " + host + ":" + i.getPort() + " 本机? " + local);
                        if (!local) return;   // 只认本机地址，避免连到同一 Wi-Fi 的别台设备
                        // 🔴 过滤已失效的旧记录：无线调试关开一次端口就会变，
                        // 但 mDNS 里可能还留着上一条（2026-12-02 实测：返回 39115，
                        // 实际端口早已不是它，连接直接 ECONNREFUSED）。
                        if (!tcpAlive(i.getPort())) {
                            Log.w(TAG, "端口 " + i.getPort() + " 连不通，忽略（过期记录）");
                            return;
                        }
                        synchronized(Mdns.this){ if(done)return; done=true; }
                        cb.onPort(i.getPort(), host);
                    }
                });
            }

            @Override public void onServiceLost(NsdServiceInfo info) { }
        };
        nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener);

        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override public void run() { if (!done) fail("超时：没发现 " + type); }
        }, timeoutMs);
    }

    private synchronized void fail(String why) {
        if (done) return;
        done = true;
        cb.onFail(why);
    }

    synchronized void stop() {
        done=true;
        try { if (listener != null) nsd.stopServiceDiscovery(listener); } catch (Throwable ignored) { }
    }

    /** 端口是否真的有人监听：mDNS 可能返回已过期的记录。 */
    private static boolean tcpAlive(int port) {
        java.net.Socket s = new java.net.Socket();
        try {
            s.connect(new java.net.InetSocketAddress("127.0.0.1", port), 800);
            return true;
        } catch (Throwable t) {
            return false;
        } finally {
            try { s.close(); } catch (Throwable ignored) { }
        }
    }

    private static boolean isLocal(String host) {
        if (host == null) return false;
        try {
            Enumeration<NetworkInterface> nifs = NetworkInterface.getNetworkInterfaces();
            while (nifs.hasMoreElements()) {
                NetworkInterface nif = nifs.nextElement();
                Enumeration<java.net.InetAddress> addrs = nif.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    if (host.equals(addrs.nextElement().getHostAddress())) return true;
                }
            }
        } catch (Throwable ignored) { }
        return false;
    }
}
