package com.winlator.cmod.linux;

import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;

import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Paths;

/**
 * Test shadow (temporary, with the phase 2d oracle tests): the symlink call of android.system.Os does nothing under Robolectric, so the
 * links the old builders make (the "no OpenGL" folder, the x86-64 library links, the Chromium resource links) would never exist on the old
 * side of an oracle comparison. This one makes a real link, and fails with EEXIST when something is there, as the system call does.
 */
@Implements(Os.class)
public class ShadowOsSymlink {
    @Implementation
    public static void symlink(String oldPath, String newPath) throws ErrnoException {
        try {
            Files.createSymbolicLink(Paths.get(newPath), Paths.get(oldPath));
        } catch (FileAlreadyExistsException e) {
            throw new ErrnoException("symlink", OsConstants.EEXIST);
        } catch (IOException e) {
            throw new ErrnoException("symlink", OsConstants.EIO);
        }
    }
}
