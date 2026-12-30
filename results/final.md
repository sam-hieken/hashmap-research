# Final benchmarks of the current map (commit `71322df`)

Time relative to `java.util.HashMap`, lower is better: 0.50 means half the time, 2.00 twice. "~": the rounds disagree whether it is above or below 1, so there is no reliable difference.
OpenJDK 25.0.5.1, G1 with 2.5 to 4 GB heap (7 GB for 10 million entries) unless stated otherwise, 4 vCPUs of a shared host (Intel Xeon, 2.3 GHz). Five rounds; three for 10 million entries, other collectors and JDK 27.
All rounds come from the same machine, and in every round both maps take turns. INT and STRING are the types of the keys. Raw data: `results/final/`, made by `bench/final-all.sh`; tables made with `bench/pivot.py`.

## In short

| | Better | About the same | Worse |
|---|---|---|---|
| **Lookups, key exists** | `Integer`: 0.6-0.8. `String`, if every lookup needs the result of the last one: 0.7-0.95 | `String`, independent lookups: 0.9-1.1. `Integer`, 1 million and more entries, each needing the last result: 0.95-1.0 | **Small maps that all have the same few keys: 1.35-1.7.** `String`, 1 million entries, independent: 1.17 (eight rounds, 0.91-1.50) |
| **Lookups, key missing** | 0.8 up to 12 entries, 0.4-0.65 above | | |
| **Changing a map** | `Integer`: 0.5-0.95 | `String`: 0.85-1.2 | `String`, remove + put in maps of 4 to 12 entries: 1.13-1.2 |
| **Iterating** | 0.4-0.95 in most cases | `forEach` over 24 entries: 1.08 | 1.1 at 20,000 `Integer` (entries); 1.2 at 100,000 `String` (`forEach`); **about 2 if all maps are small and have the same few keys** |
| **Copying** | 0.55-0.9 | | **1 million `Integer`: 2.7** |
| **Building** | `String` from 100,000 entries on: 0.7-0.85 | up to 4, and 1,500 to 200,000 entries: 0.85-1.1 | **5 to 100 entries: 1.1-1.3; the same 26 keys again and again: 1.65; `Integer` from 400,000 on: 1.25-1.3** (1.74 with compact object headers; not with JDK 27). 1 million `String`s that existed long before: 1.4 |
| **Small programs** | | `groupBy` 0.93, `wordCount` 1.03 | `graph` 1.20, `records` 1.17 |

## Single operations (`bench.MapBench`)

| entries | getHit INT | getHit STRING | getHitDependent INT | getHitDependent STRING | getMiss INT | getMiss STRING | mergeExisting INT | mergeExisting STRING | removeAndPut INT | removeAndPut STRING |
|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 1 | 0.79 | 1.09 | 0.82 | 0.72 | 0.84 | 0.85 | 0.76 | ~1.02 | 0.90 | ~1.06 |
| 4 | 0.76 | 1.08 | 0.71 | 0.71 | 0.82 | 0.80 | ~0.71 | ~0.94 | ~0.94 | 1.13 |
| 12 | 0.61 | ~0.91 | 0.87 | 0.75 | 0.82 | 0.78 | 0.67 | ~1.01 | ~0.92 | 1.20 |
| 24 | 0.65 | 0.96 | 0.88 | 0.91 | 0.50 | 0.52 | 0.69 | ~1.01 | ~0.72 | ~0.94 |
| 100 | 0.64 | ~0.97 | ~0.92 | 0.91 | 0.52 | 0.63 | ~0.66 | ~1.10 | ~0.71 | 0.89 |
| 1,500 | 0.62 | 0.91 | 0.88 | 0.92 | 0.46 | 0.46 | ~0.64 | ~1.04 | 0.69 | ~0.88 |
| 20,000 | 0.63 | ~0.92 | ~0.89 | 0.91 | 0.49 | 0.47 | 0.70 | ~1.02 | 0.68 | ~0.87 |
| 100,000 | 0.65 | ~0.97 | ~0.90 | 0.88 | 0.56 | 0.62 | ~0.76 | ~1.19 | ~0.68 | 0.89 |
| 1,000,000 | 0.66 | 1.27 | ~0.94 | 0.92 | 0.49 | 0.38 | 0.53 | 0.59 | ~0.52 | ~0.99 |

`getHitDependent`: every lookup needs the result of the one before. `mergeExisting`: `merge` on an existing key. `removeAndPut`: one mapping goes, another one comes.

- **At 1 million entries `getHit` is noisy**, for both maps: the same benchmark takes 43 to 82 ns with HashMap and `Integer` keys, depending on the run. With eight rounds (three from the comparison below): `Integer` 0.65 [0.47-0.69],
  `String` 1.17 [0.91-1.50]. So for `String` keys there is certainly no gain at that size, and possibly a loss.
