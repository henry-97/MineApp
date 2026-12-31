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
    // SCHEDULE_EXACT_ALARM is an individual permission, never a bulk restriction.
    private static final List<String> BACKGROUND=Collections.unmodifiableList(Arrays.asList(OPS).subList(0,4));
    private static final String ALARM=OPS[4], UID="uid.";
    private static boolean reversible(String mode){
        return "allow".equals(mode)||"default".equals(mode)||"foreground".equals(mode);
    }
    private static boolean uidKey(String key){return key.startsWith(UID)&&BACKGROUND.contains(key.substring(UID.length()));}
    private static boolean supported(String op){
        return "WAKE_LOCK".equals(op)||Build.VERSION.SDK_INT>=("RUN_IN_BACKGROUND".equals(op)?26:28);
    }
    static final String BUCKET="bucket", WHITE="white", UNKNOWN="?", PREFIX="policy708.";
    private final Context ctx;
    private final AdbService svc;
    private final SharedPreferences db;
    private static final String INITIAL="observed450.";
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
            if(t.regionMatches(true,0,"Uid mode:",0,9)){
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
        return valid(p)&&!OptimizationRules.manager(p);
    }
    static boolean archiveCandidate(String p){
        return valid(p)&&!(BuildCfg.IS_MULTI?"com.henry.appmanager.multi":"com.henry.appmanager").equals(p);
    }
    String identity(String p)throws Exception{return identity(p,false);}
    // ROM visibility filters can omit the target from getPackagesForUid().
    // Recheck only the affected UID via the authorized channel.
    private String[] peers(PackageManager pm,int uid,String p,boolean fallback)throws Exception{
        String[] names=pm.getPackagesForUid(uid);
        if(!fallback||!OptimizationRules.ownerUid(uid)||(names!=null&&Arrays.asList(names).contains(p)))return names;
        return shellMembers(uid,p);
    }
    private String[] shellMembers(int uid,String p)throws Exception{
        StringBuilder query=new StringBuilder();
        append(query,"members","cmd package list packages -U --user 0 --uid "+uid);
        String rows=field(read(query),"members");
        if(rows==null)return null;
        Set<String> found=new HashSet<>();
        for(String raw:rows.split("\n")){
            String line=raw.trim(),suffix=" uid:"+uid;
            if(!line.startsWith("package:")||!line.endsWith(suffix))return null;
            String member=line.substring(8,line.length()-suffix.length());
            if(!valid(member))return null;
            found.add(member);
        }
        return found.contains(p)?found.toArray(new String[0]):null;
    }
    // A scoped fallback may never change another package. Fail closed on filtered membership.
    private boolean soleOwner(String p,String id){
        try{
            if(Build.VERSION.SDK_INT<29||!packageCandidate(p)||!id.equals(privateId(p)))return false;
            int uid=Integer.parseInt(id.substring(0,id.indexOf('/')));
            if(uid<10000||uid>19999)return false;
            String[] members=shellMembers(uid,p);
            return members!=null&&members.length==1&&p.equals(members[0]);
        }catch(Exception unavailable){return false;}
    }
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
            peers=peers(pm,uid,p,scoped&&peersByUid==null);
            if(peersByUid!=null && peers!=null)peersByUid.put(uid,peers);
        }
        if(scoped){
            // OEM packages on a reserved UID can be store-installed without FLAG_SYSTEM.
            // Check the actual owner, membership and signing identity, not the install location.
            if(!packageCandidate(p)||!OptimizationRules.ownerUid(uid)||peers==null||!Arrays.asList(peers).contains(p))
                throw new IdentityError("unverifiedIdentity");
        }else{
            if(peers!=null&&peers.length>1)throw new IdentityError("sharedUid");
            if(peers==null||peers.length!=1||!p.equals(peers[0]))throw new IdentityError("unverifiedIdentity");
        }
        return uid+"/"+info.firstInstallTime+"/"+signer(pm,p,info);
    }
    String archiveIdentity(String p)throws Exception{
        if(!packageCandidate(p)||android.os.Process.myUid()/100000!=0)throw new IdentityError("identity");
        PackageManager pm=ctx.getPackageManager();
        PackageInfo info=pm.getPackageInfo(p,PackageManager.GET_SIGNATURES|PackageManager.MATCH_UNINSTALLED_PACKAGES);
        if(info.applicationInfo==null)throw new IdentityError("unverifiedIdentity");
        int uid=info.applicationInfo.uid;
        if(!OptimizationRules.ownerUid(uid))throw new IdentityError("systemScope");
        boolean system=(info.applicationInfo.flags&android.content.pm.ApplicationInfo.FLAG_SYSTEM)!=0;
        return uid+"/"+(system?"system":String.valueOf(info.firstInstallTime))+"/"+signer(pm,p,info);
    }
    private String signer(PackageManager pm,String p,PackageInfo info)throws Exception{
        int uid=info.applicationInfo.uid;
        android.content.pm.Signature[] signers=info.signatures;
        if((signers==null||signers.length==0)&&Build.VERSION.SDK_INT>=28){
            PackageInfo signed=pm.getPackageInfo(p,PackageManager.GET_SIGNING_CERTIFICATES);
            if(signed.applicationInfo!=null&&signed.applicationInfo.uid==uid&&signed.firstInstallTime==info.firstInstallTime
                    &&signed.signingInfo!=null)signers=signed.signingInfo.getApkContentsSigners();
        }
        if(signers==null||signers.length==0)throw new IdentityError("unverifiedIdentity");
        MessageDigest md=MessageDigest.getInstance("SHA-256");
        for(android.content.pm.Signature sig:signers)md.update(sig.toByteArray());
        return android.util.Base64.encodeToString(md.digest(),2);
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
        String get(String k){
            if(uidKey(k)){
                Reading r=parsed.get(k.substring(UID.length()));
                if(r==null)return UNKNOWN;
                if(!r.uid.isEmpty())return r.uid;
                // A package row never proves what a missing UID row means.
                return v.containsKey(k)?v.get(k):UNKNOWN;
            }
            String s=v.get(k);return s==null?UNKNOWN:s;
        }
        boolean systemBlocked(){return "background_restricted".equals(level)||"hibernation".equals(level);}
        // Android can report a sibling's background level for the entire shared UID.
        boolean imposed(boolean scoped){return (!scoped&&systemBlocked())||blocked(get(OPS[0]));}
        boolean backgroundEvidence(boolean scoped){
            return (!scoped&&systemBlocked()) || parsed.get(OPS[0]).limited() || parsed.get(OPS[1]).limited();
        }
        boolean allAllowed(){
            for(String k:BACKGROUND)if(supported(k)&&!"allow".equals(get(k)))return false;
            return true;
        }
        boolean uidOverride(){
            for(String k:BACKGROUND)if(!parsed.get(k).uid.isEmpty())return true;
            return false;
        }
        boolean hasEvidence(){return hasEvidence(false);}
        boolean hasEvidence(boolean scoped){
            if(imposed(scoped)||"45".equals(get(BUCKET)))return true;
            for(String k:BACKGROUND)if(parsed.get(k).limited())return true;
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
        t.v.put(WHITE,whiteMode(field(raw,WHITE),p));
        String lev=field(raw,"level");
        if(lev!=null&&lev.matches("background_restricted|restricted_bucket|adaptive_bucket|unrestricted|exempted|hibernation"))t.level=lev;
        return t;
    }
    private static String whiteMode(String whitelist,String p){
        if(whitelist==null||!(whitelist.startsWith("system,")||whitelist.contains("\nsystem,")))return UNKNOWN;
        if(whitelist.startsWith("system,"+p+",")||whitelist.contains("\nsystem,"+p+","))return "system";
        if(whitelist.startsWith("user,"+p+",")||whitelist.contains("\nuser,"+p+","))return "user";
        return "no";
    }
    private static boolean whiteRemoved(JSONObject j,String current){
        JSONObject before=j.optJSONObject("before");
        return wants(j)&&before!=null&&"user".equals(before.optString(WHITE))&&"no".equals(current);
    }
    // Only for a verified sole owner. Ask about the numeric UID directly where
    // the package response omitted its UID line. Never synthesize "allow".
    private void readUidModes(String p,Sample t,Set<String> keys){
        try{readUidModesChecked(p,t,keys);}
        catch(Exception unavailable){AdbService.opDiag("uid read unavailable pkg="+p);}
    }
    private void readUidModesChecked(String p,Sample t,Set<String> keys)throws Exception{
        StringBuilder s=new StringBuilder();
        int uid=-1;
        for(String key:keys){
            if(!uidKey(key)||known(t.get(key)))continue;
            String op=key.substring(UID.length());
            if(s.length()==0){
                uid=ctx.getPackageManager().getPackageInfo(p,0).applicationInfo.uid;
                if(uid<10000||uid>19999)return;
            }
            append(s,key,"cmd appops get --user 0 "+uid+" "+op);
        }
        if(s.length()==0)return;
        String raw=read(s);
        StringBuilder evidence=new StringBuilder();
        for(String key:keys)if(uidKey(key)&&!known(t.get(key))){
            String op=key.substring(UID.length());
            Reading direct=parse(field(raw,key),op);
            Reading current=t.parsed.get(op);
            if(known(direct.uid))current.uid=direct.uid;
            else if(known(direct.def))t.v.put(key,direct.def);
            else if(known(direct.pkg))current.uid=direct.pkg;
            if(known(current.uid))t.v.put(op,UNKNOWN);
            evidence.append(' ').append(op).append('=').append(t.get(key));
        }
        AdbService.opDiag("uid read pkg="+p+evidence);
    }
    private static String command(String p,String k,String v){
        if(WHITE.equals(k))return "cmd deviceidle whitelist "+("user".equals(v)?"+":"-")+p;
        if(BUCKET.equals(k)){
            String b="45".equals(v)?"restricted":"40".equals(v)?"rare":"30".equals(v)?"frequent":"20".equals(v)?"working_set":"active";
            return "am set-standby-bucket --user 0 "+p+" "+b;
        }
        boolean uid=uidKey(k);
        if(uid)k=k.substring(UID.length());
        if(!Arrays.asList(OPS).contains(k)||!("ignore".equals(v)||reversible(v)))throw new IllegalArgumentException();
        return "cmd appops set --user 0 "+(uid?"--uid ":"")+p+" "+k+" "+v;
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
    private static String status(Sample t,boolean scoped){
        if(t.imposed(scoped))return "limited";
        if(t.hasEvidence(scoped))return "partial";
        return known(t.get(OPS[0]))?"clear":"unknown";
    }
    JSONObject inspect(String p)throws Exception{return inspect(p,null);}
    private static JSONObject snapshot(String p,Sample t,String state)throws Exception{
        return t.json().put("state",state).put("at",System.currentTimeMillis()).put("pkg",p);
    }
    JSONObject inspect(String p,JSONObject controls)throws Exception{
        synchronized(WRITER){
            Sample t=readOne(p);
            JSONObject j=entry(p);
            boolean own=j.has("before");
            boolean historic=legacy().contains(p);
            String reason="";
            String current="";
            boolean fg=own&&j.optBoolean("foregroundOnly");
            boolean scoped=fg||j.optBoolean("packageOnly");
            try{current=identity(p,scoped);}
            catch(IdentityError e){reason=e.reason;}
            catch(Exception e){reason="unverifiedIdentity";}
            if(!own&&!reason.isEmpty())scoped=true;
            if(controls!=null){
                Target who=null;
                try{if(packageCandidate(p))who=targetFor(p,true);}catch(Exception unavailable){}
                if(who!=null&&(!own||who.id.equals(j.optString("id"))))reason="";
                else who=null;
                Boolean sole=null;
                for(String op:BACKGROUND){
                    if(!supported(op))continue;
                    String key=liveKey(t,op);
                    String mode=t.get(key);
                    boolean edit=who!=null&&(reversible(mode)||"ignore".equals(mode));
                    if(edit&&uidKey(key)){
                        if(sole==null)sole=!who.scoped&&soleOwner(p,who.id);
                        edit=sole;
                    }
                    controls.put(op,new JSONObject().put("mode",mode).put("toggle",edit));
                }
                JSONObject alarm=alarmControl(p,t);
                if(alarm!=null){
                    if(who==null)alarm.put("toggle",false);
                    controls.put(ALARM,alarm);
                }
            }
            String state=status(t,scoped);
            if(own){
                try{
                    if(!reason.isEmpty())state="conflict";
                    else if(!j.optString("id").equals(current)){state="conflict";reason="installChanged";}
                    else if("conflict".equals(j.optString("phase")))state="conflict";
                    else if("partial".equals(j.optString("phase"))&&t.hasEvidence(scoped))state="partial";
                    else if(!"verified".equals(j.optString("phase")))state="pending";
                    else if(fg)state="ignore".equals(t.get(OPS[2]))?"fg_limited":"changed";
                    else if(j.optBoolean("partial"))state=t.hasEvidence(scoped)||whiteRemoved(j,t.get(WHITE))?"partial":"changed";
                    else for(String k:keys(j.getJSONObject("before"))){
                        if(!target(k).equals(t.get(k))){state=known(t.get(k))?"changed":"pending";break;}
                    }
                }catch(Exception ex){state="conflict";}
            }else if(historic||t.uidOverride())state="legacy";
            else if(t.hasEvidence(scoped))state="external";
            return snapshot(p,t,state).put("reason",fg&&reason.isEmpty()?"systemUid":reason).put("managed",own).put("legacy",historic);
        }
    }

    // Commands sent at most once. Preserve the journal on every uncertain outcome.
    private String write(String p,String id,Map<String,String> changes)throws Exception{
        return write(p,id,changes,false);
    }
    private String write(String p,String id,Map<String,String> changes,boolean scoped)throws Exception{
        if(changes.isEmpty())return "";
        if(!id.equals(identity(p,scoped)))throw new Exception("identity changed");
        boolean uid=false;
        for(String key:changes.keySet()){
            if(scoped&&!BACKGROUND.contains(key)&&!ALARM.equals(key))throw new IdentityError("systemUid");
            uid|=uidKey(key);
        }
        if(uid&&!soleOwner(p,id))throw new IdentityError("sharedUid");
        StringBuilder s=new StringBuilder();
        for(String k:changes.keySet())append(s,k,command(p,k,changes.get(k)));
        String raw=svc.shWrite(s.append("echo @END").toString(),30000);
        return raw==null?"":raw.replace("\r","")+"\n";
    }
    // A slow AppOps/bucket read can lag a completed command. Never repeat a write.
    private Sample readBack(String p,Map<String,String> requested)throws Exception{
        Sample t=null;
        try{t=readOne(p);}catch(Exception ex){if(requested.isEmpty())throw ex;}
        for(int wait:new int[]{240,540}){
            boolean retry=t==null;
            if(t!=null)for(String k:requested.keySet()){
                if(!requested.get(k).equals(t.get(k))){retry=true;break;}
            }
            if(!retry)break;
            SystemClock.sleep(wait);
            t=readOne(p);
        }
        readUidModes(p,t,requested.keySet());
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
    // First install or other edition: the user has explicitly selected these packages.
    // A missing journal cannot establish past standby values or whitelist membership.
    private JSONObject resetBackground(String p)throws Exception{
        if(!packageCandidate(p)||db.contains(PREFIX+p))return result("conflict",false);
        Target target=targetFor(p,true);
        boolean scoped=target.scoped;
        String id=target.id;
        Sample before=readOne(p);
        Map<String,String> requested=new LinkedHashMap<>();
        for(String op:BACKGROUND){
            Reading r=before.parsed.get(op);
            if(!scoped&&"ignore".equals(r.uid)&&soleOwner(p,id))requested.put(UID+op,"allow");
            if(!explicitBlock(r))continue;
            if("ignore".equals(r.pkg)||platformAllows(Collections.singleton(op)))requested.put(op,"allow");
        }
        boolean restrictedBucket=!scoped&&Build.VERSION.SDK_INT>=31&&"45".equals(before.get(BUCKET));
        if(requested.isEmpty()&&!restrictedBucket)return result("settings",false);
        Sample check=readOne(p);
        readUidModes(p,check,requested.keySet());
        for(String k:requested.keySet()){
            if(!before.get(k).equals(check.get(k))||(!uidKey(k)&&!explicitBlock(check.parsed.get(k))))return result("changed",false);
        }
        if(db.contains(PREFIX+p))return result("conflict",false);
        String raw=write(p,id,requested,scoped);
        Sample after=requested.isEmpty()?check:readBack(p,requested);
        boolean ok=id.equals(identity(p,scoped));
        for(String k:requested.keySet())if(field(raw,k)==null||!"allow".equals(after.get(k)))ok=false;
        // Android may already have promoted the package while lifting RUN_ANY.
        if(ok&&restrictedBucket&&"45".equals(check.get(BUCKET))&&"45".equals(after.get(BUCKET))){
            Map<String,String> active=Collections.singletonMap(BUCKET,"10");
            String reply=write(p,id,active);
            after=readBack(p,active);
            ok=field(reply,BUCKET)!=null&&known(after.get(BUCKET))&&!"45".equals(after.get(BUCKET));
        }
        ok=ok&&id.equals(identity(p,scoped))&&!after.hasEvidence(scoped)&&(scoped||!"restricted_bucket".equals(after.level));
        if(restrictedBucket&&!known(after.get(BUCKET)))ok=false;
        AdbService.opDiag("policy reset pkg="+p+" scoped="+scoped+" ops="+requested.keySet()+
            " bucket="+before.get(BUCKET)+"->"+after.get(BUCKET)+" ok="+ok);
        return result(ok?"restored":"settings",ok).put("packageOnly",scoped).put("managed",false)
            .put("backgroundResidual",after.backgroundEvidence(scoped)).put("residual",after.hasEvidence(scoped)).put("actual",after.json());
    }
    // Each explicitly selected package is checked separately. No UID mode, whitelist or bucket writes.
    // Compare live peer readings, not a presumed "allow" baseline: a sibling may have
    // its own earlier restriction. Nothing in this method writes to the peer.
    private String peerState(String p)throws Exception{
        PackageManager pm=ctx.getPackageManager();
        int uid=pm.getPackageInfo(p,0).applicationInfo.uid;
        String[] names=peers(pm,uid,p,true);
        if(names==null||!Arrays.asList(names).contains(p))return null;
        java.util.TreeSet<String> peers=new java.util.TreeSet<>();
        for(String name:names)if(!p.equals(name)&&valid(name))peers.add(name);
        if(peers.isEmpty())return names.length==1?"single":null;
        String monitor=peers.contains("android")?"android":peers.first();
        StringBuilder cmd=new StringBuilder();
        for(int i=0;i<BACKGROUND.size();i++)append(cmd,"peer"+i,"cmd appops get --user 0 "+monitor+" "+OPS[i]);
        if(Build.VERSION.SDK_INT>=33){
            append(cmd,"peerLevel","am get-bg-restriction-level --user 0 "+monitor);
            if(peers.contains("com.android.settings")&&!"com.android.settings".equals(monitor))
                append(cmd,"settingsLevel","am get-bg-restriction-level --user 0 com.android.settings");
        }
        String raw=read(cmd);
        StringBuilder state=new StringBuilder(peers.toString());
        for(int i=0;i<BACKGROUND.size();i++){
            Reading r=parse(field(raw,"peer"+i),OPS[i]);
            if(!known(r.value())&&!known(r.uid))return null;
            state.append('/').append(r.uid).append(':').append(r.pkg).append(':').append(r.def);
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
    // Select the same safe transitions on first apply and repair. The latter may
    // only repeat keys actually changed by this installation, never expand scope.
    private static Map<String,String> plan(Sample t,boolean scoped,JSONObject prior){
        Map<String,String> values=new LinkedHashMap<>();
        if(!scoped){
            if("user".equals(t.get(WHITE)))values.put(WHITE,target(WHITE));
            if(Build.VERSION.SDK_INT>=31&&t.get(BUCKET).matches("10|20|30|40")&&"no".equals(t.get(WHITE)))
                values.put(BUCKET,target(BUCKET));
        }
        for(String op:BACKGROUND){
            if(!supported(op))continue;
            String k=prior!=null&&prior.has(UID+op)?UID+op:op;
            if(reversible(t.get(k))&&(prior==null||prior.optString(k).equals(t.get(k))))values.put(k,target(k));
        }
        if(prior!=null)values.keySet().retainAll(keys(prior));
        return values;
    }

    // The same peer check protects package-only writes and refresh repairs.
    // Only a fully rolled back first attempt can discard its new journal.
    private boolean scopeIntact(String p,String id,String peer,Map<String,String> changes,Sample before,Sample after,boolean first)throws Exception{
        String actual=null;
        try{actual=peerState(p);}catch(Exception ignored){}
        if(peer.equals(actual))return true;
        Map<String,String> revert=new LinkedHashMap<>();
        for(String k:changes.keySet())if("ignore".equals(after.get(k))&&reversible(before.get(k)))revert.put(k,before.get(k));
        write(p,id,revert,true);
        Sample restored=readBack(p,revert);
        for(String k:changes.keySet())if(!before.get(k).equals(restored.get(k)))return false;
        if(first&&id.equals(identity(p,true)))save(p,null);
        return false;
    }
    JSONObject manualPackage(String p){
        return changeInternal(p,false,false,true);
    }
    private static final class Target {
        final String id;
        final boolean scoped;
        Target(String id,boolean scoped){this.id=id;this.scoped=scoped;}
    }
    // Selection, recovery without a journal and first-scan discovery use the same scope.
    private Target targetFor(String p,boolean allowScoped)throws Exception{
        try{return new Target(identity(p),false);}
        catch(IdentityError e){
            if(!allowScoped||"identity".equals(e.reason))throw e;
            return new Target(identity(p,true),true);
        }
    }
    // Never infer success from a command receipt. Record only modes and return status.
    private static void trace(String p,Sample before,Sample after,Map<String,String> changes,String raw){
        StringBuilder b=new StringBuilder("ops pkg=").append(p);
        for(String k:changes.keySet()){
            b.append(' ').append(k).append('=').append(before.get(k)).append('>')
                .append(changes.get(k)).append('/').append(after.get(k)).append(':');
            int i=raw.indexOf("@MA:"+k+"\n"),e=i<0?-1:raw.indexOf("@RC:",i);
            if(field(raw,k)!=null)b.append("ok");
            else if(e<0)b.append("missing");
            else{
                String reason=raw.substring(i,e).toLowerCase(Locale.ROOT);
                b.append(reason.contains("permission")||reason.contains("securityexception")?"denied":
                    reason.contains("unknown")?"unsupported":"error");
            }
        }
        AdbService.opDiag(b.toString());
    }
    private static boolean needsUid(Sample t,String op){
        Reading r=t.parsed.get(op);
        return r!=null&&reversible(r.uid)&&!blocked(r.pkg);
    }
    private static String liveKey(Sample t,String op){
        return t.parsed.get(op).uid.isEmpty()?op:UID+op;
    }
    private JSONObject apply(String p,boolean undo,boolean resetAllowed,boolean manualPackage)throws Exception{
        return apply(p,undo,resetAllowed,manualPackage,null);
    }
    private JSONObject apply(String p,boolean undo,boolean resetAllowed,boolean manualPackage,String only)throws Exception{
        boolean one=only!=null;
        if(manualPackage&&!packageCandidate(p))return result("conflict",false).put("reason","identity");
        if(undo&&!one&&db.contains(INITIAL+p))db.edit().remove(INITIAL+p).apply();
        JSONObject j=entry(p);
        if(undo&&resetAllowed&&!j.has("before"))return resetBackground(p);
        boolean oldFg=j.optBoolean("foregroundOnly");
        boolean recorded=undo&&!resetAllowed&&(oldFg||j.optBoolean("packageOnly"));
        Target target=recorded?new Target(identity(p,true),true):targetFor(p,manualPackage);
        boolean scoped=target.scoped;
        String id=target.id;
        JSONObject original=j.optJSONObject("before");
        if(original!=null&&!id.equals(j.optString("id")))return result("conflict",false).put("reason","installChanged");
        if(undo&&original==null&&!one)return result("legacy",false);
        if(undo && resetAllowed)return result("conflict",false);
        if(!undo && original!=null&&!one)return result("pending",false);
        if(one&&original!=null&&(scoped!=j.optBoolean("packageOnly")||oldFg||j.optBoolean("stopRepair")))
            return result("conflict",false);
        boolean fresh=original==null;
        if(fresh)original=new JSONObject();
        String peers=null;
        if(scoped){
            if(!undo){
                if(!one&&(db.contains(PREFIX+p)||legacy().contains(p)))return result("conflict",false);
                peers=peerState(p);
                if(peers==null)return result("settings",false).put("reason","scopeUnavailable");
                j.put("packageOnly",true);
            }else{
                for(String op:keys(original))if(!BACKGROUND.contains(op)||
                        (oldFg&&!OPS[2].equals(op))||!reversible(original.optString(op)))return result("conflict",false);
            }
        }
        Sample t=readOne(p);
        if(!fresh&&!scoped)readUidModes(p,t,new HashSet<>(keys(original)));
        Map<String,String> changes=new LinkedHashMap<>();
        String singleKey=one?liveKey(t,only):"";
        if(one&&undo&&!original.has(singleKey)){
            Reading reading=t.parsed.get(only);
            if(!explicitBlock(reading)&&!(uidKey(singleKey)&&!scoped&&"ignore".equals(reading.uid)&&soleOwner(p,id)))
                return result("changed",false);
            if(!"ignore".equals(t.get(singleKey))&&!platformAllows(Collections.singleton(only)))return result("conflict",false);
            original.put(singleKey,"allow");
        }
        if(!undo){
            if(!one&&legacy().contains(p)&&t.hasEvidence(scoped))return result("legacy",false);
            changes=plan(t,scoped,null);
            if(one)changes.keySet().retainAll(Collections.singleton(only));
            if(manualPackage&&!scoped){
                for(String op:BACKGROUND)if((!one||only.equals(op))&&needsUid(t,op)&&soleOwner(p,id))
                    changes.put(UID+op,"ignore");
            }
            if(changes.isEmpty()){
                StringBuilder modes=new StringBuilder();
                for(String op:BACKGROUND)modes.append(' ').append(op).append('=').append(t.get(liveKey(t,op)));
                AdbService.opDiag("policy no transitions pkg="+p+" scoped="+scoped+modes);
                return result(t.hasEvidence(scoped)?"external":"unknown",false);
            }
            for(String k:changes.keySet())if(!original.has(k))original.put(k,t.get(k));
        }else{
            // Never undo a setting changed outside this operation.
            for(String k:keys(original)){
                if(one&&!singleKey.equals(k))continue;
                if(target(k).equals(t.get(k)))changes.put(k,original.getString(k));
            }
            if(one&&changes.isEmpty())return result("changed",false);
            // Android 14 may retain restricted_bucket if bucket is restored before RUN_ANY.
            if(changes.containsKey(BUCKET)){changes.remove(BUCKET);changes.put(BUCKET,original.getString(BUCKET));}
            if(changes.containsKey(WHITE)){changes.remove(WHITE);changes.put(WHITE,"user");}
        }
        if(fresh)j.put("id",id).put("snapshot",t.json()).put("before",original).put("created",System.currentTimeMillis())
            .put("level",t.level).put("primary",t.get(OPS[0]));
        if(scoped&&!undo||one&&undo){
            Sample recheck=readOne(p);
            for(String k:changes.keySet())if(!t.get(k).equals(recheck.get(k)))return result("changed",false);
        }
        if(undo&&!one)j.put("stopRepair",true);
        save(p,j.put("phase",undo?"undo":"apply"));
        String raw=write(p,id,changes,scoped);
        Sample after=readBack(p,changes);
        if(!identity(p,scoped).equals(id))return result("conflict",false);
        trace(p,t,after,changes,raw);
        // A successful package command can be a no-op on an OEM build. Escalate only
        // unchanged, readable modes, once, for a confirmed single-package app UID.
        if(manualPackage&&!undo&&!scoped){
            Map<String,String> fallback=new LinkedHashMap<>();
            for(String k:changes.keySet())if(BACKGROUND.contains(k)&&field(raw,k)!=null&&
                    reversible(t.get(k))&&t.get(k).equals(after.get(k))&&after.parsed.get(k).uid.isEmpty())
                fallback.put(UID+k,"ignore");
            if(!fallback.isEmpty()&&soleOwner(p,id)){
                readUidModes(p,after,fallback.keySet());
                for(String k:new ArrayList<>(fallback.keySet())){
                    if(!reversible(after.get(k)))fallback.remove(k);
                }
            }else fallback.clear();
            if(!fallback.isEmpty()){
                for(String k:fallback.keySet()){
                    String op=k.substring(UID.length());
                    changes.remove(op);original.remove(op);
                    original.put(k,after.get(k));changes.put(k,"ignore");
                    if(one)singleKey=k;
                }
                save(p,j);
                String retry=write(p,id,fallback,false);
                Sample reread=readBack(p,fallback);
                trace(p,after,reread,fallback,retry);
                if(!id.equals(identity(p)))return result("conflict",false);
                after=reread;raw+=retry;
            }
        }
        if(scoped&&!undo&&!scopeIntact(p,id,peers,changes,t,after,fresh))
            return result("conflict",false).put("reason","scopeUnavailable").put("managed",db.contains(PREFIX+p));
        if(one){
            String finalMode=after.get(singleKey);
            boolean ok=changes.get(singleKey).equals(finalMode);
            if(undo&&ok){
                original.remove(singleKey);
                forgetInitialOp(p,only);
            }else if(!undo&&finalMode.equals(t.get(singleKey)))original.remove(singleKey);
            save(p,original.length()==0?null:j.put("phase",ok?"verified":"pending").put("partial",true));
            return result(ok?"verified":"pending",ok).put("packageOnly",scoped).put("mode",finalMode)
                .put("actual",snapshot(p,after,status(after,scoped)));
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
                hits++;
                if(!rc)uncertain=true;
            }else if(v.equals(orig)){
                original.remove(k);uncertain=true;
            }else conflict=true;
        }
        String state;
        boolean ok;
        if(undo){
            boolean primary="allow".equals(j.optString("primary"));
            boolean leftover=!scoped&&after.systemBlocked()&&!"background_restricted".equals(j.optString("level"))
                     &&!"hibernation".equals(j.optString("level"));
            if(!scoped&&primary&&blocked(after.get(OPS[0])))uncertain=true;
            if(!scoped&&"adaptive_bucket".equals(j.optString("level"))&&"restricted_bucket".equals(after.level))uncertain=true;
            if(!scoped&&!UNKNOWN.equals(j.optString("level")) && UNKNOWN.equals(after.level))uncertain=true;
            ok=original.length()==0&&!uncertain&&!conflict&&!leftover;
            state=ok?"restored":conflict?"conflict":"pending";
            save(p,ok?null:j.put("phase",state));
            // Original values may themselves be restricted. Do not claim a full release.
            if(ok&&after.hasEvidence(scoped)){ok=false;state="residual";}
        }else{
            boolean full=hits>0&&!uncertain&&!conflict&&after.imposed(scoped)
                    &&(!known(after.level)||after.systemBlocked()||"restricted_bucket".equals(after.level));
            for(String k:BACKGROUND)if(supported(k)&&!blocked(after.get(k)))full=false;
            // A never-used app can remain in bucket 50. Only verify a bucket we actually set.
            if(changes.containsKey(BUCKET)&&!"45".equals(after.get(BUCKET)))full=false;
            // Each transition counts independently. A failed sibling operation
            // must not hide a change already confirmed on this package.
            ok=hits>0;
            state=full?"limited":ok?"partial":conflict?"conflict":uncertain?"pending":"unknown";
            AdbService.opDiag("policy pkg="+p+" hits="+hits+" conflict="+conflict+" uncertain="+uncertain+
                    " scope="+(scoped?"package":"regular")+" finalWhite="+after.get(WHITE)+" bucket="+after.get(BUCKET));
            save(p,original.length()==0?null:j.put("phase",conflict||uncertain?state:"verified").put("partial",!full));
        }
        return result(state,ok).put("packageOnly",scoped).put("managed",db.contains(PREFIX+p))
            .put("backgroundResidual",after.backgroundEvidence(scoped)).put("residual",after.hasEvidence(scoped)||
                (!undo&&ok&&whiteRemoved(j,after.get(WHITE)))).put("actual",after.json());
    }
    private void forgetInitialOp(String p,String op){
        String key=INITIAL+p;
        if(!db.contains(key))return;
        String text=db.getString(key,"");
        int sep=text.indexOf('|');
        if(sep<1)return;
        try{
            int bits=Integer.parseInt(text.substring(0,sep))&~(1<<BACKGROUND.indexOf(op));
            SharedPreferences.Editor e=db.edit();
            if(bits==0)e.remove(key);else e.putString(key,bits+text.substring(sep));
            e.apply();
        }catch(NumberFormatException ignored){}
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
            if(res.optBoolean("ok")&&packageCandidate(p)&&res.optBoolean("packageOnly")){
                // Ask Android to persist pending AppOps once. This never sets another package's mode.
                try{
                    String out=svc.shWrite("cmd appops write-settings",5000);
                    AdbService.opDiag("policy persist="+(out!=null&&out.contains("Current settings written")?"confirmed":"unconfirmed"));
                }catch(Exception unavailable){AdbService.opDiag("policy persist=unconfirmed");}
            }
            AdbService.opDiag("policy undo="+undo+" pkg="+p+" result="+res.optString("state")+" ms="+(SystemClock.elapsedRealtime()-start)
                    +(res.has("reason")?" reason="+res.optString("reason"):""));
            return res;
        }
    }
    // Individual privacy controls are independent of background limits and repair.
    // Only a sole owner may change a UID-scoped permission. Never grant permissions.
    static final String SENSOR="SENSOR_ACCESS";
    static final List<String> PRIVATE_OPS=Collections.unmodifiableList(Arrays.asList(
            "COARSE_LOCATION","FINE_LOCATION","READ_CLIPBOARD","CAMERA","RECORD_AUDIO","SYSTEM_ALERT_WINDOW",SENSOR));

    static String runtimePermission(String op){
        if("COARSE_LOCATION".equals(op)||"FINE_LOCATION".equals(op))return "android.permission.ACCESS_"+op;
        if("CAMERA".equals(op)||"RECORD_AUDIO".equals(op))return "android.permission."+op;
        return null;
    }
    private String privateId(String p)throws Exception{
        String id=identity(p);
        if(!packageCandidate(p)||ctx.getPackageManager().getPackageInfo(p,0).sharedUserId!=null)
            throw new IdentityError("sharedUid");
        return id;
    }
    private String sensorKey(){
        int boot=android.provider.Settings.Global.getInt(ctx.getContentResolver(),"boot_count",-1);
        return boot<0?"":"boot"+boot;
    }
    private String privacyRead(String p,List<String> ops)throws Exception{
        StringBuilder s=new StringBuilder();
        for(String op:ops){
            // SensorService returns the output byte count as the shell exit status.
            append(s,op,SENSOR.equals(op)?"(cmd sensorservice get-uid-state "+p+" --user 0; :)":
                "cmd appops get --user 0 "+p+" "+op);
        }
        return read(s);
    }
    private static String privateKey(String p,String op){return "privacy."+op+"."+p;}
    private static class Access {
        String mode=UNKNOWN,prior="";
        boolean uid,editable,tri,canAllow;
    }
    private Access access(String p,String id,String op,String raw){
        Access a=new Access();
        String text=field(raw,op);
        if(text==null)return a;
        String saved=db.getString(privateKey(p,op),"");
        if(SENSOR.equals(op)){
            if(!"idle".equals(text)&&!"active".equals(text))return a;
            String boot=sensorKey();
            if(boot.isEmpty())return a;
            // Natural idle is not an override. Only attribute it to a verified command this boot.
            a.mode="idle".equals(text)&&saved.equals(id+"|"+boot)?"ignore":"default";
            a.editable=true;
            a.prior=boot;
            return a;
        }
        Reading r=parse(text,op);
        a.uid=!r.uid.isEmpty();
        a.mode=a.uid?r.uid:r.value();
        if(!known(a.mode)||a.uid&&(!r.pkg.isEmpty()&&blocked(r.pkg)||Build.VERSION.SDK_INT<29))return a;
        String prefix=id+"|"+(a.uid?"u":"p")+"|";
        if(blocked(a.mode)&&(!"ignore".equals(a.mode)||!saved.startsWith(prefix)))return a;
        a.prior=saved.startsWith(prefix)?saved.substring(prefix.length()):a.mode;
        boolean overlay="SYSTEM_ALERT_WINDOW".equals(op);
        String perm=runtimePermission(op);
        if(perm!=null&&ctx.getPackageManager().checkPermission(perm,p)!=PackageManager.PERMISSION_GRANTED)return a;
        a.editable=a.prior.matches("allow|foreground|default");
        a.tri=a.editable&&!overlay&&Build.VERSION.SDK_INT>=29;
        // A foreground-only runtime grant must never be broadened by a restore.
        a.canAllow=!"foreground".equals(a.prior)&&(!op.endsWith("_LOCATION")||
            Build.VERSION.SDK_INT<29||ctx.getPackageManager().checkPermission("android.permission.ACCESS_BACKGROUND_LOCATION",p)==PackageManager.PERMISSION_GRANTED);
        return a;
    }
    JSONObject privacy(String p){
        JSONObject out=new JSONObject();
        synchronized(WRITER){
            try{
                String id=privateId(p);
                String raw=privacyRead(p,PRIVATE_OPS);
                for(String op:PRIVATE_OPS){
                    Access a=access(p,id,op,raw);
                    if(known(a.mode))out.put(op,new JSONObject().put("mode",a.mode).put("toggle",a.editable)
                        .put("tri",a.tri).put("canAllow",a.canAllow));
                }
            }catch(Exception e){AdbService.opDiag("privacy read "+e.getClass().getSimpleName());}
        }
        return out;
    }
    private JSONObject setPrivate(String p,String op,String choice)throws Exception{
        String id=privateId(p),key=privateKey(p,op);
        List<String> one=Collections.singletonList(op);
        Access a=access(p,id,op,privacyRead(p,one));
        boolean sensor=SENSOR.equals(op);
        boolean allow="1".equals(choice),fg="2".equals(choice);
        if(!a.editable||fg&&!a.tri||allow&&a.tri&&!a.canAllow)return result("changed",false);
        String wanted=allow?a.prior:fg?"foreground":"ignore";
        boolean restoring=allow||wanted.equals(a.prior);
        String prior=id+"|"+(sensor?"":a.uid?"u|":"p|")+a.prior;
        if(!id.equals(privateId(p)))return result("conflict",false);
        if(!restoring&&!db.edit().putString(key,prior).commit())return result("pending",false);
        String command=sensor?"cmd sensorservice "+(allow?"reset-uid-state "+p:"set-uid-state "+p+" idle")+" --user 0":
            "cmd appops set --user 0 "+(a.uid?"--uid ":"")+p+" "+op+" "+wanted;
        StringBuilder s=new StringBuilder();
        append(s,op,command);
        String reply=svc.shWrite(s.append("echo @END").toString(),8000);
        boolean receipt=reply!=null&&field(reply.replace("\r","")+"\n",op)!=null;
        String raw=privacyRead(p,one);
        Access after=access(p,id,op,raw);
        boolean ok=receipt&&id.equals(privateId(p))&&(sensor?
            (allow?known(after.mode):"idle".equals(field(raw,op))):
            a.uid==after.uid&&wanted.equals(after.mode));
        if(ok&&restoring||!ok&&!restoring&&(after.mode.equals(a.prior)||sensor&&!receipt))db.edit().remove(key).apply();
        AdbService.opDiag("privacy pkg="+p+" op="+op+" mode="+wanted+" verified="+ok);
        return result(ok?"verified":"pending",ok).put("mode",sensor&&allow&&ok?"default":after.mode);
    }
    JSONObject individual(String p,String op,String choice)throws Exception{
        if(!"0".equals(choice)&&!"1".equals(choice)&&!"2".equals(choice))return result("unknown",false);
        synchronized(WRITER){
            if(PRIVATE_OPS.contains(op))return setPrivate(p,op,choice);
            return "2".equals(choice)?result("unknown",false):single(p,op,"1".equals(choice));
        }
    }
    // Exact alarms are a separate special access. Do not infer them from a bulk
    // restriction or from MODE_DEFAULT alone. Only a declared schedule op is editable.
    private JSONObject alarmControl(String p,Sample t)throws Exception{
        if(Build.VERSION.SDK_INT<31)return null;
        PackageManager pm=ctx.getPackageManager();
        PackageInfo info;
        try{info=pm.getPackageInfo(p,PackageManager.GET_PERMISSIONS);}catch(Exception unavailable){return null;}
        if(info.applicationInfo==null||info.requestedPermissions==null||info.applicationInfo.targetSdkVersion<31)return null;
        List<String> declared=Arrays.asList(info.requestedPermissions);
        String use="android.permission.USE_EXACT_ALARM";
        boolean fixed=Build.VERSION.SDK_INT>=33&&declared.contains(use)&&pm.checkPermission(use,p)==PackageManager.PERMISSION_GRANTED;
        if(!fixed&&!declared.contains("android.permission.SCHEDULE_EXACT_ALARM"))return null;
        String path=info.applicationInfo.sourceDir;
        fixed|="user".equals(t.get(WHITE))||"system".equals(t.get(WHITE))||
            pm.checkSignatures(p,"android")==PackageManager.SIGNATURE_MATCH||path!=null&&path.contains("/priv-app/");
        String mode=t.get(ALARM);
        boolean def="default".equals(mode);
        boolean on=fixed||"allow".equals(mode)||(def&&(Build.VERSION.SDK_INT<34||info.applicationInfo.targetSdkVersion<33));
        return new JSONObject().put("mode",fixed?"allow":mode).put("checked",on)
            .put("toggle",!fixed&&(def||"allow".equals(mode)||"ignore".equals(mode)||"deny".equals(mode)||"errored".equals(mode)));
    }
    private JSONObject setAlarm(String p,boolean allow)throws Exception{
        Target who=targetFor(p,true);
        Sample before=readOne(p);
        JSONObject control=alarmControl(p,before);
        if(control==null||!control.optBoolean("toggle"))return result("unavailable",false);
        String dbKey=privateKey(p,ALARM);
        String key=who.id+"|";
        String saved=db.getString(dbKey,"");
        String old=before.get(ALARM),wanted=allow?"allow":"ignore";
        if(allow==control.optBoolean("checked")&&!"default".equals(old))
            return result("verified",true).put("mode",old).put("checked",allow);
        // Preserve the actual default when undoing a verified change.
        boolean restore=saved.equals(key+old+"|default");
        if(restore)wanted="default";
        if("default".equals(old)&&!db.edit().putString(dbKey,key+wanted+"|default").commit())return result("pending",false);
        Map<String,String> change=Collections.singletonMap(ALARM,wanted);
        String raw=write(p,who.id,change,who.scoped);
        Sample after=readBack(p,change);
        trace(p,before,after,change,raw);
        JSONObject view=alarmControl(p,after);
        boolean ok=view!=null&&view.optBoolean("toggle")&&who.id.equals(identity(p,who.scoped))&&
                wanted.equals(after.get(ALARM))&&view.optBoolean("checked")==allow;
        if(restore&&ok||"default".equals(after.get(ALARM)))db.edit().remove(dbKey).apply();
        return result(ok?"verified":"pending",ok).put("mode",after.get(ALARM)).put("checked",view!=null&&view.optBoolean("checked"))
            .put("actual",snapshot(p,after,status(after,who.scoped)));
    }
    JSONObject single(String p,String op,boolean allow)throws Exception{
        synchronized(WRITER){
            if(!packageCandidate(p))return result("conflict",false);
            try{
                if(ALARM.equals(op))return setAlarm(p,allow);
                if(!BACKGROUND.contains(op)||!supported(op))return result("unknown",false);
                JSONObject answer=apply(p,allow,false,true,op);
                if(answer.optBoolean("ok"))answer.put("checked",allow);
                return answer;
            }catch(IdentityError e){return result("conflict",false).put("reason",e.reason);}
        }
    }

    // Only a verified, private per-install journal can authorize repair. External
    // blocks are visible and reversible by the user, never automatic targets.
    private static boolean wants(JSONObject j){
        String phase=j.optString("phase");
        return !j.optBoolean("stopRepair")&&("verified".equals(phase)||"partial".equals(phase));
    }
    // The initial mask says which effects to maintain, not what the old values were.
    // It never authorizes a whitelist change or creates a pretend undo journal.
    void captureInitial(Index x,Set<String> installed,int archived){
        synchronized(WRITER){
            if(!db.getBoolean("initialScan450",false)||!x.complete||!x.snapshotReady)return;
            SharedPreferences.Editor edit=db.edit();
            int count=0;
            for(Map.Entry<String,Integer> pair:x.mask.entrySet()){
                String p=pair.getKey();
                if(!installed.contains(p)||!packageCandidate(p)||db.contains(PREFIX+p))continue;
                try{
                    Target target=targetFor(p,true);
                    int bits=pair.getValue()&(target.scoped?15:31);
                    if(bits==0)continue;
                    edit.putString(INITIAL+p,bits+"|"+(target.scoped?"p":"a")+"|"+target.id);
                    count++;
                }catch(Exception unavailable){AdbService.opDiag("baseline restriction unverified pkg="+p);}
            }
            edit.putBoolean("initialScan450",false);
            if(edit.commit())AdbService.opDiag("baseline archive="+archived+" restrict="+count);
        }
    }
    boolean repair(String p)throws Exception{
        synchronized(WRITER){
            if(!packageCandidate(p))return false;
            JSONObject j=entry(p);
            boolean scoped;
            String id;
            JSONObject prior=null;
            int observed=0;
            if(db.contains(PREFIX+p)){
                if(!wants(j))return false;
                scoped=j.optBoolean("packageOnly")||j.optBoolean("foregroundOnly");
                id=j.optString("id");
                prior=j.getJSONObject("before");
            }else{
                String[] data=db.getString(INITIAL+p,"").split("\\|",3);
                if(data.length!=3)return false;
                scoped="p".equals(data[1]);id=data[2];
                observed=Integer.parseInt(data[0]);
            }
            if(!id.equals(identity(p,scoped)))return false;
            Sample before=readOne(p);
            if(prior!=null)readUidModes(p,before,new HashSet<>(keys(prior)));
            Map<String,String> needed=plan(before,scoped,prior);
            if(prior==null){
                needed.remove(WHITE);
                for(int i=0;i<BACKGROUND.size();i++)if((observed&(1<<i))==0)needed.remove(OPS[i]);
                if((observed&16)==0)needed.remove(BUCKET);
            }
            if(needed.isEmpty())return false;
            String peer=scoped?peerState(p):"";
            if(peer==null)return false;
            String raw=write(p,id,needed,scoped);
            Sample after=readBack(p,needed);
            if(scoped&&!scopeIntact(p,id,peer,needed,before,after,false)){
                AdbService.opDiag("repair restriction pkg="+p+" peer conflict");
                return true;
            }
            boolean ok=true;
            for(String k:needed.keySet())if(field(raw,k)==null||!target(k).equals(after.get(k)))ok=false;
            AdbService.opDiag("repair restriction pkg="+p+" fields="+needed.keySet()+" verified="+ok);
            return true;
        }
    }
    static final class Index {
        final Set<String> repair=new HashSet<>();
        final Set<String> found=new HashSet<>(), managed=new HashSet<>(), old=new HashSet<>(), primary=new HashSet<>();
        final Map<String,String> tags=new HashMap<>();
        final Map<String,Integer> mask=new HashMap<>();
        boolean complete=true,snapshotReady=true;
    }
    Index index(){return index(false);}
    Index index(boolean checkLoss) {
        Index x=new Index();
        Map<String,Integer> mask=x.mask;
        Map<String,?> records=db.getAll();
        Set<String> fgBlocks=new HashSet<>();
        x.old.addAll(legacy());
        boolean whiteCheck=false;
        for(Map.Entry<String,?> item:records.entrySet())if(item.getKey().startsWith(PREFIX)){
            x.managed.add(item.getKey().substring(PREFIX.length()));
            if(String.valueOf(item.getValue()).contains("\"white\":\"user\""))whiteCheck=true;
        }
        StringBuilder s=new StringBuilder();
        for(int i=0;i<BACKGROUND.size();i++)for(String m:new String[]{"ignore","deny"})
            append(s,i+m,"cmd appops query-op --user 0 "+OPS[i]+" "+m);
        if(Build.VERSION.SDK_INT>=31)
            append(s,"standby","am get-standby-bucket --user 0");
        if(whiteCheck)append(s,"idle","cmd deviceidle whitelist");
        // Supplement query-op using the same dump. Only explicit modes, never
        // access/reject times. Keep package rows distinct from UID overrides.
        if(Build.VERSION.SDK_INT>=29)append(s,"uids","dumpsys appops | awk '/^  Uid /{u=$2;p=\"\";next} /^    Package /{p=$2;next} "+
            "u~/^u0[as][0-9]+:$/ && $1~/^(RUN_ANY_IN_BACKGROUND|RUN_IN_BACKGROUND|START_FOREGROUND|WAKE_LOCK):?$/ {"+
            "op=$1;sub(/:$/,\"\",op);if(p==\"\" && $2~/^mode=(ignore|deny|errored)$/)print u,op \":\";"+
            "else if(p!=\"\" && $2~/^(\\((ignore|deny|errored)\\):|mode=(ignore|deny|errored))$/)print \"pkg/\" p,op \":\"}'");
        String raw="";
        try{raw=read(s);}catch(Exception ignored){}
        for(int i=0;i<BACKGROUND.size();i++)for(String m:new String[]{"ignore","deny"}){
            String v=field(raw,i+m);
            if(v==null){if(supported(OPS[i]))x.snapshotReady=false;if(i<2&&supported(OPS[i]))x.complete=false;continue;}
            for(String line:v.split("\n")){
                String p=line.trim();
                if("No operations.".equals(p))continue;
                if(valid(p)){
                    if(checkLoss)mask.put(p,(mask.containsKey(p)?mask.get(p):0)|(1<<i));
                    if(i==2&&"ignore".equals(m))fgBlocks.add(p);
                    if(i==0)x.primary.add(p);
                    x.found.add(p);
                }else if(!p.isEmpty()){x.snapshotReady=false;if(i<2)x.complete=false;}
            }
        }
        String overrides=field(raw,"uids");
        if(overrides!=null&&!overrides.isEmpty())for(String line:overrides.split("\n")){
            String[] v=line.split(": ");
            if(v.length!=2||!v[1].endsWith(":"))continue;
            int i=BACKGROUND.indexOf(v[1].substring(0,v[1].length()-1));
            if(i<0)continue;
            if(v[0].startsWith("pkg/")){
                String p=v[0].substring(4);
                if(!valid(p))continue;
                x.found.add(p);
                if(i==0)x.primary.add(p);
                if(checkLoss)mask.put(p,(mask.containsKey(p)?mask.get(p):0)|(1<<i));
                continue;
            }
            if(!v[0].matches("u0a[0-9]{1,4}"))continue;
            int uid=10000+Integer.parseInt(v[0].substring(3));
            try{
                PackageManager pm=ctx.getPackageManager();
                String[] names=pm.getPackagesForUid(uid);
                if(names==null||names.length!=1||!packageCandidate(names[0]))continue;
                String p=names[0];
                PackageInfo pi=pm.getPackageInfo(p,0);
                if(pi.applicationInfo==null||pi.applicationInfo.uid!=uid||pi.sharedUserId!=null)continue;
                x.found.add(p);
                if(i==0)x.primary.add(p);
                if(checkLoss)mask.put(p,(mask.containsKey(p)?mask.get(p):0)|(1<<i));
            }catch(Exception unavailable){/* No inferred target without package ownership. */}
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
        if(Build.VERSION.SDK_INT>=31&&standby==null)x.snapshotReady=false;
        if(standby!=null)for(String line:standby.split("\n")){
            int colon=line.indexOf(':');
            if(colon<1)continue;
            String p=line.substring(0,colon).trim();
            if(packageCandidate(p)&&"45".equals(bucket(line.substring(colon+1)))){
                x.found.add(p);
                if(checkLoss)mask.put(p,(mask.containsKey(p)?mask.get(p):0)|16);
            }
        }
        String idle=whiteCheck?field(raw,"idle"):null;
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
                if(!"conflict".equals(tag)&&j.has("before")&&j.getJSONObject("before").has(WHITE)&&whiteRemoved(j,whiteMode(idle,p))){
                    x.found.add(p);
                    if(!x.primary.contains(p))tag="partial";
                }
                if(checkLoss&&x.complete&&!"conflict".equals(tag)&&wants(j)){
                    int bits=mask.containsKey(p)?mask.get(p):0;
                    JSONObject before=j.getJSONObject("before");
                    for(int i=0;i<BACKGROUND.size();i++)if((before.has(OPS[i])||before.has(UID+OPS[i]))&&(bits&(1<<i))==0)x.repair.add(p);
                    if(before.has(BUCKET)&&standby!=null&&(bits&16)==0)x.repair.add(p);
                    if(before.has(WHITE)&&idle!=null&&("\n"+idle).contains("\nuser,"+p+","))x.repair.add(p);
                }
            }catch(Exception ignored){}
            x.tags.put(p,tag);
        }
        if(checkLoss&&x.complete&&x.snapshotReady)for(String k:records.keySet()){
            if(!k.startsWith(INITIAL))continue;
            String p=k.substring(INITIAL.length());
            if(x.managed.contains(p)||!packageCandidate(p))continue;
            try{
                String saved=String.valueOf(records.get(k));
                int wanted=Integer.parseInt(saved.substring(0,saved.indexOf('|')));
                int live=mask.containsKey(p)?mask.get(p):0;
                if((wanted&live)!=wanted)x.repair.add(p);
            }catch(RuntimeException malformed){AdbService.opDiag("invalid baseline pkg="+p);}
        }
        // Keep restore authority separate from current evidence used by counts and grouping.
        return x;
    }
}
