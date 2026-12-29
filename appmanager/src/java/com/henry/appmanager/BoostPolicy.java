package com.henry.appmanager;

/** No saved boost state. A pulse never changes the governor or maximum frequency. */
final class BoostPolicy {
    static final int WINDOW_MS = 1200, COOLDOWN_MS = 5000;
    static final int OK=0, SCREEN=1, BATTERY=2, HOT=3, UNKNOWN=4, BUSY=5, REFUSED=6,
            CONFLICT=7, FAILED=8, LOST=9, NOT_ROOT=10, UNSUPPORTED=11;
    static int target(int min, int max, String table) {
        if (min <= 0 || max <= min || max > 10000000 || table == null) return 0;
        int chosen=0;
        boolean bottom=false, top=false;
        try {
            for(String entry : table.trim().split("\\s+")) {
                int f=Integer.parseInt(entry);
                if(f==min)bottom=true;
                if(f==max)top=true;
                if(f>min && f*5L<=max*4L && f>chosen)chosen=f;
            }
        } catch (NumberFormatException e) { return 0; }
        return bottom && top ? chosen : 0;
    }

    static int gate(boolean screen, boolean saver, int percent, int temp, int thermal) {
        if(!screen)return SCREEN;
        if(percent<0 || percent>100 || temp<0 || temp>800 || thermal<0)return UNKNOWN;
        if(thermal>0 || temp>=390)return HOT;
        if(saver || percent<=20)return BATTERY;
        return OK;
    }
    static int sensorGate(int cpuMilliC, int temp, int percent) {
        if(cpuMilliC < 1000 || cpuMilliC > 140000)return UNKNOWN;
        if(cpuMilliC >= 58000)return HOT;
        return gate(true,false,percent,temp,0);
    }
    static boolean owns(int current,int target) {return current>0 && current==target;}
    static boolean permitted(long now,long last) {return last<0 || now-last>=COOLDOWN_MS;}
    private BoostPolicy(){}
}
