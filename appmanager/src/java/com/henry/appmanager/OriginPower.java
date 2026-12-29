package com.henry.appmanager;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.provider.Settings;
import org.json.JSONObject;

/** Native entry and passive readings. Do not create undocumented settings. */
final class OriginPower {
    static final String APP="com.iqoo.powersaving";
    static final String KEY="power_save_type";
    static final String ACT=APP+".fuelgauge.PowerUsageSummaryActivity";
    static boolean known(Context c){
        try {
            if(c==null||!("originos".equals(PkgSafety.detectRom())||SystemOptimizer.inAndVm()))return false;
            ApplicationInfo a=c.getPackageManager().getApplicationInfo(APP,0);
            return a.enabled&&(a.flags&ApplicationInfo.FLAG_SYSTEM)!=0;
        }catch(PackageManager.NameNotFoundException|RuntimeException ignored){return false;}
    }
    static int value(Context c,boolean secure){
        try{
            int n=secure?Settings.Secure.getInt(c.getContentResolver(),KEY,-1):
                         Settings.System.getInt(c.getContentResolver(),KEY,-1);
            return n>=0&&n<100?n:-1;
        }catch(RuntimeException e){return -1;}
    }
    static void snapshot(Context c,JSONObject o)throws org.json.JSONException{
        if(!known(c))return;
        int a=value(c,true),b=value(c,false);
        o.put("modeRom","originos").put("vivoSecure",a).put("vivoSystem",b);
    }
    static String display(Context c,boolean zh){
        int a=value(c,true),b=value(c,false);
        if(a<0||b<0)return zh?"部分模式读数不可用，请以系统电池页为准":"Incomplete readings. Check system battery settings.";
        if(a!=b)return zh?"两项模式读数不一致，请检查系统电池页":"Mode readings differ. Check system battery settings.";
        return (zh?"系统模式读数  ":"System mode value  ")+a;
    }
    static boolean open(Context c){
        if(known(c)){
            try{
                Intent it=new Intent().setClassName(APP,ACT);
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_NO_ANIMATION);
                c.startActivity(it);
                AdbService.opDiag("mode opened=originBattery");
                return true;
            }catch(RuntimeException ignored){}
        }
        for(String action:new String[]{"android.intent.action.POWER_USAGE_SUMMARY",
                 Settings.ACTION_BATTERY_SAVER_SETTINGS,Settings.ACTION_SETTINGS}){
            try{
                c.startActivity(new Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                AdbService.opDiag("mode opened="+action+" rom="+PkgSafety.detectRom());
                return true;
            }catch(RuntimeException ignored){}
        }
        return false;
    }
    private OriginPower(){}
}
