package bench;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;

/** What all benchmarks share: the two implementations, keys, and a fair type profile. */
final class Maps {
    private Maps() {}

    static <K, V> Map<K, V> create(String impl) {
        return impl.equals("JDK") ? new java.util.HashMap<>() : new research.HashMap<>();
    }

    static <K, V> Map<K, V> create(String impl, int capacity) {
        return impl.equals("JDK") ? new java.util.HashMap<>(capacity) : new research.HashMap<>(capacity);
    }

    static <K, V> Map<K, V> copy(String impl, Map<K, V> m) {
        return impl.equals("JDK") ? new java.util.HashMap<>(m) : new research.HashMap<>(m);
    }

    static Object key(String kind, int i) {
        return switch (kind) {
            case "INT" -> Integer.valueOf(i * 0x2545F491 + 77); // scattered, all different
            case "SEQ" -> Integer.valueOf(i);
            case "STRING" -> "user:" + i;
            default -> throw new IllegalArgumentException(kind);
        };
    }

    /** n different keys in random order. */
    static Object[] keys(String kind, int first, int n, SplittableRandom r) {
        Object[] a = new Object[n];
        for (int i = 0; i < n; i++) {
            a[i] = key(kind, first + i);
            a[i].hashCode(); // Strings cache it
        }
        for (int i = n - 1; i > 0; i--) {
            int j = r.nextInt(i + 1);
            Object x = a[i];
            a[i] = a[j];
            a[j] = x;
        }
        return a;
    }

    record Point(int x, String s) {}

    /**
     * In real programs one HashMap serves many key types, so the JIT compiler cannot inline hashCode and equals. A benchmark that uses only one key type
     * would hide that, and it would hide it more for new code than for java.util.HashMap, which the JVM itself has used already.
     * So every implementation first gets the same mixed work, on small and large maps and on all code paths that the benchmarks use.
     */
    static void warmUpWithMixedKeys(String impl) {
        List<Object> sink = new ArrayList<>();
        for (int i = 0; i < 60_000; i++)
            sink.add(mixed(impl, i * 7, 1 + i % 14));
        for (int i = 0; i < 12; i++)
            sink.add(mixed(impl, i, 20_000));
        if (sink.size() < 0)
            throw new AssertionError();
    }

    private static long mixed(String impl, int from, int n) {
        Map<Object, Object> m = create(impl);
        long s = 0;
        for (int j = 0; j < n; j++) {
            if ((j & 3) == 0)
                m.merge(mixedKey(from + j), 1, (a, b) -> b);
            else if ((j & 3) == 1)
                m.computeIfAbsent(mixedKey(from + j), k -> k);
            else
                m.put(mixedKey(from + j), j);
        }
        for (int j = 0; j < n; j++)
            if (m.get(mixedKey(from + j + (j & 1) * n)) != null)
                s++;
        for (Map.Entry<Object, Object> e : m.entrySet())
            if (e.getKey() != e.getValue())
                s++;
        for (Object k : m.keySet())
            if (k != null)
                s++;
        for (Object v : m.values())
            if (v != null)
                s++;
        long[] c = {0};
        m.forEach((k, v) -> c[0] += k == v ? 1 : 2);
        for (int j = 0; j < n; j += 2)
            m.remove(mixedKey(from + j));
        return s + c[0] + copy(impl, m).size() + create(impl, n).size();
    }

    private static Object mixedKey(int i) {
        return switch (i % 5) {
            case 0 -> "p" + i;
            case 1 -> (long)i;
            case 2 -> i;
            case 3 -> (double)i;
            default -> new Point(i, "x");
        };
    }
}
