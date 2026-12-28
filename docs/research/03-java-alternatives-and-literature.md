# 03. Java hash map alternatives and literature

Date: 2026-12-28. No benchmarks were run for this note.

Marks: **[read]** = I read the relevant part of the source or file. **[snippet]** = web search summary only; check before relying on it.
Only `raw.githubusercontent.com` was readable directly (arxiv.org and bluuewhale.github.io were blocked), so most papers are [snippet].
"(memory)" = from memory, unverified. "Deduction" = my reasoning, not a cited fact.

Short links used below:
- `GH:` = https://raw.githubusercontent.com/
- JDK = GH:openjdk/jdk/master/src/java.base/share/classes/java/util/

## 1. What matters most for a new design

1. **Dense entries + `int[]` index is well-trodden.** .NET, CPython, Ruby, V8, Guava, GraalVM and Kotlin all ship a form of it. It is not new. In Java it is used for memory and iteration, and no source I found shows it beating `HashMap` on lookups of object keys.
2. **Hash bits in links/slots has direct prior art:** Guava (in `next` words), Lucene (in index slots), older Rust indexmap and ankerl (in slots).
3. **Adaptive hashing ships in .NET and SBCL.** Java's limit: a new multiplier cannot separate keys with equal `hashCode()`, so a tree (or similar) fallback is still needed (deduction).
4. **Flat open addressing over references has not clearly beaten `HashMap`** in OpenJDK's own experiments (§4).

## 2. Dense entry arrays + index: prior art

| Implementation | Layout | Collisions / hash | Notes |
|---|---|---|---|
| Guava `CompactHashMap` [read] GH:google/guava/master/guava/src/com/google/common/collect/CompactHashMap.java | index `byte[]`/`short[]`/`int[]`; `int[] entries`; interleaved `Object[] keysAndValues` | chaining through `entries`; LF up to 1.0 | §3 |
| .NET `Dictionary` [read] GH:dotnet/runtime/main/src/libraries/System.Private.CoreLib/src/System/Collections/Generic/Dictionary.cs | `int[] buckets` (1-based) + struct array `{hashCode,next,key,value}`; free list for removals | chaining | Java has no struct arrays today, so this needs parallel arrays (deduction) |
| CPython `dict` [read] GH:python/cpython/main/Objects/dictobject.c | index of 1/2/4/8-byte ints + entry array | open addressing, `perturb` probe; usable fraction 2/3 | ordered |
| Ruby `st.c` [read] GH:ruby/ruby/master/st.c | `bins` + `entries` | open addressing; no bins for tiny tables | adopted to cut pointer chasing |
| V8 `OrderedHashMap` [read] GH:v8/v8/main/src/objects/ordered-hash-table.h | one array: bucket heads, then entries with chain index | chaining | ordered |
| GraalVM `EconomicMap` [read] GH:oracle/graal/master/sdk/src/org.graalvm.collections/src/org/graalvm/collections/EconomicMapImpl.java | interleaved `Object[]`; `byte[]` index with 1-4 byte slots | no index at ≤4 entries (8 for identity); `CollisionLink` chains | built for memory, insertion-ordered |
| Kotlin `MapBuilder` [read] GH:JetBrains/kotlin/master/libraries/stdlib/jvm/src/kotlin/collections/builders/MapBuilder.kt | key array, value array, `int[]` index | linear probing with max probe distance; Fibonacci hashing (`* 0x9E3779B9 >>> shift`) | has `modCount`/CME |
| Lucene `BytesRefHash` [read] GH:apache/lucene/main/lucene/core/src/java/org/apache/lucene/util/BytesRefHash.java | `int[] ids`: **low bits = entry id, high bits = hash bits** | linear probing | byte-string keys only, not a `Map` |
| Trino `FlatHash` [read] GH:trinodb/trino/master/core/trino-main/src/main/java/io/trino/operator/FlatHash.java | `byte[] control` + `int[] groupIdsByHash` + records | 8-byte SWAR groups; LF 15/16 | append-only-style query operator |
| Rust indexmap [snippet] https://docs.rs/crate/indexmap/latest | SwissTable of indices + `Vec` of entries with stored hash | | an early version packed half the hash with the index, using Robin Hood |
| ankerl `unordered_dense` [read] GH:martinus/unordered_dense/main/doc/design.md | value vector + 88-byte groups (16 fingerprints, 8 overflow counters, 16 indices) | quadratic over groups; no tombstones | v4.5 slot = `{distance:24, fingerprint:8, index:32}` [read] GH:martinus/unordered_dense/v4.5.0/include/ankerl/unordered_dense.h |

