package com.moustafa.finder;

/** Pure RSSI math, no Android dependencies so it can be tested on a PC. */
final class Signal {
    static final int FAR = -95;
    static final int NEAR = -45;

    /** Exponential moving average; reacts in about a second without jittering. */
    static double smooth(double previous, int sample) {
        return previous + 0.3 * (sample - previous);
    }

    /** 0 = far, 100 = right next to the device. */
    static int percent(double rssi) {
        double p = (rssi - FAR) * 100.0 / (NEAR - FAR);
        return (int) Math.round(Math.max(0, Math.min(100, p)));
    }

    /** ARGB color: blue (cold) through purple to red (hot). */
    static int color(int percent) {
        int red = 30 + (229 - 30) * percent / 100;
        int green = 100 + (52 - 100) * percent / 100;
        int blue = 230 + (43 - 230) * percent / 100;
        return 0xFF000000 | (red << 16) | (green << 8) | blue;
    }

    /** Gap between beeps: 1500 ms when far, 120 ms when very close. */
    static long beepInterval(int percent) {
        return 1500 - (1500 - 120) * percent / 100;
    }

    static String label(int percent) {
        if (percent >= 85) return "نار! جنبك 🔥";
        if (percent >= 65) return "سخن";
        if (percent >= 45) return "دافي";
        if (percent >= 25) return "برد";
        return "تلج ❄";
    }

    /** True if release tag (like "v1.2") is newer than the installed version (like "1.1"). */
    static boolean isNewer(String tag, String current) {
        int[] a = parse(tag);
        int[] b = parse(current);
        for (int i = 0; i < 3; i++) {
            if (a[i] != b[i]) return a[i] > b[i];
        }
        return false;
    }

    private static int[] parse(String version) {
        int[] out = new int[3];
        String[] parts = version.replaceAll("[^0-9.]", "").split("\\.");
        for (int i = 0; i < parts.length && i < 3; i++) {
            if (!parts[i].isEmpty()) out[i] = Integer.parseInt(parts[i]);
        }
        return out;
    }
}
