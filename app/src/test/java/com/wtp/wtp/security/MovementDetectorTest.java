package com.wtp.wtp.security;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Unit tests for accelerometer linear-delta filtering and auto-verification preconditions.
 */
public class MovementDetectorTest {

    @Test
    public void computeLinearDelta_staysLowAtRestAndSpikesOnMovement() {
        float[] gravity = new float[]{0f, 0f, 9.81f};
        float restDelta = MovementDetector.computeLinearDelta(0.02f, -0.01f, 9.80f, gravity);
        assertTrue(restDelta < MovementDetector.DEFAULT_MOVEMENT_THRESHOLD);

        float pickupDelta = MovementDetector.computeLinearDelta(3.8f, 2.4f, 12.9f, gravity);
        assertTrue(pickupDelta >= MovementDetector.DEFAULT_MOVEMENT_THRESHOLD);
    }

    @Test
    public void coordinator_enforcesProtectionRegistrationAndDebounce() {
        assertFalse(OwnerVerificationCoordinator.canTriggerAutoVerification(
                false, true, false, 0L, 20_000L));
        assertFalse(OwnerVerificationCoordinator.canTriggerAutoVerification(
                true, false, false, 0L, 20_000L));
        assertFalse(OwnerVerificationCoordinator.canTriggerAutoVerification(
                true, true, true, 0L, 20_000L));
        assertFalse(OwnerVerificationCoordinator.canTriggerAutoVerification(
                true, true, false, 15_000L, 20_000L));

        assertTrue(OwnerVerificationCoordinator.canTriggerAutoVerification(
                true, true, false, 0L, 20_000L));
        assertTrue(OwnerVerificationCoordinator.canTriggerAutoVerification(
                true, true, false, 5_000L, 20_000L));
    }
}
