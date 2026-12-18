package com.wtp.wtp.ml;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Unit tests for AccelerometerFeatureExtractor verifying 18-feature kinematic extraction
 * for Normal Movement, Phone Pickup, and Suspicious Movement windows.
 */
public class AccelerometerFeatureExtractorTest {

    @Test(expected = IllegalArgumentException.class)
    public void extractFeatures_rejectsInsufficientSamples() {
        List<AccelerometerFeatureExtractor.Sample> shortWindow = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            shortWindow.add(new AccelerometerFeatureExtractor.Sample(i * 50_000_000L, 0f, 0f, 9.81f));
        }
        AccelerometerFeatureExtractor.extractFeatures(shortWindow);
    }

    @Test
    public void extractFeatures_distinguishesRestPickupAndSuspiciousKinematics() {
        // 1. Normal stationary window (flat on desk)
        List<AccelerometerFeatureExtractor.Sample> rest = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            long ts = i * 50_000_000L;
            rest.add(new AccelerometerFeatureExtractor.Sample(ts, 0.02f, -0.01f, 9.81f));
        }
        float[] restFeat = AccelerometerFeatureExtractor.extractFeatures(rest);
        assertEquals(AccelerometerFeatureExtractor.NUM_FEATURES, restFeat.length);
        for (float f : restFeat) {
            assertTrue(Float.isFinite(f));
        }

        // 2. Phone Pickup window (flat -> rotated 60 deg -> held)
        List<AccelerometerFeatureExtractor.Sample> pickup = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            long ts = i * 50_000_000L;
            double t = i * 0.05;
            double frac = Math.min(1.0, Math.max(0.0, (t - 0.3) / 0.7));
            double angle = frac * Math.toRadians(60.0);
            float lift = (t >= 0.3 && t <= 1.0)
                    ? (float) (3.0 * Math.sin(Math.PI * (t - 0.3) / 0.7))
                    : 0f;
            float ay = (float) (9.81 * Math.sin(angle));
            float az = (float) (9.81 * Math.cos(angle)) + lift;
            pickup.add(new AccelerometerFeatureExtractor.Sample(ts, 0.1f, ay, az));
        }
        float[] pickupFeat = AccelerometerFeatureExtractor.extractFeatures(pickup);
        // Feature 9 is tilt_angle_delta
        assertTrue(pickupFeat[9] > 35f);
        assertTrue(restFeat[9] < 2f);
        assertTrue(pickupFeat[2] > restFeat[2]); // max_linear

        // 3. Suspicious shaking/snatch window
        List<AccelerometerFeatureExtractor.Sample> shake = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            long ts = i * 50_000_000L;
            double t = i * 0.05;
            float ax = (float) (7.5 * Math.sin(2.0 * Math.PI * 4.5 * t));
            float ay = (float) (5.0 * Math.cos(2.0 * Math.PI * 4.0 * t));
            float az = 9.81f + (float) (6.0 * Math.sin(2.0 * Math.PI * 5.0 * t));
            shake.add(new AccelerometerFeatureExtractor.Sample(ts, ax, ay, az));
        }
        float[] shakeFeat = AccelerometerFeatureExtractor.extractFeatures(shake);
        assertTrue(shakeFeat[5] > pickupFeat[5]); // rms_linear higher in vigorous shake
        assertTrue(shakeFeat[8] > pickupFeat[8]); // max_jerk higher in vigorous shake
    }
}
