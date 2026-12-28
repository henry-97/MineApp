package com.henry.appmanager;

/** Presentation units for 2S packs. Always consume unscaled sensor samples.
 * Modes are 0=automatic, 1=raw, 2=convert. Charge and power are independent. */
final class BatteryScale {
    private BatteryScale() {}
    // https://m.vivo.com.cn/vivo/param/iqooz8 (2500 mAh at 7.78 V)
    // https://www.vivo.com.cn/vivo/param/iqooneo9sproplus (2750 mAh at 7.82 V)
    // https://www.vivo.com.cn/vivo/param/iqooneo5 (2200 mAh at 7.74 V, equivalent to 4400 mAh)
    static int typical(String maker, String model) {
        if (!"vivo".equalsIgnoreCase(maker) && !"iqoo".equalsIgnoreCase(maker)) return 0;
        if ("V2055A".equalsIgnoreCase(model)) return 4400;
        if ("V2314A".equalsIgnoreCase(model)) return 5000;
        if ("V2403A".equalsIgnoreCase(model)) return 5500;
        return 0;
    }

    static int device() {
        return typical(android.os.Build.MANUFACTURER, android.os.Build.MODEL);
    }

    // Use the vendor's equivalent design for detection even with a custom denominator.
    // Only infer from a real design value. Historical high and last must both be plausible.
    static boolean inferred(int design, int last, int max) {
        return design > 0 && last > 0 && max >= last && 100L * max <= 49L * design;
    }

    static int autoReference(int profile, int design, int last, int max, boolean estimated) {
        if (profile > 0) return profile;
        return !estimated && inferred(design, last, max) ? design : 0;
    }
    static int capacity(int mode, int typical, int design, int last, int max) {
        if (last <= 0 || mode == 1) return 1;
        if (mode == 0 && typical <= 0) return inferred(design, last, max) ? 2 : 1;
        int ref = typical > 0 ? typical : design;
        if (ref <= 0 || last * 2L > ref * 1.10) return 1;
        if (mode == 2) return 2;
        if (last < ref * 0.25 || max > ref * 0.55) return 1;
        return 2;
    }

    // Detect an already equivalent coulomb counter, independent of the learned FCC.
    // Near empty the gauge/percentage ratio is unreliable. Never derive health from it.
    static boolean equivalentCounter(int ref, int level, int counterUah) {
        return ref > 0 && level >= 20 && level <= 100 && counterUah > 0
                && counterUah >= 6.5 * level * ref;
    }

    static int voltage(int mode, int typical, int mv, boolean equivalentCounter, int learned) {
        if (mv < 2800 || mv > 4700 || mode == 1) return 1;
        if (mode == 2) return 2;
        if (typical <= 0 || equivalentCounter || learned > typical * 0.55) return 1;
        return 2;
    }

    static double watts(double ma, int mv) {
        return mv > 0 && ma > 0 ? Math.round(ma * mv / 10000.0) / 100.0 : 0.0;
    }

    static int percent(int base, int design) {
        if (design <= 0 || base <= 0) return 0;
        return (int) Math.round(base * 100.0 / design);
    }

    // Legacy preferences used unscaled mAh. Only reuse a baseline with matching units.
    static boolean reuse(String oldKey, String key, int typical, int factor) {
        return key.equals(oldKey) || (oldKey.isEmpty() && typical == 0 && factor == 1);
    }
}
