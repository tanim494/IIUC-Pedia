package com.tanim.ccepedia;

import android.app.AlertDialog;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.Query;
import com.google.firebase.firestore.QuerySnapshot;

import java.util.ArrayList;
import java.util.List;

public class AdminModeratorAppsFragment extends Fragment {

    private RecyclerView recyclerModApps;
    private ModeratorAppAdapter adapter;
    private View emptyState;
    private TextView tvModAppCount;
    private FirebaseFirestore db;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater,
                             @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {

        View view = inflater.inflate(R.layout.fragment_admin_moderator_apps, container, false);

        db = FirebaseFirestore.getInstance();
        recyclerModApps = view.findViewById(R.id.recyclerModApps);
        emptyState = view.findViewById(R.id.modEmptyState);
        tvModAppCount = view.findViewById(R.id.tvModAppCount);

        recyclerModApps.setLayoutManager(new LinearLayoutManager(getContext()));
        adapter = new ModeratorAppAdapter(getContext(), new ModeratorAppAdapter.OnAppActionListener() {
            @Override
            public void onAccepted(ModeratorAppModel app) {
                confirmAccept(app);
            }

            @Override
            public void onRejected(ModeratorAppModel app) {
                confirmReject(app);
            }
        });
        recyclerModApps.setAdapter(adapter);

        loadApplications();
        return view;
    }

    private void loadApplications() {
        db.collection("moderator_applications")
                .orderBy("submittedAt", Query.Direction.DESCENDING)
                .addSnapshotListener((value, error) -> {
                    if (!isAdded()) return;
                    if (error != null) {
                        Toast.makeText(getContext(),
                                "Error loading applications: " + error.getMessage(),
                                Toast.LENGTH_SHORT).show();
                        return;
                    }
                    submit(value);
                });
    }

    private void submit(@Nullable QuerySnapshot value) {
        List<ModeratorAppModel> items = new ArrayList<>();
        if (value != null) {
            for (DocumentSnapshot doc : value.getDocuments()) {
                ModeratorAppModel model = doc.toObject(ModeratorAppModel.class);
                if (model == null) continue;
                if (model.getApplicantId() == null) model.setApplicantId(doc.getId());
                items.add(model);
            }
        }

        adapter.submitList(items);
        tvModAppCount.setText(getResources().getQuantityString(
                R.plurals.mod_app_count, items.size(), items.size()));

        boolean empty = items.isEmpty();
        emptyState.setVisibility(empty ? View.VISIBLE : View.GONE);
        recyclerModApps.setVisibility(empty ? View.GONE : View.VISIBLE);
    }

    private void confirmAccept(ModeratorAppModel app) {
        new AlertDialog.Builder(requireContext())
                .setTitle(R.string.mod_app_accept_title)
                .setMessage(getString(R.string.mod_app_accept_confirm, app.getApplicantName()))
                .setPositiveButton(R.string.mod_app_accept, (d, w) -> acceptApplication(app))
                .setNegativeButton(R.string.mod_app_cancel, null)
                .show();
    }

    private void confirmReject(ModeratorAppModel app) {
        new AlertDialog.Builder(requireContext())
                .setTitle(R.string.mod_app_reject_title)
                .setMessage(getString(R.string.mod_app_reject_confirm, app.getApplicantName()))
                .setPositiveButton(R.string.mod_app_reject, (d, w) -> rejectApplication(app))
                .setNegativeButton(R.string.mod_app_cancel, null)
                .show();
    }

    private void acceptApplication(ModeratorAppModel app) {
        String uid = app.getApplicantId();
        // Promote the user first so the application status only flips once role is in place.
        db.collection("users").document(uid)
                .update("role", "moderator")
                .addOnSuccessListener(unused -> {
                    db.collection("moderator_applications").document(uid)
                            .update("status", "accepted")
                            .addOnSuccessListener(v -> {
                                if (isAdded()) {
                                    Toast.makeText(getContext(),
                                            R.string.mod_app_accept_done, Toast.LENGTH_SHORT).show();
                                }
                            })
                            .addOnFailureListener(e -> {
                                if (isAdded()) {
                                    Toast.makeText(getContext(),
                                            "Failed to update application: " + e.getMessage(),
                                            Toast.LENGTH_SHORT).show();
                                }
                            });
                })
                .addOnFailureListener(e -> {
                    if (isAdded()) {
                        Toast.makeText(getContext(),
                                "Failed to update user role: " + e.getMessage(),
                                Toast.LENGTH_SHORT).show();
                    }
                });
    }

    private void rejectApplication(ModeratorAppModel app) {
        db.collection("moderator_applications").document(app.getApplicantId())
                .update("status", "rejected")
                .addOnSuccessListener(v -> {
                    if (isAdded()) {
                        Toast.makeText(getContext(),
                                R.string.mod_app_reject_done, Toast.LENGTH_SHORT).show();
                    }
                })
                .addOnFailureListener(e -> {
                    if (isAdded()) {
                        Toast.makeText(getContext(),
                                "Failed to reject application: " + e.getMessage(),
                                Toast.LENGTH_SHORT).show();
                    }
                });
    }
}
