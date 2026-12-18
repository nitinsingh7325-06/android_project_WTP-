package com.wtp.wtp.ui.dashboard;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.ColorStateList;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.ColorRes;
import androidx.annotation.DrawableRes;
import androidx.annotation.StringRes;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.wtp.wtp.R;
import com.wtp.wtp.data.ActivityLogRepository;
import com.wtp.wtp.data.IntruderPhoto;
import com.wtp.wtp.data.SecureFaceStorage;
import com.wtp.wtp.data.SecureIntruderPhotoStorage;
import com.wtp.wtp.data.SecurityPreferences;
import com.wtp.wtp.ml.MovementClassifier;
import com.wtp.wtp.security.IntruderAlarmManager;
import com.wtp.wtp.security.IntruderCameraCapturer;
import com.wtp.wtp.security.OwnerVerificationCoordinator;
import com.wtp.wtp.security.PickupMonitorStateMachine;
import com.wtp.wtp.security.ProtectionMonitorService;
import com.wtp.wtp.security.ProtectionNotificationHelper;
import com.wtp.wtp.ui.common.CyberAnimUtils;
import com.wtp.wtp.ui.common.ProtectionIndicatorView;
import com.wtp.wtp.ui.face.FaceRegistrationActivity;
import com.wtp.wtp.ui.modules.ActivityHistoryActivity;
import com.wtp.wtp.ui.modules.AppUsageActivity;
import com.wtp.wtp.ui.modules.IntruderGalleryActivity;
import com.wtp.wtp.ui.modules.SettingsActivity;
import com.wtp.wtp.ui.pin.PinSetupActivity;

import java.util.Locale;

/**
 * Futuristic cybersecurity command dashboard for WTP – Who Touched My Phone:
 * Protection ON/OFF control, live TFLite movement telemetry, alarm state & PIN silencing,
 * preserved Owner Face ID tools, and glassmorphism module cards.
 */
public class DashboardActivity extends AppCompatActivity {

    private SecurityPreferences preferences;
    private SecureFaceStorage faceStorage;
    private ActivityLogRepository logRepository;
    private SecureIntruderPhotoStorage photoStorage;
    private IntruderCameraCapturer cameraCapturer;

    private MaterialCardView cardProtectionHero;
    private View notifPermissionBanner;
    private View btnAllowNotifications;
    private ProtectionIndicatorView protectionIndicatorView;
    private View btnProtectionToggle;
    private ImageView ivPowerIcon;
    private TextView tvPowerLabel;
    private TextView tvStatusPill;
    private TextView tvProtectionTitle;
    private TextView tvProtectionDesc;
    private View telemetryStrip;
    private View telemetryDot;
    private TextView tvTelemetryStatus;
    private MaterialButton btnStopAlarm;
    private TextView tvLastToggled;
    private TextView tvPinVaultBadge;
    private ImageView ivOwnerFaceIcon;
    private TextView tvOwnerFaceStatus;
    private TextView btnOwnerFaceAction;
    private TextView tvActivityCardBadge;
    private TextView tvIntruderCardBadge;

    private final Handler uiTickHandler = new Handler(Looper.getMainLooper());
    private boolean stateReceiverRegistered = false;

