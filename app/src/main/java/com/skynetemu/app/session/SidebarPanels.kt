package com.skynetemu.app.session

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.View
import com.winlator.cmod.R
import java.util.function.IntConsumer

/**
 * The left sidebar's navigation state: which panel is open, which item is highlighted and how both animate.
 *
 * The views are looked up in [activity] each time (the sidebar is inflated with the activity's layout);
 * [onPanelsHidden] runs whenever the open panel is being replaced, so a panel that polls (the task manager) can stop.
 * [onPanelShown] gets the id of a panel each time it is opened, also when the sidebar itself is opened again.
 */
class SidebarPanels(
    private val activity: Activity,
    private val onPanelsHidden: Runnable,
    private val onPanelShown: IntConsumer,
) {
    private var activeItemId = R.id.BTItemFPS
    private var activePanelId = R.id.LLSubFPS

    private val panelIds = intArrayOf(
        R.id.LLSubInput,
        R.id.LLSubMouse,
        R.id.LLSubFPS,
        R.id.LLSubGraphics,
        R.id.LLSubPerformance,
        R.id.LLSubScreen,
        R.id.LLSubTaskManager,
    )

    private val itemIds = intArrayOf(
        R.id.BTItemInput,
        R.id.BTItemMouse,
        R.id.BTItemFPS,
        R.id.BTItemGraphics,
        R.id.BTItemPerformance,
        R.id.BTItemScreen,
        R.id.BTItemTaskManager,
    )

    /** Shows the panel that was open last (the sidebar was closed and opened again). */
    fun reopenActive() = open(activeItemId, activePanelId)

    fun hideAll() {
        onPanelsHidden.run()
        for (panelId in panelIds) {
            activity.findViewById<View>(panelId)?.visibility = View.GONE
        }
    }

    /** Highlights [activeId] among the sidebar items and returns the others to their normal look. */
    fun setActiveItem(activeId: Int) {
        val density = activity.resources.displayMetrics.density
        for (itemId in itemIds) {
            val item = activity.findViewById<View>(itemId) ?: continue
            if (itemId == activeId) {
                val background = GradientDrawable()
                background.setColor(Color.parseColor("#0F2D42"))
                background.setStroke((1.1f * density).toInt(), Color.parseColor("#0288D1"))
                background.cornerRadius = density * 15
                item.background = background
                item.animate().scaleX(1.025f).scaleY(1.025f).setDuration(105).start()
            } else {
                val outValue = TypedValue()
                activity.theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)
                item.setBackgroundResource(outValue.resourceId)
                item.animate().scaleX(1.0f).scaleY(1.0f).setDuration(90).start()
            }
        }
    }

    /** Opens the panel [subId] of the item [parentId]; the mouse and pause items do not become the one reopened later. */
    fun open(parentId: Int, subId: Int) {
        hideAll()
        val sub = activity.findViewById<View>(subId)
        if (sub != null) {
            val density = activity.resources.displayMetrics.density
            sub.visibility = View.VISIBLE
            sub.alpha = 0.0f
            sub.translationX = -8.0f * density
            sub.animate().alpha(1.0f).translationX(0.0f).setDuration(130).start()
        }
        setActiveItem(parentId)
        if (parentId != R.id.BTItemMouse && parentId != R.id.BTItemPause) {
            activeItemId = parentId
            activePanelId = subId
        }
        onPanelShown.accept(subId)
    }

    /** Makes a click on the item [parentId] open the panel [subId] (when both views exist). */
    fun openOnClick(parentId: Int, subId: Int) {
        val parent = activity.findViewById<View>(parentId)
        val sub = activity.findViewById<View>(subId)
        if (parent != null && sub != null) {
            parent.setOnClickListener { open(parentId, subId) }
        }
    }

    /** Makes the sidebar items open their panels when pressed and shows the FPS panel first. */
    fun wireNavigation() {
        openOnClick(R.id.BTItemInput, R.id.LLSubInput)
        openOnClick(R.id.BTItemMouse, R.id.LLSubMouse)
        openOnClick(R.id.BTItemFPS, R.id.LLSubFPS)
        openOnClick(R.id.BTItemGraphics, R.id.LLSubGraphics)
        openOnClick(R.id.BTItemScreen, R.id.LLSubScreen)
        openOnClick(R.id.BTItemPerformance, R.id.LLSubPerformance)
        open(R.id.BTItemFPS, R.id.LLSubFPS)
    }
}
