# Small maps that all look alike: HashMap at its best (fourth session)

`bench.RecordBench`: records as maps with 3 to 8 mappings, always with the same few `String` literals as keys, as in parsed JSON or attributes. Ratio to `java.util.HashMap`'s time, lower is better,
median of three rounds [lowest-highest round]. G1, heap 2.5 GB, 4 vCPUs of a shared host. Raw data: `results/records/`.

## Why this benchmark

The first final benchmarks had one bad number: the workload `records` took 1.30x as long as with HashMap, although every single operation had looked good. The reason: `MapBench` and `BulkBench` give every map
other keys. Then HashMap's branches ("is this bucket empty?", "is there another node?") are coin tosses, each wrong guess costs the CPU about 15-20 cycles, and our map, which has fewer such branches, wins.
If all maps have the same keys, the CPU has learned the pattern, everything is in the fastest cache, and keys are found by identity. Then only the number of instructions counts, and HashMap needs fewer.

Real programs are somewhere in between.

## What was found and fixed

("Now" is commit `71b69f8`. The last change of `find` afterwards, see "What a real program added", took the three lookups from 1.23x to 1.32x [1.26-1.38], and made most other lookups faster.
The final benchmarks measure all of this again.)

| ns per map | JDK | before (`887ae6d`) | now |
|---|---:|---:|---:|
| all together: build, copy, change, iterate, look up | 155.02 | 217.12 **1.36x** [1.34-1.45] | 206.12 **1.32x** [1.27-1.35] |
| build | 66.36 | 73.33 **1.11x** [1.09-1.14] | 75.10 **1.13x** [1.11-1.16] |
| copy | 86.36 | 95.81 **1.10x** [1.10-1.11] | 87.91 **1.02x** [1.01-1.08] |
| `forEach` | 19.90 | 46.66 **2.35x** [2.34-2.40] | 37.68 **1.88x** [1.88-1.95] |
| three lookups | 5.98 | 12.09 **2.02x** [1.99-2.11] | 7.38 **1.23x** [1.20-1.26] |
| iterate over the entries | 22.05 | 51.10 **2.32x** [2.32-2.35] | 44.33 **2.03x** [1.95-2.05] |
| replace a value | 7.26 | 6.11 **0.87x** [0.79-0.88] | 7.42 **1.05x** [0.94-1.06] |

- **Lookups:** the search in small tables was a method of its own. In a program that also uses large maps the JIT compiler considered it rare and did not inline it. Now `find` handles both kinds of
  table itself. That helps with other keys as well: misses in maps up to 12 entries went from about 0.95x to about 0.85x.
- **Iteration:** the iterator asked for every mapping: which bucket is next, which cell is its first, what is the hash, is there a next cell. Now it reads the buckets of a small table one after the other from a 64-bit
  number. Maps with different keys: 0.56x/0.61x/0.92x -> 0.43x/0.51x/0.81x at 1/4/12 entries (`String` keys); `forEach` 1.09x -> 0.71x at 12.
- **Copying:** `new HashMap<>(m)` picks the smallest capacity, which often is not that of `m`. Then we inserted every mapping separately. Now the new table is built in one pass: 0.88x -> 0.63x at 4 entries.

## What remains

- Iterating over maps that all look alike takes about twice as long as with HashMap. A minimal iterator written as a test, which could do nothing but iterate over small tables, still needed 1.8x: walking through 16 slots
  without a single wrong guess is hard to beat.
- Building small maps takes 1.1x-1.2x.

## What a real program added

`scrabble` from Renaissance counts the letters of words in small maps; it spends 21% of its time in HashMap's own code. In `RecordBench` the same steps (`letterCount`, `letterStream`) were faster than with HashMap
(0.93x and 0.80x), but the program itself was slower on the patched JDK. Two reasons (`results/apps.md`):

- One was an accident of measuring: HashMap needed 1785 MB per iteration, and the collector runs after 1842 MB. Our map needs 7% more in maps with 5 to 8 entries, because the first small table is thrown away.
- The other was real: `forEach`, `replaceAll` and streams went through one long method for all kinds of table, which the JIT compiler could not inline. A direct way to the short loop for small tables: 1.06x -> 0.99x (three rounds
  each; two later rounds gave 1.03x, so "about the same as HashMap" is all that is certain).

`mnemonics` builds a map from the 26 letters to the keys of a phone again and again, and looks letters up in it (`alphabetBuild`, `alphabetGet`):

- Lookups in one and the same map: 2.05x -> 1.62x. HashMap's table is loaded once, before the loop; ours was loaded for every lookup, because of a rarely executed call in the same loop. `find` now first looks for the
  hash, without any call, and then compares the key once. That also helped `merge` with `String` keys (1.10x -> 1.01x) and hits with `String` keys (1-4 points).
- Building the 26 letters: 1.9x. Not solved. The table grows from 13 to 32 to 64 buckets, and every time two references per mapping are moved; HashMap relinks its nodes. With different keys in every map, the same size takes
  1.02x-1.18x.
- Looking for a remedy we found one for large tables: copying whole blocks of cells to both possible places and clearing the wrong ones. 100,000 to 1,000,000 entries under G1: 0.98x/1.22x/1.65x/1.91x -> 0.87x/1.14x/1.55x/1.91x
  (`Integer`), 0.89x/0.91x/0.96x/1.01x -> 0.86x/0.84x/0.90x/0.94x (`String`), see `blockcopy-final.txt`. Below 10,000 entries it does not help.

## Tried and rejected

| Idea | Result |
|---|---|
| Work out the order of all cells first, as 13 x 4 bits in a `long`, then only shift | Slower than finding the next cell on demand (iteration 2.42x against 2.10x; raw data not kept). Used in `forEach` and `toArray` |
| Other first sizes than 4 cells (`first-size.txt`; the next size is 13) | 6 cells: 1.12x instead of 1.20x at 5-6 entries, but 1.07x instead of 1.01x at 1 entry, and 24 bytes more. 4, 8, 13 cells: 1-4 points better at 5-8, 5 worse at 12. Not worth it: most maps are tiny |
| A tiny `putVal` that only decides between two methods, to save one call | No gain: builds 1.16x instead of 1.11x |
| The first cell of small tables in `find`, with a comparison of its own | `merge` became too big to be inlined: 1.15x-1.24x with `String` keys, 1-12 entries. Now both kinds of table share one comparison: 1.00x-1.08x |
