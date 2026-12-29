package research;

import java.util.*;
import java.util.function.Consumer;

/**
 * Differential fuzzer: java.util.HashMap against research.HashMap. Compares results, exceptions, iteration order after every few steps,
 * and iterator behaviour. usage: Fuzz [seeds] [steps] [first seed]
 */
public class Fuzz {
    /** Key with a chosen hash. Comparable only for some, to reach every branch of the tree code except identity-hash tie breaks. */
    static class K implements Comparable<K> {
        final int id, h;
        K(int id, int h) { this.id = id; this.h = h; }
        @Override public int hashCode() { return h; }
        @Override public boolean equals(Object o) { return o instanceof K k && k.id == id; }
        @Override public int compareTo(K o) { return Integer.compare(id, o.id); }
        @Override public String toString() { return "K" + id + "#" + h; }
    }

    interface Op { Object run(Map<Object, Object> m); }

    static Object attempt(Op op, Map<Object, Object> m) {
        try { return op.run(m); } catch (RuntimeException e) { return e.getClass().getName() + ": " + e.getMessage(); }
    }

    static Object key(Random r, int range, int hashBits) {
        int id = r.nextInt(range);
        if (id == 0) return null;
        int h = hashBits == 0 ? 7 : (id * 0x9E3779B9) >>> (32 - hashBits);
        if (hashBits == 33) h = id; // dense
        return new K(id, h);
    }

    /**
     * For maps with Integer keys, which have code of their own: k as an Integer with the same hash. Sometimes, and rarely if it is to be inserted, k itself or
     * null: keys that are no Integers but have the hash of one.
     */
    @SuppressWarnings("removal")
    static Object integer(Random r, Object k, boolean insert) {
        int h = k == null ? 0 : k.hashCode();
        return r.nextInt(insert ? 500 : 4) != 0 ? new Integer(h) : h == 0 ? null : k;
    }

    /** Whether java.util.HashMap has a tree bin; null if java.util is not opened (--add-opens java.base/java.util=ALL-UNNAMED). */
    static Boolean hasTree(Map<?, ?> m) {
        try {
            var f = java.util.HashMap.class.getDeclaredField("table");
            f.setAccessible(true);
            Object[] t = (Object[])f.get(m);
            if (t != null) for (Object e : t) if (e != null && e.getClass().getSimpleName().equals("TreeNode")) return true;
            return false;
        } catch (ReflectiveOperationException | RuntimeException e) { return null; }
    }

    static String difference(String p, String q) {
        int i = 0;
        while (i < p.length() && i < q.length() && p.charAt(i) == q.charAt(i)) i++;
        i = Math.max(0, i - 60);
        return "at " + i + ": " + p.substring(i, Math.min(p.length(), i + 160)) + "  <>  " + q.substring(i, Math.min(q.length(), i + 160));
    }

    /** Structure of the table: every cell is in one chain, in the free list, or unused and empty. Nothing keeps references to removed mappings. */
    static void validate(HashMap<?, ?> m) {
        int[] mt = m.meta;
        Object[] t = m.cells;
        if (mt == null) return;
        int cap = m.capacity(), found = 0;
        if (m.loadFactor > 0) for (Object k : m.keySet()) check(k instanceof Integer, "not only Integers");
        BitSet used = new BitSet();
        for (int b = 0; b < cap; b++) {
            int c = HashMap.firstCell(mt, b);
            boolean set = (HashMap.occupied(mt, b & ~63, cap) >>> b & 1) != 0;
            if (c == HashMap.IN_BIN) {
                for (HashMap.Node<?, ?> e = HashMap.firstNode(t, b); e != null; e = e.next) { found++; check((e.hash & (cap - 1)) == b, "node in wrong bin"); }
                if (mt.length != HashMap.LISTS) { used.set(b); check(t[2 * b] != null, "empty bin"); }
            }
            check(set == (c != HashMap.ABSENT), "occupied");
            for (; c >= 0; c = HashMap.nextCell(mt, c)) {
                check(!used.get(c), "cell in two chains");
                used.set(c); found++;
                int h = HashMap.hashAt(mt, c, b);
                check((h & (cap - 1)) == b && HashMap.hash(t[2 * c]) == h, "hash");
            }
        }
        check(found == m.size, "size");
        if (mt.length == HashMap.LISTS) return;
        if (mt.length > HashMap.SMALL) {
            int p = HashMap.mask(mt) + 1, top = mt[mt.length - 2];
            check(t.length == 2 * (mt.length - 2), "lengths");
            BitSet free = new BitSet();
            for (int c = mt[mt.length - 1]; c != 0; c = mt[c]) { check(c >= p && !free.get(c) && !used.get(c), "free list"); free.set(c); }
            for (int c = p; c < mt.length - 2; c++) check((used.get(c) || free.get(c)) == (c < top), "lost overflow cell");
        }
        for (int c = 0; c < t.length / 2; c++) if (!used.get(c)) check(t[2 * c] == null && t[2 * c + 1] == null, "leaked reference");
    }

    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    static class Changing { int h; final String s; Changing(int h, String s) { this.h = h; this.s = s; } public int hashCode() { return h; } public String toString() { return s; } }

