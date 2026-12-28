package com.henry.appmanager;

import android.app.admin.DevicePolicyManager;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.*;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONArray;
import org.json.JSONObject;

/** Local-only planner. The WebView submits package choices, never a command or proposed action. */
final class SystemOptimizer {
    static final String PREF="local_optimizer", ENABLED="weekly", LAST="report", AUTO="lastWeekly";
    static final long DAY=86400000L;
    static final AtomicBoolean BUSY=new AtomicBoolean(false);
    final Context ctx;
    final PackageManager pm;
    final SharedPreferences db;
    final AdbService service;
    final RestrictionPolicy policy;
    final boolean scheduled;
    final AtomicBoolean stop;
    private boolean offline;
    private String channelIssue="";
    private boolean checkedTarget;
    private final long started=SystemClock.elapsedRealtime();

    SystemOptimizer(Context context, AdbService adb, boolean weekly, AtomicBoolean cancelled){
        ctx=context.getApplicationContext();
        pm=ctx.getPackageManager();
        db=ctx.getSharedPreferences(PREF,0);
        service=adb;
        policy=adb.policy();
        scheduled=weekly;
        stop=cancelled;
    }
    boolean cancelled(){
        return stop.get() || (scheduled && (!db.getBoolean(ENABLED,false)
                || SystemClock.elapsedRealtime()-started>8*60000L));
    }
    static JSONObject state(Context c,boolean summary)throws Exception{
        SharedPreferences d=c.getSharedPreferences(PREF,0);
        JSONObject o=new JSONObject().put("ok",true).put("busy",BUSY.get())
            .put("enabled",d.getBoolean(ENABLED,false)).put("seen",d.getBoolean("seen",false))
            .put("version",OptimizationRules.VERSION).put("lastAuto",d.getLong(AUTO,0))
            .put("pendingArchive",0).put("pendingRestrict",0);
        Set<String> ignored=d.getStringSet("ignore",Collections.<String>emptySet());
        if(!summary)o.put("ignored",new JSONArray(ignored));
        if(d.contains(LAST)&&(!summary||o.optBoolean("enabled"))){
            JSONObject saved=new JSONObject(d.getString(LAST,"{}"));
            if(saved.optInt("version")==OptimizationRules.VERSION){
                JSONArray items=saved.optJSONArray("rows");
                int archives=0,limits=0;
                boolean notify=o.optBoolean("enabled")&&saved.optBoolean("auto")&&saved.optBoolean("reviewOnly")
                    &&saved.optLong("at")==d.getLong(AUTO,0)&&!saved.optBoolean("noList");
                if(items!=null)for(int i=0;i<items.length();i++){
                    JSONObject row=items.getJSONObject(i);
                    row.remove("id");
                    String pkg=row.optString("pkg");
                    if(!notify||!"ready".equals(row.optString("state"))||ignored.contains(pkg))continue;
                    String action=OptimizationRules.actionFor(OptimizationRules.RULES.get(pkg),row.optString("grade"),true);
                    if(!action.equals(row.optString("action")))continue;
                    if("archive".equals(action))archives++;
                    else if("restrict".equals(action))limits++;
                }
                o.put("pendingArchive",archives).put("pendingRestrict",limits);
                if(!summary)o.put("report",saved);
            }
        }
        return o;
    }
    static JSONObject error(String reason)throws Exception{
        return new JSONObject().put("ok",false).put("error",reason);
    }
    static JSONObject call(Context c,AdbService adb,String input)throws Exception{
        JSONObject request=new JSONObject(input);
        String op=request.optString("op");
        if("summary".equals(op)||"state".equals(op))return state(c,"summary".equals(op));
        if("weekly".equals(op)){
            if(!(request.opt("enabled") instanceof Boolean))return error("invalid");
            if(!SystemOptimizeJob.configure(c,request.getBoolean("enabled")))return error("schedule");
            return state(c,false);
        }
        if(!BUSY.compareAndSet(false,true))return error("busy");
        try{
            if("ignore".equals(op)){
                SharedPreferences sp=c.getSharedPreferences(PREF,0);
                String p=request.getString("pkg");
                if(!OptimizationRules.RULES.containsKey(p))return error("invalid");
                Set<String> excluded=new HashSet<>(sp.getStringSet("ignore",Collections.<String>emptySet()));
                if(request.getBoolean("value"))excluded.add(p);else excluded.remove(p);
                if(!sp.edit().putStringSet("ignore",excluded).commit())return error("storage");
            }else{
                if(!"scan".equals(op)&&!"apply".equals(op))return error("invalid");
                SystemOptimizer engine=new SystemOptimizer(c,adb,false,new AtomicBoolean());
                String problem=engine.run(request);
                if(problem!=null)return error(problem);
            }
            return state(c,false).put("busy",false);
        }finally{BUSY.set(false);}
    }
    static void weekly(Context c,AtomicBoolean cancelled)throws Exception{
        if(!BUSY.compareAndSet(false,true))return;
        try{
            AdbService adb=AdbService.shared(c,new AdbClient.Log(){public void line(String s){}});
            new SystemOptimizer(c,adb,true,cancelled).reviewWeekly();
        }finally{BUSY.set(false);}
    }

