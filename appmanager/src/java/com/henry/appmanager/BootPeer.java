package com.henry.appmanager;

import android.content.*;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;

/** Only a same-signed sibling may read the single per-boot reservation bit. */
public final class BootPeer extends ContentProvider {
    private static final String CLASSIC="com.henry.appmanager", MULTI=CLASSIC+".multi";
    private static String other(Context c){return MULTI.equals(c.getPackageName())?CLASSIC:MULTI;}
    @Override public boolean onCreate(){
        try{WifiAdbGate.migrate(getContext().getSharedPreferences("app",0));}
        catch(RuntimeException unavailable){android.util.Log.w("AdbAutoRecover","legacy preference unavailable");}
        return true;
    }
    @Override public Bundle call(String method,String arg,Bundle extras){
        Context app=getContext();
        if(!"claimed".equals(method)||Binder.getCallingUid()/100000!=android.os.Process.myUid()/100000
                ||!other(app).equals(getCallingPackage())
                ||app.getPackageManager().checkSignatures(Binder.getCallingUid(),android.os.Process.myUid())!=PackageManager.SIGNATURE_MATCH)
            throw new SecurityException();
        Bundle b=new Bundle();
        b.putBoolean("held",WifiAdbGate.persisted(app));
        return b;
    }
    private static boolean claimed(Context app){
        String peer=other(app), authority=peer+".bootgate";
        PackageManager pm=app.getPackageManager();
        android.content.pm.ProviderInfo info=pm.resolveContentProvider(authority,0);
        if(info==null||!peer.equals(info.packageName)
                ||pm.checkSignatures(app.getPackageName(),peer)!=PackageManager.SIGNATURE_MATCH)return false;
        Bundle b=app.getContentResolver().call(Uri.parse("content://"+authority),"claimed",null,null);
        return b==null||b.getBoolean("held",true);
    }
    static boolean reserve(Context app,SharedPreferences sp,String key,int boot,boolean manual){
        // Serialize just the check and commit, including the Shizuku entry point.
        // No listening endpoint. Never hold a preference lock across a Binder call.
        try(LocalSocket lock=new LocalSocket()){
            lock.bind(new LocalSocketAddress(CLASSIC+".claim."+android.os.Process.myUserHandle().hashCode()));
            boolean peer=!manual&&claimed(app);
            boolean saved=sp.edit().putInt(key,boot).commit();
            return !peer&&saved;
        }catch(Exception unavailable){
            android.util.Log.w("AdbAutoRecover","reservation unavailable "+unavailable.getClass().getSimpleName());
            return manual&&sp.edit().putInt(key,boot).commit();
        }
    }
    @Override public Cursor query(Uri u,String[] p,String s,String[] a,String o){return null;}
    @Override public Uri insert(Uri u,ContentValues v){return null;}
    @Override public String getType(Uri u){return null;}
    @Override public int update(Uri u,ContentValues v,String s,String[] a){return 0;}
    @Override public int delete(Uri u,String s,String[] a){return 0;}
}
