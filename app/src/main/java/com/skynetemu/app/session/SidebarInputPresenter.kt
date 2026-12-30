package com.skynetemu.app.session

import android.app.Activity
import android.content.Intent
import android.content.SharedPreferences
import android.os.Handler
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.widget.AdapterView
import android.widget.Spinner
import android.widget.Switch
import com.skynetemu.app.features.OverlayGamepadInput
import com.winlator.cmod.MainActivity
import com.winlator.cmod.R
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.Shortcut
import com.skynetemu.core.api.games.GameAdapter
import com.winlator.cmod.inputcontrols.ControlsCatalog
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
 * button), the on-screen controls' show/hide and their auto-hide timeout. Moved out of
 * XServerDisplayActivity as it was.
 */
class SidebarInputPresenter(private val host: SidebarInputHost) {

    companion object {
        const val DISABLE_TOUCHSCREEN_AUTO_HIDE = true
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
    /** The clone of this game's controls made on the controls screen: it is what the person wants to play with. */
    private var clonedControls: String? = null

    /**
     * The left flyout's profile list is built once, when the activity starts: controls shown or hidden by code afterwards (the lifted-bionic session shows the virtual gamepad
     * three seconds after the start) left it on "disabled" while the pad was on screen, and choosing "disabled" again did nothing (no change, no event). It now follows the
     * controls; the selection change this makes is not the user's and is not applied again (nor saved as the choice).
     */
    private var sidebarProfileSpinner: Spinner? = null
    /** The adapter of this game when it brings on-screen controls of its own. */
    private val game: GameAdapter? by lazy { ControlsCatalog.game(activity, host.shortcut) }
    /** What the flyout's list shows after "disabled", in its order. */
    private var listed: List<ControlsProfile> = emptyList()

    private fun profiles(): List<ControlsProfile> = host.inputControlsManager?.let { ControlsCatalog.profiles(activity, it, game) }.orEmpty()

    /** The shortcut's own choice (a key, or [ControlsCatalog.OFF]), or "". */
    private fun storedChoice(): String = host.shortcut?.let { ControlsCatalog.stored(it, profiles(), game) }.orEmpty()

    /** The person turned the on-screen controls off for this game. */
    val controlsTurnedOff: Boolean get() = storedChoice() == ControlsCatalog.OFF

    /** The game has a choice of its own: it brings controls, or its shortcut names some. Any other game follows the choice for all games. */
    private fun choosesForItself(): Boolean = host.shortcut != null && (game != null || storedChoice().isNotEmpty())

    /** Keeps the choice of the flyout's list: [profile], or no controls. */
    private fun keepChoice(profile: ControlsProfile?) {
        val shortcut = host.shortcut
        if (shortcut != null && choosesForItself()) {
            ControlsCatalog.store(shortcut, profile?.key ?: ControlsCatalog.OFF)
            shortcut.saveData()
        } else preferences.edit().putString(OverlayGamepadInput.PREF_SELECTED_PROFILE, profile?.key.orEmpty()).apply()
    }

    /** The controls screen returned (from the activity's result launcher, or its onActivityResult): runs the pending refresh once. */
    fun onControlsEditorResult(result: Intent?) {
        clonedControls = result?.getStringExtra(MainActivity.RESULT_CLONED_CONTROLS)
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

        val spInputControlsProfile = activity.findViewById<Spinner?>(R.id.SPInputControlsProfile)
        val swShowTouchscreenControls = activity.findViewById<Switch?>(R.id.SWShowTouchscreenControls)
        val swEnableTimeout = activity.findViewById<Switch?>(R.id.SWEnableTouchscreenTimeout)
        val swEnableHaptics = activity.findViewById<Switch?>(R.id.SWEnableTouchscreenHaptics)
        val btInputControlsSettings = activity.findViewById<View?>(R.id.BTInputControlsSettings)
        val sbControlsOpacity = activity.findViewById<SeekBar?>(R.id.SBControlsOpacity)

        if (spInputControlsProfile == null) return

        val loadProfileSpinner = Runnable {
            listed = profiles()
            val profileItems = listOf("-- " + activity.getString(R.string.disabled) + " --") + listed.map { it.name }
            val selectedPosition = listed.indexOfFirst { it.key == inputControlsView.profile?.key } + 1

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
            editor.apply()

            val profile = listed.getOrNull(spInputControlsProfile.selectedItemPosition - 1)
            if (!choosesForItself()) keepChoice(profile)
            if (profile != null) showInputControls(profile) else hideInputControls()

            if (isTimeoutEnabled && inputControlsView.visibility == View.VISIBLE) {
                startTouchscreenTimeout()
            } else host.touchpadView?.setOnTouchListener(null)
        }

        sidebarProfileSpinner = spInputControlsProfile
        spInputControlsProfile.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                // the list following the controls (syncSidebarInputControls), not the person
                if (listed.getOrNull(position - 1)?.key == inputControlsView.profile?.key) return
                keepChoice(listed.getOrNull(position - 1))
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
            val intent = Intent(activity, MainActivity::class.java)
            intent.putExtra("edit_input_controls", true)
            intent.putExtra(MainActivity.EXTRA_CONTROLS, listed.getOrNull(spInputControlsProfile.selectedItemPosition - 1)?.key)
            intent.putExtra(MainActivity.EXTRA_CONTROLS_GAME, game?.id?.value)
            editInputControlsCallback = Runnable {
                val shown = clonedControls ?: inputControlsView.profile?.key
                inputControlsManager.loadProfiles(true)
                val profile = profiles().firstOrNull { it.key == shown }
                if (clonedControls != null && profile != null) keepChoice(profile)
                clonedControls = null
                if (profile != null) showInputControls(profile) else hideInputControls()
                loadProfileSpinner.run()
            }
            host.launchControlsEditor(intent)
        }
    }


