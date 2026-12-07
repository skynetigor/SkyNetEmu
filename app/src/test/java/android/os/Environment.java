package android.os;

import java.io.File;

/**
 * Test double shadowing the android.jar stub (test classes precede the mockable android.jar on the unit-test classpath).
 * With returnDefaultValues the stub returns null and static initialisers such as Container's DEFAULT_DRIVES fail.
 */
public class Environment {
    public static final String DIRECTORY_DOWNLOADS = "Download";
    /** Tests may point this at a temporary directory. */
    public static volatile File root = new File("/storage/emulated/0");

    public static File getExternalStorageDirectory() { return root; }

    public static File getExternalStoragePublicDirectory(String type) { return new File(root, type); }

    public static boolean isExternalStorageManager() { return true; }
}
