package com.wtp.wtp.face;

import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.Rect;

import androidx.camera.core.ImageProxy;

/**
 * Bitmap conversion, rotation, mirroring, and face-crop utilities for CameraX frames.
 */
public final class BitmapUtils {

    private BitmapUtils() {
    }

    /**
     * Converts a CameraX ImageProxy into an upright Bitmap, optionally mirrored horizontally
     * for front-facing camera frames.
     */
    public static Bitmap imageProxyToUprightBitmap(ImageProxy imageProxy, boolean mirrorHorizontally) {
        Bitmap rawBitmap = imageProxy.toBitmap();
        int rotationDegrees = imageProxy.getImageInfo().getRotationDegrees();

        if (rotationDegrees == 0 && !mirrorHorizontally) {
            return rawBitmap;
        }

        Matrix matrix = new Matrix();
        if (rotationDegrees != 0) {
            matrix.postRotate(rotationDegrees);
        }
        if (mirrorHorizontally) {
            matrix.postScale(-1f, 1f);
        }

        Bitmap transformed = Bitmap.createBitmap(
                rawBitmap,
                0,
                0,
                rawBitmap.getWidth(),
                rawBitmap.getHeight(),
                matrix,
                true
        );
        if (transformed != rawBitmap) {
            rawBitmap.recycle();
        }
        return transformed;
    }

    /**
     * Crops the face region from an upright frame bitmap with slight margin clamped to bounds.
     */
    public static Bitmap cropFace(Bitmap source, Rect boundingBox) {
        if (source == null || boundingBox == null) {
            return null;
        }
        int padX = Math.round(boundingBox.width() * 0.08f);
        int padY = Math.round(boundingBox.height() * 0.08f);

        int left = Math.max(0, boundingBox.left - padX);
        int top = Math.max(0, boundingBox.top - padY);
        int right = Math.min(source.getWidth(), boundingBox.right + padX);
        int bottom = Math.min(source.getHeight(), boundingBox.bottom + padY);

        int width = right - left;
        int height = bottom - top;
        if (width <= 20 || height <= 20) {
            return null;
        }
        return Bitmap.createBitmap(source, left, top, width, height);
    }
}
