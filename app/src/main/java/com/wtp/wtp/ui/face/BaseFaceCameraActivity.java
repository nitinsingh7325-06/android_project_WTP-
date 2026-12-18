package com.wtp.wtp.ui.face;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.StringRes;
import androidx.appcompat.app.AppCompatActivity;
import androidx.camera.core.CameraInfoUnavailableException;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;

import com.google.android.material.button.MaterialButton;
import com.google.common.util.concurrent.ListenableFuture;
import com.wtp.wtp.R;
import com.wtp.wtp.face.BitmapUtils;
import com.wtp.wtp.face.FaceFrameProcessor;
import com.wtp.wtp.face.FaceRecognitionEngine;

import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Shared base activity managing CameraX front-camera lifecycle, runtime camera permission
 * handling, ML Kit face detection, and MobileFaceNet embedding extraction off the main thread.
 */
public abstract class BaseFaceCameraActivity extends AppCompatActivity {

    private static final long MIN_FRAME_INTERVAL_MS = 280L;

    protected PreviewView previewView;
    protected FaceScannerOverlayView scannerOverlay;
    protected View permissionPanel;
    protected View errorPanel;
    protected TextView tvPermDesc;
    protected MaterialButton btnGrantPermission;
    protected TextView tvCameraError;

    private ExecutorService cameraExecutor;
    private ProcessCameraProvider cameraProvider;
    private FaceFrameProcessor faceProcessor;
    private FaceRecognitionEngine faceEngine;

    private final AtomicBoolean isAnalyzing = new AtomicBoolean(false);
    private volatile boolean analysisPaused = false;
    private volatile boolean captureSnapshotRequested = false;
    private long lastProcessedAtMs = 0L;
    private boolean openedSettingsForPermission = false;

