package com.wtp.wtp.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Persists WTP security state including onboarding progress, hashed PIN,
 * protection toggle state, ML movement telemetry, alarm state, unverified trace session,
 * and pending photo capture.
 */
public final class SecurityPreferences {

    private static final String PREFS_NAME = "wtp_security_prefs";
    private static final String KEY_ONBOARDING_COMPLETE = "onboarding_complete";
    private static final String KEY_PIN_HASH = "pin_hash";
    private static final String KEY_PIN_SALT = "pin_salt";
    private static final String KEY_PROTECTION_ENABLED = "protection_enabled";
    private static final String KEY_LAST_TOGGLE_TIME = "last_toggle_time";
    private static final String KEY_VERIFICATION_STATUS = "verification_status";
    private static final String KEY_VERIFICATION_SCORE = "verification_score";
    private static final String KEY_VERIFICATION_TIME = "verification_time";
    private static final String KEY_MONITOR_STATE = "monitor_state";
    private static final String KEY_UNATTENDED_SINCE_MS = "unattended_since_ms";
    private static final String KEY_LAST_MOVEMENT_WALL_MS = "last_movement_wall_ms";
    private static final String KEY_PROMPT_SHOWN_WALL_MS = "prompt_shown_wall_ms";
    private static final String KEY_REMINDER_SENT_WALL_MS = "reminder_sent_wall_ms";
    private static final String KEY_ACTIVE_EVENT_ID = "active_event_id";
    private static final String KEY_LAST_PROMPTED_EVENT_ID = "last_prompted_event_id";
    private static final String KEY_LAST_REMINDER_EVENT_ID = "last_reminder_event_id";

    private static final String KEY_ML_LAST_LABEL = "ml_last_label";
    private static final String KEY_ML_LAST_CONFIDENCE = "ml_last_confidence";
    private static final String KEY_ML_LAST_TIME_MS = "ml_last_time_ms";

    private static final String KEY_ALARM_ACTIVE = "alarm_active";
    private static final String KEY_ALARM_EVENT_ID = "alarm_event_id";
    private static final String KEY_PENDING_CAPTURE_EVENT_ID = "pending_capture_event_id";

    private static final String KEY_UNVERIFIED_SESSION_ACTIVE = "unverified_session_active";
    private static final String KEY_UNVERIFIED_SESSION_EVENT_ID = "unverified_session_event_id";
    private static final String KEY_UNVERIFIED_SESSION_START_MS = "unverified_session_start_ms";
    private static final String KEY_USAGE_ACCESS_PROMPTED = "usage_access_setup_prompted";

    public static final String STATUS_UNVERIFIED = "UNVERIFIED";
    public static final String STATUS_OWNER_VERIFIED = "OWNER_VERIFIED";
    public static final String STATUS_UNKNOWN_PERSON = "UNKNOWN_PERSON";

    public static final String MONITOR_STATE_DISABLED = "DISABLED";
    public static final String MONITOR_STATE_MONITORING = "ACTIVE_MONITORING";
    public static final String MONITOR_STATE_UNATTENDED = "UNATTENDED";
    public static final String MONITOR_STATE_PICKUP_DETECTED = "PICKUP_DETECTED";
    public static final String MONITOR_STATE_AWAITING_VERIFICATION = "AWAITING_VERIFICATION";
    public static final String MONITOR_STATE_REMINDER_SENT = "REMINDER_SENT";

    private final SharedPreferences prefs;

