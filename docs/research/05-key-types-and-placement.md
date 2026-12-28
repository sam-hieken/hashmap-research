# Key types and object placement: prior art

Researched 2026-12-28. **[read]** = I opened the page, paper or source. **[snippet]** = search result only.
*(inference)* = my reasoning. *(memory)* = not checked. No benchmarks were run.

## Bottom line

- I found no hash map that keeps a whole-map "all keys are Integer" flag so that equal hash proves equal key.
  The parts exist elsewhere: a per-map key-type flag (CPython, PyPy) and "the integer is the hash" (PHP).
- `java.util.HashMap` already skips the key load when `p.key == key` (same reference). The shortcut only
  helps successful lookups that use a *different* `Integer` instance. Misses end at the hash compare. [read] [S1]
- Numbers are a small share of map keys: about 6-9% of declarations (2017), "10-20%" (Lea, 2009).
- Valhalla does not make it obsolete for now: an erased `K` field still holds a heap pointer.
- Copying collectors in G1 and Parallel are depth-first, so a `Node`'s key tends to be copied right after it.

## Conditions for correctness *(inference)*

- The looked-up key must also be an `Integer` (class check on an object already loaded for `hashCode`).
  A `Long` or custom key can have the same hash.
- The `null` key has hash 0, the same as `Integer` 0. Handle it separately or let it clear the flag.
- Every insert path must update the flag (put, compute, merge, putAll, clone, readObject).
- `Long`, `String` and `Double` cannot use it: their 32-bit hash is not one-to-one.

## A. Who has tried something like it

| Item | Tried by whom | Outcome | Why not standard in Java / how it differs |
|---|---|---|---|
| Per-map key-type strategy | PyPy (Bolz et al., OOPSLA 2013) [S2] [S3] | Shipped. `IntDictStrategy` stores unboxed ints, falls back when another type arrives | Closest idea. Needs a VM that controls storage; `Node.key` must stay an `Object` |
| All-string dict kind | CPython `DICT_KEYS_UNICODE` [S4] | Shipped. Entries drop the stored hash; non-string insert converts to general | Same one-way flag. Still loads the key (hash and bytes live in it) |
| Integer key = hash | PHP 7 arrays [S5] | Shipped. Match is `p->h == h && !p->key` | Same proof, decided per entry, not per map. No boxed key exists |
| Small ints as tagged values | Ruby `a == b` first [S6]; V8 `SameValueZero` for Smi [S7] | Shipped | No object to load. Java has no tagged pointers in the heap today |
| Value-type specialisation | .NET `Dictionary<TKey,...>` [S8] | Shipped. Devirtualised `Equals` for value types; special string comparers | Keys are inline; it still calls `Equals` after the hash |
| Type-specific entry points | Go `mapaccess*_fast32` [S9] (also `faststr`, not opened) | Shipped. Compiler picks them; keys inline, compared directly | Static types; Java generics are erased |
| Separate primitive maps | Scala `LongMap` [S10], Eclipse Collections [S11], fastutil, HPPC *(memory)* | Widely used | New API, not a drop-in. Scala `AnyRefMap` still calls `equals` [S12] |
| "Specialized Integer HashMap" | Sun JDK 6u14, `-XX:+AggressiveOpts` (`alt-rt.jar`) [S13] | Lea: better on some tests, worse on others. `alt-rt.jar` removed as stale benchmark tuning [S14] | **Uncertain**: I did not get its source, so I do not know whether it skipped the key load |
| String special case | JDK 7u alternative hashing (`hash32` field in `String`) [S15] | Replaced by tree bins in JDK 8 | Precedent for type-specific code in `HashMap` being dropped for a general fix |

Not checked: SpiderMonkey, JavaScriptCore, Lua. I found no core-libs-dev thread or JBS issue proposing this
shortcut. That is a failed search, not proof that none exists.

**Why it is not in `HashMap`** *(inference, no published reason found)*: a flag field and extra branches on
every insert and lookup; no gain when callers reuse the same box (including cached small values); no gain for
the dominant `String` keys.

### Valhalla

JEP 401 (value objects) is "Integrated" for JDK 28 as a preview and makes `Integer` a value class. [read] [S16]
It says a field of generic type `T` has erased type `Object`, is not flattenable, and stores a heap pointer.
It names JEP 218 (specialised generics) as later work. So `Node.key` still points to an object. Heap
flattening for `Object` fields, or specialisation, would change this.

## B. How common are Integer keys?

| Source | Method | Result |
|---|---|---|
| Costa et al., ICPE 2017 [S17] [read] | Static scan of declarations, GitHub Java corpus | Map keys: String about 70% (top-50 projects about 64%); numeric about 6% (9%); rest other |
| Doug Lea, 2009 [S13] [read] | "Static guesses", mainly code search | String 50-60%; numbers 10-20% ("mainly Integer, then Long"); identity 10-20%; other 10-30% |

