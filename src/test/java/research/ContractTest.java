package research;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.*;

/**
 * Contract tests that the fuzzer does not cover, with java.util.HashMap as the oracle: every scenario runs against both maps and the
 * outcome (results, exceptions with messages, log of the calls into user code, contents, capacity and order) must be identical.
 * usage: ContractTest [limits]; "limits" expects a research.HashMap built with a tiny MAX_CELLS (see bench/contract.sh).
 */
@SuppressWarnings({"unchecked", "rawtypes"})
public class ContractTest {

    /* ---------------- Instrumented user objects ---------------- */

    static final StringBuilder LOG = new StringBuilder();
    static boolean logging;
    /** If positive, the fuse-th logged call of hashCode, equals or compareTo throws. */
    static int fuse;

    /** Whether only hashCode calls count down the fuse: for copy and clone, which may call equals less often. */
    static boolean hashFuse;

    static void call(String s) {
        if (!logging) return;
        LOG.append(s).append(' ');
        if (fuse > 0 && (!hashFuse || s.matches("h\\d+")) && --fuse == 0) throw new IllegalStateException("boom " + s);
    }

    static class K implements Serializable {
        final int id, h;
        K(int id, int h) { this.id = id; this.h = h; }
        @Override public int hashCode() { call("h" + id); return h; }
        @Override public boolean equals(Object o) {
            call("eq(" + id + "," + (o instanceof K k ? "" + k.id : o == null ? "null" : o.getClass().getName()) + ")");
            return o instanceof K k && k.id == id;
        }
        @Override public String toString() { return "K" + id; }
    }

    static class C extends K implements Comparable<C> {
        C(int id, int h) { super(id, h); }
        @Override public int compareTo(C o) { call("cmp(" + id + "," + o.id + ")"); return Integer.compare(id, o.id); }
    }

    static class V implements Serializable {
        final String s;
        V(String s) { this.s = s; }
        @Override public int hashCode() { call("vh" + s); return s.hashCode(); }
        @Override public boolean equals(Object o) { call("veq(" + s + "," + o + ")"); return o instanceof V v && v.s.equals(s); }
        @Override public String toString() { return s; }
    }

    /* ---------------- The two implementations ---------------- */

    static final class Impl {
        final boolean jdk;
        Impl(boolean jdk) { this.jdk = jdk; }
        <A, B> Map<A, B> make() { return jdk ? new java.util.HashMap<>() : new research.HashMap<>(); }
        <A, B> Map<A, B> make(int c) { return jdk ? new java.util.HashMap<>(c) : new research.HashMap<>(c); }
        <A, B> Map<A, B> make(int c, float lf) { return jdk ? new java.util.HashMap<>(c, lf) : new research.HashMap<>(c, lf); }
        <A, B> Map<A, B> copy(Map<A, B> m) { return jdk ? new java.util.HashMap<>(m) : new research.HashMap<>(m); }
        <A, B> Map<A, B> sized(int n) { return jdk ? java.util.HashMap.newHashMap(n) : research.HashMap.newHashMap(n); }
    }

    static Map cloneOf(Map m) {
        return (Map)(m instanceof java.util.HashMap h ? h.clone() : ((research.HashMap)m).clone());
    }

    /* ---------------- Comparing ---------------- */

    static final Map<String, Integer> failures = new LinkedHashMap<>();
    static int checks;

    static String error(Throwable e) {
        String msg = e.getMessage();
        // Messages of implicit NullPointerExceptions describe the code that threw them, and are not part of the contract.
        if (e instanceof NullPointerException && msg != null && msg.startsWith("Cannot ")) msg = null;
        return "!" + e.getClass().getSimpleName() + "(" + msg + ")";
    }

    static Object attempt(Supplier<Object> s) {
        try { return s.get(); } catch (Throwable e) { return error(e); }
    }

    static String outcome(Function<Impl, Object> scenario, boolean jdk) {
        LOG.setLength(0);
        fuse = 0;
        logging = false;
        Object r = attempt(() -> scenario.apply(new Impl(jdk)));
        logging = false;
        // Accepted: the message of an ArrayStoreException comes from the VM, and compiled code leaves it out.
        r = String.valueOf(r).replaceAll("!ArrayStoreException\\([^)]*\\)", "!ArrayStoreException");
        // Accepted: an ArrayStoreException names the class of the entry, which is not the JDK's node class.
        return String.valueOf(r).replace("research.HashMap", "java.util.HashMap").replace("HashMap$CellEntry", "HashMap$Node");
    }

    static int accepted;

    static void check(String name, Function<Impl, Object> scenario) {
        check(name, scenario, false);
    }

    /**
     * name is "group|detail"; only the first two mismatches of a group are printed. fewerEquals marks the accepted difference of copy,
     * clone (no insertion, hence no comparisons) and iterator removal (the cell is known, no search): research may leave out calls of
     * equals and compareTo, but may not add or reorder any, and everything else must be identical.
     */
    static void check(String name, Function<Impl, Object> scenario, boolean fewerEquals) {
        checks++;
        String a = outcome(scenario, true), b = outcome(scenario, false);
        if (a.equals(b)) return;
        if (fewerEquals && onlyFewerEquals(a, b)) {
            accepted++;
            return;
        }
        if ((name.contains("by clear|") || name.startsWith("spliterator ")) && onlyFewerVisits(a, b)) {
            fewerVisits++;
            return;
        }
        String group = name.substring(0, (name + "|").indexOf('|'));
        if (failures.merge(group, 1, Integer::sum) <= Integer.getInteger("shown", 2)) {
            int i = 0;
            while (i < a.length() && i < b.length() && a.charAt(i) == b.charAt(i)) i++;
            int from = Math.max(0, i - 120);
            System.out.println("MISMATCH " + name + "\n  jdk:      " + clip(a, from) + "\n  research: " + clip(b, from));
        }
    }

    static boolean onlyFewerEquals(String jdk, String research) {
        String[] a = jdk.split(" "), b = research.split(" ");
        int j = 0;
        for (String x : a)
            if (j < b.length && x.equals(b[j])) j++;
            else if (!x.matches("(eq|cmp)\\(.*\\)")) return false;
        return j == b.length;
    }

    static int fewerVisits;

    /**
     * Accepted (docs/design/03-overflow-cells.md): if the map is cleared during a traversal, or the next mapping of a spliterator is removed, java.util.HashMap still
     * visits the removed nodes, and those behind them in the same bucket, before it throws the ConcurrentModificationException. Research may leave out the
     * latter, and may show an older value (v) for a removed mapping than the last one (R). What a spliterator does after it has thrown that exception
     * is not compared. The map must always be the same afterwards (last part).
     */
    static boolean onlyFewerVisits(String jdk, String research) {
        String[] a = jdk.split(";(?!lf=)|;(?=lf=)|  after "), b = research.split(";(?!lf=)|;(?=lf=)|  after ");
        if (a.length != b.length || !a[a.length - 1].equals(b[b.length - 1])) return false;
        for (int i = 0; i < a.length - 1; i++) {
            String cme = "!ConcurrentModificationException(null)";
            if (a[i].equals(b[i])) {
                if (a[i].startsWith(cme)) return true;
                continue;
            }
            if (!a[i].startsWith(cme) || !b[i].startsWith(cme)) return false;
            List<String> rest = new ArrayList<>(List.of(a[i].split("[ ,]+")));
            for (String x : b[i].split("[ ,]+")) {
                int k = rest.indexOf(x);
                if (k < 0 && x.matches("(K\\d+=)?v\\d+") && !rest.isEmpty() && rest.get(0).matches("(K\\d+=)?R\\d+")) k = 0;
                if (k < 0) return false;
                rest = rest.subList(k + 1, rest.size());
            }
            return true;
        }
        return true;
    }

    static boolean comparesLess(String op) {
        return op.matches("copy|clone|iteratorRemove|removeIf|keySet\\.removeAll|.*\\.retainAll|values\\.remove.*");
    }

    static String clip(String s, int from) {
        return (from > 0 ? "..." : "") + s.substring(Math.min(from, s.length()), Math.min(s.length(), from + 320));
    }

    /** Load factor, threshold, capacity and size as serialization reports them, and the mappings in iteration order. */
    static String dump(Map m) {
        boolean was = logging;
        logging = false;
        try {
            Object header = attempt(() -> {
                byte[] b = bytes(m);
                ByteBuffer d = ByteBuffer.wrap(b);
                int i = block(b);
                return "lf=" + d.getFloat(i - 8) + " thr=" + d.getInt(i - 4) + " cap=" + d.getInt(i + 2) + " n=" + d.getInt(i + 6);
            });
            return header + " size=" + m.size() + " " + attempt(() -> {
                StringBuilder s = new StringBuilder("{");
                int n = 0;
                for (Object o : m.entrySet()) {
                    Map.Entry e = (Map.Entry)o;
                    s.append(e.getKey() == m ? "self" : e.getKey()).append('=').append(e.getValue() == m ? "self" : e.getValue()).append(',');
                    if (++n > 100_000) return "endless";
                }
                return s.append('}').toString();
            });
        } finally {
            logging = was;
        }
    }

