#!/bin/bash
# The compatibility tool Steam starts a native Linux game with. The game itself runs on Android's own libraries: the app starts it, and
# this script asks for it (SKY_DIRECT_FEX_CLIENT), waits for it and gives Steam its exit status.
log_dir="${SKY_STEAM_LOG_DIR:-/storage/emulated/0/Winlator/logs}"
mkdir -p "$log_dir" || exit 1
log="$log_dir/steam-game-launch.log"
exec >> "$log" 2>&1
result_dir="$HOME/.skynet/steam-results"
mkdir -p "$result_dir" || exit 1
app_id="${SteamAppId:-${STEAM_COMPAT_APP_ID:-}}"
cancelled=0
[[ "$app_id" =~ ^[0-9]+$ ]] || app_id=unknown
report_exit() {
    status=$?
    trap - EXIT
    printf 'exit: %s (%s) appid=%s\n' "$status" "$(date +%T)" "$app_id"
    if [ "$status" != 0 ] && [ "$cancelled" != 1 ]; then
        printf '%s\n' "$status" > "$result_dir/$app_id.tmp" &&
            mv -f "$result_dir/$app_id.tmp" "$result_dir/$app_id.error"
    fi
}
trap report_exit EXIT
fail() { echo "SkyNetEmu: $*" >&2; exit 126; }
printf '== %s skynet-launcher appid=%s\n' "$(date)" "$app_id"
args=("$@")
# drop "run" / "waitforexitandrun" and the "--" after it
case "${args[0]}" in run|waitforexitandrun) args=("${args[@]:1}");; esac
[ "${args[0]}" = "--" ] && args=("${args[@]:1}")
cmd=("${args[@]}")
# An old game (built against Steam's scout runtime) comes wrapped in that runtime's entry point, a container that cannot be made here. The game
# runs straight instead; the app gives it the runtime's libraries it needs.
while [ "${#cmd[@]}" -gt 0 ]; do
    case "${cmd[0]}" in
        */SteamLinuxRuntime*/_v2-entry-point|*/SteamLinuxRuntime*/scout-on-soldier-entry-point-v2|*/SteamLinuxRuntime/run-in-scout*)
            cmd=("${cmd[@]:1}")
            while [ "${#cmd[@]}" -gt 0 ] && [ "${cmd[0]}" != "--" ]; do
                case "${cmd[0]}" in
                    --verb=*|--verb|waitforexitandrun|run) cmd=("${cmd[@]:1}") ;;
                    *) fail "Unrecognized Steam runtime argument: ${cmd[0]}" ;;
                esac
            done
            [ "${cmd[0]}" = "--" ] || fail "Steam runtime command has no separator."
            cmd=("${cmd[@]:1}")
            ;;
        *) break ;;
    esac
done
[ "${#cmd[@]}" -gt 0 ] || fail "Steam supplied no game command."
# Counter-Strike 2's start script only checks the system and sets variables, which the app sets for this game: its program is named instead.
case "${cmd[0]}" in
    */game/cs2.sh) cmd[0]="$(dirname "${cmd[0]}")/bin/linuxsteamrt64/cs2" ;;
