package com.skynetemu.app.downloads

import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.bottomnavigation.BottomNavigationView
import kotlinx.coroutines.launch

/** The number on the Downloads tab: how many downloads run or wait; no badge when none do. */
object DownloadBadge {
    @JvmStatic
    fun attach(activity: AppCompatActivity, bar: BottomNavigationView, itemId: Int) {
        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                DownloadCenter.entries.collect { entries ->
                    (bar as? com.winlator.cmod.ui.WinZBottomNavigationView)?.setCount(itemId, entries.count { !it.state.finished })
                }
            }
        }
    }
}
