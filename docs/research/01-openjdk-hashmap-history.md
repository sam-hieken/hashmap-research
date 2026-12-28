# Why OpenJDK's HashMap looks like this, and what was tried instead

## How to read the sources

- **[read]**: I opened the file (all are raw.githubusercontent.com source files, or the local JDK 25 copy).
- **[snippet]**: I only saw a web-search result. The search tool rewrites snippets, so quoted words from them may not be exact. Re-check before relying on one.
- openjdk.org, mail.openjdk.org, bugs.openjdk.org, cr.openjdk.org and docs.oracle.com are blocked in this session, so **no JEP, mailing-list post or bug report was opened**.

Source shorthand:
- **HM25** = `upstream/src/java.base/share/classes/java/util/HashMap.java` [read]
- **HM6** = https://raw.githubusercontent.com/openjdk/jdk6/master/jdk/src/share/classes/java/util/HashMap.java [read]
- **HM7** = https://raw.githubusercontent.com/openjdk/jdk/jdk7-b147/jdk/src/share/classes/java/util/HashMap.java [read]
- **HM7u6** = https://raw.githubusercontent.com/openjdk/jdk7u/jdk7u6-b24/jdk/src/share/classes/java/util/HashMap.java [read]
- **HM7u40** = https://raw.githubusercontent.com/openjdk/jdk7u/jdk7u40-b43/jdk/src/share/classes/java/util/HashMap.java [read]
- **HM8** = https://raw.githubusercontent.com/openjdk/jdk8u/master/jdk/src/share/classes/java/util/HashMap.java [read] (latest 8u, not 8 GA)

## 1. Evolution

