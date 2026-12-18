package com.wtp.wtp.ui.common;

import android.content.ActivityNotFoundException;
import android.content.Intent;

import androidx.activity.result.ActivityResultLauncher;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.wtp.wtp.R;
import com.wtp.wtp.security.AppUsageTracker;

/**
 * Shared UI helper for launching Android Usage Access settings and guiding users
 * through Android 13+ Enhanced Confirmation Mode ("App was denied access" /
 * "Allow restricted settings" in App Info) without duplicating dialog logic.
 */
public final class UsageAccessSettingsHelper {

    private UsageAccessSettingsHelper() {
    }

    public static void launchUsageAccessSettings(
            @NonNull AppCompatActivity activity,
            @NonNull ActivityResultLauncher<Intent> usageAccessLauncher,
            @Nullable Runnable onUnavailable
    ) {
        if (activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        try {
            Intent intent = AppUsageTracker.buildUsageAccessSettingsIntent(activity);
            if (intent.resolveActivity(activity.getPackageManager()) == null) {
                if (onUnavailable != null) {
                    onUnavailable.run();
                } else {
                    showBlockedFallback(activity, null, true, false, null);
                }
                return;
            }
            usageAccessLauncher.launch(intent);
        } catch (ActivityNotFoundException | SecurityException ignored) {
            if (onUnavailable != null) {
                onUnavailable.run();
            } else {
                showBlockedFallback(activity, null, true, false, null);
            }
        }
    }

    public static void handleUsageAccessResult(
            @NonNull AppCompatActivity activity,
            @NonNull ActivityResultLauncher<Intent> appDetailsLauncher,
            boolean cancelable,
            @Nullable Runnable onGranted,
            @Nullable Runnable onDismissed
    ) {
        if (activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        if (AppUsageTracker.hasUsageStatsPermission(activity)) {
            if (onGranted != null) {
                onGranted.run();
            }
            return;
        }
        showBlockedFallback(activity, appDetailsLauncher, cancelable, true, onDismissed);
    }

    public static void handleAppDetailsResult(
            @NonNull AppCompatActivity activity,
            @NonNull ActivityResultLauncher<Intent> usageAccessLauncher,
            boolean cancelable,
            @Nullable Runnable onGranted,
            @Nullable Runnable onDismissed
    ) {
        if (activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        if (AppUsageTracker.hasUsageStatsPermission(activity)) {
            if (onGranted != null) {
                onGranted.run();
            }
            return;
        }
        new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.usage_setup_after_app_info_title)
                .setMessage(R.string.usage_setup_after_app_info_msg)
                .setCancelable(cancelable)
                .setNegativeButton(R.string.usage_setup_continue_btn, (d, w) -> {
                    if (onDismissed != null) {
                        onDismissed.run();
                    }
                })
                .setPositiveButton(R.string.usage_setup_allow_btn, (d, w) ->
                        launchUsageAccessSettings(activity, usageAccessLauncher, onDismissed))
                .show();
    }

    public static void showBlockedFallback(
            @NonNull AppCompatActivity activity,
            @Nullable ActivityResultLauncher<Intent> appDetailsLauncher,
            boolean cancelable,
            boolean offerAppInfo,
            @Nullable Runnable onDismissed
    ) {
        if (activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.usage_setup_blocked_title)
                .setMessage(offerAppInfo
                        ? R.string.usage_setup_restricted_msg
                        : R.string.usage_setup_blocked_msg)
                .setCancelable(cancelable)
                .setPositiveButton(R.string.usage_setup_continue_btn, (d, w) -> {
                    if (onDismissed != null) {
                        onDismissed.run();
                    }
                });
        if (offerAppInfo && appDetailsLauncher != null) {
            builder.setNeutralButton(R.string.usage_setup_app_info_btn, (d, w) -> {
                try {
                    appDetailsLauncher.launch(AppUsageTracker.buildAppDetailsSettingsIntent(activity));
                } catch (ActivityNotFoundException | SecurityException ignored) {
                    if (onDismissed != null) {
                        onDismissed.run();
                    }
                }
            });
        }
        builder.show();
    }
}
