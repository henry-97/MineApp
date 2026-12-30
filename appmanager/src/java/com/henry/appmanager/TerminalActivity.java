package com.henry.appmanager;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.DialogInterface;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.text.InputType;
import android.text.SpannableString;
import android.text.style.ForegroundColorSpan;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/** Local user input only. No WebView callbacks, command intents or persistent history. */
public final class TerminalActivity extends Activity implements TerminalSession.Listener {
    private static final int[] PALETTE={0,0xff87938f,0xffff8e86,0xff81e5b3,0xffffd68b,
        0xff89bfff,0xffe4acf6,0xff7ad9dd,0xfff1f5f3};
    private static final int[] LIGHT={0,0xff303632,0xffa32d2d,0xff0f6e56,0xff8b580a,
        0xff185fa5,0xff77419c,0xff106c78,0xff5f5e5a};
    private static final int MATCH=-1,WRAP=-2;
    private final Handler main=new Handler();
    private final AtomicBoolean pending=new AtomicBoolean();
    private final ArrayList<String> history=new ArrayList<>();
    private final Object gate=new Object();
    private final TerminalBuffer buffer=new TerminalBuffer();
    private volatile TerminalSession session;
    private boolean online,english,dark;
    private volatile boolean hidden;
    private int index,ink,green,card,background,line,muted;
    private String draft="";
    private TextView status,output,connect,send;
    private EditText input;
    private ScrollView viewport;
    private LinearLayout shortcuts;
    private String tr(String zh,String en){return english?en:zh;}
    private int dp(int x){return Math.round(getResources().getDisplayMetrics().density*x);}
    private LinearLayout row(){
        LinearLayout view=new LinearLayout(this);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }
    private GradientDrawable shape(int fill,int border){
        GradientDrawable g=new GradientDrawable();
        g.setColor(fill);g.setCornerRadius(dp(10));
        if(border!=0)g.setStroke(1,border);
        return g;
    }
    private TextView label(String title,int size,int color){
        TextView v=new TextView(this);
        v.setText(title);v.setTextSize(size);v.setTextColor(color);
        v.setGravity(Gravity.CENTER_VERTICAL);
        return v;
    }
    private TextView button(LinearLayout parent,String title,final String action){
        boolean key=parent==shortcuts;
        TextView view=label(title,key?13:14,key?muted:green);
        view.setGravity(Gravity.CENTER);view.setSingleLine();
        view.setMinWidth(dp(38));view.setPadding(dp(10),0,dp(10),0);
        view.setTypeface(key?Typeface.MONOSPACE:Typeface.DEFAULT_BOLD);
        view.setFilterTouchesWhenObscured(true);
        view.setBackground(shape(card,key?line:0));
        view.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){press(action);}
        });
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(WRAP,dp(key?36:40));
        if(key)p.setMarginEnd(dp(6));parent.addView(view,p);
        return view;
    }
    @Override protected void onCreate(Bundle saved){
        super.onCreate(saved);
        english=getIntent().getBooleanExtra("en",false);
        dark=getIntent().getBooleanExtra("dark",false);
        ink=dark?0xfff0efe8:0xff1c1c1a;
        muted=dark?0xffa8a69e:0xff5f5e5a;
        line=dark?0xff33322e:0xffe3e1da;
        green=dark?0xff77ddbd:0xff0f6e56;
        card=dark?0xff1e1e1c:0xffffffff;
        background=dark?0xff141413:0xfffaf9f6;
        final LinearLayout root=row();
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(background);
        root.setFilterTouchesWhenObscured(true);
        Window window=getWindow();
        MainActivity.applyBarAppearance(window,dark);
        if(Build.VERSION.SDK_INT>=30){
            window.setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener(){
                public WindowInsets onApplyWindowInsets(View v,WindowInsets in){
                    android.graphics.Insets x=in.getInsets(WindowInsets.Type.systemBars()|
                        WindowInsets.Type.ime()|WindowInsets.Type.displayCutout());
                    v.setPadding(x.left,x.top,x.right,x.bottom);
                    return in;
                }
            });
        }
        LinearLayout head=row();
        head.setPadding(dp(16),dp(12),dp(16),dp(10));
        TextView title=label(tr("ADB 终端","ADB terminal"),17,ink);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        head.addView(title,WRAP,WRAP);
        status=label("",12,green);status.setSingleLine();status.setPadding(dp(10),0,0,0);
        head.addView(status,new LinearLayout.LayoutParams(0,WRAP,1));
        TextView back=button(head,"×","back");
        back.setTextSize(20);back.setTextColor(muted);back.setTypeface(Typeface.DEFAULT);
        back.setContentDescription(tr("关闭","Close"));
        GradientDrawable circle=shape(card,line);circle.setShape(GradientDrawable.OVAL);
        back.setPadding(0,0,0,0);back.setBackground(circle);
        back.setLayoutParams(new LinearLayout.LayoutParams(dp(34),dp(34)));
        root.addView(head,MATCH,WRAP);
        View border=new View(this);border.setBackgroundColor(line);root.addView(border,MATCH,1);
        LinearLayout panel=row();panel.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable outline=shape(card,line);outline.setCornerRadius(dp(12));panel.setBackground(outline);
        LinearLayout.LayoutParams panelSize=new LinearLayout.LayoutParams(MATCH,0,1);
        panelSize.setMargins(dp(16),dp(13),dp(16),0);
        root.addView(panel,panelSize);
        LinearLayout bar=row();bar.setPadding(dp(14),0,dp(4),0);
        TextView shell=label("›_ Shell",14,ink);shell.setTypeface(Typeface.MONOSPACE,Typeface.BOLD);
        shell.setSingleLine();
        bar.addView(shell,new LinearLayout.LayoutParams(0,WRAP,1));
        button(bar,tr("复制","Copy"),"copy");
        button(bar,tr("清屏","Clear"),"clear");
        connect=button(bar,"","connect");
        panel.addView(bar,MATCH,dp(44));
        View rule=new View(this);rule.setBackgroundColor(line);panel.addView(rule,MATCH,1);
        viewport=new ScrollView(this);
        viewport.setFillViewport(true);
        output=label("",13,ink);
        output.setGravity(Gravity.TOP|Gravity.START);
        output.setTypeface(Typeface.MONOSPACE);
        output.setTextDirection(View.TEXT_DIRECTION_LTR);
        output.setLineSpacing(dp(3),1);
        output.setTextIsSelectable(true);output.setSaveEnabled(false);
        output.setPadding(dp(12),dp(12),dp(12),dp(16));
        viewport.addView(output,MATCH,WRAP);
        panel.addView(viewport,new LinearLayout.LayoutParams(MATCH,0,1));
        viewport.addOnLayoutChangeListener(new View.OnLayoutChangeListener(){
            public void onLayoutChange(View v,int l,int t,int r,int b,int l0,int t0,int r0,int b0){
                resize();
                if(b0-t0>0&&output.getHeight()-v.getScrollY()<=b0-t0+dp(36))bottom();
            }
        });

        HorizontalScrollView strip=new HorizontalScrollView(this);
        strip.setHorizontalScrollBarEnabled(false);
        strip.setClipToPadding(false);
        strip.setPadding(dp(16),0,dp(10),0);
        shortcuts=row();shortcuts.setPadding(0,dp(10),0,dp(10));
        button(shortcuts,"Ctrl+C","\003").setTextColor(green);
        button(shortcuts,"↑","older").setContentDescription(tr("上一条命令","Previous command"));
        button(shortcuts,"↓","newer").setContentDescription(tr("下一条命令","Next command"));
        button(shortcuts,"Tab","\t");
        button(shortcuts,"Ctrl+D","\004");
        button(shortcuts,"Esc","\033");
        button(shortcuts,"⌫","\177");
        button(shortcuts,"←","\033[D");button(shortcuts,"→","\033[C");
        button(shortcuts,"⇧","\033[A");button(shortcuts,"⇩","\033[B");
        button(shortcuts,tr("到底部","Bottom"),"bottom");
        strip.addView(shortcuts,WRAP,WRAP);
        root.addView(strip,MATCH,WRAP);
        LinearLayout entry=row();entry.setPadding(dp(16),0,dp(16),dp(12));
        input=new EditText(this);
        input.setBackground(shape(card,line));
        input.setPadding(dp(12),0,dp(8),0);
        input.setTextSize(15);input.setTextColor(ink);
        input.setTypeface(Typeface.DEFAULT);
        input.setHintTextColor(dark?0xffaaa9a0:0xff787972);
        input.setHint(tr("输入命令或回复","Command or reply"));
        input.setSingleLine();input.setSaveEnabled(false);
        input.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD|
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setTypeface(Typeface.DEFAULT);
        if(Build.VERSION.SDK_INT>=26)input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        input.setImeOptions(EditorInfo.IME_ACTION_SEND|EditorInfo.IME_FLAG_NO_EXTRACT_UI|0x1000000);
        input.setOnEditorActionListener(new TextView.OnEditorActionListener(){
            public boolean onEditorAction(TextView v,int action,KeyEvent e){
                if(e==null||e.getAction()==KeyEvent.ACTION_DOWN&&e.getRepeatCount()==0)submit();
                return true;
            }
        });
        LinearLayout.LayoutParams edit=new LinearLayout.LayoutParams(0,dp(42),1);
        edit.setMarginEnd(dp(8));entry.addView(input,edit);
        send=button(entry,tr("发送","Send"),"send");
        send.setTextColor(0xffffffff);send.setBackground(shape(0xff0f6e56,0));
        send.setMinWidth(dp(72));
        send.setLayoutParams(new LinearLayout.LayoutParams(WRAP,dp(42)));
        root.addView(entry,MATCH,WRAP);
        setContentView(root);
        input.requestFocus();
        if(saved==null)open();else update(TerminalSession.CLOSED);
    }
    private void resize(){
        TerminalSession s=session;
        if(s!=null&&viewport.getWidth()>0)s.resize(
            Math.max(3,(viewport.getHeight()-dp(28))/Math.max(1,output.getLineHeight())),
            Math.max(16,(int)((viewport.getWidth()-dp(24))/output.getPaint().measureText("M"))));
    }
    private void update(int state){
        online=state==TerminalSession.OPEN;
        send.setEnabled(online);send.setAlpha(online?1f:.45f);
        connect.setText(session==null?tr("重连","Connect"):tr("断开","Disconnect"));
        status.setTextColor(state>2?(dark?0xffff9990:0xffa32d2d):green);
        status.setText(state==0?tr("正在连接…","Connecting…"):online?tr("● 已连接","● Connected"):
            state==TerminalSession.AUTH?tr("请先授权 ADB","Authorize ADB first"):
            state==TerminalSession.CLOSED?tr("已断开","Disconnected"):
            tr("请检查本机 ADB","Check local ADB"));
    }
    private void open(){
        if(session!=null)return;
        synchronized(gate){
            buffer.clear();
            session=new TerminalSession(AdbService.shared(this,new AdbClient.Log(){
                public void line(String ignored){}
            }),this);
        }
        output.setText("");update(0);resize();
        new Thread(session,"terminal-pty").start();
    }
    private void disconnect(){
        TerminalSession s;
        synchronized(gate){s=session;session=null;}
        if(s!=null)s.close();
        update(TerminalSession.CLOSED);
    }
    private void bottom(){
        viewport.post(new Runnable(){public void run(){viewport.scrollTo(0,output.getHeight());}});
    }
    private final Runnable paint=new Runnable(){
        public void run(){
            pending.set(false);
            if(hidden||isFinishing())return;
            boolean scroll=output.getHeight()-viewport.getScrollY()<=viewport.getHeight()+dp(36);
            TerminalBuffer.Frame frame=buffer.frame();
            SpannableString text=new SpannableString(frame.text);
            int spans=0;
            for(int i=0;i<frame.colors.length&&spans<512;){
                int from=i;byte color=frame.colors[i++];
                while(i<frame.colors.length&&frame.colors[i]==color)i++;
                if(color!=0){
                    text.setSpan(new ForegroundColorSpan((dark?PALETTE:LIGHT)[color]),from,i,33);
                    spans++;
                }
            }
            for(int i=0;i<frame.text.length()&&spans<640;){
                int end=frame.text.indexOf('\n',i);
                if(end<0)end=frame.text.length();
                for(int k=i;k<end&&k<i+120;k++){
                    char ch=frame.text.charAt(k);
                    if(ch=='#'||ch=='$'){
                        if(k+1<end&&frame.text.charAt(k+1)==' '&&frame.text.substring(i,k).contains(":/")){
                            text.setSpan(new ForegroundColorSpan(green),i,k+1,33);
                            spans++;
                        }
                        break;
                    }
                }
                i=end+1;
            }
            output.setText(text);
            if(scroll)bottom();
        }
    };
    public void output(TerminalSession s,byte[] bytes,int start,int length){
        // Feed small blocks so a large write cannot hold up the main thread.
        while(length>0){
            int n=Math.min(length,4096);
            synchronized(gate){
                if(session!=s)return;
                buffer.add(bytes,start,n);
            }
            length-=n;start+=n;
        }
        if(!hidden&&pending.compareAndSet(false,true))main.postDelayed(paint,80);
    }
    public void state(final TerminalSession s,final int state){
        main.post(new Runnable(){public void run(){
            if(session!=s)return;
            if(state!=TerminalSession.OPEN){
                synchronized(gate){session=null;}
                main.removeCallbacks(paint);paint.run();
            }
            update(state);
        }});
    }
    private void note(String message){Toast.makeText(this,message,Toast.LENGTH_SHORT).show();}
    private void recall(int step){
        if(history.isEmpty())return;
        if(index==history.size())draft=input.getText().toString();
        index=Math.min(history.size(),Math.max(0,index+step));
        input.setText(index==history.size()?draft:history.get(index));
        input.setSelection(input.length());
    }
    private boolean transmit(String text){
        if(!online||session==null)return false;
        if(!session.input(text)){note(tr("输入过长或队列已满","Input too long or queue full"));return false;}
        bottom();
        return true;
    }
    private void submit(){
        final String raw=input.getText().toString();
        if(!online)return;
        if(raw.indexOf('\n')>=0||raw.indexOf('\r')>=0||raw.indexOf('\033')>=0){
            final TerminalSession current=session;
            new AlertDialog.Builder(this).setMessage(tr("输入含换行或控制符，可能执行多条命令。确认发送？",
                "Multiple commands or controls. Send?"))
                .setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton(android.R.string.ok,new DialogInterface.OnClickListener(){
                    public void onClick(DialogInterface dialog,int which){if(session==current)sendLine(raw);}
                }).show();
        }else sendLine(raw);
    }
    private void sendLine(String raw){
        String cmd=raw.startsWith("adb shell ")?raw.substring(10):raw;
        cmd=cmd.replace("\r\n","\n").replace('\n','\r');
        if(transmit(cmd+(cmd.endsWith("\r")?"":"\r"))){
            if(!raw.isEmpty()&&!raw.startsWith(" ")&&!raw.contains("\n")&&
                    (history.isEmpty()||!raw.equals(history.get(history.size()-1)))){
                if(history.size()>=40)history.remove(0);
                history.add(raw);
            }
            index=history.size();draft="";input.setText("");
        }
    }
    private void press(String key){
        if("back".equals(key)){finish();return;}
        if("connect".equals(key)){if(session!=null)disconnect();else open();return;}
        if("clear".equals(key)){buffer.clear();output.setText("");return;}
        if("bottom".equals(key)){bottom();return;}
        if("older".equals(key)){recall(-1);return;}
        if("newer".equals(key)){recall(1);return;}
        if("copy".equals(key)){
            ClipboardManager cm=getSystemService(ClipboardManager.class);
            if(cm!=null&&output.length()>0){
                cm.setPrimaryClip(ClipData.newPlainText("ADB",output.getText().toString()));
                if(Build.VERSION.SDK_INT<33)note(tr("已复制","Copied"));
            }
            return;
        }
        if("send".equals(key)){submit();return;}
        if("\t".equals(key)&&input.length()>0){
            if(transmit(input.getText().toString()+key))input.setText("");
        }else if(transmit(key)&&"\003".equals(key)){input.setText("");index=history.size();}
    }
    @Override public boolean dispatchKeyEvent(KeyEvent e){
        int code=e.getKeyCode();
        if(e.getAction()==KeyEvent.ACTION_DOWN&&input.hasFocus()){
            if(code==KeyEvent.KEYCODE_DPAD_UP||code==KeyEvent.KEYCODE_DPAD_DOWN){
                recall(code==KeyEvent.KEYCODE_DPAD_UP?-1:1);return true;
            }
            if(e.isCtrlPressed()&&!input.hasSelection()&&code>=KeyEvent.KEYCODE_A&&code<=KeyEvent.KEYCODE_Z
                    &&code!=KeyEvent.KEYCODE_V&&code!=KeyEvent.KEYCODE_A&&code!=KeyEvent.KEYCODE_X){
                press(String.valueOf((char)(code-KeyEvent.KEYCODE_A+1)));return true;
            }
            if(code==KeyEvent.KEYCODE_TAB){press("\t");return true;}
        }
        return super.dispatchKeyEvent(e);
    }
    private final Runnable idle=new Runnable(){public void run(){if(hidden)disconnect();}};
    @Override protected void onStop(){
        hidden=true;
        if(isFinishing())disconnect();else main.postDelayed(idle,120000);
        super.onStop();
    }
    @Override protected void onStart(){
        super.onStart();hidden=false;main.removeCallbacks(idle);paint.run();
    }
    @Override protected void onDestroy(){
        disconnect();main.removeCallbacksAndMessages(null);
        history.clear();buffer.clear();
        super.onDestroy();
    }
}
