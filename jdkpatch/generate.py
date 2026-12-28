#!/usr/bin/env python3
"""Generates the java.util sources of a java.base that uses research.HashMap as java.util.HashMap.

Writes target/jdkpatch/src/java.base/java/util/{HashMap,LinkedHashMap}.java from
  src/main/java/research/HashMap.java                  (the new HashMap)
  upstream/src/java.base/share/classes/java/util/      (jdk-25+36 HashMap and LinkedHashMap)

LinkedHashMap still extends HashMap, but keeps its mappings in a copy of upstream's node table that
it declares itself, and overrides every public method that would touch HashMap's storage.
Every edit below must apply an exact number of times, so that a change of either input is noticed.

Standard library only.
"""
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
RESEARCH = ROOT / "src/main/java/research/HashMap.java"
UPSTREAM = ROOT / "upstream/src/java.base/share/classes/java/util"
OUT = ROOT / "target/jdkpatch/src/java.base/java/util"


def die(msg):
    sys.exit("generate.py: " + msg)


def sub(text, old, new, count=1):
    """Literal replacement that must match exactly `count` times."""
    n = text.count(old)
    if n != count:
        die(f"expected {count} occurrence(s), found {n}: {old!r}")
    return text.replace(old, new)


def resub(text, pattern, new, count):
    text, n = re.subn(pattern, new, text, flags=re.M)
    if n != count:
        die(f"expected {count} match(es), found {n}: {pattern!r}")
    return text


# ---------------------------------------------------------------- splitting a class into members

def members(source):
    """The top-level members of the first top-level class of `source`, each with its comments,
    as (declaration, text) pairs; declaration is the code up to the first '{' or ';' with
    comments and annotations removed."""
    i, n = 0, len(source)
    depth, start, code = 0, None, []
    result = []
    in_body = False
    header_end_seen = False
    parens = 0
    init = False  # inside a field initializer
    while i < n:
        c = source[i]
        two = source[i:i + 2]
        if two == "//":
            j = source.find("\n", i)
            i = n if j < 0 else j
            continue
        if two == "/*":
            i = source.index("*/", i + 2) + 2
            continue
        if c in "\"'":
            j = i + 1
            while source[j] != c:
                j += 2 if source[j] == "\\" else 1
            if in_body and depth == 1:
                code.append(source[i:j + 1])
            i = j + 1
            continue
        if not in_body:
            if c == "{":
                in_body, depth, start = True, 1, i + 1
            i += 1
            continue
        if depth == 1:
            code.append(c)
        if c == "(":
            parens += 1
        elif c == ")":
            parens -= 1
        elif c == "=" and depth == 1 and parens == 0:
            init = True
        elif c == "{":
            depth += 1
        elif c == "}":
            depth -= 1
            if depth == 0:
                break
        if parens == 0 and depth == 1 and (c == ";" or (c == "}" and not init)):
            decl = "".join(code)
            decl = re.sub(r"@[\w.]+(\s*\((?:[^()]|\([^()]*\))*\))?", " ", decl)
            decl = " ".join(decl.split()).rstrip("{;} ").strip()
            result.append((decl, source[start:i + 1]))
            start, code, init = i + 1, [], False
        i += 1
    return result


def member_name(decl):
    """('class', X), ('method', name, parameter types) or ('field', name)."""
    head = decl.split("=")[0]
    m = re.search(r"\b(class|interface|record)\s+(\w+)", head)
    if m and "(" not in head[:m.start()]:
        return ("class", m.group(2))
    m = re.search(r"(\w+)\s*\(", head)
    if m:
        depth, j = 1, m.end()
        while depth:
            depth += {"(": 1, ")": -1}.get(head[j], 0)
            j += 1
        params = head[m.end():j - 1]
        types, level, cur = [], 0, ""
        for ch in params + ",":
            if ch == "," and level == 0:
                if cur.strip():
                    words = cur.strip().rsplit(" ", 1)[0]
                    types.append(re.sub(r"<.*>", "", words).replace("final ", "").strip())
                cur = ""
                continue
            level += {"<": 1, ">": -1}.get(ch, 0)
            cur += ch
        return ("method", m.group(1), tuple(types))
    return ("field", head.split()[-1])


