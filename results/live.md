# What a large live map costs the garbage collector

Most benchmarks throw their maps away. Programs often have the opposite: one big map that stays. The collector must then look at every object of it again and again, and HashMap has one node per mapping, our map only two
arrays. Also, this is the only measurement of *modifying* maps of 10 million entries; JMH cannot do it, because the result depends on how often the collector runs (see `results/final-previous-version.md`).

**In short:**

- Collecting the whole heap takes 0.6-0.75 of the time with `Integer` keys, 0.7-0.95 with `String` keys. While the map is modified, the pauses add up to 0.3-0.8 of HashMap's.
- Modifying the map as a whole takes about as long or less in most cases.
- Two losses: removing and adding `String` keys that are numbered names (1.1-1.3, in the long run up to 2), and the first 5 million changes to a map with `Integer` keys under G1 of JDK 25 (2.5).

`bench/live.py` with `bench.LiveMap`: a map with 10 million entries in a heap of 5 GB, JDK 25, 4 vCPUs of a shared host. Median of three rounds, ratio to `java.util.HashMap` [lowest-highest round], lower is better;
"~": the rounds disagree whether it is above or below 1. The order of the two maps was reversed in the second round. Raw data: `results/live/r1.txt` to `r3.txt`.

## Collecting the whole heap

Time of one collection of the whole heap (five per round, after two that are not counted). Except for ZGC and "concurrent marking", the program stands still during that time.

| collector, keys | time | HashMap / new, ms | memory in use, MB |
|---|---:|---:|---:|
| G1, `Integer` | **0.65** [0.62-0.66] | 485 / 313 | 681 / 556 |
| G1, `String` | ~**0.91** [0.65-1.02] | 534 / 491 | 1,063 / 938 |
| G1, concurrent marking, `Integer` | **0.75** [0.70-0.76] | 1,403 / 1,043 | 699 / 579 |
| G1, concurrent marking, `String` | **0.80** [0.77-0.80] | 1,875 / 1,461 | 1,083 / 965 |
| Parallel, `Integer` | **0.60** [0.52-0.76] | 931 / 602 | 700 / 571 |
| Parallel, `String` | ~**0.95** [0.81-1.04] | 807 / 681 | 1,082 / 952 |
| Serial, `Integer` | **0.58** [0.52-0.73] | 2,031 / 1,181 | 702 / 572 |
| Serial, `String` | **0.68** [0.63-0.69] | 1,514 / 1,069 | 1,083 / 954 |
| ZGC, `Integer` | **0.74** [0.64-0.80] | 4,495 / 3,494 | 822 / 714 |
| ZGC, `String` | **0.91** [0.83-0.98] | 4,884 / 4,392 | 1,282 / 1,174 |

**With `Integer` keys 0.6-0.75 of the time with every collector. With `String` keys 0.7-0.95**, not certain for G1 and Parallel: there the collector has more left to do that no map can save, two objects per key.

## Modifying the map

"Replace values": 60 million times, a random mapping gets a new value. "Remove and add": 30 million times, a mapping goes and one with a new key comes.

