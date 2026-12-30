package com.henry.appmanager;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Pattern;

/** MIUI reads a comma followed by one space. Reject malformed values before a replacement. */
final class Millet {
    private static final Pattern NAME=Pattern.compile("[A-Za-z0-9_][A-Za-z0-9_.]*");

    static Set<String> parse(String csv) {
        Set<String> result=new LinkedHashSet<>();
        if(csv==null||"null".equals(csv.trim()))return result;
        for(String part:csv.split(",")){
            String name=part.trim();
            if(name.isEmpty())continue;
            if(!NAME.matcher(name).matches())throw new IllegalArgumentException("invalid package list");
            result.add(name);
        }
        return result;
    }

    static String format(Set<String> names) {
        StringBuilder s=new StringBuilder();
        for(String name:names){
            if(s.length()>0)s.append(", ");
            s.append(name);
        }
        return s.toString();
    }
    private Millet() {}
}
