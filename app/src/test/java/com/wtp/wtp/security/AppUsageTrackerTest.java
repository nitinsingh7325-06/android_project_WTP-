package com.wtp.wtp.security;

import android.app.AppOpsManager;

import com.wtp.wtp.data.AppUsageSession;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Unit tests separating Usage Access permission detection from UsageStatsManager
 * foreground session pairing and query boundary handling.
 */
public class AppUsageTrackerTest {

    @Test
    public void permissionDetection_evaluateUsageAccessMode_handlesAllowedDefaultAndDeniedModes() {
        assertTrue(AppUsageTracker.evaluateUsageAccessMode(AppOpsManager.MODE_ALLOWED, false));
        assertTrue(AppUsageTracker.evaluateUsageAccessMode(AppOpsManager.MODE_ALLOWED, true));
        assertFalse(AppUsageTracker.evaluateUsageAccessMode(AppOpsManager.MODE_ERRORED, true));
        assertFalse(AppUsageTracker.evaluateUsageAccessMode(AppOpsManager.MODE_IGNORED, true));
        assertFalse(AppUsageTracker.evaluateUsageAccessMode(AppOpsManager.MODE_DEFAULT, false));
        assertTrue(AppUsageTracker.evaluateUsageAccessMode(AppOpsManager.MODE_DEFAULT, true));
    }

    @Test
    public void permissionDetection_hasUsageStatsPermission_nullContextReturnsFalse() {
        assertFalse(AppUsageTracker.hasUsageStatsPermission(null));
    }

    @Test
    public void appUsageQuery_queryForegroundSessions_nullOrInvalidBoundsReturnsEmpty() {
        long now = 1_700_000_000_000L;
        assertTrue(AppUsageTracker.queryForegroundSessions(null, now - 5_000L, now).isEmpty());
    }

    @Test
    public void computeSessionsFromRawEvents_tracksYoutubeChromeInstagramAndClampsBounds() {
        long t0 = 1_700_000_000_000L;
        List<AppUsageTracker.RawUsageEvent> raw = Arrays.asList(
                new AppUsageTracker.RawUsageEvent("com.wtp.wtp", t0 + 1_000L, true, false),
                new AppUsageTracker.RawUsageEvent("com.wtp.wtp", t0 + 4_000L, false, true),
                new AppUsageTracker.RawUsageEvent("com.google.android.youtube", t0 + 5_000L, true, false),
                new AppUsageTracker.RawUsageEvent("com.google.android.youtube", t0 + 77_000L, false, true),
                new AppUsageTracker.RawUsageEvent("com.android.chrome", t0 + 80_000L, true, false),
                new AppUsageTracker.RawUsageEvent("com.android.chrome", t0 + 125_000L, false, true),
                new AppUsageTracker.RawUsageEvent("com.instagram.android", t0 + 130_000L, true, false)
        );

        List<AppUsageSession> sessions = AppUsageTracker.computeSessionsFromRawEvents(
                raw,
                t0,
                t0 + 150_000L,
                "com.wtp.wtp",
                AppUsageTracker::readablePackageFallback
        );

        assertEquals(3, sessions.size());
        // Sorted newest first
        assertEquals("Instagram", sessions.get(0).appName);
        assertEquals(20_000L, sessions.get(0).durationMs);
        assertEquals("20s", sessions.get(0).getFormattedDuration());

        assertEquals("Chrome", sessions.get(1).appName);
        assertEquals(45_000L, sessions.get(1).durationMs);
        assertEquals("45s", sessions.get(1).getFormattedDuration());

        assertEquals("YouTube", sessions.get(2).appName);
        assertEquals(72_000L, sessions.get(2).durationMs);
        assertEquals("1m 12s", sessions.get(2).getFormattedDuration());
    }

    @Test
    public void computeSessionsFromRawEvents_handlesIntraAppTransitionsWithoutSplitting() {
        long t0 = 1_700_000_000_000L;
        List<AppUsageTracker.RawUsageEvent> raw = Arrays.asList(
                new AppUsageTracker.RawUsageEvent(
                        "com.google.android.youtube",
                        "com.google.android.youtube.MainActivity",
                        t0 + 2_000L,
                        true,
                        false,
                        1
                ),
                new AppUsageTracker.RawUsageEvent(
                        "com.google.android.youtube",
                        "com.google.android.youtube.MainActivity",
                        t0 + 5_000L,
                        false,
                        true,
                        2
                ),
                new AppUsageTracker.RawUsageEvent(
                        "com.google.android.youtube",
                        "com.google.android.youtube.WatchActivity",
                        t0 + 5_050L,
                        true,
                        false,
                        1
                ),
                // Stale ACTIVITY_STOPPED from MainActivity must NOT kill WatchActivity!
                new AppUsageTracker.RawUsageEvent(
                        "com.google.android.youtube",
                        "com.google.android.youtube.MainActivity",
                        t0 + 5_600L,
                        false,
                        true,
                        23
                ),
                new AppUsageTracker.RawUsageEvent(
                        "com.google.android.youtube",
                        "com.google.android.youtube.WatchActivity",
                        t0 + 62_000L,
                        false,
                        true,
                        2
                )
        );

        List<AppUsageSession> sessions = AppUsageTracker.computeSessionsFromRawEvents(
                raw,
                t0,
                t0 + 70_000L,
                "com.wtp.wtp",
                AppUsageTracker::readablePackageFallback
        );

        assertEquals(1, sessions.size());
        assertEquals("YouTube", sessions.get(0).appName);
        assertEquals("com.google.android.youtube", sessions.get(0).packageName);
        assertEquals(t0 + 2_000L, sessions.get(0).startedAtMs);
        assertEquals(t0 + 62_000L, sessions.get(0).endedAtMs);
        assertEquals(60_000L, sessions.get(0).durationMs);
        assertEquals("1m 00s", sessions.get(0).getFormattedDuration());
    }

    @Test
    public void computeSessionsFromRawEvents_ignoresPriorBackgroundAndDeduplicates() {
        long t0 = 1_700_000_000_000L;
        List<AppUsageTracker.RawUsageEvent> raw = Arrays.asList(
                // App was open before window started; only background fires inside window -> ignore.
                new AppUsageTracker.RawUsageEvent("com.whatsapp", t0 + 1_000L, false, true),
                // Repeated foreground events for same app should not create duplicate sessions.
                new AppUsageTracker.RawUsageEvent("com.android.chrome", t0 + 10_000L, true, false),
                new AppUsageTracker.RawUsageEvent("com.android.chrome", t0 + 10_200L, true, false),
                new AppUsageTracker.RawUsageEvent("com.android.chrome", t0 + 25_000L, false, true)
        );

        List<AppUsageSession> sessions = AppUsageTracker.computeSessionsFromRawEvents(
                raw,
                t0,
                t0 + 30_000L,
                "com.wtp.wtp",
                AppUsageTracker::readablePackageFallback
        );

        assertEquals(1, sessions.size());
        assertEquals("Chrome", sessions.get(0).appName);
        assertEquals(15_000L, sessions.get(0).durationMs);
        assertEquals(false, sessions.get(0).getFormattedTimeRange().isEmpty());
    }
}
