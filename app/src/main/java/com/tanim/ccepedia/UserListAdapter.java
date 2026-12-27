package com.tanim.ccepedia;

import android.app.AlertDialog;
import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.google.firebase.firestore.FirebaseFirestore;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class UserListAdapter extends ListAdapter<UserListModel, UserListAdapter.UserViewHolder> {

    private final Context context;

    /** One formatter for the whole list; allocating per row was part of the search jank. */
    private static final SimpleDateFormat LAST_SEEN_FORMAT =
            new SimpleDateFormat("MMM dd, hh:mm a", Locale.getDefault());

    /**
     * Two users are the same row when their identity fields match, and the same content when
     * every visible field matches. Filtering and refreshes then only rebind the rows that
     * actually changed instead of the whole visible window.
     */
    private static final DiffUtil.ItemCallback<UserListModel> DIFF = new DiffUtil.ItemCallback<UserListModel>() {
        @Override
        public boolean areItemsTheSame(@NonNull UserListModel a, @NonNull UserListModel b) {
            String idA = a.getStudentId() != null ? a.getStudentId() : a.getEmail();
            String idB = b.getStudentId() != null ? b.getStudentId() : b.getEmail();
            return idA != null && idA.equals(idB);
        }

        @Override
        public boolean areContentsTheSame(@NonNull UserListModel a, @NonNull UserListModel b) {
            return eq(a.getName(), b.getName())
                    && eq(a.getStudentId(), b.getStudentId())
                    && eq(a.getEmail(), b.getEmail())
                    && eq(a.getPhone(), b.getPhone())
                    && eq(a.getSemester(), b.getSemester())
                    && eq(a.getGender(), b.getGender())
                    && eq(a.getRole(), b.getRole())
                    && eq(a.getDepartmentName(), b.getDepartmentName())
                    && eq(a.getPhotoUrl(), b.getPhotoUrl())
                    && eq(a.getAppVersion(), b.getAppVersion())
                    && (a.getLastLoggedIn() == null ? b.getLastLoggedIn() == null
                        : b.getLastLoggedIn() != null && a.getLastLoggedIn().getTime() == b.getLastLoggedIn().getTime());
        }

        private boolean eq(String a, String b) {
            return a == null ? b == null : a.equals(b);
        }
    };

    public UserListAdapter(Context context) {
        super(DIFF);
        this.context = context;
    }

    @NonNull
    @Override
    public UserViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(context).inflate(R.layout.item_user_list, parent, false);
        return new UserViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull UserViewHolder holder, int position) {
        UserListModel user = getItem(position);

        // Show the uploader's profile photo when one is set; otherwise fall back to the placeholder
        // glyph beneath. Clearing on the empty branch resets recycled rows so a prior row's photo
        // doesn't linger.
        String photoUrl = user.getPhotoUrl();
        if (photoUrl != null && !photoUrl.isEmpty()) {
            holder.imgProfile.setVisibility(View.VISIBLE);
            Glide.with(context)
                    .load(photoUrl)
                    .circleCrop()
                    .into(holder.imgProfile);
        } else {
            Glide.with(context).clear(holder.imgProfile);
            holder.imgProfile.setImageDrawable(null);
            holder.imgProfile.setVisibility(View.GONE);
        }

        holder.tvName.setText(user.getName());
        holder.tvStudentId.setText(user.getStudentId() + " | " + user.getEmail());
        holder.tvEmail.setText(user.getEmail());
        holder.tvPhone.setText(user.getPhone());
        holder.tvSemester.setText(user.getSemester());
        holder.tvGender.setText((user.getGender() != null ? user.getGender() : "N/A"));

        String role = user.getRole();
        if (role == null || role.isEmpty()) {
            role = "user";
        }
        holder.tvRole.setText(role.toUpperCase(Locale.ROOT));

        String dept = user.getDepartmentName();
        if (dept == null || dept.isEmpty()) {
            dept = "N/A";
            holder.tvUserDepartment.setTextColor(ContextCompat.getColor(context, android.R.color.darker_gray));
        } else {
            holder.tvUserDepartment.setTextColor(ContextCompat.getColor(context, R.color.textSecondary));
        }
        holder.tvUserDepartment.setText(dept);

        Date lastLoggedIn = user.getLastLoggedIn();
        if (lastLoggedIn != null) {
            String formattedDate;
            synchronized (LAST_SEEN_FORMAT) {
                formattedDate = LAST_SEEN_FORMAT.format(lastLoggedIn);
            }
            holder.tvLastLoggedIn.setText("Last Seen: " + formattedDate);
        } else {
            holder.tvLastLoggedIn.setText("Last Seen: Unavailable");
        }

        String appVersion = user.getAppVersion();
        if (appVersion != null && !appVersion.isEmpty()) {
            holder.tvAppVersion.setText("V: " + appVersion);
            holder.tvAppVersion.setVisibility(View.VISIBLE);
        } else {
            holder.tvAppVersion.setVisibility(View.GONE);
        }

        holder.itemView.setOnClickListener(v -> showRoleChangeDialog(user));
    }

    private void showRoleChangeDialog(UserListModel user) {
        String[] roles = {"admin", "moderator", "user"};

        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle("Change Role for " + user.getName());

        builder.setSingleChoiceItems(roles, getRolePosition(user.getRole(), roles), (dialog, which) -> {

            String selectedRole = roles[which].equals("user") ? null : roles[which];

            FirebaseFirestore.getInstance()
                    .collection("users")
                    .whereEqualTo("id", user.getStudentId())
                    .get()
                    .addOnSuccessListener(queryDocumentSnapshots -> {
                        if (!queryDocumentSnapshots.isEmpty()) {
                            String docId = queryDocumentSnapshots.getDocuments().get(0).getId();

                            FirebaseFirestore.getInstance()
                                    .collection("users")
                                    .document(docId)
                                    .update("role", selectedRole)
                                    .addOnSuccessListener(unused -> {
                                        int index = indexOf(user);
                                        user.setRole(selectedRole);
                                        if (index >= 0) notifyItemChanged(index);
                                    })
                                    .addOnFailureListener(e -> {
                                    });
                        } else {
                        }
                    })
                    .addOnFailureListener(e -> {
                    });
            dialog.dismiss();
        });
        builder.setNegativeButton("Cancel", null);
        builder.show();
    }

    /** Index of a user in the current list, or -1 when it was filtered out meanwhile. */
    private int indexOf(UserListModel user) {
        for (int i = 0; i < getItemCount(); i++) {
            if (DIFF.areItemsTheSame(getItem(i), user)) return i;
        }
        return -1;
    }

    private int getRolePosition(String role, String[] roles) {
        if (role == null) return 2;
        for (int i = 0; i < roles.length; i++) {
            if (roles[i].equalsIgnoreCase(role)) return i;
        }
        return 2;
    }

    public static class UserViewHolder extends RecyclerView.ViewHolder {
        TextView tvName, tvStudentId, tvEmail, tvPhone, tvSemester, tvGender, tvRole, tvUserDepartment, tvLastLoggedIn, tvAppVersion;
        ImageView imgProfile;

        public UserViewHolder(@NonNull View itemView) {
            super(itemView);
            tvName = itemView.findViewById(R.id.tvName);
            tvStudentId = itemView.findViewById(R.id.tvStudentId);
            tvEmail = itemView.findViewById(R.id.tvEmail);
            tvPhone = itemView.findViewById(R.id.tvPhone);
            tvSemester = itemView.findViewById(R.id.tvSemester);
            tvGender = itemView.findViewById(R.id.tvGender);
            tvRole = itemView.findViewById(R.id.tvRole);
            tvUserDepartment = itemView.findViewById(R.id.tvUserDepartment);
            tvLastLoggedIn = itemView.findViewById(R.id.tvLastLoggedIn);
            tvAppVersion = itemView.findViewById(R.id.tvAppVersion);
            imgProfile = itemView.findViewById(R.id.imgProfile);
        }
    }
}