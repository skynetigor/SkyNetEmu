#!/usr/bin/env python3
"""Compare the Steam bridge variable allowlists: Kotlin SteamGameLauncher.BRIDGE_VARIABLES and the C array `variables`
in direct_fex_client.c. The two are kept equal by hand (same names, same order); fails (exit 1) when they differ.

Usage: python3 scripts/steam-allowlist-check.py
"""
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
KOTLIN = ROOT / "app/src/main/java/com/skynetemu/app/platform/SteamGameLauncher.kt"
C_FILE = ROOT / "app/src/main/cpp/winlator/direct_fex_client.c"


def strip_comments(text):
    text = re.sub(r"/\*.*?\*/", "", text, flags=re.S)
    return re.sub(r"//[^\n]*", "", text)


def kotlin_list():
    text = strip_comments(KOTLIN.read_text())
    m = re.search(r"BRIDGE_VARIABLES\s*:\s*List<String>\s*=\s*listOf\((.*?)\)", text, re.S)
    if not m:
        sys.exit(f"cannot find BRIDGE_VARIABLES in {KOTLIN}")
    return re.findall(r'"([^"]*)"', m.group(1))


def c_list():
    text = strip_comments(C_FILE.read_text())
    m = re.search(r"\*variables\[\]\s*=\s*\{(.*?)\}", text, re.S)
    if not m:
        sys.exit(f"cannot find the variables array in {C_FILE}")
    return re.findall(r'"([^"]*)"', m.group(1))


def main():
    kotlin, c = kotlin_list(), c_list()
    if kotlin == c:
        print(f"steam-allowlist-check: OK ({len(kotlin)} variables)")
        return 0
    print("steam-allowlist-check: Kotlin and C allowlists differ")
    for name in sorted(set(kotlin) - set(c)):
        print(f"  only in Kotlin: {name}")
    for name in sorted(set(c) - set(kotlin)):
        print(f"  only in C: {name}")
    if set(kotlin) == set(c):
        print("  same names, different order or duplicates")
    return 1


if __name__ == "__main__":
    sys.exit(main())
