package com.wtp.wtp.ui.pin;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.widget.ImageButton;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.StringRes;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.wtp.wtp.R;
import com.wtp.wtp.data.ActivityEvent;
import com.wtp.wtp.data.ActivityLogRepository;
import com.wtp.wtp.data.AppUsageSession;
import com.wtp.wtp.data.IntruderPhoto;
import com.wtp.wtp.data.SecureIntruderPhotoStorage;
import com.wtp.wtp.data.SecurityPreferences;
import com.wtp.wtp.security.AppUsageTracker;
import com.wtp.wtp.security.IntruderAlarmManager;
import com.wtp.wtp.security.IntruderCameraCapturer;
import com.wtp.wtp.security.ProtectionMonitorService;
import com.wtp.wtp.security.ProtectionNotificationHelper;
import com.wtp.wtp.ui.common.CyberAnimUtils;
import com.wtp.wtp.ui.common.UsageAccessSettingsHelper;
import com.wtp.wtp.ui.dashboard.DashboardActivity;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Glassmorphic 4-digit Security PIN screen handling:
 * - Initial onboarding PIN setup (2-step create + confirm)
 * - Updating an existing PIN from Settings
 * - Ownership Verification launched from notifications/dashboard, including
 *   stopping the active intruder alarm upon valid owner PIN entry and
 *   capturing encrypted CameraX evidence on unverified activity / wrong PIN attempts.
 */
public class PinSetupActivity extends AppCompatActivity {

    public static final String EXTRA_CHANGE_MODE = "extra_change_mode";
    public static final String EXTRA_VERIFY_MODE = "extra_verify_mode";
    public static final String EXTRA_EVENT_ID = "extra_event_id";
    public static final String EXTRA_ALARM_ACTIVE = "extra_alarm_active";
    public static final String EXTRA_CAPTURE_INTRUDER = "extra_capture_intruder";
    public static final String EXTRA_DISARM_AFTER_VERIFY = "extra_disarm_after_verify";
    private static final int PIN_LENGTH = 4;

    private static final int[] DIGIT_KEY_IDS = {
            R.id.key0, R.id.key1, R.id.key2, R.id.key3, R.id.key4,
            R.id.key5, R.id.key6, R.id.key7, R.id.key8, R.id.key9
    };

    private SecurityPreferences preferences;
    private ActivityLogRepository logRepository;
    private SecureIntruderPhotoStorage photoStorage;
    private IntruderCameraCapturer cameraCapturer;
    private boolean isChangeMode;
    private boolean isVerifyMode;
    private boolean isAlarmMode;
    private boolean captureOnStart;
    private boolean disarmAfterVerify;
    private String targetEventId;

    private ActivityResultLauncher<Intent> usageAccessSetupLauncher;
    private ActivityResultLauncher<Intent> appDetailsSetupLauncher;

    private boolean isConfirmStep = false;
    private boolean isTransitioning = false;
    private boolean alertReceiverRegistered = false;
    private String firstPin = "";
    private final StringBuilder currentInput = new StringBuilder();

    private View[] pinDots;
    private View dotsContainer;
    private ImageButton btnBack;
    private TextView tvStepBadge;
    private TextView tvTitle;
    private TextView tvSubtitle;
    private TextView tvEventContext;
    private TextView tvStatusMsg;

