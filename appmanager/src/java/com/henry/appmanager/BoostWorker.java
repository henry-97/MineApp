package com.henry.appmanager;

import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.SystemClock;
import java.io.*;
import java.util.concurrent.*;
import static com.henry.appmanager.BoostPolicy.*;

/** Foreground task events only. No caller-controlled path, command, clock or temperature. */
public final class BoostWorker {
    static final int READY=40, CHECK=41, ACTIVE=42, RESTORED=43, STOP=44;
    private static final String CPU="/sys/devices/system/cpu/cpufreq/";
    private static final String BAT="/sys/class/power_supply/battery/";
    private final LocalSocket app=new LocalSocket();
    private final BlockingQueue<Integer> signals=new ArrayBlockingQueue<>(2);
    private volatile boolean disconnected;
    private DataOutputStream out;
    private String base, sensor;
    private int floor,max,target;
    private Process events;
    private long last=-1;
    private final java.util.Set<String> home=new java.util.HashSet<>();
    private void findHome(){
        // Only numeric home task IDs leave this one-shot filter.
        try {
            Process proc=new ProcessBuilder("/system/bin/sh","-c",
                "timeout 2 dumpsys activity activities | sed -n 's/.*Task{[^#]*#\\([0-9]*\\) type=home .*/\\1/p'").start();
            try(BufferedReader in=new BufferedReader(new InputStreamReader(proc.getInputStream()))){
                String id;
                while((id=in.readLine())!=null)if(id.matches("[0-9]+"))home.add(id);
            }
        }catch(IOException ignored){}
    }
    private boolean relevant(String line){
        if(line.matches("[0-9]+"))return !home.contains(line);
        if(!line.matches("\\[0, *[0-9]+, *[0-9]+\\]"))return false;
        return !home.contains(line.split(",")[1].trim());
    }
    private static String read(String file)throws IOException{
        try(BufferedReader in=new BufferedReader(new FileReader(file),128)){
            String v=in.readLine();
            if(v==null)throw new EOFException();
            return v.trim();
        }
    }
    private static int num(String path)throws IOException{return Integer.parseInt(read(path));}
    private int current()throws IOException{return num(base+"scaling_min_freq");}
    private void write(int value)throws IOException{
        try(FileOutputStream f=new FileOutputStream(base+"scaling_min_freq")){
            f.write((value+"\n").getBytes("US-ASCII"));
        }
    }
    private boolean discover()throws IOException{
        File[] policies=new File(CPU).listFiles();
        if(policies==null)return false;
        int smallest=Integer.MAX_VALUE, matches=0;
        for(File d:policies)if(d.getName().matches("policy[0-9]+")){
            String path=d.getAbsolutePath()+"/";
            int freq=num(path+"cpuinfo_max_freq");
            smallest=Math.min(freq,smallest);
            if(freq>max){matches=1;max=freq;base=path;}
            else if(freq==max)matches++;
        }
        if(base==null || matches!=1 || smallest>=max || !read(base+"scaling_governor").equals("schedutil"))return false;
        floor=num(base+"cpuinfo_min_freq");
        target=target(floor,max,read(base+"scaling_available_frequencies"));
        if(target==0 || !new File(base+"scaling_min_freq").canWrite())return false;
        // Require an identifiable sensor for the performance cluster. Fail closed on unknown devices.
        boolean platina="platina".equals(android.os.Build.DEVICE) && base.endsWith("/policy4/");
        for(int i=0;i<128;i++){
            String z="/sys/class/thermal/thermal_zone"+i+"/";
            if(!new File(z+"type").exists())continue;
            String kind=read(z+"type");
            if((platina && "cpuss-2-usr".equals(kind)) || kind.equals("cpu-big-thermal")
                    || kind.equals("cpu-big") || kind.equals("cpu-thermal")){
                sensor=z+"temp";break;
            }
        }
        return sensor!=null;
    }
    private int check()throws IOException{
        if(!read(base+"scaling_governor").equals("schedutil")||num(base+"scaling_max_freq")!=max)return CONFLICT;
        return sensorGate(num(sensor),num(BAT+"temp"),num(BAT+"capacity"));
    }
    private void send(int code)throws IOException{out.writeInt(code);out.flush();}
    private int permit()throws Exception{
        if(disconnected)throw new EOFException();
        send(CHECK);
        Integer result=signals.poll(250,TimeUnit.MILLISECONDS);
        if(result==null || result<0 || disconnected)throw new EOFException();
        return result;
    }
    private void readApp(){
        try{
            DataInputStream in=new DataInputStream(app.getInputStream());
            for(;;){
                int v=in.readInt();
                if(v<0 || v>UNKNOWN || !signals.offer(v))break;
            }
        }catch(IOException ignored){}
        disconnected=true;
        signals.offer(-1);
    }
    private int restore(){
        try{
            int live=current();
            if(live==floor)return RESTORED;
            if(!owns(live,target))return CONFLICT;
            write(floor);
            if(current()==floor)return RESTORED;
        }catch(Exception ignored){}
        return FAILED;
    }
    // An independent, time-limited fallback. If this process dies its pipe closes.
    // Never overwrite an intervening choice by the system, a thermal limit or the user.
    private Process guard()throws IOException{
        String cmd="p="+base+"scaling_min_freq; echo armed; "+
            "if ! read -t 2 ok || [ \"$ok\" != done ]; then "+
            "read -r now < \"$p\" && [ \"$now\" = "+target+" ] && echo "+floor+" > \"$p\"; fi";
        Process p=new ProcessBuilder("/system/bin/setsid","/system/bin/sh","-c",cmd).start();
        if(!"armed".equals(new BufferedReader(new InputStreamReader(p.getInputStream())).readLine())){
            p.getOutputStream().close();
            throw new IOException("no watchdog");
        }
        return p;
    }
    private void pulse()throws Exception{
        long now=SystemClock.elapsedRealtime();
        if(!permitted(now,last))return;
        long deadline=now+WINDOW_MS;
        int status=permit();
        if(status==OK)status=check();
        if(status!=OK){send(status);return;}
        // A vendor launch boost can begin in the same frame as the task event.
        // Do not claim that write. Only fill the unused tail of our short window.
        Thread.sleep(45);
        while(!disconnected && current()>floor && SystemClock.elapsedRealtime()+160<deadline){
            Thread.sleep(50);
        }
        if(disconnected)return;
        if(SystemClock.elapsedRealtime()+160>=deadline){send(CONFLICT);return;}
        if(current()!=floor){send(CONFLICT);return;}
        status=permit();
        if(status!=OK){send(status);return;}
        Process backup=guard();
        int result=RESTORED;
        boolean attempted=false;
        try{
            if(current()!=floor || disconnected || SystemClock.elapsedRealtime()+100>=deadline){send(CONFLICT);return;}
            status=check();
            if(status!=OK){send(status);return;}
            attempted=true;
            last=SystemClock.elapsedRealtime();
            write(target);
            if(current()!=target){send(REFUSED);return;}
            send(ACTIVE);
            long end=deadline;
            while(!disconnected && SystemClock.elapsedRealtime()<end){
                Thread.sleep(Math.min(100, Math.max(1,end-SystemClock.elapsedRealtime())));
                if(disconnected)break;
                if(current()!=target){status=CONFLICT;break;}
                status=check();
                if(status==OK)status=permit();
                if(status!=OK)break;
            }
        }finally{
            if(attempted)result=restore();
            try(OutputStream ctl=backup.getOutputStream()){
                if(result!=FAILED)ctl.write("done\n".getBytes("US-ASCII"));
            }catch(IOException ignored){}
            if(result==FAILED){send(FAILED);throw new IOException("restore");}
        }
        send(status!=OK?status:result);
    }

