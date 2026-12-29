package com.skynetemu.app.session

import android.app.Activity
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.Spinner
import android.widget.Switch
import androidx.preference.PreferenceManager
import com.winlator.cmod.R
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.gameprofile.GameProfiles
import com.winlator.cmod.perf.PerformanceSession
import com.winlator.cmod.testing.Fixtures
import com.winlator.cmod.widget.XServerRendererView
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class SidebarPerformanceTabTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var activity: Activity
    private lateinit var file: File
    private lateinit var container: Container

    @Before fun inflateTheSidebar() {
        activity = Robolectric.buildActivity(Activity::class.java).get()
        activity.setTheme(R.style.AppTheme)
        activity.setContentView(FrameLayout(activity).also { LayoutInflater.from(activity).inflate(R.layout.left_sidebar, it) })
        container = Fixtures.container(folder.newFolder("container"), 1, true)
        file = folder.newFile("Game.desktop")
        file.writeText("[Desktop Entry]\nName=Game\nExec=game\n\n[Extra Data]\nperfCpuHints=90\nperfPriority=1\n")
    }

    private fun host(withShortcut: Boolean) = object : SidebarHost {
        override val activity: Activity get() = this@SidebarPerformanceTabTest.activity
        override val container: Container? = null
        override val shortcut: Shortcut? = if (withShortcut) Shortcut(this@SidebarPerformanceTabTest.container, file) else null
        override val linuxSession = true
        override val xServerView: XServerRendererView? = null
        override val gameProfile: GameProfiles.Effective? = null
        override val performanceSession: PerformanceSession? = null
        override val gameWindowZoomConfigured = false
        override fun sessionSetting(name: String) = ""
    }

    private fun switch(id: Int) = activity.findViewById<Switch>(id)
    private val target get() = activity.findViewById<Spinner>(R.id.SPCpuSpeedTarget)
    private fun saved(key: String): String? = Shortcut(container, file).getExtra(key, null)

    @Test fun showsTheGamesValuesAndOpeningTheTabWritesNothing() {
        val before = file.readText()
        val presenter = SidebarPerformancePresenter(host(true))
        presenter.setup()
        presenter.start()
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        presenter.stop()
        assertEquals("90 FPS", target.selectedItem)
        assertTrue(switch(R.id.SWTuningPriority).isChecked)
        assertFalse(switch(R.id.SWTuningBigCores).isChecked)
        assertEquals(before, file.readText())
    }

    @Test fun aChangeKeepsWhatAnotherPartOfTheSidebarSavedMeanwhile() {
        SidebarPerformancePresenter(host(true)).setup()
        Shortcut(container, file).apply { putExtra("graphicsSharpness", "40"); saveData() }
        switch(R.id.SWTuningPriority).isChecked = false
        assertEquals("0", saved("perfPriority"))
        assertEquals("40", saved("graphicsSharpness"))
    }

    @Test fun resetWithoutAProfileDropsTheGamesOwnValues() {
        SidebarPerformancePresenter(host(true)).setup()
        activity.findViewById<View>(R.id.BTResetTuning).performClick()
        assertEquals(null, saved("perfCpuHints"))
        assertEquals("Off", target.selectedItem)
        assertFalse(switch(R.id.SWTuningPriority).isChecked)
    }

    @Test fun aSessionWithoutAShortcutChangesTheAppDefault() {
        SidebarPerformancePresenter(host(false)).setup()
        switch(R.id.SWTuningBigCores).isChecked = true
        assertTrue(PreferenceManager.getDefaultSharedPreferences(activity).getBoolean("perfBigCores", false))
    }

    @Test fun theTabOpensFromTheRailAndIsHiddenWithTheOthers() {
        val shown = mutableListOf<Int>()
        val panels = SidebarPanels(activity, {}, { shown.add(it) })
        panels.wireNavigation()
        activity.findViewById<View>(R.id.BTItemPerformance).performClick()
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.LLSubPerformance).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.LLSubFPS).visibility)
        panels.hideAll()
        panels.reopenActive()
        assertEquals(listOf(R.id.LLSubFPS, R.id.LLSubPerformance, R.id.LLSubPerformance), shown)
    }
}
