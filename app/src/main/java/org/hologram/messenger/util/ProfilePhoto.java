package org.hologram.messenger.util;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.media.ExifInterface;
import android.net.Uri;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

public final class ProfilePhoto {
    private static final int MAX_SIDE = 640;

    private ProfilePhoto() {}

    /** Prepares a square JPEG without decoding a full camera-resolution image. */
    public static File prepare(Context context, Uri uri) throws IOException {
        AttachmentFile picked = AttachmentFile.open(context, uri, ".jpg");
        File output = null;
        Bitmap source = null;
        Bitmap square = null;
        boolean complete = false;
        try {
            String path = picked.file.getAbsolutePath();
            BitmapFactory.Options size = new BitmapFactory.Options();
            size.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, size);
            if (size.outWidth <= 0 || size.outHeight <= 0) throw new IOException("Not a readable image");

            int sample = 1;
            while ((long) Math.max(size.outWidth, size.outHeight) > 1280L * sample) sample *= 2;
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sample;
            source = BitmapFactory.decodeFile(path, options);
            if (source == null) throw new IOException("Not a readable image");

            int smallerSide = Math.min(source.getWidth(), source.getHeight());
            int side = Math.min(MAX_SIDE, smallerSide);
            float scale = (float) side / smallerSide;
            int orientation = readOrientation(path);
            boolean mirror = orientation == ExifInterface.ORIENTATION_FLIP_HORIZONTAL
                    || orientation == ExifInterface.ORIENTATION_FLIP_VERTICAL
                    || orientation == ExifInterface.ORIENTATION_TRANSPOSE
                    || orientation == ExifInterface.ORIENTATION_TRANSVERSE;
            Matrix transform = new Matrix();
            transform.setTranslate(-source.getWidth() / 2f, -source.getHeight() / 2f);
            transform.postScale(mirror ? -scale : scale, scale);
            transform.postRotate(rotation(orientation));
            transform.postTranslate(side / 2f, side / 2f);

            square = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(square);
            canvas.drawColor(Color.WHITE);
            canvas.drawBitmap(source, transform, new Paint(Paint.FILTER_BITMAP_FLAG));
            output = File.createTempFile("profile-", ".jpg", context.getCacheDir());
            try (FileOutputStream stream = new FileOutputStream(output)) {
                if (!square.compress(Bitmap.CompressFormat.JPEG, 90, stream)) throw new IOException("Could not create JPEG");
            }
            complete = true;
            return output;
        } finally {
            if (square != null) square.recycle();
            if (source != null) source.recycle();
            if (!complete && output != null) output.delete();
            picked.discard();
        }
    }

    private static int readOrientation(String path) {
        try {
            return new ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
        } catch (IOException | RuntimeException ignored) {
            return ExifInterface.ORIENTATION_NORMAL;
        }
    }

    private static int rotation(int orientation) {
        switch (orientation) {
            case ExifInterface.ORIENTATION_ROTATE_90:
            case ExifInterface.ORIENTATION_TRANSVERSE: return 90;
            case ExifInterface.ORIENTATION_ROTATE_180:
            case ExifInterface.ORIENTATION_FLIP_VERTICAL: return 180;
            case ExifInterface.ORIENTATION_ROTATE_270:
            case ExifInterface.ORIENTATION_TRANSPOSE: return 270;
            default: return 0;
        }
    }
}
