package com.wtp.wtp.security;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;

import com.wtp.wtp.data.SecureFaceStorage;
import com.wtp.wtp.data.SecurityPreferences;
import com.wtp.wtp.ui.common.CyberAnimUtils;
import com.wtp.wtp.ui.face.FaceVerificationActivity;

/**
 * Coordinates automatic owner face verification when Protection is ON and movement is detected.
 * Designed as a reusable verification contract for Phase 3 background protection monitoring.
 */
public final class OwnerVerificationCoordinator {

    public static final String TRIGGER_MANUAL = "MANUAL";
    public static final String TRIGGER_MOVEMENT_AUTO = "MOVEMENT_AUTO";
    private static final long AUTO_TRIGGER_DEBOUNCE_MS = 12_000L;

    private final SecurityPreferences securityPreferences;
    private final SecureFaceStorage faceStorage;

    private boolean verificationInProgress = false;
    private long lastAutoLaunchMs = 0L;

    public OwnerVerificationCoordinator(Context context) {
        this.securityPreferences = new SecurityPreferences(context);
        this.faceStorage = new SecureFaceStorage(context);
    }

    public boolean canAutoVerify() {
        return canTriggerAutoVerification(
                securityPreferences.isProtectionEnabled(),
                faceStorage.isOwnerRegistered(),
                verificationInProgress,
                lastAutoLaunchMs,
                System.currentTimeMillis()
        );
    }

    public void setVerificationInProgress(boolean inProgress) {
        this.verificationInProgress = inProgress;
    }

    public boolean triggerMovementVerification(Activity hostActivity) {
        if (!canAutoVerify() || hostActivity == null || hostActivity.isFinishing()) {
            return false;
        }
        verificationInProgress = true;
        lastAutoLaunchMs = System.currentTimeMillis();
        Intent intent = buildVerificationIntent(hostActivity, TRIGGER_MOVEMENT_AUTO);
        CyberAnimUtils.navigateWithFade(hostActivity, intent, false);
        return true;
    }

    public static Intent buildVerificationIntent(Context context, String triggerReason) {
        Intent intent = new Intent(context, FaceVerificationActivity.class);
        intent.putExtra(FaceVerificationActivity.EXTRA_TRIGGER_REASON, triggerReason);
        return intent;
    }

    public static boolean canTriggerAutoVerification(
            boolean protectionEnabled,
            boolean ownerFaceRegistered,
            boolean verificationInProgress,
            long lastTriggerMs,
            long nowMs
    ) {
        if (!protectionEnabled || !ownerFaceRegistered || verificationInProgress) {
            return false;
        }
        return lastTriggerMs == 0L || (nowMs - lastTriggerMs) >= AUTO_TRIGGER_DEBOUNCE_MS;
    }
}
