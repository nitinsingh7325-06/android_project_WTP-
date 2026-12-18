package com.wtp.wtp.face;

import android.graphics.Bitmap;
import android.graphics.Rect;

import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.face.Face;
import com.google.mlkit.vision.face.FaceDetection;
import com.google.mlkit.vision.face.FaceDetector;
import com.google.mlkit.vision.face.FaceDetectorOptions;

import java.util.List;

/**
 * On-device ML Kit face detector that validates frontal alignment, face size,
 * and single-subject framing before embedding extraction.
 */
public final class FaceFrameProcessor implements AutoCloseable {

    public enum QualityStatus {
        READY,
        NO_FACE,
        MULTIPLE_FACES,
        TOO_FAR,
        TURN_HEAD_STRAIGHT
    }

    public static final class DetectionResult {
        public final QualityStatus status;
        public final Bitmap croppedFace;
        public final Rect boundingBox;

        private DetectionResult(QualityStatus status, Bitmap croppedFace, Rect boundingBox) {
            this.status = status;
            this.croppedFace = croppedFace;
            this.boundingBox = boundingBox;
        }
    }

    public interface Callback {
        void onResult(DetectionResult result);

        void onError(Exception e);
    }

    private static final float MIN_FACE_WIDTH_RATIO = 0.22f;
    private static final float MAX_HEAD_YAW_DEG = 22f;
    private static final float MAX_HEAD_ROLL_DEG = 22f;
    private static final float MAX_HEAD_PITCH_DEG = 20f;

    private final FaceDetector detector;

    public FaceFrameProcessor() {
        FaceDetectorOptions options = new FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
                .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_NONE)
                .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_NONE)
                .setMinFaceSize(0.20f)
                .build();
        this.detector = FaceDetection.getClient(options);
    }

    public void processFrame(Bitmap uprightBitmap, boolean requireStrictPose, Callback callback) {
        if (uprightBitmap == null) {
            callback.onResult(new DetectionResult(QualityStatus.NO_FACE, null, null));
            return;
        }

        InputImage image = InputImage.fromBitmap(uprightBitmap, 0);
        detector.process(image)
                .addOnSuccessListener(faces -> callback.onResult(
                        evaluateFaces(uprightBitmap, faces, requireStrictPose)))
                .addOnFailureListener(callback::onError);
    }

    private DetectionResult evaluateFaces(Bitmap frame, List<Face> faces, boolean requireStrictPose) {
        if (faces == null || faces.isEmpty()) {
            return new DetectionResult(QualityStatus.NO_FACE, null, null);
        }
        if (faces.size() > 1) {
            return new DetectionResult(QualityStatus.MULTIPLE_FACES, null, null);
        }

        Face face = faces.get(0);
        Rect box = face.getBoundingBox();

        float widthRatio = (float) box.width() / (float) frame.getWidth();
        if (widthRatio < MIN_FACE_WIDTH_RATIO) {
            return new DetectionResult(QualityStatus.TOO_FAR, null, box);
        }

        if (requireStrictPose) {
            boolean poseOk = Math.abs(face.getHeadEulerAngleY()) <= MAX_HEAD_YAW_DEG
                    && Math.abs(face.getHeadEulerAngleZ()) <= MAX_HEAD_ROLL_DEG
                    && Math.abs(face.getHeadEulerAngleX()) <= MAX_HEAD_PITCH_DEG;
            if (!poseOk) {
                return new DetectionResult(QualityStatus.TURN_HEAD_STRAIGHT, null, box);
            }
        }

        Bitmap cropped = BitmapUtils.cropFace(frame, box);
        if (cropped == null) {
            return new DetectionResult(QualityStatus.NO_FACE, null, box);
        }
        return new DetectionResult(QualityStatus.READY, cropped, box);
    }

    @Override
    public void close() {
        detector.close();
    }
}
