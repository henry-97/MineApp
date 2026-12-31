package com.henry.appmanager;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Collections;

/** Local, exact package IDs only. A generic "manageable" label never creates an action. */
final class OptimizationRules {
    static final int VERSION=9;
    static final class Rule {
        final String group,action;
        Rule(String g,String a){group=g;action=a;}
    }
    static final Map<String,Rule> RULES;
    static {
        Map<String,Rule> m=new LinkedHashMap<>();
        // Only explicitly selected candidates can pass the separate risk gate.
        add(m,"promo","archive","com.ironsource.appcloud.oobe","com.ironsource.appcloud.oobe.huawei",
            "com.ironsource.appcloud.oobe.hutchison","com.facebook.system");
        add(m,"optional","archive","com.android.providers.partnerbookmarks",
            "com.google.android.apps.retaildemo.preload","com.samsung.android.app.tips");
        add(m,"ads","archive","com.miui.msa.global","com.miui.systemAdSolution");
        add(m,"stats","archive","com.miui.analytics","com.vivo.nps","com.xiaomi.security.onetrack");
        add(m,"collection","restrict","com.mobiletools.systemhelper");
        add(m,"stats","restrict","com.bbk.iqoo.logsystem","com.vivo.networkimprove");
        add(m,"content","restrict","com.vivo.magazine","com.glance.internet","com.hihonor.magazine","com.huawei.magazine");
        // Persistent QCC stayed running and the framework retained a restriction across reboot.
        add(m,"qcc","","com.qti.qcc");
        // Public dictionary 2026-12-14. Reviewed exact IDs only. Empty action = detection only.
        add(m,"promo","archive",
            "com.aura.jet.att","com.aura.oobe.att","com.aura.oobe.kddi",
            "com.aura.oobe.lenovo","com.aura.oobe.ml","com.aura.oobe.motorola",
            "com.aura.oobe.ntt","com.aura.oobe.rakuten","com.aura.oobe.samsung",
            "com.aura.oobe.samsung.gl","com.aura.oobe.softbank","com.aura.oobe.solutions",
            "com.aura.oobe.vodafone","com.dti.blu","com.dti.samsung",
            "com.dti.tracfone","com.inmobi.installer","com.blackview.app.cloudfolder",
            "com.tct.tctsmartapprecommend","com.samsung.preloadapp","com.samsung.android.mapsagent",
            "com.telus.featuredapps","com.sony.dtv.promos");
        add(m,"ads","archive",
            "com.opos.ads","com.amazon.aa.attribution","com.digitalturbine.android.apps.news.att",
            "com.digitalturbine.toolbar");
        add(m,"stats","archive",
            "com.oplus.statistics.rom","com.oplus.metis","com.huawei.bd",
            "com.sonyericsson.idd.agent","com.sonymobile.anondata","com.miui.tv.analytics",
            "com.transsion.stasticalsales","com.transsion.trancare","com.motorola.wifi.motowifimetrics",
            "com.qualcomm.qti.qccnetstat");
        add(m,"mixed","restrict",
            "com.nearme.statistics.rom","com.android.bbklog","com.oplus.onetrace",
            "com.motorola.iqimotmetrics","com.att.iqi","com.google.android.apps.carrier.log",
            "com.samsung.carrier.logcollector","com.tmobile.echolocate","com.transsion.hamal",
            "com.meizu.dataservice","com.samsung.android.rubin.app");
        add(m,"content","restrict",
            "com.transsion.magazineservice.hios","com.transsion.magazineservice.xos","com.discoveryscreen",
            "com.orange.aura.oobe");
        add(m,"chip","",
            "com.qualcomm.qti.qccauthmgr","com.qualcomm.qti.qdma","com.qualcomm.qti.smq",
            "com.qti.diagservices","com.qualcomm.qti.autoregistration","com.qualcomm.qti.qms.service.connectionsecurity");
        add(m,"diagnostic","",
            "com.miui.daemon","com.sec.android.diagmonagent","com.samsung.android.knox.analytics.uploader",
            "com.samsung.android.networkdiagnostic","com.samsung.android.wifinetworkdiagnostics","com.samsung.android.svcagent",
            "com.lge.mlt","com.oneplus.collectiondata","com.oneplus.opbugreportlite",
            "com.android.devicediagnostics","com.evenwell.AprUploadService","com.evenwell.UsageStatsLogReceiver",
            "com.huawei.betaclub");
        add(m,"feedback","",
            "com.google.android.feedback","com.vivo.feedback","com.coloros.feedback",
            "com.asus.userfeedback","com.blackview.userfeedback");
        add(m,"platform","",
            "com.android.adservices.api","com.android.ext.adservices.api","com.google.android.adservices.api",
            "com.google.mainline.adservices","com.android.ondevicepersonalization.services","com.google.android.ondevicepersonalization.services");
        add(m,"carrier","",
            "com.android.omadm.service","com.google.omadm.trigger","com.mediatek.carrierexpress",
            "com.motorola.omadm.service","com.motorola.omadm.sprint","com.motorola.omadm.usc",
            "com.motorola.omadm.vzw","com.google.android.carriersetup","com.qualcomm.qti.loadcarrier",
            "com.sec.android.UsimRegistrationKOR","com.motorola.android.provisioning","com.samsung.android.app.omcagent",
            "com.sonyericsson.android.omacp","com.sonymobile.apnupdater");
        add(m,"telephony","",
            "com.android.carrierconfig","com.android.carrierdefaultapp","com.google.android.carrierconfig",
            "com.google.android.carrier","com.google.android.ims","com.google.android.wfcactivation",
            "com.motorola.carrierconfig","com.motorola.carriersettingsext","com.motorola.service.vzw.entitlement",
            "com.motorola.telprov","com.qualcomm.qti.lpa","com.qualcomm.qti.carrierconfigure",
            "com.xiaomi.simactivate.service","com.hihonor.ddmp","com.huawei.hwddmp");
        // Presence alone cannot establish unwanted activity. Never alter these groups.
        add(m,"carrier","","com.motorola.regservice","cn.richinfo.dm",
            "com.xiaomi.registration","com.miui.dmregservice","com.oppo.ctautoregist","com.coloros.regservice",
            "com.vivo.devicereg","com.huawei.android.UEInfoCheck","com.huawei.android.AutoRegSms",
            "com.huawei.regservice","com.hihonor.android.UEInfoCheck","com.hihonor.android.AutoRegSms",
            "com.hihonor.regservice","com.meizu.regservice","cn.nubia.register");
        add(m,"core","","com.vivo.aiengine","com.vivo.abe","com.vivo.vms",
            "com.qualcomm.qti.qms.service.telemetry");
        add(m,"misight","","com.miui.misightservice");
        add(m,"reporter","","com.miui.uireporter");
        add(m,"feedback","","com.miui.bugreport");
        add(m,"diagnostic","","com.qualcomm.qti.devicestatisticsservice","com.oplus.olc","com.vivo.epm");
        RULES=Collections.unmodifiableMap(m);
    }
    private static void add(Map<String,Rule> m,String group,String action,String... pkgs){
        for(String p:pkgs)if(m.put(p,new Rule(group,action))!=null)throw new IllegalStateException(p);
    }
    // The execution channel targets user 0. A reserved appId is not proof of a boot dependency.
    static boolean ownerUid(int uid){return uid>=0&&uid<100000;}
    static boolean ordinaryUid(int uid){return ownerUid(uid)&&uid>=10000;}
    static boolean manager(String pkg){
        return "com.henry.appmanager".equals(pkg)||"com.henry.appmanager.multi".equals(pkg);
    }
    // Risk controls consent for a manual selection; unattended callers never inherit it.
    static boolean archiveNeedsConsent(String pkg,String grade,int uid,boolean persistent,boolean system){
        if(!ownerUid(uid)||manager(pkg)||"android".equals(pkg)||"u".equals(grade)||"e".equals(grade))return true;
        // The list presents unlisted system packages as Caution even without a dictionary.
        return !archiveLevel(grade)&&(system||persistent||!ordinaryUid(uid));
    }
    static boolean archiveLevel(String level){
        return "r".equals(level)||"a".equals(level);
    }
    static String strictest(String local,String dictionary,String cached){
        String result="";
        for(String s:new String[]{local,dictionary,cached}){
            if(s==null||s.isEmpty())continue;
            if(s.length()!=1||"raeu".indexOf(s)<0)return "";
            if(result.isEmpty()||"raeu".indexOf(s)>"raeu".indexOf(result))result=s;
        }
        return result;
    }
    static String actionFor(Rule rule,String level,boolean weekly){
        if(rule==null||rule.action.isEmpty())return "";
        if(archiveLevel(level))return rule.action;
        if("e".equals(level)||"u".equals(level))return weekly?"":"restrict";
        return "";
    }
    static String identityGuard(int uid,boolean shared,boolean persistent){
        if(uid==1000)return "systemUid";
        if(uid==1001)return "phoneUid";
        if(!ordinaryUid(uid))return "systemScope";
        if(shared)return "sharedUid";
        if(persistent)return "persistent";
        return "";
    }
    // Idle exemptions express power policy, not whether a component is essential.
    static String powerGuard(Rule rule,String bucket,boolean buckets){
        if("collection".equals(rule.group)&&(!buckets||!bucket.matches("30|40|50")))return "protected";
        if(buckets){
            if(!bucket.matches("5|10|20|30|40|45|50"))return "unknown";
            if(bucket.matches("10|20"))return "common";
        }
        return "";
    }
    static boolean current(long now,long at,long maxAge){return at>0 && now>=at && now-at<maxAge;}
    private OptimizationRules(){}
}
