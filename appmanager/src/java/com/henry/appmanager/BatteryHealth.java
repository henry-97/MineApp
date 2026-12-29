package com.henry.appmanager;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** All returned capacities are mAh. A remaining-charge counter is never a learned FCC. */
final class BatteryHealth {
    private BatteryHealth(){}
    static boolean offsetCounter(String maker,String model){
        return ("huawei".equalsIgnoreCase(maker)||"honor".equalsIgnoreCase(maker))
                && "EBG-AN00".equalsIgnoreCase(model);
    }
    static int modelDesign(String maker,String model){
        if(offsetCounter(maker,model))return 4000;
        if("vivo".equalsIgnoreCase(maker)&&"V2405A".equalsIgnoreCase(model))return 6000;
        return 0;
    }
    private static final Pattern CAP=Pattern.compile(
        "(?i)^\\s*(last|min|max)\\s+learned\\s+battery\\s+capacity\\s*[:=]\\s*([0-9]+(?:[.][0-9]+)?)\\s*(mAh|uAh|µAh|μAh)\\s*$");
    private static final Pattern FULL=Pattern.compile(
        "(?i)^\\s*(?:full charge capacity|charge full|batteryFullChargeUah|chargeFullUah|charge_full)\\s*[:=]\\s*([0-9]+(?:[.][0-9]+)?)\\s*(mAh|uAh|µAh|μAh)?\\s*$");
    private static final Pattern SOH=Pattern.compile(
        "(?i)(?:^|[\\s,{])(?:batteryStateOfHealth|battery state of health|state of health|battery_soh|soh)\\s*[:=]\\s*([0-9]{1,3})\\s*%?(?=\\s*[,}\\n\\r]|\\s*$)");
    static int mah(String value,String unit){
        try{
            double n=Double.parseDouble(value);
            if(unit==null?n>=500000:!"mAh".equalsIgnoreCase(unit))n/=1000;
            if(n>=500&&n<=30000)return (int)Math.round(n);
        }catch(RuntimeException ignored){}
        return 0;
    }
    static int[] learned(String text){
        int[] a=new int[3];
        for(String line:text.split("\n")){
            Matcher m=CAP.matcher(line);
            if(!m.matches())continue;
            String tag=m.group(1).toLowerCase(Locale.US);
            int v=mah(m.group(2),m.group(3));
            if(v>0)a[tag.equals("last")?0:tag.equals("min")?1:2]=v;
        }
        return a;
    }
    static int soh(String text){
        Matcher m=SOH.matcher(text);
        int result=0;
        while(m.find()){
            int v=Integer.parseInt(m.group(1));
            if(v<1||v>100)continue;
            if(result!=0&&result!=v)return 0;
            result=v;
        }
        return result;
    }
    static int full(String text){
        for(String line:text.split("\n")){
            Matcher m=FULL.matcher(line);
            if(!m.matches())continue;
            String unit=m.group(2);
            if(unit==null&&line.toLowerCase(Locale.US).contains("uah"))unit="uAh";
            int v=mah(m.group(1),unit);
            if(v>0)return v;
        }
        return 0;
    }
    static final String NODES="for d in battery Battery bms; do for k in charge_full soh battery_soh; do "
        +"v=$(cat /sys/class/power_supply/$d/$k 2>/dev/null) && echo \"$k=$v\"; done; done; echo";
    static final int GAP=20;
    static final long AGE=7L*24*60*60*1000;
    static int point(int level,int charge,int design){
        if(level<20||level>100||charge<=0||design<1000||design>30000)return 0;
        long v=Math.round(charge/(10.0*level));
        return 100*v>=55L*design && 100*v<=105L*design?(int)v:0;
    }
    static int estimate(int level1,int q1,int level2,int q2,int design){
        int a=point(level1,q1,design),b=point(level2,q2,design);
        if(a==0||b==0||Math.abs(level1-level2)<GAP)return 0;
        long slope=Math.round(((long)q2-q1)/(10.0*(level2-level1)));
        if(slope<=0||slope>design*1.05||slope<design*.55)return 0;
        if(Math.abs(a-b)>design*.05||Math.abs(slope-a)>design*.08||Math.abs(slope-b)>design*.08)return 0;
        return (a+b+1)/2;
    }
}
