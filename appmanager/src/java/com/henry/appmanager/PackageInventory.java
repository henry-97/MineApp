package com.henry.appmanager;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/** Only a verified user-0 package list is shared. Never cache a decision or a permission. */
final class PackageInventory {
    static final long MAX_AGE_MS=45000;
    private long generation;
    private Set<String> home;
    private String route;
    private long at;

    synchronized long generation(){return generation;}
    synchronized void clear(){generation++;home=null;}
    synchronized void publish(long start,String key,Set<String> names,long now){
        if(start!=generation)return;
        home=Collections.unmodifiableSet(new HashSet<>(names));
        route=key;
        at=now;
    }
    synchronized Set<String> recent(String key,long now){
        return home!=null&&route.equals(key)&&now>=at&&now-at<MAX_AGE_MS?home:null;
    }
    static boolean usable(Set<String> names,String self){
        return names.contains("android")&&names.contains(self);
    }

    // Without a trusted snapshot, exact queries can still recover individual rules.
    static final class Coverage {
        final boolean verified;
        final Set<String> names;
        final int listed;
        int missing, recovered;
        Coverage(boolean trusted,Set<String> input){
            verified=trusted;
            names=new HashSet<>(input);
            listed=names.size();
        }
        boolean query(String p){return !verified||names.contains(p);}
        void found(String p){if(names.add(p))recovered++;}
        void unavailable(String p,boolean denied){
            if(denied||names.contains(p))missing++;
        }
        boolean partialCount(){return !verified&&(listed<=1||recovered>0||missing>0);}
        boolean empty(){return !verified&&listed<=1&&recovered==0;}
    }
}
