package com.tanim.ccepedia;

import android.Manifest;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.widget.Toolbar;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.fragment.app.Fragment;

import com.github.barteksc.pdfviewer.PDFView;
import com.google.android.material.floatingactionbutton.FloatingActionButton;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

public class PdfViewerFragment extends Fragment {
    private static final String ARG_URL = "fileUrl";
    private static final String ARG_FILENAME = "fileName";
    private static final String ARG_UPLOADER_STUDENT_ID = "uploaderStudentId";
    private static final String ARG_IS_IMAGE = "isImage";
    private static final int REQUEST_WRITE_PERMISSION = 1001;

    private String fileUrl, fileName, uploaderStudentId;
    private boolean isImage;
    private PDFView pdfView;
    private android.widget.ImageView imageView;
    private final android.graphics.Matrix imageMatrix = new android.graphics.Matrix();
    private float[] matrixValues = new float[9];
    private ProgressBar loadingSpinner;
    private TextView tvPageCount;
    private FloatingActionButton fabAction, fabShare;

    private Uri localPdfUri = null;

    private final String APP_PREFIX = "IIUC_Pedia_";
    private final String DOWNLOAD_FOLDER_NAME = "IIUC Pedia";

    public static PdfViewerFragment newInstance(String url, String fileName, String uploaderStudentId) {
        return newInstance(url, fileName, uploaderStudentId, false);
    }

    /** Same screen as the PDF viewer; isImage renders the attachment as a zoomable picture instead. */
    public static PdfViewerFragment newInstance(String url, String fileName, String uploaderStudentId,
                                                boolean isImage) {
        PdfViewerFragment fragment = new PdfViewerFragment();
        Bundle args = new Bundle();
        args.putString(ARG_URL, url);
        args.putString(ARG_FILENAME, fileName);
        args.putString(ARG_UPLOADER_STUDENT_ID, uploaderStudentId);
        args.putBoolean(ARG_IS_IMAGE, isImage);
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container,
                             Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_pdf_viewer, container, false);

        pdfView = view.findViewById(R.id.pdfView);
        imageView = view.findViewById(R.id.imageView);
        loadingSpinner = view.findViewById(R.id.loadingSpinner);
        tvPageCount = view.findViewById(R.id.tvPageCount);
        fabAction = view.findViewById(R.id.fabAction);
        fabShare = view.findViewById(R.id.fabShare);
        Toolbar toolbar = view.findViewById(R.id.pdfToolbar);

        if (getArguments() != null) {
            fileUrl = getArguments().getString(ARG_URL);
            fileName = getArguments().getString(ARG_FILENAME);
            uploaderStudentId = getArguments().getString(ARG_UPLOADER_STUDENT_ID);
            isImage = getArguments().getBoolean(ARG_IS_IMAGE, false);

            if (toolbar != null && fileName != null) {
                toolbar.setTitle(fileName);
            }
            if (isImage) {
                pdfView.setVisibility(View.GONE);
                imageView.setVisibility(View.VISIBLE);
                setupImageZoom();
                downloadAndDisplayImage(fileUrl);
            } else {
                downloadAndDisplayPdf(fileUrl);
            }
        }

        if (toolbar != null) {
            toolbar.setNavigationOnClickListener(v -> requireActivity().getOnBackPressedDispatcher().onBackPressed());
        }

        fabAction.setOnClickListener(v -> {
            if (fileUrl != null && !fileUrl.isEmpty()) {
                checkPermissionAndDownload(fileUrl);
            } else {
                Toast.makeText(requireContext(), "No PDF URL found", Toast.LENGTH_SHORT).show();
            }
        });

        fabShare.setOnClickListener(v -> showShareDialog());

