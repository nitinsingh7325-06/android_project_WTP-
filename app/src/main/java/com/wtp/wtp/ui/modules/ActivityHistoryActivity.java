package com.wtp.wtp.ui.modules;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.wtp.wtp.R;
import com.wtp.wtp.data.ActivityEvent;
import com.wtp.wtp.data.ActivityLogRepository;
import com.wtp.wtp.data.AppUsageSession;
import com.wtp.wtp.data.IntruderPhoto;
import com.wtp.wtp.data.SecureIntruderPhotoStorage;
import com.wtp.wtp.data.SecurityPreferences;
import com.wtp.wtp.security.AppUsageTracker;
import com.wtp.wtp.security.ProtectionMonitorService;
import com.wtp.wtp.ui.common.CyberAnimUtils;
import com.wtp.wtp.ui.common.ToolbarHelper;
import com.wtp.wtp.ui.pin.PinSetupActivity;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Activity History timeline displaying local pickup detection events integrated with
 * TFLite ML movement predictions, alarm status, CameraX intruder photo previews,
 * and UsageStatsManager foreground app traces.
 */
public class ActivityHistoryActivity extends AppCompatActivity {

    private enum FilterMode {
        ALL,
        VERIFIED,
        UNVERIFIED,
        PENDING
    }

    private ActivityLogRepository logRepository;
    private SecureIntruderPhotoStorage photoStorage;
    private SecurityPreferences preferences;
    private final ExecutorService photoExecutor = Executors.newSingleThreadExecutor();
    private ActivityEventAdapter adapter;
    private FilterMode currentFilter = FilterMode.ALL;

    private TextView tvStatTotal;
    private TextView tvStatVerified;
    private TextView tvStatUnverified;
    private TextView tvStatPending;

    private TextView chipAll;
    private TextView chipVerified;
    private TextView chipUnverified;
    private TextView chipPending;
    private View btnClearHistory;

    private RecyclerView recyclerView;
    private View emptyContainer;
    private TextView tvEmptyTitle;

    private boolean receiverRegistered = false;

