package com.henry.appmanager;

import android.app.job.JobParameters;
import android.app.job.JobService;
import android.content.Context;
import android.util.Log;

/** Probe already authorized channels first, including when WLAN is late. */
public class AdbRecoverJobService extends JobService {
    private volatile Thread worker;

    // A short-lived, bind-only name serializes automatic recovery across editions.
    // No listening socket, messages, network port or permanent lock file.
    private static boolean runProbe(Context app){
        String name="com.henry.appmanager.boot."+android.os.Process.myUserHandle().hashCode();
        for(int i=0;i<21;i++){
            if(Thread.currentThread().isInterrupted()||!AdbAutoRecover.isEnabled(app))return false;
            android.net.LocalSocket guard=new android.net.LocalSocket();
            try{
                guard.bind(new android.net.LocalSocketAddress(name));
                return AdbAutoRecover.recoverBlocking(app,"job",false);
            }catch(java.io.IOException busy){
                if(i==0)Log.i("AdbAutoRecover","peer busy; wait for local channel");
            }finally{
                try{guard.close();}catch(java.io.IOException ignored){}
            }
            try{Thread.sleep(350);}catch(InterruptedException e){
                Thread.currentThread().interrupt();return false;
            }
        }
        return false;
    }
    @Override public boolean onStartJob(final JobParameters params) {
        final Context app=getApplicationContext();
        if(!AdbAutoRecover.isEnabled(app))return false;
        final int attempt=params.getExtras().getInt("attempt",0);
        worker=new Thread(new Runnable(){public void run(){
            boolean ok=false;
            try{
                ok=runProbe(app);
            }catch(Throwable error){
                Log.w("AdbAutoRecover","job error "+error.getClass().getSimpleName());
            }
            final Thread self=Thread.currentThread();
            final boolean success=ok;
            new android.os.Handler(getMainLooper()).post(new Runnable(){public void run(){
                if(worker!=self)return;
                worker=null;
                jobFinished(params,false);
                String state=AdbAutoRecover.lastStatus(app);
                if(success||attempt>=3||!AdbAutoRecover.isEnabled(app))return;
                if("no_pair".equals(state)||"write_blocked".equals(state)||
                        "no_perm".equals(state)||"untrusted_wifi".equals(state))return;
                AdbAutoRecover.scheduleRetry(app,attempt+1,"waiting_wifi".equals(state));
            }});
        }},"adb-recover-job");
        worker.start();
        return true;
    }

    @Override public boolean onStopJob(JobParameters params){
        Thread t=worker;
        worker=null;
        if(t!=null)t.interrupt();
        return AdbAutoRecover.isEnabled(getApplicationContext())&&params.getExtras().getInt("attempt",0)<3;
    }
}
