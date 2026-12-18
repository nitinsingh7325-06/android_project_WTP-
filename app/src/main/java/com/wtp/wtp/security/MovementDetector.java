package com.wtp.wtp.security;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;

import com.wtp.wtp.ml.AccelerometerFeatureExtractor;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Detects physical phone movement and gentle pickups using the device accelerometer
 * via gravity-filtered linear acceleration, orientation-tilt tracking against a resting
 * gravity baseline, cooldown throttling, and a rolling 2.2-second window for TFLite.
 */
public final class MovementDetector implements SensorEventListener {

    public interface Listener {
        void onMovementDetected(float deltaMagnitude);
    }

    public static final float DEFAULT_MOVEMENT_THRESHOLD = 1.35f;
    public static final float STRONG_MOVEMENT_THRESHOLD = 2.6f;
    public static final float TILT_PICKUP_DEGREES = 18.0f;
    public static final long DEFAULT_COOLDOWN_MS = 10_000L;
    private static final int WARMUP_SAMPLES = 4;
    private static final float GRAVITY_ALPHA = 0.82f;
    private static final double LIVE_GRAVITY_TAU_SEC = 0.45;
    private static final long WINDOW_DURATION_NS = 2_200_000_000L;
    private static final int MAX_WINDOW_SAMPLES = 70;

    private final SensorManager sensorManager;
    private final Sensor accelerometer;
    private final Listener listener;
    private final long cooldownMs;

    private final float[] gravity = new float[3];
    private final float[] restingGravity = new float[3];
    private boolean hasRestingGravity = false;
    private long lastTimestampNs = 0L;

    private final Deque<AccelerometerFeatureExtractor.Sample> sampleWindow = new ArrayDeque<>();
    private int sampleCount = 0;
    private int consecutiveMotionHits = 0;
    private long lastTriggerTimeMs = 0L;
    private boolean isListening = false;

    public MovementDetector(Context context, Listener listener) {
        this(context, listener, DEFAULT_COOLDOWN_MS);
    }

    public MovementDetector(Context context, Listener listener, long cooldownMs) {
        this.sensorManager = (SensorManager) context.getApplicationContext()
                .getSystemService(Context.SENSOR_SERVICE);
        this.accelerometer = sensorManager != null
                ? sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
                : null;
        this.listener = listener;
        this.cooldownMs = cooldownMs;
    }

    public boolean isSensorAvailable() {
        return accelerometer != null;
    }

    public boolean start() {
        if (isListening || sensorManager == null || accelerometer == null) {
            return false;
        }
        sampleCount = 0;
        consecutiveMotionHits = 0;
        hasRestingGravity = false;
        lastTimestampNs = 0L;
        synchronized (sampleWindow) {
            sampleWindow.clear();
        }
        isListening = sensorManager.registerListener(
                this,
                accelerometer,
                SensorManager.SENSOR_DELAY_UI
        );
        return isListening;
    }

    public void stop() {
        if (isListening && sensorManager != null) {
            sensorManager.unregisterListener(this);
        }
        isListening = false;
        sampleCount = 0;
        consecutiveMotionHits = 0;
        hasRestingGravity = false;
        lastTimestampNs = 0L;
        synchronized (sampleWindow) {
            sampleWindow.clear();
        }
    }

    public void resetRestingReference() {
        if (sampleCount > 0) {
            restingGravity[0] = gravity[0];
            restingGravity[1] = gravity[1];
            restingGravity[2] = gravity[2];
            hasRestingGravity = true;
        } else {
            hasRestingGravity = false;
        }
    }

    public List<AccelerometerFeatureExtractor.Sample> getWindowSnapshot() {
        synchronized (sampleWindow) {
            return new ArrayList<>(sampleWindow);
        }
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event == null || event.sensor.getType() != Sensor.TYPE_ACCELEROMETER) {
            return;
        }
        float x = event.values[0];
        float y = event.values[1];
        float z = event.values[2];

        synchronized (sampleWindow) {
            sampleWindow.addLast(new AccelerometerFeatureExtractor.Sample(event.timestamp, x, y, z));
            long cutoff = event.timestamp - WINDOW_DURATION_NS;
            while (sampleWindow.size() > MAX_WINDOW_SAMPLES
                    || (!sampleWindow.isEmpty() && sampleWindow.peekFirst().timestampNs < cutoff)) {
                sampleWindow.removeFirst();
            }
        }

