# Handoff

Read this first when resuming. It replaces conversation history: a fresh session needs nothing else. Keep it current.

## 1. The task, from the repo owner

1. Research very deeply how `HashMap` is implemented today (baseline: OpenJDK 25) and **why**; question every choice.
2. Survey other hash maps (Java and other languages).
3. Find improvements. For **every** idea ask at once: has someone tried it? If so, why isn't it standard? Prioritise what is most likely to bring performance.
4. Implement the best one(s). The public contract must be **exactly** OpenJDK 25 `HashMap`'s (parameters, returns, exceptions and when they are thrown):
   if it replaced the original, nobody would notice, except for performance.
5. Benchmark **extensively** against the baseline and show noticeable improvements, **especially at scale**.
6. Write everything up in this repo, Markdown preferred.

About the owner and how to work with them:
- Not a data-structures expert (own words). Explain results in plain language; put numbers in small tables; say what is not done or not certain.
- Subagents are welcome to save the lead's context: preferably **Sonnet**, Opus for complex parallel research. Give them self-contained jobs and ask for short reports.
- This repo "is all yours": commit and push to `main` freely, no pull requests (none were asked for). Commit at every milestone, the container is temporary.
- They ask for a handoff when the context fills up; then update this file, and tell them what to prompt the next session.
- Any tool may be downloaded and installed here; document it for the next session (`bench/setup-tools.sh` and section 6). Machine time is not a problem, wrong or missing measurements are.

## 2. Where things stand

**The map is finished and frozen (commit `71322df`). What is missing: the final measurements of this version, the garbage collector measurement, and the conclusions in the README.** Section 5 has the exact commands.

The honest summary so far, time relative to `java.util.HashMap`, lower is better:

| | |
|---|---|
| Lookups of existing keys | `Integer` 0.4x-0.8x. `String` 0.8x-1.0x if the lookups are independent, 0.6x-0.8x if each needs the last result |
| Lookups of missing keys | 0.4x-0.65x from 24 entries on (0.7x at 10 million), about 0.85x below |
| Iterating | 0.45x-0.9x with different keys in every map; **about 2x if all maps are small and have the same few keys** |
| Copying | 0.6x-1.0x, except 1M `Integer` (about 2x, G1) |
| Memory | 0.52x-1.01x for maps grown from empty (0.63x-1.23x with compact object headers); up to 3.7x for a big explicit capacity left almost empty |
| Building small maps (5-100 entries) | **1.05x-1.25x; 1.9x if it is always the same 26 keys** |
| Building maps of 200,000 and more entries, G1 of JDK 25 | `Integer` **1.1x-1.9x**, `String` 0.85x-0.95x. G1 of JDK 27: 0.75x-1.0x. Parallel, Serial, ZGC: 0.5x-0.9x |
| Whole programs | About 1.0x. 19 of 27 programs spend less than 3% of their time in HashMap. **One is slower: `par-mnemonics` 1.13x** |

| | State |
|---|---|
| Research (`docs/research/01`-`05`), overview of all ideas (`docs/ideas.md`) | Done. 04 is the most important: why Doug Lea's 2009 redesign was rejected. `[snippet]` = seen only as a search result |
| Design (`docs/design/03-overflow-cells.md`) | Current; also has the lessons from measuring. 01 and 02 are superseded, but 01's contract checklist still applies |
| Code (`src/main/java/research/HashMap.java`) | Complete. Its class comment explains the layout: read it before anything else in the code |
| Fuzzer, contract test, planted bugs | On `71322df`: pass; 1,109,471 scenarios with 0 mismatches; 43 of 43 planted bugs caught |
| Whole JVM on the new map (`jdkpatch/`) | Done: behaves like the stock JDK in all test suites that were run, section 4 |
| Final benchmarks | **To be repeated.** All five rounds were done for the version before (`887ae6d`): `results/final-previous-version.md`. They led to the improvements of `results/records.md`, so they are outdated |
| Applications | One or two rounds: `results/apps.md` |
| Garbage collector with a large live map | `bench/live.py` works; one trial run at full size (`results/live/trial.txt`): collecting the whole heap with a map of 10 million `Integer`s takes 0.77x (G1) and 0.62x (ZGC). **To be measured properly** |
| README conclusions | Only the status paragraph is current |

The owner has been told all of this in chat, including the weak points.