    /** The controls this game starts with: its own choice, else its first layout. Null when it has neither or the person turned them off. */
    private fun gameControlsProfile(): ControlsProfile? {
        val profiles = profiles()
        val choice = storedChoice()
        return if (choice.isEmpty()) profiles.firstOrNull().takeIf { game != null } else profiles.firstOrNull { it.key == choice }
    }

    fun simulateConfirmInputControlsDialog() {
        val inputControlsView = host.inputControlsView!!

        val isShowTouchscreenControls = preferences.getBoolean(OverlayGamepadInput.PREF_SHOW_CONTROLS, false)

        inputControlsView.isShowTouchscreenControls = isShowTouchscreenControls

        val isTimeoutEnabled = preferences.getBoolean(OverlayGamepadInput.PREF_TIMEOUT, false)
        val isHapticsEnabled = preferences.getBoolean(OverlayGamepadInput.PREF_HAPTICS, false)

        val editor = preferences.edit()
        editor.putBoolean(OverlayGamepadInput.PREF_TIMEOUT, isTimeoutEnabled)
        editor.putBoolean(OverlayGamepadInput.PREF_HAPTICS, isHapticsEnabled)
        editor.apply()

        val perGameProfile = gameControlsProfile()

        if (perGameProfile != null) {
            // A game that names its own on-screen controls gets them (and sees them: the overlay is how it is played); the global choice is left as it was.
            inputControlsView.isShowTouchscreenControls = true
            showInputControls(perGameProfile)
        } else {
            // The Linux desktop is used by touch: controls lie over its icons and are shown only when they were switched on for it.
            val desktop = host.shortcut == null && host.container?.isLinux == true
            val forAllGames = preferences.getString(OverlayGamepadInput.PREF_SELECTED_PROFILE, "")
            val profile = profiles().firstOrNull { it.key == forAllGames }
            if (controlsTurnedOff || profile == null || desktop && storedShowControls() != true) hideInputControls()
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
     * The controls of a Steam session's toggle button (Steam is played with a gamepad, but the pad covers Steam's own keyboard, so it starts hidden):
     * the ones this game is played with, else the on-screen gamepad.
     */
    fun showDefaultVirtualGamepad() {
        val profiles = profiles()
        val controls = gameControlsProfile() ?: profiles.firstOrNull().takeIf { game != null } ?: profiles.firstOrNull { it.name == "Virtual Gamepad" } ?: profiles.firstOrNull { it.id == 3 } ?: return
        host.inputControlsView!!.isShowTouchscreenControls = true
        showInputControls(controls)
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
        val view = host.inputControlsView
        if (spinner == null || view == null) return
        val position = listed.indexOfFirst { it.key == view.profile?.key } + 1
        if (spinner.selectedItemPosition == position) return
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
