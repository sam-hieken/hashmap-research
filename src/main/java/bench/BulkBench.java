package bench;

import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.*;
import org.openjdk.jmh.infra.Blackhole;

/** Operations on whole maps. The time is per call: divide by n (bench/ab.py --per-n does). Successive calls use different maps or keys. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 4, time = 500, timeUnit = TimeUnit.MILLISECONDS)
@Measurement(iterations = 4, time = 500, timeUnit = TimeUnit.MILLISECONDS)
@Fork(1)
public class BulkBench {
    static final int POOL = 1 << 16;

    @Param({"JDK", "NEW"}) String impl;
    @Param({"INT", "STRING"}) String keys;
    @Param({"1", "4", "12", "24", "100", "1500", "20000", "100000", "1000000", "10000000"}) int n;

    /**
     * Whether the keys are long-lived objects, which the collector no longer moves. If not, they stay in the young generation at first, and every collection
     * has to update all references to them, also those from maps that are garbage but whose arrays have not been freed yet.
     */
    @Param("true") boolean oldKeys;

    Object[] all;
    int[] ids;
    int count, at;

    @Setup
    public void setup() {
        Maps.warmUpWithMixedKeys(impl);
        count = Math.max(1, POOL / n);
        all = Maps.keys(keys, 0, count * n, new SplittableRandom(42));
        ids = Maps.shuffled(count * n, new SplittableRandom(42));
        if (oldKeys)
            System.gc();
    }

    int next() {
        return at = at + 1 < count ? at + 1 : 0;
    }

    Map<Object, Object> fill(Map<Object, Object> m) {
        Object[] all = this.all;
        for (int i = next() * n, end = i + n; i < end; i++)
            m.put(all[i], all[i]);
        return m;
    }

    @Benchmark
    public Object build() {
        return fill(Maps.create(impl));
    }

    /** Keys and values are created just before they are inserted, as when reading a file. */
    @Benchmark
    public Object buildNewKeys() {
        Map<Object, Object> m = Maps.create(impl);
        for (int i = next() * n, end = i + n; i < end; i++)
            m.put(Maps.key(keys, ids[i]), Maps.value(i));
        return m;
    }

    @Benchmark
    public Object buildPresized() {
        return fill(Maps.create(impl, (int)Math.ceil(n / 0.75)));
    }

    @Benchmark
    public Object buildComputeIfAbsent() {
        Map<Object, Object> m = Maps.create(impl);
        for (int i = next() * n, end = i + n; i < end; i++)
            m.computeIfAbsent(all[i], k -> k);
        return m;
    }

    @State(Scope.Thread)
    public static class Kept {
        Object[] maps;
        int slot;
    }

    /** Like build, but the latest maps, with about 3 million mappings together, stay reachable: the garbage collector has to deal with them. */
    @Benchmark
    public Object buildAndKeep(Kept k) {
        if (k.maps == null)
            k.maps = new Object[Math.max(1, Math.min(1 << 16, 3_000_000 / n))];
        k.slot = k.slot + 1 < k.maps.length ? k.slot + 1 : 0;
        return k.maps[k.slot] = build();
    }

    @State(Scope.Thread)
    public static class Filled {
        Map<Object, Object>[] maps;

        @Setup
        @SuppressWarnings("unchecked")
        public void setup(BulkBench b) {
            maps = new Map[b.count];
            for (int i = 0; i < b.count; i++)
                maps[i] = b.fill(Maps.create(b.impl));
        }
    }

    @Benchmark
    public Object copy(Filled f) {
        return Maps.copy(impl, f.maps[next()]);
    }

    @Benchmark
    public int iterateEntries(Filled f) {
        int s = 0;
        for (Map.Entry<Object, Object> e : f.maps[next()].entrySet())
            s += e.getKey() == e.getValue() ? 1 : 2;
        return s;
    }

    @Benchmark
    public void iterateKeys(Filled f, Blackhole bh) {
        for (Object k : f.maps[next()].keySet())
            bh.consume(k);
    }

    @Benchmark
    public void forEach(Filled f, Blackhole bh) {
        f.maps[next()].forEach((k, v) -> { bh.consume(k); bh.consume(v); });
    }
}
