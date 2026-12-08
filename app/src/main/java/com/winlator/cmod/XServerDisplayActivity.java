package com.winlator.cmod;

import com.skynetemu.app.features.HudFeature;
import com.skynetemu.app.features.HudInputFeatures;
import com.skynetemu.app.features.OverlayGamepadInput;
import com.skynetemu.app.features.PhysicalGamepadInput;
import static com.winlator.cmod.core.AppUtils.showToast;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.PictureInPictureParams;
import android.graphics.Rect;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.util.Rational;
import android.util.TypedValue;
import android.content.Context;
import android.hardware.input.InputManager;
import android.view.InputDevice;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;
import androidx.core.view.GravityCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.preference.PreferenceManager;

import com.winlator.cmod.container.Container;
import com.winlator.cmod.container.ContainerManager;
import com.winlator.cmod.container.Shortcut;
import com.winlator.cmod.contentdialog.ContentDialog;
import com.winlator.cmod.contentdialog.DXVKConfigDialog;
import com.winlator.cmod.contentdialog.DebugDialog;
import com.winlator.cmod.contentdialog.GraphicsDriverConfigDialog;
import com.winlator.cmod.contentdialog.WineD3DConfigDialog;
import com.winlator.cmod.contents.ContentProfile;
import com.winlator.cmod.contents.ContentsManager;
import com.winlator.cmod.contents.AdrenotoolsManager;
import com.winlator.cmod.core.AppUtils;
import com.winlator.cmod.core.DefaultVersion;
import com.winlator.cmod.core.EnvVars;
import com.winlator.cmod.core.FileUtils;
import com.winlator.cmod.core.GameSaveManager;
import com.winlator.cmod.core.GPUInformation;
import com.winlator.cmod.core.KeyValueSet;
import com.winlator.cmod.core.OnExtractFileListener;
import com.winlator.cmod.core.PreloaderDialog;
import com.winlator.cmod.core.ProcessHelper;
import com.winlator.cmod.gameprofile.GameProfiles;
import com.winlator.cmod.linux.LinuxRuntime;
import com.winlator.cmod.xserver.XClientRequestHandler;
import com.winlator.cmod.xserver.extensions.DRI3Extension;
import com.winlator.cmod.xserver.extensions.MITSHMExtension;
import com.winlator.cmod.xserver.extensions.PresentExtension;
import com.winlator.cmod.linux.LinuxSession;
import com.winlator.cmod.xenvironment.components.LinuxProgramLauncherComponent;
import com.winlator.cmod.core.StringUtils;
import com.winlator.cmod.core.TarCompressorUtils;
import com.winlator.cmod.core.WineInfo;
import com.winlator.cmod.core.WindowsLaunchPlan;
import com.winlator.cmod.core.WindowsProfileLaunch;
import com.winlator.cmod.core.WineRegistryEditor;
import com.winlator.cmod.core.WineRequestHandler;
import com.winlator.cmod.core.WineStartMenuCreator;
import com.winlator.cmod.core.WineThemeManager;
import com.winlator.cmod.core.WineUtils;
import com.winlator.cmod.core.WinlatorLogcatLogger;
import com.winlator.cmod.inputcontrols.ControlsProfile;
import com.winlator.cmod.inputcontrols.ExternalController;
import com.winlator.cmod.inputcontrols.InputControlsManager;
import com.winlator.cmod.math.Mathf;
import com.winlator.cmod.math.XForm;
import com.winlator.cmod.midi.MidiHandler;
import com.winlator.cmod.midi.MidiManager;
import com.winlator.cmod.widget.SeekBar;
import com.winlator.cmod.widget.WinlatorHUD;
import com.winlator.cmod.widget.InputControlsView;
import com.winlator.cmod.widget.LogView;
import com.winlator.cmod.widget.MagnifierView;
import com.winlator.cmod.widget.TouchpadView;
import com.winlator.cmod.widget.XServerRendererView;
import com.winlator.cmod.widget.XServerView;
import com.winlator.cmod.widget.VulkanXServerView;
import com.winlator.cmod.winhandler.MouseEventFlags;
import com.winlator.cmod.winhandler.TaskManagerSidebar;
import com.winlator.cmod.winhandler.WinHandler;
import com.winlator.cmod.xconnector.UnixSocketConfig;
import com.winlator.cmod.xenvironment.ImageFs;
import com.winlator.cmod.core.GameFolder;
import com.winlator.cmod.telemetry.GameSessionRecorder;
import com.winlator.cmod.telemetry.Telemetry;
import com.winlator.cmod.xenvironment.XEnvironment;
import com.winlator.cmod.xenvironment.components.ALSAServerComponent;
import com.winlator.cmod.xenvironment.components.GuestProgramLauncherComponent;
import com.winlator.cmod.xenvironment.components.PulseAudioComponent;
import com.winlator.cmod.xenvironment.components.SysVSharedMemoryComponent;
import com.winlator.cmod.xenvironment.components.XServerComponent;
import com.winlator.cmod.xserver.Drawable;
import com.winlator.cmod.xserver.Pointer;
import com.winlator.cmod.xserver.Property;
import com.winlator.cmod.xserver.ScreenInfo;
import com.winlator.cmod.xserver.Window;
import com.winlator.cmod.xserver.WindowManager;
import com.winlator.cmod.xserver.XServer;
import com.winlator.cmod.xserver.extensions.RandrExtension;
import com.winlator.cmod.linux.LinuxUpscale;
import com.winlator.cmod.lsfg.LsfgManager;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.HashMap;
import java.util.Iterator;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import cn.sherlock.com.sun.media.sound.SF2Soundbank;

public class XServerDisplayActivity extends AppCompatActivity implements com.skynetemu.app.platform.PlatformLaunchHost {

    private static final boolean DISABLE_TOUCHSCREEN_AUTO_HIDE = true;
    private static final HashMap<String, Boolean> WINE_XRANDR_SUPPORT_CACHE = new HashMap<>();
    private final AtomicBoolean exiting = new AtomicBoolean(false);

    public static String NOTIFICATION_CHANNEL_ID = "Winlator";
    public static int NOTIFICATION_ID = -1;
    private XServerRendererView xServerView;
    private android.webkit.WebView liftedUi;
    private InputControlsView inputControlsView;
    private TouchpadView touchpadView;
    private XEnvironment environment;
    private DrawerLayout drawerLayout;
    private ContainerManager containerManager;
    protected Container container;
    private XServer xServer;
    private InputControlsManager inputControlsManager;
    private ImageFs imageFs;
    private WinlatorHUD modernHud = null;
    private Runnable editInputControlsCallback;
    private Shortcut shortcut;
    /** The session runs the Steam client itself (Big Picture): no side panel, the on-screen gamepad stands in for a missing one. */
    private boolean steamClientSession;
    /** The session runs the Steam client or a game started through it. */
    private boolean steamSession;
    private String graphicsDriver = Container.DEFAULT_GRAPHICS_DRIVER;
    private HashMap<String, String> graphicsDriverConfig;
    private String audioDriver = Container.DEFAULT_AUDIO_DRIVER;
    private String emulator = Container.DEFAULT_EMULATOR;
    private String dxwrapper = Container.DEFAULT_DXWRAPPER;
    private KeyValueSet dxwrapperConfig;
    private String startupSelection;
    private WineInfo wineInfo;
    /** True when the container is a Linux container: the session runs under proot instead of Wine. */
    private boolean linuxSession;
    /** The shortcut or container asks for the game window to be scaled up whatever the upscaler (Scaling: game window). */
    private boolean gameWindowZoomConfigured;
    /** SGSR 2 is offered but the game's lighting is basic ("Lowest"): the launch uses the compositor's FSR-style upscaling instead. */
    private boolean sgsr2Fallback;
    /** A Linux container started without a shortcut: its XFCE desktop (see {@link com.winlator.cmod.linux.LinuxDesktop}). */
    private boolean desktopSession;
    /** What the game's registry profile says about the Linux shortcut being run; null when there is none. */
    private GameProfiles.Effective gameProfile;
    private LinuxRuntime.Installed linuxRuntime;
    private final EnvVars envVars = new EnvVars();
    private boolean firstTimeBoot = false;
    private SharedPreferences preferences;
    private OnExtractFileListener onExtractFileListener;
    private WinHandler winHandler;
    private TaskManagerSidebar taskManagerSidebar;
    private WineRequestHandler wineRequestHandler;
    private float globalCursorSpeed = 1.0f;
    private float refreshRate = 60.0f;
    private MagnifierView magnifierView;
    private boolean softStretchEnabled = false;
    private DebugDialog debugDialog;
    private WinlatorLogcatLogger winlatorLogcatLogger;
    private String rendererLogPath;
    private KeyValueSet displayxConfig;
    public boolean performanceMode;
    public boolean presentRR;
    public boolean backPressure;
    public boolean precisePresentation;
    public int textureFilter;
    private short taskAffinityMask = 0;
    private short taskAffinityMaskWoW64 = 0;
    private String wineCpuTopologyValue = "";
    private int frameRatingWindowId = -1;
    private boolean directRendererWindow;

    private int activeRendererWindowId = -1;
    private String lastRendererName = null;
    private boolean cursorLock;
    private final float[] xform = XForm.getInstance();
    private ContentsManager contentsManager;
    private boolean navigationFocused = false;
    private MidiHandler midiHandler;
    private String midiSoundFont = "";
    private String lc_all = "";
    private String vkbasaltConfig = "";
    PreloaderDialog preloaderDialog = null;
    private Runnable configChangedCallback = null;
    private boolean isPaused = false;
    private View pauseOverlay;

    /**
     * The user's pause: the game's processes are frozen (a Linux session through its container supervisors, Wine through its process
     * list), input is dropped and an overlay with a Resume button covers the screen. Leaving the app and coming back keeps it.
     */
    private void setEmulationPaused(boolean paused) {
        if (paused == isPaused) return;
        isPaused = paused;
        if (paused) {
            if (touchpadView != null) touchpadView.cancelNativeTouches();
            if (inputControlsView != null) inputControlsView.cancelNativeInput();
            if (winHandler != null) winHandler.resetGamepadState();
            if (linuxSession) { if (environment != null) environment.onPause(); }
            else ProcessHelper.pauseAllWineProcesses();
        } else {
            if (linuxSession) { if (environment != null) environment.onResume(); }
            else ProcessHelper.resumeAllWineProcesses();
        }
        updatePauseUi();
    }

    private void updatePauseUi() {
        ViewGroup button = (ViewGroup) findViewById(R.id.BTItemPause);
        if (button != null && button.getChildAt(0) instanceof ImageView)
            ((ImageView) button.getChildAt(0)).setImageResource(isPaused ? R.drawable.icon_play : R.drawable.icon_pause);
        FrameLayout rootView = findViewById(R.id.FLXServerDisplay);
        if (rootView == null) return;
        if (isPaused) {
            if (pauseOverlay == null) pauseOverlay = createPauseOverlay();
            if (pauseOverlay.getParent() != rootView) rootView.addView(pauseOverlay, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            pauseOverlay.bringToFront();
            pauseOverlay.setVisibility(View.VISIBLE);
        } else if (pauseOverlay != null) pauseOverlay.setVisibility(View.GONE);
    }

    private View createPauseOverlay() {
        FrameLayout overlay = new FrameLayout(this);
        overlay.setBackgroundColor(0xB0000000);
        overlay.setClickable(true);
        overlay.setFocusable(true);
        android.widget.LinearLayout box = new android.widget.LinearLayout(this);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        box.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        android.widget.TextView title = new android.widget.TextView(this);
        title.setText(R.string.emulation_paused);
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(28);
        title.setPadding(0, 0, 0, Math.round(16 * getResources().getDisplayMetrics().density));
        android.widget.Button resume = new android.widget.Button(this);
        resume.setText(R.string.emulation_resume);
        resume.setOnClickListener(v -> setEmulationPaused(false));
        box.addView(title);
        box.addView(resume);
        overlay.addView(box, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.Gravity.CENTER));
        return overlay;
    }
    private boolean isRelativeMouseMovement = false;
    private boolean isMouseDisabled = false;
    private boolean simulateTouchScreen = false;
    private String touchInputMode = "touchpad";
    private boolean realMouseConnected;

    private SensorManager sensorManager;

    private long startTime;
    private SharedPreferences playtimePrefs;
    private String shortcutName;
    private Handler handler;
    private Runnable savePlaytimeRunnable;
    private static final long SAVE_INTERVAL_MS = 1000;

    private Handler timeoutHandler = new Handler(Looper.getMainLooper());
    private Runnable hideControlsRunnable;

    private boolean isDarkMode;

    private String screenEffectProfile;

    private GuestProgramLauncherComponent guestProgramLauncherComponent;
    private WindowsLaunchPlan windowsLaunchPlan;
    private String resolvedRendererDriverId;
    private EnvVars overrideEnvVars;

    private void createNotifcationChannel() {
        String name = "Winlator";
        String description = "Winlator XServer Messages";
        int importance = NotificationManager.IMPORTANCE_HIGH;
        NotificationChannel channel = new NotificationChannel(NOTIFICATION_CHANNEL_ID, name, importance);
        channel.setDescription(description);
        NotificationManager notificationManager = getSystemService(NotificationManager.class);
        notificationManager.createNotificationChannel(channel);
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (configChangedCallback != null) {
            configChangedCallback.run();
            configChangedCallback = null;
        }
    }

    private void advertisePanelRefreshRates() {
        RandrExtension randr = xServer.getExtension(RandrExtension.MAJOR_OPCODE);
        if (randr == null) return;

        android.view.Display display = getWindowManager().getDefaultDisplay();
        android.view.Display.Mode[] modes = display.getSupportedModes();
        if (modes == null || modes.length == 0) return;

        java.util.TreeSet<Short> distinct =
                new java.util.TreeSet<>(java.util.Collections.reverseOrder());
        for (android.view.Display.Mode mode : modes) {
            short hz = (short)Math.round(mode.getRefreshRate());
            if (hz > 0) distinct.add(hz);
        }
        if (distinct.isEmpty()) return;

        short[] rates = new short[distinct.size()];
        int index = 0;
        for (short hz : distinct) rates[index++] = hz;

        short activeRate = (short)Math.round(display.getRefreshRate());
        randr.setRefreshRates(rates, activeRate);
        Log.d("XServerDisplayActivity", "RandR advertising refresh rates "
                + java.util.Arrays.toString(rates) + ", active=" + activeRate);
    }

    private float pickHighestRefreshRate() {
        android.view.Display display = getWindowManager().getDefaultDisplay();
        android.view.Display.Mode[] modes = display.getSupportedModes();

        float maxRefresh = 0f;

        for (android.view.Display.Mode mode : modes) {
            if (mode.getRefreshRate() > maxRefresh)
                maxRefresh = mode.getRefreshRate();
        }

        Log.d("XServerDisplayActivity", "Picking refresh rate " + maxRefresh);

        return maxRefresh;
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        AppUtils.hideSystemUI(this);
        AppUtils.keepScreenOn(this);

        setContentView(R.layout.xserver_display_activity);

        preloaderDialog = new PreloaderDialog(this);
        preferences = PreferenceManager.getDefaultSharedPreferences(this);

        if (preferences.getBoolean("high_refresh_rate_mode", false)) {
            android.view.WindowManager.LayoutParams params = getWindow().getAttributes();
            params.preferredRefreshRate = pickHighestRefreshRate();
            refreshRate = params.preferredRefreshRate;
            getWindow().setAttributes(params);
        } else {
            android.view.Display display = getWindowManager().getDefaultDisplay();
            // getRefreshRate() can report the window's 60 Hz preference while the panel
            // is still at 120. The present slot has to follow the mode actually scanning out.
            refreshRate = display.getMode().getRefreshRate();
            if (refreshRate < 30f) refreshRate = display.getRefreshRate();
        }

        cursorLock = preferences.getBoolean("cursor_lock", true);

        isDarkMode = preferences.getBoolean("dark_mode", false);

        boolean isOpenWithAndroidBrowser = preferences.getBoolean("open_with_android_browser", false);
        boolean isShareAndroidClipboard = preferences.getBoolean("share_android_clipboard", false);

        boolean xinputDisabledFromShortcut = false;

        startTime = System.currentTimeMillis();

        handler = new Handler(Looper.getMainLooper());
        savePlaytimeRunnable = new Runnable() {
            @Override
            public void run() {
                savePlaytimeData();
                handler.postDelayed(this, SAVE_INTERVAL_MS);
            }
        };
        handler.postDelayed(savePlaytimeRunnable, SAVE_INTERVAL_MS);

        hideControlsRunnable = () -> {
            if (DISABLE_TOUCHSCREEN_AUTO_HIDE) {
                return;
            }

            if (preferences.getBoolean(OverlayGamepadInput.PREF_TIMEOUT, false)
                    && inputControlsView != null
                    && inputControlsView.getProfile() != null) {
                inputControlsView.setVisibility(View.GONE);
                Log.d("XServerDisplayActivity", "Touchscreen controls hidden after timeout.");
            }
        };

        contentsManager = new ContentsManager(this);
        contentsManager.syncContents();

        drawerLayout = findViewById(R.id.DrawerLayout);
        drawerLayout.setOnApplyWindowInsetsListener(
                (view, windowInsets) -> windowInsets.replaceSystemWindowInsets(0, 0, 0, 0));
        drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED);
        drawerLayout.addDrawerListener(new DrawerLayout.SimpleDrawerListener() {
            @Override
            public void onDrawerOpened(View drawerView) {
                openSidebarPanel(activeSidebarItemId, activeSidebarPanelId);
            }

            @Override
            public void onDrawerClosed(View drawerView) {
                hideAllSidebarPanels();
            }
        });

        boolean enableLogs = preferences.getBoolean("enable_wine_debug", AppUtils.isDebugBuild(this))
                || preferences.getBoolean("enable_box64_logs", AppUtils.isDebugBuild(this));
        boolean enableWinlatorLogs = preferences.getBoolean("enable_winlator_logs", AppUtils.isDebugBuild(this));

        wireSidebarListeners(enableLogs);

        imageFs = ImageFs.find(this);

        File devInputDir = new File(imageFs.getRootDir(), "dev/input");
        if (devInputDir.exists() || devInputDir.mkdirs()) {
            for (int i = 0; i < 4; i++) {
                File eventFile = new File(devInputDir, "event" + i);
                if (eventFile.exists())
                    eventFile.delete();
            }
        }

        winHandler = new WinHandler(this);
        wineRequestHandler = new WineRequestHandler(this);
        winHandler.setFakeInputPath(devInputDir.getAbsolutePath());

        String screenSize = Container.DEFAULT_SCREEN_SIZE;
        containerManager = new ContainerManager(this);
        container = containerManager.getContainerById(getIntent().getIntExtra("container_id", 0));

        String shortcutPath = getIntent().getStringExtra("shortcut_path");
        Log.d("XServerDisplayActivity", "Shortcut Path: " + shortcutPath);

        int containerId = getIntent().getIntExtra("container_id", 0);
        Log.d("XServerDisplayActivity", "Container ID from Intent: " + containerId);
        if (containerId == 0) {
            Log.d("XServerDisplayActivity", "Container ID is 0, attempting to parse from .desktop file");

        }

        if (containerId == 0 && shortcutPath != null && !shortcutPath.isEmpty()) {
            File shortcutFile = new File(shortcutPath);
            containerId = parseContainerIdFromDesktopFile(shortcutFile);
            Log.d("XServerDisplayActivity", "Parsed Container ID from .desktop file: " + containerId);
        }

        playtimePrefs = getSharedPreferences("playtime_stats", MODE_PRIVATE);
        shortcutName = getIntent().getStringExtra("shortcut_name");

        if (shortcutPath != null && !shortcutPath.isEmpty()) {
            if (shortcutName == null || shortcutName.isEmpty()) {
                shortcutName = parseShortcutNameFromDesktopFile(new File(shortcutPath));
                Log.d("XServerDisplayActivity", "Parsed Shortcut Name from .desktop file: " + shortcutName);
            }
        } else {
            Log.d("XServerDisplayActivity", "No shortcut path provided, skipping shortcut parsing.");
        }

        incrementPlayCount();

        Log.d("XServerDisplayActivity", "Final Container ID: " + containerId);

        container = containerManager.getContainerById(containerId);

        if (container == null) {
            Log.e("XServerDisplayActivity", "Failed to retrieve container with ID: " + containerId);
            finish();
            return;
        }

