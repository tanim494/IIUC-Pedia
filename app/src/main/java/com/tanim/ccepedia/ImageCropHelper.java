package com.tanim.ccepedia;

import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.webkit.MimeTypeMap;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * Bridges the device's built-in crop screen (com.android.camera.action.CROP) without adding a
 * third-party cropping library. Output goes to a private cache file served through our
 * FileProvider, so the result is a stable content Uri we can stream to B2.
 */
public final class ImageCropHelper {

    private ImageCropHelper() {}

    /** Creates the empty output file the crop screen will write to. */
    public static Uri newOutputUri(Context context) {
        File dir = new File(context.getCacheDir(), "crop");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        File out = new File(dir, "crop_" + System.currentTimeMillis() + ".jpg");
        return FileProvider.getUriForFile(context, context.getPackageName() + ".fileprovider", out);
    }

    /**
     * Builds the crop intent for {@code input}, writing to {@code outputUri}.
     * Returns null when the device has no activity able to handle a crop.
     */
    public static Intent buildCropIntent(Context context, Uri input, Uri outputUri, int size) {
        Intent intent = new Intent("com.android.camera.action.CROP");
        intent.setDataAndType(input, "image/*");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        // Carry BOTH uris in the clip data: the crop app needs read on the input and write on the
        // output, and a uri passed only in an extra is not covered by the flag grant. This is
        // what previously left the crop screen unable to write its result, so nothing uploaded.
        ClipData clip = ClipData.newRawUri("input", input);
        clip.addItem(new ClipData.Item(outputUri));
        intent.setClipData(clip);
        // Free-form crop: no aspectX/aspectY and no outputX/outputY, because some crop screens
        // treat the output size as a fixed aspect ratio and lock the frame to it.
        intent.putExtra("scale", true);
        intent.putExtra("scaleUpIfNeeded", true);
        intent.putExtra("return-data", false);
        intent.putExtra("outputFormat", "JPEG");
        intent.putExtra("noFaceDetection", true);
        intent.putExtra(android.provider.MediaStore.EXTRA_OUTPUT, outputUri);
        intent.putExtra("output", outputUri);
        android.content.ComponentName resolved = intent.resolveActivity(context.getPackageManager());
        if (resolved == null) return null;
        // Belt and braces: grant against the resolved app's package for both uris too.
        String pkg = resolved.getPackageName();
        try {
            context.grantUriPermission(pkg, input, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            context.grantUriPermission(pkg, outputUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (SecurityException ignored) {
            // Some picker-provided uris refuse a direct grant; clip data still carries the grant.
        }
        return intent;
    }

    /** The Uri stamped on a crop intent, used as the fallback when the result carries no data. */
    public static Uri outputUriOf(Intent cropIntent) {
        if (cropIntent == null) return null;
        Uri u = cropIntent.getParcelableExtra(android.provider.MediaStore.EXTRA_OUTPUT);
        if (u == null) u = cropIntent.getParcelableExtra("output");
        return u;
    }

    /** Result Uri from a finished crop, or the output file when the crop app left data empty. */
    public static Uri resolveOutput(Intent resultData, Uri fallbackOutput) {
        if (resultData != null && resultData.getData() != null) return resultData.getData();
        return fallbackOutput;
    }

    public static String mimeOf(Uri uri) {
        String type = null;
        if (uri != null && uri.getLastPathSegment() != null) {
            String ext = MimeTypeMap.getFileExtensionFromUrl(uri.getLastPathSegment());
            if (ext != null) type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext.toLowerCase());
        }
        return type != null ? type : "image/jpeg";
    }

    /**
     * Copies the picked image into our own cache and returns its FileProvider Uri. The Android
     * photo picker only grants its Uri to us for as long as we hold the result; handing that raw
     * Uri to another app (the crop screen) fails with a SecurityException on some devices, so we
     * pass a file we own instead.
     */
    public static Uri copyForCrop(Context context, Uri source) throws IOException {
        File dir = new File(context.getCacheDir(), "crop");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        File in = new File(dir, "input_" + System.currentTimeMillis() + ".jpg");
        try (InputStream is = context.getContentResolver().openInputStream(source);
             FileOutputStream os = new FileOutputStream(in)) {
            if (is == null) throw new IOException("Cannot open picked image");
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) != -1) os.write(buf, 0, n);
        }
        return FileProvider.getUriForFile(context, context.getPackageName() + ".fileprovider", in);
    }
}
