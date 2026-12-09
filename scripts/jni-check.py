#!/usr/bin/env python3
"""Compare Java/Kotlin native declarations with their C/C++ bindings in first-party code.

Two binding styles are understood.

1. Exported symbols. Fails (exit 1) when a Java `native` method (or Kotlin `external fun`) has no
   matching Java_<pkg>_<Class>_<method> definition, when a first-party C/C++ Java_ definition has no
   Java declaration. There are no exceptions: every native is bound by a RegisterNatives table, so
   the expected number of exported Java_ symbols is 0.

2. RegisterNatives tables (see app/src/main/cpp/winlator/jni_names.h): a class registered through
   skynet_jni_register_class(env, SKY_JNI_CLASS_X, table, n). The table must list EVERY native
   method the class declares in Java with its exact JNI signature (derived from the Java
   declaration), and no extra entry; the class must not also keep exported Java_ symbols. A wrong
   class name, method name or signature only shows up as an UnsatisfiedLinkError or a failed
   JNI_OnLoad on a device, which no unit test here catches; this checker is that test.

3. By-name coupling (see the header comment of jni_names.h). Every SKY_JNI_CLASS_* macro must name an existing
   Java class (file path, package declaration and simple name); every SKY_JNI_METHOD_/STATIC_METHOD_/FIELD_ macro
   must name a member that the Java class (or a superclass of the project) declares, with exactly that JNI
   signature; every FindClass/GetMethodID/GetStaticMethodID/GetFieldID in first-party C and C++ must take its
   names from such macros (no string literals, right macro kind); and no first-party Java class name string
   literal may appear in C outside jni_names.h. Platform classes (java/, android/) are not checked against Java.

Usage: python3 scripts/jni-check.py
"""
import re
import sys
import pathlib

ROOT = pathlib.Path(__file__).resolve().parent.parent
MAIN = ROOT / "app/src/main"
JAVA_DIRS = [MAIN / "java"]
CPP_DIR = MAIN / "cpp"
VENDORED = {"virglrenderer", "proot", "adrenotools", "patchelf", "third_party", "linux-guest"}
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


NAMES_H = CPP_DIR / "winlator/jni_names.h"
_DEFS = None


def name_defs():
    """{macro: body} of the object-like SKY_JNI_* macros of jni_names.h."""
    global _DEFS
    if _DEFS is None:
        _DEFS = {}
        src = strip_comments(NAMES_H.read_text())
        for m in re.finditer(r"^[ \t]*#define[ \t]+(SKY_JNI_\w+)[ \t]+(.+)$", src, re.M):
            _DEFS[m.group(1)] = m.group(2).strip()
    return _DEFS


def expand(expr, errs):
    """Expands SKY_JNI_* macros and SKY_JNI_L(x) in a C expression made of string literals and commas; returns the
    comma separated parts with adjacent literals concatenated (one string for a signature, two for a member)."""
    defs = name_defs()
    for _ in range(20):
        new = re.sub(r"\bSKY_JNI_L\s*\(([^()]*)\)", lambda m: '"L" ' + m.group(1) + ' ";"', expr)
        new = re.sub(r"\bSKY_JNI_\w+\b", lambda m: defs.get(m.group(0), m.group(0)), new)
        if new == expr:
            break
        expr = new
    parts, cur = [], None
    for t in re.finditer(r'"((?:\\.|[^"\\])*)"|(,)|(\S)', expr):
        if t.group(1) is not None:
            cur = (cur or "") + t.group(1)
        elif t.group(2):
            parts.append(cur)
            cur = None
        else:
            errs.append("Cannot evaluate '%s' (unknown macro or token near '%s')" % (expr.strip(), t.group(3)))
            return ["?"]
    parts.append(cur)
    return ["" if q is None else q for q in parts]


def registered_tables():
    """Returns ({dotted class: [(method, sig, function)]}, [errors], {class: registering file}) from
    skynet_jni_register_class calls."""
    macros, tables, regs, errs, reg_files = {}, {}, [], [], {}
    for p in cpp_files():
        src = strip_comments(p.read_text(errors="replace"))
        for m in re.finditer(r'#define\s+(SKY_JNI_CLASS_\w+)\s+"([^"]+)"', src):
            macros[m.group(1)] = m.group(2)
        for m in re.finditer(r"JNINativeMethod\s+(\w+)\s*\[\s*\]\s*=\s*\{(.*?)\n\};", src, re.S):
            ents = []
            for e in re.finditer(r'\{\s*"([^"]*)"\s*,\s*([^{}]*?)\s*,\s*\(void\s*\*\)\s*(\w+)\s*\}', m.group(2)):
                sig = expand(e.group(2), errs)
                ents.append((e.group(1), sig[0] if len(sig) == 1 else "?", e.group(3)))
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


