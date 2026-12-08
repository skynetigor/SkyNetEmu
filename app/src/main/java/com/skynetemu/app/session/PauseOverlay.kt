package com.skynetemu.app.session

import android.app.Activity
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.winlator.cmod.R

/**
 * The user's pause: the game's processes are frozen, input is dropped and an overlay with a Resume button covers the screen.
 * Leaving the app and coming back keeps it. What freezes and thaws the game is the activity's (a Linux session through its
 * container supervisors, Wine through its process list); this class owns the flag, the overlay and the sidebar button's icon.
 * Moved out of XServerDisplayActivity as it was.
 */
class PauseOverlay(
    private val activity: Activity,
    private val dropInput: Runnable,
    private val freezeGuest: Runnable,
    private val thawGuest: Runnable,
) {
    var isPaused = false
        private set
    private var overlay: View? = null

    fun setPaused(paused: Boolean) {
        if (paused == isPaused) return
        isPaused = paused
        if (paused) {
            dropInput.run()
            freezeGuest.run()
        } else {
            thawGuest.run()
        }
        updateUi()
    }

    private fun updateUi() {
        val button = activity.findViewById<View>(R.id.BTItemPause) as ViewGroup?
        if (button != null && button.getChildAt(0) is ImageView)
            (button.getChildAt(0) as ImageView).setImageResource(if (isPaused) R.drawable.icon_play else R.drawable.icon_pause)
        val rootView = activity.findViewById<FrameLayout>(R.id.FLXServerDisplay) ?: return
        if (isPaused) {
            if (overlay == null) overlay = create()
            val view = overlay!!
            if (view.parent !== rootView) rootView.addView(view, FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            view.bringToFront()
            view.visibility = View.VISIBLE
        } else if (overlay != null) overlay!!.visibility = View.GONE
    }

    private fun create(): View {
        val overlay = FrameLayout(activity)
        overlay.setBackgroundColor(0xB0000000.toInt())
        overlay.isClickable = true
        overlay.isFocusable = true
        val box = LinearLayout(activity)
        box.orientation = LinearLayout.VERTICAL
        box.gravity = Gravity.CENTER_HORIZONTAL
        val title = TextView(activity)
        title.setText(R.string.emulation_paused)
        title.setTextColor(0xFFFFFFFF.toInt())
        title.textSize = 28f
        title.setPadding(0, 0, 0, Math.round(16 * activity.resources.displayMetrics.density))
        val resume = Button(activity)
        resume.setText(R.string.emulation_resume)
        resume.setOnClickListener { setPaused(false) }
        box.addView(title)
        box.addView(resume)
        overlay.addView(box, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER))
        return overlay
    }
}
