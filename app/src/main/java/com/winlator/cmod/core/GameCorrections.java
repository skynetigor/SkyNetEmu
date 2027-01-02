package com.winlator.cmod.core;

import android.content.Context;
import java.io.File;

/** Preloads libgame_corrections.so (see winlator/game_corrections.c) for a game whose adapter asks for it with SKY_GAME_CORRECTIONS=1. */
public final class GameCorrections {
    /** 0 in a shortcut's environment leaves the game as it is. */
    public static final String SWITCH = "SKY_GAME_CORRECTIONS";

    private GameCorrections() {}

    public static void prepare(Context context, EnvVars env) {
        configure(env, new File(context.getApplicationInfo().nativeLibraryDir, "libgame_corrections.so"));
    }

    public static void configure(EnvVars env, File library) {
        if (!"1".equals(env.get(SWITCH)) || !library.isFile()) return;
        String preload = env.get("LD_PRELOAD");
        env.put("LD_PRELOAD", preload.isEmpty() ? library.getPath() : preload + ":" + library.getPath());
    }
}