esac
# The emulator of this game: the shortcut that started it left the variables (LinuxSession.writeSteamEmulatorEnv); the Steam client
# may be running with the ones of another game's session.
export SKY_GPU_MEMORY_MB=0
[ -f "$HOME/.skynet/steam-emulator/$app_id.env" ] && . "$HOME/.skynet/steam-emulator/$app_id.env"
[ -z "${SKY_GAME_SETUP_ERROR:-}" ] || fail "$SKY_GAME_SETUP_ERROR"
game_dir="$(dirname "${cmd[0]}")"
# Apply the game's profile and shortcut options after all runtime defaults. Explicit environment variables from the
# shortcut editor win over launch-option assignments too (LinuxSession.writeSteamLaunchOptions merges them).
sky_wrap=(); sky_args=()
[ -f "$HOME/.skynet/steam-emulator/$app_id.launch" ] && . "$HOME/.skynet/steam-emulator/$app_id.launch"
# A Feral game starts at the full-screen size saved in its preferences, not at the X screen's (the shortcut's resolution), and
# the renderer then has to scale a frame of the wrong size. Its saved size follows the X screen instead.
sky_feral_resolution() {
    local settings="$game_dir/config/game-settings.sh" dir prefs w h
    [ -f "$settings" ] || return 0
    dir="$(sed -n 's/^FERAL_PREFERENCES_DIR="\([^"]*\)".*/\1/p' "$settings" | head -n 1)"
    prefs="${XDG_DATA_HOME:-$HOME/.local/share}/$dir/preferences"
    [ -n "$dir" ] && [ -f "$prefs" ] || return 0
    sky_screen_size || return 0
    sed -i -E \
        -e "s#(<value name=\"(FullscreenWidth|UserWindowWidth|WindowWidth|ScreenW)\" type=\"integer\">)[0-9]+#\\1$w#" \
        -e "s#(<value name=\"(FullscreenHeight|UserWindowHeight|WindowHeight|ScreenH)\" type=\"integer\">)[0-9]+#\\1$h#" \
        "$prefs" && echo "SkyNetEmu: Feral resolution ${w}x${h}"
}
# The X screen's size, in w and h.
sky_screen_size() {
    read -r w h <<< "$(xrandr --current 2>/dev/null | sed -n 's/.* current \([0-9]*\) x \([0-9]*\),.*/\1 \2/p' | head -n 1)"
    [[ "$w" =~ ^[0-9]+$ && "$h" =~ ^[0-9]+$ ]] || { echo "SkyNetEmu: X screen size unknown; Feral resolution unchanged"; return 1; }
}
# A Feral game opens its Chromium launcher (the options window, or the "previous run crashed" report) before the game when its
# preferences say so, and that window dies under FEX ("pure virtual method called") or ignores touch. Steam Cloud restores the
# account's saved preferences just before this launch, so the state is fixed here and not earlier: no crash pending, the usage
# statistics question answered with "do not send", the hardware notices acknowledged and the options window off.
# Sets (or, with keep, only adds) an integer or string value in the first "Setup" key of the preferences file.
sky_feral_value() {
    local key="$1" type="$2" value="$3" keep="${4:-}" needle tmp="$prefs.skynet"
    needle="<value name=\"$key\" type=\""
    if grep -qF "$needle" "$prefs"; then
        [ -z "$keep" ] || return 0
        awk -v n="$needle" -v k="$key" -v t="$type" -v v="$value" \
            'index($0, n) { i = index($0, "<"); $0 = substr($0, 1, i - 1) "<value name=\"" k "\" type=\"" t "\">" v "</value>" } { print }' \
            "$prefs" > "$tmp" && mv "$tmp" "$prefs"
    else
        awk -v k="$key" -v t="$type" -v v="$value" \
            '{ print } !done && index($0, "<key name=\"Setup\">") { i = index($0, "<"); print substr($0, 1, i - 1) "    <value name=\"" k "\" type=\"" t "\">" v "</value>"; done = 1 }' \
            "$prefs" > "$tmp" && mv "$tmp" "$prefs"
    fi
}
sky_feral_launcher_state() {
    local settings="$game_dir/config/game-settings.sh" dir prefs name key gpu variant alert ver v1 v2 vname
    [ -f "$settings" ] || return 0
    dir="$(sed -n 's/^FERAL_PREFERENCES_DIR="\([^"]*\)".*/\1/p' "$settings" | head -n 1)"
    [ -n "$dir" ] || return 0
    prefs="${XDG_DATA_HOME:-$HOME/.local/share}/$dir/preferences"
    name="${dir##*/}"
    mkdir -p "${prefs%/*}" || return 0
    # A crash dump left by an earlier run (a game killed with the session, or a crash at exit) makes the next start say "Previous run
    # didn't quit gracefully" and run the crash reporter, which dies under FEX (exit 11 or 6): every later launch then fails.
    rm -f "${prefs%/*}/crashes/"*.dmp
    if [ ! -s "$prefs" ]; then
        cat > "$prefs" <<EOF
<?xml version="1.0" encoding="UTF-8"?>
<registry>
    <key name="HKEY_CURRENT_USER">
        <key name="Software">
            <key name="Feral Interactive">
                <key name="$name">
                    <key name="Setup">
                    </key>
                </key>
            </key>
        </key>
    </key>
</registry>
EOF
        echo "SkyNetEmu: Feral launcher state created"
    fi
    if ! grep -qF 'name="SpecificationAlerts"' "$prefs"; then
        awk '{ print } !done && index($0, "<key name=\"Setup\">") { i = index($0, "<"); p = substr($0, 1, i - 1) "    ";
            print p "<key name=\"SpecificationAlerts\">"; print p "    <value name=\"DriverOrHardwareUnsupported\" type=\"integer\">1</value>";
            print p "    <value name=\"LnxCPUGovernorSubOptimal\" type=\"integer\">1</value>"; print p "</key>"; done = 1 }' \
            "$prefs" > "$prefs.skynet" && mv "$prefs.skynet" "$prefs"
    fi
    for key in AllowSendUsageData=0 AllowSendCrashReports=0 CrashCounter=0 DoneMinOS=1 DonePromotional=1 DoneUnsupported=1 \
            GameOptionsDialogShouldShow=0 GameOptionsDialogShouldShowBigPicture=0 GameOptionsDialogShown=1; do
        sky_feral_value "${key%=*}" integer "${key#*=}"
    done
    # The options window also opens for a build whose "installed version" the preferences do not know yet, and on the first
    # specification check. Rise 1.0.4 and Shadow 1.0.3 (the builds with a game profile) are recorded as already seen.
    case "$app_id" in
        391220) ver="16778240 17072128 Rise of the Tomb Raider™ v1.0.4" ;;
        750920) ver="16777984 17006592 Shadow of the Tomb Raider v1.0.3" ;;
        *) ver="" ;;
    esac
    if [ -n "$ver" ]; then
        read -r v1 v2 vname <<< "$ver"
        sky_feral_value GameInstallVersion integer "$v1" keep
        sky_feral_value GameInstallVersionWithStages integer "$v2" keep
        sky_feral_value GameVersionNew integer "$v1" keep
        sky_feral_value GameInstallVersionString string "$vname" keep
        sky_feral_value GameVersionString string "$vname" keep
        sky_feral_value SpecificationFirstLaunchCheck integer 1 keep
    fi
    # Hardware notices are remembered per renderer name; the Vulkan driver and its OpenGL wrapper each have their own.
    gpu="${SKY_GPU_RENDERER//(TM) /}"
    if [ -n "$gpu" ]; then
        for variant in "$gpu Vulkan unknown" "Wrapper($gpu) Vulkan unknown"; do
            for alert in BaselineDefaultSettings HighHardwareDefaultPreset LowHardwareDefaultPreset MediumHardwareDefaultPreset; do
                sky_feral_value "SeenSpecificationAlertUUID$alert$variant" integer 1 keep
            done
        done
    fi
    echo "SkyNetEmu: Feral launcher state cleared"
}
sky_feral_launcher_state
sky_feral_resolution
# Tomb Raider (2013), an older Feral port: its options window (a Chromium window) cannot start its child process here and stays blank. The game
# does not show it when its preferences say so. Its saved size (1920x1080 at first) follows the X screen, as in sky_feral_resolution.
sky_tr2013_options() {
    local prefs="${XDG_DATA_HOME:-$HOME/.local/share}/feral-interactive/Tomb Raider/preferences" key w h
    mkdir -p "${prefs%/*}" || return 0
    rm -f "${prefs%/*}/crashes/"*.dmp
    if [ ! -s "$prefs" ]; then
        cat > "$prefs" <<EOF
<?xml version="1.0" encoding="UTF-8"?>
<registry>
    <key name="HKEY_CURRENT_USER">
        <key name="Software">
            <key name="Crystal Dynamics">
                <key name="Tomb Raider">
                    <key name="Setup">
                    </key>
                </key>
            </key>
        </key>
    </key>
</registry>
EOF
    fi
    for key in GameOptionsDialogShouldShow=0 GameOptionsDialogShown=1 AllowSendUsageData=0 AllowSendCrashReports=0 CrashCounter=0; do
        sky_feral_value "${key%=*}" integer "${key#*=}"
    done
    sky_feral_value FullScreen integer 1 keep
    if sky_screen_size; then
        sky_feral_value ScreenW integer "$w"
        sky_feral_value ScreenH integer "$h"
    fi
    echo "SkyNetEmu: Tomb Raider options window turned off, size ${w:-?}x${h:-?}"
}
[ "$app_id" != 203160 ] || sky_tr2013_options
[ "${#sky_wrap[@]}" = 0 ] || fail "This game's launch options have a command before %command%, which is not supported for a Steam game."
[ -n "${SKY_DIRECT_FEX_SOCKET:-}" ] && [ -f "${SKY_DIRECT_FEX_CLIENT:-}" ] || fail "The app's game starter is not available."
[ "${#sky_args[@]}" -gt 0 ] && cmd=("${cmd[@]}" "${sky_args[@]}")
# The client is an Android program: this session's preload is made of glibc libraries it cannot load.
LD_PRELOAD= SKY_DIRECT_FEX_APPID="$app_id" "$SKY_DIRECT_FEX_CLIENT" "${cmd[@]}" &
game=$!
trap 'cancelled=1; kill -TERM "$game" 2>/dev/null' TERM INT
wait "$game"
exit $?
