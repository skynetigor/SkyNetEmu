package com.winlator.cmod.linux;

import static com.winlator.cmod.testing.Fixtures.container;
import static com.winlator.cmod.testing.Fixtures.shortcut;

import com.winlator.cmod.container.Container;
import com.winlator.cmod.container.Shortcut;
import com.winlator.cmod.testing.Golden;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.Collections;
import java.util.Map;

/** LinuxShortcutDefaults with a null Context: what a new Linux shortcut starts with, for a few container settings. */
public class LinuxShortcutDefaultsGoldenTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private static void dump(StringBuilder out, String title, Map<String, String> values) {
        out.append("== ").append(title).append(" (").append(values.size()).append(" keys)\n");
        for (Map.Entry<String, String> e : values.entrySet()) out.append("  ").append(e.getKey()).append('=').append(e.getValue()).append('\n');
    }

    @Test
    public void defaultsForNewLinuxShortcuts() throws Exception {
        File work = tmp.getRoot();
        StringBuilder out = new StringBuilder();
        dump(out, "windows container", LinuxShortcutDefaults.of(null, container(new File(work, "w"), 1, false)));
        dump(out, "null container", LinuxShortcutDefaults.of(null, null));

        Container plain = container(new File(work, "a"), 2, true);
        try {
            dump(out, "linux default container", LinuxShortcutDefaults.of(null, plain));
            Container tuned = container(new File(work, "b"), 3, true);
            tuned.setScreenSize("1920x1080");
            tuned.putExtra("graphicsFilterMode", "2");
            tuned.putExtra(LinuxSession.EXTRA_NO_PROOT, "1");
            tuned.putExtra(LinuxEmulator.EXTRA_FEX_THUNKS, "0");
            tuned.putExtra(LinuxSession.EXTRA_GL_DRIVER, "zink");
            tuned.putExtra(LinuxSession.EXTRA_VULKAN_PRESENT, "native");
            dump(out, "linux tuned container", LinuxShortcutDefaults.of(null, tuned));
        } catch (RuntimeException e) {
            out.append("== linux container: ").append("not coverable with a null Context: ").append(e.getClass().getSimpleName()).append('\n');
        }

        Shortcut s = shortcut(container(new File(work, "c"), 4, true), new File(work, "desktop"), "g", "/bin/true", Collections.singletonMap(LinuxShortcutDefaults.EXTRA_OWN, "1"));
        Shortcut t = shortcut(container(new File(work, "d"), 5, true), new File(work, "desktop"), "h", "/bin/true", Collections.emptyMap());
        out.append("isOwn own=").append(LinuxShortcutDefaults.isOwn(s)).append(" plain=").append(LinuxShortcutDefaults.isOwn(t))
                .append(" null=").append(LinuxShortcutDefaults.isOwn(null)).append('\n');
        Golden.check("LinuxShortcutDefaults.of", out.toString());
    }
}
