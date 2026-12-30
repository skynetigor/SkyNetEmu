package com.skynetemu.app.session

import android.app.Activity
import android.content.Intent
import android.content.SharedPreferences
import android.os.Handler
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.skynetemu.app.features.OverlayGamepadInput
import com.winlator.cmod.MainActivity
import com.winlator.cmod.R
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.contentdialog.ContentDialog
import com.winlator.cmod.gameprofile.GameControls
import com.winlator.cmod.gameprofile.GameProfiles
import com.winlator.cmod.inputcontrols.ControlsProfile
import com.winlator.cmod.inputcontrols.InputControlsManager
import com.winlator.cmod.widget.InputControlsView
import com.winlator.cmod.widget.SeekBar
import com.winlator.cmod.widget.TouchpadView
import com.winlator.cmod.winhandler.WinHandler

/** What [SidebarInputPresenter] reads from the activity. Values are read when needed: the activity creates the views during onCreate. */
interface SidebarInputHost {
    val activity: Activity
    val inputControlsView: InputControlsView?
    val inputControlsManager: InputControlsManager?
    val touchpadView: TouchpadView?
    val winHandler: WinHandler?
    val preferences: SharedPreferences
    val timeoutHandler: Handler
    val hideControlsRunnable: Runnable?
    val globalCursorSpeed: Float
    val isDarkMode: Boolean
    /** Live reads (not copied at wire time): the game the session was started from, and its container. */
    val shortcut: Shortcut?
    val container: Container?

    /**
     * Starts the input-controls editor (MainActivity) for a result. The activity owns the result launcher: it has to be registered
     * before the activity is STARTED, so it stays a field of the activity; its result calls [SidebarInputPresenter.onControlsEditorResult].
     */
    fun launchControlsEditor(intent: Intent)
}

/**
 * The input controls of the sidebar (profile spinner, touchscreen controls switch, timeout and haptics, opacity, the editor
 * button), the on-screen controls' show/hide and their auto-hide timeout, and the input-controls dialog. Moved out of
 * XServerDisplayActivity as it was.
 */
class SidebarInputPresenter(private val host: SidebarInputHost) {

    companion object {
        const val DISABLE_TOUCHSCREEN_AUTO_HIDE = true
        /** A shortcut or game profile extra: the name of the on-screen controls profile the game is played with. */
        const val EXTRA_CONTROLS_PROFILE = "inputControlsProfile"
    }

    private val activity get() = host.activity
    private val preferences get() = host.preferences
    private val timeoutHandler get() = host.timeoutHandler
    private val hideControlsRunnable get() = host.hideControlsRunnable

    /**
     * The per-game choice for the touchscreen controls: the shortcut's extra when the session was started from one, otherwise the
     * container's. Null when the user never toggled the switch for this game (then nothing here changes today's behaviour).
     */
    private fun storedShowControls(): Boolean? {
        val shortcut = host.shortcut
        val value = if (shortcut != null) shortcut.getExtra(OverlayGamepadInput.EXTRA_SHOW_CONTROLS, "")
        else host.container?.getExtra(OverlayGamepadInput.EXTRA_SHOW_CONTROLS, "") ?: ""
        return when (value) { "1" -> true; "0" -> false; else -> null }
    }

    private fun storeShowControls(show: Boolean) {
        val value = if (show) "1" else "0"
        val shortcut = host.shortcut
        if (shortcut != null) {
            shortcut.putExtra(OverlayGamepadInput.EXTRA_SHOW_CONTROLS, value)
            shortcut.saveData()
        } else host.container?.let {
            it.putExtra(OverlayGamepadInput.EXTRA_SHOW_CONTROLS, value)
            it.saveData()
        }
    }

    /** Puts the stored per-game visibility on the view; does nothing for a game without a stored choice. Called at launch after each code path that sets the flag. */
    fun restoreStoredShowControls() {
        val stored = storedShowControls() ?: return
        host.inputControlsView?.isShowTouchscreenControls = stored
    }