| | time | HashMap / new, s | CPU time | pauses, number | pauses in total, ms |
|---|---:|---:|---:|---:|---:|
| replace values, G1, `Integer` | **0.90** [0.74-0.98] | 15.5 / 13.6 | **0.57** [0.40-0.58] | 8 / 5 | 1,396 / 691 |
| replace values, G1, `String` | ~**0.94** [0.89-1.05] | 33.8 / 33.7 | **0.65** [0.61-0.69] | 16 / 6 | 3,030 / 1,003 |
| replace values, Parallel, `Integer` | **0.72** [0.61-0.81] | 10.8 / 8.8 | **0.72** [0.65-0.84] | 2 / 2 | 1,256 / 810 |
| replace values, Parallel, `String` | ~**1.03** [0.98-1.12] | 29.4 / 32.4 | ~**1.00** [0.94-1.10] | 4 / 4 | 1,799 / 1,466 |
| replace values, Serial, `Integer` | **0.61** [0.56-0.70] | 12.8 / 8.6 | **0.61** [0.56-0.70] | 2 / 2 | 4,204 / 2,364 |
| replace values, Serial, `String` | **0.70** [0.68-0.74] | 62.9 / 44.0 | **0.70** [0.68-0.74] | 4 / 4 | 6,753 / 3,796 |
| replace values, ZGC, `Integer` | **0.56** [0.52-0.64] | 27.4 / 14.7 | **0.50** [0.47-0.60] | 25 / 14 | below 0.1 each |
| replace values, ZGC, `String` | **0.91** [0.87-0.96] | 51.5 / 45.5 | **0.83** [0.82-0.91] | 53 / 53 | below 0.1 each |
| remove and add, G1, `Integer` | **0.81** [0.75-0.84] | 9.7 / 8.1 | **0.76** [0.74-0.78] | 8 / 3 | 2,754 / 1,117 |
| remove and add, G1, `String` | **1.30** [1.29-1.63] | 6.0 / 7.7 | **0.80** [0.75-1.00] | 11 / 5 | 2,638 / 1,702 |
| remove and add, Parallel, `Integer` | ~**0.93** [0.61-1.04] | 7.1 / 7.4 | **0.83** [0.58-0.90] | 2 / 2 | 2,456 / 1,401 |
| remove and add, Parallel, `String` | ~**1.07** [0.88-1.14] | 7.3 / 7.8 | **0.72** [0.63-0.77] | 6 / 4 | 4,105 / 2,092 |
| remove and add, Serial, `Integer` | **0.72** [0.71-0.76] | 10.6 / 7.5 | **0.72** [0.71-0.76] | 2 / 2 | 7,670 / 3,456 |
| remove and add, Serial, `String` | ~**0.88** [0.81-1.08] | 10.5 / 9.1 | ~**0.89** [0.81-1.08] | 4 / 3 | 8,648 / 4,225 |
| remove and add, ZGC, `Integer` | ~**1.12** [0.60-1.62] | 13.5 / 16.1 | ~**1.20** [0.55-1.60] | 11 / 15 | below 0.1 each |
| remove and add, ZGC, `String` | **0.54** [0.48-0.55] | 19.9 / 10.9 | **0.54** [0.49-0.54] | 6 / 3 | below 0.1 each |

- **The pauses get shorter or fewer with all collectors that have pauses worth mentioning** (G1, Parallel, Serial): in total 0.3 to 0.8 of HashMap's.
- **The time as a whole is mostly shorter or equal**, best with Serial and with ZGC.
- **One real loss: removing and adding `String` keys under G1, 1.29 to 1.63 in all three rounds**, although it needs less CPU time and has fewer and shorter pauses. The thread that modifies the map is slower, and not only under G1:
  without the pauses, the new map needs 1.4 to 3.8 times as long with G1, Parallel and Serial. With Parallel and Serial, the shorter pauses make up for most of it. It depends on what the keys look like, see below.
- "Remove and add" with ZGC and `Integer` keys varies from 0.60 to 1.62; nothing can be concluded from it.
- The trial run (`trial.txt`, 20 million updates) had 1.53 for replacing the values of `Integer` keys under G1. That did not stay: 0.90 [0.74-0.98].

## The same with G1 of JDK 27

Newer JDKs store references into big arrays more cheaply (`results/builds.md`). Three rounds, raw data: `results/live/jdk27-r1.txt` to `jdk27-r3.txt`.