- The numeric shares from Costa are read off the bar chart (Figure 3), so are approximate. "Numeric" covers all
  wrappers, so `Integer` alone is lower.
- Both count code sites, not run-time lookups or heap entries. I found no heap-dump study of key types, and
  nothing on enum or `Class` keys.

## C. Where the collector puts node, key and value

| Collector | Copy order (from JDK master source) | Effect on a fresh `Node` |
|---|---|---|
| G1 young/mixed | Pushes a copied object's fields in reverse on a LIFO queue (`oop_iterate_backwards`) [S18] | Depth-first: key, its children, then value, then `next` *(inference from the code)* |
| Parallel young | Same (`claimed_stack_depth`, `oop_iterate_backwards`) [S19] | Same |
| ZGC | Relocates a page's live objects in address order; application threads also relocate on access [S20] | Keeps allocation order within a page; access order where mutators get there first |
| Full / old compaction (sliding) | Sliding compaction keeps the existing order *(memory)* | Whatever order existed before |

Limits *(inference)*: work stealing and large-array chunking disturb the order; a key already copied through
another reference, already old, or in another region does not move next to its node. `put(new K(), new V())`
style code allocates them close together anyway. Shenandoah not checked.

Literature:

- Huang et al., OOPSLA 2004 [S22] [read]: static copy orders usually matter little, up to 25% on some programs;
  online reordering by hot fields matches or beats the best static order.
- Wilson's GC survey [S23] [read]: hash tables hold items in pseudo-random order, so a copying collector reaches
  and lays out data pseudo-randomly. Suggested fix: make the table an index into an insertion-ordered array.
  This supports a dense-entry design.
- Wilson, Lam, Moher, PLDI 1991 [snippet]; Moon 1984 and Chilimbi & Larus 1998 *(memory, not opened)*.
- Shipilev, "Moving GC and Locality" [S21] [read]: a compacting GC can restore array-walk locality.

**Open addressing versus chaining under Java GC:** I found no published statement. *(inference)* A chained map
gets node-then-key adjacency for free from depth-first copying. A flat table holds key references directly, so
keys tend to be laid out in the order the array is scanned, not next to any per-entry object. We checked the first part by
printing object addresses: node and key share a page in 99% of the cases, see `results/lookups.md`, section 2.

## Sources

- S1 HashMap.java: https://github.com/openjdk/jdk/blob/master/src/java.base/share/classes/java/util/HashMap.java
- S2 Storage strategies paper: https://www.hpi.uni-potsdam.de/swa/publications/media/BolzDiekmannTratt_2013_StorageStrategiesForCollectionsInDynamicallyTypedLanguages_AcmDL.pdf
- S3 PyPy: https://github.com/pypy/pypy/blob/main/pypy/objspace/std/dictmultiobject.py
- S4 CPython: https://github.com/python/cpython/blob/main/Objects/dictobject.c
- S5 PHP: https://github.com/php/php-src/blob/master/Zend/zend_hash.c
- S6 Ruby: https://github.com/ruby/ruby/blob/master/hash.c
- S7 V8: https://github.com/v8/v8/blob/main/src/builtins/builtins-collections-gen.cc
- S8 .NET: https://github.com/dotnet/runtime/blob/main/src/libraries/System.Private.CoreLib/src/System/Collections/Generic/Dictionary.cs
- S9 Go: https://github.com/golang/go/blob/master/src/internal/runtime/maps/runtime_fast32.go
- S10 LongMap: https://github.com/scala/scala/blob/2.13.x/src/library/scala/collection/mutable/LongMap.scala
- S11 Eclipse Collections: https://github.com/eclipse-collections/eclipse-collections
- S12 AnyRefMap: https://github.com/scala/scala/blob/2.13.x/src/library/scala/collection/mutable/AnyRefMap.scala
- S13 Lea, 2009: https://mail.openjdk.org/pipermail/core-libs-dev/2009-July/001969.html
- S14 https://bugs.openjdk.org/browse/JDK-8024826
- S15 JEP 180: https://openjdk.org/jeps/180
- S16 JEP 401: https://openjdk.org/jeps/401
- S17 https://research.spec.org/icpe_proceedings/2017/proceedings/p389.pdf
- S18 https://github.com/openjdk/jdk/blob/master/src/hotspot/share/gc/g1/g1ParScanThreadState.cpp
- S19 https://github.com/openjdk/jdk/blob/master/src/hotspot/share/gc/parallel/psPromotionManager.inline.hpp
- S20 https://github.com/openjdk/jdk/blob/master/src/hotspot/share/gc/z/zRelocate.cpp
- S21 https://shipilev.net/jvm/anatomy-quarks/11-moving-gc-locality/
- S22 https://www.cs.utexas.edu/~mckinley/papers/oor-oopsla-2004.pdf
- S23 https://www.cs.cmu.edu/~fp/courses/15411-f14/misc/wilson94-gc.pdf
