# Direction after screening

Evidence: `results/screening.md` (exploratory), `docs/research/01..03`.

## Working choice: DC (dense entries, tagged int[] chaining)

| Question | Answer so far |
|---|---|
| Fastest hit at 1M entries? | LP (0.56-0.82x of JDK time). Its misses and 12-entry maps are up to 2.4x slower. |
| Fewest regressions? | DC: hits 0.80-1.08x, misses 0.50-1.06x, churn 0.38-0.86x. |
| SwissTable? | Not convincing without SIMD: hits 0.86-2.14x. |
| Linear probing with the JDK hash (DL0)? | Clusters badly on String keys (up to 5x slower). Needs a stronger hash, which loses dense-Integer locality. |

Chaining also has an argument the numbers do not show: with the same buckets, hash spread, capacity policy and tail insertion,
iteration **can reproduce HashMap's exact order**. Open addressing cannot. Order is not contractual, but real code depends on it.

## Not a new idea

- Doug Lea and "Alex" discussed an `int[]` index packing next-links and hash bits beside a key/value array in 2009 (01, section 3). It did not land; reason unknown.
- Guava `CompactHashMap` packs hash bits in `next`, but is documented as trading CPU for memory.
- .NET `Dictionary` and CPython ship dense entries.
So the burden of proof is on us: find out where it loses, not only where it wins.

## Open questions, in priority order

1. Is the gain real with polluted type profiles, several forks, AlwaysPreTouch, Serial/Parallel/G1, and `-XX:+UseCompactObjectHeaders` (JDK Node 32 -> 24 bytes)?
2. What does exact JDK iteration order cost? Decide the default from data. A dense-order variant could be a separate mode.
3. Tail insertion (needed for order) and a has-next bit in links (saves a cache miss on negative lookups).
4. Large primitive/reference arrays: G1 humongous allocation, copy cost and pause at resize, card marking.
5. Small and empty maps: most real maps are small, so per-instance footprint matters. Consider `(k,v)` arrays that grow before the index does.
6. More than 2^30 entries: interleaved `Object[2n]` cannot hold them; HashMap can. Split arrays or document the limit.

## Contract checklist (from reading HashMap.java)

- `get`/`containsKey` on a never-allocated table must not call `hashCode()`; `remove` does.
- `equals` is called as `key.equals(k)`, only when hashes match and `==` failed.
- Iterators precompute the next entry (`hasNext()` stays true/false regardless of later changes); `next()` checks CME before NoSuchElement; `remove()` checks IllegalState before CME.
- `forEach`/`replaceAll`/spliterator bulk methods finish, then throw CME. `tryAdvance` throws after `accept`.
- `computeIfAbsent`: null old value counts as absent and is overwritten without a modCount change. `merge` skips the function if the old value is null.
- `clear()` increments modCount even when empty. `clone()` goes through `reinitialize` + `putMapEntries`.
- Entries are live: they see later `put`s, write through on `setValue`, survive `remove` with their last value.
- Serial form: `loadFactor`, `threshold`, then capacity, size, pairs. Must interoperate both ways with the JDK's.
- Load factor may be > 1. Exception messages are identical.
- Colliding `Comparable` keys stay O(log n).
- Subclassing hooks used by `LinkedHashMap` / `HashSet`.

## Verification plan

1. Differential fuzzing against `java.util.HashMap`, including order, exceptions and call counts of `hashCode`/`equals`.
2. OpenJDK's own tests (`upstream/test`), run on the replacement.
3. `--patch-module java.base` so the JVM itself, `LinkedHashMap` and `HashSet` run on it; then compile a large code base with that JVM.
