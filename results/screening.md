# Screening results: five prototypes vs java.util.HashMap

> **Outdated**, see `interim-second-session.md`: `build` and `iterate` rows for small n are flawed (same keys every time), and small-map code paths had an unrealistic type profile. All keys were
> created before the maps were filled, which makes hits look better against HashMap than they are in real programs (`lookups.md`, section 2).

**Exploratory only.** 1 fork, 3x300 ms warmup, 4x300 ms measurement, one key type per JVM. Use it to choose a direction, not to claim speedups.
Units: ns/op; `build` and `iterate` are ns per entry. `(x)` is relative to JDK, lower is better.

Designs (source in `src/main/java/proto/`): **LP** flat linear probing with an `int[]` of hashes; **SW** SwissTable with 8-byte SWAR groups;
**DL0 / DL0M / DL1M** dense entries + tagged `int[]` index, linear probing (JDK hash / Fibonacci hash / Fibonacci + double-size index);
**DC** dense entries + tagged `int[]` bucket heads and `next` links (chaining, JDK hash, JDK load factor).

Known problems with this run:
- `-jvmArgsAppend` replaced the annotation's JVM args, so `AlwaysPreTouch` was off. Page faults on fresh heap punish allocation-heavy code.
  The `build ... 1000` row (JDK ~290 ns per entry) is **not credible** and must be re-measured.
- `iterate` for the dense designs walks insertion order, not HashMap's order. Reproducing HashMap's order will cost much of that gain.
- Prototypes lack tree bins, modCount, null keys, views and subclass hooks. All of these cost something.


## Lookups

| case | JDK | LP | SW | DL0 | DL0M | DL1M | DC |
|---|---:|---:|---:|---:|---:|---:|---:|
| getHit INT_DENSE 12 | 4.65 | 5.33 (1.15x) | 9.93 (2.14x) | 4.67 (1.01x) | 8.91 (1.92x) | 3.79 (0.82x) | 4.39 (0.94x) |
| getHit INT_DENSE 1000 | 7.84 | 6.24 (0.80x) | 12.23 (1.56x) | 8.09 (1.03x) | 13.20 (1.68x) | 9.46 (1.21x) | 6.34 (0.81x) |
| getHit INT_DENSE 100000 | 34.05 | 26.46 (0.78x) | 38.99 (1.14x) | 34.04 (1.00x) | 40.04 (1.18x) | 43.21 (1.27x) | 28.84 (0.85x) |
| getHit INT_DENSE 1000000 | 60.15 | 33.44 (0.56x) | 62.88 (1.05x) | 52.25 (0.87x) | 59.94 (1.00x) | 62.62 (1.04x) | 49.12 (0.82x) |
| getHit INT_RAND 12 | 8.61 | 12.23 (1.42x) | 8.09 (0.94x) | 7.01 (0.81x) | 11.49 (1.33x) | 6.76 (0.79x) | 6.93 (0.80x) |
| getHit INT_RAND 1000 | 10.15 | 11.43 (1.13x) | 8.76 (0.86x) | 12.57 (1.24x) | 11.06 (1.09x) | 8.37 (0.82x) | 10.16 (1.00x) |
| getHit INT_RAND 100000 | 44.97 | 35.99 (0.80x) | 47.19 (1.05x) | 44.89 (1.00x) | 42.52 (0.95x) | 43.84 (0.97x) | 39.04 (0.87x) |
| getHit INT_RAND 1000000 | 62.58 | 41.57 (0.66x) | 73.87 (1.18x) | 59.22 (0.95x) | 53.48 (0.85x) | 55.27 (0.88x) | 54.53 (0.87x) |
| getHit STRING 12 | 11.60 | 17.12 (1.48x) | 15.58 (1.34x) | 14.20 (1.22x) | 28.71 (2.48x) | 19.90 (1.72x) | 12.48 (1.08x) |
| getHit STRING 1000 | 19.13 | 16.10 (0.84x) | 16.89 (0.88x) | 55.37 (2.89x) | 17.94 (0.94x) | 15.74 (0.82x) | 17.28 (0.90x) |
| getHit STRING 100000 | 71.15 | 61.90 (0.87x) | 85.89 (1.21x) | 117.88 (1.66x) | 67.86 (0.95x) | 67.11 (0.94x) | 62.00 (0.87x) |
| getHit STRING 1000000 | 102.63 | 83.82 (0.82x) | 203.09 (1.98x) | 335.41 (3.27x) | 131.83 (1.28x) | 104.85 (1.02x) | 108.98 (1.06x) |
| getMiss INT_DENSE 12 | 9.05 | 17.11 (1.89x) | 5.45 (0.60x) | 18.52 (2.05x) | 13.44 (1.48x) | 1.99 (0.22x) | 8.49 (0.94x) |
| getMiss INT_DENSE 1000 | 4.93 | 7.91 (1.61x) | 5.79 (1.17x) | 3.57 (0.73x) | 13.97 (2.84x) | 6.62 (1.34x) | 2.46 (0.50x) |
| getMiss INT_DENSE 100000 | 5.86 | 9.88 (1.69x) | 14.12 (2.41x) | 5.15 (0.88x) | 14.84 (2.53x) | 11.17 (1.91x) | 3.35 (0.57x) |
| getMiss INT_DENSE 1000000 | 13.70 | 25.16 (1.84x) | 19.71 (1.44x) | 9.52 (0.70x) | 25.77 (1.88x) | 17.74 (1.30x) | 11.89 (0.87x) |
| getMiss INT_RAND 12 | 9.90 | 20.41 (2.06x) | 7.10 (0.72x) | 17.70 (1.79x) | 14.03 (1.42x) | 6.79 (0.69x) | 9.11 (0.92x) |
| getMiss INT_RAND 1000 | 8.62 | 15.85 (1.84x) | 6.43 (0.75x) | 12.13 (1.41x) | 12.95 (1.50x) | 5.25 (0.61x) | 7.15 (0.83x) |
| getMiss INT_RAND 100000 | 25.90 | 16.48 (0.64x) | 27.71 (1.07x) | 19.70 (0.76x) | 15.22 (0.59x) | 13.43 (0.52x) | 16.92 (0.65x) |
| getMiss INT_RAND 1000000 | 32.90 | 32.24 (0.98x) | 19.96 (0.61x) | 39.81 (1.21x) | 34.01 (1.03x) | 16.45 (0.50x) | 29.07 (0.88x) |
| getMiss STRING 12 | 8.69 | 20.75 (2.39x) | 12.90 (1.48x) | 15.81 (1.82x) | 19.65 (2.26x) | 16.88 (1.94x) | 8.08 (0.93x) |
| getMiss STRING 1000 | 11.31 | 17.72 (1.57x) | 9.27 (0.82x) | 21.11 (1.87x) | 16.23 (1.44x) | 9.17 (0.81x) | 11.96 (1.06x) |
| getMiss STRING 100000 | 23.44 | 19.72 (0.84x) | 28.76 (1.23x) | 32.42 (1.38x) | 17.47 (0.75x) | 14.46 (0.62x) | 19.32 (0.82x) |
| getMiss STRING 1000000 | 30.61 | 31.49 (1.03x) | 24.70 (0.81x) | 53.54 (1.75x) | 31.74 (1.04x) | 21.02 (0.69x) | 23.31 (0.76x) |

