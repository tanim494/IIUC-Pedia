package com.tanim.ccepedia;

import android.os.Bundle;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.provider.MediaStore;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.Toast;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import androidx.appcompat.widget.SearchView;
import android.view.Menu;
import android.view.MenuItem;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.annotation.NonNull;

import com.google.android.material.card.MaterialCardView;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.firebase.firestore.CollectionReference;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.Query;
import com.google.firebase.firestore.QuerySnapshot;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FieldValue;
import com.tanim.ccepedia.CommunityChatAdapter.MessageInteractionListener;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Locale;
import java.util.HashMap;
import java.util.Map;

public class CommunityActivity extends AppCompatActivity implements MessageInteractionListener {
    private static final String TAG = "CommunityActivity";

    // On-device read tracking, shared with HomeFragment's unread badge.
    public static final String PREFS_COMMUNITY = "community_prefs";
    public static String lastSeenKey(String studentId) {
        return "last_seen_ts_" + studentId;
    }

    private static final int MAX_MENTION_SUGGESTIONS = 6;

    private FirebaseFirestore db;
    private CollectionReference chatRef;

    private RecyclerView recyclerView;
    private CommunityChatAdapter chatAdapter;
    private final List<CommunityMessage> messageList = new ArrayList<>();
    // What the adapter actually shows. Normally the same as messageList; while a search is
    // active it holds only the matching messages, so the chat visibly filters like WhatsApp.
    private final List<CommunityMessage> displayedMessages = new ArrayList<>();
    private LinearLayoutManager layoutManager;

    private EditText messageEditText;
    private FloatingActionButton sendButton;

    // Device attachments: image (cropped before upload) or PDF, stored on the same B2 bucket
    // as the rest of the app's files and linked to the message via CommunityShare fields.
    private View attachButton;
    private Uri pendingCropInput;
    private Uri pendingCropOutput;
    private ActivityResultLauncher<Intent> imagePickerLauncher;
    private ActivityResultLauncher<Intent> pdfPickerLauncher;
    private ActivityResultLauncher<Intent> cropLauncher;

    // Reply composition — non-null while the user is composing a reply to a specific message.
    private CommunityMessage replyingTo;
    private View replyPreviewContainer;
    private TextView replyPreviewName;
    private TextView replyPreviewSnippet;
    private ImageView replyPreviewClose;

    // @mention autocomplete
    private MaterialCardView mentionCard;
    private RecyclerView mentionRecyclerView;
    private MentionSuggestionAdapter mentionAdapter;
    private final List<UserListModel> mentionSuggestions = new ArrayList<>();
    private List<UserListModel> directoryCache = null;   // lazily loaded on first '@'
    private boolean directoryLoading = false;
    private boolean isInsertingMention = false;          // guards the TextWatcher during programmatic insert
    // Display name -> student ID for mentions picked this session; reconciled against the text at send.
    private final LinkedHashMap<String, String> pendingMentions = new LinkedHashMap<>();

    /** True while the chat screen is in the foreground, so push arrives silently if already here. */
    private static volatile boolean chatVisible = false;

    public static boolean isChatVisible() { return chatVisible; }

    private final String currentUserEmail = UserData.getInstance().getEmail();
    private final String currentStudentId = UserData.getInstance().getStudentId();
    private final String currentUserName = UserData.getInstance().getName();
    private final String currentUserDepartment = UserData.getInstance().getDepartmentName();

    private boolean isLoading = false;
    private boolean moreMessagesAvailable = true;
    private DocumentSnapshot oldestMessageSnapshot = null;
    // Messages pulled in by pagination. The realtime listener only ever returns the newest 50,
    // so on each snapshot we re-prepend these — otherwise one new message would collapse the
    // chat back to 50 and throw away everything the user scrolled up to read.
    private final List<CommunityMessage> olderMessagesCache = new ArrayList<>();

