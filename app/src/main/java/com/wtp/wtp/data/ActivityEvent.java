package com.wtp.wtp.data;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Immutable local record representing a pickup detection and ownership verification event
 * stored in Activity History, enriched with TFLite movement classification, alarm status,
 * linked intruder photo ID, and UsageStatsManager foreground app trace.
 */
public final class ActivityEvent {

    public static final String STATUS_PENDING_VERIFICATION = "PENDING_VERIFICATION";
    public static final String STATUS_REMINDER_SENT = "REMINDER_SENT";
    public static final String STATUS_OWNER_VERIFIED = "OWNER_VERIFIED";
    public static final String STATUS_UNVERIFIED_ACTIVITY = "UNVERIFIED_ACTIVITY";

    public final String id;
    public final long pickupTimeMs;
    public final long screenActiveTimeMs;
    public final long resolvedTimeMs;
    public final String status;
    public final float deltaMagnitude;
    public final String detail;
    public final String mlLabel;
    public final float mlConfidence;
    public final boolean alarmTriggered;
    public final long alarmSilencedTimeMs;
    public final String photoId;
    public final List<AppUsageSession> appTrace;

    public ActivityEvent(
            String id,
            long pickupTimeMs,
            long screenActiveTimeMs,
            long resolvedTimeMs,
            String status,
            float deltaMagnitude,
            String detail
    ) {
        this(
                id,
                pickupTimeMs,
                screenActiveTimeMs,
                resolvedTimeMs,
                status,
                deltaMagnitude,
                detail,
                "",
                0f,
                false,
                0L,
                "",
                Collections.emptyList()
        );
    }