## 3. How we got here (so that nobody repeats it)

1. Screening of open addressing (LP, SwissTable), dense entries (DL, DC) and chaining prototypes: open addressing wins large hits but loses misses and small maps, and cannot keep HashMap's iteration order, on
   which real programs depend.
2. HC ("home cell"): the first mapping of a bucket in cell b of parallel arrays, collisions in free home cells. Fast lookups, but builds 1.2x-1.7x slower because of evictions and searches.
3. Session 2: overflow cells instead; small tables packed, with a 64-bit index of 16 x 4 bits; hash and link packed into 32 bits, because 64 made maps bigger than HashMap's right after a resize.
4. Session 3: "why are hits in large maps no longer faster?" (`results/lookups.md`). Part of the old lead was never real: benchmarks that create all keys first take away HashMap's advantage of having node and key side by side.
   Then `Integer`-only maps: equal hash means equal key, so the key object is not loaded. The mark for that is the sign of `loadFactor`. Builds with the collector included: `results/builds.md`.
5. Session 4, the last one: final benchmarks, then real programs, and both found weaknesses that no benchmark had shown (`results/records.md`, `results/apps.md`): small maps that all look alike (records, letters),
   sizes just after a doubling, many lookups in one map, `forEach` through a method too long to inline. Changed: `find` = search for the hash (`cellOf`), then one comparison; iterator and `forEach` for small tables;
   `copyPacked`; growing by blocks from 16,384 buckets on (`copyHomes`).

**Tried and rejected, do not repeat:** a fast path of its own in `get`; `putVal` as a tiny dispatcher; leaner `addSmall` (2% at most); clearing old arrays when growing; other first sizes than 4 cells (5, 6, 4-8-13);
the iteration order of a small table computed in advance; splitting `find` by table kind (twice the comparison makes `merge` too big to inline); `bench/variant.sh` makes such comparisons easy.
**Ideas left, all optional:** a third, packed format for 13-24 entries (32 buckets) against the 1.9x of `mnemonics`; the mask of a large table in `meta[0]` instead of computing it from the length (saves about 4 cycles per lookup).
Each would mean repeating every check and all final benchmarks.

**Traps when measuring** (design 03 has more):
- Different keys every time are HashMap's worst case, the same few keys its best. Measure both.
- An unusual ratio is an artifact until shown otherwise. Seen here: a benchmark in which only HashMap allocates (only it gets a collection, which makes stores cheap again under G1); a heap not touched in advance
  (`-XX:+AlwaysPreTouch` is a must; who allocates less stays longer in the slow phase); Renaissance's forced collection before every iteration.
- The JIT decides by call frequency: a method over 35 bytes is only inlined if its call is hot, over 325 never, and not if its machine code exceeds 2500 bytes. To see it: `-XX:+UnlockDiagnosticVMOptions -XX:+PrintCompilation
  -XX:+PrintInlining`. Two speeds in different runs of the same benchmark usually mean different inlining.

## 4. Whole JVM on the new map: `jdkpatch/`

`jdkpatch/build.sh` (15 s) builds two complete JDKs, `target/jdkpatch/image` (new map; `LinkedHashMap` carries its own copy of the old node table) and `target/jdkpatch/image-unpatched` (stock). `target/` is not in git:
rebuild on a fresh machine. `jdkpatch/README.md` has the details, the results and the list of what was not run.

**All of these were run on the current map (`71322df`), and it behaves like the stock JDK in every one:**

| | new map | stock |
|---|---|---|
| OpenJDK's `java/util` tests | 944 pass / 10 fail | 945 / 9, the same 9 |
| OpenJDK's serialization, XMLEncoder, `java/lang/invoke` tests | 480 / 3 | the same 3 |
| Guava's collection test cases (369,714) and own test suite (864,960) | 22 and 725 failures | the same ones |
| Commons Collections' own tests (12,454) | 303 failures | the same ones |
| `javac` and `javadoc` output of real projects (7,269 class files, 4,519 pages) | byte-identical | |
| Random programs, serialization in both directions | identical | |

The one extra failure is `WhiteBoxResizeTest`, which reads the private field `HashMap.table`; an adapted copy passes. The failures of the library suites come from running them outside their own builds. Not run: `-Xcomp`, ZGC and
other stress options, `langtools` and `hotspot` tests.