Also: F14VectorMap uses the same idea; Meta reports it slower for simple keys and small/medium tables, faster for complex keys and large tables [read] GH:facebook/folly/main/folly/container/F14.md.

**Costs reported by ankerl** (C++, author's own numbers) [read] GH:martinus/unordered_dense/main/README.md: much faster iteration; one more dependent load per lookup than a flat map; erase needs two lookups (swap-with-last).

**Lessons from ankerl's experiment log** (worth grepping before trying an idea) [read] GH:martinus/unordered_dense/main/notes/index-design.md:
- A second fingerprint in the index word lost (lookups about 0.91-0.93x) because the group filter had already filtered. "A filter only pays where nothing cheaper has filtered first."
- 16-bit indices for small maps gave nothing: the index already fit in L2.
- Explicit prefetch of the value in `find` did not help on the old Robin Hood index; out-of-order execution already hid it.
- Faster hashes that lost in the map: what counts is hash latency, not throughput.

## 3. Guava `CompactHashMap` in detail

All [read]: the file above and GH:google/guava/master/guava/src/com/google/common/collect/CompactHashing.java

- **Packing.** With `mask = tableSize-1`: `entries[i] = (hash & ~mask) | (next & mask)`. `next` and table slots hold entry index + 1; 0 means none.
- **Lookup.** Compare the hash prefix first; touch the key only on a prefix match.
- **Resize.** The full hash is rebuilt as `prefix | oldBucket`, so no `hashCode()` call and no key access.
- **Tag width shrinks** as the table grows: `32 - log2(tableSize)` bits (deduction).
- **Index width** is `byte[]` up to 256 buckets, then `short[]`, then `int[]`. Type is tested at runtime with `instanceof`.
- **Flood defence.** If an insert finds a chain of 9 or more, the whole map converts to `LinkedHashMap` (LF 1.0) and delegates from then on. The threshold targets a false-positive rate of 0.001. Guava reuses the JDK's tree bins instead of writing its own.
- **Removal** moves the last entry into the hole, then walks that key's chain to repoint it.
- **CME:** mod count sits in the high bits of a `metadata` int, not volatile.
- **Contract differences from `HashMap`:** insertion order until the first removal; `Entry` is an index-tracking view, so `getValue()` after removal returns null and `setValue()` after removal calls `put` (re-inserts).
- **Why not a general replacement:** the Javadoc says it "reduces object allocation and memory consumption at the price of moderately increased constant factors of CPU" and to use it only to prioritise memory. The class is package-private.

## 4. Other Java maps

| Map | Layout / collisions | Mixing, LF | Differences from `HashMap` |
|---|---|---|---|
| fastutil `Object2ObjectOpenHashMap` [read] GH:vigna/fastutil/master/drv/OpenHashMap.drv | parallel key/value arrays; linear probing; backward-shift delete; null key in an extra slot | `x*PHI ^ (h>>>16)` [read] GH:vigna/fastutil/master/src/it/unimi/dsi/fastutil/HashCommon.java ; LF .75 | no CME in template; iterator keeps a `wrapped` list so removal does not skip or repeat; no tree fallback |
| Eclipse `UnifiedMap` [read] GH:eclipse/eclipse-collections/master/eclipse-collections/src/main/java/org/eclipse/collections/impl/map/mutable/UnifiedMap.java | interleaved k/v array; on collision the slot holds a `CHAINED_KEY` marker and a side `Object[]` chain | shift-xor; LF .75 | no CME; linear chains, no tree |
| Agrona `Object2ObjectHashMap` [read] GH:real-logic/agrona/master/agrona/src/main/java/org/agrona/collections/Object2ObjectHashMap.java | interleaved; linear probing; backward shift | LF .65 | null values rejected; optional reused iterators/entries; no CME |
| HPPC `ObjectObjectHashMap` [read] GH:carrotsearch/hppc/main/hppc/src/main/templates/com/carrotsearch/hppc/KTypeVTypeHashMap.java | open addressing (linear per Javadoc [snippet] https://carrotsearch.github.io/hppc/releases/0.7.0/api/com/carrotsearch/hppc/ObjectObjectHashMap.html ) | LF .75 (memory) | not a `java.util.Map` (memory); iteration order reseeded per iteration; no CME |
| Koloboke [read README] GH:leventov/Koloboke/master/README.md | open addressing (memory) | | claims fail-fast and optional null keys |
| Trove `THashMap` [snippet] https://trove4j.sourceforge.net/html/overview.html | open addressing, prime sizes; double hashing and LF .5 (memory) | | |
| `IdentityHashMap` [read] JDK `IdentityHashMap.java` | interleaved; linear probing | `identityHashCode`, `(h<<1)-(h<<8)` | reference equality; has CME |
| `Map.of` `MapN` [read] JDK `ImmutableCollections.java` | interleaved; linear probing; table twice the need | per-JVM `SALT` varies iteration | immutable; no nulls |
| Android `ArrayMap` [read] GH:aosp-mirror/platform_frameworks_base/master/core/java/android/util/ArrayMap.java | sorted `int[]` hashes + binary search + interleaved array | | for small maps; docs say generally slower than `HashMap`; shrinks on remove |
| Scala `mutable.HashMap` [read] GH:scala/scala/2.13.x/src/library/scala/collection/mutable/HashMap.scala | chaining, chains sorted by hash | `h ^ h>>>16`; LF .75 | Scala API; sorted chains let misses stop early |
| HashSmith `SwissMap` [read] GH:bluuewhale/hash-smith/main/src/main/java/io/github/bluuewhale/hashsmith/SwissMap.java | SwissTable in pure Java: 7-bit control bytes, SWAR; tombstones | Guava-style `smearedHash`; LF .875 | null keys throw; no `modCount`, so no CME |
| HashSmith `SwissSimdMap` [read] GH:bluuewhale/hash-smith/main/docs/SwissSimdMap.md | Vector API, 16-slot groups, quadratic | LF 7/8 | null keys throw; needs incubator module |

None of the Java open-addressing maps above has a HashDoS defence comparable to tree bins (deduction from the sources read).

### Published numbers versus `HashMap`

- HashSmith: up to 53% less retained heap (maps). Speed only as graphs, Temurin 21, Apple Silicon; README says performance depends on workload [read] GH:bluuewhale/hash-smith/main/README.md. Its default is SWAR because SIMD measured slower for the author (same file).
- Costa et al., ICPE 2017: alternatives cut memory 60-88% and some operations run 1.5-50x faster [snippet] https://bibsonomy.org/bibtex/2b41a078eda7211c5a0225eb1c7cbfeb0/gron . Caveats: old JDK, includes primitive specialisations, "some operations".
- Primitive `Long2Long` maps several times faster than boxed `HashMap` [snippet] https://groups.google.com/g/fastutil/c/ApPVSdNU5nk . Not an object-to-object result.
- **OpenJDK Valhalla prototype (Kuksenko):** reference open addressing about 2x slower than reference chaining when dense, 1.5x when sparse; 1.5-2x more instructions on get; inline types helped but did not close the gap [snippet] https://cr.openjdk.org/~skuksenko/valhalla/hashmaps/hash.html . Old prototype, linear probing only.
- Doug Lea, 2009: open addressing had not enough advantages to replace `HashMap`; low-entropy low bits are too common in Java to ignore [snippet] https://mail.openjdk.org/pipermail/core-libs-dev/2009-June/001961.html (thread).
- **Vector API:** SWAR beat it on ARM and x86 for one author [snippet] https://bluuewhale.github.io/posts/further-optimizing-my-java-swiss-table ; still incubating [read] HashSmith README.

## 5. Literature: idea by idea

Each entry: benefit / cost / in a standard library? / why not.

**Linear probing.** Benefit: one cache-line neighbourhood. Cost: clustering; unsuccessful search grows as 1/(1-α)² [snippet] https://en.wikipedia.org/wiki/Linear_probing (Knuth; ½(1+1/(1-α)²) miss, ½(1+1/(1-α)) hit (memory)). Used: `IdentityHashMap`, `MapN` [read]. Not in `HashMap`: needs good hashes and low LF; in Java every probe that compares keys dereferences a pointer unless tags are stored (deduction).

**Seven-dimensional analysis** (Richter, Alvarez, Dittrich, VLDB 2015). Compares chaining, linear, quadratic, Robin Hood, cuckoo with four hash functions over load factor, size, read/write and hit/miss ratios; argues no single winner [snippet] https://core.ac.uk/download/249324877.pdf . Integer keys only, so object `equals` costs are missing. I did not retrieve its decision guide.

**Robin Hood** (Celis). Benefit: low probe-length variance, early exit on miss [snippet] https://arxiv.org/pdf/1809.04339 . Cost: moves entries on insert; unpredictable branches (ankerl measured this [read] notes above). Used: older Rust std (memory). Libraries since moved to SIMD groups.

**Hopscotch.** Item stays within H slots of home; works at high LF; resize when a neighbourhood fills [snippet] https://en.wikipedia.org/wiki/Hopscotch_hashing . Not in a major standard library (memory). With many equal hashes a neighbourhood cannot be fixed by resizing (deduction), which rules it out for `HashMap`'s contract without a fallback.

**Cuckoo.** At most two lookups, independent so they can overlap [snippet] https://www.cs.princeton.edu/courses/archive/fall09/cos521/Handouts/cuckoo.pdf . Cost: insert displacement, two hash functions, low LF unless bucketed (memory). Not in standard libraries (memory). Java has only one `hashCode()`, so more than two equal-hash keys break two-choice (deduction).

**SwissTable / F14 (tagged groups).** Benefit: filter many slots at once, LF 7/8 (F14 12/14). Shipped: Abseil, Rust std (about 2x over the old one, 1 byte overhead) [read] GH:rust-lang/hashbrown/master/README.md ; Go 1.24 [snippet] https://go.dev/blog/swisstable ; F14 [read]. Why not Java: no stable SIMD; flat key/value arrays still hold references; contract needs nulls, CME, tree-like DoS safety.

**Graveyard hashing / tombstones** (Bender, Kuszmaul, Kuszmaul 2021). Tombstones and deliberate gaps remove primary clustering; O(x) at LF 1-1/x [snippet] https://arxiv.org/abs/2107.01250 . Cost: periodic rebuilds. Not in a standard library (memory); theory-led.

**Elastic / funnel hashing** (Farach-Colton, Krapivin, Kuszmaul 2025). Better probe bounds without moving entries, at very high load [snippet] https://arxiv.org/abs/2501.02305 . Not standard: helps near-full tables; multi-level layout costs locality (deduction). I found no measured win over SwissTable.

**Multiply-shift universal hashing** (Dietzfelbinger). `(a*x) >>> (32-k)` with random odd `a`; very cheap, with collision guarantees [snippet] https://arxiv.org/abs/1504.06804 . **Fibonacci hashing** is the fixed-constant case [snippet] https://probablydance.com/2018/06/16/fibonacci-hashing-the-optimization-that-the-world-forgot-or-a-better-alternative-to-integer-modulo/ ; shipped in Kotlin's builder [read] and fastutil's mix [read]. `HashMap` uses `h ^ (h>>>16)` [read] JDK `HashMap.java`, which keeps small sequential ints in adjacent buckets (deduction). Changing it changes iteration order, which code relies on even though unspecified; JDK 8 release notes warned about such a change [snippet] https://docs.oracle.com/javase/8/docs/technotes/guides/collections/changes8.html .

**Tabulation hashing.** Strong guarantees for linear probing and cuckoo [snippet] https://arxiv.org/abs/1504.06804 . Cost: four table lookups and about 4 KB of tables (memory). Not used in general libraries (memory).

**Adaptive hashing.**
- SBCL: start with a cheap weak hash, count collisions / max chain length against what a random hash would give, then switch and rehash [read] GH:sbcl/sbcl/master/src/code/target-hash-table.lisp ; paper (Melis) [snippet] https://arxiv.org/abs/2602.05925 .
- .NET: string keys start with non-randomised hashing; after more than 100 collisions in one insert it switches to randomised and rehashes [read] `Dictionary.cs` above and GH:dotnet/runtime/main/src/libraries/Common/src/System/Collections/HashHelpers.cs . Value types never rehash.
- Java: both of those can change the key hash itself. A map cannot change `key.hashCode()` (deduction). JDK 7's alternative String hashing did, and was removed in JDK 8 in favour of tree bins [snippet] https://openjdk.org/jeps/180 .
- Tried an adaptive *multiplier* on a Java map? Nothing found (not searched exhaustively).

**Tree fallback.**
- JEP 180 [snippet] https://openjdk.org/jeps/180 ; details [read] JDK `HashMap.java`: treeify at 8 (table ≥64), untreeify at 6; order by hash, then `compareTo` if the class is `Comparable`; otherwise about 2x waste in time and space; TreeNodes about twice the size; under random hashes a chain of 8 has probability about 6e-8.
- Elsewhere: Guava delegates to `LinkedHashMap` (§3). I found no tree bins outside the JVM.
- Why others skip it: they own the hash and seed it instead: Go per-map seed [read] GH:golang/go/master/src/internal/runtime/maps/map.go ; Abseil per-table seed [read] GH:abseil/abseil-cpp/master/absl/container/internal/raw_hash_set.h .

**HashDoS.** Crosby and Wallach 2003 [snippet] https://www.usenix.org/legacy/events/sec03/tech/full_papers/crosby/crosby_html/index.html ; Klink and Wälde, 28C3 2011, web platforms including Java [snippet] https://www.aumasson.jp/siphash/siphashdos_appsec12_slides.pdf . `String.hashCode()` is public and deterministic (memory), so tree bins are a safety property a replacement must not lose.

**Batching, prefetch, memory-level parallelism.** Group prefetching and AMAC overlap misses of independent lookups, up to 2.3x in the AMAC paper [snippet] https://infoscience.epfl.ch/record/220654 ; https://www.pdl.cmu.edu/ftp/Database/icde04.pdf . Not standard: `Map.get` takes one key, and Java has no prefetch API (memory). Possible only inside bulk paths (resize, `putAll`). Callers' independent `get`s already overlap when the lookup has no data dependence between iterations (deduction). For one lookup, the lever is fewer dependent loads.

**Real Java map sizes.** Evidence is thin. One SAP heap dump: over 25,000 of about 38,000 HashMaps empty [snippet] https://blogs.sap.com/2007/08/02/memory-for-nothing/ . JXRay treats empty, 1-element and 2-4-element collections as common waste [snippet] https://www.slideshare.net/MikhailMishaDmitriev/java-memory-analysis-problems-and-solutions . CPython notes say common dicts hold 1-16 items (not Java) [read] GH:python/cpython/main/Objects/dictnotes.txt . MapReplay (2026) traces real `HashMap` use from DaCapo and Renaissance into benchmarks and is worth using [snippet] https://arxiv.org/abs/2603.14019 .
So a new design must not be worse for empty and tiny maps.

**Learned and perfect hashing.** Learned functions reduce collisions only for some distributions [snippet] https://www.vldb.org/pvldb/vol16/p532-sabek.pdf . Perfect hashing needs the key set up front [snippet] https://news.mit.edu/index%2ephp/2023/new-method-hash-function-online-databases-0313 . Neither fits a mutable general map that sees only `hashCode()` (deduction).

## 6. Contract traps for a dense design

Deductions unless marked; verify against the JDK with tests.

- `HashMap`'s `Entry` is the node itself [read]: after removal it keeps its key and value, and a held Entry stays linked to the live mapping across resizes. A dense design must allocate Entry objects that behave the same, or keep nodes.
- Removing a key does not reorder the others in `HashMap`. Swap-with-last does. Tombstones keep order but need compaction.
- `LinkedHashMap` (and so `LinkedHashSet`) extends `HashMap` and uses its node hooks [read] `HashMap.java`; `HashSet` wraps it. Replacing the internals means handling these.
- Null key and values, fail-fast iteration, CME from `compute*` when the function modifies the map, serialization format (capacity, load factor), `clone`.
- Iteration order is unspecified but observable.

## Could not verify

- Any page on arxiv.org, openjdk.org, cr.openjdk.org or blog hosts directly; all [snippet] numbers.
- HashSmith blog benchmark tables against `HashMap`, and its Part 3 (2026) claims.
- Richter et al.'s recommendations.
- Trove's probing and default load factor; Koloboke's layout; HPPC's default load factor.
- Why Guava keeps `CompactHashMap` non-public beyond the Javadoc; no design discussion found.
- Any 2024-26 OpenJDK proposal to replace `HashMap`'s layout. None surfaced in one search; that is not proof none exists.
- A solid size distribution for HashMaps in production Java heaps.
- `SimpleArrayMap` (assumed to match `ArrayMap`, memory) was not read.