    public SecurityPreferences(Context context) {
        this.prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public boolean isOnboardingComplete() {
        return prefs.getBoolean(KEY_ONBOARDING_COMPLETE, false);
    }

    public void setOnboardingComplete(boolean complete) {
        prefs.edit().putBoolean(KEY_ONBOARDING_COMPLETE, complete).apply();
    }

    public boolean hasPin() {
        return !TextUtils.isEmpty(prefs.getString(KEY_PIN_HASH, null));
    }

    public static boolean isValidPinFormat(String pin) {
        if (pin == null || pin.length() != 4) {
            return false;
        }
        for (int i = 0; i < pin.length(); i++) {
            if (!Character.isDigit(pin.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    public void savePin(String pin) {
        if (!isValidPinFormat(pin)) {
            throw new IllegalArgumentException("PIN must be exactly 4 numeric digits.");
        }
        String salt = generateSalt();
        String hash = hashPin(pin, salt);
        prefs.edit()
                .putString(KEY_PIN_SALT, salt)
                .putString(KEY_PIN_HASH, hash)
                .putBoolean(KEY_ONBOARDING_COMPLETE, true)
                .apply();
    }

    public boolean verifyPin(String pin) {
        String savedHash = prefs.getString(KEY_PIN_HASH, null);
        String savedSalt = prefs.getString(KEY_PIN_SALT, null);
        if (TextUtils.isEmpty(savedHash) || TextUtils.isEmpty(savedSalt) || pin == null) {
            return false;
        }
        return savedHash.equals(hashPin(pin, savedSalt));
    }

    public boolean isProtectionEnabled() {
        return prefs.getBoolean(KEY_PROTECTION_ENABLED, false);
    }

    public void setProtectionEnabled(boolean enabled) {
        prefs.edit()
                .putBoolean(KEY_PROTECTION_ENABLED, enabled)
                .putLong(KEY_LAST_TOGGLE_TIME, System.currentTimeMillis())
                .apply();
    }

    public long getLastToggleTimeMillis() {
        return prefs.getLong(KEY_LAST_TOGGLE_TIME, 0L);
    }

    public String getFormattedLastToggleTime() {
        long timestamp = getLastToggleTimeMillis();
        if (timestamp <= 0L) {
            return null;
        }
        SimpleDateFormat formatter = new SimpleDateFormat("MMM dd, HH:mm", Locale.getDefault());
        return formatter.format(new Date(timestamp));
    }

    public void setLastVerificationResult(String status, float similarityScore) {
        prefs.edit()
                .putString(KEY_VERIFICATION_STATUS, status)
                .putFloat(KEY_VERIFICATION_SCORE, similarityScore)
                .putLong(KEY_VERIFICATION_TIME, System.currentTimeMillis())
                .apply();
    }

    public String getLastVerificationStatus() {
        return prefs.getString(KEY_VERIFICATION_STATUS, STATUS_UNVERIFIED);
    }

    public float getLastVerificationScore() {
        return prefs.getFloat(KEY_VERIFICATION_SCORE, 0f);
    }

    public void clearVerificationStatus() {
        prefs.edit()
                .remove(KEY_VERIFICATION_STATUS)
                .remove(KEY_VERIFICATION_SCORE)
                .remove(KEY_VERIFICATION_TIME)
                .apply();
    }

    public String getMonitorState() {
        return prefs.getString(KEY_MONITOR_STATE, MONITOR_STATE_DISABLED);
    }

    public void setMonitorState(String state) {
        prefs.edit().putString(KEY_MONITOR_STATE, state).apply();
    }

    public long getUnattendedSinceMs() {
        return prefs.getLong(KEY_UNATTENDED_SINCE_MS, 0L);
    }

    public void setUnattendedSinceMs(long timestampMs) {
        prefs.edit().putLong(KEY_UNATTENDED_SINCE_MS, timestampMs).apply();
    }

    public long getLastMovementWallMs() {
        return prefs.getLong(KEY_LAST_MOVEMENT_WALL_MS, 0L);
    }

    public void setLastMovementWallMs(long timestampMs) {
        prefs.edit().putLong(KEY_LAST_MOVEMENT_WALL_MS, timestampMs).apply();
    }

    public long getPromptShownWallMs() {
        return prefs.getLong(KEY_PROMPT_SHOWN_WALL_MS, 0L);
    }

    public void setPromptShownWallMs(long timestampMs) {
        prefs.edit().putLong(KEY_PROMPT_SHOWN_WALL_MS, timestampMs).apply();
    }

    public long getReminderSentWallMs() {
        return prefs.getLong(KEY_REMINDER_SENT_WALL_MS, 0L);
    }

    public void setReminderSentWallMs(long timestampMs) {
        prefs.edit().putLong(KEY_REMINDER_SENT_WALL_MS, timestampMs).apply();
    }

    public String getActiveEventId() {
        return prefs.getString(KEY_ACTIVE_EVENT_ID, null);
    }

    public void setActiveEventId(String eventId) {
        if (eventId == null) {
            prefs.edit().remove(KEY_ACTIVE_EVENT_ID).apply();
        } else {
            prefs.edit().putString(KEY_ACTIVE_EVENT_ID, eventId).apply();
        }
    }

    public String getLastPromptedEventId() {
        return prefs.getString(KEY_LAST_PROMPTED_EVENT_ID, null);
    }

    public void setLastPromptedEventId(String eventId) {
        if (TextUtils.isEmpty(eventId)) {
            prefs.edit().remove(KEY_LAST_PROMPTED_EVENT_ID).apply();
        } else {
            prefs.edit().putString(KEY_LAST_PROMPTED_EVENT_ID, eventId).apply();
        }
    }

    public String getLastReminderEventId() {
        return prefs.getString(KEY_LAST_REMINDER_EVENT_ID, null);
    }

    public void setLastReminderEventId(String eventId) {
        if (TextUtils.isEmpty(eventId)) {
            prefs.edit().remove(KEY_LAST_REMINDER_EVENT_ID).apply();
        } else {
            prefs.edit().putString(KEY_LAST_REMINDER_EVENT_ID, eventId).apply();
        }
    }

    public void setLastMlPrediction(String label, float confidence) {
        prefs.edit()
                .putString(KEY_ML_LAST_LABEL, label)
                .putFloat(KEY_ML_LAST_CONFIDENCE, confidence)
                .putLong(KEY_ML_LAST_TIME_MS, System.currentTimeMillis())
                .apply();
    }

    public String getLastMlLabel() {
        return prefs.getString(KEY_ML_LAST_LABEL, "");
    }

    public float getLastMlConfidence() {
        return prefs.getFloat(KEY_ML_LAST_CONFIDENCE, 0f);
    }

    public boolean isAlarmActive() {
        return prefs.getBoolean(KEY_ALARM_ACTIVE, false);
    }

    public void setAlarmActive(boolean active, String eventId) {
        SharedPreferences.Editor editor = prefs.edit().putBoolean(KEY_ALARM_ACTIVE, active);
        if (active && !TextUtils.isEmpty(eventId)) {
            editor.putString(KEY_ALARM_EVENT_ID, eventId);
        } else if (!active) {
            editor.remove(KEY_ALARM_EVENT_ID);
        }
        editor.apply();
    }

    public String getAlarmEventId() {
        return prefs.getString(KEY_ALARM_EVENT_ID, null);
    }

    public void setPendingCaptureEventId(String eventId) {
        if (TextUtils.isEmpty(eventId)) {
            prefs.edit().remove(KEY_PENDING_CAPTURE_EVENT_ID).apply();
        } else {
            prefs.edit().putString(KEY_PENDING_CAPTURE_EVENT_ID, eventId).apply();
        }
    }

    public String getPendingCaptureEventId() {
        return prefs.getString(KEY_PENDING_CAPTURE_EVENT_ID, null);
    }

    public void startUnverifiedSession(String eventId, long startTimeMs) {
        prefs.edit()
                .putBoolean(KEY_UNVERIFIED_SESSION_ACTIVE, true)
                .putString(KEY_UNVERIFIED_SESSION_EVENT_ID, eventId)
                .putLong(KEY_UNVERIFIED_SESSION_START_MS, startTimeMs)
                .apply();
    }

    public void stopUnverifiedSession() {
        prefs.edit()
                .putBoolean(KEY_UNVERIFIED_SESSION_ACTIVE, false)
                .remove(KEY_UNVERIFIED_SESSION_EVENT_ID)
                .remove(KEY_UNVERIFIED_SESSION_START_MS)
                .apply();
    }

    public boolean isUnverifiedSessionActive() {
        return prefs.getBoolean(KEY_UNVERIFIED_SESSION_ACTIVE, false);
    }

    public String getUnverifiedSessionEventId() {
        return prefs.getString(KEY_UNVERIFIED_SESSION_EVENT_ID, null);
    }

    public long getUnverifiedSessionStartMs() {
        return prefs.getLong(KEY_UNVERIFIED_SESSION_START_MS, 0L);
    }

    public boolean hasPromptedUsageAccessSetup() {
        return prefs.getBoolean(KEY_USAGE_ACCESS_PROMPTED, false);
    }

    public void setUsageAccessSetupPrompted(boolean prompted) {
        prefs.edit().putBoolean(KEY_USAGE_ACCESS_PROMPTED, prompted).apply();
    }

    public void clearMonitorRuntimeState() {
        prefs.edit()
                .putString(KEY_MONITOR_STATE, MONITOR_STATE_DISABLED)
                .remove(KEY_UNATTENDED_SINCE_MS)
                .remove(KEY_LAST_MOVEMENT_WALL_MS)
                .remove(KEY_PROMPT_SHOWN_WALL_MS)
                .remove(KEY_REMINDER_SENT_WALL_MS)
                .remove(KEY_ACTIVE_EVENT_ID)
                .remove(KEY_LAST_PROMPTED_EVENT_ID)
                .remove(KEY_LAST_REMINDER_EVENT_ID)
                .remove(KEY_ML_LAST_LABEL)
                .remove(KEY_ML_LAST_CONFIDENCE)
                .remove(KEY_ML_LAST_TIME_MS)
                .putBoolean(KEY_UNVERIFIED_SESSION_ACTIVE, false)
                .remove(KEY_UNVERIFIED_SESSION_EVENT_ID)
                .remove(KEY_UNVERIFIED_SESSION_START_MS)
                .apply();
    }

    private static String generateSalt() {
        byte[] bytes = new byte[16];
        new SecureRandom().nextBytes(bytes);
        return toHex(bytes);
    }

    public static String hashPin(String pin, String salt) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] encoded = digest.digest((salt + ":" + pin).getBytes(StandardCharsets.UTF_8));
            return toHex(encoded);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format(Locale.US, "%02x", b));
        }
        return sb.toString();
    }
}
