# Handoff

Read this first when resuming. Keep it current; it replaces conversation history.

## Goal (from the repo owner)

1. Research how `HashMap` is implemented today (baseline: OpenJDK 25) and **why**; question every choice.
2. Survey other hash maps (Java and other languages).
3. Find improvements. For **every** idea ask: has someone tried it? If so, why isn't it standard?
4. Implement the best one(s). The public contract must be **exactly** OpenJDK 25 `HashMap`'s
   (parameters, returns, exceptions and when they are thrown): a drop-in nobody would notice, except for speed.
5. Benchmark extensively against the baseline, especially at scale.
6. Everything is written up in this repo, Markdown preferred. Sonnet subagents may do delegated work.

## Baseline

- Source: tag `jdk-25+36`, `src/java.base/share/classes/java/util/HashMap.java`
- Runtime: OpenJDK 25.0.5.1 (Ubuntu), 4 vCPU Xeon @2.1 GHz (KVM), 15 GiB RAM, 2 MiB L2/core, 260 MiB shared L3.
  It is a shared VM: never run two CPU-heavy jobs while benchmarking.

## State (2026-12-28, second session)

Done:
- Research: `docs/research/01`-`04`. **04 is the important one**: the original 2009 mails explain why a redesign was rejected, and a 2009 post
  sketches our design without code or measurements. Network access is now unrestricted (openjdk.org, arxiv.org etc. work), so [snippet] sources in 01-03 can be checked.
- Direction changed from DC to **HC** ("home cell"): `docs/design/02-home-cell.md`.
- Prototype `proto.Home` measured against HashMap: `results/hc-prototype.md`.
- Full map `src/main/java/research/HashMap.java`: every public method, same iteration order. Differential fuzzer `research.Fuzz`.
  8800 random runs (17.6M operations, including trees, load factors 0.25-5, iterator and spliterator use) agree with `java.util.HashMap`; eight bugs planted on purpose
  are all caught. Not tested yet: serialization, OpenJDK's own tests, exact exception/call-count checklist, subclassing. The over-full-table code was only checked with a scratch build.

**Main open problem:** builds of 1500+ entries are 1.2-1.8x *slower* than HashMap in the prototype, and churn is mixed. If this cannot be fixed, HC is a trade-off, not an improvement,
and the README must say so.

Next steps:
0. **Find out why builds are slow** (unproven guesses: G1 write barriers on key/value arrays, which are humongous when large, compare with `-XX:+UseParallelGC`;
   copying and zeroing 16 bytes per cell at each resize; evictions; the double chain walk in `add`). Profile before changing anything.
1. **Performance of the full map** (not measured yet; only the prototype was). Add it to the benchmarks as impl `NEW`, compare with the prototype, tune.
   Suspects: `bulk()` lambdas, `CellEntry` allocation in `entrySet` loops, the 4 -> 8 -> 16 growth of small maps, `get` size for inlining, `putMapEntries`/`clone` (could copy arrays).
2. Contract tests (good Sonnet subagent task): exceptions and messages, serialization both ways with the JDK's streams, `hashCode`/`equals` call counts, spliterator rules, subclassing, checklist in `docs/design/01-direction.md`.
   Test `MAX_CELLS` paths by building a copy with a small `MAX_CELLS`.
3. `java.base` patch (Sonnet or Opus subagent): rename package, `//@research` / `//@base` marker lines, `LinkedHashMap` with its own node table; run `upstream/test`, then compile a large code base with it.
4. Memory (JOL), GC cost with a large live map, Serial/Parallel/G1/ZGC, `-XX:+UseCompactObjectHeaders`, 10M+ entries, sequential vs random access.
5. Final benchmarks by a Sonnet subagent (one job at a time), README with conclusions, including the honest application-level estimate from 04.

## How to work here

- Full build: `mvn -q -DskipTests package` (once, for the dependency jar). Fast rebuild: `bench/build.sh`.
- Benchmark: `bench/run.sh <name> <jmh args>`; table: `python3 bench/table.py results/<name>.json [--per-n]`.
  `-jvmArgsAppend` on the command line **replaces** the annotation's args: pass `-XX:+AlwaysPreTouch` and heap sizes explicitly.
- Prefer `bench/ab.sh <name> <rounds> <jmh args>` + `python3 bench/ab.py [--per-n] results/<name>.r*.json`: it alternates implementations, because this VM's speed drifts by 50% and more. Trust ratios, not absolute times.
- Every implementation must get the polluted type profile (`ProtoBench.pollute`), or fresh code gets an unfair inlining advantage.
- `TreeNode` in `research/HashMap.java` is upstream code with table accesses adapted. Keep it that way.
- Subagents: the owner prefers Sonnet for self-contained work, Opus for complex parallel research. Keep big outputs out of the lead's context.
- Never benchmark in parallel, and do nothing CPU-heavy meanwhile. Everything else (builds, tests) may run in parallel.
- `upstream/` holds unmodified OpenJDK files (GPLv2 + Classpath Exception, see `upstream/LICENSE`). Code derived from them must keep that header.
- Push access works (granted 2026-12-28): `git push origin main`. Commit and push at every milestone, because the container is temporary. A `push negotiation failed` warning is harmless; confirm with `git ls-remote origin`.
