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
    // 0 = normal, 1 = one rejected boot, 2 = passive recovery only.
    private static final String BACKOFF="wirelessAdbBackoff415";
    private static int reserved=-1;

    // Legacy failures were observed before the WLAN was checked for stability.
    // Keep existing saved settings but never disable recovery from stale logs.
    private static int backoff(Context ctx,SharedPreferences sp){
        return sp.getInt(BACKOFF,0);
    }
    static synchronized boolean quiet(Context ctx){
        try{return backoff(ctx,ctx.getSharedPreferences("app",0))>=2;}
        catch(RuntimeException ex){return true;}
    }
    static synchronized boolean setQuiet(Context ctx,boolean quiet){
        try{return ctx.getSharedPreferences("app",0).edit().putInt(BACKOFF,quiet?2:0).commit();}
        catch(RuntimeException ex){return false;}
    }
    // Called once per automatic switch write, before appending this attempt
    // to the legacy log. A manual success says nothing about the next boot.
    static synchronized void result(Context ctx,boolean rejected){
        try{
            SharedPreferences sp=ctx.getSharedPreferences("app",0);
            int count=backoff(ctx,sp);
            if(count<2)sp.edit().putInt(BACKOFF,rejected?count+1:0).commit();
        }catch(RuntimeException ignored){}
    }

    private static int boot(Context ctx){
        try{return Settings.Global.getInt(ctx.getContentResolver(),Settings.Global.BOOT_COUNT,-1);}
        catch(RuntimeException e){return -1;}
    }

    static synchronized boolean held(Context ctx){
        if(quiet(ctx))return true;
        int id=boot(ctx);
        if(id<0||id==reserved)return true;
        try{return ctx.getSharedPreferences("app",0).getInt(KEY,-1)==id;}
        catch(RuntimeException e){return true;}
    }

    static synchronized boolean claim(Context ctx,boolean manual){
        if(!manual&&(!AdbAutoRecover.isEnabled(ctx)||quiet(ctx)))return false;
        int id=boot(ctx);
        if(id<0)return manual;
        if(reserved==id)return manual;
        try{
            SharedPreferences sp=ctx.getSharedPreferences("app",0);
            if(sp.getInt(KEY,-1)==id){reserved=id;return manual;}
            // Persist first so death between the write and the dialog cannot cause a retry.
            boolean saved=sp.edit().putInt(KEY,id).commit();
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