| Version | Design | Stated reason |
|---|---|---|
| 1.2 | Chaining. Modulo indexing (from memory, unverified) | not found |
| 1.4 | Power-of-two table, mask `h & (length-1)`, supplemental hash | Speed of masking over remainder [snippet](https://www.javaspecialists.eu/archive/Issue054.html). Masking exposed weak hashCodes, so a "defensive" hash was added (Bloch, quoted there) [snippet](https://www.javaspecialists.eu/archive/Issue054-HashMap-Requires-a-Better-hashCode---JDK-1.4-Part-II.html). Poor hashCodes made 1.4.0 much slower than 1.3.1 ([JDK-4669519](https://bugs.java.com/bugdatabase/view_bug.do?bug_id=4669519) [snippet]) |
| 6, 7 | `h ^= (h>>>20)^(h>>>12); h ^ (h>>>7) ^ (h>>>4)`; head insertion; resize reverses chain order (HM6, HM7) | "defends against poor quality hash functions" (HM6) |
| 7u6 | Optional alternative String hashing (murmur3, seeded) | Hash-flooding DoS ([oCERT-2011-003](https://ocert.org/advisories/ocert-2011-003) [snippet]; that 7u6 was the response is my inference) |
| 7u40 (seen in b43) | Table allocated on first insert (`EMPTY_TABLE`) (HM7u40; absent in HM7u6) | Footprint of empty maps [snippet](https://ar.scribd.com/document/312293407/Java-Magazine-MarchApril-2016) |
| 8 | Tree bins ([JEP 180](https://openjdk.org/jeps/180) [snippet]); spread is `h ^ (h>>>16)`; tail insertion; lo/hi split keeps order; alternative hashing removed (HM8) | See below |
| 8 → 25 | Same core design. Changes seen by diffing HM8 and HM25: `tableSizeFor` uses `numberOfLeadingZeros`; `putMapEntries` pre-sizes with `Math.ceil(s/loadFactor)` and resizes repeatedly; `getNode` hashes only if a bucket array exists; faster `toArray`; `newHashMap(int)`; stricter `readObject` | Mostly tidying and small speedups (my reading) |

### Alternative hashing (7u6) and why it was removed

- In the shipped 7u6 code it was **off by default**: `ALTERNATIVE_HASHING_THRESHOLD_DEFAULT = Integer.MAX_VALUE`, enabled with `-Djdk.map.althashing.threshold=n` (HM7u6). An earlier [review thread](https://mail.openjdk.org/pipermail/core-libs-dev/2012-May/010238.html) [snippet] describes always-on behaviour for JDK 8 builds.
- Only Strings got the murmur3 `hash32` (HM7u6). It needed an extra `int hash32` field in every `String` ([String.java 7u6](https://raw.githubusercontent.com/openjdk/jdk7u/jdk7u6-b24/jdk/src/share/classes/java/lang/String.java) [read]). Other keys only had a per-map seed XORed into `hashCode()`, which cannot separate keys whose `hashCode()` values are equal (my inference from the code).
- JDK 8 removed it together with the property ([Java 8 collections notes](https://docs.oracle.com/javase/8/docs/technotes/guides/collections/changes8.html) [snippet]). Tree bins replaced it: they work for any `Comparable` key, and `String.hash32` could go ([JEP 180](https://openjdk.org/jeps/180) [snippet]; [JDK-8010325](https://bugs.openjdk.org:443/browse/JDK-8010325) [snippet]).

## 2. Rationale for each choice

**Chaining.** I found **no statement from any JDK engineer** explaining why `HashMap` is not open-addressed. What the evidence supports:
- The JDK uses linear probing elsewhere. [`IdentityHashMap`](https://raw.githubusercontent.com/openjdk/jdk/master/src/java.base/share/classes/java/util/IdentityHashMap.java) [read]: "For many Java implementations and operation mixes, this class will yield better performance than HashMap, which uses chaining". `Set.of`/`Map.of` also probe linearly, with a table twice the element count ([ImmutableCollections](https://raw.githubusercontent.com/openjdk/jdk/master/src/java.base/share/classes/java/util/ImmutableCollections.java) [read]). Their situations differ: identity hashes are JVM-generated, and `Set.of`/`Map.of` are immutable and have no tree fallback.
- Chaining gives each mapping a stable object that serves as the `Map.Entry`, the `LinkedHashMap` link and the tree node (HM25). That this is a reason for keeping it is my inference.

**Power-of-two table.** Index by mask, and on doubling each entry stays put or moves by `oldCap` (`resize()` in HM25). Costs: weak low bits collide, and capacity tops out at 2^30 buckets. Doug Lea raised the entry-count limit that power-of-two capacities put on an open-addressed redesign ([2009](https://mail.openjdk.org/pipermail/core-libs-dev/2009-June/001859.html) [snippet]).

**Load factor 0.75.** The class Javadoc (HM25): "the default load factor (.75) offers a good tradeoff between time and space costs." I found no measurement behind the number. The implementation note says bins then follow a Poisson distribution with parameter about 0.5 on average.

**`h ^ (h>>>16)`.** `hash()` comment (HM25): "There is a tradeoff between speed, utility, and quality of bit-spreading... we just XOR some shifted bits in the cheapest possible way". Trees are the backstop. Named bad case: Float keys holding consecutive whole numbers.

**Tree thresholds** (HM25 comments):
- TreeNodes are "about twice the size of regular nodes", so only use them for big bins. Under random hashes a bin of 8 has probability about 0.00000006.
- Untreeify at 6, below 8, to mesh with shrink detection (hysteresis).
- `MIN_TREEIFY_CAPACITY = 64`: in small tables, resize instead; "at least 4 * TREEIFY_THRESHOLD".
- In code, `putVal` treeifies when the chain reaches **9** nodes (`binCount >= TREEIFY_THRESHOLD - 1`, counted after appending).
- Trees order by hash, then `compareTo` only if the class is literally `class C implements Comparable<C>` (`comparableClassFor`).
- [ConcurrentHashMap](https://raw.githubusercontent.com/openjdk/jdk/master/src/java.base/share/classes/java/util/concurrent/ConcurrentHashMap.java) [read] uses the same idea and says each tree search step is "at least twice as slow as in a regular list".

**Cached `hash` in Node.** No explicit comment found. The code shows the effect: `equals` is skipped on hash mismatch, and resize never calls user `hashCode()` (HM25).

**Lazy allocation.** HM25 `table` comment: "initialized on first use". `threshold` holds the initial capacity until then.

**No shrinking.** `remove` and `clear` never resize (HM25). No JDK rationale found. A [2007 thread](https://mail.openjdk.org/pipermail/core-libs-dev/2007-November/000122.html) [snippet] suggested users build shrinking maps on top. A likely further constraint (my inference): `Iterator.remove` during iteration must not move entries between buckets, and resizing on removal would do that.

**Tail insertion and order-preserving split.** HM25: kept "to better preserve locality, and to slightly simplify handling of splits and traversals that invoke iterator.remove". The often-repeated claim that it fixes the JDK 7 concurrent-resize infinite loop is (from memory, unverified) as a motive.

## 3. Prior attempts at other designs

**2009, Doug Lea's HashMapV2 and successors** (your "Alex Yakovlev" memory is only partly confirmed):
- June/July 2009: ["Faster HashMap implementation"](https://mail.openjdk.org/pipermail/core-libs-dev/2009-July/001969.html) [snippet]. Lea: cache misses "completely dominate performance" for large maps; the aim was fewer indirections. He estimated about 84% reads, 15% add/modify, 1% remove.
- Compatibility rule in that discussion: you "cannot cause programs that used to work, to fail in JDK updates" ([June post](https://mail.openjdk.org/pipermail/core-libs-dev/2009-June/001859.html) [snippet]).
- October 2009: [reply by "Alex"](https://mail.openjdk.org/pipermail/core-libs-dev/2009-October/003106.html) [snippet] sketching an open-hash design with an `int[] indexTable` packing a next index and hash bits, alongside an `Object[]` key/value array. Snippets disagree on whether the three-array sketch is Alex's or Lea's. Lea had a preliminary "HashMapV6" with smaller changes.
- Outcome: JDK 7 `HashMap` (HM7) is still classic chaining, so it did not land. **Why: see `04-why-the-2009-redesign-did-not-land.md`** (written later, from the original posts).

**Open addressing, Robin Hood, SwissTable.** I found no OpenJDK proposal, JEP or review to change `HashMap` this way. Not finding one does not show none exists.

**SwissTable with the Vector API.** A [January 2023 panama-dev thread](https://mail.openjdk.org/pipermail/panama-dev/2023-January/018294.html) [snippet], with replies from Paul Sandoz, reports a prototype whose lookup was still behind `java.util.HashMap`. Using `ByteVector` helped. Conclusion not seen. The Vector API is still incubating ([JEP 537](https://openjdk.org/jeps/537) [snippet]), which I take to rule it out inside `java.base` for now (inference).

**Project Valhalla flattened maps.**
- Sergey Kuksenko, ["Inline types and HashMap performance analysis"](https://cr.openjdk.org/~skuksenko/valhalla/hashmaps/hash.html) [snippet], about 2018-19 (date unverified). Compared reference/inline, chaining/open addressing, load 0.75 and 0.375. Reported: open addressing (linear probing) ran 1.5x-2x the instructions of `HashMap` on lookups and was clearly slower when dense; inline chaining ran about the same instruction count; inline variants iterated 1.5x-3x faster; inline entries waste space at low load.
- [`XHashMap`](https://raw.githubusercontent.com/openjdk/valhalla/lworld/test/micro/org/openjdk/bench/valhalla/sandbox/corelibs/mapprotos/XHashMap.java) [read] exists: a `value class XNode` flattened into the table, with ordinary chained `Node`s for collisions. Header: "uses inline class entries in the initial table... The TreeNode organization is not yet implemented." In this design updating a value rewrites the whole inline entry, and entries need an `XNodeWrapper` to act as `Map.Entry`.
- `YHashMap` and Roger Riggs' authorship: **not confirmed**.

**Memory.** With compressed pointers a `Node` is 12 (header) + 4x4 = 28, padded to 32 bytes; with compact object headers 8 + 16 = 24 bytes (my arithmetic; matches [apache/beam#41922](https://github.com/apache/beam/pull/41922) [snippet]). Compact headers are experimental in JDK 24 (JEP 450) and a product option in JDK 25 ([InfoQ on JEP 519](https://www.infoq.com/news/2025/06/java-25-compact-object-headers/) [snippet]). So a flat-array design saves less against the baseline with `-XX:+UseCompactObjectHeaders` than without it. Benchmarks should run both.

## 4. Compatibility constraints

- **LinkedHashMap is a subclass** and depends on internals: `LinkedHashMap.Entry extends HashMap.Node`, `HashMap.TreeNode extends LinkedHashMap.Entry`, and hooks `newNode`, `replacementNode`, `newTreeNode`, `afterNodeAccess/Insertion/Removal`, `internalWriteEntries`, `reinitialize` (HM25; [LinkedHashMap](https://raw.githubusercontent.com/openjdk/jdk/master/src/java.base/share/classes/java/util/LinkedHashMap.java) [read]). `HashSet`/`LinkedHashSet` are built on these too (from memory).
- **Serialization** (HM25): `serialVersionUID`, serialized fields `loadFactor` and `threshold`, then bucket count, size, and key/value pairs in iteration order. `readObject` ignores the bucket count and threshold, clamps load factor to [0.25, 4.0], and checks the array size against the deserialization filter.
- **Iteration order** is unspecified ("makes no guarantees") but depended on. The Java 8 notes say removing the alternative hash could rarely change order and that such code "should be fixed" ([notes](https://docs.oracle.com/javase/8/docs/technotes/guides/collections/changes8.html) [snippet]); e.g. [Picard tests broke on Java 8](https://github.com/broadinstitute/picard/issues/139) [snippet]. JEP 180 left `Hashtable` alone because legacy code depends on its order ([JEP 180](https://openjdk.org/jeps/180) [snippet]). Stuart Marks later randomised `Set.of`/`Map.of` order so this would not recur ([2016 review](https://mail.openjdk.org/pipermail/core-libs-dev/2016-May/040865.html) [snippet]). A drop-in replacement should reproduce HashMap's order exactly.
- **Map.Entry identity.** An `Entry` from `entrySet()` is the node itself: `setValue` writes through, and it stays the live node across resizing of plain bins. But converting a bin to or from a tree creates new node objects (`replacementTreeNode`, `replacementNode`), so a previously obtained `Entry` stops writing through to the map (from reading HM25, not tested). Flat or open-addressed storage must allocate wrappers or keep node objects.
- **Observable calls to user code.** When `hashCode`, `equals`, `compareTo` run is visible. In JDK 25, `get`/`containsKey` on a never-allocated table does **not** call `hashCode()`, while `remove` does (`getNode` vs `remove`, HM25). `equals` is skipped when `==` matches or cached hashes differ.
- **Fail-fast.** `modCount` behaviour decides when `ConcurrentModificationException` is thrown (HM25).
- **HashDoS.** 2011 [oCERT-2011-003](https://ocert.org/advisories/ocert-2011-003) listed Java; Oracle's security team first said no HashMap change seemed needed ([Red Hat bug](https://bugzilla.redhat.com/show_bug.cgi?id=750533) [snippet]). Today's protection is tree bins, only for distinct hashes or `Comparable` keys (HM25). There is no random seed.
- **WeakHashMap** got no tree bins: the attempt caused "an unacceptable drop in microbenchmark performance" ([JEP 180](https://openjdk.org/jeps/180) [snippet]).
- **GC interaction.** One object per mapping adds allocation and tracing work; flat arrays of references change card-marking and copying patterns. No JDK source on this was found (from memory, unverified).

## Could not verify

- Any engineer's explanation of why `HashMap` is not open-addressed. Nothing found from Marks, Buchholz, Duigou, Christian, Sandoz (beyond the Vector thread), Valeev, Redestad or Shipilev.
- Martin Buchholz's part in the 2009 threads. "Alex" = Alex Yakovlev (surname not seen). Why the 2009 work did not land (**now answered**, see 04).
- `YHashMap`; Roger Riggs as author of the map prototypes. His one Valhalla item found was about `Optional` becoming a value class.
- Who removed alternative hashing, and the changeset.
- JDK 1.2 and 1.4 source (not reachable); the 1.2 indexing method.
- Bug ids for lazy allocation.
- Exact wording of every [snippet] quote.
- Hosts to allow for a second pass: `openjdk.org`, `mail.openjdk.org`, `bugs.openjdk.org`, `cr.openjdk.org`.

## Summary table

| Idea | Who tried it | Outcome | Why |
|---|---|---|---|
| Power-of-two + mask | JDK 1.4 (Bloch, Lea) | Shipped | Faster index; needs hash spreading |
| Heavy supplemental hash | JDK 1.4-7 | Replaced by one XOR-shift | Trees cover bad cases; cheaper (HM25) |
| Seeded murmur3 for Strings | 7u6 | Removed in 8 | String-only, extra field; trees are general |
| Tree bins | JDK 8 (JEP 180) | Shipped | O(log n) worst case |
| Tree bins in WeakHashMap | JDK 8 | Rejected | Microbenchmark slowdown |
| Lazy table | 7u40 | Shipped | Empty-map footprint |
| Shrink on removal | Discussed 2007 | Not in JDK | No rationale found |
| Indirect/open-hash layout (`int[]` index) | Lea, Alex Yakovlev, 2009 | Did not land | Gains judged too small for the compatibility costs, see 04 |
| SwissTable via Vector API | Prototype, panama-dev 2023 | Not adopted | Lookup slower than HashMap when reported |
| Flattened inline entry in table | Valhalla (XHashMap) | Prototype only | Needs value classes; no trees; wrappers for Entry |
| Open addressing with value types | Kuksenko (Valhalla) | Experiment | Linear probing slow when dense |
| Linear probing elsewhere in JDK | IdentityHashMap, Set.of/Map.of | Shipped | Controlled or simpler use cases |
| Randomised iteration order | Marks, Set.of/Map.of | Shipped there only | HashMap order already depended on |
