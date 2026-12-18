package com.wtp.wtp.security;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * Unit tests verifying 5-minute stationary timeout (including Doze-delayed timer race fix),
 * immediate verification notification on pickup regardless of screen state, duplicate
 * notification prevention, 20-second reminder, and Unverified Activity fallback.
 */
public class PickupMonitorStateMachineTest {

    @Test
    public void stationaryFiveMinutes_marksUnattended_andMovementResetsTimer() {
        PickupMonitorStateMachine sm = new PickupMonitorStateMachine();
        long t0 = 10_000L;
        sm.arm(t0);
        assertEquals(PickupMonitorStateMachine.MonitorState.ACTIVE_MONITORING, sm.getState());

        // Move after 3 minutes -> resets 5-minute stationary timer
        long tMove = t0 + 180_000L;
        assertEquals(
                PickupMonitorStateMachine.Action.NONE,
                sm.onMovementDetected(tMove, 2.5f, false)
        );
        assertEquals(PickupMonitorStateMachine.MonitorState.ACTIVE_MONITORING, sm.getState());

        // At tMove + 4m59s -> still monitoring
        assertEquals(
                PickupMonitorStateMachine.Action.NONE,
                sm.evaluateTime(tMove + 299_000L)
        );
        assertEquals(PickupMonitorStateMachine.MonitorState.ACTIVE_MONITORING, sm.getState());

        // At tMove + 5m00s -> marked unattended
        assertEquals(
                PickupMonitorStateMachine.Action.MARKED_UNATTENDED,
                sm.evaluateTime(tMove + 300_000L)
        );
        assertEquals(PickupMonitorStateMachine.MonitorState.UNATTENDED, sm.getState());
    }

    @Test
    public void pickupAfterFiveMinutesEvenIfTimerDelayed_immediatelyPromptsWithoutDuplicates() {
        PickupMonitorStateMachine sm = new PickupMonitorStateMachine();
        long t0 = 1_000L;
        sm.arm(t0);

        // Doze delayed evaluateTime beyond 5m; physical pickup occurs at 5m05s with screen OFF
        long tPickup = t0 + PickupMonitorStateMachine.DEFAULT_STATIONARY_DURATION_MS + 5_000L;
        assertEquals(
                PickupMonitorStateMachine.Action.PICKUP_AND_PROMPT_VERIFICATION,
                sm.onMovementDetected(tPickup, 2.1f, false)
        );
        assertEquals(PickupMonitorStateMachine.MonitorState.AWAITING_VERIFICATION, sm.getState());

        // Repeated movement and subsequent screen-on / unlock broadcasts do not duplicate prompts
        assertEquals(
                PickupMonitorStateMachine.Action.NONE,
                sm.onMovementDetected(tPickup + 1_000L, 4.0f, true)
        );
        assertEquals(
                PickupMonitorStateMachine.Action.NONE,
                sm.onScreenBecameActive(tPickup + 2_000L)
        );
    }

    @Test
    public void unverifiedFlow_sendsReminderAt20s_thenSavesUnverifiedActivity() {
        PickupMonitorStateMachine sm = new PickupMonitorStateMachine();
        long t0 = 5_000L;
        sm.arm(t0);
        sm.evaluateTime(t0 + PickupMonitorStateMachine.DEFAULT_STATIONARY_DURATION_MS);

        long tPickup = t0 + 400_000L;
        assertEquals(
                PickupMonitorStateMachine.Action.PICKUP_AND_PROMPT_VERIFICATION,
                sm.onMovementDetected(tPickup, 2.8f, true)
        );
        assertEquals(PickupMonitorStateMachine.MonitorState.AWAITING_VERIFICATION, sm.getState());

        // Before 20s -> still awaiting
        assertEquals(PickupMonitorStateMachine.Action.NONE, sm.evaluateTime(tPickup + 19_000L));

        // At 20s -> send single reminder
        assertEquals(
                PickupMonitorStateMachine.Action.SEND_REMINDER,
                sm.evaluateTime(tPickup + 20_000L)
        );
        assertEquals(PickupMonitorStateMachine.MonitorState.REMINDER_SENT, sm.getState());

        // Another 20s without verification -> save as Unverified Activity & return to monitoring
        assertEquals(
                PickupMonitorStateMachine.Action.MARK_UNVERIFIED,
                sm.evaluateTime(tPickup + 40_000L)
        );
        assertEquals(PickupMonitorStateMachine.MonitorState.ACTIVE_MONITORING, sm.getState());
    }

    @Test
    public void ownerPinVerified_resetsToMonitoringWithoutReminder() {
        PickupMonitorStateMachine sm = new PickupMonitorStateMachine();
        long t0 = 1_000L;
        sm.arm(t0);
        sm.evaluateTime(t0 + PickupMonitorStateMachine.DEFAULT_STATIONARY_DURATION_MS);

        long tPickup = t0 + 320_000L;
        sm.onMovementDetected(tPickup, 2.7f, false);
        assertEquals(PickupMonitorStateMachine.MonitorState.AWAITING_VERIFICATION, sm.getState());

        long tVerified = tPickup + 6_000L;
        sm.onOwnerVerified(tVerified);
        assertEquals(PickupMonitorStateMachine.MonitorState.ACTIVE_MONITORING, sm.getState());
        assertEquals(PickupMonitorStateMachine.Action.NONE, sm.evaluateTime(tVerified + 25_000L));
    }

    @Test
    public void restore_preservesUnattendedAndAwaitingVerificationAcrossRestart() {
        PickupMonitorStateMachine sm = new PickupMonitorStateMachine();
        long now = 500_000L;
        sm.restore(PickupMonitorStateMachine.MonitorState.UNATTENDED, now, 310_000L, 0L, 0L);
        assertEquals(PickupMonitorStateMachine.MonitorState.UNATTENDED, sm.getState());
        assertEquals(
                PickupMonitorStateMachine.Action.PICKUP_AND_PROMPT_VERIFICATION,
                sm.onMovementDetected(now + 2_000L, 2.2f, false)
        );

        PickupMonitorStateMachine sm2 = new PickupMonitorStateMachine();
        sm2.restore(PickupMonitorStateMachine.MonitorState.AWAITING_VERIFICATION, now, 310_000L, 12_000L, 0L);
        assertEquals(8_000L, sm2.getRemainingForActiveTimers(now));
        assertEquals(PickupMonitorStateMachine.Action.SEND_REMINDER, sm2.evaluateTime(now + 8_000L));
    }

    @Test
    public void disarm_blocksAllTransitions() {
        PickupMonitorStateMachine sm = new PickupMonitorStateMachine();
        sm.arm(1_000L);
        sm.disarm();
        assertEquals(PickupMonitorStateMachine.MonitorState.DISABLED, sm.getState());
        assertEquals(PickupMonitorStateMachine.Action.NONE, sm.onMovementDetected(5_000L, 5.0f, true));
        assertEquals(PickupMonitorStateMachine.Action.NONE, sm.onScreenBecameActive(6_000L));
        assertEquals(PickupMonitorStateMachine.Action.NONE, sm.evaluateTime(500_000L));
    }
}
