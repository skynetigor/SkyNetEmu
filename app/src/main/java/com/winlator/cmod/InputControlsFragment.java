package com.winlator.cmod;

import com.skynetemu.app.features.OverlayGamepadInput;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.compose.ui.platform.ComposeView;
import androidx.fragment.app.Fragment;
import androidx.preference.PreferenceManager;

import com.winlator.cmod.contentdialog.ContentDialog;
import com.winlator.cmod.core.AppUtils;
import com.winlator.cmod.core.Callback;
import com.winlator.cmod.core.FileUtils;
import com.winlator.cmod.core.HttpUtils;
import com.winlator.cmod.inputcontrols.ControlsCatalog;
import com.winlator.cmod.inputcontrols.ControlsProfile;
import com.winlator.cmod.inputcontrols.ExternalController;
import com.winlator.cmod.inputcontrols.InputControlsManager;
import com.winlator.cmod.ui.inputcontrols.InputControllerItem;
import com.winlator.cmod.ui.inputcontrols.InputControlsCallbacks;
import com.winlator.cmod.ui.inputcontrols.InputControlsComposeHost;
import com.winlator.cmod.ui.inputcontrols.InputControlsModel;
import com.winlator.cmod.ui.inputcontrols.InputProfileItem;
import com.winlator.cmod.widget.InputControlsView;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

public class InputControlsFragment extends Fragment {
    private static final String INPUT_CONTROLS_URL =
            "https://raw.githubusercontent.com/brunodev85/winlator/main/input_controls/%s";
    private static final String ARG_SELECTED = "selected", ARG_GAME = "game";

    private InputControlsManager manager;
    private ControlsProfile currentProfile;
    private Callback<ControlsProfile> importProfileCallback;
    private SharedPreferences preferences;
    private ComposeView composeView;
    private ArrayList<ExternalController> visibleControllers = new ArrayList<>();
    /** The game this screen was opened from, when it brings controls of its own: they are listed too. */
    private com.skynetemu.core.api.games.GameAdapter game;

    public InputControlsFragment() {
    }

