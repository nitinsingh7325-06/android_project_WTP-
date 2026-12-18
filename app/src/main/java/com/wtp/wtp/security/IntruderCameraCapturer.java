package com.wtp.wtp.security;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.camera.core.CameraInfoUnavailableException;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageCapture;
import androidx.camera.core.ImageCaptureException;
import androidx.camera.core.ImageProxy;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;

import com.google.common.util.concurrent.ListenableFuture;
import com.wtp.wtp.data.IntruderPhoto;
import com.wtp.wtp.data.SecureIntruderPhotoStorage;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Captures front-camera evidence via CameraX ImageCapture from an active LifecycleOwner
 * (respecting Android camera permission and foreground visibility rules) and saves the
 * JPEG directly into the AES-256-GCM encrypted SecureIntruderPhotoStorage vault.
 */
public final class IntruderCameraCapturer {

    public interface Callback {
        void onCaptured(IntruderPhoto photo);

        void onError(String reason);
    }

    private static final int MAX_IMAGE_DIM = 960;
    private static final int JPEG_QUALITY = 85;
    private static final long SETTLE_DELAY_MS = 350L;

    private final Context appContext;
    private final SecureIntruderPhotoStorage photoStorage;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AtomicBoolean captureInFlight = new AtomicBoolean(false);

    public IntruderCameraCapturer(Context context) {
        this.appContext = context.getApplicationContext();
        this.photoStorage = new SecureIntruderPhotoStorage(appContext);
    }

    public static boolean hasCameraPermission(Context context) {
        return ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED;
    }

    public void captureFrontCameraPhoto(
            @NonNull LifecycleOwner lifecycleOwner,
            @Nullable String eventId,
            @NonNull String triggerReason,
            @Nullable String mlLabel,
            float mlConfidence,
            @Nullable Callback callback
    ) {
        if (!hasCameraPermission(appContext)) {
            if (callback != null) {
                callback.onError("CAMERA permission not granted");
            }
            return;
        }
        if (!lifecycleOwner.getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.STARTED)) {
            if (callback != null) {
                callback.onError("LifecycleOwner is not foreground-started");
            }
            return;
        }
        if (!captureInFlight.compareAndSet(false, true)) {
            return;
        }

        ListenableFuture<ProcessCameraProvider> providerFuture =
                ProcessCameraProvider.getInstance(appContext);

        providerFuture.addListener(() -> {
            if (!lifecycleOwner.getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.STARTED)) {
                captureInFlight.set(false);
                if (callback != null) {
                    callback.onError("Activity left foreground before camera ready");
                }
                return;
            }
            try {
                ProcessCameraProvider provider = providerFuture.get();
                if (!provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)) {
                    captureInFlight.set(false);
                    if (callback != null) {
                        callback.onError("Front camera unavailable");
                    }
                    return;
                }

                ImageCapture imageCapture = new ImageCapture.Builder()
                        .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                        .build();

                provider.unbindAll();
                provider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_FRONT_CAMERA,
                        imageCapture
                );

                // Brief settle window so auto-exposure adjusts before shutter fires.
                mainHandler.postDelayed(() -> {
                    if (!lifecycleOwner.getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.STARTED)) {
                        provider.unbindAll();
                        captureInFlight.set(false);
                        if (callback != null) {
                            callback.onError("Lifecycle stopped before shutter");
                        }
                        return;
                    }
                    imageCapture.takePicture(executor, new ImageCapture.OnImageCapturedCallback() {
                        @Override
                        public void onCaptureSuccess(@NonNull ImageProxy image) {
                            IntruderPhoto saved = null;
                            String errorMsg = null;
                            try {
                                byte[] uprightJpeg = imageProxyToUprightJpeg(image);
                                if (uprightJpeg != null) {
                                    saved = photoStorage.savePhoto(
                                            eventId,
                                            uprightJpeg,
                                            triggerReason,
                                            mlLabel,
                                            mlConfidence
                                    );
                                } else {
                                    errorMsg = "Failed to decode captured frame";
                                }
                            } catch (GeneralSecurityException | IOException | RuntimeException e) {
                                errorMsg = e.getMessage();
                            } finally {
                                image.close();
                            }

                            final IntruderPhoto finalSaved = saved;
                            final String finalErr = errorMsg;
                            mainHandler.post(() -> {
                                try {
                                    provider.unbindAll();
                                } catch (RuntimeException ignored) {
                                    // Ignore if lifecycle already destroyed.
                                }
                                captureInFlight.set(false);
                                if (callback != null) {
                                    if (finalSaved != null) {
                                        callback.onCaptured(finalSaved);
                                    } else {
                                        callback.onError(finalErr != null ? finalErr : "Capture failed");
                                    }
                                }
                            });
                        }

                        @Override
                        public void onError(@NonNull ImageCaptureException exception) {
                            mainHandler.post(() -> {
                                try {
                                    provider.unbindAll();
                                } catch (RuntimeException ignored) {
                                    // Ignore.
                                }
                                captureInFlight.set(false);
                                if (callback != null) {
                                    callback.onError(exception.getMessage());
                                }
                            });
                        }
                    });
                }, SETTLE_DELAY_MS);
            } catch (ExecutionException | InterruptedException | IllegalArgumentException
                    | CameraInfoUnavailableException e) {
                captureInFlight.set(false);
                if (callback != null) {
                    callback.onError(e.getMessage());
                }
            }
        }, ContextCompat.getMainExecutor(appContext));
    }

    public void shutdown() {
        executor.shutdownNow();
    }

    @Nullable
    private static byte[] imageProxyToUprightJpeg(@NonNull ImageProxy imageProxy) {
        ImageProxy.PlaneProxy[] planes = imageProxy.getPlanes();
        if (planes.length == 0) {
            return null;
        }
        ByteBuffer buffer = planes[0].getBuffer();
        byte[] raw = new byte[buffer.remaining()];
        buffer.get(raw);

        Bitmap decoded = BitmapFactory.decodeByteArray(raw, 0, raw.length);
        if (decoded == null) {
            return null;
        }

        int rotation = imageProxy.getImageInfo().getRotationDegrees();
        Matrix matrix = new Matrix();
        if (rotation != 0) {
            matrix.postRotate(rotation);
        }
        // Mirror horizontally so front-camera selfies match natural orientation.
        matrix.postScale(-1f, 1f);

        int maxDim = Math.max(decoded.getWidth(), decoded.getHeight());
        if (maxDim > MAX_IMAGE_DIM) {
            float scale = (float) MAX_IMAGE_DIM / maxDim;
            matrix.postScale(scale, scale);
        }

        Bitmap transformed = Bitmap.createBitmap(
                decoded, 0, 0, decoded.getWidth(), decoded.getHeight(), matrix, true
        );
        if (transformed != decoded) {
            decoded.recycle();
        }

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        transformed.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out);
        transformed.recycle();
        return out.toByteArray();
    }
}
