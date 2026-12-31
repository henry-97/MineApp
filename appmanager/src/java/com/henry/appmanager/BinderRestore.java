package com.henry.appmanager;

import android.os.IBinder;
import android.content.pm.PackageManager;
import java.lang.reflect.Method;
import java.lang.reflect.InvocationTargetException;

/** Only re-enable a package in the owner user. No service, exported component or privilege changes. */
public final class BinderRestore {
    private BinderRestore() {}
    static final String UNAVAILABLE="MR_UNAVAILABLE";
    static final String DENIED="MR_DENIED";
    static final String UNKNOWN="MR_UNKNOWN";

    // UNAVAILABLE is reserved for failures before the write. Do not replay an uncertain write.
    static String enable(String pkg,IBinder remote,int uid) {
        if(!RestrictionPolicy.archiveCandidate(pkg) || (uid!=2000 && uid!=0))return DENIED;
        String detail=" uid="+uid+" user=0";
        boolean sent=false;
        try {
            Object pm=remote==null
                    ?Class.forName("android.app.AppGlobals").getMethod("getPackageManager").invoke(null)
                    :Class.forName("android.content.pm.IPackageManager$Stub")
                        .getMethod("asInterface",IBinder.class).invoke(null,remote);
            if(pm==null)return UNAVAILABLE;
            Class<?> api=Class.forName("android.content.pm.IPackageManager");
            Method read=api.getMethod("getApplicationEnabledSetting",String.class,int.class);
            int old=(Integer)read.invoke(pm,pkg,0);
            detail+=" before="+old;
            if(old==PackageManager.COMPONENT_ENABLED_STATE_ENABLED)return "MR_READY"+detail;
            Method write=api.getMethod("setApplicationEnabledSetting",String.class,int.class,
                    int.class,int.class,String.class);
            String caller=BuildCfg.IS_MULTI?"com.henry.appmanager.multi":"com.henry.appmanager";
            sent=true;
            write.invoke(pm,pkg,PackageManager.COMPONENT_ENABLED_STATE_ENABLED,0,0,caller);
            return "MR_RETURNED"+detail+" after="+read.invoke(pm,pkg,0);
        } catch (Throwable t) {
            Throwable cause=t instanceof InvocationTargetException?t.getCause():t;
            if(cause instanceof SecurityException)return DENIED+detail;
            if(!sent || t instanceof IllegalAccessException)return UNAVAILABLE;
            return UNKNOWN+detail;
        }
    }

    public static void main(String[] args) {
        String status=args!=null && args.length==1?enable(args[0],null,android.os.Process.myUid()):DENIED;
        System.out.println(status);
        System.out.flush();
        System.exit(0);
    }
}