## 5. Next steps, in this order

Set up first (about 10 minutes, mostly downloads):

    bench/setup-tools.sh; bench/setup-tools.sh jdk27; bench/setup-tools.sh renaissance; bench/setup-tools.sh profiler
    jdkpatch/build.sh; jdkpatch/realworld.sh compare       # the latter fetches the sources that the javac benchmark compiles
    bench/fuzz.sh && bench/contract.sh                     # is everything in order?

1. **Final benchmarks:** `bench/final-all.sh`, about 3 hours, nothing else may run on the machine. It commits and pushes after every round. If a time limit stops it, call it again: what is done is skipped. All rounds must come from the same machine: if the
   container is replaced in between, start over with an empty `results/final/`. Its commits copy the trailers of the last commit, so make one of your own first. Then write `results/final.md`:
   small tables with `bench/pivot.py --low results/final/lookups.r?.json` (without `--low` for everything that allocates: `mergeExisting`, `removeAndPut`, `bulk`, `workloads`), `bench/pivot.py results/final/builds.r?.txt` and so on, as in
   `results/final-previous-version.md`; compare with that file, a clearly worse number is a regression. Then point the links in `docs/ideas.md` and design 03 to `final.md`.
2. **Garbage collector cost of a large live map:** `bench/live.py run results/live/r1.txt 1 "JDK NEW" "INT STRING" "G1 G1mark Parallel Serial Z" 10000000 60000000` (entries, updates; about 25 minutes per round), at least three rounds,
   then `bench/live.py table "JDK NEW" results/live/r?.txt`. The trial run used 20 million updates: only 2-5 pauses, too few. It had one bad number, replacing values under G1 (1.53x); see whether that stays.
   Write `results/live.md`. It also answers what JMH cannot: modifying maps of 10 million entries.
3. **Applications:** the commands at the end of `results/apps.md` (at least four rounds), then update that file.
4. **More tests of the patched JDK,** optional: `-Xcomp` and ZGC, `langtools`, `hotspot` (`jdkpatch/README.md`, "Not run").
5. **README with conclusions:** what is better, what is worse, by how much, for whom; for every idea who tried it and why it is not standard (`docs/ideas.md` has it all, summarize and link); why the JDK might still say no: small gain in
   whole programs, builds of small and look-alike maps slower, `Entry` identity, memory with compact headers, G1's humongous arrays in JDK 25, `LinkedHashMap` needs its own table, a new way for racy programs to fail (design 03, "Races"),
   risk. Plain language, small tables, every number linked to a results file. Say clearly that whole programs hardly change.
6. Optional: verify `[snippet]` sources; a `HashSet` view of the results.

If a test finds a bug and `HashMap.java` has to change: build, fuzz, contract, mutate, `jdkpatch/build.sh`, `jdkpatch/test.sh`, `realworld.sh diff`, and **all measurements of steps 1-3 again**.

## 6. How to work here

**Setup on a fresh machine:** `bench/setup-tools.sh` (as root; installs JDK 25 and Maven if missing, builds everything). `bench/setup-tools.sh profiler` adds perf and a disassembler for `bench/prof.sh`, `jdk27` a newer JDK
to compare (`JAVA=target/tools/jdk27/bin/java bench/gc.sh ...`), `renaissance` the application benchmarks (440 MB).
Install any other tool you need, the owner does not mind what is downloaded here; but add it to `bench/setup-tools.sh` and to this section, so that the next session has it.
If the network refuses a host, the owner has allowed full network access before (openjdk.org, arxiv.org etc. worked); `gee.cs.oswego.edu` does not resolve.

