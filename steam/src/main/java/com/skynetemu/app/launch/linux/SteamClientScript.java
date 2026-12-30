package com.skynetemu.app.launch.linux;

/**
 * The shell script of the Steam client's session (L8): text only, kept in Java because the script is full of dollar signs that a Kotlin
 * string would read as templates. It is the argument after {@code /bin/bash -c} of the command {@link SteamClientPlanner} plans.
 */
final class SteamClientScript {
    private SteamClientScript() {}

    static final String TEXT =
                "export XDG_DATA_HOME=\"${XDG_DATA_HOME:-$HOME/.local/share}\"; steam_root=\"$XDG_DATA_HOME/Steam\"; "
                        + "log_dir=\"${SKY_STEAM_LOG_DIR:-/storage/emulated/0/Winlator/logs}\"; "
                        + "mkdir -p \"$log_dir\" || exit 1; exec >\"$log_dir/linux-steam.log\" 2>&1; "
                        + "echo \"== steam start $(date) uid=$(id -u) home=$HOME\"; "
                        // Without the client (a game's "Launch without Steam" switch): $4 is --no-client and $5 the game's program. The app's
                        // compatibility launcher starts it as the client would have, with the variables a game takes from the client; the client
                        // itself does not start. The game's own start script (Feral's) looks for SteamAppId and starts the client when it is missing.
                        // Nothing of the client is set up for it: its installer links ~/.steam/steam to the client's folder, and Valve's library in the app's Steam host then takes that
                        // folder for its own and manages (updates, rewrites the records of) every game in the libraries listed there.
                        + "if [ \"$4\" = --no-client ]; then sky_stage() { printf '== SKY_STEAM stage=%s epoch_s=%s\\n' \"$1\" \"$(date -u +%s)\"; }; "
                        + "if [ -z \"$SKY_LAUNCHER\" ] || [ ! -f \"$SKY_LAUNCHER\" ]; then echo 'SkyNetEmu game launcher is missing' >&2; exit 1; fi; "
                        + "export SteamAppId=\"$1\" SteamGameId=\"$1\" SteamClientLaunch=0 STEAM_COMPAT_APP_ID=\"$1\"; "
                        + "echo \"== steam client skipped: game=$1 program=$5\"; sky_stage game_start; "
                        + "cd \"${5%/*}\" 2>/dev/null; /bin/bash \"$SKY_LAUNCHER\" run -- \"$5\"; code=$?; sky_stage game_exit_$code; exit $code; fi; "
                        // The app's own Steam host instead of the client ($4 is --host, $5 the game's program, $6 maybe --offline): a small program that signs the account in
                        // with Valve's client library and registers as the running Steam; the games' copies of steamclient.so find it through ~/.steam/sdk*. The game
                        // starts through the same compatibility launcher as without the client. The host takes no gamepad (its library stalls on one) and ends when the
                        // game does; it never logs the account off.
                        + "if [ \"$4\" = --host ]; then "
                        // ($6 is read here: inside sky_host the positional parameters are the function's own, which are none)
                        + "sky_offline=\"${6:-}\"; H=\"$HOME/.skynet/steamhost\"; sky_stage() { printf '== SKY_STEAM stage=%s epoch_s=%s\\n' \"$1\" \"$(date -u +%s)\"; }; "
                        + "if [ ! -x \"$H/steamhost\" ]; then echo 'SkyNetEmu Steam host is missing' >&2; exit 1; fi; "
                        + "if [ -z \"$SKY_LAUNCHER\" ] || [ ! -f \"$SKY_LAUNCHER\" ]; then echo 'SkyNetEmu game launcher is missing' >&2; exit 1; fi; "
                        // (the links the old client's installer made: with them the library works in the client's folder, see above)
                        + "mkdir -p \"$HOME/.steam\"; for i in steam root; do [ ! -L \"$HOME/.steam/$i\" ] || rm -f \"$HOME/.steam/$i\"; done; ln -sfn \"$H/x64\" \"$HOME/.steam/sdk64\"; ln -sfn \"$H/x86\" \"$HOME/.steam/sdk32\"; ln -sfn \"$H/arm64\" \"$HOME/.steam/sdkarm64\"; "
                        + "rm -f \"$H/ready\" \"$H/failed\" \"$H/stop.txt\" \"$H/host.status\"; "
                        // what an earlier session left in shared memory (the library's object with the games) may stay locked
                        + "rm -f \"/dev/shm/u$(id -u)-ValveIPCSharedObj-Steam\"; sky_stage host_start; "
                        // The host starts its worker again when the library's start-up fails and goes offline when Steam cannot be reached, so it always ends in ready or
                        // failed; "ready" is the library's own word, a game can start at once. The limit is only for a host that is gone.
                        + "( cd \"$H\" && exec env SKY_INPUT_DIR=/nonexistent SDL_JOYSTICK_DISABLE=1 SDL_GAMECONTROLLER_IGNORE_DEVICES=all LD_LIBRARY_PATH=\"$H/arm64\" "
                        + "./steamhost \"$H/arm64\" \"$H\" $sky_offline ) >\"$log_dir/linux-steamhost.log\" 2>&1 & hostpid=$!; "
                        + "for i in $(seq 1 1300); do [ -e \"$H/ready\" ] && break; [ -e \"$H/failed\" ] && break; kill -0 $hostpid 2>/dev/null || break; sleep 0.1; done; "
                        + "echo \"== steam host: $(tr '\\n' ' ' < \"$H/host.status\" 2>/dev/null)\"; sky_stage host_done; sleep ${SKY_HOST_SETTLE:-0}; "
                        + "export SteamAppId=\"$1\" SteamGameId=\"$1\" SteamClientLaunch=0 STEAM_COMPAT_APP_ID=\"$1\" SKY_STEAM_HOST=1; "
                        + "echo \"== game start: app=$1 program=$5\"; sky_stage game_start; "
                        // A game that dies with a segmentation fault within 120 s of its start (the emulated start-up now and then does; it takes about 40 s itself) is started again, twice at most.
                        + "cd \"${5%/*}\" 2>/dev/null; tries=0; while :; do began=$SECONDS; /bin/bash \"$SKY_LAUNCHER\" run -- \"$5\"; code=$?; "
                        + "if [ \"$code\" = 139 ] && [ $((SECONDS - began)) -lt 120 ] && [ $tries -lt 2 ]; then tries=$((tries + 1)); echo \"== game crashed at start: started again ($tries)\"; rm -f \"$HOME/.skynet/steam-results/$1.error\"; sleep 2; continue; fi; break; done; "
                        + "sky_stage game_exit_$code; "
                        + "touch \"$H/stop.txt\"; for i in 1 2 3 4 5 6 7 8 9 10; do kill -0 $hostpid 2>/dev/null || break; sleep 1; done; kill $hostpid 2>/dev/null; exit $code; fi; "
                        // The runtime ships gawk (what awk links to) without the execute bit, and the installer needs awk.
                        + "chmod 755 /usr/bin/gawk; "
                        + "sky_stage() { printf '== SKY_STEAM stage=%s epoch_s=%s\\n' \"$1\" \"$(date -u +%s)\"; }; "
                        + "sky_stage installer_start; "
                        + "if [ -z \"$SKY_STEAM_INSTALLER\" ] || [ ! -f \"$SKY_STEAM_INSTALLER\" ]; then "
                        + "echo 'SkyNetEmu Steam installer is missing' >&2; exit 1; fi; "
                        + "/bin/bash \"$SKY_STEAM_INSTALLER\" || exit 1; sky_stage installer_complete; "
                        // ~/.steam/sdk64 is where an x86-64 game looks for steamclient.so, and the installer points it at the arm64
                        // client (which Box64 cannot load): the client's x86-64 copy is in linux64. sdkarm64 keeps the arm64 one.
                        + "if [ -f \"$steam_root/linux64/steamclient.so\" ]; then mkdir -p \"$HOME/.steam\"; "
                        + "ln -sfn \"$steam_root/linux64\" \"$HOME/.steam/sdk64\"; fi; "
                        + "/bin/bash \"$SKY_STEAM_COMPAT_INSTALLER\" || exit 1; "
                        // The client's own logs are in the container's private home: keep a copy on shared storage.
                        + "( while sleep 10; do "
                        + "if ! /bin/bash \"$SKY_STEAM_LOG_EXPORT\" \"$steam_root/logs\" \"$log_dir/steam-logs\"; then "
                        + "echo 'SkyNetEmu: Steam diagnostic log export failed' >&2; fi; done ) & "
                        + "rm -f \"$steam_root/.crash\" \"$steam_root/steam.pid\" \"$steam_root/config/htmlcache/\"Singleton*; "
                        // The client starts its web helper through taskset: the stand-in (first in PATH) has the helper draw on the GPU.
                        + "if [ -n \"$SKY_STEAM_TASKSET\" ] && [ -f \"$SKY_STEAM_TASKSET\" ]; then mkdir -p \"$HOME/.skynet/bin\"; "
                        + "if ! cmp -s \"$SKY_STEAM_TASKSET\" \"$HOME/.skynet/bin/taskset\"; then "
                        + "cp -f \"$SKY_STEAM_TASKSET\" \"$HOME/.skynet/bin/taskset\" || exit 1; fi; "
                        + "chmod 755 \"$HOME/.skynet/bin/taskset\"; "
                        + "export PATH=\"$HOME/.skynet/bin:$PATH\"; fi; "
                        // The client works around a bug of old libXrandr by looking its functions up behind its own; with RandR 1.3 offered
                        // it asks for XRRGetOutputInfo, finds nothing (the library is not loaded yet) and crashes. Loading it first fixes that.
                        // The client's own OpenGL stays in software: Zink would break it (its web helper draws through Vulkan, see
                        // steam-taskset.sh). The games it starts get Zink back from the launcher (SKY_GAME_GL).
                        + "if [ \"$GALLIUM_DRIVER\" = zink ]; then export SKY_GAME_GL=zink LIBGL_ALWAYS_SOFTWARE=1 GALLIUM_DRIVER=llvmpipe; "
                        + "unset MESA_LOADER_DRIVER_OVERRIDE; fi; "
                        + "[ -f /usr/lib/libXrandr.so.2 ] && export LD_PRELOAD=\"/usr/lib/libXrandr.so.2${LD_PRELOAD:+:$LD_PRELOAD}\"; "
                        + "export STEAM_RUNTIME=1 SDL_VIDEO_X11_DGAMOUSE=0 STEAM_LAUNCH_WRAPPER_AUDIO_NAMESPACE=0 "
                        + "LD_LIBRARY_PATH=\"$steam_root/steamrtarm64:$steam_root/steamrtarm64/panorama\"; "
                        // The client exits with 42 after updating itself and wants a fresh start; an update that cannot
                        // install asks again every time, so the restarts are capped.
                        // $1: the game to start once the client is up (empty: just the client).
                        + "game=\"$1\"; minimal=\"$2\"; extra=\"\"; "
                        // Big Picture (the Steam Deck interface) fills the screen; the desktop interface is a window of about
                        // 1280x800 that does not fit a smaller screen.
                        + "[ \"$3\" = 1 ] && [ -z \"$game\" ] && extra=\"-gamepadui\"; "
                        // To start a game the client needs no window and no web helper (the Chromium process that draws its
                        // interface and takes most of its memory), but it cannot sign in without them: only when a login is
                        // remembered does the game start that way.
                        + "if [ -n \"$game\" ] && [ \"$minimal\" = 1 ] && grep -qs '\"RememberPassword\"[[:space:]]*\"1\"' "
                        + "\"$steam_root/config/loginusers.vdf\"; then extra=\"$extra -silent -no-browser\"; fi; "
                        + "echo \"== steam launch: game=$game minimal=$minimal flags=$extra\"; "
                        // The client also crashes now and then within seconds of starting (a segmentation fault, exit 139, before any game ran): that
                        // is started again like an update restart. A crash later (a game ran, or the person used the client) ends the session.
                        + "for try in 1 2 3 4; do sky_stage client_attempt_$try; began=$(date +%s); "
                        + "\"$steam_root/steamrtarm64/steam\" -clientbeta publicbeta -no-cef-sandbox "
                        + "-cef-disable-gpu -cef-disable-gpu-compositing -cef-ozone-platform=x11 $extra ${game:+-applaunch $game} \"${@:4}\"; code=$?; "
                        + "sky_stage client_exit_$code; [ \"$code\" = 42 ] && continue; "
                        + "[ \"$code\" = 139 ] && [ $(( $(date +%s) - began )) -lt 45 ] && continue; break; done; exit $code";
}
