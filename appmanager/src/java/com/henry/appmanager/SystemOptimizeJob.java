package com.henry.appmanager;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import java.util.concurrent.atomic.AtomicBoolean;

public final class SystemOptimizeJob extends JobService {
    static final int ID=55574;
    static final long WEEK=7L*SystemOptimizer.DAY;
    private volatile AtomicBoolean current;
    private static JobScheduler scheduler(Context c){
        return (JobScheduler)c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
    }
    private static boolean schedule(Context c){
        JobScheduler jobs=scheduler(c);
        if(jobs==null)return false;
        JobInfo j=new JobInfo.Builder(ID,new ComponentName(c,SystemOptimizeJob.class))
            .setPeriodic(WEEK,6L*3600000).setPersisted(true).build();
        return jobs.schedule(j)==JobScheduler.RESULT_SUCCESS;
    }
    static synchronized boolean configure(Context c,boolean enabled){
        SharedPreferences sp=c.getSharedPreferences(SystemOptimizer.PREF,0);
        if(!enabled){
            boolean ok=sp.edit().putBoolean(SystemOptimizer.ENABLED,false).remove(SystemOptimizer.AUTO).commit();
            JobScheduler jobs=scheduler(c);
            if(jobs!=null)jobs.cancel(ID);
            return ok;
        }
        if(!schedule(c))return false;
        if(sp.edit().putBoolean(SystemOptimizer.ENABLED,true).commit())return true;
        scheduler(c).cancel(ID);
        return false;
    }
    static synchronized void reconcile(Context c){
        try{
            if(c.getSharedPreferences(SystemOptimizer.PREF,0).getBoolean(SystemOptimizer.ENABLED,false)
                && scheduler(c).getPendingJob(ID)==null && !schedule(c))configure(c,false);
        }catch(RuntimeException ex){android.util.Log.w("MineAppOptimizer","Schedule unavailable");}
    }
    @Override public boolean onStartJob(final JobParameters params){
        if(!getSharedPreferences(SystemOptimizer.PREF,0).getBoolean(SystemOptimizer.ENABLED,false))return false;
        final AtomicBoolean stopped=new AtomicBoolean(false);
        current=stopped;
        new Thread(new Runnable(){
            @Override public void run(){
                try{SystemOptimizer.weekly(getApplicationContext(),stopped);}
                catch(Exception e){android.util.Log.w("MineAppOptimizer","Offline job incomplete");}
                finally{
                    if(!stopped.get()&&current==stopped)jobFinished(params,false);
                }
            }
        },"MineApp-weekly").start();
        return true;
    }
    @Override public boolean onStopJob(JobParameters params){
        AtomicBoolean flag=current;
        if(flag!=null)flag.set(true);
        return false;
    }
}
