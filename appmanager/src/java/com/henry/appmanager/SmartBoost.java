package com.henry.appmanager;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.os.BatteryManager;
import android.os.PowerManager;
import android.os.SystemClock;
import org.json.JSONObject;
import java.io.*;
import java.util.UUID;
import java.util.concurrent.*;
import static com.henry.appmanager.BoostPolicy.*;

/** Session-only, never auto-started. No exposed TCP port or privileged command input. */
final class SmartBoost {
    private static volatile SmartBoost current;
    private static volatile int reason;
    private final Context context;
    private final AdbService service;
    private final String channel;
    private volatile LocalSocket socket;
    private volatile boolean ready, closed;
    private volatile int floor,target,count,last;
    private final CountDownLatch started=new CountDownLatch(1);
    private final CountDownLatch ended=new CountDownLatch(1);
    private final String name="mineboost"+UUID.randomUUID().toString().replace("-","");
    private SmartBoost(Context c,AdbService s){context=c;service=s;channel=channel(c);}
    private static String channel(Context c){return c.getSharedPreferences("app",0).getString("execChannel","adb");}
    private static int gate(Context c){
        if(c==null||android.os.Build.VERSION.SDK_INT<29)return UNKNOWN;
        try{
            PowerManager pm=(PowerManager)c.getSystemService(Context.POWER_SERVICE);
            if(!pm.isInteractive())return SCREEN;
            BatteryManager bm=(BatteryManager)c.getSystemService(Context.BATTERY_SERVICE);
            Intent data=c.registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            int temp=data==null?-1:data.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,-1);
            return BoostPolicy.gate(true,pm.isPowerSaveMode(),bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY),
                temp,pm.getCurrentThermalStatus());
        }catch(RuntimeException e){return UNKNOWN;}
    }
    static JSONObject fields(JSONObject o)throws Exception{
        SmartBoost b=current;
        boolean running=b!=null&&b.ready&&!b.closed;
        o.put("boostOn",running).put("boostReason",running?b.last:reason);
        if(running)o.put("boostFloor",b.floor).put("boostTarget",b.target).put("boostCount",b.count);
        return o;
    }
    private void close(){
        closed=true;
        LocalSocket peer=socket;
        if(peer!=null){
            try{peer.shutdownOutput();}catch(IOException ignored){}
            try{peer.close();}catch(IOException ignored){}
        }
    }
    static void cancel(){
        SmartBoost b=current;
        if(b!=null)b.close();
    }
    static synchronized JSONObject change(Context c,AdbService s,boolean on)throws Exception{
        if(!on){
            SmartBoost b=current;
            if(b!=null){b.close();b.ended.await(500,TimeUnit.MILLISECONDS);}
            reason=OK;
            return fields(new JSONObject());
        }
        if(current!=null&&!current.closed)return fields(new JSONObject());
        reason=gate(c);
        if(reason!=OK)return fields(new JSONObject());
        if(ShizukuShell.active() || (!RootShell.active()&&!s.isLive()) ||
           !"0".equals(s.shellQuick("id -u",4000).trim())){
            reason=NOT_ROOT;return fields(new JSONObject());
        }
        String apk=c.getApplicationInfo().sourceDir;
        if(apk==null||!apk.matches("/data/app/[a-zA-Z0-9/_.=+~-]+/base\\.apk")){
            reason=UNSUPPORTED;return fields(new JSONObject());
        }
        SmartBoost b=new SmartBoost(c,s);
        current=b;
        LocalServerSocket listener=new LocalServerSocket(b.name);
        try{
            Thread thread=new Thread(new Runnable(){public void run(){b.listen(listener);}},"MineBoost");
            thread.setDaemon(true);thread.start();
            String cmd="CLASSPATH='"+apk+"' /system/bin/setsid /system/bin/app_process /system/bin "+
                "--nice-name=MineAppBoost com.henry.appmanager.BoostWorker "+b.name+" "+
                android.os.Process.myUid()+" "+android.os.Process.myPid()+" </dev/null >/dev/null 2>&1 &";
            s.shellQuick(cmd,5000);
            if(!b.started.await(4500,TimeUnit.MILLISECONDS)||!b.ready){
                b.close();
                if(reason==OK)reason=FAILED;
            }
        }finally{
            try{listener.close();}catch(IOException ignored){}
            if(b.closed)current=null;
        }
        return fields(new JSONObject());
    }
    private void listen(LocalServerSocket listener){
        try(LocalSocket peer=listener.accept()){
            if(closed || peer.getPeerCredentials().getUid()!=0)return;
            socket=peer;
            DataInputStream in=new DataInputStream(peer.getInputStream());
            DataOutputStream out=new DataOutputStream(peer.getOutputStream());
            int code=in.readInt();
            if(code!=BoostWorker.READY){reason=code;return;}
            floor=in.readInt();target=in.readInt();
            ready=true;started.countDown();
            while(!closed){
                code=in.readInt();
                if(code==BoostWorker.CHECK){
                    if(!channel.equals(channel(context))||(!RootShell.active()&&!service.isLive())){
                        reason=LOST;break;
                    }
                    int state=gate(context);
                    out.writeInt(state);out.flush();
                }else if(code==BoostWorker.ACTIVE){
                    count++;last=OK;
                    android.util.Log.i("MineBoost","pulse "+count+" verified "+floor+"->"+target);
                }else{
                    last=code==BoostWorker.RESTORED?OK:code;
                    android.util.Log.i("MineBoost","end "+code);
                    if(last==FAILED||last==REFUSED){reason=last;break;}
                }
            }
        }catch(IOException ignored){}finally{
            if(!closed && current==this && reason==OK)reason=LOST;
            close();ready=false;
            started.countDown();ended.countDown();
        }
    }
}
