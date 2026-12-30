# Every idea: who tried it, why it is not standard, what we did

## How HashMap works, and why

`HashMap` keeps an array of buckets; the key's `hashCode`, lightly mixed, picks one, and each mapping is a small object (a node) chained to the others in its bucket ([history](research/01-openjdk-hashmap-history.md)).
Chaining keeps collisions inside one bucket, and a bucket with many of them becomes a tree, so bad or hostile hash codes stay manageable ([01](research/01-openjdk-hashmap-history.md), [04](research/04-why-the-2009-redesign-did-not-land.md)).
The table size is a power of two, so picking and doubling are cheap, and the node doubles as the `Map.Entry` that programs may hold on to.
No JDK engineer's statement on why it does not use open addressing was found in the first pass; the 2009 mail threads show why one redesign was turned down ([04](research/04-why-the-2009-redesign-did-not-land.md)).

## How to read the table

- **Measured** links to a result file. Ratios are our time divided by `HashMap`'s; lower is better. **Read** means we only read about it. `[snippet]` = seen only as a search result, not verified. *(inference)* and *(memory)* are not backed by a source.
- Hit numbers in [screening](../results/screening.md) and [hc-prototype](../results/hc-prototype.md) are exploratory and outdated: all keys were created before filling, which hides an advantage of `HashMap` ([lookups](../results/lookups.md)).
- Decision: **used** (in our map, `research.HashMap`), **rejected**, **not possible** (under `HashMap`'s contract or today's JVM), **not pursued**.