        if (sampleCount == 0) {
            gravity[0] = x;
            gravity[1] = y;
            gravity[2] = z;
            lastTimestampNs = event.timestamp;
            sampleCount++;
            return;
        }

        double dtSec = Math.max(0.01, Math.min(0.5, (event.timestamp - lastTimestampNs) / 1_000_000_000.0));
        lastTimestampNs = event.timestamp;
        float alpha = (float) Math.exp(-dtSec / LIVE_GRAVITY_TAU_SEC);
        float delta = computeLinearDeltaWithAlpha(x, y, z, gravity, alpha);
        sampleCount++;

        if (sampleCount <= WARMUP_SAMPLES) {
            if (sampleCount == WARMUP_SAMPLES) {
                restingGravity[0] = gravity[0];
                restingGravity[1] = gravity[1];
                restingGravity[2] = gravity[2];
                hasRestingGravity = true;
            }
            return;
        }

        float tiltDegrees = hasRestingGravity
                ? computeAngleDegrees(restingGravity[0], restingGravity[1], restingGravity[2],
                        gravity[0], gravity[1], gravity[2])
                : 0f;

        boolean triggered = false;
        float reportedDelta = delta;

        if (delta >= STRONG_MOVEMENT_THRESHOLD) {
            consecutiveMotionHits = 2;
            triggered = true;
        } else if (tiltDegrees >= TILT_PICKUP_DEGREES) {
            triggered = true;
            reportedDelta = Math.max(delta, DEFAULT_MOVEMENT_THRESHOLD + 0.25f);
        } else if (delta >= DEFAULT_MOVEMENT_THRESHOLD) {
            consecutiveMotionHits++;
            if (consecutiveMotionHits >= 2) {
                triggered = true;
            }
        } else {
            consecutiveMotionHits = Math.max(0, consecutiveMotionHits - 1);
        }

        if (triggered) {
            long now = System.currentTimeMillis();
            if (now - lastTriggerTimeMs >= cooldownMs) {
                lastTriggerTimeMs = now;
                consecutiveMotionHits = 0;
                restingGravity[0] = gravity[0];
                restingGravity[1] = gravity[1];
                restingGravity[2] = gravity[2];
                hasRestingGravity = true;
                if (listener != null) {
                    listener.onMovementDetected(reportedDelta);
                }
            }
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
        // No-op for accelerometer motion threshold detection.
    }

    /**
     * Updates a low-pass gravity estimate with default alpha and returns linear magnitude.
     */
    public static float computeLinearDelta(float x, float y, float z, float[] gravityState) {
        return computeLinearDeltaWithAlpha(x, y, z, gravityState, GRAVITY_ALPHA);
    }

    private static float computeLinearDeltaWithAlpha(
            float x, float y, float z, float[] gravityState, float alpha
    ) {
        gravityState[0] = alpha * gravityState[0] + (1f - alpha) * x;
        gravityState[1] = alpha * gravityState[1] + (1f - alpha) * y;
        gravityState[2] = alpha * gravityState[2] + (1f - alpha) * z;

        float dx = x - gravityState[0];
        float dy = y - gravityState[1];
        float dz = z - gravityState[2];
        return (float) Math.sqrt((double) dx * dx + (double) dy * dy + (double) dz * dz);
    }

    private static float computeAngleDegrees(
            float x1, float y1, float z1,
            float x2, float y2, float z2
    ) {
        double n1 = Math.sqrt((double) x1 * x1 + (double) y1 * y1 + (double) z1 * z1);
        double n2 = Math.sqrt((double) x2 * x2 + (double) y2 * y2 + (double) z2 * z2);
        if (n1 < 1e-4 || n2 < 1e-4) {
            return 0f;
        }
        double dot = ((double) x1 * x2 + (double) y1 * y2 + (double) z1 * z2) / (n1 * n2);
        double clamped = Math.max(-1.0, Math.min(1.0, dot));
        return (float) Math.toDegrees(Math.acos(clamped));
    }
}
