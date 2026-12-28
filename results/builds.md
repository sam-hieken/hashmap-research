# Building maps, garbage collector included (third session)

`bench/gc.sh` (program `bench.BuildAndCollect`): builds maps from empty for some seconds, without a break. Total ns per mapping, in brackets the part spent in pauses of the collector, then the ratio to
`java.util.HashMap` (lower is better). INT keys, 4 GB heap, 4 vCPUs. **Mostly one round, so take the ratios as +-10%.** Raw data: `results/builds/`.

- `new`: key and value are created just before they are inserted. The usual case.
- `old`: the keys are long-lived objects.
- `young`: one map after the other with the same keys, and these keys are still young. Rare, but the worst case for us.

## Why not JMH

Collections come every few seconds; the median of short JMH iterations leaves them out, or shows nothing but them. JMH gave 1.6x-1.9x for 100,000 entries, and in one run 261 ms instead of 11 ms per map,
because of single pauses of 700 ms (`young` keys). Total time over several complete cycles of the collector is the honest number.

## JDK 25, G1 (the default)

| entries | new | old | young |
|---:|---:|---:|---:|
| 12 | 20 / 26 **1.30x** | 15 / 23 **1.50x** | (meaningless: the branch predictor learns 12 keys by heart) |
| 1,500 | 34 / 39 **1.15x** | 39 / 36 **0.92x** | |
| 25,000 | 65 / 64 **1.00x** | 57 / 49 **0.85x** | 63 / 47 **0.74x** |
| 50,000 | 77 / 100 **1.30x** | 62 / 71 **1.14x** | 65 / 108 **1.65x** |
| 100,000 (12 s) | 122 / 130 **1.06x** | 101 / 92 **0.92x** | 106 / 188 **1.78x** |
| 200,000 | 130 / 173 **1.34x** | 109 / 157 **1.44x** | 118 / 209 **1.77x** |
| 400,000 | 158 / 210 **1.33x** | 134 / 207 **1.54x** | 132 / 263 **1.99x** |
| 1,000,000 | 160 / 352 **2.21x** | 141 / 159 **1.13x** | 141 / 227 **1.61x** |

## The same with JDK 27, G1

| entries | new | old | young |
|---:|---:|---:|---:|
| 100,000 | 120 / 90 **0.75x** | 88 / 71 **0.80x** | 93 / 98 **1.05x** |
| 200,000 | 136 / 118 **0.87x** | 97 / 75 **0.78x** | 102 / 109 **1.07x** |
| 1,000,000 | 141 / 126 **0.90x** | 109 / 94 **0.86x** | 116 / 117 **1.00x** |

## JDK 25, other collectors

| entries | Parallel, new | Parallel, old | ZGC, new | ZGC, old |
|---:|---:|---:|---:|---:|
| 100,000 | **0.58x** | **0.70x** | **0.75x** | **0.89x** |
| 1,000,000 | **0.84x** | **0.89x** | **1.00x** | **1.09x** |

## Reading

- **Building big maps is slower than with HashMap only under G1 of JDK 25.** G1 treats an array of half a region or more as "humongous". Our `cells` array reaches that size at about 50,000 entries (4 GB heap).
  G1 of JDK 25 frees a dead humongous array with references only after a marking cycle, and stores into it take the slow path of the write barrier; our map stores two references per mapping there, HashMap one.
- Both have been improved since: JDK 26 frees such arrays in every young collection (JDK-8048180) and has cheaper barriers (JEP 522). See `docs/research/05-key-types-and-placement.md`, section D. We did not test which of the two
  helps more.
- Clearing the old arrays when a map grows, as HashMap does with its table, did not help (`b3-clear`: 1.79x instead of 1.78x), so we do not do it.
- With JDK 25, `-XX:G1HeapRegionSize=32m` avoids the problem up to about 800,000 entries (computed, not measured in this session; the second session measured 0.97x instead of 1.99x at 100,000).
- Small maps (12 entries) are the other weak point: 1.2x-1.5x.
