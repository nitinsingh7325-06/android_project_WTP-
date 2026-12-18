package com.wtp.wtp.ui.modules;

import android.content.Context;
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

import com.wtp.wtp.R;
import com.wtp.wtp.data.IntruderPhoto;
import com.wtp.wtp.data.SecureIntruderPhotoStorage;
import com.wtp.wtp.ml.MovementClassifier;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;

/**
 * RecyclerView adapter decrypting and displaying encrypted CameraX intruder photos.
 */
public class IntruderPhotoAdapter extends RecyclerView.Adapter<IntruderPhotoAdapter.PhotoViewHolder> {

    public interface OnPhotoClickListener {
        void onPhotoClicked(IntruderPhoto photo);
    }

    private final List<IntruderPhoto> items = new ArrayList<>();
    private final SecureIntruderPhotoStorage photoStorage;
    private final ExecutorService decodeExecutor;
    private final OnPhotoClickListener clickListener;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    public IntruderPhotoAdapter(
            SecureIntruderPhotoStorage photoStorage,
            ExecutorService decodeExecutor,
            OnPhotoClickListener clickListener
    ) {
        this.photoStorage = photoStorage;
        this.decodeExecutor = decodeExecutor;
        this.clickListener = clickListener;
    }

    public void submitList(List<IntruderPhoto> photos) {
        items.clear();
        if (photos != null) {
            items.addAll(photos);
        }
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public PhotoViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_intruder_photo, parent, false);
        return new PhotoViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull PhotoViewHolder holder, int position) {
        holder.bind(items.get(position), photoStorage, decodeExecutor, mainHandler, clickListener);
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class PhotoViewHolder extends RecyclerView.ViewHolder {

        private final ImageView ivThumb;
        private final TextView tvTriggerBadge;
        private final TextView tvDateTime;
        private final TextView tvMlTag;
        private String boundPhotoId;

        PhotoViewHolder(@NonNull View itemView) {
            super(itemView);
            ivThumb = itemView.findViewById(R.id.ivIntruderThumb);
            tvTriggerBadge = itemView.findViewById(R.id.tvPhotoTriggerBadge);
            tvDateTime = itemView.findViewById(R.id.tvPhotoDateTime);
            tvMlTag = itemView.findViewById(R.id.tvPhotoMlTag);
        }

        void bind(
                IntruderPhoto photo,
                SecureIntruderPhotoStorage storage,
                ExecutorService executor,
                Handler mainHandler,
                OnPhotoClickListener listener
        ) {
            Context ctx = itemView.getContext();
            boundPhotoId = photo.id;
            ivThumb.setImageDrawable(null);
            tvDateTime.setText(photo.getFormattedDate() + " • " + photo.getFormattedTime());

            if (IntruderPhoto.TRIGGER_WRONG_PIN.equals(photo.triggerReason)) {
                tvTriggerBadge.setText(R.string.intruder_trigger_wrong_pin);
                tvTriggerBadge.setBackgroundResource(R.drawable.bg_badge_warning);
                tvTriggerBadge.setTextColor(ContextCompat.getColor(ctx, R.color.cyber_warning));
            } else if (IntruderPhoto.TRIGGER_UNKNOWN_FACE.equals(photo.triggerReason)) {
                tvTriggerBadge.setText(R.string.intruder_trigger_unknown_face);
                tvTriggerBadge.setBackgroundResource(R.drawable.bg_badge_violet);
                tvTriggerBadge.setTextColor(ContextCompat.getColor(ctx, R.color.cyber_violet));
            } else {
                tvTriggerBadge.setText(R.string.intruder_trigger_unverified);
                tvTriggerBadge.setBackgroundResource(R.drawable.bg_badge_error);
                tvTriggerBadge.setTextColor(ContextCompat.getColor(ctx, R.color.cyber_error));
            }

            if (!TextUtils.isEmpty(photo.mlLabel)) {
                MovementClassifier.MovementClass cls = MovementClassifier.MovementClass.fromName(photo.mlLabel);
                int pct = Math.max(0, Math.min(100, Math.round(photo.mlConfidence * 100f)));
                tvMlTag.setText(ctx.getString(R.string.activity_ml_badge_fmt, cls.displayName, pct));
                tvMlTag.setVisibility(View.VISIBLE);
            } else {
                tvMlTag.setVisibility(View.GONE);
            }

            itemView.setOnClickListener(v -> {
                if (listener != null) {
                    listener.onPhotoClicked(photo);
                }
            });

            executor.execute(() -> {
                Bitmap bitmap = null;
                try {
                    bitmap = storage.loadPhotoBitmap(photo.id);
                } catch (GeneralSecurityException | IOException ignored) {
                    // Corrupted or missing key; keep placeholder blank.
                }
                final Bitmap decoded = bitmap;
                mainHandler.post(() -> {
                    if (photo.id.equals(boundPhotoId) && decoded != null) {
                        ivThumb.setImageBitmap(decoded);
                    }
                });
            });
        }
    }
}
