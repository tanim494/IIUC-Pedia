package com.tanim.ccepedia;

import android.app.AlertDialog;
import android.widget.EditText;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.FirebaseFirestore;

import java.util.HashMap;
import java.util.Map;

/** Shared "Apply to be Moderator" flow used from Profile and Developer screens. */
public final class ModeratorApplyHelper {

    public interface StatusCallback {
        /** @param status "pending" | "accepted" | "rejected", or null when no application exists. */
        void onStatus(@Nullable String status);
    }

    private ModeratorApplyHelper() {}

    @Nullable
    public static String currentUid() {
        return FirebaseAuth.getInstance().getCurrentUser() != null
                ? FirebaseAuth.getInstance().getCurrentUser().getUid()
                : null;
    }

    public static String capitalizeStatus(@Nullable String status) {
        if (status == null || status.isEmpty()) return "Pending";
        return Character.toUpperCase(status.charAt(0)) + status.substring(1);
    }

    /** Reads the caller's application status; calls back on the main thread. */
    public static void loadStatus(final StatusCallback callback) {
        String uid = currentUid();
        if (uid == null) {
            callback.onStatus(null);
            return;
        }
        FirebaseFirestore.getInstance()
                .collection("moderator_applications").document(uid)
                .get()
                .addOnSuccessListener(doc -> callback.onStatus(doc.exists() ? doc.getString("status") : null))
                .addOnFailureListener(e -> callback.onStatus(null));
    }

    /**
     * Opens the application dialog. If an application already exists and is not rejected, a
     * toast with its status is shown instead.
     */
    public static void openApplyFlow(final Fragment fragment) {
        final String uid = currentUid();
        if (uid == null || fragment.getContext() == null) return;

        FirebaseFirestore.getInstance()
                .collection("moderator_applications").document(uid)
                .get()
                .addOnSuccessListener(doc -> {
                    if (!fragment.isAdded()) return;
                    if (doc.exists()) {
                        String status = doc.getString("status");
                        if (status == null) status = "pending";
                        if (!"rejected".equalsIgnoreCase(status)) {
                            Toast.makeText(fragment.getContext(),
                                    fragment.getString(R.string.mod_app_already_submitted,
                                            capitalizeStatus(status)),
                                    Toast.LENGTH_SHORT).show();
                            return;
                        }
                    }
                    showApplyDialog(fragment, uid);
                })
                .addOnFailureListener(e -> showApplyDialog(fragment, uid));
    }

    private static void showApplyDialog(final Fragment fragment, final String uid) {
        if (!fragment.isAdded() || fragment.getContext() == null) return;

        EditText messageInput = new EditText(fragment.getContext());
        messageInput.setHint(R.string.mod_app_message_hint);
        messageInput.setMinLines(4);
        messageInput.setMaxLines(8);
        int pad = (int) (16 * fragment.getResources().getDisplayMetrics().density);
        messageInput.setPadding(pad, pad, pad, pad);

        new AlertDialog.Builder(fragment.getContext())
                .setTitle(R.string.mod_app_apply_title)
                .setMessage(R.string.mod_app_apply_sub)
                .setView(messageInput)
                .setPositiveButton(R.string.mod_app_submit, (dialog, which) -> {
                    String message = messageInput.getText().toString().trim();
                    submit(fragment, uid, message);
                })
                .setNegativeButton(R.string.mod_app_cancel, null)
                .show();
    }

    private static void submit(final Fragment fragment, String uid, String message) {
        UserData user = UserData.getInstance();
        Map<String, Object> data = new HashMap<>();
        data.put("applicantId", uid);
        data.put("applicantName", user.getName());
        data.put("studentId", user.getStudentId());
        data.put("department", user.getDepartmentName());
        data.put("semester", user.getSemester());
        data.put("message", message);
        data.put("status", "pending");
        data.put("submittedAt", FieldValue.serverTimestamp());

        FirebaseFirestore.getInstance()
                .collection("moderator_applications").document(uid)
                .set(data)
                .addOnSuccessListener(v -> {
                    if (!fragment.isAdded()) return;
                    Toast.makeText(fragment.getContext(), R.string.mod_app_applied, Toast.LENGTH_SHORT).show();
                })
                .addOnFailureListener(e -> {
                    if (!fragment.isAdded()) return;
                    Toast.makeText(fragment.getContext(),
                            "Failed to submit application: " + e.getMessage(),
                            Toast.LENGTH_SHORT).show();
                });
    }
}
