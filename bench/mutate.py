#!/usr/bin/env python3
"""Plants one bug at a time in research/HashMap.java and checks that research.Fuzz notices. usage: bench/mutate.py [bug ...]   (about 2 minutes for all)
A bug that is "NOT CAUGHT" means a hole in the fuzzer. "ANCHOR" means the source has changed: adapt the replacement below."""
import concurrent.futures, os, shutil, subprocess, sys
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC, OUT = ROOT + '/src/main/java/research/', ROOT + '/target/mutants/'
ENV = {k: v for k, v in os.environ.items() if k not in ('JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS')}
BUGS = {
 'link_off': ('mt[last] = (mt[last] & ~mask) | (f - mask + 1);', 'mt[last] = (mt[last] & ~mask) | (f - mask);'),
 'stale_arrays': ('            int[] mt = meta; // here, because add may have replaced them by longer ones\n            Object[] t = cells;\n', ''),
 'free_list': ('            mt[e] = mt[f];\n        else if ((f', '            mt[e] = 0;\n        else if ((f'),
 'lone_tree': ('if (e.next == null) // java', 'if (false) // java'),
 'head_xor': ('changeHead(mt, t, h, (c + 1) ^ (link - 1));', 'changeHead(mt, t, h, c + 1);'),
 'repeat': ('0x10001, 0x1010101', '0x1, 0x1010101'),
 'holes': ('            while (smallLink(mt, n) != 0)\n                ++n;\n        }\n        return n;', '            n = 0;\n        }\n        return n;'),
 'iter_moved': ('if (same && moved >= 0 && moved == nextCell)', 'if (false)'),
 'iter_group': ('bits = index < base + 64 ? occupied(mt, base, cap) & (-1L << index) : 0;', 'bits = occupied(mt, base, cap) & (-1L << index);'),
 'traverse_end': ('                    hi = 0;\n', '                    ;\n'),
 'moved_result': ('return n;\n        }\n        else\n            set(mt, t, c, 0, null, null);', 'return ABSENT;\n        }\n        else\n            set(mt, t, c, 0, null, null);'),
 'copy_changed_key': ('if ((newHash = hash(t[c << 1])) != stored) {', 'if ((newHash = hash(t[c << 1])) != stored && false) {'),
 'copy_long_chain': ('if (++n > TREEIFY_THRESHOLD)', 'if (++n > 100)'),
 'first_link': ('setSmallLink(mt, c, first + 2);', 'setSmallLink(mt, c, 1);'),
 'threshold': ('if (++size > threshold || n >= TREEIFY_THRESHOLD)\n            addAndGrow(h, c,', 'if (++size >= threshold || n >= TREEIFY_THRESHOLD)\n            addAndGrow(h, c,'),
 'entry_moved': ('Object v = inPlace(t) ? t[slot + 1] : map.getSame(hash, key, (V)value);', 'Object v = inPlace(t) ? t[slot + 1] : value;'),
 'leaked_reference': ('            set(mt, t, c, mt[n], t[n << 1], t[(n << 1) + 1]);\n            release(mt, t, n);', '            set(mt, t, c, mt[n], t[n << 1], t[(n << 1) + 1]);\n            mt[n] = mt[mt.length - 1]; mt[mt.length - 1] = n;'),
 'integers_put': ('        noteKey(key);\n        ++modCount;\n        if (++size > threshold || n >= TREEIFY_THRESHOLD)\n            addAndGrow(h, c,', '        ++modCount;\n        if (++size > threshold || n >= TREEIFY_THRESHOLD)\n            addAndGrow(h, c,'),
 'integers_small': ('        noteKey(key);\n        ++modCount;\n        if (++size > threshold || n >= TREEIFY_THRESHOLD)\n            addAndGrow(h, last,', '        ++modCount;\n        if (++size > threshold || n >= TREEIFY_THRESHOLD)\n            addAndGrow(h, last,'),
 'integers_bin': ('        noteKey(key);\n        Object[] t = cells;', '        Object[] t = cells;'),
 'integers_compute': ('        noteKey(key);\n        int[] mt = meta;', '        int[] mt = meta;'),
 'integers_copy': ('                    loadFactor = o.loadFactor;\n', ''),
 'integers_other_key': ('(loadFactor > 0 && key instanceof Integer)', '(loadFactor > 0)'),
 'integers_null_key': ('if (!(key instanceof Integer) && loadFactor > 0)', 'if (key != null && !(key instanceof Integer) && loadFactor > 0)'),
 'same_hash_large': ('return link <= 1 ? ABSENT : findFurther(mt, h, key, link);\n    }\n\n    /** Continues find in a small', 'return ABSENT;\n    }\n\n    /** Continues find in a small'),
 'same_hash_small': ('        if (mt.length <= SMALL)\n            return findSmallFurther(mt, h, key, c);\n        int link', '        if (mt.length <= SMALL)\n            return ABSENT;\n        int link'),
 'packed_chain': ('if ((c = nextCell) >= 0 && (b = smallLink(mt, c)) != 1) {', 'if ((c = nextCell) >= 0 && (b = smallLink(mt, c)) != 1 && b != 5) {'),
 'packed_relocate': ('index = 1 + (mt[SMALL_HEAD + c] & (cap - 1));', 'index = mt[SMALL_HEAD + c] & (cap - 1);'),
 'packed_heads': ('& (-1L >>> (64 - (cap << 2)));', ';'),
 'packed_order': ('                c = ((links >>> ((c - 1) << 2)) & 15) - 1; // links', '                c = 0; // links'),
 'packed_visit_next': ('n >= 0 && (nh & (cap - 1)) == b, nh, nk)', 'n >= 0, nh, nk)'),
 'packed_visit_rest': ('traverse(what, f, b + 1, capacity() == cap ? cap : 0,', 'traverse(what, f, b + 1, cap,'),
 'packed_copy_equal': ('                    if (mt[SMALL_HEAD + last] == h)\n', '                    if (false)\n'),
 'packed_copy_hash': ('            if ((h = hash(k)) != om[SMALL_HEAD + c])\n                return failed | (h & 0xFFFFFFFFL);', '            h = om[SMALL_HEAD + c];'),
 'packed_copy_links': ('links += (long)(i + 1) << (last << 2);', 'links += (long)i << (last << 2);'),
 'packed_copy_integers': ('loadFactor = Math.copySign(loadFactor, o.loadFactor);', ''),
 'clear_free_list': ('                mt[n - 2] = mask(mt) + 1;\n                mt[n - 1] = 0;', '                mt[n - 2] = mask(mt) + 1;'),
}
source = open(SRC + 'HashMap.java').read()

