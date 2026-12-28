# hashmap-research

Can OpenJDK 25's `java.util.HashMap` be made faster without changing its public contract?

Status: research and prototyping. No conclusions yet. The current candidate ("HC") looks up and iterates faster than HashMap at scale, but builds larger maps more slowly. Start with [HANDOFF.md](HANDOFF.md).

- [docs/research](docs/research): how and why hash maps are built the way they are
- [docs/design](docs/design): design decisions and the contract checklist
- [results](results): benchmark data
- [src/main/java/research/HashMap.java](src/main/java/research/HashMap.java): the full candidate, functionally tested, not yet benchmarked