    /** What to do when the controls editor returns OK; set when the editor is started. */
    private var editInputControlsCallback: Runnable? = null

    /**
     * The left flyout's profile list is built once, when the activity starts: controls shown or hidden by code afterwards (the lifted-bionic session shows the virtual gamepad
     * three seconds after the start) left it on "disabled" while the pad was on screen, and choosing "disabled" again did nothing (no change, no event). It now follows the
     * controls; the selection change this makes is not the user's and is not applied again (nor saved as the choice).
     */
    private var sidebarProfileSpinner: Spinner? = null
    private var sidebarSyncedPosition = -2
    private var hasGameControls = false
    private var gameControlsDisabled = false

    /** The controls editor returned (from the activity's result launcher, or its onActivityResult): runs the pending refresh once. */
    fun onControlsEditorResult() {
        val callback = editInputControlsCallback
        if (callback != null) {
            callback.run()
            editInputControlsCallback = null
        }
    }

    fun setupSidebarControls() {
        val inputControlsView = host.inputControlsView
        val inputControlsManager = host.inputControlsManager
        if (inputControlsView == null || inputControlsManager == null) return

        gameControlsProfile()
        val spInputControlsProfile = activity.findViewById<Spinner?>(R.id.SPInputControlsProfile)
        val swShowTouchscreenControls = activity.findViewById<Switch?>(R.id.SWShowTouchscreenControls)
        val swEnableTimeout = activity.findViewById<Switch?>(R.id.SWEnableTouchscreenTimeout)
        val swEnableHaptics = activity.findViewById<Switch?>(R.id.SWEnableTouchscreenHaptics)
        val btInputControlsSettings = activity.findViewById<View?>(R.id.BTInputControlsSettings)
        val sbControlsOpacity = activity.findViewById<SeekBar?>(R.id.SBControlsOpacity)

        if (spInputControlsProfile == null) return

        val loadProfileSpinner = Runnable {
            val profiles = inputControlsManager.getProfiles(true)
            val profileItems = ArrayList<String>()
            var selectedPosition = 0
            profileItems.add("-- " + activity.getString(R.string.disabled) + " --")
            for (i in profiles.indices) {
                val profile = profiles[i]
                if (inputControlsView.profile != null && profile.id == inputControlsView.profile.id)
                    selectedPosition = i + 1
                profileItems.add(profile.name)
            }

            val adapter = SidebarSpinners.adapter(activity, profileItems.toTypedArray())
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            spInputControlsProfile.adapter = adapter
            spInputControlsProfile.setSelection(selectedPosition, false)
        }
        loadProfileSpinner.run()

        restoreStoredShowControls()
        swShowTouchscreenControls?.isChecked = inputControlsView.isShowTouchscreenControls
        swEnableTimeout?.isChecked = preferences.getBoolean(OverlayGamepadInput.PREF_TIMEOUT, false)
        swEnableHaptics?.isChecked = preferences.getBoolean(OverlayGamepadInput.PREF_HAPTICS, false)

        if (sbControlsOpacity != null) {
            sbControlsOpacity.value = preferences.getFloat(OverlayGamepadInput.PREF_OPACITY, InputControlsView.DEFAULT_OVERLAY_OPACITY) * 100f
            sbControlsOpacity.setOnValueChangeListener { _, v, isFinal ->
                val opacity = v / 100f
                if (isFinal) preferences.edit().putFloat(OverlayGamepadInput.PREF_OPACITY, opacity).apply()
                inputControlsView.setOverlayOpacity(opacity)
                inputControlsView.invalidate()
            }
        }

        val applySidebarInputControls = Runnable {
            if (swShowTouchscreenControls != null) {
                val showControls = swShowTouchscreenControls.isChecked
                inputControlsView.isShowTouchscreenControls = showControls
                preferences.edit().putBoolean(OverlayGamepadInput.PREF_SHOW_CONTROLS, showControls).apply()
            }

            val isTimeoutEnabled = swEnableTimeout != null && swEnableTimeout.isChecked
            val isHapticsEnabled = swEnableHaptics != null && swEnableHaptics.isChecked
            val editor = preferences.edit()
            editor.putBoolean(OverlayGamepadInput.PREF_TIMEOUT, isTimeoutEnabled)
            editor.putBoolean(OverlayGamepadInput.PREF_HAPTICS, isHapticsEnabled)
            if (!hasGameControls) editor.putInt(OverlayGamepadInput.PREF_SELECTED_PROFILE, spInputControlsProfile.selectedItemPosition - 1)
            editor.apply()

            val position = spInputControlsProfile.selectedItemPosition
            val profiles = inputControlsManager.profiles
            if (position > 0 && position - 1 < profiles.size) {
                showInputControls(profiles[position - 1])
            } else {
                hideInputControls()
            }

            if (isTimeoutEnabled && inputControlsView.visibility == View.VISIBLE) {
                startTouchscreenTimeout()
            } else host.touchpadView?.setOnTouchListener(null)
        }

        sidebarProfileSpinner = spInputControlsProfile
        sidebarSyncedPosition = spInputControlsProfile.selectedItemPosition
        spInputControlsProfile.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (position == sidebarSyncedPosition) { sidebarSyncedPosition = -2; return }   // the spinner following the controls (syncSidebarInputControls), not the user
                if (hasGameControls) host.shortcut?.let { shortcut ->
                    val profiles = inputControlsManager.profiles
                    val name = if (position > 0 && position - 1 < profiles.size) profiles[position - 1].name else "none"
                    shortcut.putExtra(EXTRA_CONTROLS_PROFILE, name)
                    shortcut.saveData()
                }
                applySidebarInputControls.run()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        swShowTouchscreenControls?.setOnCheckedChangeListener { _, checked ->
            storeShowControls(checked)   // the user's choice, kept for this game
            applySidebarInputControls.run()
        }
        swEnableTimeout?.setOnCheckedChangeListener { _, _ -> applySidebarInputControls.run() }
        swEnableHaptics?.setOnCheckedChangeListener { _, _ -> applySidebarInputControls.run() }

        btInputControlsSettings?.setOnClickListener {
            val position = spInputControlsProfile.selectedItemPosition
            val intent = Intent(activity, MainActivity::class.java)
            intent.putExtra("edit_input_controls", true)
            intent.putExtra("selected_profile_id",
                if (position > 0) inputControlsManager.profiles[position - 1].id else 0)
            editInputControlsCallback = Runnable {
                hideInputControls()
                inputControlsManager.loadProfiles(true)
                loadProfileSpinner.run()
                applySidebarInputControls.run()
            }
            host.launchControlsEditor(intent)
        }
    }