# ---------------------------------------------------------------- HashMap

def generate_hashmap():
    s = RESEARCH.read_text()
    s = sub(s, "package research;", "package java.util;")
    # Lines only for the stand-alone version, and lines only for java.base.
    s = resub(s, r"^.*//@research.*\n", "", 2)
    s = resub(s, r"//@base ", "", 1)
    # AbstractMap's package-private fields replace the stand-alone version's own.
    s = resub(s, r"\bkeySetView\b", "keySet", 3)
    s = resub(s, r"\bvaluesView\b", "values", 3)
    s = resub(s, r"^import java\.util\.(?!function\.)\w+;\n", "", 12)
    # capacity() is called by HashSet.writeObject and must be overridable by LinkedHashMap.
    s = sub(s, "    final int capacity() {", "    int capacity() {")

    # clone, writeObject and readObject hand the mappings to hooks that LinkedHashMap overrides.
    s = sub(s, "result.putMapEntries(this, true);", "result.internalCloneFrom(this);")
    # The body of writeObject that writes the mappings moves into a hook.
    found = re.findall(r"        s\.writeInt\(size\);\n(.*?\n)    }\n\n    @java\.io\.Serial\n    private void readObject", s, flags=re.S)
    if len(found) != 1:
        die("writeObject not recognised")
    entries = found[0]
    s = sub(s, "        s.writeInt(size);\n" + entries, "        s.writeInt(size);\n        internalWriteEntries(s);\n")
    s = sub(s, """            threshold = cap;
            resize();
            for (int i = 0; i < mappings; i++) {
                K key = (K)s.readObject();
                V value = (V)s.readObject();
                putVal(hash(key), key, value, false);
            }
""", """            internalReadEntries(s, cap, mappings);
""")
    hooks = ("""    /* ---------------- Added by jdkpatch: package-private hooks -------------- */

    /** Fills this new clone with the mappings of the original. Overridden by LinkedHashMap. */
    void internalCloneFrom(HashMap<K,V> original) {
        putMapEntries(original, true);
    }

    /** Called only from writeObject. Overridden by LinkedHashMap. */
    void internalWriteEntries(java.io.ObjectOutputStream s) throws IOException {
        int buckets = capacity();
""" + entries + """    }

    /** Called only from readObject, with mappings > 0. Overridden by LinkedHashMap. */
    void internalReadEntries(ObjectInputStream s, int cap, int mappings) throws IOException, ClassNotFoundException {
        threshold = cap;
        resize();
        for (int i = 0; i < mappings; i++) {
            K key = (K)s.readObject();
            V value = (V)s.readObject();
            putVal(hash(key), key, value, false);
        }
    }

    /** For HashSet.toArray; overridden by LinkedHashMap. */
    <T> T[] keysToArray(T[] a) {
        return toArray(a, 0);
    }

""")
    s = sub(s, "    /* ---------------- Iterators -------------- */\n",
            hooks + "    /* ---------------- Iterators -------------- */\n")
    return s


# ---------------------------------------------------------------- LinkedHashMap

# Members of upstream HashMap that LinkedHashMap needs for its own node table.
COPIED = [
    ("class", "Node"),
    ("field", "table"),
    ("method", "putMapEntries", ("Map", "boolean")),
    ("method", "getNode", ("Object",)),
    ("method", "containsKey", ("Object",)),
    ("method", "put", ("K", "V")),
    ("method", "putVal", ("int", "K", "V", "boolean", "boolean")),
    ("method", "resize", ()),
    ("method", "treeifyBin", ("Node[]", "int")),
    ("method", "putAll", ("Map",)),
    ("method", "remove", ("Object",)),
    ("method", "removeNode", ("int", "Object", "Object", "boolean", "boolean")),
    ("method", "clear", ()),
    ("method", "putIfAbsent", ("K", "V")),
    ("method", "remove", ("Object", "Object")),
    ("method", "replace", ("K", "V", "V")),
    ("method", "replace", ("K", "V")),
    ("method", "computeIfAbsent", ("K", "Function")),
    ("method", "computeIfPresent", ("K", "BiFunction")),
    ("method", "compute", ("K", "BiFunction")),
    ("method", "merge", ("K", "V", "BiFunction")),
    ("method", "capacity", ()),
    ("class", "TreeNode"),
]


