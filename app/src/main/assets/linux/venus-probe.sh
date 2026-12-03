#!/bin/bash
# Run before the game, with the game's guest environment. A diagnostic failure must allow the game to start.
emulator="$1"
build="${SKY_X86_BOX64_BUILD:-unknown}"
if [ "${BL_VENUS:-}" != 1 ] || [ -z "$emulator" ] || [ -z "${SKY_VENUS_PROBE_BINARY:-}" ]; then
    exit 0
fi

if ! command -v timeout >/dev/null; then
    printf 'Vulkan probe box64=%s stage=timeout_unavailable\n' "$build"
    exit 0
fi

timeout -k 1s 4s "$emulator" "$SKY_VENUS_PROBE_BINARY" 2>/dev/null |
    while IFS= read -r line; do
        case "$line" in
            'Vulkan probe stage='*) printf 'Vulkan probe box64=%s %s\n' "$build" "${line#Vulkan probe }" ;;
        esac
    done
status=${PIPESTATUS[0]}
if [ "$status" != 0 ]; then
    printf 'Vulkan probe box64=%s stage=probe_exit status=%s\n' "$build" "$status"
fi