    // Live search over what is already loaded. No Firestore reads: it only filters messageList,
    // so it costs nothing at class scale.
    private SearchView chatSearchView;
    private String activeSearchQuery = "";
    private TextView tvSearchEmpty;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_community);

        Toolbar toolbar = findViewById(R.id.toolbar_community);
        setSupportActionBar(toolbar);

        if (getSupportActionBar() != null) {
            getSupportActionBar().setTitle("Community Chat");
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setDisplayShowHomeEnabled(true);
        }
        toolbar.setNavigationOnClickListener(v -> finish());

        recyclerView = findViewById(R.id.communityChatRecyclerView);
        messageEditText = findViewById(R.id.communityMessageEditText);
        sendButton = findViewById(R.id.communitySendButton);
        tvSearchEmpty = findViewById(R.id.tvSearchEmpty);

        replyPreviewContainer = findViewById(R.id.replyPreviewContainer);
        replyPreviewName = findViewById(R.id.replyPreviewName);
        replyPreviewSnippet = findViewById(R.id.replyPreviewSnippet);
        replyPreviewClose = findViewById(R.id.replyPreviewClose);
        replyPreviewClose.setOnClickListener(v -> cancelReply());

        layoutManager = new LinearLayoutManager(this);
        layoutManager.setStackFromEnd(true);
        recyclerView.setLayoutManager(layoutManager);

        chatAdapter = new CommunityChatAdapter(displayedMessages, currentStudentId, this);
        recyclerView.setAdapter(chatAdapter);
        attachSwipeToReply();

        db = FirebaseFirestore.getInstance();
        chatRef = db.collection("community_messages");

        setupMentionAutocomplete();

        attachButton = findViewById(R.id.communityAttachButton);
        attachButton.setOnClickListener(v -> showAttachmentChooser());
        registerAttachmentLaunchers();
        sendButton.setOnClickListener(v -> sendMessage());
        messageEditText.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendMessage();
                return true;
            }
            return false;
        });

        recyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                super.onScrolled(recyclerView, dx, dy);

                // Older messages load as the user approaches the top (2 items of headroom), so
                // history appears before they hit the hard edge. dy < 0 = scrolling upward.
                int firstVisible = layoutManager.findFirstVisibleItemPosition();
                if (dy < 0 && firstVisible != RecyclerView.NO_POSITION && firstVisible <= 1) {
                    if (!isLoading && moreMessagesAvailable) {
                        loadMoreMessages();
                    }
                }
            }
        });

        loadMessages();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_community_search, menu);
        MenuItem item = menu.findItem(R.id.action_search_chat);
        if (item != null) {
            chatSearchView = (SearchView) item.getActionView();
            if (chatSearchView != null) {
                chatSearchView.setQueryHint(getString(R.string.community_search_hint));
                chatSearchView.setOnQueryTextListener(new SearchView.OnQueryTextListener() {
                    @Override
                    public boolean onQueryTextSubmit(String query) {
                        applySearchFilter(query);
                        chatSearchView.clearFocus();
                        return true;
                    }

                    @Override
                    public boolean onQueryTextChange(String newText) {
                        // Filter as you type, like WhatsApp: the chat shows only matches until
                        // the query is cleared or the search is closed.
                        applySearchFilter(newText);
                        return true;
                    }
                });
                chatSearchView.setOnCloseListener(() -> {
                    applySearchFilter("");
                    return false;
                });
            }
        }
        return true;
    }

    /**
     * Filters the loaded history by message text, attachment title and sender name,
     * case-insensitive. Empty query restores the full chat. Like WhatsApp, the list itself is
     * replaced by the matches and the counter rides in the search box.
     */
    private void applySearchFilter(String rawQuery) {
        String query = rawQuery == null ? "" : rawQuery.trim().toLowerCase(Locale.getDefault());
        activeSearchQuery = query;
        submitDisplayedMessages(messageList, false);

        if (tvSearchEmpty != null) {
            if (query.isEmpty()) {
                tvSearchEmpty.setVisibility(View.GONE);
            } else if (displayedMessages.isEmpty()) {
                tvSearchEmpty.setVisibility(View.VISIBLE);
                tvSearchEmpty.setText(getString(R.string.community_search_empty, query));
            } else {
                tvSearchEmpty.setVisibility(View.VISIBLE);
                tvSearchEmpty.setText(getResources().getQuantityString(
                        R.plurals.community_search_count, displayedMessages.size(), displayedMessages.size()));
            }
        }
    }

    /** Case-insensitive match across the fields a reader would search by. */
    private boolean matchesSearch(CommunityMessage message, String query) {
        if (message == null) return false;
        String text = message.getMessageText();
        if (text != null && text.toLowerCase(Locale.getDefault()).contains(query)) return true;
        String title = message.getAttachmentTitle();
        if (title != null && title.toLowerCase(Locale.getDefault()).contains(query)) return true;
        String name = message.getUserName();
        return name != null && name.toLowerCase(Locale.getDefault()).contains(query);
    }

    /**
     * Single entry point for what the chat shows. Keeps messageList as the canonical loaded set
     * (used by pagination, dedupe and reply lookup) and derives the displayed list from it.
     */
    private void submitDisplayedMessages(List<CommunityMessage> canonical, boolean scrollToEnd) {
        if (canonical != messageList) {
            messageList.clear();
            messageList.addAll(canonical);
        }

        List<CommunityMessage> next = new ArrayList<>();
        if (activeSearchQuery.isEmpty()) {
            next.addAll(messageList);
        } else {
            for (CommunityMessage m : messageList) {
                if (matchesSearch(m, activeSearchQuery)) next.add(m);
            }
        }

        boolean wasAtBottom = isNearBottom();
        chatAdapter.submitMessages(new ArrayList<>(next));
        if (scrollToEnd && wasAtBottom && !displayedMessages.isEmpty()) {
            recyclerView.scrollToPosition(displayedMessages.size() - 1);
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    public void onReplyToMessage(CommunityMessage message) {
        showReplyPreview(message);
    }

    @Override
    public void onMessageLongPressed(CommunityMessage message) {
        showMessageActions(message);
    }

    /** Tapping a shared-resource card opens it inside MainActivity's middle fragment container. */
    @Override
    public void onOpenAttachment(CommunityMessage message) {
        // Fragment-only types (like bus_schedule, course_list, file_list) don't need a URL — they load from Firestore.
        boolean needsUrl = !CommunityShare.TYPE_BUS_SCHEDULE.equals(message.getAttachmentType())
                && !CommunityShare.TYPE_COURSE_LIST.equals(message.getAttachmentType())
                && !CommunityShare.TYPE_FILE_LIST.equals(message.getAttachmentType());
        if (needsUrl && (message.getAttachmentUrl() == null || message.getAttachmentUrl().isEmpty())) {
            Toast.makeText(this, R.string.share_failed, Toast.LENGTH_SHORT).show();
            return;
        }
        // Images use the same in-app viewer as PDFs: nothing leaves the app to the system gallery,
        // and download / share stay explicit actions from this screen.
        // Reuse the MainActivity instance already below us in this task: CLEAR_TOP | SINGLE_TOP
        // clears the chat off the stack and delivers the resource to MainActivity.onNewIntent(),
        // which shows it in the middle container just like a normally-opened resource.
        Intent intent = new Intent(this, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        intent.putExtra(MainActivity.EXTRA_OPEN_TYPE, message.getAttachmentType());
        intent.putExtra(MainActivity.EXTRA_OPEN_URL, message.getAttachmentUrl());
        intent.putExtra(MainActivity.EXTRA_OPEN_TITLE, message.getAttachmentTitle());
        startActivity(intent);
    }

    private boolean canCurrentUserDelete(CommunityMessage message) {
        if (UserData.getInstance() == null) return false;
        String currentUserRole = UserData.getInstance().getRole();
        if ("admin".equals(currentUserRole)) {
            return true;
        }
        return currentStudentId != null && currentStudentId.equalsIgnoreCase(message.getUserStudentId());
    }

    public void showDeleteDialog(CommunityMessage message) {
        if (canCurrentUserDelete(message)) {
            new AlertDialog.Builder(this)
                    .setTitle("Delete Message")
                    .setMessage("Are you sure you want to delete this message? This action cannot be undone.")
                    .setPositiveButton("Delete", (dialog, which) -> deleteMessage(message))
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
        }
    }

    private void deleteMessage(CommunityMessage message) {
        if (message.getTimestamp() == null) {
            Toast.makeText(this, "Cannot delete message without a valid timestamp.", Toast.LENGTH_SHORT).show();
            return;
        }

        chatRef.whereEqualTo("timestamp", message.getTimestamp())
                .whereEqualTo("userStudentId", message.getUserStudentId())
                .get()
                .addOnCompleteListener(task -> {
                    if (task.isSuccessful() && task.getResult() != null && !task.getResult().isEmpty()) {
                        String documentId = task.getResult().getDocuments().get(0).getId();
                        chatRef.document(documentId).delete()
                                .addOnSuccessListener(aVoid -> {
                                    // The realtime snapshot only covers the newest 50, so a deleted
                                    // message that lives in paginated history won't be re-emitted
                                    // and would otherwise stay on screen. Drop it from the cache.
                                    olderMessagesCache.removeIf(m ->
                                            Objects.equals(m.getUserStudentId(), message.getUserStudentId())
                                                    && m.getTimestamp() != null
                                                    && m.getTimestamp().equals(message.getTimestamp()));
                                    deleteOwnedAttachment(message);
                                    Toast.makeText(this, "Message deleted.", Toast.LENGTH_SHORT).show();
                                })
                                .addOnFailureListener(e -> {
                                    Log.e(TAG, "Error deleting message", e);
                                    Toast.makeText(this, "Failed to delete message: " + e.getMessage(), Toast.LENGTH_LONG).show();
                                });
                    } else {
                        Log.w(TAG, "Message not found for deletion query.", task.getException());
                        Toast.makeText(this, "Message not found or failed to query.", Toast.LENGTH_SHORT).show();
                    }
                });
    }

    // ---------------------------------------------------------------------------------------------
    // Reply + message actions
    // ---------------------------------------------------------------------------------------------

    /**
     * Swipe (either direction) on a message triggers a reply to it. The swipe is intentionally
     * un-completable: huge swipe-threshold + escape-velocity mean the row always recovers back to
     * translationX=0 and {@code onSwiped} never fires — so we never issue a notify* from the swipe
     * path, which would otherwise race {@code loadMessages()}'s per-snapshot rebinds. We detect the
     * trigger from the real finger delta and commit the reply on release, in {@code clearView}.
     */
    private void attachSwipeToReply() {
        final Drawable replyIcon = ContextCompat.getDrawable(this, R.drawable.ic_reply);
        if (replyIcon != null) {
            replyIcon.setTint(ContextCompat.getColor(this, R.color.accent_community));
        }
        final float maxGutterPx = 64f * getResources().getDisplayMetrics().density;

        ItemTouchHelper.SimpleCallback callback = new ItemTouchHelper.SimpleCallback(
                0, ItemTouchHelper.LEFT | ItemTouchHelper.RIGHT) {

            private boolean replyTriggered = false;

            @Override
            public boolean onMove(@NonNull RecyclerView rv, @NonNull RecyclerView.ViewHolder vh,
                                  @NonNull RecyclerView.ViewHolder target) {
                return false;
            }

            @Override
            public float getSwipeThreshold(@NonNull RecyclerView.ViewHolder vh) {
                return 2f; // unreachable by distance
            }

            @Override
            public float getSwipeEscapeVelocity(float defaultValue) {
                return Float.MAX_VALUE; // unreachable by flick
            }

            @Override
            public void onSelectedChanged(RecyclerView.ViewHolder vh, int actionState) {
                super.onSelectedChanged(vh, actionState);
                if (actionState == ItemTouchHelper.ACTION_STATE_SWIPE) {
                    replyTriggered = false;
                }
            }

            @Override
            public void onChildDraw(@NonNull Canvas c, @NonNull RecyclerView rv,
                                    @NonNull RecyclerView.ViewHolder vh, float dX, float dY,
                                    int actionState, boolean isCurrentlyActive) {
                if (actionState != ItemTouchHelper.ACTION_STATE_SWIPE) {
                    super.onChildDraw(c, rv, vh, dX, dY, actionState, isCurrentlyActive);
                    return;
                }

                View row = vh.itemView;
                float triggerPx = row.getWidth() * 0.32f;

                // Clamp the visible translation to a fixed gutter so the row never flies off-screen.
                float clamped = Math.max(-maxGutterPx, Math.min(dX, maxGutterPx));
                super.onChildDraw(c, rv, vh, clamped, dY, actionState, isCurrentlyActive);

                // Arm once the real finger delta crosses the trigger; the reply commits on release.
                if (isCurrentlyActive && !replyTriggered && triggerPx > 0 && Math.abs(dX) >= triggerPx) {
                    replyTriggered = true;
                    row.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP,
                            HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING);
                }

                if (replyIcon != null && triggerPx > 0 && Math.abs(dX) > 2f) {
                    float progress = Math.min(1f, Math.abs(dX) / triggerPx);
                    int iw = replyIcon.getIntrinsicWidth();
                    int ih = replyIcon.getIntrinsicHeight();
                    int top = row.getTop() + (row.getHeight() - ih) / 2;
                    int left = dX > 0
                            ? row.getLeft() + (int) ((maxGutterPx - iw) / 2f)
                            : row.getRight() - (int) ((maxGutterPx - iw) / 2f) - iw;
                    replyIcon.setBounds(left, top, left + iw, top + ih);
                    replyIcon.setAlpha((int) (progress * 255));
                    replyIcon.draw(c);
                    replyIcon.setAlpha(255);
                }
            }

            @Override
            public void clearView(@NonNull RecyclerView rv, @NonNull RecyclerView.ViewHolder vh) {
                super.clearView(rv, vh);
                if (replyTriggered) {
                    replyTriggered = false;
                    int pos = vh.getBindingAdapterPosition();
                    if (pos != RecyclerView.NO_POSITION && pos < displayedMessages.size()) {
                        onReplyToMessage(displayedMessages.get(pos));
                    }
                }
            }

            @Override
            public void onSwiped(@NonNull RecyclerView.ViewHolder vh, int direction) {
                // Unreachable — thresholds above prevent completion. Required by the abstract class.
            }
        };

        new ItemTouchHelper(callback).attachToRecyclerView(recyclerView);
    }

    private void showReplyPreview(CommunityMessage message) {
        replyingTo = message;

        String name;
        if (currentStudentId != null && currentStudentId.equalsIgnoreCase(message.getUserStudentId())) {
            name = getString(R.string.reply_to_self);
        } else {
            name = message.getUserName() != null ? message.getUserName() : "";
        }
        replyPreviewName.setText(getString(R.string.reply_preview_prefix, name));
        replyPreviewSnippet.setText(message.getMessageText() != null ? message.getMessageText() : "");
        replyPreviewContainer.setVisibility(View.VISIBLE);

        messageEditText.requestFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.showSoftInput(messageEditText, InputMethodManager.SHOW_IMPLICIT);
        }
    }

    private void cancelReply() {
        replyingTo = null;
        if (replyPreviewContainer != null) {
            replyPreviewContainer.setVisibility(View.GONE);
        }
    }

    /** Collapses whitespace and caps the stored quote so reply docs stay small and 1–2 lines tall. */
    private String buildReplySnippet(String text) {
        if (text == null) return "";
        String collapsed = text.replaceAll("\\s+", " ").trim();
        if (collapsed.length() > 120) {
            return collapsed.substring(0, 120).trim() + "…";
        }
        return collapsed;
    }

    private void copyToClipboard(CommunityMessage message) {
        String text = message.getMessageText() != null ? message.getMessageText() : "";
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("Community Message", text));
            Toast.makeText(this, "Message copied to clipboard", Toast.LENGTH_SHORT).show();
        }
    }

    private void showMessageActions(CommunityMessage message) {
        List<String> items = new ArrayList<>();
        items.add(getString(R.string.msg_action_reply));
        items.add(getString(R.string.share_action_copy));
        if (canCurrentUserDelete(message)) {
            items.add(getString(R.string.msg_action_delete));
        }
        CharSequence[] options = items.toArray(new CharSequence[0]);

        new MaterialAlertDialogBuilder(this)
                .setItems(options, (dialog, which) -> {
                    String choice = items.get(which);
                    if (choice.equals(getString(R.string.msg_action_reply))) {
                        showReplyPreview(message);
                    } else if (choice.equals(getString(R.string.share_action_copy))) {
                        copyToClipboard(message);
                    } else if (choice.equals(getString(R.string.msg_action_delete))) {
                        showDeleteDialog(message);
                    }
                })
                .show();
    }

    private void loadMessages() {
        isLoading = true;
        chatRef.orderBy("timestamp", Query.Direction.DESCENDING)
                .limit(50)
                .addSnapshotListener((snapshots, e) -> {
                    if (e != null) {
                        Log.w(TAG, "Listen failed.", e);
                        isLoading = false;
                        return;
                    }

                    if (snapshots != null) {
                        // The listener always returns the newest 50 (newest-first). Flip to
                        // oldest→newest and prepend the paginated history so nothing the user
                        // scrolled up to read is dropped when a new message arrives.
                        List<CommunityMessage> latest = new ArrayList<>(snapshots.toObjects(CommunityMessage.class));
                        Collections.reverse(latest);

                        // Only the FIRST snapshot seeds the pagination cursor. Later snapshots must
                        // not touch it: once the user has scrolled past 50 messages, a new message
                        // arriving would otherwise reset the cursor to the newest-50's oldest and
                        // re-fetch rows already in the cache.
                        if (oldestMessageSnapshot == null && !snapshots.isEmpty()) {
                            oldestMessageSnapshot = snapshots.getDocuments().get(snapshots.size() - 1);
                        }

                        List<CommunityMessage> merged = new ArrayList<>(olderMessagesCache);
                        for (CommunityMessage message : latest) {
                            if (!combinedListContains(merged, message)) {
                                merged.add(message);
                            }
                        }

                        if (!merged.isEmpty()) {
                            submitDisplayedMessages(merged, true);
                        }
                    }
                    isLoading = false;
                });
    }

    /**
     * True when the newest messages are already on screen (or the list is empty, i.e. first load).
     * Lets a new message pull the view to the bottom without yanking the user down while they're
     * scrolled up reading history.
     */
    private boolean isNearBottom() {
        if (displayedMessages.isEmpty()) return true;
        int last = layoutManager.findLastVisibleItemPosition();
        return last == RecyclerView.NO_POSITION || last >= displayedMessages.size() - 2;
    }

    private void loadMoreMessages() {
        if (oldestMessageSnapshot == null) return;

        isLoading = true;
        moreMessagesAvailable = false;   // guard against re-entrancy while this page is in flight

        chatRef.orderBy("timestamp", Query.Direction.DESCENDING)
                .startAfter(oldestMessageSnapshot)
                .limit(50)
                .get()
                .addOnSuccessListener(snapshots -> {
                    if (snapshots != null && !snapshots.isEmpty()) {
                        oldestMessageSnapshot = snapshots.getDocuments().get(snapshots.size() - 1);

                        List<CommunityMessage> olderMessages = new ArrayList<>();
                        for (CommunityMessage message : snapshots.toObjects(CommunityMessage.class)) {
                            olderMessages.add(message);
                        }
                        Collections.reverse(olderMessages);   // → oldest→newest, matching messageList

                        // Dedupe against everything already shown: a message that arrived via the
                        // realtime listener after this page was fetched appears in both the cache
                        // and the newest-50 snapshot, so only genuinely-new-to-the-view rows are
                        // prepended.
                        List<CommunityMessage> fresh = new ArrayList<>();
                        for (CommunityMessage m : olderMessages) {
                            if (!combinedListContains(messageList, m)) fresh.add(m);
                        }
                        olderMessagesCache.addAll(0, fresh);

                        List<CommunityMessage> combined = new ArrayList<>(olderMessagesCache);
                        combined.addAll(messageList);
                        submitDisplayedMessages(combined, false);
                    }
                    isLoading = false;
                    // Only a full page means more may exist; a short page (or an empty one) is the
                    // last page, so stay exhausted instead of re-arming forever.
                    boolean lastPage = snapshots == null || snapshots.size() < 50;
                    moreMessagesAvailable = !lastPage;
                })
                .addOnFailureListener(e -> {
                    isLoading = false;
                    moreMessagesAvailable = true;        // allow a retry on the next upward scroll
                    Toast.makeText(this, "Failed to load older messages.", Toast.LENGTH_SHORT).show();
                });
    }

    /**
     * Whether {@code candidate} is already present in {@code haystack}, using the same identity
     * rule as the adapter's DiffUtil (same sender + same send-time). Guards both the pagination
     * prepend and the realtime snapshot merge against inserting a message that the other path
     * already added.
     */
    private boolean combinedListContains(List<CommunityMessage> haystack, CommunityMessage candidate) {
        if (candidate.getTimestamp() == null) return false;
        long candidateMs = candidate.getTimestamp().getTime();
        for (CommunityMessage m : haystack) {
            if (m.getTimestamp() != null && m.getTimestamp().getTime() == candidateMs
                    && Objects.equals(m.getUserStudentId(), candidate.getUserStudentId())) {
                return true;
            }
        }
        return false;
    }

    private void sendMessage() {
        String messageText = messageEditText.getText().toString().trim();

        if (messageText.isEmpty()) {
            Toast.makeText(this, "Message cannot be empty.", Toast.LENGTH_SHORT).show();
            return;
        }

        // Reconcile picked mentions against the final text — keep only those whose "@Name"
        // token still survives in what's actually being sent.
        List<String> mentionIds = new ArrayList<>();
        List<String> mentionNames = new ArrayList<>();
        for (Map.Entry<String, String> entry : pendingMentions.entrySet()) {
            String name = entry.getKey();
            if (messageText.contains("@" + name)) {
                mentionNames.add(name);
                mentionIds.add(entry.getValue());
            }
        }

        Map<String, Object> message = new HashMap<>();
        message.put("userStudentId", currentStudentId);
        message.put("userEmail", currentUserEmail);
        message.put("userName", currentUserName);
        message.put("userDepartment", currentUserDepartment);
        message.put("messageText", messageText);
        message.put("timestamp", FieldValue.serverTimestamp());
        if (!mentionIds.isEmpty()) {
            message.put("mentions", mentionIds);
            message.put("mentionNames", mentionNames);
        }
        if (replyingTo != null) {
            // Store the actual sender name (not "You") so every reader sees who was quoted.
            String replyName = replyingTo.getUserName();
            message.put("replyToName", replyName != null ? replyName : "");
            message.put("replyToText", buildReplySnippet(replyingTo.getMessageText()));
            message.put("replyToStudentId", replyingTo.getUserStudentId());
        }

        chatRef.add(message)
                .addOnSuccessListener(documentReference -> {
                    Log.d(TAG, "Message sent: " + documentReference.getId());
                    messageEditText.setText("");
                    pendingMentions.clear();
                    hideMentionSuggestions();
                    cancelReply();

                    // Push: _mentions_ get a targeted alert, everyone else a general chat notice.
                    PushClient.notifyChatMessage(currentUserName, currentStudentId,
                            messageText, mentionIds, null);
                })
                .addOnFailureListener(e -> {
                    Log.e(TAG, "Error sending message", e);
                    Toast.makeText(this, "Failed to send message.", Toast.LENGTH_SHORT).show();
                });
    }

    // ---------------------------------------------------------------------------------------------
    // @mention autocomplete
    // ---------------------------------------------------------------------------------------------

    private void setupMentionAutocomplete() {
        mentionCard = findViewById(R.id.mentionSuggestionCard);
        mentionRecyclerView = findViewById(R.id.mentionSuggestionRecyclerView);
        mentionRecyclerView.setLayoutManager(new LinearLayoutManager(this));
        mentionAdapter = new MentionSuggestionAdapter(mentionSuggestions, this::onMentionSelected);
        mentionRecyclerView.setAdapter(mentionAdapter);

        messageEditText.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) {
                if (isInsertingMention) return;
                updateMentionSuggestions();
            }
        });
    }

    /** Re-derives the active @-token at the cursor and shows/hides the suggestion list. */
    private void updateMentionSuggestions() {
        int cursor = messageEditText.getSelectionStart();
        Editable text = messageEditText.getText();
        if (text == null || cursor < 0) {
            hideMentionSuggestions();
            return;
        }

        int at = findActiveAtIndex(text, cursor);
        if (at < 0) {
            hideMentionSuggestions();
            return;
        }

        if (directoryCache == null) {
            if (!directoryLoading) loadDirectory();   // re-runs this method on success
            return;
        }

        String query = text.subSequence(at + 1, cursor).toString();
        List<UserListModel> results = filterDirectory(query);
        if (results.isEmpty()) {
            hideMentionSuggestions();
            return;
        }
        showMentionSuggestions(results);
    }

    /**
     * Index of the '@' that begins the mention token ending at the cursor, or -1 if none.
     * Valid only when the '@' is at the start or follows whitespace, and no newline sits between
     * it and the cursor.
     */
    private int findActiveAtIndex(CharSequence s, int cursor) {
        for (int i = cursor - 1; i >= 0; i--) {
            char c = s.charAt(i);
            if (c == '\n') return -1;
            if (c == '@') {
                if (i == 0 || Character.isWhitespace(s.charAt(i - 1))) return i;
                return -1;
            }
        }
        return -1;
    }

    private List<UserListModel> filterDirectory(String query) {
        List<UserListModel> out = new ArrayList<>();
        if (directoryCache == null) return out;

        String q = query.toLowerCase(Locale.getDefault()).trim();
        for (UserListModel user : directoryCache) {
            if (out.size() >= MAX_MENTION_SUGGESTIONS) break;
            String name = user.getName();
            String id = user.getStudentId();
            if (name == null) continue;
            boolean match = q.isEmpty()
                    || name.toLowerCase(Locale.getDefault()).contains(q)
                    || (id != null && id.toLowerCase(Locale.getDefault()).contains(q));
            if (match) out.add(user);
        }
        return out;
    }

    private void loadDirectory() {
        directoryLoading = true;
        db.collection("users")
                .get()
                .addOnSuccessListener(snapshots -> {
                    directoryLoading = false;
                    List<UserListModel> list = new ArrayList<>();
                    for (UserListModel user : snapshots.toObjects(UserListModel.class)) {
                        if (user.getName() == null || user.getName().isEmpty()) continue;
                        if (user.getStudentId() == null) continue;
                        // Don't offer to mention yourself.
                        if (currentStudentId != null && currentStudentId.equalsIgnoreCase(user.getStudentId())) continue;
                        list.add(user);
                    }
                    directoryCache = list;
                    updateMentionSuggestions();   // token may still be active
                })
                .addOnFailureListener(e -> {
                    directoryLoading = false;
                    Log.w(TAG, "Failed to load user directory for mentions", e);
                });
    }

    private void showMentionSuggestions(List<UserListModel> results) {
        mentionSuggestions.clear();
        mentionSuggestions.addAll(results);
        mentionAdapter.notifyDataSetChanged();
        mentionRecyclerView.scrollToPosition(0);
        mentionCard.setVisibility(android.view.View.VISIBLE);
    }

    private void hideMentionSuggestions() {
        if (mentionCard != null) {
            mentionCard.setVisibility(android.view.View.GONE);
        }
    }

    /** Replaces the active @-token with "@Display Name " and records the pick for send-time reconcile. */
    private void onMentionSelected(UserListModel user) {
        Editable text = messageEditText.getText();
        if (text == null) return;
        int cursor = messageEditText.getSelectionStart();
        int at = findActiveAtIndex(text, cursor);
        if (at < 0) return;

        String display = user.getName();
        String replacement = "@" + display + " ";

        isInsertingMention = true;
        text.replace(at, cursor, replacement);
        isInsertingMention = false;

        pendingMentions.put(display, user.getStudentId());
        hideMentionSuggestions();
    }

    @Override
    protected void onResume() {
        super.onResume();
        chatVisible = true;
    }

    @Override
    protected void onPause() {
        super.onPause();
        chatVisible = false;
        // Leaving the chat means everything currently loaded has been seen — stamp "now" so the
        // Home unread badge reads zero on return. Own just-sent messages fall at/under this too.
        if (currentStudentId != null) {
            getSharedPreferences(PREFS_COMMUNITY, MODE_PRIVATE)
                    .edit()
                    .putLong(lastSeenKey(currentStudentId), System.currentTimeMillis())
                    .apply();
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Device attachments (image with crop, PDF)
    // ---------------------------------------------------------------------------------------------

    private void registerAttachmentLaunchers() {
        imagePickerLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (result.getResultCode() != RESULT_OK || result.getData() == null) return;
                    Uri picked = result.getData().getData();
                    if (picked == null) return;
                    // Copy into our cache first: the photo-picker Uri cannot be handed to the
                    // system crop activity directly (SecurityException on some devices).
                    try {
                        launchCrop(ImageCropHelper.copyForCrop(this, picked), 1024);
                    } catch (IOException e) {
                        uploadAttachment(picked, ImageCropHelper.mimeOf(picked), ".jpg", "community_images/");
                    }
                });

        pdfPickerLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (result.getResultCode() != RESULT_OK || result.getData() == null) return;
                    Uri picked = result.getData().getData();
                    if (picked == null) return;
                    uploadAttachment(picked, "application/pdf", ".pdf", "community_pdfs/");
                });

        cropLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                        String path = result.getData().getStringExtra(CropActivity.EXTRA_RESULT);
                        if (path != null) {
                            Uri out = Uri.fromFile(new java.io.File(path));
                            uploadAttachment(out, "image/jpeg", ".jpg", "community_images/");
                        }
                    }
                    pendingCropInput = null;
                });
    }

    private void showAttachmentChooser() {
        String[] options = {getString(R.string.attachment_image), getString(R.string.attachment_pdf)};
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.attachment_paperclip)
                .setItems(options, (dialog, which) -> {
                    if (which == 0) pickFromDevice("image/*");
                    else pickFromDevice("application/pdf");
                })
                .show();
    }

    private void pickFromDevice(String mime) {
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.setType(mime);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        Intent chooser = Intent.createChooser(intent, getString(R.string.attachment_paperclip));
        if ("image/*".equals(mime)) imagePickerLauncher.launch(chooser);
        else pdfPickerLauncher.launch(chooser);
    }

    /** Opens the app's own crop screen, which returns a cropped file path. */
    private void launchCrop(Uri input, int size) {
        pendingCropInput = input;
        cropLauncher.launch(CropActivity.intentFor(this, input, size));
    }

    /** Uploads the attachment to B2, then writes a normal chat message carrying its metadata. */
    private void uploadAttachment(Uri uri, String contentType, String ext, String folder) {
        String uid = currentStudentId != null ? currentStudentId : "unknown";
        String storagePath = folder + uid + "_" + System.currentTimeMillis() + ext;
        Toast.makeText(this, R.string.attachment_uploading, Toast.LENGTH_SHORT).show();

        B2StorageClient.uploadUri(this, uri, storagePath, contentType, new B2StorageClient.UploadCallback() {
            @Override
            public void onSuccess(String downloadUrl, String resolvedPath) {
                // Keep the storage key on the message so deleting it can delete the object too.
                String key = resolvedPath != null && !resolvedPath.isEmpty() ? resolvedPath : storagePath;
                runOnUiThread(() -> postAttachmentMessage(downloadUrl, contentType, key));
            }

            @Override
            public void onFailure(String errorMessage) {
                runOnUiThread(() -> Toast.makeText(CommunityActivity.this,
                        getString(R.string.share_failed) + ": " + errorMessage, Toast.LENGTH_SHORT).show());
            }
        });
    }

    private void postAttachmentMessage(String downloadUrl, String contentType, String storagePath) {
        String caption = messageEditText.getText().toString().trim();
        String type = "application/pdf".equals(contentType)
                ? CommunityShare.TYPE_PDF : CommunityShare.TYPE_IMAGE;
        // Use the real file name so the in-app viewer's toolbar shows it (and downloads keep it).
        String title = storagePath;
        if (title != null) {
            int slash = title.lastIndexOf('/');
            if (slash >= 0) title = title.substring(slash + 1);
            int underscore = title.indexOf('_');
            if (underscore >= 0 && underscore + 1 < title.length()) title = title.substring(underscore + 1);
        }
        if (title == null || title.trim().isEmpty()) {
            title = "application/pdf".equals(contentType) ? "Shared PDF" : "Shared image";
        }
        CommunityShare.post(this, type, downloadUrl, title, caption, storagePath);
        messageEditText.setText("");
    }

    /**
     * Deletes the B2 object an attachment message owns (community uploads only). Messages that
     * share a library file or a web link keep their target: that file is not this chat's to delete.
     */
    private void deleteOwnedAttachment(CommunityMessage message) {
        String key = message.getAttachmentStoragePath();
        if (key == null || key.isEmpty()) {
            // Messages sent before the storage key was recorded still carry it in the file URL.
            String url = message.getAttachmentUrl();
            if (url != null) {
                int idx = url.indexOf("/file/");
                if (idx >= 0) {
                    try {
                        key = java.net.URLDecoder.decode(url.substring(idx + "/file/".length()), "UTF-8");
                        int q = key.indexOf('?');
                        if (q >= 0) key = key.substring(0, q);
                    } catch (Exception ignored) { }
                }
            }
        }
        if (key == null || key.isEmpty()) return;
        final String cleanupKey = key;
        if (!cleanupKey.startsWith("community_images/") && !cleanupKey.startsWith("community_pdfs/")) return;
        B2StorageClient.deleteFile(cleanupKey, null, new B2StorageClient.DeleteCallback() {
            @Override public void onSuccess() { /* object removed */ }
            @Override public void onFailure(String errorMessage) {
                Log.w(TAG, "Attachment cleanup failed for " + cleanupKey + ": " + errorMessage);
            }
        });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        // Nothing to clean up: the crop cache file is overwritten per crop and lives under cacheDir.
    }
}