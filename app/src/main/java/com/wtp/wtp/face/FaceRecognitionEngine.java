package com.wtp.wtp.face;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;

import org.tensorflow.lite.Interpreter;

import java.io.FileInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.util.List;

/**
 * On-device face recognition engine powered by MobileFaceNet (TensorFlow Lite).
 * Extracts L2-normalized facial embeddings and computes cosine/Euclidean similarity.
 */
public final class FaceRecognitionEngine implements AutoCloseable {

    private static final String MODEL_ASSET_NAME = "mobile_face_net.tflite";
    private static final float IMAGE_MEAN = 127.5f;
    private static final float IMAGE_STD = 127.5f;

    /**
     * Cosine similarity threshold for L2-normalized MobileFaceNet embeddings.
     */
    public static final float MATCH_COSINE_THRESHOLD = 0.70f;

    private final Interpreter interpreter;
    private final int inputWidth;
    private final int inputHeight;
    private final int embeddingSize;
    private final ByteBuffer inputBuffer;
    private final int[] pixelBuffer;

    public FaceRecognitionEngine(Context context) throws IOException {
        MappedByteBuffer modelBuffer = loadModelFile(context.getApplicationContext());
        Interpreter.Options options = new Interpreter.Options();
        options.setNumThreads(2);
        this.interpreter = new Interpreter(modelBuffer, options);

        int[] inputShape = interpreter.getInputTensor(0).shape();
        int[] outputShape = interpreter.getOutputTensor(0).shape();

        this.inputHeight = inputShape.length >= 3 ? inputShape[1] : 112;
        this.inputWidth = inputShape.length >= 3 ? inputShape[2] : 112;
        this.embeddingSize = outputShape[outputShape.length - 1];

        this.inputBuffer = ByteBuffer.allocateDirect(4 * inputWidth * inputHeight * 3);
        this.inputBuffer.order(ByteOrder.nativeOrder());
        this.pixelBuffer = new int[inputWidth * inputHeight];
    }

    public int getEmbeddingSize() {
        return embeddingSize;
    }

    /**
     * Generates an L2-normalized embedding vector for a cropped face bitmap.
     */
    public synchronized float[] extractEmbedding(Bitmap faceBitmap) {
        if (faceBitmap == null) {
            throw new IllegalArgumentException("Face bitmap must not be null.");
        }

        Bitmap scaled = (faceBitmap.getWidth() == inputWidth && faceBitmap.getHeight() == inputHeight)
                ? faceBitmap
                : Bitmap.createScaledBitmap(faceBitmap, inputWidth, inputHeight, true);

        scaled.getPixels(pixelBuffer, 0, inputWidth, 0, 0, inputWidth, inputHeight);
        inputBuffer.rewind();

        for (int pixel : pixelBuffer) {
            float r = (((pixel >> 16) & 0xFF) - IMAGE_MEAN) / IMAGE_STD;
            float g = (((pixel >> 8) & 0xFF) - IMAGE_MEAN) / IMAGE_STD;
            float b = ((pixel & 0xFF) - IMAGE_MEAN) / IMAGE_STD;
            inputBuffer.putFloat(r);
            inputBuffer.putFloat(g);
            inputBuffer.putFloat(b);
        }

        if (scaled != faceBitmap) {
            scaled.recycle();
        }

        float[][] output = new float[1][embeddingSize];
        interpreter.run(inputBuffer, output);
        return l2Normalize(output[0]);
    }

    @Override
    public void close() {
        interpreter.close();
    }

    /**
     * Normalizes an embedding vector to unit L2 length.
     */
    public static float[] l2Normalize(float[] vector) {
        if (vector == null || vector.length == 0) {
            throw new IllegalArgumentException("Embedding vector must not be empty.");
        }
        double sumSquares = 0.0;
        for (float v : vector) {
            sumSquares += (double) v * (double) v;
        }
        float norm = (float) Math.sqrt(sumSquares);
        float[] normalized = new float[vector.length];
        if (norm < 1e-10f) {
            return normalized;
        }
        for (int i = 0; i < vector.length; i++) {
            normalized[i] = vector[i] / norm;
        }
        return normalized;
    }

    /**
     * Computes the L2-normalized centroid across multiple enrollment samples.
     */
    public static float[] averageEmbeddings(List<float[]> samples) {
        if (samples == null || samples.isEmpty()) {
            throw new IllegalArgumentException("At least one embedding sample is required.");
        }
        int dim = samples.get(0).length;
        float[] sum = new float[dim];
        for (float[] sample : samples) {
            if (sample == null || sample.length != dim) {
                throw new IllegalArgumentException("All embedding samples must share the same dimension.");
            }
            for (int i = 0; i < dim; i++) {
                sum[i] += sample[i];
            }
        }
        float count = samples.size();
        for (int i = 0; i < dim; i++) {
            sum[i] /= count;
        }
        return l2Normalize(sum);
    }

    /**
     * Computes cosine similarity in [-1, 1] between two embeddings.
     */
    public static float cosineSimilarity(float[] a, float[] b) {
        if (a == null || b == null || a.length == 0 || a.length != b.length) {
            throw new IllegalArgumentException("Embeddings must be non-null and of equal length.");
        }
        double dot = 0.0;
        double normA = 0.0;
        double normB = 0.0;
        for (int i = 0; i < a.length; i++) {
            dot += (double) a[i] * (double) b[i];
            normA += (double) a[i] * (double) a[i];
            normB += (double) b[i] * (double) b[i];
        }
        double denom = Math.sqrt(normA) * Math.sqrt(normB);
        if (denom < 1e-10) {
            return 0f;
        }
        return (float) (dot / denom);
    }

    /**
     * Computes Euclidean distance between two embeddings.
     */
    public static float euclideanDistance(float[] a, float[] b) {
        if (a == null || b == null || a.length == 0 || a.length != b.length) {
            throw new IllegalArgumentException("Embeddings must be non-null and of equal length.");
        }
        double sum = 0.0;
        for (int i = 0; i < a.length; i++) {
            double diff = (double) a[i] - (double) b[i];
            sum += diff * diff;
        }
        return (float) Math.sqrt(sum);
    }

    public static boolean isOwnerMatch(float cosineSimilarity) {
        return cosineSimilarity >= MATCH_COSINE_THRESHOLD;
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
