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
- They ask for a handoff when the context fills up; then update this file.

## 2. Where things stand

**The candidate is finished as code and well tested, but its current version has never been timed.** That is the next thing to do.

| | State |
|---|---|
| Research (`docs/research/01`-`04`) | Done. 04 is the most important: why Doug Lea's 2009 redesign was rejected. Items marked `[snippet]` in 01-03 come from search snippets and could be verified (section 6) |
| Design (`docs/design/03-overflow-cells.md`) | Current. 01 and 02 are superseded, but 01's contract checklist still applies |
| Code (`src/main/java/research/HashMap.java`) | Complete, every public method. Its class comment explains the layout: read it before anything else in the code |
| Fuzzer (`research.Fuzz`) | Passes, thousands of seeds x 2000 operations, including the structure of the table; 18 of 18 planted bugs are caught (`bench/mutate.py`) |
| Contract test (`ContractTest`) | 1,109,399 scenarios, 0 mismatches; a handful of accepted differences are defined narrowly in the test and listed in design 03 |
| Memory (`results/footprint.md`) | 0.52x-1.01x of HashMap for maps grown from empty (0.63x-1.23x with compact object headers). Up to ~3.7x for a big explicit capacity left almost empty |
| Whole JVM on the new map (`jdkpatch/`) | OpenJDK's `java/util` tests and Guava's collection tests: same results as the stock JVM. `javac` output byte-identical. Section 4 |
| Speed | Only interim numbers, for older versions: `results/interim-second-session.md` |
| README conclusions | Not written yet |

What the interim numbers suggest (to be confirmed or refuted by the final benchmarks): lookups 0.5x-1.0x, better with size, except misses in tiny maps (1.1x-1.2x); iteration 0.6x-0.8x;
copies 0.6x-0.9x; builds around 1x (0.7x-1.3x depending on size, collector, keys); remove + put in tiny maps 1.2x-1.4x; under G1 a slow window for short-lived maps around 100,000 entries.

## 3. How we got here (so that nobody repeats it)

1. Screening of open addressing (LP, SwissTable), dense entries (DL, DC) and chaining prototypes: open addressing wins large hits but loses misses and small maps, and cannot keep HashMap's iteration order, on
   which real programs depend.
2. HC ("home cell"): the first mapping of a bucket in cell b of parallel arrays, collisions in free home cells. Fast lookups, but builds 1.2x-1.7x slower because of evictions and searches.
3. Overflow cells instead (session 2): no evictions, no searches. Resizing and iteration find occupied buckets with bit masks instead of unpredictable branches.
4. Small tables packed, with a 64-bit index of 16 x 4 bits.
5. Hash and link packed into 32 bits, because 64 made maps bigger than HashMap's right after a resize.

Traps we fell into, all documented in design 03: the same keys in every benchmark iteration; type profiles polluted for large maps only; methods above the JIT's 325-byte inlining limit
(check with `javap -c`; hot ones are `putVal` 271, `find` 215, `putSmall` 184); benchmarks that throw all maps away; stale classes in the benchmark jar.

## 4. Whole JVM on the new map: `jdkpatch/`

Done by a Sonnet subagent, spot-checked by the lead. **`jdkpatch/README.md` has the details**, the exact commands and the honest list of what was not run. In short:

- `jdkpatch/build.sh` generates `java.util.HashMap` from our class and a `LinkedHashMap` that carries its own copy of the old node table (Lea's suggestion of 2009), and builds two complete JDKs:
  `target/jdkpatch/image` (new map) and `target/jdkpatch/image-unpatched` (stock). `target/` is not in git: rebuild on a fresh machine.
- On the current `HashMap.java` (commit `81fed75`, not changed since): OpenJDK's `java/util` tests 944 pass / 10 fail, stock 945 / 9. The one extra failure is `WhiteBoxResizeTest`, which reads the private field
  `HashMap.table`; an adapted copy passes. The other 9 fail on both.
- 369,714 Guava collection test cases: the same 22 failures on both. Random programs incl. serialization in both directions: identical.
- `javac` running on the new map produced 7,267 byte-identical class files (Guava, commons-lang, commons-collections, this repo), so the iteration order really is the same.
- **Open**, most important first: Guava's and Commons Collections' own test suites (`jdkpatch/realworld.sh compare && jdkpatch/realworld.sh suites`; needs memory and well over 15 minutes per image; judge only by the
  difference between the images); tests with `-Xcomp`, ZGC and other stress options; `langtools` and `hotspot` tests. The full `test.sh` was not run end to end in its committed form, single directories were.

## 5. Next steps, in this order

1. **Time the current version** (nobody else on the machine). First a quick look, about 25 minutes in total (14 benchmarks x 2 implementations x 3 sizes x 2 rounds, twice; leave some out to be faster), to see whether 32-bit metadata hurt or helped:
   `T=250ms HEAP=2g bench/ab.sh q-small 2 'MapBench|BulkBench' -p keys=INT -p n=4,12,24` and `T=300ms bench/ab.sh q-large 2 'MapBench|BulkBench' -p keys=INT -p n=1500,100000,1000000`,
   then `python3 bench/ab.py --per-n results/q-*.json`. If something is clearly worse than in the interim results, profile it (`bench/prof.sh`, `bench/hotlines.py`) and fix it before the long runs.
   Known candidates for tuning: builds of 5-30 entries, `remove` + `put` in tiny maps, misses in tiny maps, first allocation of a large explicit capacity.
2. **Final benchmarks** (good job for a Sonnet subagent, one JVM at a time, several hours of machine time are fine if split into runs of a few minutes): `bench.MapBench`, `bench.BulkBench`, `bench.WorkloadBench`;
   keys INT and STRING (SEQ for a subset); n from 1 to 10,000,000 (`HEAP=9g`, STRING at 10M may need fewer repetitions); at least 5 alternating rounds; G1 for everything, Parallel, Serial and ZGC for a subset
   (`JVM="-XX:+UseParallelGC"`), `-XX:+UseCompactObjectHeaders` for a subset, `-prof gc` for allocation rates. Commit raw JSON to `results/final/` and a readable `results/final.md`.
3. **Applications**: the pair of JDK images from `jdkpatch/build.sh` (patched and unpatched) lets any program run on both. Measure `javac` on a large code base, and HashMap-heavy benchmarks from Renaissance (one jar from its
   GitHub releases) or DaCapo. Expect 0-3%: `docs/research/04` quotes a study in which 33 of 43 programs spend under 3% of their CPU time in HashMap. Say so honestly.
4. **GC cost**: pause times and marking with a large live map (e.g. 10M entries) for each collector. Flat arrays should help here; not measured.
5. Finish what section 4 lists as open. (If `HashMap.java` changes, repeat at least `jdkpatch/build.sh`, `jdkpatch/test.sh test/jdk/java/util/HashMap` and `realworld.sh diff`.)
6. **README with conclusions**: what is better, what is worse, by how much, for whom; for every idea "who tried it, why isn't it standard" (raw material: table in design 03, research 02-04); why the JDK might still
   say no (entry identity, memory with compact headers, G1's humongous arrays, `LinkedHashMap` needs its own table, risk). Link every number to a results file.
7. Optional: verify `[snippet]` sources; a `HashSet` view of the results (HashSet is a HashMap inside).

## 6. How to work here

**Setup on a fresh machine:** `bench/setup-tools.sh` (as root; installs JDK 25 and Maven if missing, builds everything). `bench/setup-tools.sh profiler` adds perf and a disassembler for `bench/prof.sh`.
If the network refuses a host, the owner has allowed full network access before (openjdk.org, arxiv.org etc. worked); `gee.cs.oswego.edu` does not resolve.

| Command | What it does | Time |
|---|---|---|
| `bench/build.sh` | Compiles everything into `target/fast` (deletes it first: do not run it while something uses it) | 10 s |
| `bench/fuzz.sh [seeds] [steps] [first seed]` | Random differential test, 4 processes | 150 x 2000: 10 s |
| `bench/contract.sh [part ...]` | Contract test, and the same with a tiny `MAX_CELLS` | 1-2 min |
| `bench/mutate.py [bug ...]` | Plants bugs and checks that the fuzzer notices. After changes to HashMap.java, "ANCHOR" means: adapt the replacement | 1-2 min |
| `bench/footprint.sh` | Memory per map with JOL | 30 s |
| `bench/ab.sh <name> <rounds> <jmh args>`, `bench/ab.py [--per-n] files` | Benchmarks that alternate the implementations, and their table. Env: `T` iteration time, `HEAP`, `JVM` extra options | about 5 s per combination |
| `bench/prof.sh <file> <jmh args>`, `bench/hotlines.py <file>` | Hot machine code, summed by source line | 30 s |

Rules:
- **After every change to `HashMap.java`: build, fuzz, contract test.** Commit only when all pass.
- **Benchmarks need the machine for themselves.** 4 vCPUs of a shared host, whose speed drifts by 50% and more: trust ratios from alternating rounds, never absolute times, and never a single round if it matters.
  Everything that is not a timing may run in parallel, but watch the memory (15 GB): running too much at once got a process killed.
- JMH: `-jvmArgsAppend` on the command line replaces the annotation's arguments; `ab.sh` passes heap size and pre-touching.
- `unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS` before running Java by hand here (the cloud environment sets proxies there; the scripts do it themselves).
- `TreeNode` in `HashMap.java` is OpenJDK code with only the table accesses adapted. Keep it that way. Everything derived from OpenJDK keeps the GPLv2 + Classpath Exception header (`upstream/LICENSE`).
- Lines marked `//@research` and `//@base` in `HashMap.java` drive `jdkpatch/generate.py`.
- No personal data and no model names in the repo, apart from the commit trailer that the harness prescribes.

## 7. Map of the repo

- `upstream/`: unmodified OpenJDK sources and tests (tag `jdk-25+36`). Baseline: `upstream/src/java.base/share/classes/java/util/HashMap.java`; at run time OpenJDK 25.0.5.1 (Ubuntu).
- `src/main/java/research/`: the candidate and its fuzzer. `src/test/java/research/`: contract test.
- `src/main/java/bench/`: the final benchmark suite, written but **not run yet** (it compiles). Implementations are `JDK` and `NEW`.
- `src/main/java/proto/`: prototypes and exploratory benchmarks. Kept as evidence; not maintained. Names: HC = `Home`, OC/OQ = `Overflow`, OW = `OverflowWalk`, D16 = `Dense16`, NEW = the full map.
- `jdkpatch/`: the new map inside `java.base`.
- `results/`: `interim-second-session.md` and `footprint.md` are current; `hc-prototype.md`, `screening.md` and the JSON files are older and partly flawed, as their headers say.
