# jdkpatch: the whole JVM on the new HashMap

Builds a `java.base` in which `research.HashMap` **is** `java.util.HashMap`, and tests it against the same JDK without the change.
Needs JDK 25 with jmods (tested: Ubuntu's 25.0.5.1) and python3; the test scripts also need git, curl and unzip.

## Build

    jdkpatch/build.sh

| Output (under `target/jdkpatch/`) | What |
|---|---|
| `classes/` | for `java --patch-module java.base=target/jdkpatch/classes ...` |
| `image/` | complete JDK with the new classes built in |
| `image-unpatched/` | complete JDK built the same way (same jmods, same jlink command) without them |

`build.sh` checks by reflection that `java.util.HashMap` has the fields `meta` and `cells`.

## The benchmark pair

    env -u JAVA_TOOL_OPTIONS -u _JAVA_OPTIONS target/jdkpatch/image/bin/java ...            # new HashMap
    env -u JAVA_TOOL_OPTIONS -u _JAVA_OPTIONS target/jdkpatch/image-unpatched/bin/java ...  # stock HashMap

- Both images have their own class data sharing (CDS) archive, dumped by `build.sh` with default options; `-Xshare:on` works on both.
  If you benchmark with another GC or heap setting that the archive does not fit, check that both still share (`-Xshare:on`) or
  turn it off on both (`-Xshare:off`).
- Do not compare `image` with the system JDK: it was not built the same way.
- Unset `JAVA_TOOL_OPTIONS` and `_JAVA_OPTIONS` (the build sessions had proxy and intrinsic flags in them), as above.
- `LinkedHashMap` and `LinkedHashSet` run upstream's algorithm in both images, but in `image` a `LinkedHashMap` also carries the new
  superclass's unused fields (`meta`, `cells`) and its code is a copy. Do not expect identical footprint or JIT behaviour for them.

## How it works

- `generate.py` writes `HashMap.java` and `LinkedHashMap.java` from `src/main/java/research/HashMap.java` and the upstream sources.
  Every edit must match an exact number of times, so it stops if the research class changes shape.
- `LinkedHashMap` still extends `HashMap`, but declares its own copy of upstream's node table (methods copied mechanically from
  upstream `HashMap.java`) and overrides every public method, so none of the new storage is used. `clone`, `writeObject` and
  `readObject` of `HashMap` hand the mappings to three package-private hooks that `LinkedHashMap` overrides.
- `HashSet` is unchanged. `capacity()` is no longer final and `keysToArray` was added, for `HashSet`.
- `image.py` replaces the classes inside a copy of `java.base.jmod`.

## Results

All numbers below are for `src/main/java/research/HashMap.java` as of **commit 71322df**, the current one. "Unpatched" is `image-unpatched`.

| Test group | patched pass / fail | unpatched pass / fail |
|---|---|---|
| jtreg `test/jdk/java/util` (includes concurrent, tck, stream, jar, zip ...); 1 skipped on each | 944 / 10 | 945 / 9 |
| adapted `WhiteBoxResizeTest` (`tests/`), 615 cases | 615 / 0 | not applicable |
| jtreg `java/io/Serializable`, `java/beans/XMLEncoder`, `java/lang/invoke`; 4 excluded on each | 480 / 3 | the same 3 |
| Guava testlib suites for java.util maps, sets, lists, queues (369,714 cases) | 22 failures | the same 22 |
| Guava's own test suite, 864,960 cases (`realworld.sh suites`) | 725 failures | the same 725 |
| Commons Collections' own tests, 12,454 (`realworld.sh suites`) | 303 failures | the same 303 |
| `tests/Diff.java`: 1500 random programs on the four classes, incl. serialized bytes and reading each other's streams | identical | (reference) |
| javac: class files of this repo's `src`, commons-lang, commons-collections (main, tests), Guava (main, testlib, tests), 7,269 classes | byte-identical | (reference) |
| javadoc of Guava, 4,519 files | byte-identical | (reference) |
| `tests/SerialCheck.java`: 3,640 streams (Integer-only maps, maps that had other keys, subclasses, clones, sets; load factors 0.001 to `Infinity`) and 7 streams with an edited, mostly illegal load factor | identical bytes, same reading and same exceptions in both directions | (reference) |

With other JVM options, and the tests of the compiler and the tools:

| Test group | patched pass / fail | unpatched pass / fail |
|---|---|---|
| jtreg, the maps, sets and `Collections` in `java/util`, everything compiled at once (`-Xcomp`) | 113 / 1 | 114 / 0 |
| jtreg `java/util` with ZGC | 941 / 10 | 942 / 9 |
| jtreg `test/langtools`: the Java compiler, javadoc, jshell and other tools; 7 excluded on each | 4,652 / 6 | the same 6 |
| Our own random and contract tests (`bench/vmoptions.sh`, 1,109,471 scenarios each) with ZGC, Shenandoah, Serial, Parallel, compact object headers, uncompressed pointers, `-Xcomp`, only the first compiler, only the interpreter | all pass | (reference) |

The one additional failure in `java/util` is always `WhiteBoxResizeTest`, see below. The 6 in `langtools` were not investigated further; at least two only miss files that are not checked out. With ZGC, six other tests (five on the patched JDK, three on the unpatched one) were first killed because the machine ran out of memory. Run again with fewer at the
same time, all six pass on both.

The differences and failures:

- The one extra jtreg failure is the original `HashMap/WhiteBoxResizeTest`: it reads the field `HashMap.table`, which no longer
  exists (that is why its 615 cases are missing from the patched run). The adapted copy asks `capacity()` instead (and the field
  `meta` or `LinkedHashMap.table` for "nothing allocated yet").
- `HashMapCloneLeak` needs no adaptation (it uses only the public API) and passes.
- The other 9 jtreg failures fail identically on both: Currency (2), Locale/LSRDataTest, TimeZone (2), jar/mrjar (2), regex (2).
  Extra group: one test needs a display, one needs a test library that is not checked out.
  Their causes were not investigated beyond that (they look environmental, since they happen without the change).
- The failures of the two library suites come from running them outside their projects' own builds, as far as they were looked at: abstract test classes that cannot be instantiated (406 of Guava's 725), missing test data, a missing
  JUnit extension (183 of the 303). What counts is that both JDKs fail in exactly the same tests.
- Guava testlib's 22 failures are in other JDK classes' suites as well (e.g. Hashtable, ConcurrentHashMap) and have the same names
  on both.

The negative sign of `loadFactor` never leaves `java.util.HashMap`: `loadFactor()` and `writeObject` give the positive value, and
`LinkedHashMap`, which reads the field directly, never gets it negated because it overrides every method that would (checked by
reflection once: of `HashMap`'s public methods only `size`, `isEmpty` and `clone` are inherited). No test reads the field by reflection.

**No behavioural defect of the new HashMap was found in what was run.**

## Not run

| What | How |
|---|---|
| jtreg outside the groups above (`hotspot`, other `jdk` directories) | `jdkpatch/test.sh <dirs>` fetches what is missing |
| jtreg with other stress options | `NAME=x VM="<options>" jdkpatch/test.sh <dirs>` |
| `test/jdk/ProblemList.txt` entries and manual tests (excluded on purpose) | |
| 32-bit, very large maps (`-Xmx` beyond the tests' own) | |
| Benchmarks of any kind | use the pair above |

`suites` runs three JVMs with 2 GB each side by side, takes 12 minutes and compares the failures itself.

## Reproducing the tests

    jdkpatch/build.sh
    jdkpatch/test.sh                  # jtreg; downloads jtreg 8.1+1 (brings JUnit, TestNG) and the jdk-25+36 tests
    NAME=xcomp VM=-Xcomp jdkpatch/test.sh test/jdk/java/util/HashMap test/jdk/java/util/LinkedHashMap      # and so on; 3 minutes for 13 directories
    NAME=zgc CONC=1 VM=-XX:+UseZGC jdkpatch/test.sh test/jdk/java/util      # with the default of 2 tests at a time, 15 GB of memory were not enough for some
    NAME=langtools VM=-Xmx1g jdkpatch/test.sh test/langtools                # 23 minutes
    bench/vmoptions.sh                # our own tests with nine JVM options
    jdkpatch/realworld.sh compare     # clones commons-lang 3.20.0, commons-collections 4.5.0, Guava v33.5.0; jars from Maven
    jdkpatch/realworld.sh testlib     # after compare
    jdkpatch/realworld.sh diff
    jdkpatch/realworld.sh suites      # after compare

Downloads and results go to `target/jdkpatch/work/` (set `JDKPATCH_WORK` to keep them elsewhere). The test list is in `test.sh`;
results are in `work/JTreport/<group>-<patched|unpatched>/text/summary.txt`.
`test.sh` (without arguments and with directories) and all parts of `realworld.sh` were run end to end as committed.

Files derived from OpenJDK (the generated sources, `tests/WhiteBoxResizeTest.java`) keep its GPLv2 + Classpath exception header.
