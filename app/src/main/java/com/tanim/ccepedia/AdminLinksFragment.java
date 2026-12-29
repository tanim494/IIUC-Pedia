package com.tanim.ccepedia;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.AutoCompleteTextView;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.google.android.material.button.MaterialButton;
import com.google.firebase.firestore.CollectionReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestore;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * External link manager. Same shape as the Batch Link screen: one folded editor form above a
 * plain list; tap a row to load it into the form for Update or Delete.
 */
public class AdminLinksFragment extends Fragment {

    private AutoCompleteTextView spinnerDepartment;
    private EditText editTitle, editUrl;
    private MaterialButton btnAdd, btnUpdate, btnDelete;
    private ListView listViewLinks;
    private View rowToggleForm, formContainer;
    private TextView tvFormToggleLabel;
    private ImageView ivFormChevron;

    private FirebaseFirestore db;
    private DepartmentRepository departmentRepository;
    private final ArrayList<DriveLinkItem> driveLinks = new ArrayList<>();
    private ArrayAdapter<String> listAdapter;
    private List<String> departmentIdList = new ArrayList<>();
    private String selectedDocId = null;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater,
                             @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_admin_drive_links, container, false);

        spinnerDepartment = view.findViewById(R.id.spinnerDepartment);
        editTitle = view.findViewById(R.id.editTitle);
        editUrl = view.findViewById(R.id.editUrl);
        btnAdd = view.findViewById(R.id.btnAdd);
        btnUpdate = view.findViewById(R.id.btnUpdate);
        btnDelete = view.findViewById(R.id.btnDelete);
        listViewLinks = view.findViewById(R.id.listViewLinks);
        rowToggleForm = view.findViewById(R.id.rowToggleForm);
        formContainer = view.findViewById(R.id.formContainer);
        tvFormToggleLabel = view.findViewById(R.id.tvFormToggleLabel);
        ivFormChevron = view.findViewById(R.id.ivFormChevron);

        db = FirebaseFirestore.getInstance();
        departmentRepository = new DepartmentRepository();

        loadDepartmentSpinner();

        spinnerDepartment.setOnItemClickListener((parent, view1, position, id) -> loadLinks());

        btnAdd.setOnClickListener(v -> addLink());
        btnUpdate.setOnClickListener(v -> updateLink());
        btnDelete.setOnClickListener(v -> deleteLink());

        listViewLinks.setOnItemClickListener((parent, view1, position, id) -> {
            DriveLinkItem selected = driveLinks.get(position);
            selectedDocId = selected.getId();
            editTitle.setText(selected.getTitle());
            editUrl.setText(selected.getUrl());

            btnAdd.setVisibility(View.GONE);
            btnUpdate.setVisibility(View.VISIBLE);
            btnDelete.setVisibility(View.VISIBLE);
            setFormOpen(true);
        });

        if (rowToggleForm != null) {
            rowToggleForm.setOnClickListener(v ->
                    setFormOpen(formContainer == null || formContainer.getVisibility() != View.VISIBLE));
        }

        return view;
    }

    /** The editor form stays folded away so the existing link list fills the screen. */
    private void setFormOpen(boolean open) {
        if (formContainer == null) return;
        formContainer.setVisibility(open ? View.VISIBLE : View.GONE);
        if (ivFormChevron != null) {
            ivFormChevron.animate().rotation(open ? 270f : 90f).setDuration(160).start();
        }
        if (tvFormToggleLabel != null) {
            tvFormToggleLabel.setText(open ? R.string.admin_cancel_form : R.string.admin_add_link);
        }
    }

    private void loadDepartmentSpinner() {
        departmentRepository.fetchAllDepartmentIds()
                .addOnSuccessListener(ids -> {
                    departmentIdList = ids;
                    List<String> displayNames = ids.stream()
                            .map(id -> id.replace("dept_", "").toUpperCase())
                            .collect(Collectors.toList());

                    ArrayAdapter<String> adapter = new ArrayAdapter<>(
                            requireContext(),
                            R.layout.dropdown_item,
                            displayNames
                    );
                    spinnerDepartment.setAdapter(adapter);

                    if (displayNames.contains("CCE")) {
                        spinnerDepartment.setText("CCE", false);
                        loadLinks();
                    }
                })
                .addOnFailureListener(e -> {
                    Toast.makeText(getContext(), "Failed to load departments.", Toast.LENGTH_SHORT).show();
                });
    }

    private CollectionReference getCollectionRef() {
        String selectedDeptCode = spinnerDepartment.getText().toString().trim();

        if (selectedDeptCode.isEmpty()) {
            Toast.makeText(getContext(), "Please select a department.", Toast.LENGTH_SHORT).show();
            return null;
        }

        if (selectedDeptCode.equalsIgnoreCase("CCE")) {
            return db.collection("drive_links");
        }
        String deptDocumentId = "dept_" + selectedDeptCode.toLowerCase();
        return db.collection("departments")
                .document(deptDocumentId)
                .collection("drive_links");
    }

    private void loadLinks() {
        CollectionReference collectionRef = getCollectionRef();
        if (collectionRef == null) {
            driveLinks.clear();
            if (listAdapter != null) listAdapter.notifyDataSetChanged();
            return;
        }

        collectionRef
                .get()
                .addOnSuccessListener(queryDocumentSnapshots -> {
                    driveLinks.clear();
                    ArrayList<String> titles = new ArrayList<>();

                    for (DocumentSnapshot doc : queryDocumentSnapshots.getDocuments()) {
                        DriveLinkItem item = doc.toObject(DriveLinkItem.class);
                        if (item == null) continue;
                        item.setId(doc.getId());
                        driveLinks.add(item);
                        titles.add(item.getTitle());
                    }

                    listAdapter = new ArrayAdapter<>(getContext(),
                            android.R.layout.simple_list_item_1,
                            titles);
                    listViewLinks.setAdapter(listAdapter);

                    resetForm();
                })
                .addOnFailureListener(e -> Toast.makeText(getContext(), "Failed to load links.", Toast.LENGTH_SHORT).show());
    }

    private void addLink() {
        CollectionReference collectionRef = getCollectionRef();
        if (collectionRef == null) return;

        String title = editTitle.getText().toString().trim();
        String url = editUrl.getText().toString().trim();

        if (title.isEmpty() || url.isEmpty()) {
            Toast.makeText(getContext(), "Please fill title and url", Toast.LENGTH_SHORT).show();
            return;
        }

        Map<String, Object> data = new HashMap<>();
        data.put("title", title);
        data.put("url", url);

        collectionRef
                .add(data)
                .addOnSuccessListener(documentReference -> {
                    Toast.makeText(getContext(), "Link added", Toast.LENGTH_SHORT).show();
                    loadLinks();
                })
                .addOnFailureListener(e -> Toast.makeText(getContext(), "Failed to add link", Toast.LENGTH_SHORT).show());
    }

    private void updateLink() {
        if (selectedDocId == null) return;

        CollectionReference collectionRef = getCollectionRef();
        if (collectionRef == null) return;

        String title = editTitle.getText().toString().trim();
        String url = editUrl.getText().toString().trim();

        if (title.isEmpty() || url.isEmpty()) {
            Toast.makeText(getContext(), "Please fill title and url", Toast.LENGTH_SHORT).show();
            return;
        }

        Map<String, Object> data = new HashMap<>();
        data.put("title", title);
        data.put("url", url);

        collectionRef
                .document(selectedDocId)
                .set(data)
                .addOnSuccessListener(aVoid -> {
                    Toast.makeText(getContext(), "Link updated", Toast.LENGTH_SHORT).show();
                    loadLinks();
                })
                .addOnFailureListener(e -> Toast.makeText(getContext(), "Failed to update link", Toast.LENGTH_SHORT).show());
    }

    private void deleteLink() {
        if (selectedDocId == null) return;

        CollectionReference collectionRef = getCollectionRef();
        if (collectionRef == null) return;

        collectionRef
                .document(selectedDocId)
                .delete()
                .addOnSuccessListener(aVoid -> {
                    Toast.makeText(getContext(), "Link deleted", Toast.LENGTH_SHORT).show();
                    loadLinks();
                })
                .addOnFailureListener(e -> Toast.makeText(getContext(), "Failed to delete link", Toast.LENGTH_SHORT).show());
    }

    private void resetForm() {
        selectedDocId = null;
        editTitle.setText("");
        editUrl.setText("");
        btnAdd.setVisibility(View.VISIBLE);
        btnUpdate.setVisibility(View.GONE);
        btnDelete.setVisibility(View.GONE);
    }
}