    /** Situations that random operations rarely reach. */
    static void scenarios(Random r) {
        // a tree that iterators have shrunk to a few nodes (Iterator.remove does not turn it back into a list), then a resize, then new nodes
        Map<Object, Object> x = new java.util.HashMap<>(64), y = new HashMap<>(64);
        int left = 1 + r.nextInt(3), n = 10 + r.nextInt(10), seed = r.nextInt();
        for (Map<Object, Object> m : List.of(x, y)) {
            Random q = new Random(seed);
            for (int i = 0; i < n; i++) m.put(new K(i, 5 + 64 * q.nextInt(4)), i);
            int k = n;
            for (Iterator<Object> it = m.keySet().iterator(); it.hasNext() && k > left; k--) { it.next(); it.remove(); }
            for (int i = 100; i < 160; i++) m.put(new K(i, 6 + i % 50), i); // other buckets
            for (int i = 200; i < 206; i++) m.put(new K(i, 5 + 64 * q.nextInt(4)), i);
        }
        check(x.toString().equals(y.toString()), "shrunk tree: " + x + " " + y);
        // only Integers, some of them in a tree; then a key that is none, with the hash of one of them, goes into that tree, which becomes a chain again
        x = new java.util.HashMap<>(64); y = new HashMap<>(64);
        int other = r.nextInt(12), end = r.nextInt(12);
        List<StringBuilder> log = List.of(new StringBuilder(), new StringBuilder());
        for (Map<Object, Object> m : List.of(x, y)) {
            StringBuilder sb = log.get(m == x ? 0 : 1);
            for (int i = 0; i < 12; i++) m.put(5 + 64 * i, i);
            m.put(new K(1, 5 + 64 * other), "K");
            if (m == y) validate((HashMap<?, ?>)m);
            for (int i = 0; i < 12; i++) if (i != end) { m.remove(5 + 64 * i); sb.append(m.get(5 + 64 * other)).append(m.get(new K(1, 5 + 64 * other))).append(m); }
        }
        validate((HashMap<?, ?>)y);
        check(log.get(0).toString().equals(log.get(1).toString()), "another key in a tree of Integers: " + log);
        // a copy of a map with a chain of 9 in 32 buckets: inserting one by one would double the capacity once more
        x = new java.util.HashMap<>(); y = new HashMap<>();
        for (Map<Object, Object> m : List.of(x, y)) { for (int i = 0; i < 9; i++) m.put(new K(i, 32 * i), i); for (int i = 10; i < 14; i++) m.put(new K(i, i), i); }
        check(new java.util.HashMap<>(x).toString().equals(new HashMap<>(y).toString()), "copy with a long chain");
        // the table grows during an iteration, without a modCount change, at any position, especially between two groups of 64 buckets
        int at = r.nextBoolean() ? 45 + r.nextInt(5) : 1 + r.nextInt(49), bits = r.nextInt();
        List<String> seen = new ArrayList<>();
        for (Map<Object, Object> m : List.of(new java.util.HashMap<Object, Object>(64), new HashMap<Object, Object>(64))) {
            for (int i = 0; i < 48; i++) m.put(new K(i, 15 + i + (bits >>> i & 1) * 64), i);
            m.computeIfAbsent(new K(48, 63), q -> 48); // 49 mappings: the next compute method resizes
            StringBuilder sb = new StringBuilder(); int k = 0;
            for (Object o : m.keySet()) { sb.append(o); if (++k == at) m.merge(new K(0, 15 + (bits & 1) * 64), 0, (o1, o2) -> o2); if (k > 200) break; }
            seen.add(sb.toString());
        }
        check(seen.get(0).equals(seen.get(1)), "grown during iteration at " + at + ": " + seen);
        // keys whose hash code changes while they are in the map: copies are repaired
        List<Changing> ks = new ArrayList<>();
        x = new java.util.HashMap<>(); y = new HashMap<>();
        for (int i = r.nextInt(40); i >= 0; i--) { Changing k = new Changing(r.nextInt(50), "k" + i); ks.add(k); x.put(k, i); y.put(k, i); }
        for (Changing k : ks) if (r.nextInt(4) == 0) k.h = r.nextInt(50);
        check(x.toString().equals(y.toString()) && new java.util.HashMap<>(x).toString().equals(new HashMap<>(y).toString()), "changed keys");
        for (Changing k : ks) check(Objects.equals(x.get(k), y.get(k)) && Objects.equals(new java.util.HashMap<>(x).get(k), new HashMap<>(y).get(k)), "changed keys, get");
        // keys with the same hash code that become equal while they are in the map: a copy keeps only one of them
        int number = 2 + r.nextInt(11); int[] id = new int[number];
        class Merging { final int i; Merging(int i) { this.i = i; } public int hashCode() { return i % 5; } public boolean equals(Object o) { return o instanceof Merging m && id[i] == id[m.i]; } public String toString() { return "m" + i; } }
        x = new java.util.HashMap<>(); y = new HashMap<>();
        for (int i = 0; i < number; i++) { id[i] = i; Merging k = new Merging(i); x.put(k, i); y.put(k, i); }
        for (int i = 5; i < number; i++) if (r.nextBoolean()) id[i] = i - 5;
        check(new java.util.HashMap<>(x).toString().equals(new HashMap<>(y).toString()) && x.toString().equals(y.toString()), "keys that became equal");
    }

