package bench;

import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.*;
import org.openjdk.jmh.infra.Blackhole;

/**
 * Single operations. There are enough maps of n mappings to have at least 64k mappings in total, and every operation takes a random one: otherwise
 * the branch predictor would learn a small map by heart. All of them fit into the L2 or L3 cache for small n.
 * The number of different queries grows with n, so that lookups in large maps really go to all of the map, not only to a part that stays in the cache.
 * The query objects lie in memory in the order in which they are used, so that the CPU can prefetch them.
 * <p>Keys and values are created just before they are inserted, as in most programs. That matters: java.util.HashMap's node is then next to its key in memory,
 * and stays there when the collector moves both, so that a lookup gets the key almost for free. Creating all keys first, as our first benchmarks did, takes
 * that advantage away from java.util.HashMap.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 4, time = 500, timeUnit = TimeUnit.MILLISECONDS)
@Measurement(iterations = 4, time = 500, timeUnit = TimeUnit.MILLISECONDS)
@Fork(1)
public class MapBench {
    static final int POOL = 1 << 16, MAX_QUERIES = 1 << 23;

    @Param({"JDK", "NEW"}) String impl;
    @Param({"INT", "STRING"}) String keys;
    @Param({"1", "4", "12", "24", "100", "1500", "20000", "100000", "1000000", "10000000"}) int n;
    /** Whether the garbage collector has already moved the map, see {@link Maps#age}. */
    @Param("true") boolean aged;

    Map<Object, Object>[] maps;
    Map<Object, Object>[] of;   // the map that query i goes to
    Object[] hit, miss;         // other objects than the keys in the map, so that equals is called
    int at, mask;
    int zero;                   // always 0, but the compiler does not know

    @Setup
    @SuppressWarnings("unchecked")
    public void setup() {
        Maps.warmUpWithMixedKeys(impl);
        SplittableRandom r = new SplittableRandom(42);
        int count = Math.max(1, POOL / n);
        int[] ids = Maps.shuffled(count * n, r);
        maps = new Map[count];
        for (int m = 0; m < count; m++) {
            maps[m] = Maps.create(impl);
            for (int i = m * n; i < (m + 1) * n; i++) {
                Object k = Maps.key(keys, ids[i]);
                maps[m].put(k, Maps.value(i));
            }
        }
        if (aged)
            Maps.age();
        int queries = Math.min(MAX_QUERIES, 2 * Integer.highestOneBit(count * n - 1));
        mask = queries - 1;
        of = new Map[queries];
        hit = new Object[queries];
        miss = new Object[queries];
        for (int q = 0; q < queries; q++) {
            int m = r.nextInt(count);
            of[q] = maps[m];
            hit[q] = Maps.key(keys, ids[m * n + r.nextInt(n)]);
            hit[q].hashCode(); // Strings cache it
        }
        for (int q = 0; q < queries; q++) {
            miss[q] = Maps.key(keys, count * n + r.nextInt(1 << 24));
            miss[q].hashCode();
        }
    }

    private int next() {
        return at = (at + 1) & mask;
    }

    @Benchmark
    public Object getHit() {
        int q = next();
        return of[q].get(hit[q]);
    }

    /** Every lookup has to wait for the result of the one before, as when following references through maps. The CPU cannot overlap them. */
    @Benchmark
    public Object getHitDependent() {
        int q = next();
        Object v = of[q].get(hit[q]);
        at += v.hashCode() & zero;
        return v;
    }

    @Benchmark
    public Object getMiss() {
        int q = next();
        return of[q].get(miss[q]);
    }

    @Benchmark
    public Object putExisting() {
        int q = next();
        return of[q].put(hit[q], miss[q]);
    }

    @Benchmark
    public Object mergeExisting() {
        int q = next();
        return of[q].merge(hit[q], hit[q], (a, b) -> b);
    }

    /** One remove and one put, of the same key. */
    @Benchmark
    public Object removeAndPut() {
        int q = next();
        Map<Object, Object> m = of[q];
        Object v = m.remove(hit[q]);
        m.put(hit[q], hit[q]);
        return v;
    }
}
