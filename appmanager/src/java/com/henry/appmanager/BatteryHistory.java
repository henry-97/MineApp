package com.henry.appmanager;

/** Stored in the existing per-install preferences. No APK version or hardware identifier. */
final class BatteryHistory {
    private BatteryHistory(){}
    static final long DAY=86400000L;
    static boolean fresh(long now,long at){
        return at>0 && now>=at && now-at<=BatteryHealth.AGE;
    }
    static int compatibleScale(String old,int design,int mode) {
        if(old==null || design<1000 || design>30000)return 0;
        String[] f=old.split("/",-1);
        if(f.length!=3 || !Integer.toString(design).equals(f[1]))return 0;
        if("2".equals(f[2]) && mode!=1)return 2;
        if("1".equals(f[2]) && mode!=2)return 1;
        return 0;
    }
    static boolean plausible(int value,int design){
        return design>=1000 && design<=30000 && value>0 && value<=design*1.10;
    }
    static final class Estimate {
        int base,smooth; long since;
        Estimate(int sample,int last,int base,int smooth,long since,long now) {
            this.base=base; this.smooth=smooth; this.since=since;
            // One learned FCC is one observation, including across process restarts.
            if(sample==last && base>0 && smooth>0)return;
            this.smooth=smooth<=0?sample:(int)Math.round(.7*smooth+.3*sample);
            if(base<=0)this.base=this.smooth;
            else if(this.smooth>base*1.05){this.base=this.smooth;this.since=now;}
            else if(this.smooth<base || (since>0 && now>=since && now-since<DAY))
                this.base=this.smooth;
        }
    }
    static String snapshot(int design,int mode,int pct,long at){
        return design+"/"+mode+"/"+pct+"/"+at;
    }
    static boolean needsSave(String raw,int design,int mode,int pct,long now){
        if(previous(raw,design,mode,now)!=pct)return true;
        long at=Long.parseLong(raw.substring(raw.lastIndexOf('/')+1));
        return now-at>=DAY;
    }
    static int previous(String raw,int design,int mode,long now) {
        if(raw==null)return 0;
        String[] p=raw.split("/",-1);
        if(p.length!=4||!p[0].equals(Integer.toString(design))||!p[1].equals(Integer.toString(mode)))return 0;
        try{
            int n=Integer.parseInt(p[2]);
            return n>0&&n<=100&&fresh(now,Long.parseLong(p[3]))?n:0;
        }catch(NumberFormatException e){return 0;}
    }
}