    public static void main(String[] a) {
        int seeds = a.length > 0 ? Integer.parseInt(a[0]) : 2000, steps = a.length > 1 ? Integer.parseInt(a[1]) : 3000;
        int first = a.length > 2 ? Integer.parseInt(a[2]) : 0;
        long bins = 0, trees = 0;
        for (int seed = first; seed < first + seeds; seed++) {
            Random r = new Random(seed);
            scenarios(new Random(~seed));
            float[] lfs = {.75f, .75f, .75f, .75f, 1f, .5f, .25f, 2f, 5f, .9f};
            float lf = lfs[r.nextInt(lfs.length)];
            int cap = 1 << r.nextInt(8), kind = r.nextInt(3);
            Map<Object, Object> x = kind == 0 ? new java.util.HashMap<>() : kind == 1 ? new java.util.HashMap<>(cap) : new java.util.HashMap<>(cap, lf);
            HashMap<Object, Object> y = kind == 0 ? new HashMap<>() : kind == 1 ? new HashMap<>(cap) : new HashMap<>(cap, lf);
            int range = 2 << r.nextInt(12), bits = new int[]{0, 2, 4, 8, 16, 32, 32, 33}[r.nextInt(8)], removeBias = 1 + r.nextInt(4);
            for (int s = 0; s < steps; s++) {
                Object anyKey = key(r, range, bits);
                Object v = r.nextInt(12) == 0 ? null : r.nextInt(100);
                int n = r.nextInt(27 + 2 * removeBias), z = r.nextInt();
                Object k = seed % 3 == 2 ? integer(r, anyKey, n < 9 || n >= 12 && n < 26 && n != 17) : anyKey;
                Op op = switch (n) {
                    case 0, 1, 2, 3 -> m -> m.put(k, v);
                    case 4 -> m -> m.putIfAbsent(k, v);
                    case 5 -> m -> m.computeIfAbsent(k, q -> v);
                    case 6 -> m -> m.computeIfPresent(k, (q, o) -> (z & 3) == 0 ? null : v);
                    case 7 -> m -> m.compute(k, (q, o) -> (z & 3) == 0 ? null : o == null ? v : o);
                    case 8 -> m -> m.merge(k, v, (o, w) -> (z & 3) == 0 ? null : w);
                    case 9 -> m -> m.get(k) + "/" + m.containsKey(k) + "/" + m.getOrDefault(k, "none");
                    case 10 -> m -> m.replace(k, v) + "/" + m.replace(k, v, z);
                    case 11 -> m -> m.remove(k, v);
                    case 12 -> m -> { // walk, removing and writing through at random
                        Random q = new Random(z); StringBuilder sb = new StringBuilder(); List<Map.Entry<Object, Object>> kept = new ArrayList<>();
                        for (Iterator<Map.Entry<Object, Object>> it = m.entrySet().iterator(); it.hasNext(); ) {
                            Map.Entry<Object, Object> e = it.next(); sb.append(e);
                            int w = q.nextInt(8); if (w == 0) it.remove(); else { if (w == 1) e.setValue(w); kept.add(e); }
                        }
                        return sb.append(kept).toString();
                    };
                    case 13 -> m -> { Iterator<Object> it = m.keySet().iterator(); it.next(); m.put(k, v); return it.next(); };
                    case 14 -> m -> { Iterator<Object> it = m.values().iterator(); Object f = it.next(); it.remove(); it.remove(); return f; };
                    case 15 -> m -> { StringBuilder sb = new StringBuilder(); m.forEach((p, q) -> sb.append(p).append(q)); m.replaceAll((p, q) -> (z & 7) == 0 ? q : q == null ? 0 : q); return sb.toString(); };
                    case 16 -> m -> { Spliterator<Map.Entry<Object, Object>> sp = m.entrySet().spliterator(); StringBuilder sb = new StringBuilder(); sp.tryAdvance(e -> sb.append(e));
                        Spliterator<Map.Entry<Object, Object>> sq = m.entrySet().spliterator(), t = sq.trySplit(); sb.append(sq.characteristics()).append(sq.estimateSize());
                        if (t != null) { t.tryAdvance(e -> sb.append(e)); t.forEachRemaining(e -> sb.append(e)); } sq.forEachRemaining(e -> sb.append(e)); sp.forEachRemaining(e -> sb.append(e)); return sb.toString(); };
                    case 17 -> m -> m.entrySet().contains(new AbstractMap.SimpleEntry<>(k, v)) + "/" + m.containsValue(v) + "/" + m.keySet().contains(k) + "/" + m.hashCode();
                    case 18 -> m -> { if ((z & 63) == 0) m.clear(); else if ((z & 63) == 1) m.putAll(new java.util.TreeMap<>(Map.of(1, 2, 3, 4))); return m.size(); };
                    case 19 -> m -> { m.keySet().forEach(q -> { if ((z & 15) == 0) m.put("new" + z, 1); }); return null; };
                    case 20 -> m -> { Iterator<Map.Entry<Object, Object>> it = m.entrySet().iterator(); it.next(); m.remove(k); return it.next().toString(); };
                    case 21 -> bits < 32 || lf > 1 || (z & 7) != 0 || hasTree(x) != Boolean.FALSE ? m -> m.get(k) : m -> { // entries kept across moves and resizes (not when bins turn into trees: there HashMap's entries go stale)
                        List<Map.Entry<Object, Object>> kept = new ArrayList<>(m.entrySet()); Random q = new Random(z);
                        for (int i = q.nextInt(40); i > 0; i--) { int id = 5000 + q.nextInt(3000); m.put(new K(id, id * 0x9E3779B9), i); }
                        for (Map.Entry<Object, Object> e : kept) if (q.nextInt(3) == 0) m.put(e.getKey(), q.nextInt(9));
                        String before = kept.toString();
                        for (Map.Entry<Object, Object> e : kept) if (q.nextInt(3) == 0) before += e.setValue(q.nextInt(9));
                        return before + m;
                    };
                    case 22, 23, 24 -> m -> { // a compute method can make the table grow while a traversal goes on, and that is no concurrent modification
                        int grow = z & 31; for (int i = 0; i < grow; i++) { int id = 9000 + (z >>> 8) % 1000 + i; m.computeIfAbsent(new K(id, id * 0x9E3779B9), q -> 1); }
                        StringBuilder sb = new StringBuilder(); int[] c = {0}; int at = 1 + (z >>> 5 & 7);
                        Consumer<Object> visit = e -> { sb.append(e); if (++c[0] == at) m.merge(m.keySet().iterator().next(), 5, (o, w) -> w); };
                        try {
                            if (n == 22) for (Object e : m.entrySet()) visit.accept(e + "");
                            else if (n == 23) { if ((z & 32) == 0) m.forEach((p, q) -> visit.accept(p + "=" + q)); else m.replaceAll((p, q) -> { visit.accept(p); return q; }); }
                            else { Spliterator<Object> sp = m.keySet().spliterator(); for (int i = z >>> 10 & 7; i > 0; i--) sp.tryAdvance(visit); if ((z & 64) == 0) sp.forEachRemaining(visit); else while (sp.tryAdvance(visit)) { } }
                        } catch (ConcurrentModificationException e) { sb.append(e); }
                        return sb.toString();
                    };
                    case 25 -> m -> { // how many mappings are visited before a structural change is reported
                        int[] c = {0}; int at = 1 + (z >>> 3 & 7);
                        try { if ((z & 6) == 0) m.forEach((p, q) -> { if (++c[0] == at) m.remove(p); }); else if ((z & 1) == 0) m.forEach((p, q) -> { if (++c[0] == 3) m.put("x" + z, 1); }); else m.values().forEach(q -> { if (++c[0] == 3) m.put("x" + z, 1); }); }
                        catch (ConcurrentModificationException e) { return c[0]; } return -c[0]; };
                    case 26 -> m -> { // copies, which then grow on their own
                        Map<Object, Object> c = (Map<Object, Object>)(m instanceof java.util.HashMap<Object, Object> h ? h.clone() : ((HashMap<Object, Object>)m).clone());
                        Map<Object, Object> d = m instanceof java.util.HashMap ? new java.util.HashMap<>(m) : new HashMap<>(m);
                        if (m instanceof HashMap) { validate((HashMap<Object, Object>)c); validate((HashMap<Object, Object>)d); }
                        for (int i = z & 15; i > 0; i--) { c.put("c" + i, i); d.remove(k); d.put("d" + i, i); }
                        return c.toString() + d + m.size();
                    };
                    default -> m -> m.remove(k);
                };
                Object p = attempt(op, x), q = attempt(op, y);
                if (!Objects.equals(p, q) && !(n == 25 && hasTree(x) != Boolean.FALSE)) throw new Error("seed " + seed + " step " + s + " op " + n + " (lf " + lf + ", kind " + kind + ", cap " + cap + ", bits " + bits + ", size " + x.size() + ", modulo " + (z & 63) + ", tree " + hasTree(x) + "): " + difference("" + p, "" + q));
                if (x.size() != y.size()) throw new Error("size, seed " + seed + " step " + s + " op " + n);
                if ((s & 31) == 0) try { validate(y); } catch (AssertionError e) { throw new Error("structure, seed " + seed + " step " + s + " op " + n + " (lf " + lf + ", kind " + kind + ", cap " + cap + ", bits " + bits + ")", e); }
                if ((s & 7) == 0) {
                    if (!Arrays.equals(x.keySet().toArray(), y.keySet().toArray()) || !new ArrayList<>(x.values()).equals(new ArrayList<>(y.values())))
                        throw new Error("order, seed " + seed + " step " + s + " op " + n + ": " + difference("" + x, "" + y));
                }
            }
            Map<Object, Object> cx = (Map<Object, Object>)((java.util.HashMap<Object, Object>)x).clone(), cy = (Map<Object, Object>)y.clone();
            if (!cx.toString().equals(cy.toString()) || !x.equals(y) || !y.equals(x) || !new java.util.HashMap<>(x).toString().equals(new HashMap<>(y).toString()))
                throw new Error("copies, seed " + seed);
            if (y.meta != null && y.meta.length > HashMap.SMALL) for (int c = 0; c <= HashMap.mask(y.meta); c++) if (HashMap.firstCell(y.meta, c) == HashMap.IN_BIN) { if (y.cells[2 * c] instanceof HashMap.TreeNode) trees++; else bins++; }
        }
        System.out.println(seeds + " seeds x " + steps + " steps agree; final maps held " + bins + " list bins and " + trees + " trees");
    }
}
