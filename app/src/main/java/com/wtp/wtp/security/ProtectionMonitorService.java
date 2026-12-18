package com.wtp.wtp.security;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.hardware.Sensor;
import android.hardware.SensorManager;
import android.hardware.TriggerEvent;
import android.hardware.TriggerEventListener;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.text.TextUtils;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.wtp.wtp.R;
import com.wtp.wtp.WtpApplication;
import com.wtp.wtp.data.ActivityEvent;
import com.wtp.wtp.data.ActivityLogRepository;
import com.wtp.wtp.data.AppUsageSession;
import com.wtp.wtp.data.SecurityPreferences;
import com.wtp.wtp.ml.AccelerometerFeatureExtractor;
import com.wtp.wtp.ml.MovementClassifier;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Android-compliant Foreground Service running WTP movement monitoring:
 * 1. Monitors accelerometer + orientation tilt and classifies movement via TensorFlow Lite.
 * 2. Marks device unattended after 5 minutes without movement (persisted across restarts).
 * 3. Immediately posts verification notification on pickup from unattended state without duplicates.
 * 4. Sends one reminder after 20 seconds, then triggers alarm + unverified Activity Trace +
 *    foreground or notification-based CameraX capture workflow after the reminder window.
 * 5. Stops alarm and unverified Activity Trace immediately upon valid owner PIN verification.
 */
public class ProtectionMonitorService extends Service {

    public static final String ACTION_START_MONITORING = "com.wtp.wtp.action.START_MONITORING";
    public static final String ACTION_STOP_MONITORING = "com.wtp.wtp.action.STOP_MONITORING";
    public static final String ACTION_OWNER_PIN_VERIFIED = "com.wtp.wtp.action.OWNER_PIN_VERIFIED";
    public static final String ACTION_EVALUATE_TIMER = "com.wtp.wtp.action.EVALUATE_TIMER";
    public static final String ACTION_STATE_CHANGED = "com.wtp.wtp.action.MONITOR_STATE_CHANGED";
    public static final String ACTION_UNVERIFIED_ALERT = "com.wtp.wtp.action.UNVERIFIED_ALERT";
    public static final String EXTRA_EVENT_ID = "extra_event_id";

    private static final long SENSOR_COOLDOWN_MS = 1_500L;
    private static final long ML_POST_MOVEMENT_DELAY_MS = 1_400L;
    private static final long UNVERIFIED_TRACE_INTERVAL_MS = 8_000L;
    private static final int ALARM_REQUEST_CODE = 3001;

    private SecurityPreferences preferences;
    private ActivityLogRepository logRepository;
    private PickupMonitorStateMachine stateMachine;
    private MovementDetector movementDetector;
    private MovementClassifier movementClassifier;
    private PowerManager powerManager;
    private AlarmManager alarmManager;
    private SensorManager sensorManager;
    private Sensor significantMotionSensor;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService workerExecutor = Executors.newSingleThreadExecutor();
    private final Runnable timerEvaluationRunnable = this::evaluateTimeTransitions;
    private final Runnable mlClassificationRunnable = this::runWindowClassification;
    private final Runnable unverifiedTraceRunnable = this::pollUnverifiedAppTrace;

    private String currentEventId;
    private String pendingMlEventId;
    private boolean receiversRegistered = false;
    private boolean significantMotionArmed = false;

    private final TriggerEventListener significantMotionListener = new TriggerEventListener() {
        @Override
        public void onTrigger(TriggerEvent event) {
            significantMotionArmed = false;
            mainHandler.post(() -> handleMovement(
                    PickupMonitorStateMachine.DEFAULT_PICKUP_DELTA_THRESHOLD + 0.5f
            ));
        }
    };

