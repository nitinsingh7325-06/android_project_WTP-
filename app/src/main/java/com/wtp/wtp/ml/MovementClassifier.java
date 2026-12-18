package com.wtp.wtp.ml;

import android.content.Context;
import android.content.res.AssetFileDescriptor;

import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;
import org.tensorflow.lite.Interpreter;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * TensorFlow Lite inference engine classifying 2-second 3-axis accelerometer windows
 * into Normal Movement, Phone Pickup, or Suspicious Movement.
 */
public final class MovementClassifier implements AutoCloseable {

    public static final String MODEL_ASSET_NAME = "movement_classifier.tflite";
    public static final String META_ASSET_NAME = "movement_model_meta.json";

    public enum MovementClass {
        NORMAL_MOVEMENT("Normal Movement"),
        PHONE_PICKUP("Phone Pickup"),
        SUSPICIOUS_MOVEMENT("Suspicious Movement");

        public final String displayName;

        MovementClass(String displayName) {
            this.displayName = displayName;
        }

        public static MovementClass fromName(@Nullable String name) {
            if (name == null) {
                return NORMAL_MOVEMENT;
            }
            for (MovementClass value : values()) {
                if (value.name().equals(name)) {
                    return value;
                }
            }
            return NORMAL_MOVEMENT;
        }
    }

    public static final class PredictionResult {
        public final MovementClass movementClass;
        public final float confidence;
        public final float[] probabilities;

        public PredictionResult(MovementClass movementClass, float confidence, float[] probabilities) {
            this.movementClass = movementClass;
            this.confidence = confidence;
            this.probabilities = probabilities;
        }
    }

    public static final class ModelMetadata {
        public final float testAccuracy;
        public final int testSamples;
        public final boolean uciHarIncluded;

        public ModelMetadata(float testAccuracy, int testSamples, boolean uciHarIncluded) {
            this.testAccuracy = testAccuracy;
            this.testSamples = testSamples;
            this.uciHarIncluded = uciHarIncluded;
        }
    }

    private final Interpreter interpreter;

    public MovementClassifier(Context context) throws IOException {
        MappedByteBuffer modelBuffer = loadModelFile(context.getApplicationContext());
        Interpreter.Options options = new Interpreter.Options();
        options.setNumThreads(2);
        this.interpreter = new Interpreter(modelBuffer, options);
    }

    public synchronized PredictionResult classify(List<AccelerometerFeatureExtractor.Sample> window) {
        float[] features = AccelerometerFeatureExtractor.extractFeatures(window);
        return classifyFeatures(features);
    }

    public synchronized PredictionResult classifyFeatures(float[] features) {
        if (features == null || features.length != AccelerometerFeatureExtractor.NUM_FEATURES) {
            throw new IllegalArgumentException(
                    "Expected " + AccelerometerFeatureExtractor.NUM_FEATURES + " features."
            );
        }
        float[][] input = new float[1][AccelerometerFeatureExtractor.NUM_FEATURES];
        System.arraycopy(features, 0, input[0], 0, AccelerometerFeatureExtractor.NUM_FEATURES);

        float[][] output = new float[1][MovementClass.values().length];
        interpreter.run(input, output);

        float[] probs = output[0];
        int bestIdx = 0;
        float bestProb = probs[0];
        for (int i = 1; i < probs.length; i++) {
            if (probs[i] > bestProb) {
                bestProb = probs[i];
                bestIdx = i;
            }
        }
        return new PredictionResult(MovementClass.values()[bestIdx], bestProb, probs);
    }

    @Nullable
    public static ModelMetadata loadMetadata(Context context) {
        try (InputStream is = context.getApplicationContext().getAssets().open(META_ASSET_NAME)) {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[1024];
            int read;
            while ((read = is.read(buf)) != -1) {
                baos.write(buf, 0, read);
            }
            JSONObject obj = new JSONObject(new String(baos.toByteArray(), StandardCharsets.UTF_8));
            return new ModelMetadata(
                    (float) obj.optDouble("test_accuracy", 0.0),
                    obj.optInt("test_samples", 0),
                    obj.optBoolean("uci_har_included", false)
            );
        } catch (IOException | JSONException ignored) {
            return null;
        }
    }

    @Override
    public void close() {
        interpreter.close();
    }

    private static MappedByteBuffer loadModelFile(Context context) throws IOException {
        try (AssetFileDescriptor fileDescriptor = context.getAssets().openFd(MODEL_ASSET_NAME);
             FileInputStream inputStream = new FileInputStream(fileDescriptor.getFileDescriptor());
             FileChannel fileChannel = inputStream.getChannel()) {
            long startOffset = fileDescriptor.getStartOffset();
            long declaredLength = fileDescriptor.getDeclaredLength();
            return fileChannel.map(FileChannel.MapMode.READ_ONLY, startOffset, declaredLength);
        }
    }
}