def generate_linkedhashmap():
    hm = (UPSTREAM / "HashMap.java").read_text()
    found = {}
    for decl, text in members(hm):
        key = member_name(decl)
        if key in COPIED:
            if key in found:
                die(f"ambiguous member {key}")
            found[key] = text
    missing = [k for k in COPIED if k not in found]
    if missing:
        die(f"not found in upstream HashMap: {missing}")
    copy = "".join(found[k] for k in COPIED)

    # Names that would clash with final or differently typed members of the new HashMap.
    copy = resub(copy, r"\bresize\(", "resizeTable(", copy.count("resize("))
    copy = resub(copy, r"\bputMapEntries\b", "putEntries", copy.count("putMapEntries"))
    copy = sub(copy, "public void clear() {", "private void clearTable() {")
    copy = sub(copy, "    final int capacity() {", "    @Override\n    int capacity() {")
    # Tree bins call back into the map that owns them.
    copy = resub(copy, r"\bHashMap<K,V> map\b", "LinkedHashMap<K,V> map", copy.count("HashMap<K,V> map"))

    added = """
    /* ---------------- Hooks of HashMap (clone, serialization) -------------- */

    @Override
    void internalCloneFrom(HashMap<K,V> original) {
        putEntries(original, false);
    }

    @Override
    @SuppressWarnings({"rawtypes","unchecked"})
    void internalReadEntries(java.io.ObjectInputStream s, int cap, int mappings)
        throws IOException, ClassNotFoundException {
        float ft = (float)cap * loadFactor;
        threshold = ((cap < MAXIMUM_CAPACITY && ft < MAXIMUM_CAPACITY) ?
                     (int)ft : Integer.MAX_VALUE);
        table = (Node<K,V>[])new Node[cap];
        for (int i = 0; i < mappings; i++) {
            K key = (K) s.readObject();
            V value = (V) s.readObject();
            putVal(hash(key), key, value, false, false);
        }
    }
"""

    s = (UPSTREAM / "LinkedHashMap.java").read_text()
    s = sub(s, "static class Entry<K,V> extends HashMap.Node<K,V> {",
            "static class Entry<K,V> extends Node<K,V> {")
    # HashMap.clear() knows nothing of the node table.
    s = sub(s, "        super.clear();\n        head = tail = null;",
            "        clearTable();\n        head = tail = null;")
    s = sub(s, "    void reinitialize() {\n        super.reinitialize();\n",
            "    @Override\n    void reinitialize() {\n        super.reinitialize();\n        table = null;\n")
    s = sub(s, "        putMapEntries(m, false);", "        putEntries(m, false);")
    end = s.rindex("\n}")
    s = (s[:end] + "\n"
         + "\n    /* ================================================================\n"
         + "     * Added by jdkpatch: the node table, copied from jdk-25+36 HashMap.java\n"
         + "     * (same licence header as this file, Copyright (c) 1997, 2025, Oracle).\n"
         + "     * java.util.HashMap, the superclass, no longer has one.\n"
         + "     * ================================================================ */\n"
         + added + copy + s[end:])
    s = sub(s, "package java.util;\n",
            "package java.util;\n\nimport java.lang.reflect.ParameterizedType;\nimport java.lang.reflect.Type;\n")
    return s


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    (OUT / "HashMap.java").write_text(generate_hashmap())
    (OUT / "LinkedHashMap.java").write_text(generate_linkedhashmap())
    print("generated", OUT)


if __name__ == "__main__":
    main()