- `mergeExisting STRING` at 1 million entries is a comparison with a HashMap at 200-250 ns. On the machine used before, it had two speeds.
- In some rounds one of the two maps was much slower at many sizes in a row, e.g. in round 4 of `mergeExisting` and round 3 of `removeAndPut`, probably because of other users of the host. That causes most of the "~"; the median over
  five rounds hardly notices.

10 million entries (three rounds):

| entries | getHit INT | getHit STRING | getHitDependent INT | getHitDependent STRING | getMiss INT | getMiss STRING |
|---:|---:|---:|---:|---:|---:|---:|
| 10,000,000 | 0.65 | ~1.03 | ~1.00 | 0.95 | 0.63 | 0.65 |

Modifying maps of 10 million entries cannot be measured with JMH, see `results/live.md`.

## Whole maps (`bench.BulkBench`)

Every map has other keys.

| entries | copy INT | copy STRING | forEach INT | forEach STRING | iterateEntries INT | iterateEntries STRING | iterateKeys INT | iterateKeys STRING |
|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 1 | 0.92 | 0.90 | 0.53 | 0.54 | 0.49 | 0.47 | 0.40 | 0.42 |
| 4 | 0.60 | 0.71 | 0.59 | 0.59 | 0.55 | 0.55 | 0.45 | 0.45 |
| 12 | 0.65 | 0.73 | 0.72 | 0.73 | 0.82 | 0.78 | 0.72 | 0.72 |
| 24 | 0.57 | 0.64 | ~1.09 | 1.08 | 0.80 | 0.82 | 0.71 | 0.70 |
| 100 | 0.76 | 0.81 | 0.96 | ~0.94 | 0.71 | 0.73 | 0.62 | 0.61 |
| 1,500 | 0.59 | 0.61 | 0.94 | 0.93 | 0.78 | 0.80 | 0.68 | 0.69 |
| 20,000 | 0.86 | 0.71 | 0.85 | 0.93 | 1.10 | 0.78 | 0.64 | 0.68 |
| 100,000 | 0.64 | 0.80 | 0.65 | 1.20 | 0.54 | 0.87 | 0.51 | 0.77 |
| 1,000,000 | 2.71 | 0.50 | 0.65 | ~0.94 | 0.73 | 0.74 | 0.42 | 0.54 |

`copy INT` at 1,000,000 is G1's problem with big arrays, see `results/builds.md`.

## Small maps that all look alike (`bench.RecordBench`)

HashMap at its best: small maps, always with the same few keys. `results/records.md` explains why.

| entries | all | alphabetBuild | alphabetGet | build | copy | forEach | get3 | iterate | letterCount | letterStream | put |
|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| | 1.19 | 1.65 | 1.68 | 1.22 | ~1.05 | 2.05 | 1.35 | 1.85 | ~0.91 | 0.82 | 0.87 |

`alphabet...`: the 26 letters. `letter...`: counting the letters of words. `get3`: three lookups. `all`: build, copy, change, iterate and look up together.

## Small programs (`bench.WorkloadBench`)

| entries | graph | groupBy | records | wordCount |
|---:|---:|---:|---:|---:|
| | 1.20 | 0.93 | 1.17 | ~1.03 |

## Building maps from empty, garbage collector included (`bench/gc.sh`)

| entries | new INT | new STRING |
|---:|---:|---:|
| 1 | ~1.01 | 1.02 |
| 4 | 1.11 | ~1.06 |
| 12 | 1.29 | 1.21 |
| 24 | 1.12 | 1.13 |
| 100 | 1.11 | 1.08 |
| 1,500 | 1.06 | ~1.04 |
| 20,000 | ~0.91 | 0.92 |
| 50,000 | ~1.03 | 1.09 |
| 100,000 | 0.83 | 0.71 |
| 200,000 | ~1.00 | 0.76 |
| 400,000 | 1.25 | 0.84 |
| 1,000,000 | 1.29 | ~0.86 |

"new": the keys are created just before they are inserted. "old": they have existed for long (five rounds as well):

| entries | old INT | old STRING |
|---:|---:|---:|
| 12 | 1.32 | 1.26 |
| 1,500 | 1.15 | 1.15 |
| 100,000 | 0.92 | ~0.95 |
| 1,000,000 | ~0.92 | 1.41 |

### G1 of JDK 27

