package com.tanim.ccepedia;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.AutoCompleteTextView;
import androidx.appcompat.widget.SearchView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.QueryDocumentSnapshot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

public class AdminUserListFragment extends Fragment {

    private AutoCompleteTextView spinnerGender, spinnerSemester, spinnerRole, spinnerDepartment;
    private SearchView searchView;
    private RecyclerView recyclerViewUsers;
    private UserListAdapter userAdapter;
    private final List<UserListModel> allUsers = new ArrayList<>();
    private TextView tvUserCount;
    private TextView tvFilterSummary;

    // Filtering moved off the main thread and off every keystroke: typing only schedules one
    // pass 180ms after the last character, and that pass runs on a worker thread. A generation
    // counter makes sure a slow pass can never overwrite a newer result.
    private static final long SEARCH_DEBOUNCE_MS = 180L;
    private final Handler searchHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService searchExecutor = Executors.newSingleThreadExecutor();
    private int searchGeneration = 0;
    private Runnable pendingSearch;

    private FirebaseFirestore db;
    private DepartmentRepository departmentRepository;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater,
                             @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {

        View view = inflater.inflate(R.layout.fragment_user_list, container, false);

        db = FirebaseFirestore.getInstance();
        departmentRepository = new DepartmentRepository();

        spinnerGender = view.findViewById(R.id.spinnerGender);
        spinnerSemester = view.findViewById(R.id.spinnerSemester);
        spinnerRole = view.findViewById(R.id.spinnerRole);
        spinnerDepartment = view.findViewById(R.id.spinnerDepartment);
        searchView = view.findViewById(R.id.searchView);
        tvUserCount = view.findViewById(R.id.tvUserCount);
        tvFilterSummary = view.findViewById(R.id.tvFilterSummary);
        recyclerViewUsers = view.findViewById(R.id.recyclerViewUsers);

        // Keep the (permanently expanded) search box from stealing focus on entry — otherwise
        // it pops the keyboard, and the first Back press only dismisses that instead of leaving.
        searchView.clearFocus();

        userAdapter = new UserListAdapter(getContext());

        recyclerViewUsers.setLayoutManager(new LinearLayoutManager(getContext()));
        recyclerViewUsers.setAdapter(userAdapter);

        setupSpinners();
        setupFilterToggle(view);

        loadUsers(null, null, null, null);

        searchView.setOnQueryTextListener(new SearchView.OnQueryTextListener() {
            @Override
            public boolean onQueryTextSubmit(String query) {
                filterBySearch(query);
                return false;
            }

            @Override
            public boolean onQueryTextChange(String newText) {
                scheduleSearch(newText);
                return false;
            }
        });

        return view;
    }

    /** Filters start folded so the list owns the screen; the summary line says what is active. */
    private void setupFilterToggle(View root) {
        View toggle = root.findViewById(R.id.rowToggleFilters);
        View container = root.findViewById(R.id.filterContainer);
        View chevron = root.findViewById(R.id.ivFilterChevron);
        if (toggle == null || container == null) return;

        toggle.setOnClickListener(v -> {
            boolean opening = container.getVisibility() != View.VISIBLE;
            container.setVisibility(opening ? View.VISIBLE : View.GONE);
            if (chevron != null) {
                chevron.animate()
                        .rotation(opening ? 270f : 90f)
                        .setDuration(160)
                        .start();
            }
        });
    }

    /** Names the active filters in the folded row, so the list's scope is never a guess. */
    private void updateFilterSummary() {
        if (tvFilterSummary == null) return;
        List<String> active = new ArrayList<>();
        addActiveFilter(active, spinnerDepartment);
        addActiveFilter(active, spinnerSemester);
        addActiveFilter(active, spinnerGender);
        addActiveFilter(active, spinnerRole);
        tvFilterSummary.setText(active.isEmpty()
                ? getString(R.string.users_filters_none)
                : android.text.TextUtils.join(" · ", active));
    }

    private void addActiveFilter(List<String> active, AutoCompleteTextView spinner) {
        if (spinner == null) return;
        String value = spinner.getText() == null ? "" : spinner.getText().toString().trim();
        if (!value.isEmpty() && !"All".equalsIgnoreCase(value)) active.add(value);
    }

    private void setupSpinners() {
        int itemLayout = android.R.layout.simple_spinner_dropdown_item;

        String[] genders = {"All", "male", "female"};
        ArrayAdapter<String> genderAdapter = new ArrayAdapter<>(getContext(), itemLayout, genders);
        spinnerGender.setAdapter(genderAdapter);

        String[] semesters = new String[10];
        semesters[0] = "All";
        for (int i = 1; i <= 8; i++) {
            semesters[i] = String.valueOf(i);
        }
        semesters[9] = "Outgoing";

        ArrayAdapter<String> semesterAdapter = new ArrayAdapter<>(getContext(), itemLayout, semesters);
        spinnerSemester.setAdapter(semesterAdapter);

        String[] roles = {"All", "admin", "moderator", "user"};
        ArrayAdapter<String> roleAdapter = new ArrayAdapter<>(getContext(), itemLayout, roles);
        spinnerRole.setAdapter(roleAdapter);

        loadDepartmentOptions(itemLayout);

        AdapterView.OnItemClickListener filterListener = (parent, view1, position, id1) -> applyFiltersAndSearch();

        spinnerGender.setOnItemClickListener(filterListener);
        spinnerSemester.setOnItemClickListener(filterListener);
        spinnerRole.setOnItemClickListener(filterListener);
        spinnerDepartment.setOnItemClickListener(filterListener);
    }