    fun showInputControlsDialog() {
        val inputControlsView = host.inputControlsView!!
        val inputControlsManager = host.inputControlsManager!!
        val isDarkMode = host.isDarkMode
        val dialog = ContentDialog(activity, R.layout.input_controls_dialog)
        dialog.setTitle(R.string.input_controls)
        dialog.setIcon(R.drawable.icon_input_controls)

        val sProfile = dialog.findViewById<Spinner>(R.id.SProfile)

        dialog.window!!.setBackgroundDrawableResource(
            if (isDarkMode) R.drawable.content_dialog_background_dark else R.drawable.content_dialog_background)
        sProfile.setPopupBackgroundResource(
            if (isDarkMode) R.drawable.content_dialog_background_dark else R.drawable.content_dialog_background)

        val textColor = ContextCompat.getColor(activity, if (isDarkMode) R.color.white else R.color.black)
        val dialogViewGroup = dialog.window!!.decorView.findViewById<View>(android.R.id.content) as ViewGroup
        setTextColorForDialog(dialogViewGroup, textColor)

        val loadProfileSpinner = Runnable {
            val profiles = inputControlsManager.getProfiles(true)
            val profileItems = ArrayList<String>()
            var selectedPosition = 0
            profileItems.add("-- " + activity.getString(R.string.disabled) + " --")
            for (i in profiles.indices) {
                val profile = profiles[i]
                if (inputControlsView.profile != null && profile.id == inputControlsView.profile.id)
                    selectedPosition = i + 1
                profileItems.add(profile.name)
            }

            sProfile.adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, profileItems)
            sProfile.setSelection(selectedPosition)
        }
        loadProfileSpinner.run()

