package com.henry.appmanager;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.SystemClock;
import org.json.JSONObject;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.*;

/** The per-install journal is local to each edition. Discovery never confers write authority. */
final class RestrictionPolicy {
    static final String[] OPS={"RUN_ANY_IN_BACKGROUND","RUN_IN_BACKGROUND","START_FOREGROUND","WAKE_LOCK","SCHEDULE_EXACT_ALARM"};
    static final String BUCKET="bucket", WHITE="white", UNKNOWN="?", PREFIX="policy708.";
    private final Context ctx;
    private final AdbService svc;
    private final SharedPreferences db;
    private static final Object WRITER = new Object();
    private static final Pattern MODE = Pattern.compile("(?i)^(?:mode=)?(allow|ignore|deny|default|foreground|errored)(?:$|[ ,;(]).*");
    private static final Pattern ERROR = Pattern.compile("(?im)^\\s*(?:error|exception|failure|permission deni|permission denied|unknown (?:command|package|operation)|usage:|.*SecurityException|.*DUMP TIMEOUT)");
    RestrictionPolicy(Context c,AdbService s){
        ctx=c;svc=s;db=c.getSharedPreferences("app",0);
    }
    static boolean valid(String p){return p!=null && p.matches("[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+");}
    static boolean blocked(String v){return "ignore".equals(v)||"deny".equals(v)||"errored".equals(v);}
    static class Reading {
        String pkg="",uid="",def="";
        String value(){
            if(!uid.isEmpty())return UNKNOWN;
            return pkg.isEmpty() ? (def.isEmpty()?UNKNOWN:def) : pkg;
        }
        boolean limited(){return blocked(uid)||blocked(pkg);}
    }
    static Reading parse(String raw,String op){
        Reading r=new Reading();
        if(raw==null||ERROR.matcher(raw).find())return r;
        boolean uid=false;
        for(String line:raw.split("[\\r\\n~]+")){
            String t=line.trim();
            if(t.startsWith("Uid mode:")){
                uid=true;t=t.substring(9).trim();
                if(t.isEmpty())continue;
            }
            boolean def=t.startsWith("Default mode:");
            if(def)t=t.substring(13).trim();
            if(t.startsWith("android:"))t=t.substring(8);
            int colon=t.indexOf(':');
            if(t.regionMatches(true,0,op+":",0,op.length()+1))t=t.substring(op.length()+1).trim();
            else if(!uid&&!def){continue;}
            else if(colon>=0 && t.substring(0,colon).matches("[A-Za-z_]+")){uid=false;continue;}
            Matcher m=MODE.matcher(t);
            if(m.matches()){
                String mode=m.group(1).toLowerCase(Locale.ROOT);
                if(def)r.def=mode;
                else if(uid)r.uid=mode;
                else r.pkg=mode;
            }else if(uid)r.uid=UNKNOWN;
            uid=false;
        }
        return r;
    }
    static boolean known(String v){return v!=null&&!v.isEmpty()&&!UNKNOWN.equals(v);}
    static String bucket(String s){
        if(s==null)return UNKNOWN;
        if(AdbService.isRestrictedBucket(s))return "45";
        String n=s.trim().split("\\s+")[0];
        return n.matches("5|10|20|30|40|50")?n:UNKNOWN;
    }
    String identity(String p)throws Exception{
        if(!valid(p)||p.equals(ctx.getPackageName())||android.os.Process.myUid()/100000!=0)throw new Exception("identity");
        PackageManager pm=ctx.getPackageManager();
        PackageInfo info=pm.getPackageInfo(p,PackageManager.GET_SIGNATURES);
        int uid=info.applicationInfo.uid;
        String[] peers=pm.getPackagesForUid(uid);
        if(uid<10000||uid>=100000||peers==null||peers.length!=1||!p.equals(peers[0])
           ||info.signatures==null||info.signatures.length==0)throw new Exception("scope");
        MessageDigest md=MessageDigest.getInstance("SHA-256");
        for(android.content.pm.Signature sig:info.signatures)md.update(sig.toByteArray());
        return uid+"/"+info.firstInstallTime+"/"+android.util.Base64.encodeToString(md.digest(),2);
    }
    // Frame each command independently; a final echo is not proof the inner command worked.
    static void append(StringBuilder s,String k,String cmd){
        s.append("echo @MA:").append(k).append("; ").append(cmd)
         .append(" 2>&1; ma_rc=$?; echo; echo @RC:$ma_rc; ");
    }
    static String field(String raw,String key){
        if(raw==null)return null;
        int start=raw.indexOf("@MA:"+key+"\n");
        if(start<0)return null;
        start+=key.length()+5;
        int end=raw.indexOf("@RC:",start);
        if(end<0||!raw.startsWith("@RC:0\n",end))return null;
        String val=raw.substring(start,end).trim();
        return val.contains("@MA:")||ERROR.matcher(val).find()?null:val;
    }
    private String read(StringBuilder s)throws Exception{
        String raw=svc.policyRead(s.append("echo @END").toString());
        return raw==null?"":raw.replace("\r","")+"\n";
    }
    static class Sample {
        final Map<String,String> v=new HashMap<>();
        final Map<String,Reading> parsed=new HashMap<>();
        String level=UNKNOWN;
        String get(String k){String s=v.get(k);return s==null?UNKNOWN:s;}
        boolean systemBlocked(){return "background_restricted".equals(level)||"hibernation".equals(level);}
        boolean imposed(){return systemBlocked()||blocked(get(OPS[0]));}
        boolean backgroundEvidence(){
            return systemBlocked() || parsed.get(OPS[0]).limited() || parsed.get(OPS[1]).limited();
        }
        boolean hasEvidence(){
            if(imposed()||"45".equals(get(BUCKET)))return true;
            for(int i=0;i<4;i++)if(parsed.get(OPS[i]).limited())return true;
            return false;
        }
        JSONObject json() throws Exception{
            JSONObject j=new JSONObject(v).put("level",level);
            for(String op:OPS){
                Reading r=parsed.get(op);
                if(!r.uid.isEmpty())j.put(op+"Uid",r.uid);
                if(!r.pkg.isEmpty())j.put(op+"Pkg",r.pkg);
            }
            return j;
        }
    }
    Sample readOne(String p)throws Exception{
        if(!valid(p))throw new Exception("invalid");
        StringBuilder s=new StringBuilder();
        for(String op:OPS)append(s,op,"cmd appops get --user 0 "+p+" "+op);
        if(Build.VERSION.SDK_INT>=28)append(s,BUCKET,"am get-standby-bucket --user 0 "+p);
        if(Build.VERSION.SDK_INT>=33)append(s,"level","am get-bg-restriction-level --user 0 "+p);
        append(s,WHITE,"cmd deviceidle whitelist");
        String raw=read(s);
        Sample t=new Sample();
        for(String op:OPS){
            Reading r=parse(field(raw,op),op);
            t.parsed.put(op,r);t.v.put(op,r.value());
        }
        t.v.put(BUCKET,bucket(field(raw,BUCKET)));
        String whitelist=field(raw,WHITE);
        String w=UNKNOWN;
        if(whitelist!=null && whitelist.contains("system,")){
            w="no";
            for(String l:whitelist.split("\n")){
                if(l.startsWith("system,"+p+",")){w="system";break;}
                if(l.startsWith("user,"+p+","))w="user";
            }
        }
        t.v.put(WHITE,w);
        String lev=field(raw,"level");
        if(lev!=null&&lev.matches("background_restricted|restricted_bucket|adaptive_bucket|unrestricted|exempted|hibernation"))t.level=lev;
        return t;
    }
    private static String command(String p,String k,String v){
        if(WHITE.equals(k))return "cmd deviceidle whitelist "+("user".equals(v)?"+":"-")+p;
        if(BUCKET.equals(k)){
            String b="45".equals(v)?"restricted":"40".equals(v)?"rare":"30".equals(v)?"frequent":"20".equals(v)?"working_set":"active";
            return "am set-standby-bucket --user 0 "+p+" "+b;
        }
        if(!Arrays.asList(OPS).contains(k)||!v.matches("ignore|allow|default"))throw new IllegalArgumentException();
        return "cmd appops set --user 0 "+p+" "+k+" "+v;
    }
    private Set<String> legacy(){
        Set<String> set=new HashSet<>(db.getStringSet("restrictedTrackedPkgs",Collections.<String>emptySet()));
        set.addAll(db.getStringSet("wlRemovedPkgs",Collections.<String>emptySet()));
        return set;
    }
    private JSONObject entry(String p)throws Exception{return new JSONObject(db.getString(PREFIX+p,"{}"));}
    private void save(String p,JSONObject j)throws Exception{
        SharedPreferences.Editor e=db.edit();
        if(j==null)e.remove(PREFIX+p);else e.putString(PREFIX+p,j.toString());
        if(!e.commit())throw new Exception("journal");
    }
    private static String target(String key){return WHITE.equals(key)?"no":BUCKET.equals(key)?"45":"ignore";}
    private static List<String> keys(JSONObject j){
        List<String> result=new ArrayList<>();
        for(Iterator<String> it=j.keys();it.hasNext();)result.add(it.next());
        return result;
    }
    private static String status(Sample t){
        if(t.imposed())return "limited";
        if(!known(t.get(OPS[0]))||"45".equals(t.get(BUCKET)))return t.hasEvidence()?"partial":"unknown";
        return t.hasEvidence()?"partial":"clear";
    }
    JSONObject inspect(String p)throws Exception{
        synchronized(WRITER){
            Sample t=readOne(p);
            JSONObject j=entry(p);
            boolean own=j.has("before");
            String state=status(t);
            boolean historic=legacy().contains(p);
            if(own){
                try{
                    if(!j.optString("id").equals(identity(p)))state="conflict";
                    else if("conflict".equals(j.optString("phase")))state="conflict";
                    else if(!"verified".equals(j.optString("phase")))state="pending";
                    else if(j.optBoolean("partial"))state="partial";
                    else for(String k:keys(j.getJSONObject("before"))){
                        if(!target(k).equals(t.get(k))){state=known(t.get(k))?"changed":"pending";break;}
                    }
                }catch(Exception ex){state="conflict";}
            }else if(historic||!t.parsed.get(OPS[0]).uid.isEmpty()||!t.parsed.get(OPS[1]).uid.isEmpty()
                    ||!t.parsed.get(OPS[2]).uid.isEmpty()||!t.parsed.get(OPS[3]).uid.isEmpty())state="legacy";
            else if(t.hasEvidence())state="external";
            return t.json().put("state",state).put("managed",own).put("legacy",historic)
                    .put("at",System.currentTimeMillis()).put("pkg",p);
        }
    }

