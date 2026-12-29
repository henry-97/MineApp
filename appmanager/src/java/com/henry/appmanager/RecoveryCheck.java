package com.henry.appmanager;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.SystemClock;
import android.os.UserManager;

/** No internet or location permission required. Never persist a network identifier. */
final class RecoveryCheck {
    static final String COMMAND="id -u; cmd package path android";
    static boolean verified(String reply){
        if(reply==null)return false;
        String[] lines=reply.trim().split("\\r?\\n");
        if(lines.length<2||!("2000".equals(lines[0])||"0".equals(lines[0])))return false;
        for(int i=1;i<lines.length;i++)
            if(lines[i].startsWith("package:/")&&lines[i].endsWith("/framework-res.apk"))return true;
        return false;
    }

    // Poll only during a scheduled recovery. A VPN may be the default network.
    static long network(Context c){
        try{
            if(!c.getSystemService(UserManager.class).isUserUnlocked())return 0;
            ConnectivityManager cm=c.getSystemService(ConnectivityManager.class);
            long found=0;
            for(Network n:cm.getAllNetworks()){
                NetworkCapabilities nc=cm.getNetworkCapabilities(n);
                if(nc==null||!nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                        ||!nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                        ||!nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_SUSPENDED)
                        ||nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL))continue;
                LinkProperties lp=cm.getLinkProperties(n);
                if(lp==null||lp.getInterfaceName()==null)continue;
                for(android.net.LinkAddress a:lp.getLinkAddresses()){
                    java.net.InetAddress ip=a.getAddress();
                    if(ip.isAnyLocalAddress()||ip.isLoopbackAddress()||ip.isLinkLocalAddress())continue;
                    if(found!=0)return 0; // Multiple WLANs: wait for handoff to finish.
                    found=n.getNetworkHandle();
                    break;
                }
            }
            return found;
        }catch(RuntimeException unavailable){return 0;}
    }

    static long stable(Context c){
        long start=SystemClock.elapsedRealtime(),since=start,previous=0;
        do{
            if(Thread.currentThread().isInterrupted()||!AdbAutoRecover.isEnabled(c))return 0;
            long now=SystemClock.elapsedRealtime(),current=network(c);
            if(previous!=current){since=now;previous=current;}
            if(current!=0&&now-since>=2500)return current;
            try{Thread.sleep(500);}catch(InterruptedException e){
                Thread.currentThread().interrupt();return 0;
            }
        }while(SystemClock.elapsedRealtime()-start<8500);
        return 0;
    }
    private RecoveryCheck(){}
}
