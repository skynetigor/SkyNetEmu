package com.winlator.cmod;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.winlator.cmod.container.Container;
import com.winlator.cmod.container.ContainerManager;
import com.winlator.cmod.container.ShortcutWriter;
import com.winlator.cmod.contents.ContentsManager;
import com.winlator.cmod.core.ExeIconExtractor;
import com.winlator.cmod.core.ExecutableKind;
import com.winlator.cmod.core.FileTransfer;
import com.winlator.cmod.core.FileUtils;
import com.winlator.cmod.core.StringUtils;
import com.winlator.cmod.core.WineUtils;
import com.winlator.cmod.core.WineInfo;
import com.winlator.cmod.core.WindowsExecutable;
import com.winlator.cmod.ui.FileManagerLandscapeNavHost;
import com.winlator.cmod.ui.theme.WinlatorLegacyTheme;
import com.winlator.cmod.xenvironment.ImageFs;

import java.io.File;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class FileManagerFragment extends Fragment {
    private static final String ARG_CLIPBOARD_PATHS = "clipboard_paths";
    private static final String ARG_START_PATH = "start_path";
    private static final String ARG_DRIVE_ROOT = "drive_root";
    private static final String ARG_FOLDER_REQUEST = "folder_request";
    private static final String ARG_GAME_FOLDER = "game_folder";
    private static final String ARG_GAME_CONTAINER = "game_container";
    public static final String RESULT_FOLDER_PATH = "folder_path";
    private View chooseFolderButton;

    private RecyclerView recyclerView;
    private TextView tvCurrentPath;
    private LinearLayout llDriveSelect;
    private LinearLayout driveOptionsPanel;
    private ImageView ivDriveIcon;
    private TextView tvDriveName;
    private TextView tvDriveStorage;
    private ProgressBar pbDriveStorage;
    private List<File> discoveredExternalStorageRoots;
    private File currentDir;
    private File currentDriveRoot;
    /** Opened from a game: its folder and container. The drives offered are those of the game's runtime, and "Game" comes back to its folder. */
    private File gameFolder;
    private Container gameContainer;
    private FileAdapter adapter;
    private ContainerManager containerManager;
    private View fileActions;
    private final ArrayList<File> clipboardFiles = new ArrayList<>();
    /** What is ticked in the folder on screen; null while nothing is being selected. */
    private java.util.LinkedHashSet<File> selection;
    private boolean isCutOperation = false;
    private AlertDialog progressDialog;
    private ProgressBar progressBar;
    private TextView progressText;
    private TextView progressPercent;
    private volatile boolean isOperationCancelled = false;

    private interface ContainerAction {
        void onContainerSelected(Container container);
    }

    /** A file manager for choosing the exe of a new game: "Add this game" hands the path to {@link MainActivity#onGamePicked}. */
    public static FileManagerFragment forNewGame() {
        FileManagerFragment fragment = new FileManagerFragment();
        Bundle args = new Bundle();
        args.putBoolean("pick_game", true);
        fragment.setArguments(args);
        return fragment;
    }

    /** As {@link #forNewGame()}, opened in the given folder (the game's own folder, when its program has to be picked). */
    public static FileManagerFragment forNewGame(File startDir) {
        FileManagerFragment fragment = forNewGame();
        if (startDir != null) fragment.getArguments().putString(ARG_START_PATH, startDir.getAbsolutePath());
        return fragment;
    }

    private boolean pickingGame() {
        return getArguments() != null && getArguments().getBoolean("pick_game", false);
    }

    /** Reuses the game browser to choose a directory without running or changing files. */
    public static FileManagerFragment forFolderSelection(File startDir, String requestKey) {
        FileManagerFragment fragment = new FileManagerFragment();
        Bundle args = new Bundle();
        args.putString(ARG_FOLDER_REQUEST, requestKey);
        if (startDir != null) args.putString(ARG_START_PATH, startDir.getAbsolutePath());
        fragment.setArguments(args);
        return fragment;
    }

    private boolean pickingFolder() {
        return getArguments() != null && getArguments().containsKey(ARG_FOLDER_REQUEST);
    }

    private void installFolderSelection(View view) {
        if (!pickingFolder()) return;
        LinearLayout bar = new LinearLayout(requireContext());
        bar.setOrientation(LinearLayout.HORIZONTAL);
        android.widget.Button cancel = new androidx.appcompat.widget.AppCompatButton(requireContext());
        cancel.setText(R.string.cancel);
        cancel.setOnClickListener(v -> getParentFragmentManager().popBackStack());
        android.widget.Button choose = new androidx.appcompat.widget.AppCompatButton(requireContext());
        choose.setText(R.string.use_this_folder);
        choose.setEnabled(false);
        choose.setOnClickListener(v -> {
            if (currentDir == null || !currentDir.canWrite()) return;
            Bundle result = new Bundle();
            result.putString(RESULT_FOLDER_PATH, currentDir.getAbsolutePath());
            getParentFragmentManager().setFragmentResult(
                    requireArguments().getString(ARG_FOLDER_REQUEST), result);
            getParentFragmentManager().popBackStack();
        });
        chooseFolderButton = choose;
        bar.addView(cancel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams chooseParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        chooseParams.setMarginStart(dp(8));
        bar.addView(choose, chooseParams);
        ((LinearLayout) view.findViewById(R.id.FileManagerHeader)).addView(bar, 0);
    }

    /** A file manager whose "run" and "add shortcut" actions go to the given Wine container without asking. */
    public static FileManagerFragment forContainer(int containerId) {
        FileManagerFragment fragment = new FileManagerFragment();
        Bundle args = new Bundle();
        args.putInt("container_id", containerId);
        fragment.setArguments(args);
        return fragment;
    }

    /**
     * The file manager opened in a game's folder. It offers the drives of the game's runtime only (a Linux game's container and the shared
     * storage; a Windows game's C:, D: and Z:) and "Game", which comes back to the game's folder from wherever one has gone.
     */
    public static FileManagerFragment forGame(File gameFolder, Container container) {
        FileManagerFragment fragment = new FileManagerFragment();
        Bundle args = new Bundle();
        args.putString(ARG_START_PATH, gameFolder.getAbsolutePath());
        args.putString(ARG_GAME_FOLDER, gameFolder.getAbsolutePath());
        if (container != null) args.putInt(ARG_GAME_CONTAINER, container.id);
        fragment.setArguments(args);
        return fragment;
    }

    public static FileManagerFragment forContainerFiles(Container container) {
        FileManagerFragment fragment = forContainer(container.id);
        Bundle args = fragment.requireArguments();
        File start = container.isLinux() ? container.getLinuxHomeDir() : container.getRootDir();
        if (!start.isDirectory()) start = container.getRootDir();
        args.putString(ARG_START_PATH, start.getAbsolutePath());
        args.putString(ARG_DRIVE_ROOT, container.getRootDir().getAbsolutePath());
        return fragment;
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        containerManager = new ContainerManager(requireContext());
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        if (getActivity() != null && ((AppCompatActivity) getActivity()).getSupportActionBar() != null) {
            ((AppCompatActivity) getActivity()).getSupportActionBar().setTitle("File Manager");
        }
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.file_manager_fragment, container, false);
        installLandscapeNavigation(view);

        tvCurrentPath = view.findViewById(R.id.TVCurrentPath);
        recyclerView = view.findViewById(R.id.RecyclerViewFiles);
        llDriveSelect = view.findViewById(R.id.LLDriveSelect);
        driveOptionsPanel = view.findViewById(R.id.DriveOptionsPanel);
        ivDriveIcon = view.findViewById(R.id.IVDriveIcon);
        tvDriveName = view.findViewById(R.id.TVDriveName);
        tvDriveStorage = view.findViewById(R.id.TVDriveStorage);
        pbDriveStorage = view.findViewById(R.id.PBDriveStorage);

        View up = view.findViewById(R.id.BTUpDir);
        if (up != null) up.setOnClickListener(v -> navigateUp());
        if (llDriveSelect != null) llDriveSelect.setOnClickListener(v -> toggleDriveOptions());

        installFileActions(view);

        recyclerView.setLayoutManager(new LinearLayoutManager(requireContext()));
        installFolderSelection(view);

        Bundle args = getArguments();
        File startDir = null;
        if (args != null) {
            List<String> clipboardPaths = args.getStringArrayList(ARG_CLIPBOARD_PATHS);
            clipboardFiles.clear();
            if (clipboardPaths != null) for (String path : clipboardPaths) clipboardFiles.add(new File(path));
            isCutOperation = args.getBoolean("clipboard_cut", false);
            String startPath = args.getString(ARG_START_PATH, "");
            String rootPath = args.getString(ARG_DRIVE_ROOT, "");
            if (!startPath.isEmpty()) startDir = new File(startPath);
            if (!rootPath.isEmpty()) currentDriveRoot = new File(rootPath);
            String gamePath = args.getString(ARG_GAME_FOLDER, "");
            gameContainer = containerManager.getContainerById(args.getInt(ARG_GAME_CONTAINER, -1));
            // Without the game's container there is no runtime to show the drives of: the file manager is the general one.
            if (!gamePath.isEmpty() && gameContainer != null) gameFolder = new File(gamePath);
        }

        if (startDir == null || !startDir.exists() || !startDir.isDirectory()) {
            startDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            if (!startDir.exists()) startDir = Environment.getExternalStorageDirectory();
        }
        if (currentDriveRoot == null || !currentDriveRoot.exists()) currentDriveRoot = inferDriveRoot(startDir);

        loadDirectory(startDir);
        populateDriveOptions();
        return view;
    }

    @Override
    public void onResume() {
        super.onResume();
        updateLandscapeChrome();
    }

    @Override
    public void onPause() {
        clearToolbarActions();
        super.onPause();
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (!isAdded() || currentDir == null) return;

        Bundle args = getArguments() == null ? new Bundle() : new Bundle(getArguments());
        args.putString(ARG_START_PATH, currentDir.getAbsolutePath());
        if (currentDriveRoot != null) args.putString(ARG_DRIVE_ROOT, currentDriveRoot.getAbsolutePath());

        FileManagerFragment replacement = new FileManagerFragment();
        replacement.setArguments(args);
        getParentFragmentManager().beginTransaction()
                .setReorderingAllowed(true)
                .replace(R.id.FLFragmentContainer, replacement)
                .commitAllowingStateLoss();
    }

    private boolean isLandscape() {
        return getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
    }

    private void installLandscapeNavigation(View view) {
        if (!isLandscape() || !(requireActivity() instanceof MainActivity)) return;
        View rootView = view.findViewById(R.id.FileManagerRoot);
        View content = view.findViewById(R.id.FileManagerContent);
        if (!(rootView instanceof android.widget.FrameLayout) || content == null) return;

        android.widget.FrameLayout root = (android.widget.FrameLayout) rootView;
        View navigation = FileManagerLandscapeNavHost.create((MainActivity) requireActivity());
        android.widget.FrameLayout.LayoutParams navParams = new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(54), Gravity.TOP);
        root.addView(navigation, 0, navParams);

        ViewGroup.LayoutParams rawParams = content.getLayoutParams();
        if (rawParams instanceof android.widget.FrameLayout.LayoutParams) {
            android.widget.FrameLayout.LayoutParams contentParams =
                    (android.widget.FrameLayout.LayoutParams) rawParams;
            contentParams.topMargin = dp(54);
            content.setLayoutParams(contentParams);
        }
    }

    private void updateLandscapeChrome() {
        if (!(requireActivity() instanceof MainActivity)) return;
        MainActivity activity = (MainActivity) requireActivity();
        boolean landscape = isLandscape();
        activity.setBottomNavigationVisible(true);
        activity.setMainToolbarVisible(!landscape);

        Toolbar toolbar = activity.findViewById(R.id.Toolbar);
        if (toolbar != null) toolbar.getMenu().clear();
    }

    private void addToolbarDestination(Menu menu, int id, int icon, String title, int destination) {
        MenuItem item = menu.add(Menu.NONE, id, Menu.NONE, title);
        item.setIcon(icon);
        item.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        item.setOnMenuItemClickListener(clicked -> {
            clearToolbarActions();
            if (requireActivity() instanceof MainActivity) {
                MainActivity activity = (MainActivity) requireActivity();
                activity.setBottomNavigationVisible(true);
                activity.navigateToMainDestination(destination);
            }
            return true;
        });
    }

    private void clearToolbarActions() {
        if (!isAdded()) return;
        Toolbar toolbar = requireActivity().findViewById(R.id.Toolbar);
        if (toolbar != null) toolbar.getMenu().clear();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable roundedBackground(int color, int radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radiusDp));
        return drawable;
    }

    private String normalizeFilePath(String path) {
        if (path == null) return "";
        try {
            return new File(path).getCanonicalPath();
        } catch (IOException e) {
            return new File(path).getAbsolutePath();
        }
    }

    private boolean samePath(File first, File second) {
        if (first == null || second == null) return false;
        return normalizeFilePath(first.getAbsolutePath()).equals(normalizeFilePath(second.getAbsolutePath()));
    }

    private boolean isWithinRoot(File file, File root) {
        if (file == null || root == null) return true;
        String filePath = normalizeFilePath(file.getAbsolutePath());
        String rootPath = normalizeFilePath(root.getAbsolutePath());
        return filePath.equals(rootPath) || filePath.startsWith(rootPath + File.separator);
    }

    private void toggleDriveOptions() {
        if (driveOptionsPanel == null) return;
        boolean opening = driveOptionsPanel.getVisibility() != View.VISIBLE;
        if (opening) populateDriveOptions();
        driveOptionsPanel.setVisibility(opening ? View.VISIBLE : View.GONE);
        View arrow = getView() != null ? getView().findViewById(R.id.IVDriveArrow) : null;
        if (arrow != null) arrow.animate().rotation(opening ? 180f : 0f).setDuration(120).start();
    }

    private void collapseDriveOptions() {
        if (driveOptionsPanel != null) driveOptionsPanel.setVisibility(View.GONE);
        View arrow = getView() != null ? getView().findViewById(R.id.IVDriveArrow) : null;
        if (arrow != null) arrow.animate().rotation(0f).setDuration(100).start();
    }

    private View createDriveOptionRow(String titleText, String subtitleText, boolean selected, Runnable action) {
        LinearLayout row = new LinearLayout(requireContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(8), dp(10), dp(8));
        row.setMinimumHeight(dp(52));
        row.setClickable(true);
        row.setFocusable(true);
        if (selected) {
            row.setBackground(roundedBackground(WinlatorLegacyTheme.surfaceVariant(requireContext()), 11));
        }

        LinearLayout labels = new LinearLayout(requireContext());
        labels.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams labelsLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);

        TextView title = new TextView(requireContext());
        title.setText(titleText);
        title.setTextSize(15);
        title.setTypeface(title.getTypeface(), android.graphics.Typeface.BOLD);
        title.setTextColor(WinlatorLegacyTheme.onSurface(requireContext()));
        labels.addView(title);

        if (subtitleText != null && !subtitleText.isEmpty()) {
            TextView subtitle = new TextView(requireContext());
            subtitle.setText(subtitleText);
            subtitle.setTextSize(12);
            subtitle.setTextColor(WinlatorLegacyTheme.onSurfaceVariant(requireContext()));
            subtitle.setPadding(0, dp(1), 0, 0);
            labels.addView(subtitle);
        }
        row.addView(labels, labelsLp);

        if (selected) {
            TextView check = new TextView(requireContext());
            check.setText("✓");
            check.setTextSize(18);
            check.setGravity(Gravity.CENTER);
            check.setTextColor(WinlatorLegacyTheme.onSurface(requireContext()));
            row.addView(check, new LinearLayout.LayoutParams(dp(34), dp(34)));
        }

        row.setOnClickListener(v -> {
            collapseDriveOptions();
            action.run();
        });
        return row;
    }

    private List<File> getExternalStorageRoots() {
        ArrayList<File> result = new ArrayList<>();
        java.util.LinkedHashMap<String, File> roots = new java.util.LinkedHashMap<>();
        String primaryPath = normalizeFilePath(Environment.getExternalStorageDirectory().getAbsolutePath());

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            android.os.storage.StorageManager storageManager =
                    (android.os.storage.StorageManager) requireContext().getSystemService(Context.STORAGE_SERVICE);
            if (storageManager != null) {
                for (android.os.storage.StorageVolume volume : storageManager.getStorageVolumes()) {
                    if (volume.isPrimary()) continue;
                    File directory = volume.getDirectory();
                    if (directory != null && directory.exists()) {
                        roots.put(normalizeFilePath(directory.getAbsolutePath()), directory);
                    }
                }
            }
        }

        File[] appExternalDirs = requireContext().getExternalFilesDirs(null);
        if (appExternalDirs != null) {
            for (File appDir : appExternalDirs) {
                if (appDir == null) continue;
                File cursor = appDir;
                while (cursor != null && cursor.getParentFile() != null) {
                    File parent = cursor.getParentFile();
                    if ("/storage".equals(parent.getAbsolutePath())) {
                        String path = normalizeFilePath(cursor.getAbsolutePath());
                        if (!path.equals(primaryPath)) roots.put(path, cursor);
                        break;
                    }
                    cursor = parent;
                }
            }
        }

        File[] entries = new File("/storage").listFiles();
        if (entries != null) {
            for (File entry : entries) {
                String name = entry.getName();
                if (!entry.isDirectory() || name.equals("emulated") || name.equals("self")) continue;
                String path = normalizeFilePath(entry.getAbsolutePath());
                if (!path.equals(primaryPath) && entry.exists()) roots.put(path, entry);
            }
        }

        result.addAll(roots.values());
        result.sort((a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        return result;
    }

    private void discoverExternalStorage() {
        discoveredExternalStorageRoots = getExternalStorageRoots();
        populateDriveOptions();
        if (driveOptionsPanel != null) driveOptionsPanel.setVisibility(View.VISIBLE);
        View arrow = getView() != null ? getView().findViewById(R.id.IVDriveArrow) : null;
        if (arrow != null) arrow.setRotation(180f);
        if (discoveredExternalStorageRoots.isEmpty()) {
            Toast.makeText(getContext(), "No external storage found", Toast.LENGTH_SHORT).show();
        }
    }

    /** The drives of a game's runtime, and "Game". */
    private void populateGameDriveOptions() {
        File shared = Environment.getExternalStorageDirectory();
        File downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        File sharedTarget = downloads.exists() ? downloads : shared;
        boolean inGame = isWithinRoot(currentDir, gameFolder);
        File gameDrive = inferDriveRoot(gameFolder);
        driveOptionsPanel.addView(createDriveOptionRow("Game", gameFolder.getName(), inGame, () -> openDrive(gameFolder, gameDrive)));

        if (gameContainer.isLinux()) {
            File home = gameContainer.getLinuxHomeDir();
            if (!home.isDirectory()) home = gameContainer.getRootDir();
            final File homeTarget = home;
            driveOptionsPanel.addView(createDriveOptionRow(gameContainer.getName(), "Linux container",
                    !inGame && samePath(currentDriveRoot, gameContainer.getRootDir()), () -> openDrive(homeTarget, gameContainer.getRootDir())));
            driveOptionsPanel.addView(createDriveOptionRow("Shared storage", "Downloads, documents",
                    !inGame && samePath(currentDriveRoot, shared), () -> openDrive(sharedTarget, shared)));
        } else {
            boolean inDriveC = !inGame && currentDir != null && normalizeFilePath(currentDir.getAbsolutePath()).contains("/.wine/drive_c");
            driveOptionsPanel.addView(createDriveOptionRow("Drive C:", gameContainer.getName(), inDriveC,
                    () -> navigateToContainerDriveC(gameContainer)));
            driveOptionsPanel.addView(createDriveOptionRow("Drive D:", "Downloads",
                    !inGame && samePath(currentDriveRoot, shared), () -> openDrive(sharedTarget, shared)));
            File rootFs = new File(requireContext().getFilesDir(), "imagefs");
            driveOptionsPanel.addView(createDriveOptionRow("Drive Z:", "RootFS", !inGame && !inDriveC && samePath(currentDriveRoot, rootFs), () -> {
                if (rootFs.exists()) openDrive(rootFs, rootFs);
                else Toast.makeText(getContext(), "RootFS not found", Toast.LENGTH_SHORT).show();
            }));
        }

        if (discoveredExternalStorageRoots != null) {
            for (File external : discoveredExternalStorageRoots) {
                driveOptionsPanel.addView(createDriveOptionRow(
                        "External Storage", external.getName(), samePath(currentDriveRoot, external), () -> openDrive(external, external)));
            }
        }
        driveOptionsPanel.addView(createDriveOptionRow(
                "Add External Storage",
                discoveredExternalStorageRoots == null ? "Find SD card or USB storage" : "Scan again",
                false,
                this::discoverExternalStorage));
    }

    private void populateDriveOptions() {
        if (driveOptionsPanel == null) return;
        driveOptionsPanel.removeAllViews();
        if (gameFolder != null) {
            populateGameDriveOptions();
            return;
        }

        File dRoot = Environment.getExternalStorageDirectory();
        File downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        File dTarget = downloads.exists() ? downloads : dRoot;
        for (Container container : containerManager.getContainers()) {
            File folder = container.isLinux() ? container.getLinuxHomeDir() : container.getRootDir();
            if (!folder.isDirectory()) folder = container.getRootDir();
            final File target = folder;
            driveOptionsPanel.addView(createDriveOptionRow(
                    container.getName(), container.isLinux() ? "Linux container" : "Windows container",
                    samePath(currentDriveRoot, container.getRootDir()),
                    () -> openDrive(target, container.getRootDir())));
        }
        driveOptionsPanel.addView(createDriveOptionRow(
                "Drive D:", "Downloads", samePath(currentDriveRoot, dRoot), () -> openDrive(dTarget, dRoot)));

        boolean inDriveC = currentDir != null && normalizeFilePath(currentDir.getAbsolutePath()).contains("/.wine/drive_c");
        driveOptionsPanel.addView(createDriveOptionRow(
                "Drive C:", "Wine System", inDriveC, this::handleDriveCSelection));

        File rootFs = new File(requireContext().getFilesDir(), "imagefs");
        driveOptionsPanel.addView(createDriveOptionRow(
                "Drive Z:", "RootFS", samePath(currentDriveRoot, rootFs), () -> {
                    if (rootFs.exists()) openDrive(rootFs, rootFs);
                    else Toast.makeText(getContext(), "RootFS not found", Toast.LENGTH_SHORT).show();
                }));

        if (discoveredExternalStorageRoots != null) {
            for (File external : discoveredExternalStorageRoots) {
                driveOptionsPanel.addView(createDriveOptionRow(
                        "External Storage", external.getName(), samePath(currentDriveRoot, external), () -> openDrive(external, external)));
            }
        }

        driveOptionsPanel.addView(createDriveOptionRow(
                "Add External Storage",
                discoveredExternalStorageRoots == null ? "Find SD card or USB storage" : "Scan again",
                false,
                this::discoverExternalStorage));
    }

    private void openDrive(File directory, File driveRoot) {
        if (directory == null || !directory.exists() || !directory.isDirectory() || !directory.canRead()) {
            Toast.makeText(getContext(), "Storage is not accessible", Toast.LENGTH_SHORT).show();
            return;
        }
        currentDriveRoot = driveRoot != null ? driveRoot : inferDriveRoot(directory);
        loadDirectory(directory);
        populateDriveOptions();
    }

    private File inferDriveRoot(File directory) {
        if (directory == null) return Environment.getExternalStorageDirectory();
        String path = normalizeFilePath(directory.getAbsolutePath());
        String primary = normalizeFilePath(Environment.getExternalStorageDirectory().getAbsolutePath());
        if (path.equals(primary) || path.startsWith(primary + File.separator)) {
            return Environment.getExternalStorageDirectory();
        }

        int driveCIndex = path.indexOf("/.wine/drive_c");
        if (driveCIndex >= 0) {
            return new File(path.substring(0, driveCIndex + "/.wine/drive_c".length()));
        }

        if (path.startsWith("/storage/")) {
            String rest = path.substring("/storage/".length());
            int slash = rest.indexOf('/');
            String volume = slash >= 0 ? rest.substring(0, slash) : rest;
            if (!volume.isEmpty() && !volume.equals("emulated") && !volume.equals("self")) {
                File external = new File("/storage/" + volume);
                if (external.exists()) return external;
            }
        }

        File imageFs = new File(requireContext().getFilesDir(), "imagefs");
        String imageFsPath = normalizeFilePath(imageFs.getAbsolutePath());
        if (path.equals(imageFsPath) || path.startsWith(imageFsPath + File.separator)) return imageFs;
        return directory;
    }

    private void updateStorageMeter() {
        if (tvDriveStorage == null || pbDriveStorage == null) return;
        File target = currentDriveRoot != null ? currentDriveRoot : currentDir;
        if (target == null || !target.exists()) return;

        try {
            StatFs stat = new StatFs(target.getAbsolutePath());
            long total = stat.getTotalBytes();
            long free = stat.getAvailableBytes();
            long used = Math.max(0L, total - free);
            int percent = total > 0 ? Math.min(100, Math.round((used * 100f) / total)) : 0;
            tvDriveStorage.setText(Formatter.formatShortFileSize(requireContext(), used) + " / " +
                    Formatter.formatShortFileSize(requireContext(), total));
            pbDriveStorage.setMax(100);
            pbDriveStorage.setProgress(percent);
        } catch (Exception ignored) {
            tvDriveStorage.setText("");
            pbDriveStorage.setProgress(0);
        }
    }

    private void handleDriveCSelection() {
        ArrayList<Container> containers = containerManager.getWineContainers();
        if (containers == null || containers.isEmpty()) {
            new AlertDialog.Builder(getContext())
                    .setTitle("No Containers")
                    .setMessage("You need to create a container first to access Drive C:.")
                    .setPositiveButton("OK", null)
                    .show();
            return;
        }

        if (containers.size() == 1) {
            navigateToContainerDriveC(containers.get(0));
        } else {
            String[] names = new String[containers.size()];
            for (int i = 0; i < containers.size(); i++) names[i] = containers.get(i).getName();
            new AlertDialog.Builder(getContext())
                    .setTitle("Select Container Drive C:")
                    .setItems(names, (dialog, which) -> navigateToContainerDriveC(containers.get(which)))
                    .show();
        }
    }

    private void navigateToContainerDriveC(Container container) {
        File driveC = new File(container.getRootDir(), ".wine/drive_c");
        File windowsDir = new File(driveC, "windows");
        if (driveC.exists() && driveC.isDirectory() && windowsDir.exists()) {
            openDrive(driveC, driveC);
            Toast.makeText(getContext(), "Opened C: (" + container.getName() + ")", Toast.LENGTH_SHORT).show();
        } else {
            new AlertDialog.Builder(getContext())
                    .setTitle("Drive C: Not Initialized")
                    .setMessage("The Wine system files (Drive C:) for '" + container.getName() + "' are missing.\n\n" +
                            "Please RUN this container once to generate the filesystem.")
                    .setPositiveButton("OK", null)
                    .show();
        }
    }

    private void navigateUp() {
        if (currentDir == null) return;
        if (currentDriveRoot != null && samePath(currentDir, currentDriveRoot)) {
            Toast.makeText(getContext(), "Drive root reached", Toast.LENGTH_SHORT).show();
            return;
        }

        File parent = currentDir.getParentFile();
        if (parent != null && parent.canRead() && isWithinRoot(parent, currentDriveRoot)) {
            loadDirectory(parent);
        } else {
            Toast.makeText(getContext(), "Drive root reached", Toast.LENGTH_SHORT).show();
        }
    }

    private void loadDirectory(File dir) {
        if (dir == null || !dir.exists() || !dir.isDirectory() || !dir.canRead()) {
            Toast.makeText(getContext(), "Folder is not accessible", Toast.LENGTH_SHORT).show();
            return;
        }

        currentDir = dir;
        selection = null;
        if (chooseFolderButton != null) chooseFolderButton.setEnabled(dir.canWrite());
        if (currentDriveRoot == null) currentDriveRoot = inferDriveRoot(dir);
        tvCurrentPath.setText(dir.getAbsolutePath());
        updateDriveButtonLabel(dir);
        updateStorageMeter();

        File[] files = dir.listFiles();
        List<File> fileList = new ArrayList<>();
        if (files != null) fileList.addAll(Arrays.asList(files));

        Collections.sort(fileList, (f1, f2) -> {
            if (f1.isDirectory() && !f2.isDirectory()) return -1;
            if (!f1.isDirectory() && f2.isDirectory()) return 1;
            if (!f1.isDirectory() && !f2.isDirectory()) {
                boolean isExe1 = isExecutable(f1);
                boolean isExe2 = isExecutable(f2);
                if (isExe1 && !isExe2) return -1;
                if (!isExe1 && isExe2) return 1;
            }
            return f1.getName().compareToIgnoreCase(f2.getName());
        });

        adapter = new FileAdapter(fileList);
        recyclerView.setAdapter(adapter);
        updateFileActions();
    }

    private void updateDriveButtonLabel(File dir) {
        if (tvDriveName == null || ivDriveIcon == null) return;

        if (gameFolder != null) {
            String path = normalizeFilePath(dir.getAbsolutePath());
            String primary = normalizeFilePath(Environment.getExternalStorageDirectory().getAbsolutePath());
            boolean shared = path.equals(primary) || path.startsWith(primary + File.separator);
            if (isWithinRoot(dir, gameFolder)) {
                tvDriveName.setText("Game");
                ivDriveIcon.setImageResource(R.drawable.ic_internal_storage);
            } else if (path.contains("/.wine/drive_c")) {
                tvDriveName.setText("Drive C:");
                ivDriveIcon.setImageResource(R.drawable.icon_wine);
            } else if (shared) {
                tvDriveName.setText(gameContainer.isLinux() ? "Shared storage" : "Drive D:");
                ivDriveIcon.setImageResource(R.drawable.ic_internal_storage);
            } else if (path.startsWith("/storage/") && !path.startsWith("/storage/emulated")) {
                tvDriveName.setText("External Storage");
                ivDriveIcon.setImageResource(R.drawable.ic_internal_storage);
            } else if (gameContainer.isLinux()) {
                tvDriveName.setText(gameContainer.getName());
                ivDriveIcon.setImageResource(android.R.drawable.ic_menu_manage);
            } else {
                tvDriveName.setText("Drive Z:");
                ivDriveIcon.setImageResource(android.R.drawable.ic_menu_manage);
            }
            return;
        }

        for (Container container : containerManager.getContainers()) {
            if (samePath(currentDriveRoot, container.getRootDir())) {
                tvDriveName.setText(container.getName());
                ivDriveIcon.setImageResource(container.isLinux()
                        ? android.R.drawable.ic_menu_manage : R.drawable.icon_wine);
                return;
            }
        }

        String path = normalizeFilePath(dir.getAbsolutePath());
        String primary = normalizeFilePath(Environment.getExternalStorageDirectory().getAbsolutePath());
        if (path.contains("/.wine/drive_c")) {
            tvDriveName.setText("Drive C:");
            ivDriveIcon.setImageResource(R.drawable.icon_wine);
        } else if (path.equals(primary) || path.startsWith(primary + File.separator)) {
            tvDriveName.setText("Drive D:");
            ivDriveIcon.setImageResource(R.drawable.ic_internal_storage);
        } else if (path.startsWith("/storage/") && !path.startsWith("/storage/emulated")) {
            tvDriveName.setText("External Storage");
            ivDriveIcon.setImageResource(R.drawable.ic_internal_storage);
        } else {
            tvDriveName.setText("Drive Z:");
            ivDriveIcon.setImageResource(android.R.drawable.ic_menu_manage);
        }
    }

    private void performContainerAction(File file, ContainerAction action) {
        ArrayList<Container> containers = containerManager.getWineContainers();
        if (isNativeArm64Executable(file)) {
            ContentsManager contents = new ContentsManager(requireContext());
            contents.syncContents();
            containers.removeIf(container -> !supportsNativeArm64(container, contents));
            if (containers.isEmpty()) {
                routeNativeAddGame(file);
                return;
            }
        }
        if (containers == null || containers.isEmpty()) {
            Toast.makeText(getContext(), "Create a container first!", Toast.LENGTH_SHORT).show();
            return;
        }

        int chosenId = getArguments() != null ? getArguments().getInt("container_id", -1) : -1;
        for (Container candidate : containers) {
            if (candidate.id == chosenId) {
                action.onContainerSelected(candidate);
                return;
            }
        }

        if (containers.size() == 1) {
            action.onContainerSelected(containers.get(0));
        } else {
            String[] names = new String[containers.size()];
            for (int i = 0; i < containers.size(); i++) names[i] = containers.get(i).getName();
            new AlertDialog.Builder(getContext())
                    .setTitle("Select Container")
                    .setItems(names, (dialog, which) -> action.onContainerSelected(containers.get(which)))
                    .show();
        }
    }

    private boolean isNativeArm64Executable(File file) {
        return ExecutableKind.windowsArchitecture(file) == WindowsExecutable.Architecture.ARM64;
    }

    private boolean supportsNativeArm64(Container container, ContentsManager contents) {
        return WineInfo.NATIVE_ARM64_CONTAINER_VALUE.equals(container.getExtra(WineInfo.NATIVE_ARM64_CONTAINER_KEY))
                && WineInfo.fromIdentifier(requireContext(), contents, container.getWineVersion()).supportsNativeArm64();
    }

    /** ARM64 creation uses the same runtime/profile checks as Library > Add Game, including from a container browser. */
    private boolean routeNativeAddGame(File file) {
        if (!isNativeArm64Executable(file)) return false;
        if (requireActivity() instanceof MainActivity) {
            ((MainActivity) requireActivity()).onGamePicked(file);
        } else {
            Toast.makeText(requireContext(), "Add this executable from Library > Add Game and choose a Windows ARM64 native environment.",
                    Toast.LENGTH_LONG).show();
        }
        return true;
    }

    private String getContainerWineHome(Container container) {
        File imagefs = new File(requireContext().getFilesDir(), "imagefs");
        String imagefsPath = normalizeFilePath(imagefs.getAbsolutePath());
        String rootPath = normalizeFilePath(container.getRootDir().getAbsolutePath());
        return rootPath.startsWith(imagefsPath)
                ? rootPath.substring(imagefsPath.length())
                : "/home/" + ImageFs.USER;
    }

    private String toDesktopWindowsPath(File file, Container container) {
        String filePath = normalizeFilePath(file.getAbsolutePath());
        File driveC = new File(container.getRootDir(), ".wine/drive_c");
        String driveCPath = normalizeFilePath(driveC.getAbsolutePath());
        if (filePath.equals(driveCPath) || filePath.startsWith(driveCPath + File.separator)) {
            String rel = filePath.substring(driveCPath.length()).replace(File.separatorChar, '\\');
            while (rel.startsWith("\\")) rel = rel.substring(1);
            return "C:\\" + rel;
        }

        for (String[] drive : container.drivesIterator()) {
            if (drive == null || drive.length < 2 || drive[0] == null || drive[1] == null) continue;
            String driveLetter = drive[0].replace(":", "").trim();
            String drivePath = normalizeFilePath(drive[1]);
            if (driveLetter.isEmpty() || drivePath.isEmpty()) continue;
            if (filePath.equals(drivePath) || filePath.startsWith(drivePath + File.separator)) {
                String relativePath = filePath.substring(drivePath.length()).replace(File.separatorChar, '\\');
                while (relativePath.startsWith("\\")) relativePath = relativePath.substring(1);
                return driveLetter.toUpperCase(Locale.ENGLISH) + ":\\" + relativePath;
            }
        }

        File downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        String downloadsPath = normalizeFilePath(downloadsDir.getAbsolutePath());
        if (filePath.equals(downloadsPath) || filePath.startsWith(downloadsPath + File.separator)) {
            String relativePath = filePath.substring(downloadsPath.length()).replace(File.separatorChar, '\\');
            while (relativePath.startsWith("\\")) relativePath = relativePath.substring(1);
            return "D:\\" + relativePath;
        }

        String externalPath = normalizeFilePath(Environment.getExternalStorageDirectory().getAbsolutePath());
        if (filePath.equals(externalPath) || filePath.startsWith(externalPath + File.separator)) {
            String relativePath = filePath.substring(externalPath.length()).replace(File.separatorChar, '\\');
            while (relativePath.startsWith("\\")) relativePath = relativePath.substring(1);
            return "D:\\" + relativePath;
        }
        return "Z:" + filePath.replace('/', '\\');
    }

    private String toDesktopPath(File file, Container container) {
        File parent = file.getParentFile();
        if (parent == null) return "";
        String parentPath = normalizeFilePath(parent.getAbsolutePath());

        for (String[] drive : container.drivesIterator()) {
            if (drive == null || drive.length < 2 || drive[0] == null || drive[1] == null) continue;
            String driveLetter = drive[0].replace(":", "").trim();
            String drivePath = normalizeFilePath(drive[1]);
            if (driveLetter.isEmpty() || drivePath.isEmpty()) continue;
            if (parentPath.equals(drivePath) || parentPath.startsWith(drivePath + File.separator)) {
                String relativePath = parentPath.substring(drivePath.length()).replace(File.separatorChar, '/');
                while (relativePath.startsWith("/")) relativePath = relativePath.substring(1);
                String basePath = getContainerWineHome(container) + "/.wine/dosdevices/" +
                        driveLetter.toLowerCase(Locale.ENGLISH) + ":";
                return relativePath.isEmpty() ? basePath : basePath + "/" + relativePath;
            }
        }

        File downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        String downloadsPath = normalizeFilePath(downloadsDir.getAbsolutePath());
        if (parentPath.equals(downloadsPath) || parentPath.startsWith(downloadsPath + File.separator)) {
            String relativePath = parentPath.substring(downloadsPath.length()).replace(File.separatorChar, '/');
            while (relativePath.startsWith("/")) relativePath = relativePath.substring(1);
            String dBase = getContainerWineHome(container) + "/.wine/dosdevices/d:";
            return relativePath.isEmpty() ? dBase : dBase + "/" + relativePath;
        }

        String externalPath = normalizeFilePath(Environment.getExternalStorageDirectory().getAbsolutePath());
        if (parentPath.equals(externalPath) || parentPath.startsWith(externalPath + File.separator)) {
            String relativePath = parentPath.substring(externalPath.length()).replace(File.separatorChar, '/');
            while (relativePath.startsWith("/")) relativePath = relativePath.substring(1);
            String dBase = getContainerWineHome(container) + "/.wine/dosdevices/d:";
            return relativePath.isEmpty() ? dBase : dBase + "/" + relativePath;
        }
        return parentPath;
    }

    private void writeDesktopEntry(PrintWriter writer, String name, String execPath, String path, String icon, Container container) {
        writer.println("[Desktop Entry]");
        writer.println("Name=" + name);
        String escapedExecPath = StringUtils.escapeFileDOSPath(execPath);
        String winePrefix = getContainerWineHome(container) + "/.wine";
        writer.println("Exec=env WINEPREFIX=\"" + winePrefix + "\" wine " + escapedExecPath);
        writer.println("Type=Application");
        if (path != null && !path.isEmpty()) writer.println("Path=" + path);
        if (icon != null && !icon.isEmpty()) writer.println("Icon=" + icon);
        writer.println("container_id:" + container.id);
    }

    private void runFileDirectly(File file, Container container) {
        try {
            if (isNativeArm64Executable(file)) {
                ContentsManager contents = new ContentsManager(requireContext());
                contents.syncContents();
                if (!supportsNativeArm64(container, contents)) {
                    routeNativeAddGame(file);
                    return;
                }
            }
            if (!ShortcutWriter.ensureExternalStorageMapped(container, file)) {
                Toast.makeText(getContext(), "No free drive letter for external storage", Toast.LENGTH_LONG).show();
                return;
            }

            File tempShortcut = new File(requireContext().getCacheDir(), "temp_run.desktop");
            String winePrefix = getContainerWineHome(container) + "/.wine";

            try (PrintWriter writer = new PrintWriter(new FileWriter(tempShortcut))) {
                writer.println("[Desktop Entry]");
                writer.println("Name=" + file.getName());
                writer.println("Exec=env WINEPREFIX=\"" + winePrefix + "\" wine \"" + file.getAbsolutePath() + "\"");
                writer.println("Type=Application");
                writer.println("container_id:" + container.id);
            }

            Intent intent = new Intent();
            intent.setClassName(requireContext().getPackageName(), "com.winlator.cmod.XServerDisplayActivity");
            intent.putExtra("container_id", container.id);
            intent.putExtra("shortcut_path", tempShortcut.getAbsolutePath());
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(getContext(), "Error launching: " + e.getMessage(), Toast.LENGTH_LONG).show();
            e.printStackTrace();
        }
    }

    private void createShortcutDirectly(File file, Container container) {
        try {
            if (routeNativeAddGame(file)) return;
            if (!ShortcutWriter.ensureExternalStorageMapped(container, file)) {
                Toast.makeText(getContext(), "No free drive letter for external storage", Toast.LENGTH_LONG).show();
                return;
            }

            String displayName = ShortcutWriter.smartName(file);
            File shortcutsDir = container.getDesktopDir();
            if (!shortcutsDir.exists()) shortcutsDir.mkdirs();
            if (new File(shortcutsDir, displayName + ".desktop").exists()) {
                // Two versions of a game can have the same executable name: ask for another name for the new one.
                askNewShortcutName(shortcutsDir, displayName,
                        newName -> writeShortcut(file, container, newName));
                return;
            }
            writeShortcut(file, container, displayName);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private void askNewShortcutName(File shortcutsDir, String takenName, java.util.function.Consumer<String> onName) {
        final EditText input = new EditText(getContext());
        input.setSingleLine(true);
        // Offer a free name to start from: "Name (2)", "Name (3)" ...
        int n = 2;
        while (new File(shortcutsDir, takenName + " (" + n + ").desktop").exists()) n++;
        final String suggestion = takenName + " (" + n + ")";
        input.setText(suggestion);
        input.setSelection(suggestion.length());
        final AlertDialog dialog = new AlertDialog.Builder(getContext())
                .setTitle("This game already exists")
                .setMessage("A shortcut named \"" + takenName + "\" is already in this container. Give the new one a name.")
                .setView(input)
                .setPositiveButton("Add", null)
                .setNegativeButton("Cancel", null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String name = input.getText().toString().trim();
            if (name.isEmpty() || name.contains("/")) {
                input.setError("Enter a name");
            } else if (new File(shortcutsDir, name + ".desktop").exists()) {
                input.setError("This name is taken");
            } else {
                dialog.dismiss();
                onName.accept(name);
            }
        }));
        dialog.show();
    }

    private void writeShortcut(File file, Container container, String displayName) {
        if (routeNativeAddGame(file)) return;
        if (ShortcutWriter.write(requireContext(), file, container, displayName, null, null) != null) {
            Toast.makeText(getContext(), "Game added to Library!", Toast.LENGTH_SHORT).show();
        }
        else Toast.makeText(getContext(), "Could not add the game", Toast.LENGTH_LONG).show();
    }

    private void installFileActions(View view) {
        fileActions = view.findViewById(R.id.FileActions);
        fileActions.setBackground(roundedBackground(WinlatorLegacyTheme.surfaceVariant(requireContext()), 16));
        ((TextView) fileActions.findViewById(R.id.FileActionsTitle)).setTextColor(WinlatorLegacyTheme.onSurface(requireContext()));
        for (int id : new int[]{R.id.FileActionsAll, R.id.FileActionsCancel})
            ((TextView) fileActions.findViewById(id)).setTextColor(WinlatorLegacyTheme.onSurfaceVariant(requireContext()));
        for (int id : new int[]{R.id.FileActionsCopy, R.id.FileActionsMove, R.id.FileActionsDelete, R.id.FileActionsPaste}) {
            TextView button = fileActions.findViewById(id);
            button.setTextColor(WinlatorLegacyTheme.onPrimary(requireContext()));
            button.setBackground(roundedBackground(WinlatorLegacyTheme.primary(requireContext()), 10));
        }
        fileActions.findViewById(R.id.FileActionsAll).setOnClickListener(v -> selectAll());
        fileActions.findViewById(R.id.FileActionsCancel).setOnClickListener(v -> {
            if (!endSelection()) clearClipboard();
        });
        fileActions.findViewById(R.id.FileActionsCopy).setOnClickListener(v -> copyToClipboard(selectedFiles(), false));
        fileActions.findViewById(R.id.FileActionsMove).setOnClickListener(v -> copyToClipboard(selectedFiles(), true));
        fileActions.findViewById(R.id.FileActionsDelete).setOnClickListener(v -> confirmDelete(selectedFiles()));
        fileActions.findViewById(R.id.FileActionsPaste).setOnClickListener(v -> startPasteOperation());
        updateFileActions();
    }

    /** The bar at the bottom: what to do with the selection, or where the copied items go. */
    private void updateFileActions() {
        if (fileActions == null) return;
        boolean selecting = selection != null;
        boolean visible = selecting || !clipboardFiles.isEmpty();
        int count = selecting ? selection.size() : clipboardFiles.size();
        fileActions.setVisibility(visible ? View.VISIBLE : View.GONE);
        recyclerView.setPadding(0, recyclerView.getPaddingTop(), 0, dp(visible ? 124 : isLandscape() ? 12 : 92));
        if (!visible) return;
        int title = selecting ? R.plurals.files_selected : isCutOperation ? R.plurals.files_to_move : R.plurals.files_to_copy;
        ((TextView) fileActions.findViewById(R.id.FileActionsTitle)).setText(getResources().getQuantityString(title, count, count));
        fileActions.findViewById(R.id.FileActionsAll).setVisibility(selecting ? View.VISIBLE : View.GONE);
        fileActions.findViewById(R.id.FileActionsSelection).setVisibility(selecting ? View.VISIBLE : View.GONE);
        fileActions.findViewById(R.id.FileActionsPasteRow).setVisibility(selecting ? View.GONE : View.VISIBLE);
        for (int id : new int[]{R.id.FileActionsCopy, R.id.FileActionsMove, R.id.FileActionsDelete}) {
            View button = fileActions.findViewById(id);
            button.setEnabled(count > 0);
            button.setAlpha(count > 0 ? 1f : 0.4f);
        }
    }

    private void toggleSelected(File file) {
        if (pickingFolder()) return;
        if (selection == null) selection = new java.util.LinkedHashSet<>();
        if (!selection.remove(file)) selection.add(file);
        selectionChanged();
    }

    private void selectAll() {
        if (selection == null || adapter == null) return;
        if (selection.size() == adapter.files.size()) selection.clear();
        else selection.addAll(adapter.files);
        selectionChanged();
    }

    private void selectionChanged() {
        if (adapter != null) adapter.notifyDataSetChanged();
        updateFileActions();
    }

    private List<File> selectedFiles() {
        return selection == null ? new ArrayList<>() : new ArrayList<>(selection);
    }

    /** True when something was being selected and no longer is: the Back key does this first. */
    public boolean endSelection() {
        if (selection == null) return false;
        selection = null;
        selectionChanged();
        return true;
    }

    private void copyToClipboard(List<File> files, boolean isCut) {
        if (files.isEmpty()) return;
        clipboardFiles.clear();
        clipboardFiles.addAll(files);
        isCutOperation = isCut;
        if (getArguments() == null) setArguments(new Bundle());
        ArrayList<String> paths = new ArrayList<>();
        for (File file : files) paths.add(file.getAbsolutePath());
        requireArguments().putStringArrayList(ARG_CLIPBOARD_PATHS, paths);
        requireArguments().putBoolean("clipboard_cut", isCut);
        if (!endSelection()) updateFileActions();
    }

    private void clearClipboard() {
        clipboardFiles.clear();
        if (getArguments() != null) getArguments().remove(ARG_CLIPBOARD_PATHS);
        updateFileActions();
    }

    private void startPasteOperation() {
        List<File> sources = new ArrayList<>();
        for (File file : clipboardFiles) if (file.exists() || java.nio.file.Files.isSymbolicLink(file.toPath())) sources.add(file);
        if (sources.isEmpty()) {
            Toast.makeText(getContext(), "Nothing to paste", Toast.LENGTH_SHORT).show();
            clearClipboard();
            return;
        }

        List<String> taken = new ArrayList<>();
        for (File source : sources) {
            File dest = new File(currentDir, source.getName());
            if (samePath(source, dest) || (source.isDirectory() && isWithinRoot(dest, source)) || isWithinRoot(source, dest)) {
                Toast.makeText(getContext(), "Choose a destination outside the source folder", Toast.LENGTH_LONG).show();
                return;
            }
            if (dest.exists()) taken.add(dest.getName());
        }
        if (taken.isEmpty()) {
            executePaste(sources, FileTransfer.Conflict.RENAME);
            return;
        }
        new AlertDialog.Builder(getContext())
                .setTitle("File Conflict")
                .setMessage(taken.size() == 1 ? "The destination \"" + taken.get(0) + "\" already exists."
                        : taken.size() + " of the items already exist here: " + String.join(", ", taken.subList(0, Math.min(5, taken.size()))) + (taken.size() > 5 ? "..." : ""))
                .setPositiveButton("Replace", (dialog, which) -> executePaste(sources, FileTransfer.Conflict.REPLACE))
                .setNeutralButton("Rename", (dialog, which) -> executePaste(sources, FileTransfer.Conflict.RENAME))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void executePaste(List<File> sources, FileTransfer.Conflict conflict) {
        final boolean move = isCutOperation;
        final File directory = currentDir;
        final Context context = requireContext().getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());
        showProgressDialog(move ? "Moving..." : "Copying...");
        isOperationCancelled = false;
        long[] shown = {0};
        FileTransfer transfer = new FileTransfer(move, conflict, () -> isOperationCancelled, (done, total) -> {
            long now = android.os.SystemClock.uptimeMillis();
            if (now - shown[0] < 100) return;
            shown[0] = now;
            updateProgress(done, total);
        });
        new Thread(() -> {
            String error = null;
            try {
                transfer.run(sources, directory);
            } catch (Exception e) {
                error = e.getMessage() == null ? e.toString() : e.getMessage();
            }
            String message = error != null ? "Error: " + error + ". Source preserved." : isOperationCancelled ? "Cancelled" : "Success!";
            if (transfer.finished() > 0 && transfer.finished() < sources.size())
                message += " " + transfer.finished() + " of " + sources.size() + " items are done.";
            String text = message;
            boolean complete = transfer.finished() == sources.size();
            main.post(() -> {
                dismissProgressDialog();
                Toast.makeText(context, text, complete ? Toast.LENGTH_SHORT : Toast.LENGTH_LONG).show();
                if (!isAdded()) return;
                if (complete && move) clearClipboard();
                loadDirectory(currentDir);
            });
        }).start();
    }

    private void confirmDelete(List<File> files) {
        if (files.isEmpty()) return;
        String what = files.size() == 1 ? files.get(0).getName() : files.size() + " items";
        new AlertDialog.Builder(getContext())
                .setTitle("Delete")
                .setMessage("Are you sure you want to delete " + what + "?")
                .setPositiveButton("Yes", (d, w) -> {
                    boolean deleted = true;
                    for (File file : files) deleted &= FileTransfer.delete(file);
                    if (!deleted) Toast.makeText(getContext(), "Some files could not be deleted", Toast.LENGTH_LONG).show();
                    loadDirectory(currentDir);
                })
                .setNegativeButton("No", null)
                .show();
    }

    private void showProgressDialog(String title) {
        AlertDialog.Builder builder = new AlertDialog.Builder(getContext());
        builder.setTitle(title);
        builder.setCancelable(false);

        LinearLayout layout = new LinearLayout(getContext());
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(50, 40, 50, 20);

        progressPercent = new TextView(getContext());
        progressPercent.setText("0%");
        progressPercent.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        progressPercent.setTextSize(18);
        layout.addView(progressPercent);

        progressBar = new ProgressBar(getContext(), null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setIndeterminate(false);
        progressBar.setMax(100);
        layout.addView(progressBar);

        progressText = new TextView(getContext());
        progressText.setText("Calculating...");
        progressText.setPadding(0, 20, 0, 0);
        layout.addView(progressText);

        builder.setView(layout);
        builder.setNegativeButton("Cancel", (d, w) -> isOperationCancelled = true);
        progressDialog = builder.create();
        progressDialog.show();
    }

    private void dismissProgressDialog() {
        if (progressDialog != null && progressDialog.isShowing()) progressDialog.dismiss();
    }

    private void updateProgress(long current, long total) {
        int percent = total > 0 ? (int) ((current * 100) / total) : 0;
        final String status = formatSize(current) + " / " + formatSize(total);
        new Handler(Looper.getMainLooper()).post(() -> {
            if (progressBar != null) progressBar.setProgress(percent);
            if (progressPercent != null) progressPercent.setText(percent + "%");
            if (progressText != null) progressText.setText(status);
        });
    }

    private void renameFile(File file) {
        AlertDialog.Builder builder = new AlertDialog.Builder(getContext());
        builder.setTitle("Rename");
        final EditText input = new EditText(getContext());
        input.setText(file.getName());
        builder.setView(input);
        builder.setPositiveButton("OK", (dialog, which) -> {
            String newName = input.getText().toString();
            File newFile = new File(file.getParent(), newName);
            if (file.renameTo(newFile)) loadDirectory(currentDir);
            else Toast.makeText(getContext(), "Rename failed", Toast.LENGTH_SHORT).show();
        });
        builder.setNegativeButton("Cancel", null);
        builder.show();
    }

    private final java.util.HashMap<String, com.winlator.cmod.core.ExecutableKind> kinds = new java.util.HashMap<>();

    /** What the file runs on, read once per file and modification time (the list sorts and binds it many times). */
    private com.winlator.cmod.core.ExecutableKind kindOf(File f) {
        String key = f.getPath() + "|" + f.lastModified();
        com.winlator.cmod.core.ExecutableKind kind = kinds.get(key);
        if (kind == null) {
            kind = com.winlator.cmod.core.ExecutableKind.of(f);
            kinds.put(key, kind);
        }
        return kind;
    }

    /** A Windows program, or a Linux one (x86-64, 32-bit x86, ARM64, a script). */
    private boolean isExecutable(File f) {
        com.winlator.cmod.core.ExecutableKind kind = kindOf(f);
        // Linux programs are only for "Add game"; the file manager of a Wine container knows Windows programs only.
        return kind == com.winlator.cmod.core.ExecutableKind.WINDOWS || (kind != com.winlator.cmod.core.ExecutableKind.NONE && pickingGame());
    }

    private void showFileOptions(File file, View anchor) {
        PopupMenu popup = new PopupMenu(getContext(), anchor);
        if (pickingGame() && file.isDirectory() && requireActivity() instanceof MainActivity) {
            popup.getMenu().add("Add this game folder").setOnMenuItemClickListener(item -> {
                ((MainActivity) requireActivity()).onGameFolderPicked(file);
                return true;
            });
        }
        if (isExecutable(file)) {
            boolean windows = kindOf(file) == com.winlator.cmod.core.ExecutableKind.WINDOWS;
            if (!pickingGame() && windows) {
                popup.getMenu().add("Run / Open").setOnMenuItemClickListener(item -> {
                    performContainerAction(file, container -> runFileDirectly(file, container));
                    return true;
                });
            }
            popup.getMenu().add("Add this game").setOnMenuItemClickListener(item -> {
                if (pickingGame() && requireActivity() instanceof MainActivity) {
                    ((MainActivity) requireActivity()).onGamePicked(file);
                } else if (!routeNativeAddGame(file)) {
                    performContainerAction(file, container -> createShortcutDirectly(file, container));
                }
                return true;
            });
        }
        popup.getMenu().add(R.string.file_select).setOnMenuItemClickListener(item -> {
            toggleSelected(file);
            return true;
        });
        popup.getMenu().add("Copy").setOnMenuItemClickListener(item -> {
            copyToClipboard(Collections.singletonList(file), false);
            return true;
        });
        popup.getMenu().add("Cut (Move)").setOnMenuItemClickListener(item -> {
            copyToClipboard(Collections.singletonList(file), true);
            return true;
        });
        popup.getMenu().add("Rename").setOnMenuItemClickListener(item -> {
            renameFile(file);
            return true;
        });
        popup.getMenu().add("Delete").setOnMenuItemClickListener(item -> {
            confirmDelete(Collections.singletonList(file));
            return true;
        });
        popup.show();
    }

    private File getFileIconCacheFile(File file) {
        File cacheDir = new File(requireContext().getCacheDir(), "file-manager-icons");
        if (!cacheDir.exists()) cacheDir.mkdirs();
        String source = normalizeFilePath(file.getAbsolutePath());
        String key = Integer.toHexString(source.hashCode()) + "-" + file.length() + "-" + file.lastModified();
        return new File(cacheDir, key + ".png");
    }

    private void setFallbackFileIcon(ImageView iconView, int drawableRes) {
        iconView.setTag(null);
        iconView.setImageBitmap(null);
        iconView.setImageResource(drawableRes);
        iconView.setImageTintList(ColorStateList.valueOf(WinlatorLegacyTheme.onSurfaceVariant(requireContext())));
    }

    private void bindExecutableIcon(File file, ImageView iconView) {
        final String boundPath = file.getAbsolutePath();
        iconView.setTag(boundPath);
        File cachedIcon = getFileIconCacheFile(file);
        if (cachedIcon.exists()) {
            Bitmap bitmap = BitmapFactory.decodeFile(cachedIcon.getAbsolutePath());
            if (bitmap != null) {
                iconView.setImageTintList(null);
                iconView.setImageBitmap(bitmap);
                return;
            }
        }

        boolean linux = kindOf(file) != com.winlator.cmod.core.ExecutableKind.WINDOWS;
        iconView.setImageResource(linux ? R.drawable.winz_ic_terminal : R.drawable.icon_wine);
        iconView.setImageTintList(ColorStateList.valueOf(WinlatorLegacyTheme.onSurfaceVariant(requireContext())));
        if (!file.getName().toLowerCase(Locale.ENGLISH).endsWith(".exe")) return;

        ExeIconExtractor.extractAsync(file, cachedIcon, false, () ->
                new Handler(Looper.getMainLooper()).post(() -> {
                    if (!isAdded() || !boundPath.equals(iconView.getTag())) return;
                    Bitmap bitmap = BitmapFactory.decodeFile(cachedIcon.getAbsolutePath());
                    if (bitmap != null) {
                        iconView.setImageTintList(null);
                        iconView.setImageBitmap(bitmap);
                    }
                })
        );
    }

    private String modifiedLabel(File file) {
        if (file.lastModified() <= 0) return "";
        return new SimpleDateFormat("MMM d, yyyy  h:mm a", Locale.getDefault()).format(new Date(file.lastModified()));
    }

    private String folderDetails(File file) {
        File[] children = file.listFiles();
        int count = children == null ? 0 : children.length;
        String date = modifiedLabel(file);
        return "Folder  •  " + count + (count == 1 ? " item" : " items") + (date.isEmpty() ? "" : "  •  " + date);
    }

    private String fileDetails(File file) {
        String date = modifiedLabel(file);
        return formatSize(file.length()) + (date.isEmpty() ? "" : "  •  " + date);
    }

    private class FileAdapter extends RecyclerView.Adapter<FileAdapter.ViewHolder> {
        private final List<File> files;

        FileAdapter(List<File> files) {
            this.files = files;
        }

        @NonNull
        @Override
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.file_list_item, parent, false);
            return new ViewHolder(v);
        }

        @Override
        public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
            File file = files.get(position);
            holder.tvName.setText(file.getName());
            boolean selecting = selection != null, selected = selecting && selection.contains(file);
            holder.itemView.setSelected(selected);
            holder.btMenu.setVisibility(pickingFolder() ? View.GONE : View.VISIBLE);
            holder.btMenu.setImageResource(!selecting ? R.drawable.ui_ic_more : selected ? R.drawable.ui_ic_check_circle : R.drawable.ui_ic_circle);
            holder.btMenu.setOnClickListener(v -> {
                if (selection != null) toggleSelected(file);
                else showFileOptions(file, holder.btMenu);
            });
            holder.itemView.setOnLongClickListener(v -> {
                if (pickingFolder()) return false;
                toggleSelected(file);
                return true;
            });

            if (file.isDirectory()) {
                setFallbackFileIcon(holder.ivIcon, R.drawable.icon_open);
                holder.tvDetails.setText(folderDetails(file));
                holder.itemView.setOnClickListener(v -> {
                    if (selection != null) toggleSelected(file);
                    else loadDirectory(file);
                });
            } else {
                holder.tvDetails.setText(fileDetails(file));
                if (isExecutable(file)) bindExecutableIcon(file, holder.ivIcon);
                else setFallbackFileIcon(holder.ivIcon, android.R.drawable.ic_menu_agenda);
                holder.itemView.setOnClickListener(pickingFolder() ? null : v -> {
                    if (selection != null) toggleSelected(file);
                    else showFileOptions(file, holder.itemView);
                });
            }
        }

        @Override
        public int getItemCount() {
            return files.size();
        }

        class ViewHolder extends RecyclerView.ViewHolder {
            final TextView tvName;
            final TextView tvDetails;
            final ImageView ivIcon;
            final ImageView btMenu;

            ViewHolder(View v) {
                super(v);
                tvName = v.findViewById(R.id.TVFileName);
                tvDetails = v.findViewById(R.id.TVFileDetails);
                ivIcon = v.findViewById(R.id.IVIcon);
                btMenu = v.findViewById(R.id.BTFileMenu);
            }
        }
    }

    private String formatSize(long size) {
        if (size < 1024) return size + " B";
        int z = (63 - Long.numberOfLeadingZeros(size)) / 10;
        return String.format(Locale.getDefault(), "%.1f %sB", (double) size / (1L << (z * 10)), " KMGTPE".charAt(z));
    }
}
