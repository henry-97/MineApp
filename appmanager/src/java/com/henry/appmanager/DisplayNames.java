package com.henry.appmanager;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import java.util.HashMap;
import java.util.Map;

/** Only display names are reusable. Package identities, flags and rules stay live. */
final class DisplayNames {
    private final SharedPreferences prefs;
    private final String locale;
    private final Map<String,String> next = new HashMap<>();
    private final Map<String,Job> missing = new HashMap<>();
    private boolean changed;
    private boolean finished;
    int hits;

    private static final class Job {
        final ResolveInfo launcher;
        final ApplicationInfo app;
        final String stamp;
        Job(ResolveInfo r, ApplicationInfo a, String key) { launcher=r; app=a; stamp=key; }
    }

    DisplayNames(Context ctx) {
        prefs=ctx.getSharedPreferences("display-names-v1",0);
        locale=locale(ctx);
    }

    static long versionCodeOf(PackageInfo pi){
        return Build.VERSION.SDK_INT>=28?pi.getLongVersionCode():pi.versionCode;
    }

    static String locale(Context ctx) {
        return ctx.getResources().getConfiguration().getLocales().toLanguageTags();
    }

    static String stamp(String locale, long version, long installed, long updated, String path, String component) {
        return locale+'|'+version+'|'+installed+'|'+updated+'|'+path+'|'+component+'\n';
    }

    void queue(String pkg, PackageInfo info, ResolveInfo launcher, long version, Map<String,String> labels) {
        ApplicationInfo ai=info!=null?info.applicationInfo:launcher!=null?launcher.activityInfo.applicationInfo:null;
        String key=null;
        if (ai!=null && ai.sourceDir!=null) {
            String component=launcher==null?"":launcher.activityInfo.name+"|"+launcher.labelRes+"|"+launcher.activityInfo.labelRes;
            if(info!=null&&info.firstInstallTime>0&&info.lastUpdateTime>0){
                key=stamp(locale,version,info.firstInstallTime,info.lastUpdateTime,ai.sourceDir,component);
            }else{
                // Some ROMs expose the launcher activity but omit its PackageInfo.
                java.io.File apk=new java.io.File(ai.sourceDir);
                long bytes=apk.length(),updated=apk.lastModified();
                if(bytes>0&&updated>0)key=stamp(locale,-1,bytes,updated,ai.sourceDir,component);
            }
            if (key!=null && Build.FINGERPRINT.equals(prefs.getString("@build",""))) {
                String saved=prefs.getString(pkg,"");
                if (saved.startsWith(key) && saved.length()>key.length()) {
                    labels.put(pkg,saved.substring(key.length()));
                    next.put(pkg,saved);
                    hits++;
                    return;
                }
            }
        }
        missing.put(pkg,new Job(launcher,ai,key));
    }

    String resolve(String pkg,PackageManager pm) {
        Job job=missing.get(pkg);
        if(job==null)return null;
        String name=null;
        if(job.launcher!=null)try{name=valid(pkg,job.launcher.loadLabel(pm));}catch(RuntimeException ignored){}
        if(name==null && job.app!=null)try{name=valid(pkg,job.app.loadLabel(pm));}catch(RuntimeException ignored){}
        if(name!=null && job.stamp!=null){
            next.put(pkg,job.stamp+name);
            changed=true;
        }
        return name;
    }

    private static String valid(String pkg,CharSequence value){
        String name=value==null?"":value.toString().trim();
        return name.isEmpty()||name.equals(pkg)?null:name;
    }

    int pending(){return missing.size();}

    void finish(){
        if(finished)return;
        finished=true;
        missing.clear();
        if(changed || prefs.getAll().size()!=next.size()+1){
            SharedPreferences.Editor ed=prefs.edit().clear().putString("@build",Build.FINGERPRINT);
            for(Map.Entry<String,String> item:next.entrySet())ed.putString(item.getKey(),item.getValue());
            ed.apply();
        }
        next.clear();
    }
}
