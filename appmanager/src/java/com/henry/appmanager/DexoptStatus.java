package com.henry.appmanager;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Parse one dumpsys section or a filtered device dump using the same ABI rule. */
final class DexoptStatus {
    private DexoptStatus() {}
    private static final java.util.regex.Pattern PACKAGE=java.util.regex.Pattern.compile("[a-zA-Z][a-zA-Z0-9_.]*");

    static boolean speed(String status) { return "speed".equals(status); }

    static String one(String dump, String pkg) {
        if (dump == null) return "";
        int start = dump.indexOf("Dexopt state:");
        if (start < 0) return "";
        String value = parse(dump.substring(start), pkg).get(pkg);
        return value == null ? "" : value;
    }

    static Map<String,String> all(String dump) {
        if (dump == null || dump.startsWith("ERR:")) return null;
        Map<String,String> result = parse(dump, null);
        return result.isEmpty() ? null : result;
    }

    private static Map<String,String> parse(String dump, String single) {
        Map<String,String> result = new HashMap<>();
        Set<String> primary = new HashSet<>();
        String pkg = single;
        for (String line : dump.split("\n")) {
            String t = line.trim();
            if (t.startsWith("[") && t.endsWith("]") && t.indexOf(' ') < 0 && t.indexOf('=') < 0) {
                String name = t.substring(1, t.length()-1);
                pkg=PACKAGE.matcher(name).matches()?name:null;
                continue;
            }
            if (pkg == null || (single != null && !single.equals(pkg))) continue;
            int i = t.indexOf("[status=");
            if (i < 0) continue;
            int end = t.indexOf(']', i+8);
            if (end < 0) continue;
            String value = t.substring(i+8,end).trim();
            if (value.isEmpty() || "unknown".equalsIgnoreCase(value)) continue;
            // First explicit primary wins, otherwise keep the first usable ABI.
            if (t.contains("[primary-abi]") ? primary.add(pkg) : !result.containsKey(pkg))
                result.put(pkg,value);
        }
        return result;
    }
}
