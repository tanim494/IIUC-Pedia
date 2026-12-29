package com.tanim.ccepedia;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Patterns;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseAuthUserCollisionException;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.FirebaseFirestore;

import android.widget.AutoCompleteTextView;
import java.util.List;
import java.util.ArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class RegisterActivity extends AppCompatActivity {

    /** Extras for the "finish your profile after Google Sign-In" flow. */
    public static final String EXTRA_GOOGLE_EMAIL = "google_email";
    public static final String EXTRA_GOOGLE_NAME = "google_name";

    private TextInputEditText nameEditText, idEditText, phoneEditText, emailEditText, passwordEditText;
    private AutoCompleteTextView genderAutoComplete, semesterAutoComplete;
    private AutoCompleteTextView departmentAutoComplete;
    private Button registerButton;
    private FirebaseAuth mAuth;
    private FirebaseFirestore db;
    private DepartmentRepository departmentRepository;
    private List<String> departmentIdList = new ArrayList<>();

    /** True when the user came from Google Sign-In (they're already authenticated). */
    private boolean isGoogleFlow;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_register);
        applySpineStatusBar();

        mAuth = FirebaseAuth.getInstance();
        db = FirebaseFirestore.getInstance();
        departmentRepository = new DepartmentRepository();

        nameEditText = findViewById(R.id.nameEditText);
        idEditText = findViewById(R.id.idEditText);
        phoneEditText = findViewById(R.id.phoneEditText);
        emailEditText = findViewById(R.id.emailEditText);
        passwordEditText = findViewById(R.id.passwordEditText);

        genderAutoComplete = findViewById(R.id.genderSpinner);
        semesterAutoComplete = findViewById(R.id.semesterSpinner);
        departmentAutoComplete = findViewById(R.id.departmentSpinner);

        registerButton = findViewById(R.id.registerButton);

        // Pre-fill from the Google Sign-In flow (first-time Google user finishing their profile).
        Intent intent = getIntent();
        String googleEmail = intent != null ? intent.getStringExtra(EXTRA_GOOGLE_EMAIL) : null;
        String googleName = intent != null ? intent.getStringExtra(EXTRA_GOOGLE_NAME) : null;

        isGoogleFlow = googleEmail != null;
        if (googleEmail != null) {
            emailEditText.setText(googleEmail);
            emailEditText.setEnabled(false); // identity locked to the Google account
            // Google users are already authenticated — hide the password field.
            TextInputLayout passwordLayout = findViewById(R.id.passwordField);
            if (passwordLayout != null) {
                passwordLayout.setVisibility(View.GONE);
            }
            // Google flow reads as onboarding ("Finish your profile"), not a fresh sign-up.
            TextView title = findViewById(R.id.titleTextView);
            TextView subtitle = findViewById(R.id.subtitleTextView);
            if (title != null) title.setText(R.string.register_google_title);
            if (subtitle != null) subtitle.setText(R.string.register_google_subtitle);
            registerButton.setText(R.string.continue_action);
        }
        if (googleName != null) {
            nameEditText.setText(googleName);
        }

        String[] semesters = new String[10];
        semesters[0] = "Select Semester";
        for (int i = 1; i <= 8; i++) {
            semesters[i] = String.valueOf(i);
        }
        semesters[9] = "Outgoing";

        ArrayAdapter<String> semesterAdapter = new ArrayAdapter<>(this, R.layout.dropdown_item, semesters);
        semesterAutoComplete.setAdapter(semesterAdapter);

        String[] genders = {"Select Gender", "Male", "Female"};
        ArrayAdapter<String> genderAdapter = new ArrayAdapter<>(this, R.layout.dropdown_item, genders);
        genderAutoComplete.setAdapter(genderAdapter);

        loadDepartmentSpinner();

        registerButton.setOnClickListener(v -> registerUser());
    }

    private void loadDepartmentSpinner() {
        departmentRepository.fetchAllDepartmentIds()
                .addOnSuccessListener(ids -> {
                    departmentIdList.add("Select Department");
                    departmentIdList.addAll(ids);

                    ArrayAdapter<String> adapter = new ArrayAdapter<>(
                            this,
                            R.layout.dropdown_item,
                            departmentIdList
                    );
                    departmentAutoComplete.setAdapter(adapter);

                    departmentAutoComplete.setText("Select Department", false);
                })
                .addOnFailureListener(e -> {
                    showAlert("Error loading departments. Check network.");
                    registerButton.setEnabled(false);
                });
    }

    private boolean isValidStudentId(String id) {
        if (id == null) return false;
        String idPattern = "^[a-zA-Z]{1,3}[0-9]{5,8}$";
        Pattern pattern = Pattern.compile(idPattern);
        Matcher matcher = pattern.matcher(id);
        return matcher.matches();
    }

    private void registerUser() {
        final String name = nameEditText.getText().toString().trim();
        final String rawId = idEditText.getText().toString().trim();
        final String phone = phoneEditText.getText().toString().trim();
        final String email = emailEditText.getText().toString().trim();
        final String password = passwordEditText.getText() != null
                ? passwordEditText.getText().toString().trim() : "";

        final String gender = genderAutoComplete.getText().toString();
        final String semester = semesterAutoComplete.getText().toString();
        final String departmentId = departmentAutoComplete.getText().toString();


        if (name.isEmpty() || rawId.isEmpty() || email.isEmpty()) {
            showAlert("Please fill in all required fields");
            return;
        }

        String sanitizedId = rawId.replaceAll("[^a-zA-Z0-9]", "");

        if (!isValidStudentId(sanitizedId)) {
            showAlert("Invalid Student ID. Insert your correct student ID (e.g., E221013 or C221013).");
            return;
        }

        final String finalId = sanitizedId.toUpperCase();

        if (!Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            showAlert("Invalid email format");
            return;
        }

        // Skip password check for Google Sign-In users (they're already authenticated).
        if (!isGoogleFlow && !isStrongPassword(password)) {
            showAlert("Password must be at least 6 characters long.");
            return;
        }

        if (gender.equals("Select Gender") || gender.isEmpty()
                || semester.equals("Select Semester") || semester.isEmpty()
                || departmentId.equals("Select Department") || departmentId.isEmpty()) {
            showAlert("Please select Gender, Semester, and Department.");
            return;
        }

        String tempDeptCode = departmentId.replace("Select Department", "").trim();
        final String finalDeptCode;

        if (!tempDeptCode.isEmpty()) {
            finalDeptCode = tempDeptCode.replace("dept_", "").toUpperCase();
        } else {
            showAlert("Please select a valid Department.");
            return;
        }

        registerButton.setEnabled(false);

        if (isGoogleFlow) {
            // User is already authenticated via Google — skip createUserWithEmailAndPassword.
            saveUserToFirestore(null, name, finalId, phone, email, gender, semester, finalDeptCode, "google");
        } else {
            mAuth.createUserWithEmailAndPassword(email, password)
                    .addOnCompleteListener(this, authTask -> {
                        if (authTask.isSuccessful()) {
                            FirebaseUser user = mAuth.getCurrentUser();
                            if (user == null) {
                                showAlert("Registration failed. Please try again.");
                                registerButton.setEnabled(true);
                                return;
                            }
                            user.sendEmailVerification()
                                    .addOnCompleteListener(emailTask -> {
                                        if (emailTask.isSuccessful()) {
                                            saveUserToFirestore(user.getUid(), name, finalId, phone, email, gender, semester, finalDeptCode, "email");
                                        } else {
                                            // Account exists but no verification email was sent — sign them out
                                            // so they are not stuck unable to re-register or log in.
                                            mAuth.signOut();
                                            Exception ex = emailTask.getException();
                                            String detail = ex != null ? ex.getMessage() : "";
                                            showAlert("Verification email failed to send. " + detail
                                                    + " Please try logging in to receive a new verification link.");
                                            registerButton.setEnabled(true);
                                        }
                                    });
                        } else {
                            Exception ex = authTask.getException();
                            if (ex instanceof FirebaseAuthUserCollisionException) {
                                showAlert("Email already in use");
                            } else {
                                showAlert(ex != null ? ex.getMessage() : "Registration failed. Please try again.");
                            }
                            registerButton.setEnabled(true);
                        }
                    });
        }
    }

    /**
     * Saves the user profile to Firestore and navigates to MainActivity.
     *
     * @param uid        Firebase uid (null for Google Sign-In → use current user).
     * @param authMethod "email" or "google" for analytics.
     */
    private void saveUserToFirestore(String uid, String name, String id, String phone,
                                     String email, String gender, String semester,
                                     String department, String authMethod) {
        FirebaseUser currentUser = mAuth.getCurrentUser();
        String userId = uid != null ? uid : (currentUser != null ? currentUser.getUid() : null);

        if (userId == null) {
            showAlert("Session expired. Please sign in again.");
            registerButton.setEnabled(true);
            goToLogin();
            return;
        }

        User newUser = new User(name, id, phone, email, gender, semester, department);
        db.collection("users").document(userId).set(newUser)
                .addOnSuccessListener(aVoid -> {
                    AnalyticsHelper.logSignUp(authMethod);

                    if ("google".equals(authMethod)) {
                        // Google users go straight to MainActivity — no email verification needed.
                        Intent intent = new Intent(RegisterActivity.this, MainActivity.class);
                        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                        startActivity(intent);
                        finish();
                    } else {
                        showAlert("Registration successful. Please verify your email.");
                        mAuth.signOut();
                        new Handler(Looper.getMainLooper()).postDelayed(this::finish, 1500);
                    }
                })
                .addOnFailureListener(e -> {
                    showAlert("Error saving user data: " + e.getMessage());
                    registerButton.setEnabled(true);
                });
    }

    private void goToLogin() {
        Intent intent = new Intent(this, LoginActivity.class);
        startActivity(intent);
        finish();
    }

    private boolean isStrongPassword(String password) {
        return password.length() >= 6;
    }

    private void showAlert(String message) {
        new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("Alert!")
                .setMessage(message)
                .setPositiveButton("OK", (dialog, which) -> dialog.dismiss())
                .show();
    }

    public static class User {
        private String name;
        private String id;
        private String phone;
        private String email;
        private String gender;
        private String semester;
        private String department;

        public User() {
        }

        public User(String name, String id, String phone, String email, String gender, String semester, String department) {
            this.name = name;
            this.id = id;
            this.phone = phone;
            this.email = email;
            this.gender = gender;
            this.semester = semester;
            this.department = department;
        }

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }

        public String getId() { return id; }
        public void setId(String id) { this.id = id; }

        public String getPhone() { return phone; }
        public void setPhone(String phone) { this.phone = phone; }

        public String getEmail() { return email; }
        public void setEmail(String email) { this.email = email; }

        public String getGender() { return gender; }
        public void setGender(String gender) { this.gender = gender; }

        public String getSemester() { return semester; }
        public void setSemester(String semester) { this.semester = semester; }


        public String getDepartment() { return department; }
        public void setDepartment(String department) { this.department = department; }

    }

    /**
     * Paints the status bar area to match the catalogue spine band: on Android 15+ the system
     * ignores setStatusBarColor under edge-to-edge, so the band itself is padded down by the
     * status bar height and draws behind it instead.
     */
    private void applySpineStatusBar() {
        // Edge-to-edge is enforced on Android 15+; older versions keep the fitted window.
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(
                getWindow(), android.os.Build.VERSION.SDK_INT < 35);
        androidx.core.view.WindowInsetsControllerCompat controller =
                androidx.core.view.WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        controller.setAppearanceLightStatusBars(false);
        if (android.os.Build.VERSION.SDK_INT < 35) {
            getWindow().setStatusBarColor(androidx.core.content.ContextCompat.getColor(this, R.color.header_band));
        }

        if (android.os.Build.VERSION.SDK_INT < 35) return;
        View headerBand = findViewById(R.id.headerBand);
        if (headerBand == null) return;
        final int baseTop = headerBand.getPaddingTop();
        final int baseBottom = headerBand.getPaddingBottom();
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(headerBand, (v, insets) -> {
            androidx.core.graphics.Insets bars = insets.getInsets(
                    androidx.core.view.WindowInsetsCompat.Type.systemBars());
            androidx.core.graphics.Insets ime = insets.getInsets(
                    androidx.core.view.WindowInsetsCompat.Type.ime());
            // Extra breathing room under the clock: the band content was sitting right against the bar.
            int breathing = Math.round(14 * getResources().getDisplayMetrics().density);
            v.setPadding(v.getPaddingLeft(), baseTop + bars.top + breathing, v.getPaddingRight(), baseBottom);
            View scroll = findViewById(R.id.authScroll);
            if (scroll != null) scroll.setPadding(0, 0, 0, Math.max(bars.bottom, ime.bottom));
            return insets;
        });
    }
}