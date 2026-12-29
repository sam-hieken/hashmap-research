# Interim measurements, second session (2026-12-28)

> **Superseded** by `lookups.md` and `builds.md` (third session). In particular, "hits at parity" was explained and changed there.

Short runs used to make design decisions, not final results. Ratio to `java.util.HashMap`'s time, lower is better. [lowest-highest round].

## 0. The current version (commit `81fed75`), first quick look

G1, 2-3 alternating rounds, nothing else running. Raw data: `q-small`, `q-large`, `q-proto`, `q-wide` (`.r*.json`). `build` and `iterateEntries` in ns per entry.

### `bench.MapBench`, `bench.BulkBench` (INT keys)

| case | JDK | NEW |
|---|---:|---:|
| build INT 4 | 15.56 | 15.38 **0.99x** [0.93-1.05] |
| build INT 12 | 16.06 | 19.09 **1.31x** [1.17-1.45] |
| build INT 100 | 41.63 | 46.72 **1.12x** [1.12-1.13] |
| getHit INT 4 | 33.64 | 37.30 **1.18x** [1.11-1.25] |
| getHit INT 12 | 49.72 | 45.16 **0.89x** [0.89-0.90] |
| getHit INT 100 | 44.64 | 37.38 **0.83x** [0.82-0.84] |
| getMiss INT 4 | 27.55 | 21.42 **0.72x** [0.61-0.83] |
| getMiss INT 12 | 26.89 | 21.62 **0.82x** [0.80-0.84] |
| getMiss INT 100 | 17.93 | 15.10 **0.84x** [0.83-0.85] |
| iterateEntries INT 4 | 19.04 | 11.55 **0.60x** [0.57-0.64] |
| iterateEntries INT 12 | 12.15 | 11.06 **0.92x** [0.91-0.93] |
| iterateEntries INT 100 | 13.40 | 10.67 **0.80x** [0.80-0.80] |
| removeAndPut INT 4 | 94.80 | 88.06 **0.94x** [0.93-0.95] |
| removeAndPut INT 12 | 87.09 | 117.72 **1.36x** [1.31-1.42] |
| removeAndPut INT 100 | 84.85 | 79.79 **0.93x** [0.88-0.97] |

| case | JDK | NEW |
|---|---:|---:|
| build INT 1500 | 31.44 | 33.96 **1.13x** [1.04-1.21] |
| build INT 100000 | 87.71 | 161.31 **1.71x** [1.66-1.75] |
| build INT 1000000 | 155.44 | 171.13 **1.08x** [1.06-1.10] |
| getHit INT 1500 | 40.72 | 37.61 **0.95x** [0.92-0.97] |
| getHit INT 100000 | 48.23 | 45.92 **0.98x** [0.95-1.00] |
| getHit INT 1000000 | 58.95 | 59.19 **1.04x** [1.03-1.05] |
| getMiss INT 1500 | 24.59 | 18.36 **0.79x** [0.74-0.84] |
| getMiss INT 100000 | 19.37 | 18.05 **0.93x** [0.87-0.98] |
| getMiss INT 1000000 | 30.24 | 27.94 **0.92x** [0.92-0.92] |
| iterateEntries INT 1500 | 11.48 | 9.47 **0.82x** [0.79-0.85] |
| iterateEntries INT 100000 | 16.19 | 9.45 **0.57x** [0.49-0.65] |
| iterateEntries INT 1000000 | 23.18 | 18.01 **0.78x** [0.74-0.82] |
| removeAndPut INT 1500 | 91.27 | 75.86 **0.77x** [0.71-0.84] |
| removeAndPut INT 100000 | 95.18 | 81.94 **0.87x** [0.86-0.88] |
| removeAndPut INT 1000000 | 101.50 | 104.06 **1.06x** [0.98-1.14] |

`MapBench` looks up only 65,536 different keys, whatever the size of the map. Even in a map of a million entries these stay in the CPU's cache, so **this is not yet a test "at scale"**.

### Old benchmark `ProtoBench.getHit` on the current version, with the prototype OQ (overflow cells, 64-bit metadata, no contract code) for comparison

| case | JDK | OQ | NEW |
|---|---:|---:|---:|
| getHit INT_RAND 1000000 | 64.04 | 54.48 **0.84x** [0.83-0.95] | 62.61 **0.93x** [0.84-1.13] |
| getHit INT_RAND 1500000 | 76.33 | 60.09 **0.79x** [0.72-1.02] | 73.32 **0.94x** [0.86-1.00] |

### The same with 4 million different queries (`JVM="-Dq=4194304"`), so that most lookups miss the cache

| case | JDK | OQ | NEW |
|---|---:|---:|---:|
| getHit INT_RAND 1500000 | 92.56 | 84.30 **0.89x** [0.74-1.03] | 96.62 **1.03x** [0.96-1.10] |
| getMiss INT_RAND 1500000 | 55.89 | 32.13 **0.52x** [0.42-0.61] | 42.00 **0.74x** [0.63-0.84] |

### Reading

- **Hits in large maps are at parity (0.93x-1.04x), not faster.** Earlier versions of the full map had measured 0.82x-0.87x, the prototype still does. This is the most important open question: see `HANDOFF.md`, section 5.
- Misses 0.72x-0.93x, iteration 0.57x-0.92x: faster at every size.
- Builds 1.0x-1.3x, and 1.7x at 100,000 entries under G1 (section 3 below).
- `removeAndPut` 0.8x-1.06x, except 1.36x at 12 entries.

---

**Everything below is for older versions** (64 bits of metadata per cell, before the contract fixes). 1-3 rounds of 200-400 ms per iteration; the raw JSON files were not kept. Benchmarks: `src/main/java/proto/Proto*.java`, `INT_RAND` keys unless noted.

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
