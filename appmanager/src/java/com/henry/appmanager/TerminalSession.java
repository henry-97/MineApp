package com.henry.appmanager;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/** One foreground console, one dedicated connection. Never retries an input. */
final class TerminalSession implements Runnable,AdbClient.Log {
    interface Listener {
        void state(TerminalSession session,int state);
        void output(TerminalSession session,byte[] data,int start,int len);
    }
    static final int OPEN=1,CLOSED=2,FAILED=3,AUTH=4,UNAVAILABLE=5;
    private final AdbService service;
    private final Listener listener;
    private final AdbClient client=new AdbClient(this);
    private final ArrayBlockingQueue<byte[]> pending=new ArrayBlockingQueue<>(16);
    private final Semaphore writable=new Semaphore(0);
    private volatile boolean stopped;
    private volatile int remote;
    private int local=1;
    private boolean v2=true;
    private volatile Thread writer;
    private volatile String geometry="";
    private final byte[] header=new byte[5];
    private int headerBytes,stream,left;

    TerminalSession(AdbService service,Listener listener){
        this.service=service;
        this.listener=listener;
    }
    public void line(String ignored){} // No transcript or transport identifiers in diagnostics.

    private static byte[] packet(int kind,byte[] bytes){
        return ByteBuffer.allocate(bytes.length+5).order(ByteOrder.LITTLE_ENDIAN)
                .put((byte)kind).putInt(bytes.length).put(bytes).array();
    }
    boolean input(String text){
        byte[] data=text.getBytes(StandardCharsets.UTF_8);
        return !stopped&&remote!=0&&data.length<=4000&&pending.offer(v2?packet(0,data):data);
    }
    void resize(int rows,int cols){
        String size=rows+"x"+cols+",0x0\0";
        if(size.equals(geometry))return;
        geometry=size;
        if(!stopped&&remote!=0&&v2)pending.offer(packet(5,size.getBytes(StandardCharsets.US_ASCII)));
    }
    void close(){
        stopped=true;
        pending.clear();
        Thread w=writer;
        if(w!=null)w.interrupt();
        client.close();
    }
    private synchronized void send(int cmd,byte[] data)throws IOException{
        if(stopped)throw new IOException();
        client.send(cmd,local,remote,data);
    }
    private void writeLoop(){
        try{
            while(!stopped){
                byte[] bytes=pending.poll(30,TimeUnit.SECONDS);
                if(bytes==null)continue;
                if(!writable.tryAcquire(15,TimeUnit.SECONDS))throw new IOException();
                send(AdbClient.A_WRTE,bytes);
            }
        }catch(InterruptedException ex){Thread.currentThread().interrupt();}
        catch(IOException ex){client.close();}
    }
    // ADB's outer packet boundaries are independent of shell v2 framing.
    private void accept(byte[] data)throws IOException{
        if(!v2){listener.output(this,data,0,data.length);return;}
        int i=0;
        while(i<data.length){
            if(left==0){
                int n=Math.min(5-headerBytes,data.length-i);
                System.arraycopy(data,i,header,headerBytes,n);
                i+=n;headerBytes+=n;
                if(headerBytes<5)return;
                stream=header[0];
                left=ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN).getInt(1);
                headerBytes=0;
                if(left<0||left>4194304)throw new IOException();
            }
            int n=Math.min(data.length-i,left);
            if((stream==1||stream==2)&&n>0)listener.output(this,data,i,n);
            i+=n;left-=n;
        }
    }
    public void run(){
        int status=FAILED;
        try{
            if(stopped)return;
            service.openTerminal(client);
            if(stopped)return;
            client.terminalTimeout(8000);
            send(AdbClient.A_OPEN,"shell,v2,pty,TERM=xterm:/system/bin/sh -i\0".getBytes(StandardCharsets.UTF_8));
            while(!stopped){
                AdbClient.Msg msg=client.read();
                if(msg.arg1!=local)continue;
                if(msg.cmd==AdbClient.A_OKAY){
                    if(remote==0){
                        remote=msg.arg0;
                        client.terminalTimeout(0);
                        if(v2&&!geometry.isEmpty())pending.offer(packet(5,geometry.getBytes(StandardCharsets.US_ASCII)));
                        writer=new Thread(new Runnable(){public void run(){writeLoop();}},"shell-input");
                        writer.start();
                        listener.state(this,OPEN);
                    }
                    if(writable.availablePermits()==0)writable.release();
                }else if(msg.cmd==AdbClient.A_WRTE&&remote!=0&&msg.arg0==remote){
                    accept(msg.data);
                    send(AdbClient.A_OKAY,AdbClient.EMPTY);
                }else if(msg.cmd==AdbClient.A_CLSE){
                    // Only try the legacy interactive service before accepting any input.
                    if(remote==0&&v2){
                        v2=false;local++;
                        send(AdbClient.A_OPEN,"shell:\0".getBytes(StandardCharsets.US_ASCII));
                        continue;
                    }
                    status=remote==0?UNAVAILABLE:CLOSED;
                    if(remote!=0)send(AdbClient.A_CLSE,AdbClient.EMPTY);
                    break;
                }
            }
        }catch(AdbClient.AuthPendingException unauthorized){status=AUTH;}
        catch(Exception unavailable){status=FAILED;}
        finally{
            close();
            listener.state(this,status);
        }
    }
}
