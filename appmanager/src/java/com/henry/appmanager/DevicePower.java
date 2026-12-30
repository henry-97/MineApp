package com.henry.appmanager;

import android.content.Context;
import android.os.BatteryManager;
import android.os.Build;
import android.os.PowerManager;

final class DevicePower {
    // A missing screen reading must not trigger cleanup or re-archiving.
    static boolean interactive(Context ctx) {
        try {
            PowerManager pm=ctx.getSystemService(PowerManager.class);
            return pm==null||pm.isInteractive();
        } catch (RuntimeException unavailable) { return true; }
    }

    static boolean canRaisePerformance(Context ctx) {
        try {
            PowerManager pm=ctx.getSystemService(PowerManager.class);
            BatteryManager bm=ctx.getSystemService(BatteryManager.class);
            int pct=bm==null?-1:bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
            return pct>20&&pct<=100&&pm!=null&&
                    (Build.VERSION.SDK_INT<29||pm.getCurrentThermalStatus()==PowerManager.THERMAL_STATUS_NONE);
        } catch (RuntimeException unavailable) { return false; }
    }

    private DevicePower() {}
}