    private final BroadcastReceiver unverifiedAlertReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (!isVerifyMode || isFinishing() || isDestroyed()) {
                return;
            }
            String alertEventId = intent != null
                    ? intent.getStringExtra(ProtectionMonitorService.EXTRA_EVENT_ID)
                    : null;
            if (!TextUtils.isEmpty(alertEventId)) {
                targetEventId = alertEventId;
            }
            isAlarmMode = true;
            applyStepTexts();
            captureIntruderPhoto(targetEventId, IntruderPhoto.TRIGGER_UNVERIFIED_ACTIVITY);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        usageAccessSetupLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> UsageAccessSettingsHelper.handleUsageAccessResult(
                        this,
                        appDetailsSetupLauncher,
                        false,
                        this::navigateToDashboardAfterSetup,
                        this::navigateToDashboardAfterSetup
                )
        );
        appDetailsSetupLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> UsageAccessSettingsHelper.handleAppDetailsResult(
                        this,
                        usageAccessSetupLauncher,
                        false,
                        this::navigateToDashboardAfterSetup,
                        this::navigateToDashboardAfterSetup
                )
        );
        setContentView(R.layout.activity_pin_setup);
        CyberAnimUtils.setupEdgeToEdge(this, R.id.pinSetupRoot);

        preferences = new SecurityPreferences(this);
        logRepository = new ActivityLogRepository(this);
        photoStorage = new SecureIntruderPhotoStorage(this);
        cameraCapturer = new IntruderCameraCapturer(this);

        btnBack = findViewById(R.id.btnPinBack);
        tvStepBadge = findViewById(R.id.tvPinStepBadge);
        tvTitle = findViewById(R.id.tvPinTitle);
        tvSubtitle = findViewById(R.id.tvPinSubtitle);
        tvEventContext = findViewById(R.id.tvPinEventContext);
        tvStatusMsg = findViewById(R.id.tvPinStatusMsg);
        dotsContainer = findViewById(R.id.pinDotsContainer);

        pinDots = new View[]{
                findViewById(R.id.pinDot1),
                findViewById(R.id.pinDot2),
                findViewById(R.id.pinDot3),
                findViewById(R.id.pinDot4)
        };

        readIntentExtras(getIntent());

        btnBack.setOnClickListener(v -> handleBackNavigation());
        setupKeypadListeners();
        applyStepTexts();
        updatePinDots(false);

        CyberAnimUtils.animateEntrance(findViewById(R.id.pinPromptGroup), 60L);
        CyberAnimUtils.animateEntrance(findViewById(R.id.pinKeypadInclude), 160L);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!alertReceiverRegistered) {
            ContextCompat.registerReceiver(
                    this,
                    unverifiedAlertReceiver,
                    new IntentFilter(ProtectionMonitorService.ACTION_UNVERIFIED_ALERT),
                    ContextCompat.RECEIVER_NOT_EXPORTED
            );
            alertReceiverRegistered = true;
        }
        isAlarmMode = isAlarmMode || preferences.isAlarmActive();
        if (isVerifyMode) {
            applyStepTexts();
            String pendingCaptureId = preferences.getPendingCaptureEventId();
            if (captureOnStart || !TextUtils.isEmpty(pendingCaptureId)) {
                captureOnStart = false;
                if (getIntent() != null) {
                    getIntent().removeExtra(EXTRA_CAPTURE_INTRUDER);
                }
                String captureEventId = !TextUtils.isEmpty(pendingCaptureId)
                        ? pendingCaptureId
                        : (!TextUtils.isEmpty(targetEventId) ? targetEventId : preferences.getAlarmEventId());
                captureIntruderPhoto(captureEventId, IntruderPhoto.TRIGGER_UNVERIFIED_ACTIVITY);
            }
        }
    }

    @Override
    protected void onPause() {
        if (alertReceiverRegistered) {
            unregisterReceiver(unverifiedAlertReceiver);
            alertReceiverRegistered = false;
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (cameraCapturer != null) {
            cameraCapturer.shutdown();
        }
        super.onDestroy();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        readIntentExtras(intent);
        currentInput.setLength(0);
        isTransitioning = false;
        hideStatusMessage();
        applyStepTexts();
        updatePinDots(false);
    }

    private void readIntentExtras(Intent intent) {
        isChangeMode = intent != null && intent.getBooleanExtra(EXTRA_CHANGE_MODE, false);
        isVerifyMode = intent != null && intent.getBooleanExtra(EXTRA_VERIFY_MODE, false);
        isAlarmMode = (intent != null && intent.getBooleanExtra(EXTRA_ALARM_ACTIVE, false))
                || preferences.isAlarmActive();
        captureOnStart = intent != null && intent.getBooleanExtra(EXTRA_CAPTURE_INTRUDER, false);
        disarmAfterVerify = intent != null && intent.getBooleanExtra(EXTRA_DISARM_AFTER_VERIFY, false);
        targetEventId = intent != null ? intent.getStringExtra(EXTRA_EVENT_ID) : null;

        if (isVerifyMode && !preferences.hasPin()) {
            // Fallback safely to PIN creation if somehow no PIN was configured yet.
            isVerifyMode = false;
        }
    }

    private void captureIntruderPhoto(String eventId, String triggerReason) {
        if (cameraCapturer == null || !IntruderCameraCapturer.hasCameraPermission(this)) {
            return;
        }
        if (IntruderPhoto.TRIGGER_UNVERIFIED_ACTIVITY.equals(triggerReason)
                && !TextUtils.isEmpty(eventId)
                && photoStorage.hasPhotoForEvent(eventId, IntruderPhoto.TRIGGER_UNVERIFIED_ACTIVITY)) {
            preferences.setPendingCaptureEventId(null);
            return;
        }
        cameraCapturer.captureFrontCameraPhoto(
                this,
                eventId,
                triggerReason,
                preferences.getLastMlLabel(),
                preferences.getLastMlConfidence(),
                new IntruderCameraCapturer.Callback() {
                    @Override
                    public void onCaptured(IntruderPhoto photo) {
                        if (!TextUtils.isEmpty(eventId)) {
                            ActivityEvent existing = logRepository.findById(eventId);
                            if (existing == null || TextUtils.isEmpty(existing.photoId)) {
                                logRepository.attachPhoto(eventId, photo.id);
                            }
                        }
                        if (IntruderPhoto.TRIGGER_UNVERIFIED_ACTIVITY.equals(triggerReason)) {
                            preferences.setPendingCaptureEventId(null);
                        }
                    }

                    @Override
                    public void onError(String reason) {
                        // Leave pending capture ID intact if OS blocked transient capture.
                    }
                }
        );
    }

    private void setupKeypadListeners() {
        for (int i = 0; i < DIGIT_KEY_IDS.length; i++) {
            final String digit = String.valueOf(i);
            View key = findViewById(DIGIT_KEY_IDS[i]);
            key.setOnClickListener(v -> {
                CyberAnimUtils.animatePressBounce(v);
                onDigitPressed(digit);
            });
        }

        findViewById(R.id.keyClear).setOnClickListener(v -> {
            CyberAnimUtils.animatePressBounce(v);
            onClearPressed();
        });

        findViewById(R.id.keyBackspace).setOnClickListener(v -> {
            CyberAnimUtils.animatePressBounce(v);
            onBackspacePressed();
        });
    }

    private void onDigitPressed(String digit) {
        if (isTransitioning || currentInput.length() >= PIN_LENGTH) {
            return;
        }
        hideStatusMessage();
        currentInput.append(digit);
        int filledIndex = currentInput.length() - 1;
        updatePinDots(false);
        CyberAnimUtils.animatePressBounce(pinDots[filledIndex]);

        if (currentInput.length() == PIN_LENGTH) {
            isTransitioning = true;
            CyberAnimUtils.runAfterDelay(dotsContainer, 180L, this::handlePinCompleted);
        }
    }

    private void onBackspacePressed() {
        if (isTransitioning || currentInput.length() == 0) {
            return;
        }
        hideStatusMessage();
        currentInput.deleteCharAt(currentInput.length() - 1);
        updatePinDots(false);
    }

    private void onClearPressed() {
        if (isTransitioning) {
            return;
        }
        hideStatusMessage();
        currentInput.setLength(0);
        updatePinDots(false);
    }

    private void handlePinCompleted() {
        String entered = currentInput.toString();

        if (isVerifyMode) {
            handleVerificationAttempt(entered);
            return;
        }

        if (!isConfirmStep) {
            firstPin = entered;
            currentInput.setLength(0);
            isConfirmStep = true;
            updatePinDots(false);
            CyberAnimUtils.crossFadeText(tvTitle, this::applyStepTexts);
            isTransitioning = false;
            return;
        }

        if (entered.equals(firstPin)) {
            preferences.savePin(entered);
            showSuccessMessage(R.string.pin_saved_success);
            CyberAnimUtils.runAfterDelay(dotsContainer, 360L, this::finishPinSetup);
        } else {
            showPinFailure(R.string.pin_mismatch_error);
        }
    }

    private void handleVerificationAttempt(String entered) {
        if (preferences.verifyPin(entered)) {
            long now = System.currentTimeMillis();
            String resolvedId = !TextUtils.isEmpty(targetEventId)
                    ? targetEventId
                    : preferences.getActiveEventId();
            String alarmEventId = preferences.getAlarmEventId();

            // Stop unverified activity tracking immediately upon correct owner PIN verification.
            boolean hadActiveUnverified = preferences.isUnverifiedSessionActive();
            String unverifiedTraceEventId = preferences.getUnverifiedSessionEventId();
            long unverifiedStartMs = preferences.getUnverifiedSessionStartMs();
            preferences.stopUnverifiedSession();
            if (hadActiveUnverified
                    && !TextUtils.isEmpty(unverifiedTraceEventId)
                    && unverifiedStartMs > 0L
                    && now > unverifiedStartMs
                    && AppUsageTracker.hasUsageStatsPermission(this)) {
                final Context appCtx = getApplicationContext();
                ExecutorService flushExec = Executors.newSingleThreadExecutor();
                flushExec.execute(() -> {
                    try {
                        List<AppUsageSession> sessions = AppUsageTracker.queryForegroundSessions(
                                appCtx,
                                unverifiedStartMs,
                                now
                        );
                        if (!sessions.isEmpty()) {
                            new ActivityLogRepository(appCtx).attachAppTrace(unverifiedTraceEventId, sessions);
                            appCtx.sendBroadcast(new Intent(ProtectionMonitorService.ACTION_STATE_CHANGED)
                                    .setPackage(appCtx.getPackageName()));
                        }
                    } finally {
                        flushExec.shutdown();
                    }
                });
            }

            logRepository.markOwnerVerified(
                    resolvedId,
                    now,
                    getString(R.string.activity_detail_owner_verified)
            );
            if (isAlarmMode || preferences.isAlarmActive()) {
                IntruderAlarmManager.stopAlarm(this);
                logRepository.markAlarmSilenced(
                        !TextUtils.isEmpty(alarmEventId) ? alarmEventId : resolvedId,
                        now
                );
                preferences.setAlarmActive(false, null);
                ProtectionNotificationHelper.cancelAlarmNotification(this);
            }
            preferences.setPendingCaptureEventId(null);
            preferences.setLastVerificationResult(SecurityPreferences.STATUS_OWNER_VERIFIED, 1.0f);

            if (disarmAfterVerify) {
                preferences.setProtectionEnabled(false);
                preferences.clearVerificationStatus();
                ProtectionMonitorService.stopMonitoring(this);
            } else {
                ProtectionMonitorService.notifyPinVerified(this, resolvedId);
            }

            showSuccessMessage(isAlarmMode ? R.string.pin_alarm_stopped_success : R.string.pin_verify_success);
            CyberAnimUtils.runAfterDelay(dotsContainer, 450L, this::finishVerification);
        } else {
            String captureTarget = !TextUtils.isEmpty(targetEventId)
                    ? targetEventId
                    : (!TextUtils.isEmpty(preferences.getActiveEventId())
                    ? preferences.getActiveEventId()
                    : preferences.getAlarmEventId());
            captureIntruderPhoto(captureTarget, IntruderPhoto.TRIGGER_WRONG_PIN);
            showPinFailure(R.string.pin_verify_wrong_error);
        }
    }

    private void showPinFailure(@StringRes int errorRes) {
        updatePinDots(true);
        CyberAnimUtils.shakeError(dotsContainer);
        showErrorMessage(errorRes);
        CyberAnimUtils.runAfterDelay(dotsContainer, 550L, () -> {
            currentInput.setLength(0);
            updatePinDots(false);
            isTransitioning = false;
        });
    }

    private void finishVerification() {
        setResult(RESULT_OK);
        if (isTaskRoot()) {
            Intent dashboardIntent = new Intent(this, DashboardActivity.class);
            dashboardIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            CyberAnimUtils.navigateWithFade(this, dashboardIntent, true);
        } else {
            CyberAnimUtils.finishWithFade(this);
        }
    }

    private void finishPinSetup() {
        if (isChangeMode) {
            setResult(RESULT_OK);
            CyberAnimUtils.finishWithFade(this);
            return;
        }
        if (!AppUsageTracker.hasUsageStatsPermission(this)
                && !preferences.hasPromptedUsageAccessSetup()) {
            preferences.setUsageAccessSetupPrompted(true);
            showInitialUsageAccessPrompt();
            return;
        }
        navigateToDashboardAfterSetup();
    }

    private void showInitialUsageAccessPrompt() {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.usage_setup_dialog_title)
                .setMessage(R.string.usage_setup_dialog_msg)
                .setCancelable(false)
                .setNegativeButton(R.string.usage_setup_skip_btn, (d, w) ->
                        navigateToDashboardAfterSetup())
                .setPositiveButton(R.string.usage_setup_allow_btn, (d, w) ->
                        launchUsageAccessSettingsForSetup())
                .show();
    }

    private void launchUsageAccessSettingsForSetup() {
        UsageAccessSettingsHelper.launchUsageAccessSettings(
                this,
                usageAccessSetupLauncher,
                () -> UsageAccessSettingsHelper.showBlockedFallback(
                        this,
                        null,
                        false,
                        false,
                        this::navigateToDashboardAfterSetup
                )
        );
    }

    private void navigateToDashboardAfterSetup() {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        Intent dashboardIntent = new Intent(this, DashboardActivity.class);
        dashboardIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        CyberAnimUtils.navigateWithFade(this, dashboardIntent, true);
    }

    private void handleBackNavigation() {
        if (isVerifyMode) {
            if (isTaskRoot()) {
                Intent dashboardIntent = new Intent(this, DashboardActivity.class);
                CyberAnimUtils.navigateWithFade(this, dashboardIntent, true);
            } else {
                CyberAnimUtils.finishWithFade(this);
            }
            return;
        }
        if (isConfirmStep && !isTransitioning) {
            isConfirmStep = false;
            firstPin = "";
            currentInput.setLength(0);
            hideStatusMessage();
            updatePinDots(false);
            CyberAnimUtils.crossFadeText(tvTitle, this::applyStepTexts);
        } else {
            CyberAnimUtils.finishWithFade(this);
        }
    }

    private void applyStepTexts() {
        if (isVerifyMode) {
            btnBack.setVisibility(View.VISIBLE);
            if (isAlarmMode) {
                tvStepBadge.setBackgroundResource(R.drawable.bg_badge_error);
                tvStepBadge.setTextColor(ContextCompat.getColor(this, R.color.cyber_error));
                tvStepBadge.setText(R.string.pin_alarm_active_badge);
                tvTitle.setText(R.string.pin_alarm_verify_title);
                tvSubtitle.setText(R.string.pin_alarm_verify_subtitle);
            } else {
                tvStepBadge.setBackgroundResource(R.drawable.bg_badge_blue);
                tvStepBadge.setTextColor(ContextCompat.getColor(this, R.color.cyber_cyan));
                tvStepBadge.setText(R.string.pin_verify_badge);
                tvTitle.setText(R.string.pin_verify_title);
                tvSubtitle.setText(R.string.pin_verify_subtitle);
            }
            bindEventContextBadge();
            return;
        }

        tvEventContext.setVisibility(View.GONE);
        tvStepBadge.setBackgroundResource(R.drawable.bg_badge_violet);
        tvStepBadge.setTextColor(ContextCompat.getColor(this, R.color.cyber_violet));

        if (!isConfirmStep) {
            btnBack.setVisibility(isChangeMode ? View.VISIBLE : View.INVISIBLE);
            tvStepBadge.setText(R.string.pin_step_1);
            tvTitle.setText(isChangeMode ? R.string.pin_change_title : R.string.pin_create_title);
            tvSubtitle.setText(isChangeMode ? R.string.pin_change_subtitle : R.string.pin_create_subtitle);
        } else {
            btnBack.setVisibility(View.VISIBLE);
            tvStepBadge.setText(R.string.pin_step_2);
            tvTitle.setText(R.string.pin_confirm_title);
            tvSubtitle.setText(R.string.pin_confirm_subtitle);
        }
    }

    private void bindEventContextBadge() {
        String lookupId = !TextUtils.isEmpty(targetEventId)
                ? targetEventId
                : (!TextUtils.isEmpty(preferences.getAlarmEventId())
                ? preferences.getAlarmEventId()
                : preferences.getActiveEventId());
        ActivityEvent matched = null;
        List<ActivityEvent> events = logRepository.getEvents();
        if (!TextUtils.isEmpty(lookupId)) {
            for (ActivityEvent event : events) {
                if (lookupId.equals(event.id)) {
                    matched = event;
                    break;
                }
            }
        }
        if (matched == null) {
            matched = logRepository.findLatestOpenEvent();
        }
        if (matched != null) {
            tvEventContext.setVisibility(View.VISIBLE);
            tvEventContext.setText(getString(
                    R.string.pin_verify_event_time_fmt,
                    matched.getFormattedDate() + " • " + matched.getFormattedTime()
            ));
        } else {
            tvEventContext.setVisibility(View.GONE);
        }
    }

    private void updatePinDots(boolean errorState) {
        int count = currentInput.length();
        for (int i = 0; i < pinDots.length; i++) {
            if (errorState) {
                pinDots[i].setBackgroundResource(R.drawable.bg_pin_dot_error);
            } else if (i < count) {
                pinDots[i].setBackgroundResource(R.drawable.bg_pin_dot_filled);
            } else {
                pinDots[i].setBackgroundResource(R.drawable.bg_pin_dot_empty);
            }
        }
    }

    private void showErrorMessage(@StringRes int msgRes) {
        tvStatusMsg.setTextColor(ContextCompat.getColor(this, R.color.cyber_error));
        tvStatusMsg.setText(msgRes);
        tvStatusMsg.setVisibility(View.VISIBLE);
    }

    private void showSuccessMessage(@StringRes int msgRes) {
        tvStatusMsg.setTextColor(ContextCompat.getColor(this, R.color.cyber_green));
        tvStatusMsg.setText(msgRes);
        tvStatusMsg.setVisibility(View.VISIBLE);
    }

    private void hideStatusMessage() {
        tvStatusMsg.setVisibility(View.INVISIBLE);
    }
}
