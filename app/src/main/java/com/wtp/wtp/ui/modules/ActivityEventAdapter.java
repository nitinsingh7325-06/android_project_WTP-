package com.wtp.wtp.ui.modules;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.card.MaterialCardView;
import com.wtp.wtp.R;
import com.wtp.wtp.data.ActivityEvent;
import com.wtp.wtp.data.AppUsageSession;
import com.wtp.wtp.data.IntruderPhoto;
import com.wtp.wtp.data.SecureIntruderPhotoStorage;
import com.wtp.wtp.ml.MovementClassifier;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;

/**
 * RecyclerView adapter displaying integrated pickup events: date/time, PIN status,
 * TFLite movement classification, alarm state, inline captured photo thumbnail, and app trace.
 */
public class ActivityEventAdapter extends RecyclerView.Adapter<ActivityEventAdapter.EventViewHolder> {

    public interface OnVerifyClickListener {
        void onVerifyClicked(ActivityEvent event);
    }

    public interface OnViewPhotoClickListener {
        void onViewPhotoClicked(ActivityEvent event);
    }

    public interface OnSessionDetailsClickListener {
        void onSessionDetailsClicked(ActivityEvent event);
    }

    private final List<ActivityEvent> items = new ArrayList<>();
    private final SecureIntruderPhotoStorage photoStorage;
    private final ExecutorService photoExecutor;
    private final OnVerifyClickListener verifyClickListener;
    private final OnViewPhotoClickListener photoClickListener;
    private final OnSessionDetailsClickListener sessionDetailsClickListener;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    public ActivityEventAdapter(
            SecureIntruderPhotoStorage photoStorage,
            ExecutorService photoExecutor,
            OnVerifyClickListener verifyClickListener,
            OnViewPhotoClickListener photoClickListener,
            OnSessionDetailsClickListener sessionDetailsClickListener
    ) {
        this.photoStorage = photoStorage;
        this.photoExecutor = photoExecutor;
        this.verifyClickListener = verifyClickListener;
        this.photoClickListener = photoClickListener;
        this.sessionDetailsClickListener = sessionDetailsClickListener;
    }