| entries | new INT | new STRING |
|---:|---:|---:|
| 12 | 1.29 | 1.20 |
| 1,500 | 1.08 | 1.04 |
| 50,000 | 0.95 | ~0.98 |
| 100,000 | 0.72 | 0.71 |
| 200,000 | 0.84 | 0.75 |
| 400,000 | 0.94 | 0.79 |
| 1,000,000 | ~0.99 | 0.71 |

### Other collectors, JDK 25

**Parallel**

| entries | new INT | new STRING |
|---:|---:|---:|
| 12 | 1.19 | 1.18 |
| 1,500 | 1.01 | 1.03 |
| 100,000 | 0.55 | 0.63 |
| 1,000,000 | 0.83 | 0.74 |

**Serial**

| entries | new INT | new STRING |
|---:|---:|---:|
| 12 | 1.21 | 1.17 |
| 1,500 | ~1.01 | 1.04 |
| 100,000 | 0.60 | 0.64 |
| 1,000,000 | 0.93 | 0.78 |

**ZGC**

| entries | new INT | new STRING |
|---:|---:|---:|
| 12 | 1.16 | 1.15 |
| 1,500 | 1.09 | 1.04 |
| 100,000 | 0.81 | 0.75 |
| 1,000,000 | 1.11 | 0.82 |

**G1 with compact object headers**

| entries | new INT | new STRING |
|---:|---:|---:|
| 12 | 1.27 | 1.20 |
| 1,500 | 1.07 | 1.09 |
| 100,000 | 0.79 | 0.82 |
| 1,000,000 | 1.74 | ~0.98 |

## Single operations with other collectors

**Parallel**

| entries | getHit INT | getHit STRING | getHitDependent INT | getHitDependent STRING | getMiss INT | getMiss STRING | removeAndPut INT | removeAndPut STRING |
|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 12 | 0.59 | 0.96 | 0.81 | 0.75 | 0.83 | 0.85 | ~0.94 | 1.19 |
| 1,500 | 0.65 | 0.94 | 0.82 | 0.93 | 0.48 | 0.47 | 0.76 | 0.88 |
| 1,000,000 | 0.52 | ~0.83 | 1.15 | 0.88 | 0.53 | 0.40 | 0.55 | 0.86 |

**Serial**

| entries | getHit INT | getHit STRING | getHitDependent INT | getHitDependent STRING | getMiss INT | getMiss STRING | removeAndPut INT | removeAndPut STRING |
|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 12 | 0.47 | 0.85 | 0.64 | 0.63 | 0.85 | 0.87 | 0.87 | 1.10 |
| 1,500 | 0.49 | 0.84 | 0.68 | 0.72 | 0.47 | 0.47 | 0.69 | 0.87 |
| 1,000,000 | 0.45 | 0.78 | 0.76 | 0.81 | 0.51 | 0.55 | 0.50 | 0.70 |

**ZGC**

| entries | getHit INT | getHit STRING | getHitDependent INT | getHitDependent STRING | getMiss INT | getMiss STRING | removeAndPut INT | removeAndPut STRING |
|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 12 | 0.69 | 0.99 | 0.73 | 0.89 | 0.75 | 0.82 | ~1.12 | 1.30 |
| 1,500 | 0.59 | 0.84 | 0.87 | 0.91 | 0.43 | 0.45 | 0.66 | 0.86 |
| 1,000,000 | 0.50 | 0.71 | ~0.95 | 0.89 | 0.44 | 0.39 | 0.34 | 0.69 |

**G1 with compact object headers**

| entries | getHit INT | getHit STRING | getHitDependent INT | getHitDependent STRING | getMiss INT | getMiss STRING | removeAndPut INT | removeAndPut STRING |
|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 12 | 0.62 | 0.94 | 0.94 | 0.84 | 0.83 | 0.83 | ~0.91 | 1.14 |
| 1,500 | 0.65 | ~0.96 | 0.93 | ~0.96 | 0.50 | 0.46 | 0.71 | 0.86 |
| 1,000,000 | 0.48 | ~1.32 | ~1.23 | 0.78 | 0.62 | 0.37 | 0.52 | ~1.16 |

## Bytes allocated, relative to HashMap

`Integer` keys, one round (allocation hardly varies). Building includes the arrays that are thrown away when the table grows; what a finished map occupies is in `results/footprint.md`.

| entries | building | copying |
|---:|---:|---:|
| 1 | 0.95 | 1.62 |
| 4 | 0.59 | 0.71 |
| 12 | 0.70 | 0.52 |
| 24 | 0.89 | 0.64 |
| 100 | 1.49 | 0.93 |
| 1,500 | 0.96 | 0.55 |
| 20,000 | 1.09 | 0.91 |
| 100,000 | 1.89 | 0.93 |
| 1,000,000 | 1.91 | 1.57 |

