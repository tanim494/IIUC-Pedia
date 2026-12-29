package com.tanim.ccepedia;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

/** Compact list of a contributor's uploaded files, shown in the profile viewer sheet. */
public class FileItemAdapterViewer extends ListAdapter<FileItem, FileItemAdapterViewer.FileItemViewHolder> {

    public interface OnFileClickListener {
        void onFileClick(FileItem item);
    }

    private static final DiffUtil.ItemCallback<FileItem> DIFF = new DiffUtil.ItemCallback<FileItem>() {
        @Override
        public boolean areItemsTheSame(@NonNull FileItem a, @NonNull FileItem b) {
            return a.getId() != null ? a.getId().equals(b.getId()) : a.getFileName().equals(b.getFileName());
        }

        @Override
        public boolean areContentsTheSame(@NonNull FileItem a, @NonNull FileItem b) {
            return a.getFileName().equals(b.getFileName());
        }
    };

    private final OnFileClickListener listener;

    public FileItemAdapterViewer(OnFileClickListener listener) {
        super(DIFF);
        this.listener = listener;
    }

    @NonNull
    @Override
    public FileItemViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_file, parent, false);
        return new FileItemViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull FileItemViewHolder holder, int position) {
        FileItem item = getItem(position);
        holder.tvFileName.setText(item.getFileName());
        holder.tvUploader.setText(item.getUploaderStudentId());
        holder.itemView.setOnClickListener(v -> {
            if (listener != null) listener.onFileClick(item);
        });
    }

    public static class FileItemViewHolder extends RecyclerView.ViewHolder {
        final TextView tvFileName, tvUploader;

        public FileItemViewHolder(@NonNull View itemView) {
            super(itemView);
            tvFileName = itemView.findViewById(R.id.tv_file_name);
            tvUploader = itemView.findViewById(R.id.tv_uploader);
            // This list is read-only: hide the delete affordance and offline badge.
            View del = itemView.findViewById(R.id.btn_delete);
            if (del != null) del.setVisibility(View.GONE);
            View offline = itemView.findViewById(R.id.iv_offline_badge);
            if (offline != null) offline.setVisibility(View.GONE);
        }
    }
}
