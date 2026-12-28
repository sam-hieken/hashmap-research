import java.io.*;
import java.util.*;

/** Prints a deterministic transcript of random operations on the four classes; run on both JVMs and compare. */
public class Diff {
    static final StringBuilder out = new StringBuilder();
    record Bad(int id) implements Comparable<Bad> { public int hashCode() { return id & 3; } public int compareTo(Bad o) { return id - o.id; } }
    static Object key(Random r, int mode, int range) {
        int k = r.nextInt(range);
        if (k == 0) return null;
        return switch (mode) { case 0 -> k; case 1 -> "s" + k; case 2 -> new Bad(k); default -> (long) k << 32 | k; };
    }
    static String ser(Object o) throws Exception {
        var b = new ByteArrayOutputStream();
        try (var s = new ObjectOutputStream(b)) { s.writeObject(o); }
        return Base64.getEncoder().encodeToString(b.toByteArray());
    }
    static Object deser(String s) throws Exception {
        return new ObjectInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(s))).readObject();
    }
    static void line(Object o) { out.append(o).append('\n'); }

    public static void main(String[] args) throws Exception {
        if (args.length > 0) { // read back the other JVM's streams
            for (String l : java.nio.file.Files.readAllLines(java.nio.file.Path.of(args[0])))
                if (l.startsWith("SER ")) {
                    Object o = deser(l.substring(4));
                    System.out.println(o.getClass().getSimpleName() + " " + o);
                }
            return;
        }
        for (int seed = 0; seed < 1500; seed++) {
            Random r = new Random(seed);
            int mode = r.nextInt(4), range = 1 + r.nextInt(seed % 10 == 0 ? 3000 : 60), ops = r.nextInt(range * 3 + 5);
            int cap = r.nextInt(40); float lf = new float[] {0.25f, 0.75f, 1f, 3f, 10f}[r.nextInt(5)];
            Map<Object,Integer> h = r.nextBoolean() ? new HashMap<>() : new HashMap<>(cap, lf);
            LinkedHashMap<Object,Integer> l = r.nextBoolean() ? new LinkedHashMap<>(cap, lf, r.nextBoolean()) : new LinkedHashMap<>() {
                protected boolean removeEldestEntry(Map.Entry<Object,Integer> e) { return size() > 20; }
            };
            boolean anonymous = l.getClass() != LinkedHashMap.class;
            Set<Object> hs = r.nextBoolean() ? new HashSet<>() : new HashSet<>(cap, lf);
            LinkedHashSet<Object> ls = r.nextBoolean() ? new LinkedHashSet<>() : new LinkedHashSet<>(cap, lf);
            for (int i = 0; i < ops; i++) {
                Object k = key(r, mode, range); int v = r.nextInt(100), op = r.nextInt(18);
                Integer vv = v < 5 ? null : v;
                for (Map<Object,Integer> m : List.of(h, l)) {
                    Object res = switch (op) {
                        case 0, 1, 2, 3 -> m.put(k, vv);
                        case 4 -> m.remove(k);
                        case 5 -> m.get(k);
                        case 6 -> m.putIfAbsent(k, vv);
                        case 7 -> m.computeIfAbsent(k, x -> vv);
                        case 8 -> m.computeIfPresent(k, (x, y) -> vv);
                        case 9 -> m.compute(k, (x, y) -> vv);
                        case 10 -> m.merge(k, v, (a, b) -> a + b > 100 ? null : a + b);
                        case 11 -> m.replace(k, vv);
                        case 12 -> m.remove(k, vv);
                        case 13 -> { var it = m.entrySet().iterator(); while (it.hasNext()) { var e = it.next(); if (r.nextInt(1) == 0 && java.util.Objects.equals(e.getKey(), k)) it.remove(); else if (e.getValue() != null && e.getValue() == v) e.setValue(v + 1); } yield null; }
                        case 14 -> m.getOrDefault(k, -1);
                        case 15 -> m.containsKey(k) + " " + m.containsValue(vv);
                        case 16 -> { if (v < 3) m.clear(); yield m.size(); }
                        default -> { if (m instanceof LinkedHashMap<Object,Integer> x) { if (!anonymous && v < 50) x.putFirst(k, vv); else if (v < 80) x.putLast(k, vv); else x.pollFirstEntry(); } yield null; }
                    };
                    out.append(res).append(';');
                }
                switch (op % 3) { case 0, 1 -> { hs.add(k); ls.add(k); } default -> { hs.remove(k); ls.remove(k); } }
                if (op == 17 && v < 30) { ls.addFirst(k); }
            }
            line("\n" + seed);
            line(h); line(l); line(hs); line(ls);
            line(Arrays.toString(h.keySet().toArray())); line(Arrays.toString(l.values().toArray())); line(Arrays.toString(hs.toArray())); line(Arrays.toString(ls.reversed().toArray()));
            line(l.sequencedKeySet().reversed()); line(new HashMap<>(l)); line(new LinkedHashMap<>(h)); line(new HashSet<>(ls)); line(new LinkedHashSet<>(hs));
            var h2 = new HashMap<>(8); h2.putAll(h); line(h2); line(h.hashCode() + " " + l.hashCode() + " " + h.equals(l));
            var hc = (Map<?,?>) ((HashMap<?,?>) h).clone(); var lc = (Map<?,?>) l.clone(); line(hc); line(lc);
            line(((HashSet<?>) hs).clone()); line(((HashSet<?>) ls).clone());
            if (mode != 2) {
                for (Object o : new Object[] {h, hs, ls, hc, anonymous ? new HashMap<>(h) : l, anonymous ? new HashMap<>(h) : lc}) {
                    String s = ser(o); line("SER " + s); line(deser(s));
                    line(ser(deser(s)).equals(s));
                }
            }
        }
        System.out.print(out);
    }
}
