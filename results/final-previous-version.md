# Final benchmarks of the PREVIOUS version (commit `887ae6d`)

**Not the current map.** Kept to compare with when the final benchmarks are repeated (`bench/final-all.sh`): a number that gets much worse than here is a regression. After this version the map became faster at iteration
and `forEach` over small maps, at copying small maps, at misses in small maps, at `merge` with `String` keys and at building maps of 100,000 and more entries (`results/records.md`).

Ratio to `java.util.HashMap`'s time, lower is better. "~": the rounds disagree whether it is above or below 1. G1, JDK 25, five rounds; other collectors, JDK 27 and 10 million entries: three rounds.
Raw data: `git archive 8251a76 results/final | tar x -C <directory>`. Tables made with `bench/pivot.py`.

## Single operations (`bench.MapBench`)

| entries | getHit INT | getHit STRING | getHitDependent INT | getHitDependent STRING | getMiss INT | getMiss STRING | mergeExisting INT | mergeExisting STRING | removeAndPut INT | removeAndPut STRING |
|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 1 | 0.77 | 0.80 | 0.58 | 0.58 | ~0.94 | 0.93 | 0.87 | 0.95 | 0.93 | ~1.12 |
| 4 | 0.72 | 0.92 | 0.66 | 0.62 | 0.99 | 0.93 | 0.79 | 1.05 | ~1.00 | 1.19 |
| 12 | 0.77 | ~0.94 | 0.74 | 0.71 | ~0.99 | 0.90 | 0.74 | 1.08 | ~1.05 | 1.20 |
| 24 | 0.71 | ~0.99 | ~0.87 | 0.81 | 0.54 | 0.59 | 0.70 | 1.11 | 0.75 | ~0.99 |
| 100 | 0.73 | ~1.00 | 0.89 | 0.81 | 0.59 | 0.65 | 0.69 | 1.11 | 0.76 | ~0.96 |
| 1,500 | 0.71 | 0.96 | ~0.90 | 0.82 | 0.52 | 0.50 | 0.68 | 1.08 | 0.76 | 0.90 |
| 20,000 | 0.68 | ~0.97 | 0.91 | 0.81 | 0.49 | 0.52 | 0.68 | 1.07 | 0.71 | 0.92 |
| 100,000 | 0.70 | ~1.02 | 0.91 | 0.79 | 0.58 | 0.66 | 0.76 | 1.19 | 0.71 | ~0.98 |
| 1,000,000 | 0.44 | ~1.02 | 0.84 | 0.81 | 0.42 | 0.46 | 0.46 | 0.35 | 0.47 | 1.11 |

`getHitDependent`: every lookup needs the result of the one before. `mergeExisting STRING` at 1,000,000: HashMap has two speeds, about 250 and 460 ns, depending on the run.

10 million entries:

| entries | getHit INT | getHit STRING | getHitDependent INT | getHitDependent STRING | getMiss INT | getMiss STRING |
|---:|---:|---:|---:|---:|---:|---:|
| 10,000,000 | 0.71 | ~1.02 | 0.96 | 0.82 | 0.73 | 0.70 |

Modifying maps of 10 million entries is left out, because JMH cannot measure it: under G1 both maps start slow (800-1,000 ns). HashMap allocates, so a collection comes, and then it takes 250 ns; our map allocates nothing in
that test, so no collection comes. `bench/live.py` measures it over many collections.

## Whole maps (`bench.BulkBench`)

| entries | copy INT | copy STRING | forEach INT | forEach STRING | iterateEntries INT | iterateEntries STRING | iterateKeys INT | iterateKeys STRING |
|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 1 | 0.95 | 1.05 | 0.83 | 0.80 | 0.56 | 0.56 | 0.52 | 0.53 |
| 4 | 0.82 | 0.89 | 0.75 | 0.78 | 0.61 | 0.62 | 0.54 | 0.55 |
| 12 | 0.61 | 0.64 | 1.07 | ~1.04 | 0.90 | 0.86 | 0.81 | 0.79 |
| 24 | 0.61 | 0.65 | ~0.98 | 0.96 | 0.83 | 0.90 | 0.78 | 0.77 |
| 100 | 0.75 | 0.80 | 0.87 | 0.91 | 0.79 | 0.81 | 0.64 | 0.63 |
| 1,500 | 0.67 | 0.70 | 0.91 | 0.90 | 0.87 | 0.86 | 0.74 | 0.76 |
| 20,000 | 0.87 | 0.76 | 0.81 | 0.96 | ~0.99 | 0.85 | 0.69 | 0.76 |
| 100,000 | 0.69 | 0.91 | 0.67 | 1.23 | 0.62 | ~0.99 | 0.54 | 0.85 |
| 1,000,000 | 2.11 | 0.47 | 0.64 | ~1.10 | 0.77 | 0.90 | 0.56 | 0.69 |

`copy INT` at 1,000,000 is the "humongous array" problem of G1, see `results/builds.md`.

## Building maps from empty, garbage collector included (`bench/gc.sh`)

New keys: 

