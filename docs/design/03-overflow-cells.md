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
| Hash and link in 32 bits | The low bits of the hash equal the bucket number, so the link is stored there | With 64 bits per cell the map needed 1.25x HashMap's memory right after a resize, now 0.94x (1.15x with compact object headers) | Lea's 2009 sketches packed links with hash bits; Guava's CompactHashMap does too |
| Small maps | Packed cells, 4-bit bucket index | Half of HashMap's memory at 12 entries; growing is an array copy, not a rehash. 4, then 13 cells | Python's compact dict (proposed 2012, CPython 3.6) is the same idea with an index of bytes |
| Resize | From 16,384 buckets on: copy blocks of cells to both possible places (b and b + old size) and clear the wrong ones. Copying a block needs one garbage collector barrier, moving a mapping needs two. Smaller tables: one pass that collects "occupied" bits for 64 cells without branches, then moves the first mappings, then the others | Which cells are occupied is a coin toss that costs a branch misprediction each | Bit masks: Swiss tables (Abseil, Go 1.24, hashbrown). For resizing and iteration of chained tables: not found |
| Iteration | Large tables: the same bit masks. Small tables: read bucket after bucket from the 64-bit index | Same reason; `results/final-previous-version.md`, `results/records.md` | |
| Copying a map | Clone the two arrays if every key still has the stored hash. A small table whose copy needs another capacity (usual: `new HashMap<>(m)` picks the smallest) is rebuilt in one pass, with index and links in two local variables | `hashCode` is still called once for every key, so maps with modified keys are repaired as before | |
| Maps with only `Integer` keys | A lookup with an `Integer` is decided by the hash; the key object is not loaded | HashMap's hash of an `Integer` is one-to-one, and the key object is the most expensive access of a hit: 0.44x instead of 1.18x at 1M entries. Costs a type check per insertion (builds of small maps 1.05x) | The flag: CPython (dicts with only strings), PyPy (strategies). Not found: a per-map flag that makes the key's load unnecessary (research 05) |
| Where that flag is | The sign of `loadFactor` | A field of its own costs 8 bytes per map without compact object headers. A boolean would be cleaner once these are the default | |
| Removal in small maps | Leave a hole, reuse it later | Filling the hole with the last mapping made remove + put 10-20% slower | |
| Load factor above ~1.8, more than 2^29 buckets | Buckets without a cell become lists of nodes | Lea 2009: existing programs must keep working | |

## Lessons from measuring

- **Vary the keys.** Rebuilding a map from the same 12 or 1500 keys lets the branch predictor learn the whole build. HC "built tiny maps at 0.7x" that way;
  with different keys each time it was 1.1-1.3x.
- **Also measure HashMap at its best.** Different keys every time are HashMap's worst case, because they mislead the branch predictor. Many programs have small maps that all have the same few keys (parsed records,
  attributes). Then only the number of instructions counts, and ours has more: `bench.RecordBench` found lookups at 2.0x and iteration at 2.5x that no other benchmark had shown (`results/records.md`).
- **What is inlined depends on the mix of maps in the program.** A method for small tables only, called from a method for all tables, is "too big" to inline in a program that uses large maps more often. So the
  search for the hash handles both kinds of table: lookups in small maps went from 2.0x to 1.3x. The same idea for `put` did not help.
- **Pollute every code path.** A prototype whose small-map path had only seen `Integer` keys looked 1.5x faster than the same code in the full map.
- **The JIT's 325-byte limit** for inlining hot methods matters: `putVal` must stay below it.
- **Create keys where programs create them: just before the insertion.** Then HashMap's node lies next to its key (same page in 99% of the cases), also after the collector has moved both.
  Benchmarks that create all keys first take that advantage away from HashMap; ours did, and had promised too much for hits (`results/lookups.md`).
- **Look up as many different keys as the map has**, otherwise a "large" map is a small one in the cache. And measure lookups that depend on each other as well as independent ones.
- **35 bytes** is the other JIT limit: helper methods up to that size are always inlined. One with 39 bytes cost 11% of a lookup.
- **`equals` in a loop** makes the compiler keep all variables on the stack. So `find` first looks for the hash, in a loop over numbers only, and then compares the key once.
- **A real call on the usual path costs more than the call.** If a program looks up many keys in one map, the compiler loads HashMap's table once, before the loop. Any call that is not inlined, even if it is rarely
  executed, prevents that. `find` now contains only one, for different keys with the same hash. No benchmark had shown this, because all of them used many maps in turn.
- **Run real programs early.** Renaissance's `scrabble` and `mnemonics` found four weaknesses that none of our own benchmarks had shown: `forEach` through a method too long to inline, lookups in a
  loop, sizes just after a doubling (26 entries; we had measured 24 and 100), and the memory of the first small table.
- **Builds need total time**, not medians of short iterations: collections come every few seconds (`results/builds.md`).
- **Let maps live.** A benchmark that throws every map away never shows what HashMap's nodes cost the garbage collector.

## Costs that remain

- Two reference stores per insertion into arrays, each with a garbage collector barrier; HashMap stores one, the rest goes into a new node, which needs none.
- G1 treats arrays larger than half a region specially ("humongous"). Our `Object[]` reaches that size at about 40% of the entries at which HashMap's table does.
  With G1 of JDK 25, building many maps from that size on is mostly slower (0.9x-2.2x), with JDK 27 not any more (0.75x-1.07x): `results/builds.md`.
- Three places in memory per hit (metadata, cells, key) against HashMap's two (table; node with key), although only two of them one after the other. Independent lookups in a tight loop, which the CPU
  overlaps, therefore gain nothing for keys other than `Integer`.
- A map created with a large capacity and left almost empty needs up to 4x the memory of HashMap (12-15 instead of 4 bytes per bucket).

## Races

HashMap is not thread-safe, but programs with a race usually get away with a stale result. Two arrays could give an `ArrayIndexOutOfBoundsException` if a reader combined a new
`meta` with old `cells`. So writers store `cells` first and readers load `meta` first; on x86 a reader then never sees a `cells` array that is too short.
This is a courtesy, not a guarantee.

One difference remains, and it cannot be avoided without nodes: hash, key and value are read one after the other from arrays that a writer may change in between. If another thread removes a mapping and
puts a new one into the same cell, or makes the table grow, at just that moment, a reader can get the **value of another key**. HashMap's reader holds a node, whose key and hash never change, and gets an old value or none.
Programs that rely on this are wrong already, but this is a new way for them to fail.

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
