package com.henry.appmanager;

/** A transport error cannot identify the launcher or prove that it lacks a feature. */
final class LauncherRead {
    private LauncherRead(){}
    static String packageName(String component){
        if(component==null)return null;
        String s=component.trim();
        if(!s.matches("[A-Za-z_][A-Za-z0-9_]*(?:[.][A-Za-z_][A-Za-z0-9_]*)+/[A-Za-z0-9_.$]+"))return null;
        return s.substring(0,s.indexOf('/'));
    }
    static boolean disconnected(String output){
        if(output==null)return true;
        String s=output.trim();
        return s.startsWith("ERR:")||s.startsWith("error: device")||s.startsWith("adb: error:");
    }
    static boolean valid(String xml){
        return !disconnected(xml)&&xml.contains("<hierarchy")&&xml.contains("<node")&&xml.contains("</hierarchy>");
    }
    static boolean classic(boolean connected,Boolean injection){
        return connected&&Boolean.TRUE.equals(injection);
    }
    static final class Failure extends RuntimeException {
        Failure(String reason){super(reason);}
    }
}
