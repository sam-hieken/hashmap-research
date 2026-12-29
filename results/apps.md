# Whole programs on the patched JDK: first rounds only

**Preliminary: one or two rounds per program, partly on versions before the last change of the map. To be repeated with at least four rounds** (command below).

`bench/apps.py` runs the same program on two JDKs that differ only in `java.util.HashMap` (`jdkpatch/build.sh`). Programs: `javac` compiling Guava (590 files), and Renaissance 0.16.1. Heap 3 GB, G1, 4 vCPUs of a shared host.
Time = mean of the second half of the iterations, without the slowest tenth.

## How much time programs spend in HashMap

Share of the samples of the JVM's flight recorder on the unpatched JDK, `results/apps/share.txt`: in HashMap's own code (including `HashSet` and `LinkedHashMap`), and in `hashCode`/`equals` called by it.

| program | HashMap | + hashCode, equals |
|---|---:|---:|
| scala-stm-bench7 | 26.9% | 0.0% |
| par-mnemonics | 25.3% | 1.3% |
| scrabble | 24.6% | 1.4% |
| mnemonics | 24.3% | 10.1% |
| rx-scrabble | 14.0% | 0.9% |
| fj-kmeans | 11.3% | 0.0% |
| javac, again and again in one JVM | 10.5% | 0.5% |
| javac, one run | 6.8% | 0.5% |
| the other 19 (Spark, Akka, Finagle, Neo4j, databases, Scala compiler ...) | 0.1-2.7% | |

**19 of 27 programs spend less than 3% of their time in HashMap. No other HashMap could make them noticeably faster.** `docs/research/04` quotes a study with the same result (33 of 43 programs).

## Time on the new map

| program | time, new / HashMap | CPU time | rounds | map version |
|---|---:|---:|---:|---|
| javac, one run | 1.00 | 1.00 | 1 | `f01e135` |
| javac, again and again | 1.00 | 0.98 | 1 | `f01e135` |
| fj-kmeans | 0.95 | 1.03 | 1 | `f01e135` |
| rx-scrabble | 0.97 | 1.00 | 1 | `f01e135` |
| scala-stm-bench7 | 1.03 | 0.99 | 1 | `f01e135` |
| mnemonics | 1.05 | 1.10 | 1 | `f01e135` |
| scrabble | 0.99 [0.97-1.03], then 1.03 [1.01-1.05] | 1.00, 1.02 | 3, 2 | `f01e135`, `71322df` |
| par-mnemonics | 1.17, then **1.13** [1.12-1.13] | 1.23, 1.17 | 1, 2 | `f01e135`, `71322df` |

`71322df` is the current map. Differences of a few percent are within the noise of so few rounds. So far: **about as fast as HashMap in whole programs, not faster**, and one program that is slower.

- **mnemonics, par-mnemonics:** per iteration about 740,000 maps, half of which grow to 25-48 entries (counted with an instrumented HashMap); most of them map the 26 letters to the keys of a phone. Building such a map takes
  1.9x as long as with HashMap if it is always the same keys, see `results/records.md`.
- **scrabble** was 1.16x at first. Part of that was an accident of measuring (Renaissance forces a collection before every iteration, and only our map then needed another one: 1911 MB per iteration against 1785 MB,
  G1 collected after 1842 MB). `apps.py` now passes `--no-forced-gc`.

## Next

    bench/apps.py run results/apps/final.txt 4 javac-once javac-warm scrabble rx-scrabble mnemonics par-mnemonics scala-stm-bench7 fj-kmeans     # about 35 minutes
    bench/apps.py run results/apps/final-light.txt 2 dotty finagle-http neo4j-analytics movie-lens      # programs without much HashMap, as a control
    bench/apps.py table results/apps/final.txt
