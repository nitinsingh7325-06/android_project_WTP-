package com.wtp.wtp.face;

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Unit tests for embedding normalization, centroid averaging, and similarity scoring.
 */
public class FaceRecognitionEngineTest {

    @Test
    public void l2Normalize_producesUnitVector() {
        float[] normalized = FaceRecognitionEngine.l2Normalize(new float[]{3f, 4f, 0f});
        assertEquals(0.6f, normalized[0], 1e-5f);
        assertEquals(0.8f, normalized[1], 1e-5f);
        assertEquals(0.0f, normalized[2], 1e-5f);
    }

    @Test
    public void averageEmbeddings_computesNormalizedCentroid() {
        float[] a = new float[]{1f, 0f, 0f};
        float[] b = new float[]{0f, 1f, 0f};
        float[] avg = FaceRecognitionEngine.averageEmbeddings(Arrays.asList(a, b));

        float expected = (float) (1.0 / Math.sqrt(2.0));
        assertEquals(expected, avg[0], 1e-5f);
        assertEquals(expected, avg[1], 1e-5f);
        assertEquals(0f, avg[2], 1e-5f);
    }

    @Test
    public void cosineSimilarity_distinguishesMatchFromMismatch() {
        float[] owner = FaceRecognitionEngine.l2Normalize(new float[]{0.8f, 0.5f, 0.2f, -0.1f});
        float[] samePerson = FaceRecognitionEngine.l2Normalize(new float[]{0.82f, 0.48f, 0.19f, -0.11f});
        float[] stranger = FaceRecognitionEngine.l2Normalize(new float[]{-0.4f, 0.2f, 0.85f, 0.3f});

        float matchSim = FaceRecognitionEngine.cosineSimilarity(owner, samePerson);
        float mismatchSim = FaceRecognitionEngine.cosineSimilarity(owner, stranger);

        assertTrue(matchSim > 0.99f);
        assertTrue(FaceRecognitionEngine.isOwnerMatch(matchSim));
        assertFalse(FaceRecognitionEngine.isOwnerMatch(mismatchSim));
        assertTrue(FaceRecognitionEngine.euclideanDistance(owner, samePerson) < 0.2f);
    }
}