        linuxSession = container.isLinux();
        if (linuxSession) Log.i("LinuxStartup", "stage=activity_setup boot_ms=" + android.os.SystemClock.elapsedRealtime());
        com.winlator.cmod.linux.FramePipelineDiagnostics.configure(this);
        if (shortcutPath != null && !shortcutPath.isEmpty()) {
            shortcut = new Shortcut(container, new File(shortcutPath));
            if (linuxSession) com.winlator.cmod.linux.LinuxShortcutDefaults.snapshot(this, container, shortcut);
            // Only the Steam flavor of the Linux platform knows the Steam program addresses.
            com.skynetemu.core.api.GamePlatform sessionPlatform = com.skynetemu.app.platform.AppPlatforms.forProgram(container, shortcut.path);
            if (sessionPlatform instanceof com.skynetemu.app.platform.SteamLinuxPlatform) {
                com.skynetemu.app.platform.SteamLinuxPlatform steamPlatform = (com.skynetemu.app.platform.SteamLinuxPlatform) sessionPlatform;
                steamClientSession = steamPlatform.isClient(shortcut.path);
                steamSession = steamPlatform.owns(shortcut.path);
            }
        }
        boolean legacyController = "legacy".equals(shortcut != null
                ? shortcut.getExtra("controllerTransport") : container.getExtra("controllerTransport"))
                || (linuxSession && com.winlator.cmod.linux.LinuxBionicSession.enabled(
                        com.winlator.cmod.linux.LinuxEmulatorSetup.of(container, shortcut)));
        try {
            com.winlator.cmod.inputcontrols.NativeInputTransport.start(devInputDir.getAbsolutePath(), legacyController);
        } catch (java.io.IOException e) {
            Log.e("SkyInput", "Controller transport could not start", e);
            Toast.makeText(this, "Controller transport could not start: " + e.getMessage(), Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        performanceSession = new com.winlator.cmod.perf.PerformanceSession(this, shortcut);
        if (linuxSession) {
            linuxRuntime = LinuxRuntime.resolve(this, com.winlator.cmod.linux.LinuxEmulatorSetup.of(container, shortcut));
            if (linuxRuntime == null) {
                Toast.makeText(this, "This container's Linux runtime is not installed. Download it in Components.",
                        Toast.LENGTH_LONG).show();
                finish();
                return;
            }
            if (shortcutPath == null || shortcutPath.isEmpty()) {
                // No program asked for: the container's desktop, when it is switched on and installed.
                if (!com.winlator.cmod.linux.LinuxDesktop.enabled(container)) {
                    Toast.makeText(this, "Choose a program to start in this container.", Toast.LENGTH_LONG).show();
                    finish();
                    return;
                }
                if (!com.winlator.cmod.linux.LinuxDesktop.isInstalled(this, linuxRuntime)) {
                    // Offered once, then the screen starts again with the desktop in place.
                    com.winlator.cmod.linux.LinuxDesktop.offerInstall(this, this::recreate, this::finish);
                    return;
                }
                desktopSession = true;
            }
        }

        containerManager.activateContainer(container);

        // What the game's registry profile says about this shortcut (a Linux one only); the shortcut's own choices win over it.
        gameProfile = shortcut != null && container.isLinux() ? GameProfiles.resolve(this, container, shortcut) : null;
        // A Linux shortcut's own frame generation settings win over its container's for this session.
        LsfgManager.endSession();
        if (shortcut != null && container.isLinux()) {
            String shortcutMultiplier = GameProfiles.extra(shortcut, gameProfile, LsfgManager.EXTRA_MULTIPLIER);
            String shortcutFlow = GameProfiles.extra(shortcut, gameProfile, LsfgManager.EXTRA_FLOW_SCALE);
            String shortcutLayer = shortcut.getExtra(LsfgManager.EXTRA_LAYER);
            String shortcutPresent = GameProfiles.extra(shortcut, gameProfile, LsfgManager.EXTRA_PRESENT_MODE);
            String shortcutPerformance = GameProfiles.extra(shortcut, gameProfile, LsfgManager.EXTRA_PERFORMANCE_MODE);
            Boolean layer = shortcutLayer.isEmpty() ? null : !"0".equals(shortcutLayer);
            Integer multiplier = null;
            Float flow = null;
            Boolean performance = shortcutPerformance.isEmpty() ? null : "1".equals(shortcutPerformance) || "true".equalsIgnoreCase(shortcutPerformance);
            try { if (!shortcutMultiplier.isEmpty()) multiplier = Integer.valueOf(shortcutMultiplier); } catch (NumberFormatException ignored) {}
            try { if (!shortcutFlow.isEmpty()) flow = Float.valueOf(shortcutFlow); } catch (NumberFormatException ignored) {}
            LsfgManager.beginSession(multiplier, flow, layer, shortcutPresent.isEmpty() ? null : shortcutPresent, performance);
        }

        taskAffinityMask = (short) ProcessHelper.getAffinityMask(container.getCPUList(true));
        taskAffinityMaskWoW64 = (short) ProcessHelper.getAffinityMask(container.getCPUListWoW64(true));

        String affinityCpuList = container.getCPUList(true);

        if (shortcut != null) {
            affinityCpuList = shortcut.getExtra("cpuList", container.getCPUList(true));
            taskAffinityMask = (short) ProcessHelper.getAffinityMask(affinityCpuList);
            taskAffinityMaskWoW64 = taskAffinityMask;
        }

        boolean syncCpuTopology = shortcut != null
                ? shortcut.getExtra("syncCpuTopology", container.isSyncCpuTopology() ? "1" : "").equals("1")
                : container.isSyncCpuTopology();

        wineCpuTopologyValue = "";
        if (syncCpuTopology && affinityCpuList != null && !affinityCpuList.isEmpty()) {
            int coreCount = affinityCpuList.split(",").length;
            wineCpuTopologyValue = coreCount + ":" + affinityCpuList;
        }

        String wmClass = shortcut != null ? shortcut.getExtra("wmClass", "") : "";
        Log.d("XServerDisplayActivity", "Startup wmClass: " + wmClass);

        firstTimeBoot = container.getExtra("imgVersion").isEmpty();

        if (!linuxSession) {
            String wineVersion = container.getWineVersion();
            wineInfo = WineInfo.fromIdentifier(this, contentsManager, wineVersion);

            imageFs.setWinePath(wineInfo.path);
            try {
                windowsLaunchPlan = WindowsLaunchPlan.resolve(imageFs, container, shortcut, wineInfo);
            } catch (IllegalArgumentException error) {
                Toast.makeText(this, error.getMessage(), Toast.LENGTH_LONG).show();
                finish();
                return;
            }
        }

        ProcessHelper.removeAllDebugCallbacks();
        if (enableLogs || enableWinlatorLogs) LogView.setFilename(getExecutable());
        if (enableLogs) {
            ProcessHelper.addDebugCallback(debugDialog = new DebugDialog(this));
        }
        if (enableWinlatorLogs) {
            winlatorLogcatLogger = new WinlatorLogcatLogger(LogView.getWinlatorLogFile(this));
            winlatorLogcatLogger.start();
            ProcessHelper.addDebugCallback(winlatorLogcatLogger);
        }

        graphicsDriver = container.getGraphicsDriver();
        String graphicsDriverConfig = container.getGraphicsDriverConfig();
        audioDriver = Container.normalizeAudioDriver(container.getAudioDriver());
        emulator = container.getEmulator();
        midiSoundFont = container.getMIDISoundFont();
        dxwrapper = container.getDXWrapper();
        String dxwrapperConfig = container.getDXWrapperConfig();
        screenSize = container.getScreenSize();
        if (desktopSession) {
            // A desktop uses the display's own size (and is drawn at 2x on it, see LinuxDesktop); the container may name another.
            String own = container.getExtra(com.winlator.cmod.linux.LinuxDesktop.EXTRA_SCREEN);
            screenSize = own.isEmpty() ? "native" : own;
        }
        winHandler.setInputType((byte) container.getInputType());
        lc_all = container.getLC_ALL();

        Intent intent = getIntent();
        Log.d("XServerDisplayActivity", "Intent Extras: " + intent.getExtras());

        if (shortcut != null) {
            shortcut.putExtra("lastRunAt", String.valueOf(System.currentTimeMillis()));
            shortcut.saveData();

            graphicsDriver = shortcut.getExtra("graphicsDriver", container.getGraphicsDriver());
            graphicsDriverConfig = shortcut.getExtra("graphicsDriverConfig", container.getGraphicsDriverConfig());
            audioDriver = Container.normalizeAudioDriver(shortcut.getExtra("audioDriver", container.getAudioDriver()));
            emulator = shortcut.getExtra("emulator", container.getEmulator());
            dxwrapper = shortcut.getExtra("dxwrapper", container.getDXWrapper());
            dxwrapperConfig = shortcut.getExtra("dxwrapperConfig", container.getDXWrapperConfig());
            screenSize = linuxSession ? GameProfiles.screenSize(this, container, shortcut, gameProfile)
                    : shortcut.getExtra("screenSize", container.getScreenSize());
            lc_all = shortcut.getExtra("lc_all", container.getLC_ALL());
            String inputType = shortcut.getExtra("inputType");
            if (!inputType.isEmpty())
                winHandler.setInputType(Byte.parseByte(inputType));
            String xinputDisabledString = shortcut.getExtra("disableXinput", "false");
            xinputDisabledFromShortcut = parseBoolean(xinputDisabledString);

            winHandler.setXInputDisabled(xinputDisabledFromShortcut);
            String sharpnessEffect = shortcut.getExtra("sharpnessEffect", "None");
            if (!sharpnessEffect.equals("None")) {
                double sharpnessLevel = Double.parseDouble(shortcut.getExtra("sharpnessLevel", "100"));
                double sharpnessDenoise = Double.parseDouble(shortcut.getExtra("sharpnessDenoise", "100"));
                vkbasaltConfig = "effects=" + sharpnessEffect.toLowerCase() + ";" + "casSharpness="
                        + sharpnessLevel / 100 + ";" + "dlsSharpness=" + sharpnessLevel / 100 + ";" + "dlsDenoise="
                        + sharpnessDenoise / 100 + ";" + "enableOnLaunch=True";
            }
            Log.d("XServerDisplayActivity", "XInput Disabled from Shortcut: " + xinputDisabledFromShortcut);

            simulateTouchScreen = shortcut.getExtra("simTouchScreen").equals("1");
            isRelativeMouseMovement = shortcut.getExtra("enableRelativeMouse").equals("1");
            isMouseDisabled = shortcut.getExtra("disableMouse").equals("1");
        }
        touchInputMode = linuxSession
                ? com.winlator.cmod.linux.LinuxTouchMode.resolve(container, shortcut, gameProfile)
                : com.winlator.cmod.input.TouchInputMode.resolve(container, shortcut, gameProfile);
        simulateTouchScreen = "native".equals(touchInputMode) || "touchscreen".equals(touchInputMode);

        if (!simulateTouchScreen) isMouseDisabled = false;
        this.graphicsDriverConfig = GraphicsDriverConfigDialog.parseGraphicsDriverConfig(graphicsDriverConfig);
        this.dxwrapperConfig = DXVKConfigDialog.parseConfig(dxwrapperConfig);

        if (!linuxSession && !wineInfo.isWin64()) {
            onExtractFileListener = (file, size) -> {
                String path = file.getPath();
                if (path.contains("system32/"))
                    return null;
                return new File(path.replace("syswow64/", "system32/"));
            };
        }

        boolean removeLoadingBarWhenBootingGames = PreferenceManager.getDefaultSharedPreferences(this)
                .getBoolean("remove_loading_bar_when_booting_games", false);
        if (!removeLoadingBarWhenBootingGames) preloaderDialog.show(R.string.starting_up);

        inputControlsManager = new InputControlsManager(this);
        boolean useDisplayX = isDisplayXEnabled();
        performanceMode = shortcut != null
                ? shortcut.getDisplayXPerformanceMode() : container.getDisplayXPerformanceMode();
        presentRR = shortcut != null
                ? shortcut.getDisplayXPresentAtRefreshRate() : container.getDisplayXPresentAtRefreshRate();
        backPressure = shortcut != null
                ? shortcut.getDisplayXBackPressure() : container.getDisplayXBackPressure();
        precisePresentation = shortcut != null
                ? shortcut.getDisplayXPrecisePresentation() : container.getDisplayXPrecisePresentation();
        textureFilter = shortcut != null
                ? shortcut.getRendererFilterMode() : container.getRendererFilterMode();
        if (textureFilter != 1) textureFilter = 0;
        displayxConfig = new KeyValueSet();
        displayxConfig.put("trueDisplayX", (shortcut != null
                ? shortcut.getTrueDisplayX() : container.getTrueDisplayX()) ? "1" : "0");
        displayxConfig.put("performanceMode", performanceMode ? "1" : "0");
        displayxConfig.put("surfaceFormat", getSelectedSurfaceFormat());
        displayxConfig.put("presentRR", presentRR ? "1" : "0");
        displayxConfig.put("backPressure", backPressure ? "1" : "0");
        displayxConfig.put("precisePresentation", precisePresentation ? "1" : "0");
        if ("native".equals(screenSize.trim())) screenSize = nativeScreenSize();
        xServer = com.skynetemu.app.display.DisplayServers.forSession(linuxSession)
                .createServer(new ScreenInfo(screenSize), useDisplayX ? "displayx" : "egl", displayxConfig);
        xServer.setNativeMouseInput(linuxSession);
        if (linuxSession) {
            // A Linux program can list the container's resolution and the standard ones below it and pick one (RandR): the
            // screen takes its size, and the picture is scaled to the display as before.
            com.winlator.cmod.xserver.extensions.RandrExtension randr =
                    xServer.getExtension(com.winlator.cmod.xserver.extensions.RandrExtension.MAJOR_OPCODE);
            // (A file Winlator/no-randr-modes on shared storage turns the modes off: for finding out what a RandR 1.3 breaks.)
            randr.setModesEnabled(!new File(android.os.Environment.getExternalStorageDirectory(), "Winlator/no-randr-modes").exists());
        }
        xServer.setWinHandler(winHandler);
        xServer.desktopSession = desktopSession;
        xServer.windowManager.desktopSession = desktopSession;
        if (linuxSession) {
            // glibc clients cannot use these: MIT-SHM needs the app's bionic SysV shim, and DRI3 only takes the
            // Wine wrapper's AHardwareBuffer sockets. Without them clients send images over the socket. Present stays:
            // Mesa sends Present requests unconditionally and libxcb drops the connection if the server lacks it.
            xServer.extensions.put(com.winlator.cmod.xserver.extensions.XkbExtension.MAJOR_OPCODE,
                    new com.winlator.cmod.xserver.extensions.XkbExtension());
            xServer.extensions.put(com.winlator.cmod.xserver.extensions.XFixesExtension.MAJOR_OPCODE,
                    new com.winlator.cmod.xserver.extensions.XFixesExtension());
            xServer.extensions.put(com.winlator.cmod.xserver.extensions.XInput2Extension.MAJOR_OPCODE,
                    new com.winlator.cmod.xserver.extensions.XInput2Extension(xServer));
            // An on-screen keyboard of the desktop types through XTEST.
            xServer.extensions.put(com.winlator.cmod.xserver.extensions.XTestExtension.MAJOR_OPCODE,
                    new com.winlator.cmod.xserver.extensions.XTestExtension(xServer));
            // Like a real X server, start with the focus on PointerRoot, not None.
            xServer.windowManager.setFocus(xServer.windowManager.rootWindow, WindowManager.FocusRevertTo.POINTER_ROOT);
            xServer.extensions.remove(MITSHMExtension.MAJOR_OPCODE);
            // Only "native" output talks DRI3 (a client hands over dma-bufs); the default draws on the CPU, which Mesa
            // picks by itself when the extension is missing.
            if (!isLinuxNativeOutput()) {
                xServer.extensions.remove(DRI3Extension.MAJOR_OPCODE);
            }
        }
        xServer.setRelativeMouseMovement(isRelativeMouseMovement);
        advertisePanelRefreshRates();

        boolean[] winStarted = { false };
        // A game that runs (it can be heard) but whose window the session never recognised as drawn would keep the loading screen up for
        // good. After a minute it goes anyway, and the windows the X server has are logged so that the reason can be found.
        if (linuxSession) handler.postDelayed(() -> {
            if (winStarted[0] || exiting.get() || isFinishing() || isDestroyed()) return;
            StringBuilder windows = new StringBuilder();
            try {
                for (Window w : xServer.windowManager.rootWindow.getChildren())
                    windows.append(" id=0x").append(Integer.toHexString(w.id)).append(' ').append(w.getWidth()).append('x').append(w.getHeight())
                            .append(w.isMappedTopLevel() ? " mapped" : " unmapped").append(';');
            } catch (RuntimeException e) {
                windows.append(" (cannot list: ").append(e).append(')');
            }
            Log.w("LinuxStartup", "stage=no_window_after_60s windows:" + windows);
            preloaderDialog.closeOnUiThread();
        }, 60_000);

        xServer.windowManager.addOnWindowModificationListener(new WindowManager.OnWindowModificationListener() {
            private void onApplicationWindowDrawn(Window window) {
                if (!winStarted[0] && isSessionApplicationWindow(window)) {
                    if (!simulateTouchScreen && (linuxSession || !preferences.getBoolean("touchscreen_toggle", false))) {
                        // A finger is its own pointer, in either direct-touch mode: no cursor to draw.
                        applyCursorVisibility();
                    }
                    preloaderDialog.closeOnUiThread();
                    winStarted[0] = true;
                    if (linuxSession) Log.i("LinuxStartup", "stage=first_window_content boot_ms=" + android.os.SystemClock.elapsedRealtime());
                    GameSessionRecorder.onWindow();
                }
            }

            /**
             * Wine's wrapper tags the window it renders with a _MESA_DRV property, and that is how the HUD finds the
             * window whose frames it counts. A Linux session has no such tag: the first top-level window that draws is it.
             */
            private void selectFrameRatingWindowOfLinuxSession(Window window, boolean direct) {
                if (!linuxSession) return;
                if (direct && !desktopSession) xServer.windowManager.protectGameWindow(window);
                // A game may present into a child of its top-level window (Shadow of the Tomb Raider does), and the
                // renderer counts frames by the window they are presented to.
                if (!(isSessionApplicationWindow(window) || direct && isInsideSessionApplicationWindow(window))) return;
                // Steam keeps its CPU-drawn windows next to the game, and one of them draws first. A window that
                // presents GPU frames (a dma-buf) is the game: it takes the counting over from a CPU-drawn window,
                // and from another presenting window once it holds the keyboard focus.
                if (direct && window.id != activeRendererWindowId && (!directRendererWindow
                        || window == xServer.windowManager.getFocusedWindow())) {
                    directRendererWindow = true;
                    activeRendererWindowId = window.id;
                    if (xServerView != null) xServerView.setSessionWindowId(window.id);
                    if (frameRatingWindowId != -1) {
                        frameRatingWindowId = window.id;
                        if (xServerView != null) xServerView.setFpsWindowId(window.id);
                    }
                }
                // Telemetry must count accepted direct frames even with the HUD hidden.
                if (activeRendererWindowId == -1) {
                    activeRendererWindowId = window.id;
                    if (xServerView != null) xServerView.setSessionWindowId(window.id);
                }
                if (frameRatingWindowId != -1) return;
                if (!(modernHud != null && modernHud.isUserEnabled())) return;
                frameRatingWindowId = window.id;
                activeRendererWindowId = window.id;
                if (xServerView != null) xServerView.setFpsWindowId(window.id);
                if (modernHud != null) runOnUiThread(() -> modernHud.onRendererDetected(null));
            }

            @Override
            public void onUpdateWindowContentDirect(Window window, com.winlator.cmod.xserver.Drawable drawable) {
                // A frame handed over as a dma-buf (or a hardware buffer) is the program drawing too. The renderer
                // counts the frame for the HUD itself; what is left to do is to pick the window it counts.
                onApplicationWindowDrawn(window);
                selectFrameRatingWindowOfLinuxSession(window, true);
            }

            @Override
            public void onUpdateWindowContent(Window window) {
                onApplicationWindowDrawn(window);
                selectFrameRatingWindowOfLinuxSession(window, false);

                if (window.id == activeRendererWindowId) GameSessionRecorder.onFrame();

                if (frameRatingWindowId == window.id) {
                    if (modernHud != null) modernHud.onFrame();
                } else if (frameRatingWindowId == -1 && (lastRendererName != null || linuxSession)
                        && isSessionApplicationWindow(window)
                        && modernHud != null && modernHud.isUserEnabled()) {

                    frameRatingWindowId = window.id;
                    activeRendererWindowId = window.id;
                    if (xServerView != null) xServerView.setSessionWindowId(window.id);
                    if (xServerView != null) xServerView.setFpsWindowId(window.id);
                    modernHud.onFrame();
                }
            }

            @Override
            public void onMapWindow(Window window) {
                assignTaskAffinity(window);
                // No window manager runs in a Linux session, so nothing would hand the keyboard to a window that
                // has just opened. A toolkit waits to be told: SDL keeps no keyboard focus and drops every key,
                // and only a program that asks for the focus itself (BeamNG does) ever gets one. So the server
                // gives it, the way a window manager would.
                if (linuxSession && !desktopSession && window.isMappedTopLevel() && window.acceptsAutomaticFocus()) {
                    xServer.windowManager.setFocus(window, WindowManager.FocusRevertTo.POINTER_ROOT);
                }
            }

            @Override
            public void onModifyWindowProperty(Window window, Property property) {
                changeFrameRatingVisibility(window, property);
            }

            @Override
            public void onUnmapWindow(Window window) {
                restoreFocusOfLinuxSession();
            }

            @Override
            public void onDestroyWindow(Window window) {
                changeFrameRatingVisibility(window, null);
                restoreFocusOfLinuxSession();
            }

            /**
             * When the focused window goes away (Steam's achievement toast takes the focus, then closes), X reverts the
             * focus to nothing, and a window manager would hand it back. Without one the game keeps no focus: SDL
             * drops its gamepad and keyboard input and Feral's games pause.
             */
            private void restoreFocusOfLinuxSession() {
                if (!linuxSession || desktopSession) return;
                WindowManager windowManager = xServer.windowManager;
                Window focused = windowManager.getFocusedWindow();
                if (focused != null && focused != windowManager.rootWindow
                        && focused.getMapState() == Window.MapState.VIEWABLE) return;
                Window previous = windowManager.getPreviouslyFocusedViewableWindow();
                if (previous != null) windowManager.setFocus(previous, WindowManager.FocusRevertTo.POINTER_ROOT);
            }
        });

        if (!midiSoundFont.equals("")) {
            try {
                final InputStream in;
                if (midiSoundFont.equals(MidiManager.DEFAULT_SF2_FILE)) {
                    in = getAssets().open(MidiManager.SF2_ASSETS_DIR + "/" + midiSoundFont);
                } else {
                    in = null;
                }
                MidiManager.OnMidiLoadedCallback callback = new MidiManager.OnMidiLoadedCallback() {
                    @Override
                    public void onSuccess(SF2Soundbank soundbank) {
                        midiHandler = new MidiHandler();
                        midiHandler.setSoundBank(soundbank);
                        midiHandler.start();
                    }

                    @Override
                    public void onFailed(Exception e) {
                        if (in != null) {
                            try {
                                in.close();
                            } catch (Exception e2) {
                            }
                        }
                    }
                };
                if (midiSoundFont.equals(MidiManager.DEFAULT_SF2_FILE)) {
                    MidiManager.load(in, callback);
                } else {
                    MidiManager.load(new File(MidiManager.getSoundFontDir(this), midiSoundFont), callback);
                }
            } catch (Exception e) {
            }
        }

        String controlsProfile = shortcut != null ? shortcut.getExtra("controlsProfile", "") : "";

        createNotifcationChannel();

        Intent notificationIntent = new Intent(this, XServerDisplayActivity.class);
        PendingIntent pendingIntent = PendingIntent.getActivity(this, 0, notificationIntent,
                PendingIntent.FLAG_IMMUTABLE);
        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_ab_gear_0011)
                .setContentTitle("Winlator")
                .setContentText("Winlator is running, do not kill or swipe this notification")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(pendingIntent)
                .setAutoCancel(false);

        NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, builder.build());

        Runnable runnable = () -> {
            setupUI();
            applyCursorVisibility();
        setupSidebarInputControls();
            if (controlsProfile.isEmpty()) {

                simulateConfirmInputControlsDialog();
            }
            // The platform of the container starts the program (it calls back startLinuxEnvironment or startWindowsEnvironment).
            Executors.newSingleThreadExecutor().execute(() -> com.skynetemu.app.platform.AppPlatforms.forProgram(container, shortcut != null ? shortcut.path : null).launcher().start(this));
        };

