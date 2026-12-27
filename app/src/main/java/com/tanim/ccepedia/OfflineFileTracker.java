package com.tanim.ccepedia;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Lightweight tracker for files the user has saved to their device for offline access.
 * Uses SharedPreferences (one key per storage path → "1" if downloaded).
 * No Firestore reads, no additional cost.
 */
public final class OfflineFileTracker {

    private static final String PREFS_NAME = "offline_files";
    private static final String KEY_PREFIX = "file_";

    private OfflineFileTracker() {}

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    /**
     * Mark a file as available offline using its B2 storage path as the key.
     */
    public static void markDownloaded(Context ctx, String storagePath) {
        if (storagePath == null || storagePath.isEmpty()) return;
        prefs(ctx).edit().putString(KEY_PREFIX + storagePath.hashCode(), "1").apply();
    }

    /**
     * Remove the offline marker (e.g. when the admin deletes the file).
     */
    public static void removeDownloaded(Context ctx, String storagePath) {
        if (storagePath == null || storagePath.isEmpty()) return;
        prefs(ctx).edit().remove(KEY_PREFIX + storagePath.hashCode()).apply();
    }

    /**
     * True when the file has been saved to the device.
     */
    public static boolean isDownloaded(Context ctx, String storagePath) {
        if (storagePath == null || storagePath.isEmpty()) return false;
        return prefs(ctx).contains(KEY_PREFIX + storagePath.hashCode());
    }

    /**
     * True when the file has been saved to the device.
     * Falls back to matching by display filename if no storage path is available.
     */
    public static boolean isDownloadedByName(Context ctx, String fileName) {
        if (fileName == null || fileName.isEmpty()) return false;
        // The storage path includes the department/semester/course prefix; the filename alone
        // is a weaker but still useful match for legacy files that have no path stored.
        return prefs(ctx).contains(KEY_PREFIX + fileName.hashCode());
    }

    /** Number of files saved for offline use. */
    public static int getDownloadedCount(Context ctx) {
        return prefs(ctx).getAll().size();
    }

    /** Clear all offline markers (e.g. after an app data reset). */
    public static void clearAll(Context ctx) {
        prefs(ctx).edit().clear().apply();
    }
}
