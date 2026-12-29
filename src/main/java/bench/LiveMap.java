package bench;

import java.lang.management.ManagementFactory;
import java.util.Map;
import java.util.SplittableRandom;

/**
 * What a large map that stays alive costs the garbage collector. Run by bench/live.py, which reads the collector's log.
 * usage: LiveMap impl n keys updates      Prints one line per phase: name, start and end (ms since the JVM started), CPU time in ms of all threads.
 *   gc      a collection of the whole heap, five times, after two that are not counted. With -XX:+ExplicitGCInvokesConcurrent, G1 marks concurrently instead
 *   values  that many mappings, chosen at random, get a new value
 *   churn   half as many mappings are removed, and others with new keys take their place
 */
public class LiveMap {
    static Map<Object, Object> live;
    static long found;

    public static void main(String[] a) {
        int n = Integer.parseInt(a[1]), updates = Integer.parseInt(a[3]);
        Maps.warmUpWithMixedKeys(a[0]);
        build(a[0], a[2], 100_000);
        for (int i = 0; i < 5; i++) { // the compiler
            values(a[2], 100_000, 200_000);
            churn(a[2], 100_000, 100_000, i * 100_000);
        }
        live = null;
        found = 0;
        build(a[0], a[2], n);
        System.gc();
        System.gc();
        Runtime r = Runtime.getRuntime();
        System.out.println("used " + ((r.totalMemory() - r.freeMemory()) >> 20));
        for (int i = 0; i < 5; i++)
            phase("gc", System::gc);
        if (updates == 0)
            return;
        phase("values", () -> values(a[2], n, updates));
        System.gc();
        phase("churn", () -> churn(a[2], n, updates / 2, 0));
        if (live.size() != n || found != updates)
            throw new AssertionError(live.size() + " " + found);
    }

    static void phase(String name, Runnable work) {
        var os = (com.sun.management.OperatingSystemMXBean)ManagementFactory.getOperatingSystemMXBean();
        var jvm = ManagementFactory.getRuntimeMXBean();
        long c = os.getProcessCpuTime(), t = jvm.getUptime(), n = System.nanoTime();
        work.run();
        n = System.nanoTime() - n;
        c = os.getProcessCpuTime() - c;
        System.out.printf("%s %d %d %.1f %.1f%n", name, t, jvm.getUptime(), n / 1e6, c / 1e6);
    }

    static void build(String impl, String keys, int n) {
        live = Maps.create(impl);
        int[] ids = Maps.shuffled(n, new SplittableRandom(42));
        for (int i : ids)
            live.put(Maps.key(keys, i), Maps.value(i));
    }

    static void values(String keys, int n, int updates) {
        SplittableRandom r = new SplittableRandom(1);
        for (int i = 0; i < updates; i++)
            if (live.put(Maps.key(keys, r.nextInt(n)), Maps.value(i)) != null)
                found++;
    }

    /** The mappings are those of the ids from to from + n - 1; from moves on, with every step at a random place of the map. */
    static void churn(String keys, int n, int updates, int from) {
        for (int i = from; i < from + updates; i++) {
            live.remove(Maps.key(keys, i));
            live.put(Maps.key(keys, i + n), Maps.value(i));
        }
    }
}
