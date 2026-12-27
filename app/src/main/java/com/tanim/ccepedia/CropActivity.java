package com.tanim.ccepedia;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.RectF;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.ImageView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * In-app free-form image cropper. The system crop action ("com.android.camera.action.CROP") is
 * absent or unreliable on many devices (it returns without writing anything when it cannot take
 * a write grant on the output), so the app carries its own: pick corners, press Done, and the
 * cropped JPEG is written into our cache and handed back as a content Uri.
 */
public class CropActivity extends AppCompatActivity {

    public static final String EXTRA_SOURCE = "crop_source";
    public static final String EXTRA_MAX_SIZE = "crop_max_size";
    public static final String EXTRA_RESULT = "crop_result_path";

    private ImageView imageView;
    private CropOverlayView overlay;
    private View progress;
    private Bitmap bitmap;

    /** Builds the intent that opens this screen. */
    public static Intent intentFor(android.content.Context ctx, Uri source, int maxSize) {
        Intent i = new Intent(ctx, CropActivity.class);
        i.putExtra(EXTRA_SOURCE, source);
        i.putExtra(EXTRA_MAX_SIZE, maxSize);
        return i;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_crop);

        imageView = findViewById(R.id.cropImage);
        overlay = findViewById(R.id.cropOverlay);
        progress = findViewById(R.id.cropProgress);

        findViewById(R.id.cropCancel).setOnClickListener(v -> {
            setResult(Activity.RESULT_CANCELED);
            finish();
        });
        findViewById(R.id.cropDone).setOnClickListener(v -> commitCrop());

        Uri source = getIntent().getParcelableExtra(EXTRA_SOURCE);
        if (source == null) {
            Toast.makeText(this, R.string.crop_failed, Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        loadBitmap(source);
    }

    private void loadBitmap(Uri source) {
        progress.setVisibility(View.VISIBLE);
        new Thread(() -> {
            Bitmap loaded = null;
            try (InputStream in = openStream(source)) {
                if (in != null) loaded = BitmapFactory.decodeStream(in);
            } catch (Exception ignored) { }
            if (loaded == null) {
                // Fall back to asking the resolver to give us anything it can for this uri.
                try {
                    ContentResolver cr = getContentResolver();
                    cr.openFileDescriptor(source, "r");
                    loaded = BitmapFactory.decodeFileDescriptor(
                            cr.openFileDescriptor(source, "r").getFileDescriptor());
                } catch (Exception ignored) { }
            }
            final Bitmap result = loaded;
            runOnUiThread(() -> {
                progress.setVisibility(View.GONE);
                if (result == null) {
                    Toast.makeText(this, R.string.crop_failed, Toast.LENGTH_SHORT).show();
                    finish();
                    return;
                }
                bitmap = result;
                imageView.setImageBitmap(result);
                overlay.setBitmap(result);
            });
        }).start();
    }

    private InputStream openStream(Uri uri) throws IOException {
        if ("file".equals(uri.getScheme()) && uri.getPath() != null) {
            return new java.io.FileInputStream(new File(uri.getPath()));
        }
        return getContentResolver().openInputStream(uri);
    }

    private void commitCrop() {
        if (bitmap == null) return;
        RectF crop = overlay.getCropInBitmap();
        int maxSize = getIntent().getIntExtra(EXTRA_MAX_SIZE, 1600);

        RectF safe = new RectF(
                Math.max(0, crop.left), Math.max(0, crop.top),
                Math.min(bitmap.getWidth(), crop.right), Math.min(bitmap.getHeight(), crop.bottom));
        if (safe.width() < 1 || safe.height() < 1) {
            Toast.makeText(this, R.string.crop_failed, Toast.LENGTH_SHORT).show();
            return;
        }

        progress.setVisibility(View.VISIBLE);
        new Thread(() -> {
            String path = null;
            try {
                Bitmap cropped = Bitmap.createBitmap(bitmap,
                        (int) safe.left, (int) safe.top,
                        (int) safe.width(), (int) safe.height());

                // Downscale only when the crop is bigger than the requested ceiling.
                int longest = Math.max(cropped.getWidth(), cropped.getHeight());
                if (longest > maxSize) {
                    float scale = (float) maxSize / longest;
                    cropped = Bitmap.createScaledBitmap(cropped,
                            Math.max(1, Math.round(cropped.getWidth() * scale)),
                            Math.max(1, Math.round(cropped.getHeight() * scale)), true);
                }

                File dir = new File(getCacheDir(), "crop");
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
                File out = new File(dir, "cropped_" + System.currentTimeMillis() + ".jpg");
                try (FileOutputStream os = new FileOutputStream(out)) {
                    cropped.compress(Bitmap.CompressFormat.JPEG, 92, os);
                }
                path = out.getAbsolutePath();
            } catch (Exception ignored) { }

            final String result = path;
            runOnUiThread(() -> {
                progress.setVisibility(View.GONE);
                if (result == null) {
                    Toast.makeText(this, R.string.crop_failed, Toast.LENGTH_SHORT).show();
                    return;
                }
                Intent data = new Intent();
                data.putExtra(EXTRA_RESULT, result);
                setResult(Activity.RESULT_OK, data);
                finish();
            });
        }).start();
    }
}
