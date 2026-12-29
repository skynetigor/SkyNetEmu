package com.skynetemu.app.steamaccount

import android.app.Application
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SteamSignInPanelTest {
    @get:Rule val tmp = TemporaryFolder()

    /** Settings > Steam scrolls as a whole. The sign-in used to scroll too, which crashed the app right after a sign-out. */
    @Test
    fun theSignInCanBeShownInsideAPageThatScrolls() {
        val store = SteamAccountStore(File(tmp.root, "account.bin"), FakeCipher())
        val model = SteamSignInModel(FakeBackend(), store, SteamSessionLog(File(tmp.root, "s.log")), { "" }, { }, { it.run() })
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity.get().setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                SteamSignInPanel(model, autoFocus = false, inline = true, fillHeight = false, onClose = {})
            }
        }
        shadowOf(Looper.getMainLooper()).idle()
        activity.get().window.decorView.let {
            it.measure(android.view.View.MeasureSpec.makeMeasureSpec(1080, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(2000, android.view.View.MeasureSpec.EXACTLY))
            it.layout(0, 0, 1080, 2000)
        }
        activity.close()
        model.close()
    }
}
