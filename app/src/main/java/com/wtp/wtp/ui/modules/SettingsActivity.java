package com.wtp.wtp.ui.modules;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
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

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.wtp.wtp.R;
import com.wtp.wtp.data.SecureFaceStorage;
import com.wtp.wtp.data.SecurityPreferences;
import com.wtp.wtp.ml.MovementClassifier;
import com.wtp.wtp.security.AppUsageTracker;
import com.wtp.wtp.security.IntruderAlarmManager;
import com.wtp.wtp.security.IntruderCameraCapturer;
import com.wtp.wtp.security.OwnerVerificationCoordinator;
import com.wtp.wtp.security.ProtectionMonitorService;
import com.wtp.wtp.security.ProtectionNotificationHelper;
import com.wtp.wtp.ui.common.CyberAnimUtils;
import com.wtp.wtp.ui.common.ToolbarHelper;
import com.wtp.wtp.ui.common.UsageAccessSettingsHelper;
import com.wtp.wtp.ui.face.FaceRegistrationActivity;
import com.wtp.wtp.ui.pin.PinSetupActivity;
import com.wtp.wtp.ui.welcome.WelcomeActivity;

/**
 * Glassmorphism Settings & About screen for WTP – Who Touched My Phone,
 * managing Protection monitoring, Notification/Camera/UsageStats/Battery permissions,
 * PIN updates, Owner Face ID controls, and TFLite model & app info.
 */
public class SettingsActivity extends AppCompatActivity {

    private SecurityPreferences preferences;
    private SecureFaceStorage faceStorage;
    private MaterialSwitch switchProtection;
    private boolean suppressSwitchListener = false;

    private View rowStopAlarm;
    private View rowNotificationPerm;
    private View rowCameraPerm;
    private View rowUsageAccessPerm;
    private View rowBatteryReliability;
    private View rowPinStatus;
    private View rowRegisterFace;
    private View rowVerifyFace;
    private View rowClearFace;

