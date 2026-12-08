package com.tanim.ccepedia;

import android.util.Log;

import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.FirebaseFirestore;

public class ViewTracker {
    private static final String TAG = "ViewTracker";
    private static final FirebaseFirestore db = FirebaseFirestore.getInstance();
    private static final String USERS_COLLECTION = "users";

    /**
     * Preferred path: the file doc stores the uploader's auth uid ("uploaderUid"),
     * so the increment is a single direct document write. Call this when the uid is known.
     */
    public static void incrementUserViewCountByUid(String uploaderUid) {
        if (uploaderUid == null || uploaderUid.isEmpty()) {
            return;
        }
        db.collection(USERS_COLLECTION)
                .document(uploaderUid)
                .update("viewCount", FieldValue.increment(1))
                .addOnFailureListener(e -> Log.e(TAG, "Failed to increment view count", e));
    }

    /**
     * Legacy fallback for files uploaded before "uploaderUid" existed: looks the uploader
     * up by student id (a query + write per view). No-ops when the id is missing.
     */
    public static void incrementUserViewCount(String uploaderStudentId) {
        if (uploaderStudentId == null || uploaderStudentId.isEmpty()) {
            return;
        }

        db.collection(USERS_COLLECTION)
                .whereEqualTo("id", uploaderStudentId)
                .limit(1)
                .get()
                .addOnSuccessListener(queryDocumentSnapshots -> {
                    if (!queryDocumentSnapshots.isEmpty()) {
                        String docId = queryDocumentSnapshots.getDocuments().get(0).getId();

                        db.collection(USERS_COLLECTION)
                                .document(docId)
                                .update("viewCount", FieldValue.increment(1));
                    }
                })
                .addOnFailureListener(e -> {
                    Log.e(TAG, "Failed to find user to increment view count", e);
                });
    }
}
