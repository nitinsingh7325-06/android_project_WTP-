package com.wtp.wtp.security;

import android.Manifest;
import android.app.Activity;
import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Process;
import android.provider.Settings;
import android.text.TextUtils;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.wtp.wtp.data.AppUsageSession;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Tracks foreground application sessions (such as YouTube, Chrome, Instagram, etc.)
 * strictly within unverified activity time windows using Android's UsageStatsManager.
 */
public final class AppUsageTracker {

    public static final class RawUsageEvent {
        public final String packageName;
        @Nullable
        public final String className;
        public final long timestampMs;
        public final boolean foreground;
        public final boolean background;
        public final int eventType;

        public RawUsageEvent(String packageName, long timestampMs, boolean foreground, boolean background) {
            this(packageName, null, timestampMs, foreground, background, 0);
        }

        public RawUsageEvent(
                String packageName,
                @Nullable String className,
                long timestampMs,
                boolean foreground,
                boolean background,
                int eventType
        ) {
            this.packageName = packageName;
            this.className = className;
            this.timestampMs = timestampMs;
            this.foreground = foreground;
            this.background = background;
            this.eventType = eventType;
        }
    }

    public interface LabelResolver {
        String resolveLabel(String packageName);
    }

    private static final long MIN_SESSION_MS = 1_000L;
    private static final long SAME_APP_MERGE_GAP_MS = 2_000L;

    private AppUsageTracker() {
    }

