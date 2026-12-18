package com.wtp.wtp.ui.modules;

import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.wtp.wtp.R;
import com.wtp.wtp.data.AppUsageSession;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * RecyclerView adapter displaying foreground app usage tracked ONLY during
 * unverified sessions, including app name, package name, timestamp, and duration.
 */
public class AppUsageAdapter extends RecyclerView.Adapter<AppUsageAdapter.UsageViewHolder> {

    private final List<AppUsageSession> items = new ArrayList<>();
    private final Map<String, Drawable> iconCache = new HashMap<>();

    public void submitList(List<AppUsageSession> sessions) {
        items.clear();
        if (sessions != null) {
            items.addAll(sessions);
        }
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public UsageViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_app_usage, parent, false);
        return new UsageViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull UsageViewHolder holder, int position) {
        holder.bind(items.get(position), iconCache);
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class UsageViewHolder extends RecyclerView.ViewHolder {

        private final ImageView ivAppIcon;
        private final TextView tvAppName;
        private final TextView tvPackageName;
        private final TextView tvDate;
        private final TextView tvDuration;

        UsageViewHolder(@NonNull View itemView) {
            super(itemView);
            ivAppIcon = itemView.findViewById(R.id.ivUsageAppIcon);
            tvAppName = itemView.findViewById(R.id.tvUsageAppName);
            tvPackageName = itemView.findViewById(R.id.tvUsagePackageName);
            tvDate = itemView.findViewById(R.id.tvUsageDate);
            tvDuration = itemView.findViewById(R.id.tvUsageDuration);
        }

        void bind(AppUsageSession session, Map<String, Drawable> iconCache) {
            Context ctx = itemView.getContext();
            tvAppName.setText(session.appName);
            tvPackageName.setText(session.packageName);

            String dateText = session.getFormattedDate();
            String timeRange = session.getFormattedTimeRange();
            if (!timeRange.isEmpty()) {
                dateText = dateText + " • " + timeRange;
            }
            tvDate.setText(dateText);
            tvDuration.setText(session.getFormattedDuration());

            Drawable icon = iconCache.get(session.packageName);
            if (icon == null) {
                try {
                    icon = ctx.getPackageManager().getApplicationIcon(session.packageName);
                    iconCache.put(session.packageName, icon);
                } catch (PackageManager.NameNotFoundException ignored) {
                    // Fallback to cyber icon below.
                }
            }
            if (icon != null) {
                ivAppIcon.setImageTintList(null);
                ivAppIcon.setImageDrawable(icon);
            } else {
                ivAppIcon.setImageResource(R.drawable.ic_app_usage);
            }
        }
    }
}
