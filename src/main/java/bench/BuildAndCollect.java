package bench;

import java.lang.management.ManagementFactory;
import java.util.Map;
import java.util.SplittableRandom;

/**
 * What building maps costs including the garbage collector. JMH's short iterations are no good for that: a collection happens every few seconds, and the
 * median iteration does not see it. This program builds maps for a fixed time and reports the total time per mapping and the collector's pauses.
 * usage: BuildAndCollect impl n keys mode seconds     mode: new = keys and values are created just before they are inserted, old = long-lived keys,
 * young = many maps with the same keys, which are new at the start, keep = like new, and the latest maps, with 2 million mappings together, stay alive.     See bench/gc.sh
 */
public class BuildAndCollect {
    static Object sink;

    public static void main(String[] a) {
        String impl = a[0], keys = a[2], mode = a[3];
        int n = Integer.parseInt(a[1]);
        double seconds = Double.parseDouble(a[4]);
        Maps.warmUpWithMixedKeys(impl);
        int[] ids = Maps.shuffled(Math.max(1, (1 << 20) / n) * n, new SplittableRandom(42));
        Object[] all = null;
        if (mode.equals("old"))
            all = keys(keys, ids);
        Object[] kept = new Object[mode.equals("keep") ? Math.max(1, 2_000_000 / n) : 1];
        int[] at = {0};
        run(impl, n, keys, all, ids, kept, at, 1.5); // the compiler
        System.gc();
        if (mode.equals("young")) {
            ids = Maps.shuffled(n, new SplittableRandom(42));
            all = keys(keys, ids);
            at[0] = 0;
        }
        else
            run(impl, n, keys, all, ids, kept, at, 0.5); // the size of the young generation
        long c0 = collections(false), p0 = collections(true), t0 = System.nanoTime();
        long maps = run(impl, n, keys, all, ids, kept, at, seconds);
        double t = System.nanoTime() - t0;
        System.out.printf("%s %d %s %s %.2f %.2f %d%n", impl, n, keys, mode, t / maps / n, (collections(true) - p0) * 1e6 / maps / n, collections(false) - c0);
    }

    static Object[] keys(String kind, int[] ids) {
        Object[] all = new Object[ids.length];
        for (int i = 0; i < ids.length; i++) {
            all[i] = Maps.key(kind, ids[i]);
            all[i].hashCode();
        }
        return all;
    }

    static long run(String impl, int n, String keys, Object[] all, int[] ids, Object[] kept, int[] at, double seconds) {
        long end = System.nanoTime() + (long)(seconds * 1e9), maps = 0;
        do {
            for (int r = Math.max(1, 20_000 / n); r > 0; r--) {
                kept[(int)(maps % kept.length)] = all == null ? build(impl, n, keys, ids, at[0]) : build(impl, n, all, at[0]);
                at[0] = at[0] + 2 * n <= ids.length ? at[0] + n : 0;
                maps++;
            }
        } while (System.nanoTime() < end);
        return maps;
    }

    static Object build(String impl, int n, String keys, int[] ids, int from) {
        Map<Object, Object> m = Maps.create(impl);
        for (int i = from; i < from + n; i++)
            m.put(Maps.key(keys, ids[i]), Maps.value(i));
        return m;
    }

    static Object build(String impl, int n, Object[] all, int from) {
        Map<Object, Object> m = Maps.create(impl);
        for (int i = from; i < from + n; i++)
            m.put(all[i], all[i]);
        return m;
    }

    /** Number of collections, or the milliseconds they took. */
    static long collections(boolean time) {
        long s = 0;
        for (var b : ManagementFactory.getGarbageCollectorMXBeans())
            if (!b.getName().contains("Concurrent") && !b.getName().contains("Cycles"))
                s += time ? b.getCollectionTime() : b.getCollectionCount();
        return s;
    }
}
