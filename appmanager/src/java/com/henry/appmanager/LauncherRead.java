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
    /** Folder names may carry MIUI notification badges; keep non-MIUI placeholders intact. */
    static String folderName(String desc) {
        if (desc == null) return "";
        String s = desc.trim();
        if (s.toLowerCase(java.util.Locale.ROOT).startsWith("folder:")) return s;
        int cut = -1;
        for (int i = 1; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\uFF0C' || c == ',' || c == '\uFF1A' || c == ':') {
                cut = i;
                break;
            }
        }
        return cut > 0 ? s.substring(0, cut).trim() : s;
    }
    /**
     * A large folder exposes its app icons as directly clickable children.
     * Such a folder must not be opened by tapping its geometric center.
     */
    static boolean inlineChild(int[] folder, int[] child, String label,
                               String folderName, java.util.Set<String> installed) {
        if (folder == null || child == null || folder.length < 4 || child.length < 4) return false;
        int fw = folder[2] - folder[0], fh = folder[3] - folder[1];
        int cw = child[2] - child[0], ch = child[3] - child[1];
        if (fw <= 0 || fh <= 0 || cw <= 0 || ch <= 0) return false;
        if (child[0] < folder[0] || child[1] < folder[1]
                || child[2] > folder[2] || child[3] > folder[3]) return false;
        if (child[0] == folder[0] && child[1] == folder[1]
                && child[2] == folder[2] && child[3] == folder[3]) return false;
        if (cw * 100 < fw * 18 || ch * 100 < fh * 15) return false;
        if (label == null) return false;
        String s = label.trim();
        if (s.isEmpty() || s.equals(folderName)) return false;
        if (installed != null && !installed.isEmpty() && !installed.contains(s)) return false;
        return true;
    }
    /**
     * Some MIUI launchers keep a folder-like node in the accessibility tree after
     * opening a folder, so a simple folder-count drop is not sufficient evidence.
     * Prefer visible app-node changes and folder tile geometry; only use a
     * disappeared pager as corroboration when the page itself did not move.
     */
    static boolean folderViewOpened(int pageFolders, int afterFolders,
                                    boolean sameTileVisible, int newVisibleApps,
                                    boolean pagerMoved, boolean pagerGone) {
        if (afterFolders < pageFolders) return true;
        if (pagerMoved) return false;
        if (newVisibleApps > 0) return true;
        return !sameTileVisible && pagerGone;
    }
    /** A launcher may number screens in reverse. Learn direction from an actual one-page transition. */
    static final class Direction {
        int sign;
        boolean left(int current,int wanted,boolean miui){
            if(sign!=0)return (wanted>current)==(sign>0);
            return miui||wanted>current;
        }
        boolean observe(int from,int to,int total,boolean left){
            if(from<1||to<1||to>total||from>total||Math.abs(from-to)!=1)return false;
            int measured=((to>from)==left)?1:-1;
            if(sign!=0&&measured!=sign)return false;
            sign=measured;
            return true;
        }
    }
    static final class Failure extends RuntimeException {
        Failure(String reason){super(reason);}
    }
}
