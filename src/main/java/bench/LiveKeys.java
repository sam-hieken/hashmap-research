package bench;

import java.util.Arrays;
import java.util.SplittableRandom;

/**
 * Does it matter for a large live map what its String keys look like? See results/live.md.
 * usage: LiveKeys impl keys n order
 *   keys   STRING ("user:123", so names with consecutive numbers have neighbouring hash codes), HSTRING (the hash codes are scattered), INT (scattered)
 *   order  in which mappings are removed and added: seq (by number) or rnd
 * Prints the time in ns of one lookup, of one step that removes a mapping and adds one with a new key, and of the latter without garbage collection.
 */
public class LiveKeys {
    static Object sink;

    static Object key(String kind, int i) {
        return kind.equals("HSTRING") ? Integer.toString(i * 0x2545F491 + 77, 36) : Maps.key(kind, i);
    }

    static void build(String impl, String kind, int n) {
        LiveMap.live = Maps.create(impl);
        for (int i : Maps.shuffled(n, new SplittableRandom(42)))
            LiveMap.live.put(key(kind, i), Maps.value(i));
    }

    static void churn(String kind, int[] remove, int[] add, int from) {
        for (int i = 0; i < remove.length; i++) {
            if (LiveMap.live.remove(key(kind, from + remove[i])) == null)
                throw new AssertionError();
            LiveMap.live.put(key(kind, from + add[i]), Maps.value(i));
        }
    }

    static int[] ids(int from, int n, boolean random, long seed) {
        int[] a = Maps.shuffled(n, new SplittableRandom(seed));
        for (int i = 0; i < n; i++)
            a[i] = from + (random ? a[i] : i);
        return a;
    }

    static double get(String kind, int n) {
        Object[] q = new Object[n];
        int[] ids = Maps.shuffled(n, new SplittableRandom(7));
        for (int i = 0; i < n; i++) {
            q[i] = key(kind, ids[i]);
            q[i].hashCode();
        }
        System.gc();
        double[] x = new double[Math.max(4, 30_000_000 / n)];
        for (int r = 0; r < x.length; r++) {
            long t = System.nanoTime();
            for (Object o : q)
                sink = LiveMap.live.get(o);
            x[r] = (System.nanoTime() - t) / (double)n;
        }
        x = Arrays.copyOfRange(x, x.length / 2, x.length);
        Arrays.sort(x);
        return x[x.length / 2];
    }

    static long gcTime() {
        return java.lang.management.ManagementFactory.getGarbageCollectorMXBeans().stream().mapToLong(b -> b.getCollectionTime()).sum();
    }

    public static void main(String[] a) {
        int n = Integer.parseInt(a[2]), warm = Math.min(n, 100_000);
        boolean random = a[3].equals("rnd");
        Maps.warmUpWithMixedKeys(a[0]);
        build(a[0], a[1], warm);
        for (int i = 0; i < 10; i++) // the compiler
            churn(a[1], ids(0, warm, random, 1), ids(warm, warm, random, 2), i * warm);
        build(a[0], a[1], n);
        double get = get(a[1], n);
        int[] remove = ids(0, n, random, 3), add = ids(n, n, random, 4);
        System.gc();
        System.gc();
        long gc = gcTime(), t = System.nanoTime();
        churn(a[1], remove, add, 0);
        t = System.nanoTime() - t;
        gc = gcTime() - gc;
        System.out.printf("%s %d %s %s %.1f %.1f %.1f%n", a[1], n, a[3], a[0], get, t / (double)n, (t - gc * 1e6) / n);
    }
}
