package bench;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.*;

/** Small programs in which maps do a good part of the work, but not all of it. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@Warmup(iterations = 4, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(1)
public class WorkloadBench {
    @Param({"JDK", "NEW"}) String impl;

    record Order(int customer, String product, int amount) {}

    String[] words;
    List<Order> orders;
    int[][] edges;

    @Setup
    public void setup() {
        Maps.warmUpWithMixedKeys(impl);
        SplittableRandom r = new SplittableRandom(7);
        words = new String[500_000];
        for (int i = 0; i < words.length; i++) // few frequent words, many rare ones; new String objects, as a parser would give
            words[i] = "w" + (int)Math.pow(60_000, r.nextDouble());
        orders = new ArrayList<>();
        for (int i = 0; i < 300_000; i++)
            orders.add(new Order(r.nextInt(40_000), "product-" + r.nextInt(2_000), r.nextInt(100)));
        edges = new int[200_000][];
        for (int i = 0; i < edges.length; i++)
            edges[i] = new int[]{r.nextInt(100_000) * 1009, r.nextInt(100_000) * 1009};
    }

    /** Counts words with merge, then finds the most frequent one. */
    @Benchmark
    public Object wordCount() {
        Map<String, Integer> m = Maps.create(impl);
        for (String w : words)
            m.merge(new String(w), 1, Integer::sum);
        String best = null;
        int max = 0;
        for (Map.Entry<String, Integer> e : m.entrySet())
            if (e.getValue() > max) {
                max = e.getValue();
                best = e.getKey();
            }
        return best;
    }

    /** Orders by customer, then a small map per customer: product to amount. */
    @Benchmark
    public long groupBy() {
        Map<Integer, List<Order>> byCustomer = Maps.create(impl);
        for (Order o : orders)
            byCustomer.computeIfAbsent(o.customer, k -> new ArrayList<>()).add(o);
        long s = 0;
        for (List<Order> l : byCustomer.values()) {
            Map<String, Integer> sums = Maps.create(impl);
            for (Order o : l)
                sums.merge(o.product, o.amount, Integer::sum);
            for (int v : sums.values())
                s = s * 31 + v;
        }
        return s;
    }

    /** Records as small maps with String keys, as JSON parsers produce: build, read three fields, copy, change one. */
    @Benchmark
    public long records() {
        String[] fields = {"id", "name", "email", "street", "city", "country", "phone", "created"};
        long s = 0;
        for (int i = 0; i < 100_000; i++) {
            Map<String, Object> m = Maps.create(impl);
            for (int f = 0; f < 3 + (i & 5); f++)
                m.put(fields[f], orders);
            Map<String, Object> c = Maps.copy(impl, m);
            c.put("name", this);
            for (Map.Entry<String, Object> e : c.entrySet())
                if (e.getValue() == this)
                    s++;
            if (m.get("id") != null && m.get("city") == null && m.containsKey("name"))
                s++;
        }
        return s;
    }

    /** Breadth-first search over a graph of Integer nodes in maps. */
    @Benchmark
    public int graph() {
        Map<Integer, List<Integer>> next = Maps.create(impl);
        for (int[] e : edges)
            next.computeIfAbsent(e[0], k -> new ArrayList<>(2)).add(e[1]);
        Map<Integer, Integer> distance = Maps.create(impl);
        List<Integer> queue = new ArrayList<>();
        queue.add(edges[0][0]);
        distance.put(edges[0][0], 0);
        for (int i = 0; i < queue.size(); i++) {
            Integer x = queue.get(i);
            int d = distance.get(x) + 1;
            List<Integer> l = next.get(x);
            if (l != null)
                for (Integer y : l)
                    if (distance.putIfAbsent(y, d) == null)
                        queue.add(y);
        }
        return distance.size();
    }
}