    public static InputControlsFragment newInstance(@Nullable String selected, @Nullable String game) {
        InputControlsFragment fragment = new InputControlsFragment();
        Bundle args = new Bundle();
        args.putString(ARG_SELECTED, selected);
        args.putString(ARG_GAME, game);
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setHasOptionsMenu(false);
        manager = new InputControlsManager(requireContext());
        game = getArguments() != null ? ControlsCatalog.gameById(getArguments().getString(ARG_GAME)) : null;
        preferences = PreferenceManager.getDefaultSharedPreferences(requireContext());
    }

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState
    ) {
        Context context = requireContext();
        if (currentProfile == null && getArguments() != null) currentProfile = find(getArguments().getString(ARG_SELECTED));
        composeView = InputControlsComposeHost.create(context, buildModel(), createCallbacks());
        return composeView;
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        ((AppCompatActivity) requireActivity()).getSupportActionBar().setTitle(R.string.input_controls);
    }

    @Override
    public void onStart() {
        super.onStart();
        refreshCompose();
    }

    @Override
    public void onDestroyView() {
        composeView = null;
        super.onDestroyView();
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != MainActivity.OPEN_FILE_REQUEST_CODE
                || resultCode != Activity.RESULT_OK
                || data == null
                || data.getData() == null) return;

        try {
            String text = FileUtils.readString(requireContext(), data.getData());
            if (text == null) throw new java.io.IOException("Not a controls file");
            ControlsProfile importedProfile = manager.importProfile(new JSONObject(text));
            if (importProfileCallback != null) importProfileCallback.call(importedProfile);
        }
        catch (Exception e) {
            AppUtils.showToast(requireContext(), R.string.unable_to_import_profile);
        }
        finally {
            importProfileCallback = null;
        }
    }

    private InputControlsCallbacks createCallbacks() {
        return new InputControlsCallbacks() {
            @Override
            public void onProfileSelected(@NonNull String key) {
                currentProfile = find(key);
                refreshCompose();
            }

            @Override
            public void onOpacityChanged(int percent) {
                int snapped = Math.max(0, Math.min(100, Math.round(percent / 5.0f) * 5));
                preferences.edit().putFloat(OverlayGamepadInput.PREF_OPACITY, snapped / 100.0f).apply();
                refreshCompose();
            }

            @Override
            public void onAddProfile() {
                ContentDialog.prompt(requireContext(), R.string.profile_name, null, name -> {
                    currentProfile = manager.createProfile(name);
                    refreshCompose();
                });
            }

            @Override
            public void onEditProfile() {
                if (currentProfile == null || currentProfile.isReadOnly()) {
                    showNoProfileToast();
                    return;
                }
                ContentDialog.prompt(
                        requireContext(),
                        R.string.profile_name,
                        currentProfile.getName(),
                        name -> {
                            currentProfile.setName(name);
                            currentProfile.save();
                            refreshCompose();
                        }
                );
            }

            @Override
            public void onDuplicateProfile() {
                if (currentProfile == null) {
                    showNoProfileToast();
                    return;
                }
                if (currentProfile.isReadOnly()) duplicate();
                else ContentDialog.confirm(requireContext(), R.string.do_you_want_to_duplicate_this_profile, () -> duplicate());
            }

            @Override
            public void onRemoveProfile() {
                if (currentProfile == null || currentProfile.isReadOnly()) {
                    showNoProfileToast();
                    return;
                }
                ContentDialog.confirm(
                        requireContext(),
                        R.string.do_you_want_to_remove_this_profile,
                        () -> {
                            manager.removeProfile(currentProfile);
                            currentProfile = null;
                            refreshCompose();
                        }
                );
            }

            @Override
            public void onImportProfile() {
                showImportOptions();
            }

            @Override
            public void onExportProfile() {
                exportCurrentProfile();
            }

            @Override
            public void onOpenEditor() {
                openControlsEditor();
            }

            @Override
            public void onOpenController(int index) {
                openController(index);
            }

            @Override
            public void onRemoveController(int index) {
                removeController(index);
            }
        };
    }

    /** The game's own controls (when the screen was opened from it), then every profile of the user's. */
    private List<ControlsProfile> profiles() {
        List<ControlsProfile> profiles = new ArrayList<>(ControlsCatalog.layouts(requireContext(), game));
        profiles.addAll(manager.getProfiles());
        return profiles;
    }

    private ControlsProfile find(String key) {
        for (ControlsProfile profile : profiles()) if (profile.getKey().equals(key)) return profile;
        return null;
    }

    private void duplicate() {
        ControlsProfile copy = manager.duplicateProfile(currentProfile);
        if (copy == null) return;
        // The game this was opened from goes on with the clone of its controls.
        if (game != null && currentProfile.isReadOnly())
            requireActivity().setResult(Activity.RESULT_OK, new Intent().putExtra(MainActivity.RESULT_CLONED_CONTROLS, copy.getKey()));
        currentProfile = copy;
        refreshCompose();
    }

    private InputControlsModel buildModel() {
        ArrayList<InputProfileItem> profileItems = new ArrayList<>();
        for (ControlsProfile profile : profiles()) {
            profileItems.add(new InputProfileItem(profile.getKey(), profile.getName(), ControlsCatalog.label(profile), profile.isReadOnly()));
        }

        visibleControllers = collectVisibleControllers();
        ArrayList<InputControllerItem> controllerItems = new ArrayList<>();
        for (int index = 0; index < visibleControllers.size(); index++) {
            ExternalController controller = visibleControllers.get(index);
            controllerItems.add(new InputControllerItem(
                    index,
                    controller.getName(),
                    controller.getControllerBindingCount(),
                    controller.isConnected()
            ));
        }

        int opacity = Math.round(preferences.getFloat(
                OverlayGamepadInput.PREF_OPACITY,
                InputControlsView.DEFAULT_OVERLAY_OPACITY
        ) * 100.0f);
        return new InputControlsModel(
                profileItems,
                currentProfile != null ? currentProfile.getKey() : "",
                opacity,
                controllerItems
        );
    }

    private ArrayList<ExternalController> collectVisibleControllers() {
        ArrayList<ExternalController> controllers = currentProfile != null
                ? currentProfile.loadControllers()
                : new ArrayList<>();
        for (ExternalController connected : ExternalController.getControllers()) {
            if (!controllers.contains(connected)) controllers.add(connected);
        }
        return controllers;
    }

    private void refreshCompose() {
        if (composeView != null && manager != null && preferences != null) {
            InputControlsComposeHost.update(composeView, buildModel());
        }
    }

    private void showNoProfileToast() {
        AppUtils.showToast(requireContext(), R.string.no_profile_selected);
    }

    private void showImportOptions() {
        String[] options = {"Open local profile", "Download profiles"};
        new AlertDialog.Builder(requireContext())
                .setTitle(R.string.import_profile)
                .setItems(options, (dialog, which) -> {
                    if (which == 0) openProfileFile();
                    else downloadProfileList();
                })
                .show();
    }

    private void openProfileFile() {
        importProfileCallback = importedProfile -> {
            currentProfile = importedProfile;
            refreshCompose();
        };
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        requireActivity().startActivityFromFragment(
                this,
                intent,
                MainActivity.OPEN_FILE_REQUEST_CODE
        );
    }

    private void exportCurrentProfile() {
        if (currentProfile == null || currentProfile.isReadOnly()) {
            showNoProfileToast();
            return;
        }
        File exportedFile = manager.exportProfile(currentProfile);
        if (exportedFile != null) {
            AppUtils.showToast(
                    requireContext(),
                    getString(R.string.profile_exported_to) + " " + exportedFile.getPath()
            );
        }
    }

    private void openControlsEditor() {
        if (currentProfile == null || currentProfile.isReadOnly()) {
            showNoProfileToast();
            return;
        }
        Intent intent = new Intent(requireContext(), ControlsEditorActivity.class);
        intent.putExtra("profile_id", currentProfile.id);
        startActivity(intent);
        requireActivity().overridePendingTransition(R.anim.slide_in_up, R.anim.slide_out_down);
    }

    private void openController(int index) {
        if (currentProfile == null || currentProfile.isReadOnly()) {
            showNoProfileToast();
            return;
        }
        if (index < 0 || index >= visibleControllers.size()) return;
        ExternalController controller = visibleControllers.get(index);
        Intent intent = new Intent(requireContext(), ExternalControllerBindingsActivity.class);
        intent.putExtra("profile_id", currentProfile.id);
        intent.putExtra("controller_id", controller.getId());
        startActivity(intent);
        requireActivity().overridePendingTransition(R.anim.slide_in_up, R.anim.slide_out_down);
    }

    private void removeController(int index) {
        if (currentProfile == null || currentProfile.isReadOnly() || index < 0 || index >= visibleControllers.size()) return;
        ExternalController controller = visibleControllers.get(index);
        ContentDialog.confirm(
                requireContext(),
                R.string.do_you_want_to_remove_this_controller,
                () -> {
                    currentProfile.removeController(controller);
                    currentProfile.save();
                    refreshCompose();
                }
        );
    }

    private void downloadSelectedProfiles(String[] items, ArrayList<Integer> positions) {
        MainActivity activity = (MainActivity) requireActivity();
        activity.preloaderDialog.show(R.string.downloading_file);
        currentProfile = null;
        AtomicInteger processedItemCount = new AtomicInteger();

        for (int position : positions) {
            HttpUtils.download(String.format(INPUT_CONTROLS_URL, items[position]), content -> {
                try {
                    if (content != null) manager.importProfile(new JSONObject(content));
                }
                catch (JSONException ignored) {
                }
                if (processedItemCount.incrementAndGet() == positions.size()) {
                    activity.runOnUiThread(() -> {
                        activity.preloaderDialog.close();
                        refreshCompose();
                    });
                }
            });
        }
    }

    private void downloadProfileList() {
        MainActivity activity = (MainActivity) requireActivity();
        activity.preloaderDialog.show(R.string.loading);
        HttpUtils.download(String.format(INPUT_CONTROLS_URL, "index.txt"), content ->
                activity.runOnUiThread(() -> {
                    activity.preloaderDialog.close();
                    if (content == null) {
                        AppUtils.showToast(activity, R.string.unable_to_load_profile_list);
                        return;
                    }
                    String[] items = content.split("\\n");
                    ContentDialog.showMultipleChoiceList(
                            activity,
                            R.string.import_profile,
                            items,
                            positions -> {
                                if (!positions.isEmpty()) {
                                    ContentDialog.confirm(
                                            activity,
                                            R.string.do_you_want_to_download_the_selected_profiles,
                                            () -> downloadSelectedProfiles(items, positions)
                                    );
                                }
                            }
                    );
                })
        );
    }
}