| Idea | Who tried it | Why it is not standard in Java | What we found | Decision |
|---|---|---|---|---|
| **Layout of the table** | | | | |
| No node objects: keys and values in one array, hashes and links in another | Yakovlev 2009; .NET, V8, Guava `CompactHashMap` ([03](research/03-java-alternatives-and-literature.md), [04](research/04-why-the-2009-redesign-did-not-land.md)) | Lea, 2009: not "enough better to commit"; `Entry` allocation, `LinkedHashMap`, huge maps ([04](research/04-why-the-2009-redesign-did-not-land.md)) | Measured: misses 0.42-0.95x, dependent hits 0.71-0.95x, independent String hits 0.92-1.01x ([lookups](../results/lookups.md)) | used |
| First mapping of bucket b in cell b, so hash and key load together | Lea's suggestion and Yakovlev's sketch, 2009; Lua, emhash ([04](research/04-why-the-2009-redesign-did-not-land.md)) | Never finished: Yakovlev had no code; Yakovlev saw no gain from the trick, Lea about 20% ([04](research/04-why-the-2009-redesign-did-not-land.md)) | Part of the measured results above ([design 03](design/03-overflow-cells.md)) | used |
| Dense entries plus a separate `int[]` index | CPython, .NET, Ruby, V8, Guava, GraalVM, Kotlin ([03](research/03-java-alternatives-and-literature.md)) | In Java used to save memory; no source shows faster object-key lookups ([03](research/03-java-alternatives-and-literature.md)) | Prototype DC2 did not improve hits (0.87-1.65x, noisy, outdated) ([hc-prototype](../results/hc-prototype.md)) | rejected for large maps |
| Value objects flattened into the table | Valhalla prototype `XHashMap`; Kuksenko ([01](research/01-openjdk-hashmap-history.md)) | Needs value classes; prototype has no trees and needs `Entry` wrappers | Read only | not possible today |
| Split big arrays into chunks, to stay below G1's "humongous" size | *(inference)* in [05](research/05-key-types-and-placement.md) | Costs an extra load per access | Not measured. The problem itself is measured ([builds](../results/builds.md)) | not pursued |
| **Collisions** | | | | |
| Chains, as linked cells in an overflow area | "Cellar" of coalesced hashing (Knuth; Vitter 1982) ([design 03](design/03-overflow-cells.md)) | Not found in any standard library | Growing from empty, prototype: 0.87-1.00x ([interim](../results/interim-second-session.md)) | used |
| Put colliding mappings in free cells of the table itself | Lua, Brent's variation ([02](research/02-other-languages.md)); our first design ([design 02](design/02-home-cell.md)) | Needs evictions and a search for a free cell ([design 03](design/03-overflow-cells.md)) | Building 1.23-1.73x with fresh keys ([interim](../results/interim-second-session.md)) | rejected |
| Open addressing, linear probing | `IdentityHashMap`, `Map.of`, fastutil, Swift ([01](research/01-openjdk-hashmap-history.md), [02](research/02-other-languages.md), [03](research/03-java-alternatives-and-literature.md)) | Lea 2009: poor Java hashes hurt more than in chains. Kuksenko: slower when dense ([03](research/03-java-alternatives-and-literature.md), [04](research/04-why-the-2009-redesign-did-not-land.md)) | Misses and small maps up to 2.4x slower; cannot reproduce `HashMap`'s order ([screening](../results/screening.md), [design 01](design/01-direction.md)) | rejected |
| SwissTable / F14: groups of 1-byte tags | Abseil, Rust, Go 1.24, F14; Java: HashSmith; a panama-dev prototype was slower ([01](research/01-openjdk-hashmap-history.md), [02](research/02-other-languages.md)) | Java's SIMD (Vector API) is still incubating; arrays still hold references ([03](research/03-java-alternatives-and-literature.md)) | Without SIMD: hits 0.86-2.14x (exploratory, outdated) ([screening](../results/screening.md)) | rejected |
| Robin Hood, backward-shift delete | Older Rust *(memory)*, Swift, fastutil ([02](research/02-other-languages.md), [03](research/03-java-alternatives-and-literature.md)) | Moving entries can make `iterator.remove` skip or repeat some ([02](research/02-other-languages.md)) | Read only | rejected |
| Hopscotch, cuckoo hashing | Papers; no major standard library *(memory)* ([03](research/03-java-alternatives-and-literature.md)) | Many equal hash codes break them without a fallback *(inference)* | Read only | not possible without a fallback |
| Graveyard, elastic/funnel hashing | Recent theory papers ([03](research/03-java-alternatives-and-literature.md)) | Aimed at very full tables; no measured win over SwissTable found | Read only | not pursued |
| Tree for long chains | JDK 8 (JEP 180); Guava switches to `LinkedHashMap` ([01](research/01-openjdk-hashmap-history.md), [03](research/03-java-alternatives-and-literature.md)) | It is standard in `HashMap`. In `WeakHashMap` it was rejected as too slow | Needed: equal hash codes cannot be fixed by any hash function | used |
| Overflowing buckets become node lists (load factor above ~1.8, over 2^29 buckets) | Our fallback for Lea's 2009 objection ([04](research/04-why-the-2009-redesign-did-not-land.md)) | Not needed by `HashMap` | Keeps existing programs working ([design 03](design/03-overflow-cells.md)) | used |
| **Hashing** | | | | |
| Better mixing (Fibonacci, multiply-shift, `mulx`) | Kotlin, fastutil, Boost ([02](research/02-other-languages.md), [03](research/03-java-alternatives-and-literature.md)) | Changes iteration order, which programs depend on; spreads out sequential `Integer` keys | Not needed with chaining ([design 03](design/03-overflow-cells.md)) | rejected |
| Random seed against hash flooding | Go, Abseil, Rust, Swift ([02](research/02-other-languages.md)) | A seed cannot separate equal `hashCode()`s; Java uses trees instead. 7u6's seeded String hash was removed in 8 ([01](research/01-openjdk-hashmap-history.md)) | Read only | not possible (equal hashes) |
| Change hash function when collisions appear | .NET strings, SBCL ([03](research/03-java-alternatives-and-literature.md)) | A map cannot change `key.hashCode()` *(inference)* | Read only | not possible |
| Hash bits stored with the link, key read only on a match | Guava, Lucene, Lea's 2009 sketches ([03](research/03-java-alternatives-and-literature.md), [design 03](design/03-overflow-cells.md)) | `HashMap` caches the full hash in each node instead ([01](research/01-openjdk-hashmap-history.md)) | Memory just after a resize went from 1.25x to 0.94x (default headers) ([design 03](design/03-overflow-cells.md)) | used |
| Learned or perfect hashing | Research ([03](research/03-java-alternatives-and-literature.md)) | Needs the keys or their distribution in advance | Read only | not possible |
| **Resizing** | | | | |
| Occupied-cell bit masks to resize without unpredictable branches | Bit masks in Swiss tables; not found for resizing chained tables ([design 03](design/03-overflow-cells.md)) | Not found | Building big maps still depends on the collector, next row ([builds](../results/builds.md)) | used |
| Newer collector for big arrays (JDK-8048180, JEP 522) | JDK 26 ([05](research/05-key-types-and-placement.md)) | Not in JDK 25 | Building big maps under G1: 0.74-2.2x on JDK 25 (mostly slower), 0.75-1.07x on JDK 27 ([builds](../results/builds.md)) | helps us; a JVM change |
| Grow a piece at a time | Go's directory of small tables, old Go evacuation ([02](research/02-other-languages.md)) | Adds a load to every lookup *(inference)* | Read only | not pursued |
| Shrink after removals | V8, Android `ArrayMap`, a 2007 JDK thread ([01](research/01-openjdk-hashmap-history.md), [03](research/03-java-alternatives-and-literature.md)) | No reason found; probably `Iterator.remove` *(inference)* | Read only | not pursued |
| Copy a map by cloning its arrays | Our change | Not possible with per-mapping nodes *(inference)* | 0.5-0.9x in most cases, 2.7x for a million `Integer`s under G1 ([final](../results/final.md)) | used |
| **Small maps** | | | | |
| Small tables packed in insertion order, 4-bit bucket index | Python's compact dict; Ruby, Go, Abseil special-case small maps ([02](research/02-other-languages.md)) | Lea 2009: tiny maps must get smaller, not bigger ([04](research/04-why-the-2009-redesign-did-not-land.md)) | 0.52x memory at 12 entries ([footprint](../results/footprint.md)); but building 12 entries 1.3-1.5x ([builds](../results/builds.md)) | used |
| Allocate nothing until the first insert | JDK 7u40; Rust ([01](research/01-openjdk-hashmap-history.md), [02](research/02-other-languages.md)) | It is standard | Empty map 56 vs 48 bytes; our test build has 8 extra bytes ([footprint](../results/footprint.md)) | used |
| **Iteration** | | | | |
| Walk occupied cells using bit masks, same order as `HashMap` | Not found for chained tables ([design 03](design/03-overflow-cells.md)) | Not found | Mostly 0.4-0.95x; about 2x if all maps are small and have the same few keys ([final](../results/final.md), [records](../results/records.md)) | used |
| Iterate in insertion order over dense entries | CPython, PHP, V8 ([02](research/02-other-languages.md)) | `HashMap` order is unspecified but depended on ([01](research/01-openjdk-hashmap-history.md)) | Dense prototypes iterated in 0.01-0.16x of the time (outdated run); keeping `HashMap`'s order was expected to cost much of that ([screening](../results/screening.md)) | rejected |
| Randomise order | `Set.of`/`Map.of`, Go, Rust ([01](research/01-openjdk-hashmap-history.md), [02](research/02-other-languages.md)) | Too much code already relies on `HashMap`'s order | Read only | rejected |
| **Memory** | | | | |
| Flat arrays instead of one node per mapping | See first row | See first row | Maps grown from empty: 0.52-1.01x; 0.63-1.23x with compact object headers (empty and 1-entry maps can be worse) ([footprint](../results/footprint.md)) | used |
| Same, for a large preset capacity left almost empty | Our cost | - | Up to about 3.7x ([footprint](../results/footprint.md)) | cost accepted |
| Compact object headers | JDK 25 option (JEP 519) ([01](research/01-openjdk-hashmap-history.md)) | Not the default in JDK 25 | Shrinks `HashMap`'s node from 32 to 24 bytes, so our saving is smaller ([footprint](../results/footprint.md)) | JVM setting, measured both |
| **Key types** | | | | |
| `Integer`-only map: equal hash proves equal key, so the key is not loaded | Per-map key-type flags in CPython, PyPy; not found with this use ([05](research/05-key-types-and-placement.md)) | No published reason; extra branches, nothing for String keys *(inference)* | Independent hits at 1M: 0.44x (1.18x before); small builds about 0.05 higher ([lookups](../results/lookups.md)) | used |
| Special code for String keys | JDK 7u6 alternative hashing ([01](research/01-openjdk-hashmap-history.md)) | Replaced by general trees in JDK 8 | Read only | not pursued |
| Separate primitive-key maps; inline or tagged keys | fastutil, Eclipse, HPPC, Go, .NET, Ruby, V8 ([05](research/05-key-types-and-placement.md)) | New API; erased generics; no tagged references in the Java heap | Read only | not possible under the contract |
| **API or JVM changes** | | | | |
| Hand out array positions instead of `Entry` objects, or reuse one `Entry` | Guava views; JDK tried reuse and withdrew it ([03](research/03-java-alternatives-and-literature.md), [04](research/04-why-the-2009-redesign-did-not-land.md)) | Bug reports; `Entry` must stay live and separate | We create `Entry` objects on demand; `==` differs between two iterations ([design 03](design/03-overflow-cells.md)) | rejected (created on demand) |
| Move `LinkedHashMap` onto the new layout | Lea suggested giving it its own node table instead ([04](research/04-why-the-2009-redesign-did-not-land.md)) | It is built on `HashMap`'s nodes | It keeps today's table and speed ([design 03](design/03-overflow-cells.md)) | not pursued |
| Prefetch or batch many lookups | Database research ([03](research/03-java-alternatives-and-literature.md)) | `get` takes one key; Java has no prefetch API *(memory)* | Independent lookups already overlap in the CPU ([lookups](../results/lookups.md)) | not pursued |