        val cbShowTouchscreenControls = dialog.findViewById<CheckBox>(R.id.CBShowTouchscreenControls)
        cbShowTouchscreenControls.isChecked = inputControlsView.isShowTouchscreenControls

        val cbEnableTimeout = dialog.findViewById<CheckBox>(R.id.CBEnableTimeout)
        cbEnableTimeout.isChecked = preferences.getBoolean(OverlayGamepadInput.PREF_TIMEOUT, false)

        val cbEnableHaptics = dialog.findViewById<CheckBox>(R.id.CBEnableHaptics)
        cbEnableHaptics.isChecked = preferences.getBoolean(OverlayGamepadInput.PREF_HAPTICS, false)

        val updateProfile = Runnable {
            val position = sProfile.selectedItemPosition
            if (position > 0) {
                showInputControls(inputControlsManager.profiles[position - 1])
            } else
                hideInputControls()
        }

        dialog.findViewById<View>(R.id.BTSettings).setOnClickListener {
            val position = sProfile.selectedItemPosition
            val intent = Intent(activity, MainActivity::class.java)
            intent.putExtra("edit_input_controls", true)
            intent.putExtra("selected_profile_id",
                if (position > 0) inputControlsManager.profiles[position - 1].id else 0)
            editInputControlsCallback = Runnable {
                hideInputControls()
                inputControlsManager.loadProfiles(true)
                loadProfileSpinner.run()
                updateProfile.run()
            }
            host.launchControlsEditor(intent)
        }

        dialog.setOnConfirmCallback {
            inputControlsView.isShowTouchscreenControls = cbShowTouchscreenControls.isChecked
            val isTimeoutEnabled = cbEnableTimeout.isChecked
            val isHapticsEnabled = cbEnableHaptics.isChecked
            val editor = preferences.edit()
            editor.putBoolean(OverlayGamepadInput.PREF_TIMEOUT, isTimeoutEnabled)
            editor.putBoolean(OverlayGamepadInput.PREF_HAPTICS, isHapticsEnabled)
            editor.apply()

            if (isTimeoutEnabled) {
                startTouchscreenTimeout()
            } else {
                host.touchpadView!!.setOnTouchListener(null)
            }
            val position = sProfile.selectedItemPosition
            if (position > 0) {
                showInputControls(inputControlsManager.profiles[position - 1])
            } else
                hideInputControls()
            updateProfile.run()
        }

        dialog.setOnCancelCallback { updateProfile.run() }

