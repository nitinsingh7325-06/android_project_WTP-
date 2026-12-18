package com.wtp.wtp;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.wtp.wtp.data.SecureFaceStorage;
import com.wtp.wtp.face.FaceFrameProcessor;
import com.wtp.wtp.face.FaceRecognitionEngine;

import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * On-device instrumented tests verifying MobileFaceNet TFLite loading/inference
 * and Android Keystore AES-GCM face template encryption/decryption.
 */
@RunWith(AndroidJUnit4.class)
public class OwnerFaceInstrumentedTest {

    @Test
    public void tfliteModel_loadsAndExtractsNormalizedEmbedding() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        try (FaceRecognitionEngine engine = new FaceRecognitionEngine(context);
             FaceFrameProcessor processor = new FaceFrameProcessor()) {
            assertNotNull(processor);
            assertTrue(engine.getEmbeddingSize() >= 128);

            Bitmap sample = Bitmap.createBitmap(112, 112, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(sample);
            canvas.drawColor(Color.DKGRAY);
            Paint paint = new Paint();
            paint.setColor(Color.LTGRAY);
            canvas.drawCircle(56f, 56f, 32f, paint);

            float[] emb1 = engine.extractEmbedding(sample);
            float[] emb2 = engine.extractEmbedding(sample);
            sample.recycle();

            assertEquals(engine.getEmbeddingSize(), emb1.length);
            assertEquals(1.0f, FaceRecognitionEngine.cosineSimilarity(emb1, emb2), 1e-4f);
        }
    }

    @Test
    public void secureFaceStorage_encryptsAndDecryptsViaAndroidKeystore() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        SecureFaceStorage storage = new SecureFaceStorage(context);
        storage.clearOwnerFace();
        assertFalse(storage.isOwnerRegistered());
        assertNull(storage.loadOwnerEmbedding());

        float[] embedding = new float[192];
        for (int i = 0; i < embedding.length; i++) {
            embedding[i] = (i % 10) * 0.05f - 0.2f;
        }
        float[] normalized = FaceRecognitionEngine.l2Normalize(embedding);

        storage.saveOwnerEmbedding(normalized, 5);
        assertTrue(storage.isOwnerRegistered());
        assertEquals(5, storage.getRegisteredSampleCount());

        float[] loaded = storage.loadOwnerEmbedding();
        assertNotNull(loaded);
        assertArrayEquals(normalized, loaded, 1e-6f);

        storage.clearOwnerFace();
        assertFalse(storage.isOwnerRegistered());
    }
}
