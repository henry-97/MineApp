package com.henry.appmanager;

import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;

/**
 * One application process, one persistent reservation per OS boot.
 * A manual retry may override it. A continuation may only use an open listener.
 * Never infer OS consent from the presence of a pairing key or a known BSSID.
 */
final class WifiAdbGate {
    private static final String KEY="wirelessAdbRequestedBoot409";
    private static int reserved=-1;

    static void migrate(SharedPreferences sp){
        boolean stale="quiet".equals(sp.getString("adb_recover_status",""));
        if(!stale&&!sp.contains("wirelessAdbBackoff415"))return;
        SharedPreferences.Editor ed=sp.edit().remove("wirelessAdbBackoff415");
        if(stale)ed.remove("adb_recover_status").remove("adb_recover_msg").remove("adb_recover_at");
        ed.apply();
    }

    private static int boot(Context ctx){
        try{return Settings.Global.getInt(ctx.getContentResolver(),Settings.Global.BOOT_COUNT,-1);}
        catch(RuntimeException e){return -1;}
    }

    static boolean persisted(Context ctx){
        int id=boot(ctx);
        if(id<0)return true;
        try{return ctx.getSharedPreferences("app",0).getInt(KEY,-1)==id;}
        catch(RuntimeException e){return true;}
    }
    static synchronized boolean held(Context ctx){
        return reserved==boot(ctx)||persisted(ctx);
    }

    static synchronized boolean claim(Context ctx,boolean manual){
        if(!manual&&!AdbAutoRecover.isEnabled(ctx))return false;
        int id=boot(ctx);
        if(id<0)return manual;
        if(reserved==id)return manual;
        try{
            SharedPreferences sp=ctx.getSharedPreferences("app",0);
            if(sp.getInt(KEY,-1)==id){reserved=id;return manual;}
            // Persist first so death between the write and the dialog cannot cause a retry.
            boolean saved=BootPeer.reserve(ctx,sp,KEY,id,manual);
            if(saved||manual)reserved=id;
            return saved||manual;
        }catch(RuntimeException e){return manual;}
    }
    static boolean canSchedule(Context ctx){
        if(!AdbAutoRecover.isEnabled(ctx))return false;
        if(!held(ctx))return true;
        try{return Settings.Global.getInt(ctx.getContentResolver(),"adb_wifi_enabled",0)==1;}
        catch(RuntimeException e){return false;}
    }
    private WifiAdbGate(){}
}