| Command | What it does | Time |
|---|---|---|
| `bench/build.sh` | Compiles everything into `target/fast` (deletes it first: do not run it while something uses it) | 10 s |
| `bench/fuzz.sh [seeds] [steps] [first seed]` | Random differential test, 4 processes, two of them with a lowered limit for "big" tables | 150 x 2000: 15 s |
| `bench/contract.sh [part ...]` | Contract test, four JVMs in parallel, one of them with tiny `MAX_CELLS` and `BLOCKS` | 35 s |
| `bench/mutate.py [bug ...]` | Plants bugs and checks that the fuzzer notices. After changes to HashMap.java, "ANCHOR" means: adapt the replacement | 1.5 min |
| `bench/footprint.sh` | Memory per map with JOL | 30 s |
| `bench/ab.sh <name> <rounds> <jmh args>`, `bench/ab.py [--per-n] files` | Benchmarks that alternate the implementations, and their table. Env: `T` iteration time, `HEAP`, `JVM` extra options | about 5 s per combination |
| `bench/variant.sh <name> <HashMap.java or commit>` | Compiles another version of the map for the benchmarks, as `-p impl=JDK,NEW,<name>`: old and new versions side by side in the same rounds. Survives `build.sh` | 5 s |
| `bench/pivot.py [--low] files` | Small table with ratios only, from the files of `ab.sh` or `gc.sh` | |
| `bench/gc.sh ...` | Builds including the garbage collector, total time instead of medians | see there |
| `bench/live.py run/table ...` | What a large live map costs the collector: marking, pauses | 1 min per combination |
| `bench/apps.py share/run/table ...` | Whole programs on the patched and the unpatched JDK: share of HashMap, time. Needs `bench/setup-tools.sh renaissance` and `jdkpatch/realworld.sh compare` | 1 min per program and JDK |
| `bench/apps/sizes.sh <program>` | Which table sizes a Renaissance program uses, counted with an instrumented HashMap | 30 s |
| `bench/final-all.sh` | All final benchmarks, `results/final/`; can be interrupted and called again | 3 h |
| `bench/prof.sh <file> <jmh args>`, `bench/hotlines.py <file>` | Hot machine code, summed by source line | 30 s |

Rules:
- **After every change to `HashMap.java`: build, fuzz, contract test, planted bugs (`mutate.py`).** Commit only when all pass. New code needs new planted bugs; one that is not caught means a hole in the fuzzer.
- **Benchmarks need the machine for themselves.** 4 vCPUs of a shared host, whose speed drifts by 50% and more: trust ratios from alternating rounds, never absolute times, and never a single round if it matters.
  Everything that is not a timing may run in parallel, but watch the memory (15 GB): running too much at once got a process killed.
- JMH: `-jvmArgsAppend` on the command line replaces the annotation's arguments; `ab.sh` passes heap size and pre-touching.
- `bench/ab.sh a/b ...` writes to `results/a/b.r1.json`; the directory `results/a` must exist. `*.tmp*` and `*.log` files are ignored by git.
- In the cloud environment a background command may run for at most 2 hours, one in the foreground 10 minutes.
- `unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS` before running Java by hand here (the cloud environment sets proxies there; the scripts do it themselves).
- `TreeNode` in `HashMap.java` is OpenJDK code with only the table accesses adapted. Keep it that way. Everything derived from OpenJDK keeps the GPLv2 + Classpath Exception header (`upstream/LICENSE`).
- Lines marked `//@research` and `//@base` in `HashMap.java` drive `jdkpatch/generate.py`.
- No personal data and no model names in the repo, apart from the commit trailer that the harness prescribes.

## 7. Map of the repo

- `upstream/`: unmodified OpenJDK sources and tests (tag `jdk-25+36`). Baseline: `upstream/src/java.base/share/classes/java/util/HashMap.java`; at run time OpenJDK 25.0.5.1 (Ubuntu).
- `src/main/java/research/`: the candidate and its fuzzer. `src/test/java/research/`: contract test.
- `src/main/java/bench/`: the benchmark suite. `MapBench` (single operations), `BulkBench` (whole maps), `RecordBench` (small maps that look alike, letters), `WorkloadBench` (small programs), `BuildAndCollect` (for `gc.sh`), `LiveMap`
  (for `live.py`), `Maps` (what all share). Implementations are `JDK`, `NEW` and any variant.
- `bench/`: the scripts of section 6; `bench/apps/`: helpers for whole programs.
- `src/main/java/proto/`: prototypes and exploratory benchmarks. Kept as evidence; not maintained. Names: HC = `Home`, OC/OQ = `Overflow`, OW = `OverflowWalk`, D16 = `Dense16`, NEW = the full map.
- `jdkpatch/`: the new map inside `java.base`.
- `results/`: current are `records.md`, `apps.md`, `builds.md`, `lookups.md`, `footprint.md`; `final-previous-version.md` is complete, but for the version before; `interim-second-session.md`, `hc-prototype.md`, `screening.md` and the
  JSON files directly in `results/` are older and partly flawed, as their headers say.
