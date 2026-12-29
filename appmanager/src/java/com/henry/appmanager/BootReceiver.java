package com.henry.appmanager;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/** Only attempt an existing local channel here. Active recovery belongs to the job. */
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
        if (!AdbAutoRecover.hasPairKey(app) &&
                !app.getSharedPreferences("app",0).getBoolean("adb_boot_recover",false))return;
        Log.i(TAG,"boot received edition="+app.getPackageName()+" elapsed="+android.os.SystemClock.elapsedRealtime());
        final PendingResult pending=goAsync();
        final android.os.Handler handler=new android.os.Handler(android.os.Looper.getMainLooper());
        final java.util.concurrent.atomic.AtomicBoolean ended=new java.util.concurrent.atomic.AtomicBoolean();
        final Runnable fallback=new Runnable(){public void run(){
            if(!ended.compareAndSet(false,true))return;
            try{AdbAutoRecover.scheduleBoot(app);}finally{pending.finish();}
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
