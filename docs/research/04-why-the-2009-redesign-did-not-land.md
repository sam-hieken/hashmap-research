# Why the 2009 HashMap redesign did not land

Primary sources, read directly rather than as search snippets (core-libs-dev, June to October 2009; `openjdk.org` was unreachable during the first research pass, so
this file supersedes the "unknown" entries in `01-openjdk-hashmap-history.md`).

## What happened

| Date | Who | What |
|---|---|---|
| [3 Jun](https://mail.openjdk.org/pipermail/core-libs-dev/2009-June/001758.html) | Alex Yakovlev | Posts CompactHashMap: `Object[]` of dense key/value pairs + `int[]` index packing next links, hash bits and an end-of-list flag. This is our **DC2**. |
| [4 Jun](https://mail.openjdk.org/pipermail/core-libs-dev/2009-June/001763.html) | Doug Lea | "A promising approach", then lists the obstacles below. |
| [11 Jun](https://mail.openjdk.org/pipermail/core-libs-dev/2009-June/001812.html) | Lea | Suggests making `index[h]` "usually just h", so the key can be read "at the same time as the index". This is the key idea of our **HC**. |
| [30 Jun](https://mail.openjdk.org/pipermail/core-libs-dev/2009-June/001961.html) | Lea | HashMapV2: open addressing, key/value array + hash array, pseudo-random probing, tombstones, trie for overflow and null. |
| [22 Jul](https://mail.openjdk.org/pipermail/core-libs-dev/2009-July/002168.html) | Lea | "I'm not convinced that they are enough better to commit." |
| [27 Oct](https://mail.openjdk.org/pipermail/core-libs-dev/2009-October/003106.html) | Yakovlev | Proposes key/value array of size 2 x capacity + `int[]` with next index, hash bits and a "from another chain" flag, eviction of foreign entries on insert, and `HashEntry` lists for overflow. "I've got no code to show." **This is HC, almost exactly.** No reply on the list. |

## Lea's reasons, and what each means for us

| Reason given | Applies to HC? |
|---|---|
| V2's own numbers: 3-20% faster than HashMap depending on size, 12% slower at 576 entries; "usually in-between, but unfortunately much closer to HashMap" | Must be shown by measurement. V2 lost locality to pseudo-random probing; HC does not probe. |
| Open addressing degrades with Java's poor `hashCode`s and many duplicate hashes: "in a chained table, these poison only one bin" | No. HC is chained: buckets and collisions are exactly HashMap's. |
| The hash side array causes extra misses, mainly on collisions | Partly. HC has a side array, but its address depends only on the hash, so it loads in parallel with the key. |
| No `Entry` objects: `entrySet` operations may allocate; escape analysis helps "often but not always" | **Yes.** A real cost to measure. |
| Over 2^29 entries need a different structure, "you cannot cause programs that used to work, to fail" | Yes. HC falls back to node bins. |
| `LinkedHashMap` is a subclass | Yes. It must re-establish the node-based scheme itself (Lea suggests the same). |
| Tiny maps need a *smaller* footprint, not a larger one | Yes. See the small-map design in `docs/design/02-home-cell.md`. |
| Large load factors are used to save table memory | Yes. Node-bin fallback. |

Other facts from the thread:
- Usage estimates (Lea, "dated but probably still valid"): 84% reads, 15% add/modify, 1% remove; sizes "peak at 0, 1, 2, then mostly flat";
  50-60% String keys; at least 80% of `get`s succeed.
- Benchmarks with one key type flatter new code, because `equals`/`hashCode` are megamorphic in real programs. Our benchmarks pollute the type profile for that reason.
- Reusing one `Entry` object per iterator was tried in the JDK and withdrawn after bug reports. Wrappers must be fresh objects.
- Yakovlev tried the "same index for key and hash" trick and saw no gain, while Lea saw about 20% with a hacked `IdentityHashMap`.
  Lea traced the difference to tests with sequential keys, where cache misses are rare anyway. So we must test both random and sequential access.

## Is HC new, then?

The idea is not. The layout is Lua's table (Brent's variation of chained scatter tables, see `02-other-languages.md`), emhash in C++, and
Yakovlev's October 2009 sketch. What I have not found is any implementation or measurement of it for Java's `HashMap`, with the exact iteration order,
tree bins and small-map footprint a replacement needs. "Not found" is not proof that none exists.

## What real applications would gain

[MapReplay](https://arxiv.org/abs/2603.14019) (ICPE 2026, read) traces HashMap in DaCapo and Renaissance on JDK 25. Share of CPU time spent in HashMap:

- 23-27%: mnemonics, par-mnemonics, biojava. 14-16%: scrabble, scala-stm-bench7. 3-7%: fj-kmeans, h2, rx-scrabble, tomcat, kafka.
- Under 3% in the other 33 of 43 benchmarks, and under 1% in 32 of those.

By Amdahl's law a map that is 30% faster speeds up a program that spends 5% of its time there by about 1.5%. That matches Go's experience
with Swiss tables (~1.5% overall). Many of these programs also create over a million short-lived small maps, so creation cost matters as much as lookups.
