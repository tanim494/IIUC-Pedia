package com.tanim.ccepedia;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

public class FileAdapter extends RecyclerView.Adapter<FileAdapter.FileViewHolder> {

    /** Sort mode for the file list. */
    public enum SortMode { NEWEST_FIRST, ALPHABETICAL }

    private final List<FileItem> displayList;
    private final List<FileItem> fullList;
    private final OnItemClickListener listener;
    private SortMode sortMode = SortMode.NEWEST_FIRST;
    private String lastQuery = "";   // retained so a sort change keeps the active search
    private boolean showSavedOnly = false;
    private Context contextForFilter; // set lazily on first bind; used by saved-only filtering

    public interface OnItemClickListener {
        void onItemClick(FileItem item);
        void onDeleteClick(FileItem item);
    }

    public FileAdapter(List<FileItem> initialFiles, OnItemClickListener listener) {
        this.fullList = new ArrayList<>(initialFiles);
        this.displayList = new ArrayList<>(initialFiles);
        this.listener = listener;
    }

    public void updateData(List<FileItem> newFiles) {
        this.fullList.clear();
        this.fullList.addAll(newFiles);
        sortFullList();
        filterList("");
    }

    /** Re-sorts the backing list and refreshes the view, preserving the current search query. */
    public void setSortMode(SortMode mode) {
        if (this.sortMode == mode) return;
        this.sortMode = mode;
        sortFullList();
        filterList(lastQuery);   // displayList is rebuilt from the freshly sorted fullList (notifies)
    }

    public SortMode getSortMode() {
        return sortMode;
    }

    private void setLastQuery(String query) {
        this.lastQuery = query == null ? "" : query;
    }

    /** Shows only files that have been saved to the device for offline access. */
    public void setShowSavedOnly(Context ctx, boolean savedOnly) {
        this.showSavedOnly = savedOnly;
        filterList(lastQuery);
    }

    public boolean isShowSavedOnly() {
        return showSavedOnly;
    }

    private void sortFullList() {
        if (sortMode == SortMode.NEWEST_FIRST) {
            // Newest first; files without a timestamp (legacy) sink to the bottom, name-ordered.
            fullList.sort((a, b) -> {
                if (a.getUploadedAt() != b.getUploadedAt()) {
                    return Long.compare(b.getUploadedAt(), a.getUploadedAt());
                }
                return a.getFileName().compareToIgnoreCase(b.getFileName());
            });
        } else {
            fullList.sort((a, b) -> a.getFileName().compareToIgnoreCase(b.getFileName()));
        }
    }

    public void filterList(String query) {
        if (query == null) query = "";
        setLastQuery(query);
        displayList.clear();
        for (FileItem item : fullList) {
            // Offline-only filter: keep only files saved to the device.
            if (showSavedOnly && contextForFilter != null) {
                boolean isSaved = OfflineFileTracker.isDownloaded(contextForFilter, item.getFileName())
                        || OfflineFileTracker.isDownloadedByName(contextForFilter, item.getFileName());
                if (!isSaved) continue;
            }
            // Text search filter.
            if (!query.isEmpty()) {
                String lowerCaseQuery = query.toLowerCase();
                boolean nameMatch = item.getFileName() != null
                        && item.getFileName().toLowerCase().contains(lowerCaseQuery);
                boolean uploaderMatch = item.getUploader() != null
                        && item.getUploader().toLowerCase().contains(lowerCaseQuery);
                if (!nameMatch && !uploaderMatch) {
                    continue;
                }
            }
            displayList.add(item);
        }
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public FileViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_file, parent, false);
        // Cache context lazily on first creation so filterList can use it for saved-only checks.
        if (this.contextForFilter == null) {
            this.contextForFilter = view.getContext().getApplicationContext();
        }
        return new FileViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull FileViewHolder holder, int position) {
        FileItem item = displayList.get(position);
        holder.tvFileName.setText(item.getFileName());

        String uploaderText = item.getUploader() != null && !item.getUploader().isEmpty()
                ? "Contributed by " + item.getUploader()
                : "Public Resource";
        String meta = formatMeta(item);
        if (!meta.isEmpty()) {
            uploaderText += "  •  " + meta;
        }
        holder.tvUploader.setText(uploaderText);

        // Delete button visibility logic
        String userRole = UserData.getInstance().getRole();
        String currentUserId = UserData.getInstance().getStudentId();

        boolean canDelete = false;
        if ("admin".equalsIgnoreCase(userRole)) {
            canDelete = true;
        } else if ("moderator".equalsIgnoreCase(userRole)) {
            if (currentUserId != null && item.getUploaderStudentId() != null &&
                    currentUserId.equalsIgnoreCase(item.getUploaderStudentId())) {
                canDelete = true;
            }
        }

        holder.btnDelete.setVisibility(canDelete ? View.VISIBLE : View.GONE);

        // Offline/saved badge — shown when this file has been downloaded to the device.
        boolean isSaved = OfflineFileTracker.isDownloaded(holder.itemView.getContext(), item.getFileName())
                || OfflineFileTracker.isDownloadedByName(holder.itemView.getContext(), item.getFileName());
        holder.ivOfflineBadge.setVisibility(isSaved ? View.VISIBLE : View.GONE);

        holder.itemView.setOnClickListener(v -> listener.onItemClick(item));
        holder.btnDelete.setOnClickListener(v -> listener.onDeleteClick(item));
    }

    @Override
    public int getItemCount() {
        return displayList.size();
    }

    /** "12 Mar 2026 • 2.4 MB", with whichever part is available. Empty when neither is. */
    private String formatMeta(FileItem item) {
        String date = "";
        if (item.getUploadedAt() > 0) {
            date = new java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.getDefault())
                    .format(new java.util.Date(item.getUploadedAt()));
        }
        String size = "";
        if (item.getFileSize() > 0) {
            size = formatFileSize(item.getFileSize());
        }
        if (!date.isEmpty() && !size.isEmpty()) {
            return date + " • " + size;
        }
        return date.isEmpty() ? size : date;
    }

    private String formatFileSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(java.util.Locale.US, "%.1f KB", bytes / 1024.0);
        return String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
    }

    public static class FileViewHolder extends RecyclerView.ViewHolder {
        TextView tvFileName;
        TextView tvUploader;
        ImageView ivFileIcon;
        ImageButton btnDelete;
        View ivOfflineBadge;

        public FileViewHolder(@NonNull View itemView) {
            super(itemView);
            tvFileName = itemView.findViewById(R.id.tv_file_name);
            tvUploader = itemView.findViewById(R.id.tv_uploader);
            ivFileIcon = itemView.findViewById(R.id.iv_file_icon);
            btnDelete = itemView.findViewById(R.id.btn_delete);
            ivOfflineBadge = itemView.findViewById(R.id.iv_offline_badge);
        }
    }
}