    // Commands sent at most once. Preserve the journal on every uncertain outcome.
    private String write(String p,String id,Map<String,String> changes)throws Exception{
        if(changes.isEmpty())return "";
        if(!id.equals(identity(p)))throw new Exception("identity changed");
        StringBuilder s=new StringBuilder();
        for(String k:changes.keySet())append(s,k,command(p,k,changes.get(k)));
        String raw=svc.shWrite(s.append("echo @END").toString(),30000);
        return raw==null?"":raw.replace("\r","")+"\n";
    }
    // A slow AppOps/bucket read can lag a completed command. Never repeat a write.
    private Sample readBack(String p,Map<String,String> requested)throws Exception{
        Sample t=null;
        try{t=readOne(p);}catch(Exception ex){if(requested.isEmpty())throw ex;}
        boolean retry=t==null;
        if(t!=null)for(String k:requested.keySet()){
            if(!requested.get(k).equals(t.get(k))){retry=true;break;}
        }
        if(retry){
            SystemClock.sleep(240);
            return readOne(p);
        }
        return t;
    }
    static boolean explicitBlock(Reading r){
        return r!=null && r.uid.isEmpty() && ("ignore".equals(r.pkg)||"deny".equals(r.pkg));
    }
    // Resolve the OS default per operation. The literal mode "default" can still restrict
    // background use. Only trust an explicit "Default mode: allow" from an untouched op.
    private boolean platformAllows(Set<String> ops)throws Exception{
        String self=ctx.getPackageName();
        if(!valid(self))return false;
        StringBuilder s=new StringBuilder();
        for(String op:ops)append(s,op,"cmd appops get --user 0 "+self+" "+op);
        String raw=read(s);
        for(String op:ops){
            Reading r=parse(field(raw,op),op);
            if(!r.uid.isEmpty()||!r.pkg.isEmpty()||!"allow".equals(r.def))return false;
        }
        return true;
    }
    private boolean backgroundClear(Sample t){
        if(t.systemBlocked()||"restricted_bucket".equals(t.level)||"45".equals(t.get(BUCKET)))return false;
        for(int i=0;i<2;i++){
            if(Build.VERSION.SDK_INT<(i==0?28:26))continue;
            if(!"allow".equals(t.get(OPS[i])))return false;
        }
        return true;
    }
    private JSONObject resetBackground(String p,String id)throws Exception{
        Sample before=readOne(p);
        Map<String,String> requested=new LinkedHashMap<>();
        for(int i=0;i<2;i++){
            if(Build.VERSION.SDK_INT<(i==0?28:26))continue;
            String op=OPS[i];
            Reading r=before.parsed.get(op);
            if(explicitBlock(r))requested.put(op,"allow");
            else if(!"allow".equals(before.get(op)))return result("settings",false);
        }
        if(requested.isEmpty()||!platformAllows(requested.keySet()))return result("settings",false);
        // Revalidate exact targets and identity immediately before the scoped write.
        Sample check=readOne(p);
        for(int i=0;i<2;i++)if(!before.get(OPS[i]).equals(check.get(OPS[i])))return result("settings",false);
        if(db.contains(PREFIX+p))return result("conflict",false);
        String raw=write(p,id,requested);
        Sample after=readBack(p,requested);
        boolean ok=id.equals(identity(p)) && backgroundClear(after);
        for(String k:requested.keySet())if(field(raw,k)==null||!"allow".equals(after.get(k)))ok=false;
        return result(ok?"restored":"settings",ok).put("managed",false)
            .put("backgroundResidual",after.backgroundEvidence()).put("residual",after.hasEvidence()).put("actual",after.json());
    }
    private JSONObject apply(String p,boolean undo,boolean resetAllowed,boolean backgroundOnly)throws Exception{
        String id=identity(p);
        JSONObject j=entry(p);
        JSONObject original=j.optJSONObject("before");
        if(original!=null&&!id.equals(j.optString("id")))return result("conflict",false);
        if(undo && original==null){
            if(!resetAllowed || db.contains(PREFIX+p))return result("legacy",false);
            return resetBackground(p,id);
        }
        if(undo && resetAllowed)return result("conflict",false);
        if(!undo && original!=null)return result("pending",false);
        Sample t=readOne(p);
        Map<String,String> changes=new LinkedHashMap<>();
        if(!undo){
            if(legacy().contains(p)&&t.hasEvidence())return result("legacy",false);
            for(int i=0;i<4;i++)if(!t.parsed.get(OPS[i]).uid.isEmpty())return result("legacy",false);
            if(!known(t.get(OPS[0]))&&Build.VERSION.SDK_INT>=28)return result("unknown",false);
            original=new JSONObject();
            if(backgroundOnly){
                // Keep all device-idle exemptions, wake locks and foreground service policy intact.
                if(Build.VERSION.SDK_INT<28||t.hasEvidence()||!"allow".equals(t.get(OPS[0]))||
                       db.contains(PREFIX+p))return result("changed",false);
                changes.put(OPS[0],"ignore");
                j.put("backgroundOnly",true);
            }else{
                if("user".equals(t.get(WHITE)))changes.put(WHITE,"no");
                String old=t.get(BUCKET);
                if(Build.VERSION.SDK_INT>=31 && old.matches("10|20|30|40") && "no".equals(t.get(WHITE)))
                    changes.put(BUCKET,"45");
                for(int i=0;i<4;i++){
                    String k=OPS[i];
                    if("allow".equals(t.get(k)))changes.put(k,"ignore");
                }
            }
            if(changes.isEmpty())return result(t.hasEvidence()?"external":"unknown",false);
            if(changes.size()==1&&changes.containsKey(WHITE))return result("unknown",false);
            for(String k:changes.keySet())original.put(k,t.get(k));
            j.put("id",id).put("snapshot",t.json()).put("before",original).put("created",System.currentTimeMillis())
             .put("level",t.level).put("primary",t.get(OPS[0]));
        }else{
            // Never undo a setting that changed outside the operation.
            for(String k:keys(original)){
                if(target(k).equals(t.get(k)))changes.put(k,original.getString(k));
            }
            // Android 14 may retain restricted_bucket if bucket is restored before RUN_ANY.
            if(changes.containsKey(BUCKET)){changes.remove(BUCKET);changes.put(BUCKET,original.getString(BUCKET));}
            if(changes.containsKey(WHITE)){changes.remove(WHITE);changes.put(WHITE,"user");}
        }
        save(p,j.put("phase",undo?"undo":"apply"));
        String raw=write(p,id,changes);
        Sample after=readBack(p,changes);
        if(!identity(p).equals(id))return result("conflict",false);
        boolean uncertain=false,conflict=false;
        int hits=0;
        for(String k:keys(original)){
            String v=after.get(k),orig=original.getString(k);
            boolean issued=changes.containsKey(k);
            boolean rc=!issued||field(raw,k)!=null;
            if(!known(v)){uncertain=true;continue;}
            if(undo){
                if(v.equals(orig)&&rc)original.remove(k);
                else if(!issued&&!target(k).equals(v))conflict=true;
                else uncertain=true;
            }else if(target(k).equals(v)){
                if(rc)hits++;else uncertain=true;
            }else if(v.equals(orig)){
                original.remove(k);uncertain=true;
            }else conflict=true;
        }
        String state;
        boolean ok;
        if(undo){
            boolean primary="allow".equals(j.optString("primary"));
            boolean leftover=after.systemBlocked()&&!"background_restricted".equals(j.optString("level"))
                     &&!"hibernation".equals(j.optString("level"));
            if(primary&&!"allow".equals(after.get(OPS[0])))uncertain=true;
            if("adaptive_bucket".equals(j.optString("level"))&&"restricted_bucket".equals(after.level))uncertain=true;
            if(!UNKNOWN.equals(j.optString("level")) && UNKNOWN.equals(after.level))uncertain=true;
            ok=original.length()==0&&!uncertain&&!conflict&&!leftover;
            state=ok?"restored":conflict?"conflict":"pending";
            save(p,ok?null:j.put("phase",state));
        }else{
            boolean full=hits>0&&!uncertain&&!conflict&&after.imposed()
                    &&(!known(after.level)||after.systemBlocked()||"restricted_bucket".equals(after.level));
            for(int i=0;i<(backgroundOnly?1:4);i++){
                if((i==0&&Build.VERSION.SDK_INT<28)||(i==1&&Build.VERSION.SDK_INT<26)||(i==2&&Build.VERSION.SDK_INT<28))continue;
                if(!blocked(after.get(OPS[i])))full=false;
            }
            // A never-used app can remain in bucket 50. Only verify a bucket we actually set.
            if(changes.containsKey(BUCKET)&&!"45".equals(after.get(BUCKET)))full=false;
            ok=full;
            state=conflict?"conflict":full?"limited":hits>0?"partial":uncertain?"pending":"unknown";
            save(p,original.length()==0?null:j.put("phase",conflict||uncertain?state:"verified").put("partial",!full));
        }
        return result(state,ok).put("managed",db.contains(PREFIX+p))
            .put("backgroundResidual",after.backgroundEvidence()).put("residual",after.hasEvidence()).put("actual",after.json());
    }
    static JSONObject result(String status,boolean ok)throws Exception{
        return new JSONObject().put("state",status).put("ok",ok);
    }
    JSONObject change(String p,boolean undo){return change(p,undo,false);}
    JSONObject change(String p,boolean undo,boolean resetAllowed){
        OptimizationRules.Rule rule=undo?null:OptimizationRules.RULES.get(p);
        boolean narrow=rule!=null&&OptimizationRules.narrowOnly(rule,PkgSafety.optimizerLevel(ctx,p));
        return changeInternal(p,undo,resetAllowed,narrow);
    }
    private JSONObject changeInternal(String p,boolean undo,boolean resetAllowed,boolean backgroundOnly){
        synchronized(WRITER){
            long start=SystemClock.elapsedRealtime();
            JSONObject res;
            try{res=apply(p,undo,resetAllowed,backgroundOnly);}
            catch(Exception e){
                res=new JSONObject();
                try{res.put("state",e.getMessage()!=null&&e.getMessage().matches("scope|identity")?"conflict":"pending").put("ok",false);}
                catch(Exception ignored){}
            }
            if(undo&&!res.optBoolean("ok")){
                try{res.put("openSettings",true);}catch(Exception ignored){}
            }
            AdbService.opDiag("policy undo="+undo+" pkg="+p+" result="+res.optString("state")+" ms="+(SystemClock.elapsedRealtime()-start));
            return res;
        }
    }
    JSONObject single(String p,String op,boolean allow)throws Exception{
        synchronized(WRITER){
            String id=identity(p);
            if(!Arrays.asList(OPS).contains(op))return result("unknown",false);
            Sample t=readOne(p);
            String old=t.get(op),wanted=allow?"allow":"ignore";
            if(!known(old)||"foreground".equals(old)||"errored".equals(old))return result("unknown",false);
            if(old.equals(wanted))return result("verified",true).put("mode",old);
            JSONObject j=entry(p);
            if(j.has("before")&&j.getJSONObject("before").has(op))return result("conflict",false);
            String raw=write(p,id,Collections.singletonMap(op,wanted));
            Sample after=readOne(p);
            boolean ok=id.equals(identity(p))&&field(raw,op)!=null&&wanted.equals(after.get(op));
            if(OPS[0].equals(op)&&allow&&after.systemBlocked())ok=false;
            return result(ok?"verified":"pending",ok).put("mode",after.get(op));
        }
    }

