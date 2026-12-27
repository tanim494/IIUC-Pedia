package com.tanim.ccepedia;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;

import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.BufferedSink;

/**
 * Client for uploading, deleting, and resolving files stored in Backblaze B2
 * through the project's Cloudflare Worker proxy, authenticated with Firebase ID tokens.
 */
public final class B2StorageClient {

    public interface UploadCallback {
        void onSuccess(String downloadUrl, String storagePath);
        void onFailure(String errorMessage);
    }

    public interface DeleteCallback {
        void onSuccess();
        void onFailure(String errorMessage);
    }

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static final OkHttpClient HTTP_CLIENT = new OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(180, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build();

    private B2StorageClient() {}

    public static void uploadUri(@NonNull Context context,
                                 @NonNull Uri fileUri,
                                 @NonNull String storagePath,
                                 @NonNull String contentType,
                                 @NonNull UploadCallback callback) {
        String baseUrl = getConfiguredBaseUrl();
        if (baseUrl == null) {
            postUploadFailure(callback, "Storage URL is not configured in gradle.properties.");
            return;
        }

        final Context appContext = context.getApplicationContext();
        withFirebaseToken(new TokenCallback() {
            @Override
            public void onToken(String idToken) {
                RequestBody body = createUriRequestBody(appContext.getContentResolver(), fileUri, contentType);
                executeUpload(baseUrl, idToken, storagePath, body, callback);
            }

            @Override
            public void onError(String message) {
                postUploadFailure(callback, message);
            }
        });
    }

    public static void uploadBytes(@NonNull byte[] data,
                                   @NonNull String storagePath,
                                   @NonNull String contentType,
                                   @NonNull UploadCallback callback) {
        String baseUrl = getConfiguredBaseUrl();
        if (baseUrl == null) {
            postUploadFailure(callback, "Storage URL is not configured in gradle.properties.");
            return;
        }

        withFirebaseToken(new TokenCallback() {
            @Override
            public void onToken(String idToken) {
                RequestBody body = RequestBody.create(data, MediaType.parse(contentType));
                executeUpload(baseUrl, idToken, storagePath, body, callback);
            }

            @Override
            public void onError(String message) {
                postUploadFailure(callback, message);
            }
        });
    }

    public static void deleteFile(@NonNull String storagePath,
                                  @Nullable String firestoreDocPath,
                                  @NonNull DeleteCallback callback) {
        String baseUrl = getConfiguredBaseUrl();
        if (baseUrl == null) {
            postDeleteFailure(callback, "Storage URL is not configured in gradle.properties.");
            return;
        }

        withFirebaseToken(new TokenCallback() {
            @Override
            public void onToken(String idToken) {
                StringBuilder urlBuilder = new StringBuilder(baseUrl)
                        .append("/delete?path=").append(urlEncode(storagePath));
                if (firestoreDocPath != null && !firestoreDocPath.isEmpty()) {
                    urlBuilder.append("&docPath=").append(urlEncode(firestoreDocPath));
                }

                Request request = new Request.Builder()
                        .url(urlBuilder.toString())
                        .delete()
                        .header("Authorization", "Bearer " + idToken)
                        .build();

                HTTP_CLIENT.newCall(request).enqueue(new Callback() {
                    @Override
                    public void onFailure(@NonNull Call call, @NonNull IOException e) {
                        postDeleteFailure(callback, e.getMessage() != null ? e.getMessage() : "Network error");
                    }

                    @Override
                    public void onResponse(@NonNull Call call, @NonNull Response response) {
                        try (ResponseBody respBody = response.body()) {
                            String raw = respBody != null ? respBody.string() : "";
                            if (response.isSuccessful()) {
                                MAIN_HANDLER.post(callback::onSuccess);
                            } else {
                                postDeleteFailure(callback, parseErrorMessage(raw, "Delete failed (" + response.code() + ")"));
                            }
                        } catch (IOException e) {
                            postDeleteFailure(callback, "Delete failed: " + e.getMessage());
                        }
                    }
                });
            }

            @Override
            public void onError(String message) {
                postDeleteFailure(callback, message);
            }
        });
    }

    /**
     * Resolves the B2 object key for a file item using its stored path first, then its URL,
     * then the current department/semester/course hierarchy as a fallback.
     */
    @NonNull
    public static String resolveStoragePath(@NonNull FileItem item,
                                            @Nullable String deptCode,
                                            @NonNull String semesterId,
                                            @NonNull String courseId) {
        if (item.getStoragePath() != null && !item.getStoragePath().isEmpty()) {
            return item.getStoragePath();
        }
        String url = item.getUrl();
        if (url != null) {
            int marker = url.indexOf("/file/");
            if (marker >= 0) {
                String encodedPart = url.substring(marker + "/file/".length());
                // Strip any cache-busting query (?v=...) / fragment before deriving the B2 key.
                int query = encodedPart.indexOf('?');
                if (query >= 0) {
                    encodedPart = encodedPart.substring(0, query);
                }
                int fragment = encodedPart.indexOf('#');
                if (fragment >= 0) {
                    encodedPart = encodedPart.substring(0, fragment);
                }
                try {
                    return URLDecoder.decode(encodedPart, "UTF-8");
                } catch (UnsupportedEncodingException ignored) {
                }
            }
        }
        String dept = (deptCode != null && !deptCode.isEmpty())
                ? deptCode
                : UserData.getInstance().getDepartmentName();
        return dept + "/" + semesterId + "/" + courseId + "/" + item.getFileName();
    }

    private static void executeUpload(String baseUrl,
                                      String idToken,
                                      String storagePath,
                                      RequestBody body,
                                      UploadCallback callback) {
        String uploadUrl = baseUrl + "/upload?path=" + urlEncode(storagePath);
        Request request = new Request.Builder()
                .url(uploadUrl)
                .put(body)
                .header("Authorization", "Bearer " + idToken)
                .build();

        HTTP_CLIENT.newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(@NonNull Call call, @NonNull IOException e) {
                postUploadFailure(callback, e.getMessage() != null ? e.getMessage() : "Network error");
            }

            @Override
            public void onResponse(@NonNull Call call, @NonNull Response response) {
                try (ResponseBody respBody = response.body()) {
                    String raw = respBody != null ? respBody.string() : "";
                    if (!response.isSuccessful()) {
                        postUploadFailure(callback, parseErrorMessage(raw, "Upload failed (" + response.code() + ")"));
                        return;
                    }
                    JSONObject json = new JSONObject(raw);
                    String downloadUrl = json.optString("url", "");
                    String resolvedPath = json.optString("path", storagePath);
                    if (downloadUrl.isEmpty()) {
                        postUploadFailure(callback, "Upload succeeded but server returned no URL.");
                        return;
                    }
                    MAIN_HANDLER.post(() -> callback.onSuccess(downloadUrl, resolvedPath));
                } catch (Exception e) {
                    postUploadFailure(callback, "Upload failed: " + e.getMessage());
                }
            }
        });
    }

    private static RequestBody createUriRequestBody(ContentResolver resolver, Uri uri, String contentType) {
        final MediaType mediaType = MediaType.parse(contentType);
        final long contentLength = queryUriSize(resolver, uri);

        return new RequestBody() {
            @Nullable
            @Override
            public MediaType contentType() {
                return mediaType;
            }

            @Override
            public long contentLength() {
                return contentLength;
            }

            @Override
            public void writeTo(@NonNull BufferedSink sink) throws IOException {
                try (InputStream in = resolver.openInputStream(uri)) {
                    if (in == null) {
                        throw new IOException("Could not open selected file.");
                    }
                    byte[] buffer = new byte[8192];
                    int read;
                    while ((read = in.read(buffer)) != -1) {
                        sink.write(buffer, 0, read);
                    }
                }
            }
        };
    }

    private static long queryUriSize(ContentResolver resolver, Uri uri) {
        if ("content".equals(uri.getScheme())) {
            try (Cursor cursor = resolver.query(uri, new String[]{OpenableColumns.SIZE}, null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    int idx = cursor.getColumnIndex(OpenableColumns.SIZE);
                    if (idx >= 0 && !cursor.isNull(idx)) {
                        return cursor.getLong(idx);
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return -1;
    }

    private interface TokenCallback {
        void onToken(String idToken);
        void onError(String message);
    }

    private static void withFirebaseToken(TokenCallback callback) {
        FirebaseUser user = FirebaseAuth.getInstance().getCurrentUser();
        if (user == null) {
            callback.onError("Please sign in again before performing this action.");
            return;
        }
        user.getIdToken(false)
                .addOnSuccessListener(result -> {
                    String token = result != null ? result.getToken() : null;
                    if (token == null || token.isEmpty()) {
                        callback.onError("Unable to obtain authentication token.");
                    } else {
                        callback.onToken(token);
                    }
                })
                .addOnFailureListener(e -> callback.onError("Auth token error: " + e.getMessage()));
    }

    @Nullable
    private static String getConfiguredBaseUrl() {
        String url = BuildConfig.STORAGE_BASE_URL;
        if (url == null) return null;
        url = url.trim().replaceAll("/+$", "");
        if (url.isEmpty() || url.contains("YOUR_SUBDOMAIN")) {
            return null;
        }
        return url;
    }

    private static String parseErrorMessage(String raw, String fallback) {
        try {
            JSONObject obj = new JSONObject(raw);
            String err = obj.optString("error", "");
            if (!err.isEmpty()) return err;
        } catch (Exception ignored) {
        }
        return fallback;
    }

    private static String urlEncode(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8").replace("+", "%20");
        } catch (UnsupportedEncodingException e) {
            return value;
        }
    }

    private static void postUploadFailure(UploadCallback callback, String msg) {
        MAIN_HANDLER.post(() -> callback.onFailure(msg));
    }

    private static void postDeleteFailure(DeleteCallback callback, String msg) {
        MAIN_HANDLER.post(() -> callback.onFailure(msg));
    }
}
