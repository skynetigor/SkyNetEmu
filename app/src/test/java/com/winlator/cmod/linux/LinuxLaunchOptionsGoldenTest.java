package com.winlator.cmod.linux;

import com.winlator.cmod.testing.Golden;

import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Characterises today's parsing of a shortcut's launch options (pure Java, no Android types). */
public class LinuxLaunchOptionsGoldenTest {
    private static final String[][] CASES = {
            {"", null},
            {null, null},
            {"-windowed -width 1280", null},
            {"MANGOHUD=1 BOX64_LOG=1 %command% -windowed -width 1280", null},
            {"FEX_TSOENABLED=0 EMPTY=old QUOTED='hello world' taskset -c 4-7 %command% -windowed 'two words'", null},
            {"NAME=\"a \\\"b\\\" c\" prog\\ with\\ space", null},
            {"1BAD=x _OK=1 BAD-NAME=x -arg", null},
            {"%command%", null},
            {"A=1 %command% B=2", null},
            {"FEX_TSOENABLED=0 %command%", "FEX_TSOENABLED=1 EMPTY= CUSTOM=a=b  FEX_TSOENABLED=2\nFEX_TSOENABLED=1"},
            {null, "missing =bad 1BAD=x BAD-NAME=x BAD;NAME=x GOOD=value"},
    };

    static String show(LinuxLaunchOptions o) {
        return "  env=" + o.env + "\n  wrapper=" + o.wrapper + "\n  args=" + o.args + "\n";
    }

    @Test
    public void parseTable() {
        StringBuilder out = new StringBuilder();
        for (String[] c : CASES) {
            out.append("parse(").append(quote(c[0])).append(", ").append(quote(c[1])).append(")\n");
            out.append(show(c[1] == null ? LinuxLaunchOptions.parse(c[0]) : LinuxLaunchOptions.parse(c[0], c[1])));
        }
        Golden.check("LinuxLaunchOptions.parse", out.toString());
    }

    @Test
    public void mergedPrecedence() {
        LinuxLaunchOptions own = LinuxLaunchOptions.parse(
                "FEX_TSOENABLED=0 EMPTY=old taskset -c 4-7 %command% -windowed 'two words'", "FEX_TSOENABLED=1 EMPTY=");
        Map<String, String> profileEnv = new LinkedHashMap<>();
        profileEnv.put("FEX_TSOENABLED", "profile");
        profileEnv.put("PROFILE_ONLY", "kept");
        profileEnv.put("EMPTY", "profile");
        LinuxLaunchOptions merged = LinuxLaunchOptions.merged(profileEnv, List.of("-profile"), own);
        Golden.check("LinuxLaunchOptions.merged", "merged\n" + show(merged) + "own after merge (must be unchanged)\n" + show(own));
    }

    private static String quote(String s) {
        return s == null ? "null" : "\"" + s.replace("\n", "\\n") + "\"";
    }
}
