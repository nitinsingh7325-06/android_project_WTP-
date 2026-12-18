package com.wtp.wtp.data;

import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Metadata record for an encrypted intruder capture stored in the local vault.
 */
public final class IntruderPhoto {

    public static final String TRIGGER_UNVERIFIED_ACTIVITY = "UNVERIFIED_ACTIVITY";
    public static final String TRIGGER_WRONG_PIN = "WRONG_PIN";
    public static final String TRIGGER_UNKNOWN_FACE = "UNKNOWN_FACE";

    public final String id;
    public final String eventId;
    public final String fileName;
    public final long capturedAtMs;
    public final String triggerReason;
    public final String mlLabel;
    public final float mlConfidence;

    public IntruderPhoto(
            String id,
            String eventId,
            String fileName,
            long capturedAtMs,
            String triggerReason,
            String mlLabel,
            float mlConfidence
    ) {
        this.id = id;
        this.eventId = eventId == null ? "" : eventId;
        this.fileName = fileName;
        this.capturedAtMs = capturedAtMs;
        this.triggerReason = triggerReason == null ? TRIGGER_UNVERIFIED_ACTIVITY : triggerReason;
        this.mlLabel = mlLabel == null ? "" : mlLabel;
        this.mlConfidence = mlConfidence;
    }

    public String getFormattedDate() {
        return new SimpleDateFormat("MMM dd, yyyy", Locale.getDefault()).format(new Date(capturedAtMs));
    }

    public String getFormattedTime() {
        return new SimpleDateFormat("hh:mm:ss a", Locale.getDefault()).format(new Date(capturedAtMs));
    }

    public JSONObject toJson() throws JSONException {
        JSONObject obj = new JSONObject();
        obj.put("id", id);
        obj.put("eventId", eventId);
        obj.put("fileName", fileName);
        obj.put("capturedAtMs", capturedAtMs);
        obj.put("triggerReason", triggerReason);
        obj.put("mlLabel", mlLabel);
        obj.put("mlConfidence", (double) mlConfidence);
        return obj;
    }

    public static IntruderPhoto fromJson(JSONObject obj) {
        if (obj == null) {
            return null;
        }
        String id = obj.optString("id", "");
        String fileName = obj.optString("fileName", "");
        if (id.isEmpty() || fileName.isEmpty()) {
            return null;
        }
        return new IntruderPhoto(
                id,
                obj.optString("eventId", ""),
                fileName,
                obj.optLong("capturedAtMs", 0L),
                obj.optString("triggerReason", TRIGGER_UNVERIFIED_ACTIVITY),
                obj.optString("mlLabel", ""),
                (float) obj.optDouble("mlConfidence", 0.0)
        );
    }
}