    static byte[] bytes(Object o) {
        try {
            var b = new ByteArrayOutputStream();
            try (var out = new ObjectOutputStream(b)) { out.writeObject(o); }
            return b.toByteArray();
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }

    /** Position of the block data (0x77, length 8, capacity, size) that follows the two fields. */
    static int block(byte[] b) {
        for (int i = 8; ; i++)
            if (b[i] == 0x77 && b[i + 1] == 8) return i;
    }

    /* ---------------- Map states ---------------- */

    enum Hashes {
        SPREAD(id -> (id * 0x9E3779B9) >>> 20), DENSE(id -> id), THIRDS(id -> id % 3), QUADS(id -> id / 4), ZERO(id -> 0),
        CONST(id -> 5), HIGH(id -> id * 32), HALVES(id -> (id % 2) * 64), WIDE(id -> id * 1000);
        final IntUnaryOperator f;
        Hashes(IntUnaryOperator f) { this.f = f; }
        /** Equal hashes in a tree are ordered by identity hash codes unless the keys are Comparable, so those must be. */
        K key(int id, boolean comparable) { return comparable ? new C(id, f.applyAsInt(id)) : new K(id, f.applyAsInt(id)); }
    }

    record State(String name, int cap, float lf, int n, Hashes h, boolean comparable, int removed, boolean nullKey, boolean cleared) {
        State(int n, Hashes h) { this(n, h, true); }
        State(int n, Hashes h, boolean comparable) { this("n" + n + h + (comparable ? "c" : ""), -1, 0.75f, n, h, comparable, 0, false, false); }
        K key(int id) { return h.key(id, comparable); }
        /** A map with keys 1..n, inserted before removing the first "removed" of n + removed. Logging is off while building. */
        Map<K, V> build(Impl im) {
            boolean was = logging;
            logging = false;
            Map<K, V> m = cap < 0 ? im.make() : im.make(cap, lf);
            for (int i = 1; i <= n + removed; i++) m.put(key(i), new V("v" + i));
            if (nullKey) m.put(null, new V("vn"));
            for (int i = 1; i <= removed; i++) m.remove(key(i));
            if (cleared) m.clear();
            logging = was;
            return m;
        }
    }

    static List<State> states() {
        List<State> all = new ArrayList<>();
        for (Hashes h : Arrays.stream(Hashes.values()).filter(h -> h != Hashes.WIDE).toList()) {
            boolean few = h == Hashes.SPREAD || h == Hashes.DENSE || h == Hashes.QUADS;
            for (int n : new int[] {0, 1, 2, 3, 4, 5, 7, 8, 9, 12, 13, 14, 20, 40, 70}) {
                all.add(new State(n, h));
                if (few || n <= 8) all.add(new State(n, h, false));
            }
            for (int n : new int[] {1, 5, 12, 20, 60}) {
                all.add(new State("holes" + n + h, -1, 0.75f, n, h, true, 4, false, false));
                all.add(new State("null" + n + h, -1, 0.75f, n, h, true, 0, true, false));
                all.add(new State("lf4cap4n" + n + h, 4, 4f, n, h, true, 0, false, false));
                all.add(new State("lf.25n" + n + h, 2, 0.25f, n, h, true, 0, false, false));
                all.add(new State("cap64n" + n + h, 64, 0.75f, n, h, true, 0, false, false));
                all.add(new State("lf100n" + n + h, 4, 100f, n, h, true, 0, false, false));
                all.add(new State("lf.01n" + n + h, 16, 0.01f, n, h, true, 0, false, false));
            }
            all.add(new State("cleared" + h, -1, 0.75f, 5, h, true, 0, false, true));
            all.add(new State("emptied" + h, -1, 0.75f, 0, h, true, 3, false, false));
        }
        return all;
    }

    /* ---------------- Operations, with their calls into user code ---------------- */

    record Op(String name, BiFunction<Map<K, V>, K, Object> f) {}

    static V val(Object s) { return new V(String.valueOf(s)); }

    static <T> T unlogged(Supplier<T> s) {
        boolean was = logging;
        logging = false;
        try { return s.get(); } finally { logging = was; }
    }

    static List<Op> ops() {
        List<Op> o = new ArrayList<>();
        o.add(new Op("get", (m, k) -> m.get(k)));
        o.add(new Op("getOrDefault", (m, k) -> m.getOrDefault(k, val("d"))));
        o.add(new Op("containsKey", (m, k) -> m.containsKey(k)));
        o.add(new Op("put", (m, k) -> m.put(k, val("p"))));
        o.add(new Op("putNullValue", (m, k) -> m.put(k, null)));
        o.add(new Op("putIfAbsent", (m, k) -> m.putIfAbsent(k, val("p"))));
        o.add(new Op("remove", (m, k) -> m.remove(k)));
        for (String v : new String[] {"v1", "no"}) {
            o.add(new Op("remove2" + v, (m, k) -> m.remove(k, val(v))));
            o.add(new Op("replace3" + v, (m, k) -> m.replace(k, val(v), val("r"))));
            o.add(new Op("entrySet.contains" + v, (m, k) -> m.entrySet().contains(new AbstractMap.SimpleEntry<>(k, val(v)))));
            o.add(new Op("entrySet.remove" + v, (m, k) -> m.entrySet().remove(new AbstractMap.SimpleEntry<>(k, val(v)))));
            o.add(new Op("containsValue" + v, (m, k) -> m.containsValue(val(v))));
            o.add(new Op("values.remove" + v, (m, k) -> m.values().remove(val(v))));
        }
        o.add(new Op("entrySet.contains(countingEntry)", (m, k) -> m.entrySet().contains(new Map.Entry<K, V>() {
            public K getKey() { call("getKey"); return k; }
            public V getValue() { call("getValue"); return val("v1"); }
            public V setValue(V v) { throw new AssertionError(); }
        })));
        o.add(new Op("replace", (m, k) -> m.replace(k, val("r"))));
        for (boolean nil : new boolean[] {false, true}) {
            String s = nil ? "->null" : "";
            o.add(new Op("computeIfAbsent" + s, (m, k) -> m.computeIfAbsent(k, x -> { call("fn"); return nil ? null : val("c"); })));
            o.add(new Op("computeIfPresent" + s, (m, k) -> m.computeIfPresent(k, (x, y) -> { call("fn" + y); return nil ? null : val("c"); })));
            o.add(new Op("compute" + s, (m, k) -> m.compute(k, (x, y) -> { call("fn" + y); return nil ? null : val("c"); })));
            o.add(new Op("merge" + s, (m, k) -> m.merge(k, val("m"), (x, y) -> { call("fn" + x + y); return nil ? null : val("c"); })));
        }
        o.add(new Op("keySet.contains", (m, k) -> m.keySet().contains(k)));
        o.add(new Op("keySet.remove", (m, k) -> m.keySet().remove(k)));
        o.add(new Op("keySet.removeAll", (m, k) -> m.keySet().removeAll(Arrays.asList(k, null))));
        o.add(new Op("keySet.retainAll", (m, k) -> m.keySet().retainAll(Arrays.asList(k, null))));
        o.add(new Op("values.retainAll", (m, k) -> m.values().retainAll(Arrays.asList(val("v1")))));
        o.add(new Op("entrySet.retainAll", (m, k) -> m.entrySet().retainAll(List.of(new AbstractMap.SimpleEntry<>(k, val("v1"))))));
        o.add(new Op("putAll", (m, k) -> {
            Map<K, V> other = new LinkedHashMap<>();
            unlogged(() -> { other.put(k, val("a")); other.put(new C(1000, 1000), val("b")); return null; });
            m.putAll(other);
            return null;
        }));
        o.add(new Op("equals", (m, k) -> m.equals(unlogged(() -> new LinkedHashMap<>(m)))));
        o.add(new Op("hashCode", (m, k) -> m.hashCode()));
        o.add(new Op("toString", (m, k) -> m.toString()));
        o.add(new Op("forEach", (m, k) -> { m.forEach((x, y) -> call("fe" + x + y)); return null; }));
        o.add(new Op("replaceAll", (m, k) -> { m.replaceAll((x, y) -> { call("ra" + x + y); return val("z"); }); return null; }));
        o.add(new Op("iteratorRemove", (m, k) -> {
            for (var it = m.keySet().iterator(); it.hasNext(); ) if (it.next() == null) it.remove(); else { it.remove(); break; }
            return null;
        }));
        o.add(new Op("clone", (m, k) -> dump(cloneOf(m))));
        o.add(new Op("clear", (m, k) -> { m.clear(); return m.size(); }));
        return o;
    }

    static void calls() {
        List<Op> ops = ops();
        for (State st : states()) {
            int some = Math.max(1, st.n / 2) + st.removed;
            Map<String, Supplier<K>> probes = new LinkedHashMap<>();
            probes.put("hit", () -> st.key(some));
            probes.put("first", () -> st.key(1 + st.removed));
            probes.put("last", () -> st.key(st.n + st.removed));
            probes.put("missSameHash", () -> new C(999, st.h.f.applyAsInt(some)));
            probes.put("miss", () -> st.key(500));
            probes.put("miss0", () -> new C(998, 0));
            probes.put("null", () -> null);
            for (Op op : ops)
                probes.forEach((pn, p) -> check("calls " + op.name + "|" + st.name + " probe=" + pn, im -> {
                    Map<K, V> m = st.build(im);
                    K k = p.get();
                    logging = true;
                    Object r = attempt(() -> op.f.apply(m, k));
                    logging = false;
                    return r + " calls: " + LOG + " after: " + dump(m);
                }, comparesLess(op.name)));
            // the probe is the stored instance itself
            for (Op op : ops)
                check("calls(same instance) " + op.name + "|" + st.name, im -> {
                    Map<K, V> m = st.build(im);
                    K k = m.isEmpty() ? null : unlogged(() -> m.keySet().iterator().next());
                    logging = true;
                    Object r = attempt(() -> op.f.apply(m, k));
                    logging = false;
                    return r + " calls: " + LOG + " after: " + dump(m);
                }, comparesLess(op.name));
        }
    }

    /* ---------------- Exceptions thrown by user code ---------------- */

    /** Runs the action once for every call into user code that it makes, with that call throwing. */
    static void fuses(String name, Function<Impl, Map<K, V>> build, BiConsumer<Impl, Map<K, V>> action) {
        boolean less = comparesLess(name.split(" ")[1]);
        for (int i = 1; i < 400; i++) {
            int n = i;
            boolean[] blown = {false};
            check("exception " + name + "|fuse=" + n, im -> {
                Map<K, V> m = unlogged(() -> build.apply(im));
                logging = true;
                hashFuse = less;
                fuse = n;
                Object r = attempt(() -> { action.accept(im, m); return "ok"; });
                logging = false;
                blown[0] |= fuse == 0;
                fuse = 0;
                StringBuilder found = new StringBuilder();
                for (int id = 1; id <= 90; id++) {
                    int x = id;
                    found.append(attempt(() -> m.get(new C(x, Hashes.HALVES.f.applyAsInt(x)))));
                }
                return r + " calls " + LOG + " after: " + dump(m) + " lookups " + found + " then " + attempt(() -> m.put(new C(700, 0), val("x"))) + dump(m);
            }, less);
            if (!blown[0]) break;
        }
    }

    static void exceptions() {
        for (State st : List.of(new State(0, Hashes.DENSE), new State(3, Hashes.CONST), new State(8, Hashes.CONST), new State(12, Hashes.DENSE),
                new State(13, Hashes.THIRDS), new State(30, Hashes.CONST), new State(48, Hashes.SPREAD),
                new State("treeBeforeResize", 64, 0.75f, 20, Hashes.HALVES, true, 0, false, false),
                new State("lists", 4, 100f, 12, Hashes.THIRDS, true, 0, false, false))) {
            // With iterator removal the n-th call is not the same call on both sides, so only copy and clone are fused, at hashCode.
            for (Op op : ops().stream().filter(o -> o.name.matches("clone") || !comparesLess(o.name)).toList())
                for (int id : new int[] {1, 901})
                    fuses(st.name + " " + op.name + " id=" + id, st::build,
                          (im, m) -> op.f.apply(m, new C(id, unlogged(() -> id < 900 ? st.h.f.applyAsInt(id) : st.h.f.applyAsInt(1)))));
            fuses(st.name + " copy", st::build, (im, m) -> im.copy(m));
        }
        for (Hashes h : new Hashes[] {Hashes.CONST, Hashes.HALVES, Hashes.HIGH, Hashes.THIRDS, Hashes.SPREAD})
            for (int cap : new int[] {1, 16, 64})
                for (int n : new int[] {9, 14, 30, 60}) {
                    fuses("build " + h + " put cap=" + cap + " n=" + n, im -> im.make(cap), (im, m) -> {
                        for (int i = 1; i <= n; i++) m.put(h.key(i, true), val(i));
                    });
                    fuses("build " + h + " computeIfAbsent cap=" + cap + " n=" + n, im -> im.make(cap), (im, m) -> {
                        for (int i = 1; i <= n; i++) { V v = val(i); m.computeIfAbsent(h.key(i, true), x -> v); }
                    });
                }
        // functions, consumers and foreign maps that throw at their i-th use
        for (State st : List.of(new State(3, Hashes.DENSE), new State(13, Hashes.QUADS), new State(20, Hashes.CONST), new State(40, Hashes.SPREAD)))
            for (int i : new int[] {1, 2, 3, 8, 14, 20}) {
                Map<String, Consumer<Map<K, V>>> all = new LinkedHashMap<>();
                all.put("forEach", m -> { int[] c = {i}; m.forEach((k, v) -> bomb(c, k)); });
                all.put("replaceAll", m -> { int[] c = {i}; m.replaceAll((k, v) -> { bomb(c, k); return val("z" + k); }); });
                all.put("keySet.forEach", m -> { int[] c = {i}; m.keySet().forEach(k -> bomb(c, k)); });
                all.put("values.forEach", m -> { int[] c = {i}; m.values().forEach(k -> bomb(c, k)); });
                all.put("entrySet.forEach", m -> { int[] c = {i}; m.entrySet().forEach(k -> bomb(c, k.getKey())); });
                all.put("removeIf", m -> { int[] c = {i}; m.keySet().removeIf(k -> { bomb(c, k); return k.id % 2 == 0; }); });
                all.put("tryAdvance", m -> {
                    int[] c = {i};
                    var s = m.keySet().spliterator();
                    for (int j = 0; j < 100; j++) attempt(() -> s.tryAdvance(k -> bomb(c, k)));
                });
                all.put("forEachRemaining", m -> {
                    int[] c = {i};
                    var s = m.keySet().spliterator();
                    attempt(() -> { s.forEachRemaining(k -> bomb(c, k)); return null; });
                    s.forEachRemaining(k -> call("again" + k));
                });
                for (String f : new String[] {"compute", "computeIfAbsent", "computeIfPresent", "merge"})
                    for (int id : new int[] {1, 901})
                        all.put(f + id, m -> computing(m, f, new C(id, st.h.f.applyAsInt(id)), () -> { throw new Error("fn"); }));
                for (String where : new String[] {"size", "entrySet", "next", "getKey", "getValue"})
                    all.put("putAll " + where, m -> m.putAll(failing(where, i)));
                all.forEach((n, a) -> check("exception from " + n + "|" + st.name + " at " + i, im -> {
                    Map<K, V> m = st.build(im);
                    logging = true;
                    Object r = attempt(() -> { a.accept(m); return "ok"; });
                    logging = false;
                    return r + " calls " + LOG + " after " + dump(m);
                }, comparesLess(n)));
                for (String where : new String[] {"size", "entrySet", "next", "getKey", "getValue"})
                    check("exception from copy|" + where + " " + i, im -> dump(im.copy(failing(where, i))));
            }
    }

    static void bomb(int[] countdown, Object k) {
        call("c" + k);
        if (--countdown[0] == 0) throw new Error("bomb");
    }

    static Object computing(Map<K, V> m, String f, K k, Supplier<V> fn) {
        return switch (f) {
            case "compute" -> m.compute(k, (x, y) -> fn.get());
            case "computeIfAbsent" -> m.computeIfAbsent(k, x -> fn.get());
            case "computeIfPresent" -> m.computeIfPresent(k, (x, y) -> fn.get());
            default -> m.merge(k, val("m"), (x, y) -> fn.get());
        };
    }

    /** A map of 25 mappings which throws in the given method, the i-th time for the per-entry ones. */
    static Map<K, V> failing(String where, int i) {
        int[] c = {i};
        Consumer<String> at = w -> { if (w.equals(where) && (w.equals("size") || w.equals("entrySet") || --c[0] == 0)) throw new Error(w); };
        return new AbstractMap<>() {
            @Override public int size() { at.accept("size"); return 25; }
            @Override public Set<Entry<K, V>> entrySet() {
                at.accept("entrySet");
                return new AbstractSet<>() {
                    public int size() { return 25; }
                    public Iterator<Entry<K, V>> iterator() {
                        return new Iterator<>() {
                            int j;
                            public boolean hasNext() { return j < 25; }
                            public Entry<K, V> next() {
                                at.accept("next");
                                int id = ++j;
                                return new SimpleEntry<>(new C(id, id % 3), val(id)) {
                                    @Override public K getKey() { at.accept("getKey"); return super.getKey(); }
                                    @Override public V getValue() { at.accept("getValue"); return super.getValue(); }
                                };
                            }
                        };
                    }
                };
            }
        };
    }

    /* ---------------- Nulls and constructors ---------------- */

    static void nulls() {
        Map<String, Function<Map<K, V>, Object>> all = new LinkedHashMap<>();
        for (boolean nk : new boolean[] {true, false}) {
            Supplier<K> k = () -> nk ? null : new C(1, 1);
            String s = nk ? "(null key)" : "(key 1)";
            for (V v : new V[] {null, val("w")}) {
                String t = s + " " + v;
                all.put("put" + t, m -> m.put(k.get(), v));
                all.put("putIfAbsent" + t, m -> m.putIfAbsent(k.get(), v));
                all.put("replace" + t, m -> m.replace(k.get(), v));
                all.put("remove2" + t, m -> m.remove(k.get(), v));
                all.put("replace3old" + t, m -> m.replace(k.get(), v, val("x")));
                all.put("replace3new" + t, m -> m.replace(k.get(), null, v));
                all.put("getOrDefault" + t, m -> m.getOrDefault(k.get(), v));
                all.put("containsValue" + t, m -> m.containsValue(v));
                all.put("computeIfAbsent" + t, m -> m.computeIfAbsent(k.get(), x -> v));
                all.put("computeIfPresent" + t, m -> m.computeIfPresent(k.get(), (x, y) -> v));
                all.put("compute" + t, m -> m.compute(k.get(), (x, y) -> v));
                all.put("merge" + t, m -> m.merge(k.get(), v, (x, y) -> null));
                all.put("merge->w" + t, m -> m.merge(k.get(), v, (x, y) -> val("y")));
                all.put("replaceAll->" + t, m -> { m.replaceAll((x, y) -> v); return null; });
            }
            all.put("computeIfAbsent nullfn" + s, m -> m.computeIfAbsent(k.get(), null));
            all.put("computeIfPresent nullfn" + s, m -> m.computeIfPresent(k.get(), null));
            all.put("compute nullfn" + s, m -> m.compute(k.get(), null));
            all.put("merge nullfn" + s, m -> m.merge(k.get(), val("v"), null));
            all.put("get" + s, m -> m.get(k.get()));
            all.put("remove" + s, m -> m.remove(k.get()));
        }
        all.put("forEach null", m -> { m.forEach(null); return null; });
        all.put("replaceAll null", m -> { m.replaceAll(null); return null; });
        all.put("putAll null", m -> { m.putAll(null); return null; });
        all.put("equals null", m -> m.equals(null));
        for (String view : new String[] {"keySet", "values", "entrySet"}) {
            Function<Map<K, V>, Collection<?>> c = m -> view.equals("keySet") ? m.keySet() : view.equals("values") ? m.values() : (Collection)m.entrySet();
            all.put(view + ".forEach null", m -> { c.apply(m).forEach(null); return null; });
            all.put(view + ".removeIf null", m -> c.apply(m).removeIf(null));
            all.put(view + ".removeAll null", m -> c.apply(m).removeAll(null));
            all.put(view + ".retainAll null", m -> c.apply(m).retainAll(null));
            all.put(view + ".containsAll null", m -> c.apply(m).containsAll(null));
            all.put(view + ".contains null", m -> c.apply(m).contains(null));
            all.put(view + ".remove null", m -> c.apply(m).remove(null));
            all.put(view + ".toArray null", m -> c.apply(m).toArray((Object[])null));
            all.put(view + ".addAll null", m -> c.apply(m).addAll(null));
            all.put(view + ".tryAdvance null", m -> c.apply(m).spliterator().tryAdvance(null));
            all.put(view + ".forEachRemaining null", m -> { c.apply(m).spliterator().forEachRemaining(null); return null; });
            all.put(view + ".iterator.forEachRemaining null", m -> { c.apply(m).iterator().forEachRemaining(null); return null; });
        }
        List<State> sts = new ArrayList<>(List.of(new State(0, Hashes.DENSE), new State(1, Hashes.DENSE), new State(20, Hashes.DENSE),
                new State(20, Hashes.ZERO), new State("cleared", -1, 0.75f, 3, Hashes.DENSE, true, 0, false, true),
                new State("nullkey", -1, 0.75f, 3, Hashes.DENSE, true, 0, true, false),
                new State("nullkeyZero", -1, 0.75f, 20, Hashes.ZERO, true, 0, true, false)));
        for (State st : sts)
            all.forEach((n, f) -> {
                check("null " + n + "|" + st.name, im -> {
                    Map<K, V> m = st.build(im);
                    Object r = attempt(() -> f.apply(m));
                    return r + " " + dump(m);
                });
                check("null, stored null value, " + n + "|" + st.name, im -> {
                    Map<K, V> m = st.build(im);
                    m.put(null, null);
                    m.put(new C(1, st.h.f.applyAsInt(1)), null);
                    Object r = attempt(() -> f.apply(m));
                    return r + " " + dump(m);
                });
            });
    }

    static void constructors() {
        int[] caps = {Integer.MIN_VALUE, -1, 0, 1, 2, 3, 7, 16, 17, 100, 1 << 29, 1 << 30, (1 << 30) + 1, Integer.MAX_VALUE};
        float[] lfs = {Float.NEGATIVE_INFINITY, -1f, -0.0f, 0f, Float.MIN_VALUE, 0.01f, 0.25f, 0.75f, 1f, 1.9f, 4f, 100f,
                       Float.MAX_VALUE, Float.POSITIVE_INFINITY, Float.NaN};
        Function<Map<Object, Object>, Object> untouched = m -> "" + m.size() + m.get(1) + m.containsKey(1) + m.remove(1) + m.containsValue(1)
                + m.replace(1, 2) + m.entrySet().contains(Map.entry(1, 2)) + m.computeIfPresent(1, (a, b) -> b) + m.keySet() + dump(m);
        for (int c : caps) {
            check("constructor(int)|" + c, im -> untouched.apply(im.make(c)));
            for (float lf : lfs) {
                check("constructor(int,float)|" + c + " " + lf, im -> untouched.apply(im.make(c, lf)));
                if (c <= 100 && !(lf > 0 && lf < 0.01f)) check("constructor then insert|" + c + " " + lf, im -> grow(im.make(c, lf), 40));
            }
        }
        for (float lf : lfs)
            if (lf >= 0.01f) check("constructor then insert many|lf " + lf, im -> grow(im.make(1, lf), 250));
        for (int n : new int[] {Integer.MIN_VALUE, -1, 0, 1, 12, 13, 1000, 1 << 29, Integer.MAX_VALUE})
            check("newHashMap|" + n, im -> untouched.apply(im.sized(n)));
        for (int n = 0; n < 200; n++) {
            int x = n;
            check("newHashMap then fill|" + n, im -> { Map<Object, Object> m = im.sized(x); for (int i = 0; i < x; i++) m.put(i, i); return dump(m); });
        }
        check("constructor|null map", im -> im.copy(null));
        check("constructor|default", im -> grow(im.make(), 200));
    }

    static String grow(Map<Object, Object> m, int n) {
        StringBuilder s = new StringBuilder(dump(m));
        for (int i = 0; i < n; i++) {
            m.put(i * 7, i);
            s.append(dump(m).replaceAll(" \\{.*", ";"));
        }
        return s.append(dump(m)).toString();
    }

    /* ---------------- Modification during compute methods and traversals ---------------- */

    record Mod(String name, BiConsumer<Map<K, V>, State> f) {}

    static final List<Mod> MODS = List.of(
        new Mod("nothing", (m, s) -> {}),
        new Mod("add", (m, s) -> m.put(s.key(600), val("a"))),
        // Distinct hashes: a change that turns a bucket into a tree may change how many elements are visited before the exception
        // (accepted), so no such change is made here.
        new Mod("addMany", (m, s) -> { for (int i = 600; i < 640; i++) m.put(new C(i, i), val(i)); }),
        new Mod("removeFirst", (m, s) -> m.remove(s.key(1))),
        new Mod("removeSecond", (m, s) -> m.remove(s.key(2))),
        new Mod("removeMiddle", (m, s) -> m.remove(s.key(s.n / 2 + 1))),
        new Mod("removeLast", (m, s) -> m.remove(s.key(s.n))),
        new Mod("clear", (m, s) -> m.clear()),
        new Mod("replaceValue1", (m, s) -> m.replace(s.key(1), val("R"))),
        new Mod("replaceValueLast", (m, s) -> m.replace(s.key(s.n), val("R"))),
        new Mod("removeAdd", (m, s) -> { m.remove(s.key(2)); m.put(s.key(600), val("a")); }),
        new Mod("removeReAdd", (m, s) -> { m.remove(s.key(1)); m.put(s.key(1), val("a")); }),
        new Mod("computeIfAbsentExisting", (m, s) -> m.computeIfAbsent(s.key(s.n), x -> val("cia"))),
        new Mod("computeExistingSame", (m, s) -> m.compute(s.key(s.n), (x, y) -> y)),
        new Mod("mergeExisting", (m, s) -> m.merge(s.key(1), val("g"), (x, y) -> y)));

    static List<State> mutationStates() {
        List<State> l = new ArrayList<>(List.of(new State(1, Hashes.DENSE), new State(3, Hashes.DENSE), new State(5, Hashes.QUADS),
                new State(8, Hashes.CONST), new State(13, Hashes.DENSE), new State(13, Hashes.QUADS), new State(14, Hashes.QUADS),
                new State(28, Hashes.QUADS), new State(48, Hashes.SPREAD), new State(70, Hashes.QUADS), new State(20, Hashes.CONST),
                new State("zero", -1, 0.75f, 12, Hashes.ZERO, true, 0, false, false),
                new State("lists", 4, 100f, 12, Hashes.THIRDS, true, 0, false, false),
                new State("lf4", 4, 4f, 20, Hashes.SPREAD, true, 0, false, false),
                new State("lf.01", 16, 0.01f, 3, Hashes.DENSE, true, 0, false, false),
                new State("lf.01high", 16, 0.01f, 3, Hashes.HIGH, true, 0, false, false),
                new State("lf.01cap64", 64, 0.01f, 4, Hashes.SPREAD, true, 0, false, false),
                new State("lf.01wide", 16, 0.01f, 3, Hashes.WIDE, true, 0, false, false),
                new State("cap1", 1, 0.75f, 1, Hashes.DENSE, true, 0, false, false)));
        return l;
    }

    static void computeModification() {
        for (State st : mutationStates())
            for (String f : new String[] {"compute", "computeIfAbsent", "computeIfPresent", "merge"})
                for (int target : new int[] {1, 2, st.n, 601, 500})
                    for (Mod mod : MODS)
                        for (String result : new String[] {"new", "null", "nestedThrow"})
                            for (boolean nullValue : new boolean[] {false, true}) {
                                // Accepted: after a nested call has resized the table (no modCount change), java.util.HashMap inserts a new
                                // mapping into the discarded table and loses it, while counting it. research keeps it.
                                if (st.lf == 0.01f && target > st.n && result.equals("new") && mod.name.matches(".*Existing.*")) continue;
                                check("modify in " + f + " by " + mod.name + "|" + st.name + " key=" + target + " returns " + result
                                        + (nullValue ? " stored null" : ""), im -> {
                                    Map<K, V> m = st.build(im);
                                    K k = st.key(target);
                                    if (nullValue) m.put(k, null);
                                    Object r = attempt(() -> computing(m, f, k, () -> {
                                        mod.f.accept(m, st);
                                        if (result.equals("nestedThrow")) throw new Error("x");
                                        return result.equals("null") ? null : val("N");
                                    }));
                                    return r + " then get=" + attempt(() -> m.get(k)) + " " + dump(m);
                                });
                            }
    }

    static final String[] TRAVERSALS = {"forEach", "replaceAll", "keySet.forEach", "values.forEach", "entrySet.forEach",
        "keys.iterator", "values.iterator", "entries.iterator", "entries.setValue", "iterator.forEachRemaining",
        "keys.tryAdvance", "values.tryAdvance", "entries.tryAdvance", "keys.forEachRemaining", "values.forEachRemaining",
        "entries.forEachRemaining", "tryAdvance then forEachRemaining", "split forEachRemaining", "stream.forEach", "stream.toList",
        "removeIf", "values.removeIf", "entrySet.removeIf"};

    static void traverse(String how, Map<K, V> m, Consumer<Object> c) {
        Consumer<Map.Entry<K, V>> ce = e -> c.accept(e.getKey() + "=" + e.getValue());
        switch (how) {
            case "forEach" -> m.forEach((k, v) -> c.accept(k + "=" + v));
            case "replaceAll" -> m.replaceAll((k, v) -> { c.accept(k + "=" + v); return val("Z" + k); });
            case "keySet.forEach" -> m.keySet().forEach(c::accept);
            case "values.forEach" -> m.values().forEach(c::accept);
            case "entrySet.forEach" -> m.entrySet().forEach(ce);
            case "keys.iterator" -> { for (K k : m.keySet()) c.accept(k); }
            case "values.iterator" -> { for (V v : m.values()) c.accept(v); }
            case "entries.iterator" -> { for (var e : m.entrySet()) ce.accept(e); }
            case "entries.setValue" -> { for (var e : m.entrySet()) { ce.accept(e); c.accept(e.setValue(val("S" + e.getKey()))); ce.accept(e); } }
            case "iterator.forEachRemaining" -> { var i = m.keySet().iterator(); if (i.hasNext()) c.accept(i.next()); i.forEachRemaining(c::accept); }
            case "keys.tryAdvance" -> { var s = m.keySet().spliterator(); while (s.tryAdvance(c::accept)) ; }
            case "values.tryAdvance" -> { var s = m.values().spliterator(); while (s.tryAdvance(c::accept)) ; }
            case "entries.tryAdvance" -> { var s = m.entrySet().spliterator(); while (s.tryAdvance(ce)) ; }
            case "keys.forEachRemaining" -> m.keySet().spliterator().forEachRemaining(c::accept);
            case "values.forEachRemaining" -> m.values().spliterator().forEachRemaining(c::accept);
            case "entries.forEachRemaining" -> m.entrySet().spliterator().forEachRemaining(ce);
            case "tryAdvance then forEachRemaining" -> { var s = m.keySet().spliterator(); s.tryAdvance(c::accept); s.forEachRemaining(c::accept); }
            case "split forEachRemaining" -> {
                var s = m.keySet().spliterator();
                var p = s.trySplit();
                if (p != null) p.forEachRemaining(c::accept);
                s.forEachRemaining(c::accept);
            }
            case "stream.forEach" -> m.keySet().stream().forEach(c::accept);
            case "stream.toList" -> c.accept(m.values().stream().peek(c::accept).toList());
            case "removeIf" -> m.keySet().removeIf(k -> { c.accept(k); return k != null && k.id % 2 == 1; });
            case "values.removeIf" -> m.values().removeIf(v -> { c.accept(v); return v != null && v.s.length() % 2 == 0; });
            case "entrySet.removeIf" -> m.entrySet().removeIf(e -> { ce.accept(e); return true; });
            default -> throw new AssertionError(how);
        }
    }

    static void traversalModification() {
        for (State st : mutationStates())
            for (String how : TRAVERSALS)
                for (Mod mod : MODS)
                    for (int at : new int[] {1, 2, 3, 5, st.n - 1, st.n})
                        check("modify during " + how + " by " + mod.name + "|" + st.name + " at element " + at, im -> {
                            Map<K, V> m = st.build(im);
                            StringBuilder seen = new StringBuilder();
                            int[] i = {0};
                            Object r = attempt(() -> {
                                traverse(how, m, x -> {
                                    seen.append(x).append(' ');
                                    if (++i[0] == at) mod.f.accept(m, st);
                                    if (i[0] > 500) throw new Error("endless");
                                });
                                return "ok";
                            });
                            return r + " seen " + seen + " after " + dump(m);
                        });
    }

    /* ---------------- Iterator, spliterator and entry protocols: all short call sequences and random long ones ---------------- */

    /** Each step is one call; returns the log of results. The first nOwn steps act on the cursor, the rest change the map. */
    static void sequences(String group, List<State> sts, String[] steps, int exhaustive, int random,
                          BiFunction<Map<K, V>, State, IntFunction<Object>> open) {
        for (State st : sts) {
            List<int[]> seqs = new ArrayList<>();
            for (int len = 1; len <= exhaustive; len++)
                for (int code = 0, end = (int)Math.pow(steps.length, len); code < end; code++) {
                    int[] s = new int[len];
                    for (int i = 0, c = code; i < len; i++, c /= steps.length) s[i] = c % steps.length;
                    seqs.add(s);
                }
            Random r = new Random(st.name.hashCode());
            for (int i = 0; i < random; i++) seqs.add(r.ints(6 + r.nextInt(30), 0, steps.length).toArray());
            for (int[] s : seqs) {
                StringBuilder name = new StringBuilder(group + "|" + st.name);
                for (int x : s) name.append(' ').append(steps[x]);
                check(name.toString(), im -> {
                    Map<K, V> m = st.build(im);
                    IntFunction<Object> cursor = open.apply(m, st);
                    StringBuilder out = new StringBuilder();
                    for (int x : s) out.append(attempt(() -> cursor.apply(x))).append(';');
                    return out.append(dump(m)).toString();
                });
            }
        }
    }

    static List<State> protocolStates() {
        return List.of(new State(0, Hashes.DENSE), new State(1, Hashes.DENSE), new State(2, Hashes.CONST), new State(3, Hashes.QUADS),
                new State(6, Hashes.THIRDS), new State(13, Hashes.DENSE), new State(14, Hashes.QUADS), new State(20, Hashes.CONST),
                new State("lists", 4, 100f, 6, Hashes.THIRDS, true, 0, false, false),
                new State("lf.01", 16, 0.01f, 3, Hashes.HIGH, true, 0, false, false));
    }

    static void mutate(String step, Map<K, V> m, State st) {
        switch (step) {
            case "add" -> m.put(st.key(600 + m.size()), val("a"));
            case "remove1" -> m.remove(st.key(1));
            case "remove2" -> m.remove(st.key(2));
            case "removeLast" -> m.remove(st.key(st.n));
            case "clear" -> m.clear();
            case "replaceValue" -> m.replace(st.key(2), val("R" + m.size()));
            case "resizeQuietly" -> m.computeIfAbsent(st.key(st.n), x -> val("cia"));
            default -> throw new AssertionError(step);
        }
    }

    static void iteratorProtocol() {
        String[] steps = {"hasNext", "next", "remove", "add", "remove1", "remove2", "clear", "replaceValue", "resizeQuietly"};
        for (String view : new String[] {"keys", "values", "entries"})
            sequences("iterator " + view, protocolStates(), steps, view.equals("keys") ? 4 : 3, view.equals("keys") ? 4000 : 1000, (m, st) -> {
                Iterator<?> it = (view.equals("keys") ? m.keySet() : view.equals("values") ? m.values() : (Collection<?>)m.entrySet()).iterator();
                return x -> switch (steps[x]) {
                    case "hasNext" -> it.hasNext();
                    case "next" -> String.valueOf(it.next());
                    case "remove" -> { it.remove(); yield "removed"; }
                    default -> { mutate(steps[x], m, st); yield "m"; }
                };
            });
    }

    static void spliterators() {
        String[] steps = {"tryAdvance", "forEachRemaining", "estimateSize", "characteristics", "trySplit", "switch",
                          "add", "remove1", "remove2", "removeLast", "clear", "replaceValue", "resizeQuietly"};
        for (String view : new String[] {"keys", "values", "entries"})
            sequences("spliterator " + view, protocolStates(), steps, view.equals("keys") ? 4 : 3, view.equals("keys") ? 4000 : 1000, (m, st) -> {
                List<Spliterator<?>> all = new ArrayList<>();
                all.add((view.equals("keys") ? m.keySet() : view.equals("values") ? m.values() : (Collection<?>)m.entrySet()).spliterator());
                int[] cur = {0};
                return x -> {
                    Spliterator<?> s = all.get(cur[0]);
                    StringBuilder got = new StringBuilder();
                    Consumer<Object> c = o -> got.append(o).append(',');
                    return switch (steps[x]) {
                        case "tryAdvance" -> {
                            Object r = attempt(() -> s.tryAdvance(c));
                            yield r + " " + got;
                        }
                        case "forEachRemaining" -> {
                            Object r = attempt(() -> { s.forEachRemaining(c); return ""; });
                            yield r + " " + got;
                        }
                        case "estimateSize" -> s.estimateSize();
                        case "characteristics" -> s.characteristics();
                        case "trySplit" -> {
                            Spliterator<?> p = s.trySplit();
                            if (p != null) all.add(p);
                            yield p != null;
                        }
                        case "switch" -> cur[0] = (cur[0] + 1) % all.size();
                        default -> { mutate(steps[x], m, st); yield "m"; }
                    };
                };
            });
        for (State st : states())
            for (String view : new String[] {"keys", "values", "entries"})
                check("split tree " + view + "|" + st.name, im -> {
                    Map<K, V> m = st.build(im);
                    return split((view.equals("keys") ? m.keySet() : view.equals("values") ? m.values() : (Collection<?>)m.entrySet()).spliterator(), 0)
                            + " " + m.keySet().parallelStream().map(String::valueOf).toList();
                });
    }

    static String split(Spliterator<?> s, int depth) {
        StringBuilder out = new StringBuilder("[" + s.characteristics() + "," + s.estimateSize() + "," + s.characteristics());
        Spliterator<?> p = depth < 9 ? s.trySplit() : null;
        out.append("," + s.estimateSize() + "," + s.characteristics());
        if (p != null) out.append(" L" + split(p, depth + 1) + " R" + split(s, depth + 1));
        else s.forEachRemaining(x -> out.append(' ').append(x));
        return out.append(" est " + s.estimateSize() + "]").toString();
    }

    static void entries() {
        String[] steps = {"getKey", "getValue", "setValue", "toString", "hashCode", "equals", "put", "putSame", "remove", "reAdd",
                          "addMany", "clear", "removeOther", "resizeQuietly"};
        for (int which : new int[] {0, 1, -1})
            sequences("entry " + which, protocolStates().stream().filter(s -> s.n > 0).toList(), steps, 3, 3000, (m, st) -> {
                List<Map.Entry<K, V>> l = new ArrayList<>(m.entrySet());
                Map.Entry<K, V> e = l.get(which < 0 ? l.size() - 1 : Math.min(which, l.size() - 1));
                K k = e.getKey();
                boolean[] gone = {false};
                return x -> {
                    // Accepted differences (docs/design/03-overflow-cells.md): a removed entry keeps the value last READ, so read before
                    // removing; and it reconnects if the same key object is put again, so re-add an equal but distinct key.
                    if (steps[x].equals("remove") || steps[x].equals("clear")) e.getValue();
                    return switch (steps[x]) {
                        case "getKey" -> e.getKey();
                        case "getValue" -> String.valueOf(e.getValue());
                        case "setValue" -> String.valueOf(e.setValue(val("S" + x))) + m.get(k);
                        case "toString" -> e.toString();
                        case "hashCode" -> e.hashCode();
                        case "equals" -> "" + e.equals(e) + e.equals(Map.entry(k, val("v" + k.id))) + e.equals(null) + e.equals("x")
                                + e.equals(m.entrySet().stream().filter(f -> f.getKey() == k).findFirst().orElse(null));
                        case "put" -> String.valueOf(m.put(st.key(k.id), val("P" + m.size())));
                        case "putSame" -> gone[0] ? "-" : String.valueOf(m.put(k, val("Q" + m.size())));
                        case "remove" -> { gone[0] = true; yield String.valueOf(m.remove(k)); }
                        case "reAdd" -> { if (gone[0]) m.put(st.key(k.id), val("again")); yield "m"; }
                        // Distinct hashes: when a chain becomes a tree (or back), java.util.HashMap replaces its nodes, which detaches the
                        // entries handed out before, while research entries stay connected. Not an entry of the Known differences list.
                        case "addMany" -> { for (int i = 600; i < 640; i++) m.put(new C(i, i), val(i)); yield "m"; }
                        case "clear" -> { gone[0] = true; m.clear(); yield "m"; }
                        case "removeOther" -> String.valueOf(m.remove(st.key(k.id == 1 ? 2 : 1)));
                        default -> String.valueOf(m.computeIfAbsent(st.key(st.n), q -> val("cia")));
                    };
                };
            });
    }

    /* ---------------- Views ---------------- */

    static void views() {
        for (State st : states()) {
            Map<String, Function<Map<K, V>, Object>> all = new LinkedHashMap<>();
            all.put("identity", m -> "" + (m.keySet() == m.keySet()) + (m.values() == m.values()) + (m.entrySet() == m.entrySet())
                    + (cloneOf(m).keySet() != m.keySet()) + (cloneOf(m).values() != m.values()) + (cloneOf(m).entrySet() != m.entrySet()));
            all.put("equals/hashCode/toString", m -> {
                Map<K, V> o = new LinkedHashMap<>(m);
                String s = "" + m.equals(o) + o.equals(m) + m.hashCode() + m + m.keySet() + m.values() + m.entrySet();
                s += "" + m.keySet().equals(o.keySet()) + m.keySet().hashCode() + m.entrySet().equals(o.entrySet()) + m.entrySet().hashCode();
                return s + m.values().equals(m.values()) + m.values().equals(o.values()) + m.keySet().equals(m.values());
            });
            for (String view : new String[] {"keySet", "values", "entrySet"}) {
                Function<Map<K, V>, Collection<Object>> c = m -> (Collection)(view.equals("keySet") ? m.keySet()
                        : view.equals("values") ? m.values() : m.entrySet());
                Function<Map<K, V>, List<Object>> some = m -> {
                    List<Object> l = new ArrayList<>();
                    int i = 0;
                    for (Object x : c.apply(m)) if (i++ % 3 == 0) l.add(x instanceof Map.Entry<?, ?> e ? new AbstractMap.SimpleEntry<>(e) : x);
                    l.add("foreign");
                    return l;
                };
                all.put(view + ".add", m -> c.apply(m).add(null));
                all.put(view + ".add2", m -> c.apply(m).add("x"));
                all.put(view + ".addAll", m -> c.apply(m).addAll(List.of("x")));
                all.put(view + ".addAllEmpty", m -> c.apply(m).addAll(List.of()));
                all.put(view + ".foreign", m -> "" + c.apply(m).contains("x") + c.apply(m).remove("x"));
                all.put(view + ".containsAll", m -> "" + c.apply(m).containsAll(some.apply(m)) + c.apply(m).containsAll(c.apply(m)));
                all.put(view + ".remove", m -> { String s = ""; for (Object x : some.apply(m)) s += "" + c.apply(m).contains(x) + c.apply(m).remove(x); return s; });
                all.put(view + ".removeAll", m -> "" + c.apply(m).removeAll(some.apply(m)));
                all.put(view + ".removeAllBig", m -> { List<Object> l = some.apply(m); for (int i = 0; i < 200; i++) l.add("f" + i); return c.apply(m).removeAll(l); });
                all.put(view + ".retainAll", m -> "" + c.apply(m).retainAll(some.apply(m)));
                all.put(view + ".retainNothing", m -> "" + c.apply(m).retainAll(List.of()));
                all.put(view + ".clear", m -> { c.apply(m).clear(); return c.apply(m).size() + " " + c.apply(m).isEmpty(); });
                all.put(view + ".toArray", m -> {
                    Object[] a = c.apply(m).toArray();
                    return a.getClass().getSimpleName() + Arrays.toString(a) + c.apply(m).toArray(Object[]::new).length;
                });
                for (int extra : new int[] {-100, -1, 0, 1, 3})
                    for (Class<?> type : new Class<?>[] {Object.class, Serializable.class, String.class, C.class, Map.Entry.class, V.class, int.class})
                        if (type != int.class)
                            all.put(view + ".toArray(" + type.getSimpleName() + "[" + extra + "])", m -> {
                                Object[] a = (Object[])java.lang.reflect.Array.newInstance(type, Math.max(0, m.size() + extra));
                                Object r = attempt(() -> {
                                    Object[] b = c.apply(m).toArray(a);
                                    return (a == b) + " " + b.getClass().getSimpleName() + Arrays.toString(b);
                                });
                                return r + " input " + Arrays.toString(a);
                            });
            }
            all.forEach((n, f) -> check("view " + n + "|" + st.name, im -> {
                Map<K, V> m = st.build(im);
                Object r = attempt(() -> f.apply(m));
                return r + " " + dump(m);
            }));
        }
        for (int n : new int[] {0, 2, 20})
            check("view self-containing|" + n, im -> {
                Map<Object, Object> m = im.make();
                for (int i = 0; i < n; i++) m.put(i, i);
                m.put("me", m);
                m.put("keys", m.keySet());
                m.put("values", m.values());
                return attempt(m::toString) + " " + attempt(() -> m.values().toString()) + attempt(() -> m.keySet().toString())
                        + attempt(() -> m.entrySet().toString()) + attempt(() -> m.equals(m)) + attempt(() -> m.hashCode() > 0);
            });
    }

    /* ---------------- Copies and capacity ---------------- */

    static void copies() {
        List<State> sts = new ArrayList<>(states());
        for (int cap : new int[] {-1, 1, 16, 32, 64})
            for (float lf : new float[] {0.75f, 0.25f, 1f, 1.9f, 4f})
                for (int colliding : new int[] {8, 9, 10, 12})
                    for (int others = 0; others <= 16; others++)
                        for (Hashes h : new Hashes[] {Hashes.HIGH, Hashes.CONST}) {
                            String name = "collide" + h + colliding + "+" + others + " cap" + cap + " lf" + lf;
                            sts.add(new State(name, cap, lf, colliding + others, h, true, 0, false, false));
                        }
        for (State st : sts)
            for (String how : new String[] {"copy", "clone", "putAll", "putAllNonEmpty", "serial"})
                check("copy " + how + "|" + st.name, im -> {
                    Map<K, V> m = st.build(im);
                    logging = true;
                    Map<K, V> c = copyBy(how, im, m);
                    logging = false;
                    return LOG + dump(c);
                }, how.equals("copy") || how.equals("clone"));
    }

    /** Keys 1..colliding share a bucket of 16 and 32; the rest are dense, so that the map's capacity and size vary independently. */
    static void collisionShapes() {
        for (int cap : new int[] {-1, 1, 16, 32, 64})
            for (float lf : new float[] {0.75f, 0.25f, 1f, 1.9f, 4f})
                for (int colliding : new int[] {8, 9, 10, 12})
                    for (int others = 0; others <= 40; others++)
                        for (String how : new String[] {"copy", "clone", "putAll", "serial"}) {
                            int c0 = cap, n = colliding, o = others;
                            check("copy of colliding map " + how + "|cap" + cap + " lf" + lf + " colliding=" + n + " others=" + o, im -> {
                                Map<Integer, Integer> m = c0 < 0 ? im.make() : im.make(c0, lf);
                                for (int i = 0; i < n; i++) m.put(i * 32, i);
                                for (int i = 1; i <= o; i++) m.put(i, i);
                                return dump(m) + " => " + dump(copyBy(how, im, m));
                            });
                        }
    }

    static <A, B> Map<A, B> copyBy(String how, Impl im, Map<A, B> m) {
        switch (how) {
            case "copy" -> { return im.copy(m); }
            case "clone" -> { return cloneOf(m); }
            case "serial" -> { return (Map<A, B>)read(bytes(m)); }
            default -> {
                Map<A, B> c = im.make();
                if (how.endsWith("NonEmpty")) c.put(null, null);
                c.putAll(m);
                return c;
            }
        }
    }

    /* ---------------- Serialization ---------------- */

    static Object read(byte[] b) {
        try (var in = new ObjectInputStream(new ByteArrayInputStream(b))) { return in.readObject(); }
        catch (IOException | ClassNotFoundException e) { throw sneaky(e); }
    }

    static <E extends Throwable> RuntimeException sneaky(Throwable e) throws E { throw (E)e; }

    /** Replaces a length-prefixed class name in a serialization stream. */
    static byte[] rename(byte[] b, String from, String to) {
        String s = new String(b, StandardCharsets.ISO_8859_1);
        String f = "\0" + (char)from.length() + from, t = "\0" + (char)to.length() + to;
        return s.replace(f, t).getBytes(StandardCharsets.ISO_8859_1);
    }

    static byte[] toJdk(byte[] b) { return rename(b, "research.HashMap", "java.util.HashMap"); }
    static byte[] toResearch(byte[] b) { return rename(b, "java.util.HashMap", "research.HashMap"); }

    static Map<Object, Object> filled(Impl im, int cap, float lf, int n, boolean nulls) {
        Map<Object, Object> m = cap < 0 ? im.make() : im.make(cap, lf);
        for (int i = 0; i < n; i++) m.put(i % 2 == 0 ? (Object)(i * 31) : "k" + i, "v" + i);
        if (nulls) { m.put(null, null); m.put("nv", null); }
        return m;
    }

    static void serialization() {
        for (int cap : new int[] {-1, 0, 1, 4, 16, 17, 64, 1000, 1 << 29, 1 << 30})
            for (float lf : new float[] {0.01f, 0.25f, 0.75f, 1f, 4f, 100f})
                for (int n : new int[] {0, 1, 2, 3, 5, 12, 13, 14, 25, 50, 200, 1000}) {
                    if (cap > 1000 && n > 0) continue;
                    for (boolean nulls : new boolean[] {false, true}) {
                        if (cap > 1000 && nulls) continue;
                        String name = "cap" + cap + " lf" + lf + " n" + n + " nulls=" + nulls;
                        check("serial bytes|" + name, im -> {
                            Map<Object, Object> m = filled(im, cap, lf, n, nulls);
                            byte[] b = bytes(m);
                            return HexFormat.of().formatHex(im.jdk ? b : toJdk(b));
                        });
                        check("serial read other side's stream|" + name, im -> {
                            byte[] other = bytes(filled(new Impl(!im.jdk), cap, lf, n, nulls));
                            Map<Object, Object> m = (Map<Object, Object>)read(im.jdk ? toJdk(other) : toResearch(other));
                            String s = dump(m);
                            for (int i = 0; i < 20; i++) m.put("x" + i, i);
                            return s + dump(m);
                        });
                    }
                }
        for (State st : states())
            check("serial state|" + st.name, im -> {
                Map<K, V> m = st.build(im);
                byte[] b = bytes(m);
                return HexFormat.of().formatHex(im.jdk ? b : toJdk(b)) + dump((Map)read(b));
            });
        float[] lfs = {-1f, 0f, -0f, Float.NaN, Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY, Float.MIN_VALUE, 0.01f, 0.2f, 5f, 100f};
        for (int n : new int[] {0, 1, 20, 100}) {
            for (float lf : lfs)
                check("serial corrupt load factor|" + lf + " n" + n, im -> {
                    byte[] b = bytes(filled(im, -1, 0, n, false));
                    ByteBuffer.wrap(b).putFloat(block(b) - 8, lf);
                    return dump((Map)read(b));
                });
            for (int size : new int[] {Integer.MIN_VALUE, -1, 0, n - 1, n + 1, n + 100, 100_000})
                check("serial corrupt size|" + size + " n" + n, im -> {
                    byte[] b = bytes(filled(im, -1, 0, n, false));
                    ByteBuffer.wrap(b).putInt(block(b) + 6, size);
                    return dump((Map)read(b));
                });
            for (int cap : new int[] {Integer.MIN_VALUE, -1, 0, 3, Integer.MAX_VALUE})
                check("serial corrupt capacity|" + cap + " n" + n, im -> {
                    byte[] b = bytes(filled(im, -1, 0, n, false));
                    ByteBuffer.wrap(b).putInt(block(b) + 2, cap);
                    return dump((Map)read(b));
                });
            check("serial truncated|" + n, im -> {
                byte[] b = bytes(filled(im, -1, 0, n, false));
                return dump((Map)read(Arrays.copyOf(b, b.length - 3)));
            });
        }
        // Accepted: only the build patched into java.base can apply the stream filter to the table allocation (SharedSecrets, //@base).
        System.out.println("accepted: ObjectInputFilter is not asked about the table size outside java.base; not compared");
    }

    /* ---------------- Subclasses ---------------- */

    static class JSub extends java.util.HashMap<Object, Object> {
        JSub() {}
        JSub(Map<?, ?> m) { super(m); }
        @Override public Object put(Object k, Object v) { call("put" + k); return super.put(k, v); }
        @Override public Object get(Object k) { call("get" + k); return super.get(k); }
        @Override public Object remove(Object k) { call("remove" + k); return super.remove(k); }
        @Override public boolean containsKey(Object k) { call("containsKey" + k); return super.containsKey(k); }
        @Override public boolean containsValue(Object v) { call("containsValue" + v); return super.containsValue(v); }
        @Override public int size() { call("size"); return super.size(); }
        @Override public boolean isEmpty() { call("isEmpty"); return super.isEmpty(); }
        @Override public Set<Map.Entry<Object, Object>> entrySet() { call("entrySet"); return super.entrySet(); }
        @Override public Set<Object> keySet() { call("keySet"); return super.keySet(); }
        @Override public Collection<Object> values() { call("values"); return super.values(); }
        @Override public void clear() { call("clear"); super.clear(); }
        @Override public void putAll(Map<?, ?> m) { call("putAll"); super.putAll(m); }
        @Override public Object putIfAbsent(Object k, Object v) { call("putIfAbsent" + k); return super.putIfAbsent(k, v); }
        @Override public int hashCode() { call("mapHashCode"); return super.hashCode(); }
    }

    static class RSub extends research.HashMap<Object, Object> {
        RSub() {}
        RSub(Map<?, ?> m) { super(m); }
        @Override public Object put(Object k, Object v) { call("put" + k); return super.put(k, v); }
        @Override public Object get(Object k) { call("get" + k); return super.get(k); }
        @Override public Object remove(Object k) { call("remove" + k); return super.remove(k); }
        @Override public boolean containsKey(Object k) { call("containsKey" + k); return super.containsKey(k); }
        @Override public boolean containsValue(Object v) { call("containsValue" + v); return super.containsValue(v); }
        @Override public int size() { call("size"); return super.size(); }
        @Override public boolean isEmpty() { call("isEmpty"); return super.isEmpty(); }
        @Override public Set<Map.Entry<Object, Object>> entrySet() { call("entrySet"); return super.entrySet(); }
        @Override public Set<Object> keySet() { call("keySet"); return super.keySet(); }
        @Override public Collection<Object> values() { call("values"); return super.values(); }
        @Override public void clear() { call("clear"); super.clear(); }
        @Override public void putAll(Map<?, ?> m) { call("putAll"); super.putAll(m); }
        @Override public Object putIfAbsent(Object k, Object v) { call("putIfAbsent" + k); return super.putIfAbsent(k, v); }
        @Override public int hashCode() { call("mapHashCode"); return super.hashCode(); }
    }

    static Map<Object, Object> sub(Impl im) { return im.jdk ? new JSub() : new RSub(); }
    static Map<Object, Object> sub(Impl im, Map<?, ?> m) { return im.jdk ? new JSub(m) : new RSub(m); }

    static void subclasses() {
        Map<String, BiFunction<Impl, Map<Object, Object>, Object>> all = new LinkedHashMap<>();
        all.put("put", (im, m) -> m.put(1, 2));
        all.put("get", (im, m) -> "" + m.get(1) + m.getOrDefault(1, 3) + m.containsKey(1) + m.containsValue("v1"));
        all.put("defaults", (im, m) -> "" + m.putIfAbsent("n", 1) + m.computeIfAbsent("m", k -> 1) + m.computeIfPresent("m", (k, v) -> 2)
                + m.compute("m", (k, v) -> null) + m.merge("k1", 1, (a, b) -> b) + m.replace("k1", 2) + m.replace("k1", 2, 3) + m.remove("k1", 3));
        all.put("forEach", (im, m) -> { m.forEach((k, v) -> {}); m.replaceAll((k, v) -> v); return ""; });
        all.put("putAll", (im, m) -> { m.putAll(filled(im, -1, 0, 30, false)); return dump(m); });
        all.put("putAll of sub", (im, m) -> { Map<Object, Object> o = im.make(); o.putAll(m); return dump(o); });
        all.put("copy of sub", (im, m) -> dump(im.copy(m)));
        all.put("sub copy of sub", (im, m) -> dump(sub(im, m)));
        all.put("sub copy of plain", (im, m) -> dump(sub(im, filled(im, -1, 0, 30, false))));
        all.put("anonymous sub copy", (im, m) -> dump(im.jdk ? new java.util.HashMap<>(m) {} : new research.HashMap<>(m) {}));
        all.put("clone", (im, m) -> { Map c = cloneOf(m); return c.getClass().getSimpleName().substring(1) + dump(c); });
        all.put("views", (im, m) -> "" + m.keySet().contains("k1") + m.keySet().remove("k1") + m.values().contains("v2") + m.values().remove("v2")
                + m.entrySet().remove(Map.entry(0, "v0")) + m.keySet().removeAll(List.of("k3")) + m.entrySet().contains(Map.entry(124, "v4"))
                + m.keySet().toArray().length + m.values().toArray(new Object[0]).length + m.keySet().size() + m.values().isEmpty());
        all.put("viewClear", (im, m) -> { m.keySet().clear(); return ""; });
        all.put("equals", (im, m) -> m.equals(filled(im, -1, 0, 5, false)) + " " + filled(im, -1, 0, 5, false).equals(m));
        all.put("equals self kind", (im, m) -> m.equals(sub(im, m)));
        all.put("hashCode/toString", (im, m) -> "" + m.hashCode() + m);
        all.put("serial", (im, m) -> {
            byte[] b = bytes(m);
            Map r = (Map)read(b);
            return HexFormat.of().formatHex(im.jdk ? rename(b, "research.ContractTest$JSub", "research.ContractTest$XSub")
                    : rename(b, "research.ContractTest$RSub", "research.ContractTest$XSub")).replaceAll(".*7708", "") + dump(r);
        });
        for (int n : new int[] {0, 5, 30})
            all.forEach((name, f) -> check("subclass " + name + "|n" + n, im -> {
                Map<Object, Object> m = sub(im);
                for (int i = 0; i < n; i++) m.put(i % 2 == 0 ? (Object)(i * 31) : "k" + i, "v" + i);
                logging = true;
                Object r = attempt(() -> f.apply(im, m));
                logging = false;
                return r + " calls " + LOG;
            }));
        for (String bad : new String[] {"sizeTooBig", "sizeZero", "sizeTooSmall", "sizeNegative"})
            for (int n : new int[] {0, 1, 40}) {
                Function<Impl, Map<Object, Object>> source = im -> {
                    Map<Object, Object> real = filled(im, -1, 0, n, false);
                    return new AbstractMap<>() {
                        @Override public Set<Entry<Object, Object>> entrySet() { return real.entrySet(); }
                        @Override public int size() { return bad.equals("sizeTooBig") ? 1000 : bad.equals("sizeZero") ? 0 : bad.equals("sizeTooSmall") ? 1 : -1; }
                    };
                };
                check("foreign map with wrong size|" + bad + " n" + n, im -> {
                    Map<Object, Object> a = im.make();
                    a.put("z", 1);
                    a.putAll(source.apply(im));
                    return dump(im.copy(source.apply(im))) + dump(a);
                });
            }
    }

    /* ---------------- Tiny MAX_CELLS: contents only ---------------- */

    static void limits() {
        for (float lf : new float[] {0.25f, 0.5f, 0.75f, 1f, 2f, 5f})
            for (int cap : new int[] {-1, 1, 64, 1000})
                for (int hashes = 0; hashes < 3; hashes++) {
                    int mode = hashes;
                    check("limits|lf" + lf + " cap" + cap + " hashes" + mode, im -> {
                        Map<Object, Object> m = cap < 0 ? im.make(16, lf) : im.make(cap, lf);
                        Random r = new Random(cap * 31 + mode);
                        StringBuilder out = new StringBuilder();
                        IntFunction<Object> key = i -> mode == 0 ? (Object)i : mode == 1 ? new C(i, i * 0x9E3779B9) : new C(i, i % 200);
                        for (int step = 0; step < 30_000; step++) {
                            int id = r.nextInt(step < 10_000 ? 5000 : 2000), op = r.nextInt(step < 10_000 ? 6 : 10);
                            Object k = key.apply(id);
                            out.append(switch (op) {
                                case 0, 1, 2 -> m.put(k, step);
                                case 3 -> m.get(k);
                                case 4 -> m.computeIfAbsent(k, x -> 1);
                                case 5 -> m.merge(k, 1, (a, b) -> (int)a % 3 == 0 ? null : a);
                                default -> m.remove(k);
                            }).append(' ');
                            if (step % 3000 == 2999) {
                                out.append(m.size()).append(sorted(m)).append(sorted(im.copy(m))).append(sorted(cloneOf(m)))
                                   .append(sorted((Map)read(bytes(m))));
                                for (var it = m.entrySet().iterator(); it.hasNext(); ) {
                                    var e = it.next();
                                    int v = (int)e.getValue();
                                    if (v % 5 == 0) it.remove();
                                    else if (v % 5 == 1) e.setValue(v + 1);
                                }
                                out.append(sorted(m));
                                int[] count = {0};
                                m.keySet().spliterator().forEachRemaining(x -> count[0]++);
                                m.values().removeIf(v -> (int)v % 7 == 0);
                                Map<Object, Object> big = im.make();
                                big.putAll(m);
                                m.putAll(big);
                                out.append(count[0]).append(sorted(m)).append(m.equals(big)).append(m.keySet().toArray().length)
                                   .append(m.containsValue(step)).append(m.entrySet().stream().count());
                            }
                            if (step == 25_000) m.clear();
                        }
                        return out.toString();
                    });
                }
    }

    static String sorted(Map<?, ?> m) {
        List<String> l = new ArrayList<>();
        m.forEach((k, v) -> l.add(k + "=" + v));
        Collections.sort(l);
        return l.toString();
    }

    /* ---------------- */

    public static void main(String[] args) {
        Map<String, Runnable> parts = new LinkedHashMap<>();
        if (args.length > 0 && args[0].equals("limits"))
            parts.put("limits", ContractTest::limits);
        else {
            parts.put("constructors", ContractTest::constructors);
            parts.put("calls", ContractTest::calls);
            parts.put("exceptions", ContractTest::exceptions);
            parts.put("nulls", ContractTest::nulls);
            parts.put("computeModification", ContractTest::computeModification);
            parts.put("traversalModification", ContractTest::traversalModification);
            parts.put("iteratorProtocol", ContractTest::iteratorProtocol);
            parts.put("views", ContractTest::views);
            parts.put("entries", ContractTest::entries);
            parts.put("spliterators", ContractTest::spliterators);
            parts.put("copies", () -> { copies(); collisionShapes(); });
            parts.put("serialization", ContractTest::serialization);
            parts.put("subclasses", ContractTest::subclasses);
        }
        parts.forEach((name, part) -> {
            if (args.length > 0 && !List.of(args).contains(name)) return;
            long t = System.nanoTime();
            int before = checks;
            part.run();
            System.out.printf("-- %s: %d scenarios, %d ms%n", name, checks - before, (System.nanoTime() - t) / 1_000_000);
        });
        System.out.println("\n" + accepted + " scenarios differ only by fewer equals/compareTo calls (accepted)");
        System.out.println(fewerVisits + " scenarios differ only by what is visited before or after a ConcurrentModificationException (accepted)");
        System.out.println(checks + " scenarios, " + failures.values().stream().mapToInt(x -> x).sum() + " mismatches in "
                + failures.size() + " groups");
        failures.forEach((g, n) -> System.out.println("  " + n + "  " + g));
        System.exit(failures.isEmpty() ? 0 : 1);
    }
}
