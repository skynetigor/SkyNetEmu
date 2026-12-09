#!/usr/bin/env python3
"""Compare Java/Kotlin native declarations with their C/C++ bindings in first-party code.

Two binding styles are understood.

1. Exported symbols. Fails (exit 1) when a Java `native` method (or Kotlin `external fun`) has no
   matching Java_<pkg>_<Class>_<method> definition, when a first-party C/C++ Java_ definition has no
   Java declaration, or when an allowlist entry matches nothing. Known exceptions go in
   scripts/jni-check-allowlist.txt, one symbol per line (the name expected from Java, or the name
   defined in C), '#' starts a comment.

2. RegisterNatives tables (see app/src/main/cpp/winlator/jni_names.h): a class registered through
   skynet_jni_register_class(env, SKY_JNI_CLASS_X, table, n). The table must list EVERY native
   method the class declares in Java with its exact JNI signature (derived from the Java
   declaration), and no extra entry; the class must not also keep exported Java_ symbols. A wrong
   class name, method name or signature only shows up as an UnsatisfiedLinkError or a failed
   JNI_OnLoad on a device, which no unit test here catches; this checker is that test.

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
JAVA_LANG = {"String", "Object", "Class", "Throwable", "Integer", "Long", "Boolean", "Float", "Double",
             "Short", "Byte", "Character", "CharSequence", "Number"}
MODIFIERS = {"static", "final", "synchronized", "public", "private", "protected", "abstract", "strictfp"}
TYPE_ERRORS = []
PRIMS = {"int": "I", "long": "J", "short": "S", "byte": "B", "char": "C", "boolean": "Z",
         "float": "F", "double": "D", "void": "V"}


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


def strip_comments(src):
    """Drops comments but keeps string literals (the registration tables hold names and signatures)."""
    return re.sub(r'("(?:\\.|[^"\\\n])*")|/\*.*?\*/|//[^\n]*',
                  lambda m: m.group(1) if m.group(1) else " ", src, flags=re.S)


JAVA_TOKENS = re.compile(
    r"\b(?P<kw>class|interface|enum|object)\s+(?P<cls>\w+)|(?P<brace>[{}])|"
    r"\bnative\s+(?P<jret>[\w<>\[\],.? ]+?)\s+(?P<jm>\w+)\s*\((?P<jparams>[^)]*)\)|"
    r"\bexternal\s+fun\s+(?:<[^>]*>\s*)?(?P<km>\w+)")


def split_params(text):
    parts, cur, depth = [], "", 0
    for ch in text:
        if ch == "<":
            depth += 1
        elif ch == ">":
            depth -= 1
        if ch == "," and depth == 0:
            parts.append(cur)
            cur = ""
        else:
            cur += ch
    parts.append(cur)
    return [p for p in parts if p.strip()]


def java_decls(path):
    """Returns [(dotted class with $, method, return type, [param types], imports, package)]."""
    src = strip(path.read_text(errors="replace"))
    pkg = re.search(r"^\s*package\s+([\w.]+)", src, re.M)
    pkg = pkg.group(1) if pkg else ""
    imports = {}
    for im in re.finditer(r"^\s*import\s+([\w.]+)\s*;", src, re.M):
        imports[im.group(1).rsplit(".", 1)[1]] = im.group(1)
    stack, depth, out, pending = [], 0, [], None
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
            if not stack:
                continue
            cls = "$".join(c for c, _ in stack)
            params = []
            for part in split_params(m.group("jparams") or ""):
                part = re.sub(r"@\w+", "", part)
                toks = part.replace("final ", " ").split()
                params.append(" ".join(toks[:-1]))
            out.append((pkg + "." + cls if pkg else cls, meth, (m.group("jret") or "").strip(),
                        params, imports, pkg))
    return out


_CLASS_INDEX = None


def class_index():
    global _CLASS_INDEX
    if _CLASS_INDEX is None:
        _CLASS_INDEX = set()
        for d in JAVA_DIRS:
            for p in list(d.rglob("*.java")) + list(d.rglob("*.kt")):
                _CLASS_INDEX.add(".".join(p.relative_to(d).with_suffix("").parts))
    return _CLASS_INDEX


def descriptor(t, imports, pkg):
    t = re.sub(r"<.*>", "", t).strip().replace("...", "[]")
    t = " ".join(w for w in t.split() if w not in MODIFIERS)
    dims = 0
    while t.endswith("[]"):
        dims += 1
        t = t[:-2].strip()
    if t in PRIMS:
        base = PRIMS[t]
    else:
        if "." in t:
            fqn = t
        elif t in imports:
            fqn = imports[t]
        elif (pkg + "." + t) in class_index():
            fqn = pkg + "." + t
        elif t in JAVA_LANG:
            fqn = "java.lang." + t
        else:
            TYPE_ERRORS.append("Cannot map the Java type '%s' in a native signature (not primitive, not imported, "
                               "not a class of package %s, not a known java.lang type)" % (t, pkg))
            fqn = "?." + t
        base = "L" + fqn.replace(".", "/") + ";"
    return "[" * dims + base


def java_signature(decl):
    _cls, _m, ret, params, imports, pkg = decl
    return "(" + "".join(descriptor(p, imports, pkg) for p in params) + ")" + descriptor(ret, imports, pkg)


def c_defs(path):
    src = strip(path.read_text(errors="replace"))
    return set(re.findall(r"\b(Java_\w+)\s*\(", src))


def cpp_files():
    for p in sorted(CPP_DIR.rglob("*")):
        if p.suffix not in {".c", ".cc", ".cpp", ".h", ".hpp"}:
            continue
        if VENDORED & set(p.relative_to(CPP_DIR).parts):
            continue
        yield p


def registered_tables():
    """Returns ({dotted class: [(method, sig, function)]}, [errors], {class: registering file}) from
    skynet_jni_register_class calls."""
    macros, tables, regs, errs, reg_files = {}, {}, [], [], {}
    for p in cpp_files():
        src = strip_comments(p.read_text(errors="replace"))
        for m in re.finditer(r'#define\s+(SKY_JNI_CLASS_\w+)\s+"([^"]+)"', src):
            macros[m.group(1)] = m.group(2)
        for m in re.finditer(r"JNINativeMethod\s+(\w+)\s*\[\s*\]\s*=\s*\{(.*?)\n\};", src, re.S):
            ents = re.findall(r'\{\s*"([^"]*)"\s*,\s*"([^"]*)"\s*,\s*\(void\s*\*\)\s*(\w+)\s*\}', m.group(2))
            if m.group(2).count("{") != len(ents):
                errs.append("Unparsable RegisterNatives table %s (%s)" % (m.group(1), p.relative_to(ROOT)))
            tables[m.group(1)] = ents
        for m in re.finditer(r"skynet_jni_register_class\(\s*env\s*,\s*(\w+)\s*,\s*(\w+)\s*,", src):
            regs.append((m.group(1), m.group(2), p))
    out = {}
    for macro, table, p in regs:
        if macro not in macros:
            errs.append("Registration uses unknown class macro %s (%s)" % (macro, p.relative_to(ROOT)))
        elif table not in tables:
            errs.append("Registration uses unknown table %s (%s)" % (table, p.relative_to(ROOT)))
        else:
            cls = macros[macro].replace("/", ".")
            if cls in out:
                errs.append("Class %s registered twice" % cls)
            out[cls] = tables[table]
            reg_files[cls] = p
    return out, errs, reg_files


def cmake_libraries():
    """Returns {library target: set of source paths relative to the cpp dir} from add_library(... SHARED ...)."""
    src = re.sub(r"#[^\n]*", "", (CPP_DIR / "CMakeLists.txt").read_text())
    libs = {}
    for m in re.finditer(r"add_library\(\s*(\w+)\s+SHARED\s+(.*?)\)", src, re.S):
        libs[m.group(1)] = {t for t in m.group(2).split() if not t.startswith("$")}
    return libs


def check_libraries(registered, reg_files, errs):
    """A class must be registered by a library that also is the one its Java code loads (a registration compiled
    into the wrong library never runs, which only shows up on a device)."""
    libs = cmake_libraries()
    for cls, f in sorted(reg_files.items()):
        rel = str(f.relative_to(CPP_DIR))
        in_libs = {n for n, srcs in libs.items() if rel in srcs}
        if not in_libs:
            errs.append("%s: registered in %s, which is in no CMake SHARED library" % (cls, rel))
            continue
        top = cls.split("$")[0]
        jf = next((p for d in JAVA_DIRS for p in [d / (top.replace(".", "/") + ".java"),
                                                    d / (top.replace(".", "/") + ".kt")] if p.exists()), None)
        loaded = set(re.findall(r'loadLibrary\(\s*"(\w+)"\s*\)', jf.read_text(errors="replace"))) if jf else set()
        if loaded and not (loaded & in_libs):
            errs.append("%s: Java loads %s but the registration (%s) is compiled into %s" % (
                cls, sorted(loaded), rel, sorted(in_libs)))
        LIB_OF[cls] = sorted(in_libs)[0]


LIB_OF = {}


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
    registered, errs, reg_files = registered_tables()
    check_libraries(registered, reg_files, errs)
    decls = {}
    for d in JAVA_DIRS:
        for p in sorted(list(d.rglob("*.java")) + list(d.rglob("*.kt"))):
            for decl in java_decls(p):
                decls.setdefault(decl[0], []).append((decl, p))
                if decl[0] not in registered:
                    declared["Java_" + mangle(decl[0]) + "_" + mangle(decl[1])] = p
    for p in cpp_files():
        for n in c_defs(p):
            defined[n] = p
    for cls, entries in sorted(registered.items()):
        want = sorted((d[1], java_signature(d)) for d, _p in decls.get(cls, []))
        have = sorted((n, sg) for n, sg, _f in entries)
        if not want:
            errs.append("Registered class %s has no native declaration in Java (class missing or moved?)" % cls)
        for e in sorted(set(want) - set(have)):
            errs.append("%s: Java native %s%s is missing from the RegisterNatives table" % (cls, e[0], e[1]))
        for e in sorted(set(have) - set(want)):
            errs.append("%s: table entry %s%s matches no Java native declaration (name or signature)" % (cls, e[0], e[1]))
        if len(have) != len(set(have)) or len(want) != len(set(want)):
            errs.append("%s: duplicate declarations or table entries" % cls)
        for n in defined:
            if n.startswith("Java_" + mangle(cls) + "_"):
                errs.append("Registered class %s still exports %s (%s)" % (cls, n, defined[n].relative_to(ROOT)))
    errs.extend(sorted(set(TYPE_ERRORS)))
    for n in sorted(set(declared) - set(defined) - allow):
        errs.append("Java native without C definition: %s  (%s)" % (n, declared[n].relative_to(ROOT)))
    for n in sorted(set(defined) - set(declared) - allow):
        if any(n.startswith("Java_" + mangle(c) + "_") for c in registered):
            continue
        errs.append("C definition without Java native: %s  (%s)" % (n, defined[n].relative_to(ROOT)))
    for n in sorted(allow - set(declared) - set(defined)):
        errs.append("Stale allowlist entry (matches nothing): %s" % n)
    per_lib = {}
    for c, lib in LIB_OF.items():
        per_lib[lib] = per_lib.get(lib, 0) + len(registered[c])
    print("jni-check: registered per library: " + ", ".join("%s %d" % kv for kv in sorted(per_lib.items())))
    print("jni-check: %d exported-symbol natives, %d C definitions, %d allowlisted, %d registered classes (%d methods)" % (
        len(declared), len(defined), len(allow), len(registered), sum(len(v) for v in registered.values())))
    return errs


if __name__ == "__main__":
    problems = run()
    for e in problems:
        print("ERROR:", e)
    print("jni-check: FAILED" if problems else "jni-check: OK")
    sys.exit(1 if problems else 0)
