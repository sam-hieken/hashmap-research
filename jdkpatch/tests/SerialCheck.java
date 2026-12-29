import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * Serialized forms of the four classes where Diff does not reach: maps with only Integer keys, maps that got other keys
 * (also after those were removed again, and after clear), and unusual load factors. The patched HashMap keeps the sign of
 * its loadFactor field for its own use, so this checks that the sign never leaves the map.
 *
 * Without arguments: prints one line "name stream" per object. With the output of the other JVM as argument: reads each
 * stream and prints what it became and whether writing it again gives the same bytes. Both outputs must be equal on both JVMs.
 */
public class SerialCheck {
    static class Sub extends HashMap<Object,Object> {
        private static final long serialVersionUID = 1;
        Sub(int cap, float lf) { super(cap, lf); }
    }

    static byte[] ser(Object o) throws IOException {
        var b = new ByteArrayOutputStream();
        try (var s = new ObjectOutputStream(b)) { s.writeObject(o); }
        return b.toByteArray();
    }
    static Object deser(byte[] b) throws Exception {
        return new ObjectInputStream(new ByteArrayInputStream(b)).readObject();
    }
    static String b64(byte[] b) { return Base64.getEncoder().encodeToString(b); }

    static final float[] FACTORS = {0.001f, 0.25f, 0.5f, 0.75f, 1f, 4f, 7.5f, 1e9f, Float.MAX_VALUE,
                                    Float.POSITIVE_INFINITY};

    static void emit(String name, Object o) throws IOException { System.out.println(name + " " + b64(ser(o))); }

    /** Adds the keys of one shape, through every way of inserting. */
    static void fill(Map<Object,Object> m, int shape, int n) {
        for (int i = 0; i < n; i++) {
            Object k = switch (shape) {
                case 0 -> i;                                        // Integers only
                case 1 -> i == n / 2 ? "s" : (Object) i;            // one String among them
                case 2 -> i % 2 == 0 ? (Object) i : "s" + i;
                case 3 -> i == n / 2 ? null : (Object) i;           // the null key
                default -> i % 2 == 0 ? (Object) (i * 1024) : (Object) ((long) i << 32 | i * 1024 ^ i); // long chains, bins
            };
            switch (i % 5) {
                case 0 -> m.put(k, i);
                case 1 -> m.putIfAbsent(k, i);
                case 2 -> m.computeIfAbsent(k, x -> 1);
                case 3 -> m.compute(k, (x, y) -> 2);
                default -> m.merge(k, 3, (a, b) -> a);
            }
        }
    }

    static void write() throws Exception {
        for (float lf : FACTORS)
            for (int shape = 0; shape < 5; shape++)
                for (int n : new int[] {0, 1, 3, 13, 200, 3000}) {
                    if (lf > 1 && n > 200 || lf > 100 && n > 13) continue; // huge ones: as in upstream, the threshold overflows and every insert doubles the table
                    int cap = lf < 0.25f ? 1 : 8;    // a small load factor makes big tables, and clone presizes by size / loadFactor
                    int size = lf < 0.25f ? Math.min(n, 13) : n;
                    String name = lf + "/" + shape + "/" + n;
                    var h = new HashMap<Object,Object>(cap, lf);
                    fill(h, shape, size);
                    emit("map/" + name, h);
                    emit("clone/" + name, h.clone());
                    emit("copy/" + name, new HashMap<>(h));
                    var sub = new Sub(cap, lf);
                    fill(sub, shape, size);
                    emit("sub/" + name, sub);
                    emit("subclone/" + name, sub.clone());
                    var l = new LinkedHashMap<Object,Object>(cap, lf);
                    l.putAll(h);
                    emit("linked/" + name, l);
                    emit("linkedclone/" + name, l.clone());
                    var hs = new HashSet<Object>(cap, lf);
                    hs.addAll(h.keySet());
                    emit("set/" + name, hs);
                    emit("setclone/" + name, hs.clone());
                    var ls = new LinkedHashSet<Object>(cap, lf);
                    ls.addAll(h.keySet());
                    emit("linkedset/" + name, ls);
                    h.keySet().removeIf(k -> !(k instanceof Integer));
                    emit("removed/" + name, h);
                    emit("removedclone/" + name, h.clone());
                    h.clear();
                    emit("cleared/" + name, h);
                    fill(h, 0, size);
                    emit("refilled/" + name, h);
                }
    }

    static void read(String file) throws Exception {
        for (String line : Files.readAllLines(Path.of(file), StandardCharsets.ISO_8859_1)) {
            if (line.startsWith("bad/")) continue;
            String[] p = line.split(" ");
            byte[] in = Base64.getDecoder().decode(p[1]);
            Object o = deser(in);
            // Writing again need not give the same bytes (the load factor is clamped on reading), only the same on both JVMs.
            System.out.println(p[0] + " " + o.getClass().getSimpleName() + " " + o + " " + b64(ser(o)));
        }
    }

    /** Streams with a load factor that must be rejected: the same exception with the same message. */
    static void bad() throws Exception {
        var m = new HashMap<Object,Object>(16, 0.625f);
        m.put("a", 1);
        byte[] good = ser(m);
        int bits = Float.floatToIntBits(0.625f), at = -1;
        for (int i = 0; i + 4 <= good.length; i++)
            if (java.nio.ByteBuffer.wrap(good, i, 4).getInt() == bits)
                at = i;
        for (float lf : new float[] {-0.625f, -0f, 0f, Float.NaN, Float.NEGATIVE_INFINITY, 1e-9f, 100f}) {
            byte[] b = good.clone();
            java.nio.ByteBuffer.wrap(b, at, 4).putFloat(lf);
            try {
                Object o = deser(b);
                System.out.println("bad/" + lf + " accepted " + o + " " + b64(ser(o)));
            } catch (IOException e) {
                System.out.println("bad/" + lf + " " + e);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length > 0) {
            read(args[0]);
        } else {
            write();
            bad();
        }
    }
}
