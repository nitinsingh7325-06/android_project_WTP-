package com.wtp.wtp.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.text.TextUtils;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Encrypts and stores CameraX intruder photos using Android Keystore AES-256-GCM
 * inside private app-internal storage so images never appear in public media galleries.
 */
public final class SecureIntruderPhotoStorage {

    private static final String ANDROID_KEYSTORE = "AndroidKeyStore";
    private static final String KEY_ALIAS = "wtp_intruder_photo_aes_key";
    private static final String AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int GCM_TAG_LENGTH_BITS = 128;

    private static final String VAULT_DIR_NAME = "intruder_vault";
    private static final String PREFS_NAME = "wtp_intruder_photos_prefs";
    private static final String KEY_PHOTOS_JSON = "photos_json";
    private static final int MAX_PHOTOS = 50;
    private static final long DUPLICATE_BURST_WINDOW_MS = 3_000L;

    private final Context appContext;
    private final SharedPreferences prefs;

    public SecureIntruderPhotoStorage(Context context) {
        this.appContext = context.getApplicationContext();
        this.prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public synchronized IntruderPhoto savePhoto(
            @Nullable String eventId,
            byte[] jpegBytes,
            String triggerReason,
            @Nullable String mlLabel,
            float mlConfidence
    ) throws GeneralSecurityException, IOException {
        if (jpegBytes == null || jpegBytes.length == 0) {
            throw new IllegalArgumentException("JPEG bytes must not be empty.");
        }

        // Prevent duplicate photo evidence for the same unverified event or rapid-fire burst.
        if (IntruderPhoto.TRIGGER_UNVERIFIED_ACTIVITY.equals(triggerReason) && !TextUtils.isEmpty(eventId)) {
            IntruderPhoto existing = findValidPhotoForEvent(eventId, triggerReason);
            if (existing != null) {
                return existing;
            }
        } else {
            IntruderPhoto recent = findRecentValidPhoto(eventId, triggerReason, DUPLICATE_BURST_WINDOW_MS);
            if (recent != null) {
                return recent;
            }
        }

        File vaultDir = getVaultDir();
        if (!vaultDir.exists() && !vaultDir.mkdirs()) {
            throw new IOException("Unable to create intruder vault directory.");
        }

        String id = UUID.randomUUID().toString();
        String fileName = "intruder_" + id + ".enc";
        File targetFile = new File(vaultDir, fileName);
        File tempFile = new File(vaultDir, fileName + ".tmp");

        SecretKey secretKey = getOrCreateKey();
        Cipher cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION);
        cipher.init(Cipher.ENCRYPT_MODE, secretKey);
        byte[] iv = cipher.getIV();
        byte[] cipherBytes = cipher.doFinal(jpegBytes);

        try (DataOutputStream out = new DataOutputStream(new FileOutputStream(tempFile))) {
            out.writeInt(iv.length);
            out.write(iv);
            out.writeInt(cipherBytes.length);
            out.write(cipherBytes);
            out.flush();
        }

        if (!tempFile.renameTo(targetFile)) {
            //noinspection ResultOfMethodCallIgnored
            tempFile.delete();
            throw new IOException("Unable to commit encrypted intruder photo.");
        }

        IntruderPhoto record = new IntruderPhoto(
                id,
                eventId,
                fileName,
                System.currentTimeMillis(),
                triggerReason,
                mlLabel,
                mlConfidence
        );

        List<IntruderPhoto> records = getPhotos();
        records.add(0, record);
        trimAndSave(records);
        return record;
    }

