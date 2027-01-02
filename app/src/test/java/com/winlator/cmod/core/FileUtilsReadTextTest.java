package com.winlator.cmod.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.junit.Test;

public class FileUtilsReadTextTest {
    @Test public void readsTextUpToTheLimit() throws IOException {
        byte[] text = "{\"name\": \"Кермо\"}\n".getBytes(StandardCharsets.UTF_8);
        assertEquals("{\"name\": \"Кермо\"}\n", FileUtils.readText(new ByteArrayInputStream(text), text.length));
        assertNull(FileUtils.readText(new ByteArrayInputStream(text), text.length - 1));
    }

    @Test public void stopsReadingAnEndlessFile() throws IOException {
        long[] read = {0};
        InputStream endless = new InputStream() {
            @Override public int read() { read[0]++; return 'x'; }
            @Override public int read(byte[] buffer, int offset, int length) { read[0] += length; return length; }
        };
        assertNull(FileUtils.readText(endless, 1000));
        assertTrue(read[0] < 200_000);
    }
}
