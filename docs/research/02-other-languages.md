# Default hash maps in other languages: what they do and why

Researched 2026-12-28. **[read]** = I opened the file or page. **[snippet]** = seen only as a web-search result.
Source links point at the default branch (not pinned), so constants can drift.
Claims marked *(from memory, unverified)* or *(my inference)* are not backed by a source.

## Comparison table

Sources for each row are in its section below.

| Map | Collisions | Layout | Max load | Deletion | Resize | Iteration order |
|---|---|---|---|---|---|---|
| Abseil `flat_hash_map` | open, quadratic over groups of control bytes | 1 control byte/slot + inline slots | 113/128 (1.0 for tiny) | tombstone, or empty if provably safe | whole table; 2x below 511, ~1.25x above | per-table seed scrambles it |
| Rust std / hashbrown | SwissTable | same idea | 7/8 (n-1 if <8 buckets) | tombstone, rehash in place | whole table | random per map |
| Go 1.24+ | Swiss, 8-slot groups | groups + directory of tables | 7/8 | tombstone only if group full | per table (≤1024 slots), split | deliberately randomised |
| Go ≤1.23 | chaining of 8-slot buckets | bucket = 8 hash bytes, keys, values, overflow ptr | 6.5/8 per bucket | mark empty | incremental evacuation | randomised |
| CPython 3.6+ / PyPy | open addressing (CPython: perturbed probe) | sparse int index + dense entry array | 2/3 | dummy marker | rebuild | insertion (guaranteed in Python) |
| .NET `Dictionary` | chaining by int index | `int[] buckets` + `Entry[]` with `next` | 1.0 | free list | prime ≥ 2x | array order (unspecified) |
| Ruby `st.c` | open addressing on index bins | bins + dense entries | bins ≥ 2x entries | markers | rebuild/compact | insertion |
| V8 `OrderedHashTable` (JS Map) | chaining by index | one array: bucket heads + entries | 2 per bucket | hole, compaction | new table; old one forwards iterators | insertion |
| Swift `Dictionary` | linear probing | occupancy bitset + key/value arrays | 3/4 | backward shift | 2^k scale | seeded |
| C++ `std::unordered_map` | chaining (forced by the standard) | node per element | 1.0 | unlink node | whole table, nodes stay | unspecified |
| Boost `unordered_flat_map` | groups of 15, quadratic | 16-byte metadata/group + inline | 0.875 | no tombstones; overflow bits | whole table | unspecified |
| Folly F14 | chunks of 14, double hashing | tags + slots per chunk | 12/14 | overflow counters | whole table | randomised in debug builds |
| Lua table | chained scatter (Brent) + array part | one node array | 1.0 | stays until rehash | 2^k | unspecified |
| PHP 7 array | chaining by index | index + dense `Bucket[]`; "packed" mode | 1.0 | `IS_UNDEF` tombstone | compact or double | insertion |

## Abseil SwissTable

- Layout and algorithm: the hash is split into H1 (start position) and H2 (7-bit tag). A control byte per slot holds empty, deleted, or H2; a whole group of bytes is compared at once. With H2 false positives at k/128 and measured k < 32, under 1/8 wasted `==` calls per find. [read] <https://github.com/abseil/abseil-cpp/blob/master/absl/container/internal/raw_hash_set.h>
- Load factor is 113/128 for large tables; tables with capacity below half a group may fill completely. Growth is 2x+1 below capacity 511, about 1.25x above, "to save backing-array memory". [read] same file
- Deletion: a tombstone, unless the slot's group provably was never full. [read] same file
- Small tables: capacity ≤1 is stored inline in the map object and is never hashed. [read] same file
- Iteration: an 8-bit per-table seed is XORed into H1 to randomise order without rehashing keys. [read] same file
- Hash: `absl::Hash` seeds from the address of a static (ASLR-based), and the framework exists partly so the algorithm can be changed against hash flooding. [read] <https://github.com/abseil/abseil-cpp/blob/master/absl/hash/internal/hash.h>, <https://github.com/abseil/abseil.github.io/blob/master/_posts/2018-09-27-swisstables.md>
- `flat` (inline values) is the default; `node` variants exist for pointer stability. [read] same blog
- Published gain: the announcement gives no percentage [read, same blog]. Abseil says the rollout "saved a substantial amount of CPU and RAM" [read] <https://abseil.io/fast/97>.

