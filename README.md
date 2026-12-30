# Can Java's `HashMap` be made faster?

`java.util.HashMap` is one of the most used classes of Java, and its basic design is as old as Java's collections (1998). This project looks for a faster one **that can take its place**: same methods, same behaviour, even the same iteration order, so that no
program has to change. Reference: OpenJDK 25.

## The answer in short

- **Yes, for many single operations.** The new map finds out that a key is missing in about half the time, looks up `Integer` keys in 0.6-0.8 of the time, needs down to half the memory, and gives the garbage collector less to do.
- **No, not for everything.** Building maps with 5 to 100 entries takes 1.1-1.3 times as long, and small maps that all have the same few keys become clearly slower.
- **Whole programs hardly change.** Of eight programs that use `HashMap` a lot, none became measurably faster, five stayed the same, one is unclear, and two became 13-15% slower ([apps](results/apps.md)). Most programs spend
  less than 3% of their time in `HashMap`; no other map can help them.

So this is not a better `HashMap` for everyone. It is a good map for programs with large maps that live long, with `Integer` keys, or that often ask for keys that are not there.

## How it works

`HashMap` makes a small object, a "node", for every mapping. To find a key, the processor must first load the table, then the node, then the key, one after the other, and waiting for memory is what takes the time.
The new map has no nodes. Keys and values are in one big array, and numbers derived from the keys (the hashes) in a second one. The position in both follows from the key, so both can be loaded at the same time. Mappings that
want the same place go to a reserved area at the end of the arrays. Small tables, up to about a dozen mappings, are packed without gaps.
More: [the design and its reasons](docs/design/03-overflow-cells.md), [the code](src/main/java/research/HashMap.java).

## What is better, what is worse

Time compared with `HashMap`: 0.5 means half the time, 2 means twice. G1, the default garbage collector, on JDK 25, unless stated otherwise.

| | Better | About the same | Worse | Source |
|---|---|---|---|---|
| **Key is missing** | 0.8 up to 12 entries, 0.4-0.65 above | | | [final](results/final.md) |
| **Key exists** | `Integer`: 0.6-0.8. `String`, if every lookup needs the result of the last one: 0.7-0.95 | `String`, independent lookups: 0.9-1.1 | Small maps that all have the same few keys: 1.35-1.7. A million `String`s: 1.17, but the rounds disagree | [final](results/final.md) |
| **Changing** | `Integer`: 0.5-0.95 | `String`: 0.85-1.2 | Removing and adding `String` keys: 1.13-1.2 with 4 to 12 entries, 1.1-1.3 with 10 million, up to 2 if numbered names (`user:123`) come and go like in a queue. `Integer`, 10 million: the first 5 million changes 2.5, later about 0.75-1.0 (JDK 27: no slow start) | [final](results/final.md), [live](results/live.md) |
| **Iterating** | 0.4-0.95 in most cases | `forEach` over 24 entries: 1.08 | Small maps that all have the same few keys: about 2. 20,000 `Integer`s: 1.1, 100,000 `String`s with `forEach`: 1.2 | [final](results/final.md) |
| **Copying** | 0.55-0.9 | | A million `Integer`s: 2.7 | [final](results/final.md) |
| **Building** | `String` from 100,000 entries on: 0.7-0.85 | Up to 4, and 1,500 to 200,000 entries: 0.85-1.1 | 5 to 100 entries: 1.1-1.3. The same 26 keys again and again: 1.65. `Integer` from 400,000 on: 1.25-1.3 (JDK 27: 0.95-1.0). A million `String`s that existed long before: 1.4 | [final](results/final.md) |
| **Small test programs** | | Grouping 0.93, counting words 1.03 | Graph search 1.20, records 1.17 | [final](results/final.md) |
| **Memory of the map** | 0.5-1.0 | | With compact object headers, an option of JDK 25: 0.6-1.25. Large capacity asked for, but hardly used: up to 3.7 | [footprint](results/footprint.md) |
| **Garbage collection with 10 million entries** | Whole heap: `Integer` 0.6-0.75, `String` 0.7-0.95. Pauses while the map is modified, in total: 0.3-0.8 | | | [live](results/live.md) |

## For whom?

| Your program has ... | Expect |
|---|---|
| large maps that stay (caches, indexes) | less memory, shorter pauses, lookups mostly as fast or faster |
| `Integer` keys, or many questions like "have I seen this one before?" | these lookups in 0.4-0.8 of the time |
| very many small maps with the same few keys, such as records read from JSON | **slower**: building about 1.2, reading 1.35-2 ([records](results/records.md)) |
| something else, like most programs | no difference you would notice |

## Does it behave like `HashMap`?