    private final ActivityResultLauncher<String> notificationPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted ->
                    refreshMonitoringRows());

    private final ActivityResultLauncher<String> cameraPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted ->
                    refreshMonitoringRows());

    private ActivityResultLauncher<Intent> usageAccessLauncher;
    private ActivityResultLauncher<Intent> appDetailsLauncher;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        usageAccessLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> UsageAccessSettingsHelper.handleUsageAccessResult(
                        this,
                        appDetailsLauncher,
                        true,
                        this::refreshMonitoringRows,
                        this::refreshMonitoringRows
                )
        );
        appDetailsLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> UsageAccessSettingsHelper.handleAppDetailsResult(
                        this,
                        usageAccessLauncher,
                        true,
                        this::refreshMonitoringRows,
                        this::refreshMonitoringRows
                )
        );
        setContentView(R.layout.activity_settings);
        CyberAnimUtils.setupEdgeToEdge(this, R.id.settingsRoot);

        preferences = new SecurityPreferences(this);
        faceStorage = new SecureFaceStorage(this);

        ToolbarHelper.bind(
                this,
                findViewById(R.id.settingsToolbar),
                R.string.settings_screen_title,
                R.string.settings_screen_subtitle
        );

        switchProtection = findViewById(R.id.switchSettingsProtection);
        switchProtection.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (suppressSwitchListener) {
                return;
            }
            if (!isChecked && preferences.isAlarmActive()) {
                suppressSwitchListener = true;
                switchProtection.setChecked(true);
                suppressSwitchListener = false;
                Intent verifyIntent = new Intent(this, PinSetupActivity.class);
                verifyIntent.putExtra(PinSetupActivity.EXTRA_VERIFY_MODE, true);
                verifyIntent.putExtra(PinSetupActivity.EXTRA_ALARM_ACTIVE, true);
                verifyIntent.putExtra(PinSetupActivity.EXTRA_DISARM_AFTER_VERIFY, true);
                String alarmEventId = preferences.getAlarmEventId();
                if (!TextUtils.isEmpty(alarmEventId)) {
                    verifyIntent.putExtra(PinSetupActivity.EXTRA_EVENT_ID, alarmEventId);
                }
                CyberAnimUtils.navigateWithFade(this, verifyIntent, false);
                return;
            }
            preferences.setProtectionEnabled(isChecked);
            if (isChecked) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                        && !ProtectionNotificationHelper.hasNotificationPermission(this)) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
                }
                preferences.setMonitorState(SecurityPreferences.MONITOR_STATE_MONITORING);
                preferences.setLastMovementWallMs(System.currentTimeMillis());
                ProtectionMonitorService.startMonitoring(this);
            } else {
                preferences.clearVerificationStatus();
                ProtectionMonitorService.stopMonitoring(this);
            }
        });

        rowStopAlarm = findViewById(R.id.rowStopAlarm);
        rowNotificationPerm = findViewById(R.id.rowNotificationPerm);
        rowCameraPerm = findViewById(R.id.rowCameraPerm);
        rowUsageAccessPerm = findViewById(R.id.rowUsageAccessPerm);
        rowBatteryReliability = findViewById(R.id.rowBatteryReliability);

        View rowDetectionRules = findViewById(R.id.rowDetectionRules);
        bindInfoRow(
                rowDetectionRules,
                R.drawable.ic_shield_lock,
                R.drawable.bg_icon_container_violet,
                R.color.cyber_violet,
                R.string.settings_rules_title,
                R.string.settings_rules_desc,
                getString(R.string.settings_rules_value),
                R.color.cyber_blue
        );

        View rowChangePin = findViewById(R.id.rowChangePin);
        bindActionRow(
                rowChangePin,
                R.drawable.ic_pin_lock,
                R.drawable.bg_icon_container_blue,
                R.color.cyber_cyan,
                R.string.settings_change_pin_title,
                R.string.settings_change_pin_desc,
                v -> {
                    Intent intent = new Intent(this, PinSetupActivity.class);
                    intent.putExtra(PinSetupActivity.EXTRA_CHANGE_MODE, true);
                    CyberAnimUtils.navigateWithFade(this, intent, false);
                }
        );

        rowRegisterFace = findViewById(R.id.rowRegisterFace);
        rowVerifyFace = findViewById(R.id.rowVerifyFace);
        rowClearFace = findViewById(R.id.rowClearFace);

        View rowViewWelcome = findViewById(R.id.rowViewWelcome);
        bindActionRow(
                rowViewWelcome,
                R.drawable.ic_verified_user,
                R.drawable.bg_icon_container_green,
                R.color.cyber_green,
                R.string.settings_welcome_title,
                R.string.settings_welcome_desc,
                v -> {
                    Intent intent = new Intent(this, WelcomeActivity.class);
                    intent.putExtra(WelcomeActivity.EXTRA_PREVIEW_MODE, true);
                    CyberAnimUtils.navigateWithFade(this, intent, false);
                }
        );

        View rowAboutApp = findViewById(R.id.rowAboutApp);
        bindInfoRow(
                rowAboutApp,
                R.drawable.ic_shield_check,
                R.drawable.bg_icon_container_blue,
                R.color.cyber_blue,
                R.string.settings_about_app_title,
                R.string.settings_about_app_desc,
                getString(R.string.app_short_name),
                R.color.cyber_blue
        );

        View rowAboutMl = findViewById(R.id.rowAboutMl);
        MovementClassifier.ModelMetadata mlMeta = MovementClassifier.loadMetadata(this);
        String mlDesc = (mlMeta != null && mlMeta.testAccuracy > 0f)
                ? getString(R.string.settings_about_ml_desc_fmt, mlMeta.testAccuracy * 100f)
                : getString(R.string.settings_about_ml_desc_fallback);
        bindInfoRowTextDesc(
                rowAboutMl,
                R.drawable.ic_shield_check,
                R.drawable.bg_icon_container_blue,
                R.color.cyber_violet,
                R.string.settings_about_ml_title,
                mlDesc,
                getString(R.string.settings_about_ml_value),
                R.color.cyber_violet
        );

        rowPinStatus = findViewById(R.id.rowPinStatus);
        View rowBuildPhase = findViewById(R.id.rowBuildPhase);
        String versionDisplay = resolveAppVersionDisplay();
        bindInfoRowTextDesc(
                rowBuildPhase,
                R.drawable.ic_settings,
                R.drawable.bg_icon_container_blue,
                R.color.cyber_cyan,
                R.string.settings_phase_title,
                getString(R.string.settings_version_desc_fmt, versionDisplay),
                versionDisplay,
                R.color.cyber_violet
        );

        CyberAnimUtils.animateEntrance(findViewById(R.id.settingsProtectionCard), 50L);
        CyberAnimUtils.animateEntrance(rowNotificationPerm, 90L);
        CyberAnimUtils.animateEntrance(rowCameraPerm, 120L);
        CyberAnimUtils.animateEntrance(rowUsageAccessPerm, 150L);
        CyberAnimUtils.animateEntrance(rowBatteryReliability, 180L);
        CyberAnimUtils.animateEntrance(rowDetectionRules, 210L);
        CyberAnimUtils.animateEntrance(rowChangePin, 240L);
    }

    @Override
    protected void onResume() {
        super.onResume();
        suppressSwitchListener = true;
        switchProtection.setChecked(preferences.isProtectionEnabled());
        suppressSwitchListener = false;

        boolean hasPin = preferences.hasPin();
        bindInfoRow(
                rowPinStatus,
                R.drawable.ic_shield_check,
                R.drawable.bg_icon_container_green,
                R.color.cyber_green,
                R.string.settings_pin_status_title,
                R.string.protection_pin_configured,
                getString(hasPin
                        ? R.string.settings_pin_status_configured
                        : R.string.settings_pin_status_unset),
                hasPin ? R.color.cyber_green : R.color.cyber_warning
        );
        refreshMonitoringRows();
        refreshFaceSettingsRows();
    }

    private void refreshMonitoringRows() {
        boolean alarmActive = preferences.isAlarmActive() || IntruderAlarmManager.isPlaying();
        rowStopAlarm.setVisibility(alarmActive ? View.VISIBLE : View.GONE);
        if (alarmActive) {
            bindActionRowWithBadge(
                    rowStopAlarm,
                    R.drawable.ic_pin_lock,
                    R.drawable.bg_icon_container_violet,
                    R.color.cyber_error,
                    R.string.settings_stop_alarm_title,
                    R.string.settings_stop_alarm_desc,
                    getString(R.string.settings_stop_alarm_action),
                    R.color.cyber_error,
                    v -> {
                        if (!preferences.hasPin()) {
                            IntruderAlarmManager.stopAlarm(this);
                            preferences.setAlarmActive(false, null);
                            ProtectionNotificationHelper.cancelAlarmNotification(this);
                            refreshMonitoringRows();
                            return;
                        }
                        Intent verifyIntent = new Intent(this, PinSetupActivity.class);
                        verifyIntent.putExtra(PinSetupActivity.EXTRA_VERIFY_MODE, true);
                        verifyIntent.putExtra(PinSetupActivity.EXTRA_ALARM_ACTIVE, true);
                        String alarmEventId = preferences.getAlarmEventId();
                        if (!TextUtils.isEmpty(alarmEventId)) {
                            verifyIntent.putExtra(PinSetupActivity.EXTRA_EVENT_ID, alarmEventId);
                        }
                        CyberAnimUtils.navigateWithFade(this, verifyIntent, false);
                    }
            );
        }

        boolean notifGranted = ProtectionNotificationHelper.hasNotificationPermission(this);
        bindActionRowWithBadge(
                rowNotificationPerm,
                R.drawable.ic_shield_check,
                notifGranted ? R.drawable.bg_icon_container_green : R.drawable.bg_icon_container_blue,
                notifGranted ? R.color.cyber_green : R.color.cyber_warning,
                R.string.settings_notif_title,
                notifGranted ? R.string.settings_notif_desc_ok : R.string.settings_notif_desc_missing,
                getString(notifGranted
                        ? R.string.settings_notif_status_ok
                        : R.string.settings_notif_status_missing),
                notifGranted ? R.color.cyber_green : R.color.cyber_warning,
                v -> handleNotificationPermissionTap()
        );

        boolean cameraGranted = IntruderCameraCapturer.hasCameraPermission(this);
        bindActionRowWithBadge(
                rowCameraPerm,
                R.drawable.ic_intruder_gallery,
                cameraGranted ? R.drawable.bg_icon_container_green : R.drawable.bg_icon_container_violet,
                cameraGranted ? R.color.cyber_green : R.color.cyber_warning,
                R.string.settings_camera_title,
                cameraGranted ? R.string.settings_camera_desc_ok : R.string.settings_camera_desc_missing,
                getString(cameraGranted
                        ? R.string.settings_notif_status_ok
                        : R.string.settings_notif_status_missing),
                cameraGranted ? R.color.cyber_green : R.color.cyber_warning,
                v -> handleCameraPermissionTap()
        );

        boolean usageGranted = AppUsageTracker.hasUsageStatsPermission(this);
        bindActionRowWithBadge(
                rowUsageAccessPerm,
                R.drawable.ic_app_usage,
                usageGranted ? R.drawable.bg_icon_container_green : R.drawable.bg_icon_container_blue,
                usageGranted ? R.color.cyber_green : R.color.cyber_warning,
                R.string.settings_usage_title,
                usageGranted ? R.string.settings_usage_desc_ok : R.string.settings_usage_desc_missing,
                getString(usageGranted
                        ? R.string.settings_notif_status_ok
                        : R.string.settings_notif_status_missing),
                usageGranted ? R.color.cyber_green : R.color.cyber_warning,
                v -> UsageAccessSettingsHelper.launchUsageAccessSettings(
                        this,
                        usageAccessLauncher,
                        () -> new MaterialAlertDialogBuilder(this)
                                .setTitle(R.string.usage_setup_blocked_title)
                                .setMessage(R.string.usage_settings_unavailable)
                                .setPositiveButton(android.R.string.ok, null)
                                .show()
                )
        );

        boolean ignoringBattery = isIgnoringBatteryOptimizations();
        bindActionRowWithBadge(
                rowBatteryReliability,
                R.drawable.ic_power,
                ignoringBattery ? R.drawable.bg_icon_container_green : R.drawable.bg_icon_container_violet,
                ignoringBattery ? R.color.cyber_green : R.color.cyber_violet,
                R.string.settings_battery_title,
                ignoringBattery ? R.string.settings_battery_desc_ok : R.string.settings_battery_desc_opt,
                getString(ignoringBattery
                        ? R.string.settings_battery_status_ok
                        : R.string.settings_battery_status_opt),
                ignoringBattery ? R.color.cyber_green : R.color.cyber_cyan,
                v -> openAppBatteryDetails()
        );
    }

    private void handleNotificationPermissionTap() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && !ProtectionNotificationHelper.hasNotificationPermission(this)) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
            return;
        }
        Intent intent = new Intent();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            intent.setAction(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            intent.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
        } else {
            intent.setAction(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            intent.setData(Uri.fromParts("package", getPackageName(), null));
        }
        startActivity(intent);
    }

    private void handleCameraPermissionTap() {
        if (!IntruderCameraCapturer.hasCameraPermission(this)) {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA);
            return;
        }
        openAppBatteryDetails();
    }

    private String resolveAppVersionDisplay() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            String name = info.versionName != null ? info.versionName : "1.0";
            long code = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    ? info.getLongVersionCode()
                    : info.versionCode;
            return "v" + name + " (" + code + ")";
        } catch (PackageManager.NameNotFoundException ignored) {
            return "v1.0 (1)";
        }
    }

    private boolean isIgnoringBatteryOptimizations() {
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        return pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
    }

    private void openAppBatteryDetails() {
        Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
        intent.setData(Uri.fromParts("package", getPackageName(), null));
        startActivity(intent);
    }

    private void refreshFaceSettingsRows() {
        boolean faceRegistered = faceStorage.isOwnerRegistered();
        bindActionRowWithBadge(
                rowRegisterFace,
                R.drawable.ic_face_scan,
                faceRegistered ? R.drawable.bg_icon_container_green : R.drawable.bg_icon_container_blue,
                faceRegistered ? R.color.cyber_green : R.color.cyber_cyan,
                R.string.settings_face_reg_title,
                faceRegistered ? R.string.settings_face_reg_desc_set : R.string.settings_face_reg_desc_unset,
                getString(faceRegistered
                        ? R.string.settings_face_status_registered
                        : R.string.settings_face_status_unset),
                faceRegistered ? R.color.cyber_green : R.color.cyber_warning,
                v -> CyberAnimUtils.navigateWithFade(
                        this,
                        new Intent(this, FaceRegistrationActivity.class),
                        false
                )
        );

        bindActionRow(
                rowVerifyFace,
                R.drawable.ic_shield_check,
                R.drawable.bg_icon_container_blue,
                R.color.cyber_cyan,
                R.string.settings_face_verify_title,
                R.string.settings_face_verify_desc,
                v -> CyberAnimUtils.navigateWithFade(
                        this,
                        OwnerVerificationCoordinator.buildVerificationIntent(
                                this,
                                OwnerVerificationCoordinator.TRIGGER_MANUAL
                        ),
                        false
                )
        );

        rowClearFace.setVisibility(faceRegistered ? View.VISIBLE : View.GONE);
        if (faceRegistered) {
            bindActionRow(
                    rowClearFace,
                    R.drawable.ic_face_scan,
                    R.drawable.bg_icon_container_blue,
                    R.color.cyber_error,
                    R.string.settings_face_clear_title,
                    R.string.settings_face_clear_desc,
                    v -> confirmClearOwnerFace()
            );
        }
    }

    private void confirmClearOwnerFace() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.settings_face_clear_confirm_title)
                .setMessage(R.string.settings_face_clear_confirm_msg)
                .setNegativeButton(R.string.settings_face_clear_cancel_btn, null)
                .setPositiveButton(R.string.settings_face_clear_confirm_btn, (dialog, which) -> {
                    faceStorage.clearOwnerFace();
                    preferences.clearVerificationStatus();
                    refreshFaceSettingsRows();
                })
                .show();
    }

    private void bindActionRowWithBadge(
            View rowRoot,
            @DrawableRes int iconRes,
            @DrawableRes int iconBgRes,
            @ColorRes int iconTintRes,
            @StringRes int titleRes,
            @StringRes int descRes,
            String badgeText,
            @ColorRes int badgeColorRes,
            View.OnClickListener listener
    ) {
        bindRowBase(rowRoot, iconRes, iconBgRes, iconTintRes, titleRes, getString(descRes));
        TextView tvValue = rowRoot.findViewById(R.id.tvSettingsValue);
        tvValue.setText(badgeText);
        tvValue.setTextColor(ContextCompat.getColor(this, badgeColorRes));
        tvValue.setVisibility(View.VISIBLE);
        rowRoot.findViewById(R.id.ivSettingsChevron).setVisibility(View.VISIBLE);
        rowRoot.setOnClickListener(v -> {
            CyberAnimUtils.animatePressBounce(v);
            listener.onClick(v);
        });
    }

    private void bindActionRow(
            View rowRoot,
            @DrawableRes int iconRes,
            @DrawableRes int iconBgRes,
            @ColorRes int iconTintRes,
            @StringRes int titleRes,
            @StringRes int descRes,
            View.OnClickListener listener
    ) {
        bindRowBase(rowRoot, iconRes, iconBgRes, iconTintRes, titleRes, getString(descRes));
        rowRoot.findViewById(R.id.tvSettingsValue).setVisibility(View.GONE);
        rowRoot.findViewById(R.id.ivSettingsChevron).setVisibility(View.VISIBLE);
        rowRoot.setOnClickListener(v -> {
            CyberAnimUtils.animatePressBounce(v);
            listener.onClick(v);
        });
    }

    private void bindInfoRow(
            View rowRoot,
            @DrawableRes int iconRes,
            @DrawableRes int iconBgRes,
            @ColorRes int iconTintRes,
            @StringRes int titleRes,
            @StringRes int descRes,
            String valueText,
            @ColorRes int valueColorRes
    ) {
        bindInfoRowTextDesc(
                rowRoot,
                iconRes,
                iconBgRes,
                iconTintRes,
                titleRes,
                getString(descRes),
                valueText,
                valueColorRes
        );
    }

    private void bindInfoRowTextDesc(
            View rowRoot,
            @DrawableRes int iconRes,
            @DrawableRes int iconBgRes,
            @ColorRes int iconTintRes,
            @StringRes int titleRes,
            String descText,
            String valueText,
            @ColorRes int valueColorRes
    ) {
        bindRowBase(rowRoot, iconRes, iconBgRes, iconTintRes, titleRes, descText);
        TextView tvValue = rowRoot.findViewById(R.id.tvSettingsValue);
        tvValue.setText(valueText);
        tvValue.setTextColor(ContextCompat.getColor(this, valueColorRes));
        tvValue.setVisibility(View.VISIBLE);
        rowRoot.findViewById(R.id.ivSettingsChevron).setVisibility(View.GONE);
        rowRoot.setClickable(false);
        rowRoot.setFocusable(false);
    }

    private void bindRowBase(
            View rowRoot,
            @DrawableRes int iconRes,
            @DrawableRes int iconBgRes,
            @ColorRes int iconTintRes,
            @StringRes int titleRes,
            String descText
    ) {
        View iconBg = rowRoot.findViewById(R.id.settingsIconBg);
        ImageView ivIcon = rowRoot.findViewById(R.id.ivSettingsIcon);
        TextView tvTitle = rowRoot.findViewById(R.id.tvSettingsTitle);
        TextView tvDesc = rowRoot.findViewById(R.id.tvSettingsDesc);

        iconBg.setBackgroundResource(iconBgRes);
        ivIcon.setImageResource(iconRes);
        ivIcon.setImageTintList(ColorStateList.valueOf(ContextCompat.getColor(this, iconTintRes)));
        tvTitle.setText(titleRes);
        tvDesc.setText(descText);
    }
}