    public static boolean hasUsageStatsPermission(Context context) {
        if (context == null) {
            return false;
        }
        Context appContext = context.getApplicationContext() != null
                ? context.getApplicationContext()
                : context;
        AppOpsManager appOps = (AppOpsManager) appContext.getSystemService(Context.APP_OPS_SERVICE);
        if (appOps == null) {
            return false;
        }
        String packageName = appContext.getPackageName();
        int mode;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            mode = appOps.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    packageName
            );
        } else {
            //noinspection deprecation
            mode = appOps.checkOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    packageName
            );
        }
        boolean hasManifestPermission = ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.PACKAGE_USAGE_STATS
        ) == PackageManager.PERMISSION_GRANTED;
        return evaluateUsageAccessMode(mode, hasManifestPermission);
    }

    /**
     * Evaluates the AppOps mode for {@link AppOpsManager#OPSTR_GET_USAGE_STATS}.
     * When mode is {@link AppOpsManager#MODE_DEFAULT}, Android falls back to the
     * {@link Manifest.permission#PACKAGE_USAGE_STATS} permission state.
     */
    public static boolean evaluateUsageAccessMode(int mode, boolean hasManifestPermission) {
        if (mode == AppOpsManager.MODE_DEFAULT) {
            return hasManifestPermission;
        }
        return mode == AppOpsManager.MODE_ALLOWED;
    }

    public static Intent buildUsageAccessSettingsIntent(Context context) {
        String packageName = context.getPackageName();
        PackageManager pm = context.getPackageManager();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Intent specific = new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS);
            specific.setData(Uri.fromParts("package", packageName, null));
            if (specific.resolveActivity(pm) != null) {
                return specific;
            }
        }
        Intent intent = new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS);
        if (intent.resolveActivity(pm) != null) {
            return intent;
        }
        return buildAppDetailsSettingsIntent(context);
    }

    public static Intent buildAppDetailsSettingsIntent(Context context) {
        Intent details = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
        details.setData(Uri.fromParts("package", context.getPackageName(), null));
        return details;
    }

    /**
     * Safely opens Android Usage Access settings, falling back gracefully if blocked by the OS or OEM.
     */
    public static boolean openUsageAccessSettingsSafely(Context context) {
        if (context == null) {
            return false;
        }
        Intent[] candidates = new Intent[]{
                buildUsageAccessSettingsIntent(context),
                new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS),
                buildAppDetailsSettingsIntent(context)
        };
        for (Intent candidate : candidates) {
            try {
                if (!(context instanceof Activity)) {
                    candidate.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                }
                if (candidate.resolveActivity(context.getPackageManager()) != null) {
                    context.startActivity(candidate);
                    return true;
                }
            } catch (ActivityNotFoundException | SecurityException ignored) {
                // Try next fallback intent.
            }
        }
        return false;
    }

    /**
     * Queries foreground app sessions strictly within the bounded [startMs, endMs] window, newest first.
     */
    public static List<AppUsageSession> queryForegroundSessions(
            Context context,
            long startMs,
            long endMs
    ) {
        if (context == null || endMs <= startMs || !hasUsageStatsPermission(context)) {
            return Collections.emptyList();
        }
        Context appContext = context.getApplicationContext() != null
                ? context.getApplicationContext()
                : context;
        UsageStatsManager usm = (UsageStatsManager) appContext.getSystemService(Context.USAGE_STATS_SERVICE);
        if (usm == null) {
            return Collections.emptyList();
        }

        UsageEvents usageEvents;
        try {
            usageEvents = usm.queryEvents(startMs, endMs);
        } catch (SecurityException ignored) {
            return Collections.emptyList();
        }
        if (usageEvents == null) {
            return Collections.emptyList();
        }

        List<RawUsageEvent> rawEvents = new ArrayList<>();
        UsageEvents.Event event = new UsageEvents.Event();
        while (usageEvents.hasNextEvent()) {
            usageEvents.getNextEvent(event);
            int type = event.getEventType();
            boolean isFg = isForegroundEvent(type);
            boolean isBg = isBackgroundEvent(type);
            if ((isFg || isBg) && !TextUtils.isEmpty(event.getPackageName())) {
                rawEvents.add(new RawUsageEvent(
                        event.getPackageName(),
                        event.getClassName(),
                        event.getTimeStamp(),
                        isFg,
                        isBg,
                        type
                ));
            }
        }

        PackageManager pm = context.getApplicationContext().getPackageManager();
        String selfPkg = context.getPackageName();
        return computeSessionsFromRawEvents(
                rawEvents,
                startMs,
                endMs,
                selfPkg,
                pkg -> resolveAppLabel(pm, pkg)
        );
    }

    /**
     * Pure deterministic session-pairing helper tested in JVM unit tests.
     * Handles intra-app Activity transitions without splitting or prematurely closing sessions,
     * merges rapid consecutive same-app segments, and prevents duplicate session records.
     */
    public static List<AppUsageSession> computeSessionsFromRawEvents(
            List<RawUsageEvent> rawEvents,
            long windowStartMs,
            long windowEndMs,
            @Nullable String selfPackageName,
            LabelResolver labelResolver
    ) {
        if (rawEvents == null || rawEvents.isEmpty() || windowEndMs <= windowStartMs) {
            return Collections.emptyList();
        }

        List<RawUsageEvent> sorted = new ArrayList<>(rawEvents);
        sorted.sort(Comparator.comparingLong(e -> e.timestampMs));

        Map<String, Long> activeStartByPkg = new HashMap<>();
        Map<String, Set<String>> activeClassesByPkg = new HashMap<>();
        List<AppUsageSession> rawSessions = new ArrayList<>();

        for (RawUsageEvent ev : sorted) {
            if (shouldSkipPackage(ev.packageName, selfPackageName)) {
                continue;
            }
            boolean hasClass = !isEmpty(ev.className);
            if (ev.foreground) {
                if (hasClass) {
                    Set<String> classes = activeClassesByPkg.computeIfAbsent(
                            ev.packageName,
                            k -> new LinkedHashSet<>()
                    );
                    classes.add(ev.className);
                }
                if (!activeStartByPkg.containsKey(ev.packageName)) {
                    activeStartByPkg.put(ev.packageName, Math.max(windowStartMs, ev.timestampMs));
                }
            } else if (ev.background) {
                if (hasClass) {
                    Set<String> classes = activeClassesByPkg.get(ev.packageName);
                    if (classes == null || !classes.remove(ev.className)) {
                        // Ignore stale ACTIVITY_STOPPED / PAUSED for an activity not currently active.
                        continue;
                    }
                    if (!classes.isEmpty()) {
                        // Another activity in the same package is still in the foreground.
                        continue;
                    }
                    activeClassesByPkg.remove(ev.packageName);
                }
                Long start = activeStartByPkg.remove(ev.packageName);
                if (start != null) {
                    long end = Math.min(windowEndMs, Math.max(start, ev.timestampMs));
                    long duration = end - start;
                    if (duration > 0L) {
                        rawSessions.add(new AppUsageSession(
                                ev.packageName,
                                labelResolver.resolveLabel(ev.packageName),
                                start,
                                end,
                                duration
                        ));
                    }
                }
            }
        }

        // Close any app still in foreground at windowEndMs.
        for (Map.Entry<String, Long> entry : activeStartByPkg.entrySet()) {
            long start = entry.getValue();
            long duration = windowEndMs - start;
            if (duration > 0L) {
                rawSessions.add(new AppUsageSession(
                        entry.getKey(),
                        labelResolver.resolveLabel(entry.getKey()),
                        start,
                        windowEndMs,
                        duration
                ));
            }
        }

        if (rawSessions.isEmpty()) {
            return Collections.emptyList();
        }

        // Merge consecutive/overlapping segments of the same package separated by intra-app transitions,
        // filter by MIN_SESSION_MS, deduplicate identical records, and return newest first.
        rawSessions.sort((a, b) -> {
            int cmp = Long.compare(a.startedAtMs, b.startedAtMs);
            return cmp != 0 ? cmp : Long.compare(a.endedAtMs, b.endedAtMs);
        });

        List<AppUsageSession> merged = new ArrayList<>();
        for (AppUsageSession next : rawSessions) {
            if (merged.isEmpty()) {
                merged.add(next);
                continue;
            }
            AppUsageSession prev = merged.get(merged.size() - 1);
            if (prev.packageName.equals(next.packageName)
                    && next.startedAtMs <= prev.endedAtMs + SAME_APP_MERGE_GAP_MS) {
                long combinedStart = Math.min(prev.startedAtMs, next.startedAtMs);
                long combinedEnd = Math.max(prev.endedAtMs, next.endedAtMs);
                merged.set(merged.size() - 1, new AppUsageSession(
                        prev.packageName,
                        prev.appName,
                        combinedStart,
                        combinedEnd,
                        combinedEnd - combinedStart
                ));
            } else {
                merged.add(next);
            }
        }

        List<AppUsageSession> result = new ArrayList<>();
        Set<String> seenKeys = new HashSet<>();
        for (AppUsageSession s : merged) {
            if (s.durationMs >= MIN_SESSION_MS) {
                String key = s.packageName + "|" + s.startedAtMs + "|" + s.endedAtMs;
                if (seenKeys.add(key)) {
                    result.add(s);
                }
            }
        }

        result.sort((a, b) -> Long.compare(b.startedAtMs, a.startedAtMs));
        return result;
    }

    private static boolean isForegroundEvent(int eventType) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return eventType == UsageEvents.Event.ACTIVITY_RESUMED;
        }
        //noinspection deprecation
        return eventType == UsageEvents.Event.MOVE_TO_FOREGROUND
                || eventType == UsageEvents.Event.ACTIVITY_RESUMED;
    }

    private static boolean isBackgroundEvent(int eventType) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return eventType == UsageEvents.Event.ACTIVITY_PAUSED
                    || eventType == UsageEvents.Event.ACTIVITY_STOPPED;
        }
        //noinspection deprecation
        return eventType == UsageEvents.Event.MOVE_TO_BACKGROUND
                || eventType == UsageEvents.Event.ACTIVITY_PAUSED;
    }

    private static boolean isEmpty(@Nullable String value) {
        return value == null || value.isEmpty();
    }

    private static boolean shouldSkipPackage(String pkg, @Nullable String selfPkg) {
        if (isEmpty(pkg)) {
            return true;
        }
        if (selfPkg != null && selfPkg.equals(pkg)) {
            return true;
        }
        return "com.android.systemui".equals(pkg);
    }

    public static String resolveAppLabel(PackageManager pm, String packageName) {
        if (pm != null && !isEmpty(packageName)) {
            try {
                ApplicationInfo info = pm.getApplicationInfo(packageName, 0);
                CharSequence label = pm.getApplicationLabel(info);
                if (label != null && label.length() > 0) {
                    return label.toString();
                }
            } catch (PackageManager.NameNotFoundException ignored) {
                // Fallback to readable package segment.
            }
        }
        return readablePackageFallback(packageName);
    }

    public static String readablePackageFallback(String packageName) {
        if (isEmpty(packageName)) {
            return "Unknown App";
        }
        if ("com.google.android.youtube".equals(packageName)) return "YouTube";
        if ("com.android.chrome".equals(packageName)) return "Chrome";
        if ("com.instagram.android".equals(packageName)) return "Instagram";
        int lastDot = packageName.lastIndexOf('.');
        if (lastDot >= 0 && lastDot < packageName.length() - 1) {
            String tail = packageName.substring(lastDot + 1);
            return Character.toUpperCase(tail.charAt(0)) + tail.substring(1);
        }
        return packageName;
    }
}