    public void submitList(List<ActivityEvent> events) {
        items.clear();
        if (events != null) {
            items.addAll(events);
        }
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public EventViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_activity_event, parent, false);
        return new EventViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull EventViewHolder holder, int position) {
        holder.bind(
                items.get(position),
                photoStorage,
                photoExecutor,
                mainHandler,
                verifyClickListener,
                photoClickListener,
                sessionDetailsClickListener
        );
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class EventViewHolder extends RecyclerView.ViewHolder {

        private final MaterialCardView card;
        private final View iconBg;
        private final ImageView ivIcon;
        private final TextView tvDateTime;
        private final TextView tvStatusPill;
        private final View telemetryRow;
        private final TextView tvMlBadge;
        private final TextView tvAlarmBadge;
        private final TextView tvDetail;
        private final View photoPreviewRow;
        private final ImageView ivPhotoThumb;
        private final TextView tvPhotoTimestamp;
        private final TextView tvAppTrace;
        private final View actionFooter;
        private final View btnViewPhoto;
        private final View btnVerifyPin;
        private String boundPhotoId;

        EventViewHolder(@NonNull View itemView) {
            super(itemView);
            card = itemView.findViewById(R.id.cardEventItem);
            iconBg = itemView.findViewById(R.id.eventIconBg);
            ivIcon = itemView.findViewById(R.id.ivEventIcon);
            tvDateTime = itemView.findViewById(R.id.tvEventDateTime);
            tvStatusPill = itemView.findViewById(R.id.tvEventStatusPill);
            telemetryRow = itemView.findViewById(R.id.eventTelemetryRow);
            tvMlBadge = itemView.findViewById(R.id.tvEventMlBadge);
            tvAlarmBadge = itemView.findViewById(R.id.tvEventAlarmBadge);
            tvDetail = itemView.findViewById(R.id.tvEventDetail);
            photoPreviewRow = itemView.findViewById(R.id.eventPhotoPreviewRow);
            ivPhotoThumb = itemView.findViewById(R.id.ivEventPhotoThumb);
            tvPhotoTimestamp = itemView.findViewById(R.id.tvEventPhotoTimestamp);
            tvAppTrace = itemView.findViewById(R.id.tvEventAppTrace);
            actionFooter = itemView.findViewById(R.id.eventActionFooter);
            btnViewPhoto = itemView.findViewById(R.id.btnEventViewPhoto);
            btnVerifyPin = itemView.findViewById(R.id.btnEventVerifyPin);
        }

        void bind(
                ActivityEvent event,
                SecureIntruderPhotoStorage photoStorage,
                ExecutorService photoExecutor,
                Handler mainHandler,
                OnVerifyClickListener verifyClickListener,
                OnViewPhotoClickListener photoClickListener,
                OnSessionDetailsClickListener sessionDetailsClickListener
        ) {
            Context ctx = itemView.getContext();
            tvDateTime.setText(event.getFormattedDate() + " • " + event.getFormattedTime());

            boolean showVerifyBtn = false;
            if (ActivityEvent.STATUS_OWNER_VERIFIED.equals(event.status)) {
                int green = ContextCompat.getColor(ctx, R.color.cyber_green);
                card.setStrokeColor(ContextCompat.getColor(ctx, R.color.cyber_stroke_green));
                iconBg.setBackgroundResource(R.drawable.bg_icon_container_green);
                ivIcon.setImageResource(R.drawable.ic_shield_check);
                ivIcon.setImageTintList(ColorStateList.valueOf(green));
                tvStatusPill.setBackgroundResource(R.drawable.bg_badge_green);
                tvStatusPill.setTextColor(green);
                tvStatusPill.setText(R.string.activity_status_owner_verified);
                String verifiedAt = event.getFormattedResolvedTime();
                String detailText = verifiedAt.isEmpty()
                        ? event.detail
                        : event.detail + " (" + ctx.getString(R.string.activity_verified_at_fmt, verifiedAt) + ")";
                tvDetail.setText(detailText);
            } else if (ActivityEvent.STATUS_UNVERIFIED_ACTIVITY.equals(event.status)) {
                int error = ContextCompat.getColor(ctx, R.color.cyber_error);
                card.setStrokeColor(error);
                iconBg.setBackgroundResource(R.drawable.bg_icon_container_violet);
                ivIcon.setImageResource(R.drawable.ic_history);
                ivIcon.setImageTintList(ColorStateList.valueOf(error));
                tvStatusPill.setBackgroundResource(R.drawable.bg_badge_error);
                tvStatusPill.setTextColor(error);
                tvStatusPill.setText(R.string.activity_status_unverified);
                tvDetail.setText(event.detail);
            } else {
                int warning = ContextCompat.getColor(ctx, R.color.cyber_warning);
                boolean isReminder = ActivityEvent.STATUS_REMINDER_SENT.equals(event.status);
                card.setStrokeColor(warning);
                iconBg.setBackgroundResource(R.drawable.bg_icon_container_blue);
                ivIcon.setImageResource(R.drawable.ic_pin_lock);
                ivIcon.setImageTintList(ColorStateList.valueOf(warning));
                tvStatusPill.setBackgroundResource(R.drawable.bg_badge_warning);
                tvStatusPill.setTextColor(warning);
                tvStatusPill.setText(isReminder
                        ? R.string.activity_status_reminder
                        : R.string.activity_status_pending);
                tvDetail.setText(event.detail);
                showVerifyBtn = true;
            }

            // ML Prediction badge
            boolean hasMl = !TextUtils.isEmpty(event.mlLabel);
            if (hasMl) {
                MovementClassifier.MovementClass cls =
                        MovementClassifier.MovementClass.fromName(event.mlLabel);
                int pct = Math.max(0, Math.min(100, Math.round(event.mlConfidence * 100f)));
                tvMlBadge.setText(ctx.getString(R.string.activity_ml_badge_fmt, cls.displayName, pct));
                if (cls == MovementClassifier.MovementClass.SUSPICIOUS_MOVEMENT) {
                    tvMlBadge.setBackgroundResource(R.drawable.bg_badge_error);
                    tvMlBadge.setTextColor(ContextCompat.getColor(ctx, R.color.cyber_error));
                } else if (cls == MovementClassifier.MovementClass.PHONE_PICKUP) {
                    tvMlBadge.setBackgroundResource(R.drawable.bg_badge_violet);
                    tvMlBadge.setTextColor(ContextCompat.getColor(ctx, R.color.cyber_violet));
                } else {
                    tvMlBadge.setBackgroundResource(R.drawable.bg_badge_blue);
                    tvMlBadge.setTextColor(ContextCompat.getColor(ctx, R.color.cyber_cyan));
                }
                tvMlBadge.setVisibility(View.VISIBLE);
            } else {
                tvMlBadge.setVisibility(View.GONE);
            }

            // Alarm badge
            if (event.alarmTriggered) {
                String silencedAt = event.getFormattedAlarmSilencedTime();
                if (!silencedAt.isEmpty()) {
                    tvAlarmBadge.setText(ctx.getString(R.string.activity_alarm_silenced_fmt, silencedAt));
                    tvAlarmBadge.setBackgroundResource(R.drawable.bg_badge_green);
                    tvAlarmBadge.setTextColor(ContextCompat.getColor(ctx, R.color.cyber_green));
                } else {
                    tvAlarmBadge.setText(R.string.activity_alarm_triggered_badge);
                    tvAlarmBadge.setBackgroundResource(R.drawable.bg_badge_error);
                    tvAlarmBadge.setTextColor(ContextCompat.getColor(ctx, R.color.cyber_error));
                }
                tvAlarmBadge.setVisibility(View.VISIBLE);
            } else {
                tvAlarmBadge.setVisibility(View.GONE);
            }
            telemetryRow.setVisibility((hasMl || event.alarmTriggered) ? View.VISIBLE : View.GONE);

            // Captured photo inline thumbnail (checks vault existence so deleted photos are hidden cleanly)
            String resolvedPhotoId = event.photoId;
            if (TextUtils.isEmpty(resolvedPhotoId) || photoStorage.findPhotoById(resolvedPhotoId) == null) {
                List<IntruderPhoto> eventPhotos = photoStorage.getPhotosForEvent(event.id);
                resolvedPhotoId = eventPhotos.isEmpty() ? "" : eventPhotos.get(0).id;
            }
            boolean hasPhoto = !TextUtils.isEmpty(resolvedPhotoId);
            boundPhotoId = resolvedPhotoId;
            ivPhotoThumb.setImageDrawable(null);
            if (hasPhoto) {
                photoPreviewRow.setVisibility(View.VISIBLE);
                tvPhotoTimestamp.setText(event.getFormattedDate() + " • " + event.getFormattedTime());
                photoPreviewRow.setOnClickListener(v -> {
                    if (photoClickListener != null) {
                        photoClickListener.onViewPhotoClicked(event);
                    }
                });
                final String targetPhotoId = resolvedPhotoId;
                photoExecutor.execute(() -> {
                    IntruderPhoto meta = photoStorage.findPhotoById(targetPhotoId);
                    Bitmap bmp = null;
                    try {
                        bmp = photoStorage.loadPhotoBitmap(targetPhotoId);
                    } catch (GeneralSecurityException | IOException ignored) {
                        // Ignore missing/deleted photo.
                    }
                    final Bitmap decoded = bmp;
                    mainHandler.post(() -> {
                        if (targetPhotoId.equals(boundPhotoId)) {
                            if (decoded == null) {
                                photoPreviewRow.setVisibility(View.GONE);
                                btnViewPhoto.setVisibility(View.GONE);
                                actionFooter.setVisibility(
                                        btnVerifyPin.getVisibility() == View.VISIBLE ? View.VISIBLE : View.GONE);
                                return;
                            }
                            if (meta != null) {
                                tvPhotoTimestamp.setText(meta.getFormattedDate() + " • " + meta.getFormattedTime());
                            }
                            ivPhotoThumb.setImageBitmap(decoded);
                        }
                    });
                });
            } else {
                photoPreviewRow.setVisibility(View.GONE);
            }

            // Unverified-only UsageStatsManager app trace summary (app name, package name, timestamp, duration)
            if (ActivityEvent.STATUS_UNVERIFIED_ACTIVITY.equals(event.status)
                    && event.appTrace != null && !event.appTrace.isEmpty()) {
                StringBuilder sb = new StringBuilder(ctx.getString(R.string.activity_app_trace_prefix));
                int maxToShow = Math.min(4, event.appTrace.size());
                for (int i = 0; i < maxToShow; i++) {
                    AppUsageSession s = event.appTrace.get(i);
                    sb.append("\n• ").append(s.appName)
                            .append(" (").append(s.packageName).append(")");
                    String timeRange = s.getFormattedTimeRange();
                    if (!timeRange.isEmpty()) {
                        sb.append(" — ").append(timeRange);
                    }
                    sb.append(" • ").append(s.getFormattedDuration());
                }
                if (event.appTrace.size() > maxToShow) {
                    sb.append("\n+").append(event.appTrace.size() - maxToShow)
                            .append(" more (tap for details)");
                }
                tvAppTrace.setText(sb.toString());
                tvAppTrace.setVisibility(View.VISIBLE);
            } else {
                tvAppTrace.setVisibility(View.GONE);
            }

            card.setOnClickListener(v -> {
                if (sessionDetailsClickListener != null) {
                    sessionDetailsClickListener.onSessionDetailsClicked(event);
                }
            });

            btnViewPhoto.setVisibility(hasPhoto ? View.VISIBLE : View.GONE);
            btnVerifyPin.setVisibility(showVerifyBtn ? View.VISIBLE : View.GONE);
            actionFooter.setVisibility((hasPhoto || showVerifyBtn) ? View.VISIBLE : View.GONE);

            btnViewPhoto.setOnClickListener(v -> {
                if (photoClickListener != null) {
                    photoClickListener.onViewPhotoClicked(event);
                }
            });
            btnVerifyPin.setOnClickListener(v -> {
                if (verifyClickListener != null) {
                    verifyClickListener.onVerifyClicked(event);
                }
            });
        }
    }
}