    private void loadDepartmentOptions(int itemLayout) {
        departmentRepository.fetchAllDepartmentIds()
                .addOnSuccessListener(ids -> {
                    List<String> deptCodes = ids.stream()
                            .map(id -> id.replace("dept_", "").toUpperCase())
                            .collect(Collectors.toList());

                    deptCodes.add(0, "All");

                    ArrayAdapter<String> departmentAdapter = new ArrayAdapter<>(getContext(), itemLayout, deptCodes);
                    spinnerDepartment.setAdapter(departmentAdapter);
                })
                .addOnFailureListener(e -> {
                    Toast.makeText(getContext(), "Error loading department filters.", Toast.LENGTH_SHORT).show();
                    ArrayAdapter<String> fallbackAdapter = new ArrayAdapter<>(getContext(), itemLayout, new String[]{"All"});
                    spinnerDepartment.setAdapter(fallbackAdapter);
                });
    }

    private void applyFiltersAndSearch() {
        String gender = spinnerGender.getText().toString().trim();
        if ("All".equals(gender) || gender.isEmpty()) gender = null;

        String semester = spinnerSemester.getText().toString().trim();
        if ("All".equals(semester) || semester.isEmpty()) semester = null;

        String role = spinnerRole.getText().toString().trim();
        if ("All".equals(role) || role.isEmpty()) role = null;

        String departmentFilter = spinnerDepartment.getText().toString().trim();
        if ("All".equals(departmentFilter) || departmentFilter.isEmpty()) departmentFilter = null;

        loadUsers(gender, semester, role, departmentFilter);
        updateFilterSummary();

        filterBySearch(searchView.getQuery().toString());
    }

    private void loadUsers(String genderFilter, String semesterFilter, String roleFilter, String departmentFilter) {

        db.collection("users")
                .get()
                .addOnSuccessListener(queryDocumentSnapshots -> {

                    List<UserListModel> fetchedUsers = new ArrayList<>();

                    for (QueryDocumentSnapshot doc : queryDocumentSnapshots) {
                        UserListModel user = doc.toObject(UserListModel.class);
                        fetchedUsers.add(user);
                    }

                    Collections.sort(fetchedUsers, (u1, u2) -> {
                        if (u1.getLastLoggedIn() == null && u2.getLastLoggedIn() == null) return 0;
                        if (u1.getLastLoggedIn() == null) return 1;
                        if (u2.getLastLoggedIn() == null) return -1;
                        return u2.getLastLoggedIn().compareTo(u1.getLastLoggedIn());
                    });

                    allUsers.clear();

                    for (UserListModel user : fetchedUsers) {
                        boolean genderMatch = (genderFilter == null || (user.getGender() != null && user.getGender().equalsIgnoreCase(genderFilter)));

                        boolean semesterMatch = (semesterFilter == null || (user.getSemester() != null && user.getSemester().equalsIgnoreCase(semesterFilter)));

                        boolean roleMatch;
                        if (roleFilter == null) {
                            roleMatch = true;
                        } else if (roleFilter.equals("user")) {
                            roleMatch = (user.getRole() == null || user.getRole().isEmpty() || user.getRole().equalsIgnoreCase("user"));
                        } else {
                            roleMatch = roleFilter.equalsIgnoreCase(user.getRole());
                        }

                        boolean departmentMatch = (departmentFilter == null ||
                                (user.getDepartmentName() != null && user.getDepartmentName().equalsIgnoreCase(departmentFilter)));


                        if (genderMatch && semesterMatch && roleMatch && departmentMatch) {
                            allUsers.add(user);
                        }
                    }

                    submitFiltered(allUsers);
                });
    }

    /** Schedules one filter pass shortly after the user stops typing. */
    private void scheduleSearch(String query) {
        if (searchHandler == null) return;
        if (pendingSearch != null) searchHandler.removeCallbacks(pendingSearch);
        final String text = query == null ? "" : query;
        pendingSearch = () -> runSearch(text);
        searchHandler.postDelayed(pendingSearch, SEARCH_DEBOUNCE_MS);
    }

    /** Filters off the main thread, then hands the result to DiffUtil on the main thread. */
    private void runSearch(String query) {
        final String needle = query.trim().toLowerCase();
        final int generation = ++searchGeneration;
        final List<UserListModel> snapshot = new ArrayList<>(allUsers);

        if (searchExecutor == null || searchExecutor.isShutdown()) return;
        searchExecutor.execute(() -> {
            List<UserListModel> matches;
            if (needle.isEmpty()) {
                matches = snapshot;
            } else {
                matches = new ArrayList<>();
                for (UserListModel user : snapshot) {
                    String name = user.getName();
                    String id = user.getStudentId();
                    if ((name != null && name.toLowerCase().contains(needle))
                            || (id != null && id.toLowerCase().contains(needle))) {
                        matches.add(user);
                    }
                }
            }
            final List<UserListModel> result = matches;
            searchHandler.post(() -> {
                if (generation != searchGeneration || !isAdded()) return;
                submitFiltered(result);
            });
        });
    }

    /** Immediate filter, used by the spinner filters that already wait for a tap. */
    private void filterBySearch(String query) {
        scheduleSearch(query);
    }

    private void submitFiltered(List<UserListModel> items) {
        userAdapter.submitList(new ArrayList<>(items));
        updateUserCount(items.size());
    }

    private void updateUserCount() {
        updateUserCount(userAdapter.getItemCount());
    }

    private void updateUserCount(int count) {
        if (tvUserCount == null) return;
        tvUserCount.setText(getResources().getQuantityString(R.plurals.admin_user_count, count, count));
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        if (pendingSearch != null) searchHandler.removeCallbacks(pendingSearch);
        searchHandler.removeCallbacksAndMessages(null);
        searchExecutor.shutdownNow();
        tvUserCount = null;
    }
}
