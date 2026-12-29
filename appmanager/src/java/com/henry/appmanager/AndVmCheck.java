package com.henry.appmanager;

import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.widget.*;
import org.json.*;
import java.util.Locale;

/** Read-only launcher for AndVM, where starting WebView can restart the whole guest. */
final class AndVmCheck {
    private final MainActivity a;
    private final AdbService service;
    private final boolean zh="zh".equals(Locale.getDefault().getLanguage());
    private final boolean night;
    private final int ink,muted,accent,card;
    private LinearLayout content,report;
    private Button scan,approve,full,info;
    private TextView status;
    private boolean busy,closed;
    AndVmCheck(MainActivity activity,AdbService adb){
        a=activity;service=adb;night=MainActivity.isSystemNight(a);
        ink=night?0xfff5f5f4:0xff1c2625;muted=night?0xffb3bcb9:0xff53615d;
        accent=night?0xff69ddbe:0xff006b54;card=night?0xff212625:Color.WHITE;
    }
    private String t(String cn,String en){return zh?cn:en;}
    private int dp(int n){return Math.round(n*a.getResources().getDisplayMetrics().density);}
    private GradientDrawable fill(int color){
        GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(14));return d;
    }
    private void add(LinearLayout box,View view,int gap){
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.topMargin=dp(gap);box.addView(view,p);
    }
    private TextView line(LinearLayout box,String s,int size,int color,boolean bold){
        TextView v=new TextView(a);v.setText(s);v.setTextSize(size);v.setTextColor(color);
        if(bold)v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setLineSpacing(dp(2),1);add(box,v,5);return v;
    }
    private Button button(String label,boolean primary,View.OnClickListener click){
        Button b=new Button(a);b.setAllCaps(false);b.setText(label);b.setTextSize(15);
        b.setTextColor(primary?Color.WHITE:accent);b.setBackground(fill(primary?0xff006b54:card));
        b.setMinHeight(dp(48));b.setOnClickListener(click);add(content,b,10);return b;
    }
    void show(){
        ScrollView scroll=new ScrollView(a);scroll.setBackgroundColor(night?0xff131716:0xfff5f7f6);
        content=new LinearLayout(a);content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16),dp(32),dp(16),dp(38));
        scroll.addView(content,new ScrollView.LayoutParams(-1,-2));
        scroll.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener(){public android.view.WindowInsets onApplyWindowInsets(View v,android.view.WindowInsets i){
            content.setPadding(dp(16),i.getSystemWindowInsetTop()+dp(12),dp(16),i.getSystemWindowInsetBottom()+dp(18));return i;}
        });
        line(content,"Mine App   /   AndVM   ·   "+(BuildCfg.IS_MULTI?t("多通道版","Multi"):t("经典版","Classic")),13,accent,true);
        line(content,t("系统体检","System check"),24,ink,true);
        line(content,t("仅读取当前容器的状态，不执行优化。","Checks this guest only. No changes are applied."),14,muted,false);
        String mode=a.getSharedPreferences("app",0).getString("execChannel","adb");
        line(content,"adb".equals(mode)?"ADB   127.0.0.1:"+service.getPort():mode,13,muted,false);
        scan=button(t("一键体检","Run check"),true,new View.OnClickListener(){public void onClick(View v){check(false);}});
        approve=button(t("请求 ADB 授权","Request ADB approval"),false,new View.OnClickListener(){public void onClick(View v){check(true);}});
        approve.setVisibility(View.GONE);
        info=button(t("应用信息","App info"),false,new View.OnClickListener(){public void onClick(View v){
            if(busy||closed)return;
            try{a.startActivity(new android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.fromParts("package",a.getPackageName(),null)));}
            catch(android.content.ActivityNotFoundException ignored){status.setText(t("请在系统设置中检查权限。","Check permissions in Settings."));}
        }});
        info.setVisibility(View.GONE);
        status=line(content,t("使用本机规则，体检数据仅保存在本机。","Uses local rules. Results stay on this device."),14,muted,false);
        report=new LinearLayout(a);report.setOrientation(LinearLayout.VERTICAL);add(content,report,0);
        full=button(t("进入完整界面","Open full interface"),false,new View.OnClickListener(){public void onClick(View v){
            if(busy||closed)return;
            new android.app.AlertDialog.Builder(a).setTitle(t("打开完整界面？","Open full interface?"))
                .setMessage(t("部分 AndVM 图形驱动在打开 WebView 时会导致容器重启。请先保存工作。","Some AndVM graphics drivers restart the guest when opening WebView. Save your work first."))
                .setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton(android.R.string.ok,new android.content.DialogInterface.OnClickListener(){public void onClick(android.content.DialogInterface dialog,int which){closed=true;a.openFullInterface();}}).show();}
        });
        if(OriginPower.known(a)){
            final TextView state=line(content,OriginPower.display(a,zh),14,muted,false);
            button(t("系统电池设置","System battery settings"),false,new View.OnClickListener(){
                public void onClick(View v){
                    if(!busy&&!closed&&!OriginPower.open(a))state.setText(t("请手动打开设置","Open Settings manually"));
                }
            });
            state.getViewTreeObserver().addOnWindowFocusChangeListener(new android.view.ViewTreeObserver.OnWindowFocusChangeListener(){
                public void onWindowFocusChanged(boolean focus){
                    if(focus&&!closed)state.setText(OriginPower.display(a,zh));
                }
            });
        }
        a.setContentView(scroll);
    }
    private void check(boolean ask){
        if(closed||busy||!a.hasWindowFocus())return;
        final long tap=android.os.SystemClock.elapsedRealtime();
        busy=true;scan.setEnabled(false);approve.setEnabled(false);full.setEnabled(false);
        info.setVisibility(View.GONE);
        report.removeAllViews();
        status.setText(ask?t("请在系统提示中确认本次请求。","Review the Android prompt."):t("正在体检…","Checking…"));
        new Thread(new Runnable(){public void run(){
            JSONObject r=null;
            try{
                if(!ask||"ok".equals(service.requestApproval(tap)))
                    r=SystemOptimizer.call(a,service,"{\"op\":\"scan\"}").optJSONObject("report");
            }catch(Exception ignored){}
            final JSONObject result=r;
            a.runOnUiThread(new Runnable(){public void run(){
                if(closed||a.isFinishing()||a.isDestroyed())return;
                busy=false;scan.setEnabled(true);approve.setEnabled(true);full.setEnabled(true);
                if(result==null){status.setText(t("未完成，请稍后重新体检。","Check incomplete. Try again later."));return;}
                render(result);
            }});
        }},"AndVmCheck").start();
    }
    private String why(JSONObject row){
        String s=row.optString("state");
        if("unrated".equals(s))return t("档位未确认或受保护，已跳过","Unrated or protected · skipped");
        if("ready".equals(s)&&!OptimizationRules.archiveLevel(row.optString("grade")))
            return t("高风险档位 · 仅限后台，不归档","High risk · background limit only");
        if("qccPersistent".equals(s))return t("保留 · 系统常驻，解限后重启可能仍受限","Keep · persistent, limits may return after restart");
        if("observe".equals(s))return t("仅识别 · 不自动处理","Detected only · no action");
        if("ready".equals(s)&&row.optBoolean("narrow"))return t("建议仅限制后台运行","Limit background use only");
        if("suspended".equals(s))return t("已暂停 · 进程仍可能运行","Suspended · process may run");
        if("setup".equals(s))return t("首次设置尚未完成，保留","Setup incomplete · keep");
        if("ready".equals(s))return "archive".equals(row.optString("action"))?t("建议归档","Archive suggested"):t("建议限制","Limit suggested");
        if("offline".equals(s))return t("本机通道未就绪，暂未判断","Not assessed · channel unavailable");
        if("systemUid".equals(s))return t("保留 · 系统 UID","Protected · system UID");
        if("phoneUid".equals(s))return t("保留 · 电话服务 UID","Protected · phone UID");
        if("persistent".equals(s))return t("保留 · 系统常驻","Protected · persistent");
        if("sharedUid".equals(s))return t("保留 · 共享身份","Protected · shared UID");
        if("common".equals(s))return t("保留 · 常用、活跃或有桌面入口","Keep · active or launchable");
        if("archived".equals(s))return t("已停用","Disabled");
        if("existing".equals(s))return t("已有管理策略","Existing policy");
        if("unknown".equals(s))return t("状态不完整，已跳过","Skipped · incomplete state");
        if("ignored".equals(s))return t("已排除","Excluded");
        return t("保留 · 安全规则保护","Kept by safety rules");
    }
    private void render(JSONObject r){
        JSONArray items=r.optJSONArray("rows");if(items==null)return;
        int archives=0,limits=0,skipped=0;
        for(int i=0;i<items.length();i++){
            JSONObject row=items.optJSONObject(i);if(row==null)continue;
            boolean ready="ready".equals(row.optString("state"));
            if(ready){if("archive".equals(row.optString("action")))archives++;else limits++;}
            if("offline".equals(row.optString("state")))skipped++;
            LinearLayout box=new LinearLayout(a);box.setOrientation(LinearLayout.VERTICAL);box.setBackground(fill(card));
            box.setPadding(dp(12),dp(6),dp(12),dp(12));add(report,box,9);
            String label=row.optString("name"),pkg=row.optString("pkg");
            String group=row.optString("group");
            if(row.optBoolean("qdma"))label=t("高通设备管理与分析 · QCC","Qualcomm QDMA · QCC");
            else if("ads".equals(group))label+=t(" · 系统广告"," · System ads");
            else if("stats".equals(group))label+=t(" · 使用统计"," · Analytics");
            else if("chip".equals(group))label+=t(" · 芯片平台服务"," · Chipset service");
            else if("platform".equals(group))label+=t(" · 系统隐私接口"," · Privacy API");
            else if("carrier".equals(group)||"telephony".equals(group))label+=t(" · 入网与通信"," · Carrier");
            line(box,label,16,ink,true);
            if(!label.equals(pkg))line(box,pkg,12,muted,false);
            line(box,why(row),14,ready?accent:muted,true);
        }
        scan.setText(t("重新体检","Check again"));
        String issue=r.optString("issue");
        approve.setVisibility("auth".equals(issue)?View.VISIBLE:View.GONE);
        String msg=t("命中 ","Matched ")+items.length()+t("  ·  建议归档 ","  ·  Archive ")+archives+t("  ·  限制 ","  ·  Limit ")+limits;
        if(r.optBoolean("noList")){
            info.setVisibility(View.VISIBLE);
            msg+=t("\n无法读取应用列表，请检查权限后重新体检。","\nCheck app list permissions and try again.");
        }else if(r.optInt("unresolved")>0){
            msg+=t("\n有 "+r.optInt("unresolved")+" 项无法核实，已跳过。","\nSkipped "+r.optInt("unresolved")+" unverified checks.");
        }
        if("auth".equals(issue))msg+=t("\n本机 ADB 等待授权。","\nLocal ADB needs approval.");
        else if("target".equals(issue))msg+=t("\n通道目标与容器不符，已停止。","\nWrong target. Check stopped.");
        else if("port".equals(issue))msg+=t("\n容器内端口未连接，请先建立本机转发。","\nSet up a local bridge to this guest.");
        else if("timeout".equals(issue))msg+=t("\n本机通道响应超时。","\nLocal connection timed out.");
        else if(skipped>0)msg+=t("\n本机通道未能读取状态。","\nLocal status unavailable.");
        status.setText(msg);
    }
}
