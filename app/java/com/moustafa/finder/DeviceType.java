package com.moustafa.finder;

import java.util.Locale;
import java.util.regex.Pattern;

/** Guesses what kind of device is advertising. Pure Java so it can be tested on a PC. */
enum DeviceType {
    WATCH("ساعة"), PHONE("موبايل"), COMPUTER("كمبيوتر"), AUDIO("سماعة"),
    TV("شاشة"), INPUT("ماوس / كيبورد"), UNKNOWN("جهاز بلوتوث");

    final String label;

    DeviceType(String label) {
        this.label = label;
    }

    private static Pattern words(String regex) {
        return Pattern.compile(regex);
    }

    // order matters: "Galaxy Watch" and "Galaxy Buds" are not phones
    private static final Pattern WATCH_NAME =
            words("watch|\\bband\\b|amazfit|mi band|smart band|fitbit|garmin|\\bgt ?[2-6]\\b|mibro|haylou");
    private static final Pattern AUDIO_NAME =
            words("buds|airpods|headphone|headset|earphone|speaker|soundbar|\\bjbl\\b|\\bw[hf]-|\\btws\\b|soundcore|anker|bose|jabra|beats|sony");
    private static final Pattern TV_NAME = words("\\btv\\b|bravia|chromecast|fire ?tv|apple ?tv");
    private static final Pattern INPUT_NAME = words("mouse|keyboard|\\bmx (master|keys|anywhere)|keychron");
    private static final Pattern COMPUTER_NAME =
            words("laptop|desktop|macbook|imac|thinkpad|\\bpc\\b|surface|lenovo|dell|\\bhp\\b|asus");
    private static final Pattern PHONE_NAME =
            words("phone|redmi|\\bpoco\\b|\\bpixel\\b|galaxy [sazm]\\d|\\boppo\\b|realme|oneplus|vivo|honor");

    /**
     * @param name       advertised name, may be null
     * @param appearance BLE "appearance" value, or -1 if not advertised
     * @param deviceClass classic Bluetooth device class, or 0
     * @param services   advertised service UUIDs in lower case, space separated
     */
    static DeviceType guess(String name, int appearance, int deviceClass, String services) {
        // what the device declares about itself comes first
        if (appearance > 0) {
            int category = appearance >> 6;
            if (category == 1) return PHONE;
            if (category == 2) return COMPUTER;
            if (category == 3 || category == 13 || category == 17) return WATCH;
            if (category == 5) return TV;
            if (category == 15) return INPUT;
            if (category == 33 || category == 37) return AUDIO;
        }
        int major = deviceClass & 0x1F00;
        if (major == 0x0100) return COMPUTER;
        if (major == 0x0200) return PHONE;
        if ((deviceClass & 0x1FFC) == 0x043C) return TV;
        if (major == 0x0400) return AUDIO;
        if (major == 0x0500) return INPUT;
        if (major == 0x0700) return WATCH;

        if (name != null) {
            String n = name.toLowerCase(Locale.US);
            if (WATCH_NAME.matcher(n).find()) return WATCH;
            if (AUDIO_NAME.matcher(n).find()) return AUDIO;
            if (TV_NAME.matcher(n).find()) return TV;
            if (INPUT_NAME.matcher(n).find()) return INPUT;
            if (COMPUTER_NAME.matcher(n).find()) return COMPUTER;
            if (PHONE_NAME.matcher(n).find()) return PHONE;
        }
        // standard services: heart rate / human interface device
        if (services.contains("0000180d-")) return WATCH;
        if (services.contains("00001812-")) return INPUT;
        return UNKNOWN;
    }
}
