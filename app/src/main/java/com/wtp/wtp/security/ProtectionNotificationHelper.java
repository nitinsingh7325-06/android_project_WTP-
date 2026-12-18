package com.wtp.wtp.security;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

import com.wtp.wtp.R;
import com.wtp.wtp.ui.dashboard.DashboardActivity;
import com.wtp.wtp.ui.pin.PinSetupActivity;

/**
 * Manages Android-compliant notification channels, discreet verification prompts,
 * and high-priority intruder alarm / notification-based CameraX capture prompts.
 */
public final class ProtectionNotificationHelper {

    public static final String CHANNEL_SERVICE_ID = "wtf_protection_status";
    public static final String CHANNEL_ALERT_ID = "wtf_verification_alerts";
    public static final String CHANNEL_ALARM_ID = "wtp_intruder_alarm";

    public static final int NOTIFICATION_ID_SERVICE = 2001;
    public static final int NOTIFICATION_ID_VERIFICATION = 2002;
    public static final int NOTIFICATION_ID_ALARM = 2003;

    private ProtectionNotificationHelper() {
    }

    public static boolean hasNotificationPermission(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return true;
        }
        return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED;
    }

    public static void createChannels(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) {
            return;
        }

        NotificationChannel serviceChannel = new NotificationChannel(
                CHANNEL_SERVICE_ID,
                context.getString(R.string.notif_channel_service_name),
                NotificationManager.IMPORTANCE_LOW
        );
        serviceChannel.setDescription(context.getString(R.string.notif_channel_service_desc));
        serviceChannel.setShowBadge(false);
        manager.createNotificationChannel(serviceChannel);

        NotificationChannel alertChannel = new NotificationChannel(
                CHANNEL_ALERT_ID,
                context.getString(R.string.notif_channel_alert_name),
                NotificationManager.IMPORTANCE_HIGH
        );
        alertChannel.setDescription(context.getString(R.string.notif_channel_alert_desc));
        alertChannel.enableVibration(true);
        alertChannel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        manager.createNotificationChannel(alertChannel);

        NotificationChannel alarmChannel = new NotificationChannel(
                CHANNEL_ALARM_ID,
                context.getString(R.string.notif_channel_alarm_name),
                NotificationManager.IMPORTANCE_HIGH
        );
        alarmChannel.setDescription(context.getString(R.string.notif_channel_alarm_desc));
        alarmChannel.enableVibration(true);
        alarmChannel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        manager.createNotificationChannel(alarmChannel);
    }

    public static Notification buildServiceNotification(
            Context context,
            PickupMonitorStateMachine.MonitorState state
    ) {
        createChannels(context);

        Intent dashboardIntent = new Intent(context, DashboardActivity.class);
        dashboardIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent contentIntent = PendingIntent.getActivity(
                context,
                NOTIFICATION_ID_SERVICE,
                dashboardIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        int titleRes = R.string.notif_service_title_active;
        int bodyRes;
        switch (state) {
            case UNATTENDED:
                bodyRes = R.string.notif_service_body_unattended;
                break;
            case PICKUP_DETECTED:
                bodyRes = R.string.notif_service_body_pickup;
                break;
            case AWAITING_VERIFICATION:
            case REMINDER_SENT:
                bodyRes = R.string.notif_service_body_pending;
                break;
            case ACTIVE_MONITORING:
            default:
                bodyRes = R.string.notif_service_body_monitoring;
                break;
        }

        return new NotificationCompat.Builder(context, CHANNEL_SERVICE_ID)
                .setSmallIcon(R.drawable.ic_shield_check)
                .setContentTitle(context.getString(titleRes))
                .setContentText(context.getString(bodyRes))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setContentIntent(contentIntent)
                .build();
    }

    public static void updateServiceNotification(
            Context context,
            PickupMonitorStateMachine.MonitorState state
    ) {
        if (!hasNotificationPermission(context)) {
            return;
        }
        NotificationManagerCompat.from(context)
                .notify(NOTIFICATION_ID_SERVICE, buildServiceNotification(context, state));
    }

    public static void showVerificationPrompt(Context context, String eventId, boolean isReminder) {
        if (!hasNotificationPermission(context)) {
            return;
        }
        createChannels(context);

        Intent verifyIntent = new Intent(context, PinSetupActivity.class);
        verifyIntent.putExtra(PinSetupActivity.EXTRA_VERIFY_MODE, true);
        if (eventId != null) {
            verifyIntent.putExtra(PinSetupActivity.EXTRA_EVENT_ID, eventId);
        }
        verifyIntent.addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP
        );

        PendingIntent tapIntent = PendingIntent.getActivity(
                context,
                NOTIFICATION_ID_VERIFICATION,
                verifyIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        int titleRes = isReminder
                ? R.string.notif_verify_reminder_title
                : R.string.notif_verify_title;
        int bodyRes = isReminder
                ? R.string.notif_verify_reminder_body
                : R.string.notif_verify_body;

        Notification notification = new NotificationCompat.Builder(context, CHANNEL_ALERT_ID)
                .setSmallIcon(R.drawable.ic_pin_lock)
                .setContentTitle(context.getString(titleRes))
                .setContentText(context.getString(bodyRes))
                .setStyle(new NotificationCompat.BigTextStyle().bigText(context.getString(bodyRes)))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setAutoCancel(false)
                .setOnlyAlertOnce(!isReminder)
                .setContentIntent(tapIntent)
                .build();

        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID_VERIFICATION, notification);
    }

    public static void showAlarmVerificationNotification(
            Context context,
            String eventId,
            boolean backgroundCameraCaptureWorkflow
    ) {
        if (!hasNotificationPermission(context)) {
            return;
        }
        createChannels(context);

        Intent alarmPinIntent = new Intent(context, PinSetupActivity.class);
        alarmPinIntent.putExtra(PinSetupActivity.EXTRA_VERIFY_MODE, true);
        alarmPinIntent.putExtra(PinSetupActivity.EXTRA_ALARM_ACTIVE, true);
        alarmPinIntent.putExtra(PinSetupActivity.EXTRA_CAPTURE_INTRUDER, true);
        if (eventId != null) {
            alarmPinIntent.putExtra(PinSetupActivity.EXTRA_EVENT_ID, eventId);
        }
        alarmPinIntent.addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP
        );

        PendingIntent fullScreenPendingIntent = PendingIntent.getActivity(
                context,
                NOTIFICATION_ID_ALARM,
                alarmPinIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        int bodyRes = backgroundCameraCaptureWorkflow
                ? R.string.notif_alarm_body_camera_workflow
                : R.string.notif_alarm_body;

        Notification notification = new NotificationCompat.Builder(context, CHANNEL_ALARM_ID)
                .setSmallIcon(R.drawable.ic_pin_lock)
                .setContentTitle(context.getString(R.string.notif_alarm_title))
                .setContentText(context.getString(bodyRes))
                .setStyle(new NotificationCompat.BigTextStyle().bigText(context.getString(bodyRes)))
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setAutoCancel(false)
                .setContentIntent(fullScreenPendingIntent)
                .setFullScreenIntent(fullScreenPendingIntent, true)
                .addAction(
                        R.drawable.ic_pin_lock,
                        context.getString(R.string.notif_action_stop_alarm_pin),
                        fullScreenPendingIntent
                )
                .build();

        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID_ALARM, notification);
    }

    public static void cancelVerificationNotification(Context context) {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID_VERIFICATION);
    }

    public static void cancelAlarmNotification(Context context) {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID_ALARM);
    }
}
