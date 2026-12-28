package bench;

import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.*;
import org.openjdk.jmh.infra.Blackhole;

/**
 * Single operations. There are enough maps of n mappings to have at least 64k mappings in total, and every operation takes a random one: otherwise
 * the branch predictor would learn a small map by heart. All of them fit into the L2 or L3 cache for small n.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 4, time = 500, timeUnit = TimeUnit.MILLISECONDS)
@Measurement(iterations = 4, time = 500, timeUnit = TimeUnit.MILLISECONDS)
@Fork(1)
public class MapBench {
    static final int POOL = 1 << 16, QUERIES = 1 << 16;

    @Param({"JDK", "NEW"}) String impl;
    @Param({"INT", "STRING"}) String keys;
    @Param({"1", "4", "12", "24", "100", "1500", "20000", "100000", "1000000", "10000000"}) int n;

    Map<Object, Object>[] maps;
    Map<Object, Object>[] of;   // the map that query i goes to
    Object[] hit, miss;         // other objects than the keys in the map, so that equals is called
    int at;

    @Setup
    @SuppressWarnings("unchecked")
    public void setup() {
        Maps.warmUpWithMixedKeys(impl);
        SplittableRandom r = new SplittableRandom(42);
        int count = Math.max(1, POOL / n);
        maps = new Map[count];
        Object[] all = Maps.keys(keys, 0, count * n, r);
        for (int m = 0; m < count; m++) {
            maps[m] = Maps.create(impl);
            for (int i = m * n; i < (m + 1) * n; i++)
                maps[m].put(all[i], all[i]);
        }
        of = new Map[QUERIES];
        hit = new Object[QUERIES];
        miss = new Object[QUERIES];
        for (int q = 0; q < QUERIES; q++) {
            int m = r.nextInt(count);
            of[q] = maps[m];
            Object k = all[m * n + r.nextInt(n)];
            hit[q] = k instanceof String s ? new String(s) : Integer.valueOf((Integer)k);
            miss[q] = Maps.key(keys, count * n + r.nextInt(1 << 24));
            hit[q].hashCode();
            miss[q].hashCode();
        }
    }

    private int next() {
        return at = (at + 1) & (QUERIES - 1);
    }

    @Benchmark
    public Object getHit() {
        int q = next();
        return of[q].get(hit[q]);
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