        dialog.setCanceledOnTouchOutside(false)
        dialog.show()
    }

    private fun setTextColorForDialog(viewGroup: ViewGroup, color: Int) {
        for (i in 0 until viewGroup.childCount) {
            val child = viewGroup.getChildAt(i)
            if (child is ViewGroup) {
                setTextColorForDialog(child, color)
            } else if (child is TextView) {
                child.setTextColor(color)
            }
        }
    }

    /**
     * The on-screen controls a game asks for by name: the shortcut's `inputControlsProfile` extra, else the name of the layout its game profile carries
     * (which is installed here when missing or older). Null when none is named or no installed profile has the name (the global choice then applies).
     */
    private fun gameControlsProfile(): ControlsProfile? {
        val shortcut = host.shortcut ?: return null
        val manager = host.inputControlsManager ?: return null
        val container = host.container ?: return null
        val effective = GameProfiles.resolve(activity, container, shortcut)
        val carried = effective?.profile?.controls
        hasGameControls = carried != null
        if (carried != null && GameControls.ensureInstalled(activity, carried)) manager.loadProfiles(true)
        var name = shortcut.getExtra(EXTRA_CONTROLS_PROFILE)
        if (carried?.gameId == "euro-truck-simulator-2" && name == "ETS2 Gamepad") name = carried.name
        if (name.isEmpty()) name = carried?.name ?: ""
        gameControlsDisabled = carried != null && name == "none"
        if (name.isEmpty() || name == "none") return null
        return manager.getProfiles(true).firstOrNull { it.name == name }
    }

    fun simulateConfirmInputControlsDialog() {
        val inputControlsView = host.inputControlsView!!
        val inputControlsManager = host.inputControlsManager!!

        val isShowTouchscreenControls = preferences.getBoolean(OverlayGamepadInput.PREF_SHOW_CONTROLS, false)

        inputControlsView.isShowTouchscreenControls = isShowTouchscreenControls

        val isTimeoutEnabled = preferences.getBoolean(OverlayGamepadInput.PREF_TIMEOUT, false)
        val isHapticsEnabled = preferences.getBoolean(OverlayGamepadInput.PREF_HAPTICS, false)

        val editor = preferences.edit()
        editor.putBoolean(OverlayGamepadInput.PREF_TIMEOUT, isTimeoutEnabled)
        editor.putBoolean(OverlayGamepadInput.PREF_HAPTICS, isHapticsEnabled)
        editor.apply()

        val selectedProfileIndex = preferences.getInt(OverlayGamepadInput.PREF_SELECTED_PROFILE, -1)
        val perGameProfile = gameControlsProfile()

        if (perGameProfile != null) {
            // A game that names its own on-screen controls gets them (and sees them: the overlay is how it is played); the global choice is left as it was.
            inputControlsView.isShowTouchscreenControls = true
            showInputControls(perGameProfile)
        } else {
            // The Linux desktop is used by touch: controls lie over its icons and are shown only when they were switched on for it.
            val desktop = host.shortcut == null && host.container?.isLinux == true
            val profile = inputControlsManager.profiles.getOrNull(selectedProfileIndex)
            if (gameControlsDisabled || profile == null || desktop && storedShowControls() != true) hideInputControls()
            // The choice for all games can name one game's own layout, which is of no use in another.
            else if (GameControls.isGameLayout(activity, profile.name)) showDefaultVirtualGamepad(isShowTouchscreenControls)
            else showInputControls(profile)
        }

        if (isTimeoutEnabled && inputControlsView.visibility == View.VISIBLE) {
            startTouchscreenTimeout()
        } else {
            host.touchpadView!!.setOnTouchListener(null)
        }

        restoreStoredShowControls()   // the global flag read above must not override this game's choice

        Log.d("XServerDisplayActivity", "Input controls simulated confirmation executed.")
    }

    fun startTouchscreenTimeout() {
        val inputControlsView = host.inputControlsView
        val touchpadView = host.touchpadView
        val hideRunnable = hideControlsRunnable
        if (hideRunnable != null) {
            timeoutHandler.removeCallbacks(hideRunnable)
        }

        if (DISABLE_TOUCHSCREEN_AUTO_HIDE) {
            Log.d("XServerDisplayActivity", "Touchscreen auto-hide disabled; controls remain visible.")
            touchpadView?.setOnTouchListener(null)
            if (inputControlsView != null && inputControlsView.profile != null) {
                inputControlsView.visibility = View.VISIBLE
            }
            return
        }

        val isTimeoutEnabled = preferences.getBoolean(OverlayGamepadInput.PREF_TIMEOUT, false)

        if (isTimeoutEnabled) {
            if (inputControlsView != null && inputControlsView.profile != null) {
                inputControlsView.visibility = View.VISIBLE
            }
            Log.d("XServerDisplayActivity", "Timeout is enabled, setting up timeout logic.")

            touchpadView!!.setOnTouchListener { _, event ->
                val action = event.actionMasked
                if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
                    if (inputControlsView != null && inputControlsView.profile != null) {
                        inputControlsView.visibility = View.VISIBLE
                    }

                    timeoutHandler.removeCallbacks(hideControlsRunnable!!)
                    timeoutHandler.postDelayed(hideControlsRunnable!!, 5000)
                }

                false
            }

            timeoutHandler.postDelayed(hideControlsRunnable!!, 5000)
        } else {
            Log.d("XServerDisplayActivity", "Timeout is disabled, controls will stay visible.")

            if (inputControlsView != null && inputControlsView.profile != null) {
                inputControlsView.visibility = View.VISIBLE
            }
            timeoutHandler.removeCallbacks(hideControlsRunnable!!)
            touchpadView!!.setOnTouchListener(null)
        }
    }

    /**
     * The on-screen gamepad of a Steam session, shown by its toggle button (Steam is played with a gamepad, but the pad covers
     * Steam's own keyboard, so it starts hidden).
     */
    fun showDefaultVirtualGamepad(visible: Boolean = true) {
        val inputControlsManager = host.inputControlsManager!!
        var gamepad: ControlsProfile? = null
        for (profile in inputControlsManager.getProfiles(true)) {
            if ("Virtual Gamepad" == profile.name) {
                gamepad = profile
                break
            }
        }
        if (gamepad == null) gamepad = inputControlsManager.getProfile(3)
        if (gamepad == null) return
        host.inputControlsView!!.isShowTouchscreenControls = visible
        showInputControls(gamepad)
    }

    fun showInputControls(profile: ControlsProfile) {
        val hideRunnable = hideControlsRunnable
        if (hideRunnable != null) {
            timeoutHandler.removeCallbacks(hideRunnable)
        }

        val inputControlsView = host.inputControlsView!!
        val touchpadView = host.touchpadView!!
        inputControlsView.profile = profile
        inputControlsView.visibility = View.VISIBLE
        inputControlsView.requestFocus()

        touchpadView.setSensitivity(profile.cursorSpeed * host.globalCursorSpeed)
        touchpadView.setPointerButtonRightEnabled(false)

        inputControlsView.invalidate()
        host.winHandler!!.sendGamepadState()
        syncSidebarInputControls()
    }

    private fun syncSidebarInputControls() {
        val spinner = sidebarProfileSpinner
        val manager = host.inputControlsManager
        val view = host.inputControlsView
        if (spinner == null || manager == null || view == null) return
        val current = view.profile
        val profiles = manager.getProfiles(true)
        var position = 0
        if (current != null) for (i in profiles.indices) if (profiles[i].id == current.id) position = i + 1
        if (spinner.selectedItemPosition == position) return
        sidebarSyncedPosition = position
        spinner.setSelection(position, false)
    }

    fun hideInputControls() {
        val hideRunnable = hideControlsRunnable
        if (hideRunnable != null) {
            timeoutHandler.removeCallbacks(hideRunnable)
        }

        val inputControlsView = host.inputControlsView!!
        val touchpadView = host.touchpadView!!
        inputControlsView.isShowTouchscreenControls = true
        inputControlsView.visibility = View.GONE
        inputControlsView.profile = null

        touchpadView.setSensitivity(host.globalCursorSpeed)
        touchpadView.setPointerButtonLeftEnabled(true)
        touchpadView.setPointerButtonRightEnabled(true)

        inputControlsView.invalidate()
        host.winHandler!!.sendGamepadState()
        syncSidebarInputControls()
    }
}
