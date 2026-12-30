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
    static boolean valid(String p){return "android".equals(p)||p!=null && p.matches("[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+");}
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
    private static final class IdentityError extends Exception {
        final String reason;
        IdentityError(String reason){super("scope");this.reason=reason;}
    }
    // List hints use the existing inventory. Only a fresh package check authorizes a write.
    static Map<String,String> restrictionHints(Map<String,Integer> ids){
        Set<Integer> seen=new HashSet<>(), shared=new HashSet<>();
        for(Integer uid:ids.values())if(uid!=null&&!seen.add(uid))shared.add(uid);
        Map<String,String> hints=new HashMap<>();
        for(Map.Entry<String,Integer> e:ids.entrySet()){
            Integer uid=e.getValue();
            if(uid==null)continue;
            String reason=OptimizationRules.identityGuard(uid,shared.contains(uid),false);
            if(!reason.isEmpty())hints.put(e.getKey(),reason);
        }
        return hints;
    }
    static boolean packageCandidate(String p){
        return valid(p)&&!"com.henry.appmanager".equals(p)&&!"com.henry.appmanager.multi".equals(p);
    }
    String identity(String p)throws Exception{return identity(p,false);}
    private String identity(String p,boolean scoped)throws Exception{
        return identity(p,scoped,null);
    }
    // Peer lookups may be shared within one read-only list pass, never across writes.
    private String identity(String p,boolean scoped,Map<Integer,String[]> peersByUid)throws Exception{
        if(!valid(p)||p.equals(ctx.getPackageName()))throw new IdentityError("identity");
        if(android.os.Process.myUid()/100000!=0)throw new IdentityError("systemScope");
        PackageManager pm=ctx.getPackageManager();
        PackageInfo info=pm.getPackageInfo(p,PackageManager.GET_SIGNATURES);
        if(info.applicationInfo==null)throw new IdentityError("unverifiedIdentity");
        int uid=info.applicationInfo.uid;
        String guard=OptimizationRules.identityGuard(uid,false,false);
        if(!scoped&&!guard.isEmpty())throw new IdentityError(guard);
        String[] peers=peersByUid==null?null:peersByUid.get(uid);
        if(peers==null){
            peers=pm.getPackagesForUid(uid);
            if(peersByUid!=null && peers!=null)peersByUid.put(uid,peers);
        }
        if(scoped){
            if(!packageCandidate(p)||uid<0||uid>=100000||peers==null||!Arrays.asList(peers).contains(p))
                throw new IdentityError("unverifiedIdentity");
            if(uid<10000&&(info.applicationInfo.flags&android.content.pm.ApplicationInfo.FLAG_SYSTEM)==0)
                throw new IdentityError("unverifiedIdentity");
            if(uid==1000&&(!"android.uid.system".equals(info.sharedUserId)&&!"android".equals(p)
                    ||pm.checkSignatures(p,"android")!=PackageManager.SIGNATURE_MATCH))
                throw new IdentityError("systemUid");
            if(uid>=10000&&peers.length<2)throw new IdentityError("unverifiedIdentity");
        }else{
            if(peers!=null&&peers.length>1)throw new IdentityError("sharedUid");
            if(peers==null||peers.length!=1||!p.equals(peers[0]))throw new IdentityError("unverifiedIdentity");
        }
        if(info.signatures==null||info.signatures.length==0)throw new IdentityError("unverifiedIdentity");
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
            String reason="";
            String current="";
            boolean fg=own&&j.optBoolean("foregroundOnly");
            try{current=identity(p,fg||j.optBoolean("packageOnly"));}
            catch(IdentityError e){reason=e.reason;}
            catch(Exception e){reason="unverifiedIdentity";}
            if(own){
                try{
                    if(!reason.isEmpty())state="conflict";
                    else if(!j.optString("id").equals(current)){state="conflict";reason="installChanged";}
                    else if("conflict".equals(j.optString("phase")))state="conflict";
                    else if("partial".equals(j.optString("phase"))&&t.hasEvidence())state="partial";
                    else if(!"verified".equals(j.optString("phase")))state="pending";
                    else if(fg)state="ignore".equals(t.get(OPS[2]))?"fg_limited":"changed";
                    else if(j.optBoolean("partial"))state="partial";
                    else for(String k:keys(j.getJSONObject("before"))){
                        if(!target(k).equals(t.get(k))){state=known(t.get(k))?"changed":"pending";break;}
                    }
                }catch(Exception ex){state="conflict";}
            }else if(historic||!t.parsed.get(OPS[0]).uid.isEmpty()||!t.parsed.get(OPS[1]).uid.isEmpty()
                    ||!t.parsed.get(OPS[2]).uid.isEmpty()||!t.parsed.get(OPS[3]).uid.isEmpty())state="legacy";
            else if(t.hasEvidence())state="external";
            return t.json().put("state",state).put("reason",fg&&reason.isEmpty()?"systemUid":reason).put("managed",own).put("legacy",historic)
                    .put("at",System.currentTimeMillis()).put("pkg",p);
        }
    }

    // Commands sent at most once. Preserve the journal on every uncertain outcome.
    private String write(String p,String id,Map<String,String> changes)throws Exception{
        return write(p,id,changes,false);
    }
    private String write(String p,String id,Map<String,String> changes,boolean scoped)throws Exception{
        if(changes.isEmpty())return "";
        if(!id.equals(identity(p,scoped)))throw new Exception("identity changed");
        if(scoped)for(Map.Entry<String,String> e:changes.entrySet()){
            if(!Arrays.asList(OPS).subList(0,4).contains(e.getKey())||
                    !("allow".equals(e.getValue())||"ignore".equals(e.getValue())))
                throw new IdentityError("systemUid");
        }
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
    // Each explicitly selected package is checked separately. No UID mode, whitelist or bucket writes.
    // Compare live peer readings, not a presumed "allow" baseline: a sibling may have
    // its own earlier restriction. Nothing in this method writes to the peer.
    private String peerState(String p)throws Exception{
        PackageManager pm=ctx.getPackageManager();
        int uid=pm.getPackageInfo(p,0).applicationInfo.uid;
        String[] names=pm.getPackagesForUid(uid);
        if(names==null||!Arrays.asList(names).contains(p))return null;
        java.util.TreeSet<String> peers=new java.util.TreeSet<>();
        for(String name:names)if(!p.equals(name)&&valid(name))peers.add(name);
        if(peers.isEmpty())return names.length==1?"single":null;
        String monitor=peers.contains("android")?"android":peers.first();
        StringBuilder cmd=new StringBuilder();
        for(int i=0;i<4;i++)append(cmd,"peer"+i,"cmd appops get --user 0 "+monitor+" "+OPS[i]);
        if(Build.VERSION.SDK_INT>=33){
            append(cmd,"peerLevel","am get-bg-restriction-level --user 0 "+monitor);
            if(peers.contains("com.android.settings")&&!"com.android.settings".equals(monitor))
                append(cmd,"settingsLevel","am get-bg-restriction-level --user 0 com.android.settings");
        }
        String raw=read(cmd);
        StringBuilder state=new StringBuilder(peers.toString());
        for(int i=0;i<4;i++){
            String mode=parse(field(raw,"peer"+i),OPS[i]).value();
            if(!known(mode))return null;
            state.append('/').append(mode);
        }
        if(Build.VERSION.SDK_INT>=33){
            String level=field(raw,"peerLevel");
            if(level==null||level.isEmpty())return null;
            state.append('/').append(level);
            if(peers.contains("com.android.settings")&&!"com.android.settings".equals(monitor)){
                level=field(raw,"settingsLevel");
                if(level==null||level.isEmpty())return null;
                state.append('/').append(level);
            }
        }
        return state.toString();
    }
    JSONObject manualPackage(String p){
        return changeInternal(p,false,false,true);
    }
    private JSONObject apply(String p,boolean undo,boolean resetAllowed,boolean manualPackage)throws Exception{
        JSONObject j=entry(p);
        boolean oldFg=j.optBoolean("foregroundOnly");
        boolean scoped=manualPackage||(undo&&!resetAllowed&&(oldFg||j.optBoolean("packageOnly")));
        String id=identity(p,scoped);
        JSONObject original=j.optJSONObject("before");
        if(original!=null&&!id.equals(j.optString("id")))return result("conflict",false).put("reason","installChanged");
        if(undo && original==null){
            if(!resetAllowed || db.contains(PREFIX+p))return result("legacy",false);
            return resetBackground(p,id);
        }
        if(undo && resetAllowed)return result("conflict",false);
        if(!undo && original!=null)return result("pending",false);
        String peers=null;
        if(scoped){
            if(!undo){
                if(db.contains(PREFIX+p)||legacy().contains(p))return result("conflict",false);
                peers=peerState(p);
                if(peers==null)return result("settings",false).put("reason","scopeUnavailable");
                j.put("packageOnly",true);
            }else{
                if(original==null||!id.equals(j.optString("id")))return result("conflict",false);
                for(String op:keys(original))if(!Arrays.asList(OPS).subList(0,4).contains(op)||
                        (oldFg&&!OPS[2].equals(op))||!"allow".equals(original.optString(op)))return result("conflict",false);
            }
        }
        Sample t=readOne(p);
        Map<String,String> changes=new LinkedHashMap<>();
        if(!undo){
            if(legacy().contains(p)&&t.hasEvidence())return result("legacy",false);
            // A UID override or missing mode for one operation does not authorize
            // changing it, and does not prevent a verified package write for another.
            original=new JSONObject();
            if(!scoped&&"user".equals(t.get(WHITE)))changes.put(WHITE,"no");
            String old=t.get(BUCKET);
            if(!scoped&&Build.VERSION.SDK_INT>=31 && old.matches("10|20|30|40") && "no".equals(t.get(WHITE)))
                changes.put(BUCKET,"45");
            for(int i=0;i<4;i++){
                String k=OPS[i];
                if(t.parsed.get(k).uid.isEmpty()&&"allow".equals(t.get(k)))changes.put(k,"ignore");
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
        if(scoped&&!undo){
            Sample recheck=readOne(p);
            for(String k:changes.keySet())if(!"allow".equals(recheck.get(k)))return result("changed",false);
        }
        save(p,j.put("phase",undo?"undo":"apply"));
        String raw=write(p,id,changes,scoped);
        Sample after=readBack(p,changes);
        if(!identity(p,scoped).equals(id))return result("conflict",false);
        if(scoped&&!undo){
            String current=null;
            try{current=peerState(p);}catch(Exception unavailable){}
            if(!peers.equals(current)){
                // Revert only our own confirmed transitions. Never edit the peer.
                Map<String,String> revert=new LinkedHashMap<>();
                for(String k:changes.keySet())if("ignore".equals(after.get(k)))revert.put(k,"allow");
                write(p,id,revert,true);
                Sample restored=readBack(p,revert);
                boolean clean=true;
                for(String k:changes.keySet())if(!"allow".equals(restored.get(k)))clean=false;
                if(clean&&id.equals(identity(p,true)))save(p,null);
                return result("conflict",false).put("reason","scopeUnavailable").put("managed",db.contains(PREFIX+p));
            }
        }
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
            if(!scoped&&primary&&!"allow".equals(after.get(OPS[0])))uncertain=true;
            if("adaptive_bucket".equals(j.optString("level"))&&"restricted_bucket".equals(after.level))uncertain=true;
            if(!UNKNOWN.equals(j.optString("level")) && UNKNOWN.equals(after.level))uncertain=true;
            ok=original.length()==0&&!uncertain&&!conflict&&!leftover;
            state=ok?"restored":conflict?"conflict":"pending";
            save(p,ok?null:j.put("phase",state));
        }else{
            boolean full=hits>0&&!uncertain&&!conflict&&after.imposed()
                    &&(!known(after.level)||after.systemBlocked()||"restricted_bucket".equals(after.level));
            for(int i=0;i<4;i++){
                if((i==0&&Build.VERSION.SDK_INT<28)||(i==1&&Build.VERSION.SDK_INT<26)||(i==2&&Build.VERSION.SDK_INT<28))continue;
                if(!blocked(after.get(OPS[i])))full=false;
            }
            // A never-used app can remain in bucket 50. Only verify a bucket we actually set.
            if(changes.containsKey(BUCKET)&&!"45".equals(after.get(BUCKET)))full=false;
            // Count only confirmed writes. Keep the precise scope in the journal and diagnostics.
            ok=hits>0&&!conflict&&after.hasEvidence();
            state=conflict?"conflict":full?"limited":hits>0?"partial":uncertain?"pending":"unknown";
            save(p,original.length()==0?null:j.put("phase",conflict||uncertain?state:"verified").put("partial",!full));
        }
        return result(state,ok).put("packageOnly",scoped).put("managed",db.contains(PREFIX+p))
            .put("backgroundResidual",after.backgroundEvidence()).put("residual",after.hasEvidence()).put("actual",after.json());
    }
    static JSONObject result(String status,boolean ok)throws Exception{
        return new JSONObject().put("state",status).put("ok",ok);
    }
    JSONObject change(String p,boolean undo){return change(p,undo,false);}
    JSONObject change(String p,boolean undo,boolean resetAllowed){
        return changeInternal(p,undo,resetAllowed,false);
    }
    private JSONObject changeInternal(String p,boolean undo,boolean resetAllowed,boolean manualPackage){
        synchronized(WRITER){
            long start=SystemClock.elapsedRealtime();
            JSONObject res;
            try{res=apply(p,undo,resetAllowed,manualPackage);}
            catch(Exception e){
                res=new JSONObject();
                try{
                    res.put("state",e instanceof IdentityError?"conflict":"pending").put("ok",false);
                    if(e instanceof IdentityError)res.put("reason",((IdentityError)e).reason);
                    else if(e instanceof PackageManager.NameNotFoundException)res.put("reason","unverifiedIdentity");
                }
                catch(Exception ignored){}
            }
            if(res.optBoolean("ok")&&packageCandidate(p)&&(manualPackage||(undo&&res.optBoolean("packageOnly")))){
                // Ask Android to persist pending AppOps once. This never sets another package's mode.
                try{
                    String out=svc.shWrite("cmd appops write-settings",5000);
                    AdbService.opDiag("policy persist="+(out!=null&&out.contains("Current settings written")?"confirmed":"unconfirmed"));
                }catch(Exception unavailable){AdbService.opDiag("policy persist=unconfirmed");}
            }
            if(undo&&!res.optBoolean("ok")){
                try{res.put("openSettings",true);}catch(Exception ignored){}
            }
            AdbService.opDiag("policy undo="+undo+" pkg="+p+" result="+res.optString("state")+" ms="+(SystemClock.elapsedRealtime()-start)
                    +(res.has("reason")?" reason="+res.optString("reason"):""));
            return res;
        }
    }
    JSONObject single(String p,String op,boolean allow)throws Exception{
        synchronized(WRITER){
            String id;
            try{id=identity(p);}
            catch(IdentityError e){return result("conflict",false).put("reason",e.reason);}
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
        Set<String> fgBlocks=new HashSet<>();
        x.old.addAll(legacy());
        for(String key:db.getAll().keySet())if(key.startsWith(PREFIX))x.managed.add(key.substring(PREFIX.length()));
        StringBuilder s=new StringBuilder();
        for(int i=0;i<4;i++)for(String m:new String[]{"ignore","deny"})
            append(s,i+m,"cmd appops query-op --user 0 "+OPS[i]+" "+m);
        if(!x.managed.isEmpty()&&Build.VERSION.SDK_INT>=31)
            append(s,"standby","am get-standby-bucket --user 0");
        String raw="";
        try{raw=read(s);}catch(Exception ignored){}
        for(int i=0;i<4;i++)for(String m:new String[]{"ignore","deny"}){
            String v=field(raw,i+m);
            if(v==null){if(i<2)x.complete=false;continue;}
            for(String line:v.split("\n")){
                String p=line.trim();
                if("No operations.".equals(p))continue;
                if(valid(p)){
                    if(i==2&&"ignore".equals(m))fgBlocks.add(p);
                    if(i==0)x.primary.add(p);
                    x.found.add(p);
                }else if(!p.isEmpty()&&i<2)x.complete=false;
            }
        }
        if(!x.complete){
            // Older Android lacks query-op. Keep evidence for user 0 only.
            try{
                String dump=svc.policyRead("dumpsys appops | grep -E '^[[:space:]]*(Uid |Package |RUN_IN_BACKGROUND|RUN_ANY_IN_BACKGROUND|START_FOREGROUND|WAKE_LOCK)'");
                String pkg=null;boolean owner=false;
                for(String rawLine:dump.split("\n")){
                    String l=rawLine.trim();
                    if(l.startsWith("Uid ")){owner=l.startsWith("Uid u0");pkg=null;}
                    else if(l.startsWith("Package ")&&l.endsWith(":"))pkg=l.substring(8,l.length()-1).trim();
                    else if(owner&&valid(pkg)&&l.matches("(RUN_(ANY_)?IN_BACKGROUND|START_FOREGROUND|WAKE_LOCK):.*(ignore|deny|mode=1\\b).*"))x.found.add(pkg);
                }
            }catch(Exception ignored){}
        }
        String standby=field(raw,"standby");
        if(standby!=null)for(String line:standby.split("\n")){
            int colon=line.indexOf(':');
            if(colon<1)continue;
            String p=line.substring(0,colon).trim();
            if(x.managed.contains(p)&&"45".equals(bucket(line.substring(colon+1))))x.found.add(p);
        }
        for(String p:x.found)x.tags.put(p,x.primary.contains(p)?"external":"partial");
        // A legacy record by itself does not establish an active restriction.
        for(String p:x.old)if(x.found.contains(p))x.tags.put(p,"legacy");
        Map<Integer,String[]> peersByUid=new HashMap<>();
        for(String p:x.managed){
            String tag="pending";
            try{
                JSONObject j=entry(p);
                boolean fg=j.optBoolean("foregroundOnly");
                if(!identity(p,fg||j.optBoolean("packageOnly"),peersByUid).equals(j.optString("id")))tag="conflict";
                else if(fg)tag="verified".equals(j.optString("phase"))&&fgBlocks.contains(p)?"fg_limited":"pending";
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
