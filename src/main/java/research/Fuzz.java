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

    public static void main(String[] a) {
        int seeds = a.length > 0 ? Integer.parseInt(a[0]) : 2000, steps = a.length > 1 ? Integer.parseInt(a[1]) : 3000;
        int first = a.length > 2 ? Integer.parseInt(a[2]) : 0;
        long bins = 0, trees = 0;
        for (int seed = first; seed < first + seeds; seed++) {
            Random r = new Random(seed);
            float[] lfs = {.75f, .75f, .75f, .75f, 1f, .5f, .25f, 2f, 5f, .9f};
            float lf = lfs[r.nextInt(lfs.length)];
            int cap = 1 << r.nextInt(8), kind = r.nextInt(3);
            Map<Object, Object> x = kind == 0 ? new java.util.HashMap<>() : kind == 1 ? new java.util.HashMap<>(cap) : new java.util.HashMap<>(cap, lf);
            HashMap<Object, Object> y = kind == 0 ? new HashMap<>() : kind == 1 ? new HashMap<>(cap) : new HashMap<>(cap, lf);
            int range = 2 << r.nextInt(12), bits = new int[]{0, 2, 4, 8, 16, 32, 32, 33}[r.nextInt(8)], removeBias = 1 + r.nextInt(4);
            for (int s = 0; s < steps; s++) {
                Object k = key(r, range, bits);
                Object v = r.nextInt(12) == 0 ? null : r.nextInt(100);
                int n = r.nextInt(27 + 2 * removeBias), z = r.nextInt();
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
                        int[] c = {0}; try { if ((z & 1) == 0) m.forEach((p, q) -> { if (++c[0] == 3) m.put("x" + z, 1); }); else m.values().forEach(q -> { if (++c[0] == 3) m.put("x" + z, 1); }); }
                        catch (ConcurrentModificationException e) { return c[0]; } return -c[0]; };
                    case 26 -> m -> { // copies, which then grow on their own
                        Map<Object, Object> c = (Map<Object, Object>)(m instanceof java.util.HashMap<Object, Object> h ? h.clone() : ((HashMap<Object, Object>)m).clone());
                        Map<Object, Object> d = m instanceof java.util.HashMap ? new java.util.HashMap<>(m) : new HashMap<>(m);
                        for (int i = z & 15; i > 0; i--) { c.put("c" + i, i); d.remove(k); d.put("d" + i, i); }
                        return c.toString() + d + m.size();
                    };
                    default -> m -> m.remove(k);
                };
                Object p = attempt(op, x), q = attempt(op, y);
                if (!Objects.equals(p, q) && !(n == 25 && hasTree(x) != Boolean.FALSE)) throw new Error("seed " + seed + " step " + s + " op " + n + " (lf " + lf + ", kind " + kind + ", cap " + cap + ", bits " + bits + ", size " + x.size() + ", modulo " + (z & 63) + ", tree " + hasTree(x) + "): " + difference("" + p, "" + q));
                if (x.size() != y.size()) throw new Error("size, seed " + seed + " step " + s + " op " + n);
                if ((s & 7) == 0) {
                    if (!Arrays.equals(x.keySet().toArray(), y.keySet().toArray()) || !new ArrayList<>(x.values()).equals(new ArrayList<>(y.values())))
                        throw new Error("order, seed " + seed + " step " + s + " op " + n + ": " + difference("" + x, "" + y));
                }
            }
            Map<Object, Object> cx = (Map<Object, Object>)((java.util.HashMap<Object, Object>)x).clone(), cy = (Map<Object, Object>)y.clone();
            if (!cx.toString().equals(cy.toString()) || !x.equals(y) || !y.equals(x) || !new java.util.HashMap<>(x).toString().equals(new HashMap<>(y).toString()))
                throw new Error("copies, seed " + seed);
            if (y.meta != null && y.meta.length > HashMap.SMALL) for (int c = 0; c < y.meta.length; c++) if (y.meta[c] < 0) { if (y.cells[2 * c] instanceof HashMap.TreeNode) trees++; else bins++; }
        }
        System.out.println(seeds + " seeds x " + steps + " steps agree; final maps held " + bins + " list bins and " + trees + " trees");
    }
}
