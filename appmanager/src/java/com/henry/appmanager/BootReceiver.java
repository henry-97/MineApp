package com.henry.appmanager;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/** Starting the status service and establishing a management channel are independent. */
public class BootReceiver extends BroadcastReceiver {

    private static final String TAG = "AdbAutoRecover";
    private static final String LAST="bootRecoveryCount442";
    private static boolean bootSeen, delayed;

    private static int count(Context c){
        try{return android.provider.Settings.Global.getInt(c.getContentResolver(),"boot_count",-1);}
        catch(RuntimeException unavailable){return -1;}
    }

    // A system rebind can precede the normal boot broadcast. Give that broadcast
    // priority. No polling, accessibility setting writes or synthetic input.
    static void onBound(Context app){
        if(Bridge.FOREGROUND || !A11yService.isKeepEnabled(app))return;
        KeepAliveService.resumeStatus(app,"bound");
        if(bootSeen||delayed||!eligible(app))return;
        final int id=count(app);
        if(id<0||app.getSharedPreferences("app",0).getInt(LAST,-1)==id)return;
        delayed=true;
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(new Runnable(){
            public void run(){
                if(bootSeen||Bridge.FOREGROUND||!A11yService.ready()||!A11yService.isKeepEnabled(app)
                        ||!eligible(app)||count(app)!=id||AdbAutoRecover.busyForBoot())return;
                app.getSharedPreferences("app",0).edit().putInt(LAST,id).apply();
                AdbAutoRecover.startEvent(app,"bound","probe");
                AdbAutoRecover.scheduleProbe(app);
            }
        },12000L);
    }
    private static boolean eligible(Context app){
        return AdbAutoRecover.isEnabled(app) && (AdbAutoRecover.hasPairKey(app)
                ||app.getSharedPreferences("app",0).getBoolean("adb_boot_recover",false));
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        String action = intent.getAction();
        boolean boot=Intent.ACTION_BOOT_COMPLETED.equals(action);
        if(!boot&&!Intent.ACTION_MY_PACKAGE_REPLACED.equals(action))return;
        final Context app = context.getApplicationContext() != null
                ? context.getApplicationContext() : context;
        if(boot){
            Log.i(TAG,"boot received edition="+app.getPackageName()+" elapsed="+android.os.SystemClock.elapsedRealtime());
            bootSeen=true;
        }
        KeepAliveService.resumeStatus(app,boot?"boot":"update");
        if(!eligible(app))return;
        int id=count(app);
        if(id>=0)app.getSharedPreferences("app",0).edit().putInt(LAST,id).apply();
        if(AdbAutoRecover.busyForBoot()){if(boot)AdbAutoRecover.scheduleProbe(app);return;}
        final PendingResult pending=goAsync();
        final android.os.Handler handler=new android.os.Handler(android.os.Looper.getMainLooper());
        final java.util.concurrent.atomic.AtomicBoolean ended=new java.util.concurrent.atomic.AtomicBoolean();
        final Runnable fallback=new Runnable(){public void run(){
            if(!ended.compareAndSet(false,true))return;
            try{if(boot)AdbAutoRecover.scheduleBoot(app);else AdbAutoRecover.scheduleProbe(app);}finally{pending.finish();}
        }};
        // Do not hold a boot broadcast while adbd or the key store is slow.
        handler.postDelayed(fallback,1800L);
        new Thread(new Runnable(){public void run(){
            boolean ok=false;
            try{ok=AdbAutoRecover.recoverBlocking(app,"fast",false);}
            catch(RuntimeException e){Log.w(TAG,"boot probe failed");}
            finally{
                handler.removeCallbacks(fallback);
                if(!ok)fallback.run();
                else if(ended.compareAndSet(false,true))pending.finish();
            }
        }},"adb-boot-local").start();
    }
}
