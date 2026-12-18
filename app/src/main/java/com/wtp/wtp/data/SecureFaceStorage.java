package com.wtp.wtp.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.GeneralSecurityException;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Encrypts and persists the registered owner's facial embedding locally using an
 * Android Keystore AES-256-GCM key so raw biometric vectors are never stored in plaintext.
 */
public final class SecureFaceStorage {

    private static final String ANDROID_KEYSTORE = "AndroidKeyStore";
    private static final String KEY_ALIAS = "wtp_owner_face_aes_key";
    private static final String AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int GCM_TAG_LENGTH_BITS = 128;

    private static final String FACE_FILE_NAME = "owner_face_embedding.enc";
    private static final String META_PREFS = "wtp_face_meta_prefs";
    private static final String KEY_REGISTERED_AT = "face_registered_at";
    private static final String KEY_SAMPLE_COUNT = "face_sample_count";

    private final Context appContext;
    private final SharedPreferences metaPrefs;

    public SecureFaceStorage(Context context) {
        this.appContext = context.getApplicationContext();
        this.metaPrefs = appContext.getSharedPreferences(META_PREFS, Context.MODE_PRIVATE);
    }

    public boolean isOwnerRegistered() {
        File file = getFaceFile();
        return file.exists() && file.length() > 16 && metaPrefs.getLong(KEY_REGISTERED_AT, 0L) > 0L;
    }

    public long getRegisteredAtMillis() {
        return metaPrefs.getLong(KEY_REGISTERED_AT, 0L);
    }

    public int getRegisteredSampleCount() {
        return metaPrefs.getInt(KEY_SAMPLE_COUNT, 0);
    }

    /**
     * Encrypts and stores the owner's L2-normalized embedding vector in private app storage.
     */
    public synchronized void saveOwnerEmbedding(float[] embedding, int sampleCount)
            throws GeneralSecurityException, IOException {
        if (embedding == null || embedding.length == 0) {
            throw new IllegalArgumentException("Embedding must not be empty.");
        }

        byte[] plainBytes = serializeFloats(embedding);
        SecretKey secretKey = getOrCreateKey();

        Cipher cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION);
        cipher.init(Cipher.ENCRYPT_MODE, secretKey);
        byte[] iv = cipher.getIV();
        byte[] cipherBytes = cipher.doFinal(plainBytes);

        File targetFile = getFaceFile();
        File tempFile = new File(appContext.getFilesDir(), FACE_FILE_NAME + ".tmp");

        try (DataOutputStream out = new DataOutputStream(new FileOutputStream(tempFile))) {
            out.writeInt(iv.length);
            out.write(iv);
            out.writeInt(cipherBytes.length);
            out.write(cipherBytes);
            out.flush();
        }

        if (targetFile.exists() && !targetFile.delete()) {
            throw new IOException("Unable to replace existing encrypted face template.");
        }
        if (!tempFile.renameTo(targetFile)) {
            throw new IOException("Unable to commit encrypted face template.");
        }

        metaPrefs.edit()
                .putLong(KEY_REGISTERED_AT, System.currentTimeMillis())
                .putInt(KEY_SAMPLE_COUNT, sampleCount)
                .apply();
    }

    /**
     * Decrypts and returns the registered owner's embedding vector, or null if not registered.
     */
    public synchronized float[] loadOwnerEmbedding() throws GeneralSecurityException, IOException {
        File file = getFaceFile();
        if (!file.exists()) {
            return null;
        }

        byte[] iv;
        byte[] cipherBytes;
        try (DataInputStream in = new DataInputStream(new FileInputStream(file))) {
            int ivLen = in.readInt();
            if (ivLen <= 0 || ivLen > 64) {
                throw new IOException("Corrupted IV length in face template.");
            }
            iv = new byte[ivLen];
            in.readFully(iv);

            int cipherLen = in.readInt();
            if (cipherLen <= 0 || cipherLen > 1024 * 64) {
                throw new IOException("Corrupted payload length in face template.");
            }
            cipherBytes = new byte[cipherLen];
            in.readFully(cipherBytes);
        }

        SecretKey secretKey = getOrCreateKey();
        Cipher cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION);
        cipher.init(Cipher.DECRYPT_MODE, secretKey, new GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv));
        byte[] plainBytes = cipher.doFinal(cipherBytes);
        return deserializeFloats(plainBytes);
    }

    /**
     * Deletes the stored owner face template and metadata.
     */
    public synchronized void clearOwnerFace() {
        File file = getFaceFile();
        if (file.exists()) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
        metaPrefs.edit().clear().apply();
    }

    private File getFaceFile() {
        return new File(appContext.getFilesDir(), FACE_FILE_NAME);
    }

    private static SecretKey getOrCreateKey() throws GeneralSecurityException, IOException {
        KeyStore keyStore = KeyStore.getInstance(ANDROID_KEYSTORE);
        keyStore.load(null);
        if (keyStore.containsAlias(KEY_ALIAS)) {
            KeyStore.Entry entry = keyStore.getEntry(KEY_ALIAS, null);
            if (entry instanceof KeyStore.SecretKeyEntry) {
                return ((KeyStore.SecretKeyEntry) entry).getSecretKey();
            }
        }

        KeyGenerator keyGenerator = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES,
                ANDROID_KEYSTORE
        );
        KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT
        )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build();
        keyGenerator.init(spec);
        return keyGenerator.generateKey();
    }

    public static byte[] serializeFloats(float[] floats) {
        ByteBuffer buffer = ByteBuffer.allocate(floats.length * 4).order(ByteOrder.BIG_ENDIAN);
        for (float f : floats) {
            buffer.putFloat(f);
        }
        return buffer.array();
    }

    public static float[] deserializeFloats(byte[] bytes) {
        if (bytes == null || bytes.length % 4 != 0) {
            throw new IllegalArgumentException("Invalid float byte buffer.");
        }
        ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN);
        float[] result = new float[bytes.length / 4];
        for (int i = 0; i < result.length; i++) {
            result[i] = buffer.getFloat();
        }
        return result;
    }
}
