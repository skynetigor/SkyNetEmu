package com.skynetemu.app.session

import android.app.Activity
import android.view.View
import com.winlator.cmod.R
import com.winlator.cmod.contentdialog.DebugDialog
import com.winlator.cmod.winhandler.TaskManagerSidebar

/** What [SidebarSessionToolsPresenter] reads and calls in the session. Values are read when needed. */
interface SidebarSessionToolsHost {
    val activity: Activity
    val debugDialog: DebugDialog?

    /** Kept by the session: its lifecycle callbacks and the sidebar panels stop the task manager. */
    var taskManagerSidebar: TaskManagerSidebar?

    fun createTaskManagerSidebar(panel: View): TaskManagerSidebar
    fun openPanel(parentId: Int, subId: Int)
    fun closeDrawers()
    fun exit()
}

/**
 * The session tools of the sidebar: task manager, logs and exit. Moved out of XServerDisplayActivity.wireSidebarListeners
 * as they were; each call stays at the same place.
 */
class SidebarSessionToolsPresenter(private val host: SidebarSessionToolsHost) {

    fun setupTaskManager() {
        val btItemTaskManager = host.activity.findViewById<View>(R.id.BTItemTaskManager)
        if (btItemTaskManager != null) {
            btItemTaskManager.setOnClickListener {
                host.openPanel(R.id.BTItemTaskManager, R.id.LLSubTaskManager)
                val taskPanel = host.activity.findViewById<View>(R.id.LLSubTaskManager)
                if (taskPanel != null) {
                    if (host.taskManagerSidebar == null)
                        host.taskManagerSidebar = host.createTaskManagerSidebar(taskPanel)
                    host.taskManagerSidebar!!.start()
                }
            }
        }
    }

    fun setupLogs() {
        val btItemLogs = host.activity.findViewById<View>(R.id.BTItemLogs)
        if (btItemLogs != null) {
            btItemLogs.setOnClickListener {
                host.debugDialog?.show()
                host.closeDrawers()
            }
        }
    }

    fun setupExit() {
        val btItemExit = host.activity.findViewById<View>(R.id.BTItemExit)
        if (btItemExit != null) {
            btItemExit.setOnClickListener {
                host.closeDrawers()
                host.exit()
            }
        }
    }
}
