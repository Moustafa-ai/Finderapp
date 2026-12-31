package com.moustafa.finder;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Persists recently seen named/favorite devices in SharedPreferences. */
final class DeviceHistory {
    private static final String KEY = "history_json";
    private static final int MAX_ITEMS = 80;

    static final class Entry {
        String address;
        String name;
        String maker = "";
        DeviceType type = DeviceType.UNKNOWN;
        long lastSeenEpochMs;
        double lastRssi;
    }

    private final Map<String, Entry> entries = new LinkedHashMap<>();

    void load(SharedPreferences prefs) {
        entries.clear();
        String raw = prefs.getString(KEY, "");
        if (raw.isEmpty()) return;
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Entry e = new Entry();
                e.address = o.optString("a", "");
                if (e.address.isEmpty()) continue;
                e.name = o.optString("n", null);
                e.maker = o.optString("m", "");
                try {
                    e.type = DeviceType.valueOf(o.optString("t", "UNKNOWN"));
                } catch (IllegalArgumentException ignored) {
                    e.type = DeviceType.UNKNOWN;
                }
                e.lastSeenEpochMs = o.optLong("s", 0L);
                e.lastRssi = o.optDouble("r", -90.0);
                entries.put(e.address, e);
            }
        } catch (Exception ignored) {
            // ignore corrupted history
        }
    }

    void put(String address, String name, String maker, DeviceType type, long epochMs, double rssi) {
        Entry e = entries.get(address);
        if (e == null) {
            e = new Entry();
            e.address = address;
            entries.put(address, e);
        }
        if (name != null && !name.isEmpty()) e.name = name;
        if (maker != null && !maker.isEmpty()) e.maker = maker;
        if (type != null && type != DeviceType.UNKNOWN) e.type = type;
        e.lastSeenEpochMs = epochMs;
        e.lastRssi = rssi;
    }

    void save(SharedPreferences prefs) {
        List<Entry> list = all();
        if (list.size() > MAX_ITEMS) list = list.subList(0, MAX_ITEMS);
        JSONArray arr = new JSONArray();
        try {
            for (Entry e : list) {
                JSONObject o = new JSONObject();
                o.put("a", e.address);
                if (e.name != null) o.put("n", e.name);
                if (!e.maker.isEmpty()) o.put("m", e.maker);
                o.put("t", e.type.name());
                o.put("s", e.lastSeenEpochMs);
                o.put("r", e.lastRssi);
                arr.put(o);
            }
            prefs.edit().putString(KEY, arr.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    List<Entry> all() {
        List<Entry> list = new ArrayList<>(entries.values());
        Collections.sort(list, new Comparator<Entry>() {
            @Override
            public int compare(Entry a, Entry b) {
                return Long.compare(b.lastSeenEpochMs, a.lastSeenEpochMs);
            }
        });
        return list;
    }

    static String agoLabel(long epochMs) {
        long diffSec = Math.max(0, (System.currentTimeMillis() - epochMs) / 1000L);
        if (diffSec < 10) return "الآن";
        if (diffSec < 60) return "منذ " + diffSec + " ث";
        long min = diffSec / 60;
        if (min < 60) return "منذ " + min + " د";
        long hrs = min / 60;
        if (hrs < 24) return "منذ " + hrs + " س";
        long days = hrs / 24;
        return "منذ " + days + " ي";
    }
}
