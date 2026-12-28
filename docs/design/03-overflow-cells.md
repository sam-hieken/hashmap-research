# The current design: overflow cells and packed small tables

Supersedes `02-home-cell.md` (HC). Code: `src/main/java/research/HashMap.java`; its class comment describes the layout exactly. This file says why.

## In one paragraph

No node objects. Keys and values are in one `Object[]`, hashes and links in one `int[]`. In large tables the first mapping of bucket b is always in
cell b, so hash and key can be fetched at the same time; collisions go to overflow cells at the end of the same arrays and are linked, so the
chains, and with them the iteration order, are exactly HashMap's. Tables with up to 16 buckets are packed: mappings in insertion order, and the
bucket index is 16 x 4 bits. Chains of more than 8 become HashMap's own red-black trees.

## Decisions

| Question | Decision | Why | Tried before? |
|---|---|---|---|
| Collisions | Linked overflow cells behind the home cells | HC put them in free home cells. That needed evictions and searches for a free cell, i.e. unpredictable branches: builds were 1.2-1.7x slower than HashMap | "Cellar" of coalesced hashing (Knuth 6.4; Vitter 1982). Not in any standard library we know of |
| Number of overflow cells | P/4 + 3 at once, then 1.5x as needed | 0.22P are needed on average at load 0.75. Starting with P/8 saves memory but the extra copy cost 10-30% build time | |
| Hash and link in 32 bits | The low bits of the hash equal the bucket number, so the link is stored there | With 64 bits per cell the map needed 1.25x HashMap's memory right after a resize, now 0.94x | Lea's 2009 sketches packed links with hash bits; Guava's CompactHashMap does too |
| Small maps | Packed cells, 4-bit bucket index | Half of HashMap's memory at 12 entries; growing is an array copy, not a rehash. 4, then 13 cells | Python's compact dict (proposed 2012, CPython 3.6) is the same idea with an index of bytes |
| Resize | One pass that collects "occupied" bits for 64 cells without branches, then moves the first mappings, then the others | Which cells are occupied is a coin toss that costs a branch misprediction each | Bit masks: Swiss tables (Abseil, Go 1.24, hashbrown). For resizing and iteration of chained tables: not found |
| Iteration | Same bit masks | Same reason; 0.6-0.9x HashMap's time on small maps | |
| Copying a map | Clone the two arrays if every key still has the stored hash | `hashCode` is still called once for every key, so maps with modified keys are repaired as before | |
| Removal in small maps | Leave a hole, reuse it later | Filling the hole with the last mapping made remove + put 10-20% slower | |
| Load factor above ~1.8, more than 2^29 buckets | Buckets without a cell become lists of nodes | Lea 2009: existing programs must keep working | |

## Lessons from measuring

- **Vary the keys.** Rebuilding a map from the same 12 or 1500 keys lets the branch predictor learn the whole build. HC "built tiny maps at 0.7x" that way;
  with different keys each time it was 1.1-1.3x.
- **Pollute every code path.** A prototype whose small-map path had only seen `Integer` keys looked 1.5x faster than the same code in the full map.
- **The JIT's 325-byte limit** for inlining hot methods matters: `putVal` must stay below it.
- **Let maps live.** A benchmark that throws every map away never shows what HashMap's nodes cost the garbage collector.

## Costs that remain

- Two reference stores per insertion into arrays, each with a garbage collector barrier; HashMap stores one, the rest goes into a new node, which needs none.
- G1 treats arrays larger than half a region specially ("humongous"). Our `Object[]` reaches that size at about 40% of the entries at which HashMap's table does.
  Building or copying many short-lived maps in that window is slower.
- A map created with a large capacity and left almost empty needs up to 4x the memory of HashMap (12-15 instead of 4 bytes per bucket).

## Races

HashMap is not thread-safe, but programs with a race usually get away with a stale result. Two arrays could give an `ArrayIndexOutOfBoundsException` if a reader combined a new
`meta` with old `cells`. So writers store `cells` first and readers load `meta` first; on x86 a reader then never sees a `cells` array that is too short.
This is a courtesy, not a guarantee.

## Known differences from java.util.HashMap (all outside its specification)

Everything else is checked by `bench/contract.sh` (1.1 million scenarios, with `java.util.HashMap` as the reference) and `bench/fuzz.sh`.

- `Map.Entry` objects are created on demand: two iterations give different objects for the same mapping. They are live and write through, even after the bucket became a tree, where HashMap's go stale.
- An `Entry` whose mapping was removed keeps the value it last *read*. If the same key object is put again, it reconnects.
- A traversal during which the map is changed ends with the same `ConcurrentModificationException`, but the number of mappings visited before that may differ if the change removed several mappings of
  the current bucket or turned it into a tree. What a spliterator does after it has thrown that exception may differ.
- `Iterator.remove` does not search for the mapping, so it does not call `equals`.
- If a function passed to `compute` etc. makes the table grow by calling another compute method on the same map, HashMap can lose the new mapping. This map keeps it.
- Iteration order differs beyond 2^29 buckets, and in tree bins of keys that are not `Comparable` but have equal hashes (HashMap's order is random there too).

## LinkedHashMap

It gets its own copy of the current node table (Lea's suggestion of 2009), see `jdkpatch/`. Its speed stays as it is.
