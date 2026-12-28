# Lookups in large maps: where the lead had gone, and how it came back (third session)

Ratio to `java.util.HashMap`'s time, lower is better, [lowest-highest round]. G1, heap 2.5 GB, 4 vCPUs of a shared host. Raw data: `results/lookups/`.
Benchmark: `bench.MapBench`; tabulated with `bench/ab.py --low` (lower quartile of many short iterations: other users of the host can only make us slower).

## 1. The answer in short

1. **Part of the old lead was never real.** The old benchmarks created all keys first and filled the map later. In real programs a key is created just before it is inserted, and then
   HashMap's node lies next to its key in memory. It gets the key almost for free; our benchmarks had taken that advantage away from it.
2. **What decides is whether lookups can overlap.** A CPU works on several independent lookups at once and so hides HashMap's extra step from node to key. If every lookup needs the result
   of the one before, it cannot, and then our map was faster all along (0.80x-0.87x).
3. **The key object is the most expensive access** (about half of the time of a hit). For maps that only contain `Integer` keys it is not needed at all: see section 4.

## 2. Where nodes and keys are

Share of mappings whose node and key are close together, `java.util.HashMap`, 1M entries, measured from object addresses:

| | same cache line (64 B) | same page (4 KB) |
|---|---:|---:|
| INT, all keys created first, never collected | 0% | 0% |
| INT, all keys created first, after 2 collections | 6% | 12% |
| INT, key, value and node created together | 50% | 99% |
| ... after 2 collections | 63% | 99% |
| STRING, key, value and node created together | 37% | 99% |
| ... after 2 collections | 49% | 99% |

So HashMap needs 2 places in memory (table slot; node with key), our map 3 (metadata, cells, key), although only 2 one after the other.
From now on `MapBench` creates keys and values just before inserting them, lets the collector move the map, and asks for as many different keys as the map is big.

## 3. Versions compared under these fair conditions, 1M entries

Before the changes of this session (`OLD`, commit `af7f4ef`) and after (`NEW`):

| | OLD | NEW |
|---|---:|---:|
| hit, independent lookups, INT | 1.18x [1.10-1.32] | **0.44x** [0.43-0.54] |
| hit, independent lookups, STRING | 1.03x [0.99-1.10] | **1.00x** [0.92-1.08] |
| hit, each lookup needs the last result, INT | 0.87x [0.82-0.90] | **0.85x** [0.83-0.90] |
| hit, each lookup needs the last result, STRING | 0.80x [0.78-0.82] | **0.81x** [0.74-0.81] |
| miss, INT | 0.50x [0.47-0.54] | **0.42x** [0.40-0.42] |
| miss, STRING | 0.58x [0.50-0.60] | **0.43x** [0.42-0.46] |

(OLD and NEW come from different runs, `s3-get` and `s4-get`, each with its own JDK baseline.)

### Other sizes, current version

| | 12 | 1,500 | 100,000 | 1,000,000 | 10,000,000 |
|---|---:|---:|---:|---:|---:|
| hit, independent, INT | 0.73x | 0.67x | 0.67x | 0.44x | 0.67x |
| hit, independent, STRING | 0.92x | 0.93x | 0.98x | 1.00x | 1.01x |
| hit, dependent, INT | 0.82x | 0.92x | 0.88x | 0.85x | 0.95x |
| hit, dependent, STRING | 0.71x | 0.82x | 0.86x | 0.81x | 0.84x |
| miss, INT | 0.95x | 0.48x | 0.57x | 0.42x | 0.67x |
| miss, STRING | 0.89x | 0.49x | 0.64x | 0.43x | 0.66x |

Two or three rounds each (`s5-sizes`, `s4-get`, `s6-10m`); small later changes to `merge` and `compute` are not included.

### What it costs

Every insertion now checks the type of the key. Building from empty (`s8-build`, two rounds), old against new version: INT 12 entries 1.15x -> 1.20x, INT 100 1.06x -> 1.11x,
STRING 12 1.19x -> 1.25x; no clear difference from 1,500 entries on.

## 4. What changed in the map

- **Integer-only maps.** `HashMap`'s spread hash of an `Integer` is one-to-one: the same hash means the same number. As long as only `Integer` keys were inserted, a lookup with an
  `Integer` is decided by the hash, and the key object is never loaded. The map remembers this in the sign of its `loadFactor` field, which costs no memory.
  Limits: no gain for other keys, none if the program looks up with the same key object that is in the map, little if the value is then used and has to be loaded anyway
  (the "each lookup needs the last result" rows). About 70% of the map declarations in Java programs have `String` keys, only 6-9% numbers (`docs/research/05-key-types-and-placement.md`).
- **The first cell has code of its own**, outside the loop over the chain. With `equals` called inside the loop, the JIT compiler moved about a dozen values to the stack and back in every lookup.
- **Helper methods below 35 bytes.** The first version of the check above had 39 bytes, was not inlined, and made STRING hits 11% slower.

## 5. How the cause was found

- Huge pages (`-XX:+UseTransparentHugePages`) make both maps faster, but do not change the ratio much. Address translation is not the explanation.
- Old versions side by side (`bench/variant.sh`), with the old keys-first benchmark: 64-bit metadata 0.86x, the first 32-bit version 0.95x, `OLD` 1.01x. `get` was the same code in the last two,
  so that difference is noise; the 64-bit version had the better machine code.
- Profile: half of the time of a hit is spent waiting for the key object, in `Integer.equals`.