    private void run(String[] args)throws Exception{
        if(args.length!=3 || android.os.Process.myUid()!=0 || !args[0].matches("mineboost[0-9a-f]{32}"))return;
        app.connect(new LocalSocketAddress(args[0]));
        if(app.getPeerCredentials().getUid()!=Integer.parseInt(args[1]) ||
           app.getPeerCredentials().getPid()!=Integer.parseInt(args[2]))return;
        out=new DataOutputStream(app.getOutputStream());
        LocalServerSocket lock;
        try{lock=new LocalServerSocket("mineapp.boost.owner.72");}
        catch(IOException busy){send(BUSY);return;}
        try{
            if(!discover()){send(UNSUPPORTED);return;}
            int condition=check();
            if(condition!=OK){send(condition);return;}
            findHome();
            events=new ProcessBuilder("/system/bin/logcat","-b","events","-T","1","-v","raw",
                "-s","wm_task_created:I","wm_task_to_front:I").start();
            final BlockingQueue<Long> starts=new ArrayBlockingQueue<>(1);
            final long begin=SystemClock.elapsedRealtime();
            Thread reader=new Thread(new Runnable(){public void run(){
                try(BufferedReader input=new BufferedReader(new InputStreamReader(events.getInputStream()))){
                    String line;
                    while((line=input.readLine())!=null){
                        long t=SystemClock.elapsedRealtime();
                        if(t-begin>350 && relevant(line))starts.offer(t);
                    }
                }catch(IOException ignored){}
                disconnected=true;
                starts.offer(-1L);
            }});
            reader.setDaemon(true);reader.start();
            Thread client=new Thread(new Runnable(){public void run(){ readApp(); starts.offer(-1L); }});
            client.setDaemon(true);client.start();
            Thread.sleep(120);
            if(disconnected){send(FAILED);return;}
            send(READY);send(floor);send(target);
            while(!disconnected){
                long t=starts.take();
                if(t<0 || disconnected)break;
                if(SystemClock.elapsedRealtime()-t<300)pulse();
            }
        } finally {
            if(events!=null)events.destroy();
            lock.close();
        }
    }
    public static void main(String[] args){
        BoostWorker worker=new BoostWorker();
        try{worker.run(args);}
        catch(Throwable e){try{worker.send(FAILED);}catch(Throwable ignored){}}
        finally{try{worker.app.close();}catch(IOException ignored){}}
    }
}
