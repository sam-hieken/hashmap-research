package bench;

/**
 * Does the cost of modifying a large live map change over time? See results/live.md.
 * usage: LiveSteps impl keys n blocks     Removes mappings and adds others, like churn of LiveMap. Prints the time in ns per step for every block of 5 million steps, in brackets without garbage collection.
 */
public class LiveSteps {
    static final int BLOCK = 5_000_000;

    public static void main(String[] a) {
        int n = Integer.parseInt(a[2]), blocks = Integer.parseInt(a[3]);
        Maps.warmUpWithMixedKeys(a[0]);
        LiveKeys.build(a[0], a[1], 100_000);
        int[] remove = LiveKeys.ids(0, 100_000, false, 1), add = LiveKeys.ids(100_000, 100_000, false, 1);
        for (int i = 0; i < 10; i++) // the compiler
            LiveKeys.churn(a[1], remove, add, i * 100_000);
        LiveKeys.build(a[0], a[1], n);
        remove = LiveKeys.ids(0, BLOCK, false, 1);
        add = LiveKeys.ids(n, BLOCK, false, 1);
        System.gc();
        System.gc();
        StringBuilder s = new StringBuilder();
        for (int b = 0; b < blocks; b++) {
            long gc = LiveKeys.gcTime(), t = System.nanoTime();
            LiveKeys.churn(a[1], remove, add, b * BLOCK);
            t = System.nanoTime() - t;
            gc = LiveKeys.gcTime() - gc;
            s.append(String.format(" %.0f(%.0f)", t / (double)BLOCK, (t - gc * 1e6) / BLOCK));
        }
        System.out.println(a[1] + " " + a[0] + s);
    }
}
