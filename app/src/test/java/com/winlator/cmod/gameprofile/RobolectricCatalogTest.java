package com.winlator.cmod.gameprofile;

import static org.junit.Assert.assertFalse;

import android.app.Application;
import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.List;

/** A Context-bound case that needs a real Context: the bundled registry is read through context.getAssets(). */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class RobolectricCatalogTest {
    @Test
    public void bundledIndexIsReadThroughAssets() {
        Context context = ApplicationProvider.getApplicationContext();
        List<GameProfileCatalog.IndexEntry> index = GameProfileCatalog.index(context, false);
        StringBuilder out = new StringBuilder();
        for (GameProfileCatalog.IndexEntry e : index) out.append(e.id).append(' ').append(e.steamAppId).append('\n');
        System.out.println(out);
        assertFalse(index.isEmpty());
    }
}
