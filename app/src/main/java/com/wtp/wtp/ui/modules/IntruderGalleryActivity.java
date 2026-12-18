package com.wtp.wtp.ui.modules;

import android.Manifest;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.wtp.wtp.R;
import com.wtp.wtp.data.IntruderPhoto;
import com.wtp.wtp.data.SecureIntruderPhotoStorage;
import com.wtp.wtp.ml.MovementClassifier;
import com.wtp.wtp.security.IntruderCameraCapturer;
import com.wtp.wtp.ui.common.CyberAnimUtils;
import com.wtp.wtp.ui.common.ToolbarHelper;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Displays encrypted CameraX intruder photographs captured during unverified activity,
 * incorrect PIN attempts, or unknown face detection.
 */
public class IntruderGalleryActivity extends AppCompatActivity {

    private SecureIntruderPhotoStorage photoStorage;
    private ExecutorService decodeExecutor;
    private IntruderPhotoAdapter adapter;

    private View cameraPermissionBanner;
    private TextView btnGrantCameraBanner;
    private TextView tvTotal;
    private TextView tvUnverified;
    private TextView tvWrongPin;
    private View btnClearVault;
    private RecyclerView recyclerView;
    private View emptyContainer;

    private final ActivityResultLauncher<String> cameraPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted ->
                    updateCameraPermissionBanner());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_intruder_gallery);
        CyberAnimUtils.setupEdgeToEdge(this, R.id.intruderGalleryRoot);

        photoStorage = new SecureIntruderPhotoStorage(this);
        decodeExecutor = Executors.newFixedThreadPool(2);

        ToolbarHelper.bind(
                this,
                findViewById(R.id.intruderGalleryToolbar),
                R.string.intruder_screen_title,
                R.string.intruder_screen_subtitle
        );

        cameraPermissionBanner = findViewById(R.id.cameraPermissionBanner);
        btnGrantCameraBanner = findViewById(R.id.btnGrantCameraBanner);
        tvTotal = findViewById(R.id.tvIntruderTotal);
        tvUnverified = findViewById(R.id.tvIntruderUnverified);
        tvWrongPin = findViewById(R.id.tvIntruderWrongPin);
        btnClearVault = findViewById(R.id.btnClearIntruderVault);
        recyclerView = findViewById(R.id.rvIntruderPhotos);
        emptyContainer = findViewById(R.id.emptyIntruderContainer);

        btnGrantCameraBanner.setOnClickListener(v -> handleCameraPermissionClick());
        btnClearVault.setOnClickListener(v -> confirmClearVault());

        adapter = new IntruderPhotoAdapter(photoStorage, decodeExecutor, this::showPhotoPreviewDialog);
        recyclerView.setLayoutManager(new GridLayoutManager(this, 2));
        recyclerView.setAdapter(adapter);

        CyberAnimUtils.animateEntrance(findViewById(R.id.cardIntruderSummary), 60L);
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateCameraPermissionBanner();
        refreshGallery();
    }

    @Override
    protected void onDestroy() {
        if (decodeExecutor != null) {
            decodeExecutor.shutdownNow();
        }
        super.onDestroy();
    }

    private void updateCameraPermissionBanner() {
        boolean granted = IntruderCameraCapturer.hasCameraPermission(this);
        cameraPermissionBanner.setVisibility(granted ? View.GONE : View.VISIBLE);
    }

    private void handleCameraPermissionClick() {
        if (shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)
                || !IntruderCameraCapturer.hasCameraPermission(this)) {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA);
        } else {
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            intent.setData(Uri.fromParts("package", getPackageName(), null));
            startActivity(intent);
        }
    }

    private void refreshGallery() {
        List<IntruderPhoto> photos = photoStorage.getPhotos();
        int unverifiedCount = 0;
        int wrongPinCount = 0;
        for (IntruderPhoto p : photos) {
            if (IntruderPhoto.TRIGGER_WRONG_PIN.equals(p.triggerReason)) {
                wrongPinCount++;
            } else if (IntruderPhoto.TRIGGER_UNVERIFIED_ACTIVITY.equals(p.triggerReason)) {
                unverifiedCount++;
            }
        }

        tvTotal.setText(String.valueOf(photos.size()));
        tvUnverified.setText(String.valueOf(unverifiedCount));
        tvWrongPin.setText(String.valueOf(wrongPinCount));
        btnClearVault.setVisibility(photos.isEmpty() ? View.GONE : View.VISIBLE);

        adapter.submitList(photos);
        if (photos.isEmpty()) {
            recyclerView.setVisibility(View.GONE);
            emptyContainer.setVisibility(View.VISIBLE);
        } else {
            recyclerView.setVisibility(View.VISIBLE);
            emptyContainer.setVisibility(View.GONE);
        }
    }

    private void showPhotoPreviewDialog(IntruderPhoto photo) {
        decodeExecutor.execute(() -> {
            Bitmap bmp = null;
            try {
                bmp = photoStorage.loadPhotoBitmap(photo.id);
            } catch (GeneralSecurityException | IOException ignored) {
                // Ignore.
            }
            final Bitmap decoded = bmp;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                LinearLayout container = new LinearLayout(this);
                container.setOrientation(LinearLayout.VERTICAL);
                int pad = Math.round(16 * getResources().getDisplayMetrics().density);
                container.setPadding(pad, pad, pad, 0);

                if (decoded != null) {
                    ImageView iv = new ImageView(this);
                    iv.setAdjustViewBounds(true);
                    iv.setMaxHeight(Math.round(360 * getResources().getDisplayMetrics().density));
                    iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                    iv.setImageBitmap(decoded);
                    container.addView(iv);
                }

                StringBuilder meta = new StringBuilder();
                meta.append(photo.getFormattedDate()).append(" • ").append(photo.getFormattedTime());
                meta.append("\nTrigger: ").append(photo.triggerReason);
                if (!TextUtils.isEmpty(photo.mlLabel)) {
                    MovementClassifier.MovementClass cls =
                            MovementClassifier.MovementClass.fromName(photo.mlLabel);
                    int pct = Math.max(0, Math.min(100, Math.round(photo.mlConfidence * 100f)));
                    meta.append("\nML Motion: ").append(cls.displayName).append(" (").append(pct).append("%)");
                }

                TextView tvMeta = new TextView(this);
                tvMeta.setPadding(0, pad / 2, 0, 0);
                tvMeta.setTextColor(ContextCompat.getColor(this, R.color.cyber_text_secondary));
                tvMeta.setTextSize(12.5f);
                tvMeta.setText(meta.toString());
                container.addView(tvMeta);

                new MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.intruder_screen_title)
                        .setView(container)
                        .setNegativeButton(R.string.settings_face_clear_cancel_btn, null)
                        .setPositiveButton(R.string.intruder_delete_single, (d, w) -> {
                            photoStorage.deletePhoto(photo.id);
                            refreshGallery();
                        })
                        .show();
            });
        });
    }

    private void confirmClearVault() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.intruder_clear_title)
                .setMessage(R.string.intruder_clear_msg)
                .setNegativeButton(R.string.settings_face_clear_cancel_btn, null)
                .setPositiveButton(R.string.intruder_clear_confirm, (d, w) -> {
                    photoStorage.clearAll();
                    refreshGallery();
                })
                .show();
    }
}
