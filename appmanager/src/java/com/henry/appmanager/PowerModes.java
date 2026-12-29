package com.henry.appmanager;

/** Do not infer OEM support from keys a previous app version may have created. */
final class PowerModes {
    static boolean direct(String rom){
        return "miui".equals(rom)||"hyperos".equals(rom);
    }
    static boolean mode(String key){
        return "perf".equals(key)||"save".equals(key)||"balanced".equals(key);
    }
    static int bit(String value){
        String s=value==null?"":value.trim();
        return "1".equals(s)?1:"0".equals(s)?0:-1;
    }
    static int[] requested(String key,boolean on,int[] current){
        if(!mode(key)||current==null||current.length!=3)return null;
        for(int bit:current)if(bit!=0&&bit!=1)return null;
        int i="perf".equals(key)?0:"save".equals(key)?1:2;
        if(on)return new int[]{i==0?1:0,i==1?1:0,i==2?1:0};
        if(i==0)return new int[]{0,0,1};
        int[] next=current.clone();next[i]=0;return next;
    }
    static boolean matches(int[] wanted,int[] actual){
        return wanted!=null && actual!=null && wanted.length==3 && actual.length==3
            && wanted[0]>=0 && wanted[1]>=0 && wanted[2]>=0 && java.util.Arrays.equals(wanted,actual);
    }
    private PowerModes(){}
}
