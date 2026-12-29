package bench;

import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.*;

/**
 * Records as small maps: 3 to 8 mappings, always with the same few String literals as keys, as in parsed JSON, attributes or parameters. This is the best case
 * for java.util.HashMap, and the opposite of MapBench and BulkBench, where every map has other keys: everything is in the L1 cache, the processor predicts all
 * branches, because the maps look alike, and keys are found by identity, without equals. What counts is the number of instructions.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 4, time = 300, timeUnit = TimeUnit.MILLISECONDS)
@Measurement(iterations = 10, time = 100, timeUnit = TimeUnit.MILLISECONDS)
@Fork(1)
public class RecordBench {
    static final String[] FIELDS = {"id", "name", "email", "street", "city", "country", "phone", "created"};

    @Param({"JDK", "NEW"}) String impl;

    @SuppressWarnings("unchecked")
    final Map<String, Object>[] records = new Map[1024];
    final String[] words = new String[4096];
    Map<Object, Object> alphabet;
    int at;

    @Setup
    @SuppressWarnings("unchecked")
    public void setup() {
        SplittableRandom r = new SplittableRandom(42);
        for (int i = 0; i < words.length; i++) {
            StringBuilder b = new StringBuilder();
            for (int n = 2 + r.nextInt(5) + r.nextInt(8); n > 0; n--)
                b.append((char)('a' + Math.min(r.nextInt(26), r.nextInt(26)))); // some letters are more frequent
            words[i] = b.toString();
        }
        Maps.warmUpWithMixedKeys(impl);
        for (int i = 0; i < records.length; i++)
            records[i] = record(i);
        alphabet = (Map<Object, Object>)alphabetBuild();
    }

    private Map<String, Object> record(int i) {
        Map<String, Object> m = Maps.create(impl);
        for (int f = 0, n = 3 + (i & 5); f < n; f++)
            m.put(FIELDS[f], this);
        return m;
    }

    private Map<String, Object> next() {
        return records[at++ & 1023];
    }

    @Benchmark
    public Object build() {
        return record(at++);
    }

    @Benchmark
    public Object copy() {
        return Maps.copy(impl, next());
    }

    /** Three lookups, one of a key that is not always there. */
    @Benchmark
    public int get3() {
        Map<String, Object> m = next();
        return m.get("id") != null && m.get("city") == null && m.containsKey("name") ? 1 : 0;
    }

    @Benchmark
    public Object put() {
        return next().put("name", this);
    }

    @Benchmark
    public int iterate() {
        int s = 0;
        for (Map.Entry<String, Object> e : next().entrySet())
            if (e.getValue() == this)
                s++;
        return s;
    }

    @Benchmark
    public int forEach() {
        int[] s = {0};
        next().forEach((k, v) -> {
            if (v == this)
                s[0]++;
        });
        return s[0];
    }

    /** The letters of a word and how often they occur, as Collectors.groupingBy(identity(), counting()) does it: a small map with small Integers as keys. */
    private Map<Object, Object> letters(String word) {
        Map<Object, Object> m = Maps.create(impl);
        for (int i = 0; i < word.length(); i++)
            ((long[])m.computeIfAbsent((int)word.charAt(i), k -> new long[1]))[0]++;
        m.replaceAll((k, v) -> ((long[])v)[0]);
        return m;
    }

    private String word() {
        return words[at++ & 4095];
    }

    @Benchmark
    public Object letterCount() {
        return letters(word());
    }

    /** letterCount, and a stream over the entries, as in Renaissance's scrabble. */
    @Benchmark
    public long letterStream() {
        return letters(word()).entrySet().stream().mapToLong(e -> Math.max(0, (long)e.getValue() - ((int)e.getKey() & 1))).sum();
    }

    /** The same 26 keys with consecutive hash codes, one mapping more than a table of 32 buckets can hold. As in Renaissance's mnemonics. */
    @Benchmark
    public Object alphabetBuild() {
        Map<Object, Object> m = Maps.create(impl);
        for (char c = 'A'; c <= 'Z'; c++)
            m.put(c, this);
        return m;
    }

    /** Looks up the letters of a word there. Reported per word. */
    @Benchmark
    public int alphabetGet() {
        String w = word();
        int n = 0;
        for (int i = 0; i < w.length(); i++)
            if (alphabet.get((char)(w.charAt(i) - 32)) == this)
                n++;
        return n;
    }

    /** All together: build, copy, change the copy, iterate over it, look up. */
    @Benchmark
    public int all() {
        Map<String, Object> m = record(at++), c = Maps.copy(impl, m);
        c.put("name", FIELDS);
        int s = 0;
        for (Map.Entry<String, Object> e : c.entrySet())
            if (e.getValue() == FIELDS)
                s++;
        return m.get("id") != null && m.get("city") == null && m.containsKey("name") ? s : 0;
    }
}
