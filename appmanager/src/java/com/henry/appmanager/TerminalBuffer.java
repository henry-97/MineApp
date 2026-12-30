package com.henry.appmanager;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/** Bounded transcript with streaming UTF-8, line editing and common ANSI sequences. */
final class TerminalBuffer {
    private final CharsetDecoder decoder=StandardCharsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPLACE).onUnmappableCharacter(CodingErrorAction.REPLACE);
    private final ByteBuffer bytes=ByteBuffer.allocate(4096);
    private final CharBuffer chars=CharBuffer.allocate(4096);
    private final char[] text=new char[32768];
    private final byte[] colors=new byte[text.length];
    private int cursor,end,start,escape;
    private byte color;
    private final StringBuilder params=new StringBuilder();
    static final class Frame {
        final String text;
        final byte[] colors;
        Frame(String t,byte[] c){text=t;colors=c;}
    }
    synchronized Frame frame(){return new Frame(new String(text,0,end),java.util.Arrays.copyOf(colors,end));}
    synchronized void clear(){
        cursor=end=start=escape=0;color=0;
        decoder.reset();bytes.clear();params.setLength(0);
    }
    synchronized void add(byte[] b,int off,int n){
        while(n>0){
            int count=Math.min(n,bytes.remaining());
            bytes.put(b,off,count);off+=count;n-=count;
            bytes.flip();chars.clear();
            decoder.decode(bytes,chars,false);
            bytes.compact();chars.flip();
            while(chars.hasRemaining())accept(chars.get());
        }
    }
    private void put(char c){
        if(cursor>=text.length){
            int cut=8192;
            while(cut<12288&&text[cut-1]!='\n')cut++;
            if(Character.isLowSurrogate(text[cut]))cut++;
            System.arraycopy(text,cut,text,0,end-cut);
            System.arraycopy(colors,cut,colors,0,end-cut);
            start=Math.max(0,start-cut);cursor-=cut;end-=cut;
        }
        text[cursor]=c;colors[cursor++]=color;
        if(cursor>end)end=cursor;
    }
    private void accept(char c){
        if(escape==3||escape==4){
            escape=(c==7||(escape==4&&c=='\\'))?0:c==27?4:3;
            return;
        }
        if(c==27){escape=1;params.setLength(0);return;}
        if(escape==1){
            escape=c=='['?2:c==']'||c=='P'?3:(c=='('||c==')')?5:0;
            return;
        }
        if(escape==5){escape=0;return;}
        if(escape==2){
            if(c>='@'&&c<='~'){
                escape=0;control(c);
            }else if(params.length()<48)params.append(c);
            else escape=0;
            return;
        }
        if(c=='\r')cursor=start;
        else if(c=='\n'){cursor=end;put(c);start=cursor;}
        else if(c==8)cursor=Math.max(start,cursor-1);
        else if(c=='\t'){int n=8-((cursor-start)%8);while(n-->0)put(' ');}
        else if(c>=32&&c!=127)put(c);
    }
    private void control(char c){
        String arg=params.toString();
        if(arg.startsWith("?"))return;
        try{
            if(c=='m'){
                if(arg.isEmpty())color=0;
                else for(String s:arg.split(";")){
                    int v=s.isEmpty()?0:Integer.parseInt(s);
                    if(v==0||v==39)color=0;
                    else if(v>=30&&v<=37)color=(byte)(v-29);
                    else if(v>=90&&v<=97)color=(byte)(v-89);
                    else if(v==38||v==48)break;
                }
                return;
            }
            int n=arg.isEmpty()?0:Math.min(4096,Math.max(0,Integer.parseInt(arg.split(";",2)[0])));
            if(c=='K'){
                if(n==2)cursor=start;
                if(n==1){for(int i=start;i<=cursor&&i<end;i++)text[i]=' ';}
                else end=cursor;
            }else if(c=='J'&&(n==2||n==3))cursor=end=start=0;
            else if(c=='D')cursor=Math.max(start,cursor-Math.max(1,n));
            else if(c=='G')cursor=Math.min(end,start+Math.max(0,n-1));
            else if(c=='C')cursor=Math.min(end,cursor+Math.max(1,n));
            else if(c=='H'&&arg.isEmpty())cursor=start;
        }catch(NumberFormatException ignored){}
    }
}