    @Nullable
    public synchronized Bitmap loadPhotoBitmap(String photoId)
            throws GeneralSecurityException, IOException {
        IntruderPhoto target = findPhotoById(photoId);
        if (target == null) {
            return null;
        }
        File file = new File(getVaultDir(), target.fileName);
        if (!file.exists()) {
            return null;
        }

        byte[] iv;
        byte[] cipherBytes;
        try (DataInputStream in = new DataInputStream(new FileInputStream(file))) {
            int ivLen = in.readInt();
            if (ivLen <= 0 || ivLen > 64) {
                throw new IOException("Corrupted IV length in intruder photo.");
            }
            iv = new byte[ivLen];
            in.readFully(iv);

            int cipherLen = in.readInt();
            if (cipherLen <= 0 || cipherLen > 16 * 1024 * 1024) {
                throw new IOException("Corrupted payload length in intruder photo.");
            }
            cipherBytes = new byte[cipherLen];
            in.readFully(cipherBytes);
        }

        SecretKey secretKey = getOrCreateKey();
        Cipher cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION);
        cipher.init(Cipher.DECRYPT_MODE, secretKey, new GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv));
        byte[] plainBytes = cipher.doFinal(cipherBytes);
        return BitmapFactory.decodeByteArray(plainBytes, 0, plainBytes.length);
    }

    public synchronized List<IntruderPhoto> getPhotos() {
        String raw = prefs.getString(KEY_PHOTOS_JSON, "[]");
        return deserializePhotos(raw);
    }

    public synchronized int getPhotoCount() {
        return getPhotos().size();
    }

    @Nullable
    public synchronized IntruderPhoto findPhotoById(String photoId) {
        if (TextUtils.isEmpty(photoId)) {
            return null;
        }
        for (IntruderPhoto photo : getPhotos()) {
            if (photoId.equals(photo.id)) {
                return photo;
            }
        }
        return null;
    }

    public synchronized boolean hasPhotoForEvent(
            @Nullable String eventId,
            @Nullable String triggerReason
    ) {
        return findValidPhotoForEvent(eventId, triggerReason) != null;
    }

    @Nullable
    private IntruderPhoto findValidPhotoForEvent(
            @Nullable String eventId,
            @Nullable String triggerReason
    ) {
        if (TextUtils.isEmpty(eventId)) {
            return null;
        }
        for (IntruderPhoto photo : getPhotos()) {
            boolean sameEvent = eventId.equals(photo.eventId);
            boolean sameTrigger = TextUtils.isEmpty(triggerReason)
                    || triggerReason.equals(photo.triggerReason);
            if (sameEvent && sameTrigger && new File(getVaultDir(), photo.fileName).exists()) {
                return photo;
            }
        }
        return null;
    }

    @Nullable
    private IntruderPhoto findRecentValidPhoto(
            @Nullable String eventId,
            @Nullable String triggerReason,
            long withinMs
    ) {
        long now = System.currentTimeMillis();
        for (IntruderPhoto photo : getPhotos()) {
            boolean sameTrigger = TextUtils.isEmpty(triggerReason)
                    || triggerReason.equals(photo.triggerReason);
            boolean sameEvent = TextUtils.isEmpty(eventId)
                    ? TextUtils.isEmpty(photo.eventId)
                    : eventId.equals(photo.eventId);
            if (sameTrigger && sameEvent
                    && Math.abs(now - photo.capturedAtMs) <= withinMs
                    && new File(getVaultDir(), photo.fileName).exists()) {
                return photo;
            }
        }
        return null;
    }

    public synchronized List<IntruderPhoto> getPhotosForEvent(String eventId) {
        List<IntruderPhoto> matched = new ArrayList<>();
        if (TextUtils.isEmpty(eventId)) {
            return matched;
        }
        for (IntruderPhoto photo : getPhotos()) {
            if (eventId.equals(photo.eventId) && new File(getVaultDir(), photo.fileName).exists()) {
                matched.add(photo);
            }
        }
        return matched;
    }

    public synchronized boolean deletePhoto(String photoId) {
        if (TextUtils.isEmpty(photoId)) {
            return false;
        }
        List<IntruderPhoto> photos = getPhotos();
        for (int i = 0; i < photos.size(); i++) {
            IntruderPhoto current = photos.get(i);
            if (photoId.equals(current.id)) {
                photos.remove(i);
                deleteVaultFile(current.fileName);
                trimAndSave(photos);
                return true;
            }
        }
        return false;
    }

    public synchronized void clearAll() {
        List<IntruderPhoto> photos = getPhotos();
        for (IntruderPhoto photo : photos) {
            deleteVaultFile(photo.fileName);
        }
        File vaultDir = getVaultDir();
        File[] files = vaultDir.listFiles();
        if (files != null) {
            for (File file : files) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            }
        }
        prefs.edit().putString(KEY_PHOTOS_JSON, "[]").apply();
    }

    private void trimAndSave(List<IntruderPhoto> photos) {
        while (photos.size() > MAX_PHOTOS) {
            IntruderPhoto removed = photos.remove(photos.size() - 1);
            deleteVaultFile(removed.fileName);
        }
        prefs.edit().putString(KEY_PHOTOS_JSON, serializePhotos(photos)).apply();
    }

    private void deleteVaultFile(String fileName) {
        if (TextUtils.isEmpty(fileName)) {
            return;
        }
        File file = new File(getVaultDir(), fileName);
        if (file.exists()) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }

    private File getVaultDir() {
        return new File(appContext.getFilesDir(), VAULT_DIR_NAME);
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

    public static String serializePhotos(List<IntruderPhoto> photos) {
        JSONArray array = new JSONArray();
        if (photos != null) {
            for (IntruderPhoto photo : photos) {
                try {
                    array.put(photo.toJson());
                } catch (JSONException ignored) {
                    // Skip malformed entry.
                }
            }
        }
        return array.toString();
    }

    public static List<IntruderPhoto> deserializePhotos(String rawJson) {
        List<IntruderPhoto> result = new ArrayList<>();
        if (TextUtils.isEmpty(rawJson)) {
            return result;
        }
        try {
            JSONArray array = new JSONArray(rawJson);
            for (int i = 0; i < array.length(); i++) {
                JSONObject obj = array.optJSONObject(i);
                IntruderPhoto photo = IntruderPhoto.fromJson(obj);
                if (photo != null) {
                    result.add(photo);
                }
            }
        } catch (JSONException ignored) {
            // Return empty list if JSON is corrupted.
        }
        return result;
    }
}
