package com.tanim.ccepedia;

import android.content.Context;
import android.content.res.ColorStateList;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.core.widget.ImageViewCompat;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class ModeratorAppAdapter extends ListAdapter<ModeratorAppModel, ModeratorAppAdapter.AppViewHolder> {

    private static final SimpleDateFormat DATE_FORMAT =
            new SimpleDateFormat("dd MMM yyyy", Locale.getDefault());

    private static final DiffUtil.ItemCallback<ModeratorAppModel> DIFF = new DiffUtil.ItemCallback<ModeratorAppModel>() {
        @Override
        public boolean areItemsTheSame(@NonNull ModeratorAppModel a, @NonNull ModeratorAppModel b) {
            return a.getApplicantId() != null && a.getApplicantId().equals(b.getApplicantId());
        }

        @Override
        public boolean areContentsTheSame(@NonNull ModeratorAppModel a, @NonNull ModeratorAppModel b) {
            return eq(a.getStatus(), b.getStatus())
                    && eq(a.getMessage(), b.getMessage())
                    && eq(a.getApplicantName(), b.getApplicantName())
                    && eq(a.getStudentId(), b.getStudentId())
                    && eq(a.getSubmittedAt(), b.getSubmittedAt());
        }

        private boolean eq(Object a, Object b) {
            return a == null ? b == null : a.equals(b);
        }
    };

    public interface OnAppActionListener {
        void onAccepted(ModeratorAppModel app);
        void onRejected(ModeratorAppModel app);
    }

    private final Context context;
    private final OnAppActionListener listener;

    public ModeratorAppAdapter(Context context, OnAppActionListener listener) {
        super(DIFF);
        this.context = context;
        this.listener = listener;
    }

    @NonNull
    @Override
    public AppViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(context).inflate(R.layout.item_moderator_app, parent, false);
        return new AppViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull AppViewHolder holder, int position) {
        ModeratorAppModel app = getItem(position);

        holder.tvName.setText(app.getApplicantName());
        holder.tvMeta.setText(formatMeta(app));
        String message = app.getMessage();
        if (message == null || message.trim().isEmpty()) {
            holder.tvMessage.setVisibility(View.GONE);
        } else {
            holder.tvMessage.setVisibility(View.VISIBLE);
            holder.tvMessage.setText(message);
        }

        Date submittedAt = app.getSubmittedAt();
        if (submittedAt != null) {
            String formatted;
            synchronized (DATE_FORMAT) {
                formatted = DATE_FORMAT.format(submittedAt);
            }
            holder.tvSubmittedAt.setText(context.getString(R.string.mod_app_submitted_at, formatted));
        } else {
            holder.tvSubmittedAt.setText("");
        }

        String status = app.getStatus();
        if (status == null) status = "pending";

        if ("accepted".equals(status)) {
            applyStatus(holder, R.string.mod_app_accepted,
                    R.color.accent_resources, R.color.accent_resources_soft);
            holder.modActionRow.setVisibility(View.GONE);
        } else if ("rejected".equals(status)) {
            applyStatus(holder, R.string.mod_app_rejected,
                    R.color.Red, R.color.RedLight);
            holder.modActionRow.setVisibility(View.GONE);
        } else {
            applyStatus(holder, R.string.mod_app_pending,
                    R.color.orange, R.color.orange_soft);
            holder.modActionRow.setVisibility(View.VISIBLE);
            holder.btnAccept.setOnClickListener(v -> {
                if (listener != null) listener.onAccepted(app);
            });
            holder.btnReject.setOnClickListener(v -> {
                if (listener != null) listener.onRejected(app);
            });
        }
    }

    private void applyStatus(AppViewHolder holder, int labelRes, int textColorRes, int bgColorRes) {
        holder.tvStatus.setText(labelRes);
        holder.tvStatus.setTextColor(ContextCompat.getColor(context, textColorRes));
        holder.tvStatus.setBackgroundTintList(
                ColorStateList.valueOf(ContextCompat.getColor(context, bgColorRes)));
    }

    private String formatMeta(ModeratorAppModel app) {
        StringBuilder sb = new StringBuilder();
        if (app.getStudentId() != null && !app.getStudentId().isEmpty()) sb.append(app.getStudentId());
        if (app.getDepartment() != null && !app.getDepartment().isEmpty()) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(app.getDepartment());
        }
        if (app.getSemester() != null && !app.getSemester().isEmpty()) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append("Sem ").append(app.getSemester());
        }
        return sb.toString();
    }

    public static class AppViewHolder extends RecyclerView.ViewHolder {
        TextView tvName, tvMeta, tvMessage, tvSubmittedAt, tvStatus;
        View modActionRow;
        Button btnAccept, btnReject;

        public AppViewHolder(@NonNull View itemView) {
            super(itemView);
            tvName = itemView.findViewById(R.id.tvModApplicantName);
            tvMeta = itemView.findViewById(R.id.tvModApplicantMeta);
            tvMessage = itemView.findViewById(R.id.tvModMessage);
            tvSubmittedAt = itemView.findViewById(R.id.tvModSubmittedAt);
            tvStatus = itemView.findViewById(R.id.tvModStatus);
            modActionRow = itemView.findViewById(R.id.modActionRow);
            btnAccept = itemView.findViewById(R.id.btnModAccept);
            btnReject = itemView.findViewById(R.id.btnModReject);
        }
    }
}
