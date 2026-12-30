# Whole programs on the patched JDK

**In short: whole programs hardly change.** Of eight programs that use HashMap a lot, none became measurably faster, five stayed the same within the accuracy of the measurement, and two (the same task, once with one
thread and once with several) became 13-15% slower. For one program, scrabble, the rounds disagree; it is more likely slower than faster.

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

Six rounds per program, the final version of the map (`71322df`), median [lowest-highest round], lower is better. Every other round ran the patched JDK first. Raw data: `results/apps/final.txt`.

| program | time, new / HashMap | CPU time | verdict |
|---|---:|---:|---|
| javac, one run | 1.02 [0.90-1.05] | 1.02 [0.91-1.05] | no difference found |
| javac, again and again | 1.01 [0.98-1.05] | 1.02 [0.95-1.12] | no difference found |
| fj-kmeans | 0.98 [0.93-1.10] | 1.03 [0.93-1.06] | no difference found |
| rx-scrabble | 0.99 [0.93-1.07] | 1.04 [0.92-1.14] | no difference found |
| scala-stm-bench7 | 1.04 [0.93-1.10] | 1.01 [0.96-1.08] | no difference found |
| scrabble | 1.09 [0.88-1.26] | 1.06 [0.95-1.27] | uncertain, slower in five of six rounds |
| par-mnemonics | **1.13** [1.05-1.20] | **1.15** [1.12-1.27] | slower in every round |
| mnemonics | **1.15** [1.08-1.20] | **1.20** [1.09-1.22] | slower in every round |

**How exact is that?** As a control, four programs that spend 0.4-1.8% of their time in HashMap, three rounds (`results/apps/final-light.txt`). A faster
map cannot save more than that there:

| program | time, new / HashMap | CPU time |
|---|---:|---:|
| neo4j-analytics | 0.96 [0.95-0.96] | 0.98 [0.93-1.04] |
| dotty (Scala compiler) | 0.97 [0.93-1.09] | 0.99 [0.94-1.07] |
| movie-lens (Spark) | 0.98 [0.93-0.99] | 1.00 [0.99-1.03] |
| finagle-http | 1.10 [1.02-1.17] | 1.01 [0.99-1.04] |

They still differ by -4% to +10%, with the same CPU time. So **a difference below about 10% in the first table proves nothing**, neither a gain nor a loss. The host is shared with other users.

## Why two programs are slower

- **mnemonics, par-mnemonics:** per iteration about 740,000 maps, half of which grow to 25-48 entries (counted with an instrumented HashMap); most of them map the 26 letters to the keys of a phone. Building such a map takes
  longer than with HashMap if it is always the same keys: 1.65x in the final benchmarks (`alphabetBuild` in `results/final.md`). That is the known weak spot of the new map, and this program does little else.
- **scrabble** was 1.16x in the first trial. Part of that was an accident of measuring: Renaissance forces a collection before every iteration, and only our map then needed another one (1911 MB per iteration against 1785 MB, G1
  collected after 1842 MB). `apps.py` now passes `--no-forced-gc`. An earlier series on the same version of the map had 1.03 [1.01-1.05], but only two rounds.

## Repeat it

    bench/apps.py run results/apps/x.txt 6 javac-once javac-warm scrabble rx-scrabble mnemonics par-mnemonics scala-stm-bench7 fj-kmeans     # about 45 minutes
    bench/apps.py run results/apps/x-light.txt 3 dotty finagle-http neo4j-analytics movie-lens                                                # about 20 minutes
    bench/apps.py table results/apps/x.txt
