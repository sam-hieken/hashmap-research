# hashmap-research

Can OpenJDK 25's `java.util.HashMap` be made faster without changing its public contract?

Status: a complete candidate exists and passes all contract tests. It needs less memory and is faster at misses and iteration, but in first quick measurements not at successful lookups in large maps. Final benchmarks are still to be done. Start with [HANDOFF.md](HANDOFF.md).

- [docs/research](docs/research): how and why hash maps are built the way they are
- [docs/design/03-overflow-cells.md](docs/design/03-overflow-cells.md): the current design and its reasons; known differences from HashMap
- [results](results): benchmark data
- [src/main/java/research/HashMap.java](src/main/java/research/HashMap.java): the candidate; its class comment explains the data structure
- [jdkpatch](jdkpatch): the candidate inside the JDK itself
