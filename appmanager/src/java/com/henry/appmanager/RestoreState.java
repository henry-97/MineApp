package com.henry.appmanager;

import java.io.IOException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Selected owner package only. Unknown and missing are different states. */
final class RestoreState {
    final boolean installed, hidden, suspended;
    final int mode;
    boolean otherSuspender, shellSuspender, rootSuspender, quarantined;
    private RestoreState(String row) throws IOException {
        installed=flag(row,"installed");
        hidden=flag(row,"hidden");
        suspended=flag(row,"suspended");
        quarantined=row.contains("quarantined=true");
        Matcher m=Pattern.compile("\\benabled=([0-4])\\b").matcher(row);
        if(!m.find())throw new IOException("unknown enabled state");
        mode=Integer.parseInt(m.group(1));
    }
    private static boolean flag(String row,String key)throws IOException{
        Matcher m=Pattern.compile("\\b"+key+"=(true|false)\\b").matcher(row);
        if(!m.find())throw new IOException("missing owner flag");
        return "true".equals(m.group(1));
    }
    static RestoreState parse(String pkg,String raw)throws IOException{
        RestoreState item=null;
        boolean target=false;
        for(String line:raw.split("\n")){
            String row=line.trim();
            if(row.startsWith("Package [")){
                if(item!=null)break;
                target=row.startsWith("Package ["+pkg+"]");
            }else if(target && row.startsWith("User ")){
                if(item!=null)break;
                if(row.startsWith("User 0:") && row.contains("installed="))item=new RestoreState(row);
            }else if(item!=null&&item.suspended&&row.startsWith("suspendingPackage=")){
                String who=row.substring("suspendingPackage=".length()).split("\\s+")[0];
                // Android 17 uses UserPackage.toString(), e.g. <0>com.android.shell.
                if(who.startsWith("<0>"))who=who.substring(3);
                if("com.android.shell".equals(who))item.shellSuspender=true;
                else if("root".equals(who))item.rootSuspender=true;
                else item.otherSuspender=true;
                if(row.contains("quarantined=true"))item.quarantined=true;
            }
        }
        if(item==null)throw new IOException("owner state unavailable");
        return item;
    }
    boolean managedElsewhere(){return quarantined||(otherSuspender&&!shellSuspender&&!rootSuspender);}
    boolean available(){return installed&&!hidden&&!suspended&&!quarantined&&(mode==0||mode==1);}
    public String toString(){return "installed="+installed+" hidden="+hidden+" suspended="+suspended+" mode="+mode+
        " shell="+shellSuspender+" root="+rootSuspender+" foreign="+otherSuspender+" quarantine="+quarantined;}
}