    private final BroadcastReceiver systemScreenReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) {
                return;
            }
            String action = intent.getAction();
            if (Intent.ACTION_SCREEN_ON.equals(action) || Intent.ACTION_USER_PRESENT.equals(action)) {
                evaluateTimeTransitions();
                handleScreenActivated();
            }
        }
    };

    private final BroadcastReceiver internalTimerReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent != null && ACTION_EVALUATE_TIMER.equals(intent.getAction())) {
                evaluateTimeTransitions();
            }
        }
    };

    public static void startMonitoring(Context context) {
        Intent intent = new Intent(context, ProtectionMonitorService.class);
        intent.setAction(ACTION_START_MONITORING);
        ContextCompat.startForegroundService(context, intent);
    }

    public static void stopMonitoring(Context context) {
        Intent intent = new Intent(context, ProtectionMonitorService.class);
        intent.setAction(ACTION_STOP_MONITORING);
        try {
            context.startService(intent);
        } catch (IllegalStateException ignored) {
            // Service not running.
        }
    }

    public static void notifyPinVerified(Context context, @Nullable String eventId) {
        Intent intent = new Intent(context, ProtectionMonitorService.class);
        intent.setAction(ACTION_OWNER_PIN_VERIFIED);
        if (eventId != null) {
            intent.putExtra(EXTRA_EVENT_ID, eventId);
        }
        try {
            context.startService(intent);
        } catch (IllegalStateException e) {
            SecurityPreferences prefs = new SecurityPreferences(context);
            if (prefs.isProtectionEnabled()) {
                ContextCompat.startForegroundService(context, intent);
            }
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        preferences = new SecurityPreferences(this);
        logRepository = new ActivityLogRepository(this);
        stateMachine = new PickupMonitorStateMachine();
        powerManager = (PowerManager) getSystemService(Context.POWER_SERVICE);
        alarmManager = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
        sensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        if (sensorManager != null) {
            significantMotionSensor = sensorManager.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION);
        }

        try {
            movementClassifier = new MovementClassifier(this);
        } catch (IOException | RuntimeException ignored) {
            movementClassifier = null;
        }

        movementDetector = new MovementDetector(
                this,
                delta -> mainHandler.post(() -> handleMovement(delta)),
                SENSOR_COOLDOWN_MS
        );

        ProtectionNotificationHelper.createChannels(this);
        registerReceivers();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START_MONITORING;

        if (ACTION_STOP_MONITORING.equals(action)) {
            stopMonitoringInternal();
            return START_NOT_STICKY;
        }

        if (ACTION_OWNER_PIN_VERIFIED.equals(action)) {
            String eventId = intent != null ? intent.getStringExtra(EXTRA_EVENT_ID) : null;
            handleOwnerPinVerified(eventId);
            return preferences.isProtectionEnabled() ? START_STICKY : START_NOT_STICKY;
        }

        if (!preferences.isProtectionEnabled()) {
            startForegroundCompat(PickupMonitorStateMachine.MonitorState.ACTIVE_MONITORING);
            stopMonitoringInternal();
            return START_NOT_STICKY;
        }

        if (preferences.isAlarmActive() && !IntruderAlarmManager.isPlaying()) {
            IntruderAlarmManager.startAlarm(this);
        }

        if (preferences.isUnverifiedSessionActive()) {
            scheduleNextUnverifiedTracePoll();
        }

        if (stateMachine.getState() == PickupMonitorStateMachine.MonitorState.DISABLED) {
            restoreOrArmStateMachine();
            movementDetector.start();
            long remaining = stateMachine.getRemainingForActiveTimers(SystemClock.elapsedRealtime());
            if (remaining > 0L) {
                scheduleNextEvaluation(remaining);
            } else {
                evaluateTimeTransitions();
            }
        }

        startForegroundCompat(stateMachine.getState());
        return START_STICKY;
    }

    private void restoreOrArmStateMachine() {
        long nowElapsed = SystemClock.elapsedRealtime();
        long wallNow = System.currentTimeMillis();
        String savedStateName = preferences.getMonitorState();
        PickupMonitorStateMachine.MonitorState savedState = parseMonitorState(savedStateName);

        if (savedState == PickupMonitorStateMachine.MonitorState.DISABLED) {
            stateMachine.arm(nowElapsed);
            currentEventId = null;
            preferences.setLastMovementWallMs(wallNow);
            preferences.setUnattendedSinceMs(0L);
            preferences.setPromptShownWallMs(0L);
            preferences.setReminderSentWallMs(0L);
            preferences.setActiveEventId(null);
            syncPersistedStateAndBroadcast();
            return;
        }

        long lastMoveWall = preferences.getLastMovementWallMs();
        long promptWall = preferences.getPromptShownWallMs();
        long reminderWall = preferences.getReminderSentWallMs();

        long lastMoveAgo = lastMoveWall > 0L ? Math.max(0L, wallNow - lastMoveWall) : 0L;
        long promptAgo = promptWall > 0L ? Math.max(0L, wallNow - promptWall) : 0L;
        long reminderAgo = reminderWall > 0L ? Math.max(0L, wallNow - reminderWall) : 0L;

        currentEventId = preferences.getActiveEventId();
        stateMachine.restore(savedState, nowElapsed, lastMoveAgo, promptAgo, reminderAgo);
        if (savedState == PickupMonitorStateMachine.MonitorState.UNATTENDED) {
            armSignificantMotion();
        }
        syncPersistedStateAndBroadcast();
    }

    private static PickupMonitorStateMachine.MonitorState parseMonitorState(@Nullable String name) {
        if (TextUtils.isEmpty(name)) {
            return PickupMonitorStateMachine.MonitorState.DISABLED;
        }
        for (PickupMonitorStateMachine.MonitorState val : PickupMonitorStateMachine.MonitorState.values()) {
            if (val.name().equals(name)) {
                return val;
            }
        }
        return PickupMonitorStateMachine.MonitorState.DISABLED;
    }

    private void startForegroundCompat(PickupMonitorStateMachine.MonitorState state) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                    ProtectionNotificationHelper.NOTIFICATION_ID_SERVICE,
                    ProtectionNotificationHelper.buildServiceNotification(this, state),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            );
        } else {
            startForeground(
                    ProtectionNotificationHelper.NOTIFICATION_ID_SERVICE,
                    ProtectionNotificationHelper.buildServiceNotification(this, state)
            );
        }
    }

    private void handleMovement(float deltaMagnitude) {
        if (!preferences.isProtectionEnabled()) {
            return;
        }
        long nowElapsed = SystemClock.elapsedRealtime();
        boolean interactive = isScreenInteractive();
        PickupMonitorStateMachine.Action result =
                stateMachine.onMovementDetected(nowElapsed, deltaMagnitude, interactive);

        if (stateMachine.getState() == PickupMonitorStateMachine.MonitorState.ACTIVE_MONITORING) {
            preferences.setLastMovementWallMs(System.currentTimeMillis());
            scheduleNextEvaluation(stateMachine.getRemainingUntilUnattendedMs(nowElapsed));
        }

        if (result == PickupMonitorStateMachine.Action.PICKUP_AND_PROMPT_VERIFICATION) {
            disarmSignificantMotion();
            long wallNow = System.currentTimeMillis();
            currentEventId = logRepository.recordPickup(
                    deltaMagnitude,
                    wallNow,
                    getString(R.string.activity_detail_screen_active_prompt)
            );
            logRepository.markScreenActive(
                    currentEventId,
                    wallNow,
                    getString(R.string.activity_detail_screen_active_prompt)
            );
            preferences.setActiveEventId(currentEventId);
            preferences.setPromptShownWallMs(wallNow);
            preferences.setReminderSentWallMs(0L);
            scheduleMlClassification(currentEventId);
            syncPersistedStateAndBroadcast();
            ProtectionNotificationHelper.updateServiceNotification(this, stateMachine.getState());

            if (!currentEventId.equals(preferences.getLastPromptedEventId())) {
                preferences.setLastPromptedEventId(currentEventId);
                ProtectionNotificationHelper.showVerificationPrompt(this, currentEventId, false);
            }
            scheduleNextEvaluation(stateMachine.getReminderDelayMs());
        } else {
            scheduleMlClassification(currentEventId);
        }
    }

    private void scheduleMlClassification(@Nullable String eventId) {
        pendingMlEventId = eventId;
        mainHandler.removeCallbacks(mlClassificationRunnable);
        mainHandler.postDelayed(mlClassificationRunnable, ML_POST_MOVEMENT_DELAY_MS);
    }

    private void runWindowClassification() {
        if (movementClassifier == null || !preferences.isProtectionEnabled()) {
            return;
        }
        List<AccelerometerFeatureExtractor.Sample> snapshot = movementDetector.getWindowSnapshot();
        if (snapshot.size() < AccelerometerFeatureExtractor.MIN_SAMPLES) {
            return;
        }
        final String targetEventId = pendingMlEventId != null
                ? pendingMlEventId
                : preferences.getActiveEventId();
        workerExecutor.execute(() -> {
            try {
                MovementClassifier.PredictionResult result = movementClassifier.classify(snapshot);
                preferences.setLastMlPrediction(result.movementClass.name(), result.confidence);
                if (targetEventId != null) {
                    logRepository.updateMlPrediction(
                            targetEventId,
                            result.movementClass.name(),
                            result.confidence
                    );
                }
                mainHandler.post(() -> sendBroadcast(
                        new Intent(ACTION_STATE_CHANGED).setPackage(getPackageName())
                ));
            } catch (RuntimeException ignored) {
                // Skip malformed window safely.
            }
        });
    }

    private void handleScreenActivated() {
        if (!preferences.isProtectionEnabled()) {
            return;
        }
        long nowElapsed = SystemClock.elapsedRealtime();
        PickupMonitorStateMachine.Action action = stateMachine.onScreenBecameActive(nowElapsed);
        if (action == PickupMonitorStateMachine.Action.SHOW_VERIFICATION_PROMPT) {
            if (currentEventId == null) {
                currentEventId = preferences.getActiveEventId();
            }
            long wallNow = System.currentTimeMillis();
            if (currentEventId != null) {
                logRepository.markScreenActive(
                        currentEventId,
                        wallNow,
                        getString(R.string.activity_detail_screen_active_prompt)
                );
                preferences.setPromptShownWallMs(wallNow);
            }
            syncPersistedStateAndBroadcast();
            ProtectionNotificationHelper.updateServiceNotification(this, stateMachine.getState());
            if (currentEventId == null || !currentEventId.equals(preferences.getLastPromptedEventId())) {
                preferences.setLastPromptedEventId(currentEventId);
                ProtectionNotificationHelper.showVerificationPrompt(this, currentEventId, false);
            }
            scheduleNextEvaluation(stateMachine.getReminderDelayMs());
        }
    }

    private void evaluateTimeTransitions() {
        if (!preferences.isProtectionEnabled()) {
            return;
        }
        long nowElapsed = SystemClock.elapsedRealtime();
        PickupMonitorStateMachine.Action action = stateMachine.evaluateTime(nowElapsed);

        switch (action) {
            case MARKED_UNATTENDED:
                preferences.setUnattendedSinceMs(System.currentTimeMillis());
                movementDetector.resetRestingReference();
                syncPersistedStateAndBroadcast();
                ProtectionNotificationHelper.updateServiceNotification(this, stateMachine.getState());
                armSignificantMotion();
                break;

            case SEND_REMINDER:
                if (currentEventId == null) {
                    currentEventId = preferences.getActiveEventId();
                }
                long reminderWallNow = System.currentTimeMillis();
                if (currentEventId != null) {
                    logRepository.markReminderSent(
                            currentEventId,
                            reminderWallNow,
                            getString(R.string.activity_detail_reminder_sent)
                    );
                }
                preferences.setReminderSentWallMs(reminderWallNow);
                syncPersistedStateAndBroadcast();
                ProtectionNotificationHelper.updateServiceNotification(this, stateMachine.getState());
                if (currentEventId == null || !currentEventId.equals(preferences.getLastReminderEventId())) {
                    preferences.setLastReminderEventId(currentEventId);
                    ProtectionNotificationHelper.showVerificationPrompt(this, currentEventId, true);
                }
                scheduleNextEvaluation(stateMachine.getUnverifiedGraceMs());
                break;

            case MARK_UNVERIFIED:
                if (currentEventId == null) {
                    currentEventId = preferences.getActiveEventId();
                }
                final String unverifiedEventId = currentEventId;
                final long wallNow = System.currentTimeMillis();

                boolean inForegroundCameraReady = WtpApplication.isAppInForeground()
                        && IntruderCameraCapturer.hasCameraPermission(this);

                if (unverifiedEventId != null) {
                    String detailMsg = inForegroundCameraReady
                            ? getString(R.string.activity_detail_unverified_saved)
                            : getString(R.string.activity_detail_unverified_camera_notif);
                    logRepository.markUnverifiedActivity(unverifiedEventId, wallNow, detailMsg);
                    logRepository.markAlarmTriggered(unverifiedEventId);

                    ActivityEvent ev = logRepository.findById(unverifiedEventId);
                    long traceStartMs = (ev != null && ev.pickupTimeMs > 0L) ? ev.pickupTimeMs : wallNow;
                    if (preferences.isUnverifiedSessionActive()) {
                        String prevEventId = preferences.getUnverifiedSessionEventId();
                        long prevStartMs = preferences.getUnverifiedSessionStartMs();
                        if (!TextUtils.isEmpty(prevEventId)
                                && !prevEventId.equals(unverifiedEventId)
                                && prevStartMs > 0L
                                && wallNow > prevStartMs) {
                            captureUnverifiedAppTraceAsync(prevEventId, prevStartMs, wallNow, true);
                            traceStartMs = Math.max(traceStartMs, wallNow);
                        }
                    }
                    preferences.startUnverifiedSession(unverifiedEventId, traceStartMs);
                    captureUnverifiedAppTraceAsync(unverifiedEventId, traceStartMs, wallNow, false);
                    scheduleNextUnverifiedTracePoll();
                }

                preferences.setAlarmActive(true, unverifiedEventId);
                preferences.setPendingCaptureEventId(unverifiedEventId);
                IntruderAlarmManager.startAlarm(this);

                currentEventId = null;
                preferences.setActiveEventId(null);
                preferences.setUnattendedSinceMs(0L);
                preferences.setPromptShownWallMs(0L);
                preferences.setReminderSentWallMs(0L);
                preferences.setLastMovementWallMs(wallNow);
                syncPersistedStateAndBroadcast();
                ProtectionNotificationHelper.cancelVerificationNotification(this);
                ProtectionNotificationHelper.updateServiceNotification(this, stateMachine.getState());
                ProtectionNotificationHelper.showAlarmVerificationNotification(
                        this,
                        unverifiedEventId,
                        !inForegroundCameraReady
                );

                if (inForegroundCameraReady) {
                    Intent alertBroadcast = new Intent(ACTION_UNVERIFIED_ALERT)
                            .setPackage(getPackageName())
                            .putExtra(EXTRA_EVENT_ID, unverifiedEventId);
                    sendBroadcast(alertBroadcast);
                }

                scheduleNextEvaluation(stateMachine.getStationaryDurationMs());
                break;

            case NONE:
            default:
                long remaining = stateMachine.getRemainingForActiveTimers(nowElapsed);
                if (remaining > 0L) {
                    scheduleNextEvaluation(remaining);
                }
                break;
        }
    }

    private void pollUnverifiedAppTrace() {
        if (!preferences.isProtectionEnabled() || !preferences.isUnverifiedSessionActive()) {
            return;
        }
        String traceEventId = preferences.getUnverifiedSessionEventId();
        long startMs = preferences.getUnverifiedSessionStartMs();
        long now = System.currentTimeMillis();
        if (!TextUtils.isEmpty(traceEventId) && startMs > 0L && now > startMs) {
            captureUnverifiedAppTraceAsync(traceEventId, startMs, now, false);
        }
        scheduleNextUnverifiedTracePoll();
    }

    private void scheduleNextUnverifiedTracePoll() {
        mainHandler.removeCallbacks(unverifiedTraceRunnable);
        mainHandler.postDelayed(unverifiedTraceRunnable, UNVERIFIED_TRACE_INTERVAL_MS);
    }

    private void captureUnverifiedAppTraceAsync(
            String eventId,
            long startMs,
            long endMs,
            boolean isFinalFlush
    ) {
        if (!AppUsageTracker.hasUsageStatsPermission(this) || TextUtils.isEmpty(eventId) || endMs <= startMs) {
            return;
        }
        if (!isFinalFlush && !preferences.isUnverifiedSessionActive()) {
            return;
        }
        workerExecutor.execute(() -> {
            if (!isFinalFlush && !preferences.isUnverifiedSessionActive()) {
                return;
            }
            List<AppUsageSession> sessions = AppUsageTracker.queryForegroundSessions(
                    this,
                    startMs,
                    endMs
            );
            if (!sessions.isEmpty()) {
                logRepository.attachAppTrace(eventId, sessions);
                mainHandler.post(() -> sendBroadcast(
                        new Intent(ACTION_STATE_CHANGED).setPackage(getPackageName())
                ));
            }
        });
    }

    private void handleOwnerPinVerified(@Nullable String eventId) {
        long wallNow = System.currentTimeMillis();
        String resolvedId = eventId != null ? eventId : currentEventId;
        if (resolvedId == null) {
            resolvedId = preferences.getActiveEventId();
        }
        String alarmEventId = preferences.getAlarmEventId();

        // Stop unverified session tracing immediately on owner verification; never record verified owner usage.
        mainHandler.removeCallbacks(unverifiedTraceRunnable);
        if (preferences.isUnverifiedSessionActive()) {
            String unverifiedTraceEventId = preferences.getUnverifiedSessionEventId();
            long unverifiedStartMs = preferences.getUnverifiedSessionStartMs();
            preferences.stopUnverifiedSession();
            if (!TextUtils.isEmpty(unverifiedTraceEventId) && unverifiedStartMs > 0L && wallNow > unverifiedStartMs) {
                captureUnverifiedAppTraceAsync(unverifiedTraceEventId, unverifiedStartMs, wallNow, true);
            }
        }

        logRepository.markOwnerVerified(
                resolvedId,
                wallNow,
                getString(R.string.activity_detail_owner_verified)
        );

        if (preferences.isAlarmActive() || IntruderAlarmManager.isPlaying()) {
            IntruderAlarmManager.stopAlarm(this);
            logRepository.markAlarmSilenced(alarmEventId != null ? alarmEventId : resolvedId, wallNow);
            preferences.setAlarmActive(false, null);
        }
        preferences.setPendingCaptureEventId(null);

        currentEventId = null;
        preferences.setActiveEventId(null);
        preferences.setUnattendedSinceMs(0L);
        preferences.setPromptShownWallMs(0L);
        preferences.setReminderSentWallMs(0L);
        preferences.setLastPromptedEventId(null);
        preferences.setLastReminderEventId(null);
        preferences.setLastMovementWallMs(wallNow);

        stateMachine.onOwnerVerified(SystemClock.elapsedRealtime());
        movementDetector.resetRestingReference();
        disarmSignificantMotion();
        ProtectionNotificationHelper.cancelVerificationNotification(this);
        ProtectionNotificationHelper.cancelAlarmNotification(this);

        if (preferences.isProtectionEnabled()) {
            startForegroundCompat(stateMachine.getState());
            syncPersistedStateAndBroadcast();
            ProtectionNotificationHelper.updateServiceNotification(this, stateMachine.getState());
            scheduleNextEvaluation(stateMachine.getStationaryDurationMs());
        } else {
            stopMonitoringInternal();
        }
    }

    private void stopMonitoringInternal() {
        cancelScheduledEvaluations();
        mainHandler.removeCallbacks(mlClassificationRunnable);
        mainHandler.removeCallbacks(unverifiedTraceRunnable);
        movementDetector.stop();
        disarmSignificantMotion();
        stateMachine.disarm();
        currentEventId = null;
        if (!preferences.isAlarmActive()) {
            IntruderAlarmManager.stopAlarm(this);
            ProtectionNotificationHelper.cancelAlarmNotification(this);
        }
        if (preferences.isUnverifiedSessionActive()) {
            final String flushEventId = preferences.getUnverifiedSessionEventId();
            final long flushStartMs = preferences.getUnverifiedSessionStartMs();
            final long flushEndMs = System.currentTimeMillis();
            preferences.stopUnverifiedSession();
            if (!TextUtils.isEmpty(flushEventId) && flushStartMs > 0L && flushEndMs > flushStartMs
                    && AppUsageTracker.hasUsageStatsPermission(this)) {
                final Context appCtx = getApplicationContext();
                Executors.newSingleThreadExecutor().execute(() -> {
                    List<AppUsageSession> sessions =
                            AppUsageTracker.queryForegroundSessions(appCtx, flushStartMs, flushEndMs);
                    if (!sessions.isEmpty()) {
                        new ActivityLogRepository(appCtx).attachAppTrace(flushEventId, sessions);
                        appCtx.sendBroadcast(new Intent(ACTION_STATE_CHANGED).setPackage(appCtx.getPackageName()));
                    }
                });
            }
        }
        preferences.clearMonitorRuntimeState();
        ProtectionNotificationHelper.cancelVerificationNotification(this);
        sendBroadcast(new Intent(ACTION_STATE_CHANGED).setPackage(getPackageName()));

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } else {
            //noinspection deprecation
            stopForeground(true);
        }
        stopSelf();
    }

    private void syncPersistedStateAndBroadcast() {
        preferences.setMonitorState(stateMachine.getState().name());
        sendBroadcast(new Intent(ACTION_STATE_CHANGED).setPackage(getPackageName()));
    }

    private void scheduleNextEvaluation(long delayMs) {
        cancelScheduledEvaluations();
        long safeDelay = Math.max(1_000L, delayMs);
        mainHandler.postDelayed(timerEvaluationRunnable, safeDelay);

        if (alarmManager != null) {
            long triggerAt = SystemClock.elapsedRealtime() + safeDelay;
            boolean canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                    || alarmManager.canScheduleExactAlarms();
            if (canExact) {
                alarmManager.setExactAndAllowWhileIdle(
                        AlarmManager.ELAPSED_REALTIME_WAKEUP,
                        triggerAt,
                        getTimerPendingIntent()
                );
            } else {
                alarmManager.setAndAllowWhileIdle(
                        AlarmManager.ELAPSED_REALTIME_WAKEUP,
                        triggerAt,
                        getTimerPendingIntent()
                );
            }
        }
    }

    private void cancelScheduledEvaluations() {
        mainHandler.removeCallbacks(timerEvaluationRunnable);
        if (alarmManager != null) {
            alarmManager.cancel(getTimerPendingIntent());
        }
    }

    private PendingIntent getTimerPendingIntent() {
        Intent intent = new Intent(ACTION_EVALUATE_TIMER).setPackage(getPackageName());
        return PendingIntent.getBroadcast(
                this,
                ALARM_REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
    }

    private void armSignificantMotion() {
        if (sensorManager != null && significantMotionSensor != null && !significantMotionArmed) {
            significantMotionArmed = sensorManager.requestTriggerSensor(
                    significantMotionListener,
                    significantMotionSensor
            );
        }
    }

    private void disarmSignificantMotion() {
        if (sensorManager != null && significantMotionSensor != null && significantMotionArmed) {
            sensorManager.cancelTriggerSensor(significantMotionListener, significantMotionSensor);
            significantMotionArmed = false;
        }
    }

    private boolean isScreenInteractive() {
        return powerManager != null && powerManager.isInteractive();
    }

    private void registerReceivers() {
        if (receiversRegistered) {
            return;
        }
        IntentFilter screenFilter = new IntentFilter();
        screenFilter.addAction(Intent.ACTION_SCREEN_ON);
        screenFilter.addAction(Intent.ACTION_USER_PRESENT);
        ContextCompat.registerReceiver(
                this,
                systemScreenReceiver,
                screenFilter,
                ContextCompat.RECEIVER_NOT_EXPORTED
        );

        IntentFilter timerFilter = new IntentFilter(ACTION_EVALUATE_TIMER);
        ContextCompat.registerReceiver(
                this,
                internalTimerReceiver,
                timerFilter,
                ContextCompat.RECEIVER_NOT_EXPORTED
        );
        receiversRegistered = true;
    }

    @Override
    public void onDestroy() {
        cancelScheduledEvaluations();
        mainHandler.removeCallbacks(mlClassificationRunnable);
        mainHandler.removeCallbacks(unverifiedTraceRunnable);
        movementDetector.stop();
        disarmSignificantMotion();
        if (movementClassifier != null) {
            movementClassifier.close();
            movementClassifier = null;
        }
        workerExecutor.shutdownNow();
        if (receiversRegistered) {
            unregisterReceiver(systemScreenReceiver);
            unregisterReceiver(internalTimerReceiver);
            receiversRegistered = false;
        }
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
