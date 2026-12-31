package com.henry.appmanager;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Read-only helper for the selected management channel. No AppOps history or dump. */
public final class StateReader {
    private static final String[] NAMES={"RUN_ANY_IN_BACKGROUND","RUN_IN_BACKGROUND","START_FOREGROUND","WAKE_LOCK"};

    private static List<?> packages()throws Exception{
        Object pm=Class.forName("android.app.AppGlobals").getMethod("getPackageManager").invoke(null);
        Class<?> api=Class.forName("android.content.pm.IPackageManager");
        Object slice;
        if(Build.VERSION.SDK_INT>=33){
            slice=api.getMethod("getInstalledPackages",long.class,int.class)
                    .invoke(pm,(long)PackageManager.MATCH_DISABLED_COMPONENTS,0);
        }else{
            slice=api.getMethod("getInstalledPackages",int.class,int.class)
                    .invoke(pm,PackageManager.MATCH_DISABLED_COMPONENTS,0);
        }
        return (List<?>)slice.getClass().getMethod("getList").invoke(slice);
    }

    private static final class Modes {
        final Object service;
        final Method uidOps,listOps,op,mode;
        final int[] codes=new int[NAMES.length];
        Modes()throws Exception{
            Object binder=Class.forName("android.os.ServiceManager").getMethod("getService",String.class).invoke(null,"appops");
            String api="com.android.internal.app.IAppOpsService";
            service=Class.forName(api+"$Stub").getMethod("asInterface",android.os.IBinder.class).invoke(null,binder);
            uidOps=Class.forName(api).getMethod("getUidOps",int.class,int[].class);
            Class<?> manager=Class.forName("android.app.AppOpsManager");
            for(int i=0;i<codes.length;i++)codes[i]=manager.getField("OP_"+NAMES[i]).getInt(null);
            listOps=Class.forName(manager.getName()+"$PackageOps").getMethod("getOps");
            Class<?> entry=Class.forName(manager.getName()+"$OpEntry");
            op=entry.getMethod("getOp");
            mode=entry.getMethod("getMode");
        }
        void collect(StringBuilder out,int uid,String pkg)throws Exception{
            List<?> rows=(List<?>)uidOps.invoke(service,uid,codes);
            if(rows==null)return;
            for(Object row:rows)for(Object item:(List<?>)listOps.invoke(row)){
                int value=(Integer)mode.invoke(item);
                if(value!=1&&value!=2)continue;
                int code=(Integer)op.invoke(item);
                for(int i=0;i<codes.length;i++)if(code==codes[i])
                    out.append("pkg/").append(pkg).append(": ").append(NAMES[i]).append(":\n");
            }
        }
    }

    public static void main(String[] args){
        int user=android.os.Process.myUid();
        if(user!=0&&user!=2000)return;
        try{
            boolean scan=Build.VERSION.SDK_INT>=29&&args.length==1&&"all".equals(args[0]);
            Map<Integer,String> owners=new HashMap<>();
            StringBuilder out=new StringBuilder();
            int count=0;
            for(Object item:packages()){
                PackageInfo pi=(PackageInfo)item;
                ApplicationInfo ai=pi.applicationInfo;
                if(ai==null||ai.uid<0||ai.uid>=100000||pi.packageName==null)continue;
                count++;
                if((ai.flags&ApplicationInfo.FLAG_SUSPENDED)!=0)out.append("s/").append(pi.packageName).append('\n');
                if(scan&&ai.uid>=10000&&ai.uid<=19999)
                    owners.put(ai.uid,pi.sharedUserId==null&&!owners.containsKey(ai.uid)?pi.packageName:null);
            }
            boolean complete=!scan;
            if(scan){
                int mark=out.length();
                try{
                    Modes m=new Modes();
                    for(Map.Entry<Integer,String> e:owners.entrySet())if(e.getValue()!=null)
                        m.collect(out,e.getKey(),e.getValue());
                    complete=true;
                }catch(Throwable unavailable){out.setLength(mark);}
            }
            System.out.print("@MINE "+count+" "+(complete?1:0)+"\n"+out+"@DONE\n");
        }catch(Throwable unavailable){System.out.println("@UNAVAILABLE");}
    }
}
