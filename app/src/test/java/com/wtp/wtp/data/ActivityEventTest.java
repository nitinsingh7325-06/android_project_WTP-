package com.wtp.wtp.data;

import org.junit.Test;

import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Unit tests for ActivityEvent lifecycle status transitions and integrated fields
 * (ML prediction, alarm status, photo link, and UsageStatsManager trace).
 */
public class ActivityEventTest {

    @Test
    public void withStatus_preservesTimestampsAndMarksResolution() {
        ActivityEvent initial = new ActivityEvent(
                "evt-1",
                1_700_000_000_000L,
                0L,
                0L,
                ActivityEvent.STATUS_PENDING_VERIFICATION,
                2.9f,
                "Pickup detected"
        );
        assertFalse(initial.isResolved());

        ActivityEvent reminder = initial.withStatus(
                ActivityEvent.STATUS_REMINDER_SENT,
                1_700_000_005_000L,
                0L,
                "Reminder sent"
        );
        assertFalse(reminder.isResolved());
        assertEquals(1_700_000_005_000L, reminder.screenActiveTimeMs);

        ActivityEvent verified = reminder.withStatus(
                ActivityEvent.STATUS_OWNER_VERIFIED,
                0L,
                1_700_000_012_000L,
                "Owner verified"
        );
        assertTrue(verified.isResolved());
        assertEquals(1_700_000_005_000L, verified.screenActiveTimeMs);
        assertEquals(1_700_000_012_000L, verified.resolvedTimeMs);
        assertNotNull(verified.getFormattedDate());
        assertNotNull(verified.getFormattedTime());
    }

    @Test
    public void builders_preserveIntegratedMlAlarmPhotoAndAppTrace() {
        AppUsageSession youtube = new AppUsageSession(
                "com.google.android.youtube",
                "YouTube",
                1_700_000_010_000L,
                1_700_000_075_000L,
                65_000L
        );
        ActivityEvent enriched = new ActivityEvent(
                "evt-2",
                1_700_000_000_000L,
                1_700_000_002_000L,
                1_700_000_042_000L,
                ActivityEvent.STATUS_UNVERIFIED_ACTIVITY,
                3.4f,
                "Unverified"
        )
                .withMlPrediction("SUSPICIOUS_MOVEMENT", 0.94f)
                .withAlarmTriggered(true)
                .withAlarmSilenced(1_700_000_090_000L)
                .withPhotoId("photo-123")
                .withAppTrace(Collections.singletonList(youtube));

        assertEquals("SUSPICIOUS_MOVEMENT", enriched.mlLabel);
        assertEquals(0.94f, enriched.mlConfidence, 0.001f);
        assertTrue(enriched.alarmTriggered);
        assertEquals(1_700_000_090_000L, enriched.alarmSilencedTimeMs);
        assertFalse(enriched.getFormattedAlarmSilencedTime().isEmpty());
        assertEquals("photo-123", enriched.photoId);
        assertEquals(1, enriched.appTrace.size());
        assertEquals("YouTube", enriched.appTrace.get(0).appName);
        assertEquals("1m 05s", enriched.appTrace.get(0).getFormattedDuration());
    }
}
