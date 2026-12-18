package com.wtp.wtp.data;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;

/**
 * Unit tests for float embedding serialization round-trips.
 */
public class SecureFaceStorageTest {

    @Test
    public void serializeAndDeserialize_preservesExactFloatValues() {
        float[] original = new float[]{0.12345f, -0.98765f, 0.0f, 0.55512f};
        byte[] bytes = SecureFaceStorage.serializeFloats(original);
        float[] restored = SecureFaceStorage.deserializeFloats(bytes);
        assertArrayEquals(original, restored, 1e-7f);
    }
}
