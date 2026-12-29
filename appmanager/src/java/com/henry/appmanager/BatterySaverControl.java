package com.henry.appmanager;

/** Only full Android Battery Saver. Never reports an OEM performance setting. */
final class BatterySaverControl {
    interface Device {
        int active(); // 1 on, 0 off, -1 unavailable
        int key();
        boolean connected();
        boolean safe();
        String command(String cmd) throws Exception;
        void waitForState(int ms) throws Exception;
    }
    static final String OFF = "cmd power set-mode 0 && echo MINE_SAVER_OK";
    static final String LEGACY = "settings put global low_power 0 && echo MINE_SAVER_OK";
    static String disable(Device d) {
        try {
            int before=d.active();
            if(before==0)return "already";
            if(before!=1)return "unknown";
            if(!d.connected())return "offline";
            if(!d.safe())return "protected";
            String reply=d.command(OFF).trim();
            // Only use the single existing AOSP key on older command interpreters.
            // A permission denial or an ambiguous write must never trigger another write.
            if(!reply.equals("MINE_SAVER_OK")){
                if(!(reply.equals("Unknown command: set-mode") || reply.equals("Unknown command: set-mode.")
                     || reply.equals("cmd: Can't find service: power") || reply.endsWith("cmd: not found")))
                    return "rejected";
                if(d.active()!=1 || d.key()!=1 || !d.connected() || !d.safe())return "unverified";
                if(!"MINE_SAVER_OK".equals(d.command(LEGACY).trim()))return "rejected";
            }
            for(int delay:new int[]{100,250,450,700}){
                d.waitForState(delay);
                if(d.active()!=0 || d.key()==1)continue;
                d.waitForState(350);
                return d.active()==0 && d.key()!=1 ? "verified" : "unverified";
            }
        }catch(InterruptedException interrupted){Thread.currentThread().interrupt();}
        catch(Exception ignored){}
        return "unverified";
    }
    private BatterySaverControl(){}
}
