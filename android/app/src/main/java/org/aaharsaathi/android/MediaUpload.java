package org.aaharsaathi.android;

import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.os.Build;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

final class MediaUpload {
    private static final int PHOTO_EDGE = 1280;
    private static final int PHOTO_BYTES = 500_000;
    private static final int AUDIO_BYTES = 3_000_000;

    private MediaUpload() {}

    static ApiClient.Upload photo(ContentResolver resolver, Uri uri, Bitmap thumbnail) throws IOException {
        Bitmap image = uri == null ? thumbnail : decode(resolver, uri);
        if (image == null) {
            throw new IOException("Image could not be read.");
        }
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            for (int quality = 80; quality >= 40; quality -= 10) {
                bytes.reset();
                if (image.compress(Bitmap.CompressFormat.JPEG, quality, bytes) && bytes.size() <= PHOTO_BYTES) {
                    return new ApiClient.Upload("image", "photo.jpg", "image/jpeg", bytes.toByteArray());
                }
            }
            throw new IOException("Image could not be compressed.");
        } finally {
            if (image != thumbnail) {
                image.recycle();
            }
        }
    }

    private static Bitmap decode(ContentResolver resolver, Uri uri) throws IOException {
        if (Build.VERSION.SDK_INT >= 28) {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri), (decoder, info, source) -> {
                int width = info.getSize().getWidth();
                int height = info.getSize().getHeight();
                float scale = Math.min(1f, (float) PHOTO_EDGE / Math.max(width, height));
                decoder.setTargetSize(Math.max(1, Math.round(width * scale)), Math.max(1, Math.round(height * scale)));
                decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            });
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        try (InputStream input = resolver.openInputStream(uri)) {
            BitmapFactory.decodeStream(input, null, options);
        }
        options.inSampleSize = 1;
        while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > PHOTO_EDGE) {
            options.inSampleSize *= 2;
        }
        options.inJustDecodeBounds = false;
        try (InputStream input = resolver.openInputStream(uri)) {
            return BitmapFactory.decodeStream(input, null, options);
        }
    }

    static ApiClient.Upload audio(ContentResolver resolver, Uri uri) throws IOException {
        String type = resolver.getType(uri);
        String extension = switch (type == null ? "" : type) {
            case "audio/wav", "audio/x-wav" -> "wav";
            case "audio/ogg" -> "ogg";
            case "audio/mp4", "audio/m4a", "audio/x-m4a" -> "m4a";
            case "audio/webm" -> "webm";
            case "audio/mpeg", "audio/mp3" -> "mp3";
            default -> "";
        };
        if (extension.isEmpty()) {
            throw new IOException("Unsupported audio format.");
        }
        byte[] data;
        try (InputStream input = resolver.openInputStream(uri); var output = new ByteArrayOutputStream()) {
            if (input == null) {
                throw new IOException("Voice note could not be opened.");
            }
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) {
                if (output.size() + count > AUDIO_BYTES) {
                    throw new IOException("Voice note is too large.");
                }
                output.write(buffer, 0, count);
            }
            data = output.toByteArray();
        }
        String mime = switch (extension) {
            case "wav" -> "audio/wav";
            case "m4a" -> "audio/mp4";
            case "mp3" -> "audio/mpeg";
            default -> "audio/" + extension;
        };
        return new ApiClient.Upload("audio", "voice." + extension, mime, data);
    }
}
