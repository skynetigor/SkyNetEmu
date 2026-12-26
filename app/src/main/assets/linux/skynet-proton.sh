#!/bin/bash
# Steam compatibility tool for a game that Steam installed for Windows only: Valve's ARM64 Proton ("Proton Experimental (ARM64)",
# Steam app 4427310) started directly. Wine there is a native ARM64 program and FEX runs inside it for the game's x86-64 code.
#
# Valve's own chain for a Windows game (FEX tool, then Steam Linux Runtime 4, then the x86-64 Proton) needs an x86-64 root filesystem
# from SteamOS and a FEXServer socket in the prefix's folder; neither can exist here. The Steam client still starts the game and
# stays running, so Proton's Steam bridge reaches it: that is what satisfies a game's own check for Steam.
#
# Only shell built-ins run before the final exec: Steam puts the game's folder first on the library path, and an external program
# started from here may not find its libraries in that environment.
# Steam preloads its overlay (gameoverlayrenderer.so) from folders this client does not have. The loader only warns, but in this container a
# preload that cannot be opened makes the programs that follow fail in malloc (a glibc "sysmalloc" assertion) now and then: drop the missing
# ones before anything else starts.
if [ -n "${LD_PRELOAD:-}" ]; then
    kept=""
    old_ifs=$IFS
    IFS=': '
    set -f
    for entry in $LD_PRELOAD; do
        case $entry in
            */*) [ -e "$entry" ] || continue ;;
        esac
        kept="${kept:+$kept:}$entry"
    done
    set +f
    IFS=$old_ifs
    if [ -n "$kept" ]; then export LD_PRELOAD="$kept"; else unset LD_PRELOAD; fi
fi
verb=$1
shift
log_dir="${SKY_STEAM_LOG_DIR:-/storage/emulated/0/Winlator/logs}"
log="$log_dir/steam-proton-launch.log"
exec >> "$log" 2>&1
app_id="${SteamAppId:-${STEAM_COMPAT_APP_ID:-unknown}}"
printf '== %(%F %T)T skynet-proton verb=%s appid=%s\n' -1 "$verb" "$app_id"
# Diagnostics: with the file ~/.skynet/proton-trace the script traces itself and Proton writes its log next to this one; the file's first
# line may name more Wine debug channels (+file,+vulkan).
if [ -e "$HOME/.skynet/proton-trace" ]; then
    set -x
    channels=""
    read -r channels < "$HOME/.skynet/proton-trace"
    export PROTON_LOG="${channels:-1}" PROTON_LOG_DIR="$log_dir"
    # where each program's libraries are loaded (to name a faulting address): one file per process
    [ ! -e "$HOME/.skynet/proton-trace-ld" ] || export LD_DEBUG=files LD_DEBUG_OUTPUT="$log_dir/lddebug"
fi
# Diagnostics: ~/.skynet/proton-env holds NAME=value lines to add to the game's environment.
if [ -r "$HOME/.skynet/proton-env" ]; then
    while IFS= read -r line; do
        case $line in [A-Za-z_]*=*) export "$line" ;; esac
    done < "$HOME/.skynet/proton-env"
fi
fail() { echo "SkyNetEmu: $*" >&2; exit 126; }

# Steam asks the tool for the "D3D driver query" of app 0 when it starts; it would build a prefix for nothing and does not work here.
if [ "$app_id" = 0 ]; then
    case "$*" in *d3ddriverquery*) echo "skipped: Steam's D3D driver query"; exit 0 ;; esac
fi

steam_root="${STEAM_COMPAT_CLIENT_INSTALL_PATH:-${XDG_DATA_HOME:-$HOME/.local/share}/Steam}"
# The newest Proton ARM64 among the client's libraries (the internal one first).
depot=""
best=0
libraries=("$steam_root")
if [ -r "$steam_root/steamapps/libraryfolders.vdf" ]; then
    while IFS= read -r line; do
        case $line in
            *'"path"'*)
                path=${line#*'"path"'}
                path=${path#"${path%%[![:space:]]*}"}
                path=${path#\"}
                path=${path%\"*}
                [ -z "$path" ] || libraries+=("$path")
                ;;
        esac
    done < "$steam_root/steamapps/libraryfolders.vdf"
fi
for library in "${libraries[@]}"; do
    candidate="$library/steamapps/common/Proton Experimental (ARM64)"
    [ -d "$candidate/files/bin-arm64" ] && [ -f "$candidate/proton" ] || continue
    build=0
    read -r build _ < "$candidate/version" 2>/dev/null
    case $build in "" | *[!0-9]*) build=0 ;; esac
    if [ -z "$depot" ] || [ "$build" -gt "$best" ]; then
        depot=$candidate
        best=$build
    fi
done
[ -n "$depot" ] || fail "Proton Experimental (ARM64) is not installed. Install it from Steam (Library, Tools) and start the game again."

# The prefix (Wine's C: drive) needs symlinks, which shared storage cannot hold, and the game's library may be there: it lives in the
# client's own folder, which is also short enough for the paths of Wine's and FEX's sockets.
case "$STEAM_COMPAT_DATA_PATH" in
    "$steam_root"/* | /root/.local/share/Steam/*) ;;
    *)
        if [[ "$app_id" =~ ^[0-9]+$ ]]; then
            prefix="$steam_root/steamapps/compatdata/$app_id"
            mkdir -p "$prefix" || fail "Cannot make the game's Proton folder $prefix"
            echo "prefix: $prefix (Steam chose $STEAM_COMPAT_DATA_PATH)"
            export STEAM_COMPAT_DATA_PATH="$prefix"
        fi
        ;;
esac
# Wine's preloader is a static program that opens its target, and then that program's ELF interpreter, with raw system calls, which this
# container's path translation cannot see; and the paths Wine hands it are the container's names (/root/...) unless realpath answers
# the phone's. The preloader only reserves address space, which Wine's own code does when it is missing (Winlator runs Wine on Android
# without one), so it becomes a script that starts its target the way the container starts every program.
export SKY_REALPATH_HOST=1
pre="$depot/files/lib/wine/aarch64-unix/wine-preloader"
if [ -f "$pre" ]; then
    first=""
    read -r -n 2 first < "$pre" 2>/dev/null
    if [ "$first" != "#!" ]; then
        mv -f "$pre" "$pre.orig" && printf '#!/bin/bash\nexec "$@"\n' > "$pre" && chmod 755 "$pre" || echo "could not replace $pre"
    fi
fi
# A session for Steam also answers /proc/self/exe in the guest's names (the Steam client needs that to recognise its web helper).
unset SKY_EXE_GUEST
# This is Proton itself, not a Steam Linux Runtime container started under an emulator.
unset STEAM_COMPAT_EMULATOR STEAM_COMPAT_MACHINE_ARCHITECTURE
# Steam names shared storage two ways: the install folder as /sdcard/... and the game's program and library by the real folder
# (/storage/self/primary/...). Wine reaches files through its drives, whose targets this container translates by the guest's names:
# Proton's game drive (S:, the game's library) is made only when the library's name is part of the install folder's, and Z: is the
# container's own root, where /storage does not exist. All of them are named the guest's way.
for name in STEAM_COMPAT_LIBRARY_PATHS STEAM_COMPAT_INSTALL_PATH STEAM_COMPAT_SHADER_PATH STEAM_COMPAT_MEDIA_PATH STEAM_COMPAT_TRANSCODED_MEDIA_PATH; do
    value=${!name}
    [ -z "$value" ] || export "$name=${value//\/storage\/self\/primary\//\/sdcard\/}"
done
args=()
for arg in "$@"; do
    args+=("${arg//\/storage\/self\/primary\//\/sdcard\/}")
done
# x86 memory ordering for the emulated game code (the session's FEX preset turns it off for speed): a game's thread hand-offs rely on it.
export FEX_TSOENABLED=1 FEX_VECTORTSOENABLED=1 FEX_MEMCPYSETTSOENABLED=1 FEX_HALFBARRIERTSOENABLED=1
echo "proton: $depot"
exec "$depot/proton" "$verb" "${args[@]}"