## Worth trying if the rules could change

- **Value classes (Valhalla).** Flat entries in the table. Note that a generic `K` field still holds a pointer until specialised generics arrive, so `Integer` as a value class alone does not remove our key load ([05](research/05-key-types-and-placement.md), [01](research/01-openjdk-hashmap-history.md)).
- **Specialised generics.** Primitive keys and values stored directly in the arrays, as Go and .NET do ([05](research/05-key-types-and-placement.md)).
- **Give up `HashMap`'s iteration order.** Better hash mixing, open addressing with tags, or dense arrays with very fast iteration ([02](research/02-other-languages.md), [screening](../results/screening.md)). Speed gains are not proven for Java.
- **Give up live `Entry` objects and the `LinkedHashMap` subclassing.** A simpler flat design with fewer special cases ([04](research/04-why-the-2009-redesign-did-not-land.md)).
- **Stable SIMD (Vector API).** Re-test tag groups; one author still found plain 64-bit tricks faster ([03](research/03-java-alternatives-and-literature.md)).
- **A new map class instead of a replacement.** Free to drop nulls, order or fail-fast iteration, as other Java libraries do ([03](research/03-java-alternatives-and-literature.md)).
- **Newer JDKs.** JDK 26/27 already remove most of the big-map build penalty, with no change to the map ([builds](../results/builds.md)).

Expect modest gains in whole programs: in most benchmarked applications `HashMap` is under 3% of CPU time, though a few spend 23-27% there ([04](research/04-why-the-2009-redesign-did-not-land.md)).
