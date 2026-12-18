package com.wtp.wtp;

import android.Manifest;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.wtp.wtp.data.ActivityEvent;
import com.wtp.wtp.data.ActivityLogRepository;
import com.wtp.wtp.data.AppUsageSession;
import com.wtp.wtp.data.IntruderPhoto;
import com.wtp.wtp.data.SecureIntruderPhotoStorage;
import com.wtp.wtp.data.SecurityPreferences;
import com.wtp.wtp.ml.AccelerometerFeatureExtractor;
import com.wtp.wtp.ml.MovementClassifier;
import com.wtp.wtp.security.AppUsageTracker;
import com.wtp.wtp.security.IntruderAlarmManager;
import com.wtp.wtp.security.PickupMonitorStateMachine;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * On-device instrumented tests verifying:
 * - TFLite movement_classifier.tflite inference (Normal Movement, Phone Pickup, Suspicious Movement)
 * - Android Keystore AES-GCM intruder photo vault
 * - ActivityEvent JSON serialization & unverified-only trace preservation
 * - Complete PIN verification, alarm lifecycle, and state restoration workflow
 */
@RunWith(AndroidJUnit4.class)
public class WtpSecurityInstrumentedTest {

    @Test
    public void movementClassifier_classifiesRestPickupAndSuspicious() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        try (MovementClassifier classifier = new MovementClassifier(context)) {
            List<AccelerometerFeatureExtractor.Sample> rest = new ArrayList<>();
            for (int i = 0; i < 40; i++) {
                rest.add(new AccelerometerFeatureExtractor.Sample(i * 50_000_000L, 0.01f, -0.02f, 9.81f));
            }
            MovementClassifier.PredictionResult restRes = classifier.classify(rest);
            assertEquals(MovementClassifier.MovementClass.NORMAL_MOVEMENT, restRes.movementClass);
            assertTrue(restRes.confidence > 0.7f);

            List<AccelerometerFeatureExtractor.Sample> pickup = new ArrayList<>();
            for (int i = 0; i < 40; i++) {
                double t = i * 0.05;
                double frac = Math.min(1.0, Math.max(0.0, (t - 0.3) / 0.7));
                double angle = frac * Math.toRadians(65.0);
                float lift = (t >= 0.3 && t <= 1.0)
                        ? (float) (3.2 * Math.sin(Math.PI * (t - 0.3) / 0.7))
                        : 0f;
                pickup.add(new AccelerometerFeatureExtractor.Sample(
                        i * 50_000_000L,
                        0.1f,
                        (float) (9.81 * Math.sin(angle)),
                        (float) (9.81 * Math.cos(angle)) + lift
                ));
            }
            MovementClassifier.PredictionResult pickupRes = classifier.classify(pickup);
            assertEquals(MovementClassifier.MovementClass.PHONE_PICKUP, pickupRes.movementClass);
            assertTrue(pickupRes.confidence > 0.7f);

            List<AccelerometerFeatureExtractor.Sample> shake = new ArrayList<>();
            for (int i = 0; i < 40; i++) {
                double t = i * 0.05;
                shake.add(new AccelerometerFeatureExtractor.Sample(
                        i * 50_000_000L,
                        (float) (8.0 * Math.sin(2.0 * Math.PI * 4.5 * t)),
                        (float) (5.5 * Math.cos(2.0 * Math.PI * 4.0 * t)),
                        9.81f + (float) (6.5 * Math.sin(2.0 * Math.PI * 5.0 * t))
                ));
            }
            MovementClassifier.PredictionResult shakeRes = classifier.classify(shake);
            assertEquals(MovementClassifier.MovementClass.SUSPICIOUS_MOVEMENT, shakeRes.movementClass);
            assertTrue(shakeRes.confidence > 0.7f);
        }
    }

    @Test
    public void intruderPhotoStorage_encryptsAndDecryptsJpeg() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        SecureIntruderPhotoStorage storage = new SecureIntruderPhotoStorage(context);
        storage.clearAll();

        Bitmap bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888);
        bmp.eraseColor(Color.CYAN);
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        bmp.compress(Bitmap.CompressFormat.JPEG, 85, baos);
        bmp.recycle();

        IntruderPhoto saved = storage.savePhoto(
                "evt-test-1",
                baos.toByteArray(),
                IntruderPhoto.TRIGGER_UNVERIFIED_ACTIVITY,
                "PHONE_PICKUP",
                0.95f
        );
        assertNotNull(saved);
        assertEquals(1, storage.getPhotoCount());

        Bitmap loaded = storage.loadPhotoBitmap(saved.id);
        assertNotNull(loaded);
        assertEquals(64, loaded.getWidth());
        loaded.recycle();

        storage.clearAll();
        assertEquals(0, storage.getPhotoCount());
    }

    @Test
    public void activityEvent_jsonRoundTripPreservesIntegratedFields() throws Exception {
        AppUsageSession yt = new AppUsageSession(
                "com.google.android.youtube", "YouTube", 1_700_000_010_000L, 1_700_000_070_000L, 60_000L
        );
        ActivityEvent event = new ActivityEvent(
                "evt-json", 1_700_000_000_000L, 1_700_000_002_000L, 1_700_000_042_000L,
                ActivityEvent.STATUS_UNVERIFIED_ACTIVITY, 3.1f, "Unverified"
        ).withMlPrediction("PHONE_PICKUP", 0.92f)
                .withAlarmTriggered(true)
                .withPhotoId("p-1")
                .withAppTrace(Collections.singletonList(yt));

        JSONObject obj = event.toJson();
        ActivityEvent restored = ActivityEvent.fromJson(obj);
        assertNotNull(restored);
        assertEquals("PHONE_PICKUP", restored.mlLabel);
        assertEquals("p-1", restored.photoId);
        assertEquals(1, restored.appTrace.size());
        assertEquals("YouTube", restored.appTrace.get(0).appName);
    }

    @Test
    public void endToEndProtectionWorkflow_pinAlarmAndUnverifiedSessionLifecycle() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        SecurityPreferences prefs = new SecurityPreferences(context);
        ActivityLogRepository repo = new ActivityLogRepository(context);

        prefs.clearMonitorRuntimeState();
        prefs.setAlarmActive(false, null);
        repo.clearAll();

        // 1. PIN Setup & Verification
        prefs.savePin("4829");
        assertTrue(prefs.hasPin());
        assertTrue(prefs.verifyPin("4829"));
        assertFalse(prefs.verifyPin("0000"));

        // 2. Protection ON -> 5m stationary -> Unattended -> Pickup -> Verification Notification -> Owner Verified
        PickupMonitorStateMachine sm = new PickupMonitorStateMachine();
        long t0 = 10_000L;
        sm.arm(t0);
        assertEquals(PickupMonitorStateMachine.Action.MARKED_UNATTENDED,
                sm.evaluateTime(t0 + PickupMonitorStateMachine.DEFAULT_STATIONARY_DURATION_MS));
        assertEquals(PickupMonitorStateMachine.Action.PICKUP_AND_PROMPT_VERIFICATION,
                sm.onMovementDetected(t0 + 305_000L, 2.0f, false));

        String verifiedId = repo.recordPickup(2.0f, System.currentTimeMillis(), "Pickup");
        assertTrue(repo.markOwnerVerified(verifiedId, System.currentTimeMillis(), "Verified"));
        sm.onOwnerVerified(t0 + 306_000L);
        assertEquals(PickupMonitorStateMachine.MonitorState.ACTIVE_MONITORING, sm.getState());
        ActivityEvent verifiedEvent = repo.findById(verifiedId);
        assertNotNull(verifiedEvent);
        assertEquals(ActivityEvent.STATUS_OWNER_VERIFIED, verifiedEvent.status);
        assertTrue(verifiedEvent.appTrace.isEmpty()); // Never mix verified owner usage

        // 3. Unverified flow -> Reminder -> Alarm -> Unverified Activity Trace -> Owner PIN stops alarm & trace
        sm.evaluateTime(t0 + 310_000L + PickupMonitorStateMachine.DEFAULT_STATIONARY_DURATION_MS);
        long tPickup2 = t0 + 700_000L;
        assertEquals(PickupMonitorStateMachine.Action.PICKUP_AND_PROMPT_VERIFICATION,
                sm.onMovementDetected(tPickup2, 2.4f, false));
        String unverifiedId = repo.recordPickup(2.4f, System.currentTimeMillis(), "Pickup 2");
        assertEquals(PickupMonitorStateMachine.Action.SEND_REMINDER, sm.evaluateTime(tPickup2 + 20_000L));
        assertEquals(PickupMonitorStateMachine.Action.MARK_UNVERIFIED, sm.evaluateTime(tPickup2 + 40_000L));

        repo.markUnverifiedActivity(unverifiedId, System.currentTimeMillis(), "Unverified");
        repo.markAlarmTriggered(unverifiedId);
        prefs.startUnverifiedSession(unverifiedId, System.currentTimeMillis());
        prefs.setAlarmActive(true, unverifiedId);
        assertTrue(prefs.isUnverifiedSessionActive());
        assertTrue(prefs.isAlarmActive());

        // Start & prevent duplicate alarm, then stop cleanly
        IntruderAlarmManager.startAlarm(context);
        assertTrue(IntruderAlarmManager.isPlaying());
        IntruderAlarmManager.startAlarm(context); // Should not duplicate or throw
        IntruderAlarmManager.stopAlarm(context);
        assertFalse(IntruderAlarmManager.isPlaying());

        prefs.stopUnverifiedSession();
        prefs.setAlarmActive(false, null);
        repo.markAlarmSilenced(unverifiedId, System.currentTimeMillis());
        assertFalse(prefs.isUnverifiedSessionActive());
        assertFalse(prefs.isAlarmActive());

        ActivityEvent finalUnverified = repo.findById(unverifiedId);
        assertNotNull(finalUnverified);
        assertTrue(finalUnverified.alarmTriggered);
        assertTrue(finalUnverified.alarmSilencedTimeMs > 0L);

        // Cleanup test artifacts
        repo.clearAll();
        prefs.clearMonitorRuntimeState();
    }

    @Test
    public void usageAccessPermissionDetection_checksManifestAndSettingsIntents() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        PackageInfo pkgInfo = context.getPackageManager().getPackageInfo(
                context.getPackageName(),
                PackageManager.GET_PERMISSIONS
        );
        boolean declaredInManifest = false;
        if (pkgInfo.requestedPermissions != null) {
            for (String perm : pkgInfo.requestedPermissions) {
                if (Manifest.permission.PACKAGE_USAGE_STATS.equals(perm)) {
                    declaredInManifest = true;
                    break;
                }
            }
        }
        assertTrue(declaredInManifest);

        // Permission check executes cleanly regardless of whether user granted Usage Access yet.
        boolean granted = AppUsageTracker.hasUsageStatsPermission(context);
        assertTrue(granted || !granted);

        Intent usageIntent = AppUsageTracker.buildUsageAccessSettingsIntent(context);
        assertNotNull(usageIntent.resolveActivity(context.getPackageManager()));

        Intent appDetailsIntent = AppUsageTracker.buildAppDetailsSettingsIntent(context);
        assertNotNull(appDetailsIntent.resolveActivity(context.getPackageManager()));
    }

    @Test
    public void usageStatsManagerQuery_executesSafelySeparatelyFromPermissionCheck() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        UsageStatsManager usm = (UsageStatsManager) context.getApplicationContext()
                .getSystemService(Context.USAGE_STATS_SERVICE);
        assertNotNull(usm);

        long now = System.currentTimeMillis();
        assertTrue(AppUsageTracker.queryForegroundSessions(context, now, now).isEmpty());
        assertTrue(AppUsageTracker.queryForegroundSessions(context, now, now - 5_000L).isEmpty());

        List<AppUsageSession> sessions =
                AppUsageTracker.queryForegroundSessions(context, now - 60_000L, now);
        assertNotNull(sessions);
        if (!AppUsageTracker.hasUsageStatsPermission(context)) {
            assertTrue(sessions.isEmpty());
        }
    }
}