    private final ActivityResultLauncher<String> cameraPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (granted) {
                    hidePermissionAndErrorPanels();
                    initializePipelineAndCamera();
                } else {
                    showPermissionDeniedUi();
                }
            });

    protected abstract boolean requireStrictPose();

    protected abstract void onFaceQualityHint(FaceFrameProcessor.QualityStatus status);

    protected abstract void onEmbeddingExtracted(float[] embedding);

    protected abstract void onPipelineReady();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        cameraExecutor = Executors.newSingleThreadExecutor();
    }

    protected void bindCameraViews(View cameraPanelRoot) {
        previewView = cameraPanelRoot.findViewById(R.id.previewView);
        scannerOverlay = cameraPanelRoot.findViewById(R.id.scannerOverlay);
        permissionPanel = cameraPanelRoot.findViewById(R.id.permissionPanel);
        errorPanel = cameraPanelRoot.findViewById(R.id.errorPanel);
        tvPermDesc = cameraPanelRoot.findViewById(R.id.tvPermDesc);
        btnGrantPermission = cameraPanelRoot.findViewById(R.id.btnGrantPermission);
        tvCameraError = cameraPanelRoot.findViewById(R.id.tvCameraError);
    }

    protected void startCameraWorkflow() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED) {
            hidePermissionAndErrorPanels();
            initializePipelineAndCamera();
        } else {
            showPermissionRationaleUi(false);
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (openedSettingsForPermission) {
            openedSettingsForPermission = false;
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                    == PackageManager.PERMISSION_GRANTED) {
                hidePermissionAndErrorPanels();
                initializePipelineAndCamera();
            }
        }
    }

    protected void setAnalysisPaused(boolean paused) {
        this.analysisPaused = paused;
    }

    protected void requestSnapshotOnNextFrame() {
        this.captureSnapshotRequested = true;
    }

    protected void onSnapshotCaptured(@NonNull Bitmap uprightFrame) {
        // Optional hook for subclasses.
    }

    protected void showErrorState(@StringRes int messageRes) {
        analysisPaused = true;
        if (permissionPanel != null) {
            permissionPanel.setVisibility(View.GONE);
        }
        if (errorPanel != null && tvCameraError != null) {
            tvCameraError.setText(messageRes);
            errorPanel.setVisibility(View.VISIBLE);
        }
        if (scannerOverlay != null) {
            scannerOverlay.stopBeam();
        }
    }

    private void hidePermissionAndErrorPanels() {
        if (permissionPanel != null) {
            permissionPanel.setVisibility(View.GONE);
        }
        if (errorPanel != null) {
            errorPanel.setVisibility(View.GONE);
        }
    }

    private void showPermissionDeniedUi() {
        boolean permanentlyDenied = !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA);
        showPermissionRationaleUi(permanentlyDenied);
    }

    private void showPermissionRationaleUi(boolean permanentlyDenied) {
        if (permissionPanel == null) {
            return;
        }
        permissionPanel.setVisibility(View.VISIBLE);
        if (permanentlyDenied) {
            tvPermDesc.setText(R.string.face_perm_denied_permanent);
            btnGrantPermission.setText(R.string.face_perm_open_settings);
            btnGrantPermission.setOnClickListener(v -> {
                openedSettingsForPermission = true;
                Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                intent.setData(Uri.fromParts("package", getPackageName(), null));
                startActivity(intent);
            });
        } else {
            tvPermDesc.setText(R.string.face_perm_desc);
            btnGrantPermission.setText(R.string.face_perm_grant);
            btnGrantPermission.setOnClickListener(v ->
                    cameraPermissionLauncher.launch(Manifest.permission.CAMERA));
        }
    }

    private void initializePipelineAndCamera() {
        if (faceEngine == null) {
            try {
                faceEngine = new FaceRecognitionEngine(this);
            } catch (IOException e) {
                showErrorState(R.string.face_err_model_init);
                return;
            }
        }
        if (faceProcessor == null) {
            faceProcessor = new FaceFrameProcessor();
        }
        bindFrontCamera();
    }

    private void bindFrontCamera() {
        ListenableFuture<ProcessCameraProvider> providerFuture =
                ProcessCameraProvider.getInstance(this);
        providerFuture.addListener(() -> {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            try {
                cameraProvider = providerFuture.get();
                if (!cameraProvider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)) {
                    showErrorState(R.string.face_err_no_front_camera);
                    return;
                }

                Preview preview = new Preview.Builder().build();
                preview.setSurfaceProvider(previewView.getSurfaceProvider());

                ImageAnalysis imageAnalysis = new ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build();
                imageAnalysis.setAnalyzer(cameraExecutor, this::analyzeImageProxy);

                cameraProvider.unbindAll();
                cameraProvider.bindToLifecycle(
                        this,
                        CameraSelector.DEFAULT_FRONT_CAMERA,
                        preview,
                        imageAnalysis
                );
                onPipelineReady();
            } catch (ExecutionException | InterruptedException | IllegalArgumentException
                    | CameraInfoUnavailableException e) {
                showErrorState(R.string.face_err_no_front_camera);
            }
        }, ContextCompat.getMainExecutor(this));
    }

    private void analyzeImageProxy(@NonNull ImageProxy imageProxy) {
        long now = System.currentTimeMillis();
        if (analysisPaused
                || isFinishing()
                || isDestroyed()
                || (now - lastProcessedAtMs) < MIN_FRAME_INTERVAL_MS
                || !isAnalyzing.compareAndSet(false, true)) {
            imageProxy.close();
            return;
        }
        lastProcessedAtMs = now;

        final Bitmap uprightBitmap;
        try {
            uprightBitmap = BitmapUtils.imageProxyToUprightBitmap(imageProxy, true);
        } catch (RuntimeException e) {
            imageProxy.close();
            isAnalyzing.set(false);
            return;
        } finally {
            imageProxy.close();
        }

        if (captureSnapshotRequested) {
            captureSnapshotRequested = false;
            Bitmap snapshotCopy = uprightBitmap.copy(Bitmap.Config.ARGB_8888, false);
            if (snapshotCopy != null) {
                cameraExecutor.execute(() -> {
                    try {
                        onSnapshotCaptured(snapshotCopy);
                    } finally {
                        recycleSilently(snapshotCopy);
                    }
                });
            }
        }

        if (faceProcessor == null) {
            uprightBitmap.recycle();
            isAnalyzing.set(false);
            return;
        }

        faceProcessor.processFrame(uprightBitmap, requireStrictPose(), new FaceFrameProcessor.Callback() {
            @Override
            public void onResult(FaceFrameProcessor.DetectionResult result) {
                if (analysisPaused || isFinishing() || isDestroyed()) {
                    recycleSilently(result.croppedFace);
                    recycleSilently(uprightBitmap);
                    isAnalyzing.set(false);
                    return;
                }

                if (result.status != FaceFrameProcessor.QualityStatus.READY || result.croppedFace == null) {
                    recycleSilently(result.croppedFace);
                    recycleSilently(uprightBitmap);
                    onFaceQualityHint(result.status);
                    isAnalyzing.set(false);
                    return;
                }

                recycleSilently(uprightBitmap);
                cameraExecutor.execute(() -> {
                    try {
                        if (faceEngine != null && !analysisPaused && !isFinishing() && !isDestroyed()) {
                            float[] embedding = faceEngine.extractEmbedding(result.croppedFace);
                            runOnUiThread(() -> {
                                if (!analysisPaused && !isFinishing() && !isDestroyed()) {
                                    onEmbeddingExtracted(embedding);
                                }
                            });
                        }
                    } catch (RuntimeException ignored) {
                        // Skip malformed frame cleanly and continue analyzing.
                    } finally {
                        recycleSilently(result.croppedFace);
                        isAnalyzing.set(false);
                    }
                });
            }

            @Override
            public void onError(Exception e) {
                recycleSilently(uprightBitmap);
                isAnalyzing.set(false);
            }
        });
    }

    private static void recycleSilently(Bitmap bitmap) {
        if (bitmap != null && !bitmap.isRecycled()) {
            bitmap.recycle();
        }
    }

    @Override
    protected void onDestroy() {
        analysisPaused = true;
        if (cameraProvider != null) {
            cameraProvider.unbindAll();
        }
        if (faceProcessor != null) {
            faceProcessor.close();
            faceProcessor = null;
        }
        if (faceEngine != null) {
            faceEngine.close();
            faceEngine = null;
        }
        if (cameraExecutor != null) {
            cameraExecutor.shutdownNow();
        }
        super.onDestroy();
    }
}