    public ActivityEvent(
            String id,
            long pickupTimeMs,
            long screenActiveTimeMs,
            long resolvedTimeMs,
            String status,
            float deltaMagnitude,
            String detail,
            String mlLabel,
            float mlConfidence,
            boolean alarmTriggered,
            long alarmSilencedTimeMs,
            String photoId,
            List<AppUsageSession> appTrace
    ) {
        this.id = id;
        this.pickupTimeMs = pickupTimeMs;
        this.screenActiveTimeMs = screenActiveTimeMs;
        this.resolvedTimeMs = resolvedTimeMs;
        this.status = status;
        this.deltaMagnitude = deltaMagnitude;
        this.detail = detail == null ? "" : detail;
        this.mlLabel = mlLabel == null ? "" : mlLabel;
        this.mlConfidence = mlConfidence;
        this.alarmTriggered = alarmTriggered;
        this.alarmSilencedTimeMs = alarmSilencedTimeMs;
        this.photoId = photoId == null ? "" : photoId;
        this.appTrace = appTrace == null
                ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(appTrace));
    }

    public boolean isResolved() {
        return STATUS_OWNER_VERIFIED.equals(status) || STATUS_UNVERIFIED_ACTIVITY.equals(status);
    }

    public String getFormattedDate() {
        SimpleDateFormat fmt = new SimpleDateFormat("MMM dd, yyyy", Locale.getDefault());
        return fmt.format(new Date(pickupTimeMs));
    }

    public String getFormattedTime() {
        SimpleDateFormat fmt = new SimpleDateFormat("hh:mm:ss a", Locale.getDefault());
        return fmt.format(new Date(pickupTimeMs));
    }

    public String getFormattedResolvedTime() {
        if (resolvedTimeMs <= 0L) {
            return "";
        }
        SimpleDateFormat fmt = new SimpleDateFormat("hh:mm:ss a", Locale.getDefault());
        return fmt.format(new Date(resolvedTimeMs));
    }

    public String getFormattedAlarmSilencedTime() {
        if (alarmSilencedTimeMs <= 0L) {
            return "";
        }
        SimpleDateFormat fmt = new SimpleDateFormat("hh:mm:ss a", Locale.getDefault());
        return fmt.format(new Date(alarmSilencedTimeMs));
    }

    public ActivityEvent withStatus(
            String nextStatus,
            long nextScreenActiveTimeMs,
            long nextResolvedTimeMs,
            String nextDetail
    ) {
        return new ActivityEvent(
                id,
                pickupTimeMs,
                nextScreenActiveTimeMs > 0L ? nextScreenActiveTimeMs : screenActiveTimeMs,
                nextResolvedTimeMs > 0L ? nextResolvedTimeMs : resolvedTimeMs,
                nextStatus,
                deltaMagnitude,
                nextDetail != null ? nextDetail : detail,
                mlLabel,
                mlConfidence,
                alarmTriggered,
                alarmSilencedTimeMs,
                photoId,
                appTrace
        );
    }

    public ActivityEvent withMlPrediction(String nextLabel, float nextConfidence) {
        return new ActivityEvent(
                id,
                pickupTimeMs,
                screenActiveTimeMs,
                resolvedTimeMs,
                status,
                deltaMagnitude,
                detail,
                nextLabel,
                nextConfidence,
                alarmTriggered,
                alarmSilencedTimeMs,
                photoId,
                appTrace
        );
    }

    public ActivityEvent withAlarmTriggered(boolean triggered) {
        return new ActivityEvent(
                id,
                pickupTimeMs,
                screenActiveTimeMs,
                resolvedTimeMs,
                status,
                deltaMagnitude,
                detail,
                mlLabel,
                mlConfidence,
                triggered,
                alarmSilencedTimeMs,
                photoId,
                appTrace
        );
    }

    public ActivityEvent withAlarmSilenced(long silencedAtMs) {
        return new ActivityEvent(
                id,
                pickupTimeMs,
                screenActiveTimeMs,
                resolvedTimeMs,
                status,
                deltaMagnitude,
                detail,
                mlLabel,
                mlConfidence,
                alarmTriggered,
                silencedAtMs,
                photoId,
                appTrace
        );
    }

    public ActivityEvent withPhotoId(String nextPhotoId) {
        return new ActivityEvent(
                id,
                pickupTimeMs,
                screenActiveTimeMs,
                resolvedTimeMs,
                status,
                deltaMagnitude,
                detail,
                mlLabel,
                mlConfidence,
                alarmTriggered,
                alarmSilencedTimeMs,
                nextPhotoId,
                appTrace
        );
    }

    public ActivityEvent withAppTrace(List<AppUsageSession> nextTrace) {
        return new ActivityEvent(
                id,
                pickupTimeMs,
                screenActiveTimeMs,
                resolvedTimeMs,
                status,
                deltaMagnitude,
                detail,
                mlLabel,
                mlConfidence,
                alarmTriggered,
                alarmSilencedTimeMs,
                photoId,
                nextTrace
        );
    }

    public JSONObject toJson() throws JSONException {
        JSONObject obj = new JSONObject();
        obj.put("id", id);
        obj.put("pickupTimeMs", pickupTimeMs);
        obj.put("screenActiveTimeMs", screenActiveTimeMs);
        obj.put("resolvedTimeMs", resolvedTimeMs);
        obj.put("status", status);
        obj.put("deltaMagnitude", (double) deltaMagnitude);
        obj.put("detail", detail);
        obj.put("mlLabel", mlLabel);
        obj.put("mlConfidence", (double) mlConfidence);
        obj.put("alarmTriggered", alarmTriggered);
        obj.put("alarmSilencedTimeMs", alarmSilencedTimeMs);
        obj.put("photoId", photoId);

        JSONArray traceArr = new JSONArray();
        for (AppUsageSession session : appTrace) {
            traceArr.put(session.toJson());
        }
        obj.put("appTrace", traceArr);
        return obj;
    }

    public static ActivityEvent fromJson(JSONObject obj) {
        if (obj == null) {
            return null;
        }
        String id = obj.optString("id", "");
        if (id.isEmpty()) {
            return null;
        }
        List<AppUsageSession> trace = new ArrayList<>();
        JSONArray traceArr = obj.optJSONArray("appTrace");
        if (traceArr != null) {
            for (int i = 0; i < traceArr.length(); i++) {
                AppUsageSession s = AppUsageSession.fromJson(traceArr.optJSONObject(i));
                if (s != null) {
                    trace.add(s);
                }
            }
        }
        return new ActivityEvent(
                id,
                obj.optLong("pickupTimeMs", 0L),
                obj.optLong("screenActiveTimeMs", 0L),
                obj.optLong("resolvedTimeMs", 0L),
                obj.optString("status", STATUS_UNVERIFIED_ACTIVITY),
                (float) obj.optDouble("deltaMagnitude", 0.0),
                obj.optString("detail", ""),
                obj.optString("mlLabel", ""),
                (float) obj.optDouble("mlConfidence", 0.0),
                obj.optBoolean("alarmTriggered", false),
                obj.optLong("alarmSilencedTimeMs", 0L),
                obj.optString("photoId", ""),
                trace
        );
    }
}
