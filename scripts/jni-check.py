#!/usr/bin/env python3
"""Compare Java/Kotlin native declarations with Java_ definitions in first-party C/C++.

Fails (exit 1) when a Java `native` method (or Kotlin `external fun`) has no matching
Java_<pkg>_<Class>_<method> definition, when a first-party C/C++ Java_ definition has no
Java declaration, or when an allowlist entry matches nothing. Known exceptions go in
scripts/jni-check-allowlist.txt, one symbol per line (the name expected from Java, or the
name defined in C), '#' starts a comment.

Usage: python3 scripts/jni-check.py
"""
import re
import sys
import pathlib

ROOT = pathlib.Path(__file__).resolve().parent.parent
MAIN = ROOT / "app/src/main"
JAVA_DIRS = [MAIN / "java"]
CPP_DIR = MAIN / "cpp"
VENDORED = {"OpenXR-SDK", "virglrenderer", "proot", "adrenotools", "patchelf", "third_party", "linux-guest"}
ALLOWLIST = ROOT / "scripts/jni-check-allowlist.txt"


def mangle(s):
    out = []
    for ch in s:
        if ch == "_":
            out.append("_1")
        elif ch == ".":
            out.append("_")
        elif ch == "$":
            out.append("_00024")
        elif ch.isalnum() and ord(ch) < 128:
            out.append(ch)
        else:
            out.append("_0%04x" % ord(ch))
    return "".join(out)


def strip(src):
    src = re.sub(r"/\*.*?\*/", lambda m: "\n" * m.group(0).count("\n"), src, flags=re.S)
    src = re.sub(r'"(?:\\.|[^"\\\n])*"', '""', src)
    src = re.sub(r"//[^\n]*", "", src)
    return src


JAVA_TOKENS = re.compile(
    r"\b(?P<kw>class|interface|enum|object)\s+(?P<cls>\w+)|(?P<brace>[{}])|"
    r"\bnative\s+[\w<>\[\],.? ]+?\s+(?P<jm>\w+)\s*\(|"
    r"\bexternal\s+fun\s+(?:<[^>]*>\s*)?(?P<km>\w+)")


def java_natives(path):
    src = strip(path.read_text(errors="replace"))
    pkg = re.search(r"^\s*package\s+([\w.]+)", src, re.M)
    pkg = pkg.group(1) if pkg else ""
    stack, depth, names, pending = [], 0, [], None
    for m in JAVA_TOKENS.finditer(src):
        if m.group("kw"):
            pending = m.group("cls")
        elif m.group("brace") == "{":
            depth += 1
            if pending:
                stack.append((pending, depth))
                pending = None
        elif m.group("brace") == "}":
            if stack and stack[-1][1] == depth:
                stack.pop()
            depth -= 1
        else:
            meth = m.group("jm") or m.group("km")
            if stack:
                cls = "$".join(c for c, _ in stack)
                names.append("Java_" + mangle(pkg + "." + cls) + "_" + mangle(meth))
    return names


def c_defs(path):
    src = strip(path.read_text(errors="replace"))
    return set(re.findall(r"\b(Java_\w+)\s*\(", src))


def load_allow():
    allow = set()
    if ALLOWLIST.exists():
        for line in ALLOWLIST.read_text().splitlines():
            line = line.split("#", 1)[0].strip()
            if line:
                allow.add(line)
    return allow


def run():
    allow = load_allow()
    declared, defined = {}, {}
    for d in JAVA_DIRS:
        for p in sorted(list(d.rglob("*.java")) + list(d.rglob("*.kt"))):
            for n in java_natives(p):
                declared[n] = p
    for p in sorted(CPP_DIR.rglob("*")):
        if p.suffix not in {".c", ".cc", ".cpp", ".h", ".hpp"}:
            continue
        if VENDORED & set(p.relative_to(CPP_DIR).parts):
            continue
        for n in c_defs(p):
            defined[n] = p
    errs = []
    for n in sorted(set(declared) - set(defined) - allow):
        errs.append("Java native without C definition: %s  (%s)" % (n, declared[n].relative_to(ROOT)))
    for n in sorted(set(defined) - set(declared) - allow):
        errs.append("C definition without Java native: %s  (%s)" % (n, defined[n].relative_to(ROOT)))
    for n in sorted(allow - set(declared) - set(defined)):
        errs.append("Stale allowlist entry (matches nothing): %s" % n)
    print("jni-check: %d Java natives, %d C definitions, %d allowlisted" % (len(declared), len(defined), len(allow)))
    return errs


if __name__ == "__main__":
    problems = run()
    for e in problems:
        print("ERROR:", e)
    print("jni-check: FAILED" if problems else "jni-check: OK")
    sys.exit(1 if problems else 0)