MOD = r"(?:(?:public|private|protected|static|final|synchronized|native|abstract|default|transient|volatile)\s+)*"
TYPE = r"[\w.<>\[\],? ]+?"


def class_body(src, simple):
    m = re.search(r"\b(?:class|interface|enum)\s+" + re.escape(simple) + r"\b[^{;]*\{", src)
    if not m:
        return None, None
    depth, i = 1, m.end()
    while i < len(src) and depth:
        depth += {"{": 1, "}": -1}.get(src[i], 0)
        i += 1
    return src[m.end():i - 1], src[m.start():m.end()]


def class_members(src, simple):
    """Direct members of a (top-level) Java class: [(kind, name, descriptor parts, static)]. kind is method, field or
    ctor. Returns (members, class header text)."""
    body, head = class_body(src, simple)
    if body is None:
        return None, None
    members, depth, acc, skipping_init = [], 0, "", False

    def flush(text):
        t = re.sub(r"@\w+(?:\([^)]*\))?", " ", text).strip()
        if not t:
            return
        static = bool(re.search(r"\bstatic\b", t))
        m = re.match("^" + MOD + r"(?:<[^>]*>\s*)?(?:(" + TYPE + r")\s+)?(\w+)\s*\(([^)]*)\)\s*(?:throws [\w., ]+)?$", t)
        if m:
            members.append(("ctor" if m.group(1) is None else "method", m.group(2),
                            (m.group(1), split_params(m.group(3))), static))
            return
        t0 = t.split("=")[0].strip()
        m = re.match("^" + MOD + "(" + TYPE + r")\s+(\w+)$", t0)
        if m:
            members.append(("field", m.group(2), (m.group(1), []), static))

    for ch in body:
        if ch == "{":
            if depth == 0:
                if "=" in acc:
                    skipping_init = True
                else:
                    flush(acc)
                    acc = ""
            depth += 1
        elif ch == "}":
            depth -= 1
            if depth == 0 and not skipping_init:
                acc = ""
        elif depth == 0:
            if ch == ";":
                flush(acc)
                acc, skipping_init = "", False
            else:
                acc += ch
    return members, head


def java_class_file(dotted):
    for d in JAVA_DIRS:
        for ext in (".java", ".kt"):
            f = d / (dotted.replace(".", "/") + ext)
            if f.exists():
                return f
    return None


def find_member(dotted, kind, name, depth=0):
    """Returns [(JNI signature, static)] of the members called name declared in the Java class or, failing that, in a
    project superclass; None when there is none. kind is method, ctor or field."""
    f = java_class_file(dotted)
    if f is None or f.suffix != ".java" or depth > 8:
        return None
    src = strip(f.read_text(errors="replace"))
    pkg = re.search(r"^\s*package\s+([\w.]+)", src, re.M).group(1)
    imports = {}
    for im in re.finditer(r"^\s*import\s+([\w.]+)\s*;", src, re.M):
        imports[im.group(1).rsplit(".", 1)[1]] = im.group(1)
    simple = dotted.rsplit(".", 1)[1]
    members, head = class_members(src, simple)
    found = []
    for k, n, (ret, params), static in members or []:
        if k == kind and n == name:
            if kind == "field":
                sig = descriptor(ret, imports, pkg)
            else:
                sig = "(" + "".join(descriptor(" ".join(re.sub(r"@\w+", "", q).replace("final ", " ").split()[:-1]),
                                                imports, pkg) for q in params) + ")" + \
                      ("V" if kind == "ctor" else descriptor(ret, imports, pkg))
            found.append((sig, static))
    if found:
        return found
    sup = re.search(r"\bextends\s+([\w.]+)", head or "")
    if sup:
        t = sup.group(1)
        fqn = t if "." in t else imports.get(t) or (pkg + "." + t)
        return find_member(fqn, kind, name, depth + 1)
    return None


CALLS = {"GetMethodID": "METHOD", "GetStaticMethodID": "STATIC_METHOD", "GetFieldID": "FIELD",
         "GetStaticFieldID": "STATIC_FIELD", "LOAD_METHOD_ID": "METHOD", "LOAD_FIELD_ID": "FIELD"}