        return view;
    }

    private void downloadAndDisplayPdf(String urlString) {
        loadingSpinner.setVisibility(View.VISIBLE);

        new Thread(() -> {
            File file = null;
            try {
                URL url = new URL(urlString);
                HttpURLConnection connection = (HttpURLConnection) url.openConnection();
                connection.connect();

                InputStream input = connection.getInputStream();

                String cleanFileName = this.fileName;
                String prefixedFileName;

                if (cleanFileName == null || cleanFileName.trim().isEmpty()) {
                    cleanFileName = "temp_pdf_" + System.currentTimeMillis();
                }

                if (cleanFileName.toLowerCase().endsWith(".pdf")) {
                    cleanFileName = cleanFileName.substring(0, cleanFileName.length() - 4);
                }

                prefixedFileName = APP_PREFIX + cleanFileName;

                prefixedFileName = prefixedFileName.replace(" ", "_").replace("/", "_") + ".pdf";

                file = new File(requireContext().getCacheDir(), prefixedFileName);

                FileOutputStream output = new FileOutputStream(file);

                byte[] buffer = new byte[1024];
                int byteCount;
                while ((byteCount = input.read(buffer)) != -1) {
                    output.write(buffer, 0, byteCount);
                }

                output.close();
                input.close();

                File finalFile = file;
                localPdfUri = FileProvider.getUriForFile(
                        requireContext(),
                        requireContext().getPackageName() + ".fileprovider",
                        finalFile
                );

                requireActivity().runOnUiThread(() -> pdfView.fromFile(finalFile)
                        .enableSwipe(true)
                        .swipeHorizontal(false)
                        .enableDoubletap(true)
                        .onPageChange((page, pageCount) -> {
                            if (tvPageCount != null && isAdded()) {
                                tvPageCount.setText(getString(R.string.pdf_page_count, page + 1, pageCount));
                            }
                        })
                        .onLoad(nbPages -> {
                            loadingSpinner.setVisibility(View.GONE);
                            if (fabShare != null) fabShare.setVisibility(View.VISIBLE);
                        })
                        .onError(t -> {
                            loadingSpinner.setVisibility(View.GONE);
                            Toast.makeText(getContext(), "Failed to render PDF: " + t.getMessage(), Toast.LENGTH_LONG).show();
                        })
                        .load());

            } catch (Exception e) {
                requireActivity().runOnUiThread(() -> {
                    loadingSpinner.setVisibility(View.GONE);
                    Toast.makeText(getContext(), "Failed to load PDF: " + e.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        }).start();
    }

    /** Pinch-to-zoom + drag for the image viewer, without pulling in a new dependency. */
    private void setupImageZoom() {
        final android.view.ScaleGestureDetector scaleDetector = new android.view.ScaleGestureDetector(
                requireContext(), new android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(android.view.ScaleGestureDetector detector) {
                imageMatrix.postScale(detector.getScaleFactor(), detector.getScaleFactor(),
                        detector.getFocusX(), detector.getFocusY());
                clampImageMatrix();
                imageView.setImageMatrix(imageMatrix);
                return true;
            }
        });

        final android.graphics.PointF last = new android.graphics.PointF();
        imageView.setOnTouchListener((v, event) -> {
            scaleDetector.onTouchEvent(event);
            switch (event.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    last.set(event.getX(), event.getY());
                    v.getParent().requestDisallowInterceptTouchEvent(true);
                    break;
                case android.view.MotionEvent.ACTION_MOVE:
                    if (event.getPointerCount() == 1) {
                        imageMatrix.postTranslate(event.getX() - last.x, event.getY() - last.y);
                        clampImageMatrix();
                        imageView.setImageMatrix(imageMatrix);
                        last.set(event.getX(), event.getY());
                    }
                    break;
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    v.getParent().requestDisallowInterceptTouchEvent(false);
                    break;
                default:
                    break;
            }
            return true;
        });
    }

    /** Keeps the picture covering the frame: no panning past the edges, no shrinking below fit. */
    private void clampImageMatrix() {
        if (imageView.getDrawable() == null || imageView.getWidth() == 0) return;
        imageMatrix.getValues(matrixValues);
        float scale = matrixValues[android.graphics.Matrix.MSCALE_X];
        float minScale = Math.min(
                (float) imageView.getWidth() / imageView.getDrawable().getIntrinsicWidth(),
                (float) imageView.getHeight() / imageView.getDrawable().getIntrinsicHeight());
        if (scale < minScale) {
            float fix = minScale / scale;
            imageMatrix.postScale(fix, fix, imageView.getWidth() / 2f, imageView.getHeight() / 2f);
            imageMatrix.getValues(matrixValues);
        }
        imageMatrix.getValues(matrixValues);
        float transX = matrixValues[android.graphics.Matrix.MTRANS_X];
        float transY = matrixValues[android.graphics.Matrix.MTRANS_Y];
        float width = imageView.getDrawable().getIntrinsicWidth() * matrixValues[android.graphics.Matrix.MSCALE_X];
        float height = imageView.getDrawable().getIntrinsicHeight() * matrixValues[android.graphics.Matrix.MSCALE_Y];
        float viewW = imageView.getWidth();
        float viewH = imageView.getHeight();
        float fixedX = 0f;
        float fixedY = 0f;
        if (width <= viewW) {
            fixedX = (viewW - width) / 2f - transX;
        } else {
            if (transX > 0) fixedX = -transX;
            if (transX + width < viewW) fixedX = viewW - (transX + width);
        }
        if (height <= viewH) {
            fixedY = (viewH - height) / 2f - transY;
        } else {
            if (transY > 0) fixedY = -transY;
            if (transY + height < viewH) fixedY = viewH - (transY + height);
        }
        if (fixedX != 0f || fixedY != 0f) {
            imageMatrix.postTranslate(fixedX, fixedY);
        }
    }

    private void downloadAndDisplayImage(String urlString) {
        loadingSpinner.setVisibility(View.VISIBLE);

        new Thread(() -> {
            try {
                URL url = new URL(urlString);
                HttpURLConnection connection = (HttpURLConnection) url.openConnection();
                connection.connect();

                InputStream input = connection.getInputStream();
                String cleanName = safeFileName();
                File file = new File(requireContext().getCacheDir(), APP_PREFIX + cleanName);
                try (FileOutputStream output = new FileOutputStream(file)) {
                    byte[] buffer = new byte[8192];
                    int byteCount;
                    while ((byteCount = input.read(buffer)) != -1) {
                        output.write(buffer, 0, byteCount);
                    }
                }
                input.close();
                localPdfUri = FileProvider.getUriForFile(
                        requireContext(),
                        requireContext().getPackageName() + ".fileprovider",
                        file
                );

                android.graphics.Bitmap bitmap = android.graphics.BitmapFactory.decodeFile(file.getAbsolutePath());

                requireActivity().runOnUiThread(() -> {
                    loadingSpinner.setVisibility(View.GONE);
                    if (bitmap == null) {
                        Toast.makeText(getContext(), "Failed to load image", Toast.LENGTH_LONG).show();
                        return;
                    }
                    imageView.setImageBitmap(bitmap);
                    imageView.post(() -> {
                        imageMatrix.reset();
                        float fit = Math.min(
                                (float) imageView.getWidth() / bitmap.getWidth(),
                                (float) imageView.getHeight() / bitmap.getHeight());
                        imageMatrix.postScale(fit, fit);
                        imageMatrix.postTranslate(
                                (imageView.getWidth() - bitmap.getWidth() * fit) / 2f,
                                (imageView.getHeight() - bitmap.getHeight() * fit) / 2f);
                        imageView.setImageMatrix(imageMatrix);
                    });
                    if (fabShare != null) fabShare.setVisibility(View.VISIBLE);
                });
            } catch (Exception e) {
                requireActivity().runOnUiThread(() -> {
                    loadingSpinner.setVisibility(View.GONE);
                    Toast.makeText(getContext(), "Failed to load image: " + e.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        }).start();
    }

    private String safeFileName() {
        String name = fileName;
        if (name == null || name.trim().isEmpty()) {
            name = "attachment_" + System.currentTimeMillis();
        }
        if (isImage && !name.matches("(?i).*\\.(jpg|jpeg|png|webp)$")) {
            name = name + ".jpg";
        }
        return name.replace(" ", "_").replace("/", "_");
    }

    private String imageExtension() {
        String name = fileName == null ? "" : fileName.toLowerCase();
        if (name.endsWith(".png")) return ".png";
        if (name.endsWith(".webp")) return ".webp";
        return ".jpg";
    }

    private String imageMime() {
        String ext = imageExtension();
        if (ext.equals(".png")) return "image/png";
        if (ext.equals(".webp")) return "image/webp";
        return "image/jpeg";
    }

    private void showShareDialog() {
        final String title = getString(R.string.share_dialog_title);
        String[] options;
        if (localPdfUri != null) {
            options = new String[]{
                    getString(R.string.share_to_community),
                    getString(R.string.share_external)
            };
        } else {
            options = new String[]{
                    getString(R.string.share_to_community),
                    getString(R.string.attachment_not_ready)
            };
        }
        new androidx.appcompat.app.AlertDialog.Builder(requireContext())
                .setTitle(title)
                .setItems(options, (dialog, which) -> {
                    if (which == 0) {
                        if (fileUrl != null && !fileUrl.isEmpty()) {
                            ShareToCommunityDialog.show(requireContext(),
                                    isImage ? CommunityShare.TYPE_IMAGE : CommunityShare.TYPE_PDF, fileUrl, fileName);
                        } else {
                            Toast.makeText(requireContext(), R.string.share_failed, Toast.LENGTH_SHORT).show();
                        }
                    } else if (localPdfUri != null) {
                        sharePdfFile();
                    } else {
                        Toast.makeText(requireContext(), R.string.attachment_not_ready, Toast.LENGTH_SHORT).show();
                    }
                })
                .show();
    }

    private void sharePdfFile() {
        Intent shareIntent = new Intent(Intent.ACTION_SEND);
        shareIntent.setType(isImage ? imageMime() : "application/pdf");
        shareIntent.putExtra(Intent.EXTRA_STREAM, localPdfUri);

        shareIntent.putExtra(Intent.EXTRA_SUBJECT, "Shared Document: " + fileName);

        String shareMessage = "Shared from IIUC Pedia\n" + fileName;
        shareIntent.putExtra(Intent.EXTRA_TEXT, shareMessage);

        shareIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

        startActivity(Intent.createChooser(shareIntent,
                isImage ? "Share image using..." : "Share PDF file using..."));
    }

    private void checkPermissionAndDownload(String url) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(requireActivity(),
                    new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE},
                    REQUEST_WRITE_PERMISSION);
        } else {
            downloadFileToDevice(url);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);

        if (requestCode == REQUEST_WRITE_PERMISSION) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                if (fileUrl != null && !fileUrl.isEmpty()) {
                    downloadFileToDevice(fileUrl);
                }
            } else {
                Toast.makeText(requireContext(), "Permission denied. Cannot save the file.", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void downloadFileToDevice(String urlToDownload) {
        Toast.makeText(requireContext(), "Starting download...", Toast.LENGTH_SHORT).show();

        new Thread(() -> {
            String savedFilePath = null;
            boolean success = false;
            try {
                URL url = new URL(urlToDownload);
                HttpURLConnection connection = (HttpURLConnection) url.openConnection();
                connection.connect();

                if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) {
                    throw new Exception("Server returned code " + connection.getResponseCode());
                }

                InputStream input = connection.getInputStream();

                String extension = isImage ? imageExtension() : ".pdf";
                String originalFileName = PdfViewerFragment.this.fileName;
                String fileNameToSave;

                if (originalFileName == null || originalFileName.trim().isEmpty()) {
                    fileNameToSave = APP_PREFIX + System.currentTimeMillis() + extension;
                } else if (!originalFileName.toLowerCase().endsWith(extension)) {
                    fileNameToSave = APP_PREFIX + originalFileName.replace(" ", "_") + extension;
                } else {
                    fileNameToSave = APP_PREFIX + originalFileName.replace(" ", "_");
                }
                String savedMime = isImage ? imageMime() : "application/pdf";
                String savedFolder = isImage ? "Community" : "Resources";

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ContentValues values = new ContentValues();
                    values.put(MediaStore.Downloads.DISPLAY_NAME, fileNameToSave);
                    values.put(MediaStore.Downloads.MIME_TYPE, savedMime);
                    values.put(MediaStore.Downloads.RELATIVE_PATH,
                            Environment.DIRECTORY_DOWNLOADS + "/" + DOWNLOAD_FOLDER_NAME + "/" + savedFolder);

                    Uri uri = requireContext().getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);

                    if (uri != null) {
                        try (OutputStream output = requireContext().getContentResolver().openOutputStream(uri)) {
                            byte[] buffer = new byte[4096];
                            int bytesRead;
                            while ((bytesRead = input.read(buffer)) != -1) {
                                output.write(buffer, 0, bytesRead);
                            }
                        }
                        savedFilePath = "Downloads/" + DOWNLOAD_FOLDER_NAME + "/" + savedFolder + "/" + fileNameToSave;
                        success = true;
                    }

                } else {
                    File downloadsFolder = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                    File appDownloadFolder = new File(downloadsFolder, DOWNLOAD_FOLDER_NAME + "/" + savedFolder);
                    if (!appDownloadFolder.exists()) appDownloadFolder.mkdirs();

                    File file = new File(appDownloadFolder, fileNameToSave);

                    try (FileOutputStream output = new FileOutputStream(file)) {
                        byte[] buffer = new byte[4096];
                        int bytesRead;
                        while ((bytesRead = input.read(buffer)) != -1) {
                            output.write(buffer, 0, bytesRead);
                        }
                    }
                    savedFilePath = file.getAbsolutePath();
                    success = true;
                }
            } catch (Exception e) {
                e.printStackTrace();
                success = false;
            } finally {
                String finalPath = savedFilePath;
                boolean finalSuccess = success;
                requireActivity().runOnUiThread(() -> {
                    if (finalSuccess) {
                        // Mark as available offline so the "downloaded" badge shows in the file list.
                        OfflineFileTracker.markDownloaded(requireContext(), fileUrl);
                        OfflineFileTracker.markDownloaded(requireContext(), fileName);
                        Toast.makeText(requireContext(), "Downloaded to: " + finalPath, Toast.LENGTH_LONG).show();
                    } else {
                        Toast.makeText(requireContext(), "Download failed", Toast.LENGTH_SHORT).show();
                    }
                });
            }
        }).start();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();

        if (localPdfUri != null) {
            try {
                File fileToDelete = null;
                if (localPdfUri.getPathSegments().size() >= 2) {
                    String pathSegment = localPdfUri.getPathSegments().get(1);
                    fileToDelete = new File(requireContext().getCacheDir(), pathSegment);
                }

                if (fileToDelete != null && fileToDelete.exists() && fileToDelete.delete()) {
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
            localPdfUri = null;
        }
    }
}