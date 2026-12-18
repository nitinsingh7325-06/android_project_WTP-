package com.wtp.wtp.ui.face;

import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.wtp.wtp.R;
import com.wtp.wtp.data.IntruderPhoto;
import com.wtp.wtp.data.SecureFaceStorage;
import com.wtp.wtp.data.SecureIntruderPhotoStorage;
import com.wtp.wtp.data.SecurityPreferences;
import com.wtp.wtp.face.FaceFrameProcessor;
import com.wtp.wtp.face.FaceRecognitionEngine;
import com.wtp.wtp.security.OwnerVerificationCoordinator;
import com.wtp.wtp.ui.common.CyberAnimUtils;
import com.wtp.wtp.ui.common.ToolbarHelper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.GeneralSecurityException;

/**
 * Verifies the person in front of the front camera against the encrypted owner
 * embedding using MobileFaceNet cosine similarity and reports Owner Verified or Unknown Person.
 */
public class FaceVerificationActivity extends BaseFaceCameraActivity {

    public static final String EXTRA_TRIGGER_REASON = "extra_trigger_reason";

    private static final int REQUIRED_CONSECUTIVE_DECISIONS = 2;
    private static final long SCAN_TIMEOUT_MS = 12_000L;

    private final Handler timeoutHandler = new Handler(Looper.getMainLooper());
    private final Runnable timeoutRunnable = this::onScanTimedOut;

    private SecureFaceStorage faceStorage;
    private SecurityPreferences securityPreferences;
    private float[] ownerEmbedding;

    private MaterialCardView verStatusCard;
    private TextView tvTriggerPill;
    private TextView tvResultTitle;
    private TextView tvResultDesc;
    private View verActionRow;