def call_args(src, start):
    """Top-level comma separated arguments of the call whose '(' is at src[start]."""
    depth, args, cur = 0, [], ""
    for i in range(start, len(src)):
        ch = src[i]
        if ch in "([{":
            depth += 1
            if depth == 1:
                continue
        elif ch in ")]}":
            depth -= 1
            if depth == 0:
                args.append(cur.strip())
                return args
        if ch == "," and depth == 1:
            args.append(cur.strip())
            cur = ""
        else:
            cur += ch
    return args


def in_define(src, pos):
    """True when src[pos] lies in a preprocessor #define (including backslash continuation lines)."""
    start = src.rfind("\n", 0, pos) + 1
    while True:
        if src[start:].lstrip().startswith("#define"):
            return True
        if start == 0 or not src[:start - 1].endswith("\\"):
            return False
        start = src.rfind("\n", 0, start - 1) + 1


def check_by_name(errs):
    """Class macros, member macros and the lookups that use them. Returns (class macros, member macros) counts."""
    defs = name_defs()
    used = set()
    classes = {k: v.strip('"') for k, v in defs.items() if k.startswith("SKY_JNI_CLASS_")}
    members = {k: v for k, v in defs.items() if re.match(r"SKY_JNI_(STATIC_)?(METHOD|FIELD)_", k)}
    nm = NAMES_H.relative_to(ROOT)
    for macro, lit in sorted(classes.items()):
        if not re.fullmatch(r'"[\w$/]+"', defs[macro]):
            errs.append("%s: %s must be one plain string literal" % (nm, macro))
        if lit.startswith(("java/", "android/")):
            continue
        dotted = lit.replace("/", ".")
        f = java_class_file(dotted)
        if f is None:
            errs.append("%s: class %s (%s) does not exist in the Java sources (moved or renamed?)" % (nm, lit, macro))
            continue
        src = strip(f.read_text(errors="replace"))
        pkg = re.search(r"^\s*package\s+([\w.]+)", src, re.M)
        simple = dotted.rsplit(".", 1)[1]
        if not pkg or pkg.group(1) != dotted.rsplit(".", 1)[0]:
            errs.append("%s: %s: package declaration of %s does not match the path" % (nm, macro, f.relative_to(ROOT)))
        if not re.search(r"\b(?:class|interface|enum|object)\s+" + re.escape(simple) + r"\b", src):
            errs.append("%s: %s: %s declares no class %s" % (nm, macro, f.relative_to(ROOT), simple))
    for macro, body in sorted(members.items()):
        m = re.fullmatch(r"SKY_JNI_(STATIC_)?(METHOD|FIELD)_(\w+?)__(\w+)", macro)
        if not m:
            errs.append("%s: member macro %s does not follow SKY_JNI_[STATIC_]METHOD|FIELD_<CLASS>__<NAME>" % (nm, macro))
            continue
        want_static, kind, cmacro = bool(m.group(1)), m.group(2).lower(), "SKY_JNI_CLASS_" + m.group(3)
        if cmacro not in classes:
            errs.append("%s: %s refers to unknown class macro %s" % (nm, macro, cmacro))
            continue
        parts = expand(body, errs)
        if len(parts) != 2:
            errs.append("%s: %s must expand to \"name\", \"signature\"" % (nm, macro))
            continue
        name, sig = parts
        lit = classes[cmacro]
        if lit.startswith(("java/", "android/")):
            continue
        dotted = lit.replace("/", ".")
        if java_class_file(dotted) is None:
            continue  # reported above
        if java_class_file(dotted).suffix != ".java":
            errs.append("%s: %s: members of Kotlin classes are not checked, add support" % (nm, macro))
            continue
        k = "ctor" if name == "<init>" else kind
        found = find_member(dotted, k, dotted.rsplit(".", 1)[1] if k == "ctor" else name)
        if not found:
            errs.append("%s: %s: %s has no %s %s (renamed or removed?)" % (
                nm, macro, dotted, "constructor" if k == "ctor" else kind, name))
        elif sig not in {s for s, _st in found}:
            errs.append("%s: %s: %s.%s has signature %s in Java, the macro says %s" % (
                nm, macro, dotted, name, " or ".join(sorted({s for s, _st in found})), sig))
        elif want_static and not any(st for s, st in found if s == sig):
            errs.append("%s: %s: %s.%s is not static in Java" % (nm, macro, dotted, name))
        elif not want_static and k != "ctor" and all(st for s, st in found if s == sig):
            errs.append("%s: %s: %s.%s is static in Java, use the STATIC_ macro kind" % (nm, macro, dotted, name))
    # lookups in C and C++
    raw = re.compile(r"com[/.](?:winlator|skynet)", re.I)
    for p in cpp_files():
        if p == NAMES_H:
            continue
        rel = p.relative_to(ROOT)
        src = strip_comments(p.read_text(errors="replace"))
        for lit in re.finditer(r'"(?:\\.|[^"\\\n])*"', src):
            if raw.search(lit.group(0)):
                line = src.count("\n", 0, lit.start()) + 1
                errs.append("%s:%d: raw first-party class name literal %s; add a SKY_JNI_CLASS_* macro to "
                            "jni_names.h and use it (and SKY_JNI_L() inside signatures)" % (rel, line, lit.group(0)))
        for m in re.finditer(r"\b(FindClass|GetMethodID|GetStaticMethodID|GetFieldID|GetStaticFieldID|LOAD_METHOD_ID|"
                             r"LOAD_FIELD_ID)\s*\(", src):
            line = src.count("\n", 0, m.start()) + 1
            if in_define(src, m.start()):
                continue  # the LOAD_*_ID helper macros themselves
            args = call_args(src, m.end() - 1)
            func = m.group(1)
            prefix = "SKY_JNI_CLASS_" if func == "FindClass" else "SKY_JNI_%s_" % CALLS[func]
            if func == "FindClass" and p.name == "jni_register.c":
                continue  # the registration helper: its name argument is checked at every call site below
            # C passes (env, cls, ...), C++ (cls, ...): the macro, which stands for name and signature, is the last argument
            last = args[-1] if args else ""
            if any(a.startswith('"') for a in args) or not (re.fullmatch(r"\w+", last) and last.startswith(prefix)
                                                           and last in defs):
                errs.append("%s:%d: %s must take its name%s from a %s* macro of jni_names.h, not from %s" % (
                    rel, line, func, "" if func == "FindClass" else " and signature", prefix, ", ".join(args[1:] or args)))
            else:
                used.add(last)
        for m in re.finditer(r"skynet_jni_register_class\s*\(", src):
            args = call_args(src, m.end() - 1)
            if src[max(0, m.start() - 8):m.start()].strip().endswith("int") or len(args) < 4:
                continue  # the definition or a declaration
            if args[1] in defs and args[1].startswith("SKY_JNI_CLASS_"):
                used.add(args[1])
            else:
                errs.append("%s:%d: skynet_jni_register_class must take its class from a SKY_JNI_CLASS_* macro, not %s" % (
                    rel, src.count("\n", 0, m.start()) + 1, args[1]))
    for macro in members:  # a class that is only the owner of used member macros (platform classes) is used too
        if macro in used:
            used.add("SKY_JNI_CLASS_" + re.fullmatch(r"SKY_JNI_(?:STATIC_)?(?:METHOD|FIELD)_(\w+?)__\w+", macro).group(1))
    for macro in sorted(set(classes) | set(members)):
        if macro not in used:
            errs.append("%s: %s is not used by any lookup or registration (remove it)" % (nm, macro))
    return len(classes), len(members)