    static final class Index {
        final Set<String> found=new HashSet<>(), managed=new HashSet<>(), old=new HashSet<>(), primary=new HashSet<>();
        final Map<String,String> tags=new HashMap<>();
        boolean complete=true;
    }
    Index index() {
        Index x=new Index();
        x.old.addAll(legacy());
        for(String key:db.getAll().keySet())if(key.startsWith(PREFIX))x.managed.add(key.substring(PREFIX.length()));
        StringBuilder s=new StringBuilder();
        for(int i=0;i<4;i++)for(String m:new String[]{"ignore","deny"})
            append(s,i+m,"cmd appops query-op --user 0 "+OPS[i]+" "+m);
        String raw="";
        try{raw=read(s);}catch(Exception ignored){}
        for(int i=0;i<4;i++)for(String m:new String[]{"ignore","deny"}){
            String v=field(raw,i+m);
            if(v==null){if(i<2)x.complete=false;continue;}
            for(String line:v.split("\n")){
                String p=line.trim();
                if("No operations.".equals(p))continue;
                if(valid(p)){
                    if(i==0)x.primary.add(p);
                    if(i<2)x.found.add(p);
                    else x.tags.put(p,"partial");
                }else if(!p.isEmpty()&&i<2)x.complete=false;
            }
        }
        if(!x.complete){
            // Older Android lacks query-op. Keep evidence for user 0 only.
            try{
                String dump=svc.policyRead("dumpsys appops | grep -E '^[[:space:]]*(Uid |Package |RUN_IN_BACKGROUND|RUN_ANY_IN_BACKGROUND)'");
                String pkg=null;boolean owner=false;
                for(String rawLine:dump.split("\n")){
                    String l=rawLine.trim();
                    if(l.startsWith("Uid ")){owner=l.startsWith("Uid u0");pkg=null;}
                    else if(l.startsWith("Package ")&&l.endsWith(":"))pkg=l.substring(8,l.length()-1).trim();
                    else if(owner&&valid(pkg)&&l.matches("RUN_(ANY_)?IN_BACKGROUND:.*(ignore|deny|mode=1\\b).*"))x.found.add(pkg);
                }
            }catch(Exception ignored){}
        }
        for(String p:x.found)x.tags.put(p,x.primary.contains(p)?"external":"partial");
        // A legacy record by itself does not establish an active restriction.
        for(String p:x.old)if(x.found.contains(p))x.tags.put(p,"legacy");
        for(String p:x.managed){
            String tag="pending";
            try{
                JSONObject j=entry(p);
                if(!identity(p).equals(j.optString("id")))tag="conflict";
                else if("conflict".equals(j.optString("phase")))tag="conflict";
                else if(j.optBoolean("partial")&&"verified".equals(j.optString("phase")))
                    tag=x.tags.containsKey(p)?"partial":"pending";
                else if("verified".equals(j.optString("phase"))&&x.complete)
                    tag=x.primary.contains(p)?"limited":x.found.contains(p)?"partial":"changed";
            }catch(Exception ignored){}
            x.tags.put(p,tag);
        }
        // Keep restore authority separate from current evidence used by counts and grouping.
        return x;
    }
}