As far as we could test it, yes, apart from a few [known differences](docs/design/03-overflow-cells.md#known-differences-from-javautilhashmap-all-outside-its-specification) that the specification allows.

- 1.1 million test scenarios, with `HashMap` as the reference: no difference. Random tests on top of that, and planted bugs to check that the tests notice them.
- We built a complete JDK in which the new map **is** `java.util.HashMap`. OpenJDK's own tests of `java.util` give the same results on it, except for one that reads a private field which no longer exists. Google's Guava and
  Commons Collections fail in exactly the same tests with and without the change. The Java compiler produces identical files, and the tests of the compiler and the other tools give the same results (4,652 pass, the same 6 fail on both) ([jdkpatch](jdkpatch/README.md)).
- All of this with G1; our own tests and parts of OpenJDK's also with other collectors and JVM options.
- Not tested: the virtual machine's own tests (`hotspot`), 32-bit systems, maps of more than 2^29 buckets at full size.

## Why the JDK might still say no

| Reason | Why it matters |
|---|---|
| **Little gain in whole programs** | The strongest reason. Two programs got slower, none measurably faster ([apps](results/apps.md)) |
| **Small maps are built more slowly** | Many programs make huge numbers of small maps that live only briefly ([research](docs/research/04-why-the-2009-redesign-did-not-land.md)). If they all look alike, reading them is slower too ([records](results/records.md)) |
| **Big arrays and the default collector** | G1 treats very big arrays specially. In JDK 25 that makes building and copying maps with about a million `Integer`s slower, and the first changes to a big one. JDK 27 has mostly solved it for building and changing ([final](results/final.md), [live](results/live.md)) |
| **The memory advantage is shrinking** | With compact object headers `HashMap`'s nodes are smaller, and the new map can need up to 1.25 times its memory right after growing ([footprint](results/footprint.md)) |
| **`Entry` objects are made on demand** | Two iterations give different `Entry` objects for the same mapping. Allowed, but a program that compares them with `==` would notice ([design](docs/design/03-overflow-cells.md)) |
| **`LinkedHashMap` is built on `HashMap`'s nodes** | It needs its own copy of the old code, so there would be two implementations to maintain ([jdkpatch](jdkpatch/README.md)) |
| **A new way for wrong programs to fail** | `HashMap` must not be used by several threads at once, but many programs do it and get away with it. Here such a program could, very rarely, get the value of *another* key ([design, "Races"](docs/design/03-overflow-cells.md#races)) |
| **Risk** | Almost every Java program depends on this class. The old one has proven itself for decades, and the new code is longer (3,000 lines instead of 2,600) and harder to understand |

In 2009 Doug Lea, one of the authors of `HashMap`, tried a similar redesign and gave it up: he was not convinced that it was "enough better to commit" ([the discussion](docs/research/04-why-the-2009-redesign-did-not-land.md)).
His version was 3-20% faster, depending on the size. Ours gains more for missing keys and for `Integer` keys, but for whole programs his argument still holds.

## The ideas: who tried them, and why they are not standard

The most important ones. [docs/ideas.md](docs/ideas.md) has all of them, with sources and what we measured.

| Idea | Who tried it | Why Java does not have it | Here |
|---|---|---|---|
| No nodes, everything in arrays | Alex Yakovlev and Doug Lea for Java, 2009; C#, JavaScript (V8) | Gain too small; `Entry` objects, `LinkedHashMap` and huge maps make it difficult | used |
| Hash and key at the same position, so that both load together | Suggested by Lea and Yakovlev, 2009; Lua | Never finished | used |
| Collisions in a reserved area | Known from textbooks ("coalesced hashing", 1982 at the latest) | We found no standard library that does it | used |
| Small maps packed without gaps | Python, Ruby, Go | `HashMap` gets by with one design for all sizes | used: half the memory at 12 entries, but slower to build |
| For an `Integer`, the hash alone decides; the key is not loaded | Python remembers key types too, but we did not find this use of it | No published reason. Does not help other keys | used: the biggest gain for lookups |
| Skip empty places with bit masks | Swiss tables, for lookups | Not found for iterating or growing | used |
| Open addressing: a colliding mapping goes to the next free place | Java's own `IdentityHashMap` and `Map.of`, Swift | Suffers more from bad hash codes; changes the iteration order | rejected: up to 2.4 in our tests |
| Swiss tables: compare 8 or 16 places in one step | Google (C++), Rust, Go | Needs processor instructions that Java offers only through an unfinished interface | rejected: 0.86-2.14 without them |
| Better mixing of the hash codes | Kotlin, C++ (Boost) | Changes the iteration order, on which programs depend | rejected |
| Special maps for `int` keys | fastutil, Eclipse Collections, C#, Go | Needs new classes or a new kind of generics | not possible as a replacement |
| Keys and values stored directly in the table, without objects | An experiment of OpenJDK's Valhalla project | Needs value classes, which Java 25 does not have | not possible yet; the most promising for the future |

## How sure is this?

- All times are from virtual machines shared with others, whose speed varies. So both maps always took turns, and only ratios count. Differences below about 5% (10% for whole programs) prove nothing.
- The final measurements come from a single machine with an Intel Xeon processor. Nothing was measured on ARM.
- The benchmarks use `Integer` and `String` keys. Other key types should behave like `String`, but that is an assumption. The `String`s are numbered names (`user:123`); in the one test with
  other strings, removing and adding 10 million of them, the new map did better: 0.84-0.88 instead of 1.07-1.22 ([live](results/live.md)).
- Almost all sources were opened and read. Three claims are only known from search results; they are marked `[snippet]` in [docs/research](docs/research).

## Where to find what

- [results](results): all measurements. Start with [final](results/final.md) (single operations, whole maps, building), then [live](results/live.md) (large maps and the garbage collector), [apps](results/apps.md) (whole programs),
  [footprint](results/footprint.md) (memory), [records](results/records.md) (small maps that look alike), [builds](results/builds.md), [lookups](results/lookups.md)
- [docs/design/03-overflow-cells.md](docs/design/03-overflow-cells.md): the design, what we learned about measuring, known differences
- [docs/ideas.md](docs/ideas.md) and [docs/research](docs/research): every idea; how and why hash maps are built the way they are
- [src/main/java/research/HashMap.java](src/main/java/research/HashMap.java): the new map; its class comment explains the data structure
- [jdkpatch](jdkpatch): the new map inside the JDK itself
- [HANDOFF.md](HANDOFF.md): how to continue this work, and how to run everything