    private final ActivityResultLauncher<String> notificationPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted ->
                    updateNotificationBanner());

    private final BroadcastReceiver monitorStateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent != null && ProtectionMonitorService.ACTION_UNVERIFIED_ALERT.equals(intent.getAction())) {
                String eventId = intent.getStringExtra(ProtectionMonitorService.EXTRA_EVENT_ID);
                attemptPendingIntruderCapture(eventId);
            }
            refreshAllUi(false);
        }
    };

    private final Runnable telemetryTickRunnable = new Runnable() {
        @Override
        public void run() {
            updateTelemetryStrip();
            if (preferences.isProtectionEnabled()) {
                uiTickHandler.postDelayed(this, 1000L);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_dashboard);
        CyberAnimUtils.setupEdgeToEdge(this, R.id.dashboardRoot);

        preferences = new SecurityPreferences(this);
        faceStorage = new SecureFaceStorage(this);
        logRepository = new ActivityLogRepository(this);
        photoStorage = new SecureIntruderPhotoStorage(this);
        cameraCapturer = new IntruderCameraCapturer(this);

        cardProtectionHero = findViewById(R.id.cardProtectionHero);
        notifPermissionBanner = findViewById(R.id.notifPermissionBanner);
        btnAllowNotifications = findViewById(R.id.btnAllowNotifications);
        protectionIndicatorView = findViewById(R.id.protectionIndicatorView);
        btnProtectionToggle = findViewById(R.id.btnProtectionToggle);
        ivPowerIcon = findViewById(R.id.ivPowerIcon);
        tvPowerLabel = findViewById(R.id.tvPowerLabel);
        tvStatusPill = findViewById(R.id.tvStatusPill);
        tvProtectionTitle = findViewById(R.id.tvProtectionTitle);
        tvProtectionDesc = findViewById(R.id.tvProtectionDesc);
        telemetryStrip = findViewById(R.id.telemetryStrip);
        telemetryDot = findViewById(R.id.telemetryDot);
        tvTelemetryStatus = findViewById(R.id.tvTelemetryStatus);
        btnStopAlarm = findViewById(R.id.btnStopAlarm);
        tvLastToggled = findViewById(R.id.tvLastToggled);
        tvPinVaultBadge = findViewById(R.id.tvPinVaultBadge);
        ivOwnerFaceIcon = findViewById(R.id.ivOwnerFaceIcon);
        tvOwnerFaceStatus = findViewById(R.id.tvOwnerFaceStatus);
        btnOwnerFaceAction = findViewById(R.id.btnOwnerFaceAction);

        btnProtectionToggle.setOnClickListener(v -> toggleProtection());
        btnOwnerFaceAction.setOnClickListener(v -> onOwnerFaceActionClicked());
        btnAllowNotifications.setOnClickListener(v -> requestNotificationPermissionIfNeeded());
        telemetryStrip.setOnClickListener(v -> onTelemetryStripClicked());
        btnStopAlarm.setOnClickListener(v -> launchAlarmVerificationPin(false));

        setupModuleCards();
        animateDashboardEntrance();
    }

    @Override
    protected void onResume() {
        super.onResume();
        registerMonitorReceiver();
        if (preferences.isProtectionEnabled()) {
            ProtectionMonitorService.startMonitoring(this);
        }
        String pendingCapture = preferences.getPendingCaptureEventId();
        if (!TextUtils.isEmpty(pendingCapture)) {
            attemptPendingIntruderCapture(pendingCapture);
        }
        refreshAllUi(false);
        uiTickHandler.removeCallbacks(telemetryTickRunnable);
        if (preferences.isProtectionEnabled()) {
            uiTickHandler.postDelayed(telemetryTickRunnable, 1000L);
        }
    }

    @Override
    protected void onPause() {
        uiTickHandler.removeCallbacks(telemetryTickRunnable);
        unregisterMonitorReceiver();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (cameraCapturer != null) {
            cameraCapturer.shutdown();
        }
        super.onDestroy();
    }

    private void attemptPendingIntruderCapture(String eventId) {
        if (cameraCapturer == null || !IntruderCameraCapturer.hasCameraPermission(this)) {
            return;
        }
        if (!TextUtils.isEmpty(eventId)
                && photoStorage.hasPhotoForEvent(eventId, IntruderPhoto.TRIGGER_UNVERIFIED_ACTIVITY)) {
            preferences.setPendingCaptureEventId(null);
            return;
        }
        cameraCapturer.captureFrontCameraPhoto(
                this,
                eventId,
                IntruderPhoto.TRIGGER_UNVERIFIED_ACTIVITY,
                preferences.getLastMlLabel(),
                preferences.getLastMlConfidence(),
                new IntruderCameraCapturer.Callback() {
                    @Override
                    public void onCaptured(IntruderPhoto photo) {
                        if (!TextUtils.isEmpty(eventId)) {
                            logRepository.attachPhoto(eventId, photo.id);
                        }
                        preferences.setPendingCaptureEventId(null);
                        updateIntruderCountBadge();
                    }

                    @Override
                    public void onError(String reason) {
                        // Keep pending capture ID so PinSetupActivity can retry when visible.
                    }
                }
        );
    }

    private void refreshAllUi(boolean animateText) {
        updateNotificationBanner();
        renderProtectionState(preferences.isProtectionEnabled(), animateText);
        updateVaultBadge();
        updateOwnerFaceStatus();
        updateActivityCountBadge();
        updateIntruderCountBadge();
        updateTelemetryStrip();
    }

    private void setupModuleCards() {
        View activityCard = findViewById(R.id.cardActivityHistory);
        bindModuleCard(
                activityCard,
                R.drawable.ic_history,
                R.drawable.bg_icon_container_blue,
                R.color.cyber_cyan,
                R.string.card_activity_title,
                R.string.card_activity_subtitle,
                ActivityHistoryActivity.class
        );
        tvActivityCardBadge = activityCard.findViewById(R.id.tvCardBadge);

        View intruderCard = findViewById(R.id.cardIntruderGallery);
        bindModuleCard(
                intruderCard,
                R.drawable.ic_intruder_gallery,
                R.drawable.bg_icon_container_violet,
                R.color.cyber_violet,
                R.string.card_intruder_title,
                R.string.card_intruder_subtitle,
                IntruderGalleryActivity.class
        );
        tvIntruderCardBadge = intruderCard.findViewById(R.id.tvCardBadge);

        bindModuleCard(
                findViewById(R.id.cardAppUsage),
                R.drawable.ic_app_usage,
                R.drawable.bg_icon_container_blue,
                R.color.cyber_electric_blue,
                R.string.card_usage_title,
                R.string.card_usage_subtitle,
                AppUsageActivity.class
        );
        bindModuleCard(
                findViewById(R.id.cardSettings),
                R.drawable.ic_settings,
                R.drawable.bg_icon_container_green,
                R.color.cyber_green,
                R.string.card_settings_title,
                R.string.card_settings_subtitle,
                SettingsActivity.class
        );
    }

    private void bindModuleCard(
            View cardRoot,
            @DrawableRes int iconRes,
            @DrawableRes int iconBgRes,
            @ColorRes int iconTintRes,
            @StringRes int titleRes,
            @StringRes int subtitleRes,
            Class<?> targetActivity
    ) {
        View iconBg = cardRoot.findViewById(R.id.cardIconBg);
        ImageView ivIcon = cardRoot.findViewById(R.id.ivCardIcon);
        TextView tvTitle = cardRoot.findViewById(R.id.tvCardTitle);
        TextView tvSubtitle = cardRoot.findViewById(R.id.tvCardSubtitle);

        iconBg.setBackgroundResource(iconBgRes);
        ivIcon.setImageResource(iconRes);
        ivIcon.setImageTintList(ColorStateList.valueOf(ContextCompat.getColor(this, iconTintRes)));
        tvTitle.setText(titleRes);
        tvSubtitle.setText(subtitleRes);

        cardRoot.setOnClickListener(v -> {
            CyberAnimUtils.animatePressBounce(v);
            CyberAnimUtils.navigateWithFade(this, new Intent(this, targetActivity), false);
        });
    }

    private void launchAlarmVerificationPin(boolean disarmAfterVerify) {
        if (!preferences.hasPin()) {
            IntruderAlarmManager.stopAlarm(this);
            preferences.setAlarmActive(false, null);
            ProtectionNotificationHelper.cancelAlarmNotification(this);
            refreshAllUi(false);
            return;
        }
        Intent verifyIntent = new Intent(this, PinSetupActivity.class);
        verifyIntent.putExtra(PinSetupActivity.EXTRA_VERIFY_MODE, true);
        verifyIntent.putExtra(PinSetupActivity.EXTRA_ALARM_ACTIVE, true);
        if (disarmAfterVerify) {
            verifyIntent.putExtra(PinSetupActivity.EXTRA_DISARM_AFTER_VERIFY, true);
        }
        String alarmEventId = preferences.getAlarmEventId();
        if (!TextUtils.isEmpty(alarmEventId)) {
            verifyIntent.putExtra(PinSetupActivity.EXTRA_EVENT_ID, alarmEventId);
        }
        CyberAnimUtils.navigateWithFade(this, verifyIntent, false);
    }

    private void toggleProtection() {
        if (preferences.isProtectionEnabled()
                && (preferences.isAlarmActive() || IntruderAlarmManager.isPlaying())) {
            CyberAnimUtils.animatePressBounce(btnProtectionToggle);
            launchAlarmVerificationPin(true);
            return;
        }

        boolean nextState = !preferences.isProtectionEnabled();
        preferences.setProtectionEnabled(nextState);
        if (nextState) {
            requestNotificationPermissionIfNeeded();
            preferences.setMonitorState(SecurityPreferences.MONITOR_STATE_MONITORING);
            preferences.setLastMovementWallMs(System.currentTimeMillis());
            ProtectionMonitorService.startMonitoring(this);
            uiTickHandler.removeCallbacks(telemetryTickRunnable);
            uiTickHandler.postDelayed(telemetryTickRunnable, 1000L);
        } else {
            preferences.clearVerificationStatus();
            ProtectionMonitorService.stopMonitoring(this);
            uiTickHandler.removeCallbacks(telemetryTickRunnable);
        }
        CyberAnimUtils.animatePressBounce(btnProtectionToggle);
        refreshAllUi(true);
    }

    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && !ProtectionNotificationHelper.hasNotificationPermission(this)) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
        }
    }

    private void onTelemetryStripClicked() {
        if (preferences.isAlarmActive()) {
            CyberAnimUtils.animatePressBounce(telemetryStrip);
            Intent verifyIntent = new Intent(this, PinSetupActivity.class);
            verifyIntent.putExtra(PinSetupActivity.EXTRA_VERIFY_MODE, true);
            verifyIntent.putExtra(PinSetupActivity.EXTRA_ALARM_ACTIVE, true);
            String eventId = preferences.getAlarmEventId();
            if (!TextUtils.isEmpty(eventId)) {
                verifyIntent.putExtra(PinSetupActivity.EXTRA_EVENT_ID, eventId);
            }
            CyberAnimUtils.navigateWithFade(this, verifyIntent, false);
            return;
        }
        String state = preferences.getMonitorState();
        if (SecurityPreferences.MONITOR_STATE_AWAITING_VERIFICATION.equals(state)
                || SecurityPreferences.MONITOR_STATE_REMINDER_SENT.equals(state)
                || SecurityPreferences.MONITOR_STATE_PICKUP_DETECTED.equals(state)) {
            CyberAnimUtils.animatePressBounce(telemetryStrip);
            Intent verifyIntent = new Intent(this, PinSetupActivity.class);
            verifyIntent.putExtra(PinSetupActivity.EXTRA_VERIFY_MODE, true);
            String eventId = preferences.getActiveEventId();
            if (eventId != null) {
                verifyIntent.putExtra(PinSetupActivity.EXTRA_EVENT_ID, eventId);
            }
            CyberAnimUtils.navigateWithFade(this, verifyIntent, false);
        }
    }

    private void onOwnerFaceActionClicked() {
        CyberAnimUtils.animatePressBounce(btnOwnerFaceAction);
        if (!faceStorage.isOwnerRegistered()) {
            CyberAnimUtils.navigateWithFade(
                    this,
                    new Intent(this, FaceRegistrationActivity.class),
                    false
            );
            return;
        }
        CyberAnimUtils.navigateWithFade(
                this,
                OwnerVerificationCoordinator.buildVerificationIntent(
                        this,
                        OwnerVerificationCoordinator.TRIGGER_MANUAL
                ),
                false
        );
    }

    private void updateNotificationBanner() {
        boolean show = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && !ProtectionNotificationHelper.hasNotificationPermission(this);
        notifPermissionBanner.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private void updateActivityCountBadge() {
        if (tvActivityCardBadge == null) {
            return;
        }
        ActivityLogRepository.Counts counts = logRepository.getCounts();
        if (counts.total > 0) {
            tvActivityCardBadge.setVisibility(View.VISIBLE);
            tvActivityCardBadge.setText(getString(R.string.card_activity_count_fmt, counts.total));
            if (counts.unverified > 0) {
                tvActivityCardBadge.setBackgroundResource(R.drawable.bg_badge_error);
                tvActivityCardBadge.setTextColor(ContextCompat.getColor(this, R.color.cyber_error));
            } else {
                tvActivityCardBadge.setBackgroundResource(R.drawable.bg_badge_blue);
                tvActivityCardBadge.setTextColor(ContextCompat.getColor(this, R.color.cyber_cyan));
            }
        } else {
            tvActivityCardBadge.setVisibility(View.GONE);
        }
    }

    private void updateIntruderCountBadge() {
        if (tvIntruderCardBadge == null) {
            return;
        }
        int photoCount = photoStorage.getPhotoCount();
        if (photoCount > 0) {
            tvIntruderCardBadge.setVisibility(View.VISIBLE);
            tvIntruderCardBadge.setText(getString(R.string.card_intruder_count_fmt, photoCount));
            tvIntruderCardBadge.setBackgroundResource(R.drawable.bg_badge_error);
            tvIntruderCardBadge.setTextColor(ContextCompat.getColor(this, R.color.cyber_error));
        } else {
            tvIntruderCardBadge.setVisibility(View.GONE);
        }
    }

    private void updateOwnerFaceStatus() {
        boolean registered = faceStorage.isOwnerRegistered();
        if (!registered) {
            int warnTint = 0xFFFDE68A;
            ivOwnerFaceIcon.setImageTintList(ColorStateList.valueOf(warnTint));
            tvOwnerFaceStatus.setText(R.string.dashboard_face_not_registered);
            tvOwnerFaceStatus.setTextColor(warnTint);
            btnOwnerFaceAction.setText(R.string.dashboard_face_action_register);
            btnOwnerFaceAction.setBackgroundResource(R.drawable.bg_navy_pill);
            btnOwnerFaceAction.setTextColor(ContextCompat.getColor(this, R.color.white));
            return;
        }

        btnOwnerFaceAction.setText(R.string.dashboard_face_action_verify);
        btnOwnerFaceAction.setBackgroundResource(R.drawable.bg_navy_pill);
        btnOwnerFaceAction.setTextColor(ContextCompat.getColor(this, R.color.white));
        String status = preferences.getLastVerificationStatus();
        if (SecurityPreferences.STATUS_OWNER_VERIFIED.equals(status)) {
            int mintTint = 0xFF86EFAC;
            ivOwnerFaceIcon.setImageTintList(ColorStateList.valueOf(mintTint));
            tvOwnerFaceStatus.setText(R.string.dashboard_face_verified);
            tvOwnerFaceStatus.setTextColor(mintTint);
        } else if (SecurityPreferences.STATUS_UNKNOWN_PERSON.equals(status)) {
            int errTint = 0xFFFCA5A5;
            ivOwnerFaceIcon.setImageTintList(ColorStateList.valueOf(errTint));
            tvOwnerFaceStatus.setText(R.string.dashboard_face_unknown);
            tvOwnerFaceStatus.setTextColor(errTint);
        } else {
            int readyTint = ContextCompat.getColor(this, R.color.white);
            ivOwnerFaceIcon.setImageTintList(ColorStateList.valueOf(readyTint));
            tvOwnerFaceStatus.setText(R.string.dashboard_face_armed_ready);
            tvOwnerFaceStatus.setTextColor(readyTint);
        }
    }

    private void renderProtectionState(boolean enabled, boolean animateText) {
        int greenColor = ContextCompat.getColor(this, R.color.cyber_green);
        int cyanColor = ContextCompat.getColor(this, R.color.cyber_cyan);
        int warningColor = ContextCompat.getColor(this, R.color.cyber_warning);
        int errorColor = ContextCompat.getColor(this, R.color.cyber_error);

        boolean alarmActive = preferences.isAlarmActive() || IntruderAlarmManager.isPlaying();
        btnStopAlarm.setVisibility(alarmActive ? View.VISIBLE : View.GONE);
        String monitorState = enabled
                ? preferences.getMonitorState()
                : SecurityPreferences.MONITOR_STATE_DISABLED;

        boolean isUnattended = enabled && SecurityPreferences.MONITOR_STATE_UNATTENDED.equals(monitorState);
        boolean isPending = enabled && (
                SecurityPreferences.MONITOR_STATE_AWAITING_VERIFICATION.equals(monitorState)
                        || SecurityPreferences.MONITOR_STATE_REMINDER_SENT.equals(monitorState)
                        || SecurityPreferences.MONITOR_STATE_PICKUP_DETECTED.equals(monitorState)
        );

        btnProtectionToggle.setBackgroundResource(
                enabled ? R.drawable.bg_power_btn_on : R.drawable.bg_power_btn_off
        );

        int coreColor = alarmActive
                ? errorColor
                : (!enabled ? cyanColor : (isPending ? warningColor : greenColor));
        ivPowerIcon.setImageTintList(ColorStateList.valueOf(coreColor));
        tvPowerLabel.setText(enabled ? "ON" : "OFF");
        tvPowerLabel.setTextColor(coreColor);

        if (alarmActive) {
            protectionIndicatorView.setMode(ProtectionIndicatorView.IndicatorMode.PENDING_VERIFICATION);
            tvStatusPill.setBackgroundResource(R.drawable.bg_badge_error);
            tvStatusPill.setText(R.string.status_alarm_pill);
            tvStatusPill.setTextColor(errorColor);
            cardProtectionHero.setStrokeColor(errorColor);
        } else if (!enabled) {
            protectionIndicatorView.setMode(ProtectionIndicatorView.IndicatorMode.OFF);
            tvStatusPill.setBackgroundResource(R.drawable.bg_badge_blue);
            tvStatusPill.setText(R.string.status_standby_pill);
            tvStatusPill.setTextColor(cyanColor);
            cardProtectionHero.setStrokeColor(ContextCompat.getColor(this, R.color.navy_stroke_translucent));
        } else if (isPending) {
            protectionIndicatorView.setMode(ProtectionIndicatorView.IndicatorMode.PENDING_VERIFICATION);
            tvStatusPill.setBackgroundResource(R.drawable.bg_badge_warning);
            tvStatusPill.setText(R.string.status_pending_pill);
            tvStatusPill.setTextColor(warningColor);
            cardProtectionHero.setStrokeColor(0xFFFBBF24);
        } else if (isUnattended) {
            protectionIndicatorView.setMode(ProtectionIndicatorView.IndicatorMode.UNATTENDED);
            tvStatusPill.setBackgroundResource(R.drawable.bg_badge_green);
            tvStatusPill.setText(R.string.status_unattended_pill);
            tvStatusPill.setTextColor(greenColor);
            cardProtectionHero.setStrokeColor(0xFF34D399);
        } else {
            protectionIndicatorView.setMode(ProtectionIndicatorView.IndicatorMode.MONITORING);
            tvStatusPill.setBackgroundResource(R.drawable.bg_badge_blue);
            tvStatusPill.setText(R.string.status_armed_pill);
            tvStatusPill.setTextColor(cyanColor);
            cardProtectionHero.setStrokeColor(ContextCompat.getColor(this, R.color.navy_stroke_translucent));
        }

        Runnable updateLabels = () -> {
            if (alarmActive) {
                tvProtectionTitle.setText(R.string.protection_alarm_title);
                tvProtectionDesc.setText(R.string.protection_alarm_desc);
            } else if (!enabled) {
                tvProtectionTitle.setText(R.string.protection_inactive_title);
                tvProtectionDesc.setText(R.string.protection_inactive_desc);
            } else if (isPending) {
                tvProtectionTitle.setText(R.string.protection_pending_title);
                tvProtectionDesc.setText(R.string.protection_pending_desc);
            } else if (isUnattended) {
                tvProtectionTitle.setText(R.string.protection_unattended_title);
                tvProtectionDesc.setText(R.string.protection_unattended_desc);
            } else {
                tvProtectionTitle.setText(R.string.protection_active_title);
                tvProtectionDesc.setText(R.string.protection_active_desc);
            }
        };

        if (animateText) {
            CyberAnimUtils.crossFadeText(tvProtectionTitle, updateLabels);
        } else {
            updateLabels.run();
        }

        String formattedTime = preferences.getFormattedLastToggleTime();
        if (formattedTime != null) {
            tvLastToggled.setText(getString(R.string.protection_last_updated_fmt, formattedTime));
        } else {
            tvLastToggled.setText(R.string.protection_never_toggled);
        }
    }

    private void updateTelemetryStrip() {
        if (preferences.isAlarmActive()) {
            telemetryDot.setBackgroundResource(R.drawable.bg_pin_dot_error);
            tvTelemetryStatus.setText(R.string.dashboard_telemetry_alarm);
            tvTelemetryStatus.setTextColor(0xFFFCA5A5);
            return;
        }
        if (!preferences.isProtectionEnabled()) {
            telemetryDot.setBackgroundResource(R.drawable.bg_pin_dot_empty);
            tvTelemetryStatus.setText(R.string.dashboard_telemetry_standby);
            tvTelemetryStatus.setTextColor(ContextCompat.getColor(this, R.color.navy_text_secondary));
            return;
        }

        String mlSummary = formatMlTelemetrySummary();
        String state = preferences.getMonitorState();
        if (SecurityPreferences.MONITOR_STATE_UNATTENDED.equals(state)) {
            telemetryDot.setBackgroundResource(R.drawable.bg_badge_green);
            tvTelemetryStatus.setText(getString(R.string.dashboard_telemetry_unattended, mlSummary));
            tvTelemetryStatus.setTextColor(0xFF86EFAC);
        } else if (SecurityPreferences.MONITOR_STATE_PICKUP_DETECTED.equals(state)) {
            telemetryDot.setBackgroundResource(R.drawable.bg_badge_warning);
            tvTelemetryStatus.setText(R.string.dashboard_telemetry_pickup);
            tvTelemetryStatus.setTextColor(0xFFFDE68A);
        } else if (SecurityPreferences.MONITOR_STATE_AWAITING_VERIFICATION.equals(state)
                || SecurityPreferences.MONITOR_STATE_REMINDER_SENT.equals(state)) {
            telemetryDot.setBackgroundResource(R.drawable.bg_pin_dot_error);
            tvTelemetryStatus.setText(R.string.dashboard_telemetry_pending);
            tvTelemetryStatus.setTextColor(0xFFFDE68A);
        } else {
            long lastMove = preferences.getLastMovementWallMs();
            long elapsedSec = lastMove > 0L
                    ? Math.max(0L, (System.currentTimeMillis() - lastMove) / 1000L)
                    : 0L;
            long cappedSec = Math.min(elapsedSec, PickupMonitorStateMachine.DEFAULT_STATIONARY_DURATION_MS / 1000L);
            String elapsedFmt = String.format(Locale.US, "%dm %02ds", cappedSec / 60L, cappedSec % 60L);
            telemetryDot.setBackgroundResource(R.drawable.bg_pin_dot_filled);
            tvTelemetryStatus.setText(getString(R.string.dashboard_telemetry_monitoring_fmt, elapsedFmt, mlSummary));
            tvTelemetryStatus.setTextColor(ContextCompat.getColor(this, R.color.white));
        }
    }

    private String formatMlTelemetrySummary() {
        String label = preferences.getLastMlLabel();
        if (TextUtils.isEmpty(label)) {
            return getString(R.string.dashboard_ml_standby);
        }
        MovementClassifier.MovementClass cls = MovementClassifier.MovementClass.fromName(label);
        int pct = Math.max(0, Math.min(100, Math.round(preferences.getLastMlConfidence() * 100f)));
        return getString(R.string.dashboard_ml_fmt, cls.displayName, pct);
    }

    private void updateVaultBadge() {
        boolean hasPin = preferences.hasPin();
        tvPinVaultBadge.setText(hasPin
                ? R.string.protection_pin_configured
                : R.string.settings_pin_status_unset);
        tvPinVaultBadge.setTextColor(hasPin ? 0xFF86EFAC : 0xFFFDE68A);
    }

    private void registerMonitorReceiver() {
        if (stateReceiverRegistered) {
            return;
        }
        IntentFilter filter = new IntentFilter();
        filter.addAction(ProtectionMonitorService.ACTION_STATE_CHANGED);
        filter.addAction(ProtectionMonitorService.ACTION_UNVERIFIED_ALERT);
        ContextCompat.registerReceiver(
                this,
                monitorStateReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
        );
        stateReceiverRegistered = true;
    }

    private void unregisterMonitorReceiver() {
        if (stateReceiverRegistered) {
            unregisterReceiver(monitorStateReceiver);
            stateReceiverRegistered = false;
        }
    }

    private void animateDashboardEntrance() {
        CyberAnimUtils.animateEntrance(findViewById(R.id.dashboardHeader), 40L);
        CyberAnimUtils.animateEntrance(cardProtectionHero, 110L);
        CyberAnimUtils.animateEntrance(findViewById(R.id.tvModulesSection), 180L);
        CyberAnimUtils.animateEntrance(findViewById(R.id.dashboardGridRow1), 240L);
        CyberAnimUtils.animateEntrance(findViewById(R.id.dashboardGridRow2), 310L);
    }
}