    private Set<String> protectedNow()throws Exception{
        HashSet<String> set=new HashSet<>();
        set.add(ctx.getPackageName());
        set.add("com.henry.appmanager");
        set.add("com.henry.appmanager.multi");
        try{
            android.view.inputmethod.InputMethodManager imm=(android.view.inputmethod.InputMethodManager)
                ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
            if(imm!=null)for(android.view.inputmethod.InputMethodInfo ime:imm.getEnabledInputMethodList())
                set.add(ime.getPackageName());
        }catch(RuntimeException ignored){/* Also protect every package declaring an input service below. */}
        for(String key:new String[]{Settings.Secure.DEFAULT_INPUT_METHOD,Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                "enabled_notification_listeners","always_on_vpn_app","assistant"}){
            try{
                String names=Settings.Secure.getString(ctx.getContentResolver(),key);
                if(names!=null)for(String name:names.split(":"))set.add(name.split("/",2)[0]);
            }catch(SecurityException ignored){/* Optional settings may be hidden. Protected services still veto. */}
        }
        DevicePolicyManager dpm=(DevicePolicyManager)ctx.getSystemService(Context.DEVICE_POLICY_SERVICE);
        List<ComponentName> admins=dpm==null?null:dpm.getActiveAdmins();
        if(admins!=null)for(ComponentName cn:admins)set.add(cn.getPackageName());
        for(String cat:new String[]{Intent.CATEGORY_HOME,Intent.CATEGORY_LAUNCHER,Intent.CATEGORY_LEANBACK_LAUNCHER}){
            for(ResolveInfo info:pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(cat),0))
                if(info.activityInfo!=null)set.add(info.activityInfo.packageName);
        }
        try {
            UsageStatsManager us=(UsageStatsManager)ctx.getSystemService(Context.USAGE_STATS_SERVICE);
            long now=System.currentTimeMillis();
            if(us!=null){
                Map<String,UsageStats> usage=us.queryAndAggregateUsageStats(now-14*DAY,now);
                if(usage!=null)for(UsageStats u:usage.values())
                    if(u.getLastTimeUsed()>=now-14*DAY)set.add(u.getPackageName());
            }
        }catch(RuntimeException ignored){/* Launcher and standby checks still required. */}
        return set;
    }

    private String evaluate(JSONObject row,Set<String> protectedSet,PackageInfo pi)throws Exception{
        String p=row.getString("pkg");
        OptimizationRules.Rule rule=OptimizationRules.RULES.get(p);
        if(rule==null)return "protected";
        if(db.getStringSet("ignore",Collections.<String>emptySet()).contains(p))return "ignored";
        if(pi==null)pi=details(p);
        ApplicationInfo ai=pi.applicationInfo;
        if(ai==null||!p.equals(ai.packageName)||(ai.flags&ApplicationInfo.FLAG_INSTALLED)==0)return "unknown";
        if(!ai.enabled)return "archived";
        if((ai.flags&ApplicationInfo.FLAG_SUSPENDED)!=0)return "suspended";
        if((ai.flags&ApplicationInfo.FLAG_SYSTEM)==0)return "ordinary";
        boolean qcc="qcc".equals(rule.group);
        boolean qdma=qcc && pi.requestedPermissions!=null &&
                Arrays.asList(pi.requestedPermissions).contains("com.qualcomm.qti.qdma.permission.QDMA");
        if(qdma)row.put("qdma",true);
        boolean persistent=(ai.flags&ApplicationInfo.FLAG_PERSISTENT)!=0;
        boolean knownGuest=inAndVm() && "nezha".equals(Build.DEVICE)
            && "OS4.0.9.0.XPACNXM".equals(Build.VERSION.INCREMENTAL);
        String reason=OptimizationRules.identityGuard(ai.uid,pi.sharedUserId!=null,persistent);
        if("persistent".equals(reason)&&qdma&&knownGuest&&"QCC17.0-20260527-b0d04e1".equals(pi.versionName))return "qccPersistent";
        if(!reason.isEmpty())return reason;
        if(rule.action.isEmpty())return "observe";
        if("promo".equals(rule.group) && (Settings.Global.getInt(ctx.getContentResolver(),"device_provisioned",0)!=1 ||
                Settings.Secure.getInt(ctx.getContentResolver(),"user_setup_complete",0)!=1))return "setup";
        if(protectedSet.contains(p)||ArchiveShortcut.isTempAwake(ctx,p)||pm.getLaunchIntentForPackage(p)!=null)return "common";
        if(pi.services!=null)for(ServiceInfo si:pi.services){
            String permission=si.permission;
            if(permission!=null && !"android.permission.BIND_JOB_SERVICE".equals(permission)
                && (permission.startsWith("android.permission.BIND_")
                ||permission.startsWith("android.permission.CONTROL_")))return "protected";
        }
        if(pi.receivers!=null)for(ActivityInfo receiver:pi.receivers)
            if("android.permission.BIND_DEVICE_ADMIN".equals(receiver.permission))return "protected";
        if(pi.requestedPermissions!=null)for(String perm:pi.requestedPermissions)
            if("android.permission.MODIFY_PHONE_STATE".equals(perm)||"android.permission.REBOOT".equals(perm)
                ||"android.permission.MASTER_CLEAR".equals(perm)||"android.permission.BIND_TELECOM_CONNECTION_SERVICE".equals(perm)
                ||"android.permission.RECEIVE_SMS".equals(perm)||"android.permission.SEND_SMS".equals(perm))return "protected";
        String grade=PkgSafety.optimizerLevel(ctx,p);
        String action=OptimizationRules.actionFor(rule,grade,scheduled);
        boolean narrow=OptimizationRules.narrowOnly(rule,grade);
        if(row.has("id") && (!grade.equals(row.optString("grade"))||!action.equals(row.optString("action"))||
                row.optBoolean("narrow")!=narrow))return "changed";
        row.put("grade",grade).put("action",action).put("narrow",narrow);
        if(action.isEmpty())return grade.isEmpty()?"unrated":"risk";
        if(narrow && Build.VERSION.SDK_INT<28)return "unsupported";
        String id=policy.identity(p)+"/"+pi.lastUpdateTime+"/"+pi.versionCode;
        if(row.has("id")&&!id.equals(row.getString("id")))return "changed";
        row.put("id",id);
        if(ctx.getSharedPreferences("app",0).contains(RestrictionPolicy.PREFIX+p))return "existing";
        if(offline)return "offline";
        RestrictionPolicy.Sample t;
        try{
            if(!targetOK())return "offline";
            t=policy.readOne(p);
        }catch(Exception ex){
            offline=true;
            if(ex instanceof AdbClient.AuthPendingException)channelIssue="auth";
            else if(ex instanceof java.net.ConnectException)channelIssue="port";
            else if(ex instanceof java.net.SocketTimeoutException)channelIssue="timeout";
            else channelIssue="read";
            return "offline";
        }
        if(t.hasEvidence())return "existing";
        OptimizationRules.Rule effective=action.equals(rule.action)?rule:new OptimizationRules.Rule(rule.group,action);
        String hold=OptimizationRules.powerGuard(effective,t.get("white"),t.level,t.get("bucket"),Build.VERSION.SDK_INT>=28);
        if(!hold.isEmpty())return hold;
        for(int i=0;i<4;i++){
            if((i==0||i==2)&&Build.VERSION.SDK_INT<28 || i==1&&Build.VERSION.SDK_INT<26)continue;
            String op=RestrictionPolicy.OPS[i];
            if(!"allow".equals(t.get(op)) || !t.parsed.get(op).uid.isEmpty())return "unknown";
        }
        return "ready";
    }

    static boolean inAndVm(){
        try{return new java.io.File("/system/framework/andvm-boot").isDirectory();}
        catch(SecurityException ignored){return false;}
    }
    private PackageInfo details(String p)throws PackageManager.NameNotFoundException{
        return pm.getPackageInfo(p,PackageManager.GET_SERVICES|PackageManager.GET_RECEIVERS|PackageManager.GET_PERMISSIONS);
    }
    private String assess(JSONObject row,Set<String> protectedSet,PackageInfo pi){
        try{return evaluate(row,protectedSet,pi);}catch(Exception ex){return "unknown";}
    }
    private boolean targetOK()throws Exception{
        if(!checkedTarget && inAndVm()){
            String idCheck=service.policyRead("getprop ro.product.device; test -d /system/framework/andvm-boot && echo ANDVM");
            if(idCheck==null||!idCheck.replace("\r","").trim().equals(Build.DEVICE+"\nANDVM")){
                offline=true;channelIssue="target";return false;
            }
            checkedTarget=true;
        }
        return true;
    }
    private JSONObject scan()throws Exception{
        PkgSafety.ensureLoaded(ctx);
        Set<String> keep=protectedNow();
        JSONArray rows=new JSONArray();
        long t0=SystemClock.elapsedRealtime();
        Set<String> active=null;
        String source="local";
        Exception failure=null;
        try{
            if(targetOK()){
                active=service.installedForCheck(scheduled);
                source=service.fromHome(active)?"home":"channel";
            }
        }catch(Exception e){failure=e;}
        Set<String> names=active==null?new HashSet<>():active;
        if(active==null){
            try{
                List<ApplicationInfo> apps=pm.getInstalledApplications(0);
                if(apps!=null)for(ApplicationInfo ai:apps)
                    if(ai!=null&&ai.packageName!=null&&(ai.flags&ApplicationInfo.FLAG_INSTALLED)!=0)
                        names.add(ai.packageName);
            }catch(RuntimeException ignored){/* Fall back to exact package queries. */}
        }
        PackageInventory.Coverage coverage=new PackageInventory.Coverage(active!=null,names);
        long listMs=SystemClock.elapsedRealtime()-t0;
        for(Map.Entry<String,OptimizationRules.Rule> entry:OptimizationRules.RULES.entrySet()){
            if(cancelled())break;
            String p=entry.getKey();
            if(!coverage.query(p))continue;
            // Package names alone never authorize an action. Read live identity even on cache hits.
            PackageInfo info=null;
            boolean denied=false;
            try{info=details(p);}
            catch(PackageManager.NameNotFoundException absent){/* Not installed or hidden. */}
            catch(RuntimeException error){denied=true;}
            ApplicationInfo ai=info==null?null:info.applicationInfo;
            if(ai==null||!p.equals(ai.packageName)||(ai.flags&ApplicationInfo.FLAG_INSTALLED)==0){
                coverage.unavailable(p,denied);
                if(!names.contains(p))continue;
                ai=null;
            }
            String label=p;
            if(ai!=null){
                coverage.found(p);
                try{label=ai.loadLabel(pm).toString();}catch(Exception ignored){}
            }
            if(label.length()>72)label=label.substring(0,72);
            JSONObject row=new JSONObject().put("pkg",p).put("name",label).put("group",entry.getValue().group)
                .put("action",entry.getValue().action);
            row.put("state",ai==null?"unknown":assess(row,keep,info));
            rows.put(row);
        }
        boolean empty=coverage.empty();
        if((empty||coverage.missing>0)&&failure!=null&&!offline){
            offline=true;
            channelIssue=failure instanceof AdbClient.AuthPendingException?"auth":
                failure instanceof java.net.ConnectException?"port":"read";
        }
        boolean limited=empty||coverage.missing>0;
        android.util.Log.i("MineInventory","source="+source+" installed="+coverage.names.size()+
            " matched="+rows.length()+" repaired="+coverage.recovered+" unresolved="+coverage.missing+
            " limited="+limited+" listMs="+listMs+" scanMs="+(SystemClock.elapsedRealtime()-t0));
        return new JSONObject().put("token",UUID.randomUUID().toString()).put("at",System.currentTimeMillis())
            .put("auto",scheduled).put("version",OptimizationRules.VERSION).put("total",coverage.names.size())
            .put("limited",limited).put("listed",coverage.listed).put("matched",rows.length())
            .put("matchedOnly",coverage.partialCount()).put("noList",empty).put("unresolved",coverage.missing)
            .put("source",source).put("listMs",listMs)
            .put("rows",rows).put("offline",offline).put("andvm",inAndVm()).put("issue",channelIssue);
    }
    // No selection, command dispatch or history writes in the scheduled path.
    private void reviewWeekly()throws Exception{
        if(!scheduled||cancelled()||android.os.Process.myUid()/100000!=0)return;
        service.beginOptimization(ctx);
        try{
            JSONObject report=scan().put("reviewOnly",true);
            if(!cancelled())saveReport(report);
        }finally{service.endOptimization();}
    }
    private String saveReport(JSONObject report)throws Exception{
        if(offline)report.put("offline",true).put("issue",channelIssue);
        SharedPreferences.Editor editor=db.edit().putString(LAST,report.toString());
        if(!report.optBoolean("offline")&&!report.optBoolean("noList"))editor.putBoolean("seen",true);
        if(scheduled)editor.putLong(AUTO,report.optLong("at")).remove("autoDone");
        return editor.commit()?null:"storage";
    }
    private String execute(JSONObject row,Set<String> keep)throws Exception{
        if(scheduled)return "invalid";
        String p=row.getString("pkg"),action=row.getString("action");
        if(!row.has("id")||action.isEmpty()||!action.equals(OptimizationRules.actionFor(
                OptimizationRules.RULES.get(p),row.optString("grade"),scheduled)))return "changed";
        String reason=assess(row,keep,null);
        if(!"ready".equals(reason))return reason;
        if(cancelled())return "cancelled";
        if(!row.optString("grade").equals(PkgSafety.optimizerLevel(ctx,p)))return "changed";
        boolean ok;
        if("archive".equals(action)){
            String id=policy.identity(p);
            if(!row.getString("id").startsWith(id+"/"))return "changed";
            String tier=service.optimizerArchive(p,id);
            if("failed".equals(tier)||"changed".equals(tier))return tier;
            row.put("tier",tier);
            ok=true;
        }else{
            JSONObject result=policy.change(p,false);
            ok=result.optBoolean("ok");
            if(!ok&&"partial".equals(result.optString("state")))return "partial";
        }
        if(!ok)return "failed";
        OpHistory.record(ctx,p,"archive".equals(action)?"freeze":"restrict");
        return "done";
    }

    private String run(JSONObject input)throws Exception{
        if(scheduled)return "invalid";
        if(android.os.Process.myUid()/100000!=0)return "profile";
        if(cancelled())return "cancelled";
        service.beginOptimization(ctx);
        try{
            boolean apply="apply".equals(input.optString("op"));
            JSONObject report=apply?new JSONObject(db.getString(LAST,"{}")):scan();
            if(cancelled())return "cancelled";
            if(apply){
                if(!report.optString("token").equals(input.getString("token"))
                    ||report.optInt("version")!=OptimizationRules.VERSION
                    ||!OptimizationRules.current(System.currentTimeMillis(),report.optLong("at"),DAY))return "stale";
            }
            JSONArray rows=report.getJSONArray("rows");
            Set<String> selected=new HashSet<>(),ready=new HashSet<>();
            for(int i=0;i<rows.length();i++){
                JSONObject row=rows.getJSONObject(i);
                if("ready".equals(row.getString("state")))ready.add(row.getString("pkg"));
            }
            if(apply){
                JSONArray list=input.getJSONArray("pkgs");
                if(list.length()==0||list.length()>ready.size())return "invalid";
                for(int i=0;i<list.length();i++){
                    String p=list.getString(i);
                    if(!ready.contains(p)||!selected.add(p))return "invalid";
                    for(int j=0;j<rows.length();j++){
                        JSONObject chosen=rows.getJSONObject(j);
                        if(p.equals(chosen.optString("pkg"))&&"archive".equals(chosen.optString("action"))
                                &&!Boolean.TRUE.equals(input.opt("archiveConsent")))return "invalid";
                    }
                }
            }
            int done=0;
            if(!selected.isEmpty()){
                // Consume the old token before any write. A failed response must not replay a batch.
                report.put("token",UUID.randomUUID().toString());
                if(!db.edit().putString(LAST,report.toString()).commit())return "storage";
                Set<String> keep=protectedNow();
                checkedTarget=false;
                for(int i=0;i<rows.length();i++){
                    JSONObject row=rows.getJSONObject(i);
                    if(!selected.contains(row.getString("pkg")))continue;
                    String result;
                    if(cancelled())result="cancelled";
                    else try{result=execute(row,keep);}catch(Exception ex){result="failed";}
                    row.put("state",result);
                    if("done".equals(result))done++;
                }
                report.put("processed",selected.size()).put("done",done).put("completed",System.currentTimeMillis());
                service.optimizerChanged();
            }
            return saveReport(report);
        }finally{service.endOptimization();}
    }
}
