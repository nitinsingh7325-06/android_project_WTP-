package com.wtp.wtp.security;

/**
 * Pure Java state machine for pickup detection and PIN verification timing.
 * Uses injected monotonic timestamps (elapsedRealtime) so all transitions are deterministic
 * and unit-testable without Android Framework dependencies.
 */
public final class PickupMonitorStateMachine {

    public enum MonitorState {
        DISABLED,
        ACTIVE_MONITORING,
        UNATTENDED,
        PICKUP_DETECTED,
        AWAITING_VERIFICATION,
        REMINDER_SENT
    }

    public enum Action {
        NONE,
        MARKED_UNATTENDED,
        PICKUP_RECORDED,
        PICKUP_AND_PROMPT_VERIFICATION,
        SHOW_VERIFICATION_PROMPT,
        SEND_REMINDER,
        MARK_UNVERIFIED
    }

    public static final long DEFAULT_STATIONARY_DURATION_MS = 5L * 60L * 1000L; // 5 minutes
    public static final long DEFAULT_REMINDER_DELAY_MS = 20_000L;             // 20 seconds
    public static final long DEFAULT_UNVERIFIED_GRACE_MS = 20_000L;           // 20 seconds after reminder
    public static final long DEFAULT_ARM_SETTLE_GRACE_MS = 3_000L;            // 3s settle grace
    public static final float DEFAULT_PICKUP_DELTA_THRESHOLD = 1.35f;         // sensitive pickup threshold

    private final long stationaryDurationMs;
    private final long reminderDelayMs;
    private final long unverifiedGraceMs;
    private final long armSettleGraceMs;
    private final float pickupDeltaThreshold;

    private MonitorState state = MonitorState.DISABLED;
    private long armedAtMs = 0L;
    private long lastMovementAtMs = 0L;
    private long unattendedAtMs = 0L;
    private long pickupDetectedAtMs = 0L;
    private long promptShownAtMs = 0L;
    private long reminderSentAtMs = 0L;
    private float lastPickupDelta = 0f;

    public PickupMonitorStateMachine() {
        this(
                DEFAULT_STATIONARY_DURATION_MS,
                DEFAULT_REMINDER_DELAY_MS,
                DEFAULT_UNVERIFIED_GRACE_MS,
                DEFAULT_ARM_SETTLE_GRACE_MS,
                DEFAULT_PICKUP_DELTA_THRESHOLD
        );
    }

    public PickupMonitorStateMachine(
            long stationaryDurationMs,
            long reminderDelayMs,
            long unverifiedGraceMs,
            long armSettleGraceMs,
            float pickupDeltaThreshold
    ) {
        this.stationaryDurationMs = stationaryDurationMs;
        this.reminderDelayMs = reminderDelayMs;
        this.unverifiedGraceMs = unverifiedGraceMs;
        this.armSettleGraceMs = armSettleGraceMs;
        this.pickupDeltaThreshold = pickupDeltaThreshold;
    }

    public synchronized MonitorState getState() {
        return state;
    }

    public synchronized long getStationaryDurationMs() {
        return stationaryDurationMs;
    }

    public synchronized long getReminderDelayMs() {
        return reminderDelayMs;
    }

    public synchronized long getUnverifiedGraceMs() {
        return unverifiedGraceMs;
    }

    public synchronized long getRemainingUntilUnattendedMs(long nowMs) {
        if (state != MonitorState.ACTIVE_MONITORING) {
            return 0L;
        }
        long elapsed = Math.max(0L, nowMs - lastMovementAtMs);
        return Math.max(0L, stationaryDurationMs - elapsed);
    }

    public synchronized long getRemainingForActiveTimers(long nowMs) {
        if (state == MonitorState.ACTIVE_MONITORING) {
            return getRemainingUntilUnattendedMs(nowMs);
        }
        if (state == MonitorState.AWAITING_VERIFICATION) {
            return Math.max(0L, reminderDelayMs - Math.max(0L, nowMs - promptShownAtMs));
        }
        if (state == MonitorState.REMINDER_SENT) {
            return Math.max(0L, unverifiedGraceMs - Math.max(0L, nowMs - reminderSentAtMs));
        }
        return 0L;
    }

    public synchronized void arm(long nowMs) {
        state = MonitorState.ACTIVE_MONITORING;
        armedAtMs = nowMs;
        lastMovementAtMs = nowMs;
        unattendedAtMs = 0L;
        pickupDetectedAtMs = 0L;
        promptShownAtMs = 0L;
        reminderSentAtMs = 0L;
        lastPickupDelta = 0f;
    }

