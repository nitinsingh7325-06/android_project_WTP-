package com.wtp.wtp.ui.modules;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.wtp.wtp.R;
import com.wtp.wtp.data.ActivityEvent;
import com.wtp.wtp.data.ActivityLogRepository;
import com.wtp.wtp.data.AppUsageSession;
import com.wtp.wtp.data.SecurityPreferences;
import com.wtp.wtp.security.AppUsageTracker;
import com.wtp.wtp.security.ProtectionMonitorService;
import com.wtp.wtp.ui.common.CyberAnimUtils;
import com.wtp.wtp.ui.common.ToolbarHelper;
import com.wtp.wtp.ui.common.UsageAccessSettingsHelper;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Displays foreground application activity trace (such as YouTube, Chrome, Instagram)
 * captured via UsageStatsManager ONLY during unverified sessions.
 * Verified owner usage is never mixed into this log.
 */
public class AppUsageActivity extends AppCompatActivity {

    private final ExecutorService queryExecutor = Executors.newSingleThreadExecutor();
    private ActivityLogRepository logRepository;
    private SecurityPreferences preferences;
    private AppUsageAdapter adapter;

    private View usagePermissionBanner;
    private View btnEnableUsageAccess;
    private TextView tvStatApps;
    private TextView tvStatSessions;
    private TextView tvStatTotalTime;
    private TextView tvSessionPolicy;
    private RecyclerView recyclerView;
    private View emptyContainer;
    private TextView tvEmptyTitle;

    private boolean receiverRegistered = false;

    private ActivityResultLauncher<Intent> usageAccessLauncher;
    private ActivityResultLauncher<Intent> appDetailsLauncher;

    private final BroadcastReceiver stateChangedReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            refreshUsageData();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        usageAccessLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> UsageAccessSettingsHelper.handleUsageAccessResult(
                        this,
                        appDetailsLauncher,
                        true,
                        this::refreshUsageData,
                        this::refreshUsageData
                )
        );
        appDetailsLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> UsageAccessSettingsHelper.handleAppDetailsResult(
                        this,
                        usageAccessLauncher,
                        true,
                        this::refreshUsageData,
                        this::refreshUsageData
                )
        );
        setContentView(R.layout.activity_app_usage);
        CyberAnimUtils.setupEdgeToEdge(this, R.id.appUsageRoot);

        logRepository = new ActivityLogRepository(this);
        preferences = new SecurityPreferences(this);

        ToolbarHelper.bind(
                this,
                findViewById(R.id.appUsageToolbar),
                R.string.usage_screen_title,
                R.string.usage_screen_subtitle
        );

        usagePermissionBanner = findViewById(R.id.usagePermissionBanner);
        btnEnableUsageAccess = findViewById(R.id.btnEnableUsageAccess);
        tvStatApps = findViewById(R.id.tvUsageStatApps);
        tvStatSessions = findViewById(R.id.tvUsageStatSessions);
        tvStatTotalTime = findViewById(R.id.tvUsageStatTotalTime);
        tvSessionPolicy = findViewById(R.id.tvUsageSessionPolicy);
        recyclerView = findViewById(R.id.rvAppUsage);
        emptyContainer = findViewById(R.id.emptyUsageContainer);
        tvEmptyTitle = findViewById(R.id.tvUsageEmptyTitle);

        adapter = new AppUsageAdapter();
        recyclerView.setLayoutManager(new LinearLayoutManager(this));
        recyclerView.setAdapter(adapter);

        btnEnableUsageAccess.setOnClickListener(v ->
                UsageAccessSettingsHelper.launchUsageAccessSettings(
                        this,
                        usageAccessLauncher,
                        () -> new MaterialAlertDialogBuilder(this)
                                .setTitle(R.string.usage_setup_blocked_title)
                                .setMessage(R.string.usage_settings_unavailable)
                                .setPositiveButton(android.R.string.ok, null)
                                .show()
                ));

        CyberAnimUtils.animateEntrance(findViewById(R.id.cardUsageSummary), 60L);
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
        refreshUsageData();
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
        queryExecutor.shutdownNow();
        super.onDestroy();
    }

    private void refreshUsageData() {
        boolean hasPermission = AppUsageTracker.hasUsageStatsPermission(this);
        usagePermissionBanner.setVisibility(hasPermission ? View.GONE : View.VISIBLE);

        boolean unverifiedActive = preferences.isUnverifiedSessionActive();
        if (unverifiedActive) {
            tvSessionPolicy.setText(R.string.usage_policy_active);
            tvSessionPolicy.setTextColor(ContextCompat.getColor(this, R.color.cyber_error));
        } else {
            tvSessionPolicy.setText(R.string.usage_policy_idle);
            tvSessionPolicy.setTextColor(ContextCompat.getColor(this, R.color.cyber_cyan));
        }

        queryExecutor.execute(() -> {
            // If an unverified session is currently active, refresh its bounded UsageStats window.
            if (hasPermission && unverifiedActive) {
                String activeUnverifiedId = preferences.getUnverifiedSessionEventId();
                long startMs = preferences.getUnverifiedSessionStartMs();
                long now = System.currentTimeMillis();
                if (!TextUtils.isEmpty(activeUnverifiedId) && startMs > 0L && now > startMs) {
                    List<AppUsageSession> liveSessions =
                            AppUsageTracker.queryForegroundSessions(this, startMs, now);
                    if (!liveSessions.isEmpty()) {
                        logRepository.attachAppTrace(activeUnverifiedId, liveSessions);
                    }
                }
            }

            // Collect ONLY sessions attached to UNVERIFIED_ACTIVITY events (never verified owner usage),
            // deduplicated by package + start/end timestamps.
            List<AppUsageSession> unverifiedSessions = new ArrayList<>();
            Set<String> seenSessionKeys = new HashSet<>();
            List<ActivityEvent> events = logRepository.getEvents();
            for (ActivityEvent ev : events) {
                if (ActivityEvent.STATUS_UNVERIFIED_ACTIVITY.equals(ev.status)
                        && ev.appTrace != null && !ev.appTrace.isEmpty()) {
                    for (AppUsageSession s : ev.appTrace) {
                        String key = s.packageName + "|" + s.startedAtMs + "|" + s.endedAtMs;
                        if (seenSessionKeys.add(key)) {
                            unverifiedSessions.add(s);
                        }
                    }
                }
            }
            unverifiedSessions.sort((a, b) -> Long.compare(b.startedAtMs, a.startedAtMs));

            Set<String> distinctApps = new HashSet<>();
            long totalMs = 0L;
            for (AppUsageSession s : unverifiedSessions) {
                distinctApps.add(s.packageName);
                totalMs += s.durationMs;
            }

            final int appCount = distinctApps.size();
            final int sessionCount = unverifiedSessions.size();
            final String totalFmt = AppUsageSession.formatDuration(totalMs);

            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                tvStatApps.setText(String.valueOf(appCount));
                tvStatSessions.setText(String.valueOf(sessionCount));
                tvStatTotalTime.setText(totalFmt);

                adapter.submitList(unverifiedSessions);
                if (unverifiedSessions.isEmpty()) {
                    recyclerView.setVisibility(View.GONE);
                    emptyContainer.setVisibility(View.VISIBLE);
                    if (!hasPermission) {
                        tvEmptyTitle.setText(R.string.usage_empty_perm_title);
                    } else {
                        tvEmptyTitle.setText(R.string.usage_empty_data_title);
                    }
                } else {
                    recyclerView.setVisibility(View.VISIBLE);
                    emptyContainer.setVisibility(View.GONE);
                }
            });
        });
    }
}
