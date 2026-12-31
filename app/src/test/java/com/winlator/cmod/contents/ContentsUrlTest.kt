package com.winlator.cmod.contents

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Every release has its own download list, so an earlier version's default must not stay behind as a saved address. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ContentsUrlTest {
    private val key = "downloadable_contents_url"
    private val preferences = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("contents-url", Context.MODE_PRIVATE)
    private val own = "https://example.com/contents.json"

    @Test
    fun anUpdateDropsTheOldDefaultAndKeepsTheUsersOwnAddress() {
        for ((saved, kept) in listOf("https://raw.githubusercontent.com/skynetigor/winlator-skynet-components/main/contents.json" to null, own to own)) {
            preferences.edit().putString(key, saved).commit()
            ContentsManager.migrateRemoteProfilesUrl(preferences)
            assertEquals(kept, preferences.getString(key, null))
        }
    }

    @Test
    fun theDefaultIsNotSaved() {
        ContentsManager.saveRemoteProfilesUrl(preferences, " $own ")
        assertEquals(own, preferences.getString(key, null))
        for (default in listOf(ContentsManager.REMOTE_PROFILES, " ")) {
            preferences.edit().putString(key, own).commit()
            ContentsManager.saveRemoteProfilesUrl(preferences, default)
            assertNull(preferences.getString(key, null))
        }
    }
}