| entries | new INT | new STRING |
|---:|---:|---:|
| 1 | ~1.02 | 1.05 |
| 4 | ~1.00 | 1.05 |
| 12 | 1.26 | 1.18 |
| 24 | 1.11 | ~1.10 |
| 100 | 1.12 | ~1.07 |
| 1,500 | 1.08 | 1.07 |
| 20,000 | ~0.95 | 0.97 |
| 50,000 | 1.16 | 1.21 |
| 100,000 | ~1.02 | 0.89 |
| 200,000 | 1.23 | 0.92 |
| 400,000 | 1.42 | 1.07 |
| 1,000,000 | 1.96 | ~1.06 |

Long-lived keys: 

| entries | old INT | old STRING |
|---:|---:|---:|
| 12 | 1.45 | 1.36 |
| 1,500 | 1.16 | 1.11 |
| 100,000 | ~0.99 | ~1.02 |
| 1,000,000 | 1.08 | 1.37 |

New keys, other collectors: 

**Parallel**

| entries | new INT | new STRING |
|---:|---:|---:|
| 12 | 1.13 | 1.14 |
| 1,500 | ~1.09 | ~0.95 |
| 100,000 | 0.59 | 0.65 |
| 1,000,000 | 0.83 | 0.70 |

**Serial**

| entries | new INT | new STRING |
|---:|---:|---:|
| 12 | 1.18 | 1.13 |
| 1,500 | ~1.00 | ~1.00 |
| 100,000 | 0.51 | 0.72 |
| 1,000,000 | 0.81 | 0.83 |

**ZGC**

| entries | new INT | new STRING |
|---:|---:|---:|
| 12 | 1.17 | 1.14 |
| 1,500 | ~1.05 | ~1.01 |
| 100,000 | 0.78 | 0.74 |
| 1,000,000 | 0.88 | 0.79 |

**G1 with compact object headers**

| entries | new INT | new STRING |
|---:|---:|---:|
| 12 | 1.21 | 1.19 |
| 1,500 | ~1.09 | ~1.05 |
| 100,000 | ~0.99 | 0.89 |
| 1,000,000 | 1.98 | ~1.08 |

**G1 of JDK 27**

| entries | new INT | new STRING |
|---:|---:|---:|
| 12 | 1.26 | 1.14 |
| 1,500 | ~0.99 | 1.03 |
| 50,000 | 0.95 | ~1.01 |
| 100,000 | 0.74 | 0.77 |
| 200,000 | 0.83 | 0.76 |
| 400,000 | 0.95 | 0.76 |
| 1,000,000 | ~0.99 | 0.77 |

## Lookups with other collectors

**Parallel**

| entries | getHit INT | getHit STRING | getHitDependent INT | getHitDependent STRING | getMiss INT | getMiss STRING | removeAndPut INT | removeAndPut STRING |
|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 12 | 0.73 | ~0.98 | 0.74 | 0.79 | ~0.97 | ~1.03 | 1.11 | 1.27 |
| 1,500 | 0.73 | 0.93 | 0.89 | 0.82 | 0.50 | 0.50 | 0.84 | 0.95 |
| 1,000,000 | 0.41 | ~1.04 | 0.84 | 0.82 | 0.42 | 0.43 | 0.49 | 0.95 |

**Serial**

| entries | getHit INT | getHit STRING | getHitDependent INT | getHitDependent STRING | getMiss INT | getMiss STRING | removeAndPut INT | removeAndPut STRING |
|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 12 | 0.64 | 0.90 | 0.65 | 0.71 | 1.03 | ~0.96 | ~1.03 | 1.22 |
| 1,500 | 0.57 | 0.88 | 0.68 | 0.81 | 0.53 | 0.51 | 0.78 | 0.90 |
| 1,000,000 | 0.30 | 0.81 | 0.67 | 0.68 | 0.40 | 0.46 | 0.46 | ~0.94 |

**ZGC**

| entries | getHit INT | getHit STRING | getHitDependent INT | getHitDependent STRING | getMiss INT | getMiss STRING | removeAndPut INT | removeAndPut STRING |
|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 12 | 0.87 | ~0.99 | 0.86 | 0.88 | 0.90 | 0.94 | 1.27 | 1.31 |
| 1,500 | 0.68 | 0.92 | 0.85 | 0.89 | 0.46 | 0.46 | 0.78 | 0.91 |
| 1,000,000 | 0.37 | 0.48 | 0.79 | 0.71 | 0.30 | 0.45 | 0.29 | 0.67 |

**G1 with compact object headers**

| entries | getHit INT | getHit STRING | getHitDependent INT | getHitDependent STRING | getMiss INT | getMiss STRING | removeAndPut INT | removeAndPut STRING |
|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 12 | 0.75 | 1.04 | 0.83 | 0.75 | ~0.99 | ~0.99 | ~1.00 | 1.26 |
| 1,500 | 0.72 | 1.11 | 0.95 | 0.84 | 0.50 | 0.51 | 0.76 | ~0.98 |
| 1,000,000 | 0.46 | 1.12 | 0.87 | 0.85 | 0.41 | 0.41 | 0.49 | 1.15 |

## Small programs (`bench.WorkloadBench`)

| entries | graph | groupBy | records | wordCount |
|---:|---:|---:|---:|---:|
| | 1.17 | ~1.06 | 1.30 | 0.92 |
