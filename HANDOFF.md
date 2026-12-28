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

## State (2026-12-28)

Done:
- Research surveys: `docs/research/01` (OpenJDK history), `02` (other languages), `03` (Java alternatives, literature). Many sources are search snippets only; each is marked.
- Five prototypes in `src/main/java/proto/`, differential-checked by `proto.Check`. Screening in `results/screening.md` (exploratory quality).
- Direction chosen: **DC**, see `docs/design/01-direction.md` (open questions, contract checklist, verification plan).

Next steps:
1. Prototype DC with tail insertion, has-next link bit and exact JDK order; re-measure properly (2+ forks, pretouch, polluted profiles).
2. Look for where DC loses: resize pauses, G1, compact headers, tiny maps, 10M+ entries.
3. Full implementation in `src/main/java/research/`, contract tests, then patched `java.base`.
4. Final benchmarks (delegate running and tabulating to Sonnet subagents, one benchmark job at a time), then README with the conclusions.

## How to work here

- Full build: `mvn -q -DskipTests package` (once, for the dependency jar). Fast rebuild: `bench/build.sh`.
- Benchmark: `bench/run.sh <name> <jmh args>`; table: `python3 bench/table.py results/<name>.json [--per-n]`.
  `-jvmArgsAppend` on the command line **replaces** the annotation's args: pass `-XX:+AlwaysPreTouch` and heap sizes explicitly.
- Never benchmark in parallel, and do nothing CPU-heavy meanwhile. Everything else (builds, tests) may run in parallel.
- `upstream/` holds unmodified OpenJDK files (GPLv2 + Classpath Exception, see `upstream/LICENSE`). Code derived from them must keep that header.
- Push access works (granted 2026-12-28): `git push origin main`. Commit and push at every milestone, because the container is temporary. A `push negotiation failed` warning is harmless; confirm with `git ls-remote origin`.
