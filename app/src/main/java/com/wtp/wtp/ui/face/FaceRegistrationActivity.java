package com.wtp.wtp.ui.face;

import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.wtp.wtp.R;
import com.wtp.wtp.data.SecureFaceStorage;
import com.wtp.wtp.data.SecurityPreferences;
import com.wtp.wtp.face.FaceFrameProcessor;
import com.wtp.wtp.face.FaceRecognitionEngine;
import com.wtp.wtp.ui.common.CyberAnimUtils;
import com.wtp.wtp.ui.common.ToolbarHelper;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.List;

/**
 * Registers the device owner's face via the front camera using 5 quality-checked
 * MobileFaceNet embeddings encrypted with Android Keystore AES-256-GCM.
 */
public class FaceRegistrationActivity extends BaseFaceCameraActivity {

    private static final int REQUIRED_SAMPLES = 5;

    private final List<float[]> collectedEmbeddings = new ArrayList<>();
    private SecureFaceStorage faceStorage;
    private SecurityPreferences securityPreferences;

    private MaterialCardView regStatusCard;
    private TextView tvGuideTitle;
    private TextView tvGuideDesc;
    private LinearProgressIndicator progressBar;
    private View actionRow;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_face_registration);
        CyberAnimUtils.setupEdgeToEdge(this, R.id.faceRegRoot);

        faceStorage = new SecureFaceStorage(this);
        securityPreferences = new SecurityPreferences(this);

        ToolbarHelper.bind(
                this,
                findViewById(R.id.faceRegToolbar),
                R.string.face_reg_title,
                R.string.face_reg_subtitle
        );

        bindCameraViews(findViewById(R.id.faceRegCameraPanel));
        regStatusCard = findViewById(R.id.regStatusCard);
        tvGuideTitle = findViewById(R.id.tvRegGuideTitle);
        tvGuideDesc = findViewById(R.id.tvRegGuideDesc);
        progressBar = findViewById(R.id.regProgressBar);
        actionRow = findViewById(R.id.regActionRow);

        MaterialButton btnReset = findViewById(R.id.btnRegReset);
        MaterialButton btnDone = findViewById(R.id.btnRegDone);

        btnReset.setOnClickListener(v -> resetEnrollment());
        btnDone.setOnClickListener(v -> {
            setResult(RESULT_OK);
            CyberAnimUtils.finishWithFade(this);
        });

        startCameraWorkflow();
    }

    @Override
    protected boolean requireStrictPose() {
        return true;
    }

    @Override
    protected void onPipelineReady() {
        if (collectedEmbeddings.size() < REQUIRED_SAMPLES) {
            setAnalysisPaused(false);
            scannerOverlay.setScanState(FaceScannerOverlayView.ScanState.SCANNING);
        }
    }

    @Override
    protected void onFaceQualityHint(FaceFrameProcessor.QualityStatus status) {
        if (collectedEmbeddings.size() >= REQUIRED_SAMPLES) {
            return;
        }
        int titleRes;
        switch (status) {
            case TOO_FAR:
                titleRes = R.string.face_reg_guide_too_far;
                break;
            case TURN_HEAD_STRAIGHT:
                titleRes = R.string.face_reg_guide_straight;
                break;
            case MULTIPLE_FACES:
                titleRes = R.string.face_reg_guide_multiple;
                break;
            case NO_FACE:
            default:
                titleRes = R.string.face_reg_guide_align;
                break;
        }
        tvGuideTitle.setText(titleRes);
        tvGuideTitle.setTextColor(ContextCompat.getColor(this, R.color.cyber_text_primary));
    }

    @Override
    protected void onEmbeddingExtracted(float[] embedding) {
        if (collectedEmbeddings.size() >= REQUIRED_SAMPLES) {
            return;
        }
        collectedEmbeddings.add(embedding);
        int count = collectedEmbeddings.size();
        int percent = Math.round((count * 100f) / REQUIRED_SAMPLES);
        progressBar.setProgress(percent, true);

        if (count < REQUIRED_SAMPLES) {
            tvGuideTitle.setText(getString(R.string.face_reg_capturing_fmt, count, REQUIRED_SAMPLES));
            tvGuideTitle.setTextColor(ContextCompat.getColor(this, R.color.cyber_blue));
            return;
        }

        setAnalysisPaused(true);
        finalizeEnrollment();
    }

    private void finalizeEnrollment() {
        try {
            float[] centroid = FaceRecognitionEngine.averageEmbeddings(collectedEmbeddings);
            faceStorage.saveOwnerEmbedding(centroid, collectedEmbeddings.size());
            securityPreferences.setLastVerificationResult(
                    SecurityPreferences.STATUS_OWNER_VERIFIED,
                    1.0f
            );

            scannerOverlay.setScanState(FaceScannerOverlayView.ScanState.VERIFIED);
            regStatusCard.setStrokeColor(ContextCompat.getColor(this, R.color.cyber_stroke_green));
            tvGuideTitle.setText(R.string.face_reg_success_title);
            tvGuideTitle.setTextColor(ContextCompat.getColor(this, R.color.cyber_green));
            tvGuideDesc.setText(R.string.face_reg_success_desc);
            actionRow.setVisibility(View.VISIBLE);
            CyberAnimUtils.animatePressBounce(regStatusCard);
        } catch (GeneralSecurityException | IOException | IllegalArgumentException e) {
            showErrorState(R.string.face_err_storage);
        }
    }

    private void resetEnrollment() {
        collectedEmbeddings.clear();
        progressBar.setProgress(0, false);
        actionRow.setVisibility(View.GONE);
        regStatusCard.setStrokeColor(ContextCompat.getColor(this, R.color.cyber_stroke_subtle));
        tvGuideTitle.setText(R.string.face_reg_guide_align);
        tvGuideTitle.setTextColor(ContextCompat.getColor(this, R.color.cyber_text_primary));
        tvGuideDesc.setText(R.string.face_reg_subtitle);
        scannerOverlay.setScanState(FaceScannerOverlayView.ScanState.SCANNING);
        setAnalysisPaused(false);
    }
}
