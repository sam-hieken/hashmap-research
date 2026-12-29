# hashmap-research

Can OpenJDK 25's `java.util.HashMap` be made faster without changing its public contract?

Status: a complete candidate exists and passes all contract tests, and OpenJDK's own. Compared with `HashMap` it needs between half as much and the same memory, finds missing keys in about half the time in all but small maps, and `Integer` keys in 0.4-0.8 of
the time; other keys take about the same. Building small maps takes 1.1-1.25 times as long, and building big maps of `Integer` up to twice as long with the default garbage collector of JDK 25 (not with that of JDK 27).
In whole programs there is hardly any difference so far. The final benchmarks and the conclusions are still to be done. To continue this work, start with [HANDOFF.md](HANDOFF.md).

- [docs/research](docs/research): how and why hash maps are built the way they are
- [docs/design/03-overflow-cells.md](docs/design/03-overflow-cells.md): the current design and its reasons; known differences from HashMap
- [docs/ideas.md](docs/ideas.md): every idea, who tried it, why it is not standard, what we did
- [results](results): benchmark data. Most useful now: [final-previous-version.md](results/final-previous-version.md) (complete, but not the very last version), [records.md](results/records.md), [apps.md](results/apps.md),
  [builds.md](results/builds.md), [lookups.md](results/lookups.md), [footprint.md](results/footprint.md)
- [src/main/java/research/HashMap.java](src/main/java/research/HashMap.java): the candidate; its class comment explains the data structure
- [jdkpatch](jdkpatch): the candidate inside the JDK itself