| | time | HashMap / new | CPU time | pauses, number | pauses in total, ms |
|---|---:|---:|---:|---:|---:|
| whole heap, `Integer` | **0.56** [0.55-0.66] | 639 / 375 ms | | | |
| whole heap, `String` | ~**0.99** [0.82-1.02] | 582 / 536 ms | | | |
| replace values, `Integer` | **0.79** [0.63-0.81] | 13.4 / 9.4 s | **0.72** [0.60-0.75] | 8 / 7 | 1,855 / 1,117 |
| replace values, `String` | ~**0.99** [0.94-1.06] | 34.3 / 34.0 s | **0.82** [0.74-0.87] | 16 / 9 | 3,265 / 1,518 |
| remove and add, `Integer` | **0.82** [0.81-0.84] | 10.7 / 8.8 s | **0.64** [0.61-0.64] | 9 / 5 | 3,624 / 1,816 |
| remove and add, `String` | **1.25** [1.21-1.55] | 6.1 / 9.1 s | **0.87** [0.82-1.00] | 10 / 6 | 2,952 / 2,200 |

**The same picture as with JDK 25.** In particular the loss with `String` keys stays, so the expensive stores of JDK 25's G1 are not its cause.

## It depends on what the `String` keys look like

All our benchmarks with `String` keys use numbered names: `user:1`, `user:2` ... Their hash codes lie close together, so consecutive names go to neighbouring places of the table. `bench/livekeys.sh` compares them with strings whose
hash codes are scattered, such as `-1a2b3c`. 10 million entries, each removed once and replaced by a new one, three rounds, raw data: `results/live/keys.txt`.

| keys, order in which they are replaced | G1 | G1 without collections | Parallel | Parallel without collections |
|---|---:|---:|---:|---:|
| numbered names, consecutive | 1.07 [1.02-1.29] | 1.24 [1.18-1.51] | 1.22 [1.11-1.24] | 1.48 [1.40-1.51] |
| numbered names, random order | ~1.11 [1.00-1.13] | 1.21 [1.10-1.25] | 1.18 [1.17-1.18] | 1.34 [1.33-1.37] |
| scattered hash codes | **0.84** [0.84-0.89] | 0.92 [0.92-0.98] | **0.88** [0.83-0.94] | 0.91 [0.85-0.95] |

- **With numbered names the new map loses, with scattered hash codes it wins.** Looking keys up does not depend on it: 1.02-1.15 with numbered names, 1.03-1.04 with
  the others, and the rounds vary more than that.
- We do not know the full reason. Chains are equally long with both kinds of keys. A profile showed that with consecutive names the new map spends more than half of the time waiting for the characters of the key (`String.equals`).
  HashMap has to read them as well. Probably it gets them more cheaply, because node, key and characters lie next to each other in memory, and in this case there is no cache miss in the table left that the new map could save.

## The first changes are the most expensive ones

Time per step ("remove one, add one", consecutive numbers) for every 5 million steps, right after a map with 10 million entries was built. Two rounds, mean ratio to HashMap; `bench.LiveSteps`, raw data: `results/live/steps.txt`.

| million steps | 0-5 | 5-10 | 10-15 | 15-20 | 20-25 | 25-30 | 30-35 | 35-40 |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| `Integer`, JDK 25 | **2.55** | 1.00 | 0.89 | 0.79 | 0.77 | 0.92 | 0.85 | 0.78 |
| `Integer`, JDK 27 | 0.74 | 0.85 | 0.75 | 0.72 | 0.88 | 0.77 | 0.75 | 0.75 |
| `String`, JDK 25 | 1.34 | 1.18 | 1.43 | 1.42 | 1.70 | 1.77 | 1.96 | 1.53 |
| `String`, JDK 27 | 1.13 | 1.22 | 1.16 | 1.27 | 1.30 | 1.57 | 1.64 | 1.62 |

- **`Integer`: under G1 of JDK 25 the first 5 million changes take 2.5 times as long as with HashMap**, about 2-3 seconds more. After that the new map is as fast or faster. JDK 27 does not have this slow start, so it comes from
  JDK 25's expensive stores into big arrays. The tables further up do not show it, because there the values were replaced first.
- **`String`: the loss grows the longer it goes on**, with both JDKs, up to about twice the time. This test always removes the oldest mapping and adds the next number, like a queue. That is probably HashMap's best case: after
  a while, all that is removed lies one after the other in memory.