    private final BroadcastReceiver stateChangedReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            refreshHistory();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_activity_history);
        CyberAnimUtils.setupEdgeToEdge(this, R.id.activityHistoryRoot);

        logRepository = new ActivityLogRepository(this);
        photoStorage = new SecureIntruderPhotoStorage(this);
        preferences = new SecurityPreferences(this);

        ToolbarHelper.bind(
                this,
                findViewById(R.id.activityHistoryToolbar),
                R.string.activity_screen_title,
                R.string.activity_screen_subtitle
        );

        tvStatTotal = findViewById(R.id.tvStatTotal);
        tvStatVerified = findViewById(R.id.tvStatVerified);
        tvStatUnverified = findViewById(R.id.tvStatUnverified);
        tvStatPending = findViewById(R.id.tvStatPending);

        chipAll = findViewById(R.id.chipFilterAll);
        chipVerified = findViewById(R.id.chipFilterVerified);
        chipUnverified = findViewById(R.id.chipFilterUnverified);
        chipPending = findViewById(R.id.chipFilterPending);
        btnClearHistory = findViewById(R.id.btnClearHistory);

        recyclerView = findViewById(R.id.rvActivityEvents);
        emptyContainer = findViewById(R.id.emptyHistoryContainer);
        tvEmptyTitle = findViewById(R.id.tvEmptyTitle);

        adapter = new ActivityEventAdapter(
                photoStorage,
                photoExecutor,
                event -> {
                    Intent verifyIntent = new Intent(this, PinSetupActivity.class);
                    verifyIntent.putExtra(PinSetupActivity.EXTRA_VERIFY_MODE, true);
                    verifyIntent.putExtra(PinSetupActivity.EXTRA_EVENT_ID, event.id);
                    CyberAnimUtils.navigateWithFade(this, verifyIntent, false);
                },
                this::showLinkedPhotoDialog,
                this::showSessionDetailsDialog
        );
        recyclerView.setLayoutManager(new LinearLayoutManager(this));
        recyclerView.setAdapter(adapter);

        chipAll.setOnClickListener(v -> setFilter(FilterMode.ALL));
        chipVerified.setOnClickListener(v -> setFilter(FilterMode.VERIFIED));
        chipUnverified.setOnClickListener(v -> setFilter(FilterMode.UNVERIFIED));
        chipPending.setOnClickListener(v -> setFilter(FilterMode.PENDING));
        btnClearHistory.setOnClickListener(v -> confirmClearHistory());

        CyberAnimUtils.animateEntrance(findViewById(R.id.cardActivitySummary), 60L);
        updateFilterChipsUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!receiverRegistered) {
            ContextCompat.registerReceiver(
                    this,
                    stateChangedReceiver,
                    new IntentFilter(ProtectionMonitorService.ACTION_STATE_CHANGED),
                    ContextCompat.RECEIVER_NOT_EXPORTED
            );
            receiverRegistered = true;
        }
        refreshActiveUnverifiedTraceIfNeeded();
        refreshHistory();
    }

    private void refreshActiveUnverifiedTraceIfNeeded() {
        if (!preferences.isUnverifiedSessionActive()
                || !AppUsageTracker.hasUsageStatsPermission(this)) {
            return;
        }
        String activeId = preferences.getUnverifiedSessionEventId();
        long startMs = preferences.getUnverifiedSessionStartMs();
        long now = System.currentTimeMillis();
        if (TextUtils.isEmpty(activeId) || startMs <= 0L || now <= startMs) {
            return;
        }
        photoExecutor.execute(() -> {
            if (!preferences.isUnverifiedSessionActive()) {
                return;
            }
            List<AppUsageSession> liveSessions =
                    AppUsageTracker.queryForegroundSessions(this, startMs, now);
            if (!liveSessions.isEmpty()) {
                logRepository.attachAppTrace(activeId, liveSessions);
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        refreshHistory();
                    }
                });
            }
        });
    }

    @Override
    protected void onPause() {
        if (receiverRegistered) {
            unregisterReceiver(stateChangedReceiver);
            receiverRegistered = false;
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        photoExecutor.shutdownNow();
        super.onDestroy();
    }

    private void showLinkedPhotoDialog(ActivityEvent event) {
        String lookupId = event.photoId;
        if (TextUtils.isEmpty(lookupId) || photoStorage.findPhotoById(lookupId) == null) {
            List<IntruderPhoto> linked = photoStorage.getPhotosForEvent(event.id);
            lookupId = linked.isEmpty() ? "" : linked.get(0).id;
        }
        if (TextUtils.isEmpty(lookupId)) {
            return;
        }
        final String targetPhotoId = lookupId;
        photoExecutor.execute(() -> {
            IntruderPhoto meta = photoStorage.findPhotoById(targetPhotoId);
            Bitmap bmp = null;
            try {
                bmp = photoStorage.loadPhotoBitmap(targetPhotoId);
            } catch (GeneralSecurityException | IOException ignored) {
                // Ignore if photo deleted from vault.
            }
            final Bitmap decoded = bmp;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (decoded == null) {
                    CyberAnimUtils.navigateWithFade(
                            this,
                            new Intent(this, IntruderGalleryActivity.class),
                            false
                    );
                    return;
                }
                LinearLayout container = new LinearLayout(this);
                container.setOrientation(LinearLayout.VERTICAL);
                int pad = Math.round(16 * getResources().getDisplayMetrics().density);
                container.setPadding(pad, pad, pad, 0);

                ImageView iv = new ImageView(this);
                iv.setAdjustViewBounds(true);
                iv.setMaxHeight(Math.round(360 * getResources().getDisplayMetrics().density));
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                iv.setImageBitmap(decoded);
                container.addView(iv);

                String title = meta != null
                        ? meta.getFormattedDate() + " • " + meta.getFormattedTime()
                        : event.getFormattedDate() + " • " + event.getFormattedTime();

                new MaterialAlertDialogBuilder(this)
                        .setTitle(title)
                        .setView(container)
                        .setPositiveButton(android.R.string.ok, null)
                        .setNeutralButton(R.string.card_intruder_title, (d, w) ->
                                CyberAnimUtils.navigateWithFade(
                                        this,
                                        new Intent(this, IntruderGalleryActivity.class),
                                        false
                                ))
                        .show();
            });
        });
    }

    private void showSessionDetailsDialog(ActivityEvent event) {
        StringBuilder details = new StringBuilder();
        details.append("Status: ").append(event.status).append("\n");
        details.append("Pickup: ").append(event.getFormattedDate())
                .append(" ").append(event.getFormattedTime()).append("\n");
        String resolvedAt = event.getFormattedResolvedTime();
        if (!resolvedAt.isEmpty()) {
            details.append("Resolved: ").append(resolvedAt).append("\n");
        }
        if (event.alarmTriggered) {
            String silencedAt = event.getFormattedAlarmSilencedTime();
            details.append("Alarm: ")
                    .append(silencedAt.isEmpty() ? "Triggered" : "Silenced at " + silencedAt)
                    .append("\n");
        }
        if (!TextUtils.isEmpty(event.detail)) {
            details.append("Notes: ").append(event.detail).append("\n");
        }

        if (ActivityEvent.STATUS_UNVERIFIED_ACTIVITY.equals(event.status)) {
            details.append("\n").append(getString(R.string.activity_session_apps_header)).append(":\n");
            if (event.appTrace == null || event.appTrace.isEmpty()) {
                details.append(getString(R.string.activity_session_no_apps));
            } else {
                for (int i = 0; i < event.appTrace.size(); i++) {
                    AppUsageSession s = event.appTrace.get(i);
                    if (i > 0) {
                        details.append("\n");
                    }
                    details.append("• ").append(s.appName)
                            .append(" (").append(s.packageName).append(")\n  ")
                            .append(s.getFormattedDate());
                    String range = s.getFormattedTimeRange();
                    if (!range.isEmpty()) {
                        details.append(" • ").append(range);
                    }
                    details.append(" • ").append(s.getFormattedDuration());
                }
            }
        }

        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.activity_session_details_title)
                .setMessage(details.toString().trim())
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    private void setFilter(FilterMode mode) {
        if (currentFilter == mode) {
            return;
        }
        currentFilter = mode;
        updateFilterChipsUi();
        refreshHistory();
    }

    private void updateFilterChipsUi() {
        styleChip(chipAll, currentFilter == FilterMode.ALL, R.drawable.bg_badge_blue, R.color.cyber_cyan);
        styleChip(chipVerified, currentFilter == FilterMode.VERIFIED, R.drawable.bg_badge_green, R.color.cyber_green);
        styleChip(chipUnverified, currentFilter == FilterMode.UNVERIFIED, R.drawable.bg_badge_error, R.color.cyber_error);
        styleChip(chipPending, currentFilter == FilterMode.PENDING, R.drawable.bg_badge_warning, R.color.cyber_warning);
    }

    private void styleChip(TextView chip, boolean active, int activeBgRes, int activeColorRes) {
        if (active) {
            chip.setBackgroundResource(activeBgRes);
            chip.setTextColor(ContextCompat.getColor(this, activeColorRes));
        } else {
            chip.setBackgroundResource(R.drawable.bg_glass_card);
            chip.setTextColor(ContextCompat.getColor(this, R.color.cyber_text_secondary));
        }
    }

    private void refreshHistory() {
        List<ActivityEvent> allEvents = logRepository.getEvents();
        ActivityLogRepository.Counts counts = logRepository.getCounts();

        tvStatTotal.setText(String.valueOf(counts.total));
        tvStatVerified.setText(String.valueOf(counts.verified));
        tvStatUnverified.setText(String.valueOf(counts.unverified));
        tvStatPending.setText(String.valueOf(counts.pending));

        btnClearHistory.setVisibility(allEvents.isEmpty() ? View.GONE : View.VISIBLE);

        List<ActivityEvent> filtered = new ArrayList<>();
        for (ActivityEvent event : allEvents) {
            if (matchesFilter(event)) {
                filtered.add(event);
            }
        }

        adapter.submitList(filtered);

        if (filtered.isEmpty()) {
            recyclerView.setVisibility(View.GONE);
            emptyContainer.setVisibility(View.VISIBLE);
            if (allEvents.isEmpty()) {
                tvEmptyTitle.setText(R.string.activity_empty_title);
            } else {
                tvEmptyTitle.setText(R.string.activity_empty_filtered_title);
            }
        } else {
            recyclerView.setVisibility(View.VISIBLE);
            emptyContainer.setVisibility(View.GONE);
        }
    }

    private boolean matchesFilter(ActivityEvent event) {
        switch (currentFilter) {
            case VERIFIED:
                return ActivityEvent.STATUS_OWNER_VERIFIED.equals(event.status);
            case UNVERIFIED:
                return ActivityEvent.STATUS_UNVERIFIED_ACTIVITY.equals(event.status);
            case PENDING:
                return !event.isResolved();
            case ALL:
            default:
                return true;
        }
    }

    private void confirmClearHistory() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.activity_clear_title)
                .setMessage(R.string.activity_clear_msg)
                .setNegativeButton(R.string.settings_face_clear_cancel_btn, null)
                .setPositiveButton(R.string.activity_clear_confirm, (dialog, which) -> {
                    logRepository.clearAll();
                    refreshHistory();
                })
                .show();
    }
}
