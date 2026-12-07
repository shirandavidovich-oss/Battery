package com.shiran.battery;

import org.json.JSONObject;

/**
 * What the backup button changes, and the body that goes back to Sunsynk.
 * Pure logic over JSON, no network and no screen: tests/LogicTest.java runs it on a computer.
 */
public final class SettingsBody {
    private SettingsBody() {}

    /** The System Mode fields the set call takes (as openHAB's Sunsynk binding sends them). */
    public static final String[] FIELDS = {
        "safetyType", "battMode", "solarSell", "pvMaxLimit", "energyMode", "peakAndVallery", "sysWorkMode",
        "sellTime1", "sellTime2", "sellTime3", "sellTime4", "sellTime5", "sellTime6",
        "sellTime1Pac", "sellTime2Pac", "sellTime3Pac", "sellTime4Pac", "sellTime5Pac", "sellTime6Pac",
        "cap1", "cap2", "cap3", "cap4", "cap5", "cap6",
        "sellTime1Volt", "sellTime2Volt", "sellTime3Volt", "sellTime4Volt", "sellTime5Volt", "sellTime6Volt",
        "zeroExportPower", "solarMaxSellPower",
        "mondayOn", "tuesdayOn", "wednesdayOn", "thursdayOn", "fridayOn", "saturdayOn", "sundayOn",
        "time1on", "time2on", "time3on", "time4on", "time5on", "time6on",
        "genTime1on", "genTime2on", "genTime3on", "genTime4on", "genTime5on", "genTime6on",
    };

    /** What the button changes, and what "back to normal" puts back. */
    public static final String[] CHANGED = {
        "cap1", "cap2", "cap3", "cap4", "cap5", "cap6",
        "time1on", "time2on", "time3on", "time4on", "time5on", "time6on",
        "peakAndVallery",   // the "Time of Use" switch: the timers do nothing while it is off
    };

    public static JSONObject build(String sn, JSONObject settings) {
        JSONObject body = new JSONObject();
        try {
            body.put("sn", sn);
            for (String f : FIELDS) {
                if (settings.has(f) && !settings.isNull(f)) body.put(f, settings.get(f));
            }
        } catch (Exception ignored) {}
        return body;
    }

    /** The values the button is about to change, kept so "back to normal" can put them back exactly. */
    public static JSONObject snapshot(JSONObject settings) {
        JSONObject snap = new JSONObject();
        try {
            for (String f : CHANGED) if (settings.has(f)) snap.put(f, settings.get(f));
        } catch (Exception ignored) {}
        return snap;
    }

    /** Every time slot: keep the battery at `target`% and allow charging from the grid to get there. */
    public static JSONObject backup(JSONObject settings, int target) {
        JSONObject s = copy(settings);
        try {
            for (int i = 1; i <= 6; i++) {
                s.put("cap" + i, target);
                s.put("time" + i + "on", true);
            }
            if (s.has("peakAndVallery") && !isTrue(s.opt("peakAndVallery"))) s.put("peakAndVallery", 1);
        } catch (Exception ignored) {}
        return s;
    }

    /** Puts the remembered values back. */
    public static JSONObject restore(JSONObject settings, JSONObject snap) {
        JSONObject s = copy(settings);
        try {
            for (String f : CHANGED) if (snap.has(f)) s.put(f, snap.get(f));
        } catch (Exception ignored) {}
        return s;
    }

    /** No remembered values (e.g. the app was reinstalled while backup was on): a 25% floor in every slot. */
    public static JSONObject fallbackNormal(JSONObject settings) {
        JSONObject s = copy(settings);
        try {
            for (int i = 1; i <= 6; i++) s.put("cap" + i, 25);
        } catch (Exception ignored) {}
        return s;
    }

    /** True when every slot holds at least `target`% with grid charging on. */
    public static boolean isBackup(JSONObject settings, int target) {
        for (int i = 1; i <= 6; i++) {
            if (settings.optInt("cap" + i, -1) < target) return false;
            if (!isTrue(settings.opt("time" + i + "on"))) return false;
        }
        return true;
    }

    /** The lowest target over all slots, -1 when unknown. */
    public static int lowestCap(JSONObject settings) {
        int low = Integer.MAX_VALUE;
        for (int i = 1; i <= 6; i++) {
            int c = settings.optInt("cap" + i, -1);
            if (c < 0) return -1;
            low = Math.min(low, c);
        }
        return low;
    }

    /** Sunsynk sends these as true / "true" / 1, depending on the field and the day. */
    public static boolean isTrue(Object v) {
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof Number) return ((Number) v).intValue() != 0;
        if (v instanceof String) return "true".equalsIgnoreCase((String) v) || "1".equals(v);
        return false;
    }

    static JSONObject copy(JSONObject o) {
        try { return new JSONObject(o.toString()); } catch (Exception e) { return new JSONObject(); }
    }
}
