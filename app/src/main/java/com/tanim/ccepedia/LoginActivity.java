package com.tanim.ccepedia;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.gms.auth.api.signin.GoogleSignIn;
import com.google.android.gms.auth.api.signin.GoogleSignInAccount;
import com.google.android.gms.auth.api.signin.GoogleSignInClient;
import com.google.android.gms.auth.api.signin.GoogleSignInOptions;
import com.google.android.gms.common.api.ApiException;
import com.google.android.gms.common.api.CommonStatusCodes;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.google.firebase.auth.AuthCredential;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.auth.GoogleAuthProvider;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.SetOptions;

import java.util.HashMap;
import java.util.Map;

public class LoginActivity extends AppCompatActivity {

    private TextInputEditText emailEditText;
    private TextInputLayout emailField;
    private TextInputEditText passwordText;
    private TextInputLayout passwordField;

    private Button loginButton, resetPasswordButton;
    private MaterialButton googleSignInButton;
    private TextView registerTextView, forgotPasswordTextView;
    private FirebaseAuth mAuth;
    private FirebaseFirestore db;

    private GoogleSignInClient googleSignInClient;
    private ActivityResultLauncher<Intent> googleSignInLauncher;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_login);
        applySpineStatusBar();

        mAuth = FirebaseAuth.getInstance();
        db = FirebaseFirestore.getInstance();

        emailField = findViewById(R.id.emailField);
        passwordField = findViewById(R.id.passwordField);

        emailEditText = findViewById(R.id.emailEditText);
        passwordText = findViewById(R.id.passwordText);

        loginButton = findViewById(R.id.loginButton);
        resetPasswordButton = findViewById(R.id.resetPasswordButton);
        googleSignInButton = findViewById(R.id.googleSignInButton);
        registerTextView = findViewById(R.id.registerTextView);
        forgotPasswordTextView = findViewById(R.id.forgotPasswordTextView);

        // Google Sign-In: request id token + email + profile so we can match the user
        // to their existing Firestore document (keyed by Firebase uid).
        GoogleSignInOptions gso = new GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
                .requestIdToken(getString(R.string.default_web_client_id))
                .requestEmail()
                .build();
        googleSignInClient = GoogleSignIn.getClient(this, gso);

        googleSignInLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    Intent data = result.getData();
                    if (data == null) {
                        googleSignInButton.setEnabled(true);
                        return;
                    }
                    try {
                        GoogleSignInAccount account = GoogleSignIn
                                .getSignedInAccountFromIntent(data)
                                .getResult(ApiException.class);
                        if (account != null && account.getIdToken() != null) {
                            firebaseAuthWithGoogle(account.getIdToken());
                        } else {
                            showAlert("Google Sign-In failed. Please try again.");
                            googleSignInButton.setEnabled(true);
                        }
                    } catch (ApiException e) {
                        googleSignInButton.setEnabled(true);
                        int statusCode = e.getStatusCode();
                        Log.e("GoogleSignIn", "ApiException status=" + statusCode, e);
                        // 12501 = SIGN_IN_CANCELLED (picker cancelled or nothing selected) — silent.
                        // Only alert for genuine failures.
                        if (statusCode != 12501 && statusCode != CommonStatusCodes.SUCCESS
                                && statusCode != CommonStatusCodes.NETWORK_ERROR) {
                            showAlert("Google Sign-In failed (code " + statusCode + "). Please try again.");
                        }
                    }
                });

        googleSignInButton.setOnClickListener(v -> {
            googleSignInButton.setEnabled(false);
            if (GoogleSignIn.getLastSignedInAccount(this) != null) {
                googleSignInClient.signOut().addOnCompleteListener(task ->
                        googleSignInLauncher.launch(googleSignInClient.getSignInIntent()));
            } else {
                googleSignInLauncher.launch(googleSignInClient.getSignInIntent());
            }
        });

        loginButton.setOnClickListener(v -> {
            String email = emailEditText.getText().toString().trim();
            String password = passwordText.getText().toString().trim();

            if (email.isEmpty() || password.isEmpty()) {
                showAlert("Please enter both email and password");
            } else {
                loginUser(email, password);
            }
        });

        registerTextView.setOnClickListener(v -> goToRegister());

        forgotPasswordTextView.setOnClickListener(v -> toggleLoginView());

        resetPasswordButton.setOnClickListener(v -> {
            String email = emailEditText.getText().toString().trim();
            if (email.isEmpty()) {
                showAlert("Please enter your email");
            } else {
                resetPassword(email);
            }
        });
    }

    private void firebaseAuthWithGoogle(String idToken) {
        AuthCredential credential = GoogleAuthProvider.getCredential(idToken, null);
        mAuth.signInWithCredential(credential)
                .addOnCompleteListener(this, task -> {
                    if (task.isSuccessful()) {
                        FirebaseUser user = mAuth.getCurrentUser();
                        if (user == null) {
                            showAlert("Google Sign-In failed. Please try again.");
                            googleSignInButton.setEnabled(true);
                            return;
                        }
                        AnalyticsHelper.logLogin("google");
                        db.collection("users").document(user.getUid()).get()
                                .addOnSuccessListener(this::handleGoogleUserDocument)
                                .addOnFailureListener(e -> {
                                    showAlert("Failed to fetch user data");
                                    googleSignInButton.setEnabled(true);
                                });
                    } else {
                        Log.e("GoogleSignIn", "Firebase signInWithCredential failed", task.getException());
                        showAlert("Google Sign-In failed. Please try again.");
                        googleSignInButton.setEnabled(true);
                    }
                });
    }

    /**
     * After Google auth: existing users log straight in. First-time Google users have
     * no Firestore doc yet, so send them to registration with their email/name
     * pre-filled to finish their profile (department, semester, student id, ...).
     */
    private void handleGoogleUserDocument(DocumentSnapshot snapshot) {
        if (snapshot.exists()) {
            handleUserDocument(snapshot);
            return;
        }
        FirebaseUser user = mAuth.getCurrentUser();
        Intent intent = new Intent(LoginActivity.this, RegisterActivity.class);
        if (user != null) {
            intent.putExtra(RegisterActivity.EXTRA_GOOGLE_EMAIL, user.getEmail());
            intent.putExtra(RegisterActivity.EXTRA_GOOGLE_NAME, user.getDisplayName());
        }
        startActivity(intent);
        finish();
    }

    private void updateLastLoggedIn() {
        if (mAuth.getCurrentUser() == null) {
            return;
        }

        String uid = mAuth.getCurrentUser().getUid();

        Map<String, Object> updateData = new HashMap<>();
        updateData.put("lastLoggedIn", FieldValue.serverTimestamp());
        updateData.put("appVersion", getInstalledVersion());

        db.collection("users")
                .document(uid)
                .set(updateData, SetOptions.merge())
                .addOnSuccessListener(aVoid -> {
                })
                .addOnFailureListener(e -> {
                });
    }

    /** Version name the user currently has installed (e.g. "4.0"), or "" if unavailable. */
    private String getInstalledVersion() {
        try {
            String version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            return version != null ? version : "";
        } catch (PackageManager.NameNotFoundException e) {
            return "";
        }
    }

    private void handleUserDocument(DocumentSnapshot snapshot) {
        if (snapshot.exists()) {
            UserData user = UserData.getInstance();
            user.setStudentId(snapshot.getString("id"));
            user.setName(snapshot.getString("name"));
            user.setEmail(snapshot.getString("email"));
            user.setGender(snapshot.getString("gender"));
            user.setPhone(snapshot.getString("phone"));
            user.setSemester(snapshot.getString("semester"));

            String role = snapshot.getString("role");
            if (role == null || role.isBlank()) {
                user.setRole("");
            } else {
                user.setRole(role);
            }

            Long viewCount = snapshot.getLong("viewCount");
            user.setViewCount(viewCount != null ? viewCount : 0);

            String departmentName = snapshot.getString("department");

            if (departmentName == null || departmentName.isEmpty()) {
                departmentName = "CCE";
            }

            user.setDepartmentName(departmentName);

            // Load profile image URL
            String photoUrl = snapshot.getString("photoUrl");
            if (photoUrl != null && !photoUrl.isEmpty()) {
                user.setPhotoUrl(photoUrl);
            }

            // Load profile link
            String profileLink = snapshot.getString("profileLink");
            if (profileLink != null && !profileLink.isEmpty()) {
                user.setProfileLink(profileLink);
            }

            updateLastLoggedIn();

            Intent intent = new Intent(LoginActivity.this, MainActivity.class);
            startActivity(intent);
            finish();
        } else {
            showAlert("User data not found, contact the developer");
            loginButton.setEnabled(true);
        }
    }

    private void loginUser(String email, String password) {
        loginButton.setEnabled(false);
        mAuth.signInWithEmailAndPassword(email, password)
                .addOnCompleteListener(this, task -> {
                    if (task.isSuccessful()) {
                        FirebaseUser user = mAuth.getCurrentUser();
                        if (user != null) {
                            if (user.isEmailVerified()) {
                                String uid = user.getUid();

                                AnalyticsHelper.logLogin("email");

                                db.collection("users")
                                        .document(uid)
                                        .get()
                                        .addOnSuccessListener(this::handleUserDocument)
                                        .addOnFailureListener(e -> {
                                            showAlert("Failed to fetch user data");
                                            loginButton.setEnabled(true);
                                        });

                            } else {
                                // Give the user a way out: resend the link, or sign out so they
                                // can register with a different address.
                                new AlertDialog.Builder(this)
                                        .setTitle("Email not verified")
                                        .setMessage("Please verify " + user.getEmail()
                                                + " before signing in. Check your inbox for the link we sent when you registered.")
                                        .setPositiveButton("Resend link", (d, w) -> {
                                            user.sendEmailVerification()
                                                    .addOnSuccessListener(aVoid ->
                                                            showAlert("Verification email sent. Check your inbox."))
                                                    .addOnFailureListener(e ->
                                                            showAlert("Failed to resend verification email. Please try again."))
                                                    .addOnCompleteListener(t -> loginButton.setEnabled(true));
                                        })
                                        .setNegativeButton("Cancel", (d, w) -> {
                                            mAuth.signOut();
                                            loginButton.setEnabled(true);
                                        })
                                        .setOnCancelListener(d -> loginButton.setEnabled(true))
                                        .show();
                            }
                        } else {
                            loginButton.setEnabled(true);
                        }
                    } else {
                        showAlert("Incorrect Email/Password");
                        loginButton.setEnabled(true);
                    }
                });
    }

    private void showAlert(String message) {
        new AlertDialog.Builder(this)
                .setTitle("Alert!")
                .setMessage(message)
                .setPositiveButton("OK", (dialog, which) -> dialog.dismiss())
                .show();
    }

    private void toggleLoginView() {
        if (resetPasswordButton.getVisibility() == View.VISIBLE) {
            showLoginView();
        } else {
            showResetPasswordView();
        }
    }

    private void showLoginView() {
        resetPasswordButton.setVisibility(View.GONE);
        loginButton.setVisibility(View.VISIBLE);

        emailField.setVisibility(View.VISIBLE);
        passwordField.setVisibility(View.VISIBLE);

        googleSignInButton.setVisibility(View.VISIBLE);

        registerTextView.setVisibility(View.VISIBLE);
        forgotPasswordTextView.setVisibility(View.VISIBLE);
        forgotPasswordTextView.setText("Forgot Password?");
    }

    private void showResetPasswordView() {
        passwordField.setVisibility(View.GONE);
        loginButton.setVisibility(View.GONE);
        googleSignInButton.setVisibility(View.GONE);

        resetPasswordButton.setVisibility(View.VISIBLE);

        registerTextView.setVisibility(View.GONE);

        emailField.setVisibility(View.VISIBLE);

        forgotPasswordTextView.setText("Go to Login");
    }

    private void resetPassword(String email) {
        if (email.isEmpty()) {
            showAlert("Please enter your email");
            return;
        }
        if (!android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            showAlert("Please enter a valid email address");
            return;
        }

        mAuth.sendPasswordResetEmail(email)
                .addOnCompleteListener(resetTask -> {
                    if (resetTask.isSuccessful()) {
                        showAlert("If this email is registered, a password reset link has been sent.");
                        showLoginView();
                    } else {
                        // Surface the real reason: malformed address, too many requests, or
                        // no network all look different to the user.
                        Exception ex = resetTask.getException();
                        String message;
                        if (ex instanceof com.google.firebase.auth.FirebaseAuthInvalidCredentialsException) {
                            message = "That email address looks invalid. Please check it and try again.";
                        } else {
                            message = "Could not send the reset email. Check your connection and try again.";
                        }
                        showAlert(message);
                    }
                });
    }

    private void goToRegister() {
        Intent intent = new Intent(LoginActivity.this, RegisterActivity.class);
        startActivity(intent);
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