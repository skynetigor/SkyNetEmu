package com.winlator.cmod.testing;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Golden-file helper: serialise a result to text and compare it with src/test/resources/golden/NAME.txt.
 * Run with -Dgolden.update=true (or GOLDEN_UPDATE=1) to (re)write the expected files, then review the diff.
 */
public final class Golden {
    private Golden() {}

    public static void check(String name, String actual) {
        String normalized = actual.replace("\r\n", "\n");
        if (!normalized.endsWith("\n")) normalized += "\n";
        String resource = "/golden/" + name + ".txt";
        if (Boolean.getBoolean("golden.update") || "1".equals(System.getenv("GOLDEN_UPDATE"))) {
            File file = new File("src/test/resources" + resource); // Gradle runs unit tests from the module directory
            file.getParentFile().mkdirs();
            try {
                Files.write(file.toPath(), normalized.getBytes(StandardCharsets.UTF_8));
            } catch (IOException e) {
                throw new AssertionError(e);
            }
            return;
        }
        try (InputStream in = Golden.class.getResourceAsStream(resource)) {
            if (in == null) {
                fail("Missing golden file " + resource + "; run with GOLDEN_UPDATE=1. Actual:\n" + normalized);
                return;
            }
            assertEquals("golden " + name, new String(in.readAllBytes(), StandardCharsets.UTF_8), normalized);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }
}