def run(cmd, d): return subprocess.run(cmd, cwd=d, capture_output=True, text=True, env=ENV)

def plant(name):
    old, new = BUGS[name]
    if source.count(old) != 1: return name, f'ANCHOR found {source.count(old)} times'
    d = OUT + name
    shutil.rmtree(d, ignore_errors=True); os.makedirs(d + '/research')
    text = source.replace(old, new)
    if name == 'stale_arrays':
        text = text.replace('        // Whether a cell is occupied and whether its chain continues are coin tosses', '        int[] mt = meta; Object[] t = cells;\n        // Whether', 1)
    open(d + '/research/HashMap.java', 'w').write(text); shutil.copy(SRC + 'Fuzz.java', d + '/research/')
    c = run(['javac', '-nowarn', '-d', 'classes', 'research/HashMap.java', 'research/Fuzz.java'], d)
    if c.returncode: return name, 'DOES NOT COMPILE ' + c.stderr[:300]
    r = run(['timeout', '60', 'java', '-Xmx400m', '-ea', '--add-opens', 'java.base/java.util=ALL-UNNAMED', '-cp', 'classes', 'research.Fuzz', '250', '2000', '0'], d)
    if not r.returncode: return name, 'NOT CAUGHT'
    return name, 'caught: ' + ((r.stderr.split('Error: ', 1) + ['timeout or other failure'])[1].split('\n')[0][:70])

bad = 0
with concurrent.futures.ThreadPoolExecutor(int(os.environ.get('JOBS', '3'))) as pool:
    for name, result in pool.map(plant, sys.argv[1:] or BUGS):
        print(f'{name:18} {result}', flush=True); bad += not result.startswith('caught')
sys.exit(bad > 0)
