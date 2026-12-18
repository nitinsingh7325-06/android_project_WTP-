package com.wtp.wtp.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Stores pickup detection, PIN verification, ML classification, alarm, photo,
 * and UsageStatsManager activity trace events locally in private SharedPreferences.
 */
public final class ActivityLogRepository {

    private static final String PREFS_NAME = "wtp_activity_log_prefs";
    private static final String KEY_EVENTS_JSON = "events_json";
    private static final int MAX_EVENTS = 200;

    public static final class Counts {
        public final int total;
        public final int verified;
        public final int unverified;
        public final int pending;

        public Counts(int total, int verified, int unverified, int pending) {
            this.total = total;
            this.verified = verified;
            this.unverified = unverified;
            this.pending = pending;
        }
    }

    private final SharedPreferences prefs;

    public ActivityLogRepository(Context context) {
        this.prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public synchronized List<ActivityEvent> getEvents() {
        String raw = prefs.getString(KEY_EVENTS_JSON, "[]");
        return deserializeEvents(raw);
    }

    @Nullable
    public synchronized ActivityEvent findById(String eventId) {
        if (TextUtils.isEmpty(eventId)) {
            return null;
        }
        for (ActivityEvent event : getEvents()) {
            if (eventId.equals(event.id)) {
                return event;
            }
        }
        return null;
    }

    public synchronized String recordPickup(float deltaMagnitude, long timestampMs, String detail) {
        List<ActivityEvent> events = getEvents();
        // Prevent duplicate unresolved pickup records if movement/screen events overlap.
        for (ActivityEvent existing : events) {
            if (!existing.isResolved()) {
                return existing.id;
            }
        }
        String id = UUID.randomUUID().toString();
        ActivityEvent event = new ActivityEvent(
                id,
                timestampMs,
                0L,
                0L,
                ActivityEvent.STATUS_PENDING_VERIFICATION,
                deltaMagnitude,
                detail
        );
        events.add(0, event);
        trimAndSave(events);
        return id;
    }

    public synchronized void markScreenActive(String eventId, long timestampMs, String detail) {
        updateEvent(eventId, existing -> existing.withStatus(
                ActivityEvent.STATUS_PENDING_VERIFICATION,
                timestampMs,
                0L,
                detail
        ));
    }

    public synchronized void markReminderSent(String eventId, long timestampMs, String detail) {
        updateEvent(eventId, existing -> {
            if (existing.isResolved()) {
                return existing;
            }
            return existing.withStatus(
                    ActivityEvent.STATUS_REMINDER_SENT,
                    0L,
                    0L,
                    detail
            );
        });
    }

    public synchronized boolean markOwnerVerified(String eventId, long timestampMs, String detail) {
        List<ActivityEvent> events = getEvents();
        boolean updated = false;
        for (int i = 0; i < events.size(); i++) {
            ActivityEvent event = events.get(i);
            boolean matchesId = !TextUtils.isEmpty(eventId) && eventId.equals(event.id);
            boolean fallbackOpen = TextUtils.isEmpty(eventId) && !event.isResolved();
            if ((matchesId || fallbackOpen) && !event.isResolved()) {
                events.set(i, event.withStatus(
                        ActivityEvent.STATUS_OWNER_VERIFIED,
                        0L,
                        timestampMs,
                        detail
                ));
                updated = true;
                if (matchesId) {
                    break;
                }
            }
        }
        if (updated) {
            trimAndSave(events);
        }
        return updated;
    }

    public synchronized boolean markUnverifiedActivity(String eventId, long timestampMs, String detail) {
        return updateEvent(eventId, existing -> {
            if (existing.isResolved()) {
                return existing;
            }
            return existing.withStatus(
                    ActivityEvent.STATUS_UNVERIFIED_ACTIVITY,
                    0L,
                    timestampMs,
                    detail
            );
        });
    }

    public synchronized void updateMlPrediction(String eventId, String mlLabel, float confidence) {
        updateEvent(eventId, existing -> existing.withMlPrediction(mlLabel, confidence));
    }

    public synchronized void markAlarmTriggered(String eventId) {
        updateEvent(eventId, existing -> existing.withAlarmTriggered(true));
    }

    public synchronized void markAlarmSilenced(String eventId, long timestampMs) {
        if (!TextUtils.isEmpty(eventId)) {
            updateEvent(eventId, existing -> existing.withAlarmSilenced(timestampMs));
            return;
        }
        List<ActivityEvent> events = getEvents();
        for (ActivityEvent event : events) {
            if (event.alarmTriggered && event.alarmSilencedTimeMs == 0L) {
                updateEvent(event.id, existing -> existing.withAlarmSilenced(timestampMs));
                break;
            }
        }
    }

    public synchronized void attachPhoto(String eventId, String photoId) {
        updateEvent(eventId, existing -> existing.withPhotoId(photoId));
    }

    public synchronized void attachAppTrace(String eventId, List<AppUsageSession> sessions) {
        if (sessions == null || sessions.isEmpty()) {
            return;
        }
        List<AppUsageSession> deduped = deduplicateSessions(sessions);
        if (deduped.isEmpty()) {
            return;
        }
        updateEvent(eventId, existing -> {
            long existingMaxEnd = maxEndedAt(existing.appTrace);
            long incomingMaxEnd = maxEndedAt(deduped);
            if (!existing.appTrace.isEmpty()
                    && incomingMaxEnd < existingMaxEnd
                    && deduped.size() <= existing.appTrace.size()) {
                return existing;
            }
            return existing.withAppTrace(deduped);
        });
    }

    private static List<AppUsageSession> deduplicateSessions(List<AppUsageSession> sessions) {
        List<AppUsageSession> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (AppUsageSession s : sessions) {
            if (s == null || TextUtils.isEmpty(s.packageName)) {
                continue;
            }
            String key = s.packageName + "|" + s.startedAtMs + "|" + s.endedAtMs;
            if (seen.add(key)) {
                result.add(s);
            }
        }
        return result;
    }

    private static long maxEndedAt(List<AppUsageSession> sessions) {
        long max = 0L;
        if (sessions != null) {
            for (AppUsageSession s : sessions) {
                if (s.endedAtMs > max) {
                    max = s.endedAtMs;
                }
            }
        }
        return max;
    }

    public synchronized ActivityEvent findLatestOpenEvent() {
        List<ActivityEvent> events = getEvents();
        for (ActivityEvent event : events) {
            if (!event.isResolved()) {
                return event;
            }
        }
        return null;
    }

    public synchronized Counts getCounts() {
        List<ActivityEvent> events = getEvents();
        int verified = 0;
        int unverified = 0;
        int pending = 0;
        for (ActivityEvent event : events) {
            if (ActivityEvent.STATUS_OWNER_VERIFIED.equals(event.status)) {
                verified++;
            } else if (ActivityEvent.STATUS_UNVERIFIED_ACTIVITY.equals(event.status)) {
                unverified++;
            } else {
                pending++;
            }
        }
        return new Counts(events.size(), verified, unverified, pending);
    }

    public synchronized void clearAll() {
        prefs.edit().putString(KEY_EVENTS_JSON, "[]").apply();
    }

    private interface EventUpdater {
        ActivityEvent apply(ActivityEvent existing);
    }

    private boolean updateEvent(String eventId, EventUpdater updater) {
        if (TextUtils.isEmpty(eventId)) {
            return false;
        }
        List<ActivityEvent> events = getEvents();
        for (int i = 0; i < events.size(); i++) {
            ActivityEvent current = events.get(i);
            if (eventId.equals(current.id)) {
                ActivityEvent next = updater.apply(current);
                if (next != current) {
                    events.set(i, next);
                    trimAndSave(events);
                    return true;
                }
                return false;
            }
        }
        return false;
    }

    private void trimAndSave(List<ActivityEvent> events) {
        while (events.size() > MAX_EVENTS) {
            events.remove(events.size() - 1);
        }
        prefs.edit().putString(KEY_EVENTS_JSON, serializeEvents(events)).apply();
    }

    public static String serializeEvents(List<ActivityEvent> events) {
        JSONArray array = new JSONArray();
        if (events != null) {
            for (ActivityEvent event : events) {
                try {
                    array.put(event.toJson());
                } catch (JSONException ignored) {
                    // Skip malformed record.
                }
            }
        }
        return array.toString();
    }

    public static List<ActivityEvent> deserializeEvents(String rawJson) {
        List<ActivityEvent> result = new ArrayList<>();
        if (TextUtils.isEmpty(rawJson)) {
            return result;
        }
        try {
            JSONArray array = new JSONArray(rawJson);
            for (int i = 0; i < array.length(); i++) {
                JSONObject obj = array.optJSONObject(i);
                ActivityEvent event = ActivityEvent.fromJson(obj);
                if (event != null) {
                    result.add(event);
                }
            }
        } catch (JSONException ignored) {
            // Return empty list if JSON is corrupted.
        }
        return result;
    }
}