## Rust: std = hashbrown

- A SwissTable port; std adopted it in Rust 1.36 as "faster on average" with lower memory overhead. [read] <https://github.com/rust-lang/blog.rust-lang.org/blob/master/content/Rust-1.36.0.md>
- Claims "around 2x faster" than the old std map, 1 byte of overhead per entry instead of 8 (author's benchmarks). [read] <https://github.com/rust-lang/hashbrown/blob/master/README.md>
- 7/8 load; tables under 8 buckets keep one empty slot. Empty maps allocate nothing. Deleted entries are reclaimed by an in-place rehash. [read] <https://github.com/rust-lang/hashbrown/blob/master/src/raw.rs>, README above
- HashDoS: std keeps SipHash-1-3 with random keys, incremented per map so each map has its own order; this was added after deterministic order enabled a DoS. [read] <https://github.com/rust-lang/rust/blob/master/library/std/src/hash/random.rs>
- The crate alone defaults to foldhash, which it says is **not** as DoS-resistant. [read] README above; <https://github.com/orlp/foldhash/blob/master/README.md>
- Reported difference: inserts about 3x slower in std than in the crate. The answer was that std uses a slower, DoS-resistant default hasher [read] <https://github.com/rust-lang/rust/issues/64214>.

## Go

**Old (≤1.23)** [read] <https://github.com/golang/go/blob/go1.23.0/src/runtime/map.go>
- Buckets of 8 with one "tophash" byte each, then all keys, then all values, plus overflow buckets.
- Grows at average 6.5 per bucket. The source has a table trading overflow % against bytes per entry.
- Growth is incremental (`oldbuckets` evacuated a bit at a time); a "same size grow" compacts after many deletes.

**New (1.24+)** [read] <https://github.com/golang/go/blob/master/src/internal/runtime/maps/map.go>, [table.go](https://github.com/golang/go/blob/master/src/internal/runtime/maps/table.go), [group.go](https://github.com/golang/go/blob/master/src/internal/runtime/maps/group.go)
- Swiss groups of 8 slots with a 64-bit control word, quadratic probing over groups. 7/8 load (the source notes Abseil gets two empties per 16-slot group, Go one per 8, "may want to reevaluate").
- **Non-amd64 matches the control word with plain 64-bit arithmetic (SWAR)**: direct precedent for Java.
- Incremental growth: the map is a directory of independent tables (extendible hashing on upper hash bits); a table is capped at 1024 slots, then splits. So one insert rehashes at most one table. The cap is called "completely made up" and untuned.
- Small maps (never more than 8 entries) are a single group, no directory, no tombstones.
- Deletion: tombstone only if the group is full; tombstones cleared on grow, or pruned when ≥10% of capacity. No in-place cleanup "because it complicates iteration".
- Iteration: the spec allows mutation during iteration (no duplicates, deleted entries never returned). Meeting this across growth is, per the authors, the most complex part.
- Per-map random seed, reset when the map becomes empty.

**Published numbers** [read] <https://github.com/golang/website/blob/master/_content/blog/swisstable.md>: microbenchmarks up to 60% faster; full applications about 1.5% geomean CPU; "some edge cases do regress".
**Reported regressions**: slower lookups on very large, cold maps in production [snippet] <https://levelup.gitconnected.com/how-go-1-24-made-maps-slower-75a43b767798>; small maps with non-specialised keys, seen on the development branch before 1.24 [read] <https://github.com/golang/go/issues/70849>; `clear` cost that grows with map capacity, not item count (the report names no Go version) [read] <https://golang.org/issue/70617>. Datadog reported large memory savings on high-traffic maps [read] <https://www.datadoghq.com/blog/engineering/go-swiss-tables>.

## CPython and PyPy compact dict

- Layout: a sparse index array (1/2/4/8-byte ints by table size) plus a dense, append-only entry array (hash, key, value). Iteration walks the dense array. [read] <https://github.com/python/cpython/blob/main/Objects/dictobject.c>
- Load 2/3; minimum 8; grows to `used*3`, so heavy-delete dicts get more headroom. [read] same
- Probe: `j = 5j + 1 + perturb`, perturb fed from the upper hash bits. Int hashes are identity: that is deliberate (contiguous ints never collide), and linear probing would be "deadly" for it, so collision resolution does the mixing. **Directly relevant to `Integer.hashCode`.** [read] same
- Strings use SipHash-1-3 by default where unaligned reads are allowed. [read] <https://github.com/python/cpython/blob/main/Include/pyhash.h>
- Split tables let instances of a class share one key table. [read] <https://github.com/python/cpython/blob/main/Objects/dictnotes.txt>
- Why: Hettinger proposed it in 2012 for 30%–95% smaller tables (depending on fullness) and faster iteration, without changing probe order or collision statistics [read] <https://mail.python.org/pipermail/python-dev/2012-December/123028.html>. PyPy shipped it first [read] <https://pypy.org/posts/2015/01/faster-more-memory-efficient-and-more-4096950404745375390.html>.
- Measured: 3.6 dicts use 20–25% less memory than 3.5. Order was first an implementation detail. [read] <https://github.com/python/cpython/blob/main/Doc/whatsnew/3.6.rst>
- PyPy: same structure, resize counter enforces 2/3, index width varies. [read] <https://github.com/pypy/pypy/blob/main/rpython/rtyper/lltypesystem/rordereddict.py>

## .NET `Dictionary<K,V>`

[read] <https://github.com/dotnet/runtime/blob/main/src/libraries/System.Private.CoreLib/src/System/Collections/Generic/Dictionary.cs>, [HashHelpers.cs](https://github.com/dotnet/runtime/blob/main/src/libraries/Common/src/System/Collections/HashHelpers.cs)

- `int[] _buckets` (1-based index) + `Entry[] _entries` {hashCode, next, key, value}. Chaining without per-node allocation.
- Prime sizes (about 2x per growth), indexed with a precomputed "FastMod" multiply.
- Removed slots form a free list threaded through `next`. `Remove` does not bump `_version`, so removing during enumeration does not invalidate it.
- HashDoS: string keys start with a fast non-randomised comparer; if a chain exceeds 100 collisions the map rehashes with randomised hashing. Value-type keys never do this. The randomised seed is in [Marvin.cs](https://github.com/dotnet/runtime/blob/main/src/libraries/System.Private.CoreLib/src/System/Marvin.cs).
- Inline `Entry` structs are what make this compact. **Java cannot do this** without parallel arrays.

## Ruby `st.c`

- Vladimir Makarov's rewrite (2.4): open addressing over small-int bins pointing into a dense entry array, replacing chaining with a doubly linked order list. Tables with ≤16 entries have no bins and use linear search. Power-of-2 sizes because 64-bit modulo is slow. The header claims >40% average speed-up on hash benchmarks. [read] <https://github.com/ruby/ruby/blob/master/st.c>
- Seeded SipHash for strings. [read] <https://github.com/ruby/ruby/blob/master/random.c>
- Instructive comparison: average speed-up 1.42x for *chaining* with array-stored entries vs 1.45x for open addressing. [read] <https://github.com/vnmakarov/ruby/blob/hash_tables_with_open_addressing/README.md> So most of the win was **data layout, not collision strategy**; reviewers said the same [read] <https://bugs.ruby-lang.org/issues/12142>.
- Shipped in 2.4 [read] <https://github.com/ruby/ruby/blob/v2_4_0/NEWS>.

## V8 (JS `Map`/`Set`)

- Tyler Close / Orendorff "deterministic hash table": bucket heads and entries in one array, chain links are indices, load factor 2. JS requires insertion order. [read] <https://github.com/v8/v8/blob/main/src/objects/ordered-hash-table.h>
- Deleted entries leave holes; compaction when deleted ≥ half of capacity, shrink below 1/4. A replaced table records the removed indices so live iterators can move to the new one. [read] same header and [.cc](https://github.com/v8/v8/blob/main/src/objects/ordered-hash-table.cc)
- A separate `SmallOrderedHashTable` handles small sizes. [read] header
- Hash seed random by default. [read] <https://github.com/v8/v8/blob/main/src/flags/flag-definitions.h>
- The famous ~500% Map/Set gain (SixSpeed) came from **where the key's identity hash is stored**, not the table design. [read] <https://github.com/v8/v8.dev/blob/main/src/blog/hash-code.md> (HotSpot already keeps identity hashes in the header *(from memory, unverified)*.)
- Node.js published a HashDoS advisory in March 2026 [read] <https://nodejs.org/en/blog/vulnerability/march-2026-hashdos>.

## Swift

- Open addressing, linear probing, power-of-2 buckets, separate occupancy bitset, max load 3/4. Deletion moves later cluster members back (no tombstones). [read] <https://github.com/swiftlang/swift/blob/main/stdlib/public/core/HashTable.swift>
- Seed per table, re-chosen on resize, because copying one table into another in hash order with the same seed is quadratic (<https://github.com/apple/swift/issues/45856>). [read] same file. **Any open-addressing Java design must check `putAll` / copy-constructor for this.**

## C++ `std::unordered_map`

- The standard requires buckets, a bounded average per bucket, and that rehashing not invalidate pointers or references to elements. [read] <https://github.com/cplusplus/draft/blob/main/source/containers.tex> Together with the bucket interface and `max_load_factor`, this effectively forces node-based chaining. Boost and Folly say so from the implementer side: [read] <https://github.com/boostorg/unordered/blob/develop/doc/modules/ROOT/pages/structures.adoc>, <https://github.com/facebook/folly/blob/main/folly/container/F14.md>
- libstdc++: load 1.0, identity `std::hash<int>`, linear scan without hashing for ≤20 elements when the hasher is "slow". [read] <https://github.com/gcc-mirror/gcc/blob/master/libstdc%2B%2B-v3/include/bits/hashtable_policy.h>, [functional_hash.h](https://github.com/gcc-mirror/gcc/blob/master/libstdc%2B%2B-v3/include/bits/functional_hash.h)
- **The lesson for Java:** like C++, `HashMap`'s public contract (live entries, iterators) constrains the design; the fast C++ maps got fast by dropping guarantees.

## Boost.Unordered flat_map

[read] <https://github.com/boostorg/unordered/blob/develop/include/boost/unordered/detail/foa/core.hpp>

- Groups of 15 slots + one "overflow byte", 16 bytes of metadata; quadratic probing over groups; load 0.875, fixed.
- No tombstones: a miss stops at the first group whose overflow bit for `h % 8` is clear. Tags then have 254 values (vs 128).
- "Anti-drift": erasing from a possibly-overflowed group lowers the max load, forcing an eventual rehash.
- Post-mixes every hash with a multiply-xor (`mulx`) unless the hasher declares itself avalanching.
- Benchmarks are published only as charts [read] <https://github.com/boostorg/unordered/blob/develop/doc/modules/ROOT/pages/benchmarks.adoc>.

## Folly F14, and Meta vs Google

[read] <https://github.com/facebook/folly/blob/main/folly/container/F14.md>

- 14 one-byte tags + 2 metadata bytes per chunk, double hashing, load 12/14. At max load: expected probe length 1.04 (hit), 1.275 (miss), P99 miss 4.
- Overflow **counters** (decremented on erase) replace tombstones, so steady insert/erase does not degrade.
- Three variants: values inline, via node pointer, or dense vector + 32-bit indices. The vector form is slower for simple keys and small/medium tables, faster for complex keys and large tables.
- Chaining between chunks was tried and rejected.
- Trade-off vs Google (my summary): Abseil = one flat design with 16-slot probing and tombstones; Meta = several storage policies, 14-slot chunks, counters. F14 also optimises empty-map footprint and frees memory on large `clear()`.
- Meta says F14 improved speed and memory; I read no percentages.

## Lua and PHP 7

- Lua: array part (largest n with more than half of 1..n used) + hash part using chained scatter with Brent's variation (a colliding element not in its main position gets moved), good even at 100% load. [read] <https://github.com/lua/lua/blob/master/ltable.c> String hashes are seeded [read] [lstate.c](https://github.com/lua/lua/blob/master/lstate.c), [lauxlib.c](https://github.com/lua/lua/blob/master/lauxlib.c).
- PHP 7: dense `Bucket[]` in insertion order, separate index of chain heads, chain links stored in spare bytes of the value; "packed" arrays skip the index. Arrays went from 144 to 36 bytes per element; a 100k-element test from 13.97 to 4.00 MiB (64-bit). [read] <https://github.com/nikic/nikic.github.com/blob/master/_posts/2014-12-22-PHPs-new-hashtable-implementation.markdown>
- PHP string hash is DJBX33A with no seed visible in the function. [read] <https://github.com/php/php-src/blob/master/Zend/zend_string.h>

## Synthesis: what transfers to a JVM `HashMap` drop-in

Everything here is **my inference** from the sources above. Nothing was benchmarked.

**(a) No inline structs.** An `Object[]` slot is a reference, so "flat" storage does not remove the dereference to the key.
- Transfers well: **tags/hash filtering outside the objects**. A `long[]` control array (8 tags per long) or an `int[]` index holding hash bits lets misses finish without touching any node or key.
- Transfers partly: compact index + dense arrays (CPython, .NET) as parallel `int[] index`, `int[] hash/next`, `Object[] kv`. .NET/PHP/V8 show that chaining by index works as well as open addressing.
- Lost: SwissTable's "one cache line holds the slot" benefit. An open-addressed hit still costs control word → slot → key object.
- Ruby's result warns that layout matters more than probe strategy. HotSpot may already lay chain nodes out near each other, so measure *(from memory, unverified)*.

**(b) SWAR only.** Go does exactly this on non-amd64, so 8-slot groups with 7-bit tags are proven. No `movemask`; use `Long.numberOfTrailingZeros` on the high bits. 16-wide groups are not worth it. SWAR matching can give false positives, which the key comparison absorbs *(from memory, unverified)*.

**(c) Weak 32-bit `hashCode`.**
- Tagged and grouped designs need well-mixed bits: post-mix every hash (Boost `mulx`; a multiply by a golden-ratio constant is the cheap Java form). HashMap's `h ^ (h >>> 16)` is not enough for both a position and a tag *(untested)*.
- Caveat: mixing destroys the locality that identity hashing gives sequential `Integer` keys (CPython keeps it on purpose). Sequential-key benchmarks are where a mixed design is most likely to lose to today's HashMap.
- **Equal hashCodes cannot be fixed by any seed or mixer.** Open addressing then degrades to O(n) per operation. The baseline's tree bins avoid that for `Comparable` keys *(from memory)*, so a replacement needs an equivalent overflow path. .NET-style "rehash with a random seed" only works for types whose hash you compute yourself.

**(d) Contract: iterator.remove, null keys, live `Map.Entry`.**
- Live entries are the biggest constraint. With `Node` objects stored in the table, entry identity and write-through are free. Flat key/value arrays need wrapper entries that survive resize and removal; that is complex, so keep nodes (the `node_hash_map` / F14Node shape) or prove otherwise.
- **Backward shift (Swift) and Robin Hood moves are dangerous with `iterator.remove`**: elements can wrap around and be seen twice or skipped. Prefer tombstones or overflow counters (Go, F14, Boost).
- Overflow counters/bits also avoid tombstone build-up, but a counter per group needs its own byte.
- Null key: give it a sentinel or a dedicated field; do not overload "empty" *(design note)*.

**Other ideas worth testing**
- Small maps: one group or linear scan, no index (Ruby ≤16, Go ≤8, Abseil ≤1, libstdc++ ≤20). Lazy allocation of empty maps (Rust).
- Iteration over dense arrays (CPython/PHP/V8) is much cache-friendlier, but changes iteration order from today's HashMap. The javadoc promises no order, yet real code may depend on it *(from memory)*.
- Incremental growth (Go's directory) bounds worst-case latency but adds an indirection to every lookup; a throughput-oriented library probably should not.
- Copy/`putAll` from another map in hash order can go quadratic in open addressing (Swift, per-table seed).
- Expect modest application-level gains: Go's up-to-60% microbenchmarks became about 1.5% whole-program.

## Could not verify

- WebFetch could not reach go.dev, mail.python.org, docs.python.org, pypy.org or abseil.io (not allowed by the session's network settings). Where possible I read the same content from GitHub.
- No numeric Google-fleet CPU/RAM figure for SwissTable; the CppCon 2017 talk was not viewed.
- F14 production or benchmark percentages (the Meta blog was not read).
- Boost flat_map speed-up figures (charts only).
- Go issue 70835, often cited for large-map slowdown (not opened).
- Swift: any published before/after numbers.
- .NET: how integer keys behave under attack; .NET-published benchmark numbers.
- Which hash Go uses per architecture (commonly said to be AES-based *(from memory, unverified)*).
- PHP's HashDoS mitigation (commonly said to be `max_input_vars` *(from memory, unverified)*).
