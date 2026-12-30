package com.winlator.cmod.inputcontrols

import android.app.Application
import android.graphics.BitmapFactory
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import com.skynetemu.app.features.OverlayGamepadInput
import com.skynetemu.app.games.GameAdapters
import com.skynetemu.games.ets2.EuroTruckSimulator2Adapter
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.Shortcut
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** The on-screen controls a game's adapter brings: offered in that game only, never changed, cloned into a file that stays with the game. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class GameControlsTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val preferences = PreferenceManager.getDefaultSharedPreferences(context)
    private val ets2 = EuroTruckSimulator2Adapter
    private val folder get() = InputControlsManager.getProfilesDir(context)
    private val arrows = "game:ets2/arrows"

    private fun manager() = InputControlsManager(context)
    private fun names(list: List<ControlsProfile>) = list.map { it.name }
    private fun elements(profile: ControlsProfile) = profile.read()!!.getJSONArray("elements").objects()
    private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }

    private fun shortcut(vararg extras: Pair<String, String>): Shortcut {
        val home = File(context.filesDir, "home").apply { mkdirs() }
        val container = Container(1).apply { rootDir = home }
        val file = File(home, "Game.desktop")
        file.writeText("[Desktop Entry]\nExec=steam://rungameid/227300\n\n[Extra Data]\n" + extras.joinToString("") { "${it.first}=${it.second}\n" })
        return Shortcut(container, file)
    }

    @Test
    fun everyLayoutOfEveryGameIsWellFormed() {
        val types = setOf("BUTTON", "D_PAD", "STICK", "RANGE_BUTTON", "TRACKPAD")
        for (game in GameAdapters.registry.all().filter { it.controls() != null }) for (layout in ControlsCatalog.layouts(context, game)) {
            val where = layout.key
            val elements = elements(layout)
            assertTrue(where, elements.isNotEmpty())
            for (element in elements) {
                assertTrue(where, element.getString("type") in types)
                ControlElement.Shape.valueOf(element.getString("shape"))
                element.getBoolean("toggleSwitch")
                element.getInt("iconId")
                element.getString("text")
                val bindings = element.getJSONArray("bindings")
                assertEquals(where, 4, bindings.length())
                for (i in 0 until 4) Binding.valueOf(bindings.getString(i))
                if (element.has("holdButton")) Binding.valueOf(element.getString("holdButton"))
                assertTrue(where, element.getDouble("scale") in 0.1..3.0 && element.getDouble("x") in 0.0..1.0 && element.getDouble("y") in 0.0..1.0)
                val icon = element.optString("icon")
                if (icon.isNotEmpty()) assertNotNull("$where: $icon", context.assets.open("inputcontrols/games/${game.id.value}/icons/$icon.png").use(BitmapFactory::decodeStream))
            }
        }
    }

    @Test
    fun ets2SteersWithTheArrowsAndPressesTheGamesKeys() {
        val keys = elements(ControlsCatalog.layouts(context, ets2).first()).associate { it.getString("icon") to it.getJSONArray("bindings").getString(0) }
        assertEquals(listOf("KEY_W", "KEY_S", "KEY_A", "KEY_D", "KEY_SPACE", "KEY_E"), listOf("accel", "brake", "steer_left", "steer_right", "handbrake", "engine").map { keys[it] })
    }

    @Test
    fun aGamesLayoutsAreOfferedInThatGameOnly() {
        val manager = manager()
        val own = ControlsCatalog.profiles(context, manager, ets2)
        assertEquals(listOf("ETS2 Racing (arrows)", "ETS2 Racing (wheel)"), names(own).take(2))
        assertTrue("Virtual Gamepad" in names(own))
        assertFalse(names(ControlsCatalog.profiles(context, manager, null)).any { "ETS2" in it })
        assertFalse(names(manager.profiles).any { "ETS2" in it })
        val clone = manager.duplicateProfile(own.first())
        assertTrue(clone.name in names(ControlsCatalog.profiles(context, manager(), ets2)))
        assertFalse(clone.name in names(ControlsCatalog.profiles(context, manager(), null)))
        assertEquals("ETS2", ControlsCatalog.label(manager().getProfile(clone.id)))
    }

    @Test
    fun aGamesLayoutCannotBeSavedRemovedOrExported() {
        val manager = manager()
        val before = manager.profiles.size
        val files = folder.list()!!.toSet()
        val layout = ControlsCatalog.layouts(context, ets2).first()
        layout.name = "Mine"
        layout.save()
        manager.removeProfile(layout)
        assertNull(manager.exportProfile(layout))
        assertEquals(files, folder.list()!!.toSet())
        assertEquals(before, manager.profiles.size)
        assertEquals("ETS2 Racing (arrows)", ControlsCatalog.layouts(context, ets2).first().name)
    }

    @Test
    fun aCloneHasItsOwnIconsAndKeepsItsGameWhenSaved() {
        val manager = manager()
        val first = manager.duplicateProfile(ControlsCatalog.layouts(context, ets2).first())
        assertFalse(first.isReadOnly)
        val icons = elements(first).map { assertFalse(it.has("icon")); File(it.getString("customIconPath")) }
        assertTrue(icons.all { it.isFile && it.parentFile == ControlsCatalog.iconsFolder(context, first.id) })
        first.name = "My truck"
        first.save()
        val saved = manager().getProfile(first.id)
        assertEquals(listOf("My truck", "ets2"), listOf(saved.name, saved.gameId))
        val second = manager.duplicateProfile(first)
        manager.removeProfile(first)
        assertFalse(icons.first().exists())
        assertTrue(elements(second).all { File(it.getString("customIconPath")).isFile })
    }

    @Test
    fun theChoiceOfAShortcutIsFoundByItsKeyAndByItsOldName() {
        val profiles = ControlsCatalog.profiles(context, manager(), ets2)
        fun stored(vararg extras: Pair<String, String>) = ControlsCatalog.stored(shortcut(*extras), profiles, ets2)
        assertEquals("", stored())
        assertEquals(arrows, stored("controlsProfile" to arrows))
        assertEquals("3", stored("controlsProfile" to "3"))
        assertEquals("none", stored("controlsProfile" to "none"))
        assertEquals("a profile that is gone", "", stored("controlsProfile" to "99"))
        assertEquals("game:ets2/wheel", stored("inputControlsProfile" to "ETS2 Racing (wheel)"))
        assertEquals(arrows, stored("inputControlsProfile" to "ETS2 Gamepad"))
        assertEquals("3", stored("inputControlsProfile" to "Virtual Gamepad"))
        val shortcut = shortcut("inputControlsProfile" to "ETS2 Racing (wheel)")
        ControlsCatalog.store(shortcut, arrows)
        assertEquals(listOf(arrows, ""), listOf(shortcut.getExtra("controlsProfile"), shortcut.getExtra("inputControlsProfile")))
        assertNull("another game's layout is no choice", ControlsCatalog.profiles(context, manager(), null).firstOrNull { it.key == arrows })
    }

    @Test
    fun theOldCopiesGoAndAnEditedOneBecomesAClone() {
        manager().profiles
        preferences.edit().clear().putInt("inputcontrols_app_version", preferences.getInt("inputcontrols_app_version", 0)).commit()
        val icons = File(context.filesDir, "controls-icons/euro-truck-simulator-2").apply { mkdirs() }
        val menu = File(icons, "menu.png").apply { writeText("png") }
        val element = "{\"type\":\"BUTTON\",\"customIconPath\":\"${menu.path}\"}"
        fun file(id: Int) = File(folder, "controls-$id.icp")
        file(5).writeText("{\"cursorSpeed\":1,\"elements\":[$element],\"id\":5,\"name\":\"ETS2 Racing (wheel)\"}")
        file(6).writeText("{\"id\":6,\"name\":\"ETS2 Racing (arrows)\",\"cursorSpeed\":1,\"elements\":[$element]}")
        file(7).writeText("{\"cursorSpeed\":1,\"elements\":[$element],\"id\":7,\"name\":\"Copy of mine\"}")
        file(8).writeText("{\"id\":8,\"name\":\"For any game\",\"cursorSpeed\":1,\"elements\":[]}")
        // position 4 of the list without the template: "ETS2 Racing (arrows)"
        preferences.edit().putInt("game_controls_revision_ETS2 Racing (wheel)", 3).putInt("game_controls_revision_ETS2 Racing (arrows)", 3)
            .putInt("selected_profile_index", 4).commit()

        val profiles = ControlsCatalog.profiles(context, manager(), ets2)
        assertFalse("nobody changed it", file(5).exists())
        assertEquals(listOf("ETS2 Racing (arrows)", "ETS2 Racing (wheel)", "ETS2 Racing (arrows) (edited)", "Copy of mine"), names(profiles).take(4))
        assertEquals("the edited one stays chosen", "6", ControlsCatalog.stored(shortcut("inputControlsProfile" to "ETS2 Racing (arrows)"), profiles, ets2))
        assertEquals("For any game", ControlsCatalog.profiles(context, manager(), null).last().name)
        val icon = File(JSONObject(file(6).readText()).getJSONArray("elements").getJSONObject(0).getString("customIconPath"))
        assertTrue(icon.isFile && icon.parentFile!!.name == "profile-6" && !icons.exists())
        assertEquals("one game's layout is not for all games", "3", preferences.getString(OverlayGamepadInput.PREF_SELECTED_PROFILE, ""))
        assertFalse(preferences.all.keys.any { it.startsWith("game_controls_") || it == "selected_profile_index" })
        assertEquals("only once", names(profiles), names(ControlsCatalog.profiles(context, manager(), ets2)))
    }

    @Test
    fun thePositionOfTheChoiceForAllGamesBecomesItsProfile() {
        manager().profiles
        preferences.edit().clear().putInt("selected_profile_index", 1).commit()
        manager().profiles
        assertEquals("Virtual Gamepad", "3", preferences.getString(OverlayGamepadInput.PREF_SELECTED_PROFILE, ""))
    }
}