        Runnable begin = () -> {
            if (isFinishing() || isDestroyed() || exiting.get()) return;
            if (xServer.screenInfo.height > xServer.screenInfo.width) {
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
                configChangedCallback = runnable;
            } else runnable.run();
        };
        if ("auto".equalsIgnoreCase(getSelectedRendererDriverId()) && !isDisplayXEnabled() && !useEglRenderer()) {
            Thread prepareRenderer = new Thread(() -> {
                try {
                    if (linuxSession) Log.i("LinuxStartup", "stage=renderer_selection boot_ms=" + android.os.SystemClock.elapsedRealtime());
                    preloaderDialog.setStatusText("Selecting Android renderer driver…");
                    resolvedRendererDriverId = com.winlator.cmod.contents.RendererDriverCatalog.resolve(
                            getApplicationContext(), "auto", isLinuxNativeOutput(), preloaderDialog::setStatusText);
                    Log.i("RendererDriver", "requested=auto selected=" + resolvedRendererDriverId);
                    if (linuxSession) Log.i("LinuxStartup", "stage=renderer_selected boot_ms=" + android.os.SystemClock.elapsedRealtime());
                    preloaderDialog.setStatusText(getString(R.string.starting_up));
                    runOnUiThread(begin);
                } catch (Exception error) {
                    runOnUiThread(() -> showRendererDriverFailure(error.getMessage()));
                }
            }, "RendererDriverSelection");
            prepareRenderer.setDaemon(true);
            prepareRenderer.start();
        } else begin.run();
    }

    /** The window that means the program has started: Wine's marked main window, or a native program's top-level window. */
    private boolean isSessionApplicationWindow(Window window) {
        // A desktop has no one program: the first window that draws shows it is up (what is a top-level window is the window manager's frames).
        if (desktopSession) return window.attributes.isMapped() && window.isInputOutput() && window.getWidth() > 1 && window.getHeight() > 1;
        return linuxSession ? window.isMappedTopLevel() : window.isApplicationWindow();
    }

    private boolean isInsideSessionApplicationWindow(Window window) {
        if (!window.attributes.isMapped() || window.getWidth() <= 1 || window.getHeight() <= 1) return false;
        for (Window ancestor = window.getParent(); ancestor != null; ancestor = ancestor.getParent()) {
            if (!ancestor.attributes.isMapped()) return false;
            if (isSessionApplicationWindow(ancestor)) return true;
        }
        return false;
    }

    private int parseContainerIdFromDesktopFile(File desktopFile) {
        int containerId = 0;
        if (desktopFile.exists()) {
            try (BufferedReader reader = new BufferedReader(new FileReader(desktopFile))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.startsWith("container_id:")) {
                        containerId = Integer.parseInt(line.split(":")[1].trim());
                        break;
                    }
                }
            } catch (IOException | NumberFormatException e) {
                Log.e("XServerDisplayActivity", "Error parsing container_id from .desktop file", e);
            }
        }
        return containerId;
    }

    private boolean parseBoolean(String value) {

        if ("true".equalsIgnoreCase(value) || "1".equals(value) || "yes".equalsIgnoreCase(value)) {
            return true;
        }

        return false;
    }

    private float capturedRemainderX, capturedRemainderY;

    private void handleCapturedPointer(MotionEvent event) {
        switch (event.getAction()) {
            case MotionEvent.ACTION_BUTTON_PRESS: {
                int button = event.getActionButton();
                if (button == MotionEvent.BUTTON_PRIMARY) {
                    if (xServer.isRelativeMouseMovement()) winHandler.mouseEvent(MouseEventFlags.LEFTDOWN, 0, 0, 0);
                    else xServer.injectPointerButtonPress(Pointer.Button.BUTTON_LEFT);
                } else if (button == MotionEvent.BUTTON_SECONDARY) {
                    if (xServer.isRelativeMouseMovement()) winHandler.mouseEvent(MouseEventFlags.RIGHTDOWN, 0, 0, 0);
                    else xServer.injectPointerButtonPress(Pointer.Button.BUTTON_RIGHT);
                } else if (button == MotionEvent.BUTTON_TERTIARY) {
                    if (xServer.isRelativeMouseMovement()) winHandler.mouseEvent(MouseEventFlags.MIDDLEDOWN, 0, 0, 0);
                    else xServer.injectPointerButtonPress(Pointer.Button.BUTTON_MIDDLE);
                }
                break;
            }
            case MotionEvent.ACTION_BUTTON_RELEASE: {
                int button = event.getActionButton();
                if (button == MotionEvent.BUTTON_PRIMARY) {
                    if (xServer.isRelativeMouseMovement()) winHandler.mouseEvent(MouseEventFlags.LEFTUP, 0, 0, 0);
                    else xServer.injectPointerButtonRelease(Pointer.Button.BUTTON_LEFT);
                } else if (button == MotionEvent.BUTTON_SECONDARY) {
                    if (xServer.isRelativeMouseMovement()) winHandler.mouseEvent(MouseEventFlags.RIGHTUP, 0, 0, 0);
                    else xServer.injectPointerButtonRelease(Pointer.Button.BUTTON_RIGHT);
                } else if (button == MotionEvent.BUTTON_TERTIARY) {
                    if (xServer.isRelativeMouseMovement()) winHandler.mouseEvent(MouseEventFlags.MIDDLEUP, 0, 0, 0);
                    else xServer.injectPointerButtonRelease(Pointer.Button.BUTTON_MIDDLE);
                }
                break;
            }
            case MotionEvent.ACTION_MOVE:
            case MotionEvent.ACTION_HOVER_MOVE: {
                // A fast mouse's samples arrive batched, and relative values are not accumulated in a batch: every sample counts.
                float sumX = event.getX(), sumY = event.getY();
                for (int h = event.getHistorySize() - 1; h >= 0; h--) {
                    sumX += event.getHistoricalX(h);
                    sumY += event.getHistoricalY(h);
                }
                float[] p = XForm.transformPoint(xform, sumX + capturedRemainderX, sumY + capturedRemainderY);
                int dx = (int) p[0];
                int dy = (int) p[1];
                capturedRemainderX = p[0] - dx;
                capturedRemainderY = p[1] - dy;
                if (xServer.isRelativeMouseMovement())
                    winHandler.mouseEvent(MouseEventFlags.MOVE, dx, dy, 0);
                else
                    xServer.injectPointerMoveDelta(dx, dy);
                break;
            }
            case MotionEvent.ACTION_SCROLL: {
                float scrollY = event.getAxisValue(MotionEvent.AXIS_VSCROLL);
                if (scrollY <= -1.0f) {
                    if (xServer.isRelativeMouseMovement()) {
                        winHandler.mouseEvent(MouseEventFlags.WHEEL, 0, 0, (int) scrollY * 270);
                    } else {
                        xServer.injectPointerButtonPress(Pointer.Button.BUTTON_SCROLL_DOWN);
                        xServer.injectPointerButtonRelease(Pointer.Button.BUTTON_SCROLL_DOWN);
                    }
                } else if (scrollY >= 1.0f) {
                    if (xServer.isRelativeMouseMovement()) {
                        winHandler.mouseEvent(MouseEventFlags.WHEEL, 0, 0, (int) scrollY * 270);
                    } else {
                        xServer.injectPointerButtonPress(Pointer.Button.BUTTON_SCROLL_UP);
                        xServer.injectPointerButtonRelease(Pointer.Button.BUTTON_SCROLL_UP);
                    }
                }
                break;
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == MainActivity.EDIT_INPUT_CONTROLS_REQUEST_CODE && resultCode == Activity.RESULT_OK) {
            if (editInputControlsCallback != null) {
                editInputControlsCallback.run();
                editInputControlsCallback = null;
            }
        }
    }

    private com.winlator.cmod.perf.PerformanceSession performanceSession;

    @Override
    public void onResume() {
        super.onResume();
        if (!exiting.get()) com.winlator.cmod.perf.GameModeSignal.report(this, true);
        if (xServerView != null) xServerView.setDisplayRateActive(!exiting.get());
        if (performanceSession != null) performanceSession.resume();

        if (environment != null) {
            xServerView.onResume();
            if (!isPaused) environment.onResume();   // a game the user paused stays paused
        }
        startTime = System.currentTimeMillis();
        handler.postDelayed(savePlaytimeRunnable, SAVE_INTERVAL_MS);
        if (!isInPictureInPictureMode() && !linuxSession && !isPaused)
            ProcessHelper.resumeAllWineProcesses();
        restoreLinuxGameFocus();
    }

    @Override
    public void onPause() {
        if (xServerView != null) xServerView.setDisplayRateActive(false);
        if (winHandler != null) winHandler.resetGamepadState();
        com.winlator.cmod.perf.GameModeSignal.report(this, false);
        if (taskManagerSidebar != null) taskManagerSidebar.stop();
        if (inputControlsView != null) inputControlsView.cancelNativeInput();
        if (touchpadView != null) touchpadView.cancelNativeTouches();
        super.onPause();

        if (!isInPictureInPictureMode()) {
            if (performanceSession != null) performanceSession.suspend();
            if (environment != null) {
                environment.onPause();
                xServerView.onPause();
            }

            if (!linuxSession) ProcessHelper.pauseAllWineProcesses();
        }

        savePlaytimeData();
        handler.removeCallbacks(savePlaytimeRunnable);
    }

    private void enterPipMode() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        int w = xServer.screenInfo.width;
        int h = xServer.screenInfo.height;
        PictureInPictureParams.Builder builder = new PictureInPictureParams.Builder()
                .setAspectRatio(new Rational(w, h));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && xServerView != null) {
            int[] loc = new int[2];
            xServerView.getLocationOnScreen(loc);
            Rect hint = new Rect(loc[0], loc[1],
                    loc[0] + xServerView.getWidth(), loc[1] + xServerView.getHeight());
            builder.setSourceRectHint(hint);
        }
        enterPictureInPictureMode(builder.build());
    }

    @Override
    public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode,
            Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig);
        if (xServerView == null) return;
        xServerView.setPipMode(isInPictureInPictureMode);
        if (!isInPictureInPictureMode) {
            xServerView.post(() -> {
                if (xServerView == null) return;
                int w = xServerView.getWidth();
                int h = xServerView.getHeight();
                if (w > 0 && h > 0) xServerView.onSurfaceChanged(w, h);
            });
        }
    }

    private void savePlaytimeData() {
        long endTime = System.currentTimeMillis();
        long playtime = endTime - startTime;

        if (playtime < 0) {
            playtime = 0;
        }

        SharedPreferences.Editor editor = playtimePrefs.edit();
        String playtimeKey = shortcutName + "_playtime";

        long totalPlaytime = playtimePrefs.getLong(playtimeKey, 0) + playtime;
        editor.putLong(playtimeKey, totalPlaytime);
        editor.apply();

        startTime = System.currentTimeMillis();
    }

    private void incrementPlayCount() {
        SharedPreferences.Editor editor = playtimePrefs.edit();
        String playCountKey = shortcutName + "_play_count";
        int playCount = playtimePrefs.getInt(playCountKey, 0) + 1;
        editor.putInt(playCountKey, playCount);
        editor.apply();
    }

    /** Hands what is known about the game that is about to start to the telemetry recorder (which does nothing when telemetry is off). */
    private void startGameSessionRecording() {
        if (!Telemetry.isEnabled()) return;
        try {
            boolean storageKnown = false, internal = false;
            if (shortcut != null) {
                GameFolder game = GameFolder.of(imageFs, container, shortcut.path);
                if (game != null) {
                    storageKnown = true;
                    internal = GameFolder.isInternal(this, game.folder);
                }
            }
            GameSessionRecorder.start(this,
                    blankToNull(shortcut != null ? shortcut.getExtra("gameProfile") : ""),
                    blankToNull(shortcut != null ? shortcut.getExtra("gameProfileVersion") : ""),
                    blankToNull(container.getExtra("configId")),
                    blankToNull(container.getWineVersion()),
                    blankToNull(container.getEmulator()),
                    blankToNull(container.getGraphicsDriver()),
                    envVars.has("SKY_FSCACHE"),
                    storageKnown ? (internal ? "internal" : "shared") : null);
        }
        catch (RuntimeException ignored) {}
    }

    private static String blankToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    /** The version download of a job: the downloader types into this session's Steam console, the overlay shows how far it is. */
    private void startVersionDownload(String jobKey) {
        com.winlator.cmod.linux.SteamPaths paths = new com.winlator.cmod.linux.SteamPaths(container.getLinuxHomeDir());
        com.winlator.cmod.linux.SteamDownloadJob job = com.winlator.cmod.linux.SteamDownloadJob.load(paths.jobsDir(), jobKey);
        if (job == null) {
            Toast.makeText(this, "The download job is missing.", Toast.LENGTH_LONG).show();
            return;
        }
        downloadTitle = job.gameName + " " + job.versionLabel;
        downloadOverlay = new com.winlator.cmod.ui.library.SteamDownloadOverlay(this, downloadTitle,
                () -> { if (versionDownloader != null) versionDownloader.cancel(); }, this::exit);
        // "steam_download_no_overlay" (debugging): the client's own window stays visible to watch its console.
        if (!getIntent().getBooleanExtra("steam_download_no_overlay", false)) runOnUiThread(downloadOverlay::show);
        versionDownloader = new com.winlator.cmod.linux.SteamVersionDownloader(job, container.getLinuxHomeDir(),
                (finished, folder) -> com.winlator.cmod.linux.GameVersionShortcut.create(this, finished, folder, message -> { }),
                status -> {
                    downloadOverlay.update(status);
                    com.winlator.cmod.linux.DownloadNotification.update(this, downloadTitle, status);
                    if (status.state == com.winlator.cmod.linux.SteamDownloadJob.State.CANCELLED) exit();
                });
        versionDownloader.start();
    }

    private void exit() {
        if (!exiting.compareAndSet(false, true)) return;
        if (xServerView != null) xServerView.setDisplayRateActive(false);
        com.winlator.cmod.perf.GameModeSignal.report(this, false);
        com.winlator.cmod.linux.FramePipelineDiagnostics.stop();
        if (performanceSession != null) performanceSession.close();
        com.winlator.cmod.telemetry.LinuxDiagnostics.stop();
        GameSessionRecorder.end();
        NotificationManagerCompat.from(this).cancel(NOTIFICATION_ID);
        boolean removeLoadingBar = PreferenceManager.getDefaultSharedPreferences(this)
                .getBoolean("remove_loading_bar_when_booting_games", false);
        if (!removeLoadingBar) preloaderDialog.showOnUiThread(R.string.shutdown);

        if (xServerView != null) {
            xServerView.forceCleanup();
        }

        savePlaytimeData();
        handler.removeCallbacks(savePlaytimeRunnable);

        if (midiHandler != null)
            midiHandler.stop();

        if (xServer != null) {
            com.winlator.cmod.xserver.extensions.XInput2Extension xi = xServer.getExtension(com.winlator.cmod.xserver.extensions.XInput2Extension.MAJOR_OPCODE);
            if (xi != null) xi.touch.close();
        }
        if (environment != null)
            environment.stopEnvironmentComponents();
        if (winHandler != null)
            winHandler.stop();
        if (wineRequestHandler != null)
            wineRequestHandler.stop();

        Executors.newSingleThreadExecutor().execute(() -> {

            try {
                if (environment != null) environment.awaitTeardown();
            } catch (IllegalStateException error) {
                Log.e("ContainerShutdown", "Container shutdown did not complete", error);
                runOnUiThread(() -> {
                    preloaderDialog.closeOnUiThread();
                    exiting.set(false);
                    new android.app.AlertDialog.Builder(this).setMessage(R.string.container_shutdown_failed)
                            .setPositiveButton(android.R.string.ok, null).show();
                });
                return;
            }
            if (shortcut != null && GameSaveManager.shouldAutoBackup(this, shortcut)) {
                GameSaveManager.BackupResult saveResult = GameSaveManager.backup(shortcut, true);
                if (saveResult.ok) {
                    Log.i("GameSaveManager", "Auto backup completed: " + saveResult.fileCount + " files");
                } else {
                    Log.w("GameSaveManager", "Auto backup skipped/failed: " + saveResult.error);
                }
            }

            // The process ends right after this: one bounded attempt to send the session summary.
            if (performanceSession != null) performanceSession.awaitRestore();
            Telemetry.flushNow(1500);
            preloaderDialog.closeOnUiThread();
            runOnUiThread(() -> AppUtils.restartApplication(getApplicationContext()));
        });
    }

    @Override
    protected void onDestroy() {
        if (winHandler != null && !exiting.get()) winHandler.stop();
        if (liftedUi != null && inputControlsView != null) inputControlsView.setUiTouchTarget(null);
        if (liftedUi != null) { com.winlator.cmod.linux.LinuxLiftedUiOverlay.detach(findViewById(R.id.FLXServerDisplay), liftedUi); liftedUi = null; }
        com.winlator.cmod.perf.GameModeSignal.report(this, false);
        if (steamGameLaunchMonitor != null) steamGameLaunchMonitor.stop();
        if (steamConsoleBridge != null) steamConsoleBridge.stop();
        if (!isChangingConfigurations() && environment != null)
            environment.stopEnvironmentComponents();
        if (inputControlsView != null) inputControlsView.cancelNativeInput();
        if (touchpadView != null) touchpadView.cancelNativeTouches();
        com.winlator.cmod.linux.FramePipelineDiagnostics.stop();
        if (performanceSession != null) performanceSession.close();
        if (realMouseListener != null) {
            InputManager inputManager = (InputManager)getSystemService(Context.INPUT_SERVICE);
            if (inputManager != null) inputManager.unregisterInputDeviceListener(realMouseListener);
            realMouseListener = null;
        }
        if (winlatorLogcatLogger != null) {
            ProcessHelper.removeDebugCallback(winlatorLogcatLogger);
            winlatorLogcatLogger.stop();
            winlatorLogcatLogger = null;
        }
        if (taskManagerSidebar != null) taskManagerSidebar.stop();
        if (xServer != null) {
            com.winlator.cmod.xserver.extensions.XInput2Extension xi = xServer.getExtension(com.winlator.cmod.xserver.extensions.XInput2Extension.MAJOR_OPCODE);
            if (xi != null) xi.touch.close();
        }
        LsfgManager.endSession();
        super.onDestroy();
    }

    @Override
    protected void onStop() {
        super.onStop();
        savePlaytimeData();
        handler.removeCallbacks(savePlaytimeRunnable);
    }

    @Override
    public void onBackPressed() {
        // The Steam client has no side panel; leaving it is Steam's own "Exit Steam".
        if (steamClientSession) return;
        if (environment != null) {
            if (!drawerLayout.isDrawerOpen(GravityCompat.START)) {
                drawerLayout.openDrawer(GravityCompat.START);
            } else
                drawerLayout.closeDrawers();
        }
    }

    private void showVibrationDialog() {
        if (winHandler == null)
            return;

        Context context = this;
        int maxControllers = winHandler.getMaxControllers();
        boolean[] checkedItems = new boolean[maxControllers];
        String[] items = new String[maxControllers];

        for (int i = 0; i < maxControllers; i++) {
            items[i] = getString(R.string.vibration_slot, i + 1);
            checkedItems[i] = winHandler.isVibrationEnabledForSlot(i);
        }

        new androidx.appcompat.app.AlertDialog.Builder(context)
                .setTitle(R.string.vibration)
                .setMultiChoiceItems(items, checkedItems, (dialog, which, isChecked) -> {
                    winHandler.setVibrationEnabledForSlot(which, isChecked);
                })
                .setPositiveButton(R.string.ok, null)
                .show();
    }

    private InputManager.InputDeviceListener realMouseListener;

    /**
     * A mouse that is a device of its own. While the window holds the pointer captured Android reports a mouse as
     * MOUSE_RELATIVE, and some mice carry a joystick interface too; the phone's own touchpad (sec_touchpad), a
     * keyboard's trackpad, the touch screen and game pads are not mice.
     */
    private static boolean isRealMouse(InputDevice device) {
        if (device == null || device.isVirtual()) return false;
        int sources = device.getSources();
        boolean pointer = (sources & InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE
                || (sources & InputDevice.SOURCE_MOUSE_RELATIVE) == InputDevice.SOURCE_MOUSE_RELATIVE;
        if (!pointer) return false;
        return (sources & (InputDevice.SOURCE_TOUCHSCREEN | InputDevice.SOURCE_TOUCHPAD | InputDevice.SOURCE_GAMEPAD)) == 0;
    }

    /**
     * Track physical mouse devices. Explicit touchpad mode still accepts fingers; cursor visibility follows the mode.
     */
    private void watchRealMouse() {
        InputManager inputManager = (InputManager)getSystemService(Context.INPUT_SERVICE);
        if (inputManager == null) return;
        applyRealMouse();
        realMouseListener = new InputManager.InputDeviceListener() {
            @Override public void onInputDeviceAdded(int deviceId) { applyRealMouse(); }
            @Override public void onInputDeviceRemoved(int deviceId) { applyRealMouse(); }
            @Override public void onInputDeviceChanged(int deviceId) { applyRealMouse(); }
        };
        inputManager.registerInputDeviceListener(realMouseListener, null);
    }

    private void applyRealMouse() {
        boolean connected = false;
        for (int id : InputDevice.getDeviceIds()) {
            if (isRealMouse(InputDevice.getDevice(id))) { connected = true; break; }
        }
        final boolean realMouse = connected;
        runOnUiThread(() -> {
            realMouseConnected = realMouse;
            applyCursorVisibility();
        });
    }

    private void applyCursorVisibility() {
        if (android.os.Looper.myLooper() != getMainLooper()) {
            runOnUiThread(this::applyCursorVisibility);
            return;
        }
        if (isDestroyed()) return;
        boolean touchpad = "touchpad".equals(touchInputMode);
        if (touchpadView != null) {
            touchpadView.setTouchpadMode(touchpad);
            touchpadView.setRealMouseConnected(realMouseConnected && !touchpad);
        }
        if (xServerView != null) {
            // While a game confines the pointer (mouse look) its own cursor decides: the forced arrow would sit over the game.
            boolean gameHoldsPointer = xServer != null && xServer.grabManager.getConfineWindow() != null;
            xServerView.setForceCursor(touchpad || (realMouseConnected && !gameHoldsPointer));
            xServerView.setCursorVisible(touchpad || realMouseConnected);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus && inputControlsView != null) inputControlsView.cancelNativeInput();
        if (!hasFocus && touchpadView != null) touchpadView.cancelNativeTouches();

        if (touchpadView != null) {
            if (hasFocus && cursorLock) {
                // Captured pointer events (a physical mouse) go to the focused view only; the touchpad starts without focus.
                if (!touchpadView.hasFocus()) touchpadView.requestFocus();
                touchpadView.requestPointerCapture();
            }
            else if (!hasFocus)
                touchpadView.releasePointerCapture();
        }
        if (hasFocus) restoreLinuxGameFocus();
    }

    private void restoreLinuxGameFocus() {
        if (!linuxSession || desktopSession || xServer == null) return;
        try (com.winlator.cmod.xserver.XLock lock = xServer.lock(
                XServer.Lockable.WINDOW_MANAGER, XServer.Lockable.INPUT_DEVICE)) {
            xServer.windowManager.restoreGameFocus();
            xServer.inputDeviceManager.refreshFocusedWindow();
        }
    }

    private void setupWineSystemFiles() {
        String imgVersion = String.valueOf(imageFs.getVersion());
        boolean containerDataChanged = false;

        if (!container.getExtra("imgVersion").equals(imgVersion)) {
            applyGeneralPatches(container);
            container.putExtra("imgVersion", imgVersion);
            containerDataChanged = true;
        }

        String dxwrapper = this.dxwrapper;

        if (dxwrapper.contains("dxvk")) {
            String dxvkWrapper = "dxvk-" + dxwrapperConfig.get("version");
            String vkd3dWrapper = "vkd3d-" + dxwrapperConfig.get("vkd3dVersion");
            String ddrawrapper = dxwrapperConfig.get("ddrawrapper");
            dxwrapper = dxvkWrapper + ";" + vkd3dWrapper + ";" + ddrawrapper;
        }

        if (!dxwrapper.equals(container.getExtra("dxwrapper"))) {
            extractDXWrapperFiles(dxwrapper);
            container.putExtra("dxwrapper", dxwrapper);
            containerDataChanged = true;
        }

        String wincomponents = shortcut != null ? shortcut.getExtra("wincomponents", container.getWinComponents())
                : container.getWinComponents();
        if (!wincomponents.equals(container.getExtra("wincomponents"))) {
            extractWinComponentFiles();
            container.putExtra("wincomponents", wincomponents);
            containerDataChanged = true;
        }

        String desktopTheme = container.getDesktopTheme();
        if (!(desktopTheme + "," + xServer.screenInfo).equals(container.getExtra("desktopTheme"))) {
            WineThemeManager.apply(this, new WineThemeManager.ThemeInfo(desktopTheme), xServer.screenInfo);
            container.putExtra("desktopTheme", desktopTheme + "," + xServer.screenInfo);
            containerDataChanged = true;
        }

        WineStartMenuCreator.create(this, container);
        WineUtils.createDosdevicesSymlinks(container);

        int inputType = container.getInputType();
        if (shortcut != null) {
            String shortcutInputType = shortcut.getExtra("inputType");
            if (!shortcutInputType.isEmpty()) {
                inputType = Byte.parseByte(shortcutInputType);
            }
        }
        boolean dinputEnabled = (inputType & WinHandler.FLAG_INPUT_TYPE_DINPUT) == WinHandler.FLAG_INPUT_TYPE_DINPUT;

        boolean exclusiveXInput = container.isExclusiveXInput();
        if (shortcut != null) {
            String extra = shortcut.getExtra("exclusiveXInput");
            if (!extra.isEmpty())
                exclusiveXInput = extra.equals("1");
        }

        WineUtils.setJoystickRegistryKeys(container, dinputEnabled, exclusiveXInput);

        if (shortcut != null)
            startupSelection = shortcut.getExtra("startupSelection", String.valueOf(container.getStartupSelection()));
        else
            startupSelection = String.valueOf(container.getStartupSelection());

        if (!startupSelection.equals(container.getExtra("startupSelection"))) {
            WineUtils.changeServicesStatus(container, startupSelection);
            container.putExtra("startupSelection", startupSelection);
            containerDataChanged = true;
        }
        if (containerDataChanged)
            container.saveData();
    }

    /**
     * The experimental file-system cache (libfscache.so, see winlator/fscache.c): a switch on the container that a shortcut can
     * override (its "fileCache" extra is "" to follow the container, "1" for on, "0" for off). It becomes the SKY_FSCACHE
     * variables the launcher reads; a SKY_FSCACHE the user typed among the environment variables is left alone unless the
     * shortcut says off.
     */
    private void applyFileCache() {
        String own = shortcut != null ? shortcut.getExtra("fileCache") : "";
        boolean on = own.isEmpty() ? "1".equals(container.getExtra("fileCache")) : "1".equals(own);
        if (!own.isEmpty() && !on) {
            envVars.remove("SKY_FSCACHE");
            envVars.remove("SKY_FSCACHE_PROBE");
        } else if (on && !envVars.has("SKY_FSCACHE")) {
            envVars.put("SKY_FSCACHE", "1");
            if (!envVars.has("SKY_FSCACHE_PROBE")) envVars.put("SKY_FSCACHE_PROBE", "1");
        }
    }

    private void setupXEnvironment() throws PackageManager.NameNotFoundException {

        envVars.put("LC_ALL", lc_all);
        envVars.put("WINEPREFIX", imageFs.wineprefix);

        boolean enableWineDebug = preferences.getBoolean("enable_wine_debug", AppUtils.isDebugBuild(this));
        String wineDebugChannels = preferences.getString("wine_debug_channels",
                SettingsFragment.DEFAULT_WINE_DEBUG_CHANNELS);
        envVars.put("WINEDEBUG", enableWineDebug && !wineDebugChannels.isEmpty()
                ? "+" + wineDebugChannels.replace(",", ",+")
                : "-all");

        String rootPath = imageFs.getRootDir().getPath();
        FileUtils.clear(imageFs.getTmpDir());

        guestProgramLauncherComponent = new GuestProgramLauncherComponent(
                contentsManager,
                contentsManager.getProfileByEntryName(container.getWineVersion()),
                shortcut);

        if (container != null) {
            if (Byte.parseByte(startupSelection) == Container.STARTUP_SELECTION_AGGRESSIVE) {

            }
            guestProgramLauncherComponent.setContainer(this.container);
            guestProgramLauncherComponent.setWineInfo(this.wineInfo);

            if (windowsLaunchPlan.nativeArm64) {
                List<String> arguments = new ArrayList<>(Arrays.asList(
                        windowsLaunchPlan.wineArguments(xServer.screenInfo.toString(), shortcut)));
                appendWindowsProfileArguments(arguments);
                guestProgramLauncherComponent.setNativeArm64Arguments(arguments.toArray(new String[0]));
            } else {
                guestProgramLauncherComponent.setGuestExecutable("wine explorer /desktop=shell," + xServer.screenInfo + " " + getWineStartCommand());
            }

            envVars.putAll(container.getEnvVars());
            if (shortcut != null && container != null && !container.isLinux()) {
                GameProfiles.Effective windowsProfile = GameProfiles.resolve(this, container, shortcut);
                if (windowsProfile != null) envVars.putAll(windowsProfile.env);
            }
            if (shortcut != null)
                envVars.putAll(shortcut.getExtra("envVars"));

            applyFileCache();

            applyOpenGLDriverEnvVars();
            windowsLaunchPlan.applyEnvironment(envVars);

            if (!wineCpuTopologyValue.isEmpty()) {
                envVars.put("WINE_CPU_TOPOLOGY", wineCpuTopologyValue);
            }

            if (!envVars.has("WINEESYNC")) {
                envVars.put("WINEESYNC", "1");
            }
            if (!envVars.has("WINE_FAST_YIELD")) {
                envVars.put("WINE_FAST_YIELD", "1");
            }

            ArrayList<String> bindingPaths = new ArrayList<>();
            for (String[] drive : container.drivesIterator()) {
                bindingPaths.add(drive[1]);
            }

            guestProgramLauncherComponent.setBindingPaths(bindingPaths.toArray(new String[0]));

            guestProgramLauncherComponent.setBox64Preset(
                    shortcut != null
                            ? shortcut.getExtra("box64Preset", container.getBox64Preset())
                            : container.getBox64Preset());

            guestProgramLauncherComponent.setFEXCorePreset(
                    shortcut != null
                            ? shortcut.getExtra("fexcorePreset", container.getFEXCorePreset())
                            : container.getFEXCorePreset());
        }

        if (overrideEnvVars != null) {
            envVars.putAll(overrideEnvVars);
            overrideEnvVars.clear();
        }

        environment = new XEnvironment(this, imageFs);
        environment.addComponent(
                new SysVSharedMemoryComponent(
                        xServer,
                        UnixSocketConfig.createSocket(rootPath, UnixSocketConfig.SYSVSHM_SERVER_PATH)));
        environment.addComponent(
                com.skynetemu.app.display.DisplayServers.forSession(linuxSession).createConnector(
                        xServer,
                        UnixSocketConfig.createSocket(rootPath, UnixSocketConfig.XSERVER_PATH)));

        if (audioDriver.equals("alsa")) {
            envVars.put("ANDROID_ALSA_SERVER", rootPath + UnixSocketConfig.ALSA_SERVER_PATH);
            envVars.put("ANDROID_ASERVER_USE_SHM", "true");
            environment.addComponent(
                    new ALSAServerComponent(
                            UnixSocketConfig.createSocket(rootPath, UnixSocketConfig.ALSA_SERVER_PATH)));
        } else if (audioDriver.equals("pulseaudio") || audioDriver.equals("pulse-audio-gn")) {
            envVars.put("PULSE_SERVER", rootPath + UnixSocketConfig.PULSE_SERVER_PATH);
            environment.addComponent(
                    new PulseAudioComponent(
                            UnixSocketConfig.createSocket(rootPath, UnixSocketConfig.PULSE_SERVER_PATH),
                            audioDriver.equals("pulse-audio-gn")));
        }

        guestProgramLauncherComponent.setEnvVars(envVars);
        guestProgramLauncherComponent.setTerminationCallback((status) -> {
            GameSessionRecorder.onGuestExit(status);
            runOnUiThread(() -> onWineProgramExit(guestProgramLauncherComponent, status));
        });

        environment.addComponent(guestProgramLauncherComponent);

        File devInputDir = new File(imageFs.getRootDir(), "dev/input");
        if (devInputDir.exists() || devInputDir.mkdirs()) {

        }

        startGameSessionRecording();
        environment.startEnvironmentComponents();
        if (performanceSession != null) performanceSession.setGuestRoot(guestProgramLauncherComponent.getPid());

        winHandler.start();

        if (wineRequestHandler != null)
            wineRequestHandler.start();

        dxwrapperConfig = null;

    }

    private void onWineProgramExit(GuestProgramLauncherComponent launcher, int status) {
        if (exiting.get() || isFinishing() || isDestroyed()) return;
        if (!launcher.getOutput().hasFailure(status)) {
            exit();
            return;
        }
        String message = launcher.getOutput().exitMessage(status, launcher.secondsRunning());
        com.winlator.cmod.telemetry.ErrorReporter.report("wine_program_exit", "WineProgramExit", message);
        showProgramExitDialog(message);
    }

    private com.winlator.cmod.linux.SteamGameLaunchMonitor steamGameLaunchMonitor;
    private com.winlator.cmod.linux.SteamConsoleBridge steamConsoleBridge;
    private com.winlator.cmod.linux.SteamVersionDownloader versionDownloader;
    private com.winlator.cmod.ui.library.SteamDownloadOverlay downloadOverlay;
    private String downloadTitle = "";

    /** A Linux program ended: a failure is explained to the user before the session is closed. */
    private void onLinuxProgramExit(LinuxProgramLauncherComponent launcher, int prootStatus) {
        int status = launcher.guestStatus(prootStatus);
        if (versionDownloader != null && !versionDownloader.over() && !exiting.get()) {
            // The Steam client the download runs in has gone: the download fails (it can be resumed) and its screen says so.
            versionDownloader.sessionEnded(status == 0 ? "Steam was closed before the download finished."
                    : "Steam stopped (" + (status > 128 ? "signal " + (status - 128) : "code " + status) + "). Start the download again.");
            return;
        }
        if (status == 0 || exiting.get() || isFinishing() || isDestroyed()) {
            exit();
            return;
        }
        preloaderDialog.closeOnUiThread();
        com.winlator.cmod.telemetry.ErrorReporter.linuxExit(status, launcher.secondsRunning(), launcher.setupDescription(), launcher.lastOutput(40));
        // Exit reporting captured this session's suppliers; a dead launcher must not trigger later stall warnings.
        com.winlator.cmod.telemetry.LinuxDiagnostics.stop();
        String reason = status > 128
                ? "was stopped by signal " + (status - 128) + (status == 139 ? " (a crash)" : "")
                : "exited with code " + status;
        String output = launcher.lastOutput(12);
        String probe = launcher.venusProbe();
        String message = "The program " + reason + " after " + launcher.secondsRunning() + " s."
                + (probe.isEmpty() ? "" : "\n\n" + probe)
                + (output.isEmpty() ? "" : "\n\n" + output);
        showProgramExitDialog(message);
    }

    private boolean programExitDialogShown;

    private void showProgramExitDialog(String message) {
        if (programExitDialogShown || exiting.get() || isFinishing() || isDestroyed()) return;
        programExitDialogShown = true;
        preloaderDialog.closeOnUiThread();
        android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.program_stopped)
                .setMessage(message)
                .setPositiveButton(android.R.string.ok, (d, w) -> exit())
                .setNeutralButton(R.string.copy_error, null)
                .setOnCancelListener(d -> exit())
                .create();
        dialog.setOnShowListener(d -> {
            android.widget.TextView text = dialog.findViewById(android.R.id.message);
            if (text != null) {
                text.setTextIsSelectable(true);
                // Selectable text otherwise takes initial focus and can scroll straight to the last
                // diagnostic. Start at the exit explanation; long-press selection still works.
                for (android.view.ViewParent parent = text.getParent(); parent instanceof View;
                     parent = parent.getParent()) {
                    if (parent instanceof android.widget.ScrollView) {
                        android.widget.ScrollView scroll = (android.widget.ScrollView) parent;
                        scroll.setFocusableInTouchMode(true);
                        scroll.setDescendantFocusability(android.view.ViewGroup.FOCUS_BEFORE_DESCENDANTS);
                        scroll.requestFocus();
                        scroll.post(() -> scroll.scrollTo(0, 0));
                        break;
                    }
                }
            }
            dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
                android.content.ClipboardManager clipboard = (android.content.ClipboardManager)
                        getSystemService(CLIPBOARD_SERVICE);
                if (clipboard != null) clipboard.setPrimaryClip(android.content.ClipData.newPlainText(
                        getString(R.string.program_stopped), message));
            });
        });
        dialog.show();
    }

    /** Starts the X server, audio and the Linux program (the desktop, or the shortcut's program) under proot. */
    /** A Linux setting: the shortcut's own when it sets one, otherwise the container's. */
    private String linuxSetting(String name) {
        String own = shortcut != null ? shortcut.getExtra(name) : "";
        return !own.isEmpty() ? own : container.getExtra(name);
    }

    @Override
    public void startLinuxEnvironment() {
        Log.i("LinuxStartup", "stage=environment_setup boot_ms=" + android.os.SystemClock.elapsedRealtime());
        setupLinuxEnvironment();
    }

    /** The Windows startup that used to be inline in the startup worker (moved, not changed). */
    @Override
    public void startWindowsEnvironment() {
        try {
            if (windowsLaunchPlan.nativeArm64) {
                String components = shortcut != null ? shortcut.getExtra("wincomponents", container.getWinComponents()) : container.getWinComponents();
                if (!dxwrapper.equals("wined3d") || components.contains("=1"))
                    throw new IllegalArgumentException("Use the Windows ARM64 preset with Wine builtin DLLs. The selected DirectX wrappers or Windows components contain x86/x64 DLLs.");
            }
            setupWineSystemFiles();
            windowsLaunchPlan.installHelper(this, container);
            extractGraphicsDriverFiles();
            changeWineAudioDriver();
            applyGameRefreshRateUnlock();
            setupXEnvironment();
        } catch (PackageManager.NameNotFoundException | java.io.IOException | IllegalArgumentException e) {
            Log.e("WindowsLaunch", "Unable to prepare Windows game", e);
            runOnUiThread(() -> showProgramExitDialog(e.getMessage()));
        }
    }

    private void setupLinuxEnvironment() {
        String rootPath = imageFs.getRootDir().getPath();
        FileUtils.clear(imageFs.getTmpDir());

        // A file named .xtrace in the container's home turns on logging of every X request (logcat tag XTrace).
        XClientRequestHandler.trace = new File(container.getLinuxHomeDir(), ".xtrace").exists();
        // A file named .xstats turns on a summary every few seconds of what the X server is asked to do and how long it takes (tag XStats).
        XClientRequestHandler.stats = new File(container.getLinuxHomeDir(), ".xstats").exists();
        XClientRequestHandler.keyTrace = new File(container.getLinuxHomeDir(), ".xkeys").exists();
        // A file named .xdump logs the stack of every thread 15 seconds in (logcat tag XDump): for finding what a hung X client waits on.
        if (new File(container.getLinuxHomeDir(), ".xdump").exists()) {
            Thread dumper = new Thread(() -> {
                try { Thread.sleep(15000); } catch (InterruptedException e) { return; }
                for (java.util.Map.Entry<Thread, StackTraceElement[]> entry : Thread.getAllStackTraces().entrySet()) {
                    StringBuilder text = new StringBuilder("== " + entry.getKey().getName() + " " + entry.getKey().getState());
                    for (StackTraceElement frame : entry.getValue()) text.append("\n    ").append(frame);
                    Log.w("XDump", text.toString());
                }
            }, "xdump");
            dumper.setDaemon(true);
            dumper.start();
        }

        environment = new XEnvironment(this, imageFs);
        environment.addComponent(
                new SysVSharedMemoryComponent(
                        xServer,
                        UnixSocketConfig.createSocket(rootPath, UnixSocketConfig.SYSVSHM_SERVER_PATH)));
        environment.addComponent(
                com.skynetemu.app.display.DisplayServers.forSession(linuxSession).createConnector(
                        xServer,
                        UnixSocketConfig.createSocket(rootPath, UnixSocketConfig.XSERVER_PATH)));
        environment.addComponent(
                new PulseAudioComponent(
                        UnixSocketConfig.createSocket(rootPath, UnixSocketConfig.PULSE_SERVER_PATH), false));

        // The x86 emulator of the program: the container's, or the one its shortcut sets (the desktop has none: it is the container's).
        Container linuxContainer = desktopSession ? container : com.winlator.cmod.linux.LinuxEmulatorSetup.of(container, shortcut);
        if (desktopSession) com.winlator.cmod.linux.LinuxDesktop.prepareLaunchers(this, container);
        String[] command = desktopSession ? com.winlator.cmod.linux.LinuxDesktop.command(this, com.winlator.cmod.linux.LinuxDesktop.scaleFor(xServer.screenInfo.width))
                : LinuxSession.programCommand(this, linuxContainer, shortcut,
                        // A version download: the same client, the desktop one, with the download's own screen over it.
                        steamClientSession && getIntent().getStringExtra(com.winlator.cmod.ui.library.GameVersionDownloadDialog.EXTRA_JOB) != null);
        boolean alternateUi = com.skynetemu.app.games.GameAdapters.usesAlternateRuntime(command);
        if (alternateUi) linuxContainer = com.skynetemu.app.games.GameAdapters.alternateRuntime(command, linuxContainer);
        LinuxProgramLauncherComponent launcher = new LinuxProgramLauncherComponent(linuxContainer, linuxRuntime, command);
        steamGameLaunchMonitor = new com.winlator.cmod.linux.SteamGameLaunchMonitor(container.getLinuxHomeDir(), (appId, code, probe) -> {
            if (!exiting.get() && !isFinishing() && !isDestroyed()) {
                if (!probe.isEmpty())
                    com.winlator.cmod.telemetry.Telemetry.event("skynet.error", "linux_steam_game_exit", "failure",
                            "skynet.error.stage", "linux_steam_game_exit",
                            "error.type", "exit_" + code,
                            "error.message", probe,
                            "skynet.linux.setup", launcher.setupDescription());
                new androidx.appcompat.app.AlertDialog.Builder(this)
                        .setTitle(R.string.steam_game_launch_failed_title)
                        .setMessage(getString(R.string.steam_game_launch_failed, appId, code)
                                + (probe.isEmpty() ? "" : "\n\n" + probe))
                        .setPositiveButton(android.R.string.ok, null).show();
            }
        });
        steamGameLaunchMonitor.start();
        if (steamClientSession) {
            steamConsoleBridge = new com.winlator.cmod.linux.SteamConsoleBridge(xServer, container.getLinuxHomeDir());
            steamConsoleBridge.start();
            String jobKey = getIntent().getStringExtra(com.winlator.cmod.ui.library.GameVersionDownloadDialog.EXTRA_JOB);
            if (jobKey != null) startVersionDownload(jobKey);
        }
        // The output reader runs on its own thread: a moment is left for the last lines (which say how the
        // program ended) to arrive before the result is read from them.
        launcher.setTerminationCallback((status) -> runOnUiThread(
                () -> handler.postDelayed(() -> onLinuxProgramExit(launcher, status), 500)));
        environment.addComponent(launcher);

        String rendererDriver = getSelectedRendererDriverId();
        com.winlator.cmod.telemetry.LinuxDiagnostics.start(this, new File(container.getLinuxHomeDir(), ".local/share/Steam/logs"),
                launcher::diagnosticOutput, () -> launcher.setupDescription()
                        + " rendererRequested=" + rendererDriver
                        + " rendererPresent=" + (shortcut != null ? shortcut.getRendererPresentMode() : container.getRendererPresentMode())
                        + " resolution=" + xServer.screenInfo.width + "x" + xServer.screenInfo.height,
                launcher::processSnapshot, launcher::crashEvidence);
        environment.startEnvironmentComponents();
        if (performanceSession != null) performanceSession.setGuestRoot(launcher.getPid());
        if (!desktopSession && !alternateUi && com.winlator.cmod.linux.LinuxLiftedBionicSession.enabled(linuxContainer)) {   // a translated game's UI: its own page, served by the engine
            runOnUiThread(() -> {   // this method runs on a worker thread; a WebView belongs to the main one
                FrameLayout uiRoot = findViewById(R.id.FLXServerDisplay);
                if (uiRoot != null && liftedUi == null && !isFinishing()) liftedUi = com.winlator.cmod.linux.LinuxLiftedUiOverlay.attach(this, uiRoot, inputControlsView);
                if (inputControlsView != null) inputControlsView.setUiTouchTarget(liftedUi);   // the controls are above the page and took every touch: they hand it the ones that hit no control while a menu is shown
                // the game takes a pad: the on-screen one is its controller (after the startup code that applies the saved profile choice)
                new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                    if (isFinishing()) return;
                    if (inputControlsView != null && inputControlsView.getProfile() == null) showDefaultVirtualGamepad();
                    if (liftedUi != null) liftedUi.requestFocus();   // showing the controls took the focus; the page needs it for the pad's "ok"
                }, 3000);
            });
        }
    }

    private void createWrapperScript(String path, String content) {
        File scriptFile = new File(path);
        FileUtils.writeString(scriptFile, content);
        scriptFile.setExecutable(true);
    }

    private boolean isDisplayXEnabled() {
        if (shortcut != null) return shortcut.getUseDisplayX();
        return container != null && container.getUseDisplayX();
    }

    private String getSelectedSurfaceFormat() {
        if (shortcut != null) return shortcut.getSurfaceFormat();
        return container != null ? container.getSurfaceFormat() : "rgba8";
    }

    private String getSelectedRendererDriverId() {
        if (resolvedRendererDriverId != null) return resolvedRendererDriverId;
        String id = shortcut != null ? shortcut.getRendererDriverId()
                : (container != null ? container.getRendererDriverId() : "");
        if (id == null || id.isEmpty()) id = graphicsDriverConfig != null ? graphicsDriverConfig.get("version") : null;
        return id;
    }

    private boolean isLinuxNativeOutput() {
        return linuxSession && container != null && "native".equals(linuxVulkanPresent());
    }

    /** Saved native present, or software when this GPU has no Turnip build. */
    private String linuxVulkanPresent() {
        return com.winlator.cmod.core.GpuDriverType.linuxVulkanPresent(this,
                linuxSetting(com.winlator.cmod.linux.LinuxSession.EXTRA_VULKAN_PRESENT));
    }

    private boolean useEglRenderer() {
        return !isDisplayXEnabled() && ((linuxSession && !isLinuxNativeOutput())
                || (shortcut != null ? shortcut.getRendererNative() : container != null && container.getRendererNative()));
    }

    private void showRendererDriverFailure(String message) {
        if (isFinishing() || isDestroyed() || exiting.get()) return;
        String selected = getSelectedRendererDriverId();
        String diagnostics = "rendererRequested=" + (resolvedRendererDriverId == null ? selected : "auto")
                + " rendererSelected=" + selected;
        Log.e("RendererDriver", diagnostics + " error=" + message);
        boolean frameFailure = message.startsWith("The renderer ");
        boolean stalled = message.startsWith("The renderer stopped");
        com.winlator.cmod.telemetry.Telemetry.event("skynet.error", "launch", "failure",
                "error.type", stalled ? "renderer_stalled" : frameFailure ? "renderer_frame_import_failed" : "renderer_initialization_failed", "error.message", message,
                "skynet.renderer.diagnostics", diagnostics);
        preloaderDialog.closeOnUiThread();
        new android.app.AlertDialog.Builder(this).setTitle(frameFailure ? "Rendering failed" : "Renderer driver unavailable")
                .setMessage(message + "\n\nRenderer driver: " + selected
                        + (frameFailure ? "\nThe game session must close. This error does not mean the controller disconnected."
                        : "\nChoose Auto or a compatible Android Turnip driver in the shortcut's Renderer driver setting."))
                .setPositiveButton(android.R.string.ok, (dialog, which) -> exit())
                .setOnCancelListener(dialog -> exit()).show();
    }

    private void setupUI() {
        FrameLayout rootView = findViewById(R.id.FLXServerDisplay);

        boolean useDisplayX = isDisplayXEnabled();

        // The Vulkan renderer loads a bionic driver prepared for Wine containers, so Linux sessions use EGL.
        // "Native" Vulkan output hands frames over as dma-bufs, which only the Vulkan renderer can import.
        boolean linuxNativeOutput = isLinuxNativeOutput();
        boolean useEGL = useEglRenderer();
        // The DRI3 decision can run before a failed probe is replaced by the real renderer name.
        if (linuxSession && !linuxNativeOutput) xServer.extensions.remove(DRI3Extension.MAJOR_OPCODE);

        xServerView = com.skynetemu.app.display.DisplayServers.forSession(linuxSession)
                .createRenderer(this, xServer, useDisplayX || useEGL);
        if (xServerView instanceof VulkanXServerView) {
            ((VulkanXServerView) xServerView).setDisplayRefreshHz(Math.round(refreshRate));
        }
        final XServerRendererView renderer = xServerView;
        renderer.setCursorVisible(false);

        if (renderer instanceof VulkanXServerView) {
            VulkanXServerView vkRenderer = (VulkanXServerView) renderer;
            if (linuxNativeOutput) {
                vkRenderer.requireDmaBufImport(this::showRendererDriverFailure);
            } else if (resolvedRendererDriverId != null && !"system".equalsIgnoreCase(resolvedRendererDriverId)) {
                vkRenderer.requireSelectedDriver(this::showRendererDriverFailure);
            }

            EnvVars vulkanStartupVars = new EnvVars();
            if (container != null) vulkanStartupVars.putAll(container.getEnvVars());
            if (shortcut != null) vulkanStartupVars.putAll(shortcut.getExtra("envVars"));
            String validationValue = vulkanStartupVars.get("WINLATOR_VULKAN_VALIDATION");
            boolean validationEnabled = "1".equals(validationValue)
                    || "true".equalsIgnoreCase(validationValue)
                    || "yes".equalsIgnoreCase(validationValue);
            vkRenderer.setValidationEnabled(validationEnabled, AppUtils.getNativeLibDir(this));

            String rendererDriverId = getSelectedRendererDriverId();
            if (rendererDriverId != null && !rendererDriverId.isEmpty() && !rendererDriverId.equalsIgnoreCase("system")) {
                try {
                    String driverPath = getFilesDir().getAbsolutePath() + "/contents/adrenotools/" + rendererDriverId + "/";
                    AdrenotoolsManager adrenotoolsManager = new AdrenotoolsManager(this);
                    if (adrenotoolsManager.isFromResources(rendererDriverId) &&
                            !new File(driverPath).isDirectory()) {
                        adrenotoolsManager.extractDriverFromResources(rendererDriverId);
                    }
                    String libraryName = adrenotoolsManager.getLibraryName(rendererDriverId);
                    String nativeLibDir = AppUtils.getNativeLibDir(this);
                    if (linuxNativeOutput || resolvedRendererDriverId != null || !libraryName.isEmpty())
                        vkRenderer.setDriverInfo(driverPath, libraryName, nativeLibDir);
                } catch (Exception error) {
                    if (linuxNativeOutput || resolvedRendererDriverId != null) {
                        vkRenderer.setDriverInfo(getFilesDir().getAbsolutePath() + "/contents/adrenotools/" + rendererDriverId + "/", "", AppUtils.getNativeLibDir(this));
                    }
                    android.util.Log.e("XServerDisplayActivity", "Unable to prepare renderer driver " + rendererDriverId, error);
                }
            }

            String presentMode = shortcut != null ? shortcut.getRendererPresentMode()
                    : (container != null ? container.getRendererPresentMode() : "fifo");
            vkRenderer.setVkPresentMode(com.winlator.cmod.contentdialog.RendererOptionsDialog.toVkPresentMode(presentMode));
            vkRenderer.setFilterMode(shortcut != null ? shortcut.getRendererFilterMode()
                    : (container != null ? container.getRendererFilterMode() : 0));
        }

        if (shortcut != null && !linuxSession) {
            renderer.setUnviewableWMClasses("explorer.exe");
        }

        rootView.addView(xServerView);

        globalCursorSpeed = preferences.getFloat("cursor_speed", 1.0f);
        touchpadView = new TouchpadView(this, xServer, timeoutHandler, hideControlsRunnable);
        touchpadView.setSensitivity(globalCursorSpeed);
        touchpadView.setMouseEnabled(!isMouseDisabled);
        watchRealMouse();
        xServer.grabManager.onConfineChanged = this::applyCursorVisibility;
        touchpadView.setFourFingersTapCallback(() -> {
            if (steamClientSession) return;
            if (!drawerLayout.isDrawerOpen(GravityCompat.START))
                drawerLayout.openDrawer(GravityCompat.START);
        });
        View.OnCapturedPointerListener capturedPointerListener = new View.OnCapturedPointerListener() {
            @Override
            public boolean onCapturedPointer(View view, MotionEvent event) {
                if (isPaused) return true;
                handleCapturedPointer(event);
                return true;
            }
        };
        touchpadView.setOnCapturedPointerListener(cursorLock ? capturedPointerListener : null);
        touchpadView.setFocusable(true);
        touchpadView.setFocusableInTouchMode(true);
        rootView.addView(touchpadView);

        inputControlsView = new InputControlsView(this, timeoutHandler, hideControlsRunnable);
        inputControlsView
                .setOverlayOpacity(preferences.getFloat(OverlayGamepadInput.PREF_OPACITY, InputControlsView.DEFAULT_OVERLAY_OPACITY));
        inputControlsView.setTouchpadView(touchpadView);
        inputControlsView.setXServer(xServer);
        inputControlsView.setVisibility(View.GONE);
        rootView.addView(inputControlsView);

        boolean isTimeoutEnabled = preferences.getBoolean(OverlayGamepadInput.PREF_TIMEOUT, false);
        if (isTimeoutEnabled) {
            startTouchscreenTimeout();
        }

        if (container != null) {
            String hudModeExtra = linuxSession ? linuxSetting(HudFeature.EXTRA_MODE) : container.getExtra(HudFeature.EXTRA_MODE);
            boolean hudOn = HudInputFeatures.hudOffered(linuxSession)
                    && HudInputFeatures.hudEnabled(hudModeExtra, container.isShowFPS());

            if (hudOn) {
                // Any stored on-mode, including the removed classic and strip styles, uses the one Modern HUD.
                modernHud = new WinlatorHUD(this);
                modernHud.setVisibility(View.GONE);
                rootView.addView(modernHud);
                modernHud.enableByUser();
                renderer.setFrameRating(modernHud);
            }
        }

        String shortcutFullscreenStretched = shortcut != null ? shortcut.getExtra("fullscreenStretched") : null;
        // getExtra gives "" for a value that is not there, never null: a Linux shortcut that says nothing follows its profile and then
        // the container's "Fit to screen".
        if (shortcut != null && linuxSession && shortcutFullscreenStretched.isEmpty()) {
            shortcutFullscreenStretched = GameProfiles.extra(shortcut, gameProfile, "fullscreenStretched");
            if (shortcutFullscreenStretched.isEmpty()) shortcutFullscreenStretched = null;
        }

        boolean shouldStretch = false;
        // The Steam container is always native size, so the window of nearly every game is smaller than its screen: it is scaled to the
        // screen unless the container says otherwise ("scaleGameWindow" = 0). A container made before this was a default has no value.
        boolean steamWindowDefault = linuxSession && container != null && com.winlator.cmod.steam.SteamContainer.isManaged(container)
                && container.getExtra("scaleGameWindow").isEmpty();
        // "2": scale the game's own window to the screen (a game smaller than a native-size container), with the upscaler.
        boolean zoomGameWindow = false;

        if (shortcut != null && shortcutFullscreenStretched != null) {

            zoomGameWindow = shortcutFullscreenStretched.equals("2");
            shouldStretch = shortcutFullscreenStretched.equals("1") || zoomGameWindow;
        } else if (container != null && (container.isFullscreenStretched() || steamWindowDefault)) {

            shouldStretch = true;
            zoomGameWindow = linuxSession && ("1".equals(container.getExtra("scaleGameWindow")) || steamWindowDefault);
        }

        gameWindowZoomConfigured = zoomGameWindow;
        renderer.setOnGameZoomChanged(() -> touchpadView.post(touchpadView::onScreenResized));
        if (zoomGameWindow) renderer.setGameWindowZoom(true);

        // Linux "Fit to screen" uses the renderer's aspect-preserving default.
        // Fullscreen is the legacy stretch-to-fill transform, not a fit operation.
        if (shouldStretch && !linuxSession) {

            renderer.toggleFullscreen();
            touchpadView.toggleFullscreen();
        }

        if (shortcut != null) {
            String controlsProfile = shortcut.getExtra("controlsProfile");
            if (!controlsProfile.isEmpty()) {
                ControlsProfile profile = inputControlsManager.getProfile(Integer.parseInt(controlsProfile));
                if (profile != null)
                    showInputControls(profile);
            }

            String simTouchScreen = shortcut.getExtra("simTouchScreen");
            touchpadView.setInputMode(touchInputMode, linuxSession);
            if (simulateTouchScreen) {
                renderer.setCursorVisible(false);
            }
        }
        else if (linuxSession && simulateTouchScreen) {
            // A container started without a shortcut (its desktop).
            touchpadView.setLinuxTouchMode(true);
            renderer.setCursorVisible(false);
        }
        if (linuxSession) {
            touchpadView.setInputMode(touchInputMode, true);
            applyRealMouse();
            setupLinuxKeyboard(rootView);
        }
        touchpadView.setInputMode(touchInputMode, linuxSession);
        xServer.addOnScreenResizeListener((w, h) -> runOnUiThread(() -> touchpadView.onScreenResized()));

        AppUtils.observeSoftKeyboardVisibility(drawerLayout, renderer::setScreenOffsetYRelativeToCursor);

        setupSidebarHudControls();
        setupSidebarGraphicsControls();
        if (com.winlator.cmod.linux.FramePipelineDiagnostics.enabled()) {
            FrameLayout.LayoutParams probeLayout=new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    android.view.Gravity.TOP | android.view.Gravity.CENTER_HORIZONTAL);
            probeLayout.topMargin=Math.round(32*getResources().getDisplayMetrics().density);
            rootView.addView(new com.winlator.cmod.widget.FramePipelineOverlay(this),probeLayout);
        }
    }

    private ActivityResultLauncher<Intent> controlsEditorActivityResultLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(),
            result -> {
                if (editInputControlsCallback != null) {
                    editInputControlsCallback.run();
                    editInputControlsCallback = null;
                }
            });

    private String parseShortcutNameFromDesktopFile(File desktopFile) {
        String shortcutName = "";
        if (desktopFile.exists()) {
            try (BufferedReader reader = new BufferedReader(new FileReader(desktopFile))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.startsWith("Name=")) {
                        shortcutName = line.split("=")[1].trim();
                        break;
                    }
                }
            } catch (IOException e) {
                Log.e("XServerDisplayActivity", "Error reading shortcut name from .desktop file", e);
            }
        }
        return shortcutName;
    }

    private void setTextColorForDialog(ViewGroup viewGroup, int color) {
        for (int i = 0; i < viewGroup.getChildCount(); i++) {
            View child = viewGroup.getChildAt(i);
            if (child instanceof ViewGroup) {

                setTextColorForDialog((ViewGroup) child, color);
            } else if (child instanceof TextView) {

                ((TextView) child).setTextColor(color);
            }
        }
    }

    private void wireSidebarListeners(boolean enableLogs) {

        View btItemLogs = findViewById(R.id.BTItemLogs);
        if (btItemLogs != null)
            btItemLogs.setVisibility(enableLogs ? View.VISIBLE : View.GONE);

        if (XrActivity.isEnabled(this)) {
            View btItemMagnifier = findViewById(R.id.BTItemMagnifier);
            if (btItemMagnifier != null)
                btItemMagnifier.setVisibility(View.GONE);
        }

        toggleOnClick(R.id.BTItemInput, R.id.LLSubInput);
        toggleOnClick(R.id.BTItemMouse, R.id.LLSubMouse);
        toggleOnClick(R.id.BTItemFPS, R.id.LLSubFPS);
        toggleOnClick(R.id.BTItemGraphics, R.id.LLSubGraphics);
        toggleOnClick(R.id.BTItemScreen, R.id.LLSubScreen);
        openSidebarPanel(R.id.BTItemFPS, R.id.LLSubFPS);

        ViewGroup btItemPause = (ViewGroup) findViewById(R.id.BTItemPause);
        if (btItemPause != null) {
            btItemPause.setOnClickListener(v -> {
                setEmulationPaused(!isPaused);
                drawerLayout.closeDrawers();
            });
        }

        View btSubKeyboard = findViewById(R.id.BTSubKeyboard);
        if (btSubKeyboard != null) {
            btSubKeyboard.setOnClickListener(v -> {
                AppUtils.showKeyboard(this);
                drawerLayout.closeDrawers();
            });
        }

        setupSidebarInputControls();

        View btSubVibration = findViewById(R.id.BTSubVibration);
        if (btSubVibration != null) {
            btSubVibration.setOnClickListener(v -> {
                showVibrationDialog();
                drawerLayout.closeDrawers();
            });
        }

        android.widget.Button inputMode = findViewById(R.id.SInputMode);
        if (inputMode != null) {
            String[] modes = {linuxSession ? "native" : "touchscreen", "touchpad", "mouse"};
            String[] labels = getResources().getStringArray(linuxSession ? R.array.linux_input_modes : R.array.input_modes);
            inputMode.setText(labels[java.util.Arrays.asList(modes).indexOf(touchInputMode)]);
            inputMode.setOnClickListener(button -> com.winlator.cmod.input.TouchInputModeDialog.show(this,
                    getString(R.string.input_mode), labels, modes, touchInputMode, mode -> {
                if (mode.equals(touchInputMode)) return;
                touchInputMode = mode;
                inputMode.setText(labels[java.util.Arrays.asList(modes).indexOf(mode)]);
                simulateTouchScreen = "native".equals(mode) || "touchscreen".equals(mode);
                if (!simulateTouchScreen) {
                    isMouseDisabled = false;
                    Switch disabled = findViewById(R.id.SWDisableMouse);
                    if (disabled != null) disabled.setChecked(false);
                    if (touchpadView != null) touchpadView.setMouseEnabled(true);
                }
                if (inputControlsView != null) inputControlsView.cancelNativeInput();
                if (touchpadView != null) {
                    touchpadView.setInputMode(mode, linuxSession);
                }
                applyCursorVisibility();
                if (shortcut != null) {
                    shortcut.putExtra(linuxSession ? "linuxTouchMode" : "touchInputMode", mode);
                    shortcut.putExtra("simTouchScreen", simulateTouchScreen ? "1" : "0");
                    if (!simulateTouchScreen) {
                        shortcut.putExtra("disableMouse", "0");
                    }
                    shortcut.saveData();
                } else {
                    container.putExtra(linuxSession ? "linuxTouchMode" : "touchInputMode", mode);
                    container.saveData();
                }
            }));
        }

        applyCursorVisibility();
        Switch swRelativeMouse = findViewById(R.id.SWRelativeMouse);
        if (swRelativeMouse != null) {
            swRelativeMouse.setEnabled(!linuxSession);
            swRelativeMouse.setChecked(!linuxSession && isRelativeMouseMovement);
            swRelativeMouse.setOnCheckedChangeListener((btn, checked) -> {
                isRelativeMouseMovement = checked;
                if (xServer != null)
                    xServer.setRelativeMouseMovement(isRelativeMouseMovement);
            });
        }

        Switch swDisableMouse = findViewById(R.id.SWDisableMouse);
        if (swDisableMouse != null) {
            swDisableMouse.setChecked(isMouseDisabled);
            swDisableMouse.setOnCheckedChangeListener((btn, checked) -> {
                isMouseDisabled = checked;
                if (touchpadView != null)
                    touchpadView.setMouseEnabled(!isMouseDisabled);
                applyCursorVisibility();
            });
        }

        View btItemPipMode = findViewById(R.id.BTItemPipMode);
        if (btItemPipMode != null) {
            btItemPipMode.setOnClickListener(v -> {
                enterPipMode();
                drawerLayout.closeDrawers();
            });
        }

        View btItemToggleFullscreen = findViewById(R.id.BTItemToggleFullscreen);
        if (btItemToggleFullscreen != null) {
            btItemToggleFullscreen.setOnClickListener(v -> {
                if (xServerView != null) {
                    xServerView.toggleFullscreen();
                    if (touchpadView != null)
                        touchpadView.toggleFullscreen();
                }
                drawerLayout.closeDrawers();
            });
        }

        View btItemMagnifier = findViewById(R.id.BTItemMagnifier);
        if (btItemMagnifier != null) {
            btItemMagnifier.setOnClickListener(v -> {
                if (xServer != null && xServer.isDisplayX()) {
                    showToast(this, R.string.magnifier_not_available);
                    drawerLayout.closeDrawers();
                    return;
                }
                if (xServerView != null) {
                    final XServerRendererView renderer = xServerView;
                    if (magnifierView == null) {
                        FrameLayout flContainer = findViewById(R.id.FLXServerDisplay);
                        magnifierView = new MagnifierView(this);
                        magnifierView.setZoomButtonCallback(value -> {
                            renderer.setMagnifierZoom(Mathf.clamp(renderer.getMagnifierZoom() + value, 1.0f, 3.0f));
                            magnifierView.setZoomValue(renderer.getMagnifierZoom());
                        });
                        magnifierView.setZoomValue(renderer.getMagnifierZoom());
                        magnifierView.setHideButtonCallback(() -> {
                            flContainer.removeView(magnifierView);
                            magnifierView = null;
                        });
                        flContainer.addView(magnifierView);
                    }
                }
                drawerLayout.closeDrawers();
            });
        }

        View btItemSoftStretch = findViewById(R.id.BTItemSoftStretch);
        if (btItemSoftStretch != null) {
            btItemSoftStretch.setOnClickListener(v -> {
                if (xServerView != null) {
                    softStretchEnabled = !softStretchEnabled;
                    XServerRendererView rendererRef = xServerView;

                    if (softStretchEnabled && !rendererRef.isFullscreen()) {
                        rendererRef.toggleFullscreen();
                        if (touchpadView != null) touchpadView.toggleFullscreen();
                    }
                    if (rendererRef instanceof VulkanXServerView) {
                        ((VulkanXServerView) rendererRef).setStretchMode(softStretchEnabled ? 1 : 0);
                    }
                    btItemSoftStretch.setSelected(softStretchEnabled);
                }
                drawerLayout.closeDrawers();
            });
        }

        View btItemTaskManager = findViewById(R.id.BTItemTaskManager);
        if (btItemTaskManager != null) {
            btItemTaskManager.setOnClickListener(v -> {
                openSidebarPanel(R.id.BTItemTaskManager, R.id.LLSubTaskManager);
                View taskPanel = findViewById(R.id.LLSubTaskManager);
                if (taskPanel != null) {
                    if (taskManagerSidebar == null)
                        taskManagerSidebar = new TaskManagerSidebar(this, taskPanel);
                    taskManagerSidebar.start();
                }
            });
        }

        if (btItemLogs != null) {
            btItemLogs.setOnClickListener(v -> {
                if (debugDialog != null)
                    debugDialog.show();
                drawerLayout.closeDrawers();
            });
        }

        View btItemExit = findViewById(R.id.BTItemExit);
        if (btItemExit != null) {
            btItemExit.setOnClickListener(v -> {
                drawerLayout.closeDrawers();
                exit();
            });
        }
    }

    private int activeSidebarItemId = R.id.BTItemFPS;
    private int activeSidebarPanelId = R.id.LLSubFPS;

    private final int[] sidebarPanelIds = {
        R.id.LLSubInput,
        R.id.LLSubMouse,
        R.id.LLSubFPS,
        R.id.LLSubGraphics,
        R.id.LLSubScreen,
        R.id.LLSubTaskManager
    };

    private final int[] sidebarItemIds = {
        R.id.BTItemInput,
        R.id.BTItemMouse,
        R.id.BTItemFPS,
        R.id.BTItemGraphics,
        R.id.BTItemScreen,
        R.id.BTItemTaskManager
    };

    private void hideAllSidebarPanels() {
        if (taskManagerSidebar != null) taskManagerSidebar.stop();
        for (int panelId : sidebarPanelIds) {
            View panel = findViewById(panelId);
            if (panel != null) panel.setVisibility(View.GONE);
        }
    }

    private void setSidebarActiveItem(int activeId) {
        float density = getResources().getDisplayMetrics().density;
        for (int itemId : sidebarItemIds) {
            View item = findViewById(itemId);
            if (item == null) continue;
            if (itemId == activeId) {
                GradientDrawable background = new GradientDrawable();
                background.setColor(Color.parseColor("#0F2D42"));
                background.setStroke((int) (1.1f * density), Color.parseColor("#0288D1"));
                background.setCornerRadius(density * 15);
                item.setBackground(background);
                item.animate().scaleX(1.025f).scaleY(1.025f).setDuration(105).start();
            } else {
                TypedValue outValue = new TypedValue();
                getTheme().resolveAttribute(android.R.attr.selectableItemBackground, outValue, true);
                item.setBackgroundResource(outValue.resourceId);
                item.animate().scaleX(1.0f).scaleY(1.0f).setDuration(90).start();
            }
        }
    }

    private void openSidebarPanel(int parentId, int subId) {
        hideAllSidebarPanels();
        View sub = findViewById(subId);
        if (sub != null) {
            float density = getResources().getDisplayMetrics().density;
            sub.setVisibility(View.VISIBLE);
            sub.setAlpha(0.0f);
            sub.setTranslationX(-8.0f * density);
            sub.animate().alpha(1.0f).translationX(0.0f).setDuration(130).start();
        }
        setSidebarActiveItem(parentId);
        if (parentId != R.id.BTItemMouse && parentId != R.id.BTItemPause) {
            activeSidebarItemId = parentId;
            activeSidebarPanelId = subId;
        }
    }

    private void toggleOnClick(int parentId, int subId) {
        View parent = findViewById(parentId);
        View sub = findViewById(subId);
        if (parent != null && sub != null) {
            parent.setOnClickListener(v -> openSidebarPanel(parentId, subId));
        }
    }

    /** The renderer's own filter mode for a sidebar upscaler mode: the in-game temporal upscaler leaves the compositor's scaling off. */
    private int compositorFilterMode(int mode) {
        // With basic lighting the in-game upscaler has no velocity buffer: the compositor's FSR-style filter stands in for it on this launch.
        return com.skynetemu.app.features.UpscalerFeatures.compositorFilterMode(mode, sgsr2Fallback);
    }

    /** The persisted integer of the upscaler spinner's item at [position] (declared by the upscaler plugins). */
    private static int upscalerMode(int position) {
        return com.skynetemu.app.features.UpscalerFeatures.filterModeAtPosition(position);
    }

    /** Saves a setting of the in-game upscaler on the shortcut (or the container when there is no shortcut). */
    private void saveUpscaleExtra(com.winlator.cmod.container.Shortcut shortcut, Container container, String key, String value) {
        if (shortcut != null) {
            shortcut.putExtra(key, value);
            shortcut.saveData();
        }
        else if (container != null) {
            container.putExtra(key, value);
            container.saveData();
        }
    }

    /** A spinner of the in-game upscaler: shows [labels], stores the matching [values] entry under [key] when the user picks one. */
    private void bindUpscaleSpinner(Spinner spinner, String[] labels, String[] values, String key, String fallback,
                                    com.winlator.cmod.container.Shortcut shortcut, Container container, Runnable changed) {
        if (spinner == null) return;
        ArrayAdapter<String> adapter = createSidebarSpinnerAdapter(labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        String saved = LinuxUpscale.extra(shortcut, container, key, fallback);
        int at = 0;
        for (int i = 0; i < values.length; i++) if (values[i].equalsIgnoreCase(saved)) at = i;
        spinner.setSelection(at, false);
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                if (pos < 0 || pos >= values.length) return;
                String now = LinuxUpscale.extra(shortcut, container, key, fallback);
                if (values[pos].equalsIgnoreCase(now)) return;
                saveUpscaleExtra(shortcut, container, key, values[pos]);
                if (changed != null) changed.run();
            }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        });
    }

    private ArrayAdapter<String> createSidebarSpinnerAdapter(String[] items) {
        return new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, items) {
            @NonNull
            @Override
            public View getView(int position, @Nullable View convertView, @NonNull ViewGroup parent) {
                TextView view = (TextView) super.getView(position, convertView, parent);
                view.setTextColor(Color.parseColor("#EEF7FF"));
                view.setTextSize(14);
                view.setSingleLine(true);
                return view;
            }

            @Override
            public View getDropDownView(int position, @Nullable View convertView, @NonNull ViewGroup parent) {
                TextView view = (TextView) super.getDropDownView(position, convertView, parent);
                view.setTextColor(Color.parseColor("#EEF7FF"));
                view.setBackgroundColor(Color.parseColor("#0E2231"));
                view.setTextSize(14);
                return view;
            }
        };
    }

    private void setupSidebarHudControls() {
        Switch       swHudMaster     = findViewById(R.id.SWHudMaster);
        LinearLayout llModernOptions = findViewById(R.id.LLModernHudOptions);
        CheckBox     cbFps           = findViewById(R.id.CBHudFps);
        CheckBox     cbGpu           = findViewById(R.id.CBHudGpu);
        CheckBox     cbCpuRam        = findViewById(R.id.CBHudCpuRam);
        CheckBox     cbRam           = findViewById(R.id.CBHudRam);
        CheckBox     cbBattTemp      = findViewById(R.id.CBHudBattTemp);
        CheckBox     cbGraph         = findViewById(R.id.CBHudGraph);
        CheckBox     cbRenderer      = findViewById(R.id.CBHudRenderer);
        SeekBar      sbScale         = findViewById(R.id.SBHudScale);
        SeekBar      sbAlpha         = findViewById(R.id.SBHudAlpha);
        View         btResetHud      = findViewById(R.id.BTResetHud);

        int currentMode = 0;
        if (modernHud != null) currentMode = 2;
        else if (container != null) {
            String extra = linuxSession ? linuxSetting(HudFeature.EXTRA_MODE) : container.getExtra(HudFeature.EXTRA_MODE);
            currentMode = HudInputFeatures.hudMode(extra, container.isShowFPS());
        }

        boolean hudOn = currentMode != 0;

        if (llModernOptions != null) llModernOptions.setVisibility(hudOn ? View.VISIBLE : View.GONE);

        if (modernHud != null) {
            syncModernHudSidebarUI(cbFps, cbGpu, cbCpuRam, cbRam, cbBattTemp, cbGraph, cbRenderer, sbScale, sbAlpha);
            bindModernHudCheckboxes(cbFps, cbGpu, cbCpuRam, cbRam, cbBattTemp, cbRenderer);
        }
        if (sbScale != null) sbScale.setOnValueChangeListener((sb, v, isFinal) -> {
            if (modernHud != null) modernHud.setHudScale(1f + (v - 50f) / 50f, isFinal);
        });
        if (sbAlpha != null) sbAlpha.setOnValueChangeListener((sb, v, isFinal) -> {
            if (modernHud != null) modernHud.setHudAlpha(v / 100f, isFinal);
        });
        if (btResetHud != null) btResetHud.setOnClickListener(v -> {
            if (swHudMaster != null && swHudMaster.isChecked()) {
                if (modernHud != null) {
                    modernHud.forceReset();
                    syncModernHudSidebarUI(cbFps, cbGpu, cbCpuRam, cbRam, cbBattTemp, cbGraph, cbRenderer, sbScale, sbAlpha);
                }
            }
        });

        if (swHudMaster != null) {
            swHudMaster.setChecked(hudOn);
            swHudMaster.setOnCheckedChangeListener((btn, checked) -> {
                if (checked) {
                    enableHudLazily();
                    if (llModernOptions != null) llModernOptions.setVisibility(View.VISIBLE);
                    if (modernHud != null) {
                        syncModernHudSidebarUI(cbFps, cbGpu, cbCpuRam, cbRam, cbBattTemp, cbGraph, cbRenderer, sbScale, sbAlpha);
                        bindModernHudCheckboxes(cbFps, cbGpu, cbCpuRam, cbRam, cbBattTemp, cbRenderer);
                    }
                    saveHudModeToContainer(2);
                } else {
                    if (modernHud  != null) modernHud.disableByUser();
                    if (llModernOptions != null) llModernOptions.setVisibility(View.GONE);
                    saveHudModeToContainer(0);
                }
            });
        }
    }

    private void syncModernHudSidebarUI(CheckBox cbFps, CheckBox cbGpu, CheckBox cbCpuRam,
                                        CheckBox cbRam, CheckBox cbBattTemp, CheckBox cbGraph,
                                        CheckBox cbRenderer, SeekBar sbScale, SeekBar sbAlpha) {
        if (modernHud == null) return;
        modernHud.syncCheckboxes(cbFps, cbGpu, cbCpuRam, cbBattTemp, cbGraph, cbRenderer, cbRam);
        if (sbScale != null) sbScale.setValue((modernHud.getHudScale() - 1f) * 50f + 50f);
        if (sbAlpha != null) sbAlpha.setValue(modernHud.getHudAlpha() * 100f);
    }

    private void enableHudLazily() {
        FrameLayout rootView = findViewById(R.id.FLXServerDisplay);
        if (rootView == null || xServerView == null) return;
        final XServerRendererView renderer = xServerView;

        boolean rendererAlreadyActive = (activeRendererWindowId != -1);

        if (modernHud == null) {
            modernHud = new WinlatorHUD(this);
            modernHud.setVisibility(View.GONE);
            rootView.addView(modernHud);
            renderer.setFrameRating(modernHud);
            if (rendererAlreadyActive) {

                frameRatingWindowId = activeRendererWindowId;
                renderer.setFpsWindowId(frameRatingWindowId);

                final String name = lastRendererName;
                modernHud.onRendererDetected(name);
            }
        }
        modernHud.enableByUser();
    }

    private void bindModernHudCheckboxes(CheckBox cbFps, CheckBox cbGpu, CheckBox cbCpuRam,
            CheckBox cbRam, CheckBox cbBattTemp, CheckBox cbRenderer) {
        if (modernHud == null) return;
        if (cbFps      != null) cbFps.setOnCheckedChangeListener((b, v) -> modernHud.toggleElement(0, v));
        if (cbGpu      != null) cbGpu.setOnCheckedChangeListener((b, v) -> modernHud.toggleElement(2, v));
        if (cbCpuRam   != null) cbCpuRam.setOnCheckedChangeListener((b, v) -> modernHud.toggleElement(3, v));
        if (cbRam      != null) cbRam.setOnCheckedChangeListener((b, v) -> modernHud.toggleElement(7, v));
        if (cbBattTemp != null) cbBattTemp.setOnCheckedChangeListener((b, v) -> modernHud.toggleElement(4, v));
        if (cbRenderer != null) cbRenderer.setOnCheckedChangeListener((b, v) -> modernHud.toggleElement(6, v));
    }

    private void saveHudModeToContainer(int mode) {
        if (container == null) return;
        if (linuxSession && shortcut != null) {
            shortcut.putExtra(HudFeature.EXTRA_MODE, String.valueOf(mode));
            shortcut.saveData();
        } else {
            container.putExtra(HudFeature.EXTRA_MODE, String.valueOf(mode));
            container.setShowFPS(mode != 0);
            container.saveData();
        }
        if (xServerView instanceof XServerView) {
            ((XServerView) xServerView).setShowFPS(mode != 0);
        }
    }

    private void setupSidebarGraphicsControls() {
        findViewById(R.id.BTPerformanceTuning).setOnClickListener(v ->
                com.winlator.cmod.ui.settings.PerformanceTuningDialog.show(this, shortcut, performanceSession));
        final boolean isVulkanRenderer = xServerView instanceof VulkanXServerView;

        View reshadePanel = findViewById(R.id.LLSubReshade);
        View postFxDivider = findViewById(R.id.VPostFXDivider);
        View postFxOptions = findViewById(R.id.LLPostFXOptions);

        if (reshadePanel != null) {
            reshadePanel.setVisibility(isVulkanRenderer ? View.VISIBLE : View.GONE);
        }
        if (postFxDivider != null) {
            postFxDivider.setVisibility(isVulkanRenderer ? View.VISIBLE : View.GONE);
        }
        if (postFxOptions != null) {
            postFxOptions.setVisibility(isVulkanRenderer ? View.VISIBLE : View.GONE);
        }

        final XServerRendererView renderer = xServerView;
        final VulkanXServerView  vkRenderer = renderer instanceof VulkanXServerView ? (VulkanXServerView) renderer : null;
        final XServerView nativeRenderer = renderer instanceof XServerView ? (XServerView) renderer : null;

        Spinner spNativeFPS        = findViewById(R.id.SPNativeFPS);
        View    llStandardOptions  = findViewById(R.id.LLStandardOptions);
        Switch  swEnableFSR        = findViewById(R.id.SWEnableFSR);
        Spinner spUpscalerMode     = findViewById(R.id.SPUpscalerMode);
        View    lblSharpnessHeader = findViewById(R.id.LBLSharpnessHeader);
        SeekBar sbSharpness        = findViewById(R.id.SBSharpness);
        Spinner spPostFXMode       = findViewById(R.id.SPPostFXMode);
        Spinner spColorMode        = findViewById(R.id.SPColorMode);
        View    btSaveGraphicsPreset = findViewById(R.id.BTSaveGraphicsPreset);
        View    llFrameGenOptions  = findViewById(R.id.LLFrameGenOptions);
        Spinner spFrameGenFPS      = findViewById(R.id.SPFrameGenFPS);
        SeekBar sbFrameGenFlow     = findViewById(R.id.SBFrameGenFlow);
        View    tvFrameGenHint     = findViewById(R.id.TVFrameGenHint);
        View    lblFrameGenFlow    = findViewById(R.id.LBLFrameGenFlow);

        if (llFrameGenOptions != null) llFrameGenOptions.setVisibility(View.GONE);
        if (spFrameGenFPS  != null) spFrameGenFPS.setVisibility(View.GONE);
        if (spColorMode    != null) spColorMode.setVisibility(View.GONE);
        if (llStandardOptions != null) llStandardOptions.setVisibility(isVulkanRenderer ? View.VISIBLE : View.GONE);
        if (btSaveGraphicsPreset != null) btSaveGraphicsPreset.setVisibility(isVulkanRenderer ? View.VISIBLE : View.GONE);
        if (nativeRenderer != null) {
            if (swEnableFSR        != null) swEnableFSR.setVisibility(View.GONE);
            if (spUpscalerMode     != null) spUpscalerMode.setVisibility(View.GONE);
            if (lblSharpnessHeader != null) lblSharpnessHeader.setVisibility(View.GONE);
            if (sbSharpness        != null) sbSharpness.setVisibility(View.GONE);
            if (spPostFXMode       != null) spPostFXMode.setVisibility(View.GONE);
        }

        final int[]    fpsValues = {0, 30, 60, 90, 120};
        final String[] fpsLabels = {"Off", "30 FPS", "60 FPS", "90 FPS", "120 FPS"};

        if (spNativeFPS != null) {
            ArrayAdapter<String> a = createSidebarSpinnerAdapter(fpsLabels);
            a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            spNativeFPS.setAdapter(a);
            String savedFps = container != null ? (linuxSession ? linuxSetting("graphicsFpsPreset") : container.getExtra("graphicsFpsPreset")) : "";
            int savedFpsPos = savedFps.isEmpty() ? 0 : Integer.parseInt(savedFps);
            if (savedFpsPos < 0 || savedFpsPos >= fpsLabels.length) savedFpsPos = 0;
            spNativeFPS.setSelection(savedFpsPos);
            int initialFpsLimit = savedFpsPos < fpsValues.length ? fpsValues[savedFpsPos] : 0;
            if (vkRenderer != null) vkRenderer.setFpsLimit(initialFpsLimit);
            if (nativeRenderer != null) nativeRenderer.setFpsLimit(initialFpsLimit);
            spNativeFPS.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                    if (llStandardOptions != null) llStandardOptions.setVisibility(isVulkanRenderer ? View.VISIBLE : View.GONE);
                    int fpsLimit = pos < fpsValues.length ? fpsValues[pos] : 0;
                    if (vkRenderer != null) vkRenderer.setFpsLimit(fpsLimit);
                    if (nativeRenderer != null) nativeRenderer.setFpsLimit(fpsLimit);
                    if (!isVulkanRenderer && container != null) {
                        if (linuxSession && shortcut != null) {
                            shortcut.putExtra("graphicsFpsPreset", String.valueOf(pos));
                            shortcut.saveData();
                        } else {
                            container.putExtra("graphicsFpsPreset", String.valueOf(pos));
                            container.saveData();
                        }
                    }
                }
                @Override public void onNothingSelected(AdapterView<?> p) {}
            });
        }

        if (btSaveGraphicsPreset != null) {
            btSaveGraphicsPreset.setOnClickListener(v -> {
                if (container == null) return;
                if (linuxSession && shortcut != null) {
                shortcut.putExtra("graphicsFpsPreset",
                    String.valueOf(spNativeFPS != null ? spNativeFPS.getSelectedItemPosition() : 0));
                if (vkRenderer != null) {
                    shortcut.putExtra("graphicsFilterMode",
                        String.valueOf(swEnableFSR != null && swEnableFSR.isChecked()
                            ? (spUpscalerMode != null ? upscalerMode(spUpscalerMode.getSelectedItemPosition()) : 2) : 0));
                    shortcut.putExtra("graphicsSharpness",
                        String.valueOf(sbSharpness != null ? sbSharpness.getValue() : 50f));
                    shortcut.putExtra("graphicsPostFXMode",
                        String.valueOf(spPostFXMode != null ? spPostFXMode.getSelectedItemPosition() : 0));
                    shortcut.putExtra("graphicsColorMode", "0");
                }
                shortcut.saveData();
                } else {
                container.putExtra("graphicsFpsPreset",
                    String.valueOf(spNativeFPS != null ? spNativeFPS.getSelectedItemPosition() : 0));
                if (vkRenderer != null) {
                    container.putExtra("graphicsFilterMode",
                        String.valueOf(swEnableFSR != null && swEnableFSR.isChecked()
                            ? (spUpscalerMode != null ? upscalerMode(spUpscalerMode.getSelectedItemPosition()) : 2) : 0));
                    container.putExtra("graphicsSharpness",
                        String.valueOf(sbSharpness != null ? sbSharpness.getValue() : 50f));
                    container.putExtra("graphicsPostFXMode",
                        String.valueOf(spPostFXMode != null ? spPostFXMode.getSelectedItemPosition() : 0));
                    container.putExtra("graphicsColorMode", "0");
                }
                container.saveData();
                }
                Toast.makeText(this, "Preset saved", Toast.LENGTH_SHORT).show();
            });
        }

        if (vkRenderer == null) return;

        // Position + 2 is the renderer mode: 2 SGSR, 3 FSR-style (an SGSR variant), 4 Lanczos 2, 5 Color Boost, 6 AMD FSR 1.0 (EASU + RCAS).
        // Position 5 (mode 7) is the in-game temporal upscaler: only for a game that provides motion vectors (see LinuxUpscale).
        final boolean temporalOk = linuxSession && LinuxUpscale.temporalSupported(shortcut, container, gameProfile);
        sgsr2Fallback = temporalOk && "Lowest".equals(LinuxUpscale.lightingQuality(gameProfile));
        // The list is the path's declared upscalers the game can use (core: FeatureRegistry); position plus two stays the persisted integer.
        final java.util.List<com.skynetemu.core.api.features.UpscalerPlugin> upscalerPlugins =
            com.skynetemu.app.features.UpscalerFeatures.sidebarUpscalers(linuxSession, temporalOk ? "temporal" : "");
        final String[] upscalerLabels = new String[upscalerPlugins.size()];
        for (int i = 0; i < upscalerLabels.length; i++)
            upscalerLabels[i] = com.skynetemu.app.features.UpscalerFeatures.sidebarLabel(upscalerPlugins.get(i), sgsr2Fallback);
        final Runnable[] sgsr2Ui = new Runnable[1];
        if (spUpscalerMode != null) {
            ArrayAdapter<String> a = createSidebarSpinnerAdapter(upscalerLabels);
            a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            spUpscalerMode.setAdapter(a);
            spUpscalerMode.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                    if (swEnableFSR != null && swEnableFSR.isChecked()) {
                        vkRenderer.setFilterMode(compositorFilterMode(upscalerMode(pos)));
                        if (linuxSession) vkRenderer.setGameWindowZoom(upscalerMode(pos) != LinuxUpscale.MODE_SGSR2 || sgsr2Fallback || gameWindowZoomConfigured);
                    }
                    if (sgsr2Ui[0] != null) sgsr2Ui[0].run();
                }
                @Override public void onNothingSelected(AdapterView<?> p) {}
            });
        }

        String savedSharp = container != null ? (linuxSession ? linuxSetting("graphicsSharpness") : container.getExtra("graphicsSharpness")) : "";
        // The in-game temporal upscaler keeps its own sharpening strength.
        if (linuxSession && LinuxUpscale.selected(shortcut, container)) savedSharp = LinuxUpscale.extra(shortcut, container, LinuxUpscale.SHARPNESS, "30");
        float  initSharp  = savedSharp.isEmpty() ? 50f : Float.parseFloat(savedSharp);
        if (sbSharpness != null) {
            sbSharpness.setValue(initSharp);
            vkRenderer.setSharpness(initSharp / 100f);
            sbSharpness.setOnValueChangeListener((sb, v, isFinal) -> {
                if (spUpscalerMode != null && swEnableFSR != null && swEnableFSR.isChecked()
                        && upscalerMode(spUpscalerMode.getSelectedItemPosition()) == LinuxUpscale.MODE_SGSR2) {
                    if (isFinal) saveUpscaleExtra(shortcut, container, LinuxUpscale.SHARPNESS, String.valueOf(Math.round(v)));
                    if (sgsr2Fallback) vkRenderer.setSharpness(v / 100f);   // the FSR-style fallback sharpens through the compositor
                }
                else vkRenderer.setSharpness(v / 100f);
            });
        }

        Runnable updateSharpnessVis = () -> {
            boolean fsrOn = swEnableFSR  != null && swEnableFSR.isChecked();
            boolean dlsOn = spPostFXMode != null && spPostFXMode.getSelectedItemPosition() == 1;
            int vis = (fsrOn || dlsOn) ? View.VISIBLE : View.GONE;
            if (lblSharpnessHeader != null) lblSharpnessHeader.setVisibility(vis);
            if (sbSharpness        != null) sbSharpness.setVisibility(vis);
        };

        String savedFilter = container != null ? container.getExtra("graphicsFilterMode") : "";
        if (shortcut != null && linuxSession && !GameProfiles.extra(shortcut, gameProfile, "graphicsFilterMode").isEmpty())
            savedFilter = GameProfiles.extra(shortcut, gameProfile, "graphicsFilterMode");
        boolean fsrOn = !savedFilter.isEmpty() && Integer.parseInt(savedFilter) > 0;
        if (swEnableFSR != null) {
            swEnableFSR.setChecked(fsrOn);
            if (spUpscalerMode != null)
                spUpscalerMode.setVisibility(fsrOn ? View.VISIBLE : View.GONE);
            if (fsrOn) {
                // The mode the container was saved with (SGSR 2, FSR-style 3, Lanczos 2 = 4, Color Boost 5, AMD FSR 1.0 = 6), not the spinner's first item.
                int savedMode = Integer.parseInt(savedFilter);
                int savedPosition = com.skynetemu.app.features.UpscalerFeatures.positionOfFilterMode(savedMode);
                if (spUpscalerMode != null && savedPosition >= 0 && savedPosition < upscalerLabels.length)
                    spUpscalerMode.setSelection(savedPosition);
                final int appliedMode = spUpscalerMode != null ? upscalerMode(spUpscalerMode.getSelectedItemPosition()) : 2;
                vkRenderer.setFilterMode(compositorFilterMode(appliedMode));
                // An upscaler has nothing to scale up while a game's window sits 1:1 in a native-size container: scale the window.
                // The in-game temporal upscaler already made the window the size of the container.
                if (linuxSession) vkRenderer.setGameWindowZoom(appliedMode != LinuxUpscale.MODE_SGSR2 || sgsr2Fallback || gameWindowZoomConfigured);
            }
            swEnableFSR.setOnCheckedChangeListener((btn, checked) -> {
                if (linuxSession) vkRenderer.setGameWindowZoom(checked || gameWindowZoomConfigured);
                if (spUpscalerMode != null)
                    spUpscalerMode.setVisibility(checked ? View.VISIBLE : View.GONE);
                vkRenderer.setFilterMode(checked
                    ? compositorFilterMode(spUpscalerMode != null ? upscalerMode(spUpscalerMode.getSelectedItemPosition()) : 2)
                    : (container != null ? container.getRendererFilterMode() : 0));
                updateSharpnessVis.run();
                if (sgsr2Ui[0] != null) sgsr2Ui[0].run();
            });
        }

        final String[] pfxLabels = {"None", "DLS", "CRT", "HDR", "Natural"};
        if (spPostFXMode != null) {
            ArrayAdapter<String> a = createSidebarSpinnerAdapter(pfxLabels);
            a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            spPostFXMode.setAdapter(a);

            String savedPFX = container != null ? (linuxSession ? linuxSetting("graphicsPostFXMode") : container.getExtra("graphicsPostFXMode")) : "";
            int initPFX = savedPFX.isEmpty() ? 0 : Integer.parseInt(savedPFX);
            if (initPFX < 0 || initPFX >= pfxLabels.length) initPFX = 0;

            spPostFXMode.setSelection(initPFX, false);
            if (initPFX > 0) vkRenderer.setPostFXMode(initPFX);

            spPostFXMode.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                    vkRenderer.setPostFXMode(pos);
                    updateSharpnessVis.run();
                }
                @Override public void onNothingSelected(AdapterView<?> p) {}
            });
        }

        String savedPFXInit = container != null ? (linuxSession ? linuxSetting("graphicsPostFXMode") : container.getExtra("graphicsPostFXMode")) : "";
        boolean dlsRestored = !savedPFXInit.isEmpty() && Integer.parseInt(savedPFXInit) == 1;
        int sharpVis = (fsrOn || dlsRestored) ? View.VISIBLE : View.GONE;
        if (lblSharpnessHeader != null) lblSharpnessHeader.setVisibility(sharpVis);
        if (sbSharpness        != null) sbSharpness.setVisibility(sharpVis);

        // SGSR 2 (temporal), the in-game upscaler: the two resolutions and its settings. Applied to the next launch.
        final TextView tvUpscaleInfo = findViewById(R.id.TVUpscaleInfo);
        final TextView tvUpscaleHint = findViewById(R.id.TVUpscaleHint);
        final View llSgsr2 = findViewById(R.id.LLSgsr2Options);
        final Spinner spSgsr2Res = findViewById(R.id.SPSgsr2Res), spSgsr2Aspect = findViewById(R.id.SPSgsr2Aspect),
            spSgsr2AA = findViewById(R.id.SPSgsr2AA), spSgsr2Shadows = findViewById(R.id.SPSgsr2Shadows);
        final Switch swSgsr2Velocity = findViewById(R.id.SWSgsr2Velocity);
        final boolean[] sgsr2Ready = {false};
        sgsr2Ui[0] = () -> {
            boolean on = temporalOk && swEnableFSR != null && swEnableFSR.isChecked() && spUpscalerMode != null
                && upscalerMode(spUpscalerMode.getSelectedItemPosition()) == LinuxUpscale.MODE_SGSR2;
            if (llSgsr2 != null) llSgsr2.setVisibility(on ? View.VISIBLE : View.GONE);
            boolean fallbackOn = on && sgsr2Fallback;
            if (tvUpscaleInfo != null) tvUpscaleInfo.setText(LinuxUpscale.describe(shortcut, container) + (fallbackOn ? "\n" + LinuxUpscale.FALLBACK_NOTE : ""));
            if (tvUpscaleHint != null) {
                String reason = fallbackOn ? LinuxUpscale.FALLBACK_NOTE : linuxSession && swEnableFSR != null && swEnableFSR.isChecked()
                    ? LinuxUpscale.unavailableReason(shortcut, container, gameProfile) : "";
                tvUpscaleHint.setText(reason);
                tvUpscaleHint.setVisibility(reason.isEmpty() ? View.GONE : View.VISIBLE);
            }
            if (on && sbSharpness != null && sgsr2Ready[0])
                sbSharpness.setValue(Float.parseFloat(LinuxUpscale.extra(shortcut, container, LinuxUpscale.SHARPNESS, "30")));
        };
        if (temporalOk) {
            bindUpscaleSpinner(spSgsr2Res, LinuxUpscale.GAME_RESOLUTIONS, LinuxUpscale.GAME_RESOLUTIONS, LinuxUpscale.GAME_RESOLUTION,
                LinuxUpscale.DEFAULT_GAME_RESOLUTION, shortcut, container, sgsr2Ui[0]);
            bindUpscaleSpinner(spSgsr2Aspect, new String[]{"Auto", "Stretch", "Fit (border)"}, LinuxUpscale.ASPECTS, LinuxUpscale.ASPECT,
                "auto", shortcut, container, sgsr2Ui[0]);
            bindUpscaleSpinner(spSgsr2AA, new String[]{"None", "FXAA", "SMAA"}, LinuxUpscale.ANTIALIASES, LinuxUpscale.ANTIALIAS,
                "smaa", shortcut, container, sgsr2Ui[0]);
            bindUpscaleSpinner(spSgsr2Shadows, new String[]{"Auto (min. Low)", "Lowest", "Low", "Normal", "High"}, LinuxUpscale.SHADOW_QUALITIES,
                LinuxUpscale.SHADOWS, "auto", shortcut, container, sgsr2Ui[0]);
            if (swSgsr2Velocity != null) {
                swSgsr2Velocity.setChecked(!"0".equals(LinuxUpscale.extra(shortcut, container, LinuxUpscale.VELOCITY, "1")));
                swSgsr2Velocity.setOnCheckedChangeListener((b, checked) ->
                    saveUpscaleExtra(shortcut, container, LinuxUpscale.VELOCITY, checked ? "1" : "0"));
            }
        }
        sgsr2Ready[0] = true;
        sgsr2Ui[0].run();

        // Frame Generation (LSFG): a Vulkan layer inside the game, adjustable live because the
        // layer reloads conf.toml on change. Only reachable when armed at launch, since the layer
        // cannot be injected into an already-running Vulkan instance.
        final boolean lsfgArmed = container != null && com.skynetemu.app.features.FrameGenerationFeatures.offered(container.isLinux())
                && LsfgManager.isArmed(this, container);
        if (llFrameGenOptions != null) llFrameGenOptions.setVisibility(View.VISIBLE);
        if (tvFrameGenHint  != null) {
            tvFrameGenHint.setVisibility(lsfgArmed ? View.GONE : View.VISIBLE);
            if (tvFrameGenHint instanceof TextView) {
                boolean layerOff = container != null && LsfgManager.hasDll(this) && !LsfgManager.isLayerEnabled(container);
                ((TextView) tvFrameGenHint).setText(layerOff
                        ? "Frame generation is switched off for this game and is not loaded. Turn it on in the "
                            + (shortcut != null && container.isLinux() ? "shortcut's" : "container's") + " Frame generation settings, then relaunch."
                        : "Import Lossless.dll in Settings > Components > Frame Generation, then relaunch.");
            }
        }
        if (spFrameGenFPS   != null) spFrameGenFPS.setVisibility(lsfgArmed ? View.VISIBLE : View.GONE);
        if (lblFrameGenFlow != null) lblFrameGenFlow.setVisibility(lsfgArmed ? View.VISIBLE : View.GONE);
        if (sbFrameGenFlow  != null) sbFrameGenFlow.setVisibility(lsfgArmed ? View.VISIBLE : View.GONE);

        if (lsfgArmed && spFrameGenFPS != null) {
            final Spinner fgSpinner = spFrameGenFPS;
            final SeekBar fgFlow = sbFrameGenFlow;
            final int[] fgMultipliers = {LsfgManager.RUNTIME_OFF_MULTIPLIER, 2, 3, 4};
            final String[] fgLabels = {"Off", "2x", "3x", "4x"};

            ArrayAdapter<String> a = createSidebarSpinnerAdapter(fgLabels);
            a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            fgSpinner.setAdapter(a);

            int currentMultiplier = LsfgManager.getMultiplier(container);
            int selected = 0;
            for (int i = 0; i < fgMultipliers.length; i++) if (fgMultipliers[i] == currentMultiplier) selected = i;
            fgSpinner.setSelection(selected, false);

            fgSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                    float flow = fgFlow != null ? fgFlow.getValue() : LsfgManager.getFlowScale(XServerDisplayActivity.this, container);
                    applyFrameGeneration(fgMultipliers[pos], flow);
                }
                @Override public void onNothingSelected(AdapterView<?> p) {}
            });

            if (fgFlow != null) {
                fgFlow.setMinValue(0.25f);
                fgFlow.setMaxValue(1.0f);
                fgFlow.setStep(0.05f);
                fgFlow.setValue(LsfgManager.getFlowScale(this, container));
                fgFlow.setOnValueChangeListener((sb, value, isFinal) -> {
                    // Apply on release only: each change recreates the layer's swapchain.
                    if (!isFinal) return;
                    int pos = fgSpinner.getSelectedItemPosition();
                    int mul = (pos >= 0 && pos < fgMultipliers.length) ? fgMultipliers[pos] : LsfgManager.getMultiplier(container);
                    applyFrameGeneration(mul, value);
                });
            }
        }
    }

    /** The device's display in pixels, wide side first, as "WxH": what a container whose size is "native" renders at. */
    private String nativeScreenSize() {
        android.graphics.Rect bounds = getWindowManager().getMaximumWindowMetrics().getBounds();
        int width = Math.max(bounds.width(), bounds.height());
        int height = Math.min(bounds.width(), bounds.height());
        return width + "x" + height;
    }

    private boolean keyboardShown() {
        androidx.core.view.WindowInsetsCompat insets = androidx.core.view.ViewCompat.getRootWindowInsets(getWindow().getDecorView());
        return insets != null && insets.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime());
    }

    /**
     * The on-screen keyboard in a Linux session: a button that opens and closes it, and (unless the container turns it
     * off) it opens by itself when a tap lands on a text field. X11 does not tell the server that a field has the focus,
     * but the program shows its text cursor (an I-beam) over one, so that is what is looked for after a tap.
     */
    private void setupLinuxKeyboard(FrameLayout rootView) {
        if (desktopSession) {
            // A desktop has its own on-screen keyboard (skynet-osk, run by the session): the Android one stays closed, and a tap on
            // a text field is passed to the keyboard of the desktop through a file in the guest's /tmp, which it watches.
            File show = new File(com.winlator.cmod.linux.LinuxRuntime.rootDir(this, linuxRuntime.id), "tmp/" + com.winlator.cmod.linux.LinuxDesktop.OSK_SHOW_FILE);
            touchpadView.setFingerUpCallback(() -> {
                for (int delay : new int[]{300, 800, 1500}) {
                    handler.postDelayed(() -> {
                        com.winlator.cmod.xserver.Window under = xServer.inputDeviceManager.getPointWindow();
                        com.winlator.cmod.xserver.Cursor cursor = under != null ? under.attributes.getCursor() : null;
                        if (com.winlator.cmod.xserver.TextCursor.isTextCursor(cursor)) {
                            try { show.createNewFile(); } catch (java.io.IOException ignored) {}
                        }
                    }, delay);
                }
            });
            return;
        }
        if (steamSession) {
            // Steam draws its own keyboard: the corner button shows and hides the on-screen gamepad instead of opening Android's.
            android.widget.ImageButton pad = new android.widget.ImageButton(this);
            pad.setImageResource(R.drawable.ic_gamepad_toggle);
            android.graphics.drawable.GradientDrawable padShape = new android.graphics.drawable.GradientDrawable();
            padShape.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            padShape.setColor(0xcc202428);
            pad.setBackground(padShape);
            pad.setColorFilter(0xffffffff);
            pad.setAlpha(0.6f);
            pad.setContentDescription("Gamepad");
            int padSize = (int) (52 * getResources().getDisplayMetrics().density);
            int padMargin = (int) (14 * getResources().getDisplayMetrics().density);
            FrameLayout.LayoutParams padParams = new FrameLayout.LayoutParams(padSize, padSize, android.view.Gravity.BOTTOM | android.view.Gravity.END);
            padParams.setMargins(padMargin, padMargin, padMargin, padMargin);
            pad.setOnClickListener(v -> {
                boolean shown = inputControlsView.getVisibility() == View.VISIBLE && inputControlsView.getProfile() != null;
                if (shown) hideInputControls();
                else showDefaultVirtualGamepad();
                pad.setAlpha(shown ? 0.6f : 1f);
            });
            rootView.addView(pad, padParams);
        }
        else if (!"0".equals(linuxSetting(LinuxSession.EXTRA_KEYBOARD_BUTTON))) {
            android.widget.ImageButton button = new android.widget.ImageButton(this);
            button.setImageResource(android.R.drawable.ic_menu_edit);
            android.graphics.drawable.GradientDrawable shape = new android.graphics.drawable.GradientDrawable();
            shape.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            shape.setColor(0xcc202428);
            button.setBackground(shape);
            button.setColorFilter(0xffffffff);
            button.setAlpha(0.6f);
            button.setContentDescription("Keyboard");
            int size = (int) (52 * getResources().getDisplayMetrics().density);
            int margin = (int) (14 * getResources().getDisplayMetrics().density);
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(size, size, android.view.Gravity.BOTTOM | android.view.Gravity.END);
            params.setMargins(margin, margin, margin, margin);
            button.setOnClickListener(v -> AppUtils.showKeyboard(this));
            rootView.addView(button, params);
        }
        if (!"0".equals(linuxSetting(LinuxSession.EXTRA_AUTO_KEYBOARD))) {
            touchpadView.setFingerUpCallback(() -> {
                // The program changes the cursor when the pointer arrives over a field, and a slow one takes a while: look
                // again a few times after the tap. The keyboard opens when a text cursor is seen. It is never closed from
                // here: a program that does not show one (a web view such as Steam's) would then lose the keyboard it was
                // given with the button at every tap.
                for (int delay : new int[]{300, 800, 1500}) {
                    handler.postDelayed(() -> {
                        com.winlator.cmod.xserver.Window under = xServer.inputDeviceManager.getPointWindow();
                        com.winlator.cmod.xserver.Cursor cursor = under != null ? under.attributes.getCursor() : null;
                        if (com.winlator.cmod.xserver.TextCursor.isTextCursor(cursor) && !keyboardShown()) AppUtils.showKeyboard(this);
                    }, delay);
                }
            });
        }
    }

    /**
     * A change from the sidebar: kept on the shortcut when the session's multiplier came from the shortcut (or its game
     * profile), else on the container. "Off" is kept like any other choice.
     */
    private void applyFrameGeneration(int multiplier, float flowScale) {
        boolean ownSettings = shortcut != null && container.isLinux()
                && !GameProfiles.extra(shortcut, gameProfile, LsfgManager.EXTRA_MULTIPLIER).isEmpty();
        if (ownSettings) {
            shortcut.putExtra(LsfgManager.EXTRA_MULTIPLIER, String.valueOf(multiplier >= 2 ? multiplier : LsfgManager.MULTIPLIER_OFF));
            shortcut.putExtra(LsfgManager.EXTRA_FLOW_SCALE, String.format(java.util.Locale.US, "%.2f", flowScale));
            shortcut.saveData();
        }
        LsfgManager.applyRuntimeConfig(this, container, multiplier, flowScale, !ownSettings);
    }

    private void setupSidebarInputControls() {
        if (inputControlsView == null || inputControlsManager == null) return;

        Spinner spInputControlsProfile = findViewById(R.id.SPInputControlsProfile);
        Switch swShowTouchscreenControls = findViewById(R.id.SWShowTouchscreenControls);
        Switch swEnableTimeout = findViewById(R.id.SWEnableTouchscreenTimeout);
        Switch swEnableHaptics = findViewById(R.id.SWEnableTouchscreenHaptics);
        View btInputControlsSettings = findViewById(R.id.BTInputControlsSettings);
        SeekBar sbControlsOpacity = findViewById(R.id.SBControlsOpacity);

        if (spInputControlsProfile == null)
            return;

        Runnable loadProfileSpinner = () -> {
            ArrayList<ControlsProfile> profiles = inputControlsManager.getProfiles(true);
            ArrayList<String> profileItems = new ArrayList<>();
            int selectedPosition = 0;
            profileItems.add("-- " + getString(R.string.disabled) + " --");
            for (int i = 0; i < profiles.size(); i++) {
                ControlsProfile profile = profiles.get(i);
                if (inputControlsView.getProfile() != null && profile.id == inputControlsView.getProfile().id)
                    selectedPosition = i + 1;
                profileItems.add(profile.getName());
            }

            ArrayAdapter<String> adapter = createSidebarSpinnerAdapter(profileItems.toArray(new String[0]));
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            spInputControlsProfile.setAdapter(adapter);
            spInputControlsProfile.setSelection(selectedPosition, false);
        };
        loadProfileSpinner.run();

        if (swShowTouchscreenControls != null)
            swShowTouchscreenControls.setChecked(inputControlsView.isShowTouchscreenControls());
        if (swEnableTimeout != null)
            swEnableTimeout.setChecked(preferences.getBoolean(OverlayGamepadInput.PREF_TIMEOUT, false));
        if (swEnableHaptics != null)
            swEnableHaptics.setChecked(preferences.getBoolean(OverlayGamepadInput.PREF_HAPTICS, false));

        if (sbControlsOpacity != null) {
            sbControlsOpacity.setValue(preferences.getFloat(OverlayGamepadInput.PREF_OPACITY, InputControlsView.DEFAULT_OVERLAY_OPACITY) * 100f);
            sbControlsOpacity.setOnValueChangeListener((sb, v, isFinal) -> {
                float opacity = v / 100f;
                if (isFinal) preferences.edit().putFloat(OverlayGamepadInput.PREF_OPACITY, opacity).apply();
                inputControlsView.setOverlayOpacity(opacity);
                inputControlsView.invalidate();
            });
        }

        Runnable applySidebarInputControls = () -> {
            if (swShowTouchscreenControls != null) {
                boolean showControls = swShowTouchscreenControls.isChecked();
                inputControlsView.setShowTouchscreenControls(showControls);
                preferences.edit().putBoolean(OverlayGamepadInput.PREF_SHOW_CONTROLS, showControls).apply();
            }

            boolean isTimeoutEnabled = swEnableTimeout != null && swEnableTimeout.isChecked();
            boolean isHapticsEnabled = swEnableHaptics != null && swEnableHaptics.isChecked();
            SharedPreferences.Editor editor = preferences.edit();
            editor.putBoolean(OverlayGamepadInput.PREF_TIMEOUT, isTimeoutEnabled);
            editor.putBoolean(OverlayGamepadInput.PREF_HAPTICS, isHapticsEnabled);
            editor.putInt(OverlayGamepadInput.PREF_SELECTED_PROFILE, spInputControlsProfile.getSelectedItemPosition() - 1);
            editor.apply();

            int position = spInputControlsProfile.getSelectedItemPosition();
            ArrayList<ControlsProfile> profiles = inputControlsManager.getProfiles();
            if (position > 0 && position - 1 < profiles.size()) {
                showInputControls(profiles.get(position - 1));
            } else {
                hideInputControls();
            }

            if (isTimeoutEnabled && inputControlsView.getVisibility() == View.VISIBLE) {
                startTouchscreenTimeout();
            } else if (touchpadView != null) {
                touchpadView.setOnTouchListener(null);
            }
        };

        sidebarProfileSpinner = spInputControlsProfile;
        spInputControlsProfile.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (position == sidebarSyncedPosition) { sidebarSyncedPosition = -2; return; }   // the spinner following the controls (syncSidebarInputControls), not the user
                applySidebarInputControls.run();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

        if (swShowTouchscreenControls != null)
            swShowTouchscreenControls.setOnCheckedChangeListener((buttonView, isChecked) -> applySidebarInputControls.run());
        if (swEnableTimeout != null)
            swEnableTimeout.setOnCheckedChangeListener((buttonView, isChecked) -> applySidebarInputControls.run());
        if (swEnableHaptics != null)
            swEnableHaptics.setOnCheckedChangeListener((buttonView, isChecked) -> applySidebarInputControls.run());

        if (btInputControlsSettings != null) {
            btInputControlsSettings.setOnClickListener(v -> {
                int position = spInputControlsProfile.getSelectedItemPosition();
                Intent intent = new Intent(this, MainActivity.class);
                intent.putExtra("edit_input_controls", true);
                intent.putExtra("selected_profile_id",
                        position > 0 ? inputControlsManager.getProfiles().get(position - 1).id : 0);
                editInputControlsCallback = () -> {
                    hideInputControls();
                    inputControlsManager.loadProfiles(true);
                    loadProfileSpinner.run();
                    applySidebarInputControls.run();
                };
                controlsEditorActivityResultLauncher.launch(intent);
            });
        }
    }

    private void showInputControlsDialog() {
        final ContentDialog dialog = new ContentDialog(this, R.layout.input_controls_dialog);
        dialog.setTitle(R.string.input_controls);
        dialog.setIcon(R.drawable.icon_input_controls);

        final Spinner sProfile = dialog.findViewById(R.id.SProfile);

        dialog.getWindow().setBackgroundDrawableResource(
                isDarkMode ? R.drawable.content_dialog_background_dark : R.drawable.content_dialog_background);
        sProfile.setPopupBackgroundResource(
                isDarkMode ? R.drawable.content_dialog_background_dark : R.drawable.content_dialog_background);

        int textColor = ContextCompat.getColor(this, isDarkMode ? R.color.white : R.color.black);
        ViewGroup dialogViewGroup = (ViewGroup) dialog.getWindow().getDecorView().findViewById(android.R.id.content);
        setTextColorForDialog(dialogViewGroup, textColor);

        Runnable loadProfileSpinner = () -> {
            ArrayList<ControlsProfile> profiles = inputControlsManager.getProfiles(true);
            ArrayList<String> profileItems = new ArrayList<>();
            int selectedPosition = 0;
            profileItems.add("-- " + getString(R.string.disabled) + " --");
            for (int i = 0; i < profiles.size(); i++) {
                ControlsProfile profile = profiles.get(i);
                if (inputControlsView.getProfile() != null && profile.id == inputControlsView.getProfile().id)
                    selectedPosition = i + 1;
                profileItems.add(profile.getName());
            }

            sProfile.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, profileItems));
            sProfile.setSelection(selectedPosition);
        };
        loadProfileSpinner.run();

        final CheckBox cbShowTouchscreenControls = dialog.findViewById(R.id.CBShowTouchscreenControls);
        cbShowTouchscreenControls.setChecked(inputControlsView.isShowTouchscreenControls());

        final CheckBox cbEnableTimeout = dialog.findViewById(R.id.CBEnableTimeout);
        cbEnableTimeout.setChecked(preferences.getBoolean(OverlayGamepadInput.PREF_TIMEOUT, false));

        final CheckBox cbEnableHaptics = dialog.findViewById(R.id.CBEnableHaptics);
        cbEnableHaptics.setChecked(preferences.getBoolean(OverlayGamepadInput.PREF_HAPTICS, false));

        final Runnable updateProfile = () -> {
            int position = sProfile.getSelectedItemPosition();
            if (position > 0) {
                showInputControls(inputControlsManager.getProfiles().get(position - 1));
            } else
                hideInputControls();
        };

        dialog.findViewById(R.id.BTSettings).setOnClickListener((v) -> {
            int position = sProfile.getSelectedItemPosition();
            Intent intent = new Intent(this, MainActivity.class);
            intent.putExtra("edit_input_controls", true);
            intent.putExtra("selected_profile_id",
                    position > 0 ? inputControlsManager.getProfiles().get(position - 1).id : 0);
            editInputControlsCallback = () -> {
                hideInputControls();
                inputControlsManager.loadProfiles(true);
                loadProfileSpinner.run();
                updateProfile.run();
            };
            controlsEditorActivityResultLauncher.launch(intent);
        });

        dialog.setOnConfirmCallback(() -> {
            inputControlsView.setShowTouchscreenControls(cbShowTouchscreenControls.isChecked());
            boolean isTimeoutEnabled = cbEnableTimeout.isChecked();
            boolean isHapticsEnabled = cbEnableHaptics.isChecked();
            SharedPreferences.Editor editor = preferences.edit();
            editor.putBoolean(OverlayGamepadInput.PREF_TIMEOUT, isTimeoutEnabled);
            editor.putBoolean(OverlayGamepadInput.PREF_HAPTICS, isHapticsEnabled);
            editor.apply();

            if (isTimeoutEnabled) {
                startTouchscreenTimeout();
            } else {
                touchpadView.setOnTouchListener(null);
            }
            int position = sProfile.getSelectedItemPosition();
            if (position > 0) {
                showInputControls(inputControlsManager.getProfiles().get(position - 1));
            } else
                hideInputControls();
            updateProfile.run();
        });

        dialog.setOnCancelCallback(updateProfile::run);

        dialog.setCanceledOnTouchOutside(false);
        dialog.show();
    }

    private void simulateConfirmInputControlsDialog() {

        boolean isShowTouchscreenControls = preferences.getBoolean(OverlayGamepadInput.PREF_SHOW_CONTROLS, false);

        inputControlsView.setShowTouchscreenControls(isShowTouchscreenControls);

        boolean isTimeoutEnabled = preferences.getBoolean(OverlayGamepadInput.PREF_TIMEOUT, false);
        boolean isHapticsEnabled = preferences.getBoolean(OverlayGamepadInput.PREF_HAPTICS, false);

        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean(OverlayGamepadInput.PREF_TIMEOUT, isTimeoutEnabled);
        editor.putBoolean(OverlayGamepadInput.PREF_HAPTICS, isHapticsEnabled);
        editor.apply();

        int selectedProfileIndex = preferences.getInt(OverlayGamepadInput.PREF_SELECTED_PROFILE, -1);

        if (selectedProfileIndex >= 0 && selectedProfileIndex < inputControlsManager.getProfiles().size()) {

            ControlsProfile profile = inputControlsManager.getProfiles().get(selectedProfileIndex);
            showInputControls(profile);
        } else {

            hideInputControls();
        }

        if (isTimeoutEnabled && inputControlsView.getVisibility() == View.VISIBLE) {
            startTouchscreenTimeout();
        } else {
            touchpadView.setOnTouchListener(null);
        }

        Log.d("XServerDisplayActivity", "Input controls simulated confirmation executed.");
    }

    private void startTouchscreenTimeout() {
        if (timeoutHandler != null && hideControlsRunnable != null) {
            timeoutHandler.removeCallbacks(hideControlsRunnable);
        }

        if (DISABLE_TOUCHSCREEN_AUTO_HIDE) {
            Log.d("XServerDisplayActivity", "Touchscreen auto-hide disabled; controls remain visible.");
            if (touchpadView != null) {
                touchpadView.setOnTouchListener(null);
            }
            if (inputControlsView != null && inputControlsView.getProfile() != null) {
                inputControlsView.setVisibility(View.VISIBLE);
            }
            return;
        }

        boolean isTimeoutEnabled = preferences.getBoolean(OverlayGamepadInput.PREF_TIMEOUT, false);

        if (isTimeoutEnabled) {
            if (inputControlsView != null && inputControlsView.getProfile() != null) {
                inputControlsView.setVisibility(View.VISIBLE);
            }
            Log.d("XServerDisplayActivity", "Timeout is enabled, setting up timeout logic.");

            touchpadView.setOnTouchListener((v, event) -> {
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
                    if (inputControlsView != null && inputControlsView.getProfile() != null) {
                        inputControlsView.setVisibility(View.VISIBLE);
                    }

                    timeoutHandler.removeCallbacks(hideControlsRunnable);
                    timeoutHandler.postDelayed(hideControlsRunnable, 5000);
                }

                return false;
            });

            timeoutHandler.postDelayed(hideControlsRunnable, 5000);
        } else {
            Log.d("XServerDisplayActivity", "Timeout is disabled, controls will stay visible.");

            if (inputControlsView != null && inputControlsView.getProfile() != null) {
                inputControlsView.setVisibility(View.VISIBLE);
            }
            timeoutHandler.removeCallbacks(hideControlsRunnable);
            touchpadView.setOnTouchListener(null);
        }
    }

    /**
     * The on-screen gamepad of a Steam session, shown by its toggle button (Steam is played with a gamepad, but the pad covers
     * Steam's own keyboard, so it starts hidden).
     */
    private void showDefaultVirtualGamepad() {
        ControlsProfile gamepad = null;
        for (ControlsProfile profile : inputControlsManager.getProfiles(true)) {
            if ("Virtual Gamepad".equals(profile.getName())) {
                gamepad = profile;
                break;
            }
        }
        if (gamepad == null) gamepad = inputControlsManager.getProfile(3);
        if (gamepad == null) return;
        inputControlsView.setShowTouchscreenControls(true);
        showInputControls(gamepad);
    }

    private void showInputControls(ControlsProfile profile) {
        if (timeoutHandler != null && hideControlsRunnable != null) {
            timeoutHandler.removeCallbacks(hideControlsRunnable);
        }

        inputControlsView.setProfile(profile);
        inputControlsView.setVisibility(View.VISIBLE);
        inputControlsView.requestFocus();

        touchpadView.setSensitivity(profile.getCursorSpeed() * globalCursorSpeed);
        touchpadView.setPointerButtonRightEnabled(false);

        inputControlsView.invalidate();
        winHandler.sendGamepadState();
        syncSidebarInputControls();
    }

    /** The left flyout's profile list is built once, when the activity starts: controls shown or hidden by code afterwards (the lifted-bionic session shows the virtual gamepad
     *  three seconds after the start) left it on "disabled" while the pad was on screen, and choosing "disabled" again did nothing (no change, no event). It now follows the
     *  controls; the selection change this makes is not the user's and is not applied again (nor saved as the choice). */
    private Spinner sidebarProfileSpinner;
    private int sidebarSyncedPosition = -2;
    private void syncSidebarInputControls() {
        if (sidebarProfileSpinner == null || inputControlsManager == null || inputControlsView == null) return;
        ControlsProfile current = inputControlsView.getProfile();
        ArrayList<ControlsProfile> profiles = inputControlsManager.getProfiles(true);
        int position = 0;
        if (current != null) for (int i = 0; i < profiles.size(); i++) if (profiles.get(i).id == current.id) position = i + 1;
        if (sidebarProfileSpinner.getSelectedItemPosition() == position) return;
        sidebarSyncedPosition = position;
        sidebarProfileSpinner.setSelection(position, false);
    }

    private void hideInputControls() {
        if (timeoutHandler != null && hideControlsRunnable != null) {
            timeoutHandler.removeCallbacks(hideControlsRunnable);
        }

        inputControlsView.setShowTouchscreenControls(true);
        inputControlsView.setVisibility(View.GONE);
        inputControlsView.setProfile(null);

        touchpadView.setSensitivity(globalCursorSpeed);
        touchpadView.setPointerButtonLeftEnabled(true);
        touchpadView.setPointerButtonRightEnabled(true);

        inputControlsView.invalidate();
        winHandler.sendGamepadState();
        syncSidebarInputControls();
    }

    private String getSelectedOpenGLDriver() {
        return "freedreno".equalsIgnoreCase(graphicsDriver) ? "freedreno" : "zink";
    }

    private void extractOpenGLDriver(File rootDir) {
        String selectedDriver = getSelectedOpenGLDriver();
        String installedDriver = container.getExtra("installedOpenGLDriver", "");

        if (!firstTimeBoot && selectedDriver.equals(installedDriver))
            return;

        Log.d("XServerDisplayActivity", "Installing OpenGL driver " + selectedDriver
                + " (installed: '" + installedDriver + "')");

        boolean extracted = TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, this,
                "graphics_driver/opengl_" + selectedDriver + ".tzst", rootDir);
        if (!extracted) {
            Log.e("XServerDisplayActivity", "Failed to extract OpenGL driver " + selectedDriver);
            return;
        }

        container.putExtra("installedOpenGLDriver", selectedDriver);
        container.saveData();
    }

    private boolean isMesaGlVersionOverrideManual() {
        if (shortcut != null) {
            String shortcutEnvironment = shortcut.getExtra("envVars", "");
            EnvVars shortcutEnvVars = new EnvVars(shortcutEnvironment);
            if (shortcutEnvVars.has("MESA_GL_VERSION_OVERRIDE")) {
                return !"1".equals(shortcut.getExtra("autoMesaGlVersionOverride", "0"));
            }
        }

        if (container == null) return false;
        EnvVars containerEnvVars = new EnvVars(container.getEnvVars());
        return containerEnvVars.has("MESA_GL_VERSION_OVERRIDE")
                && !"1".equals(container.getExtra("autoMesaGlVersionOverride", "0"));
    }

    private void applyOpenGLDriverEnvVars() {
        boolean freedreno = "freedreno".equals(getSelectedOpenGLDriver());

        envVars.put("GALLIUM_DRIVER", freedreno ? "freedreno" : "zink");
        envVars.put("MESA_LOADER_DRIVER_OVERRIDE", freedreno ? "kgsl" : "zink");

        if (freedreno) {
            if (!envVars.has("MESA_GL_VERSION_OVERRIDE")) envVars.put("MESA_GL_VERSION_OVERRIDE", "3.3");
            envVars.remove("ZINK_DESCRIPTORS");
            envVars.remove("ZINK_DEBUG");
            envVars.remove("ZINK_INLINE_UNIFORMS");
            if (!envVars.has("FD_MESA_DEBUG")) envVars.put("FD_MESA_DEBUG", "hiprio");
            if (!envVars.has("vblank_mode")) envVars.put("vblank_mode", "0");
        } else {
            if (!isMesaGlVersionOverrideManual()
                    && "3.3".equals(envVars.get("MESA_GL_VERSION_OVERRIDE"))) {
                envVars.remove("MESA_GL_VERSION_OVERRIDE");
            }
            if (!envVars.has("ZINK_DESCRIPTORS")) envVars.put("ZINK_DESCRIPTORS", "lazy");
            if (!envVars.has("ZINK_DEBUG")) envVars.put("ZINK_DEBUG", "compact");
        }
    }

    private void extractGraphicsDriverFiles() {
        String adrenoToolsDriverId = graphicsDriverConfig.get("version");
        // Turnip builds are for Adreno only: a GPU without one runs on the system driver.
        if (com.winlator.cmod.core.GpuDriverType.forDevice(this) == com.winlator.cmod.core.GpuDriverType.SYSTEM) {
            adrenoToolsDriverId = "System";
            graphicsDriverConfig.put("version", adrenoToolsDriverId);
        }
        // "auto": the AdrenoTools driver the renderer catalog maps to this device's GPU (System when none is mapped), so one
        // container config suits every phone.
        if (com.winlator.cmod.contents.RendererDriverCatalog.AUTO.equalsIgnoreCase(adrenoToolsDriverId)) {
            String resolved = com.winlator.cmod.contents.RendererDriverCatalog.resolve(getApplicationContext(),
                    com.winlator.cmod.contents.RendererDriverCatalog.AUTO, false, preloaderDialog::setStatusText);
            adrenoToolsDriverId = "system".equalsIgnoreCase(resolved) ? "System" : resolved;
            graphicsDriverConfig.put("version", adrenoToolsDriverId);
            Log.i("GraphicsDriverExtraction", "requested=auto selected=" + adrenoToolsDriverId);
        }

        Log.d("GraphicsDriverExtraction", "Adrenotools DriverID: " + adrenoToolsDriverId);

        File rootDir = imageFs.getRootDir();

        if (dxwrapper.contains("dxvk")) {
            DXVKConfigDialog.setEnvVars(this, dxwrapperConfig, envVars);
            String version = dxwrapperConfig.get("version");
            if (version.equals("1.11.1-sarek")) {
                Log.d("GraphicsDriverExtraction", "Disabling Wrapper PATCH_OPCONSTCOMP SPIR-V pass");
                envVars.put("WRAPPER_NO_PATCH_OPCONSTCOMP", "1");
            }
        } else {
            WineD3DConfigDialog.setEnvVars(this, dxwrapperConfig, envVars);
        }

        boolean useDRI3 = preferences.getBoolean("use_dri3", true);
        if (!useDRI3) {
            envVars.put("MESA_VK_WSI_DEBUG", "sw");
        }

        envVars.put("VK_ICD_FILENAMES", imageFs.getShareDir() + "/vulkan/icd.d/wrapper_icd.aarch64.json");

        File graphicsRuntimeMarker = new File(rootDir,
                "usr/lib/.winlator-graphics-runtime-c7474f7e-25b50a11-v2");
        if (firstTimeBoot || !graphicsRuntimeMarker.isFile()) {
            Log.d("XServerDisplayActivity", "Installing paired Pipetto wrapper and common graphics runtime");
            TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, this, "graphics_driver/wrapper" + ".tzst",
                    rootDir);
            TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, this, "layers" + ".tzst", rootDir);
            TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, this, "graphics_driver/extra_libs" + ".tzst",
                    rootDir);
            FileUtils.writeString(graphicsRuntimeMarker,
                    "wrapper=c7474f7e;extra_libs=25b50a11;layers=9d57736d;opengl=split-v1");
        }

        extractOpenGLDriver(rootDir);

        if (!"System".equals(adrenoToolsDriverId)) {
            AdrenotoolsManager adrenotoolsManager = new AdrenotoolsManager(this);
            adrenotoolsManager.setDriverById(envVars, imageFs, adrenoToolsDriverId);
        }

        String vulkanVersion = graphicsDriverConfig.get("vulkanVersion");
        // Guard the patch lookup: an unavailable driver id makes getVulkanVersion() return a
        // non-x.y.z string, and a bare [2] would crash the whole activity.
        String[] vulkanVersionParts = GPUInformation.getVulkanVersion(adrenoToolsDriverId, this).split("\\.");
        String vulkanVersionPatch = vulkanVersionParts.length > 2 ? vulkanVersionParts[2] : "0";
        vulkanVersion = vulkanVersion + "." + vulkanVersionPatch;
        envVars.put("WRAPPER_VK_VERSION", vulkanVersion);

        String blacklistedExtensions = graphicsDriverConfig.get("blacklistedExtensions");
        envVars.put("WRAPPER_EXTENSION_BLACKLIST", blacklistedExtensions);

        String gpuName = graphicsDriverConfig.get("gpuName");
        String dxvkVersion = dxwrapperConfig.get("version");
        if (!gpuName.equals("Device") && !dxvkVersion.equals("1.11.1-sarek")) {
            envVars.put("WRAPPER_DEVICE_NAME", gpuName);
            envVars.put("WRAPPER_DEVICE_ID", WineD3DConfigDialog.getDeviceIdFromGPUName(this, gpuName));
            envVars.put("WRAPPER_VENDOR_ID", WineD3DConfigDialog.getVendorIdFromGPUName(this, gpuName));
        }

        String maxDeviceMemory = graphicsDriverConfig.get("maxDeviceMemory");
        if (maxDeviceMemory != null && Integer.parseInt(maxDeviceMemory) > 0)
            envVars.put("WRAPPER_VMEM_MAX_SIZE", maxDeviceMemory);

        String presentMode = graphicsDriverConfig.get("presentMode");
        if (presentMode.contains("immediate")) {
            envVars.put("WRAPPER_MAX_IMAGE_COUNT", "1");
        }
        envVars.put("MESA_VK_WSI_PRESENT_MODE", presentMode);

        String resourceType = graphicsDriverConfig.get("resourceType");
        envVars.put("WRAPPER_RESOURCE_TYPE", resourceType);

        String syncFrame = graphicsDriverConfig.get("syncFrame");
        if (syncFrame.equals("1"))
            envVars.put("MESA_VK_WSI_DEBUG", "forcesync");

        String disablePresentWait = graphicsDriverConfig.get("disablePresentWait");
        envVars.put("WRAPPER_DISABLE_PRESENT_WAIT", disablePresentWait);

        String bcnEmulation = graphicsDriverConfig.get("bcnEmulation");
        String bcnEmulationType = graphicsDriverConfig.get("bcnEmulationType");

        switch (bcnEmulation) {
            case "auto" -> {
                if (bcnEmulationType.equals("compute") && GPUInformation.getVendorID(null, null) != 0x5143) {
                    envVars.put("ENABLE_BCN_COMPUTE", "1");
                    envVars.put("BCN_COMPUTE_AUTO", "1");
                }
                envVars.put("WRAPPER_EMULATE_BCN", "3");
            }
            case "full" -> {
                if (bcnEmulationType.equals("compute") && GPUInformation.getVendorID(null, null) != 0x5143) {
                    envVars.put("ENABLE_BCN_COMPUTE", "1");
                    envVars.put("BCN_COMPUTE_AUTO", "0");
                }
                envVars.put("WRAPPER_EMULATE_BCN", "2");
            }
            case "none" -> envVars.put("WRAPPER_EMULATE_BCN", "0");
            default -> envVars.put("WRAPPER_EMULATE_BCN", "1");
        }

        String bcnEmulationCache = graphicsDriverConfig.get("bcnEmulationCache");
        envVars.put("WRAPPER_USE_BCN_CACHE", bcnEmulationCache);

        if (xServer.getSurfaceFormat() == Drawable.HAL_PIXEL_FORMAT_RGBA_8888) {
            envVars.put("WRAPPER_SURFACE_FORMAT", "rgba8");
        }

        if (!vkbasaltConfig.isEmpty()) {
            envVars.put("ENABLE_VKBASALT", "1");
            envVars.put("VKBASALT_CONFIG", vkbasaltConfig);
        }
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        return super.dispatchTouchEvent(event);
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent event) {
        if (isPaused) return true;
        boolean handledByWinHandler = false;
        boolean handledByTouchpadView = false;

        if (winHandler != null) {
            handledByWinHandler = winHandler.onGenericMotionEvent(event);
            if (handledByWinHandler) {

            }
        }

        if (touchpadView != null) {
            handledByTouchpadView = touchpadView.onExternalMouseEvent(event);
            if (handledByTouchpadView) {

            }
        }

        boolean handledBySuper = super.dispatchGenericMotionEvent(event);
        if (!handledBySuper) {

        }

        return handledByWinHandler || handledByTouchpadView || handledBySuper;
    }

    private static final int RECAPTURE_DELAY_MS = 10000;

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (isPaused && event.getKeyCode() != KeyEvent.KEYCODE_BACK) {
            int key = event.getKeyCode();
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0 && (key == KeyEvent.KEYCODE_BUTTON_START
                    || key == KeyEvent.KEYCODE_BUTTON_A || key == KeyEvent.KEYCODE_ENTER || key == KeyEvent.KEYCODE_SPACE))
                setEmulationPaused(false);
            return true;
        }

        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            if (event.getKeyCode() == KeyEvent.KEYCODE_BUTTON_MODE || event.getKeyCode() == KeyEvent.KEYCODE_HOME
                    || event.getKeyCode() == KeyEvent.KEYCODE_BUTTON_SELECT) {
                boolean handled = inputControlsView.onKeyEvent(event)
                        || (winHandler != null && winHandler.onKeyEvent(event))
                                && (xServer != null && xServer.keyboard.onKeyEvent(event));
                return true;
            }
        }

        return (!inputControlsView.onKeyEvent(event) && !winHandler.onKeyEvent(event)
                && xServer.keyboard.onKeyEvent(event)) ||
                (!ExternalController.isGameController(event.getDevice()) && super.dispatchKeyEvent(event));
    }

    public InputControlsView getInputControlsView() {
        return inputControlsView;
    }

    private static final String TAG = "DXWrapperExtraction";

    private void extractDXWrapperFiles(String dxwrapper) {
        final String[] dlls = { "d3d10.dll", "d3d10_1.dll", "d3d10core.dll", "d3d11.dll", "d3d12.dll", "d3d12core.dll",
                "d3d8.dll", "d3d9.dll", "dxgi.dll", "ddraw.dll", "d3dimm.dll" };

        File rootDir = imageFs.getRootDir();
        File windowsDir = new File(rootDir, ImageFs.WINEPREFIX + "/drive_c/windows");

        if (dxwrapper.contains("dxvk")) {
            Log.d(TAG, "Extracting DXVK wrapper files, version: " + dxwrapper);

            String dxvkWrapper = dxwrapper.split(";")[0];
            String vkd3dWrapper = dxwrapper.split(";")[1];
            String ddrawrapper = dxwrapper.split(";")[2];

            ContentProfile dxvkProfile = contentsManager.getProfileByEntryName(dxvkWrapper);
            if (dxvkProfile != null) {
                Log.d(TAG, "Applying user-defined DXVK content profile: " + dxvkWrapper);
                contentsManager.applyContent(dxvkProfile);
            } else {
                Log.d(TAG, "Extracting fallback DXVK .tzst archive: " + dxvkWrapper);
                TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, this, "dxwrapper/" + dxvkWrapper + ".tzst",
                        windowsDir, onExtractFileListener);

                if (compareVersion(dxvkWrapper, "2.4") < 0) {
                    Log.d(TAG, "Extracting d8vk as part of DXVK version " + dxvkWrapper);
                    TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, this,
                            "dxwrapper/d8vk-" + DefaultVersion.D8VK + ".tzst", windowsDir, onExtractFileListener);
                }
            }

            if (vkd3dWrapper.contains("None")) {
                Log.d(TAG, "No VKD3D has been selected, restoring original d3d12");
                restoreOriginalDllFiles(new String[] { "d3d12.dll", "d3d12core.dll" });
            } else {
                ContentProfile vkd3dProfile = contentsManager.getProfileByEntryName(vkd3dWrapper);
                if (vkd3dProfile != null) {
                    Log.d(TAG, "Applying user-defined VKD3D content profile: " + vkd3dWrapper);
                    contentsManager.applyContent(vkd3dProfile);
                } else {
                    Log.d(TAG, "Extracting fallback VKD3D .tzst archive: " + vkd3dWrapper);
                    TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, this,
                            "dxwrapper/" + vkd3dWrapper + ".tzst", windowsDir, onExtractFileListener);
                }
            }

            Log.d(TAG, "Extracting nglide wrapper");
            TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, this, "ddrawrapper/nglide.tzst", windowsDir,
                    onExtractFileListener);

            if (ddrawrapper.contains("None")) {
                Log.d(TAG, "No DDRaw wrapper has been selected, restoring original ddraw files");
                restoreOriginalDllFiles(new String[] { "ddraw.dll", "d3dimm.dll" });
            } else {
                if (ddrawrapper.equals("cnc-ddraw"))
                    envVars.put("CNC_DDRAW_CONFIG_FILE", "C:\\windows\\syswow64\\ddraw.ini");

                Log.d(TAG, "Extracting ddrawrapper " + ddrawrapper);
                TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, this, "ddrawrapper/" + ddrawrapper + ".tzst",
                        windowsDir, onExtractFileListener);
            }

            Log.d(TAG, "Finished extraction of DXVK wrapper files, version: " + dxwrapper);
        } else if (dxwrapper.contains("wined3d")) {
            Log.d(TAG, "Restoring original DLL files for wined3d.");
            restoreOriginalDllFiles(dlls);
        }
    }

    private static int compareVersion(String varA, String varB) {
        int[] a = parseSemverLoose(varA);
        int[] b = parseSemverLoose(varB);

        if (a[0] != b[0])
            return a[0] - b[0];
        if (a[1] != b[1])
            return a[1] - b[1];
        return a[2] - b[2];
    }

    private static final Pattern SEMVER_LOOSE = Pattern.compile("(\\d+)\\.(\\d+)(?:\\.(\\d+))?");

    private static int[] parseSemverLoose(String s) {
        if (s == null)
            return new int[] { 0, 0, 0 };

        Matcher m = SEMVER_LOOSE.matcher(s);

        String g1 = null, g2 = null, g3 = null;
        while (m.find()) {
            g1 = m.group(1);
            g2 = m.group(2);
            g3 = m.group(3);
        }

        if (g1 == null || g2 == null) {
            return new int[] { 0, 0, 0 };
        }

        int major = safeParseInt(g1);
        int minor = safeParseInt(g2);
        int patch = safeParseInt(g3);
        return new int[] { major, minor, patch };
    }

    private static int safeParseInt(String s) {
        if (s == null || s.isEmpty())
            return 0;
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private void extractWinComponentFiles() {
        Log.d("XServerDisplayActivity", "Extracting WinComponents");
        File rootDir = imageFs.getRootDir();
        File windowsDir = new File(rootDir, ImageFs.WINEPREFIX + "/drive_c/windows");
        File systemRegFile = new File(rootDir, ImageFs.WINEPREFIX + "/system.reg");

        try {
            JSONObject wincomponentsJSONObject = new JSONObject(
                    FileUtils.readString(this, "wincomponents/wincomponents.json"));
            ArrayList<String> dlls = new ArrayList<>();
            String wincomponents = shortcut != null ? shortcut.getExtra("wincomponents", container.getWinComponents())
                    : container.getWinComponents();

            Iterator<String[]> oldWinComponentsIter = new KeyValueSet(
                    container.getExtra("wincomponents", Container.FALLBACK_WINCOMPONENTS)).iterator();

            for (String[] wincomponent : new KeyValueSet(wincomponents)) {
                if (wincomponent[1].equals(oldWinComponentsIter.next()[1]) && !firstTimeBoot)
                    continue;
                String identifier = wincomponent[0];
                boolean useNative = wincomponent[1].equals("1");

                if (useNative) {
                    TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, this,
                            "wincomponents/" + identifier + ".tzst", windowsDir, onExtractFileListener);
                } else {
                    JSONArray dlnames = wincomponentsJSONObject.getJSONArray(identifier);
                    for (int i = 0; i < dlnames.length(); i++) {
                        String dlname = dlnames.getString(i);
                        dlls.add(!dlname.endsWith(".exe") ? dlname + ".dll" : dlname);
                    }
                }
                Log.d("XServerDisplayActivity",
                        "Setting wincomponent " + identifier + " to " + String.valueOf(useNative));
                WineUtils.overrideWinComponentDlls(this, container, identifier, useNative);
                WineUtils.setWinComponentRegistryKeys(systemRegFile, identifier, useNative, this);
            }

            if (!dlls.isEmpty())
                restoreOriginalDllFiles(dlls.toArray(new String[0]));
        } catch (JSONException e) {
        }
    }

    private void restoreOriginalDllFiles(final String... dlls) {
        File rootDir = imageFs.getRootDir();
        File windowsDir = new File(rootDir, ImageFs.WINEPREFIX + "/drive_c/windows");
        File system32dlls = null;
        File syswow64dlls = null;

        if (wineInfo.isArm64EC() || (windowsLaunchPlan != null && windowsLaunchPlan.nativeArm64))
            system32dlls = new File(imageFs.getWinePath() + "/lib/wine/aarch64-windows");
        else
            system32dlls = new File(imageFs.getWinePath() + "/lib/wine/x86_64-windows");

        syswow64dlls = new File(imageFs.getWinePath() + "/lib/wine/i386-windows");

        for (String dll : dlls) {
            File srcFile = new File(system32dlls, dll);
            File dstFile = new File(windowsDir, "system32/" + dll);
            FileUtils.copy(srcFile, dstFile);
            srcFile = new File(syswow64dlls, dll);
            dstFile = new File(windowsDir, "syswow64/" + dll);
            FileUtils.copy(srcFile, dstFile);
        }
    }

    /** Profile launch options, including userdata, for a Windows shortcut. The shortcut's own arguments win. */
    private void appendWindowsProfileArguments(List<String> args) {
        if (container == null || container.isLinux() || shortcut == null) return;
        GameProfiles.Effective profile = GameProfiles.resolve(this, container, shortcut);
        if (profile == null) return;
        for (String arg : profile.programArgs()) if (!args.contains(arg)) args.add(arg);
        if (profile.userData == null) return;
        try {
            args.addAll(WindowsProfileLaunch.userDataArguments(imageFs, container, args, profile.profile.id, profile.rootHost,
                    profile.userData.arg, profile.userData.links));
        } catch (IOException e) {
            Log.w("WindowsProfileLaunch", "Profile user data was not applied; the game keeps its default user folder", e);
        }
    }

    private String windowsProfileArgumentSuffix(String existing) {
        List<String> args = WindowsLaunchPlan.parseArguments(existing);
        int before = args.size();
        appendWindowsProfileArguments(args);
        if (args.size() == before) return "";
        return " " + WindowsLaunchPlan.serializeArguments(args.subList(before, args.size()));
    }

    private String getWineStartCommand() {

        EnvVars envVars = getOverrideEnvVars();

        String args = "";

        if (shortcut != null) {
            String execArgs = shortcut.getExtra("execArgs");
            execArgs = !execArgs.isEmpty() ? " " + execArgs : "";

            if (container != null && !container.isLinux()) execArgs += windowsProfileArgumentSuffix(execArgs);
            if (shortcut.path.endsWith(".lnk")) {
                args += "\"" + shortcut.path + "\"" + execArgs;
            } else {
                String fullPath = shortcut.path.replace("\"", "");
                String exeDir;
                String filename;

                if (fullPath.contains("\\")) {
                    int lastSlash = fullPath.lastIndexOf("\\");
                    if (lastSlash != -1) {
                        exeDir = fullPath.substring(0, lastSlash);
                        filename = fullPath.substring(lastSlash + 1);
                    } else {
                        exeDir = "D:\\";
                        filename = fullPath;
                    }
                } else {
                    exeDir = FileUtils.getDirname(fullPath);
                    filename = FileUtils.getName(fullPath);
                }

                int dotIndex = filename.lastIndexOf(".");
                int spaceIndex = (dotIndex != -1) ? filename.indexOf(" ", dotIndex) : -1;

                if (spaceIndex != -1) {
                    execArgs = filename.substring(spaceIndex + 1) + execArgs;
                    filename = filename.substring(0, spaceIndex);
                }

                args += "/dir " + StringUtils.escapeDOSPath(exeDir) + " \"" + filename + "\"" + execArgs;
            }
        } else {

            if (envVars.has("EXTRA_EXEC_ARGS")) {
                args += " " + envVars.get("EXTRA_EXEC_ARGS");
                envVars.remove("EXTRA_EXEC_ARGS");
            } else {
                args += "\"wfm.exe\"";
            }
        }

        String command = "winhandler.exe " + args;

        return command;
    }

    private String getExecutable() {
        String filename = "wfm.exe";
        if (shortcut != null && shortcut.path != null) {
            String cleanPath = shortcut.path.replace("\"", "");
            int lastSlash = cleanPath.lastIndexOf('/');
            int lastBackslash = cleanPath.lastIndexOf('\\');
            int lastSeparator = Math.max(lastSlash, lastBackslash);
            if (lastSeparator != -1) {
                filename = cleanPath.substring(lastSeparator + 1);
            } else {
                filename = cleanPath;
            }
        }
        return filename;
    }

    public XServer getXServer() {
        return xServer;
    }

    public WinHandler getWinHandler() {
        return winHandler;
    }

    public XServerRendererView getXServerView() {
        return xServerView;
    }

    public Container getContainer() {
        return container;
    }

    public void setDXWrapper(String dxwrapper) {
        this.dxwrapper = dxwrapper;
    }

    public EnvVars getOverrideEnvVars() {
        if (overrideEnvVars == null) {
            overrideEnvVars = new EnvVars();
        }
        return overrideEnvVars;
    }

    private void changeWineAudioDriver() {
        if (!audioDriver.equals(container.getExtra("audioDriver"))) {
            File rootDir = imageFs.getRootDir();
            File userRegFile = new File(rootDir, ImageFs.WINEPREFIX + "/user.reg");
            try (WineRegistryEditor registryEditor = new WineRegistryEditor(userRegFile)) {
                if (audioDriver.equals("alsa")) {
                    registryEditor.setStringValue("Software\\Wine\\Drivers", "Audio", "alsa");
                } else if (audioDriver.equals("pulseaudio") || audioDriver.equals("pulse-audio-gn")) {
                    registryEditor.setStringValue("Software\\Wine\\Drivers", "Audio", "pulse");
                }
            }
            container.putExtra("audioDriver", audioDriver);
            container.saveData();
        }
    }


    private void applyGameRefreshRateUnlock() {
        final String x11DriverKey = "Software\\Wine\\X11 Driver";
        final boolean xrandrCapable = isSelectedWineXrandrCapable();
        File userRegFile = new File(imageFs.getRootDir(), ImageFs.WINEPREFIX + "/user.reg");

        try (WineRegistryEditor registryEditor = new WineRegistryEditor(userRegFile)) {
            if (xrandrCapable) {
                registryEditor.setStringValue(x11DriverKey, "EmulateModelist", "Y");
                registryEditor.setStringValue(x11DriverKey, "EmulateModeset", "Y");
            } else {
                registryEditor.removeValue(x11DriverKey, "EmulateModelist");
                registryEditor.removeValue(x11DriverKey, "EmulateModeset");
            }
        }

        Log.d("XServerDisplayActivity", "RandR Wine mode emulation: "
                + (xrandrCapable ? "disabled" : "unchanged (layer has no XRandR)"));
    }

    private boolean isSelectedWineXrandrCapable() {
        if (wineInfo == null || wineInfo.path == null || wineInfo.path.isEmpty()) return false;

        String cacheKey = wineInfo.identifier() + "@" + wineInfo.path;
        synchronized (WINE_XRANDR_SUPPORT_CACHE) {
            Boolean cached = WINE_XRANDR_SUPPORT_CACHE.get(cacheKey);
            if (cached != null) return cached;
        }

        File winex11 = new File(wineInfo.path, "lib/wine/aarch64-unix/winex11.so");
        if (!winex11.isFile()) {
            winex11 = new File(wineInfo.path, "lib/wine/x86_64-unix/winex11.so");
        }

        boolean capable = winex11.isFile()
                && fileContainsAny(winex11, "libXrandr.so", "RRQueryVersion")
                && !fileContainsAny(winex11, "XRandR support not compiled in.");

        synchronized (WINE_XRANDR_SUPPORT_CACHE) {
            WINE_XRANDR_SUPPORT_CACHE.put(cacheKey, capable);
        }
        return capable;
    }

    private static boolean fileContainsAny(File file, String... markers) {
        byte[][] needles = new byte[markers.length][];
        int maxNeedle = 0;
        for (int i = 0; i < markers.length; i++) {
            needles[i] = markers[i].getBytes(StandardCharsets.US_ASCII);
            maxNeedle = Math.max(maxNeedle, needles[i].length);
        }

        final int chunkSize = 64 * 1024;
        byte[] buffer = new byte[chunkSize + maxNeedle];
        try (FileInputStream input = new FileInputStream(file)) {
            int carry = 0;
            int read;
            while ((read = input.read(buffer, carry, chunkSize)) != -1) {
                int length = carry + read;
                for (byte[] needle : needles) {
                    if (indexOfBytes(buffer, length, needle) >= 0) return true;
                }

                carry = Math.min(length, maxNeedle - 1);
                System.arraycopy(buffer, length - carry, buffer, 0, carry);
            }
        } catch (IOException e) {
            return false;
        }
        return false;
    }

    private static int indexOfBytes(byte[] haystack, int haystackLength, byte[] needle) {
        if (needle.length == 0 || needle.length > haystackLength) return -1;

        outer:
        for (int i = 0; i <= haystackLength - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) continue outer;
            }
            return i;
        }
        return -1;
    }

    private void applyGeneralPatches(Container container) {
        File rootDir = imageFs.getRootDir();
        TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, this, "container_pattern_common.tzst", rootDir);
        WineUtils.applySystemTweaks(this, wineInfo);
        container.putExtra("graphicsDriver", null);
        container.putExtra("desktopTheme", null);
    }

    public void setRefreshRate(float refreshRate) {
        this.refreshRate = refreshRate;
        if (xServerView instanceof VulkanXServerView)
            ((VulkanXServerView) xServerView).setDisplayRefreshHz(Math.round(refreshRate));
    }

    public float getRefreshRate() {
        return refreshRate;
    }

    public boolean isShowFPS() {
        if (container == null) return false;
        String hudMode = linuxSession ? linuxSetting(HudFeature.EXTRA_MODE) : container.getExtra(HudFeature.EXTRA_MODE);
        return HudInputFeatures.hudEnabled(hudMode, container.isShowFPS());
    }

    public void updateFrameRating(Window window) {
        if (window == null || frameRatingWindowId != window.id) return;
        if (modernHud != null) modernHud.onFrame();
    }

    private void assignTaskAffinity(Window window) {
        if (taskAffinityMask == 0 || taskAffinityMaskWoW64 == 0)
            return;
        int processId = window.getProcessId();
        String className = window.getClassName();
        int processAffinity = window.isWoW64() ? taskAffinityMaskWoW64 : taskAffinityMask;

        if (processId > 0) {
            winHandler.setProcessAffinity(processId, processAffinity);
        } else if (!className.isEmpty()) {
            winHandler.setProcessAffinity(window.getClassName(), processAffinity);
        }
    }

    private void changeFrameRatingVisibility(Window window, Property property) {

        String propName = (property != null) ? property.nameAsString() : null;

        if (property != null) {
            if (activeRendererWindowId == -1 && propName.contains("_MESA_DRV")) {
                activeRendererWindowId = window.id;
                if (xServerView != null) xServerView.setSessionWindowId(window.id);
                GameSessionRecorder.onRenderer();
            }

            if (propName.contains("_MESA_DRV_ENGINE_NAME")
                    && (activeRendererWindowId == -1 || window.id == activeRendererWindowId)) {
                lastRendererName = property.toString();
            }
        } else if (activeRendererWindowId != -1 && window.id == activeRendererWindowId) {

            activeRendererWindowId = -1;
            lastRendererName = null;
            if (xServerView != null) xServerView.setSessionWindowId(-1);
        }

        if (modernHud == null) return;

        if (property != null) {
            if (frameRatingWindowId == -1 && propName.contains("_MESA_DRV")) {
                frameRatingWindowId = window.id;
                if (xServerView != null) xServerView.setFpsWindowId(window.id);
                Log.d("XServerDisplayActivity", "Showing hud for Window " + window.getName());
                if (modernHud != null) {
                    final String nameToPass = lastRendererName;
                    runOnUiThread(() -> modernHud.onRendererDetected(nameToPass));
                }
            }

            if (propName.contains("_MESA_DRV_ENGINE_NAME") && window.id == frameRatingWindowId) {
                String rendererName = property.toString();
                if (modernHud != null) runOnUiThread(() -> modernHud.setRenderer(rendererName));
            }
            if (propName.contains("_MESA_DRV_GPU_NAME") && window.id == frameRatingWindowId) {
                String gpuName = property.toString();
                if (modernHud != null) runOnUiThread(() -> modernHud.setGpuName(gpuName));
            }
        } else if (frameRatingWindowId != -1 && window.id == frameRatingWindowId) {

            frameRatingWindowId = -1;
            if (xServerView != null) xServerView.setFpsWindowId(-1);
            Log.d("XServerDisplayActivity", "Hiding hud for Window " + window.getName());
            if (modernHud != null) runOnUiThread(() -> modernHud.onRendererGone());
        }
    }

    public String getScreenEffectProfile() {
        return screenEffectProfile;
    }

    public void setScreenEffectProfile(String screenEffectProfile) {
        this.screenEffectProfile = screenEffectProfile;
    }

}
