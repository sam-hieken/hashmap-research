# HC: the home-cell HashMap

> **Superseded by `03-overflow-cells.md`.** Kept because it records why the first idea was not good enough.

Supersedes the choice of DC in `01-direction.md` (its contract checklist still applies). Code: prototype `src/main/java/proto/Home.java`,
full map `src/main/java/research/HashMap.java` (read its class comment first; it describes the layout).

## Why HC and not DC2

A HashMap hit is a chain of dependent loads: table slot -> node -> key. DC2 (dense entries) keeps three: index -> entry -> key.
HC stores the first mapping of bucket b *in cell b* of both arrays, so metadata and key/value are loaded in parallel. Two dependent steps are left.
Screening showed flat linear probing (LP) winning large hits for that reason, but LP loses on misses and small maps. HC keeps real
chains, so misses and collisions behave as in HashMap.

Measured so far (`results/hc-prototype.md`): lookups and iteration faster, **insertion into larger maps slower**.

## Decisions

| Question | Decision | Reason |
|---|---|---|
| Order | Exactly HashMap's: same buckets, tail insertion for `put`, head insertion for `compute*`/`merge`, order-preserving resize | Real code depends on it |
| Hash function | HashMap's | A better one would change the order. Chaining limits the damage of poor hashes to one bucket |
| Free cell for a collision | One of the 7 neighbours (often same cache line), else at most 64 pseudo-random probes, else a node bin | Linear scanning is quadratic on dense integer keys |
| 9+ collisions | HashMap's own `TreeNode` code in a bin | Same O(log n) guarantee and `Comparable` rules |
| Load factor > ~0.9, > 2^29 cells | Overflowing buckets become node bins | Lea's objection in 2009: existing programs must keep working |
| Small maps | Default maps act as 16 buckets but start with 4 cells, then 8, 16 | Sizes 0-2 are the most common; 16 cells would cost more memory than HashMap |
| Capacity given explicitly | All cells allocated at once | The caller expects to fill it. An oversized map costs 16 bytes per bucket instead of 4 |
| `Entry` objects | Created per entry, live and write-through, found again by key identity after a move | No node to hand out. Allocation is a real cost where escape analysis fails |

## Footprint by arithmetic (compressed oops, 12-byte headers; to be verified with JOL)

| Entries | HashMap | HC |
|---:|---:|---:|
| 0 | 48 | 48 |
| 1 | 160 | 152 |
| 3 | 224 | 152 |
| 6 | 320 | 216 |
| 12 | 512 | 344 |
| large, per entry | 37-43 | 21-43 |

## Known differences from java.util.HashMap (all outside its specification)

- An `Entry` whose mapping was removed keeps the value it last *read*, not the last one put. If the same key object is put again, it reconnects.
- `Map.Entry` objects are not identical (`==`) between two iterations.
- An unsynchronised concurrent reader during a resize could see an `ArrayIndexOutOfBoundsException`.
- Order may differ in tree bins of keys that are not `Comparable` and have equal hashes (HashMap uses identity hash codes there, so its order is random too),
  and beyond 2^29 cells.
- Iterator `remove` and `clone` do not call `equals` in cases where HashMap might.

## LinkedHashMap plan

`LinkedHashMap` extends `HashMap` and depends on its nodes. For the `java.base` patch it gets its own copy of the current node table and overrides
everything, as Lea suggested in 2009. Its speed then stays as it is today.