    /**
     * Restores persisted monitoring state across OS service restarts without resetting
     * stationary progress or duplicating verification prompts.
     */
    public synchronized void restore(
            MonitorState restoredState,
            long nowMs,
            long lastMovementElapsedAgoMs,
            long promptShownElapsedAgoMs,
            long reminderSentElapsedAgoMs
    ) {
        if (restoredState == null || restoredState == MonitorState.DISABLED) {
            arm(nowMs);
            return;
        }
        this.state = restoredState;
        this.armedAtMs = nowMs - Math.max(0L, lastMovementElapsedAgoMs);
        this.lastMovementAtMs = nowMs - Math.max(0L, lastMovementElapsedAgoMs);
        this.unattendedAtMs = (restoredState == MonitorState.UNATTENDED) ? nowMs : 0L;
        this.pickupDetectedAtMs = (restoredState == MonitorState.AWAITING_VERIFICATION
                || restoredState == MonitorState.REMINDER_SENT)
                ? nowMs - Math.max(0L, promptShownElapsedAgoMs)
                : 0L;
        this.promptShownAtMs = (restoredState == MonitorState.AWAITING_VERIFICATION
                || restoredState == MonitorState.REMINDER_SENT)
                ? nowMs - Math.max(0L, promptShownElapsedAgoMs)
                : 0L;
        this.reminderSentAtMs = (restoredState == MonitorState.REMINDER_SENT)
                ? nowMs - Math.max(0L, reminderSentElapsedAgoMs)
                : 0L;
    }

    public synchronized void disarm() {
        state = MonitorState.DISABLED;
        armedAtMs = 0L;
        lastMovementAtMs = 0L;
        unattendedAtMs = 0L;
        pickupDetectedAtMs = 0L;
        promptShownAtMs = 0L;
        reminderSentAtMs = 0L;
        lastPickupDelta = 0f;
    }

    /**
     * Handles an accelerometer movement spike exceeding the configured linear acceleration threshold.
     * Evaluates elapsed stationary timeout first so Doze-delayed timers never swallow a real pickup,
     * and immediately prompts verification upon pickup from UNATTENDED regardless of screen state.
     */
    public synchronized Action onMovementDetected(long nowMs, float deltaMagnitude, boolean screenInteractive) {
        if (state == MonitorState.DISABLED) {
            return Action.NONE;
        }
        if (state == MonitorState.ACTIVE_MONITORING
                && (nowMs - lastMovementAtMs) >= stationaryDurationMs) {
            state = MonitorState.UNATTENDED;
            unattendedAtMs = lastMovementAtMs + stationaryDurationMs;
        }
        if (deltaMagnitude < pickupDeltaThreshold) {
            return Action.NONE;
        }
        if (state == MonitorState.ACTIVE_MONITORING) {
            if (nowMs - armedAtMs >= armSettleGraceMs) {
                lastMovementAtMs = nowMs;
            }
            return Action.NONE;
        }
        if (state == MonitorState.UNATTENDED) {
            pickupDetectedAtMs = nowMs;
            lastPickupDelta = deltaMagnitude;
            state = MonitorState.AWAITING_VERIFICATION;
            promptShownAtMs = nowMs;
            reminderSentAtMs = 0L;
            return Action.PICKUP_AND_PROMPT_VERIFICATION;
        }
        // Already PICKUP_DETECTED / AWAITING_VERIFICATION / REMINDER_SENT: do not duplicate event.
        return Action.NONE;
    }

    /**
     * Handles screen activation (screen turned on or user present).
     * Never duplicates an already-shown verification prompt.
     */
    public synchronized Action onScreenBecameActive(long nowMs) {
        if (state == MonitorState.PICKUP_DETECTED) {
            state = MonitorState.AWAITING_VERIFICATION;
            promptShownAtMs = nowMs;
            reminderSentAtMs = 0L;
            return Action.SHOW_VERIFICATION_PROMPT;
        }
        return Action.NONE;
    }

    /**
     * Evaluates time-based transitions (5-minute stationary mark, 20-second reminder,
     * and final Unverified Activity fallback).
     */
    public synchronized Action evaluateTime(long nowMs) {
        if (state == MonitorState.ACTIVE_MONITORING) {
            if (nowMs - lastMovementAtMs >= stationaryDurationMs) {
                state = MonitorState.UNATTENDED;
                unattendedAtMs = nowMs;
                return Action.MARKED_UNATTENDED;
            }
            return Action.NONE;
        }
        if (state == MonitorState.AWAITING_VERIFICATION) {
            if (nowMs - promptShownAtMs >= reminderDelayMs) {
                state = MonitorState.REMINDER_SENT;
                reminderSentAtMs = nowMs;
                return Action.SEND_REMINDER;
            }
            return Action.NONE;
        }
        if (state == MonitorState.REMINDER_SENT) {
            if (nowMs - reminderSentAtMs >= unverifiedGraceMs) {
                resetToMonitoring(nowMs);
                return Action.MARK_UNVERIFIED;
            }
            return Action.NONE;
        }
        return Action.NONE;
    }

    /**
     * Called when the owner successfully enters their 4-digit PIN.
     */
    public synchronized void onOwnerVerified(long nowMs) {
        if (state != MonitorState.DISABLED) {
            resetToMonitoring(nowMs);
        }
    }

    private void resetToMonitoring(long nowMs) {
        state = MonitorState.ACTIVE_MONITORING;
        armedAtMs = nowMs;
        lastMovementAtMs = nowMs;
        unattendedAtMs = 0L;
        pickupDetectedAtMs = 0L;
        promptShownAtMs = 0L;
        reminderSentAtMs = 0L;
        lastPickupDelta = 0f;
    }
}
