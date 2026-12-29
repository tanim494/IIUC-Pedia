package com.tanim.ccepedia;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;

import androidx.core.app.ActivityCompat;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

import androidx.annotation.NonNull;

import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.messaging.FirebaseMessagingService;
import com.google.firebase.messaging.RemoteMessage;

import java.util.Map;

public class MyFirebaseMessagingService extends FirebaseMessagingService {

    private final String CHANNEL_ID = "ccepedia_channel";

    private static final String TAG = "IIUCPediaFCM";

    @Override
    public void onNewToken(@NonNull String token) {
        super.onNewToken(token);
        // Keep the stored token fresh so @mention pushes keep reaching this device.
        FirebaseUser user = FirebaseAuth.getInstance().getCurrentUser();
        if (user == null) return;
        FirebaseFirestore.getInstance().collection("users").document(user.getUid())
                .update("fcmToken", token)
                .addOnFailureListener(e -> {});
    }

    @Override
    public void onMessageReceived(RemoteMessage remoteMessage) {
        super.onMessageReceived(remoteMessage);

        String title = null;
        String message = null;
        String url = null;

        Map<String, String> data = remoteMessage.getData();
        if (remoteMessage.getNotification() != null) {
            title = remoteMessage.getNotification().getTitle();
            message = remoteMessage.getNotification().getBody();
        }

        if (data != null && "chat_mention".equals(data.get("source"))) {
            // Targeted mention push: sent only to the mentioned user's device token.
            String senderUid = data.get("senderUid");
            String senderName = data.get("senderName");
            String body = data.get("body");

            String myUid = FirebaseAuth.getInstance().getUid();
            if (myUid != null && myUid.equals(senderUid)) return;   // never alert on my own message
            if (CommunityActivity.isChatVisible()) return;          // reading chat already

            String mentionTitle = getString(R.string.notify_mention_title,
                    senderName != null ? senderName : "Someone");
            showNotification(mentionTitle, body != null ? body : "", null, true);
            return;
        }

        if (data != null && "chat_message".equals(data.get("source"))) {
            // Data-only chat message broadcast (no mentions on the message): decide here.
            String senderUid = data.get("senderUid");
            String senderName = data.get("senderName");
            String body = data.get("body");

            String myUid = FirebaseAuth.getInstance().getUid();
            if (myUid != null && myUid.equals(senderUid)) return;             // not my own message
            if (CommunityActivity.isChatVisible()) return;                    // reading chat already

            String chatTitle = senderName != null ? senderName : getString(R.string.app_name);
            showNotification(chatTitle, body != null ? body : "", null, true);
            return;
        }

        if (data != null && "admin_broadcast".equals(data.get("source"))) {
            // Admin push: the app builds the notification, and the tap goes to the URL when one
            // is set, otherwise to the app.
            String bTitle = data.get("title");
            String bBody = data.get("body");
            String bUrl = data.get("url");
            showNotification(
                    bTitle != null ? bTitle : "IIUC Pedia",
                    bBody != null ? bBody : "You have a new notification!",
                    (bUrl != null && !bUrl.isEmpty()) ? bUrl : null,
                    false);
            return;
        }

        if (data != null && data.containsKey("url")) {
            url = data.get("url");
        }

        showNotification(title != null ? title : "IIUC Pedia",
                message != null ? message : "You have a new notification!", url, false);
    }

    private void showNotification(String title, String message, String url, boolean openChat) {
        createNotificationChannel();

        Intent intent;
        if (openChat) {
            intent = new Intent(this, CommunityActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        } else if (url != null) {
            intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
        } else {
            intent = new Intent(this, MainActivity.class);
        }

        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }

        PendingIntent pendingIntent = PendingIntent.getActivity(
                this,
                0,
                intent,
                flags
        );

        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_name)
                .setLargeIcon(BitmapFactory.decodeResource(getResources(), R.mipmap.ic_launcher))
                .setContentTitle(title)
                .setContentText(message)
                .setColor(Color.parseColor("#6200EE"))
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .setPriority(NotificationCompat.PRIORITY_HIGH);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ActivityCompat.checkSelfPermission(this, android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return;
        }

        NotificationManagerCompat.from(this).notify((int) System.currentTimeMillis(), builder.build());
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            CharSequence name = "IIUC Pedia Channel";
            String description = "IIUC Pedia Notifications";
            int importance = NotificationManager.IMPORTANCE_HIGH;
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID, name, importance);
            channel.setDescription(description);

            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) {
                manager.createNotificationChannel(channel);
            }
        }
    }
}
