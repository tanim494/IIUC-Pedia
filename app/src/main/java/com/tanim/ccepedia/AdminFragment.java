package com.tanim.ccepedia;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;


public class AdminFragment extends Fragment {

    private View btnBatchLinks, btnDriveLinks, btnMessages, btnBusSchedule, btnAppConfig, btnUserList, btnModeratorApps, btnSendNotification;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater,
                             @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {

        View view = inflater.inflate(R.layout.fragment_admin, container, false);

        btnUserList = view.findViewById(R.id.btnUserList);
        btnBatchLinks = view.findViewById(R.id.btnBatchLinks);
        btnDriveLinks = view.findViewById(R.id.btnDriveLinks);
        btnMessages = view.findViewById(R.id.btnMessages);
        btnBusSchedule = view.findViewById(R.id.btnBusSchedule);
        btnAppConfig = view.findViewById(R.id.btnAppConfig);
        btnModeratorApps = view.findViewById(R.id.btnModeratorApps);
        btnSendNotification = view.findViewById(R.id.btnSendNotification);

        btnUserList.setOnClickListener(v -> replaceFragment(new AdminUserListFragment()));
        btnBatchLinks.setOnClickListener(v -> replaceFragment(new AdminBatchLinkFragment()));
        btnDriveLinks.setOnClickListener(v -> replaceFragment(new AdminLinksFragment()));
        btnMessages.setOnClickListener(v -> replaceFragment(new ManageMessagesNoticesFragment()));
        btnBusSchedule.setOnClickListener(v -> replaceFragment(new AdminBusFragment()));
        btnAppConfig.setOnClickListener(v -> replaceFragment(new AdminConfigFragment()));
        btnModeratorApps.setOnClickListener(v -> replaceFragment(new AdminModeratorAppsFragment()));
        btnSendNotification.setOnClickListener(v -> replaceFragment(new AdminSendNotificationFragment()));

        // Moderators only get the Content section; People and System stay admin-only.
        String role = UserData.getInstance().getRole();
        boolean isAdmin = role != null && role.equalsIgnoreCase("admin");
        if (!isAdmin) {
            hide(view, R.id.peopleSectionLabel);
            hide(view, R.id.peopleSectionCard);
            hide(view, R.id.systemSectionLabel);
            hide(view, R.id.systemSectionCard);
        }

        return view;
    }

    private void hide(View root, int id) {
        View v = root.findViewById(id);
        if (v != null) v.setVisibility(View.GONE);
    }

    private void replaceFragment(Fragment fragment) {
        getParentFragmentManager()
                .beginTransaction()
                .replace(R.id.Midcontainer, fragment)
                .addToBackStack(null)
                .commit();
    }
}