## Bulk

| case | JDK | LP | SW | DL0 | DL0M | DL1M | DC |
|---|---:|---:|---:|---:|---:|---:|---:|
| build INT_RAND 1000 | 290.84 | 122.17 (0.42x) | 54.57 (0.19x) | 24.30 (0.08x) | 26.94 (0.09x) | 33.85 (0.12x) | 27.08 (0.09x) |
| build INT_RAND 1000000 | 385.78 | 320.32 (0.83x) | 193.27 (0.50x) | 221.07 (0.57x) | 181.69 (0.47x) | 193.47 (0.50x) | 298.81 (0.77x) |
| build STRING 1000 | 259.97 | 262.92 (1.01x) | 49.94 (0.19x) | 109.61 (0.42x) | 26.65 (0.10x) | 44.95 (0.17x) | 28.02 (0.11x) |
| build STRING 1000000 | 254.07 | 197.48 (0.78x) | 226.80 (0.89x) | 732.37 (2.88x) | 210.19 (0.83x) | 286.91 (1.13x) | 225.74 (0.89x) |
| churn INT_RAND 1000 | 33.28 | 31.55 (0.95x) | 17.85 (0.54x) | 17.76 (0.53x) | 14.55 (0.44x) | 13.04 (0.39x) | 12.51 (0.38x) |
| churn INT_RAND 1000000 | 186.01 | 260.73 (1.40x) | 262.55 (1.41x) | 305.77 (1.64x) | 291.34 (1.57x) | 195.92 (1.05x) | 160.11 (0.86x) |
| churn STRING 1000 | 34.04 | 17.53 (0.52x) | 30.42 (0.89x) | 175.15 (5.15x) | 17.46 (0.51x) | 13.48 (0.40x) | 16.06 (0.47x) |
| churn STRING 1000000 | 269.93 | 289.26 (1.07x) | 352.36 (1.31x) | 1291.61 (4.79x) | 285.00 (1.06x) | 206.61 (0.77x) | 204.86 (0.76x) |
| iterate INT_RAND 1000 | 2.41 | 1.54 (0.64x) | 1.11 (0.46x) | 0.34 (0.14x) | 0.50 (0.21x) | 0.41 (0.17x) | 0.40 (0.16x) |
| iterate INT_RAND 1000000 | 37.66 | 8.40 (0.22x) | 3.82 (0.10x) | 0.59 (0.02x) | 0.53 (0.01x) | 0.63 (0.02x) | 0.60 (0.02x) |
| iterate STRING 1000 | 2.93 | 1.34 (0.46x) | 1.26 (0.43x) | 0.37 (0.12x) | 0.36 (0.12x) | 0.38 (0.13x) | 0.40 (0.13x) |
| iterate STRING 1000000 | 20.58 | 8.71 (0.42x) | 4.31 (0.21x) | 0.52 (0.03x) | 0.51 (0.02x) | 0.63 (0.03x) | 0.58 (0.03x) |
