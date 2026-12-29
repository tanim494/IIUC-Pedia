package com.tanim.ccepedia;

import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Sends push notifications through the project's Cloudflare Worker (see /notify and
 * /notify/chat there). The worker holds the FCM service-account secret, so the app never does.
 */
public final class PushClient {

    public interface ResultCallback {
        void onSuccess();
        void onFailure(String message);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build();
    private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");

    private PushClient() {}

    @Nullable
    private static String baseUrl() {
        String url = BuildConfig.STORAGE_BASE_URL;
        if (url == null) return null;
        url = url.trim().replaceAll("/+$", "");
        if (url.isEmpty() || url.contains("YOUR_SUBDOMAIN")) return null;
        return url;
    }

    /** Admin/moderator broadcast to the "notification" topic; url may be null/empty. */
    public static void sendBroadcast(String title, String message, String url, ResultCallback cb) {
        try {
            JSONObject body = new JSONObject();
            body.put("title", title == null ? "" : title);
            body.put("message", message == null ? "" : message);
            if (url != null && !url.trim().isEmpty()) {
                String u = url.trim();
                if (!u.matches("(?i)^https?://.+")) u = "https://" + u;
                body.put("url", u);
            }
            post("/notify", body.toString(), cb);
        } catch (Exception e) {
            postFailure(cb, e.getMessage());
        }
    }

    /** Signed-in user: push a new chat message (or @mention list) via the worker. */
    public static void notifyChatMessage(String senderName,
                                         String senderStudentId,
                                         String messageText,
                                         List<String> mentionStudentIds,
                                         ResultCallback cb) {
        try {
            JSONObject body = new JSONObject();
            body.put("senderName", senderName == null ? "" : senderName);
            body.put("senderStudentId", senderStudentId == null ? "" : senderStudentId);
            body.put("messageText", messageText == null ? "" : messageText);
            if (mentionStudentIds != null && !mentionStudentIds.isEmpty()) {
                JSONArray arr = new JSONArray();
                for (String id : mentionStudentIds) arr.put(id);
                body.put("mentions", arr);
            }
            post("/notify/chat", body.toString(), cb);
        } catch (Exception e) {
            postFailure(cb, e.getMessage());
        }
    }

    private static void post(String path, String json, ResultCallback cb) {
        final String base = baseUrl();
        if (base == null) {
            postFailure(cb, "Notification service is not configured.");
            return;
        }
        FirebaseUser user = FirebaseAuth.getInstance().getCurrentUser();
        if (user == null) {
            postFailure(cb, "Please sign in again.");
            return;
        }
        user.getIdToken(false)
                .addOnSuccessListener(result -> {
                    String token = result != null ? result.getToken() : null;
                    if (token == null || token.isEmpty()) {
                        postFailure(cb, "Unable to obtain authentication token.");
                        return;
                    }
                    execute(base + path, json, token, cb);
                })
                .addOnFailureListener(e -> postFailure(cb, "Auth token error: " + e.getMessage()));
    }

    private static void execute(String url, String json, String idToken, ResultCallback cb) {
        Request request = new Request.Builder()
                .url(url)
                .post(RequestBody.create(json, JSON))
                .header("Authorization", "Bearer " + idToken)
                .build();

        HTTP.newCall(request).enqueue(new okhttp3.Callback() {
            @Override
            public void onFailure(@NonNull Call call, @NonNull IOException e) {
                postFailure(cb, e.getMessage() != null ? e.getMessage() : "Network error");
            }

            @Override
            public void onResponse(@NonNull Call call, @NonNull Response response) {
                try (ResponseBody body = response.body()) {
                    String raw = body != null ? body.string() : "";
                    if (!response.isSuccessful()) {
                        String msg = "Send failed (" + response.code() + ")";
                        try {
                            JSONObject obj = new JSONObject(raw);
                            if (!obj.optString("error").isEmpty()) msg = obj.optString("error");
                        } catch (Exception ignored) {}
                        postFailure(cb, msg);
                        return;
                    }
                    MAIN.post(() -> { if (cb != null) cb.onSuccess(); });
                } catch (Exception e) {
                    postFailure(cb, "Send failed: " + e.getMessage());
                }
            }
        });
    }

    private static void postFailure(ResultCallback cb, String message) {
        MAIN.post(() -> { if (cb != null) cb.onFailure(message); });
    }
}
