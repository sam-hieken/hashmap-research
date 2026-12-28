# Interim measurements, second session (2026-12-28)

**Not final, and mostly not for the current code.** Short runs (1-3 alternating rounds, 200-400 ms per iteration) used to make design decisions. The raw JSON files were not kept.
The current version (commit `d6da7c7` and later: 32 bits of metadata per cell instead of 64, contract fixes) **has not been timed at all**. It should touch less memory; whether it is faster is open.

Ratio to `java.util.HashMap`'s time, lower is better. [lowest-highest round] where there was more than one round. Benchmarks: `src/main/java/proto/Proto*.java`, `INT_RAND` keys unless noted.

## 1. Why the first design (HC) was dropped: builds, with different keys every time

Presized / growing from empty, HC: 12 entries 1.23x / 1.30x, 100: 1.49x / 1.61x, 800: 1.25x / 1.73x, 1500: 1.37x / 1.56x, 20000: 1.37x / 1.31x.
With the *same* keys every time 12 entries had looked like 0.72x: the branch predictor had learned the build. `hc-prototype.md` and `screening.md` have this flaw in their
`build`, `iterate` and `churn` rows for n up to a few thousand.

Growing from empty, prototypes (HC; overflow cells starting with P/8: OC; with P/4: OQ):

| entries | HC | OC | OQ |
|---:|---:|---:|---:|
| 12 | 1.08x [1.01-1.15] | 0.89x [0.80-0.98] | 0.87x [0.73-1.02] |
| 100 | 1.34x [1.19-1.50] | 1.05x [0.98-1.13] | 1.00x [0.94-1.07] |
| 1500 | 1.55x [1.42-1.68] | 1.34x [1.24-1.45] | 0.96x [0.93-0.99] |
| 20000 | 1.49x [1.27-1.71] | 1.15x [1.02-1.27] | 0.95x [0.76-1.14] |
| 1500000 | 1.54x [1.18-1.89] | 1.28x [1.12-1.43] | 1.00x [0.88-1.13] |

The price in lookups (one round): hits HC / OQ at 100k 0.57x / 0.69x, at 1.5M 0.73x / 0.87x (a colliding mapping is no longer near its home cell); misses are as good or better.

## 2. The full map with 64-bit metadata (last state of the second session before `d6da7c7`)

| | 1 | 3 | 6 | 12 | 20 | 100 | 1500 | 1500000 |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| get, hit | | 0.93x | | 0.78x | | 1.15x (1 round, older) | 1.04x | 0.82x, 0.86x |
| get, miss | | 1.23x | | 1.10x | | 0.74x (1 round) | 0.69x | 0.51x, 0.72x |
| build from empty | 1.14x | 0.87x | 1.31x | 1.19x | 1.10x | 1.20x [0.99-1.20] | 1.00x, 1.15x | 0.69x (INT), 1.24x (STRING) |
| remove + put | | 1.19x | | 1.40x | | | 0.92x | 0.95x, 1.02x |
| iterate entries | | 0.58x | | 0.80x | | | 0.76x | not measured after the bit masks (1.24x-1.69x before) |

Copy constructor (STRING, one round): 3 entries 0.76x, 12: 0.58x, 100: 0.86x, 1500: 0.71x, larger: see below.

## 3. The garbage collector matters (STRING keys, one round, same version)

| | G1, 8 GB heap (4 MB regions) | Parallel | G1, 32 MB regions |
|---|---:|---:|---:|
| copy 100000 | **3.58x** | 0.38x | 1.00x |
| copy 400000 | 0.45x | 0.41x | |
| copy 1500000 | 1.56x | 0.53x | 1.36x |
| build 100000 | **1.99x** | 0.67x | 0.97x |
| build 400000 | 1.17x | 1.22x | |
| build 1500000 | 1.24x | 1.34x | 1.24x |
| build, latest 3M entries stay alive (4 GB heap): 12 | 1.07x | 1.10x | |
| ... 1500 | 1.12x | 1.10x | |
| ... 100000 | 1.29x | 0.85x | |
| ... 1500000 | 1.02x | 1.10x | |

Explanation: arrays of half a region or more are "humongous" for G1: allocated separately, never moved, and object arrays are only freed after a marking cycle. At 100000 entries our arrays were
2.6 MB each, HashMap's table 1 MB. With 32-bit metadata they are 1.3 MB and 2.6 MB, so the window becomes smaller but does not disappear.

## 4. What the profiler showed (`bench/prof.sh`, `bench/hotlines.py`)

- Small-map builds: about 14% of the time in the two reference stores per mapping (G1 barriers); the rest is mispredicted branches that HashMap has too.
- `remove` + `put` on a pool of 5000 small maps: mostly cache misses. That is why the index of a small table is at the start of `meta`, next to its length.
- 1.5M builds under G1: a third of the time is the collector scanning cards of the big array; in HashMap it is spent moving nodes.
