package com.henry.appmanager;

/** Bounded, local discharge sample. No assumption about the offset or polarity of the gauge. */
final class ChargeWindow {
    static final long MAX_MS=24L*3600000, MIN_MS=120000;
    static final int STEP=10, SPAN=30;
    int start,first,mid,second,previous;
    long began,middle;
    int result,gap,points;
    String state="waiting";
    private String key;

    String save(){
        if(start==0)return "";
        return key+","+start+","+first+","+began+","+mid+","+second+","+middle+","+previous;
    }
    private static boolean valid(int q,int design){
        return q!=0 && q!=-1 && Math.abs((long)q)<=design*1500L;
    }
    private boolean load(String stored,long now,int design){
        String[] a=stored.split(",");
        if(a.length!=8||!key.equals(a[0]))return false;
        try{
            start=Integer.parseInt(a[1]);first=Integer.parseInt(a[2]);began=Long.parseLong(a[3]);
            mid=Integer.parseInt(a[4]);second=Integer.parseInt(a[5]);middle=Long.parseLong(a[6]);previous=Integer.parseInt(a[7]);
            return start>=35&&start<=100&&previous>=5&&previous<=start&&valid(first,design)
                    &&began>=0&&now>=began&&now-began<=MAX_MS
                    &&(mid==0||(start-mid>=STEP&&mid>=previous&&valid(second,design)
                    &&middle>=began+MIN_MS&&middle<=now));
        }catch(NumberFormatException ignored){return false;}
    }
    private void begin(int level,int q,long time){
        mid=second=0;middle=0;first=q;start=previous=level;began=time;
        points=1;gap=STEP;state="collecting";
    }
    private static double slope(int high,int a,int low,int b){
        return ((long)b-a)/(10.0*(high-low));
    }
    private static boolean plausible(double x,int design){
        return Math.abs(x)>=design*.55&&Math.abs(x)<=design*1.05;
    }
    static ChargeWindow sample(String old,int boot,int design,int level,int q,long time,boolean draining,String source){
        ChargeWindow w=new ChargeWindow();
        if(boot<0||time<0||design<1000||design>30000||!valid(q,design)||level<5||level>100){
            w.state="unavailable";return w;
        }
        if(!draining)return w;
        w.key=boot+"/"+design+"/"+source;
        if(!w.load(old,time,design)||level>w.previous){
            w.start=0;
            if(level>=35)w.begin(level,q,time);
            else w.state="low_start";
            return w;
        }
        w.previous=level;
        int from=w.mid==0?w.start:w.mid;
        int fall=from-level;
        w.points=w.mid==0?1:2;w.state="collecting";
        w.gap=Math.max(STEP-fall,w.mid==0?0:SPAN-(w.start-level));
        if(w.mid==0&&fall<STEP)return w;
        if(w.mid!=0&&w.gap>0)return w;
        long elapsed=time-(w.mid==0?w.began:w.middle);
        double part=slope(from,w.mid==0?w.first:w.second,level,q);
        if(elapsed<MIN_MS||!plausible(part,design)){
            w.start=0;w.points=0;w.state="inconsistent";return w;
        }
        if(w.mid==0){
            if(level<STEP+5){w.start=0;w.points=0;w.state="low_start";return w;}
            w.mid=level;w.second=q;w.middle=time;w.points=2;w.gap=Math.max(STEP,SPAN-fall);
            return w;
        }
        double prev=slope(w.start,w.first,w.mid,w.second);
        double all=slope(w.start,w.first,level,q);
        if(!plausible(prev,design)||!plausible(all,design)||Math.abs(prev-part)>design*.08){
            w.start=0;w.points=0;w.state="inconsistent";return w;
        }
        w.result=(int)Math.round(Math.abs(all));
        if(level>=35)w.begin(level,q,time);else w.start=0;
        w.points=3;w.gap=0;w.state="verified";
        return w;
    }
}
