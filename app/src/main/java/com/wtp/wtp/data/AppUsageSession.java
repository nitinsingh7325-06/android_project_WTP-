package com.wtp.wtp.data;

import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Represents a tracked foreground application session or usage summary entry
 * captured via Android UsageStatsManager.
 */
public final class AppUsageSession {

    public final String packageName;
    public final String appName;
    public final long startedAtMs;
    public final long endedAtMs;
    public final long durationMs;

    public AppUsageSession(
            String packageName,
            String appName,
            long startedAtMs,
            long endedAtMs,
            long durationMs
    ) {
        this.packageName = packageName == null ? "" : packageName;
        this.appName = (appName == null || appName.isEmpty()) ? this.packageName : appName;
        this.startedAtMs = startedAtMs;
        this.endedAtMs = endedAtMs;
        this.durationMs = Math.max(0L, durationMs);
    }

    public String getFormattedDate() {
        long ts = startedAtMs > 0L ? startedAtMs : endedAtMs;
        if (ts <= 0L) {
            return "";
        }
        return new SimpleDateFormat("MMM dd, yyyy", Locale.getDefault()).format(new Date(ts));
    }

    public String getFormattedStartTime() {
        if (startedAtMs <= 0L) {
            return "";
        }
        return new SimpleDateFormat("hh:mm:ss a", Locale.getDefault()).format(new Date(startedAtMs));
    }

    public String getFormattedEndTime() {
        if (endedAtMs <= 0L) {
            return "";
        }
        return new SimpleDateFormat("hh:mm:ss a", Locale.getDefault()).format(new Date(endedAtMs));
    }

    public String getFormattedTimeRange() {
        String start = getFormattedStartTime();
        String end = getFormattedEndTime();
        if (start.isEmpty()) {
            return end;
        }
        if (end.isEmpty() || start.equals(end)) {
            return start;
        }
        return start + " – " + end;
    }

    public String getFormattedDuration() {
        return formatDuration(durationMs);
    }

    public static String formatDuration(long ms) {
        if (ms < 1000L) {
            return "< 1s";
        }
        long totalSec = ms / 1000L;
        long hours = totalSec / 3600L;
        long mins = (totalSec % 3600L) / 60L;
        long secs = totalSec % 60L;
        if (hours > 0L) {
            return String.format(Locale.US, "%dh %02dm", hours, mins);
        }
        if (mins > 0L) {
            return String.format(Locale.US, "%dm %02ds", mins, secs);
        }
        return String.format(Locale.US, "%ds", secs);
    }

    public JSONObject toJson() throws JSONException {
        JSONObject obj = new JSONObject();
        obj.put("packageName", packageName);
        obj.put("appName", appName);
        obj.put("startedAtMs", startedAtMs);
        obj.put("endedAtMs", endedAtMs);
        obj.put("durationMs", durationMs);
        return obj;
    }

    public static AppUsageSession fromJson(JSONObject obj) {
        if (obj == null) {
            return null;
        }
        String pkg = obj.optString("packageName", "");
        if (pkg.isEmpty()) {
            return null;
        }
        return new AppUsageSession(
                pkg,
                obj.optString("appName", pkg),
                obj.optLong("startedAtMs", 0L),
                obj.optLong("endedAtMs", 0L),
                obj.optLong("durationMs", 0L)
        );
    }
}