## What this means for `HashSet`

A `HashSet` is a `HashMap` inside, with its elements as keys and always the same value. So the numbers above apply to it as well. This is a translation, not a measurement of its own:

| `HashSet` | corresponds to | time |
|---|---|---|
| `contains`, element is there | getHit | `Integer` 0.6-0.8, `String` 0.7-1.1 (a million: 1.17, uncertain) |
| `contains`, element is missing | getMiss | 0.8 up to 12 elements, 0.4-0.65 above |
| `for (E e : set)` | iterateKeys | 0.4-0.8 |
| filling a new set, also `new HashSet<>(collection)` | building | 5 to 100 elements: 1.1-1.3; more: 0.7-1.3 |
| `clone` | copy | 0.55-0.9, a million `Integer`s 2.7 |

A `HashSet` that mostly answers "have I seen this one before?" is the best case for the new map.

## Compared with the previous version

The final benchmarks of the version before (`887ae6d`, `results/final-previous-version.md`) ran on **another machine**, so the two files cannot be compared number by number. HashMap itself, which has not changed, was up to a
third faster this time (one `String` entry, `getHit`: 33 instead of 50 ns), and ratios moved with it. So the numbers that looked clearly worse with G1 (for lookups at some of the sizes), and one with ZGC, were measured again with **both
versions and HashMap in the same rounds** (`results/regress/`; three rounds, eight where a loss seemed real; median ratio to HashMap [lowest-highest]):

| | previous version | current version |
|---|---:|---:|
| getHit STRING 1 | 1.07 [1.06-1.10] | 1.07 [1.03-1.15] |
| getHit STRING 4 | 1.12 [1.12-1.19] | 1.12 [1.04-1.16] |
| getHit STRING 1,000,000 | 0.96 [0.87-1.21] | 1.08 [0.91-1.37] |
| getHit INT 1,000,000 | 0.55 [0.47-0.74] | 0.50 [0.47-0.69] |
| getHitDependent INT 1 | 0.75 [0.73-0.75] | 0.78 [0.76-0.79] |
| getHitDependent INT 1,000,000 | 1.07 [0.96-2.08] | 1.01 [0.98-1.12] |
| getHitDependent STRING 1 | 0.86 [0.83-0.87] | 0.74 [0.74-0.75] |
| getHitDependent STRING 24 | 0.91 [0.90-0.91] | 0.91 [0.90-0.91] |
| getHitDependent STRING 1,000,000 | 0.99 [0.65-1.00] | 0.89 [0.82-0.91] |
| forEach INT 24 (3 rounds) | 1.04 [1.02-1.08] | 1.07 [1.07-1.11] |
| forEach STRING 24 (3 rounds) | 1.06 [1.03-1.06] | 1.07 [1.07-1.08] |
| iterateEntries INT 20,000 (8 rounds) | 1.00 [0.98-1.01] | 1.09 [1.07-1.12] |
| copy INT 1,000,000 (8 rounds) | 2.36 [2.13-2.73] | 2.85 [2.60-3.51] |
| graph (3 rounds) | 1.25 [1.21-1.31] | 1.20 [1.11-1.40] |
| wordCount (3 rounds) | 0.96 [0.84-0.99] | 0.93 [0.92-1.04] |
| building, INT 4 (8 rounds) | 1.07 [0.94-1.09] | 1.13 [1.11-1.26] |
| building, INT 12 | 1.22 [1.22-1.34] | 1.29 [1.29-1.29] |
| building, INT 1,000,000 | 1.57 [1.44-1.69] | 1.41 [1.18-1.52] |
| building, ZGC, INT 1,000,000 | 1.03 [0.88-1.04] | 1.06 [0.97-1.13] |

- **Lookups: no regression.** The previous version has the same ratios on this machine; the current one is better for `String` keys that depend on each other.
- **Three real, small losses.** Iterating over the entries of 20,000 `Integer`s: 1.09 instead of 1.00. Copying a million `Integer`s: 2.85 instead of 2.36. Building maps of 4 `Integer`s: 1.13 instead of 1.07. They came with
  the improvements for small maps (`71b69f8`, `f01e135`). For the iterator there is a probable reason: it now asks at every step whether the table is small. That made small maps much faster to iterate over, and costs
  larger ones a little. For the copy we found none: the code for large tables is the same.
- Not checked this way: lookups with other collectors and with compact object headers. Several ratios at 1 million entries are worse there than before, the most for `getHitDependent INT` with Parallel (1.15, was 0.84) and with compact
  headers (~1.23, was 0.87). With G1 the same kind of difference came from the machine, so that is probable here too, but not shown.

None of this is a bug, so the map stays as it is.
