package com.tanim.ccepedia;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.google.android.material.button.MaterialButton;

public class AdminSendNotificationFragment extends Fragment {

    private EditText editTitle, editMessage, editUrl;
    private MaterialButton btnSend;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater,
                             @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_admin_send_notification, container, false);

        editTitle = view.findViewById(R.id.editNotifyTitle);
        editMessage = view.findViewById(R.id.editNotifyMessage);
        editUrl = view.findViewById(R.id.editNotifyUrl);
        btnSend = view.findViewById(R.id.btnSendNotification);

        btnSend.setOnClickListener(v -> send());

        return view;
    }

    private void send() {
        String title = editTitle.getText().toString().trim();
        String message = editMessage.getText().toString().trim();
        String url = editUrl.getText().toString().trim();

        if (message.isEmpty()) {
            editMessage.setError(getString(R.string.notify_message_required));
            editMessage.requestFocus();
            return;
        }
        // Forgiving input: "example.com" becomes "https://example.com".
        if (!url.isEmpty() && !url.matches("(?i)^https?://.+")) {
            url = "https://" + url;
        }

        btnSend.setEnabled(false);
        btnSend.setText(R.string.notify_sending);

        PushClient.sendBroadcast(title, message, url, new PushClient.ResultCallback() {
            @Override
            public void onSuccess() {
                if (!isAdded()) return;
                btnSend.setEnabled(true);
                btnSend.setText(R.string.notify_send);
                Toast.makeText(getContext(), R.string.notify_sent, Toast.LENGTH_SHORT).show();
                editTitle.setText("");
                editMessage.setText("");
                editUrl.setText("");
            }

            @Override
            public void onFailure(String errorMessage) {
                if (!isAdded()) return;
                btnSend.setEnabled(true);
                btnSend.setText(R.string.notify_send);
                Toast.makeText(getContext(), errorMessage, Toast.LENGTH_LONG).show();
            }
        });
    }
}