    private int consecutiveMatches = 0;
    private int consecutiveMismatches = 0;
    private boolean verificationFinished = false;
    private boolean unknownSnapshotSaved = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_face_verification);
        CyberAnimUtils.setupEdgeToEdge(this, R.id.faceVerRoot);

        faceStorage = new SecureFaceStorage(this);
        securityPreferences = new SecurityPreferences(this);

        ToolbarHelper.bind(
                this,
                findViewById(R.id.faceVerToolbar),
                R.string.face_ver_title,
                R.string.face_ver_subtitle
        );

        bindCameraViews(findViewById(R.id.faceVerCameraPanel));
        verStatusCard = findViewById(R.id.verStatusCard);
        tvTriggerPill = findViewById(R.id.tvVerTriggerPill);
        tvResultTitle = findViewById(R.id.tvVerResultTitle);
        tvResultDesc = findViewById(R.id.tvVerResultDesc);
        verActionRow = findViewById(R.id.verActionRow);

        String triggerReason = getIntent().getStringExtra(EXTRA_TRIGGER_REASON);
        boolean isMovementTrigger = OwnerVerificationCoordinator.TRIGGER_MOVEMENT_AUTO.equals(triggerReason);
        tvTriggerPill.setText(isMovementTrigger
                ? R.string.face_ver_trigger_movement
                : R.string.face_ver_trigger_manual);
        if (isMovementTrigger) {
            tvTriggerPill.setBackgroundResource(R.drawable.bg_badge_green);
            tvTriggerPill.setTextColor(ContextCompat.getColor(this, R.color.cyber_green));
        }

        MaterialButton btnRetry = findViewById(R.id.btnVerRetry);
        MaterialButton btnDone = findViewById(R.id.btnVerDone);
        btnRetry.setOnClickListener(v -> restartScan());
        btnDone.setOnClickListener(v -> CyberAnimUtils.finishWithFade(this));

        if (!faceStorage.isOwnerRegistered()) {
            showErrorState(R.string.face_ver_not_registered);
            tvResultTitle.setText(R.string.dashboard_face_not_registered);
            tvResultDesc.setText(R.string.face_ver_not_registered);
            verActionRow.setVisibility(View.VISIBLE);
            btnRetry.setVisibility(View.GONE);
            return;
        }

        try {
            ownerEmbedding = faceStorage.loadOwnerEmbedding();
        } catch (GeneralSecurityException | IOException e) {
            showErrorState(R.string.face_err_storage);
            return;
        }

        if (ownerEmbedding == null) {
            showErrorState(R.string.face_ver_not_registered);
            return;
        }

        startCameraWorkflow();
    }

    @Override
    protected boolean requireStrictPose() {
        return false;
    }

    @Override
    protected void onPipelineReady() {
        if (!verificationFinished) {
            setAnalysisPaused(false);
            scannerOverlay.setScanState(FaceScannerOverlayView.ScanState.SCANNING);
            scheduleTimeout();
        }
    }

    @Override
    protected void onFaceQualityHint(FaceFrameProcessor.QualityStatus status) {
        if (verificationFinished) {
            return;
        }
        int hintRes;
        switch (status) {
            case TOO_FAR:
                hintRes = R.string.face_reg_guide_too_far;
                break;
            case MULTIPLE_FACES:
                hintRes = R.string.face_reg_guide_multiple;
                break;
            case NO_FACE:
            default:
                hintRes = R.string.face_reg_guide_align;
                break;
        }
        tvResultDesc.setText(hintRes);
    }

    @Override
    protected void onEmbeddingExtracted(float[] embedding) {
        if (verificationFinished || ownerEmbedding == null) {
            return;
        }

        float similarity = FaceRecognitionEngine.cosineSimilarity(ownerEmbedding, embedding);
        if (FaceRecognitionEngine.isOwnerMatch(similarity)) {
            consecutiveMatches++;
            consecutiveMismatches = 0;
            if (consecutiveMatches >= REQUIRED_CONSECUTIVE_DECISIONS) {
                completeVerification(true, similarity);
            }
        } else {
            consecutiveMismatches++;
            consecutiveMatches = 0;
            if (consecutiveMismatches >= REQUIRED_CONSECUTIVE_DECISIONS) {
                completeVerification(false, similarity);
            }
        }
    }

    private void completeVerification(boolean isOwner, float similarity) {
        verificationFinished = true;
        setAnalysisPaused(true);
        timeoutHandler.removeCallbacks(timeoutRunnable);

        int confidencePct = Math.max(0, Math.min(100, Math.round(similarity * 100f)));
        String statusKey = isOwner
                ? SecurityPreferences.STATUS_OWNER_VERIFIED
                : SecurityPreferences.STATUS_UNKNOWN_PERSON;
        securityPreferences.setLastVerificationResult(statusKey, similarity);

        if (isOwner) {
            scannerOverlay.setScanState(FaceScannerOverlayView.ScanState.VERIFIED);
            verStatusCard.setStrokeColor(ContextCompat.getColor(this, R.color.cyber_stroke_green));
            tvResultTitle.setText(R.string.face_ver_owner_verified);
            tvResultTitle.setTextColor(ContextCompat.getColor(this, R.color.cyber_green));
            tvResultDesc.setText(getString(R.string.face_ver_verified_desc_fmt, confidencePct));
        } else {
            scannerOverlay.setScanState(FaceScannerOverlayView.ScanState.UNKNOWN);
            verStatusCard.setStrokeColor(ContextCompat.getColor(this, R.color.cyber_error));
            tvResultTitle.setText(R.string.face_ver_unknown_person);
            tvResultTitle.setTextColor(ContextCompat.getColor(this, R.color.cyber_error));
            tvResultDesc.setText(getString(R.string.face_ver_unknown_desc_fmt, confidencePct));
            CyberAnimUtils.shakeError(verStatusCard);
            requestSnapshotOnNextFrame();
            setAnalysisPaused(false);
        }

        verActionRow.setVisibility(View.VISIBLE);
        CyberAnimUtils.animatePressBounce(verStatusCard);
    }

    @Override
    protected void onSnapshotCaptured(@NonNull Bitmap uprightFrame) {
        setAnalysisPaused(true);
        if (unknownSnapshotSaved) {
            return;
        }
        unknownSnapshotSaved = true;
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        uprightFrame.compress(Bitmap.CompressFormat.JPEG, 85, baos);
        try {
            String activeEventId = securityPreferences.getActiveEventId();
            IntruderPhoto saved = new SecureIntruderPhotoStorage(this).savePhoto(
                    activeEventId,
                    baos.toByteArray(),
                    IntruderPhoto.TRIGGER_UNKNOWN_FACE,
                    securityPreferences.getLastMlLabel(),
                    securityPreferences.getLastMlConfidence()
            );
            if (activeEventId != null && !activeEventId.isEmpty() && saved != null) {
                new com.wtp.wtp.data.ActivityLogRepository(this).attachPhoto(activeEventId, saved.id);
            }
        } catch (GeneralSecurityException | IOException ignored) {
            // Do not crash verification UI if vault write fails.
        }
    }

    private void onScanTimedOut() {
        if (verificationFinished || isFinishing() || isDestroyed()) {
            return;
        }
        verificationFinished = true;
        setAnalysisPaused(true);
        scannerOverlay.setScanState(FaceScannerOverlayView.ScanState.UNKNOWN);
        verStatusCard.setStrokeColor(ContextCompat.getColor(this, R.color.cyber_warning));
        tvResultTitle.setText(R.string.face_ver_timeout_title);
        tvResultTitle.setTextColor(ContextCompat.getColor(this, R.color.cyber_warning));
        tvResultDesc.setText(R.string.face_ver_timeout_desc);
        verActionRow.setVisibility(View.VISIBLE);
    }

    private void restartScan() {
        verificationFinished = false;
        unknownSnapshotSaved = false;
        consecutiveMatches = 0;
        consecutiveMismatches = 0;
        verActionRow.setVisibility(View.GONE);
        verStatusCard.setStrokeColor(ContextCompat.getColor(this, R.color.cyber_stroke_blue));
        tvResultTitle.setText(R.string.face_ver_scanning);
        tvResultTitle.setTextColor(ContextCompat.getColor(this, R.color.cyber_text_primary));
        tvResultDesc.setText(R.string.face_reg_guide_align);
        scannerOverlay.setScanState(FaceScannerOverlayView.ScanState.SCANNING);
        setAnalysisPaused(false);
        scheduleTimeout();
    }

    private void scheduleTimeout() {
        timeoutHandler.removeCallbacks(timeoutRunnable);
        timeoutHandler.postDelayed(timeoutRunnable, SCAN_TIMEOUT_MS);
    }

    @Override
    protected void onDestroy() {
        timeoutHandler.removeCallbacks(timeoutRunnable);
        super.onDestroy();
    }
}