LIB_OF = {}


def run():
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
    n_classes, n_members = check_by_name(errs)
    errs.extend(sorted(set(TYPE_ERRORS)))
    for n in sorted(set(declared) - set(defined)):
        errs.append("Java native without C definition: %s  (%s)" % (n, declared[n].relative_to(ROOT)))
    for n in sorted(set(defined) - set(declared)):
        if any(n.startswith("Java_" + mangle(c) + "_") for c in registered):
            continue
        errs.append("C definition without Java native: %s  (%s)" % (n, defined[n].relative_to(ROOT)))
    per_lib = {}
    for c, lib in LIB_OF.items():
        per_lib[lib] = per_lib.get(lib, 0) + len(registered[c])
    print("jni-check: registered per library: " + ", ".join("%s %d" % kv for kv in sorted(per_lib.items())))
    print("jni-check: %d exported-symbol natives, %d C definitions, %d registered classes (%d methods)" % (
        len(declared), len(defined), len(registered), sum(len(v) for v in registered.values())))
    print("jni-check: by-name coupling: %d class macros, %d member macros checked" % (n_classes, n_members))
    return errs


if __name__ == "__main__":
    problems = run()
    for e in problems:
        print("ERROR:", e)
    print("jni-check: FAILED" if problems else "jni-check: OK")
    sys.exit(1 if problems else 0)
